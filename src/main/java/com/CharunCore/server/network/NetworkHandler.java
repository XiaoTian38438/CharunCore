package com.CharunCore.server.network;

import java.io.File;
import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.CharunCore.server.Main;
import com.CharunCore.server.ServerConfig;
import com.CharunCore.server.advancement.AdvancementManager;
import com.CharunCore.server.command.BanList;
import com.CharunCore.server.command.EntitySelector;
import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.command.TpaSystem;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.plugin.Server;
import com.CharunCore.server.plugin.command.CommandSender;
import com.CharunCore.server.plugin.event.EventManager;
import com.CharunCore.server.plugin.event.events.BlockBreakEvent;
import com.CharunCore.server.plugin.event.events.BlockPlaceEvent;
import com.CharunCore.server.world.RandomTickEngine;
import com.CharunCore.server.plugin.event.events.EntityDamageByEntityEvent;
import com.CharunCore.server.plugin.event.events.EntityDamageEvent;
import com.CharunCore.server.plugin.event.events.InventoryClickEvent;
import com.CharunCore.server.plugin.event.events.InventoryCloseEvent;
import com.CharunCore.server.plugin.event.events.PlayerChatEvent;
import com.CharunCore.server.plugin.event.events.PlayerCommandPreprocessEvent;
import com.CharunCore.server.plugin.event.events.PlayerDeathEvent;
import com.CharunCore.server.plugin.event.events.PlayerDropItemEvent;
import com.CharunCore.server.plugin.event.events.PlayerExpChangeEvent;
import com.CharunCore.server.plugin.event.events.PlayerGameModeChangeEvent;
import com.CharunCore.server.plugin.event.events.PlayerInteractEvent;
import com.CharunCore.server.plugin.event.events.PlayerItemHeldEvent;
import com.CharunCore.server.plugin.event.events.PlayerJoinEvent;
import com.CharunCore.server.plugin.event.events.PlayerMoveEvent;
import com.CharunCore.server.plugin.event.events.PlayerQuitEvent;
import com.CharunCore.server.plugin.event.events.PlayerRespawnEvent;
import com.CharunCore.server.plugin.event.events.PlayerTeleportEvent;
import com.CharunCore.server.plugin.event.events.PlayerToggleSneakEvent;
import com.CharunCore.server.plugin.event.events.PlayerToggleSprintEvent;
import com.CharunCore.server.plugin.event.events.ServerListPingEvent;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.CraftingSystem;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.EnchantSystem;
import com.CharunCore.server.world.ExplosionEngine;
import com.CharunCore.server.world.FluidEngine;
import com.CharunCore.server.world.PlayerData;
import com.CharunCore.server.world.PlayerDataManager;
import com.CharunCore.server.world.RecipeRegistry;
import com.CharunCore.server.world.RedstoneEngine;
import com.CharunCore.server.world.SmeltingSystem;
import com.CharunCore.server.world.StatisticsManager;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.entity.ArrowEntity;
import com.CharunCore.server.world.entity.BoatEntity;
import com.CharunCore.server.world.entity.EndCrystalEntity;
import com.CharunCore.server.world.entity.EndDragonFight;
import com.CharunCore.server.world.entity.EnderDragonEntity;
import com.CharunCore.server.world.entity.EnderPearlEntity;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.EyeOfEnderEntity;
import com.CharunCore.server.world.entity.FishingBobberEntity;
import com.CharunCore.server.world.entity.ItemEntity;
import com.CharunCore.server.world.entity.ItemFrameEntity;
import com.CharunCore.server.world.entity.LivingEntity;
import com.CharunCore.server.world.entity.MinecartEntity;
import com.CharunCore.server.world.entity.MobEntity;
import com.CharunCore.server.world.entity.PotionEntity;
import com.CharunCore.server.world.entity.TridentEntity;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.structure2.BiomeTagResolver;
import com.CharunCore.server.worldgen.structure2.LootTableLoader;
import com.CharunCore.server.worldgen.structure2.RandomSpreadStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureSelectionEntry;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import com.google.gson.Gson;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;

public class NetworkHandler extends SimpleChannelInboundHandler<ByteBuf> {

    public static final Map<UUID, NetworkHandler> players = new ConcurrentHashMap<>();

    private static final EventManager EVENTS =
            EventManager.INSTANCE;

    private final class PlayerSender implements CommandSender {
        @Override public String getName() { return username; }
        @Override public void sendMessage(String message) { sendFeedback(message, "white"); }
        @Override public boolean hasPermission(String permission) { return isOp(); }
        @Override public boolean isPlayer() { return true; }
    }

    /** 按用户名(忽略大小写)查找在线玩家, 供 EntitySelector 等选择器解析层调用。 */
    public static NetworkHandler player(String name) {
        if (name == null) return null;
        for (NetworkHandler h : players.values()) if (h.username.equalsIgnoreCase(name)) return h;
        return null;
    }

    private static final java.util.concurrent.ExecutorService chunkGenExecutor =
        java.util.concurrent.Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "ChunkGen-Worker");
            t.setDaemon(true);
            return t;
        });

    private static int windowIdCounter = 1;

    // windowId 0 是玩家自身背包, 容器窗口必须避开
    private static synchronized int nextWindowId() {
        windowIdCounter = windowIdCounter % 100 + 1;
        return windowIdCounter;
    }

    private final java.util.Map<Integer, String[]> openCraftingGrids = new java.util.concurrent.ConcurrentHashMap<>();
    /** Bug4/33: 工作台网格每槽组件(放入附魔/改名物品再取出/关窗退回时不丢 NBT)。 */
    private final java.util.Map<Integer, ItemMeta[]> openGridMetas = new java.util.concurrent.ConcurrentHashMap<>();
    // 与 openCraftingGrids 平行的 9 格数量表, 使合成网格支持堆叠
    private final java.util.Map<Integer, int[]> openCraftingCounts = new java.util.concurrent.ConcurrentHashMap<>();

    // Bug 9: recipe book — 把每个 CraftingSystem 配方索引成一个顺序 displayId，
    // 客户端点击配方书时回传该 id（place_recipe），服务端据此反查并填充网格。
    private static final java.util.List<RecipeRegistry.Recipe> RECIPE_BOOK_ENTRIES = new java.util.ArrayList<>();
    private static final java.util.Map<Integer, RecipeRegistry.Recipe> RECIPE_BOOK_BY_ID = new java.util.HashMap<>();
    /** 配方书展示去重: 每个产物物品只保留一个展示条目(recipes.json 的同产物变体配方
     *  —— 如 12 种木板合成木棍 —— 原版配方书里只显示一个木棍条目, 曾全部作为独立
     *  displayId 推送 -> 配方书里"木棍×12"式重复)。BOOK_DISPLAY_TO_RECIPE.get(d) = RECIPE_BOOK_ENTRIES 索引。 */
    private static final java.util.List<Integer> BOOK_DISPLAY_TO_RECIPE = new java.util.ArrayList<>();
    private static final java.util.Set<Integer> BOOK_REPRESENTATIVE_INDICES = java.util.concurrent.ConcurrentHashMap.newKeySet();
    static {
        // 惰性触发 RecipeRegistry.loadAll() (避免类加载顺序: BlockManager 必须先加载)
        try {
            RecipeRegistry.loadAll();
        } catch (Throwable t) {
            System.err.println("[配方书] RecipeRegistry 加载失败: " + t);
        }
        int id = 0;
        java.util.Set<String> seenResults = new java.util.HashSet<>();
        for (RecipeRegistry.Recipe r : RecipeRegistry.all()) {
            RECIPE_BOOK_ENTRIES.add(r);
            String rn = r.resultItemId > 0 ? BlockManager.itemIdToName(r.resultItemId) : null;
            if (rn != null && seenResults.add(rn)) {
                BOOK_DISPLAY_TO_RECIPE.add(id);
                BOOK_REPRESENTATIVE_INDICES.add(id);
                RECIPE_BOOK_BY_ID.put(BOOK_DISPLAY_TO_RECIPE.size() - 1, r);
            }
            id++;
        }
        System.out.println("[配方书] 已索引 " + id + " 个合成配方, 去重后 "
            + BOOK_DISPLAY_TO_RECIPE.size() + " 个配方书展示条目");
    }

    /** BUG2: 每个玩家已解锁的配方(配方书 displayId 集合)。拿到对应物品才解锁, 模拟原版。 */
    private final java.util.Set<Integer> unlockedRecipes = java.util.concurrent.ConcurrentHashMap.newKeySet();

    // 食物 nutrition 查表(来自 json/1.21.11/foods.json 的 foodPoints), 进食/饥饿修正以原版为准。
    private static final java.util.Map<String, Integer> FOOD_POINTS = new java.util.HashMap<>();
    static {
        try (java.io.FileReader fr = new java.io.FileReader("json/1.21.11/foods.json")) {
            com.google.gson.JsonArray arr = com.google.gson.JsonParser.parseReader(fr).getAsJsonArray();
            for (com.google.gson.JsonElement e : arr) {
                com.google.gson.JsonObject o = e.getAsJsonObject();
                FOOD_POINTS.put(o.get("name").getAsString(), (int) o.get("foodPoints").getAsDouble());
            }
        } catch (Exception ignored) { /* 回退到 getFoodValue 的手工 switch */ }
    }

    private int[] craftingCounts(int windowId) {
        return openCraftingCounts.computeIfAbsent(windowId, k -> new int[9]);
    }
    private final java.util.Map<Integer, ContainerStore.Pos> openChests = new java.util.concurrent.ConcurrentHashMap<>();
    /** Bug51: 大箱子窗口 → 另一半箱子位置(存在 = 该窗口是 generic_9x6 双箱界面)。 */
    private final java.util.Map<Integer, ContainerStore.Pos> openChestPartners = new java.util.concurrent.ConcurrentHashMap<>();
    /** 共享容器观察者: Pos → 正在查看该容器的玩家集(用于多人同箱实时同步)。 */
    private static final java.util.Map<ContainerStore.Pos, java.util.Set<NetworkHandler>> chestObservers = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Integer, ContainerStore.Pos> openHoppers = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Integer, java.util.UUID> openEnderChests = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Integer, ContainerStore.Pos> openFurnaces = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Integer, ContainerStore.Pos> openDispensers = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Integer, ContainerStore.Pos> openStonecutters = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Integer, ContainerStore.Pos> openGrindstones = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Integer, ContainerStore.Pos> openSmithing = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Integer, ContainerStore.Pos> openEnchanting = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Integer, ContainerStore.Pos> openAnvil = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Integer, ContainerStore.Pos> openBrewing = new java.util.concurrent.ConcurrentHashMap<>();
    /** #15 信标: windowId → 信标坐标 (BeaconMenu 打开后由 set_beacon_effect 选效果)。 */
    private final java.util.Map<Integer, ContainerStore.Pos> openBeacons = new java.util.concurrent.ConcurrentHashMap<>();
    /** 当前信标窗口 (set_beacon_effect 无 windowId 字段, 靠此定位)。 */
    private int beaconWindowId = -1;
    /** #29 命令方块: windowId → 坐标; 当前窗口 (update_command_block 无 windowId 字段, 靠 pos 定位)。 */
    private final java.util.Map<Integer, ContainerStore.Pos> openCommandBlocks = new java.util.concurrent.ConcurrentHashMap<>();
    private int commandBlockWindowId = -1;
    /** 村民交易：windowId → 会话（村民 eid / 选中交易 / 容器槽位）。 */
    private final java.util.Map<Integer, MerchantSession> openMerchants = new java.util.concurrent.ConcurrentHashMap<>();
    /** 打开中的坐骑背包窗口：windowId -> 坐骑 eid（驴/骡/羊驼）。 */
    private final java.util.Map<Integer, Integer> openHorses = new java.util.concurrent.ConcurrentHashMap<>();
    /** 当前玩家打开的村民交易窗口（select_trade 无 windowId 字段，靠此定位）。 */
    public int merchantWindowId = -1;
    /** 插件自定义容器: windowId → Inventory (plugin.api)。点击/关闭/槽位读写全链路路由。 */
    final java.util.Map<Integer, com.CharunCore.server.plugin.api.Inventory> openPluginMenus =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, Long> digStarts = new java.util.concurrent.ConcurrentHashMap<>();

    // ── 插件自定义容器 (plugin.api.Inventory) ────────────────────────────────

    /** 打开插件菜单: 分配 windowId + 0x39 open_screen + 0x12 container_set_content。 */
    public void openPluginInventory(com.CharunCore.server.plugin.api.Inventory inv) {
        if (ctx == null || !ctx.channel().isActive()) return;
        int windowId = nextWindowId();
        var openEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.InventoryOpenEvent(
                this, windowId, "plugin_menu"));
        if (openEvt.isCancelled()) return;
        openPluginMenus.put(windowId, inv);
        inv.registerOpenWindow(windowId, this);
        sendPluginMenuOpen(windowId, inv);
        sendPluginMenuContent(windowId, inv);
    }

    private void sendPluginMenuOpen(int windowId, com.CharunCore.server.plugin.api.Inventory inv) {
        final int size = inv.getSize();
        String menuType = switch (size) {
            case 9 -> "generic_9x1";
            case 18 -> "generic_9x2";
            case 36 -> "generic_9x4";
            case 45 -> "generic_9x5";
            case 54 -> "generic_9x6";
            default -> "generic_9x3";
        };
        final String title = inv.getTitle();
        sendPacket(ctx, 0x39, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(com.CharunCore.server.utils.RegistryHelper.menuType(menuType));
            pb.writeAnonymousNbt(org.cloudburstmc.nbt.NbtMap.builder().putString("text", title).build());
        });
    }

    /** 重发菜单内容(0x12)。插件 setItem 后由 Inventory.refresh 调用。 */
    public void refreshPluginMenu(com.CharunCore.server.plugin.api.Inventory inv) {
        for (java.util.Map.Entry<Integer, com.CharunCore.server.plugin.api.Inventory> e
                : openPluginMenus.entrySet()) {
            if (e.getValue() == inv) {
                sendPluginMenuContent(e.getKey(), inv);
                return;
            }
        }
    }

    /** 重发菜单标题(重新 open_screen)。 */
    public void refreshPluginWindowTitle(com.CharunCore.server.plugin.api.Inventory inv) {
        for (java.util.Map.Entry<Integer, com.CharunCore.server.plugin.api.Inventory> e
                : openPluginMenus.entrySet()) {
            if (e.getValue() == inv) {
                sendPluginMenuOpen(e.getKey(), inv);
                return;
            }
        }
    }

    /** 服务端强制关闭插件菜单(0x11 container_close + 状态清理)。 */
    public void closePluginMenu(com.CharunCore.server.plugin.api.Inventory inv) {
        for (java.util.Map.Entry<Integer, com.CharunCore.server.plugin.api.Inventory> e
                : openPluginMenus.entrySet()) {
            if (e.getValue() == inv) {
                int windowId = e.getKey();
                openPluginMenus.remove(windowId);
                if (ctx != null && ctx.channel().isActive()) {
                    sendPacket(ctx, 0x11, pb -> pb.writeVarInt(windowId));
                }
                firePluginMenuClose(windowId, inv);
                return;
            }
        }
    }

    /** 关闭玩家当前打开的任意容器或插件界面(下发真实 windowId 的 0x11 container_close + 清理状态)。 */
    public void closeActiveInventory() {
        if (!openPluginMenus.isEmpty()) {
            for (com.CharunCore.server.plugin.api.Inventory inv
                    : new java.util.ArrayList<>(openPluginMenus.values())) {
                closePluginMenu(inv);
            }
            return;
        }
        java.util.LinkedHashSet<Integer> wids = new java.util.LinkedHashSet<>();
        wids.addAll(openChests.keySet());
        wids.addAll(openEnderChests.keySet());
        wids.addAll(openFurnaces.keySet());
        wids.addAll(openHoppers.keySet());
        wids.addAll(openDispensers.keySet());
        wids.addAll(openCraftingGrids.keySet());
        wids.addAll(openSmithing.keySet());
        wids.addAll(openEnchanting.keySet());
        wids.addAll(openAnvil.keySet());
        wids.addAll(openBrewing.keySet());
        wids.addAll(openBeacons.keySet());
        wids.addAll(openCommandBlocks.keySet());
        wids.addAll(openStonecutters.keySet());
        wids.addAll(openGrindstones.keySet());
        wids.addAll(openMerchants.keySet());
        wids.addAll(openHorses.keySet());
        if (wids.isEmpty()) {
            if (ctx != null && ctx.channel().isActive()) {
                sendPacket(ctx, 0x11, pb -> pb.writeVarInt(0));
            }
            return;
        }
        for (int wid : wids) {
            if (ctx != null && ctx.channel().isActive()) {
                final int fWid = wid;
                sendPacket(ctx, 0x11, pb -> pb.writeVarInt(fWid));
            }
            closeWindowCleanup(wid);
        }
    }

    /** 统一关闭容器时的状态清理与物品退回(客户端主动关闭 0x12 与服务端强制 closeActiveInventory 共用)。 */
    private void closeWindowCleanup(int closedWindowId) {
        EVENTS.fire(new InventoryCloseEvent(this, closedWindowId));
        if (closedWindowId == 0) {
            for (int s = 1; s <= 4; s++) {
                int gid = data.inventoryIds[s], gcnt = data.inventoryCounts[s];
                if (gid > 0 && gcnt > 0) {
                    ItemMeta gm = playerSlotMeta(s);
                    int got = pickupItemCount(gid, gcnt, gm);
                    if (got < gcnt) dropItemInFront(gid, gcnt - got, gm);
                    data.inventoryIds[s] = 0;
                    data.inventoryCounts[s] = 0;
                    writePlayerSlotMeta(s, null);
                }
            }
            sendInventoryUpdate();
        }
        String[] leftoverGrid = openCraftingGrids.remove(closedWindowId);
        int[] leftoverCounts = openCraftingCounts.remove(closedWindowId);
        ItemMeta[] leftoverMetas = openGridMetas.remove(closedWindowId);
        if (leftoverGrid != null) {
            for (int gi = 0; gi < 9; gi++) {
                if (leftoverGrid[gi] != null) {
                    int lid = BlockManager.getItemIdByName(leftoverGrid[gi]);
                    int lc = (leftoverCounts != null && leftoverCounts[gi] > 0) ? leftoverCounts[gi] : 1;
                    if (lid > 0) {
                        ItemMeta gm = leftoverMetas != null && gi < leftoverMetas.length
                                && leftoverMetas[gi] != null ? leftoverMetas[gi] : ItemMeta.EMPTY;
                        int got = pickupItemCount(lid, lc, gm);
                        if (got < lc) dropItemInFront(lid, lc - got, gm);
                    }
                    leftoverGrid[gi] = null;
                }
            }
        }
        com.CharunCore.server.plugin.api.Inventory closedPlugin = openPluginMenus.remove(closedWindowId);
        if (closedPlugin != null) firePluginMenuClose(closedWindowId, closedPlugin);
        ContainerStore.Pos closedChest = openChests.remove(closedWindowId);
        if (closedChest != null) {
            ContainerStore.decrementViewers(closedChest);
            persistChest(closedChest);
            sendChestBlockEvent(closedChest, false);
            java.util.Set<NetworkHandler> obs = chestObservers.get(closedChest);
            if (obs != null) { obs.remove(this); if (obs.isEmpty()) chestObservers.remove(closedChest); }
        }
        ContainerStore.Pos closedPartner = openChestPartners.remove(closedWindowId);
        if (closedPartner != null) {
            ContainerStore.decrementViewers(closedPartner);
            persistChest(closedPartner);
            sendChestBlockEvent(closedPartner, false);
            java.util.Set<NetworkHandler> pobs = chestObservers.get(closedPartner);
            if (pobs != null) { pobs.remove(this); if (pobs.isEmpty()) chestObservers.remove(closedPartner); }
        }
        openEnderChests.remove(closedWindowId);
        openFurnaces.remove(closedWindowId);
        openHoppers.remove(closedWindowId);
        ContainerStore.Pos closedDispenser = openDispensers.remove(closedWindowId);
        if (closedDispenser != null) ContainerStore.persistDispenser(closedDispenser);
        ContainerStore.Pos closedSmithing = openSmithing.remove(closedWindowId);
        if (closedSmithing != null) {
            ContainerStore.SmithingData sd = ContainerStore.peekSmithing(closedSmithing);
            if (sd != null) {
                for (int i = 0; i < 3; i++) {
                    returnSlotToPlayer(sd.slots[i * 2], sd.slots[i * 2 + 1], contMeta(sd.meta, i));
                    sd.slots[i * 2] = 0;
                    sd.slots[i * 2 + 1] = 0;
                }
                sd.version++;
                ContainerStore.removeSmithing(closedSmithing);
            }
        }
        ContainerStore.Pos closedEnch = openEnchanting.remove(closedWindowId);
        if (closedEnch != null) {
            ContainerStore.EnchantingData ed = ContainerStore.peekEnchanting(closedEnch);
            if (ed != null) {
                returnSlotToPlayer(ed.slots[0], ed.slots[1], contMeta(ed.meta, 0));
                returnSlotToPlayer(ed.slots[2], ed.slots[3], contMeta(ed.meta, 1));
                ed.slots[0] = 0; ed.slots[1] = 0; ed.slots[2] = 0; ed.slots[3] = 0;
                ed.version++;
                ContainerStore.removeEnchanting(closedEnch);
            }
        }
        ContainerStore.Pos closedAnvil = openAnvil.remove(closedWindowId);
        if (closedAnvil != null) {
            ContainerStore.AnvilData ad = ContainerStore.anvil(closedAnvil);
            for (int i = 0; i < 2; i++) {
                int itId = ad.slots[i * 2], cnt = ad.slots[i * 2 + 1];
                if (itId > 0 && cnt > 0) {
                    ItemMeta am = i == 0
                            ? ItemMeta.of(ad.leftEnchants, ad.leftPotion, ad.leftName, ad.leftDamage, -1, -1)
                            : ItemMeta.of(ad.rightEnchants, ad.rightPotion, ad.rightName, ad.rightDamage, -1, -1);
                    String[] pg = i == 0 ? ad.leftPages : ad.rightPages;
                    String bt = i == 0 ? ad.leftBookTitle : ad.rightBookTitle;
                    String ba = i == 0 ? ad.leftBookAuthor : ad.rightBookAuthor;
                    if (pg != null || bt != null) {
                        am = am.withBook(pg == null ? null : java.util.Arrays.asList(pg), bt, ba);
                    }
                    int got = pickupItemCount(itId, cnt, am);
                    if (got < cnt) dropItemInFront(itId, cnt - got, am);
                    ad.slots[i * 2] = 0;
                    ad.slots[i * 2 + 1] = 0;
                }
            }
            ad.slots[4] = 0; ad.slots[5] = 0;
            ad.leftEnchants.clear(); ad.rightEnchants.clear();
            ad.leftDamage = 0; ad.rightDamage = 0; ad.outDamage = 0;
            ad.leftPotion = null; ad.rightPotion = null; ad.outPotion = null;
            ad.leftName = null; ad.rightName = null; ad.rename = "";
            ad.version++;
            ContainerStore.removeAnvil(closedAnvil);
        }
        openBrewing.remove(closedWindowId);
        ContainerStore.Pos closedBeacon = openBeacons.remove(closedWindowId);
        if (closedBeacon != null) {
            ContainerStore.BeaconData bd = ContainerStore.beacon(closedBeacon);
            if (bd.paymentSlot[0] > 0 && bd.paymentSlot[1] > 0) {
                giveItem(bd.paymentSlot[0], bd.paymentSlot[1]);
                bd.paymentSlot[0] = 0; bd.paymentSlot[1] = 0;
                bd.payment = false;
            }
            bd.version++;
        }
        if (beaconWindowId == closedWindowId) beaconWindowId = -1;
        openCommandBlocks.remove(closedWindowId);
        if (commandBlockWindowId == closedWindowId) commandBlockWindowId = -1;
        ContainerStore.Pos closedStonecutter = openStonecutters.remove(closedWindowId);
        if (closedStonecutter != null) {
            ContainerStore.StonecutterData sd = ContainerStore.peekStonecutter(closedStonecutter);
            if (sd != null) {
                returnSlotToPlayer(sd.slots[0], sd.slots[1], contMeta(sd.meta, 0));
                sd.slots[0] = 0; sd.slots[1] = 0;
                sd.version++;
                ContainerStore.removeStonecutter(closedStonecutter);
            }
        }
        ContainerStore.Pos closedGrindstone = openGrindstones.remove(closedWindowId);
        if (closedGrindstone != null) {
            ContainerStore.GrindstoneData gd = ContainerStore.peekGrindstone(closedGrindstone);
            if (gd != null) {
                returnSlotToPlayer(gd.slots[0], gd.slots[1], contMeta(gd.meta, 0));
                returnSlotToPlayer(gd.slots[2], gd.slots[3], contMeta(gd.meta, 1));
                gd.slots[0] = 0; gd.slots[1] = 0; gd.slots[2] = 0; gd.slots[3] = 0;
                gd.version++;
                ContainerStore.removeGrindstone(closedGrindstone);
            }
        }
        openMerchants.remove(closedWindowId);
        openHorses.remove(closedWindowId);
        if (merchantWindowId == closedWindowId) merchantWindowId = -1;
        containerSyncVersion.remove(closedWindowId);
        if (carriedItemCount > 0) {
            ItemMeta cm = carriedSnapshot();
            int got = pickupItemCount(carriedItemId, carriedItemCount, cm.enchants(), cm.potion(),
                    cm.customName(), cm.damage(), cm.trimMaterial(), cm.trimPattern());
            if (got < carriedItemCount) dropItemInFront(carriedItemId, carriedItemCount - got, cm);
            carriedItemId = 0;
            carriedItemCount = 0;
            clearCarriedMeta();
        }
        sendInventoryUpdate();
    }

    private void firePluginMenuClose(int windowId, com.CharunCore.server.plugin.api.Inventory inv) {
        inv.unregisterOpenWindow(windowId, this);
        // 光标物品退回背包(关窗防丢)
        if (carriedItemCount > 0) {
            returnSlotToPlayer(carriedItemId, carriedItemCount, carriedSnapshot());
            carriedItemId = 0;
            carriedItemCount = 0;
            sendCarriedItem();
        }
        inv.fireClose(this);
    }

    /** 0x12 container_set_content 全量下发插件菜单 + 玩家背包区。 */
    private void sendPluginMenuContent(int windowId, com.CharunCore.server.plugin.api.Inventory inv) {
        if (ctx == null || !ctx.channel().isActive()) return;
        final int size = inv.getSize();
        final int total = size + 36;
        final int stateId = ++containerStateCounter;
        sendPacket(ctx, 0x12, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(stateId);
            pb.writeVarInt(total);
            for (int s = 0; s < size; s++) {
                int id = inv.slotId(s);
                int count = inv.slotCount(s);
                if (id <= 0 || count <= 0) {
                    pb.writeVarInt(0);
                } else {
                    writePluginItemMeta(pb, id, count, inv.slotMeta(s));
                }
            }
            for (int ps = 9; ps < 45; ps++) {
                writePlayerSlotInline(pb, ps);
            }
            writeCarriedSlot(pb);
        });
    }

    private int containerStateCounter = 1;

    /** 插件菜单窗口槽 → 玩家数据槽(菜单区返回 -1)。 */
    private int pluginMenuPlayerSlot(com.CharunCore.server.plugin.api.Inventory inv, int slot) {
        int size = inv.getSize();
        if (slot < size) return -1;
        int rel = slot - size;
        return rel < 27 ? rel + 9 : rel - 27;
    }

    /** 全服广播任意 clientbound 包(插件底层通道 Packets/Entity 使用)。 */
    public static void broadcastAll(int packetId, java.util.function.Consumer<com.CharunCore.server.network.protocol.PacketBuffer> writer) {
        for (NetworkHandler h : players.values()) {
            if (h.ctx == null || !h.ctx.channel().isActive()) continue;
            h.sendPacket(h.ctx, packetId, writer);
        }
    }

    /** 玩家背包第一个空槽(快捷栏+主背包+装备区), 无则 -1。 */
    public int firstEmptyInventorySlot() {
        if (data == null) return -1;
        for (int i = 0; i < 46; i++) {
            if (data.inventoryIds[i] <= 0 || data.inventoryCounts[i] <= 0) return i;
        }
        return -1;
    }

    /** plugin.api.ItemMeta → 内部 ItemMeta(附魔名转 id)。B1: 带扩展组件。 */
    private ItemMeta toInternalMeta(com.CharunCore.server.plugin.api.ItemMeta pm) {
        if (pm == null || pm.isEmpty()) return ItemMeta.EMPTY;
        java.util.Map<Integer, Integer> ench = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, Integer> e : pm.getEnchants().entrySet()) {
            int id = com.CharunCore.server.utils.BlockManager.getEnchantId(e.getKey());
            if (id > 0) ench.put(id, e.getValue());
        }
        ItemMeta base = ItemMeta.of(ench, null,
                pm.hasDisplayName() ? pm.getDisplayName() : null,
                pm.getDamage(), -1, -1,
                pm.hasLore() ? String.join("\n", pm.getLore()) : null,
                pm.isUnbreakable(),
                pm.getGlintOverride() == null ? 0 : (pm.getGlintOverride() ? 1 : -1));
        if (pm.hasPages() || pm.getBookTitle() != null) {
            base = base.withBook(pm.getPages(), pm.getBookTitle(), pm.getBookAuthor());
        }
        return base;
    }

    /** 内部 ItemMeta → plugin.api.ItemMeta(附魔 id 转名)。B1: 带扩展组件。 */
    private com.CharunCore.server.plugin.api.ItemMeta fromInternalMeta(ItemMeta m) {
        if (m == null || m.isEmpty()) return null;
        com.CharunCore.server.plugin.api.ItemMeta out = new com.CharunCore.server.plugin.api.ItemMeta();
        if (m.customName() != null && !m.customName().isEmpty()) out.setDisplayName(m.customName());
        if (m.damage() > 0) out.setDamage(m.damage());
        if (m.lore() != null && !m.lore().isEmpty()) {
            for (String line : m.lore().split("\n", -1)) out.addLoreLine(line);
        }
        out.setUnbreakable(m.unbreakable());
        out.setGlintOverride(m.glint() == 0 ? null : m.glint() > 0);
        for (java.util.Map.Entry<Integer, Integer> e : m.enchants().entrySet()) {
            String name = com.CharunCore.server.utils.BlockManager.getEnchantName(e.getKey());
            if (name != null) out.addEnchant(name, e.getValue());
        }
        return out;
    }

    /** 玩家背包区(槽 9-44)单槽内联写入。B1: playerSlotMeta 已含扩展组件, 走完整路径。 */
    private void writePlayerSlotInline(com.CharunCore.server.network.protocol.PacketBuffer pb, int ps) {
        int id = data.inventoryIds[ps];
        int count = data.inventoryCounts[ps];
        if (id <= 0 || count <= 0) {
            pb.writeVarInt(0);
        } else {
            writeStackWithMeta(pb, id, count, playerSlotMeta(ps));
        }
    }

    /**
     * 插件 ItemStack 组件完整写入 (plugin.api.ItemMeta → 774 组件)。
     * 组件表(protocol.json SlotComponentType): 3=damage 4=unbreakable 6=custom_name
     * 11=lore 13=enchantments 21=enchantment_glint_override。
     */
    private void writePluginItemMeta(com.CharunCore.server.network.protocol.PacketBuffer pb,
                                     int id, int count,
                                     com.CharunCore.server.plugin.api.ItemMeta meta) {
        writeStackWithMeta(pb, id, count, toInternalMeta(meta));
    }

    /** 村民交易会话状态。容器槽布局：0,1=结果 2,3=输入1 4,5=输入2。 */
    private static final class MerchantSession {
        final int villagerEid;
        int selectedTrade = 0;
        /**
         * 商人容器 3 个槽位的物品，按**原版 `MerchantMenu` 的槽位顺序**排列：
         * <pre>[in1Id,in1Count, in2Id,in2Count, resultId,resultCount]</pre>
         * ★★★ 原版槽位由 `diu`(MerchantMenu) 构造器逐行确认：
         * {@code new dji(trader,0,136,37)} = 输入1、{@code new dji(trader,1,162,37)} = 输入2、
         * {@code new div(...trader,2,220,37)} = **结果槽(2)**。
         * 旧实现把结果放在内部索引 0，而发送时按 {@code slots[i*2] → 容器槽 i}，
         * 结果就是**三个槽整体反序**：客户端左输入格显示结果、点输出格毫无反应
         * （反而点左输入格会成交）。
         */
        final int[] slots = new int[6];
        int version = 0;
        MerchantSession(int villagerEid) { this.villagerEid = villagerEid; }
    }

    private final java.util.Map<Integer, Integer> containerSyncVersion = new java.util.concurrent.ConcurrentHashMap<>();
    public DimensionType currentDim = DimensionType.OVERWORLD;

    public UUID uuid;
    public String username;
    public double x, y, z;
    public float yaw, pitch;
    public int eid;

    private volatile int compressionThreshold = -1;
    public java.util.List<MojangProfileService.ProfileProperty> profileProperties = java.util.List.of();
    private java.security.KeyPair loginKeyPair;
    private byte[] loginChallenge;
    private volatile long lastKeepaliveResponse = System.currentTimeMillis();

    private static final Gson GSON = new Gson();
    public PlayerData data;
    private int lastChunkX = Integer.MAX_VALUE, lastChunkZ = Integer.MAX_VALUE;
    private final java.util.Set<Long> loadedChunks =
            new ConcurrentHashMap<Long, Boolean>().keySet(true);
    /** Bug44: 待发送区块队列(每 tick 限量泵送), queuedChunkKeys 防重复入队。 */
    final java.util.concurrent.ConcurrentLinkedDeque<long[]> pendingChunkSends =
            new java.util.concurrent.ConcurrentLinkedDeque<>();
    private final java.util.Set<Long> queuedChunkKeys = ConcurrentHashMap.newKeySet();
    private final java.util.Set<Long> inFlightChunkKeys = ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.ConcurrentLinkedQueue<Object[]> readyChunkSends =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final boolean LEGACY_UNLOAD_CHUNK_ORDER =
            Boolean.getBoolean("charun.legacyUnloadChunkOrder");
    private static final boolean LEGACY_CHUNK_PUMP =
            Boolean.getBoolean("charun.legacyChunkPump");
    private final int VIEW_DISTANCE = ServerConfig.viewDistance;

    /** 【#94】客户端品牌（来自 `minecraft:brand` 自定义负载，如 "vanilla" / "fabric"）。 */
    public String clientBrand = "";

    /** 【#93 红测开关】复现旧行为：忽略 client_information（视距/主手/聊天设置全不生效）。 */
    private static final boolean LEGACY_CLIENT_INFO = Boolean.getBoolean("charun.legacyClientInfo");

    /**
     * 【#93】本连接**实际生效**的视距。
     *
     * <p>原版 `Player#requestedViewDistance` = `min(服务端 view-distance, 客户端渲染距离)`，
     * 客户端渲染距离来自 {@code ServerboundClientInformationPacket} 的 `viewDistance` 字节。
     * 旧实现只用服务端配置 ⇒ 低配客户端（渲染 4~6 区块）会被强行塞 12 区块，
     * 进服卡顿/内存暴涨；而高配客户端也拿不到更大的视距。
     */
    private int effectiveViewDistance() {
        if (LEGACY_CLIENT_INFO || data == null || data.clientViewDistance <= 0) {
            return ServerConfig.viewDistance;
        }
        return Math.max(2, Math.min(ServerConfig.viewDistance, data.clientViewDistance));
    }
    public float health = 20.0f;

    public int gameMode = 1; // 默认创造模式
    public boolean onGround = true;
    public double lastY = 75.0;
    public double lastX = 0.0, lastZ = 0.0;
    public boolean wasOnGround = true;
    public boolean sprinting = false;
    private int foodTickTimer = 0;

    /**
     * #1/#8: 高频交互路径的调试日志总开关，默认**关闭**。
     *
     * <p>下列日志位于"每次点击/右键/破坏方块"都会走的路径上（合成格点击、方块交互、
     * 挖掘状态追踪），正常游戏每秒可触发数十至上百次，{@code System.out.println}
     * 是同步 IO，直接阻塞主线程 —— 是"合成有延迟"(#1) 与全服卡顿(#8) 的叠加放大源。
     *
     * <p>排查时用 {@code -Dcharun.debugInteract=1} 打开，与既有的
     * {@code charun.debugPkt} 保持同一风格。
     */
    static final boolean DEBUG_INTERACT =
            Boolean.parseBoolean(System.getProperty("charun.debugInteract", "0"));
    private int starveTimer = 0;
    /** #60：难度是否被锁定（原版 lock_difficulty 包）。 */
    private static boolean difficultyLocked = false;
    /** #60：客户端加载完成（原版 player_loaded 包，空载荷）。 */
    private boolean playerLoaded = false;
    /** 客户端当前打开的进度界面标签页（`seen_advancements` 0x31，null = 界面已关闭）。 */
    private String openedAdvancementTab = null;
    public boolean isDead = false;
    private float fallDistance = 0.0f;
    // invulnTicks：简单无敌帧，防连续击杀
    private int invulnTicks = 0;
    /** 环境伤害(溺水/岩浆/火/窒息/仙人掌等)按每秒施加, 累计到 20 tick 触发一次, 原版每秒而非每 tick。 */
    private int envDamageTimer = 0;
    /** 着火剩余刻数: >0 时持续每秒灼伤, 离开火/岩浆后仍继续(原版 fireTicks)。插件可读写。 */
    public int fireTicks = 0;
    /** 当前生效的状态效果: key=效果名(去掉 minecraft: 前缀), value={放大器, 剩余刻数} */
    private final java.util.Map<String,int[]> activeEffects = new java.util.HashMap<>();
    private int effectTickCounter = 0;
    /** #11 信标效果周期重施(每 4 秒), 保证玩家在范围内持续获得 buff。 */
    private int beaconTickTimer = 0;
    /** 上次发送给客户端的护甲键值, 用于变化时重发 UPDATE_ATTRIBUTES。 */
    private int lastSentArmorKey = -1;
    /** 无敌帧窗口内已承受的伤害量, 用于原版"更强伤害可穿透"语义。 */
    private float lastDamageAmount = 0.0f;
    /** 本次死亡是否已执行掉落, 防止多条死亡路径重复掉落。 */
    private boolean deathDropsDone = false;
    /** 死亡事件决定的 keepInventory 结果(默认跟随 gamerule)。 */
    private boolean deathKeepInventory = false;

    /** 被同 UUID 后继连接踢下线时置 true，防止旧连接异步 channelInactive 覆盖新存档或误删 players 映射。 */
    private volatile boolean replaced = false;
    private long lastBoatPlaceAtMs = 0L;
    private long lastAttackTime = 0L;
    public long lastDamageTime = 0L;
    public String lastDamageType = null;
    private int portalTimer = 0;
    /**
     * #26: 传送门"重新武装"标志。
     *
     * <p>原版 {@code PortalProcessor} 在玩家被传送后要求玩家**先离开传送门**，
     * 下次进入才重新开始 80 tick 倒计时。项目此前只靠 {@code portalTimer = -300}
     * 做冷却，但目的地恰好把玩家放在门里/门口 —— 冷却一过（5 秒）倒计时立刻重新攒满，
     * 于是又被传回去，来回震荡，玩家感觉"进了传送门就消失"。
     */
    private boolean portalArmed = true;
    /** 弓开始拉弦的时间戳 (0 = 未拉弓)。 */
    private long bowChargeStart = 0L;
    /** 弩开始蓄力的时间戳 (0 = 未蓄力)。 */
    private long crossbowChargeStart = 0L;
    /** 【#189】三叉戟蓄力起点（原版和弓一样：按住蓄力、松手才投掷，满 10 刻才有效）。 */
    private long tridentChargeStart = 0L;
    /** 是否正在使用物品 (拉弓/吃东西), 用于同步实体元数据。 */
    private boolean usingItem = false;
    /** 是否举盾格挡。 */
    private boolean isBlocking = false;
    /** 斧头击穿盾牌后的失效刻数(原版 100 tick = 5 秒), 期间格挡无效。 */
    private int shieldCooldownTicks = 0;
    public boolean godMode = false;
    public boolean isAfk = false;
    public double lastDeathX = 0, lastDeathY = 0, lastDeathZ = 0;
    public long lastPingTime = System.currentTimeMillis();
    public boolean allowFlight = false;
    /** 客户端飞行状态(abilities 0x02)。插件经 Player.setFlying 控制。 */
    public boolean flying = false;
    public float flySpeed = 0.05f;
    public float walkSpeed = 0.1f;

    /** 吸收心当前点数(absorption 效果); best-effort 下经 max_absorption 属性近似同步。 */
    private float absorption = 0.0f;
    /** 当前最大生命值(受 health_boost 效果影响), 随属性包 id19 下发。 */
    private float maxHealth = 20.0f;
    /** 玩家稳定附魔种子: 物品与书架确定后选项固定, 仅一次附魔后重掷(原版 enchantmentSeed)。 */
    private long enchantSeed = new java.util.Random().nextLong();

    // ── NEW FIELDS ────────────────────────────────────────────────────────────

    /** Which hotbar slot is currently selected (0-8). Updated by SetCarriedItem. */
    public short heldItemSlot = 0;

    /** Sneak state; used when broadcasting entity metadata to others. 插件可读。 */
    public boolean isSneaking = false;

    /** Elytra fall-flying state; set by client start_elytra_flying action. */
    private boolean fallFlying = false;

    /** 仅测试用：FarmHarness 注册的假玩家（无真实连接，但参与"全员入睡"统计）。 */
    public boolean testPlayer = false;

    /** 是否正在睡觉（原版 {@code Player.isSleeping}）。睡觉中 pose=SLEEPING(2)。 */
    public boolean sleeping = false;
    /** 床头坐标（原版 {@code Player.getSleepingPos}）；null = 没在睡。 */
    private int[] sleepingPos = null;
    /** 已连续入睡的 tick 数（原版 Player.sleepCounter 的等价物，用于"先躺下再天亮"）。 */
    private int sleepTicks = 0;
    /**
     * 最小睡眠时长（tick）。
     *
     * <p>原版客户端躺下时有约 0.5s 的**黑屏渐入 + 摄像机转到床上**，然后才天亮。
     * 之前取 20（1 秒）实测仍像"点一下床就天亮"——渐变还没画完就被叫起来了。
     * 取 60（3 秒）：足够客户端完成"躺下 → 变暗 → 天亮"的完整过渡，
     * 又不会让玩家觉得卡住。
     */
    /**
     * "躺够多久才算深度睡眠"（原版 {@code ServerPlayer.isSleepingLongEnough}）。
     *
     * <p>★★★【#100 修复】原版判据是 {@code sleepCounter >= 100}——`ddm.gP()` 字节码：
     * {@code isSleeping() && this.cF >= bipush 100}；而 {@code ddm.tick()} 里
     * {@code ++sleepCounter; if (>100) = 100;}。旧实现写 **60** ⇒ 跳夜比原版早 2 秒
     * （3s vs 5s），实机观感是"刚躺下天就亮"。
     */
    private static final int MIN_SLEEP_TICKS =
        Boolean.getBoolean("charun.legacySleep") ? 60 : 100;
    /** 红测开关：{@code -Dcharun.legacySleepPos=true} 恢复"只发 Pose 不发 SLEEPING_POS_ID(14)"的旧行为。 */
    public static boolean LEGACY_SLEEP_POS = Boolean.getBoolean("charun.legacySleepPos");
    /** 红测开关：{@code -Dcharun.legacyBedBe=true} 恢复"placeBed 不创建 minecraft:bed 方块实体"的旧行为。 */
    public static boolean LEGACY_BED_BE = Boolean.getBoolean("charun.legacyBedBe");
    /** 上一 tick 的"全员入睡"状态，用于只在状态翻转时跳一次夜晚。 */
    private static boolean allSleepingLatched = false;

    private int carriedItemId = 0;
    private int carriedItemCount = 0;
    /** 当前抛出的钓鱼浮标 entity id(-1 表示未钓鱼)。 */
    public int fishingBobberEid = -1;
    /** 当前骑乘的实体(矿车等)；null 表示未骑乘。 */
    public Entity riddenEntity = null;
    /** 光标物品携带的附魔/药水元数据(随拿起/放下在槽位间转移)。 */
    private java.util.Map<Integer, Integer> carriedEnchants = new java.util.HashMap<>();
    private String carriedPotionType = null;
    /** 光标物品自定义名称(铁砧改名后随结果转移到光标)。 */
    private String carriedCustomName = null;
    /** 光标物品已损失耐久(随拿起/放下在槽位间转移)。 */
    private int carriedDamage = 0;
    /** #19 光标物品盔甲纹饰(trim 组件): material/pattern 注册 id (-1=无)。 */
    private int carriedTrimMaterial = -1;
    private int carriedTrimPattern = -1;
    /** B1: 光标扩展组件(lore/unbreakable/glint) —— 与 ItemMeta 快照同步搬运。 */
    private String carriedLore = null;
    /** 光标上物品的书页/成书信息（拿起书再放下不应丢内容）。 */
    private java.util.List<String> carriedPages = null;
    private String carriedBookTitle = null;
    private String carriedBookAuthor = null;
    private boolean carriedUnbreakable = false;
    private int carriedGlint = 0;

    /** Bug4/33: 槽位/光标/掉落物通用的物品组件快照, 随物品移动而不再依赖各处手工拷贝。
     *  B1: 扩展组件 lore(多行 \n 分隔)/不可破坏/发光(-1 无,0 强制关,1 强制开)随快照全链路搬运。 */
    public record ItemMeta(java.util.Map<Integer, Integer> enchants, String potion, String customName,
                           int damage, int trimMaterial, int trimPattern,
                           String lore, boolean unbreakable, int glint,
                           java.util.List<String> pages, String bookTitle, String bookAuthor) {
        public static final ItemMeta EMPTY =
                new ItemMeta(java.util.Map.of(), null, null, 0, -1, -1, null, false, 0, null, null, null);
        public boolean isEmpty() {
            return damage == 0 && trimMaterial < 0 && trimPattern < 0
                    && (potion == null || potion.isEmpty())
                    && (customName == null || customName.isEmpty())
                    && (lore == null || lore.isEmpty())
                    && !unbreakable && glint == 0
                    && (enchants == null || enchants.isEmpty())
                    && (pages == null || pages.isEmpty())
                    && bookTitle == null;
        }
        /** 附带书页信息（record 不可变，用工厂产生新实例）。 */
        public ItemMeta withBook(java.util.List<String> pg, String title, String author) {
            return new ItemMeta(enchants, potion, customName, damage, trimMaterial, trimPattern,
                    lore, unbreakable, glint, pg, title, author);
        }
        public static ItemMeta of(java.util.Map<Integer, Integer> enchants, String potion,
                                  String customName, int damage, int trimM, int trimP) {
            return of(enchants, potion, customName, damage, trimM, trimP, null, false, 0);
        }
        public static ItemMeta of(java.util.Map<Integer, Integer> enchants, String potion,
                                  String customName, int damage, int trimM, int trimP,
                                  String lore, boolean unbreakable, int glint) {
            ItemMeta m = new ItemMeta(enchants == null ? java.util.Map.of() : enchants,
                    potion, customName, damage, trimM, trimP, lore, unbreakable, glint,
                    null, null, null);
            return m.isEmpty() ? EMPTY : m;
        }
    }

    private ItemMeta carriedSnapshot() {
        ItemMeta base = ItemMeta.of(carriedEnchants, carriedPotionType, carriedCustomName,
                carriedDamage, carriedTrimMaterial, carriedTrimPattern,
                carriedLore, carriedUnbreakable, carriedGlint);
        if (carriedPages != null || carriedBookTitle != null) {
            base = base.withBook(carriedPages, carriedBookTitle, carriedBookAuthor);
        }
        return base;
    }

    private void loadCarriedFrom(ItemMeta m) {
        if (m == null) m = ItemMeta.EMPTY;
        carriedEnchants = m.enchants().isEmpty() ? new java.util.HashMap<>() : new java.util.HashMap<>(m.enchants());
        carriedPotionType = m.potion();
        carriedCustomName = m.customName();
        carriedDamage = m.damage();
        carriedTrimMaterial = m.trimMaterial();
        carriedTrimPattern = m.trimPattern();
        carriedLore = m.lore();
        carriedUnbreakable = m.unbreakable();
        carriedGlint = m.glint();
        carriedPages = m.pages();
        carriedBookTitle = m.bookTitle();
        carriedBookAuthor = m.bookAuthor();
    }

    private void clearCarriedMeta() {
        carriedEnchants = new java.util.HashMap<>();
        carriedPotionType = null;
        carriedCustomName = null;
        carriedDamage = 0;
        carriedTrimMaterial = -1;
        carriedTrimPattern = -1;
        carriedLore = null;
        carriedUnbreakable = false;
        carriedGlint = 0;
        carriedPages = null;
        carriedBookTitle = null;
        carriedBookAuthor = null;
    }

    // ─────────────────────────────────────────────────────────────────────────

    public ChannelHandlerContext ctx;
    private ConnectionState state = ConnectionState.HANDSHAKE;
    // =========================================================================
    // CHANNEL LIFECYCLE
    // =========================================================================

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        this.ctx = ctx;
        super.channelActive(ctx);
    }

    /** 客户端异常断线(强退/断网/宿主软件中止连接)时 Netty 会把 IOException 抛到
     *  pipeline 尾部打整段 WARN 堆栈。这里安静地关闭通道走正常 channelInactive 清理流程。 */
    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
        if (cause instanceof java.io.IOException) {
            ctx.close();
            return;
        }
        System.err.println("[网络] " + (username == null ? "未知连接" : username)
            + " 连接异常: " + cause);
        ctx.close();
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        if (this.uuid != null) {
            // 清理骑乘状态(矿车/船/生物), 避免断线后载具乘客锁定
            if (this.riddenEntity != null) {
                Entity veh = this.riddenEntity;
                this.riddenEntity = null;
                if (veh instanceof MinecartEntity rc) {
                    rc.passengerEid = -1;
                    rc.throttle = 0;
                    rc.speed = 0.0;
                    broadcastSetPassengers(rc.id, new int[0]);
                } else if (veh instanceof BoatEntity boat) {
                    boat.dismount();
                    broadcastSetPassengers(boat.id, new int[0]);
                } else if (veh instanceof MobEntity mob) {
                    mob.passengerEid = -1;
                    broadcastSetPassengers(mob.id, new int[0]);
                }
            }

            // 1. 仅未被同 UUID 后继连接替换时才保存位置与数据，防止旧连接覆盖新状态
            if (!this.replaced) {
                if (data != null) { data.x = x; data.y = y; data.z = z; }
                savePlayerData();
                // 末影箱立即落盘并释放内存(不必等 100 tick 周期刷新)
                ContainerStore.saveEnderChestOnLogout(this.uuid);
            }
            // 成就系统：清理内存态 (P12)
            AdvancementManager.onLogout(this.uuid);

            // 2. 精确按 (uuid, this) 移除，绝不误删同一 UUID 的新连接
            boolean removedSelf = players.remove(this.uuid, this);
            if (!removedSelf) {
                if (ctx != null) super.channelInactive(ctx);
                return;
            }
            System.out.println("[网络] 玩家 " + username + " 退出，在线: " + players.size());

            EntityManager.onPlayerDisconnect(this);
            EndDragonFight.onPlayerDisconnect(this);
            TpaSystem.onQuit(this);

            // 清理钓鱼浮标(若有), 避免实体泄漏
            if (fishingBobberEid >= 0) {
                EntityManager.removeEntity(fishingBobberEid);
                fishingBobberEid = -1;
            }

            // 清理共享容器观察者, 避免泄漏
            for (ContainerStore.Pos cp : this.openChests.values()) {
                java.util.Set<NetworkHandler> obs = chestObservers.get(cp);
                if (obs != null) { obs.remove(this); if (obs.isEmpty()) chestObservers.remove(cp); }
            }

            // 3. 广播离开消息
            var quitEvent = EVENTS.fire(new PlayerQuitEvent(
                    this, username + " 退出了游戏"));
            if (!quitEvent.getQuitMessage().isEmpty()) {
                broadcastSystemMessage(quitEvent.getQuitMessage(), "yellow");
            }

            // 4. 复制快照并通知其他客户端
            java.util.List<NetworkHandler> others = new java.util.ArrayList<>(players.values());
            for (NetworkHandler h : others) {
                if (h.ctx == null || h == this) continue;
                // Remove from tab list (0x43 = Player Info Remove)
                h.sendPacket(h.ctx, 0x43, pb -> { pb.writeVarInt(1); pb.writeUUID(this.uuid); });
                // Despawn entity (0x4B = Remove Entities)
                h.sendPacket(h.ctx, 0x4b, pb -> { pb.writeVarInt(1); pb.writeVarInt(this.eid); });
            }
        }
        if (ctx != null) super.channelInactive(ctx);
    }

    // =========================================================================
    // PACKET DISPATCH
    // =========================================================================

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, ByteBuf msg) {
        if (!msg.isReadable()) return;
        PacketBuffer in = new PacketBuffer(msg);
        int id = in.readVarInt();
        //System.out.println("[C->S] 0x" + Integer.toHexString(id) + " | " + state);

        switch (state) {
            case HANDSHAKE -> handleHandshake(ctx, in, id);
            case LOGIN     -> handleLogin(ctx, in, id);
            case CONFIG    -> handleConfig(ctx, in, id);
            case PLAY      -> handlePlay(ctx, in, id);
            case STATUS    -> handleStatus(ctx, in, id);
        }
    }

    // =========================================================================
    // HANDSHAKE / LOGIN / CONFIG / STATUS
    // =========================================================================

    private void handleHandshake(ChannelHandlerContext ctx, PacketBuffer in, int id) {
        if (id == 0x00) {
            in.readVarInt(); in.readString(); in.readUnsignedShort();
            state = (in.readVarInt() == 2) ? ConnectionState.LOGIN : ConnectionState.STATUS;
        }
    }

    private void handleLogin(ChannelHandlerContext ctx, PacketBuffer in, int id) {
        if (id == 0x00) {
            this.username = in.readString();
            if (username == null || !username.matches("[a-zA-Z0-9_]{1,16}")) {
                sendLoginDisconnect(ctx, "Invalid username");
                return;
            }
            if (players.size() >= ServerConfig.maxPlayers) {
                sendLoginDisconnect(ctx, "The server is full!");
                return;
            }
            if (ServerConfig.onlineMode) {
                loginKeyPair = CryptHelper.generateKeyPair();
                loginChallenge = new byte[16];
                new java.security.SecureRandom().nextBytes(loginChallenge);
                byte[] encodedKey = CryptHelper.encodePublicKey(loginKeyPair.getPublic());
                sendPacket(ctx, 0x01, pb -> {
                    pb.writeString("");
                    pb.writeByteArray(encodedKey);
                    pb.writeByteArray(loginChallenge);
                    pb.writeBoolean(true);
                });
            } else if (ServerConfig.uuidFix) {
                MojangProfileService.lookup(username).thenAccept(opt -> ctx.executor().execute(() -> {
                    if (state != ConnectionState.LOGIN) return;
                    java.util.Optional<MojangProfileService.ResolvedProfile> chosen =
                        opt.isPresent() ? opt : MojangProfileService.cachedProfile(username);
                    if (chosen.isPresent()) {
                        MojangProfileService.ResolvedProfile profile = chosen.get();
                        this.uuid = profile.uuid();
                        this.username = profile.name();
                        this.profileProperties = profile.properties();
                    } else {
                        this.uuid = offlineUuid(username);
                    }
                    finishLoginHandshake(ctx);
                }));
            } else {
                this.uuid = offlineUuid(username);
                finishLoginHandshake(ctx);
            }
        } else if (id == 0x01) {
            handleEncryptionResponse(ctx, in);
        } else if (id == 0x03) {
            state = ConnectionState.CONFIG;
            sendConfigPackets(ctx);
        }
    }

    private void handleEncryptionResponse(ChannelHandlerContext ctx, PacketBuffer in) {
        if (loginKeyPair == null) { ctx.close(); return; }
        byte[] encSecret = readByteArray(in);
        byte[] encChallenge = readByteArray(in);
        try {
            javax.crypto.Cipher rsa = javax.crypto.Cipher.getInstance("RSA/ECB/PKCS1");
            rsa.init(javax.crypto.Cipher.DECRYPT_MODE, loginKeyPair.getPrivate());
            byte[] secret = rsa.doFinal(encSecret);
            byte[] challenge = rsa.doFinal(encChallenge);
            if (!java.util.Arrays.equals(challenge, loginChallenge)) {
                sendLoginDisconnect(ctx, "Encryption handshake failed (challenge mismatch)");
                return;
            }
            ctx.pipeline().addFirst(new MinecraftCipher(secret));
            String serverHash = CryptHelper.serverIdHash(
                    CryptHelper.encodePublicKey(loginKeyPair.getPublic()), secret);
            String loginName = this.username;
            MojangProfileService.hasJoined(loginName, serverHash).thenAccept(opt -> ctx.executor().execute(() -> {
                if (state != ConnectionState.LOGIN) return;
                if (opt.isEmpty()) {
                    sendLoginDisconnect(ctx, "Failed to verify username (session authentication failed)");
                    return;
                }
                MojangProfileService.ResolvedProfile profile = opt.get();
                this.uuid = profile.uuid();
                this.username = profile.name();
                this.profileProperties = profile.properties();
                finishLoginHandshake(ctx);
            }));
        } catch (Exception e) {
            System.err.println("[登录] 加密握手异常: " + e.getMessage());
            sendLoginDisconnect(ctx, "Encryption handshake failed");
        }
    }

    private void finishLoginHandshake(ChannelHandlerContext ctx) {
        this.remoteIp = ipOf(ctx);
        String ipBan = BanList.checkBannedIp(this.remoteIp);
        if (ipBan != null) {
            System.out.println("[登录] 拒绝封禁 IP " + this.remoteIp + " (" + username + "): " + ipBan);
            sendLoginDisconnect(ctx, "你的 IP 已被封禁: " + ipBan);
            return;
        }
        String banReason = BanList.checkBanned(uuid, username);
        if (banReason != null) {
            System.out.println("[登录] 拒绝封禁玩家 " + username + ": " + banReason);
            sendLoginDisconnect(ctx, "你已被封禁: " + banReason);
            return;
        }
        // 原版白名单: 开关打开后非白名单玩家一律拒绝(原版同样不给 OP 开后门)
        if (com.CharunCore.server.command.WhiteList.enabled()
                && !com.CharunCore.server.command.WhiteList.isWhitelisted(uuid, username)) {
            System.out.println("[登录] 拒绝非白名单玩家 " + username);
            sendLoginDisconnect(ctx, "你不在服务器白名单中");
            return;
        }
        java.net.InetAddress inetAddr = ctx.channel().remoteAddress() instanceof java.net.InetSocketAddress isa
                ? isa.getAddress() : null;
        var preLogin = EVENTS.fire(new com.CharunCore.server.plugin.event.events.AsyncPlayerPreLoginEvent(
                username, inetAddr, uuid));
        if (preLogin.getLoginResult() != com.CharunCore.server.plugin.event.events.AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            sendLoginDisconnect(ctx, preLogin.getKickMessage().isEmpty() ? "连接被插件拒绝" : preLogin.getKickMessage());
            return;
        }
        NetworkHandler existing = players.get(uuid);
        if (existing != null && existing != this) {
            System.out.println("[登录] " + username + " 重复登录, 踢出旧连接");
            existing.replaced = true;
            try { existing.dismount(); } catch (Throwable ignored) {}
            try { existing.savePlayerData(); } catch (Throwable ignored) {}
            if (existing.ctx != null && existing.ctx.channel().isActive()) {
                existing.ctx.close();
            }
        }
        int threshold = ServerConfig.compressionThreshold;
        if (threshold >= 0) {
            sendPacket(ctx, 0x03, pb -> pb.writeVarInt(threshold));
            compressionThreshold = threshold;
            MinecraftFrameDecoder decoder = ctx.pipeline().get(MinecraftFrameDecoder.class);
            if (decoder != null) decoder.enableCompression(threshold);
        }
        java.util.List<MojangProfileService.ProfileProperty> props = profileProperties;
        sendPacket(ctx, 0x02, pb -> {
            pb.writeUUID(uuid);
            pb.writeString(username);
            writeProfileProperties(pb, props);
        });
        System.out.println("[登录] " + username + " UUID=" + uuid
                + (props.isEmpty() ? " (离线档案)" : " (正版档案, 含皮肤属性)"));
    }

    private void sendLoginDisconnect(ChannelHandlerContext ctx, String message) {
        String json = "{\"text\":" + GSON.toJson(message) + "}";
        sendPacket(ctx, 0x00, pb -> pb.writeString(json));
        ctx.executor().schedule(() -> ctx.close(), 250, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    public static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static byte[] readByteArray(PacketBuffer in) {
        int len = in.readVarInt();
        byte[] data = new byte[len];
        in.getBuffer().readBytes(data);
        return data;
    }

    private static void writeProfileProperties(PacketBuffer pb, java.util.List<MojangProfileService.ProfileProperty> props) {
        pb.writeVarInt(props.size());
        for (MojangProfileService.ProfileProperty p : props) {
            pb.writeString(p.name());
            pb.writeString(p.value());
            if (p.signature() != null) {
                pb.writeBoolean(true);
                pb.writeString(p.signature());
            } else {
                pb.writeBoolean(false);
            }
        }
    }

    private void handleConfig(ChannelHandlerContext ctx, PacketBuffer in, int id) {
        if (id == 0x03) {
            state = ConnectionState.PLAY;
            sendLoginPlay(ctx);
        }
    }

    private void handleStatus(ChannelHandlerContext ctx, PacketBuffer in, int id) {
        if (id == 0x00) {
            var pingEvent = EVENTS.fire(new ServerListPingEvent(
                    ServerConfig.motd, ServerConfig.maxPlayers,
                    players.size(), ctx.channel().remoteAddress() == null ? "" : ctx.channel().remoteAddress().toString()));
            String json = "{\"version\":{\"name\":\"1.21.11\",\"protocol\":774},"
                    + "\"players\":{\"max\":" + pingEvent.getMaxPlayers()
                    + ",\"online\":" + pingEvent.getOnlinePlayers() + ",\"sample\":[]},"
                    + "\"description\":{\"text\":" + GSON.toJson(pingEvent.getMotd()) + "},"
                    + "\"enforcesSecureChat\":false}";
            sendPacket(ctx, 0x00, pb -> pb.writeString(json));
        } else if (id == 0x01) {
            long t = in.readLong();
            sendPacket(ctx, 0x01, pb -> pb.writeLong(t));
        }
    }

    // =========================================================================
    // PLAY PACKET HANDLER
    // =========================================================================

    private void handlePlay(ChannelHandlerContext ctx, PacketBuffer in, int id) {
        // 死亡状态过滤：只允许重生请求、keep-alive、传送确认
        if (this.isDead) {
            // ★★★【#7 修复】死亡状态只放行 3 类包，其余丢弃；放行的包必须**继续往下走**
            // 到真正的处理器。
            // 旧实现：`if (id == 0x0B) { /* respawn handled below */ }` 是**空体**，
            // 且下面的 `else if (id == 0x00) { ... }` 整条链**挂在 isDead 判断上** ——
            // 于是 isDead==true 时整条链被跳过；而重生分支恰在链里（`else if (id == 0x0B)`，
            // 自身还要求 `action == 0 && this.isDead`）⇒ **重生分支永远不可达（死代码）**。
            // 症状：死亡后客户端发 client_command(action=0) 被静默吞掉，服务端从不执行
            // teleportPlayer ⇒ 客户端自行预测到世界出生点 ⇒ 表现为"床设置的重生点不生效"（#7）。
            if (id != 0x0B && id != 0x00 && id != 0x1B) return;
        }

        if (id == 0x00) {
            // Bug34: 客户端传送确认 (ServerboundAcceptTeleportationPacket)。
            // 包ID 权威依据: 反编译原版 GameProtocols(混淆名 aia) 的 serverbound 注册表,
            // aid(ServerboundAcceptTeleportationPacket) 排在第 0 位 -> id=0x00。
            // 与既有 keep-alive=0x1B / client_command=0x0B / player_input=0x2A 同表校验通过。
            handleAcceptTeleport(in.readVarInt());
        }

        else if (id == 0x0A) {
            // #24: 客户端区块批次确认 (ServerboundChunkBatchReceivedPacket)。
            // 包ID 权威依据: 反编译原版 GameProtocols(混淆名 aia) 的 serverbound 注册表,
            // aim(ServerboundChunkBatchReceivedPacket) 排在第 10 位 -> id=0x0A
            // (index 0 = aid = AcceptTeleportation, 与项目既有 0x00 一致, 交叉验证成立)。
            // 原版 PlayerChunkSender(ayd).onChunkBatchReceivedByClient(float) 会用它
            // 调整每 tick 区块配额; 项目不做自适应, 只需**消费**该包, 否则 Netty 解码器
            // 之外的逻辑会把它当未知包丢弃(无副作用, 但显式处理可避免误判)。
            in.readFloat();
        }

        else if (id == 0x0B) { // Client Command (客户端请求操作)
            int action = in.readVarInt();
            if (action == 1) { // 1 = Request Stats
                StatisticsManager.sendStatsPacket(this);
            }
            if (action == 0 && this.isDead) { // 0 = Perform Respawn
                this.isDead = false;
                this.health = 20.0f;
                this.data.food = 20;
                this.data.saturation = 5.0f;
                this.data.exhaustion = 0.0f;
                this.data.airTicks = 300;
                // keepInventory=true: 复活保留经验(与死亡掉落守卫一致)
                if (!"true".equals(WorldManager.getGameRule("keepInventory"))) {
                    this.data.xpLevel = 0;
                    this.data.xpTotal = 0;
                    this.data.xpProgress = 0.0f;
                }
                this.fallDistance = 0.0f;
                this.deathDropsDone = false;
                this.invulnTicks = 0;
                this.fireTicks = 0;
                this.lastDamageAmount = 0.0f;
                this.bowChargeStart = 0L;
                // 原版死亡清空全部状态效果; 曾残留 -> 带着中毒/再生重生,
                // 且吸收心(absorption)与 health_boost 抬高的上限都不会复位。
                for (String eff : new java.util.ArrayList<>(activeEffects.keySet())) removeEffect(eff);
                this.absorption = 0.0f;
                this.maxHealth = 20.0f;
                this.shieldCooldownTicks = 0;

                // 0. 计算复活维度: 已设置复活点(主世界床/下界重生锚)则使用其维度; 否则用主世界出生点
                DimensionType respawnDim;
                if (data.respawnY != Integer.MIN_VALUE) {
                    respawnDim = DimensionType.byKey(data.respawnDimension);
                } else {
                    respawnDim = DimensionType.OVERWORLD;
                }
                // 若复活维度与死亡时所在维度不同, 需切换服务端维度实体归属
                if (this.currentDim != respawnDim) {
                    EntityManager.onPlayerChangeDimension(this);
                    this.currentDim = respawnDim;
                }
                // 重生锚消耗 1 点电荷; 耗尽则复活点失效
                if (respawnDim == DimensionType.THE_NETHER
                        && data.respawnY != Integer.MIN_VALUE) {
                    int as = WorldManager.getBlockState(respawnDim, data.respawnX, data.respawnY, data.respawnZ);
                    if ("respawn_anchor".equals(BlockStateHelper.getName(as))) {
                        String ac = BlockStateHelper.getProp(as, "charges");
                        int acv = ac == null ? 0 : Integer.parseInt(ac);
                        if (acv > 0) {
                            int ns = BlockStateHelper.withProp(as, "charges", String.valueOf(acv - 1));
                            WorldManager.setBlock(respawnDim, data.respawnX, data.respawnY, data.respawnZ, ns);
                            broadcastBlockChange(respawnDim, data.respawnX, data.respawnY, data.respawnZ, ns);
                        }
                        if (acv - 1 <= 0) data.respawnY = Integer.MIN_VALUE;
                    }
                }
                this.portalTimer = -300;
                this.portalArmed = true;   // #26: 重生后重新武装传送门

                // 1. 发送 Respawn (0x50) — CommonPlayerSpawnInfo + dataKept
                sendPacket(ctx, 0x50, pb -> {
                    pb.writeVarInt(respawnDim.registryId);
                    pb.writeString(respawnDim.key);
                    pb.writeLong(WorldManager.getSeed()); // hashedSeed
                    pb.writeByte((byte) this.gameMode); // gamemode
                    pb.writeByte((byte) -1);        // previousGamemode
                    pb.writeBoolean(false);          // isDebug
                    pb.writeBoolean(false);          // isFlat
                    pb.writeBoolean(false);          // death location present
                    pb.writeVarInt(0);               // portalCooldown
                    pb.writeVarInt(respawnDim.seaLevel); // seaLevel
                    pb.writeByte((byte) 0x00);       // dataKept = 0 (死亡重生不保留属性/元数据)
                });

                // 2. 满血复活 (update_health/set_health = 0x66; 0x67=set_held_slot —— 曾误用 0x67)
                sendPacket(ctx, 0x66, pb -> {
                    pb.writeFloat(20.0f); pb.writeVarInt(20); pb.writeFloat(5.0f);
                });

                // 2b. 重置经验
                sendExperienceUpdate();

                // 3. 传送到复活点并重新加载地形
                double rx, ry, rz;
                if (data.respawnY != Integer.MIN_VALUE) {
                    rx = data.respawnX + 0.5; rz = data.respawnZ + 0.5;
                    ry = findSafeArrivalY(respawnDim, data.respawnX, data.respawnZ);
                } else {
                    double[] sp = WorldManager.resolveWorldSpawn();
                    rx = sp[0]; rz = sp[2];
                    ry = findSafeArrivalY(respawnDim, (int) Math.floor(rx), (int) Math.floor(rz));
                }
                var respawnEvent = EVENTS.fire(new PlayerRespawnEvent(this, rx, ry, rz));
                rx = respawnEvent.getX(); ry = respawnEvent.getY(); rz = respawnEvent.getZ();
                teleportPlayer(this, rx, ry, rz);

                // 3b. 关键修复：死亡重生后必须发送 Game Event 13 (LEVEL_CHUNKS_LOAD_START)，
                // 否则客户端 ClientLevel 的 LevelLoadStatusManager 不会进入"等待玩家区块编译"状态，
                // 加载地形界面永远不会关闭。登录流程在 sendLoginPlay 末尾已发送同样的 0x26 包。
                // 包格式：writeByte(event=13) + writeFloat(param=0.0f)。
                sendPacket(ctx, 0x26, pb -> { pb.writeByte(13); pb.writeFloat(0.0f); });
                // SetTime：保证重生维度的世界时间正确（用真实 dayTime，非固定 6000，避免天空闪）
                sendPacket(ctx, 0x6F, pb -> { pb.writeLong(Main.worldAge); pb.writeLong(Main.dayTime); pb.writeBoolean(true); });
                // 【修复】重生后必须重新发送 abilities，否则客户端丢失权限等级，
                // 导致 F3+F4 游戏模式切换器显示"没有权限"（命令仍可走服务端校验）。
                sendAbilitiesUpdate();
                // 重生后向自己重发 player_info_update(UPDATE_GAMEMODE=0x04)。
                // 客户端 LocalPlayer.getPermissionLevel() 依赖此包刷新 gamemode -> 创造模式=2 -> F3+F4 可用;
                // 仅发 Respawn 包不够, 客户端 tab 列表缓存的 gamemode 未刷新会导致 hasPermissions 判定滞后。
                // #1 修复: 原版 PlayerList.broadcastAllPlayerInfo 在重生时重发完整 ADD_PLAYER 条目
                // (0x01|0x04|0x08 = ADD_PLAYER|UPDATE_GAME_MODE|UPDATE_LISTED, 含 username/properties/gamemode),
                // 仅单发 UPDATE_GAME_MODE(0x04) 客户端 tab 列表重建时权限等级判定仍可能滞后。
                final int fgm = this.gameMode;
                for (NetworkHandler h : players.values()) {
                    if (h.ctx == null || !h.ctx.channel().isActive()) continue;
                    h.sendPacket(h.ctx, 0x44, pb -> {
                        pb.writeByte(0x01 | 0x04 | 0x08);
                        pb.writeVarInt(1); pb.writeUUID(this.uuid); pb.writeString(this.username);
                        writeProfileProperties(pb, this.profileProperties);
                        pb.writeVarInt(fgm);
                        pb.writeBoolean(true);
                    });
                }
                // #1 强化: 补发 game_state(0x26 reason=3 change_game_mode) 强制客户端刷新
                // LocalPlayer 的 gamemode 缓存(F3+F4 权限判定直接读它; 重生后仅 ADD_PLAYER 可能不够)。
                sendPacket(ctx, 0x26, pb -> { pb.writeByte(3); pb.writeFloat(fgm); });

                // #1 修复: 1.21.5+ 客户端 LocalPlayer 的权限集(PermissionSet)由 declare_commands(0x10)
                // 命令树中的 restricted 节点派生; 重生时客户端会重建 LocalPlayer/权限态, 必须重发命令树,
                // 否则 F3+F4 切换器权限丢失("没有权限打开游戏模式切换器", 重进游戏才恢复)。
                sendCommandsPacket(ctx);

                // #1 修复(关键): 客户端权限等级的唯一来源是 entity_event 24+等级
                // (LocalPlayer.handleEntityEvent: eventId 24..28 -> setPermissionLevel(0..4))。
                // 登录时已发过一次(见 sendLoginPlay 的 writeByte(28)); 重生后客户端重建
                // LocalPlayer, 权限态清零且不会从 player_info_update/命令树恢复 ->
                // F3+F4 报"没有权限打开游戏模式切换器", 重进游戏才好。此处按真实 OP 等级重发。
                final int fOpLevel = Math.max(0, Math.min(4, opLevel()));
                sendPacket(ctx, 0x22, pb -> {
                    pb.writeInt(this.eid);
                    pb.writeByte((byte) (24 + fOpLevel));
                });

                // 4. 【修复】重生后需要重新加载周围的chunk数据，否则客户端会无限加载
                // ★ ctx 可能为 null（玩家已断开，或无头测试的假玩家）。原先直接 ctx.executor()
                //   会抛 NPE 并**中断整个重生流程**（坐标传送 1089 之后的收尾全部丢失），
                //   表现为"死亡后点了重生但人没动"。ctx 为空时跳过（本就无处可发）。
                if (ctx != null) {
                    ctx.executor().execute(() -> {
                        resetChunkSendQueue();
                        sendInitialChunks(ctx);
                    });
                }
            }
        }

        // ── Keep-alive ───────────────────────────────────────────────────────
        else if (id == 0x1B) {
            lastKeepaliveResponse = System.currentTimeMillis();
        }

        // ── Movement ─────────────────────────────────────────────────────────
        // Bug34: 原版在收到传送确认前**丢弃一切移动包**(见 updateAwaitingTeleport)。
        // 此前本项目只发传送包、不等确认, 客户端自视位置一旦与服务端漂移就永不收敛。
        else if (id == 0x1D) { // move_player_pos
            double rx = in.getBuffer().readDouble();
            double ry = in.getBuffer().readDouble();
            double rz = in.getBuffer().readDouble();
            this.onGround = (in.getBuffer().readByte() & 1) != 0;
            // Bug34: 拒绝非有限/越界坐标 —— 曾 NaN 直接进 x/y/z 并被存进 playerdata,
            // 客户端被传送到 NaN 后物理坏死(F5 看不见自己/无法移动/相机错位), 重进仍坏。
            receivedMovePackets++;   // 计数在丢弃之前: 用于"客户端已动= 已收到传送"的兜底
            if (awaitingTeleportPos != null) return;   // 等待确认: 丢弃移动包(对齐原版)
            if (validPlayerPos(rx, ry, rz) && this.riddenEntity == null) {
                double[] c = clampToBorder(rx, rz);
                x = c[0]; y = ry; z = c[1];
                handleMove();
            }
        }
        else if (id == 0x1E) { // move_player_pos_rot
            double rx = in.getBuffer().readDouble();
            double ry = in.getBuffer().readDouble();
            double rz = in.getBuffer().readDouble();
            float ryaw = in.getBuffer().readFloat();
            float rpitch = in.getBuffer().readFloat();
            this.onGround = (in.getBuffer().readByte() & 1) != 0;
            receivedMovePackets++;
            if (awaitingTeleportPos != null) return;   // 同上
            if (validPlayerPos(rx, ry, rz) && this.riddenEntity == null) {
                double[] c = clampToBorder(rx, rz);
                x = c[0]; y = ry; z = c[1];
                if (Float.isFinite(ryaw)) yaw = ryaw;
                if (Float.isFinite(rpitch)) pitch = rpitch;
                handleMove();
            }
        }
        else if (id == 0x1F) { // move_player_rot
            float ryaw = in.getBuffer().readFloat();
            float rpitch = in.getBuffer().readFloat();
            this.onGround = (in.getBuffer().readByte() & 1) != 0;
            receivedMovePackets++;
            if (awaitingTeleportPos != null) return;   // 同上
            if (Float.isFinite(ryaw) && Float.isFinite(rpitch)) { yaw = ryaw; pitch = rpitch; broadcastMove(); }
        }
        else if (id == 0x20) { // move_player_status_only (只报着地状态)
            this.onGround = (in.getBuffer().readByte() & 1) != 0;
        }
        else if (id == 0x2a) { // #36 player_input: 1 字节位掩码(bit0=forward bit1=backward bit2=left bit3=right bit4=jump bit5=shift/sneak bit6=sprint)
            int flags = in.getBuffer().readUnsignedByte();
            boolean forward = (flags & 1) != 0;
            boolean backward = (flags & 2) != 0;
            boolean shift = (flags & 0x20) != 0;
            // #2 修复: 1.21 下蹲(sneak)状态经 player_input 的 shift 位上报(不再有 entity_action 的
            // START_SNEAKING)。曾未同步 isSneaking -> 潜行右键箱子/熔炉时服务端仍走交互分支,
            // "下蹲无法在可右键互动方块上放物品"。此处同步并在变化时广播潜行元数据。
            if (shift != this.isSneaking) {
                setSneaking(shift);
            }
            // 滑翔中按潜行 → 停止滑翔（原版行为）。此前这条挂在 0x29 的 "STOP_SNEAKING" 分支上，
            // 但 1.21 起下蹲只走 player_input，那个分支实际被客户端用 START_SPRINTING(action=1) 触发，
            // 等于"一按疾跑就掉出滑翔"。此处挂回真正的潜行路径。
            if (shift && fallFlying) stopElytra();
            // 矿车骑乘: W 前进 / S 后退 (原版 Boat/Minecart 由 player_input 驱动;
            // 曾只靠 vehicle_move 的 yaw 点积, 玩家在车内不动视角时 throttle 恒 0 -> 无法开动)。
            if (this.riddenEntity instanceof MinecartEntity mc2) {
                if (forward) mc2.throttle = 1;
                else if (backward) mc2.throttle = -1;
                else mc2.throttle = 0;
            }
            // Shift 下车(0x2a shift 位, 兼容部分客户端不发 0x29)
            if (shift && this.riddenEntity != null) {
                dismount();
            }
        }
        else if (id == 0x21) { // vehicle_move (骑乘时客户端上报载具位置/朝向)
            double vcx = in.getBuffer().readDouble();
            double vcy = in.getBuffer().readDouble();
            double vcz = in.getBuffer().readDouble();
            float vyaw = in.getBuffer().readFloat();
            float vpitch = in.getBuffer().readFloat();
            boolean vGround = in.getBuffer().readableBytes() > 0 && in.getBuffer().readBoolean();
            if (this.riddenEntity instanceof MinecartEntity cart) {
                // Bug24 三轮: 1.21.2+ 矿车为 NewMinecartBehavior = 服务端权威, 客户端矿车
                // 位置/插值完全由专用 move_minecart(0x35) 驱动, 不消费 vehicle_move 上报位置。
                // 曾做"客户端权威" -> 服务端格子物理与客户端物理互相拉扯(坐车抖动/开不动/
                // 推车没反应)。此处只采纳朝向作为转向输入(玩家按 W 时朝最近的轨口开),
                // 坐标一律忽略, 位置由服务端 MinecartEntity.tick 每刻 0x35 广播。
                if (Double.isFinite(vcx) && Double.isFinite(vcy) && Double.isFinite(vcz)
                        && Float.isFinite(vyaw) && Float.isFinite(vpitch)) {
                    cart.lastInputYaw = vyaw;
                }
            } else if (this.riddenEntity instanceof BoatEntity boat) {
                // 原版船由驾驶者客户端控制物理并将坐标通过 vehicle_move 上报服务端。
                if (validPlayerPos(vcx, vcy, vcz) && Float.isFinite(vyaw) && Float.isFinite(vpitch)) {
                    double dx = vcx - boat.x, dy = vcy - boat.y, dz = vcz - boat.z;
                    if (dx * dx + dy * dy + dz * dz <= 100.0) {
                        boat.x = vcx;
                        boat.y = vcy;
                        boat.z = vcz;
                        boat.yaw = vyaw;
                        boat.pitch = vpitch;
                        boat.onGround = vGround;
                        boat.markClientDriven();
                        this.syncPassengerPosition(vcx, vcy + 0.5, vcz);
                    }
                }
            }
        }

        else if (id == 0x22) { // paddle_boat: boolean left, boolean right（#62）
            boolean left = in.getBuffer().readBoolean();
            boolean right = in.getBuffer().readBoolean();
            if (this.riddenEntity instanceof BoatEntity boat) {
                boat.paddleLeft = left;
                boat.paddleRight = right;
            }
        }
        else if (id == 0x31) { // seen_advancements: varint action(0=OPENED_TAB,1=CLOSED_SCREEN) [+ identifier]
            // 线格式依据：`ajp`(`ServerboundSeenAdvancementsPacket`) 的读取构造器
            //   `wx.b(ajp$a.class)` = 按 varint 序号读枚举；仅当 action == OPENED_TAB 时再 `wx.q()` 读 Identifier。
            // 原版 `ayi.a(ajp)` 只做两件事：`abb.a(...)` 计数统计 + 校验 tab 是否存在，
            // **不改变任何玩法状态** ⇒ 这里同样只解析、记录当前打开的 tab（供 /advancement 与统计用）。
            int action = in.readVarInt();
            String tab = action == 0 ? in.readString() : null;
            if (action == 0) this.openedAdvancementTab = tab;
            else this.openedAdvancementTab = null;
        }

        // ── #60 补齐的 6 个服务端 play 包（id 真值见 proto/vanilla_serverbound_play_ids.txt）──
        else if (id == 0x03) { // change_difficulty: byte difficulty（客户端难度界面）
            int d = in.getBuffer().readByte() & 0xFF;
            if (d <= 3) {
                Main.difficulty = d;
                for (NetworkHandler p : players.values()) {
                    p.sendPacket(p.ctx, 0x0A, pb -> {
                        pb.writeByte(d);
                        pb.writeBoolean(difficultyLocked);
                    });
                }
            }
        }
        else if (id == 0x1C) { // lock_difficulty: boolean locked
            difficultyLocked = in.getBuffer().readBoolean();
            for (NetworkHandler p : players.values()) {
                p.sendPacket(p.ctx, 0x0A, pb -> {
                    pb.writeByte(Main.difficulty);
                    pb.writeBoolean(difficultyLocked);
                });
            }
        }
        else if (id == 0x05) { // chat_ack: varint 待确认的聊天偏移
            in.readVarInt();
        }
        else if (id == 0x0C) { // client_tick_end: 空载荷（1.21.2+ 客户端 tick 边界通知）
            // 服务端不需要回应；显式消费即可（旧实现直接落到链尾被忽略，行为等价）
        }
        else if (id == 0x0D) { // client_information
            if (LEGACY_CLIENT_INFO) {   // 红测：复现旧行为（整条丢弃，字段全部保持默认）
                in.getBuffer().skipBytes(in.getBuffer().readableBytes());
                return;
            }
            // 【#93】原版 `awp`(ClientInformation) 的 `<init>(FriendlyByteBuf)` 逐字段（javap 确认）：
            //   readUtf(16) / readByte / readEnum(ChatVisiblity) / readBoolean /
            //   readUnsignedByte / readEnum(HumanoidArm) / readBoolean / readBoolean / readEnum(ParticleStatus)
            // ★★★ 旧实现**整条忽略** ⇒ 视距、主手、聊天可见性、皮肤部件、粒子设置全部不生效。
            String lang        = in.readString();
            int viewDist       = in.readByte();                       // 有符号 byte
            int chatVis        = in.readVarInt();                     // ChatVisiblity 枚举
            boolean chatColor  = in.readBoolean();
            int skin           = in.getBuffer().readUnsignedByte();   // 无符号 byte
            int mainHand       = in.readVarInt();                     // HumanoidArm 枚举
            boolean textFilter = in.readBoolean();
            boolean listing    = in.readBoolean();
            int particles      = in.readVarInt();                     // ParticleStatus 枚举
            if (data != null) {
                data.clientLanguage     = lang;
                // 原版 `Mth.clamp(viewDistance, 2, 32)`；0/负数视为未知
                data.clientViewDistance = viewDist <= 0 ? 0 : Math.min(32, Math.max(2, viewDist));
                data.chatVisibility     = chatVis;
                data.chatColors         = chatColor;
                data.skinParts          = skin;
                data.mainHand           = (mainHand == 0) ? 0 : 1;
                data.textFiltering      = textFilter;
                data.allowsListing      = listing;
                data.particleStatus     = particles;
            }
        }
        // ── 【#94】显式消费此前"静默落空"的 9 个包 ──────────────────────────────
        //   旧实现靠 `handlePlay` 没有 default 分支来"忽略"，行为上等价于丢弃；
        //   但那样既不能记录客户端品牌，也无法回应 ping，且审计时看不出是否处理过。
        else if (id == 0x25) { // ping_request：long time → 原样回 pong_response(0x3C)
            long time = in.getBuffer().readLong();
            final long t = time;
            sendPacket(ctx, 0x3C, pb -> pb.writeLong(t));
        }
        else if (id == 0x2C) { // pong：ServerboundPongPacket 的 `int id`（与 0x25 不是一回事）
            in.readVarInt();
        }
        else if (id == 0x15) { // custom_payload：Identifier 通道 + 余下负载
            // 原版 `aby`(ServerboundCustomPayloadPacket) = Identifier + 原始字节。
            String channel = in.readString();
            int rem = in.getBuffer().readableBytes();
            byte[] payload = new byte[Math.max(0, rem)];
            if (rem > 0) in.getBuffer().readBytes(payload);
            if ("minecraft:brand".equals(channel) && payload.length > 0) {
                try {
                    io.netty.buffer.ByteBuf tmp = io.netty.buffer.Unpooled.wrappedBuffer(payload);
                    this.clientBrand = new com.CharunCore.server.network.protocol.PacketBuffer(tmp).readString();
                } catch (Throwable ignored) {}
            }
            Server.get().getMessenger().dispatchIncoming(this, channel, payload);
        }
        else if (id == 0x02) { // bundle_item_selected：varint 槽位
            in.readVarInt();
        }
        else if (id == 0x09) { // chat_session_update：UUID + Instant + 公钥 + 签名，本项目不校验签名
            in.getBuffer().skipBytes(in.getBuffer().readableBytes());
        }
        else if (id == 0x0F) { // configuration_acknowledged：空载荷
        }
        else if (id == 0x14) { // cookie_response：Identifier + Optional<byte[]>
            in.getBuffer().skipBytes(in.getBuffer().readableBytes());
        }
        else if (id == 0x16) { // debug_subscription_request：标识符列表
            in.getBuffer().skipBytes(in.getBuffer().readableBytes());
        }
        else if (id == 0x30) { // resource_pack：UUID(16B) + Action varint（本项目不发资源包）
            in.getBuffer().skipBytes(16);
            in.readVarInt();
        }
        else if (id == 0x13) { // container_slot_state_changed: varint slotId, varint containerId, bool newState
            in.readVarInt();
            in.readVarInt();
            in.getBuffer().readBoolean();
        }
        else if (id == 0x2B) { // player_loaded: 空载荷（客户端"加载地形"完成）
            this.playerLoaded = true;
        }

        // ── CHAT / COMMANDS ──────────────────────────────────────────────────
        else if (id == 0x06) { // Chat Command (客户端发送 / 指令)
                String cmd = in.readString();
                handleCommand(ctx, cmd);
        }
        else if (id == 0x07) { // chat_command_signed（1.21 聊天签名变体）
            // `aij`(ServerboundChatCommandSignedPacket) 反编译：
            //   this(readUtf(), readInstant(), readLong(), new ek(buf), new yp.b(buf))
            //   = command, timestamp, salt, ArgumentSignatures, LastSeenMessages.Ack
            // ★ **命令串是第一个字段**；签名与"已见消息回执"本项目不校验（离线/无签名服务器），
            //   读完命令后直接丢弃剩余字节即可，不需要逐字段解析。
            //   ★ 若客户端启用了聊天签名（服务端 enforce-secure-profile=true），
            //     指令会走**这条包**而不是 0x06 —— 不处理它 = 所有指令静默失效。
            String cmd = in.readString();
            if (in.getBuffer().readableBytes() > 0) {
                in.getBuffer().skipBytes(in.getBuffer().readableBytes());
            }
            handleCommand(ctx, cmd);
        }
        else if (id == 0x08) {
            String rawMsg = in.readString();
            Long mutedUntil = MUTED_UNTIL.get(this.uuid);
            if (mutedUntil != null) {
                if (System.currentTimeMillis() < mutedUntil) {
                    sendFeedback("你已被禁言, 剩余 " + ((mutedUntil - System.currentTimeMillis()) / 60000 + 1) + " 分钟", "red");
                    return;
                }
                MUTED_UNTIL.remove(this.uuid);
            }
            var chatEvent = EVENTS.fire(new PlayerChatEvent(this, rawMsg));
            if (chatEvent.isCancelled()) return;
            System.out.println("[聊天] <" + username + "> " + chatEvent.getMessage());
            // 使用 profileless_chat (0x21) 发送真正的玩家消息
            broadcastPlayerMessage(chatEvent.getMessage());
        }

        // ── CHANGE GAME MODE (F3+F4) ────────────────────────────────────────
        else if (id == 0x04) { // change_game_mode (serverbound, F3+F4 客户端发起)
            // 权限校验(P2-5): 仅 OP 可切换; 未配置 OP 时保持开放(见 isOp)
            if (!isOp()) {
                sendFeedback("权限不足: 需要 OP 才能切换游戏模式", "red");
                return;
            }
            int mode = in.readVarInt();
            if (mode < 0 || mode > 3) return;
            var gmEvent = EVENTS.fire(new PlayerGameModeChangeEvent(this, this.gameMode, mode));
            if (gmEvent.isCancelled()) return;
            mode = gmEvent.getNewGameMode();
            if (mode < 0 || mode > 3) return;
            final int finalMode = mode;
            int oldMode = this.gameMode;
            allowFlight = (mode == 1 || mode == 3);
            // Change Game State reason 3 = change game mode
            sendPacket(ctx, 0x26, pb -> { pb.writeByte(3); pb.writeFloat(finalMode); });
            // Update tab-list game mode (PlayerInfoUpdate UPDATE_GAME_MODE)
            for (NetworkHandler h : players.values()) {
                if (h.ctx == null) continue;
                h.sendPacket(h.ctx, 0x44, pb -> {
                    pb.writeByte(0x04);
                    pb.writeVarInt(1);
                    pb.writeUUID(this.uuid);
                    pb.writeVarInt(finalMode);
                });
            }
            this.gameMode = mode;
            syncEntityVisibilityToOthers(oldMode);
            sendAbilitiesUpdate();
            String[] names = {"survival", "creative", "adventure", "spectator"};
            broadcastSystemMessage("[服务器] " + username + " 的游戏模式已改为 " + names[finalMode], "gray");
        }

        // ── INTERACTION ──────────────────────────────────────────────────────
        else if (id == 0x19) { // Interact（★ 1.21.11 的 id = 0x19，不是 0x3E！）
            int targetEid = in.readVarInt();
            int type = in.readVarInt();
            if (type == 2) { in.getBuffer().skipBytes(12); }
            int interactHand = (type == 0 || type == 2) ? in.readVarInt() : 0;
            // 原版 `Player.isSecondaryUseActive()`（潜行右键）；原先读掉就丢，
            // 导致"拴绳解开不了""坐骑箱子打不开"（二者都靠这个标志）。
            boolean secondary = in.getBuffer().readBoolean();

            if (type == 1) { // 发生攻击
                // 已死亡玩家不能攻击
                if (this.isDead) return;

                // 攻击矿车 → 破坏并掉落物品(TNT 矿车则引爆)
                Entity atkT = EntityManager.resolveInteractTarget(targetEid);
                if (atkT instanceof MinecartEntity mcart) {
                    mcart.breakCart();
                    return;
                }
                // ★【#62】左键一下打掉船，掉回船物品
                if (atkT instanceof BoatEntity boat) {
                    boat.breakBoat();
                    return;
                }
                // 物品展示框: 原版左键先弹出框内物品(保留空框), 空框左键才打掉框本身
                if (atkT instanceof ItemFrameEntity frame) {
                    if (frame.fixed) return;
                    if (frame.itemId > 0) {
                        if (gameMode != 1) {
                            EntityManager.spawnItemDrop(frame.x, frame.y, frame.z,
                                frame.itemId, frame.itemCount, frame.itemMeta());
                        }
                        frame.frameRotation = 0;
                        frame.setItem(0, 0);
                        sendSoundAt("minecraft:entity.item_frame.remove_item",
                            frame.x, frame.y, frame.z, 1.0f, 1.0f);
                    } else {
                        if (gameMode == 1) {
                            frame.remove();
                        } else {
                            frame.dropWithFrame();
                        }
                        sendSoundAt("minecraft:entity.item_frame.break",
                            frame.x, frame.y, frame.z, 1.0f, 1.0f);
                    }
                    return;
                }

                boolean hitPlayer = false;
                for (NetworkHandler target : players.values()) {
                    if (target.eid == targetEid) {
                        hitPlayer = true;
                        // 创造/旁观模式免疫伤害，已死亡也不能被攻击
                        if (target.gameMode == 1 || target.gameMode == 3 || target.isDead) break;
                        // 原版攻击范围约 3 格 —— 防隔墙/隔远打人
                        double adx = target.x - this.x;
                        double ady = target.y - this.y;
                        double adz = target.z - this.z;
                        if (adx * adx + ady * ady + adz * adz > 3.5 * 3.5) break;

                        // 【现代 PvP 冷却】与打怪攻击同源: 武器伤害 + 二次蓄力公式 + 附魔 + 击退
                        long now = System.currentTimeMillis();
                        long elapsed = now - this.lastAttackTime;
                        int weaponId = data.inventoryIds[36 + heldItemSlot];
                        String weaponName = weaponId > 0
                            ? BlockManager.itemIdToName(weaponId) : null;
                        float cooldownMs = getAttackCooldownMs(weaponName);
                        float progress = Math.min(1.0f, elapsed / cooldownMs);

                        // 暴击判定：需接近满蓄力(>0.9)、未着地、正在下落、未疾跑(原版)
                        // 曾漏掉蓄力门限 -> 连点 0 蓄力也每次暴击，PVP 伤害翻倍失真
                        boolean isCrit = progress > 0.9f && !this.onGround
                            && this.y < this.lastY && !this.sprinting;
                        float baseDamage = getAttackDamage(weaponName);
                        float damage = baseDamage * (0.2f + progress * progress * 0.8f); // 二次蓄力
                        int heldSlot = 36 + heldItemSlot;
                        int sharpness = data.getSlotEnchant(heldSlot,
                            BlockManager.getEnchantId("sharpness"));
                        if (sharpness > 0) damage += (float) sharpness * 0.5f + 0.5f;
                        damage += effectMeleeBonus();
                        if (damage < 0.0f) damage = 0.0f;
                        int fireAspect = data.getSlotEnchant(heldSlot,
                            BlockManager.getEnchantId("fire_aspect"));
                        // 重锤: 密度(下落加伤)/破甲/风爆
                        MaceBonus mb = computeMaceBonus(heldSlot, weaponName, this.fallDistance, totalArmorPoints(target));
                        damage += mb.dmg;
                        if (isCrit) damage *= 1.5f;
                        this.lastAttackTime = now;

                        // 受伤动画 + 伤害事件 (视觉)
                        float hitYaw = (float) Math.toDegrees(Math.atan2(
                            this.x - target.x, target.z - this.z));
                        for (NetworkHandler p : players.values()) {
                            if (p.ctx == null) continue;
                            p.sendPacket(p.ctx, 0x22, pb -> {
                                pb.writeInt(target.eid);
                                pb.writeByte(2); // Entity Status 2 = hurt (triggers hit flash)
                            });
                        }
                        for (NetworkHandler p : players.values()) {
                            if (p.ctx == null) continue;
                            p.sendPacket(p.ctx, 0x19, pb -> {
                                pb.writeVarInt(target.eid);
                                pb.writeVarInt(0); // sourceTypeId (generic)
                                pb.writeVarInt(this.eid + 1); // sourceCauseId (optional-entity-id encoding: id+1)
                                pb.writeVarInt(this.eid + 1); // sourceDirectId
                                pb.writeBoolean(false); // no source position
                            });
                        }
                        if (isCrit) {
                            broadcastAnimation(target.eid, 4);
                        }

                        // 盾牌格挡 + 护甲减伤 统一结算 (damagePlayer 内已含护甲/格挡/血量同步/死亡)
                        boolean blocked = target.shieldWillBlock(this.x, this.z, "player");
                        // 斧头破盾: 原版被格挡的斧击让盾牌进入 100 tick(5 秒)冷却
                        if (blocked && weaponName != null && weaponName.endsWith("_axe")) {
                            target.shieldCooldownTicks = 100;
                        }
                        boolean wasDead = target.isDead;
                        target.lastKillerName = this.username;
                        target.lastKillerTick = Main.worldAge;
                        // 【#104】原版 `Player.canHarmPlayer`：同队且 `allowFriendlyFire=false` 时
                        // **不造成伤害**（挥击动画/音效照常，只是不结算）。
                        if (com.CharunCore.server.world.TeamManager
                                .allowFriendlyFire(this.username, target.username)) {
                            target.damagePlayer(damage, "player", this.x, this.z);
                        }
                        // 火焰附加: 曾只在 attackMob 生效, PVP 火剑不点火
                        if (fireAspect > 0 && !target.isDead) target.ignite(80 * fireAspect);
                        if (isCrit) sendSoundAt("minecraft:entity.player.attack.crit",
                            target.x, target.y, target.z, 1.0f, 1.0f);
                        if (this.gameMode == 0) {
                            addExhaustion(0.1f);
                            damageHeldItem(36 + heldItemSlot,
                                weaponName != null
                                    && (weaponName.endsWith("_sword") || weaponName.endsWith("_axe")) ? 1 : 2);
                        }
                        if (target.isDead && !wasDead) {
                            broadcastSystemMessage("§c☠ §7" + target.username + " 被 " + this.username + " 击败了", "white");
                        }

                        // PVP 击退(与打怪一致): 疾跑 0.8, 否则 0.4; 击退附魔加成
                        int knockbackLvl = data.getSlotEnchant(36 + heldItemSlot,
                            BlockManager.getEnchantId("knockback"));
                        double pdx = target.x - this.x;
                        double pdz = target.z - this.z;
                        double ph = Math.sqrt(pdx * pdx + pdz * pdz);
                        if (ph > 0.001 && !target.isDead) {
                            double kb = this.sprinting ? 0.8 : 0.4;
                            if (knockbackLvl > 0) kb += 0.5 * knockbackLvl;
                            kb += mb.kb;
                            target.knockback(pdx / ph * kb, pdz / ph * kb, 0.25 + mb.kbUp);
                        }
                        break;
                    }
                }
                // 目标不是在线玩家 → 按生物处理（僵尸/骷髅/末影龙部件…）
                if (!hitPlayer) attackMob(targetEid);
            }
            else if (type == 0 || type == 2) { // 与实体交互(右键使用物品于实体)
                Entity t = EntityManager.resolveInteractTarget(targetEid);
                // 右键矿车 → 骑乘(若当前未骑乘)
                if (t instanceof MinecartEntity cart) {
                    if (this.riddenEntity == null) tryMount(cart);
                    return;
                }
                // ★【#62】右键上船
                if (t instanceof BoatEntity boat) {
                    if (this.riddenEntity == null) tryMountBoat(boat);
                    return;
                }
                // 右键展示框(忽略 type=2 INTERACT_AT 防双触发):
                // 框内已有物品 → 任意手(含空手)旋转 +1(原版 ItemFrame.interact);
                // 空框 + 手持物品 → 放入 1 个。固定框(fixed)不可改动。
                if (t instanceof ItemFrameEntity frame) {
                    if (type == 2) return;
                    if (frame.fixed) return;
                    if (frame.itemId > 0) {
                        if (interactHand != 0) return;
                        frame.frameRotation = (frame.frameRotation + 1) % 8;
                        frame.syncItemMetadata();
                        sendSoundAt("minecraft:entity.item_frame.rotate_item",
                            frame.x, frame.y, frame.z, 1.0f, 1.0f);
                        return;
                    }
                    int fSlot = interactHand == 1 ? 45 : (36 + heldItemSlot);
                    int fHeld = data.inventoryIds[fSlot];
                    if (fHeld <= 0) return;
                    // 放入: 组件从手持槽快照(附魔/改名/书页随物品进框)
                    frame.setItem(fHeld, 1, playerSlotMeta(fSlot));
                    sendSoundAt("minecraft:entity.item_frame.add_item",
                        frame.x, frame.y, frame.z, 1.0f, 1.0f);
                    if (gameMode == 0 || gameMode == 2) {
                        data.inventoryCounts[fSlot]--;
                        if (data.inventoryCounts[fSlot] <= 0) {
                            data.inventoryIds[fSlot] = 0;
                            data.inventoryCounts[fSlot] = 0;
                            writePlayerSlotMeta(fSlot, null);
                        }
                        sendSlotUpdate(0, fSlot);
                    }
                    return;
                }
                if (t instanceof MobEntity mob) {
                    // ★★★【2026-10-22 致命修复】生物交互的**唯一入口**。
                    //   原先这批逻辑内联在这里，而另一批交互（骑乘/驯服/拴绳/装箱/
                    //   命名牌/猪灵/铁傀儡/雪傀儡…）被挂到了 `id == 0x3E` ——
                    //   **1.21.11 根本没有这个包**：`interact` 的真实 id 由
                    //   「`aia`(GameProtocols) 服务端 play 列表注册顺序」枚举得 **25 = 0x19**
                    //   （双锚点校验：`ahz.bH` container_close = 18 = 0x12、
                    //    `ahz.bM` interact = 25 = 0x19）。⇒ 0x3E 那条 else-if
                    //   **永远不会匹配**，实机里那批功能全部无响应。
                    handleMobInteract(mob, secondary);
                }
                return;
            }
        }

        // ── ARM SWING ────────────────────────────────────────────────────────
        else if (id == 0x3C) { // arm_animation (serverbound)
            int hand = in.readVarInt(); // 0 = main hand, 1 = off hand
            int animId = (hand == 0) ? 0 : 3; // 0=swing main, 3=swing off
            EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerAnimationEvent(this));
            broadcastAnimation(this.eid, animId);
            this.isBlocking = false;
        }

        // ── TAB COMPLETE ─────────────────────────────────────────────────────
        else if (id == 0x0E) { // tab_complete (serverbound)
            int transactionId = in.readVarInt();
            String text = in.readString();

            java.util.List<String> matches = getTabCompletions(text);
            int start = text.lastIndexOf(' ') + 1;
            int length = text.length() - start;

            sendPacket(ctx, 0x0F, pb -> {
                pb.writeVarInt(transactionId);
                pb.writeVarInt(start);
                pb.writeVarInt(length);
                pb.writeVarInt(matches.size());
                for (String match : matches) {
                    pb.writeString(match);
                    pb.writeBoolean(false); // no tooltip
                }
            });
        }


        // ── ENTITY ACTION (0x29) ─────────────────────────────────────────────
        // ★ 1.21 起本包的 Action 枚举**被重排过**：旧版前两项 PRESS_SHIFT_KEY / RELEASE_SHIFT_KEY
        //   已被删除（下蹲改由 player_input(0x2a) 的 shift 位上报表），后面的项整体前移。
        //   权威顺序取自**反编译** `ServerboundPlayerCommandPacket$Action`（混淆名 `ajj$a`，
        //   共 7 个常量，ordinal 即协议值，已用 cfr 核对 `$VALUES` 声明序）：
        //     0=STOP_SLEEPING  1=START_SPRINTING  2=STOP_SPRINTING
        //     3=START_RIDING_JUMP  4=STOP_RIDING_JUMP  5=OPEN_INVENTORY  6=START_FALL_FLYING
        //
        //   【#18 根因】旧代码按**旧版编号**判断（3=开始疾跑 / 4=停止疾跑 / 0=开始潜行 / 1=停止潜行）。
        //   于是客户端"开始疾跑"发来的 action=1 被当成**停止潜行**，而 3/4 其实是骑乘跳跃 ——
        //   `sprinting` **永远为 false**。后果：疾跑疲劳(0.1/格)从不结算，只剩步行(0.01/格)，
        //   5 点饱和度要走上千格才掉 1 格食物，实测表现就是"玩家不掉饱食度"；
        //   连带疾跑击退(0.8 vs 0.4)与疾跑暴击判定一并失效。
        //   同时 action=0(STOP_SLEEPING) 被误当作"开始潜行 + 下马"，会误踢骑乘中的玩家。
        else if (id == 0x29) {
            in.readVarInt();       // entity id (always self, can ignore)
            int action = in.readVarInt();
            in.readVarInt();       // mount jump height (unused)
            switch (action) {
                case 0 -> stopSleeping();   // STOP_SLEEPING: 原版 Player.stopSleeping
                case 1 -> { EVENTS.fire(new PlayerToggleSprintEvent(this, true));  sprinting = true; }
                case 2 -> { EVENTS.fire(new PlayerToggleSprintEvent(this, false)); sprinting = false; }
                case 3, 4 -> { /* START/STOP_RIDING_JUMP: 原版给坐骑蓄力/触发跳跃，客户端自行驱动 */ }
                case 5 -> { /* OPEN_INVENTORY: 原版 no-op（背包界面由客户端自管） */ }
                case 6 -> {                     // START_FALL_FLYING
                    if (!fallFlying && !flying && !sleeping && hasElytraEquipped() && !onGround
                            && effectLevel("levitation") < 0 && hasUsableElytraDurability()) {
                        var flightEvent = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerToggleFlightEvent(this, true));
                        if (!flightEvent.isCancelled()) {
                            fallFlying = true;
                            elytraFlightTicks = 0;
                            broadcastElytra(true);
                        }
                    }
                }
                default -> { }
            }
        }

        // ── SET CARRIED ITEM (hotbar scroll) ─────────────────────────────────
        // ❓VERIFY: scroll hotbar, watch logs for correct ID
        else if (id == 0x34) { // held_item_slot (serverbound)
            short newSlot = in.getBuffer().readShort();
            if (newSlot >= 0 && newSlot <= 8 && newSlot != heldItemSlot) {
                var heldEvent = EVENTS.fire(new PlayerItemHeldEvent(
                        this, heldItemSlot, newSlot));
                if (!heldEvent.isCancelled()) {
                    heldItemSlot = newSlot;
                }
            }
            broadcastEquipment(); // ← 新增：切换快捷栏后立即广播装备给其他玩家
            //System.out.println("[游戏] " + username + " 切换到快捷栏槽 " + heldItemSlot);
        }

        // ── PLAYER ACTION (digging) ──────────────────────────────────────────
        else if (id == 0x27) { // player_abilities（客户端回报飞行状态）
            // `ajh`(ServerboundPlayerAbilitiesPacket) 反编译：
            //   byte $$1 = readByte(); this.c = ($$1 & 2) != 0;   // bit1 = FLYING
            // 旧实现**完全没有这个分支** ⇒ `flying` 字段永远是 false，
            // 且注释写成"abilities 0x02"（0x02 在 play 协议是 animate）。
            int flags = in.getBuffer().readByte();
            this.flying = (flags & 2) != 0;
            if (this.flying && this.fallFlying) stopElytra();
        }
        else if (id == 0x23) { // pick_item_from_block（创造模式中键取方块）
            // `aje`：`aao.a(is.b, pos, aam.b, includeData)` = BlockPos + boolean
            int[] pk = in.readPosition();
            boolean includeData = in.getBuffer().readByte() != 0;
            handlePickItemFromBlock(pk[0], pk[1], pk[2], includeData);
        }
        else if (id == 0x24) { // pick_item_from_entity（创造模式中键取生物）
            int eid = in.readVarInt();
            in.getBuffer().readByte();                 // includeData
            handlePickItemFromEntity(eid);
        }
        else if (id == 0x28) {
            int status = in.readVarInt();
            int[] pos  = in.readPosition();
            in.readByte();               // face
            int sequence = in.readVarInt();

            // #56 诊断: 下界/末地无法破坏方块 —— 临时追踪服务端视角
            // #8: 即便只有非主世界触发，连续挖掘时仍是每方块一次同步 println，改由开关控制。
            if (DEBUG_INTERACT && this.currentDim != DimensionType.OVERWORLD) {
                int dbgState = WorldManager.getBlockState(this.currentDim, pos[0], pos[1], pos[2]);
                System.out.println("[挖掘诊断] dim=" + this.currentDim.key + " status=" + status
                    + " pos=" + pos[0] + "," + pos[1] + "," + pos[2]
                    + " state=" + dbgState + "/" + BlockStateHelper.getName(dbgState)
                    + " gameMode=" + gameMode);
            }

            // 1. 必须回复 Acknowledge Block Change（否则客户端预测永远不被清除）
            //    ❓ 0x04 = block_changed_ack，通过日志验证
            final int seq = sequence;
            sendPacket(ctx, 0x04, pb -> pb.writeVarInt(seq));

            // 原版 hardness=-1 的方块(基岩/下界传送门/末地传送门框架/命令方块/屏障)生存模式绝对挖不掉。
            // 曾用 hardness<=0 一律按"瞬破方块"处理 -> 基岩和传送门被秒破, 末地/下界可被玩家拆穿。
            if (gameMode == 0 && (status == 0 || status == 2)) {
                int guardState = WorldManager.getBlockState(this.currentDim, pos[0], pos[1], pos[2]);
                String guardName = BlockStateHelper.getName(guardState);
                if (BlockManager.isUnbreakable(guardName)) {
                    clearDigProgress();
                    sendPacket(ctx, 0x08, pb -> {
                        pb.writePosition(pos[0], pos[1], pos[2]);
                        pb.writeVarInt(guardState);
                    });
                    return;
                }
            }

            // 1.5 ★【#200】龙蛋：**左键"开始挖"的瞬间就瞬移**（原版 `DragonEggBlock.attack`
            //   → teleport，不是等挖完）。旧实现只在"真的破坏"时拦截，而龙蛋硬度 3 秒，
            //   玩家轻轻敲一下根本走不到完成 ⇒ 实机"手敲龙蛋不会瞬移"。
            if (gameMode != 1 && (status == 0 || status == 2)
                    && tryDragonEggAttack(pos[0], pos[1], pos[2])) {
                clearDigProgress();
                return;
            }

            // 2. status=0 创造/瞬间挖掘；status=2 生存挖掘完成
            if (status == 2 || (status == 0 && gameMode == 1)) {
                // ── 反作弊: 生存模式校验挖掘耗时, 拒绝瞬破 ──
                if (status == 2 && gameMode == 0) {
                    String bName = BlockStateHelper.getName(
                        WorldManager.getBlockState(this.currentDim, pos[0], pos[1], pos[2]));
                    float reqSec = BlockManager.getBreakSecondsBestCase(bName);
                    if (reqSec > 0.0f) {
                        String dkey = pos[0] + "," + pos[1] + "," + pos[2];
                    Long start = digStarts.remove(dkey);
                    if (start == null) {
                        clearDigProgress(); // Bug59: 被拒也要清其他玩家看到的裂纹
                        return; // 无开始记录且非瞬破方块 → 拒绝
                    }
                    long elapsed = System.currentTimeMillis() - start;
                    if (elapsed < (long) (reqSec * 1000.0f * 0.5f)) {
                        clearDigProgress(); // Bug59: 被拒也要清其他玩家看到的裂纹
                        return; // 挖掘过快 → 判定作弊, 不破坏
                    }
                    }
                }
                breakBlockAt(pos[0], pos[1], pos[2]);
                // Bug59: 挖掘完成/被拒 -> 其他玩家的裂纹消失
                clearDigProgress();
            }
            else if (status == 0 && gameMode == 0) {
                // #2 修复: 原版客户端挖「瞬破方块」(硬度 0, 如火把/红石粉/中继器/花/草) 时
                // 只发 START_DIGGING(status=0), 不会再发 FINISH_DIGGING(status=2)。
                // 服务端必须在 status=0 时检查目标硬度: 若为瞬破方块则立即执行破坏,
                // 否则才登记挖掘开始计时等 status=2 完成。
                int pre0 = WorldManager.getBlockState(this.currentDim, pos[0], pos[1], pos[2]);
                String bName0 = BlockStateHelper.getName(pre0);
                float reqSec0 = BlockManager.getBreakSecondsBestCase(bName0);
                if (reqSec0 <= 0.0f && pre0 != 0) {
                    breakBlockAt(pos[0], pos[1], pos[2]);
                } else {
                    digStarts.put(pos[0] + "," + pos[1] + "," + pos[2], System.currentTimeMillis());
                    broadcastBlockBreakProgress(this.currentDim, this.eid, pos[0], pos[1], pos[2], 0);
                    // Bug59: 记录进行中的生存挖掘, tickSurvival 按 elapsed/总时长 广播裂纹阶段
                    digProgressX = pos[0]; digProgressY = pos[1]; digProgressZ = pos[2];
                    digProgressStart = System.currentTimeMillis();
                    // Bug59: 用真实工具耗时而非 best-case, 否则裂纹阶段对不上、中途消失
                    digProgressDurMs = Math.max(50.0f,
                        BlockManager.getBreakSeconds(bName0, data.inventoryIds[36 + heldItemSlot],
                                data.getSlotEnchant(36 + heldItemSlot,
                                    BlockManager.getEnchantId("efficiency")),
                                // 【#84b】水下（无水下速掘）/ 悬空 各 ×0.2（原版 `f /= 5`）
                                isEyeInWater(),
                                this.onGround,
                                data.getSlotEnchant(36 + heldItemSlot,
                                    BlockManager.getEnchantId("aqua_affinity")) > 0)
                            * 1000.0f / miningSpeedMultiplier());
                    digProgressStage = 0;
                }
            }
            // status=3 DROP_ALL_ITEMS (Ctrl+Q, 丢整组), status=4 DROP_ITEM (Q, 丢一个)
            else if (status == 3 || status == 4) {
                int slot = 36 + heldItemSlot;
                if (data.inventoryCounts[slot] > 0) {
                    int itemId = data.inventoryIds[slot];
                    ItemMeta dm = playerSlotMeta(slot);
                    int count = (status == 3 || !dm.isEmpty()) ? data.inventoryCounts[slot] : 1;
                    data.inventoryCounts[slot] -= count;
                    if (data.inventoryCounts[slot] <= 0) {
                        data.inventoryCounts[slot] = 0;
                        data.inventoryIds[slot] = 0;
                        writePlayerSlotMeta(slot, null);
                    }
                    sendInventoryUpdate();
                    // Bug4/33: Q 键丢弃携带组件
                    dropItemInFront(itemId, count, dm);
                }
            }
            else if (status == 5) { // RELEASE_USE_ITEM (松开弓/盾/弩/三叉戟)
                releaseBow();
                releaseCrossbow();
                releaseTrident();
                this.isBlocking = false;
                // Bug52: 提前松手取消进食/饮用
                eatingFinishAt = 0L;
                eatingSlot = -1;
                eatingMode = 0;
                setUsingItem(false);
            }
            else if (status == 6) { // SWAP_ITEM_WITH_OFFHAND
                int main = 36 + heldItemSlot;
                var curMain = com.CharunCore.server.plugin.api.ItemStackBuilder.fromPlayerSlot(data, main);
                var curOff = com.CharunCore.server.plugin.api.ItemStackBuilder.fromPlayerSlot(data, 45);
                var swapEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerSwapHandItemsEvent(
                        this, curMain, curOff));
                if (swapEvt.isCancelled()) {
                    sendInventoryUpdate();
                    return;
                }
                if (swapEvt.getMainHandItem() != curMain || swapEvt.getOffHandItem() != curOff) {
                    com.CharunCore.server.plugin.api.ItemStackBuilder.writeToPlayerSlot(
                            data, main, swapEvt.getOffHandItem() != null ? swapEvt.getOffHandItem() : new com.CharunCore.server.plugin.api.ItemStack(0, 0));
                    com.CharunCore.server.plugin.api.ItemStackBuilder.writeToPlayerSlot(
                            data, 45, swapEvt.getMainHandItem() != null ? swapEvt.getMainHandItem() : new com.CharunCore.server.plugin.api.ItemStack(0, 0));
                } else {
                    int tmpId = data.inventoryIds[main];
                    int tmpCt = data.inventoryCounts[main];
                    ItemMeta tmpMeta = playerSlotMeta(main);
                    ItemMeta offMeta = playerSlotMeta(45);
                    data.inventoryIds[main] = data.inventoryIds[45];
                    data.inventoryCounts[main] = data.inventoryCounts[45];
                    writePlayerSlotMeta(main, offMeta);
                    data.inventoryIds[45] = tmpId;
                    data.inventoryCounts[45] = tmpCt;
                    writePlayerSlotMeta(45, tmpMeta);
                }
                sendInventoryUpdate();
            }
            // status=1 = 取消挖掘 → 清理挖掘计时
            if (status == 1) {
                digStarts.remove(pos[0] + "," + pos[1] + "," + pos[2]);
                // Bug59: 取消挖掘 → 通知其他玩家移除裂纹(stage -1)
                if (digProgressDurMs > 0.0f) {
                    clearDigProgress();
                }
            }
            // status=1 = 取消挖掘 → 什么都不做，客户端已收到 ack 会自动复原
        }

        // ── BLOCK PLACEMENT ──────────────────────────────────────────────────
        else if (id == 0x3F) { // use_item_on
            int hand     = in.readVarInt();
            // 【#93】按包里的 hand 选槽：0=主手(36+选中快捷栏) / 1=副手(45)。
            //   ★★★ 旧实现读了 hand 却**直接丢弃**，永远用主手 ⇒ 副手右键（放方块/吃/盾/穿甲）
            //   全部作用到主手物品上，副手物品形同虚设。
            final int useSlot = (LEGACY_CLIENT_INFO || hand != 1) ? 36 + heldItemSlot : 45;
            int[] pos    = in.readPosition();
            int face     = in.readVarInt();
            // BlockHitResult 尾部: cursor xyz(3×float=12) + insideBlock(bool) + worldBorderHit(bool) = 14 字节
            in.getBuffer().skipBytes(14);
            int sequence = in.readVarInt();

            // 【修复】acknowledge_player_digging (0x04) 必须最先发送，清除客户端预测
            final int sq = sequence;
            sendPacket(ctx, 0x04, pb -> pb.writeVarInt(sq));

            // 模式守卫 (P2-1): 旁观完全不可与世界交互; 冒险不可放置/交互
            // (组件系统未存 CanPlaceOn, 先一律拦截, 与原版"冒险仅可放带 CanPlaceOn 物品"最接近的可行实现)
            if (this.gameMode == 3 || this.gameMode == 2) return;

            int targetStateId = WorldManager.getBlockState(this.currentDim,pos[0], pos[1], pos[2]);
            int heldItemId    = data.inventoryIds[useSlot];
            String heldName   = BlockManager.itemIdToName(heldItemId); // 需要在 BlockManager 新增
            var interactEvent = EVENTS.fire(new PlayerInteractEvent(
                    this, PlayerInteractEvent.Action.RIGHT_CLICK,
                    pos[0], pos[1], pos[2], targetStateId, heldItemId));
            if (interactEvent.isCancelled()) return;
            // ── 特殊物品优先 ──────────────────────────────

            // 打火石：在目标面放置火
            if ("flint_and_steel".equals(heldName)) {
                String clickedName = BlockStateHelper.getName(targetStateId);
                int[] fp = faceOffset(pos, face);
                // #23: 原版在**火被放下时**检查门框（BaseFireBlock#onPlace），并不要求
                // "右键点到的方块是黑曜石" —— 只要火落在门框内部就该点燃。
                // 曾把判据写成"点到黑曜石"，于是火从旁边的木板烧进来时门不会被激活。
                if (tryIgniteNetherPortal(fp[0], fp[1], fp[2])) return;
                // 打火石点燃 TNT: 激活为 TNT 实体(80 刻引信)
                if ("tnt".equals(clickedName)) {
                    RedstoneEngine.primeTnt(this.currentDim, pos[0], pos[1], pos[2], 80);
                    if (gameMode == 0) {
                        int fSlot = useSlot;
                        data.inventoryDamage[fSlot] += 1;
                        if (data.inventoryDamage[fSlot] >= 64) {
                            data.inventoryIds[fSlot] = 0;
                            data.inventoryCounts[fSlot] = 0;
                        }
                        sendSlotUpdate(0, fSlot);
                    }
                    return;
                }
                int existingBlock = WorldManager.getBlockState(this.currentDim,fp[0], fp[1], fp[2]);
                // #45/#27 修复: 火必须有支撑面(点击的方块面), 不能隔空放。
                // 曾只判 existingBlock==0 -> 点向非实心方块/空中的面也放火(隔空放 -> 立刻碎成掉落物)。
                // ★★★【#172】点火判据 = "实心方块 **或 可燃方块**"。
                //   旧实现只认 `isSolidOpaque`，而树叶/羊毛/木板等可燃方块并不算 solidOpaque
                //   ⇒ 实机"无法点燃树叶和其他可点燃的方块"（点了完全没反应）。
                //   原版 `BaseFireBlock.canBePlacedAt` 只要"目标格是空气 + 该面能支撑火焰"，
                //   而**可燃方块本身就是合法支撑**。（打火石与火焰弹两处都要改）
                String clickedTarget = BlockStateHelper.getName(targetStateId);
                boolean canHoldFire = targetStateId != 0
                    && (BlockStateHelper.isSolidOpaque(targetStateId)
                        || com.CharunCore.server.world.FluidEngine.isFlammableBlock(clickedTarget));
                if (existingBlock == 0 && face >= 0 && face <= 5 && canHoldFire) {
                    var igniteEvent = EVENTS.fire(new com.CharunCore.server.plugin.event.events.BlockIgniteEvent(fp[0], fp[1], fp[2]));
                    if (igniteEvent.isCancelled()) return;
                    int fireState = com.CharunCore.server.world.FluidEngine.fireStateAt(this.currentDim, fp[0], fp[1], fp[2], 0);
                    WorldManager.setBlock(this.currentDim,fp[0], fp[1], fp[2], fireState);
                    broadcastBlockChange(this.currentDim, fp[0], fp[1], fp[2], fireState);
                    FluidEngine.scheduleFireTick(this.currentDim, fp[0], fp[1], fp[2], fireState);
                }
                return;
            }

            // ★★★【#171】锄地（原版 `HoeItem.useOn`）—— 旧实现**完全没有这个分支**，
            //   实机"无法锄地"：拿着锄头右键草地/泥土毫无反应。
            //   原版映射：grass_block/dirt/coarse_dirt/dirt_path → farmland；
            //            rooted_dirt/podzol/mycelium → dirt；crimson/warped_nylium → netherrack。
            //   前置条件：被点方块**上方是空气**（否则会把人/方块埋进耕地）。
            if (heldName != null && heldName.endsWith("_hoe")) {
                if (tillSoil(pos[0], pos[1], pos[2], targetStateId)) {
                    sendSoundAt("minecraft:item.hoe.till",
                        pos[0] + 0.5, pos[1] + 0.5, pos[2] + 0.5, 1.0f, 1.0f);
                    if (gameMode == 0) {
                        data.inventoryDamage[useSlot] += 1;
                        if (data.inventoryDamage[useSlot] >= 64) {
                            data.inventoryIds[useSlot] = 0;
                            data.inventoryCounts[useSlot] = 0;
                        }
                        sendSlotUpdate(0, useSlot);
                    }
                }
                return;
            }

            // 骨粉(bone_meal): 右键催熟作物/树苗/藤蔓等(原版对"被点方块"生效, 不是面相邻方块)。
            if ("bone_meal".equals(heldName)) {
                if (RandomTickEngine.applyBoneMeal(this.currentDim, pos[0], pos[1], pos[2])) {
                    sendSoundAt("minecraft:item.hoe.till", pos[0] + 0.5, pos[1] + 0.5, pos[2] + 0.5, 1.0f, 1.0f);
                    for (int i = 0; i < 15; i++) {
                        sendParticle("minecraft:happy_villager", pos[0] + 0.5, pos[1] + 0.5, pos[2] + 0.5,
                            1, 0.5, 0.5, 0.5, 0.0);
                    }
                    if (gameMode == 0) {
                        int bmSlot = useSlot;
                        data.inventoryCounts[bmSlot]--;
                        if (data.inventoryCounts[bmSlot] <= 0) {
                            data.inventoryIds[bmSlot] = 0;
                            data.inventoryCounts[bmSlot] = 0;
                        }
                        sendSlotUpdate(0, bmSlot);
                    }
                }
                return;
            }

            // 火焰弹(fire_charge): 右键放置火(原版行为, 不点燃 TNT, 消耗 1 个)。
            if ("fire_charge".equals(heldName)) {
                int[] fp = faceOffset(pos, face);
                String fcClicked = BlockStateHelper.getName(targetStateId);
                // 原版火焰弹与打火石一样可以点着下界传送门框 / 引爆 TNT。
                // 曾只放火 -> 没有打火石的玩家(只带火焰弹)永远进不了下界。
                // #23: 同样按"火的位置"判定，不再要求点到黑曜石。
                if (tryIgniteNetherPortal(fp[0], fp[1], fp[2])) return;
                if ("tnt".equals(fcClicked)) {
                    RedstoneEngine.primeTnt(this.currentDim, pos[0], pos[1], pos[2], 80);
                    if (gameMode == 0) {
                        int tSlot = useSlot;
                        data.inventoryCounts[tSlot]--;
                        if (data.inventoryCounts[tSlot] <= 0) {
                            data.inventoryIds[tSlot] = 0;
                            data.inventoryCounts[tSlot] = 0;
                        }
                        sendSlotUpdate(0, tSlot);
                    }
                    return;
                }
                int existingBlock = WorldManager.getBlockState(this.currentDim,fp[0], fp[1], fp[2]);
                // #45/#27 同上: 火焰弹也不能隔空放火(需紧贴被点击的实心方块面)。
                // ★★★【#172】点火判据 = "实心方块 **或 可燃方块**"。
                //   旧实现只认 `isSolidOpaque`，而树叶/羊毛/木板等可燃方块并不算 solidOpaque
                //   ⇒ 实机"无法点燃树叶和其他可点燃的方块"（点了完全没反应）。
                //   原版 `BaseFireBlock.canBePlacedAt` 只要"目标格是空气 + 该面能支撑火焰"，
                //   而**可燃方块本身就是合法支撑**。（打火石与火焰弹两处都要改）
                String clickedTarget = BlockStateHelper.getName(targetStateId);
                boolean canHoldFire = targetStateId != 0
                    && (BlockStateHelper.isSolidOpaque(targetStateId)
                        || com.CharunCore.server.world.FluidEngine.isFlammableBlock(clickedTarget));
                if (existingBlock == 0 && face >= 0 && face <= 5 && canHoldFire) {
                    var igniteEvent2 = EVENTS.fire(new com.CharunCore.server.plugin.event.events.BlockIgniteEvent(fp[0], fp[1], fp[2]));
                    if (igniteEvent2.isCancelled()) return;
                    int fireState = com.CharunCore.server.world.FluidEngine.fireStateAt(this.currentDim, fp[0], fp[1], fp[2], 0);
                    WorldManager.setBlock(this.currentDim,fp[0], fp[1], fp[2], fireState);
                    broadcastBlockChange(this.currentDim, fp[0], fp[1], fp[2], fireState);
                    FluidEngine.scheduleFireTick(this.currentDim, fp[0], fp[1], fp[2], fireState);
                    if (gameMode == 0) {
                        int slot = useSlot;
                        data.inventoryCounts[slot]--;
                        if (data.inventoryCounts[slot] <= 0) {
                            data.inventoryIds[slot] = 0;
                            data.inventoryCounts[slot] = 0;
                        }
                        sendSlotUpdate(0, slot);
                    }
                }
                return;
            }

            if ("ender_eye".equals(heldName) || "eye_of_ender".equals(heldName)) {
                if ("end_portal_frame".equals(BlockStateHelper.getName(targetStateId))) {
                    insertEyeIntoFrame(pos[0], pos[1], pos[2], targetStateId);
                    return;
                }
            }

            if ("firework_rocket".equals(heldName)) {
                if (this.fallFlying) {
                    return; // 滑翔中对方块右键退回 use_item(0x40)，避免原地竖射与鞘翅加速重复扣箭
                }
                int[] fp = faceOffset(pos, face);
                launchFireworkRocket(false, fp[0] + 0.5, fp[1] + 0.15, fp[2] + 0.5);
                if (gameMode == 0) consumeOneInSlot(useSlot);
                return;
            }

            // 水桶：点击任何位置放置水源
            if ("water_bucket".equals(heldName)) {
                int[] fp = faceOffset(pos, face);
                var bucketEmptyEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerBucketEmptyEvent(
                        this, fp[0], fp[1], fp[2], "water_bucket"));
                if (bucketEmptyEvt.isCancelled()) {
                    broadcastBlockChange(this.currentDim, fp[0], fp[1], fp[2],
                            WorldManager.getBlockState(this.currentDim, fp[0], fp[1], fp[2]));
                    sendSlotUpdate(0, useSlot);
                    return;
                }
                // ultraWarm 维度(下界)不能放置水: 水会立刻蒸发并冒烟。
                // 曾完全没有检查 -> 下界可以随意造水池/浇灭岩浆, DimensionType.ultraWarm 形同虚设。
                if (this.currentDim.ultraWarm) {
                    sendSoundAt("minecraft:entity.generic.extinguish_fire",
                        fp[0] + 0.5, fp[1] + 0.5, fp[2] + 0.5, 1.0f, 1.0f);
                    sendParticle("minecraft:smoke", fp[0] + 0.5, fp[1] + 0.5, fp[2] + 0.5, 8,
                        0.3, 0.3, 0.3, 0.0);
                    return;
                }
                int waterState = BlockStateHelper.getDefault("water");
                WorldManager.setBlock(this.currentDim,fp[0], fp[1], fp[2], waterState);
                broadcastBlockChange(this.currentDim, fp[0], fp[1], fp[2], waterState);
                FluidEngine.scheduleFluidTick(fp[0], fp[1], fp[2], waterState);
                // 玩家倒水: 显式向 4 方向扩散成 level=1 流动水 (自然水体不排洪,
                // 若只放 1 格水源会因 processFluid 不蔓延而"水不流动")。
                FluidEngine.spreadSource(this.currentDim, fp[0], fp[1], fp[2], waterState);
                int bucketId0 = BlockManager.getItemIdByName("bucket");
                if (gameMode == 0) {
                    int slot0 = useSlot;
                    data.inventoryIds[slot0] = bucketId0;
                    data.inventoryCounts[slot0] = 1;
                    sendSlotUpdate(0, slot0);
                }
                // 创造/旁观: 客户端保持物品无限, 服务端不再 giveItem(避免复制) —— 修复 P2-2
                return;
            }

            // 空桶：点击水源收水，点击岩浆源收岩浆
            if ("bucket".equals(heldName)) {
                String clickedName = BlockStateHelper.getName(targetStateId);
                if ("water".equals(clickedName)
                        && "0".equals(BlockStateHelper.getProp(targetStateId, "level"))) {
                    var fillEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerBucketFillEvent(
                            this, pos[0], pos[1], pos[2], "water_bucket"));
                    if (fillEvt.isCancelled()) {
                        broadcastBlockChange(this.currentDim, pos[0], pos[1], pos[2], targetStateId);
                        sendSlotUpdate(0, useSlot);
                        return;
                    }
                    WorldManager.setBlock(this.currentDim,pos[0], pos[1], pos[2], 0);
                    broadcastBlockChange(this.currentDim, pos[0], pos[1], pos[2], 0);
                    int wbId = BlockManager.getItemIdByName("water_bucket");
                    AdvancementManager.onFilledBucket(this, "water_bucket");
                    if (gameMode == 0) {
                        int slotW = useSlot;
                        data.inventoryIds[slotW] = wbId;
                        data.inventoryCounts[slotW] = 1;
                        sendSlotUpdate(0, slotW);
                    }
                    // 创造/旁观不重复发放(修复 P2-2)
                    return;
                }
                if ("lava".equals(clickedName)
                        && "0".equals(BlockStateHelper.getProp(targetStateId, "level"))) {
                    var fillEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerBucketFillEvent(
                            this, pos[0], pos[1], pos[2], "lava_bucket"));
                    if (fillEvt.isCancelled()) {
                        broadcastBlockChange(this.currentDim, pos[0], pos[1], pos[2], targetStateId);
                        sendSlotUpdate(0, useSlot);
                        return;
                    }
                    WorldManager.setBlock(this.currentDim,pos[0], pos[1], pos[2], 0);
                    broadcastBlockChange(this.currentDim, pos[0], pos[1], pos[2], 0);
                    int lbId = BlockManager.getItemIdByName("lava_bucket");
                    AdvancementManager.onFilledBucket(this, "lava_bucket");
                    if (gameMode == 0) {
                        int slotL = useSlot;
                        data.inventoryIds[slotL] = lbId;
                        data.inventoryCounts[slotL] = 1;
                        sendSlotUpdate(0, slotL);
                    }
                    // 创造/旁观不重复发放(修复 P2-2)
                    return;
                }
            }

            // lava bucket
            if ("lava_bucket".equals(heldName)) {
                int[] fp = faceOffset(pos, face);
                var bucketEmptyEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerBucketEmptyEvent(
                        this, fp[0], fp[1], fp[2], "lava_bucket"));
                if (bucketEmptyEvt.isCancelled()) {
                    broadcastBlockChange(this.currentDim, fp[0], fp[1], fp[2],
                            WorldManager.getBlockState(this.currentDim, fp[0], fp[1], fp[2]));
                    sendSlotUpdate(0, useSlot);
                    return;
                }
                int lavaState = BlockStateHelper.getDefault("lava");
                WorldManager.setBlock(this.currentDim,fp[0], fp[1], fp[2], lavaState);
                broadcastBlockChange(this.currentDim, fp[0], fp[1], fp[2], lavaState);
                FluidEngine.scheduleFluidTick(fp[0], fp[1], fp[2], lavaState);
                int bucketIdL = BlockManager.getItemIdByName("bucket");
                if (gameMode == 0) {
                    int slotL = useSlot;
                    data.inventoryIds[slotL] = bucketIdL;
                    data.inventoryCounts[slotL] = 1;
                    sendSlotUpdate(0, slotL);
                }
                // 创造/旁观不重复发放(修复 P2-2)
                return;
            }

            // ── 船：在水面或地面上生成船实体 ─────────────────
            if (isBoatItem(heldName)) {
                int[] fp = faceOffset(pos, face);
                double bx = fp[0] + 0.5;
                double bz = fp[2] + 0.5;
                double by = fp[1];
                int wState = WorldManager.getBlockState(this.currentDim, fp[0], fp[1], fp[2]);
                String wName = BlockStateHelper.getName(wState);
                if ("water".equals(wName)) {
                    int wy = fp[1];
                    while (wy < 319) {
                        int above = WorldManager.getBlockState(this.currentDim, fp[0], wy + 1, fp[2]);
                        if (!"water".equals(BlockStateHelper.getName(above))) break;
                        wy++;
                    }
                    by = wy + 0.875;
                }
                spawnPlacedBoat(heldName, bx, by, bz, useSlot, true);
                return;
            }

            // ── 矿车：在玩家点击的轨道上方生成矿车实体 ──────
            if (heldName != null && isMinecartItem(heldName)) {
                int[] rail = findRailForMinecart(pos, face);
                if (rail != null) {
                    MinecartEntity cart =
                        new MinecartEntity(
                            EntityManager.allocateId(),
                            heldName, rail[0] + 0.5, rail[1] + 0.0625, rail[2] + 0.5);
                    cart.dim = this.currentDim;
                    // 朝玩家视线初始方向，便于上车即行进
                    initCartDir(cart, this.yaw);
                    EntityManager.addEntity(cart);
                    if (gameMode == 0) {
                        int slot = useSlot;
                        data.inventoryCounts[slot]--;
                        if (data.inventoryCounts[slot] <= 0) {
                            data.inventoryIds[slot] = 0;
                            data.inventoryCounts[slot] = 0;
                        }
                        sendSlotUpdate(0, slot);
                    }
                }
                return; // 矿车不是方块，不落入下方方块放置逻辑
            }

            // ── 刷怪蛋：生成对应生物实体 / 右键刷怪笼改变其刷怪类型 ─────────
            if (heldName != null && heldName.endsWith("_spawn_egg")) {
                String mobName = heldName.substring(0, heldName.length() - "_spawn_egg".length());
                // 右键刷怪笼: 改变其 SpawnData(刷怪类型), 原版行为。
                String clickedName = BlockStateHelper.getName(targetStateId);
                if ("spawner".equals(clickedName) || "mob_spawner".equals(clickedName)) {
                    Chunk spChunk = WorldManager.getChunk(this.currentDim, pos[0] >> 4, pos[2] >> 4);
                    if (spChunk != null) {
                        org.cloudburstmc.nbt.NbtMap be = spChunk.getBlockEntity(pos[0] & 15, pos[1], pos[2] & 15);
                        org.cloudburstmc.nbt.NbtMapBuilder sb = org.cloudburstmc.nbt.NbtMap.builder();
                        if (be != null) for (String k : be.keySet()) sb.put(k, be.get(k));
                        else {
                            sb.putString("id", "minecraft:mob_spawner");
                            sb.putInt("x", pos[0]); sb.putInt("y", pos[1]); sb.putInt("z", pos[2]);
                        }
                        // Bug10 修复: 1.19.3+ 刷怪笼 BE 格式为 SpawnData:{entity:{id:"minecraft:x"}},
                        // 客户端旋转预览模型读的是 SpawnData.entity; 曾直接写 {id:...} -> 无预览。
                        org.cloudburstmc.nbt.NbtMap spawnData = org.cloudburstmc.nbt.NbtMap.builder()
                            .putCompound("entity", org.cloudburstmc.nbt.NbtMap.builder()
                                .putString("id", "minecraft:" + mobName).build())
                            .build();
                        sb.putCompound("SpawnData", spawnData);
                        sb.putList("SpawnPotentials", org.cloudburstmc.nbt.NbtType.COMPOUND,
                            java.util.List.of(org.cloudburstmc.nbt.NbtMap.builder()
                                .putInt("weight", 1)
                                .putCompound("data", org.cloudburstmc.nbt.NbtMap.builder()
                                    .putCompound("entity", org.cloudburstmc.nbt.NbtMap.builder()
                                        .putString("id", "minecraft:" + mobName).build())
                                    .build())
                                .build()));
                        spChunk.setBlockEntity(pos[0] & 15, pos[1], pos[2] & 15, sb.build());
                        // #14 修复: 广播 block_entity_data(0x09) 让客户端立即刷新刷怪笼渲染,
                        // 否则放蛋后客户端看不到笼内旋转的生物模型(仅服务端数据变了)。
                        broadcastBlockEntityData(pos[0], pos[1], pos[2], targetStateId, sb.build());
                        // 重新注册刷怪笼使新类型立即生效
                        com.CharunCore.server.world.SpawnerSystem.register(this.currentDim, pos[0], pos[1], pos[2]);
                    }
                    if (gameMode == 0) {
                        int slot = useSlot;
                        data.inventoryCounts[slot]--;
                        if (data.inventoryCounts[slot] <= 0) {
                            data.inventoryIds[slot] = 0;
                            data.inventoryCounts[slot] = 0;
                        }
                        sendSlotUpdate(0, slot);
                    }
                    return;
                }
                int[] fp = faceOffset(pos, face);
                MobEntity mob =
                    new MobEntity(
                        EntityManager.allocateId(),
                        mobName, fp[0] + 0.5, fp[1] + 1.0, fp[2] + 0.5);
                mob.dim = this.currentDim;
                EntityManager.addEntity(mob);
                if (gameMode == 0) {
                    int slot = useSlot;
                    data.inventoryCounts[slot]--;
                    if (data.inventoryCounts[slot] <= 0) {
                        data.inventoryIds[slot] = 0;
                        data.inventoryCounts[slot] = 0;
                    }
                    sendSlotUpdate(0, slot);
                }
                return;
            }

            // ── 物品展示框(普通/荧光)：放置在点击面上 ─────────────────────
            if (heldName != null && (heldName.equals("item_frame") || heldName.equals("glow_item_frame"))) {
                int[] fp = faceOffset(pos, face);
                ItemFrameEntity frame = new ItemFrameEntity(
                    EntityManager.allocateId(),
                    fp[0] + 0.5, fp[1] + 0.5, fp[2] + 0.5, face);
                frame.dim = this.currentDim;
                frame.typeName = heldName;
                EntityManager.addEntity(frame);
                sendSoundAt("minecraft:entity.item_frame.place",
                    frame.x, frame.y, frame.z, 1.0f, 1.0f);
                if (gameMode == 0) {
                    int slot = useSlot;
                    data.inventoryCounts[slot]--;
                    if (data.inventoryCounts[slot] <= 0) {
                        data.inventoryIds[slot] = 0;
                        data.inventoryCounts[slot] = 0;
                    }
                    sendSlotUpdate(0, slot);
                }
                return;
            }

            // ── 末地水晶物品：放置 EndCrystalEntity（用于重生末影龙）─────
            if (heldName != null && heldName.equals("end_crystal")) {
                int[] fp = faceOffset(pos, face);
                EndCrystalEntity crystal =
                    new EndCrystalEntity(
                        EntityManager.allocateId(),
                        fp[0] + 0.5, fp[1] + 0.5, fp[2] + 0.5);
                crystal.dim = this.currentDim;
                crystal.yaw = 0.0f;
                EntityManager.addEntity(crystal);
                EndDragonFight.onEndCrystalPlaced(
                    fp[0], fp[1], fp[2]);
                if (gameMode == 0) {
                    int slot = useSlot;
                    data.inventoryCounts[slot]--;
                    if (data.inventoryCounts[slot] <= 0) {
                        data.inventoryIds[slot] = 0;
                        data.inventoryCounts[slot] = 0;
                    }
                    sendSlotUpdate(0, slot);
                }
                return;
            }

            // ── 龙蛋：右键瞬移（原版行为，teleport up to 5 blocks）─────
            String targetName = BlockStateHelper.getName(targetStateId);
            if (targetName != null && targetName.equals("dragon_egg")) {
                teleportDragonEgg(pos[0], pos[1], pos[2], targetStateId);
                return;
            }

            // ── 营火: 右键放食物(4 槽)/取出已烹饪食物 ───────────────────
            String campName = BlockStateHelper.getName(targetStateId);
            if ("campfire".equals(campName) || "soul_campfire".equals(campName)) {
                ContainerStore.Pos cp = new ContainerStore.Pos(this.currentDim, pos[0], pos[1], pos[2]);
                ContainerStore.CampfireData cd = ContainerStore.campfire(cp);
                int[] c = cd.slots;
                if (heldItemId > 0) {
                    String heldFoodName = BlockManager.itemIdToName(heldItemId);
                    if (SmeltingSystem.isFood(heldFoodName)
                            && SmeltingSystem.getResult(heldFoodName, "furnace") != null) {
                        // 找空槽放生食
                        for (int i = 0; i < 4; i++) {
                            if (c[i * 2] <= 0) {
                                c[i * 2] = heldItemId;
                                c[i * 2 + 1] = 1;
                                cd.cookTime[i] = 0;
                                cd.version++;
                                if (gameMode == 0) {
                                    int slot = useSlot;
                                    data.inventoryCounts[slot]--;
                                    if (data.inventoryCounts[slot] <= 0) {
                                        data.inventoryIds[slot] = 0;
                                        data.inventoryCounts[slot] = 0;
                                    }
                                    sendSlotUpdate(0, slot);
                                }
                                // #15: 营火上放置食物需广播 block_entity_data(Items),
                                // 曾只 broadcastBlockChange -> 客户端不渲染架上的食物(重进才显示)。
                                persistCampfireAndBroadcast(cp, cd);
                                return;
                            }
                        }
                        return; // 4 槽满, 不取出
                    }
                    // 手持非食物: 走取出逻辑(下文), 让玩家用空手/工具取出熟食
                }
                // 取出: 仅空手或手持非食物时取第一个食物槽, 弹出为掉落物
                if (heldItemId <= 0) {
                    for (int i = 0; i < 4; i++) {
                        if (c[i * 2] > 0) {
                            int outId = c[i * 2], outCnt = c[i * 2 + 1];
                            c[i * 2] = 0; c[i * 2 + 1] = 0;
                            cd.cookTime[i] = 0;
                            cd.version++;
                            dropItemInFront(outId, outCnt);
                            persistCampfireAndBroadcast(cp, cd);
                            return;
                        }
                    }
                }
                return;
            }

            // ── 方块交互（不潜行时优先）────────────────────
            if (!isSneaking && BlockStateHelper.isInteractable(targetStateId)) {
                handleBlockInteraction(pos[0], pos[1], pos[2], targetStateId, heldItemId);
                return;
            }

            // ── 正常放置逻辑 ─────────────────────────────
            if (heldItemId <= 0) return;
            int placeStateId = BlockManager.getDefaultStateForItem(heldItemId);
            if (placeStateId == 0) return;

            String blockName  = BlockStateHelper.getName(placeStateId);

// 【修复】：处理原版特殊的墙面变体(火把/告示牌/头颅/旗帜在侧面点击时切换)
            if (face >= 2 && face <= 5) {
                if (blockName.equals("redstone_torch")) {
                    placeStateId = BlockStateHelper.getDefault("redstone_wall_torch");
                    blockName = "redstone_wall_torch";
                } else if (blockName.equals("torch")) {
                    placeStateId = BlockStateHelper.getDefault("wall_torch");
                    blockName = "wall_torch";
                } else if (blockName.endsWith("_hanging_sign")) {
                    int ns = BlockStateHelper.getDefault(blockName.replace("_hanging_sign", "_wall_hanging_sign"));
                    if (ns != 0) { placeStateId = ns; blockName = blockName.replace("_hanging_sign", "_wall_hanging_sign"); }
                } else if (blockName.endsWith("_sign")) {
                    // Bug32: 立牌点墙面 -> 墙牌变体(原版规则), 否则墙上永远立着悬空告示牌
                    int ns = BlockStateHelper.getDefault(blockName.substring(0, blockName.length() - 5) + "_wall_sign");
                    if (ns != 0) { placeStateId = ns; blockName = blockName.substring(0, blockName.length() - 5) + "_wall_sign"; }
                } else if (blockName.endsWith("_skull")) {
                    int ns = BlockStateHelper.getDefault(blockName.replace("_skull", "_wall_skull"));
                    if (ns != 0) { placeStateId = ns; blockName = blockName.replace("_skull", "_wall_skull"); }
                } else if (blockName.endsWith("_head")) {
                    int ns = BlockStateHelper.getDefault(blockName.replace("_head", "_wall_head"));
                    if (ns != 0) { placeStateId = ns; blockName = blockName.replace("_head", "_wall_head"); }
                } else if (blockName.endsWith("_banner")) {
                    int ns = BlockStateHelper.getDefault(blockName.replace("_banner", "_wall_banner"));
                    if (ns != 0) { placeStateId = ns; blockName = blockName.replace("_banner", "_wall_banner"); }
                }
            }

            String facing     = BlockStateHelper.horizontalFacing(this.yaw);
            placeStateId      = applyPlacementContext(blockName, placeStateId, facing, face);

            // ★★★【#9 忠实移植】原版 {@code BlockPlaceContext}（`dpu`）的放置坐标语义：
            // <pre>
            // this.b = clickedPos;                                    // HitResult.getBlockPos()
            // this.a = level.getBlockState(clickedPos).canBeReplaced(this);   // ★ 点击格可替换？
            // public BlockPos getClickedPos() { return this.a ? super.getClickedPos() : this.b; }
            // //                              ^^^^^^^^^^^^^ 可替换 ⇒ 放「点击格本身」；否则按面偏移
            // </pre>
            // ⇒ 原版**先看点击到的格子是不是可替换方块**（草/花/雪/蕨/藤…）：
            //   可替换就**直接替换它**，不可替换才放到该面外侧。
            // 旧实现一律用 {@code faceOffset(pos, face)} ⇒ 点草丛时被放到草丛**上方**，
            //   而客户端按原版预测成「替换掉草丛」→ 两格不一致，观感即「放不上去、
            //   只能放在草的旁边」。这正是 #9。
            int[] pp;
            int clickedState = WorldManager.getBlockState(this.currentDim, pos[0], pos[1], pos[2]);
            if (canPlaceInto(clickedState)) {
                pp = new int[]{pos[0], pos[1], pos[2]};      // replaceClicked：替换点击格
            } else {
                pp = faceOffset(pos, face);                  // 落在外侧
            }


            // ★★★【#156】作物只能种在合法土壤上（原版 `CropBlock.canSurvive` / `BushBlock` 系列）。
            //   旧实现把 `wheat_seeds` 映射成 `wheat` 方块后直接 setBlock，**完全不检查下方**
            //   ⇒ 实机"种子可以种在任何方块上"（石头/玻璃/水里都能长出小麦）。
            if (!cropSoilOk(blockName,
                    WorldManager.getBlockState(this.currentDim, pp[0], pp[1] - 1, pp[2]))) {
                return;
            }

            // #35 铁轨: 放置后用目标坐标自动连接相邻铁轨(原版 RailState.updateDir),
            // 无相邻时回退玩家朝向。applyPlacementContext 内无法拿目标坐标, 在此重算。
            if (blockName.equals("rail") || blockName.equals("powered_rail")
                    || blockName.equals("activator_rail") || blockName.equals("detector_rail")) {
                String curShape = BlockStateHelper.getProp(placeStateId, "shape");
                if (curShape != null) {
                    // Bug23: 动力/激活/探测铁轨不能弯折, 仅普通铁轨可生成弯角形状
                    String auto = autoRailShape(pp[0], pp[1], pp[2], blockName.equals("rail"));
                    if (auto != null) {
                        placeStateId = BlockStateHelper.withProp(placeStateId, "shape", auto);
                    }
                }
            }

            // 含水放置：目标格为水且该方块支持 waterlogged 时，放置为含水状态
            int tgtState = WorldManager.getBlockState(this.currentDim, pp[0], pp[1], pp[2]);
            String tgtName = BlockStateHelper.getName(tgtState);
            if ("water".equals(tgtName)
                    && BlockStateHelper.getProp(placeStateId, "waterlogged") != null) {
                placeStateId = BlockStateHelper.withProp(placeStateId, "waterlogged", "true");
            }

            // C7: 放置校验 — 目标格必须是空气/液体/可替换, 且不能落在玩家身体内
            if (!canPlaceInto(WorldManager.getBlockState(this.currentDim, pp[0], pp[1], pp[2]))) {
                // Bug54: 拒绝时回发当前真实方块, 消除客户端预测的幽灵方块
                broadcastBlockChange(this.currentDim, pp[0], pp[1], pp[2],
                    WorldManager.getBlockState(this.currentDim, pp[0], pp[1], pp[2]));
                return;
            }
            // Bug47 修复: 只有"有碰撞箱"的方块才禁止放在脚下(原版行为);
            // 火把/红石粉/花等无碰撞方块原版本就可以放在玩家所站格子。
            // Bug54: 碰撞检测从"仅自己"扩展到所有实体(其他玩家/生物), 与原版一致。
            boolean collides = BlockManager.hasCollision(blockName);
            if (collides && intersectsAnyEntity(pp[0], pp[1], pp[2])) {
                broadcastBlockChange(this.currentDim, pp[0], pp[1], pp[2],
                    WorldManager.getBlockState(this.currentDim, pp[0], pp[1], pp[2]));
                return;
            }
            // Bug37: 非完整方块无支撑时按原版直接拒绝放置(客户端不预测, 观感=不予响应)。
            // 曾用"放置后立刻破碎"会白扣手中物品并掉出一个掉落物。
            // ★ 必须传 placeStateId（已应用 facing/attachment），否则墙面挂件的支撑方向无从判定：
            //   钟/绊线钩按默认 facing=north 去查反方向邻居，必然误拒。
            if (!hasPlacementSupport(pp[0], pp[1], pp[2], blockName, placeStateId)) return;

            // ── 多方块结构（床）───────────────────────────
            if (blockName.endsWith("_bed")) {
                placeBed(pp[0], pp[1], pp[2], blockName, facing);
                if (gameMode == 0) {
                    int slot = useSlot;
                    data.inventoryCounts[slot]--;
                    if (data.inventoryCounts[slot] <= 0) {
                        data.inventoryIds[slot] = 0;
                        data.inventoryCounts[slot] = 0;
                    }
                    sendSlotUpdate(0, slot);
                }
                return;
            }

            // ── 门（双高）────────────────────────────────
            if (blockName.endsWith("_door")) {
                if (!canPlaceInto(WorldManager.getBlockState(this.currentDim, pp[0], pp[1] + 1, pp[2]))
                        || intersectsAnyEntity(pp[0], pp[1] + 1, pp[2])) return;
                placeDoor(pp[0], pp[1], pp[2], blockName, facing);
                if (gameMode == 0) {
                    int slot = useSlot;
                    data.inventoryCounts[slot]--;
                    if (data.inventoryCounts[slot] <= 0) {
                        data.inventoryIds[slot] = 0;
                        data.inventoryCounts[slot] = 0;
                    }
                    sendSlotUpdate(0, slot);
                }
                return;
            }

            var placeEvent = EVENTS.fire(new BlockPlaceEvent(
                    this, pp[0], pp[1], pp[2], placeStateId));
            if (placeEvent.isCancelled()) return;

            WorldManager.setBlock(this.currentDim,pp[0], pp[1], pp[2], placeStateId);
            int broadcastState = com.CharunCore.server.world.BlockConnect.LEGACY_WALL
                ? placeStateId
                : WorldManager.getBlockState(this.currentDim, pp[0], pp[1], pp[2]);
            broadcastBlockChange(this.currentDim, pp[0], pp[1], pp[2], broadcastState);
            RedstoneEngine.onBlockChanged(this.currentDim, pp[0], pp[1], pp[2]);
            // 放置带方块实体的方块时创建初始 BE NBT(告示牌/刷怪笼/信标等), 否则重启/重载后数据丢失。
            createInitialBlockEntity(pp[0], pp[1], pp[2], blockName);
            // Bug51: 箱子相邻合并时同步 type 属性(本箱+邻箱), 否则客户端渲染不出大箱子
            if ("chest".equals(blockName) || "trapped_chest".equals(blockName)) {
                updateChestType(pp[0], pp[1], pp[2]);
            }
            // 铁傀儡/雪傀儡建造: 结构摆好后放最后一块南瓜即成型(生存玩家最重要的村庄防御)
            trySpawnGolem(pp[0], pp[1], pp[2], blockName);
            // 【#84】放置音效（原版 `SoundType.getPlaceSound()`，音量 1.0、音调 0.8+rand*0.4）
            if (!LEGACY_BLOCK_SOUND) {
                String ps = BlockManager.blockSound(blockName, "place");
                if (ps != null) {
                    broadcastSoundAt(this.currentDim, pp[0] + 0.5, pp[1] + 0.5, pp[2] + 0.5, ps,
                            1.0f, 0.8f + (float) Math.random() * 0.4f);
                }
            }
            // 成就系统：放置方块事件 (P12)
            AdvancementManager.onBlockPlace(this, blockName);
            StatisticsManager.add(this, "used", blockName, 1);
            if (!blockName.endsWith("_wool") && !blockName.endsWith("_carpet")) {
                com.CharunCore.server.world.TrialAndSculkSystem.emitVibration(
                        this.currentDim, pp[0] + 0.5, pp[1], pp[2] + 0.5, 13, this);
            }
            // 关键修复: setBlock 后红石引擎可能已更新该方块状态(红石粉自动连线/充能、红石灯点亮等),
            // 必须重读实际状态再广播。原用放置前的 placeStateId 广播 -> 客户端显示未连接/未激活的旧状态,
            // 直到重进游戏才正确(用户报"新放红石粉不连线/红石灯不亮, 重进就好"的根因)。
            int actualState = WorldManager.getBlockState(this.currentDim, pp[0], pp[1], pp[2]);
            broadcastBlockChange(this.currentDim, pp[0], pp[1], pp[2], actualState);

            if (gameMode == 0) {
                int slot = useSlot;
                data.inventoryCounts[slot]--;
                if (data.inventoryCounts[slot] <= 0) {
                    data.inventoryIds[slot] = 0;
                    data.inventoryCounts[slot] = 0;
                }
                sendSlotUpdate(0, slot);
            }
        }

        // ── USE ITEM (eating/drinking) ──────────────────────────────────────
        else if (id == 0x40) { // use_item (774: SERVERBOUND_USE_ITEM)
            int hand = in.readVarInt();
            int sequence = in.readVarInt();
            // 【#93】同 0x3F：按 hand 选槽，副手不再是"隐形"的。
            final int useSlot = (LEGACY_CLIENT_INFO || hand != 1) ? 36 + heldItemSlot : 45;
            sendPacket(ctx, 0x04, pb -> pb.writeVarInt(sequence));

            int slot = useSlot;
            if (data.inventoryCounts[slot] > 0) {
                int itemId = data.inventoryIds[slot];
                String itemName = BlockManager.itemIdToName(itemId);

                // ── #17 手持盔甲右键穿戴（原版 ArmorItem#swapWithEquipmentSlot）──────
                // 原版链路：右键空气 -> ServerboundUseItemPacket -> ServerPlayerGameMode#useItem
                //   -> ItemStack#use -> Item#use -> ArmorItem#use -> swapWithEquipmentSlot(玩家, 手)。
                // 右键方块时 useItemOn 对盔甲返回 PASS，客户端**随后仍会**补发 use_item，
                // 所以两种情况都走这里。语义是**与对应装备槽整体互换**（手上换下原先穿的那件），
                // 生存与创造一致（创造不额外扣物品，互换本身就正确）。
                // 非盔甲返回 false，自然落到下面的其它物品分支。
                if (equipArmorFromHand(slot)) return;

                // 对着水面右键放船（客户端对流体发 use_item 0x40，不发 use_item_on）
                if (isBoatItem(itemName)) {
                    tryPlaceBoatFromLook(itemName, slot);
                    return;
                }

                if ("ender_eye".equals(itemName) || "eye_of_ender".equals(itemName)) {
                    throwEyeOfEnder();
                    if (gameMode == 0) {
                        data.inventoryCounts[slot]--;
                        if (data.inventoryCounts[slot] <= 0) data.inventoryIds[slot] = 0;
                        sendSlotUpdate(0, slot);
                    }
                    return;
                }

                if (isShield(itemId)) {
                    this.isBlocking = true;
                    setUsingItem(true);
                    return;
                }

                if ("bow".equals(itemName)) {
                    if (gameMode == 1 || findArrowSlot() >= 0) {
                        this.bowChargeStart = System.currentTimeMillis();
                        setUsingItem(true);
                    }
                    return;
                }

                if ("crossbow".equals(itemName)) {
                    // 弩蓄力(满蓄力后由 status==5 触发 releaseCrossbow 发射;
                    // quick_charge 仅影响客户端蓄力速度, 服务端满蓄力发射)
                    this.crossbowChargeStart = System.currentTimeMillis();
                    setUsingItem(true);
                    return;
                }

                if ("trident".equals(itemName)) {
                    // ★【#189】原版 `TridentItem.use` 是"开始蓄力"（同弓），
                    //   松开时才 `releaseUsing` 投掷。旧实现一按右键就 `throwTrident()`
                    //   ⇒ 实机"举起来就飞出去了"。
                    //   例外：激流（riptide）在水里/雨中本来就是一按即冲，交给 throwTrident 处理。
                    int rl = data.getSlotEnchant(slot, BlockManager.getEnchantId("riptide"));
                    if (rl > 0 && (isStandingInWater() || Main.isRaining)) {
                        throwTrident();
                    } else {
                        this.tridentChargeStart = System.currentTimeMillis();
                        setUsingItem(true);
                    }
                    return;
                }

                if ("ender_pearl".equals(itemName)) {
                    throwEnderPearl();
                    if (gameMode == 0) {
                        data.inventoryCounts[slot]--;
                        if (data.inventoryCounts[slot] <= 0) data.inventoryIds[slot] = 0;
                        sendSlotUpdate(0, slot);
                    }
                    return;
                }
                if ("wind_charge".equals(itemName)) {
                    throwWindCharge();
                    if (gameMode == 0) {
                        data.inventoryCounts[slot]--;
                        if (data.inventoryCounts[slot] <= 0) data.inventoryIds[slot] = 0;
                        sendSlotUpdate(0, slot);
                    }
                    return;
                }
                if ("egg".equals(itemName)) {
                    var eggEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerEggThrowEvent(this));
                    if (!eggEvt.isCancelled()) {
                        if (java.util.concurrent.ThreadLocalRandom.current().nextInt(8) == 0) {
                            MobEntity chick = new MobEntity(EntityManager.allocateId(), "chicken", this.x, this.y + 0.5, this.z);
                            chick.dim = this.currentDim;
                            chick.baby = true;
                            EntityManager.addEntity(chick);
                        }
                        if (gameMode == 0) consumeOneInSlot(slot);
                    } else {
                        sendSlotUpdate(0, slot);
                    }
                    return;
                }

                if ("firework_rocket".equals(itemName)) {
                    if (this.fallFlying) {
                        launchFireworkRocket(true, this.x, this.y, this.z);
                        if (gameMode == 0) consumeOneInSlot(slot);
                    }
                    return;
                }

                // ── Bug52: 喷溅/滞留药水 = 投掷(不可饮用) ──
                if ("splash_potion".equals(itemName) || "lingering_potion".equals(itemName)) {
                    boolean ling = "lingering_potion".equals(itemName);
                    throwPotion(ling);
                    if (gameMode == 0) {
                        data.inventoryCounts[slot]--;
                        if (data.inventoryCounts[slot] <= 0) {
                            data.inventoryIds[slot] = 0;
                            data.inventoryPotion[slot] = null;
                        }
                        sendSlotUpdate(0, slot);
                    }
                    return;
                }

                // ── 饮用药水: 延迟 1.6s 结算(原版饮用时长), 立即改背包会打断客户端动画 ──
                if (isDrinkablePotion(itemName)) {
                    this.eatingFinishAt = System.currentTimeMillis() + 1600L;
                    this.eatingSlot = slot;
                    this.eatingMode = 1;
                    setUsingItem(true);
                    return;
                }
                if (false) { // legacy instant-drink (disabled)
                    String ptOld = null;
                    String pt = data.inventoryPotion[slot];
                    if (pt != null) {
                        for (String e : pt.split(",")) {
                            String[] kv = e.split("\\|");
                            if (kv.length >= 3) addEffect(kv[0], Integer.parseInt(kv[1]), Integer.parseInt(kv[2]));
                        }
                    }
                    data.inventoryCounts[slot]--;
                    if (data.inventoryCounts[slot] <= 0) {
                        data.inventoryIds[slot] = 0;
                        data.inventoryEnchants[slot] = new java.util.HashMap<>();
                        data.inventoryPotion[slot] = null;
                    }
                    giveItem(BlockManager.getItemIdByName("glass_bottle"), 1);
                    sendInventoryUpdate();
                    return;
                }

                // ── 牛奶: 清除全部状态效果 (原版行为) ──
                if ("milk_bucket".equals(itemName)) {
                    clearEffects();
                    data.inventoryCounts[slot]--;
                    if (data.inventoryCounts[slot] <= 0) data.inventoryIds[slot] = 0;
                    giveItem(BlockManager.getItemIdByName("bucket"), 1);
                    sendSlotUpdate(0, slot);
                    sendInventoryUpdate();
                    return;
                }

                // ── 钓竿: 抛竿 / 收竿(结算战利品) ──
                if ("fishing_rod".equals(itemName)) {
                    toggleFishing();
                    return;
                }

                int foodValue = getFoodValue(itemName);
                if (foodValue > 0 && (data.food < 20 || isAlwaysEdible(itemName))) {
                    // Bug52: 延迟 1.6s 结算进食, 客户端才能完整播放进食动画
                    this.eatingFinishAt = System.currentTimeMillis() + 1600L;
                    this.eatingSlot = slot;
                    this.eatingMode = 2;
                    setUsingItem(true);
                    return;
                }
                if (foodValue > 0 && false) { // legacy instant-eat (disabled)
                    data.food = Math.min(20, data.food + foodValue);
                    data.saturation = Math.min(data.food,
                        data.saturation + foodValue * getSaturationModifier(itemName));
                    if (itemName.equals("golden_apple") || itemName.equals("enchanted_golden_apple")) {
                        health = Math.min(effectiveMaxHealth(), health + 4.0f);
                        // 原版: 金苹果给予再生(5s)+吸收(2:00), 附魔金苹果更强(再生30s/吸收4:00/抗性5:00/抗火5:00)
                        if (itemName.equals("enchanted_golden_apple")) {
                            addEffect("regeneration", 1, 600);
                            addEffect("absorption", 3, 4800);
                            addEffect("resistance", 0, 6000);
                            addEffect("fire_resistance", 0, 6000);
                        } else {
                            addEffect("regeneration", 1, 100);
                            addEffect("absorption", 0, 2400);
                        }
                    }
                    if (itemName.equals("rotten_flesh") || itemName.equals("spider_eye")
                        || itemName.equals("poisonous_potato")) {
                        addExhaustion(2.0f);
                    }
                    if (itemName.equals("chorus_fruit")) {
                        chorusFruitTeleport();
                    }
                    sendHealthUpdate();
                    data.inventoryCounts[slot]--;
                    if (data.inventoryCounts[slot] <= 0) {
                        data.inventoryIds[slot] = 0;
                    }
                    if (itemName.endsWith("_bucket") && !itemName.equals("milk_bucket")) {
                        giveItem(BlockManager.getItemIdByName("bucket"), 1);
                    }
                    AdvancementManager.onConsumeItem(this, itemName);
                    sendInventoryUpdate();
                }
            }
        }

        // ── CREATIVE INVENTORY ───────────────────────────────────────────────
        else if (id == 0x37) { // set_creative_slot — 仅创造/旁观模式处理(原版客户端只在创造/旁观发送)
            if (this.gameMode != 1 && this.gameMode != 3) return;
            short slot  = in.getBuffer().readShort();
            int   count = in.readVarInt();
            // Bug4/33 根因修复: 曾在此处把组件数据 skipBytes 丢弃、只存 id+count,
            // parseCreativeSlot 写好了却从未被调用 -> 创造模式拿取的附魔书/药水/改名物品
            // 服务端从头就没有组件, 关闭背包权威同步后客户端显示"变白"。
            if (count > 0) {
                parseCreativeSlot(slot, count, in);
            } else {
                if (slot >= 0 && slot < 46) {
                    data.inventoryIds[slot]  = 0;
                    data.inventoryCounts[slot] = 0;
                    writePlayerSlotMeta(slot, null);
                }
            }
            broadcastEquipment();
        }

        // ── CONTAINER BUTTON CLICK (附魔台选项 / 熔炉配方书等) ───────────────
        else if (id == 0x10) { // serverbound_container_button_click
            int windowId = in.readVarInt();
            int buttonId = in.readVarInt();
            handleContainerButtonClick(windowId, buttonId);
        }

        else if (id == 0x17) { // edit_book（书与笔写字 / 签名成书）
            // `aiw`(ServerboundEditBookPacket) 反编译：
            //   aao.a(aam.h /*slot*/, aam.b(1024).a(aam.c(100)) /*pages*/,
            //          aam.b(32).a(aam::a) /*Optional<String> title*/)
            // 原版 `ayi`(ServerGamePacketListenerImpl).a(aiw)：
            //   `if (!ddl.f(slot) && slot != 40) return;` —— ddl.f(i) = `i >= 0 && i < 9`
            //   ⇒ **slot 是热键栏索引 0..8**，另接受 40（副手）。
            //   有 title ⇒ 签名成书（换成 written_book + written_book_content）；
            //   无 title ⇒ 只把页写回 writable_book_pages。
            int slot = in.readVarInt();
            int nPages = in.readVarInt();
            java.util.List<String> pages = new java.util.ArrayList<>();
            for (int i = 0; i < nPages && i < 100; i++) pages.add(in.readString());
            boolean hasTitle = in.getBuffer().readByte() != 0;   // Optional 前缀
            String title = hasTitle ? in.readString() : null;
            applyBookEdit(slot, pages, title);
        }
        else if (id == 0x2D) { // recipe_book_change_settings（配方书面板开/关 + 过滤）
            // `ajm` 反编译：`this.b = buf.readEnum(dja.class); this.c = readBoolean(); this.d = readBoolean();`
            //   readEnum = 读 1 字节**枚举序号**；dja = RecipeBookType（CRAFTING/SMELTING/BLAST/SMOKER）
            // 旧实现**没有这个分支** ⇒ 玩家关掉合成面板后，下次 sendRecipeBookSettings
            // 又会按硬编码值把它打开（玩家的选择被服务端覆盖）。
            int cat = in.getBuffer().readByte();
            boolean open = in.getBuffer().readByte() != 0;
            boolean filtering = in.getBuffer().readByte() != 0;
            if (cat >= 0 && cat < 4) {
                data.recipeBookOpenMask = (data.recipeBookOpenMask & ~(1 << cat))
                    | (open ? 1 << cat : 0);
                data.recipeBookFilterMask = (data.recipeBookFilterMask & ~(1 << cat))
                    | (filtering ? 1 << cat : 0);
            }
        }
        else if (id == 0x2E) { // recipe_book_seen_recipe（客户端标记某配方"已看过"）
            // `ajn` 是单字段 record：`aao.a(dsa.a, ajn::b, ajn::new)` ⇒ 载荷就是一个配方 id 字符串
            String rid = in.readString();
            if (!rid.isEmpty()) data.recipeBookSeen.add(rid);
        }
        else if (id == 0x32) { // serverbound_select_trade（村民交易选中某条报价）
            int sel = in.readVarInt();
            if (merchantWindowId >= 0) {
                MerchantSession ms = openMerchants.get(merchantWindowId);
                if (ms != null) {
                    ms.selectedTrade = sel;
                    // ★ 切换报价必须刷新结果槽 —— 否则输出格还停在上一条交易的产物上，
                    //   玩家会以为"选中的是 A 却给出 B"。
                    MobEntity mv = (MobEntity) EntityManager.getEntities().get(ms.villagerEid);
                    if (mv != null) {
                        fillMerchantResult(ms, mv);
                        sendProcessorContent(merchantWindowId, ms.slots, 3);
                    }
                }
            }
        }

        else if (id == 0x33) { // #15 serverbound_set_beacon_effect: 两个 Optional<MobEffect>(registry id, varint id+1, 0=无)
            // Bug11: 原版 Optional<Holder<MobEffect>> = bool 前缀 + varint 0 基注册表 id
            // (曾按 "varint id+1, 无前缀" 解析 -> 读到 bool 当 id, 效果全错/全无)
            boolean hasP = in.getBuffer().readByte() != 0;
            int primary = hasP ? in.readVarInt() : -1;
            boolean hasS = in.getBuffer().readByte() != 0;
            int secondary = hasS ? in.readVarInt() : -1;
            handleSetBeaconEffect(primary, secondary);
        }

        else if (id == 0x35) { // #29 serverbound_update_command_block: pos + command + mode + flags
            int[] cbPos = in.readPosition();
            String cbCmd = in.readString();
            int cbMode = in.readVarInt();
            byte cbFlags = in.getBuffer().readByte();
            handleSetCommandBlock(cbPos, cbCmd, cbMode, cbFlags);
        }

        else if (id == 0x3B) { // serverbound_sign_update: 客户端编辑告示牌完成回传
            int[] spos = in.readPosition();
            boolean isFront = in.getBuffer().readBoolean();
            java.util.List<String> lines = new java.util.ArrayList<>(4);
            for (int i = 0; i < 4; i++) lines.add(in.readString());
            updateSignText(spos[0], spos[1], spos[2], isFront, lines);
        }

        else if (id == 0x11) { // serverbound_container_click (1.21.11 用 HashedStack 编码物品)
            int windowId = in.readVarInt();
            int stateId = in.readVarInt();
            int slotNum = in.readShort();
            int buttonNum = in.readByte();
            int clickTypeId = in.readVarInt();
            int changedSlotsCount = in.readVarInt();
            for (int i = 0; i < changedSlotsCount; i++) {
                in.readShort();                 // slot key (Int2ObjectMap)
                skipHashedStack(in);           // HashedStack: Optional + item + count + HashedPatchMap
            }
            int carriedItemIdFromPacket = skipHashedStack(in); // carried item 也是 HashedStack
            // 注意: 容器点击不发送 AcknowledgeBlockChange(0x04), 该包仅 UseItem 需要

            // slotNum == -999 表示点击窗口外(丢弃/拖拽开始或结束)
            if (slotNum == -999) {
                if (clickTypeId == 5) {
                    // Bug36: 拖拽的开始(0/4/8)与结束(2/6/10)都在 slot=-999, 曾被直接丢弃
                    // -> 服务端从未执行分发, 客户端预测被关窗后的全量同步抹掉("退出背包归零")。
                    handleDragClick(windowId, slotNum, buttonNum);
                    return;
                }
                if (carriedItemCount > 0 && (clickTypeId == 0 || clickTypeId == 4)) {
                    // 原版: 左键(0)=丢整组, 右键(1)=丢一个
                    ItemMeta cm = carriedSnapshot();
                    int drop = (buttonNum == 0 || !cm.isEmpty()) ? carriedItemCount : 1;
                    drop = Math.min(drop, carriedItemCount);
                    dropItemInFront(carriedItemId, drop, cm);
                    carriedItemCount -= drop;
                    if (carriedItemCount <= 0) {
                        carriedItemId = 0;
                        carriedItemCount = 0;
                        clearCarriedMeta();
                    }
                    sendCarriedItem();
                }
                return;
            }

            var invClickEvent = EVENTS.fire(new InventoryClickEvent(
                    this, windowId, slotNum, clickTypeId, buttonNum));
            if (invClickEvent.isCancelled()) return;

            var pluginInv = openPluginMenus.get(windowId);
            if (pluginInv != null) {
                var ct = switch (clickTypeId) {
                    case 1 -> com.CharunCore.server.plugin.api.InventoryClickContext.ClickType.QUICK_MOVE;
                    case 2 -> com.CharunCore.server.plugin.api.InventoryClickContext.ClickType.SWAP;
                    case 3 -> com.CharunCore.server.plugin.api.InventoryClickContext.ClickType.CLONE;
                    case 4 -> com.CharunCore.server.plugin.api.InventoryClickContext.ClickType.THROW;
                    case 5 -> com.CharunCore.server.plugin.api.InventoryClickContext.ClickType.QUICK_CRAFT;
                    case 6 -> com.CharunCore.server.plugin.api.InventoryClickContext.ClickType.DOUBLE_CLICK;
                    default -> buttonNum == 1
                            ? com.CharunCore.server.plugin.api.InventoryClickContext.ClickType.PICKUP_HALF
                            : com.CharunCore.server.plugin.api.InventoryClickContext.ClickType.PICKUP;
                };
                com.CharunCore.server.plugin.api.InventoryClickContext pc =
                        new com.CharunCore.server.plugin.api.InventoryClickContext(
                                this, pluginInv, slotNum, buttonNum, ct);
                pluginInv.dispatchClick(pc);
                if (!openPluginMenus.containsKey(windowId)) {
                    sendCarriedItem();
                    return;
                }
                if (pc.isCancelled()) {
                    sendPluginMenuContent(windowId, pluginInv);
                    sendCarriedItem();
                    return;
                }
                if (pc.isHandled()) {
                    sendPluginMenuContent(windowId, pluginInv);
                    return;
                }
            }

            switch (clickTypeId) {
                case 0 -> handleContainerClick(windowId, slotNum, buttonNum);
                case 1 -> handleShiftClick(windowId, slotNum);
                case 2 -> handleSwapClick(windowId, slotNum, buttonNum);
                case 3 -> handleCloneClick(windowId, slotNum);
                case 4 -> handleThrowClick(windowId, slotNum, buttonNum);
                case 5 -> handleDragClick(windowId, slotNum, buttonNum);
                case 6 -> handleDoubleClickCollect(windowId);
                default -> { /* 未知点击类型忽略 */ }
            }
        }

        // ── CLOSE WINDOW ─────────────────────────────────────────────────────
        else if (id == 0x12) { // close_window (serverbound)
            int closedWindowId = in.getBuffer().readByte();
            closeWindowCleanup(closedWindowId);
        }

        // ── PLACE RECIPE (配方书点击填充) ─────────────────────────────────────
        else if (id == 0x26) { // SERVERBOUND_PLACE_RECIPE — 客户端点击配方书触发
            int windowId = in.readVarInt();   // ContainerID = varint
            int recipeId = in.readVarInt();   // 服务端自分配的 displayId
            in.readByte();                    // makeAll (useMaxItems) — 暂忽略
            RecipeRegistry.Recipe r = RECIPE_BOOK_BY_ID.get(recipeId);
            if (r == null) return;
            r = pickCraftableVariant(r, windowId == 0);
            if (windowId == 0) {
                // 玩家随身 2×2 网格(槽 1-4 ↔ grid[0,1,3,4]); 仅支持能放入 2×2 的配方
                if (!r.fits2x2()) return;
                // 先把 2×2 现有物品放回背包
                for (int s : new int[]{1, 2, 3, 4}) {
                    if (data.inventoryIds[s] > 0 && data.inventoryCounts[s] > 0) {
                        // Bug4/33: 带组件物品退回不丢 NBT
                        ItemMeta gm = playerSlotMeta(s);
                        int got = pickupItemCount(data.inventoryIds[s], data.inventoryCounts[s],
                                gm.enchants(), gm.potion(), gm.customName(), gm.damage(),
                                gm.trimMaterial(), gm.trimPattern());
                        if (got < data.inventoryCounts[s])
                            dropItemInFront(data.inventoryIds[s], data.inventoryCounts[s] - got, gm);
                        data.inventoryIds[s] = 0;
                        data.inventoryCounts[s] = 0;
                        writePlayerSlotMeta(s, null);
                    }
                }
                int[] g2s = {1, 2, 0, 3, 4}; // grid[0..4] → 玩家槽(下标2未用)
                int[] gidx = {0, 1, 3, 4};
                // shapeless 配方原料紧凑存放在 grid[0..n-1], 直接按 2×2 下标取会漏掉 grid[2]
                // 这一味(蘑菇煲只剩 2 味); 无序匹配只看频率, 顺序摆进 4 格即可。
                int[] cellItem = new int[4];
                if (r.shapeless) {
                    int k = 0;
                    for (int gi2 = 0; gi2 < 9 && k < 4; gi2++) {
                        if (r.grid[gi2] > 0) cellItem[k++] = r.grid[gi2];
                    }
                } else {
                    for (int k = 0; k < 4; k++) cellItem[k] = r.grid[gidx[k]];
                }
                for (int k = 0; k < 4; k++) {
                    int gi = gidx[k];
                    int needId = cellItem[k];
                    if (needId <= 0) continue;
                    int src = findCraftingSrcById(needId);
                    int slot = g2s[gi];
                    if (src >= 0) {
                        data.inventoryIds[slot] = needId;
                        data.inventoryCounts[slot] = 1;
                        data.inventoryCounts[src]--;
                        if (data.inventoryCounts[src] <= 0) {
                            data.inventoryIds[src] = 0;
                            data.inventoryCounts[src] = 0;
                        }
                    } else {
                        data.inventoryIds[slot] = 0;
                        data.inventoryCounts[slot] = 0;
                    }
                }
                sendInventoryUpdate();
                updateCraftingResult(0);
                return;
            }
            if (!openCraftingGrids.containsKey(windowId)) return; // 仅工作台窗口(windowId>0)支持
            String[] grid = openCraftingGrids.get(windowId);
            int[] counts = openCraftingCounts.get(windowId);
            // 先把当前网格已有物品放回背包（原实现直接清空 → 已放的原料静默丢失）
            ItemMeta[] rbMetas = openGridMetas.get(windowId);
            for (int gi = 0; gi < 9; gi++) {
                if (grid[gi] != null && counts[gi] > 0) {
                    int oldId = BlockManager.getItemIdByName(grid[gi]);
                    if (oldId > 0) {
                        ItemMeta gm = rbMetas != null && gi < rbMetas.length && rbMetas[gi] != null
                                ? rbMetas[gi] : ItemMeta.EMPTY;
                        int got = pickupItemCount(oldId, counts[gi], gm.enchants(), gm.potion(),
                                gm.customName(), gm.damage(), gm.trimMaterial(), gm.trimPattern());
                        if (got < counts[gi]) dropItemInFront(oldId, counts[gi] - got, gm);
                    }
                }
                grid[gi] = null; counts[gi] = 0;
                if (rbMetas != null && gi < rbMetas.length) rbMetas[gi] = null;
            }
            // 逐格从背包找料并扣减（原实现只写快照不扣背包 → 配方书点选=白嫖合成）
            for (int gi = 0; gi < 9; gi++) {
                int needId = r.grid[gi]; // 新配方引擎: grid 是 itemId
                if (needId <= 0) continue;
                String itemName = BlockManager.itemIdToName(needId);
                if (itemName == null) continue;
                int src = findCraftingSrcById(needId);
                if (src >= 0) {
                    grid[gi] = itemName;
                    counts[gi] = 1;
                    data.inventoryCounts[src]--;
                    if (data.inventoryCounts[src] <= 0) {
                        data.inventoryIds[src] = 0;
                        data.inventoryCounts[src] = 0;
                    }
                } else {
                    grid[gi] = null; counts[gi] = 0;
                }
            }
            sendCraftingTableContent(windowId);
            updateCraftingResult(windowId);
            // 【修复】曾漏掉 sendInventoryUpdate → 扣背包后未通知客户端，UI 仍显示原 8 块
            // 但服务端 grid 已放 4 块，玩家拿结果后再关窗会归还重复造成复制。
            sendInventoryUpdate();
        }

        // ── NAME ITEM (铁砧重命名: 客户端在铁砧输入名字触发) ──────────────────
        // 1.21.11 serverbound 包号：0x2c=pong、0x2f=name_item（protocol_ref 权威）。
        // 曾用 0x2c → 把 pong 的 i32 载荷当窗口/名字读 → 改名无效甚至误解析。
        else if (id == 0x2f) { // SERVERBOUND_NAME_ITEM — name(string)（1.21.11 无 container_id 字段）
            String newName = in.readString();
            if (newName == null) newName = "";
            if (newName.length() > 50) newName = newName.substring(0, 50);
            for (java.util.Map.Entry<Integer, ContainerStore.Pos> e : openAnvil.entrySet()) {
                ContainerStore.AnvilData ad =
                    ContainerStore.anvil(e.getValue());
                if (ad != null) {
                    ad.rename = newName;
                    ad.version++;
                    recomputeAnvil(e.getKey());
                }
            }
        }
    }

    /**
     * 攻击非玩家实体（生物 / 末影龙子部件）。
     * 由 0x19 SERVERBOUND_INTERACT 在目标不是玩家时回落调用。
     */
    private void attackMob(int targetEntityId) {
        Entity target =
            EntityManager.resolveInteractTarget(targetEntityId);
        if (target instanceof LivingEntity living) {
            if (living.deathTime > 0) return;
            if (living.health <= 0) return;
            // 原版攻击范围约 3 格(实体中心距 3.5 内, 含垂直差) —— 防隔墙/隔远打怪
            double adx = living.x - this.x;
            double ady = living.y - this.y;
            double adz = living.z - this.z;
            if (adx * adx + ady * ady + adz * adz > 3.5 * 3.5) return;
            // 创造/旁观左键实体不造成伤害(原版 Creative/Spectator 穿透实体) —— 修复 P2-3
            if (this.gameMode == 3) return;
            // 原版: 打不到自己驯服的宠物
            if (living instanceof MobEntity pm && pm.tamed
                    && this.uuid.equals(pm.owner)) return;

            int weaponId = data.inventoryIds[36 + heldItemSlot];
            String weaponName = weaponId > 0
                ? BlockManager.itemIdToName(weaponId) : null;
            float baseDamage = getAttackDamage(weaponName);
            float cooldownMs = getAttackCooldownMs(weaponName);

            // 近战附魔读取(锋利/击退/火焰) — slot 36..44 为主手槽
            int heldSlot = 36 + heldItemSlot;
            int sharpness = data.getSlotEnchant(heldSlot,
                BlockManager.getEnchantId("sharpness"));
            int knockbackLvl = data.getSlotEnchant(heldSlot,
                BlockManager.getEnchantId("knockback"));
            int fireAspect = data.getSlotEnchant(heldSlot,
                BlockManager.getEnchantId("fire_aspect"));

            long now = System.currentTimeMillis();
            long elapsed = now - this.lastAttackTime;
            float progress = Math.min(1.0f, elapsed / cooldownMs);
            boolean isCrit = progress > 0.9f && !this.onGround
                             && this.y < this.lastY && !this.sprinting;
            float damage = baseDamage * (0.2f + progress * progress * 0.8f);
            if (sharpness > 0) damage += (float) sharpness * 0.5f + 0.5f; // 锋利: +0.5*lvl+0.5
            // 亡灵克星/节肢克星 + 力量/虚弱状态效果(曾全部无实现)
            int smite = data.getSlotEnchant(heldSlot, BlockManager.getEnchantId("smite"));
            if (smite > 0 && isUndeadMob(living)) damage += 2.5f * smite;
            int bane = data.getSlotEnchant(heldSlot, BlockManager.getEnchantId("bane_of_arthropods"));
            if (bane > 0 && isArthropod(living)) damage += 2.5f * bane;
            damage += effectMeleeBonus();
            if (damage < 0.0f) damage = 0.0f;
            if (isCrit) damage *= 1.5f;
            // 重锤: 密度(下落加伤)/破甲/风爆
            MaceBonus mb = computeMaceBonus(heldSlot, weaponName, this.fallDistance, 0);
            damage += mb.dmg;
            // 三叉戟近战: 对水生额外伤害
            int impalingLvl = data.getSlotEnchant(heldSlot,
                BlockManager.getEnchantId("impaling"));
            if ("trident".equals(weaponName) && impalingLvl > 0 && isAquaticMob(living.typeName)) {
                damage += impalingLvl * 2.5f;
            }
            this.lastAttackTime = now;

            // P4-2: 记录玩家为击杀者, 由 MobEntity.onDeath 统一生成可拾取经验球
            living.lastAttacker = this;

            var dmgByEntity = EVENTS.fire(new EntityDamageByEntityEvent(
                    living, this, damage, "player"));
            if (dmgByEntity.isCancelled()) return;
            damage = dmgByEntity.getAmount();

            living.damage(damage, "player");

            // 火焰附加: 点燃目标 fire_aspect*lvl 秒(80 刻/级)
            if (fireAspect > 0) {
                living.fireTicks = Math.max(living.fireTicks, 80 * fireAspect);
            }

            double kdx = living.x - this.x;
            double kdz = living.z - this.z;
            double kh = Math.sqrt(kdx * kdx + kdz * kdz);
            if (kh > 0.001 && !(living instanceof EnderDragonEntity)) {
                double kb = this.sprinting ? 0.8 : 0.4;
                if (knockbackLvl > 0) kb += 0.5 * knockbackLvl;
                kb += mb.kb;
                // 【#81】目标击退抗性（铁傀儡/监守者 1.0 ⇒ 完全不动）
                kb *= (1.0 - (living instanceof MobEntity me ? me.knockbackResistance() : 0.0));
                living.vx += kdx / kh * kb;
                living.vz += kdz / kh * kb;
                living.vy = Math.max(living.vy, 0.25 + mb.kbUp);
            }

            if (isCrit) {
                broadcastAnimation(living.id, 4);
                sendSoundAt("minecraft:entity.player.attack.crit", living.x, living.y, living.z, 1.0f, 1.0f);
            } else {
                sendSoundAt(progress > 0.9f
                        ? "minecraft:entity.player.attack.strong"
                        : "minecraft:entity.player.attack.weak",
                    living.x, living.y, living.z, 1.0f, 1.0f);
            }
            broadcastAnimation(this.eid, 0);

            if (this.gameMode == 0) {
                addExhaustion(0.1f);
                if (weaponName != null) {
                    damageHeldItem(36 + heldItemSlot,
                        weaponName.endsWith("_sword") || weaponName.endsWith("_axe") ? 1 : 2);
                }
            }

            if (living.health <= 0) {
                // P4-4: 不再直接 addExperience; 经验球由 MobEntity.onDeath 经 EntityManager.spawnExperienceOrbs 生成。
                // 成就系统：击杀生物事件 (P12)
                AdvancementManager.onMobKill(this, living.typeName);
                StatisticsManager.add(this, "killed", living.typeName, 1);
            }
        }
    }

    /** P4-6: 读取当前主手武器的抢夺(looting)附魔等级。 */
    public int getLootingLevel() {
        int slot = 36 + heldItemSlot;
        return data.getSlotEnchant(slot, BlockManager.getEnchantId("looting"));
    }

    // =========================================================================
    // COMMAND HANDLER
    // =========================================================================

    /**
     * Handles a command string (the '/' has already been stripped).
     * Sends feedback via system message to the executing player only.
     */
    // =========================================================================
    // 权限 / OP 持久化 (Creative P1-2)
    // =========================================================================
    /** 是否为 OP。未配置任何 OP(ops.json 为空/不存在)时返回 true 以保持与原"全员可执指令"行为一致, 避免首玩家被锁; 一旦配置则仅 OP 可执行管理指令。 */
    /** 玩家 OP 等级 (0-5)。ops.json 为空时为 5(开发模式); UUID 优先匹配防改名漂移。 */
    /**
     * 【#109】`/execute as` 期间临时覆盖权限等级；-1 = 不覆盖。
     *
     * <p>★★★ 原版 `/execute as &lt;target&gt; run &lt;cmd&gt;` 的权限**跟着原始来源走**
     * （`CommandSourceStack.withEntity()` 不改 `permissionLevel`）—— 不是跟着目标实体。
     * 本项目内层命令是"用目标玩家重新分发"的，会重新查目标自己的 OP 等级 ⇒ 必须显式覆盖，
     * 否则 OP 执行 `/execute as 普通玩家 run <Lv2 命令>` 会被误判成权限不足。
     */
    public int commandLevelOverride = -1;

    public int opLevel() {
        if (commandLevelOverride >= 0) return commandLevelOverride;
        return OpList.level(this.uuid, this.username);
    }

    private boolean isOp() {
        return opLevel() >= 1;
    }

    /** 连接 IP(登录握手时记录), 供 /ban-ip 取在线玩家 IP 与断线重连判定。 */
    public volatile String remoteIp;

    /**
     * 最近一次 PVP 伤害来源玩家名 + 当时的世界刻。判据归属要用"新鲜度"过滤:
     * 只记名字的话, 被谁打过一次之后死于岩浆/摔落也会算成 PVP 击杀。
     * 原版是 LivingEntity.lastHurtByPlayer + 100 tick 回收窗口。
     */
    public volatile String lastKillerName;
    public volatile long lastKillerTick = -1000;

    /**
     * 死亡结算用的"最近 PVP 击杀者": 只在原版 100 tick 回收窗口内认人, 取出后清空,
     * 避免一次 PVP 伤害之后所有死亡(岩浆/摔落/溺亡)都被记成玩家击杀。
     */
    public NetworkHandler recentKiller() {
        String name = lastKillerName;
        long tick = lastKillerTick;
        lastKillerName = null;
        if (name == null || Main.worldAge - tick > 100) return null;
        return player(name);
    }

    /** 取纯 IP 字符串(去掉前导斜杠与端口)。 */
    public static String ipOf(ChannelHandlerContext ctx) {
        if (ctx == null) return null;
        if (!(ctx.channel().remoteAddress() instanceof java.net.InetSocketAddress a)) return null;
        return a.getAddress() == null ? null : a.getAddress().getHostAddress();
    }
    private void addOp(String name) { OpList.addOp(name, 4); }
    private void removeOp(String name) { OpList.removeOp(name); }

    /** 禁言表: uuid → 解禁时间戳(ms)。 */
    private static final java.util.Map<java.util.UUID, Long> MUTED_UNTIL = new java.util.concurrent.ConcurrentHashMap<>();

    private static final java.util.Set<String> ADMIN_COMMANDS = java.util.Set.of(
        "op","deop","gamemode","gm","kick","difficulty","gamerule","time","weather","give","world",
        "spawnpoint","setblock","fill","clone","clear","kill","heal","feed","summon","effect",
        "enchant","xp","experience","tp","tphere","invsee");

    // =========================================================================
    // @ 目标选择器 (Creative P1-1) —— 委托给通用选择器解析层, 不重复实现。
    // 玩家型指令统一走 resolvePlayers(@a/@p/@r/@s + 用户名匹配); @e 由解析层
    // 留给实体型指令, 玩家指令中不返回实体。
    // =========================================================================
    private java.util.List<NetworkHandler> resolveSelector(String sel) {
        return EntitySelector.resolvePlayers(sel, this);
    }

    /** 【#89】某列最高的非空气方块 y（`/spreadplayers` 落地用）。 */
    private static int topSolidY(DimensionType dim, int x, int z) {
        for (int y = 319; y > -64; y--) {
            String n = BlockStateHelper.getName(WorldManager.getBlockState(dim, x, y, z));
            if (n != null && !"air".equals(n) && !"cave_air".equals(n)) return y;
        }
        return 64;
    }

    private void handleCommand(ChannelHandlerContext ctx,String cmd) {
        if (Server.get().getPluginManager()
                .dispatchCommand(new com.CharunCore.server.plugin.api.Player(this), cmd)) {
            return;
        }
        var cmdEvent = EVENTS.fire(new PlayerCommandPreprocessEvent(this, cmd));
        if (cmdEvent.isCancelled()) return;
        cmd = cmdEvent.getCommand();
        System.out.println("[命令] " + username + ": /" + cmd);
        String[] parts = cmd.split("\\s+");
        if (parts.length == 0) return;
        String cmd0 = parts[0].toLowerCase();

        // MARK_SPREAD
        // 【#89】控制台专属命令：玩家侧根本没有 case（`stop`/`end`/`shutdown`/`reloadplugins`/
        //   `rp` 只在 `ConsoleCommandHandler` 里实现，`config` 两边都没有）
        //   ⇒ 旧行为是先过 Lv4/Lv5 校验、再落 default 报"未知命令"，既误导又浪费一次校验。
        if (Permissions.isConsoleOnly(cmd0)) {
            sendFeedback("该命令只能在服务器控制台执行: /" + cmd0, "red");
            return;
        }

        // OP 分级权限校验: /tp 单目标(传送到玩家) = Lv1, 其余 tp = Lv2
        int required = Permissions.requiredLevel(cmd0);
        if ((cmd0.equals("tp") || cmd0.equals("teleport")) && parts.length == 2) required = 1;
        if (required > opLevel()) {
            sendFeedback("权限不足: 需要 OP Lv" + required + " (你当前 Lv" + opLevel() + ")", "red");
            return;
        }

        // 【#88 红测】复现旧行为：这四个命令没有 case ⇒ 报"未知命令"
        if (LEGACY_CMD_FILL && java.util.Set.of("tppa", "tphere", "tp2", "rename").contains(cmd0)) {
            sendFeedback("未知命令: " + cmd0, "red");
            return;
        }

        // 【#88 红测】复现旧行为：这四个命令没有 case ⇒ 报"未知命令"
        if (LEGACY_CMD_FILL && java.util.Set.of("tppa", "tphere", "tp2", "rename").contains(cmd0)) {
            sendFeedback("未知命令: " + cmd0, "red");
            return;
        }

        switch (cmd0) {

            // /time set <ticks|day|night|noon|midnight>
            // /time add <ticks>
            // /time query daytime|gametime|day
            case "time" -> {
                if (parts.length < 2) { sendFeedback("用法: /time set|add|query <值>", "red"); return; }
                switch (parts[1].toLowerCase()) {
                    case "set" -> {
                        if (parts.length < 3) { sendFeedback("用法: /time set <值>", "red"); return; }
                        long val = parseTimeValue(parts[2]);
                        if (val < 0) { sendFeedback("未知时间值: " + parts[2], "red"); return; }
                        Main.dayTime = val % 24000;
                        broadcastTime();
                        broadcastSystemMessage("[服务器] 时间已设置为 " + Main.dayTime, "gray");
                    }
                    case "add" -> {
                        if (parts.length < 3) { sendFeedback("用法: /time add <ticks>", "red"); return; }
                        try {
                            Main.dayTime = (Main.dayTime + Long.parseLong(parts[2])) % 24000;
                            broadcastTime();
                            sendFeedback("时间已增加 " + parts[2] + " ticks", "gray");
                        } catch (NumberFormatException e) { sendFeedback("无效数字: " + parts[2], "red"); }
                    }
                    case "query" -> {
                        if (parts.length < 3) { sendFeedback("用法: /time query daytime|gametime|day", "red"); return; }
                        switch (parts[2].toLowerCase()) {
                            case "daytime"  -> sendFeedback("当前游戏时间: " + Main.dayTime, "gray");
                            case "gametime" -> sendFeedback("总世界龄: " + Main.worldAge, "gray");
                            case "day"      -> sendFeedback("当前天数: " + (Main.worldAge / 24000), "gray");
                            default         -> sendFeedback("未知 query 类型: " + parts[2], "red");
                        }
                    }
                    default -> sendFeedback("用法: /time set|add|query <值>", "red");
                }
            }

            // /tp <x> <y> <z>
            // /tp <player>
            case "tp", "teleport" -> {
                try {
                    boolean coordForm = false;
                    double tx = 0, ty = 0, tz = 0;
                    if (parts.length >= 4) {
                        tx = parseRelCoord(parts[1], x); ty = parseRelCoord(parts[2], y); tz = parseRelCoord(parts[3], z);
                        coordForm = true;
                    }
                    if (coordForm) {
                        if (parts.length >= 5) {
                            for (NetworkHandler t : resolveSelector(parts[4])) {
                                teleportPlayer(t, tx, ty, tz);
                                if (t.ctx != null) t.sendFeedback("已传送到 " + tx + " " + ty + " " + tz, "gray");
                            }
                            sendFeedback("已传送目标到坐标", "gray");
                        } else {
                            teleportPlayer(this, tx, ty, tz);
                            sendFeedback("已传送到 " + tx + " " + ty + " " + tz, "gray");
                        }
                    } else if (parts.length == 2) {
                        java.util.List<NetworkHandler> ts = resolveSelector(parts[1]);
                        if (ts.isEmpty()) { sendFeedback("目标不存在: " + parts[1], "red"); return; }
                        for (NetworkHandler t : ts) teleportPlayer(this, t.x, t.y, t.z);
                        sendFeedback("已传送到 " + parts[1], "gray");
                    } else if (parts.length == 3) {
                        // /tp <源> <目的>
                        java.util.List<NetworkHandler> dst = resolveSelector(parts[2]);
                        if (dst.isEmpty()) { sendFeedback("目标不存在: " + parts[2], "red"); return; }
                        NetworkHandler d = dst.get(0);
                        for (NetworkHandler s : resolveSelector(parts[1])) teleportPlayer(s, d.x, d.y, d.z);
                        sendFeedback("已传送 " + parts[1] + " 到 " + parts[2], "gray");
                    } else {
                        sendFeedback("用法: /tp <x> <y> <z> [目标] | /tp <目标> | /tp <源> <目的>", "red");
                    }
                } catch (NumberFormatException e) { sendFeedback("无效坐标", "red"); }
            }

            // /tpa <玩家> | /tpahere <玩家> | /tpaccept | /tpdeny
            case "tpa", "tpahere", "tppa" -> {
                // MARK_CMD_FILL
                // ★【#88】`tppa` 在 `Permissions` 里登记了 Lv0，但 switch 里没有 case
                //   ⇒ 普通玩家输入报"未知命令"。语义与 `tpa` 相同（请求传送到对方）。
                if (parts.length < 2) { sendFeedback("用法: /" + cmd0 + " <玩家>", "red"); return; }
                NetworkHandler target = resolveSelector(parts[1]).stream().findFirst().orElse(null);
                if (target == null) { sendFeedback("玩家不在线: " + parts[1], "red"); return; }
                TpaSystem.request(this, target, cmd0.equals("tpahere"));
            }
            case "tpaccept" -> {
                if (!TpaSystem.accept(this)) {
                    sendFeedback("没有待处理的传送请求", "red");
                }
            }
            case "tpdeny" -> {
                if (!TpaSystem.deny(this)) {
                    sendFeedback("没有待处理的传送请求", "red");
                }
            }

            // /tphere <玩家> —— 把目标传送到自己位置（Lv2）
            case "tphere" -> {
                if (parts.length < 2) { sendFeedback("用法: /tphere <玩家>", "red"); return; }
                NetworkHandler th = resolveSelector(parts[1]).stream().findFirst().orElse(null);
                if (th == null) { sendFeedback("玩家不在线: " + parts[1], "red"); return; }
                if (th == this) { sendFeedback("不能把自己传送到自己", "red"); return; }
                if (th.currentDim != this.currentDim) {
                    sendFeedback("目标在其它维度，先让对方 /world 过来", "red");
                    return;
                }
                teleportPlayer(th, this.x, this.y, this.z);
                sendFeedback("已把 " + th.username + " 传送到你身边", "gray");
                th.sendFeedback("被 " + this.username + " 传送了", "gray");
            }

            // /tp2 <玩家> —— 传送到目标（Lv2，等价 /tp <玩家>）
            case "tp2" -> {
                if (parts.length < 2) { sendFeedback("用法: /tp2 <玩家>", "red"); return; }
                NetworkHandler t2 = resolveSelector(parts[1]).stream().findFirst().orElse(null);
                if (t2 == null) { sendFeedback("玩家不在线: " + parts[1], "red"); return; }
                if (t2.currentDim != this.currentDim) {
                    sendFeedback("目标在其它维度，先 /world 过去", "red");
                    return;
                }
                teleportPlayer(this, t2.x, t2.y, t2.z);
                sendFeedback("已传送到 " + t2.username, "gray");
            }

            // /spreadplayers <中心x> <中心z> <最小间距> <最大半径> [目标...]
            case "spreadplayers" -> {
                if (LEGACY_CONSOLE_CMD) { sendFeedback("未知命令: spreadplayers", "red"); return; }
                if (parts.length < 5) {
                    sendFeedback("用法: /spreadplayers <中心x> <中心z> <最小间距> <最大半径> [目标]", "red");
                    return;
                }
                double scx, scz, minGap, maxR;
                try {
                    scx = Double.parseDouble(parts[1]);
                    scz = Double.parseDouble(parts[2]);
                    minGap = Math.max(1.0, Double.parseDouble(parts[3]));
                    maxR = Math.max(minGap, Double.parseDouble(parts[4]));
                } catch (NumberFormatException e) {
                    sendFeedback("参数必须是数字: /spreadplayers <x> <z> <间距> <半径> [目标]", "red");
                    return;
                }
                java.util.List<NetworkHandler> spreadTargets = new java.util.ArrayList<>();
                if (parts.length >= 6) {
                    for (int i = 5; i < parts.length; i++) spreadTargets.addAll(resolveSelector(parts[i]));
                    if (spreadTargets.isEmpty()) { sendFeedback("目标不存在", "red"); return; }
                } else {
                    spreadTargets.add(this);
                }
                java.util.List<double[]> placed = new java.util.ArrayList<>();
                java.util.Random rnd = new java.util.Random();
                int moved = 0, failed = 0;
                for (NetworkHandler t : spreadTargets) {
                    if (t.currentDim != this.currentDim) { failed++; continue; }
                    double[] pos = null;
                    for (int attempt = 0; attempt < 64 && pos == null; attempt++) {
                        double ang = rnd.nextDouble() * Math.PI * 2.0;
                        double rr = Math.sqrt(rnd.nextDouble()) * maxR;   // 面积均匀
                        double px = scx + Math.cos(ang) * rr;
                        double pz = scz + Math.sin(ang) * rr;
                        boolean ok = true;
                        for (double[] q : placed) {
                            if (Math.hypot(q[0] - px, q[1] - pz) < minGap) { ok = false; break; }
                        }
                        if (ok) pos = new double[]{px, pz};
                    }
                    if (pos == null) { failed++; continue; }
                    int top = topSolidY(t.currentDim, (int) Math.floor(pos[0]),
                            (int) Math.floor(pos[1]));
                    teleportPlayer(t, pos[0], top + 1.0, pos[1]);
                    placed.add(pos);
                    moved++;
                }
                sendFeedback("已撒开 " + moved + " 个目标"
                        + (failed > 0 ? "，" + failed + " 个失败（跨维度或找不到落点）" : ""), "gray");
            }

            // /rename <名字...> —— 重命名手持物品（Lv2）
            case "rename" -> {
                if (parts.length < 2) { sendFeedback("用法: /rename <名字>", "red"); return; }
                int rslot = 36 + heldItemSlot;
                if (data.inventoryIds[rslot] <= 0 || data.inventoryCounts[rslot] <= 0) {
                    sendFeedback("手中没有物品", "red");
                    return;
                }
                String newName = String.join(" ",
                        java.util.Arrays.copyOfRange(parts, 1, parts.length)).trim();
                if (newName.isEmpty()) { sendFeedback("名字不能为空", "red"); return; }
                data.inventoryCustomName[rslot] = newName;
                savePlayerData();
                sendInventoryUpdate();
                sendFeedback("已重命名为 " + newName, "green");
            }

            // /gamemode <survival|creative|adventure|spectator|0|1|2|3>
            case "gamemode", "gm" -> {
                if (parts.length < 2) { sendFeedback("用法: /gamemode <模式> [目标]", "red"); return; }
                int mode = parseGameMode(parts[1]);
                if (mode < 0) { sendFeedback("未知游戏模式: " + parts[1], "red"); return; }
                final int finalMode = mode;
                // 目标: 默认自己; 提供第三段则按 @ 选择器/用户名解析(原版 /gamemode <模式> [目标])
                java.util.List<NetworkHandler> targets;
                if (parts.length >= 3) {
                    targets = resolveSelector(parts[2]);
                    if (targets.isEmpty()) { sendFeedback("目标不存在: " + parts[2], "red"); return; }
                } else {
                    targets = java.util.List.of(this);
                }
                String[] names = {"survival", "creative", "adventure", "spectator"};
                for (NetworkHandler t : targets) {
                    if (t.ctx != null) {
                        // Change Game State reason 3 = change game mode
                        t.sendPacket(t.ctx, 0x26, pb -> { pb.writeByte(3); pb.writeFloat(finalMode); });
                        // 同步飞行能力(创造/旁观允许飞行) —— 修复 P2-4: 指令切模式后也能飞行
                        t.allowFlight = (finalMode == 1 || finalMode == 3);
                        t.sendAbilitiesUpdate();
                    }
                    // 更新全体 tab-list 中的游戏模式
                    for (NetworkHandler h : players.values()) {
                        if (h.ctx == null) continue;
                        h.sendPacket(h.ctx, 0x44, pb -> {
                            pb.writeByte(0x04); // UPDATE_GAME_MODE action
                            pb.writeVarInt(1);
                            pb.writeUUID(t.uuid);
                            pb.writeVarInt(finalMode);
                        });
                    }
                    int oldMode = t.gameMode;
                    t.gameMode = mode;
                    t.syncEntityVisibilityToOthers(oldMode);
                    broadcastSystemMessage("[服务器] " + t.username + " 的游戏模式已改为 " + names[finalMode], "gray");
                }
            }

            // /forceload —— 常驻区块(生电农场前提): 玩家离开后区块仍在内存且继续参与随机刻
            case "forceload" -> {
                String sub = parts.length >= 2 ? parts[1].toLowerCase() : "list";
                DimensionType fd = this.currentDim;
                int pcx = ((int) Math.floor(this.x)) >> 4;
                int pcz = ((int) Math.floor(this.z)) >> 4;
                if (sub.equals("add") || sub.equals("remove")) {
                    boolean add = sub.equals("add");
                    int x1 = pcx, z1 = pcz, x2 = pcx, z2 = pcz;
                    if (parts.length >= 6) {
                        try {
                            x1 = Integer.parseInt(parts[2]) >> 4; z1 = Integer.parseInt(parts[3]) >> 4;
                            x2 = Integer.parseInt(parts[4]) >> 4; z2 = Integer.parseInt(parts[5]) >> 4;
                        } catch (NumberFormatException ex) {
                            sendFeedback("用法: /forceload " + sub
                                + " [<x1> <z1> <x2> <z2>]  (方块坐标, 缺省为脚下区块)", "red");
                            return;
                        }
                    } else if (parts.length >= 4) {
                        try {
                            x1 = Integer.parseInt(parts[2]) >> 4; z1 = Integer.parseInt(parts[3]) >> 4;
                            x2 = x1; z2 = z1;
                        } catch (NumberFormatException ex) {
                            sendFeedback("用法: /forceload " + sub + " <x> <z>", "red");
                            return;
                        }
                    }
                    int n = 0;
                    for (int cx = Math.min(x1, x2); cx <= Math.max(x1, x2); cx++) {
                        for (int cz = Math.min(z1, z2); cz <= Math.max(z1, z2); cz++) {
                            if (add) { WorldManager.addForceLoad(fd, cx, cz); n++; }
                            else if (WorldManager.removeForceLoad(fd, cx, cz)) n++;
                        }
                    }
                    sendFeedback((add ? "已设为常驻: " : "已取消常驻: ") + n
                        + " 个区块 (" + fd.key + ", 当前共 "
                        + WorldManager.forceLoadedCount(fd) + ")", "green");
                } else if (sub.equals("clear")) {
                    int before = WorldManager.forceLoadedCount(fd);
                    WorldManager.clearForceLoads(fd);
                    sendFeedback("已清除 " + fd.key + " 的 " + before + " 个常驻区块", "green");
                } else {
                    java.util.List<long[]> l = WorldManager.forceLoadedList(fd);
                    StringBuilder sb = new StringBuilder();
                    int shown = 0;
                    for (long[] c : l) {
                        if (shown++ >= 16) { sb.append(" …"); break; }
                        sb.append(c[0]).append(',').append(c[1]).append(' ');
                    }
                    sendFeedback(fd.key + " 常驻区块 " + l.size() + " 个"
                        + (l.isEmpty() ? "" : ": " + sb), "gray");
                    sendFeedback("用法: /forceload add|remove [<x1> <z1> <x2> <z2>] | list | clear", "dark_gray");
                }
            }

            case "locate" -> {
                if (parts.length < 2) {
                    sendFeedback("用法: /locate [structure] <结构名>", "red");
                    sendFeedback("可用结构集: " + String.join(", ",
                        StructureSet.loadAll().keySet()), "gray");
                    return;
                }
                String structureName = (parts.length >= 3 && "structure".equalsIgnoreCase(parts[1])
                    ? parts[2] : parts[1]).toLowerCase();
                if (structureName.startsWith("minecraft:")) {
                    structureName = structureName.substring(10);
                }
                int playerChunkX = ((int) x) >> 4;
                int playerChunkZ = ((int) z) >> 4;
                long seed = WorldManager.getSeed();
                int[] result = locateStructure(structureName, playerChunkX, playerChunkZ, seed);
                if (result == null && (structureName.equals("stronghold") || structureName.equals("strongholds"))) {
                    result = locateStrongholdRing(playerChunkX, playerChunkZ, seed);
                }
                if (result == null) {
                    sendFeedback("未找到结构: " + structureName, "red");
                } else {
                    int structChunkX = result[0];
                    int structChunkZ = result[1];
                    int blockX = structChunkX * 16 + 8;
                    int blockZ = structChunkZ * 16 + 8;
                    sendFeedback("找到 " + structureName + " 在 [" + blockX + ", ~, " + blockZ
                        + "] (相对 " + (structChunkX - playerChunkX) + ", " + (structChunkZ - playerChunkZ) + " 区块)", "green");
                }
            }

            // #33: /place <structure|template> ...
            case "place" -> placeCommand(ctx, parts);

            // /give <物品名> [数量]
            case "give" -> {
                // 语法: /give [目标] <物品> [数量]; 若第二段是 @ 选择器或在线玩家名则视为目标
                java.util.List<NetworkHandler> targets;
                String itemName;
                int amount = 1;
                boolean hasTarget = parts.length >= 3
                    && (parts[1].startsWith("@") || players.values().stream().anyMatch(p -> p.username.equalsIgnoreCase(parts[1])));
                if (hasTarget) {
                    targets = resolveSelector(parts[1]);
                    if (targets.isEmpty()) { sendFeedback("目标不存在: " + parts[1], "red"); return; }
                    itemName = parts[2].startsWith("minecraft:") ? parts[2].substring(10) : parts[2];
                    if (parts.length >= 4) { try { amount = Integer.parseInt(parts[3]); } catch (NumberFormatException e) { } }
                } else {
                    targets = java.util.List.of(this);
                    itemName = parts[1].startsWith("minecraft:") ? parts[1].substring(10) : parts[1];
                    if (parts.length >= 3) { try { amount = Integer.parseInt(parts[2]); } catch (NumberFormatException e) { } }
                }
                int itemId = BlockManager.getItemIdByName(itemName);
                if (itemId <= 0) { sendFeedback("未知物品: " + itemName, "red"); return; }
                // 数量上限校验(堆遇上界, 通用上限 64) —— 修复 P1-6
                if (amount <= 0) amount = 1;
                if (amount > 64) { sendFeedback("数量超出堆叠上限(64), 已截断为 64", "yellow"); amount = 64; }
                for (NetworkHandler t : targets) t.giveItem(itemId, amount);
                sendFeedback("已给予 " + targets.size() + " 名目标 " + amount + "x " + itemName, "gray");
            }

            // /clear [物品名] [数量]
            case "clear" -> {
                if (parts.length < 2) {
                    for (int i = 0; i < 46; i++) {
                        data.inventoryIds[i] = 0;
                        data.inventoryCounts[i] = 0;
                    }
                    sendInventoryUpdate();
                    sendFeedback("已清空物品栏", "gray");
                } else {
                    String itemName = parts[1].startsWith("minecraft:") ? parts[1].substring(10) : parts[1];
                    int itemId = BlockManager.getItemIdByName(itemName);
                    if (itemId <= 0) { sendFeedback("未知物品: " + itemName, "red"); return; }
                    int cleared = 0;
                    for (int i = 0; i < 46; i++) {
                        if (data.inventoryIds[i] == itemId) {
                            cleared += data.inventoryCounts[i];
                            data.inventoryIds[i] = 0;
                            data.inventoryCounts[i] = 0;
                        }
                    }
                    sendInventoryUpdate();
                    sendFeedback("已清除 " + cleared + "x " + itemName, "gray");
                }
            }

            // /kill [目标]
            case "kill" -> {
                if (parts.length >= 2 && parts[1].startsWith("@e[type=")) {
                    // #27: kill @e[type=item] 清除所有掉落物; type 可指定任意实体类型,
                    // 前导 ! = 不选该类型(其余全部清除)。原版实体选择器语义。
                    String arg = parts[1].trim();
                    String inner = arg.substring(arg.indexOf('[') + 1, arg.lastIndexOf(']'));
                    String typeExpr = "";
                    for (String kv : inner.split(",")) {
                        String[] p = kv.split("=", 2);
                        if (p.length == 2 && p[0].trim().equals("type")) typeExpr = p[1].trim();
                    }
                    if (typeExpr.isEmpty()) { sendFeedback("用法: /kill @e[type=实体类型] (支持 ! 前缀排除)", "red"); return; }
                    boolean negate = typeExpr.startsWith("!");
                    String typeName = negate ? typeExpr.substring(1) : typeExpr;
                    java.util.List<com.CharunCore.server.world.entity.Entity> toKill = new java.util.ArrayList<>();
                    for (com.CharunCore.server.world.entity.Entity e : com.CharunCore.server.world.entity.EntityManager.getAllEntities()) {
                        if (e.dim != this.currentDim) continue;
                        String et = e.typeName == null ? "" : e.typeName;
                        boolean match = et.equals(typeName);
                        if (negate ? !match : match) toKill.add(e);
                    }
                    for (com.CharunCore.server.world.entity.Entity e : toKill) {
                        if (e instanceof com.CharunCore.server.world.entity.MobEntity mob) {
                            mob.health = 0;
                            com.CharunCore.server.world.entity.EntityManager.removeEntity(e.id);
                        } else {
                            com.CharunCore.server.world.entity.EntityManager.removeEntity(e.id);
                        }
                    }
                    sendFeedback("已清除 " + toKill.size() + " 个 " + (negate ? "非" + typeName : typeName) + " 实体", "gray");
                    return;
                }
                if (parts.length >= 2) {
                    java.util.List<NetworkHandler> ts = resolveSelector(parts[1]);
                    if (ts.isEmpty()) { sendFeedback("目标不存在: " + parts[1], "red"); return; }
                    for (NetworkHandler target : ts) {
                        target.health = 0;
                        target.isDead = true;
                        target.sendHealthUpdate();
                        target.sendDeathScreen(target.username + " 被击杀");
                    }
                    broadcastSystemMessage("[服务器] " + ts.size() + " 名玩家被击杀", "gray");
                } else {
                    this.health = 0; this.isDead = true; this.sendHealthUpdate();
                    this.sendDeathScreen(username + " 被击杀");
                    broadcastSystemMessage("[服务器] " + username + " 被击杀", "gray");
                }
            }

            // /killitem [半径] - 清除所有掉落物(可选半径, 默认全图)。解决水中掉落物抽搐/堆积问题。
            case "killitem", "killitems", "clearitems", "removeitems" -> {
                int radius = -1; // -1 = 全图
                if (parts.length >= 2) {
                    try { radius = Integer.parseInt(parts[1]); } catch (NumberFormatException ignored) {}
                }
                int removed = 0;
                java.util.List<com.CharunCore.server.world.entity.Entity> toRemove = new java.util.ArrayList<>();
                for (com.CharunCore.server.world.entity.Entity e : com.CharunCore.server.world.entity.EntityManager.getAllEntities()) {
                    if (!(e instanceof com.CharunCore.server.world.entity.ItemEntity)) continue;
                    if (e.dim != this.currentDim) continue;
                    if (radius > 0) {
                        double dx = e.x - x, dz = e.z - z;
                        if (dx * dx + dz * dz > (double) radius * radius) continue;
                    }
                    toRemove.add(e);
                }
                for (com.CharunCore.server.world.entity.Entity e : toRemove) {
                    com.CharunCore.server.world.entity.EntityManager.removeEntity(e.id);
                    removed++;
                }
                sendFeedback("已清除 " + removed + " 个掉落物", "gray");
            }

            // /heal [目标]
            case "heal" -> {
                java.util.List<NetworkHandler> ts = parts.length >= 2 ? resolveSelector(parts[1]) : java.util.List.of(this);
                if (ts.isEmpty()) { sendFeedback("目标不存在: " + parts[1], "red"); return; }
                for (NetworkHandler target : ts) {
                    target.health = 20.0f;
                    target.data.food = 20;
                    target.sendHealthUpdate();
                }
                sendFeedback("已治疗 " + ts.size() + " 名目标", "green");
            }

            // /feed [目标]
            case "feed" -> {
                java.util.List<NetworkHandler> ts = parts.length >= 2 ? resolveSelector(parts[1]) : java.util.List.of(this);
                if (ts.isEmpty()) { sendFeedback("目标不存在: " + parts[1], "red"); return; }
                for (NetworkHandler target : ts) {
                    target.data.food = 20;
                    target.sendHealthUpdate();
                }
                sendFeedback("已喂饱 " + ts.size() + " 名目标", "green");
            }

            // /weather <clear|rain|thunder> [时长]
            case "weather" -> {
                if (parts.length < 2) { sendFeedback("用法: /weather clear|rain|thunder [时长]", "red"); return; }
                switch (parts[1].toLowerCase()) {
                    case "clear" -> {
                        Main.isRaining = false;
                        Main.isThundering = false;
                        Main.rainTarget = 0.0;
                        for (NetworkHandler p : players.values()) {
                            p.sendPacket(p.ctx, 0x26, pb -> { pb.writeByte(1); pb.writeFloat(0); });
                        }
                        sendFeedback("天气正在转晴", "gray");
                    }
                    case "rain" -> {
                        Main.isRaining = true;
                        Main.isThundering = false;
                        Main.rainTarget = 1.0;
                        for (NetworkHandler p : players.values()) {
                            p.sendPacket(p.ctx, 0x26, pb -> { pb.writeByte(2); pb.writeFloat(1); });
                        }
                        sendFeedback("天气正在转雨", "gray");
                    }
                    case "thunder" -> {
                        Main.isRaining = true;
                        Main.isThundering = true;
                        Main.rainTarget = 1.0;
                        for (NetworkHandler p : players.values()) {
                            p.sendPacket(p.ctx, 0x26, pb -> { pb.writeByte(7); pb.writeFloat(1); });
                            p.sendPacket(p.ctx, 0x26, pb -> { pb.writeByte(2); pb.writeFloat(1); });
                        }
                        sendFeedback("天气正在转雷暴", "gray");
                    }
                    default -> sendFeedback("未知天气: " + parts[1], "red");
                }
            }

            // /summon <实体类型> [x y z]
            case "summon" -> {
                if (parts.length < 2) { sendFeedback("用法: /summon <实体类型> [x y z]", "red"); return; }
                String entityType = parts[1].startsWith("minecraft:") ? parts[1].substring(10) : parts[1];
                double sx = x, sy = y, sz = z;
                if (parts.length >= 5) {
                    try {
                        sx = parts[2].equals("~") ? x : Double.parseDouble(parts[2]);
                        sy = parts[3].equals("~") ? y : Double.parseDouble(parts[3]);
                        sz = parts[4].equals("~") ? z : Double.parseDouble(parts[4]);
                    } catch (NumberFormatException e) { sendFeedback("无效坐标", "red"); return; }
                }
                if (entityType.equals("lightning_bolt")) {
                    sendFeedback("闪电召唤功能待实现", "gray");
                } else {
                    MobEntity mob =
                        new MobEntity(
                            EntityManager.allocateId(), entityType, sx, sy, sz);
                    // 原版 /summon 第三段是实体 NBT: /summon cow ~ ~ ~ {Tags:["pet"],NoAI:1b}
                    if (parts.length > 5) {
                        StringBuilder sb = new StringBuilder();
                        for (int pi = 5; pi < parts.length; pi++) {
                            if (pi > 5) sb.append(' ');
                            sb.append(parts[pi]);
                        }
                        try {
                            var applied = EntityManager.applyEntityNbt(mob,
                                com.CharunCore.server.command.Snbt.parseCompound(sb.toString()));
                            sendFeedback("NBT 已应用: " + (applied.isEmpty() ? "(无可存储键)" : String.join(",", applied)), "gray");
                        } catch (Exception ne) {
                            sendFeedback("NBT 解析失败: " + ne.getMessage(), "red");
                            return;
                        }
                    }
                    EntityManager.addEntity(mob);
                    sendFeedback("已召唤 " + entityType, "gray");
                }
            }

            // /xp <数量> [玩家]  或  /experience add <数量>
            case "xp", "experience" -> {
                int amtIdx0 = 1;
                if (parts[0].equalsIgnoreCase("experience") && parts.length >= 2 && parts[1].equalsIgnoreCase("add")) {
                    amtIdx0 = 2;
                }
                final int amtIdx = amtIdx0;
                if (parts.length <= amtIdx) { sendFeedback("用法: /xp <数量> [玩家]", "red"); return; }
                try {
                    int amount = Integer.parseInt(parts[amtIdx]);
                    if (parts.length > amtIdx + 1) {
                        java.util.List<NetworkHandler> ts = resolveSelector(parts[amtIdx + 1]);
                        if (ts.isEmpty()) { sendFeedback("目标不存在: " + parts[amtIdx + 1], "red"); return; }
                        for (NetworkHandler t : ts) t.addExperience(amount);
                        sendFeedback("已给予 " + ts.size() + " 名目标 " + amount + " 经验值", "gray");
                    } else {
                        this.addExperience(amount);
                        sendFeedback("已给予 " + amount + " 经验值", "gray");
                    }
                } catch (NumberFormatException e) { sendFeedback("无效数字", "red"); }
            }

            // /enchant <附魔类型> [等级]
            case "enchant" -> {
                if (parts.length < 2) { sendFeedback("用法: /enchant <附魔类型> [等级]", "red"); return; }
                String enchantName = parts[1].startsWith("minecraft:") ? parts[1].substring(10) : parts[1];
                int level = 1;
                if (parts.length >= 3) { try { level = Integer.parseInt(parts[2]); } catch (NumberFormatException e) { } }
                int slot = 36 + heldItemSlot;
                if (data.inventoryIds[slot] == 0) { sendFeedback("你手中没有物品", "red"); return; }
                sendFeedback("附魔功能待实现: " + enchantName + " " + level, "gray");
            }

            // /effect <give|clear> [玩家] <效果> [秒] [放大器]
            case "effect" -> {
                if (parts.length < 2) { sendFeedback("用法: /effect give|clear [玩家] <效果> [秒] [放大器]", "red"); return; }
                if (parts[1].equalsIgnoreCase("clear")) {
                    clearEffects();
                    sendFeedback("已清除所有药水效果", "gray");
                } else if (parts[1].equalsIgnoreCase("give")) {
                    if (parts.length < 3) { sendFeedback("用法: /effect give <效果> [秒] [放大器]", "red"); return; }
                    String effectName = parts[2];
                    int duration = parts.length >= 4 ? Integer.parseInt(parts[3]) * 20 : 600;
                    int amplifier = parts.length >= 5 ? Integer.parseInt(parts[4]) : 0;
                    addEffect(effectName, amplifier, duration);
                    sendFeedback("已给予效果 " + effectName + " " + (duration/20) + "秒 等级" + amplifier, "gray");
                }
            }

            // /seed
            case "seed" -> {
                sendFeedback("种子: " + WorldManager.getSeed(), "gray");
            }

            // /difficulty <peaceful|easy|normal|hard|0|1|2|3>
            case "difficulty" -> {
                if (parts.length < 2) { sendFeedback("当前难度: " + difficultyName(Main.difficulty), "gray"); return; }
                int diff = switch (parts[1].toLowerCase()) {
                    case "peaceful", "0" -> 0;
                    case "easy", "1" -> 1;
                    case "normal", "2" -> 2;
                    case "hard", "3" -> 3;
                    default -> -1;
                };
                if (diff < 0) { sendFeedback("未知难度: " + parts[1], "red"); return; }
                Main.difficulty = diff;
                for (NetworkHandler p : players.values()) {
                    // 0x0A = change_difficulty (原版 ClientboundChangeDifficultyPacket: byte difficulty + boolean locked)
                    // 曾误用 0x03(award_stats) -> 客户端按 award_stats 解码报 "found N bytes extra" 踢出。
                    p.sendPacket(p.ctx, 0x0A, pb -> {
                        pb.writeByte(diff);
                        pb.writeBoolean(false);
                    });
                }
                sendFeedback("难度已设为 " + difficultyName(diff), "gray");
            }

            // /setblock <x> <y> <z> <方块名> [destroy|keep|replace]
            case "setblock" -> {
                if (parts.length < 5) { sendFeedback("用法: /setblock <x> <y> <z> <方块名> [destroy|keep|replace]", "red"); return; }
                try {
                    int bx = parseCoord(parts[1], (int)x);
                    int by = parseCoord(parts[2], (int)y);
                    int bz = parseCoord(parts[3], (int)z);
                    String blockName = parts[4].startsWith("minecraft:") ? parts[4].substring(10) : parts[4];
                    int blockId = resolveBlockStateId(parts[4]);
                    if (blockId == 0 && !blockName.equals("air")) { sendFeedback("未知方块: " + blockName, "red"); return; }
                    String mode = parts.length >= 6 ? parts[5].toLowerCase() : "replace";
                    if (mode.equals("keep") && WorldManager.getBlockState(this.currentDim,bx, by, bz) != 0) {
                        sendFeedback("方块已存在(keep模式)", "red"); return;
                    }
                    // destroy 模式: 先掉落原方块(尽力而为, 无组件)
                    if (mode.equals("destroy")) {
                        int old = WorldManager.getBlockState(this.currentDim,bx, by, bz);
                        if (old != 0) spawnBlockDrop(bx, by, bz, old);
                    }
                    WorldManager.setBlock(this.currentDim,bx, by, bz, blockId);
                    broadcastBlockChange(this.currentDim, bx, by, bz, blockId);
                    sendFeedback("已设置方块 " + blockName + " 在 " + bx + " " + by + " " + bz, "gray");
                } catch (NumberFormatException e) { sendFeedback("无效坐标", "red"); }
            }

            // /fill <x1> <y1> <z1> <x2> <y2> <z2> <方块名> [replace <旧方块>]
            case "fill" -> {
                if (parts.length < 8) { sendFeedback("用法: /fill <x1> <y1> <z1> <x2> <y2> <z2> <方块名>", "red"); return; }
                try {
                    int x1 = parseCoord(parts[1], (int)x), y1 = parseCoord(parts[2], (int)y), z1 = parseCoord(parts[3], (int)z);
                    int x2 = parseCoord(parts[4], (int)x), y2 = parseCoord(parts[5], (int)y), z2 = parseCoord(parts[6], (int)z);
                    String blockName = parts[7].startsWith("minecraft:") ? parts[7].substring(10) : parts[7];
                    int blockId = resolveBlockStateId(parts[7]);
                    if (blockId == 0 && !blockName.equals("air")) { sendFeedback("未知方块: " + blockName, "red"); return; }
                    // /fill ... replace <filterBlock> : 仅替换匹配的方块
                    Integer filterId = null;
                    if (parts.length >= 10 && parts[8].equalsIgnoreCase("replace")) {
                        filterId = resolveBlockStateId(parts[9]);
                    }
                    int minX = Math.min(x1, x2), maxX = Math.max(x1, x2);
                    int minY = Math.min(y1, y2), maxY = Math.max(y1, y2);
                    int minZ = Math.min(z1, z2), maxZ = Math.max(z1, z2);
                    int count = 0;
                    for (int bx = minX; bx <= maxX; bx++) {
                        for (int by = minY; by <= maxY; by++) {
                            for (int bz = minZ; bz <= maxZ; bz++) {
                                if (filterId != null && WorldManager.getBlockState(this.currentDim,bx, by, bz) != filterId) continue;
                                WorldManager.setBlock(this.currentDim,bx, by, bz, blockId);
                                broadcastBlockChange(this.currentDim, bx, by, bz, blockId);
                                count++;
                            }
                        }
                    }
                    sendFeedback("已填充 " + count + " 个方块", "gray");
                } catch (NumberFormatException e) { sendFeedback("无效坐标", "red"); }
            }

            // /clone <x1> <y1> <z1> <x2> <y2> <z2> <x> <y> <z>
            case "clone" -> {
                if (parts.length < 10) { sendFeedback("用法: /clone <x1> <y1> <z1> <x2> <y2> <z2> <x> <y> <z>", "red"); return; }
                try {
                    int x1 = parseCoord(parts[1], (int)x), y1 = parseCoord(parts[2], (int)y), z1 = parseCoord(parts[3], (int)z);
                    int x2 = parseCoord(parts[4], (int)x), y2 = parseCoord(parts[5], (int)y), z2 = parseCoord(parts[6], (int)z);
                    int dx = parseCoord(parts[7], (int)x), dy = parseCoord(parts[8], (int)y), dz = parseCoord(parts[9], (int)z);
                    int minX = Math.min(x1, x2), maxX = Math.max(x1, x2);
                    int minY = Math.min(y1, y2), maxY = Math.max(y1, y2);
                    int minZ = Math.min(z1, z2), maxZ = Math.max(z1, z2);
                    int offX = dx - minX, offY = dy - minY, offZ = dz - minZ;
                    for (int bx = minX; bx <= maxX; bx++) {
                        for (int by = minY; by <= maxY; by++) {
                            for (int bz = minZ; bz <= maxZ; bz++) {
                                int state = WorldManager.getBlockState(this.currentDim,bx, by, bz);
                                int nx = bx + offX, ny = by + offY, nz = bz + offZ;
                                WorldManager.setBlock(this.currentDim,nx, ny, nz, state);
                                broadcastBlockChange(this.currentDim, nx, ny, nz, state);
                            }
                        }
                    }
                    sendFeedback("已克隆区域", "gray");
                } catch (NumberFormatException e) { sendFeedback("无效坐标", "red"); }
            }

            // /spawnpoint [玩家] [x y z]
            case "spawnpoint" -> {
                double spx = x, spy = y, spz = z;
                if (parts.length >= 4) {
                    try {
                        spx = parseCoord(parts[1], (int)x);
                        spy = parseCoord(parts[2], (int)y);
                        spz = parseCoord(parts[3], (int)z);
                    } catch (NumberFormatException e) { sendFeedback("无效坐标", "red"); return; }
                }
                WorldManager.setSpawnPoint((int)spx, (int)spy, (int)spz);
                sendFeedback("出生点已设为 " + (int)spx + " " + (int)spy + " " + (int)spz, "gray");
            }

            // /home
            // MARK_HOME_CMD
            // ★★★【#87】`/home` 此前直接传送到**世界出生点**，不是玩家自己的家。
            //   现在读 `PlayerData` 的 home 坐标；跨维度时先切维度再落点。
            case "home" -> {
                if (LEGACY_HOME) {   // 红测：旧行为 = 传到世界出生点
                    double[] sp = WorldManager.getSpawnPoint();
                    teleportPlayer(this, sp[0] + 0.5, sp[1], sp[2] + 0.5);
                    sendFeedback("已传送到出生点", "gray");
                    return;
                }
                if (data == null || !data.homeSet) {
                    sendFeedback("还没有设置家，先用 /sethome 设置", "red");
                    return;
                }
                DimensionType homeDim = DimensionType.byKey(data.homeDim);
                if (homeDim != currentDim) teleportToDimension(ctx, homeDim);
                teleportPlayer(this, data.homeX, data.homeY, data.homeZ);
                sendFeedback("已传送回家 (" + (int) data.homeX + ", " + (int) data.homeY
                        + ", " + (int) data.homeZ + ")", "gray");
            }

            // /sethome —— 把当前位置记为家
            case "sethome" -> {
                if (LEGACY_HOME) { sendFeedback("未知命令: sethome", "red"); return; }
                if (data == null) { sendFeedback("玩家数据未就绪", "red"); return; }
                data.homeSet = true;
                data.homeX = this.x;
                data.homeY = this.y;
                data.homeZ = this.z;
                data.homeDim = this.currentDim.key;
                savePlayerData();
                sendFeedback("家已设置在此处 (" + (int) this.x + ", " + (int) this.y
                        + ", " + (int) this.z + ")", "green");
            }

            // /delhome —— 删除家
            case "delhome" -> {
                if (LEGACY_HOME) { sendFeedback("未知命令: delhome", "red"); return; }
                if (data == null || !data.homeSet) {
                    sendFeedback("还没有设置家", "red");
                    return;
                }
                data.homeSet = false;
                savePlayerData();
                sendFeedback("家已删除", "gray");
            }

            // /back
            case "back" -> {
                if (lastDeathX != 0 || lastDeathY != 0 || lastDeathZ != 0) {
                    teleportPlayer(this, lastDeathX, lastDeathY, lastDeathZ);
                    sendFeedback("已传送到上次死亡位置", "gray");
                } else {
                    sendFeedback("没有可返回的死亡位置", "red");
                }
            }

            // /gamerule <规则> <值>
            case "gamerule" -> {
                if (parts.length < 2) { sendFeedback("用法: /gamerule <规则> [值]", "red"); return; }
                if (parts.length < 3) {
                    String val = WorldManager.getGameRule(parts[1]);
                    sendFeedback(parts[1] + " = " + (val != null ? val : "(未设置)"), "gray");
                    return;
                }
                WorldManager.setGameRule(parts[1], parts[2]);
                sendFeedback("游戏规则 " + parts[1] + " 已设为 " + parts[2], "gray");
            }

            // /kick <玩家> [原因]
            case "kick" -> {
                if (parts.length < 2) { sendFeedback("用法: /kick <玩家> [原因]", "red"); return; }
                java.util.List<NetworkHandler> ts = resolveSelector(parts[1]);
                if (ts.isEmpty()) { sendFeedback("玩家不在线: " + parts[1], "red"); return; }
                String reason = parts.length >= 3 ? String.join(" ", java.util.Arrays.copyOfRange(parts, 2, parts.length)) : "已被踢出";
                for (NetworkHandler target : ts) {
                    if (target.ctx != null) target.ctx.channel().close();
                }
                broadcastSystemMessage("[服务器] " + ts.size() + " 名玩家被踢出: " + reason, "gray");
            }

            // /op <玩家>
            case "op" -> {
                if (opLevel() < 5) { sendFeedback("只有 Lv5(总负责人) 可以修改 OP", "red"); return; }
                if (parts.length < 2) { sendFeedback("用法: /op <玩家> [等级1-5, 默认4]", "red"); return; }
                int level = 4;
                if (parts.length >= 3) {
                    try { level = Integer.parseInt(parts[2]); } catch (NumberFormatException e) {
                        sendFeedback("无效等级: " + parts[2], "red"); return;
                    }
                    if (level < 1 || level > 5) { sendFeedback("等级范围 1-5", "red"); return; }
                }
                NetworkHandler target = player(parts[1]);
                if (target != null) {
                    OpList.addOp(target.uuid, target.username, level);
                    target.sendFeedback("§6你已被 " + username + " 授予 OP Lv" + level, "yellow");
                } else {
                    OpList.addOp(parts[1], level);
                }
                broadcastSystemMessage("[服务器] " + parts[1] + " 已被授予 OP Lv" + level, "gray");
            }

            // /ops — 查看 OP 列表
            case "ops" -> {
                if (OpList.names().isEmpty()) {
                    sendFeedback("ops.json 为空 (开发模式: 全员 Lv5)", "gray");
                    return;
                }
                StringBuilder sb = new StringBuilder("OP 列表:");
                for (String n : OpList.names()) {
                    sb.append("\n §e").append(n).append(" §7- Lv").append(OpList.level(n));
                }
                sendFeedback(sb.toString(), "gray");
            }

            // /ban <玩家> [原因] | /unban <玩家> — Lv4
            case "ban" -> {
                if (parts.length < 2) { sendFeedback("用法: /ban <玩家> [原因]", "red"); return; }
                String reason = parts.length >= 3 ? String.join(" ", java.util.Arrays.copyOfRange(parts, 2, parts.length)) : "违反服务器规则";
                NetworkHandler target = player(parts[1]);
                if (target != null) {
                    BanList.ban(target.uuid, target.username, reason, -1);
                    target.sendFeedback("§c你已被封禁: " + reason, "red");
                    if (target.ctx != null) target.ctx.close();
                } else {
                    BanList.ban(null, parts[1], reason, -1);
                }
                broadcastSystemMessage("[服务器] " + parts[1] + " 已被封禁: " + reason, "red");
            }
            case "unban", "pardon" -> {
                if (parts.length < 2) { sendFeedback("用法: /unban <玩家>", "red"); return; }
                if (BanList.unban(parts[1])) {
                    sendFeedback("已解封 " + parts[1], "green");
                } else {
                    sendFeedback("未找到封禁记录: " + parts[1], "red");
                }
            }

            // /mute <玩家> <分钟> /unmute — Lv3
            case "mute" -> {
                if (parts.length < 3) { sendFeedback("用法: /mute <玩家> <分钟>", "red"); return; }
                NetworkHandler target = player(parts[1]);
                if (target == null) { sendFeedback("玩家不在线", "red"); return; }
                long minutes;
                try { minutes = Long.parseLong(parts[2]); } catch (NumberFormatException e) {
                    sendFeedback("无效分钟数", "red"); return;
                }
                MUTED_UNTIL.put(target.uuid, System.currentTimeMillis() + minutes * 60000L);
                target.sendFeedback("§c你已被禁言 " + minutes + " 分钟", "red");
                sendFeedback("已禁言 " + target.username + " " + minutes + " 分钟", "green");
            }
            case "unmute" -> {
                if (parts.length < 2) { sendFeedback("用法: /unmute <玩家>", "red"); return; }
                NetworkHandler target = player(parts[1]);
                if (target == null) { sendFeedback("玩家不在线", "red"); return; }
                MUTED_UNTIL.remove(target.uuid);
                target.sendFeedback("§a你已被解除禁言", "green");
                sendFeedback("已解除 " + target.username + " 的禁言", "green");
            }

            // /tempkick <玩家> — Lv1 临时踢出(可重进)
            case "tempkick" -> {
                if (parts.length < 2) { sendFeedback("用法: /tempkick <玩家>", "red"); return; }
                NetworkHandler target = player(parts[1]);
                if (target == null) { sendFeedback("玩家不在线", "red"); return; }
                if (target.ctx != null) target.ctx.close();
                broadcastSystemMessage("[服务器] " + target.username + " 被临时踢出", "gray");
            }

            // /playerinfo <玩家> — Lv3 查看玩家数据
            case "playerinfo" -> {
                if (parts.length < 2) { sendFeedback("用法: /playerinfo <玩家>", "red"); return; }
                NetworkHandler target = player(parts[1]);
                if (target == null) { sendFeedback("玩家不在线", "red"); return; }
                String[] modes = {"生存", "创造", "冒险", "旁观"};
                sendFeedback("=== " + target.username + " ===\n"
                        + "坐标: " + String.format("%.1f, %.1f, %.1f", target.x, target.y, target.z)
                        + " (" + target.currentDim.key + ")\n"
                        + "生命: " + target.health + "/20  食物: " + target.data.food + "/20\n"
                        + "经验: Lv" + target.data.xpLevel + " (" + target.data.xpTotal + ")\n"
                        + "模式: " + modes[target.gameMode] + "  OP: Lv" + target.opLevel() + "\n"
                        + "延迟: " + (System.currentTimeMillis() - target.lastPingTime) + "ms", "gray");
            }

            // /adminmenu — Lv4 专属管理员菜单
            case "adminmenu", "admin" -> {
                sendFeedback("§6===== 管理员菜单 =====\n"
                        + "§e/ban <玩家> [原因] §7- 封禁\n"
                        + "§e/unban <玩家> §7- 解封\n"
                        + "§e/kick <玩家> §7- 踢出\n"
                        + "§e/tp <源> <目的> §7- 队伍传送\n"
                        + "§e/mute <玩家> <分钟> §7- 禁言\n"
                        + "§e/gamemode <模式> [目标] §7- 切换模式\n"
                        + "§e/playerinfo <玩家> §7- 查看数据\n"
                        + "§e/time|weather|difficulty §7- 世界控制", "yellow");
            }

            // /deop <玩家>
            case "deop" -> {
                if (opLevel() < 5) { sendFeedback("只有 Lv5(总负责人) 可以修改 OP", "red"); return; }
                if (parts.length < 2) { sendFeedback("用法: /deop <玩家>", "red"); return; }
                removeOp(parts[1]);
                NetworkHandler target = player(parts[1]);
                if (target != null) target.sendFeedback("§c你的 OP 已被移除", "red");
                broadcastSystemMessage("[服务器] " + parts[1] + " 已被移除OP权限", "gray");
            }

            // /list
            case "list" -> {
                StringBuilder sb = new StringBuilder("在线玩家 (" + players.size() + "): ");
                int i = 0;
                for (NetworkHandler p : players.values()) {
                    if (i++ > 0) sb.append(", ");
                    sb.append(p.username);
                }
                sendFeedback(sb.toString(), "gray");
            }

            // /msg <玩家> <消息>  (also /tell /w)
            case "msg", "tell", "w" -> {
                if (parts.length < 3) { sendFeedback("用法: /msg <玩家> <消息>", "red"); return; }
                java.util.List<NetworkHandler> ts = resolveSelector(parts[1]);
                if (ts.isEmpty()) { sendFeedback("玩家不在线: " + parts[1], "red"); return; }
                String msg = String.join(" ", java.util.Arrays.copyOfRange(parts, 2, parts.length));
                for (NetworkHandler target : ts) target.sendFeedback("[私聊] " + username + ": " + msg, "gray");
                sendFeedback("[私聊] -> " + ts.size() + " 名目标: " + msg, "gray");
            }

            // /say <消息>
            case "say" -> {
                if (parts.length < 2) { sendFeedback("用法: /say <消息>", "red"); return; }
                String msg = String.join(" ", java.util.Arrays.copyOfRange(parts, 1, parts.length));
                broadcastSystemMessage("[" + username + "] " + msg, "gray");
            }

            // /me <动作>
            case "me" -> {
                if (parts.length < 2) { sendFeedback("用法: /me <动作>", "red"); return; }
                String msg = String.join(" ", java.util.Arrays.copyOfRange(parts, 1, parts.length));
                broadcastSystemMessage("* " + username + " " + msg, "gray");
            }

            // /help [页码]
            case "help" -> {
                int page = 1;
                if (parts.length >= 2) {
                    try { page = Integer.parseInt(parts[1]); }
                    catch (NumberFormatException e) { page = 1; }
                }
                String[] cmds = {
                    "/give <物品> [数量]", "/clear [物品]", "/tp <x y z|玩家>", "/gamemode <模式>",
                    "/time set|add|query <值>", "/weather clear|rain|thunder", "/kill [玩家]",
                    "/heal [玩家]", "/feed [玩家]", "/summon <实体> [x y z] [NBT]",
                    "/xp <数量>", "/enchant <类型> [等级]", "/effect give|clear",
                    "/seed", "/difficulty <难度>", "/setblock <x y z> <方块>",
                    "/fill <x1 y1 z1 x2 y2 z2> <方块>", "/clone <x1 y1 z1 x2 y2 z2> <x y z>",
                    "/spawnpoint [x y z]", "/home", "/back", "/gamerule <规则> [值]",
                    "/kick <玩家>", "/op <玩家>", "/deop <玩家>", "/list",
                    "/msg <玩家> <消息>", "/say <消息>", "/me <动作>",
                    "/world <overworld|nether|end>", "/fly [on|off]", "/speed <值>",
                    "/god [on|off]", "/repair", "/rename <名称>",
                    "/top", "/bottom", "/sethome [名称]", "/delhome <名称>",
                    "/tphere <玩家>", "/tpa <玩家>", "/tpaccept", "/tpdeny",
                    "/invsee <玩家>", "/enderchest", "/workbench",
                    "/hat", "/ping", "/rules", "/motd", "/afk", "/suicide",
                    "/data get|merge|remove|modify block|entity <目标> [路径]",
                    "/tag <目标> add|remove|list [名称]",
                    "/damage <目标> <数量> [类型]", "/random value|roll <min..max>",
                    "/forceload add|remove|list|clear", "/locate <结构>", "/killitem [半径]",
                    "/whitelist add|remove|list|on|off|reload [玩家]",
                    "/defaultgamemode <模式>", "/setworldspawn [x y z]",
                    "/save-all", "/save-on", "/save-off",
                    "/title <目标> title|subtitle|actionbar|times|clear|reset",
                    "/playsound <音效> [来源] <目标>", "/particle <名称> [x y z] [dx dy dz 速度 数量]",
                    "/advancement grant|revoke <目标> everything|only <进度>",
                    "/ban-ip <玩家|IP> [理由]", "/pardon-ip <IP>",
                    "/scoreboard objectives add|remove|list|setdisplay …",
                    "/scoreboard players set|add|get|reset|list|enable|operation …",
                    "/trigger <objective> [add|set <值>]"
                };
                // 与命令树同规则: 普通玩家的帮助里不出现自己无权执行的命令
                int lvl = opLevel();
                java.util.List<String> show = new java.util.ArrayList<>();
                for (String c : cmds) {
                    String name = c.substring(1).split("[ \\t<]")[0].toLowerCase();
                    if (Permissions.knows(name) && Permissions.requiredLevel(name) > lvl) continue;
                    show.add(c);
                }
                int perPage = 10;
                int totalPages = Math.max(1, (show.size() + perPage - 1) / perPage);
                if (page < 1) page = 1;
                if (page > totalPages) page = totalPages;
                sendFeedback("--- 帮助 第 " + page + "/" + totalPages + " 页 ---", "gray");
                int start = (page - 1) * perPage;
                int end = Math.min(start + perPage, show.size());
                for (int i = start; i < end; i++) sendFeedback("  " + show.get(i), "white");
            }

            // /world <overworld|nether|end>
            case "world" -> {
                if (parts.length < 2) { sendFeedback("用法: /world overworld|nether|end", "red"); return; }
                switch (parts[1].toLowerCase()) {
                    case "overworld" -> teleportToDimension(ctx, DimensionType.OVERWORLD);
                    case "nether" -> teleportToDimension(ctx, DimensionType.THE_NETHER);
                    case "end" -> teleportToDimension(ctx, DimensionType.THE_END);
                    default -> sendFeedback("未知维度: " + parts[1], "red");
                }
            }

            // /fly [on|off]
            case "fly" -> {
                boolean fly = parts.length < 2 ? !allowFlight : parts[1].equalsIgnoreCase("on");
                allowFlight = fly;
                sendAbilitiesUpdate();
                sendFeedback("飞行已" + (fly ? "启用" : "禁用"), "gray");
            }

            // /speed <值>
            case "speed" -> {
                if (parts.length < 2) { sendFeedback("当前速度: " + flySpeed, "gray"); return; }
                try {
                    float s = Float.parseFloat(parts[1]);
                    flySpeed = s;
                    walkSpeed = s;
                    sendAbilitiesUpdate();
                    sendFeedback("速度已设为 " + s, "gray");
                } catch (NumberFormatException e) { sendFeedback("无效数字", "red"); }
            }

            // /god [on|off]
            case "god" -> {
                godMode = parts.length < 2 ? !godMode : parts[1].equalsIgnoreCase("on");
                sendFeedback("无敌模式已" + (godMode ? "启用" : "禁用"), "gray");
            }

            // /top - 传送到地表
            case "top" -> {
                int tx = (int) x, tz = (int) z;
                for (int ty = 319; ty >= -64; ty--) {
                    if (WorldManager.getBlockState(this.currentDim,tx, ty, tz) != 0) {
                        teleportPlayer(this, x, ty + 1, z);
                        sendFeedback("已传送到地表", "gray");
                        return;
                    }
                }
                sendFeedback("未找到固体方块", "red");
            }

            // /bottom - 传送到最低
            case "bottom" -> {
                teleportPlayer(this, x, -64, z);
                sendFeedback("已传送到底部", "gray");
            }

            // /suicide
            case "suicide" -> {
                health = 0;
                isDead = true;
                sendHealthUpdate();
                sendDeathScreen(username + " 自杀了");
                broadcastSystemMessage("[服务器] " + username + " 自杀了", "gray");
            }

            // /ping
            case "ping" -> {
                sendFeedback("Pong! 延迟: " + (System.currentTimeMillis() - lastPingTime) + "ms", "gray");
            }

            // /motd
            case "motd" -> {
                sendFeedback("=== " + Main.SERVER_NAME + " ===", "gold");
                sendFeedback("欢迎来到服务器!", "yellow");
                sendFeedback("输入 /help 查看可用命令", "gray");
            }

            // /rules
            case "rules" -> {
                sendFeedback("=== 服务器规则 ===", "gold");
                sendFeedback("1. 禁止恶意破坏", "gray");
                sendFeedback("2. 禁止作弊/外挂", "gray");
                sendFeedback("3. 尊重其他玩家", "gray");
                sendFeedback("4. 禁止刷屏/广告", "gray");
            }

            // /afk
            case "afk" -> {
                isAfk = !isAfk;
                broadcastSystemMessage("[服务器] " + username + (isAfk ? " 现在挂机" : " 回来了"), "gray");
            }

            // /repair
            case "repair" -> {
                int slot = 36 + heldItemSlot;
                if (data.inventoryIds[slot] == 0) { sendFeedback("手中没有物品", "red"); return; }
                sendFeedback("已修复手中物品(待实现)", "gray");
            }

            // /hat - 把手中物品戴在头上
            case "hat" -> {
                int slot = 36 + heldItemSlot;
                if (data.inventoryIds[slot] == 0) { sendFeedback("手中没有物品", "red"); return; }
                int headSlot = 5;
                int tmpId = data.inventoryIds[headSlot];
                int tmpCnt = data.inventoryCounts[headSlot];
                ItemMeta tmpMeta = playerSlotMeta(headSlot);
                ItemMeta srcMeta = playerSlotMeta(slot);
                data.inventoryIds[headSlot] = data.inventoryIds[slot];
                data.inventoryCounts[headSlot] = data.inventoryCounts[slot];
                writePlayerSlotMeta(headSlot, srcMeta);
                data.inventoryIds[slot] = tmpId;
                data.inventoryCounts[slot] = tmpCnt;
                writePlayerSlotMeta(slot, tmpMeta);
                sendInventoryUpdate();
                sendFeedback("已戴上方块", "gray");
            }

            // /enderchest - 打开末影箱
            case "enderchest", "ec" -> {
                // /enderchest [玩家] —— 打开自己的; 带参数时打开他人的(管理/查作弊用, 权限已在本命令入口按 Lv3 校验)
                if (parts.length >= 2) {
                    String targetName = parts[1];
                    NetworkHandler t = null;
                    for (NetworkHandler h : players.values()) {
                        if (h.username.equalsIgnoreCase(targetName)) { t = h; break; }
                    }
                    if (t == null) { sendFeedback("找不到玩家: " + targetName, "red"); return; }
                    openEnderChestMenu(t.uuid);
                    sendFeedback("已打开 " + t.username + " 的末影箱", "gray");
                } else {
                    openEnderChestMenu(this.uuid);
                }
            }

            // /workbench - 打开工作台
            case "workbench", "craft" -> {
                openCraftingTable();
            }

            // /invsee <目标>
            case "invsee" -> {
                if (parts.length < 2) { sendFeedback("用法: /invsee <玩家>", "red"); return; }
                java.util.List<NetworkHandler> ts = resolveSelector(parts[1]);
                if (ts.isEmpty()) { sendFeedback("玩家不在线: " + parts[1], "red"); return; }
                for (NetworkHandler target : ts) {
                    sendFeedback(target.username + " 的物品栏:", "gray");
                    for (int i = 9; i < 45; i++) {
                        if (target.data.inventoryIds[i] > 0) {
                            String name = BlockManager.itemIdToName(target.data.inventoryIds[i]);
                            sendFeedback("  [" + i + "] " + name + " x" + target.data.inventoryCounts[i], "gray");
                        }
                    }
                }
            }

            default -> {
                // /data /tag /damage /random 等原版命令(与控制台共用同一实现)
                if (com.CharunCore.server.command.VanillaCommands.isHandled(cmd0)) {
                    try {
                        com.CharunCore.server.command.VanillaCommands.run(this, cmd0, parts,
                            msg -> sendFeedback(msg, "gray"));
                    } catch (Exception e) {
                        sendFeedback("命令失败: " + e.getMessage(), "red");
                    }
                    return;
                }
                sendFeedback("未知命令: /" + parts[0] + " (输入 /help 查看可用命令)", "red");
            }
        }
    }

    /**
     * 【#103】把玩家坐标钳制到世界边界内（原版 `WorldBorder.clampX/clampZ`，右边界减 1e-5）。
     *
     * <p>★ 正常客户端自己也会钳制（它收到了 `initialize_border`），这里是**服务端兜底**：
     * 作弊客户端 / 边界刚缩小 / 传送落点越界 都必须被拦回来，否则会出现"人在界外"的幽灵位置。
     *
     * @return {x, z}
     */
    /** 【#103 红测开关】复现旧行为：移动包不做边界钳制。 */
    private static final boolean LEGACY_BORDER_CLAMP = Boolean.getBoolean("charun.legacyBorderClamp");

    private static double[] clampToBorder(double x, double z) {
        if (LEGACY_BORDER_CLAMP) return new double[]{x, z};
        if (com.CharunCore.server.world.WorldBorder.isInside(x, z)) return new double[]{x, z};
        return new double[]{
            com.CharunCore.server.world.WorldBorder.clampX(x),
            com.CharunCore.server.world.WorldBorder.clampZ(z)};
    }

    private static int parseCoord(String s, int relative) throws NumberFormatException {
        if (s.equals("~")) return relative;
        if (s.startsWith("~")) return relative + Integer.parseInt(s.substring(1));
        return Integer.parseInt(s);
    }

    /** 双精度相对坐标解析, 支持 ~ 与 ~n (用于 /tp)。 */
    private static double parseRelCoord(String s, double relative) throws NumberFormatException {
        if (s.equals("~")) return relative;
        if (s.startsWith("~")) return relative + Double.parseDouble(s.substring(1));
        return Double.parseDouble(s);
    }

    /** 解析可能带 [属性=值,...] 的方块名, 返回 blockStateId (Creative P1-7)。无属性或不识别时回退默认态。 */
    private static int resolveBlockStateId(String raw) {
        String name = raw.startsWith("minecraft:") ? raw.substring(10) : raw;
        java.util.Map<String, String> props = null;
        int bracket = name.indexOf('[');
        if (bracket >= 0 && name.endsWith("]")) {
            String base = name.substring(0, bracket);
            String inner = name.substring(bracket + 1, name.length() - 1);
            props = new java.util.HashMap<>();
            for (String kv : inner.split(",")) {
                int eq = kv.indexOf('=');
                if (eq > 0) props.put(kv.substring(0, eq).trim(), kv.substring(eq + 1).trim());
            }
            name = base;
        }
        if (props != null && !props.isEmpty()) {
            int id = BlockStateHelper.getState(name, props);
            if (id != 0) return id;
        }
        return BlockStateHelper.getDefault(name);
    }

    /** 在指定位置掉落一个方块对应的物品(用于 setblock destroy 模式, 尽力而为)。 */
    private void spawnBlockDrop(int bx, int by, int bz, int stateId) {
        String full = BlockStateHelper.getName(stateId);
        if (full == null) return;
        String name = full.contains("[") ? full.substring(0, full.indexOf('[')) : full;
        int itemId = BlockManager.getItemIdByName(name);
        if (itemId > 0) {
            ItemEntity e =
                new ItemEntity(
                    EntityManager.allocateId(),
                    bx + 0.5, by + 0.5, bz + 0.5, itemId, 1);
            EntityManager.addEntity(e);
        }
    }

    private static final java.util.List<String> ALL_COMMANDS = java.util.List.of(
        "give", "clear", "tp", "gamemode", "gm", "time", "weather", "kill", "killitem", "heal", "feed",
        "summon", "xp", "enchant", "effect", "seed", "difficulty", "setblock", "fill",
        "clone", "spawnpoint", "home", "back", "gamerule", "kick", "op", "deop",
        "list", "msg", "tell", "w", "say", "me", "help", "world", "fly", "speed",
        "god", "top", "bottom", "suicide", "ping", "motd", "rules", "afk", "repair",
        "hat", "enderchest", "ec", "workbench", "craft", "invsee", "experience", "forceload",
        "data", "tag", "damage", "random", "teleport", "title", "playsound", "particle",
        "whitelist", "save-all", "save-on", "save-off", "defaultgamemode", "setworldspawn",
        "advancement", "ban-ip", "pardon-ip", "scoreboard", "trigger"
    );

    private java.util.List<String> getTabCompletions(String text) {
        java.util.List<String> result = new java.util.ArrayList<>();
        if (!text.startsWith("/")) return result;
        String[] parts = text.substring(1).split(" ", -1);
        String partial = parts[parts.length - 1];
        boolean isLastPart = text.endsWith(" ") || parts.length == 1;

        // 只有在"正在输入命令名本身"时才补全命令名。原条件把"命令名+第一个参数"(len==2 且无尾空格)
        // 也当成命令名, 于是 /gamemode cr、/time set day 这类正在输入参数的情形全部只返回命令名列表,
        // 看起来就像"参数没有补全"。
        if (parts.length == 1) {
            String prefix = parts[0];
            int lvl = opLevel();
            for (String cmd : ALL_COMMANDS) {
                if (!cmd.startsWith(prefix)) continue;
                // 与命令树同规则: 表内命令按权限过滤, 表外(插件)命令交给插件自己判
                if (Permissions.knows(cmd) && Permissions.requiredLevel(cmd) > lvl) continue;
                result.add("/" + cmd);
            }
            var pm = Server.get().getPluginManager();
            var playerWrap = new com.CharunCore.server.plugin.api.Player(this);
            for (String s : pm.dispatchTabComplete(playerWrap, text)) {
                if (!result.contains(s)) result.add(s);
            }
            return result;
        }

        String cmd = parts[0].toLowerCase();

        // 插件命令 Tab 补全
        var pluginCommand = Server.get().getPluginManager().getCommand(cmd);
        if (pluginCommand != null) {
            result.addAll(Server.get().getPluginManager().dispatchTabComplete(
                    new com.CharunCore.server.plugin.api.Player(this), text));
            return result;
        }

        // 正在输入的参数就是 parts 的最后一项(尾部空格时是一项空串)。
        // 曾写成 parts.length - 2: "/gamemode cr<TAB>" 会算出 argIdx=0 -> 不再给出模式候选,
        // 而 "/time set d<TAB>" 会算出 1 -> 错误地给出 set/add/query 候选。
        int argIdx = parts.length - 1;

        switch (cmd) {
            case "gamemode", "gm" -> {
                if (argIdx == 1) {
                    for (String s : java.util.List.of("survival", "creative", "adventure", "spectator", "0", "1", "2", "3")) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                }
            }
            case "time" -> {
                if (argIdx == 1) {
                    for (String s : java.util.List.of("set", "add", "query", "day", "night", "noon", "midnight", "sunrise", "sunset")) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                } else if (argIdx == 2 && parts.length >= 2 && parts[1].equals("set")) {
                    for (String s : java.util.List.of("day", "night", "noon", "midnight", "0", "6000", "12000", "18000")) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                }
            }
            case "weather" -> {
                if (argIdx == 1) {
                    for (String s : java.util.List.of("clear", "rain", "thunder")) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                }
            }
            case "difficulty" -> {
                if (argIdx == 1) {
                    for (String s : java.util.List.of("peaceful", "easy", "normal", "hard", "0", "1", "2", "3")) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                }
            }
            case "world" -> {
                if (argIdx == 1) {
                    for (String s : java.util.List.of("overworld", "nether", "end")) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                }
            }
            case "effect" -> {
                if (argIdx == 1) {
                    for (String s : java.util.List.of("give", "clear")) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                }
            }
            case "summon" -> {
                if (argIdx == 1) {
                    for (String s : java.util.List.of("zombie", "skeleton", "creeper", "spider", "enderman",
                        "witch", "slime", "blaze", "ghast", "magma_cube", "phantom",
                        "pillager", "vindicator", "ravager", "lightning_bolt",
                        "cow", "pig", "sheep", "chicken", "horse", "villager")) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                }
            }
            case "fly", "god" -> {
                if (argIdx == 1) {
                    for (String s : java.util.List.of("on", "off")) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                }
            }
            case "gamerule" -> {
                if (argIdx == 1) {
                    for (String s : java.util.List.of("doFireTick", "doMobSpawning", "doDaylightCycle",
                        "doWeatherCycle", "keepInventory", "mobGriefing", "naturalRegeneration",
                        "commandBlockOutput", "reducedDebugInfo", "sendCommandFeedback",
                        "showDeathMessages", "spawnRadius", "doInsomnia", "doImmediateRespawn",
                        "announceAdvancements")) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                } else if (argIdx == 2) {
                    for (String s : java.util.List.of("true", "false")) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                }
            }
            case "give" -> {
                // 语法是 `/give [目标] <物品> [数量]` —— 第 1 段既可能是目标也可能是物品，
                // 两种候选都给（客户端按前缀过滤后用户自己选）。
                if (argIdx == 1) {
                    if (partial.startsWith("@")) {
                        for (String sel : java.util.List.of("@a", "@p", "@r", "@s", "@e")) {
                            if (sel.startsWith(partial)) result.add(sel);
                        }
                    }
                    for (NetworkHandler p : players.values()) {
                        if (p.username.toLowerCase().startsWith(partial.toLowerCase())) {
                            result.add(p.username);
                        }
                    }
                    java.util.Set<String> items = BlockManager.getAllItemNames();
                    for (String s : items) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                } else {
                    // 第 2 段：若第 1 段是目标则是物品，否则是数量
                    boolean firstIsTarget = parts.length >= 2
                        && (parts[1].startsWith("@") || players.values().stream()
                            .anyMatch(p -> p.username.equalsIgnoreCase(parts[1])));
                    if (firstIsTarget && argIdx == 2) {
                        for (String s : BlockManager.getAllItemNames()) {
                            if (s.startsWith(partial)) result.add(s);
                        }
                    } else if (partial.isEmpty()) {
                        result.add("1");
                        result.add("64");
                    }
                }
            }
            case "setblock", "fill" -> {
                if (argIdx >= 1 && argIdx <= 3) {
                    if (partial.isEmpty()) result.add("~");
                } else {
                    java.util.Set<String> blocks = BlockManager.getAllItemNames();
                    for (String s : blocks) {
                        if (s.startsWith(partial)) result.add(s);
                    }
                }
            }
            case "tp" -> {
                if (argIdx == 1) {
                    // 坐标形式: ~ 或数字
                    if (partial.isEmpty() || partial.startsWith("~")) result.add("~");
                    // 目标选择器 / 玩家名
                    if (partial.startsWith("@")) {
                        for (String s : java.util.List.of("@a", "@p", "@r", "@s", "@e")) {
                            if (s.startsWith(partial)) result.add(s);
                        }
                    }
                    for (NetworkHandler p : players.values()) {
                        if (p.username.toLowerCase().startsWith(partial.toLowerCase())) {
                            result.add(p.username);
                        }
                    }
                } else if (argIdx == 2 || argIdx == 3) {
                    if (partial.isEmpty() || partial.startsWith("~")) result.add("~");
                }
            }
            case "kill", "heal", "feed", "kick", "op", "deop", "invsee",
                 "msg", "tell", "w" -> {
                if (argIdx == 1) {
                    if (partial.startsWith("@")) {
                        for (String s : java.util.List.of("@a", "@p", "@r", "@s", "@e")) {
                            if (s.startsWith(partial)) result.add(s);
                        }
                    }
                    for (NetworkHandler p : players.values()) {
                        if (p.username.toLowerCase().startsWith(partial.toLowerCase())) {
                            result.add(p.username);
                        }
                    }
                }
            }
            default -> {
                if (com.CharunCore.server.command.VanillaCommands.isHandled(cmd)) {
                    result.addAll(com.CharunCore.server.command.VanillaCommands
                        .suggest(this, cmd, argIdx, parts, partial));
                    return result;
                }
                if (argIdx == 0) {
                    for (String cmd2 : ALL_COMMANDS) {
                        if (cmd2.startsWith(partial)) result.add("/" + cmd2);
                    }
                }
            }
        }
        return result;
    }

    public static String difficultyName(int diff) {
        return switch (diff) { case 0 -> "peaceful"; case 1 -> "easy"; case 2 -> "normal"; default -> "hard"; };
    }
//    private void handleCommand(String cmd) {
//        String[] args = cmd.split(" ");
//        if (args[0].equals("time") && args.length >= 3 && args[1].equals("set")) {
//            try {
//                long time = Long.parseLong(args[2]);
//                com.CharunCore.server.Main.dayTime = time; // 确保 Main 中 dayTime 是 public static
//                //broadcastSystemMessage("时间已设置为 " + time, "gray");
//            } catch (Exception e) {}
//        } else if (args[0].equals("gamemode") && args.length >= 2) {
//            try {
//                int mode = Integer.parseInt(args[1]);
//                final int finalMode = mode;
//                sendPacket(ctx, 0x26, pb -> { // 0x26 Game Event (3 = Change Gamemode)
//                    pb.writeByte(3);
//                    pb.writeFloat((float) mode);
//                });
////                for (NetworkHandler h : players.values()) {
////                    if (h.ctx == null) continue;
////                    h.sendPacket(h.ctx, 0x44, pb -> {
////                        pb.writeByte(0x04); // UPDATE_GAME_MODE action
////                        pb.writeVarInt(1);
////                        pb.writeUUID(this.uuid);
////                        pb.writeVarInt(finalMode);
////                    });
////                }
//                //broadcastSystemMessage("游戏模式已更改", "gray");
//            } catch (Exception e) {}
//        } else if (args[0].equals("tp") && args.length >= 4) {
//            try {
//                double tx = Double.parseDouble(args[1]);
//                double ty = Double.parseDouble(args[2]);
//                double tz = Double.parseDouble(args[3]);
//                sendPacket(ctx, 0x46, pb -> {
//                    pb.writeVarInt(1);
//                    pb.writeDouble(tx); pb.writeDouble(ty); pb.writeDouble(tz);
//                    pb.writeDouble(0); pb.writeDouble(0); pb.writeDouble(0);
//                    pb.writeFloat(0); pb.writeFloat(0);
//                    pb.writeInt(0);
//                });
//            } catch (Exception e) {}
//        }
//    }

    /** Parse "day"|"night"|"noon"|"midnight" or a raw tick number. Returns -1 on error. */
    public static long parseTimeValue(String s) {
        return switch (s.toLowerCase()) {
            case "day"      -> 1000L;
            case "noon"     -> 6000L;
            case "night"    -> 13000L;
            case "midnight" -> 18000L;
            default -> {
                try { yield Long.parseLong(s); }
                catch (NumberFormatException e) { yield -1L; }
            }
        };
    }

    /** Parse "survival"|"creative"|"adventure"|"spectator" or 0-3. Returns -1 on error. */
    public static int parseGameMode(String s) {
        return switch (s.toLowerCase()) {
            case "0", "survival"   -> 0;
            case "1", "creative"   -> 1;
            case "2", "adventure"  -> 2;
            case "3", "spectator"  -> 3;
            default -> -1;
        };
    }

    /** 把自己传送到绝对坐标 (同维度)。 */
    public void teleportTo(double tx, double ty, double tz) {
        teleportPlayer(this, tx, ty, tz);
        this.fallDistance = 0.0f;
    }

    /** Teleport a player to absolute coordinates. */
    public static void teleportPlayer(NetworkHandler target, double tx, double ty, double tz) {
        var teleportEvent = EVENTS.fire(new PlayerTeleportEvent(
                target, target.x, target.y, target.z, tx, ty, tz));
        if (teleportEvent.isCancelled()) return;
        final double fx = teleportEvent.getToX();
        final double fy = teleportEvent.getToY();
        final double fz = teleportEvent.getToZ();
        if (!Double.isFinite(fx) || !Double.isFinite(fy) || !Double.isFinite(fz)) return;
        target.x = fx; target.y = fy; target.z = fz;
        target.lastX = fx; target.lastY = fy; target.lastZ = fz;
        int teleportId = ++target.teleportIdCounter;
        // Bug34: 记录待确认, 客户端回确认前丢弃其移动包并每 20 tick 重发
        target.markTeleportPending(fx, fy, fz);
        target.sendPlayerPositionPacket(target.ctx, teleportId, fx, fy, fz);
    }

    private volatile int teleportIdCounter = 0;

    // ─────────────────────────────────────────────────────────────────────
    // Bug34: 传送确认 / 位置自纠偏（对齐原版 ServerGamePacketListenerImpl）
    //
    // 反编译原版（混淆名 ayi）得到的权威逻辑：
    //   private boolean u() {                    // updateAwaitingTeleport
    //       if (this.H != null) {               // awaitingPositionFromClient
    //           if (this.q - this.J > 20) {    // >20 tick 未确认 -> 重发传送包
    //               this.J = this.q;
    //               this.a(...);
    //           }
    //           return true;                   // ★ 未确认前丢弃一切移动包
    //       }
    //       this.J = this.q;
    //       return false;
    //   }
    //
    // 原版客户端收到 teleport 包后会回一个 ServerboundAcceptTeleportationPacket，
    // 服务端据此把 H 置空；若在 H==null 时收到确认包，原版直接踢人
    // (multiplayer.disconnect.invalid_player_movement)。
    //
    // 本项目此前**只发不等**：teleportIdCounter 自增后从未被任何东西消费，
    // PLAY 态也没处理任何确认包 —— 于是客户端自视位置与服务端位置一旦漂移就
    // 永不收敛，表现为"只有自己抽搐/他人正常/能互动但不能动/重复死前动作"。
    // ─────────────────────────────────────────────────────────────────────

    /** 待客户端确认的传送目标；null = 当前无待确认传送。原版字段 awaitingPositionFromClient(混淆名 H)。 */
    private volatile double[] awaitingTeleportPos = null;

    /** 上次检查确认状态的 tick 计数。原版 awaitingTeleportTime(混淆名 J)。 */
    private volatile int awaitingTeleportTick = 0;

    /** 本连接累计 tick 数，作为原版 q(tickCount) 的对应物。 */
    private volatile int clientTick = 0;

    /** 收到过客户端移动包的累计数。原版 receivedMovePacketCount(混淆名 O)。 */
    private volatile int receivedMovePackets = 0;

    /** 上一 tick 时的移动包计数。原版 knownMovePacketCount(混淆名 P)。 */
    private volatile int knownMovePackets = 0;

    /**
     * 每 tick 调用：处理"超过 20 tick 未收到传送确认则重发"（原版 u() 的前半段）。
     *
     * <p>必须在每 tick 早期调用；返回 true 表示当前仍在等待确认，
     * 此时 {@link #handleMove} 应丢弃客户端移动包。
     */
    private boolean updateAwaitingTeleport() {
        double[] target = awaitingTeleportPos;
        if (target == null) {
            awaitingTeleportTick = clientTick;
            return false;
        }
        if (clientTick - awaitingTeleportTick > 20) {
            if (receivedMovePackets > knownMovePackets) {
                knownMovePackets = receivedMovePackets;
                this.x = target[0];
                this.y = target[1];
                this.z = target[2];
                this.lastX = target[0];
                this.lastY = target[1];
                this.lastZ = target[2];
                awaitingTeleportPos = null;
                awaitingTeleportTick = clientTick;
                return false;
            }
            knownMovePackets = receivedMovePackets;
            awaitingTeleportTick = clientTick;
            resendTeleport(target[0], target[1], target[2]);
        }
        return true;
    }

    /** 重发一次传送包（沿用同一个 teleportId，客户端仍会回确认）。 */
    private void resendTeleport(double tx, double ty, double tz) {
        sendPlayerPositionPacket(ctx, teleportIdCounter, tx, ty, tz);
    }

    /** 统一发送 0x46 synchronize_player_position 并过滤非有限值，防止 NaN/Inf 污染客户端坐标。 */
    private void sendPlayerPositionPacket(ChannelHandlerContext targetCtx, int tpId,
                                          double tx, double ty, double tz) {
        if (targetCtx == null) return;
        if (!Double.isFinite(tx) || !Double.isFinite(ty) || !Double.isFinite(tz)) return;
        final float fyaw = Float.isFinite(this.yaw) ? this.yaw : 0.0f;
        final float fpitch = Float.isFinite(this.pitch) ? this.pitch : 0.0f;
        sendPacket(targetCtx, 0x46, pb -> {
            pb.writeVarInt(tpId);
            pb.writeDouble(tx); pb.writeDouble(ty); pb.writeDouble(tz);
            pb.writeDouble(0); pb.writeDouble(0); pb.writeDouble(0);
            pb.writeFloat(fyaw); pb.writeFloat(fpitch);
            pb.writeInt(0);
        });
    }

    /**
     * 记录一次"已发给客户端、等待确认"的传送。
     * 所有发0x46 的地方（含 teleportPlayer / 维度切换 / 重生）都必须走这里。
     */
    private void markTeleportPending(double tx, double ty, double tz) {
        if (!Double.isFinite(tx) || !Double.isFinite(ty) || !Double.isFinite(tz)) return;
        knownMovePackets = receivedMovePackets;
        awaitingTeleportPos = new double[]{tx, ty, tz};
        awaitingTeleportTick = clientTick;
    }

    /**
     * 处理客户端的传送确认包（ServerboundAcceptTeleportationPacket，play 态 id=0x03）。
     *
     * <p>对齐原版 {@code a(aid)}：id 不匹配或无待确认 -> 不做处理（不踢人，
     * 与原版踢人的差异是刻意保留的兼容：本项目 1.21.11 客户端在部分边界下
     * 会重发确认，踢人会造成不可复现的断线）。
     */
    private void handleAcceptTeleport(int id) {
        double[] target = awaitingTeleportPos;
        if (target == null) return;          // 无待确认: 原版此处踢人, 见上
        if (id != teleportIdCounter) return; // 过期/伪造的确认
        this.x = target[0];
        this.y = target[1];
        this.z = target[2];
        this.lastX = target[0];
        this.lastY = target[1];
        this.lastZ = target[2];
        knownMovePackets = receivedMovePackets;
        awaitingTeleportPos = null;
        awaitingTeleportTick = clientTick;
        resetChunkSendQueue();
    }

    // ============================================================
    // 矿车骑乘 / 生成辅助
    // ============================================================
    private static boolean isMinecartItem(String name) {
        return "minecart".equals(name) || "chest_minecart".equals(name)
            || "furnace_minecart".equals(name) || "tnt_minecart".equals(name)
            || "hopper_minecart".equals(name) || "command_block_minecart".equals(name);
    }

    /** 玩家右键轨道时，寻找用于生成矿车的轨道方块坐标；无则返回 null。 */
    private int[] findRailForMinecart(int[] pos, int face) {
        int[][] cands = { pos, faceOffset(pos, face) };
        for (int[] c : cands) {
            if (c == null) continue;
            int st = WorldManager.getBlockState(this.currentDim, c[0], c[1], c[2]);
            String n = BlockStateHelper.getName(st);
            if ("rail".equals(n) || "powered_rail".equals(n) || "activator_rail".equals(n) || "detector_rail".equals(n)) {
                return c;
            }
        }
        return null;
    }

    /** 按玩家朝向初始化矿车行进方向(选与朝向点积最大的轨道端口)。 */
    private void initCartDir(MinecartEntity cart, float yaw) {
        int rx = (int) Math.floor(cart.x), ry = (int) Math.floor(cart.y), rz = (int) Math.floor(cart.z);
        int st = WorldManager.getBlockState(cart.dim, rx, ry, rz);
        String shape = BlockStateHelper.getProp(st, "shape");
        int[][] ports = portsForShape(shape);
        double fdx = -Math.sin(Math.toRadians(yaw));
        double fdz = Math.cos(Math.toRadians(yaw));
        double best = Double.NEGATIVE_INFINITY;
        int[] bestP = ports[0];
        for (int[] p : ports) {
            double dot = fdx * p[0] + fdz * p[1];
            if (dot > best) { best = dot; bestP = p; }
        }
        cart.dirX = bestP[0]; cart.dirZ = bestP[1];
        cart.yaw = (float) Math.toDegrees(Math.atan2(-cart.dirX, cart.dirZ));
    }

    private static int[][] portsForShape(String shape) {
        switch (shape) {
            case "north_south":            return new int[][]{{0, -1}, {0, 1}};
            case "east_west":              return new int[][]{{1, 0}, {-1, 0}};
            case "ascending_north":        return new int[][]{{0, -1}, {0, 1}};
            case "ascending_south":        return new int[][]{{0, -1}, {0, 1}};
            case "ascending_east":         return new int[][]{{1, 0}, {-1, 0}};
            case "ascending_west":         return new int[][]{{1, 0}, {-1, 0}};
            case "south_east":             return new int[][]{{0, 1}, {1, 0}};
            case "south_west":             return new int[][]{{0, 1}, {-1, 0}};
            case "north_west":             return new int[][]{{0, -1}, {-1, 0}};
            case "north_east":             return new int[][]{{0, -1}, {1, 0}};
            default:                       return new int[][]{{0, -1}, {0, 1}};
        }
    }

    /**
     * 右键实体（`interact` 0x3E）：目前处理**骑乘**（马/驴/骡/猪/炽足兽）。
     *
     * <p>★ 这条包此前**完全没有处理**，所以右键马/猪毫无反应 ——
     * 这正是实机"没有骑乘功能"的根因（驯服也依赖同一条包，下一批补）。
     * 鞍的判定与原版一致：手里拿着鞍右键 → 装鞍；已装鞍再右键 → 骑上去。
     */
    /**
     * 创造/旁观模式下中键取方块（`ServerboundPickItemFromBlockPacket`）。
     *
     * <p>原版行为：取该方块的**物品形态**；若快捷栏里已有则切换到那一格，
     * 否则（仅创造）直接放到当前手持格。此前**整个功能不存在** —— 中键在创造下毫无反应。
     */
    private void handlePickItemFromBlock(int x, int y, int z, boolean includeData) {
        if (gameMode != 1 && gameMode != 3) return;          // 原版仅创造/旁观
        int state = WorldManager.getBlockState(currentDim, x, y, z);
        String full = BlockStateHelper.getName(state);
        if (full == null || full.isEmpty()) return;
        // 去掉属性后缀（"oak_log[axis=y]" -> "oak_log"）
        String base = full.contains("[") ? full.substring(0, full.indexOf('[')) : full;
        int itemId = BlockManager.getItemIdByName(base);
        if (itemId <= 0) return;
        int held = 36 + heldItemSlot;
        // 快捷栏里已有 → 切过去（原版 `Inventory.findSlotMatchingItem`）
        for (int i = 36; i <= 44; i++) {
            if (data.inventoryIds[i] == itemId && data.inventoryCounts[i] > 0) {
                heldItemSlot = (short) (i - 36);
                broadcastEquipment();      // 与 0x34 held_item_slot 一致：切换后广播装备
                return;
            }
        }
        data.inventoryIds[held] = itemId;
        data.inventoryCounts[held] = 1;
        sendSlotUpdate(0, held);
    }

    /**
     * 创造/旁观模式下中键取生物（`ServerboundPickItemFromEntityPacket`）。
     *
     * <p>原版取的是**刷怪蛋**（`EntityType.byId(...).getDefaultLootItem()` 等价的
     * spawn egg）；本项目无刷怪蛋体系时退化为同名物品，都没有则什么都不做。
     */
    private void handlePickItemFromEntity(int eid) {
        if (gameMode != 1 && gameMode != 3) return;
        Entity e = EntityManager.getEntity(eid);
        if (e == null) return;
        // ★ `MobEntity` 的名字字段是 `entityName`（final），`Entity.typeName` 对它恒为 null；
        //   其余实体（箭/珍珠/末影龙…）才用 `typeName`。
        String name = (e instanceof MobEntity m) ? m.entityName : e.typeName;
        if (name == null) return;
        int egg = BlockManager.getItemIdByName(name + "_spawn_egg");
        int itemId = egg > 0 ? egg : BlockManager.getItemIdByName(name);
        if (itemId <= 0) return;
        int held = 36 + heldItemSlot;
        data.inventoryIds[held] = itemId;
        data.inventoryCounts[held] = 1;
        sendSlotUpdate(0, held);
    }

    /**
     * 把客户端的书页编辑写回物品（`edit_book` 0x17）。
     *
     * <p>槽位映射：原版 `Inventory` 的 0..8=热键栏、9..35=主背包、36..39=盔甲、40=副手；
     * 本项目背包约定 5..8=盔甲、9..35=主背包、36..44=快捷栏、45=副手。
     * 所以热键栏要 **+36**，副手 40 → 45，其余一致。
     *
     * <p>原版语义（{@code ayi}）：
     * <ul>
     *   <li>有 {@code title} ⇒ **签名成书**：物品换成 {@code written_book}，
     *       写 {@code written_book_content(title, author, generation=0, pages, resolved=true)}；</li>
     *   <li>无 {@code title} ⇒ 只把页写回 {@code writable_book_pages}。</li>
     * </ul>
     */
    private void applyBookEdit(int slot, java.util.List<String> pages, String title) {
        int ps;
        if (slot >= 0 && slot <= 8) ps = 36 + slot;          // 热键栏
        else if (slot == 40) ps = 45;                        // 副手
        else if (slot >= 9 && slot <= 39) ps = slot;         // 主背包/盔甲（两套约定一致）
        else return;                                         // 越界：原版同样直接 return

        int cur = data.inventoryIds[ps];
        if (cur <= 0) return;
        String name = BlockManager.itemIdToName(cur);
        if (name == null) return;
        boolean writable = "writable_book".equals(name) || "book_and_quill".equals(name);
        if (!writable && title == null) return;              // 非书与笔且不签名 → 忽略

        if (title != null) {
            // 签名：换成 written_book（原版 dlx.wl），并把 title 作为第一页并入
            int writtenId = BlockManager.getItemIdByName("written_book");
            if (writtenId <= 0) return;
            data.inventoryIds[ps] = writtenId;
            data.inventoryPages[ps] = pages.toArray(new String[0]);
            data.inventoryBookTitle[ps] = title.length() > 32 ? title.substring(0, 32) : title;
            data.inventoryBookAuthor[ps] = this.username;
        } else {
            data.inventoryPages[ps] = pages.toArray(new String[0]);
            data.inventoryBookTitle[ps] = null;
            data.inventoryBookAuthor[ps] = null;
        }
        // 回写槽位，让客户端立刻看到新内容
        sendSlotUpdateRaw(0, ps, data.inventoryIds[ps], data.inventoryCounts[ps]);
    }

    /**
     * 生物右键交互的**唯一入口**。
     *
     * <p>对应原版 {@code Mob.mobInteract} / {@code AbstractHorse.mobInteract} /
     * {@code BreedableAnimal.mobInteract} / {@code Leashable} 等一串覆写。
     * 分派顺序基本按原版：拴绳 → 治疗 → 装箱 → 鞍/骑乘 → 命名牌 → 剪/挤 →
     * 生物特有（猪灵/铁傀儡/雪傀儡）→ 狼猫驯服 → **繁殖求爱**。
     *
     * @param secondary {@code usingSecondaryAction}（原版 {@code Player.isSecondaryUseActive()}）
     *
     * <p>★★★ 历史教训（务必记住）：这批交互曾有一半挂在 {@code id == 0x3E} 上，
     * 而 1.21.11 的 {@code interact} 真实 id 是 **0x19**：
     * 由「{@code aia}(GameProtocols) 服务端 play 列表注册顺序」枚举得
     * {@code ahz.bM} = 25 = 0x19，并用 {@code ahz.bH}(container_close) = 18 = 0x12
     * 做双锚点校验。⇒ 0x3E 那条 else-if **永远不会匹配**，
     * 骑乘/驯服/拴绳/装箱/命名牌在实机里全部无响应。
     * 现在统一走这里，并用**真实 0x19 包**做端到端用例。
     */
    private void handleMobInteract(MobEntity mob, boolean secondary) {
        // 村民：交易界面（原版 `AbstractVillager.mobInteract`）
        if ("villager".equals(mob.entityName)) { openMerchant(mob); return; }
        if (mob.deathTime != 0) return;

        String n = mob.entityName;
        int held = 36 + heldItemSlot;
        int heldId = data.inventoryIds[held];
        String heldName = heldId > 0 ? BlockManager.itemIdToName(heldId) : null;

        // ── ① 拴绳 ────────────────────────────────────────────────────────
        //    解开 = 潜行右键（原版靠 isSecondaryUseActive）。不能判"手里还有拴绳" ——
        //    上绳会把它吃掉，最后一根用完就永远解不开。
        if (mob.leashHolderEid == this.eid && (secondary || "lead".equals(heldName))) {
            mob.detachLeash();
            giveItem(BlockManager.getItemIdByName("lead"), 1);
            sendInventoryUpdate();
            sendFeedback("已解开拴绳", "gray");
            return;
        }
        if ("lead".equals(heldName)) {
            if ("ender_dragon".equals(n) || "wither".equals(n)) return;   // boss 不可拴
            if (mob.leashHolderEid == 0) {
                mob.leashHolderEid = this.eid;
                com.CharunCore.server.world.entity.EntityManager.broadcastLeash(mob);
                if (gameMode == 0) {
                    data.inventoryCounts[held]--;
                    if (data.inventoryCounts[held] <= 0) data.inventoryIds[held] = 0;
                    sendSlotUpdate(0, held);
                }
            }
            return;
        }

        // ── ② 僵尸村民治疗：先溅射虚弱药水，再金苹果右键 ────────────────────
        if ("golden_apple".equals(heldName) && "zombie_villager".equals(n)
                && mob.cureTimer < 0 && mob.hasEffect("weakness")) {
            mob.beginCure();
            if (gameMode == 0 || gameMode == 2) {
                data.inventoryCounts[held]--;
                if (data.inventoryCounts[held] <= 0) data.inventoryIds[held] = 0;
                sendSlotUpdate(0, held);
            }
            sendSoundAt("minecraft:entity.zombie_villager.cure",
                mob.x, mob.y, mob.z, 1.0f, 1.0f);
            return;
        }

        // ── ③ 坐骑背包（驴/骡/羊驼）：箱子右键装箱；潜行右键开界面 ──────────
        if (MobEntity.canEquipChest(n)) {
            if ("chest".equals(heldName) && !mob.hasChest) {
                mob.hasChest = true;
                // 驴/骡固定 5 列；羊驼原版按 strength(1..5)，本项目无该字段，按 eid 稳定派生
                mob.horseChestColumns = ("llama".equals(n) || "trader_llama".equals(n))
                    ? 1 + Math.floorMod(mob.id, 5) : 5;
                if (gameMode == 0) {
                    data.inventoryCounts[held]--;
                    if (data.inventoryCounts[held] <= 0) data.inventoryIds[held] = 0;
                    sendSlotUpdate(0, held);
                }
                sendFeedback("已装上箱子（" + mob.horseChestSize() + " 格）", "green");
                return;
            }
            if (secondary && mob.hasChest) { openHorseInventory(mob); return; }
        }

        // ── ④ 鞍 + 骑乘（马/驴/骡/猪/炽足兽）─────────────────────────────
        boolean rideable = "horse".equals(n) || "donkey".equals(n) || "mule".equals(n)
            || "pig".equals(n) || "strider".equals(n);
        if (rideable) {
            // 马/驴/骡未驯服时骑上去有 1/3 概率驯服成功，否则被甩下
            if (!mob.tamed && ("horse".equals(n) || "donkey".equals(n) || "mule".equals(n))) {
                if (java.util.concurrent.ThreadLocalRandom.current().nextInt(3) != 0) return;
                var tameEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.EntityTameEvent(mob, this));
                if (tameEvt.isCancelled()) return;
                mob.tamed = true;
                mob.owner = this.uuid;
                AdvancementManager.onTameAnimal(this, n);
                sendFeedback("已驯服 " + n + "！", "green");
            }
            if (mob.passengerEid >= 0) return;                 // 已有乘客
            int saddleId = BlockManager.getItemIdByName("saddle");
            if (!mob.saddled) {
                if (saddleId <= 0 || heldId != saddleId) return;
                mob.saddled = true;
                if (gameMode == 0) {
                    data.inventoryCounts[held]--;
                    if (data.inventoryCounts[held] <= 0) data.inventoryIds[held] = 0;
                    sendSlotUpdate(0, held);
                }
            }
            var rideEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.VehicleEnterEvent(this, mob));
            if (rideEvt.isCancelled()) return;
            this.riddenEntity = mob;
            mob.passengerEid = this.eid;
            broadcastSetPassengers(mob.id, new int[]{ this.eid });
            return;
        }

        // ── ⑤ 命名牌：任意生物 ────────────────────────────────────────────
        if ("name_tag".equals(heldName)) {
            String custom = data.inventoryCustomName[held];
            if (custom != null && !custom.isEmpty()) {
                mob.customName = custom;
                // 名字要客户端看得见，必须广播 metadata（DATA_CUSTOM_NAME + _VISIBLE）
                com.CharunCore.server.world.entity.EntityManager.broadcastMetadata(mob);
                if (gameMode == 0) {
                    data.inventoryCounts[held]--;
                    if (data.inventoryCounts[held] <= 0) data.inventoryIds[held] = 0;
                    sendSlotUpdate(0, held);
                }
                sendFeedback("已命名为 " + custom, "green");
            }
            return;
        }

        // ── ⑥ 剪：羊毛 / 哞菇蘑菇 / 雪傀儡南瓜头 ─────────────────────────
        if ("shears".equals(heldName) && "sheep".equals(n) && !mob.sheared) {
            var shearEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerShearEntityEvent(this, mob));
            if (shearEvt.isCancelled()) return;
            mob.sheared = true;
            int wool = BlockManager.getItemIdByName("white_wool");
            if (wool > 0) {
                com.CharunCore.server.world.entity.EntityManager.addEntity(
                    new com.CharunCore.server.world.entity.ItemEntity(
                        com.CharunCore.server.world.entity.EntityManager.allocateId(),
                        mob.x, mob.y + 0.5, mob.z, wool,
                        1 + java.util.concurrent.ThreadLocalRandom.current().nextInt(3)));
            }
            damageHeldItem(held, 1);                          // 扣耐久，不是消耗整把
            sendSoundAt("minecraft:entity.sheep.shear", mob.x, mob.y, mob.z, 1.0f, 1.0f);
            return;
        }
        if ("shears".equals(heldName) && "mooshroom".equals(n)) {
            var shearEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerShearEntityEvent(this, mob));
            if (shearEvt.isCancelled()) return;
            int rm = BlockManager.getItemIdByName("red_mushroom");
            if (rm > 0) {
                com.CharunCore.server.world.entity.EntityManager.addEntity(
                    new com.CharunCore.server.world.entity.ItemEntity(
                        com.CharunCore.server.world.entity.EntityManager.allocateId(),
                        mob.x, mob.y + 0.5, mob.z, rm, 5));
            }
            damageHeldItem(held, 1);
            return;
        }
        if ("shears".equals(heldName) && "snow_golem".equals(n)) {
            var shearEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerShearEntityEvent(this, mob));
            if (shearEvt.isCancelled()) return;
            int cp = BlockManager.getItemIdByName("carved_pumpkin");
            if (cp > 0) {
                com.CharunCore.server.world.entity.EntityManager.addEntity(
                    new com.CharunCore.server.world.entity.ItemEntity(
                        com.CharunCore.server.world.entity.EntityManager.allocateId(),
                        mob.x, mob.y + 0.5, mob.z, cp, 1));
            }
            damageHeldItem(held, 1);
            return;
        }

        // ── ⑦ 挤奶（牛/哞菇）与蘑菇煲（哞菇）──────────────────────────────
        if ("bucket".equals(heldName) && ("cow".equals(n) || "mooshroom".equals(n))) {
            int milk = BlockManager.getItemIdByName("milk_bucket");
            if (milk > 0) {
                data.inventoryIds[held] = milk;
                data.inventoryCounts[held] = 1;
                writePlayerSlotMeta(held, null);
                sendSlotUpdate(0, held);
            }
            sendSoundAt("minecraft:entity.cow.milk", mob.x, mob.y, mob.z, 1.0f, 1.0f);
            return;
        }
        if ("bowl".equals(heldName) && "mooshroom".equals(n)) {
            int stew = BlockManager.getItemIdByName("mushroom_stew");
            if (stew > 0) {
                data.inventoryIds[held] = stew;
                data.inventoryCounts[held] = 1;
                writePlayerSlotMeta(held, null);
                sendSlotUpdate(0, held);
            }
            sendSoundAt("minecraft:entity.mooshroom.suspicious_milk",
                mob.x, mob.y, mob.z, 1.0f, 1.0f);
            return;
        }

        // ── ⑧ 生物特有：猪灵以物易物 / 铁傀儡修理 ─────────────────────────
        if ("piglin".equals(n) && "gold_ingot".equals(heldName)) {
            if (gameMode == 0) {
                data.inventoryCounts[held]--;
                if (data.inventoryCounts[held] <= 0) data.inventoryIds[held] = 0;
                sendSlotUpdate(0, held);
            }
            giveItem(BlockManager.getItemIdByName("gold_nugget"), 2);
            sendInventoryUpdate();
            return;
        }
        if ("iron_golem".equals(n) && "iron_ingot".equals(heldName)) {
            if (mob.health < mob.maxHealth) {
                mob.health = Math.min(mob.maxHealth, mob.health + 25.0f);
                if (gameMode == 0) {
                    data.inventoryCounts[held]--;
                    if (data.inventoryCounts[held] <= 0) data.inventoryIds[held] = 0;
                    sendSlotUpdate(0, held);
                }
            }
            return;
        }

        // ── ⑨ 狼 / 猫：驯服、坐下、生肉回血 ──────────────────────────────
        if ("wolf".equals(n) || "cat".equals(n)) {
            int pSlot = 36 + heldItemSlot;
            int pId = data.inventoryIds[pSlot];
            String pHeld = pId > 0 ? BlockManager.itemIdToName(pId) : null;
            if (pHeld != null) {
                if (mob.tamed) {
                    if (this.isSneaking && !mob.baby) {
                        mob.sitting = !mob.sitting;
                        com.CharunCore.server.world.entity.EntityManager.broadcastMetadata(mob);
                        return;
                    }
                    boolean meat = pHeld.equals("beef") || pHeld.equals("porkchop")
                        || pHeld.equals("chicken") || pHeld.equals("mutton")
                        || pHeld.equals("rabbit") || pHeld.equals("cod")
                        || pHeld.equals("salmon");
                    if (meat && mob.health < mob.maxHealth) {
                        data.inventoryCounts[pSlot]--;
                        if (data.inventoryCounts[pSlot] <= 0) data.inventoryIds[pSlot] = 0;
                        sendSlotUpdate(0, pSlot);
                        mob.health = Math.min(mob.maxHealth, mob.health + 5.0f);
                        return;
                    }
                } else if (!mob.baby && (("wolf".equals(n) && "bone".equals(pHeld))
                        || ("cat".equals(n) && ("cod".equals(pHeld) || "salmon".equals(pHeld))))) {
                    data.inventoryCounts[pSlot]--;
                    if (data.inventoryCounts[pSlot] <= 0) data.inventoryIds[pSlot] = 0;
                    sendSlotUpdate(0, pSlot);
                    if (java.util.concurrent.ThreadLocalRandom.current().nextInt(3) == 0) {
                        var tameEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.EntityTameEvent(mob, this));
                        if (tameEvt.isCancelled()) return;
                        mob.tamed = true;
                        mob.owner = this.uuid;
                        mob.sitting = true;
                        mob.persistRequired = true;   // 驯养宠物永不 despawn
                        AdvancementManager.onTameAnimal(this, mob.entityName);
                        sendSoundAt("minecraft:entity.cat.purr",
                            mob.x, mob.y, mob.z, 1.0f, 1.0f);
                        sendFeedback("你驯服了这只" + ("wolf".equals(n) ? "狼" : "猫"), "green");
                        com.CharunCore.server.world.entity.EntityManager.broadcastMetadata(mob);
                    }
                    return;
                }
            }
        }

        // ── ⑩ 繁殖：喂食进入**求爱期**（不是回血！）──────────────────────
        //     原版 `BreedableAnimal.mobInteract`：消耗食物 → `setInLove(null)`，
        //     随后两只发情动物靠近才生幼崽。狼/猫在上面已优先处理，不会走到这里。
        if (mob.isBreedable() && !mob.baby
                && mob.loveTimer <= 0 && mob.breedCooldown <= 0) {
            if (heldName != null && MobEntity.isBreedFood(n, heldName)) {
                if (gameMode == 0) {
                    data.inventoryCounts[held]--;
                    if (data.inventoryCounts[held] <= 0) data.inventoryIds[held] = 0;
                    sendSlotUpdate(0, held);
                }
                mob.loveTimer = 600;   // 发情期 30 秒
                return;
            }
        }
    }

    /** 玩家骑上矿车：发送 set_passengers(0x69) 给所有玩家(含自己)。 */
    private void tryMount(MinecartEntity cart) {
        var evt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.VehicleEnterEvent(this, cart));
        if (evt.isCancelled()) return;
        this.riddenEntity = cart;
        cart.passengerEid = this.eid;
        cart.speed = 0.0;
        cart.throttle = 0;
        initCartDir(cart, this.yaw);
        broadcastSetPassengers(cart.id, new int[]{ this.eid });
    }

    private static boolean isBoatItem(String name) {
        return name != null && (name.endsWith("_boat") || name.endsWith("_raft"));
    }

    private void tryPlaceBoatFromLook(String itemName, int slot) {
        if (System.currentTimeMillis() - lastBoatPlaceAtMs < 150L) return;
        double eyeY = this.y + (this.isSneaking ? 1.27 : 1.62);
        double yawRad = Math.toRadians(this.yaw);
        double pitchRad = Math.toRadians(this.pitch);
        double dx = -Math.sin(yawRad) * Math.cos(pitchRad);
        double dy = -Math.sin(pitchRad);
        double dz =  Math.cos(yawRad) * Math.cos(pitchRad);
        for (double dist = 0.5; dist <= 5.0; dist += 0.1) {
            int bx = (int) Math.floor(this.x + dx * dist);
            int by = (int) Math.floor(eyeY + dy * dist);
            int bz = (int) Math.floor(this.z + dz * dist);
            int st = WorldManager.getBlockState(this.currentDim, bx, by, bz);
            String bName = BlockStateHelper.getName(st);
            if ("water".equals(bName)) {
                int wy = by;
                while (wy < 319) {
                    int above = WorldManager.getBlockState(this.currentDim, bx, wy + 1, bz);
                    if (!"water".equals(BlockStateHelper.getName(above))) break;
                    wy++;
                }
                spawnPlacedBoat(itemName, bx + 0.5, wy + 0.875, bz + 0.5, slot, false);
                return;
            }
            if (!"air".equals(bName) && !"cave_air".equals(bName) && !"void_air".equals(bName)) {
                int prevY = (int) Math.floor(eyeY + dy * (dist - 0.1));
                int placeY = Math.max(by + 1, prevY);
                spawnPlacedBoat(itemName, bx + 0.5, placeY, bz + 0.5, slot, false);
                return;
            }
        }
    }

    private void spawnPlacedBoat(String itemName, double bx, double by, double bz, int slot, boolean fromUseItemOn) {
        if (fromUseItemOn) lastBoatPlaceAtMs = System.currentTimeMillis();
        BoatEntity boat = new BoatEntity(EntityManager.allocateId(), itemName, bx, by, bz);
        boat.dim = this.currentDim;
        boat.yaw = this.yaw;
        EntityManager.addEntity(boat);
        if (gameMode == 0 && slot >= 0 && slot < data.inventoryCounts.length) {
            data.inventoryCounts[slot]--;
            if (data.inventoryCounts[slot] <= 0) {
                data.inventoryIds[slot] = 0;
                data.inventoryCounts[slot] = 0;
            }
            sendSlotUpdate(0, slot);
        }
    }

    /** 同步乘客玩家位置与免摔落伤害。 */
    public void syncPassengerPosition(double px, double py, double pz) {
        this.x = px;
        this.y = py;
        this.z = pz;
        this.lastX = px;
        this.lastY = py;
        this.lastZ = pz;
        this.fallDistance = 0.0f;
    }

    /** ★【#62】玩家上船：与矿车同一套 set_passengers(0x69)。 */
    private void tryMountBoat(BoatEntity boat) {
        if (boat == null || boat.dead || boat.passengerEid >= 0) return;
        var evt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.VehicleEnterEvent(this, boat));
        if (evt.isCancelled()) return;
        this.riddenEntity = boat;
        boat.mount(this.eid);
        broadcastSetPassengers(boat.id, new int[]{ this.eid });
    }

    /** 玩家下车：发送空乘客列表并将玩家传送到载具上方。 */
    private void dismount() {
        if (this.riddenEntity == null) return;
        Entity veh = this.riddenEntity;
        var exitEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.VehicleExitEvent(this, veh));
        if (exitEvt.isCancelled()) return;
        this.riddenEntity = null;
        this.fallDistance = 0.0f;
        double up = 1.0;
        if (veh instanceof MinecartEntity cart) {
            cart.passengerEid = -1;
            cart.throttle = 0;
            cart.speed = 0.0;
        } else if (veh instanceof BoatEntity boat) {
            boat.dismount();
            up = boat.height + 0.3;
        } else if (veh instanceof MobEntity mob) {
            // ★ 动物骑乘：清乘客并让玩家落在坐骑背上
            mob.passengerEid = -1;
            up = mob.height + 0.2;
        } else {
            return;
        }
        broadcastSetPassengers(veh.id, new int[0]);
        teleportPlayer(this, veh.x, veh.y + up, veh.z);
    }

    /** 发送 set_passengers(0x69)：vehicleId + 乘客 eid 列表。 */
    public static void broadcastSetPassengers(int vehicleId, int[] passengers) {
        for (NetworkHandler h : players.values()) {
            if (h.ctx == null) continue;
            h.sendPacket(h.ctx, 0x69, pb -> {
                pb.writeVarInt(vehicleId);
                pb.writeVarInt(passengers.length);
                for (int p : passengers) pb.writeVarInt(p);
            });
        }
    }

    // ── 【#108】`/ride` 支撑 ─────────────────────────────────────────────
    //
    // 原版 `RideCommand`(`aqf`，权限等级 2)：
    //   /ride <target> mount <vehicle>
    //   /ride <target> dismount
    // 五类错误（`aqf` 里的异常类型）：
    //   already_riding   目标已经在骑
    //   cant_ride_players 载具是玩家
    //   loop             载具就是目标自己
    //   wrong_dimension  维度不同（★ 本核心实体不带维度字段 ⇒ 无法检查，见下）
    //   mount.failure.generic 载具不能骑 / 已被占用

    /** 玩家当前骑着的载具（无则 null）。 */
    public Entity vehicleEntity() {
        return this.riddenEntity;
    }

    /**
     * 让**本玩家**骑上指定载具（= 原版 `Entity.startRiding(vehicle, force=true, ...)`）。
     *
     * @return false = 该载具类型本核心不支持 / 已被别人占着
     */
    public boolean mountOn(Entity vehicle) {
        if (vehicle == null || this.riddenEntity != null) return false;
        if (vehicle instanceof MinecartEntity cart) {
            if (cart.passengerEid >= 0) return false;
            tryMount(cart);
            return true;
        }
        if (vehicle instanceof BoatEntity boat) {
            if (boat.passengerEid >= 0) return false;
            tryMountBoat(boat);
            return true;
        }
        if (vehicle instanceof MobEntity mob) {
            if (mob.passengerEid >= 0) return false;
            var evt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.VehicleEnterEvent(this, mob));
            if (evt.isCancelled()) return false;
            this.riddenEntity = mob;
            mob.passengerEid = this.eid;
            broadcastSetPassengers(mob.id, new int[]{ this.eid });
            return true;
        }
        return false;
    }

    /**
     * 让本玩家下坐骑（= 原版 `Entity.stopRiding()`）。
     *
     * @return false = 本来就没在骑
     */
    public boolean dismountNow() {
        if (this.riddenEntity == null) return false;
        dismount();
        return true;
    }

    // ── 【#103】世界边界：6 个 s2c 包 ────────────────────────────────────
    //
    // 字段顺序逐字节取自原版（`javap -c`）：
    //   initialize_border(0x2A)        double centerX, double centerZ, double oldSize,
    //                                  double newSize, long lerpTime, varint absoluteMaxSize,
    //                                  varint warningBlocks, varint warningTime   （`aep`）
    //   set_border_center(0x56)        double x, double z                        （`age`）
    //   set_border_lerp_size(0x57)     double oldSize, double newSize, long lerpTime（`agf`）
    //   set_border_size(0x58)          double size                               （`agg`）
    //   set_border_warning_delay(0x59) varint warningTime                        （`agh`）
    //   set_border_warning_distance(0x5A) varint warningBlocks                   （`agi`）
    // ★★★ 字段顺序/类型错一个字节客户端就断线（"Failed to decode"），不要凭记忆写。

    /**
     * 写 `initialize_border` 的包体（纯函数，便于用例逐字段断言）。
     *
     * <p>字段序（`aep.write` 字节码）：centerX(D) centerZ(D) oldSize(D) newSize(D)
     * lerpTime(J) absoluteMaxSize(V) warningBlocks(V) warningTime(V)
     * ⇒ 固定长度 **40 + 6 = 46 字节**（三个 varint 都 < 2^21 时各占 4/1/1 字节）。
     */
    public static void writeInitializeBorder(com.CharunCore.server.network.protocol.PacketBuffer pb) {
        double size = com.CharunCore.server.world.WorldBorder.size();
        pb.writeDouble(com.CharunCore.server.world.WorldBorder.centerX());
        pb.writeDouble(com.CharunCore.server.world.WorldBorder.centerZ());
        pb.writeDouble(size);
        pb.writeDouble(size);
        // ★★★【#149】`lerpTime` 是 **VarLong**（原版 `aep` 读 `m()` 返回 long 但只吃 1 字节；
        //   用 harness `VanillaBorderFields` 实测：4 个 double 后 pos=32，`m()` 后 pos=**33**）。
        //   旧实现写定长 `writeLong`（8 字节）⇒ 包体 46 而非 39 ⇒ 客户端读到 36 就停，
        //   报 "initialize_border 多了 10 字节" 并断线。
        pb.writeVarLong(0L);
        pb.writeVarInt(com.CharunCore.server.world.WorldBorder.absoluteMaxSize());
        pb.writeVarInt(com.CharunCore.server.world.WorldBorder.warningBlocks());
        pb.writeVarInt(com.CharunCore.server.world.WorldBorder.warningTime());
    }

    // ── 【#106】Boss 血条：boss_event(0x09) ─────────────────────────────
    //
    // 包体（`adk` 的 StreamCodec）：`UUID id` + `varint operation` + `payload`
    // operation 序号（`adk$d` 枚举声明序）：0 ADD / 1 REMOVE / 2 UPDATE_PROGRESS /
    //   3 UPDATE_NAME / 4 UPDATE_STYLE / 5 UPDATE_PROPERTIES
    // payload（`adk$a` / `adk$e` / `adk$f` / `adk$h` / `adk$g` 的 `a(xq)` 逐条读）：
    //   ADD              Component(name) + float progress + varint color + varint overlay + byte flags
    //   REMOVE           （无）
    //   UPDATE_PROGRESS  float progress
    //   UPDATE_NAME      Component(name)
    //   UPDATE_STYLE     varint color + varint overlay
    //   UPDATE_PROPERTIES byte flags
    //
    // ★ flags 位（`adk.a(boolean,boolean,boolean)`）：bit0 = darkenScreen、
    //   bit1 = playBossMusic、bit2 = createWorldFog。
    // ★★ `progress` 是 **0..1 的比例**，不是 value；比例 = `clamp(value/max, 0, 1)`。
    // ★★★ 颜色/样式序（`ccs$a` / `ccs$b`）：
    //   color  PINK(0) BLUE(1) RED(2) GREEN(3) YELLOW(4) PURPLE(5) WHITE(6)
    //   overlay PROGRESS(0) NOTCHED_6(1) NOTCHED_10(2) NOTCHED_12(3) NOTCHED_20(4)
    //   注意 `Style` 的第 0 项原版叫 **PROGRESS** 而不是 SOLID。
    public static final int BOSS_ADD = 0, BOSS_REMOVE = 1, BOSS_UPDATE_PROGRESS = 2,
        BOSS_UPDATE_NAME = 3, BOSS_UPDATE_STYLE = 4, BOSS_UPDATE_PROPERTIES = 5;

    public static final String[] BOSS_COLORS = {
        "pink", "blue", "red", "green", "yellow", "purple", "white"};
    public static final String[] BOSS_OVERLAYS = {
        "progress", "notched_6", "notched_10", "notched_12", "notched_20"};

    private static org.cloudburstmc.nbt.NbtMap bossText(String s) {
        return org.cloudburstmc.nbt.NbtMap.builder().putString("text", s == null ? "" : s).build();
    }

    /**
     * 写 `boss_event`(0x09) 的包体（纯函数，便于用例逐字段解码）。
     *
     * <p>只有该 operation 需要的字段会被写出，其余参数忽略。
     */
    public static void writeBossEvent(PacketBuffer pb, java.util.UUID id, int op,
            String name, float progress, int color, int overlay, int flags) {
        pb.writeUUID(id);
        pb.writeVarInt(op);
        switch (op) {
            case BOSS_ADD -> {
                pb.writeAnonymousNbt(bossText(name));
                pb.writeFloat(progress);
                pb.writeVarInt(color);
                pb.writeVarInt(overlay);
                pb.writeByte(flags);
            }
            case BOSS_REMOVE -> { }
            case BOSS_UPDATE_PROGRESS -> pb.writeFloat(progress);
            case BOSS_UPDATE_NAME -> pb.writeAnonymousNbt(bossText(name));
            case BOSS_UPDATE_STYLE -> { pb.writeVarInt(color); pb.writeVarInt(overlay); }
            case BOSS_UPDATE_PROPERTIES -> pb.writeByte(flags);
            default -> throw new IllegalArgumentException("未知 boss_event operation: " + op);
        }
    }

    // ── 【#104】计分板队伍：set_player_team(0x6B) ─────────────────────────
    //
    // 包体（`agz.write` 字节码）：
    //   name(utf) + method(byte) + [parameters] + [players]
    //   method: 0 ADD / 1 REMOVE / 2 CHANGE / 3 JOIN / 4 LEAVE
    //   parameters 出现在 method ∈ {0, 2}；players 出现在 method ∈ {0, 3, 4}
    //   parameters（`agz$b.write` 字节码）：
    //     displayName(Component/NBT) + options(byte) + nametagVisibility(varint 序号)
    //     + collisionRule(varint 序号) + color(varint 序号) + prefix(Component) + suffix(Component)
    //   ★★ `options` 只有 2 位：bit0=friendlyFire、bit1=seeFriendlyInvisibles（`fum.n()` 只有两个 ior）
    public static final int TEAM_ADD = 0, TEAM_REMOVE = 1, TEAM_CHANGE = 2,
        TEAM_JOIN = 3, TEAM_LEAVE = 4;

    private static org.cloudburstmc.nbt.NbtMap teamText(String s) {
        return org.cloudburstmc.nbt.NbtMap.builder().putString("text", s == null ? "" : s).build();
    }

    /** 写 `set_player_team` 包体（纯函数，便于用例逐字段解码）。 */
    public static void writeTeamPacket(PacketBuffer pb, String name, int method,
                                       com.CharunCore.server.world.TeamManager.Team params,
                                       java.util.Collection<String> players) {
        pb.writeString(name);
        pb.writeByte(method);
        if (method == TEAM_ADD || method == TEAM_CHANGE) {
            pb.writeAnonymousNbt(teamText(params.displayName));
            pb.writeByte(params.options());
            pb.writeVarInt(params.nametagVisibilityOrdinal());
            pb.writeVarInt(params.collisionRuleOrdinal());
            pb.writeVarInt(params.colorOrdinal());
            pb.writeAnonymousNbt(teamText(params.prefix));
            pb.writeAnonymousNbt(teamText(params.suffix));
        }
        if (method == TEAM_ADD || method == TEAM_JOIN || method == TEAM_LEAVE) {
            java.util.Collection<String> list = players == null ? java.util.List.of() : players;
            pb.writeVarInt(list.size());
            for (String s : list) pb.writeString(s);
        }
    }

    /** 广播一条队伍包给所有在线玩家（ctx 为空的测试玩家会被跳过）。 */
    public static void broadcastTeamPacket(String name, int method,
                                           com.CharunCore.server.world.TeamManager.Team params,
                                           java.util.Collection<String> members) {
        for (NetworkHandler p : players.values()) {
            if (p.ctx != null && p.ctx.channel().isActive()) {
                p.sendPacket(p.ctx, 0x6B, pb -> writeTeamPacket(pb, name, method, params, members));
            }
        }
    }

    /** 登录时把已有队伍全部下发（原版 `ClientboundSetPlayerTeamPacket` ADD）。 */
    public void sendAllTeams() {
        if (ctx == null) return;
        for (com.CharunCore.server.world.TeamManager.Team t
                : com.CharunCore.server.world.TeamManager.all()) {
            sendPacket(ctx, 0x6B, pb -> writeTeamPacket(pb, t.name, TEAM_ADD, t, t.members));
        }
    }

    /** 登录/换维度/重生时下发完整边界（原版 `ClientboundInitializeBorderPacket`）。 */
    public void sendInitializeBorder() {
        if (ctx == null) return;
        sendPacket(ctx, 0x2A, NetworkHandler::writeInitializeBorder);
    }

    public void sendBorderCenter(double x, double z) {
        if (ctx == null) return;
        sendPacket(ctx, 0x56, pb -> { pb.writeDouble(x); pb.writeDouble(z); });
    }

    public void sendBorderLerpSize(double oldSize, double newSize, long lerpTimeMs) {
        if (ctx == null) return;
        sendPacket(ctx, 0x57, pb -> {
            pb.writeDouble(oldSize);
            pb.writeDouble(newSize);
            pb.writeVarLong(lerpTimeMs);   // 【#149】VarLong，不是定长 long
        });
    }

    public void sendBorderSize(double size) {
        if (ctx == null) return;
        sendPacket(ctx, 0x58, pb -> pb.writeDouble(size));
    }

    public void sendBorderWarningTime(int ticks) {
        if (ctx == null) return;
        sendPacket(ctx, 0x59, pb -> pb.writeVarInt(ticks));
    }

    public void sendBorderWarningBlocks(int blocks) {
        if (ctx == null) return;
        sendPacket(ctx, 0x5A, pb -> pb.writeVarInt(blocks));
    }

    /** 广播边界变更给所有在线玩家。 */
    public static void broadcastBorder(java.util.function.Consumer<NetworkHandler> op) {
        for (NetworkHandler p : players.values()) {
            if (p.ctx != null && p.ctx.channel().isActive()) op.accept(p);
        }
    }

    public void sendAbilitiesUpdate() {
        int flags = 0;
        // #28: 旁观者必须按原版 ServerPlayer.onUpdateAbilities() 语义下发：
        // mayfly(0x04) + flying(0x02) + invulnerable(0x01)。
        // 客户端 LocalPlayer.tick() 的"穿墙"(noPhysics) 由 isSpectator() 与 abilities.flying
        // 共同决定 —— 只把 gamemode 写对还不够，abilities 里 flying 没置位同样会被方块挡住。
        boolean spectator = gameMode == 3;
        if (godMode) flags |= 0x01;
        // ★★★【创造模式不能飞 · 2026-10-19】原版 `ServerPlayer.setGameMode` → `updateAbilities()`：
        //   创造(1)/旁观(3) **恒 mayfly=true**，与 `allowFlight` 无关；
        //   只有生存/冒险才看 `allowFlight`（服务器 op 授权）。
        //   旧实现写成 `if (allowFlight || spectator)` ⇒ **创造模式默认 mayfly=false
        //   ⇒ 客户端认为"你没资格飞"，双击空格无效**（实机"创造模式无法飞行"）。
        boolean canFly = gameMode == 1 || spectator || allowFlight;
        if (canFly) flags |= 0x04;                     // mayfly
        if (gameMode == 1) flags |= 0x08;              // instabuild（旁观者不给）
        if (spectator) flags |= 0x01;                  // 旁观者无可被伤害(invulnerable)
        if ((flying || spectator) && canFly) flags |= 0x02; // flying
        final int f = flags;
        sendPacket(ctx, 0x3e, pb -> {
            pb.writeByte((byte) f);
            pb.writeFloat(flySpeed);
            pb.writeFloat(walkSpeed);
        });
    }

    /**
     * #28: 登录时向全服广播自己（及他人）的 tab-list 信息 {@code player_info_update(0x44)}。
     *
     * <p>★ 修复点：{@code gamemode} 字段此前**硬编码为 1（创造）**。客户端 {@code PlayerInfo}
     * 里存的 gamemode 是 {@code LocalPlayer.isSpectator()} 的唯一来源，而旁观模式的
     * "穿墙"({@code noPhysics}) 正是由 {@code isSpectator()} 驱动的 —— 于是旁观者重进后
     * 被方块挡住。必须写**真实** {@code gameMode}。
     *
     * <p>抽成独立方法是为了让无头测试能直接反射调用**生产代码**（在测试里复刻写入格式
     * 会产生"假绿灯"：把 bug 改回去测试依然通过）。
     */
    void broadcastLoginPlayerInfo() {
        for (NetworkHandler other : players.values()) {
            other.sendPacket(other.ctx, 0x44, pb -> {
                pb.writeByte(0x01 | 0x04 | 0x08);
                pb.writeVarInt(1); pb.writeUUID(this.uuid); pb.writeString(this.username);
                writeProfileProperties(pb, this.profileProperties);
                pb.writeVarInt(this.gameMode);          // ★ 真实模式（原为写死的 1）
                pb.writeBoolean(true);
            });
            if (other != this) {
                final int otherMode = other.gameMode;
                this.sendPacket(this.ctx, 0x44, pb -> {
                    pb.writeByte(0x01 | 0x04 | 0x08);
                    pb.writeVarInt(1); pb.writeUUID(other.uuid); pb.writeString(other.username);
                    writeProfileProperties(pb, other.profileProperties);
                    pb.writeVarInt(otherMode);          // ★ 真实模式（原为写死的 1）
                    pb.writeBoolean(true);
                });
            }
        }
    }

    /** Send a feedback message to this player only. */
    public void sendDeathScreen(String deathMessage) {
        this.isDead = true;
        this.lastDeathX = this.x;
        this.lastDeathY = this.y;
        this.lastDeathZ = this.z;
        // 记分板判据: deathCount 记本人, playerKillCount/totalKillCount 记最近 PVP 伤害来源
        {
            com.CharunCore.server.world.ScoreBoard.onDeath(this, recentKiller());
        }
        var deathEvent = EVENTS.fire(new PlayerDeathEvent(
                this, deathMessage, "true".equals(WorldManager.getGameRule("keepInventory"))));
        deathMessage = deathEvent.getDeathMessage();
        deathKeepInventory = deathEvent.isKeepInventory();
        dropInventoryOnDeath();

        org.cloudburstmc.nbt.NbtMap comp = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("text", deathMessage)
                .build();
        final int myEid = this.eid;
        sendPacket(ctx, 0x42, pb -> { pb.writeVarInt(myEid); pb.writeAnonymousNbt(comp); });
        broadcastSystemMessage(deathMessage, "white");

        // 其他人可见的死亡特效: 实体状态 3(死亡倒地动画) + 死亡音效
        for (NetworkHandler h : players.values()) {
            if (h == this || h.ctx == null || !h.ctx.channel().isActive()) continue;
            if (h.currentDim != this.currentDim) continue;
            h.sendPacket(h.ctx, 0x22, pb -> {
                pb.writeInt(myEid);
                pb.writeByte(3);
            });
            h.sendSoundAt("minecraft:entity.player.death", this.x, this.y + 1.0, this.z, 1.0f, 1.0f);
        }
        // Bug60: 死亡动画后移除玩家实体模型(原版尸体不滞留到重生)
        despawnPlayerEntityForTrackers();
        com.CharunCore.server.world.entity.EntityManager.removeTrackingEverywhere(this.eid);
    }

    /** 死亡掉落: 全部物品散落地面, 经验掉落 min(level*7, 100)。 */
    private void dropInventoryOnDeath() {
        if (deathDropsDone) return;
        deathDropsDone = true;
        if (gameMode == 1 || gameMode == 3) return;
        // keepInventory=true: 玩家保留物品与经验(原版行为); 死亡事件可覆盖
        if (deathKeepInventory) return;

        java.util.Random rng = new java.util.Random();
        for (int i = 0; i < 46; i++) {
            int itemId = data.inventoryIds[i];
            int count = data.inventoryCounts[i];
            if (itemId <= 0 || count <= 0) continue;
            ItemMeta m = playerSlotMeta(i);
            data.inventoryIds[i] = 0;
            data.inventoryCounts[i] = 0;
            writePlayerSlotMeta(i, null);

            ItemEntity drop =
                new ItemEntity(
                    EntityManager.allocateId(),
                    this.x, this.y + 0.8, this.z, itemId, count);
            drop.dim = this.currentDim;
            drop.vx = (rng.nextDouble() - 0.5) * 0.3;
            drop.vy = 0.2;
            drop.vz = (rng.nextDouble() - 0.5) * 0.3;
            drop.pickupDelay = 40;
            drop.applyItemMeta(m);
            EntityManager.addEntity(drop);
        }
        sendInventoryUpdate();

        // 原版: 死亡掉落总经验的 7% (int), 无硬上限
        int xpDrop = (int) ((long) data.xpTotal * 7 / 100);
        data.xpLevel = 0;
        data.xpTotal = 0;
        data.xpProgress = 0.0f;
        sendExperienceUpdate();
        if (xpDrop > 0) {
            EntityManager.spawnExperienceOrbs(this.x, this.y + 0.5, this.z, xpDrop, this.currentDim);
        }
    }

    public void sendExplosionEffect(double cx, double cy, double cz, float power) {
        double dx = this.x - cx, dy = this.y - cy, dz = this.z - cz;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        final double kx, ky, kz;
        double radius = power * 2.0;
        if (dist > 0.0001 && dist < radius) {
            double f = (1.0 - dist / radius) * 0.7;
            kx = dx / dist * f; ky = dy / dist * f; kz = dz / dist * f;
        } else { kx = 0; ky = 0; kz = 0; }
        final boolean hasKnockback = (kx != 0 || ky != 0 || kz != 0);
        sendPacket(ctx, 0x24, pb -> {
            pb.writeDouble(cx); pb.writeDouble(cy); pb.writeDouble(cz);
            pb.writeFloat(power);
            pb.writeInt(0);
            pb.writeBoolean(hasKnockback);
            if (hasKnockback) { pb.writeDouble(kx); pb.writeDouble(ky); pb.writeDouble(kz); }
            pb.writeVarInt(22);
            pb.writeVarInt(0);
            pb.writeString("minecraft:entity.generic.explode");
            pb.writeBoolean(false);
            pb.writeVarInt(0);
        });
    }

    public void sendSoundAt(String soundName, double sx, double sy, double sz, float volume, float pitch) {
        sendPacket(ctx, 0x73, pb -> {
            pb.writeVarInt(0);
            pb.writeString(soundName);
            pb.writeBoolean(false);
            pb.writeVarInt(0);
            pb.writeInt((int) (sx * 8.0));
            pb.writeInt((int) (sy * 8.0));
            pb.writeInt((int) (sz * 8.0));
            pb.writeFloat(volume);
            pb.writeFloat(pitch);
            pb.writeLong(java.util.concurrent.ThreadLocalRandom.current().nextLong());
        });
    }

    /** 停止指定名称的声音 (0x75 stop_sound)。flags=2 表示仅按声音名停止(不含 source)。
     *  用于唱片机取出唱片时停掉正在播放的曲目 (Bug22)。 */
    public void sendStopSound(String soundName) {
        sendPacket(ctx, 0x75, pb -> {
            pb.writeByte((byte) 2);   // flags: 0x02 = has sound name
            pb.writeString(soundName);
        });
    }

    /** 标题 (0x70 标题文本 + 0x6E 副标题 + 0x71 停留时间)。 */
    public void sendTitle(String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        if (title != null && !title.isEmpty()) {
            org.cloudburstmc.nbt.NbtMap comp = org.cloudburstmc.nbt.NbtMap.builder()
                    .putString("text", title).build();
            sendPacket(ctx, 0x70, pb -> pb.writeAnonymousNbt(comp));
        }
        if (subtitle != null && !subtitle.isEmpty()) {
            org.cloudburstmc.nbt.NbtMap sub = org.cloudburstmc.nbt.NbtMap.builder()
                    .putString("text", subtitle).build();
            sendPacket(ctx, 0x6E, pb -> pb.writeAnonymousNbt(sub));
        }
        sendPacket(ctx, 0x71, pb -> {
            pb.writeVarInt(Math.max(0, fadeIn));
            pb.writeVarInt(Math.max(0, stay));
            pb.writeVarInt(Math.max(0, fadeOut));
        });
    }

    /** 动作栏 (0x55 set_action_bar_text)。 */
    public void sendActionBar(String message) {
        if (ctx == null || message == null) return;
        org.cloudburstmc.nbt.NbtMap comp = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("text", message).build();
        sendPacket(ctx, 0x55, pb -> pb.writeAnonymousNbt(comp));
    }

    /** 向同维度在线玩家广播动作栏提示 (#5)。 */
    public void broadcastActionBar(String message) {
        if (message == null) return;
        for (NetworkHandler p : players.values()) {
            if (p != null && p.currentDim == this.currentDim) p.sendActionBar(message);
        }
    }

    /** 酿造完成通知打开界面的玩家触发 brewed_potion 进度。 */
    public static void notifyBrewingComplete(ContainerStore.Pos pos) {
        if (pos == null) return;
        for (NetworkHandler p : players.values()) {
            if (p != null && p.openBrewing.containsValue(pos)) {
                AdvancementManager.onBrewedPotion(p);
            }
        }
    }

    private static final java.util.Map<String, Integer> PARTICLE_IDS = new java.util.HashMap<>();
    static {
        try (java.io.Reader r = new java.io.InputStreamReader(
                new java.io.FileInputStream("json/1.21.11/particles.json"),
                java.nio.charset.StandardCharsets.UTF_8)) {
            com.google.gson.JsonArray arr = com.google.gson.JsonParser.parseReader(r).getAsJsonArray();
            for (com.google.gson.JsonElement e : arr) {
                com.google.gson.JsonObject o = e.getAsJsonObject();
                PARTICLE_IDS.put(o.get("name").getAsString(), o.get("id").getAsInt());
            }
        } catch (Exception ignored) {}
    }

    /** 供 /particle 的 tab 补全与参数校验使用(键为不带命名空间的粒子名)。 */
    public static java.util.Set<String> particleNames() { return PARTICLE_IDS.keySet(); }

    /** 粒子 (0x2E level_particles)。无附加数据的粒子类型适用。 */
    public void sendParticle(String particle, double x, double y, double z, int count,                             double offsetX, double offsetY, double offsetZ, double speed) {
        Integer id = PARTICLE_IDS.get(particle);
        if (id == null) return;
        sendPacket(ctx, 0x2E, pb -> {
            pb.writeBoolean(false);   // long distance
            pb.writeDouble(x); pb.writeDouble(y); pb.writeDouble(z);
            pb.writeFloat((float) offsetX);
            pb.writeFloat((float) offsetY);
            pb.writeFloat((float) offsetZ);
            pb.writeFloat((float) speed);
            pb.writeInt(Math.max(0, count));
            pb.writeVarInt(id);
        });
    }

    /** 插件用: 服务端侧直接切换该玩家游戏模式并同步。 */
    public void setGameModeInternal(int mode) {
        if (mode < 0 || mode > 3 || mode == this.gameMode) return;
        int oldMode = this.gameMode;
        this.gameMode = mode;
        allowFlight = (mode == 1 || mode == 3);
        sendPacket(ctx, 0x26, pb -> { pb.writeByte(3); pb.writeFloat(mode); });
        for (NetworkHandler h : players.values()) {
            if (h.ctx == null) continue;
            h.sendPacket(h.ctx, 0x44, pb -> {
                pb.writeByte(0x04);
                pb.writeVarInt(1);
                pb.writeUUID(this.uuid);
                pb.writeVarInt(mode);
            });
        }
        syncEntityVisibilityToOthers(oldMode);
        sendAbilitiesUpdate();
    }

    public void sendFeedback(String text, String color) {
        org.cloudburstmc.nbt.NbtMap comp = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("text", text)
                .putString("color", color)
                .build();
        sendPacket(ctx, 0x77, pb -> { pb.writeAnonymousNbt(comp); pb.writeBoolean(false); });
    }

    /**
     * 原版容器/界面标题组件：{@code {"translate": key}}。
     *
     * <p>★★★【#10 修复】客户端**按自己的语言文件渲染 translate 组件**；若服务端直接发
     * {@code {"text": "Chest"}} 这类硬编码英文，中文客户端也只能显示英文 ——
     * 这正是"服务器内 UI 全是英文"。键名取自原版 {@code en_us.json} 的 {@code container.*}。
     */
    public static org.cloudburstmc.nbt.NbtMap containerTitle(String translateKey) {
        return org.cloudburstmc.nbt.NbtMap.builder()
                .putString("translate", translateKey)
                .build();
    }

    public void sendInventoryUpdate() {
        sendPacket(ctx, 0x12, pb -> {
            pb.writeVarInt(0);
            pb.writeVarInt(0);
            pb.writeVarInt(46);
            for (int i = 0; i < 46; i++) {
                writePlayerSlot(pb, i);
            }
            writeCarriedSlot(pb);
        });
        // BUG2: 背包变化后, 检查是否有新配方达到解锁条件(拿到对应物品)
        checkRecipeUnlocks();
    }

    private void sendCarriedItem() {
        sendPacket(ctx, 0x5e, pb -> {
            writeCarriedSlot(pb);
        });
    }

    // ── 带组件(附魔/药水)的物品栈写出 ──
    /** 药水类型标记 -> minecraft:potion 注册表 holder id (1.21.11 Potions 注册顺序)。 */
    private static final java.util.Map<String, Integer> POTION_TYPE_IDS = new java.util.HashMap<>();
    private static final java.util.Map<Integer, String> POTION_ID_TO_NAME = new java.util.HashMap<>();
    static {
        String[] potionNames = {"water","mundane","thick","awkward",
            "night_vision","long_night_vision","invisibility","long_invisibility",
            "leaping","long_leaping","strong_leaping","fire_resistance","long_fire_resistance",
            "swiftness","long_swiftness","strong_swiftness",
            "slowness","long_slowness","strong_slowness",
            "turtle_master","long_turtle_master","strong_turtle_master",
            "water_breathing","long_water_breathing","healing","strong_healing",
            "harming","strong_harming","poison","long_poison","strong_poison",
            "regeneration","long_regeneration","strong_regeneration",
            "strength","long_strength","strong_strength","weakness","long_weakness",
            "luck","slow_falling","long_slow_falling","wind_charged","weaving","oozing","infested"};
        for (int i = 0; i < potionNames.length; i++) {
            POTION_TYPE_IDS.put(potionNames[i], i);
            POTION_ID_TO_NAME.put(i, potionNames[i]);
        }
    }

    // MARK_POTION_VARIANT
    /**
     * 【#72】按**当前效果串**反查"延长（`long_`）/增强（`strong_`）"变体的效果串。
     *
     * <p>★★★ 旧实现用 `时长 × 2` / `等级 + 1` 近似，而原版是**逐药水显式时长**：
     * 夜视 3600 → 9600（×2.67，不是 7200）、神龟 400 → 1200（×3）。
     * 项目本就有 {@link #POTION_NAME_TO_EFFECTS} 这张权威表，直接反查即可。
     *
     * @param currentEffects 当前效果串（如 `night_vision|0|3600`）
     * @param prefix         `"long_"` 或 `"strong_"`
     * @return 变体效果串；该药水没有对应变体时返回 {@code null}
     */
    public static String potionVariantEffects(String currentEffects, String prefix) {
        if (currentEffects == null || prefix == null) return null;
        for (java.util.Map.Entry<String, String> e : POTION_NAME_TO_EFFECTS.entrySet()) {
            if (!e.getValue().equals(currentEffects)) continue;
            String v = POTION_NAME_TO_EFFECTS.get(prefix + e.getKey());
            if (v != null) return v;
        }
        return null;
    }

    /** 根据原版药水名（可带 minecraft: 前缀）返回效果串；基础无效果药水或未知名返回 null。 */
    public static String potionEffectsOfName(String potionName) {
        if (potionName == null || potionName.isEmpty()) return null;
        String k = potionName.startsWith("minecraft:") ? potionName.substring(10) : potionName;
        return POTION_NAME_TO_EFFECTS.get(k);
    }

    /** 根据内部效果串或基础药水名反查原版 minecraft:potion 注册名；非标准组合返回 null。 */
    public static String potionNameForEffects(String effects) {
        if (effects == null || effects.isEmpty()) return null;
        String k = effects.startsWith("minecraft:") ? effects.substring(10) : effects;
        if (POTION_TYPE_IDS.containsKey(k)) return k;
        for (java.util.Map.Entry<String, String> e : POTION_NAME_TO_EFFECTS.entrySet()) {
            if (e.getValue().equals(k)) return e.getKey();
        }
        return null;
    }

    /**
     * 规范化酿造/槽位持有的药水值：标准药水名（如 "strong_healing"）转为 "effect|amp|dur"，
     * 基础无效果药水（"water"/"awkward"/"mundane"/"thick"）与已有 "|" 的效果串保持原样。
     */
    public static String canonicalPotionValue(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String k = raw.startsWith("minecraft:") ? raw.substring(10) : raw;
        if (k.contains("|")) return k;
        String mapped = POTION_NAME_TO_EFFECTS.get(k);
        if (mapped != null) return mapped;
        if ("water".equals(k) || "awkward".equals(k) || "mundane".equals(k) || "thick".equals(k)) return k;
        return k;
    }

    /**
     * 药水名 → 效果串（`effect|amplifier|duration`，amp 为 0 基，与原版 Potions 定义一致）。
     *
     * <p>★★【药水无效果修复 · 2026-10-19】`inventoryPotion` 之前直接存**药水名**
     * （`POTION_ID_TO_NAME`，如 "swiftness"），而所有消费方
     * （饮用结算 `parsePotion`、`PotionEntity.smash`）都按 `"effect|amp|dur"` 解析 ——
     * `split("|")` 只有 1 段 → 全部被 `kv.length < 3` 跳过
     * ⇒ **喝药水/喷溅/滞留全都没有任何效果**（正是实机 1~3 条）。
     * 这里按原版 `Potions.java` 的定义做一张权威映射表。
     */
    private static final java.util.Map<String, String> POTION_NAME_TO_EFFECTS = new java.util.HashMap<>();
    static {
        POTION_NAME_TO_EFFECTS.put("night_vision", "night_vision|0|3600");
        POTION_NAME_TO_EFFECTS.put("long_night_vision", "night_vision|0|9600");
        POTION_NAME_TO_EFFECTS.put("invisibility", "invisibility|0|3600");
        POTION_NAME_TO_EFFECTS.put("long_invisibility", "invisibility|0|9600");
        POTION_NAME_TO_EFFECTS.put("leaping", "jump_boost|0|3600");
        POTION_NAME_TO_EFFECTS.put("long_leaping", "jump_boost|0|9600");
        POTION_NAME_TO_EFFECTS.put("strong_leaping", "jump_boost|1|1800");
        POTION_NAME_TO_EFFECTS.put("fire_resistance", "fire_resistance|0|3600");
        POTION_NAME_TO_EFFECTS.put("long_fire_resistance", "fire_resistance|0|9600");
        POTION_NAME_TO_EFFECTS.put("swiftness", "speed|0|3600");
        POTION_NAME_TO_EFFECTS.put("long_swiftness", "speed|0|9600");
        POTION_NAME_TO_EFFECTS.put("strong_swiftness", "speed|1|1800");
        POTION_NAME_TO_EFFECTS.put("slowness", "slowness|0|1800");
        POTION_NAME_TO_EFFECTS.put("long_slowness", "slowness|0|4800");
        POTION_NAME_TO_EFFECTS.put("strong_slowness", "slowness|3|400");
        POTION_NAME_TO_EFFECTS.put("turtle_master", "resistance|0|400,slowness|3|400");
        POTION_NAME_TO_EFFECTS.put("long_turtle_master", "resistance|0|1200,slowness|3|1200");
        POTION_NAME_TO_EFFECTS.put("strong_turtle_master", "resistance|1|400,slowness|3|400");
        POTION_NAME_TO_EFFECTS.put("water_breathing", "water_breathing|0|3600");
        POTION_NAME_TO_EFFECTS.put("long_water_breathing", "water_breathing|0|9600");
        POTION_NAME_TO_EFFECTS.put("healing", "instant_health|0|1");
        POTION_NAME_TO_EFFECTS.put("strong_healing", "instant_health|1|1");
        POTION_NAME_TO_EFFECTS.put("harming", "instant_damage|0|1");
        POTION_NAME_TO_EFFECTS.put("strong_harming", "instant_damage|1|1");
        POTION_NAME_TO_EFFECTS.put("poison", "poison|0|900");
        POTION_NAME_TO_EFFECTS.put("long_poison", "poison|0|1800");
        POTION_NAME_TO_EFFECTS.put("strong_poison", "poison|1|432");
        POTION_NAME_TO_EFFECTS.put("regeneration", "regeneration|0|900");
        POTION_NAME_TO_EFFECTS.put("long_regeneration", "regeneration|0|1800");
        POTION_NAME_TO_EFFECTS.put("strong_regeneration", "regeneration|1|450");
        POTION_NAME_TO_EFFECTS.put("strength", "strength|0|3600");
        POTION_NAME_TO_EFFECTS.put("long_strength", "strength|0|9600");
        POTION_NAME_TO_EFFECTS.put("strong_strength", "strength|1|1800");
        POTION_NAME_TO_EFFECTS.put("weakness", "weakness|0|1800");
        POTION_NAME_TO_EFFECTS.put("long_weakness", "weakness|0|4800");
        POTION_NAME_TO_EFFECTS.put("luck", "luck|0|6000");
        POTION_NAME_TO_EFFECTS.put("slow_falling", "slow_falling|0|1800");
        POTION_NAME_TO_EFFECTS.put("long_slow_falling", "slow_falling|0|4800");
        POTION_NAME_TO_EFFECTS.put("wind_charged", "wind_charged|0|3600");
        POTION_NAME_TO_EFFECTS.put("weaving", "weaving|0|3600");
        POTION_NAME_TO_EFFECTS.put("oozing", "oozing|0|3600");
        POTION_NAME_TO_EFFECTS.put("infested", "infested|0|3600");
        // water / mundane / thick / awkward 无效果 → 查不到即空串
    }

    /** 药水效果名 -> 客户端 mob_effect 注册表 id (与 effectProtocolId 一致)。 */
    private static final java.util.Map<String, Integer> EFFECT_PROTOCOL_IDS = new java.util.HashMap<>();
    static {
        // Bug52: mob_effect registry ids are 0-based (speed=0, effects.json); was 1-based -> all effects off by one
        int[] ids = {0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32};
        String[] names = {"speed","slowness","haste","mining_fatigue","strength","instant_health","instant_damage",
            "jump_boost","nausea","regeneration","resistance","fire_resistance","water_breathing","invisibility",
            "blindness","night_vision","hunger","weakness","poison","wither","health_boost","absorption",
            "saturation","glow","levitation","luck","bad_luck","slow_falling","conduit_power","dolphins_grace",
            "bad_omen","hero_of_the_village","darkness"};
        for (int i = 0; i < ids.length; i++) EFFECT_PROTOCOL_IDS.put(names[i], ids[i]);
    }

    private static int[] parsePotion(String p) {
        if (p == null) return new int[]{0, 0, 0};
        String[] a = p.split("\\|");
        if (a.length < 3) return new int[]{0, 0, 0};
        int eid = effectProtocolId(a[0]);
        if (eid < 0) return new int[]{0, 0, 0};
        try { return new int[]{eid, Integer.parseInt(a[1]), Integer.parseInt(a[2])}; }
        catch (NumberFormatException e) { return new int[]{0, 0, 0}; }
    }

    /** 解析逗号分隔的全部自定义药水效果: 每项为 [effectId(0-based,含 speed=0), amp, dur]。 */
    private static java.util.List<int[]> parseAllCustomEffects(String p) {
        if (p == null || p.isEmpty()) return java.util.Collections.emptyList();
        java.util.List<int[]> list = new java.util.ArrayList<>();
        for (String part : p.split(",")) {
            String[] a = part.trim().split("\\|");
            if (a.length < 3) continue;
            int eid = effectProtocolId(a[0]);
            if (eid < 0) continue;
            try {
                list.add(new int[]{eid, Integer.parseInt(a[1]), Integer.parseInt(a[2])});
            } catch (NumberFormatException ignored) {}
        }
        return list;
    }

    /** 解析药水字符串: 返回 [特效id(-1=无), 等级, 持续刻, 药水类型id(-1=无)]。
     *  标准药水统一解析为 potionRegistryId，自定义效果串保留 effectId(含 speed=0)。 */
    private static int[] parsePotionEx(String p) {
        if (p == null || p.isEmpty()) return new int[]{-1, 0, 0, -1};
        String stdName = potionNameForEffects(p.trim());
        if (stdName != null) {
            Integer typeId = POTION_TYPE_IDS.get(stdName);
            if (typeId != null) return new int[]{-1, 0, 0, typeId};
        }
        java.util.List<int[]> custom = parseAllCustomEffects(p);
        if (!custom.isEmpty()) {
            int[] first = custom.get(0);
            return new int[]{first[0], first[1], first[2], -1};
        }
        return new int[]{-1, 0, 0, -1};
    }

    private void writePlayerSlot(PacketBuffer pb, int slot) {
        // B1: 统一走完整组件路径(lore/unbreakable/glint 随槽位下发)
        writeStackWithMeta(pb, data.inventoryIds[slot], data.inventoryCounts[slot], playerSlotMeta(slot));
    }

    private void writeCarriedSlot(PacketBuffer pb) {
        // B1: 光标物品同样走完整组件路径
        writeStackWithMeta(pb, carriedItemId, carriedItemCount, carriedSnapshot());
    }

    /** 带组件写出箱子/末影箱槽位 (Bug4/33: 附魔/药水/自定义名/耐久随物品同步到客户端)。 */
    private void writeChestSlot(PacketBuffer pb, ContainerStore.ChestData cd, int s) {
        int id = cd.slots[2 * s], count = cd.slots[2 * s + 1];
        if (id <= 0 || count <= 0) { pb.writeSlot(0, 0); return; }
        writeStackWithMeta(pb, id, count, contMeta(cd.meta, s));
    }

    /** Bug4/33 + B1: 按物品组件写一个完整槽位(count+id+全部组件):
     *  damage(3)/unbreakable(4)/custom_name(6)/lore(11)/enchantments(13)/glint(21)/potion(49)/trim(54)。 */
    /** 带组件写物品栈(DataComponentPatch, 1.21.11 wire 格式)。
     *  背包/容器/光标同步与**实体元数据 DATA_ITEM** 共用; static 化以便
     *  EntityManager(世界层)给掉落物写组件(附魔光效/书名/书页客户端可见)。 */
    public static void writeStackWithMeta(PacketBuffer pb, int id, int count, ItemMeta m) {
        ItemMeta mm = m == null ? ItemMeta.EMPTY : m;
        if (count <= 0 || id <= 0) { pb.writeVarInt(0); return; }
        String itemName = BlockManager.itemIdToName(id);
        boolean book = "enchanted_book".equals(itemName);
        boolean isPotionItem = "potion".equals(itemName) || "splash_potion".equals(itemName)
                || "lingering_potion".equals(itemName);
        int[] pot = parsePotionEx(mm.potion());
        java.util.List<int[]> customEffs = (pot[3] < 0)
                ? parseAllCustomEffects(mm.potion()) : java.util.Collections.emptyList();
        if (isPotionItem && pot[3] < 0 && customEffs.isEmpty()
                && (mm.potion() == null || mm.potion().isEmpty())) {
            pot[3] = 0; // water holder，避免空组件显示“不可合成的药水”
        }
        boolean hasEnch = !mm.enchants().isEmpty();
        boolean hasPotion = pot[3] >= 0 || !customEffs.isEmpty();
        boolean hasName = mm.customName() != null && !mm.customName().isEmpty();
        boolean hasLore = mm.lore() != null && !mm.lore().isEmpty();
        boolean hasDamage = mm.damage() > 0;
        boolean hasTrim = mm.trimMaterial() >= 0 && mm.trimPattern() >= 0;
        boolean hasUnbreak = mm.unbreakable();
        boolean hasGlint = mm.glint() != 0;
        // 书页：有标题 ⇒ written_book_content(53)；否则 writable_book_pages(52)
        boolean hasBook = (mm.pages() != null && !mm.pages().isEmpty()) || mm.bookTitle() != null;
        int nSet = (hasDamage ? 1 : 0) + (hasUnbreak ? 1 : 0) + (hasName ? 1 : 0) + (hasLore ? 1 : 0)
                + (hasEnch ? 1 : 0) + (hasPotion ? 1 : 0) + (hasTrim ? 1 : 0) + (hasGlint ? 1 : 0)
                + (hasBook ? 1 : 0);
        pb.writeVarInt(count);
        pb.writeVarInt(id);
        pb.writeVarInt(nSet);
        pb.writeVarInt(0); // removed count
        if (hasDamage) {
            pb.writeVarInt(3);
            pb.writeVarInt(mm.damage());
        }
        if (hasUnbreak) {
            pb.writeVarInt(4);
        }
        if (hasName) {
            pb.writeVarInt(6);
            pb.writeAnonymousNbt(org.cloudburstmc.nbt.NbtMap.builder()
                    .putString("text", mm.customName()).build());
        }
        if (hasLore) {
            java.util.List<String> lines = java.util.Arrays.asList(mm.lore().split("\n", -1));
            pb.writeVarInt(11);
            pb.writeVarInt(lines.size());
            for (String line : lines) {
                pb.writeAnonymousNbt(org.cloudburstmc.nbt.NbtMap.builder()
                        .putString("text", line).build());
            }
        }
        if (hasEnch) {
            pb.writeVarInt(book ? 41 : 13);
            pb.writeVarInt(mm.enchants().size());
            for (java.util.Map.Entry<Integer, Integer> e : mm.enchants().entrySet()) {
                pb.writeVarInt(Math.max(0, e.getKey()));
                pb.writeVarInt(e.getValue());
            }
        }
        if (hasPotion) {
            // PotionContents: Optional<Holder<Potion>> + Optional<customColor> + List<MobEffectInstance> + Optional<customName>
            pb.writeVarInt(49);
            if (pot[3] >= 0) {
                pb.writeBoolean(true);
                pb.writeVarInt(pot[3]);
            } else {
                pb.writeBoolean(false);
            }
            pb.writeBoolean(false); // customColor absent
            if (!customEffs.isEmpty()) {
                pb.writeVarInt(customEffs.size());
                for (int[] ce : customEffs) {
                    // MobEffectInstance: effectId + amplifier + duration + ambient + showParticles + showIcon + hiddenEffect
                    pb.writeVarInt(ce[0]);
                    pb.writeVarInt(ce[1]);
                    pb.writeVarInt(ce[2]);
                    pb.writeBoolean(false);
                    pb.writeBoolean(true);
                    pb.writeBoolean(true);
                    pb.writeBoolean(false);
                }
            } else {
                pb.writeVarInt(0);
            }
            pb.writeBoolean(false); // customName absent
        }
        if (hasTrim) {
            // minecraft:trim (id 54): holder 对 REFERENCE 写 VarInt(registryId+1)
            pb.writeVarInt(54);
            pb.writeVarInt(mm.trimMaterial() + 1);
            pb.writeVarInt(mm.trimPattern() + 1);
        }
        if (hasGlint) {
            pb.writeVarInt(20);
            pb.writeBoolean(mm.glint() > 0);
        }
        if (hasBook) {
            if (mm.bookTitle() != null) {
                // 53 = written_book_content（已签名成书）
                pb.writeVarInt(53);
                pb.writeWrittenBookContent(mm.bookTitle(), mm.bookAuthor(), 0,
                    mm.pages(), true);
            } else {
                // 52 = writable_book_pages（书与笔）
                pb.writeVarInt(52);
                pb.writeWritableBookPages(mm.pages());
            }
        }
    }

    /**
     * 解析客户端 set_creative_slot(0x37) 的物品组件 (DELIMITED patch: 组件带 dataLen)。
     * 将附魔(stored_enchantments/enchantments)/改名/耐久/药水类型/纹饰写入对应槽位,
     * 修复"创造模式拿附魔书 -> 铁砧无法附魔/附魔书只显示灰字"。
     */
    private void parseCreativeSlot(int slot, int count, PacketBuffer in) {
        if (slot < 0 || slot >= 46) return;
        if (count <= 0) {
            data.inventoryIds[slot] = 0;
            data.inventoryCounts[slot] = 0;
            data.inventoryEnchants[slot] = new java.util.HashMap<>();
            data.inventoryPotion[slot] = null;
            data.inventoryCustomName[slot] = null;
            data.inventoryDamage[slot] = 0;
            data.inventoryTrimMaterial[slot] = -1;
            data.inventoryTrimPattern[slot] = -1;
            return;
        }
        int itemId = in.readVarInt();
        int addedComponents = in.readVarInt();
        int removedComponents = in.readVarInt();
        int damage = 0;
        String customName = null;
        java.util.Map<Integer, Integer> enchants = new java.util.HashMap<>();
        int trimMaterial = -1, trimPattern = -1;
        int potionTypeId = -1;
        java.util.List<int[]> effects = new java.util.ArrayList<>();
        for (int c = 0; c < addedComponents; c++) {
            int type = in.readVarInt();
            int dataLen = in.readVarInt();
            int start = in.getBuffer().readerIndex();
            Pair parsed = parseClientComponent(type, dataLen, in);
            if (parsed != null) {
                if (parsed.hasDamage) damage = parsed.damage;
                if (parsed.hasCustomName) customName = parsed.customName;
                if (parsed.enchants != null) enchants = parsed.enchants;
                if (parsed.hasTrim) { trimMaterial = parsed.trimMaterial; trimPattern = parsed.trimPattern; }
                if (parsed.hasPotion) {
                    if (parsed.potionTypeId >= 0) potionTypeId = parsed.potionTypeId;
                    if (!parsed.effects.isEmpty()) effects.addAll(parsed.effects);
                }
            }
            in.getBuffer().readerIndex(start + dataLen);
        }
        for (int c = 0; c < removedComponents; c++) in.readVarInt();
        data.inventoryIds[slot] = itemId;
        data.inventoryCounts[slot] = count;
        data.inventoryEnchants[slot] = enchants;
        data.inventoryDamage[slot] = damage;
        data.inventoryCustomName[slot] = customName;
        data.inventoryTrimMaterial[slot] = trimMaterial;
        data.inventoryTrimPattern[slot] = trimPattern;
        if (!effects.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (int[] eff : effects) {
                String en = effectNameById(eff[0]);
                if (en == null) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(en).append('|').append(Math.max(0, eff[1])).append('|').append(Math.max(1, eff[2]));
            }
            if (sb.length() > 0) {
                data.inventoryPotion[slot] = sb.toString();
            } else if (potionTypeId >= 0) {
                String pname = POTION_ID_TO_NAME.getOrDefault(potionTypeId, "water");
                data.inventoryPotion[slot] = canonicalPotionValue(pname);
            } else {
                data.inventoryPotion[slot] = null;
            }
        } else if (potionTypeId >= 0) {
            String pname = POTION_ID_TO_NAME.getOrDefault(potionTypeId, "water");
            data.inventoryPotion[slot] = canonicalPotionValue(pname);
        } else {
            data.inventoryPotion[slot] = null;
        }
    }

    private static final class Pair {
        boolean hasDamage = false, hasCustomName = false, hasTrim = false, hasPotion = false;
        int damage = 0;
        String customName = null;
        java.util.Map<Integer, Integer> enchants = null;
        int trimMaterial = -1, trimPattern = -1;
        int potionTypeId = -1;
        java.util.List<int[]> effects = new java.util.ArrayList<>();
    }

    /** 客户端组件值解析(在 dataLen 限定的 payload 内)。仅提取本项目支持的组件, 其余忽略。 */
    private Pair parseClientComponent(int type, int dataLen, PacketBuffer in) {
        Pair p = new Pair();
        switch (type) {
            case 3: { // minecraft:damage
                p.hasDamage = true;
                p.damage = in.readVarInt();
                return p;
            }
            case 6: { // minecraft:custom_name (Text Component as anonymous NBT)
                p.hasCustomName = true;
                p.customName = readClientNbtText(in);
                return p;
            }
            case 13: case 41: { // enchantments / stored_enchantments
                int size = in.readVarInt();
                java.util.Map<Integer, Integer> m = new java.util.HashMap<>();
                for (int i = 0; i < size; i++) {
                    int eid = in.readVarInt();
                    int lvl = in.readVarInt();
                    if (lvl > 0) m.put(eid, lvl);
                }
                p.enchants = m;
                return p;
            }
            case 49: { // minecraft:potion_contents
                p.hasPotion = true;
                boolean hasPotion = in.getBuffer().readBoolean();
                if (hasPotion) {
                    p.potionTypeId = in.readVarInt();
                }
                boolean hasColor = in.getBuffer().readBoolean();
                if (hasColor) in.readInt();
                int effCount = in.readVarInt();
                for (int i = 0; i < effCount; i++) {
                    int eid = in.readVarInt();
                    int amp = in.readVarInt();
                    int dur = in.readVarInt();
                    in.getBuffer().readBoolean(); in.getBuffer().readBoolean(); in.getBuffer().readBoolean();
                    boolean hasHidden = in.getBuffer().readBoolean();
                    p.effects.add(new int[]{eid, amp, dur});
                    if (hasHidden) break; // dataLen seek skips remaining nested payload safely
                }
                boolean hasName = in.getBuffer().readBoolean();
                if (hasName) in.readString();
                return p;
            }
            case 54: { // minecraft:trim — 原版 ByteBufCodecs.holder(REFERENCE) 编码为 VarInt(registryId+1)
                int m = in.readVarInt();
                int pt = in.readVarInt();
                p.hasTrim = true;
                p.trimMaterial = m > 0 ? m - 1 : -1;
                p.trimPattern = pt > 0 ? pt - 1 : -1;
                return p;
            }
            default:
                return null;
        }
    }

    /** 读取客户端 Text Component 匿名 NBT({text:"..."} 或字符串), 返回纯文本。 */
    private String readClientNbtText(PacketBuffer in) {
        try {
            int typeByte = in.getBuffer().readByte() & 0xFF;
            if (typeByte == 0) return null;
            if (typeByte == 8) { // TAG_STRING (纯文本组件)
                int len = in.getBuffer().readShort();
                byte[] bytes = new byte[len];
                in.getBuffer().readBytes(bytes);
                return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            }
            if (typeByte == 10) { // TAG_COMPOUND
                int start = in.getBuffer().readerIndex();
                org.cloudburstmc.nbt.NbtMap tag = readAnonymousNbtFrom(in);
                if (tag != null) {
                    if (tag.containsKey("text")) {
                        Object t = tag.get("text");
                        if (t instanceof String s) return s;
                    }
                    if (tag.containsKey("extra")) return null;
                    // 纯文本组件也可能是 {text:...} 或 { "": ...}
                }
                // 若读取失败, 跳过剩余 dataLen 逻辑交给调用方 (readerIndex 未推进)
                return null;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private org.cloudburstmc.nbt.NbtMap readAnonymousNbtFrom(PacketBuffer in) {
        try {
            int len = 8 * 1024 * 1024;
            byte[] buf = new byte[len];
            int read = in.getBuffer().readableBytes();
            if (read <= 0) return null;
            byte[] raw = new byte[Math.min(read, len)];
            in.getBuffer().readBytes(raw);
            java.io.ByteArrayInputStream bais = new java.io.ByteArrayInputStream(raw);
            try (org.cloudburstmc.nbt.NBTInputStream nbtIn = new org.cloudburstmc.nbt.NBTInputStream(
                    new java.io.DataInputStream(bais))) {
                Object tag = nbtIn.readTag();
                if (tag instanceof org.cloudburstmc.nbt.NbtMap m) return m;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 药水效果注册表 id -> 效果名(用于 client 带入的 custom_effects 反显工具提示)。 */
    private static String effectNameById(int id) {
        if (id < 0) return null;
        for (java.util.Map.Entry<String, Integer> e : EFFECT_PROTOCOL_IDS.entrySet()) {
            if (e.getValue() == id) return e.getKey();
        }
        return null;
    }

    public void sendSlotUpdate(int windowId, int slot) {
        int itemId;
        int itemCount;
        if (windowId == 0) {
            if (slot < 0 || slot >= 46) return;
            itemId = data.inventoryIds[slot];
            itemCount = data.inventoryCounts[slot];
        } else if (openCraftingGrids.containsKey(windowId)) {
            if (slot == 0) {
                String[] grid = openCraftingGrids.get(windowId);
                RecipeRegistry.Recipe result =
                    CraftingSystem.matchRecipe(grid);
                if (result != null) {
                    int ri = result.resultItemId;
                    sendSlotUpdateRaw(windowId, slot, ri, result.resultCount);
                } else {
                    sendSlotUpdateRaw(windowId, slot, 0, 0);
                }
                return;
            } else if (slot >= 1 && slot <= 9) {
                String[] grid = openCraftingGrids.get(windowId);
                String itemName = grid[slot - 1];
                int iid = itemName != null ? BlockManager.getItemIdByName(itemName) : 0;
                int gc = craftingCounts(windowId)[slot - 1];
                if (itemName != null && gc <= 0) gc = 1;
                sendSlotUpdateRaw(windowId, slot, iid, itemName != null ? gc : 0);
                return;
            } else {
                int playerSlot = craftingToPlayerSlot(slot);
                if (playerSlot < 0 || playerSlot >= 46) return;
                itemId = data.inventoryIds[playerSlot];
                itemCount = data.inventoryCounts[playerSlot];
            }
        } else if (openChests.containsKey(windowId) || openEnderChests.containsKey(windowId)) {
            // Bug51: 双箱窗口按 0-26 本箱 / 27-53 邻箱路由
            ContainerStore.ChestData cdata = chestDataForSlot(windowId, slot);
            if (cdata != null) {
                int ls = isPartnerChestSlot(windowId, slot) ? slot - 27 : slot;
                itemId = cdata.slots[ls * 2];
                itemCount = cdata.slots[ls * 2 + 1];
                // 共享箱子槽位实时同步给其他观察者
                ContainerStore.Pos cpos = isPartnerChestSlot(windowId, slot)
                    ? openChestPartners.get(windowId) : openChests.get(windowId);
                if (cpos != null) broadcastChestSlot(cpos, ls, itemId, itemCount);
            } else {
                int playerSlot = chestToPlayerSlot(windowId, slot);
                if (playerSlot < 0 || playerSlot >= 46) return;
                itemId = data.inventoryIds[playerSlot];
                itemCount = data.inventoryCounts[playerSlot];
            }
        } else if (openFurnaces.containsKey(windowId)) {
            int[] furnaceContents = getFurnaceContents(windowId);
            if (slot >= 0 && slot < 3) {
                itemId = furnaceContents[slot * 2];
                itemCount = furnaceContents[slot * 2 + 1];
            } else {
                int playerSlot = furnaceToPlayerSlot(slot);
                if (playerSlot < 0 || playerSlot >= 46) return;
                itemId = data.inventoryIds[playerSlot];
                itemCount = data.inventoryCounts[playerSlot];
            }
        } else if (openHoppers.containsKey(windowId)) {
            int[] hopperContents = getHopperContents(windowId);
            if (slot >= 0 && slot < 5) {
                itemId = hopperContents[slot * 2];
                itemCount = hopperContents[slot * 2 + 1];
            } else {
                int playerSlot = hopperToPlayerSlot(slot);
                if (playerSlot < 0 || playerSlot >= 46) return;
                itemId = data.inventoryIds[playerSlot];
                itemCount = data.inventoryCounts[playerSlot];
            }
        } else if (openDispensers.containsKey(windowId)) {
            int[] dc = getDispenserContents(windowId);
            if (slot >= 0 && slot < 9) {
                itemId = dc[slot * 2];
                itemCount = dc[slot * 2 + 1];
            } else {
                int playerSlot = dispenserToPlayerSlot(slot);
                if (playerSlot < 0 || playerSlot >= 46) return;
                itemId = data.inventoryIds[playerSlot];
                itemCount = data.inventoryCounts[playerSlot];
            }
        } else if (openPluginMenus.containsKey(windowId)) {
            var pluginInv = openPluginMenus.get(windowId);
            if (slot >= 0 && slot < pluginInv.getSize()) {
                itemId = pluginInv.slotId(slot);
                itemCount = pluginInv.slotCount(slot);
            } else {
                int playerSlot = pluginMenuPlayerSlot(pluginInv, slot);
                if (playerSlot < 0 || playerSlot >= 46) return;
                itemId = data.inventoryIds[playerSlot];
                itemCount = data.inventoryCounts[playerSlot];
            }
        } else if (openEnchanting.containsKey(windowId) || openAnvil.containsKey(windowId)
                || openSmithing.containsKey(windowId) || openBeacons.containsKey(windowId)
                || openBrewing.containsKey(windowId) || openMerchants.containsKey(windowId)
                || openStonecutters.containsKey(windowId) || openGrindstones.containsKey(windowId)
                || openHorses.containsKey(windowId)) {
            // #16 根因：这些"处理器类"窗口在此前的 else-if 链里**完全没有分支**，
            // 落到最后的 `else { return; }` → 容器槽/玩家槽的更新一个都不发。
            // 客户端于是保留自己的预测结果，表现为"shift 拿出后物品出现两个；
            // 关闭 UI 后正常"（关窗时有一次全量同步，把服务端真值覆盖回去）。
            // 各窗口容器槽数(原版菜单): 附魔 2 / 铁砧 3 / 锻造 4 / 信标 1 / 酿造 5
            // 石切 2 / 砂轮 3(含 1 个玩家背包槽) / 商人 3。
            int containerCount = processorContainerCount(windowId);
            if (slot >= 0 && slot < containerCount) {
                itemId = processorSlotId(windowId, slot);
                itemCount = processorSlotCount(windowId, slot);
            } else {
                int playerSlot = processorToPlayerSlot(windowId, slot, containerCount);
                if (playerSlot < 0 || playerSlot >= 46) return;
                itemId = data.inventoryIds[playerSlot];
                itemCount = data.inventoryCounts[playerSlot];
            }
        } else {
            return;
        }
        sendSlotUpdateRaw(windowId, slot, itemId, itemCount);
    }

    private void sendSlotUpdateRaw(int windowId, int slot, int itemId, int count) {
        // Bug4/33: 容器槽位也带组件下发(附魔/药水/改名物品在箱/炉等界面不再显示为白板)。
        // 预览槽(合成结果等)无存储组件, readSlotMeta 返回 EMPTY 走原路径。
        final boolean empty = itemId <= 0 || count <= 0;
        var pluginInv0 = openPluginMenus.get(windowId);
        if (pluginInv0 != null && slot >= 0 && slot < pluginInv0.getSize()) {
            final com.CharunCore.server.plugin.api.ItemMeta pluginMeta =
                    empty ? null : pluginInv0.slotMeta(slot);
            final int fId = itemId, fCount = count;
            sendPacket(ctx, 0x14, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(0);
                pb.writeShort(slot);
                writePluginItemMeta(pb, fId, fCount, pluginMeta);
            });
            return;
        }
        final ItemMeta m = empty ? ItemMeta.EMPTY : readSlotMeta(windowId, slot);
        final boolean hasMeta = !m.isEmpty();
        sendPacket(ctx, 0x14, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(0);
            pb.writeShort(slot);
            if (hasMeta) {
                writeStackWithMeta(pb, itemId, count, m);
            } else if (windowId == 0 && slot >= 1 && slot < 46 && !empty) {
                // Bug35: 窗口0槽0是2x2合成结果槽(非玩家背包格), 曾走 writePlayerSlot
                // 读恒空的 data.inventoryIds[0] -> 背包合成栏永远无输出预览。
                writePlayerSlot(pb, slot);
            } else {
                pb.writeSlot(itemId, count);
            }
        });
    }

    /** 向同一 Pos 容器的其他观察者广播共享槽位更新(多人同箱/大箱双半块实时同步)。 */
    private void broadcastChestSlot(ContainerStore.Pos pos, int slot, int itemId, int itemCount) {
        java.util.Set<NetworkHandler> obs = chestObservers.get(pos);
        if (obs == null) return;
        for (NetworkHandler h : obs) {
            if (h == this || h.ctx == null) continue;
            int hw = -1;
            int sendSlot = slot;
            for (java.util.Map.Entry<Integer, ContainerStore.Pos> e : h.openChests.entrySet()) {
                if (e.getValue().equals(pos)) { hw = e.getKey(); break; }
            }
            if (hw < 0) {
                for (java.util.Map.Entry<Integer, ContainerStore.Pos> e : h.openChestPartners.entrySet()) {
                    if (e.getValue().equals(pos)) { hw = e.getKey(); sendSlot = 27 + slot; break; }
                }
            }
            if (hw < 0) continue;
            final int fhw = hw;
            final int fslot = sendSlot;
            h.sendPacket(h.ctx, 0x14, pb -> {
                pb.writeVarInt(fhw);
                pb.writeVarInt(0);
                pb.writeShort(fslot);
                writeChestSlot(pb, ContainerStore.chest(pos), slot);
            });
        }
    }

    /** #28 漏斗/箱子实时动效: 任意容器内容变化时, 通知正在查看该容器的所有玩家重发内容。
     *  由 ContainerStore.tickHopper 等在物品自动传输后调用, 否则打开箱子/漏斗页面的玩家
     *  看不到物品"一个一个"被漏斗吸走/推入(原版会实时刷新)。 */
    public static void broadcastContainerUpdate(ContainerStore.Pos pos) {
        for (NetworkHandler h : players.values()) {
            if (h.ctx == null || !h.ctx.channel().isActive()) continue;
            int hw = -1;
            boolean isHopper = false;
            for (java.util.Map.Entry<Integer, ContainerStore.Pos> e : h.openChests.entrySet()) {
                if (e.getValue().equals(pos)) { hw = e.getKey(); break; }
            }
            if (hw < 0) {
                for (java.util.Map.Entry<Integer, ContainerStore.Pos> e : h.openChestPartners.entrySet()) {
                    if (e.getValue().equals(pos)) { hw = e.getKey(); break; }
                }
            }
            if (hw < 0) {
                for (java.util.Map.Entry<Integer, ContainerStore.Pos> e : h.openHoppers.entrySet()) {
                    if (e.getValue().equals(pos)) { hw = e.getKey(); isHopper = true; break; }
                }
            }
            if (hw < 0) continue;
            final int fhw = hw;
            if (isHopper) {
                ContainerStore.HopperData hd = h.getHopperData(fhw);
                int[] contents = h.getHopperContents(fhw);
                h.sendPacket(h.ctx, 0x12, pb -> {
                    pb.writeVarInt(fhw); pb.writeVarInt(0); pb.writeVarInt(5 + 36);
                    for (int i = 0; i < 5; i++) {
                        if (hd != null && contents[i * 2] > 0) h.writeStackWithMeta(pb, contents[i * 2], contents[i * 2 + 1], contMeta(hd.meta, i));
                        else pb.writeSlot(contents[i * 2], contents[i * 2 + 1]);
                    }
                    for (int ps = 9; ps <= 44; ps++) h.writePlayerSlot(pb, ps);
                    h.writeCarriedSlot(pb);
                });
            } else {
                ContainerStore.Pos firstPos = h.openChests.get(fhw);
                ContainerStore.Pos secondPos = h.openChestPartners.get(fhw);
                if (firstPos == null) continue;
                ContainerStore.ChestData cd = ContainerStore.chest(firstPos);
                ContainerStore.ChestData pd = secondPos != null ? ContainerStore.chest(secondPos) : null;
                int totalSlots = (pd != null ? 54 : 27) + 36;
                h.sendPacket(h.ctx, 0x12, pb -> {
                    pb.writeVarInt(fhw); pb.writeVarInt(0); pb.writeVarInt(totalSlots);
                    for (int i = 0; i < 27; i++) h.writeChestSlot(pb, cd, i);
                    if (pd != null) {
                        for (int i = 0; i < 27; i++) h.writeChestSlot(pb, pd, i);
                    }
                    for (int ps = 9; ps <= 44; ps++) h.writePlayerSlot(pb, ps);
                    h.writeCarriedSlot(pb);
                });
            }
        }
    }

    /**
     * 工作台窗口共 46 格: 0 结果 / 1-9 网格 / 10-36 主背包 / 37-45 快捷栏。
     * 玩家区必须一并下发, 否则客户端界面里背包是空的, 无法把物品拖进网格。
     */
    // ── Bug 9: recipe book (配方书) ───────────────────────────────────────────
    // 1.21.11 配方系统由 "显示" 驱动: recipe_book_add(0x48) 携带 RecipeDisplay,
    // 客户端据此填充左侧配方书。displayId 为服务端自分配序号, 客户端点击时回传。

    // SlotDisplay 类型 (SLOT_DISPLAY 注册表 id): 0=empty 1=any_fuel 2=item 3=item_stack 4=tag ...
    // 写一个 ingredient 单元: 接受 int itemId (项目) 或 String cell 名.
    private void writeIngredientSlotDisplay(PacketBuffer pb, int itemId) {
        if (itemId <= 0) { pb.writeVarInt(0); return; }
        pb.writeVarInt(2);
        pb.writeVarInt(itemId);
    }
    private void writeIngredientSlotDisplay(PacketBuffer pb, String cell) {
        if (cell == null) { pb.writeVarInt(0); return; }
        String itemName = CraftingSystem.representativeItem(cell);
        if (itemName == null) { pb.writeVarInt(0); return; }
        int itemId = BlockManager.getItemIdByName(itemName);
        if (itemId <= 0) { pb.writeVarInt(0); return; }
        pb.writeVarInt(2);      // type = item
        pb.writeVarInt(itemId); // 物品注册表 id
    }

    // 写一个 result 单元: item_stack(3) = 完整 Slot 格式（与 writeSlot 一致）。
    private void writeResultSlotDisplay(PacketBuffer pb, String itemName, int count) {
        int itemId = BlockManager.getItemIdByName(itemName);
        if (itemId <= 0 || count <= 0) { pb.writeVarInt(0); return; } // empty
        pb.writeVarInt(3);      // type = item_stack
        pb.writeSlot(itemId, count); // 完整 Slot: count + id + components
    }
    private void writeResultSlotDisplay(PacketBuffer pb, int itemId, int count) {
        if (itemId <= 0 || count <= 0) { pb.writeVarInt(0); return; } // empty
        pb.writeVarInt(3);      // type = item_stack
        pb.writeSlot(itemId, count); // 完整 Slot: count + id + components
    }

    private void sendRecipeBook(ChannelHandlerContext ctx) {
        // 0x48 recipe_book_add — 登录时只重置配方书并推送站台配方(熔炉/高炉/烟熏炉/切石机);
        // 合成配方由 checkRecipeUnlocks 渐进解锁(replace=false 增量) —— 曾在登录全量推送全部
        // 合成配方 + 渐进解锁同 id 重发, 双轨状态导致条目重复/错乱。
        // displayId 分配: 0..C-1 = 去重后的合成配方(C = BOOK_DISPLAY_TO_RECIPE.size()),
        // C.. = 站台配方, 与 checkRecipeUnlocks 的增量 id 永不冲突。
        var smeltAll = com.CharunCore.server.world.SmeltingSystem.allSmeltingEntries().stream()
                .filter(se -> BlockManager.getItemIdByName(se.input) > 0 && BlockManager.getItemIdByName(se.result) > 0).toList();
        var blastAll = com.CharunCore.server.world.SmeltingSystem.allBlastingEntries().stream()
                .filter(se -> BlockManager.getItemIdByName(se.input) > 0 && BlockManager.getItemIdByName(se.result) > 0).toList();
        var smokeAll = com.CharunCore.server.world.SmeltingSystem.allSmokingEntries().stream()
                .filter(se -> BlockManager.getItemIdByName(se.input) > 0 && BlockManager.getItemIdByName(se.result) > 0).toList();
        var stonecutterEntries = com.CharunCore.server.world.menu.MenuUtil.stonecutterEntries().stream()
                .filter(se -> BlockManager.getItemIdByName(se.input) > 0 && BlockManager.getItemIdByName(se.result) > 0).toList();
        int craftDisplayCount = BOOK_DISPLAY_TO_RECIPE.size();
        // total 只算本包实际写入的站台条目! 合成配方不在登录包写(由 checkRecipeUnlocks 增量发),
        // craftDisplayCount 仅用于给站台条目的 displayId 让出 0..C-1 的 id 空间。
        // 曾把 craftDisplayCount 误算进 total -> 声明了数百个从未写入的幽灵条目,
        // 客户端读完站台条目后越界 -> "Failed to decode recipe_book_add" 断线。
        int total = smeltAll.size() + blastAll.size() + smokeAll.size() + stonecutterEntries.size();
        sendPacket(ctx, 0x48, pb -> {
            pb.writeVarInt(total);
            int idx = craftDisplayCount;

            // #8/#13 熔炉/高炉/烟熏炉/切石机左侧配方。
            // 原版 FurnaceRecipeDisplay: ingredient + fuel(any_fuel) + result + craftingStation + duration + experience。
            // category 必须按站台归类(4-6 熔炉 / 7-8 高炉 / 9 烟熏炉 / 10 切石机), 否则客户端左侧面板过滤后为空。
            // Bug5 修复: 无效条目必须在写入任何字节之前 continue —— 曾先写 id/type 再 continue,
            // 一条无效原料即令整包字节错位, 客户端解析失败 -> 左侧面板全空。
            for (var se : smeltAll) {
                int inId = BlockManager.getItemIdByName(se.input);
                int outId = BlockManager.getItemIdByName(se.result);
                if (inId <= 0 || outId <= 0) continue;
                pb.writeVarInt(idx++);
                pb.writeVarInt(2); // FurnaceRecipeDisplay
                pb.writeVarInt(2); pb.writeVarInt(inId);       // ingredient (item)
                pb.writeVarInt(1);                              // fuel (any_fuel)
                pb.writeVarInt(3); pb.writeSlot(outId, 1);      // result (item_stack)
                pb.writeVarInt(2); pb.writeVarInt(BlockManager.getItemIdByName("furnace")); // station
                pb.writeVarInt(200);                            // duration (原版烧制 200 tick)
                pb.writeFloat(se.xp);                           // experience
                pb.writeVarInt(0);                              // group (null)
                pb.writeVarInt(isFoodItem(se.input) ? 4 : (isBlockItem(se.result) ? 5 : 6)); // furnace_food/blocks/misc
                pb.writeBoolean(false);                         // craftingRequirements
                pb.writeByte(0);                                // flags
            }
            for (var se : blastAll) {
                int inId = BlockManager.getItemIdByName(se.input);
                int outId = BlockManager.getItemIdByName(se.result);
                if (inId <= 0 || outId <= 0) continue;
                pb.writeVarInt(idx++);
                pb.writeVarInt(2); // FurnaceRecipeDisplay
                pb.writeVarInt(2); pb.writeVarInt(inId);
                pb.writeVarInt(1);
                pb.writeVarInt(3); pb.writeSlot(outId, 1);
                pb.writeVarInt(2); pb.writeVarInt(BlockManager.getItemIdByName("blast_furnace")); // station
                pb.writeVarInt(100);                            // duration (高炉减半)
                pb.writeFloat(se.xp);
                pb.writeVarInt(0);
                pb.writeVarInt(isBlockItem(se.result) ? 7 : 8); // blast_furnace_blocks/misc
                pb.writeBoolean(false);
                pb.writeByte(0);
            }
            for (var se : smokeAll) {
                int inId = BlockManager.getItemIdByName(se.input);
                int outId = BlockManager.getItemIdByName(se.result);
                if (inId <= 0 || outId <= 0) continue;
                pb.writeVarInt(idx++);
                pb.writeVarInt(2); // FurnaceRecipeDisplay
                pb.writeVarInt(2); pb.writeVarInt(inId);
                pb.writeVarInt(1);
                pb.writeVarInt(3); pb.writeSlot(outId, 1);
                pb.writeVarInt(2); pb.writeVarInt(BlockManager.getItemIdByName("smoker")); // station
                pb.writeVarInt(100);                            // duration (烟熏炉减半)
                pb.writeFloat(se.xp);
                pb.writeVarInt(0);
                pb.writeVarInt(9);                              // smoker_food
                pb.writeBoolean(false);
                pb.writeByte(0);
            }

            // #13 切石机左侧样式列表: StonecutterRecipeDisplay(3) = input + result + station。
            // category 必须为 10(stonecutter), 曾写 0(建筑) -> 客户端切石机面板过滤后为空, 无法选样式。
            for (var se2 : stonecutterEntries) {
                int inId2 = BlockManager.getItemIdByName(se2.input);
                int outId2 = BlockManager.getItemIdByName(se2.result);
                if (inId2 <= 0 || outId2 <= 0) continue;
                pb.writeVarInt(idx++);
                pb.writeVarInt(3); // StonecutterRecipeDisplay
                pb.writeVarInt(2); pb.writeVarInt(inId2);       // input (item)
                pb.writeVarInt(3); pb.writeSlot(outId2, 1);     // result (item_stack)
                pb.writeVarInt(2); pb.writeVarInt(BlockManager.getItemIdByName("stonecutter")); // station
                pb.writeVarInt(0);                              // group (null)
                pb.writeVarInt(10);                             // category = stonecutter
                pb.writeBoolean(false);                         // craftingRequirements
                pb.writeByte(0);                                // flags
            }
            pb.writeBoolean(true); // replace
        });

        // 0x4A recipe_book_settings — 开启合成配方书面板
        sendRecipeBookSettings(ctx);
    }

    /** 配方分类辅助: 输入是否为食物(用于熔炉 category furnace_food)。 */
    private static boolean isFoodItem(String name) {
        if (name == null) return false;
        return name.equals("beef") || name.equals("porkchop") || name.equals("chicken") || name.equals("cod")
            || name.equals("salmon") || name.equals("mutton") || name.equals("rabbit") || name.equals("potato")
            || name.equals("chorus_fruit") || name.equals("kelp");
    }

    /** 配方分类辅助: 产物是否为方块(用于高炉 category blast_furnace_blocks)。 */
    private static boolean isBlockItem(String name) {
        if (name == null) return false;
        return name.endsWith("_ingot") || name.endsWith("_block") || name.equals("glass")
            || name.equals("terracotta") || name.endsWith("_terracotta")
            || name.equals("smooth_stone") || name.endsWith("_bricks");
    }

    /** BUG2: 仅开启配方书面板(不推送任何配方); 配方由 checkRecipeUnlocks 渐进解锁。
     *
     * <p>★ 开/关与过滤状态改为读 {@code PlayerData.recipeBookOpenMask/FilterMask}
     * （由 0x2D 包回写），不再硬编码 —— 否则玩家关掉面板后下次同步又被服务端强行打开。
     * 顺序必须与 {@code RecipeBookType} 声明序一致：CRAFTING/SMELTING/BLAST_FURNACE/SMOKER。 */
    private void sendRecipeBookSettings(ChannelHandlerContext ctx) {
        sendPacket(ctx, 0x4A, pb ->
            writeRecipeBookSettings(pb, new PlayerDataMask(data.recipeBookOpenMask, data.recipeBookFilterMask)));
    }

    /**
     * 写 `recipe_book_settings`(0x4A) 的包体：4 类 × (open, filtering)，共 8 个 boolean。
     *
     * <p>类别顺序必须与 {@code RecipeBookType} 声明序一致：
     * CRAFTING / SMELTING / BLAST_FURNACE / SMOKER。
     * 抽成静态方法是为了让无头用例能对**真实产出字节**做解码断言。
     */
    static void writeRecipeBookSettings(com.CharunCore.server.network.protocol.PacketBuffer pb,
                                        PlayerDataMask src) {
        for (int i = 0; i < 4; i++) {
            pb.writeBoolean((src.openMask & (1 << i)) != 0);
            pb.writeBoolean((src.filterMask & (1 << i)) != 0);
        }
    }

    /** 供 {@link #writeRecipeBookSettings} 读取的掩码来源（便于测试注入）。 */
    record PlayerDataMask(int openMask, int filterMask) {}




    /** #13/#35: declare_recipes(0x83) — 原版 RecipePropertySet(7 个槽位过滤集) + 切石机配方列表。
     *  1.21.2+ 客户端切石机界面的样式列表数据源就是本包的 stoneCutterRecipes 段,
     *  从未发送导致切石机中间样式区永远为空(只能靠旧按钮逻辑切出台阶)。 */
    private void sendDeclareRecipes(ChannelHandlerContext ctx) {
        var smeltAll = com.CharunCore.server.world.SmeltingSystem.allSmeltingEntries();
        var blastAll = com.CharunCore.server.world.SmeltingSystem.allBlastingEntries();
        var smokeAll = com.CharunCore.server.world.SmeltingSystem.allSmokingEntries();
        var stonecutterEntries = com.CharunCore.server.world.menu.MenuUtil.stonecutterEntries();
        sendPacket(ctx, 0x83, pb -> {
            // recipes: map<ResourceKey<RecipePropertySet>, RecipePropertySet>
            // 值编码 = VarInt 数量 + VarInt 物品注册表 id 列表(Item.STREAM_CODEC list)
            java.util.LinkedHashMap<String, java.util.List<Integer>> sets = new java.util.LinkedHashMap<>();
            java.util.List<Integer> smithBase = new java.util.ArrayList<>();
            for (String s : new String[]{"diamond_pickaxe","diamond_axe","diamond_shovel","diamond_hoe","diamond_sword",
                    "diamond_helmet","diamond_chestplate","diamond_leggings","diamond_boots",
                    "leather_helmet","leather_chestplate","leather_leggings","leather_boots",
                    "chainmail_helmet","chainmail_chestplate","chainmail_leggings","chainmail_boots",
                    "iron_helmet","iron_chestplate","iron_leggings","iron_boots",
                    "golden_helmet","golden_chestplate","golden_leggings","golden_boots",
                    "turtle_helmet","netherite_helmet","netherite_chestplate","netherite_leggings","netherite_boots"}) {
                int iid = BlockManager.getItemIdByName(s);
                if (iid > 0) smithBase.add(iid);
            }
            java.util.List<Integer> smithAdd = new java.util.ArrayList<>();
            for (String s : new String[]{"netherite_ingot","amethyst_shard","copper_ingot","diamond","emerald",
                    "gold_ingot","iron_ingot","lapis_lazuli","nether_quartz","redstone","resin_brick"}) {
                int iid = BlockManager.getItemIdByName(s);
                if (iid > 0) smithAdd.add(iid);
            }
            java.util.List<Integer> smithTpl = new java.util.ArrayList<>();
            for (String s : new String[]{"netherite_upgrade_smithing_template",
                    "sentry_armor_trim_smithing_template","vex_armor_trim_smithing_template","wild_armor_trim_smithing_template",
                    "coast_armor_trim_smithing_template","dune_armor_trim_smithing_template","wayfinder_armor_trim_smithing_template",
                    "shaper_armor_trim_smithing_template","raiser_armor_trim_smithing_template","host_armor_trim_smithing_template",
                    "ward_armor_trim_smithing_template","silence_armor_trim_smithing_template","tide_armor_trim_smithing_template",
                    "snout_armor_trim_smithing_template","rib_armor_trim_smithing_template","eye_armor_trim_smithing_template",
                    "spire_armor_trim_smithing_template","bolt_armor_trim_smithing_template","flow_armor_trim_smithing_template"}) {
                int iid = BlockManager.getItemIdByName(s);
                if (iid > 0) smithTpl.add(iid);
            }
            sets.put("minecraft:smithing_base", smithBase);
            sets.put("minecraft:smithing_template", smithTpl);
            sets.put("minecraft:smithing_addition", smithAdd);
            sets.put("minecraft:furnace_input", itemIdsOf(smeltAll.stream().map(se -> se.input).toList()));
            sets.put("minecraft:blast_furnace_input", itemIdsOf(blastAll.stream().map(se -> se.input).toList()));
            sets.put("minecraft:smoker_input", itemIdsOf(smokeAll.stream().map(se -> se.input).toList()));
            sets.put("minecraft:campfire_input", itemIdsOf(smokeAll.stream().map(se -> se.input).toList()));
            pb.writeVarInt(sets.size());
            for (var e : sets.entrySet()) {
                pb.writeString(e.getKey());
                java.util.List<Integer> ids = e.getValue().stream().distinct().collect(java.util.stream.Collectors.toList());
                pb.writeVarInt(ids.size());
                for (int iid : ids) pb.writeVarInt(iid);
            }
            // stoneCutterRecipes: array of { input: IDSet(VarInt count+1 形式), result: SlotDisplay }
            var filtered = stonecutterEntries.stream()
                    .filter(se -> BlockManager.getItemIdByName(se.input) > 0 && BlockManager.getItemIdByName(se.result) > 0).toList();
            pb.writeVarInt(filtered.size());
            for (var se : filtered) {
                int inId = BlockManager.getItemIdByName(se.input);
                int outId = BlockManager.getItemIdByName(se.result);
                pb.writeVarInt(2);          // IDSet: count+1 = 2 -> 单元素
                pb.writeVarInt(inId);
                pb.writeVarInt(3);          // SlotDisplay item_stack
                pb.writeSlot(outId, 1);
            }
        });
    }

    private static java.util.List<Integer> itemIdsOf(java.util.List<String> names) {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        for (String n : names) {
            int iid = BlockManager.getItemIdByName(n);
            if (iid > 0) out.add(iid);
        }
        return out;
    }

    /**
     * BUG2: 渐进式解锁 — 仅当背包里出现某配方的任一原料或产物时才解锁该配方,
     * 模拟原版"拿到对应物品才解锁配方书"的行为。增量推送新解锁的配方(replace=false)。
     */
    private void checkRecipeUnlocks() {
        if (ctx == null) return;
        // 收集背包内所有物品名(含主背包与快捷栏 9~44)
        java.util.Set<String> have = new java.util.HashSet<>();
        for (int s = 9; s <= 44; s++) {
            int id = data.inventoryIds[s];
            if (id <= 0 || data.inventoryCounts[s] <= 0) continue;
            String n = BlockManager.itemIdToName(id);
            if (n != null) have.add(n);
        }
        java.util.List<Integer> newly = new java.util.ArrayList<>();
        for (int d = 0; d < BOOK_DISPLAY_TO_RECIPE.size(); d++) {
            if (unlockedRecipes.contains(d)) continue;
            RecipeRegistry.Recipe r = RECIPE_BOOK_ENTRIES.get(BOOK_DISPLAY_TO_RECIPE.get(d));
            boolean ok = false;
            // 产物或任一原料出现在背包即解锁
            String resultName = BlockManager.itemIdToName(r.resultItemId);
            if (resultName != null && have.contains(resultName)) ok = true;
            if (!ok && r.grid != null) {
                for (int cell : r.grid) {
                    if (cell <= 0) continue;
                    String rep = BlockManager.itemIdToName(cell);
                    if (rep != null && have.contains(rep)) { ok = true; break; }
                }
            }
            if (ok) { unlockedRecipes.add(d); newly.add(d); }
        }
        if (newly.isEmpty()) return;
        // 增量推送(只发新解锁的, replace=false 以免覆盖已解锁列表)
        final java.util.List<Integer> toSend = newly;
        sendPacket(ctx, 0x48, pb -> {
            pb.writeVarInt(toSend.size());
            for (int d : toSend) {
                writeCraftingDisplayEntry(pb, d, RECIPE_BOOK_ENTRIES.get(BOOK_DISPLAY_TO_RECIPE.get(d)));
            }
            pb.writeBoolean(false); // replace = false (增量)
        });
    }

    /**
     * 写一条**合成配方**的 `RecipeDisplayEntry`（`recipe_book_add` 的列表元素）。
     *
     * <p>★★★ 抽成方法是为了让 `/recipe give`（#107）与 `checkRecipeUnlocks` **共用同一份
     * 线格式** —— 这条 entry 的字段序极易写错（`group` 是移位式 `OPTIONAL_VAR_INT`、
     * 末尾还有一个 `show_notification` boolean + `highlight` byte），两处各写一遍必然漂移。
     *
     * <p>字段序：`varint displayId` + `RecipeDisplay` + `varint group` + `varint category`
     * + `boolean showNotification` + `byte highlight`。
     */
    private void writeCraftingDisplayEntry(PacketBuffer pb, int displayId, RecipeRegistry.Recipe r) {
        pb.writeVarInt(displayId);
        if (r.shapeless) {
            pb.writeVarInt(0); // shapeless
            int ingCount = 0;
            for (int g = 0; g < 9; g++) if (r.grid[g] != 0) ingCount++;
            pb.writeVarInt(ingCount);
            for (int g = 0; g < 9; g++)
                if (r.grid[g] != 0) writeIngredientSlotDisplay(pb, r.grid[g]);
        } else {
            pb.writeVarInt(1); // shaped
            int minR = 3, maxR = -1, minC = 3, maxC = -1;
            for (int rr = 0; rr < 3; rr++) for (int cc = 0; cc < 3; cc++) {
                if (r.grid[rr * 3 + cc] != 0) {
                    minR = Math.min(minR, rr); maxR = Math.max(maxR, rr);
                    minC = Math.min(minC, cc); maxC = Math.max(maxC, cc);
                }
            }
            if (maxR < 0) {
                pb.writeVarInt(1); pb.writeVarInt(1);
                pb.writeVarInt(1); writeIngredientSlotDisplay(pb, null);
            } else {
                int w = maxC - minC + 1, h = maxR - minR + 1;
                pb.writeVarInt(w); pb.writeVarInt(h);
                pb.writeVarInt(w * h);
                for (int rr = minR; rr <= maxR; rr++)
                    for (int cc = minC; cc <= maxC; cc++)
                        writeIngredientSlotDisplay(pb, r.grid[rr * 3 + cc]);
            }
        }
        writeResultSlotDisplay(pb, r.resultItemId, r.resultCount);
        writeResultSlotDisplay(pb, "crafting_table", 1);
        // group = ByteBufCodecs.OPTIONAL_VAR_INT(移位式: 0=无分组, present=值+1)。
        // 曾写 varint(-1) -> 客户端解出 OptionalInt.of(-2) -> 所有解锁配方共享同一分组,
        // 全部折叠进一个格子轮换显示。
        pb.writeVarInt(0);
        pb.writeVarInt(r.category);
        pb.writeBoolean(false);
        pb.writeByte(0);
    }

    // ── 【#107】`/recipe give|take` 支撑 ────────────────────────────────
    //
    // 原版 `RecipeCommand`(`aqc`，权限等级 2)：
    //   /recipe give <targets> <recipe>      |  /recipe give <targets> *
    //   /recipe take <targets> <recipe>      |  /recipe take <targets> *
    // 对应 `ServerPlayer.a(Collection<Recipe>)` / `.b(...)`（返回值 = 实际变动条数，
    // **为 0 时原版直接抛 failed 异常**）。
    //
    // ★ 本项目的配方**没有原版那种 ResourceLocation**（`recipes.json` 是整数 key 的紧凑格式），
    //   但配方书展示条目已按**产物物品去重**（`BOOK_DISPLAY_TO_RECIPE`）⇒ 一条展示条目恰好
    //   对应一个产物物品 ⇒ 用 `minecraft:<产物名>` 当配方 id，1:1 且可读。
    //
    // 包：
    //   recipe_book_add(0x48)    = varint 条数 + 每条 RecipeDisplayEntry + boolean replace
    //   recipe_book_remove(0x49) = varint 条数 + 每条 varint displayId
    //   （`aft` 的 codec = `aam.a()` 集合包 `dsa.a`，而 `dsa.a` = `aam.h` = **VAR_INT**）

    /** 配方 id（`minecraft:<产物名>`）→ 配方书 displayId；找不到返回 -1。 */
    public static int displayIdForRecipeResult(String raw) {
        if (raw == null) return -1;
        String n = raw.trim();
        if (n.startsWith("minecraft:")) n = n.substring(10);
        int itemId = BlockManager.getItemIdByName(n);
        if (itemId <= 0) return -1;
        for (int d = 0; d < BOOK_DISPLAY_TO_RECIPE.size(); d++) {
            RecipeRegistry.Recipe r = RECIPE_BOOK_ENTRIES.get(BOOK_DISPLAY_TO_RECIPE.get(d));
            if (r != null && r.resultItemId == itemId) return d;
        }
        return -1;
    }

    /** 某 displayId 对应的配方 id（`minecraft:<产物名>`）；无效返回 null。 */
    public static String recipeIdOf(int displayId) {
        if (displayId < 0 || displayId >= BOOK_DISPLAY_TO_RECIPE.size()) return null;
        RecipeRegistry.Recipe r = RECIPE_BOOK_ENTRIES.get(BOOK_DISPLAY_TO_RECIPE.get(displayId));
        if (r == null || r.resultItemId <= 0) return null;
        String n = BlockManager.itemIdToName(r.resultItemId);
        return n == null ? null : (n.startsWith("minecraft:") ? n : "minecraft:" + n);
    }

    /** 全部**合成**配方的 displayId（`*` 用；站台配方不参与按玩家的解锁状态）。 */
    public static java.util.List<Integer> allCraftingDisplayIds() {
        java.util.List<Integer> l = new java.util.ArrayList<>(BOOK_DISPLAY_TO_RECIPE.size());
        for (int d = 0; d < BOOK_DISPLAY_TO_RECIPE.size(); d++) l.add(d);
        return l;
    }

    /** 合成配方展示条目总数（= displayId 上界，站台配方从它开始编号）。 */
    public static int craftingDisplayCount() {
        return BOOK_DISPLAY_TO_RECIPE.size();
    }

    /**
     * 把指定配方解锁给本玩家（= 原版 `ServerPlayer.a(Collection<Recipe>)`）。
     *
     * @return 实际**新增**的条数（已解锁的不计）
     */
    public int giveRecipes(java.util.Collection<Integer> displayIds) {
        java.util.List<Integer> newly = new java.util.ArrayList<>();
        for (int d : displayIds) {
            if (d < 0 || d >= BOOK_DISPLAY_TO_RECIPE.size()) continue;
            if (unlockedRecipes.add(d)) newly.add(d);
        }
        if (newly.isEmpty()) return 0;
        sendRecipeBookAdd(newly);
        return newly.size();
    }

    /**
     * 收回指定配方（= 原版 `ServerPlayer.b(Collection<Recipe>)`）。
     *
     * @return 实际**移除**的条数
     */
    public int takeRecipes(java.util.Collection<Integer> displayIds) {
        java.util.List<Integer> gone = new java.util.ArrayList<>();
        for (int d : displayIds) {
            if (unlockedRecipes.remove(d)) gone.add(d);
        }
        if (gone.isEmpty()) return 0;
        sendRecipeBookRemove(gone);
        return gone.size();
    }

    /** 增量下发 `recipe_book_add`(0x48)（`replace=false`，不覆盖客户端已有条目）。 */
    public void sendRecipeBookAdd(java.util.List<Integer> displayIds) {
        if (ctx == null || displayIds.isEmpty()) return;
        final java.util.List<Integer> ids = new java.util.ArrayList<>(displayIds);
        sendPacket(ctx, 0x48, pb -> {
            pb.writeVarInt(ids.size());
            for (int d : ids) {
                writeCraftingDisplayEntry(pb, d, RECIPE_BOOK_ENTRIES.get(BOOK_DISPLAY_TO_RECIPE.get(d)));
            }
            pb.writeBoolean(false); // replace = false
        });
    }

    /**
     * 写 `recipe_book_remove`(0x49) 的包体（纯函数，便于用例逐字段解码）。
     *
     * <p>形状：`varint 条数` + 每条 `varint displayId`。
     * ★ `aft` 的 codec = `aam.a()`（集合）包 `dsa.a`，而 `dsa.a` = `aam.h` = **VAR_INT**
     * —— 不是 UUID、不是字符串。
     */
    public static void writeRecipeBookRemove(PacketBuffer pb, java.util.List<Integer> displayIds) {
        pb.writeVarInt(displayIds.size());
        for (int d : displayIds) pb.writeVarInt(d);
    }

    /** 下发 `recipe_book_remove`(0x49)。 */
    public void sendRecipeBookRemove(java.util.List<Integer> displayIds) {
        if (ctx == null || displayIds.isEmpty()) return;
        final java.util.List<Integer> ids = new java.util.ArrayList<>(displayIds);
        sendPacket(ctx, 0x49, pb -> writeRecipeBookRemove(pb, ids));
    }

    /** 已解锁的合成配方 displayId 快照（用例断言用）。 */
    public java.util.Set<Integer> unlockedRecipeIds() {
        return java.util.Set.copyOf(unlockedRecipes);
    }

    private void sendCraftingTableContent(int windowId) {
        final String[] grid = openCraftingGrids.get(windowId);
        final int[] counts = craftingCounts(windowId);
        RecipeRegistry.Recipe r =
            grid != null ? CraftingSystem.matchRecipe(grid) : null;
        final int resultId = r != null
            ? r.resultItemId : 0;
        final int resultCount = r != null ? r.resultCount : 0;
        sendPacket(ctx, 0x12, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(0);
            pb.writeVarInt(46);
            pb.writeSlot(resultId, resultCount);
            for (int i = 0; i < 9; i++) {
                String n = grid != null ? grid[i] : null;
                int iid = n != null ? BlockManager.getItemIdByName(n) : 0;
                int c = counts[i] > 0 ? counts[i] : (n != null ? 1 : 0);
                pb.writeSlot(iid, c);
            }
            for (int s = 10; s <= 45; s++) {
                int ps = s - 1;
                writePlayerSlot(pb, ps);
            }
            writeCarriedSlot(pb);
        });
    }

    /** 为当前玩家打开一个 3x3 工作台界面（玩家指令与控制台指令共用）。 */
    public void openCraftingTable() {
        int windowId = nextWindowId();
        openCraftingGrids.put(windowId, new String[9]);
        openCraftingCounts.put(windowId, new int[9]);
        org.cloudburstmc.nbt.NbtMap title = containerTitle("container.crafting");
        sendPacket(this.ctx, 0x39, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(RegistryHelper.menuType("crafting"));
            pb.writeAnonymousNbt(title);
        });
        sendCraftingTableContent(windowId);
    }

    // 容器窗口的玩家区在协议上是连续的 27 格主背包 + 9 格快捷栏,
    // 对应内部 inventory 的 9-35 与 36-44, 因此两段共用同一个偏移量。
    private int craftingToPlayerSlot(int containerSlot) {
        if (containerSlot >= 10 && containerSlot <= 45) return containerSlot - 1;
        return -1;
    }

    /** Bug51: 该窗口 slot 是否属于大箱子另一半(27..53)。 */
    private boolean isPartnerChestSlot(int windowId, int slot) {
        return openChestPartners.containsKey(windowId) && slot >= 27 && slot < 54;
    }

    /** Bug51: 取窗口 slot 对应的箱子存储(双箱按 0-26 本箱 / 27-53 邻箱路由)。null = 非箱子槽。 */
    private ContainerStore.ChestData chestDataForSlot(int windowId, int slot) {
        if (openEnderChests.containsKey(windowId)) {
            return (slot >= 0 && slot < 27) ? ContainerStore.enderChest(openEnderChests.get(windowId)) : null;
        }
        ContainerStore.Pos p = openChests.get(windowId);
        if (p == null) return null;
        if (slot >= 0 && slot < 27) return ContainerStore.chest(p);
        if (isPartnerChestSlot(windowId, slot)) return ContainerStore.chest(openChestPartners.get(windowId));
        return null;
    }

    /** 槽位所属箱子(或大箱子另一半)的坐标; 末影箱/玩家背包区返回 null。 */
    private ContainerStore.Pos chestDataPosForSlot(int windowId, int slot) {
        if (openEnderChests.containsKey(windowId)) return null;
        if (slot >= 0 && slot < 27) return openChests.get(windowId);
        if (isPartnerChestSlot(windowId, slot)) return openChestPartners.get(windowId);
        return null;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // #16: "处理器类"窗口(附魔台/铁砧/锻造台/信标/酿造台/石切机/砂轮/商人)的统一槽位读写。
    // 这些窗口此前在 sendSlotUpdate 的 else-if 链里没有分支 → 槽位更新一个都不发,
    // 客户端保留自己的预测 → "shift 拿出物品变两个 / 放入装备栏变两个"(关窗后全量同步才恢复)。
    // ─────────────────────────────────────────────────────────────────────────

    /** 各处理器窗口的容器槽数(原版菜单布局)。-1 = 非处理器窗口。 */
    private int processorContainerCount(int windowId) {
        if (openEnchanting.containsKey(windowId)) return 2;    // 0=输入 1=青金石
        if (openAnvil.containsKey(windowId)) return 3;         // 0/1=输入 2=结果
        if (openSmithing.containsKey(windowId)) return 4;      // 0模板 1装备 2材料 3结果
        if (openBeacons.containsKey(windowId)) return 1;       // 0=支付物
        if (openBrewing.containsKey(windowId)) return 5;       // 0-2药水 3材料 4燃料
        if (openStonecutters.containsKey(windowId)) return 2;  // 0=输入 1=结果
        if (openGrindstones.containsKey(windowId)) return 3;   // 0/1=输入 2=结果
        if (openMerchants.containsKey(windowId)) return 3;     // 0/1=交易格 2=结果
        if (openHorses.containsKey(windowId)) {                // 0=鞍 1=甲 2..=箱子
            MobEntity hm = horseFor(windowId);
            return hm == null ? -1 : hm.horseContainerSlots();
        }
        return -1;
    }

    /** 处理器窗口容器槽的物品 id/数量(交替数组)。 */
    private int[] processorSlots(int windowId) {
        if (openEnchanting.containsKey(windowId)) return getEnchantingContents(windowId);
        if (openAnvil.containsKey(windowId)) return getAnvilContents(windowId);
        if (openSmithing.containsKey(windowId)) return getSmithingContents(windowId);
        if (openBeacons.containsKey(windowId)) return getBeaconContents(windowId);
        if (openBrewing.containsKey(windowId)) return getBrewingContents(windowId);
        if (openStonecutters.containsKey(windowId)) return getStonecutterContents(windowId);
        if (openGrindstones.containsKey(windowId)) return getGrindstoneContents(windowId);
        if (openMerchants.containsKey(windowId)) return getMerchantContents(windowId);
        if (openHorses.containsKey(windowId)) {
            MobEntity hm = horseFor(windowId);
            return hm == null ? null : hm.horseInv;
        }
        return null;
    }

    /** 处理器窗口容器槽 slot 的物品 id(0 = 空)。slot 为该窗口的裸容器槽下标。 */
    private int processorSlotId(int windowId, int slot) {
        int[] arr = processorSlots(windowId);
        int i = slot * 2;
        return (arr != null && i >= 0 && i < arr.length) ? arr[i] : 0;
    }

    /** 处理器窗口容器槽 slot 的物品数量。 */
    private int processorSlotCount(int windowId, int slot) {
        int[] arr = processorSlots(windowId);
        int i = slot * 2 + 1;
        return (arr != null && i >= 0 && i < arr.length) ? arr[i] : 0;
    }

    /**
     * 处理器窗口的玩家背包区槽位 -> data.inventoryIds 下标（协议槽位号）。
     *
     * <p>原版菜单统一布局：前 containerCount 个是容器槽，随后 27 个主背包（协议槽 9..35）、
     * 再 9 个快捷栏（36..44）。商人菜单的玩家区起点不同（单独映射）。
     * 该式与项目既有的 {@code furnaceToPlayerSlot}/{@code anvil 分支} 完全同构。
     */
    private int processorToPlayerSlot(int windowId, int slot, int containerCount) {
        if (openMerchants.containsKey(windowId)) return merchantToPlayerSlot(slot);
        int ps = 9 + (slot - containerCount);
        return ps > 44 ? -1 : ps;
    }

    private int chestToPlayerSlot(int windowId, int containerSlot) {
        if (openChestPartners.containsKey(windowId)) {
            if (containerSlot >= 54 && containerSlot <= 89) return containerSlot - 45;
            return -1;
        }
        if (containerSlot >= 27 && containerSlot <= 62) return containerSlot - 18;
        return -1;
    }

    private int furnaceToPlayerSlot(int containerSlot) {
        if (containerSlot >= 3 && containerSlot <= 38) return containerSlot + 6;
        return -1;
    }

    private int hopperToPlayerSlot(int containerSlot) {
        if (containerSlot >= 5 && containerSlot <= 40) return containerSlot + 4;
        return -1;
    }

    private int dispenserToPlayerSlot(int containerSlot) {
        if (containerSlot >= 9 && containerSlot <= 44) return containerSlot;
        return -1;
    }

    private int[] getChestContents(int windowId) {
        ContainerStore.Pos p = openChests.get(windowId);
        if (p != null) return ContainerStore.chest(p).slots;
        java.util.UUID eu = openEnderChests.get(windowId);
        if (eu != null) return ContainerStore.enderChest(eu).slots;
        return new int[54];
    }

    private int[] getFurnaceContents(int windowId) {
        ContainerStore.Pos p = openFurnaces.get(windowId);
        if (p == null) return new int[6];
        return ContainerStore.furnace(p, furnaceTypeAt(p)).slots;
    }

    private int[] getHopperContents(int windowId) {
        ContainerStore.Pos p = openHoppers.get(windowId);
        if (p == null) return new int[10];
        return ContainerStore.hopper(p).slots;
    }

    private int[] getDispenserContents(int windowId) {
        ContainerStore.Pos p = openDispensers.get(windowId);
        if (p == null) return new int[18];
        return ContainerStore.dispenser(p).slots;
    }

    private ContainerStore.DispenserData getDispenserData(int windowId) {
        ContainerStore.Pos p = openDispensers.get(windowId);
        return p == null ? null : ContainerStore.dispenser(p);
    }

    private ContainerStore.HopperData getHopperData(int windowId) {
        ContainerStore.Pos p = openHoppers.get(windowId);
        return p == null ? null : ContainerStore.hopper(p);
    }

    private int[] getSmithingContents(int windowId) {
        ContainerStore.Pos p = openSmithing.get(windowId);
        if (p == null) return new int[6];
        return ContainerStore.smithing(p).slots;
    }
    private ContainerStore.SmithingData getSmithingData(int windowId) {
        ContainerStore.Pos p = openSmithing.get(windowId);
        return p == null ? null : ContainerStore.smithing(p);
    }
    private int[] getEnchantingContents(int windowId) {
        ContainerStore.Pos p = openEnchanting.get(windowId);
        if (p == null) return new int[6];
        return ContainerStore.enchanting(p).slots;
    }
    private ContainerStore.EnchantingData getEnchantingData(int windowId) {
        ContainerStore.Pos p = openEnchanting.get(windowId);
        return p == null ? null : ContainerStore.enchanting(p);
    }
    private int[] getAnvilContents(int windowId) {
        ContainerStore.Pos p = openAnvil.get(windowId);
        if (p == null) return new int[6];
        return ContainerStore.anvil(p).slots;
    }
    private ContainerStore.AnvilData getAnvilData(int windowId) {
        ContainerStore.Pos p = openAnvil.get(windowId);
        return p == null ? null : ContainerStore.anvil(p);
    }
    private int[] getBrewingContents(int windowId) {
        ContainerStore.Pos p = openBrewing.get(windowId);
        if (p == null) return new int[10];
        return ContainerStore.brewing(p).slots;
    }

    /** #16: 信标只有 1 个容器槽(支付物)，与其它处理器窗口的 slots 数组形状对齐。 */
    private int[] getBeaconContents(int windowId) {
        ContainerStore.Pos p = openBeacons.get(windowId);
        if (p == null) return new int[2];
        return ContainerStore.beacon(p).paymentSlot;
    }

    /** #15 信标: 计算金字塔层数 0-4 (原版 BeaconBlockEntity.getLevels: 4x4 基座 + 逐层收窄, 层高 1)。 */
    private int computeBeaconLevels(DimensionType dim, int x, int y, int z) {
        // 统一委托 ContainerStore.beaconLevels（纯函数，便于无头对拍）
        return ContainerStore.beaconLevels(dim, x, y, z);
    }

    private ContainerStore.BrewingData getBrewingData(int windowId) {
        ContainerStore.Pos p = openBrewing.get(windowId);
        return p == null ? null : ContainerStore.brewing(p);
    }

    // ── 切石机 / 砂轮 数据访问器 ──────────────────────────────────────────
    private int[] getStonecutterContents(int windowId) {
        ContainerStore.Pos p = openStonecutters.get(windowId);
        if (p == null) return new int[4];
        return ContainerStore.stonecutter(p).slots;
    }
    private ContainerStore.StonecutterData getStonecutterData(int windowId) {
        ContainerStore.Pos p = openStonecutters.get(windowId);
        return p == null ? null : ContainerStore.stonecutter(p);
    }
    private int stonecutterToPlayerSlot(int slot) {
        int ps = 9 + (slot - 2);
        return ps > 44 ? -1 : ps;
    }
    private int[] getGrindstoneContents(int windowId) {
        ContainerStore.Pos p = openGrindstones.get(windowId);
        if (p == null) return new int[6];
        return ContainerStore.grindstone(p).slots;
    }
    private ContainerStore.GrindstoneData getGrindstoneData(int windowId) {
        ContainerStore.Pos p = openGrindstones.get(windowId);
        return p == null ? null : ContainerStore.grindstone(p);
    }
    private int grindstoneToPlayerSlot(int slot) {
        int ps = 9 + (slot - 3);
        return ps > 44 ? -1 : ps;
    }

    // 切石机: 单输入 → 全部可行切制产物(左侧列表), 选中项进结果槽 (原版 StonecutterMenu)。
    // #18 修复: 曾只取首个产物 -> 无法选择样式, 只能切台阶。现计算全部候选 + 支持 0x10 button 选择。
    private void recomputeStonecutter(int windowId) {
        ContainerStore.StonecutterData sd = getStonecutterData(windowId);
        if (sd == null) return;
        int inId = sd.slots[0], inCount = sd.slots[1];
        sd.slots[2] = 0; sd.slots[3] = 0;
        sd.candidates = new int[0];
        if (inId > 0 && inCount > 0) {
            String inName = BlockManager.itemIdToName(inId);
            int[] cands = stonecutCandidates(inName);
            sd.candidates = cands;
            if (sd.selectedIndex < 0) sd.selectedIndex = cands.length > 0 ? 0 : -1;
            if (sd.selectedIndex >= 0 && sd.selectedIndex < cands.length) {
                sd.slots[2] = cands[sd.selectedIndex];
                sd.slots[3] = 1;
            }
        } else {
            sd.selectedIndex = -1;
        }
        sd.version++;
        sendProcessorContent(windowId, sd.slots, 2);
    }

    /** 切石机: 返回输入物品的全部可行切制产物 id (候选列表, 供左侧样式列表)。 */
    private int[] stonecutCandidates(String in) {
        if (in == null) return new int[0];
        String[] cands;
        switch (in) {
            case "stone": cands = new String[]{"stone_slab","stone_stairs","stone_bricks","stone_brick_slab","stone_brick_stairs","stone_brick_wall","chiseled_stone_bricks"}; break;
            case "granite": cands = new String[]{"granite_slab","granite_stairs","granite_wall","polished_granite","polished_granite_slab","polished_granite_stairs","polished_granite_wall"}; break;
            case "diorite": cands = new String[]{"diorite_slab","diorite_stairs","diorite_wall","polished_diorite","polished_diorite_slab","polished_diorite_stairs","polished_diorite_wall"}; break;
            case "andesite": cands = new String[]{"andesite_slab","andesite_stairs","andesite_wall","polished_andesite","polished_andesite_slab","polished_andesite_stairs","polished_andesite_wall"}; break;
            case "sandstone": cands = new String[]{"sandstone_slab","sandstone_stairs","sandstone_wall","chiseled_sandstone","cut_sandstone","cut_sandstone_slab"}; break;
            case "red_sandstone": cands = new String[]{"red_sandstone_slab","red_sandstone_stairs","red_sandstone_wall","chiseled_red_sandstone","cut_red_sandstone","cut_red_sandstone_slab"}; break;
            case "quartz_block": cands = new String[]{"quartz_slab","quartz_stairs","quartz_pillar","chiseled_quartz_block","smooth_quartz"}; break;
            case "cobblestone": cands = new String[]{"cobblestone_slab","cobblestone_stairs","cobblestone_wall"}; break;
            case "stone_bricks": cands = new String[]{"stone_brick_slab","stone_brick_stairs","stone_brick_wall","chiseled_stone_bricks"}; break;
            case "bricks": cands = new String[]{"brick_slab","brick_stairs","brick_wall"}; break;
            case "nether_bricks": cands = new String[]{"nether_brick_slab","nether_brick_stairs","nether_brick_wall","chiseled_nether_bricks"}; break;
            case "red_nether_bricks": cands = new String[]{"red_nether_brick_slab","red_nether_brick_stairs","red_nether_brick_wall"}; break;
            case "blackstone": cands = new String[]{"blackstone_slab","blackstone_stairs","blackstone_wall","polished_blackstone","polished_blackstone_slab","polished_blackstone_stairs","polished_blackstone_wall","chiseled_polished_blackstone"}; break;
            case "polished_blackstone": cands = new String[]{"polished_blackstone_slab","polished_blackstone_stairs","polished_blackstone_wall"}; break;
            case "polished_blackstone_bricks": cands = new String[]{"polished_blackstone_brick_slab","polished_blackstone_brick_stairs","polished_blackstone_brick_wall","chiseled_polished_blackstone"}; break;
            case "prismarine": cands = new String[]{"prismarine_slab","prismarine_stairs","prismarine_bricks","prismarine_brick_slab","prismarine_brick_stairs","prismarine_wall"}; break;
            case "purpur_block": cands = new String[]{"purpur_slab","purpur_stairs","purpur_pillar"}; break;
            case "end_stone": cands = new String[]{"end_stone_bricks"}; break;
            case "deepslate": cands = new String[]{"deepslate_slab","deepslate_stairs","deepslate_wall","deepslate_bricks","deepslate_brick_slab","deepslate_brick_stairs","deepslate_brick_wall","chiseled_deepslate","cracked_deepslate_bricks","cracked_deepslate_tiles"}; break;
            case "cobbled_deepslate": cands = new String[]{"cobbled_deepslate_slab","cobbled_deepslate_stairs","cobbled_deepslate_wall"}; break;
            case "basalt": cands = new String[]{"polished_basalt"}; break;
            case "copper_block": cands = new String[]{"cut_copper_slab","cut_copper_stairs","cut_copper","exposed_cut_copper","weathered_cut_copper","oxidized_cut_copper"}; break;
            case "mossy_stone_bricks": cands = new String[]{"mossy_stone_brick_slab","mossy_stone_brick_stairs","mossy_stone_brick_wall"}; break;
            case "mossy_cobblestone": cands = new String[]{"mossy_cobblestone_slab","mossy_cobblestone_stairs","mossy_cobblestone_wall"}; break;
            case "tuff": cands = new String[]{"tuff_slab","tuff_stairs","tuff_bricks","tuff_brick_slab","tuff_brick_stairs","tuff_brick_wall","chiseled_tuff"}; break;
            case "calcite": cands = new String[]{"calcite_slab","calcite_stairs"}; break;
            default: cands = new String[]{in + "_slab", in + "_stairs", in + "_bricks", in + "_wall", in + "_pillar"};
        }
        java.util.ArrayList<Integer> out = new java.util.ArrayList<>();
        for (String c : cands) {
            int id = BlockManager.getItemIdByName(c);
            if (id > 0) out.add(id);
        }
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    // 砂轮: 同物品合并 (架构限制下不做除魔/修复耐久, 仅合并数量)
    private void recomputeGrindstone(int windowId) {
        ContainerStore.GrindstoneData gd = getGrindstoneData(windowId);
        if (gd == null) return;
        int aId = gd.slots[0], aCount = gd.slots[1];
        int bId = gd.slots[2], bCount = gd.slots[3];
        gd.slots[4] = 0; gd.slots[5] = 0;
        // 磨石核心功能: 去附魔 + (双输入同物时) 合并修复耐久。
        // 单输入: 直接产出同物品(去附魔/去改名)。
        // 双输入同物品: 合并数量并补耐久(此处简化: 数量相加)。
        if (aId > 0 && bId > 0 && aId == bId) {
            gd.slots[4] = aId;
            gd.slots[5] = Math.min(64, aCount + bCount);
        } else if (aId > 0 && bId <= 0) {
            gd.slots[4] = aId;
            gd.slots[5] = aCount;
        } else if (bId > 0 && aId <= 0) {
            gd.slots[4] = bId;
            gd.slots[5] = bCount;
        }
        // 产出的附魔/改名始终为空(磨石移除所有附魔与自定义名)。
        gd.version++;
        sendProcessorContent(windowId, gd.slots, 3);
    }

    // 切石产物解析: 给定输入物品名, 返回首个存在的切制产物 id (运行时查注册表, 不存在则跳过)
    private int stonecutResult(String in) {
        if (in == null) return 0;
        String[] cands;
        switch (in) {
            case "stone": cands = new String[]{"stone_slab","stone_stairs","stone_bricks","stone_brick_slab","stone_brick_stairs","stone_brick_wall","chiseled_stone_bricks"}; break;
            case "granite": cands = new String[]{"granite_slab","granite_stairs","granite_wall","polished_granite","polished_granite_slab","polished_granite_stairs","polished_granite_wall"}; break;
            case "diorite": cands = new String[]{"diorite_slab","diorite_stairs","diorite_wall","polished_diorite","polished_diorite_slab","polished_diorite_stairs","polished_diorite_wall"}; break;
            case "andesite": cands = new String[]{"andesite_slab","andesite_stairs","andesite_wall","polished_andesite","polished_andesite_slab","polished_andesite_stairs","polished_andesite_wall"}; break;
            case "sandstone": cands = new String[]{"sandstone_slab","sandstone_stairs","sandstone_wall","chiseled_sandstone","cut_sandstone","cut_sandstone_slab"}; break;
            case "red_sandstone": cands = new String[]{"red_sandstone_slab","red_sandstone_stairs","red_sandstone_wall","chiseled_red_sandstone","cut_red_sandstone","cut_red_sandstone_slab"}; break;
            case "quartz_block": cands = new String[]{"quartz_slab","quartz_stairs","quartz_pillar","chiseled_quartz_block","smooth_quartz"}; break;
            case "cobblestone": cands = new String[]{"cobblestone_slab","cobblestone_stairs","cobblestone_wall"}; break;
            case "stone_bricks": cands = new String[]{"stone_brick_slab","stone_brick_stairs","stone_brick_wall","chiseled_stone_bricks"}; break;
            case "bricks": cands = new String[]{"brick_slab","brick_stairs","brick_wall"}; break;
            case "nether_bricks": cands = new String[]{"nether_brick_slab","nether_brick_stairs","nether_brick_wall","chiseled_nether_bricks"}; break;
            case "red_nether_bricks": cands = new String[]{"red_nether_brick_slab","red_nether_brick_stairs","red_nether_brick_wall"}; break;
            case "blackstone": cands = new String[]{"blackstone_slab","blackstone_stairs","blackstone_wall","polished_blackstone","polished_blackstone_slab","polished_blackstone_stairs","polished_blackstone_wall","chiseled_polished_blackstone"}; break;
            case "polished_blackstone": cands = new String[]{"polished_blackstone_slab","polished_blackstone_stairs","polished_blackstone_wall"}; break;
            case "polished_blackstone_bricks": cands = new String[]{"polished_blackstone_brick_slab","polished_blackstone_brick_stairs","polished_blackstone_brick_wall","chiseled_polished_blackstone"}; break;
            case "prismarine": cands = new String[]{"prismarine_slab","prismarine_stairs","prismarine_bricks","prismarine_brick_slab","prismarine_brick_stairs","prismarine_wall"}; break;
            case "purpur_block": cands = new String[]{"purpur_slab","purpur_stairs","purpur_pillar"}; break;
            case "end_stone": cands = new String[]{"end_stone_bricks"}; break;
            case "deepslate": cands = new String[]{"deepslate_slab","deepslate_stairs","deepslate_wall","deepslate_bricks","deepslate_brick_slab","deepslate_brick_stairs","deepslate_brick_wall","chiseled_deepslate","cracked_deepslate_bricks","cracked_deepslate_tiles"}; break;
            case "cobbled_deepslate": cands = new String[]{"cobbled_deepslate_slab","cobbled_deepslate_stairs","cobbled_deepslate_wall"}; break;
            case "basalt": cands = new String[]{"polished_basalt"}; break;
            case "copper_block": cands = new String[]{"cut_copper_slab","cut_copper_stairs","cut_copper","exposed_cut_copper","weathered_cut_copper","oxidized_cut_copper"}; break;
            case "mossy_stone_bricks": cands = new String[]{"mossy_stone_brick_slab","mossy_stone_brick_stairs","mossy_stone_brick_wall"}; break;
            case "mossy_cobblestone": cands = new String[]{"mossy_cobblestone_slab","mossy_cobblestone_stairs","mossy_cobblestone_wall"}; break;
            case "tuff": cands = new String[]{"tuff_slab","tuff_stairs","tuff_bricks","tuff_brick_slab","tuff_brick_stairs","tuff_brick_wall","chiseled_tuff"}; break;
            case "calcite": cands = new String[]{"calcite_slab","calcite_stairs"}; break;
            default: cands = new String[]{in + "_slab", in + "_stairs", in + "_bricks", in + "_wall", in + "_pillar"};
        }
        for (String c : cands) {
            int id = BlockManager.getItemIdByName(c);
            if (id > 0) return id;
        }
        return 0;
    }

    private void dropContainerContents(int x, int y, int z) {
        ContainerStore.Pos p =
            new ContainerStore.Pos(this.currentDim, x, y, z);
        ContainerStore.ChestData cd =
            ContainerStore.removeChest(p);
        if (cd != null) {
            for (int i = 0; i < 27; i++) {
                spawnDrop(x, y, z, cd.slots[i * 2], cd.slots[i * 2 + 1]);
            }
        }
        ContainerStore.FurnaceData fd =
            ContainerStore.removeFurnace(p);
        if (fd != null) {
            for (int i = 0; i < 3; i++) {
                spawnDrop(x, y, z, fd.slots[i * 2], fd.slots[i * 2 + 1]);
            }
            if (fd.xpStore >= 1.0f) addExperience((int) fd.xpStore);
        }
        ContainerStore.HopperData hd =
            ContainerStore.removeHopper(p);
        if (hd != null) {
            for (int i = 0; i < 5; i++) {
                spawnDrop(x, y, z, hd.slots[i * 2], hd.slots[i * 2 + 1]);
            }
        }
        openChests.entrySet().removeIf(e -> e.getValue().equals(p));
        chestObservers.remove(p); // 破坏容器时清空观察者
        openFurnaces.entrySet().removeIf(e -> e.getValue().equals(p));
        openHoppers.entrySet().removeIf(e -> e.getValue().equals(p));
    }

    private void spawnDrop(int x, int y, int z, int itemId, int count) {
        if (itemId <= 0 || count <= 0) return;
        ItemEntity ie =
            new ItemEntity(
                EntityManager.allocateId(),
                x + 0.5 + (Math.random() - 0.5) * 0.4,
                y + 0.5,
                z + 0.5 + (Math.random() - 0.5) * 0.4,
                itemId, count);
        EntityManager.addEntity(ie);
    }

    private boolean consumeHeldItem(int itemId) {
        int slot = 36 + heldItemSlot;
        if (data.inventoryIds[slot] != itemId || data.inventoryCounts[slot] <= 0) return false;
        data.inventoryCounts[slot]--;
        if (data.inventoryCounts[slot] <= 0) { data.inventoryIds[slot] = 0; data.inventoryCounts[slot] = 0; }
        if (gameMode == 0) sendSlotUpdate(0, slot);
        else sendInventoryUpdate();
        return true;
    }

    private void replaceHeldWith(int oldId, int newId) {
        int slot = 36 + heldItemSlot;
        if (data.inventoryIds[slot] != oldId) return;
        if (data.inventoryCounts[slot] <= 1) {
            data.inventoryIds[slot] = newId;
            data.inventoryCounts[slot] = 1;
            sendSlotUpdate(0, slot);
        } else {
            data.inventoryCounts[slot]--;
            sendSlotUpdate(0, slot);
            giveItem(newId, 1);
        }
        sendInventoryUpdate();
    }

    /** 把手中的玻璃瓶替换成水瓶(potion + "water" 药水类型标记)。 */
    private void giveWaterBottleHeld(int bottleId) {
        int potionId = BlockManager.getItemIdByName("potion");
        if (potionId <= 0) return;
        int slot = 36 + heldItemSlot;
        if (data.inventoryIds[slot] == bottleId && data.inventoryCounts[slot] > 0) {
            data.inventoryCounts[slot]--;
            if (data.inventoryCounts[slot] <= 0) { data.inventoryIds[slot] = 0; data.inventoryCounts[slot] = 0; }
            sendSlotUpdate(0, slot);
        }
        int target = -1;
        for (int i : PICKUP_SLOT_ORDER) {
            if (data.inventoryIds[i] == potionId && "water".equals(data.inventoryPotion[i])
                    && data.inventoryCounts[i] < BlockManager.getStackSize(potionId)) { target = i; break; }
            if (data.inventoryIds[i] == 0) { target = i; break; }
        }
        if (target < 0) return;
        data.inventoryIds[target] = potionId;
        data.inventoryCounts[target] = 1;
        data.inventoryPotion[target] = "water";
        sendSlotUpdate(0, target);
        sendInventoryUpdate();
    }

    private static final java.util.Map<String, Integer> COMPOST_CHANCE = new java.util.HashMap<>();
    static {
        for (String n : new String[]{
            "sapling", "oak_sapling", "spruce_sapling", "birch_sapling", "jungle_sapling",
            "acacia_sapling", "dark_oak_sapling", "mangrove_propagule", "oak_leaves", "apple",
            "short_grass", "tall_grass", "fern", "vine", "lily_pad", "sea_pickle",
            "hanging_roots", "moss_carpet", "pink_petals", "nether_sprouts", "weeping_vines",
            "twisting_vines", "glow_lichen", "small_dripleaf", "big_dripleaf"
        }) COMPOST_CHANCE.put(n, 30);
        for (String n : new String[]{
            "dried_kelp", "kelp", "leaf_litter", "mangrove_roots", "moss_block",
            "sugar_cane", "sweet_berries", "watermelon_slice", "glow_berries", "pumpkin", "carved_pumpkin",
            "sea_grass", "cactus", "sponge", "wet_sponge", "cobweb", "large_fern", "dead_bush"
        }) COMPOST_CHANCE.put(n, 50);
        for (String n : new String[]{
            "beetroot", "beetroot_seeds", "dried_kelp_block", "melon",
            "brown_mushroom", "red_mushroom", "mushroom_block", "mushroom_stem", "nether_wart",
            "wheat", "potato", "carrot", "baked_potato", "bread", "cookie", "hay_block",
            "brown_mushroom_block", "red_mushroom_block", "warped_fungus", "crimson_fungus",
            "warped_wart_block", "nether_wart_block"
        }) COMPOST_CHANCE.put(n, 65);
        for (String n : new String[]{
            "cake", "pumpkin_pie", "cooked_beetroot", "cooked_carrot", "torchflower_seeds",
            "pitcher_pod", "dandelion", "poppy",
            "blue_orchid", "allium", "azure_bluet", "red_tulip", "orange_tulip", "white_tulip",
            "pink_tulip", "oxeye_daisy", "cornflower", "lily_of_the_valley", "wither_rose",
            "sunflower", "lilac", "rose_bush", "peony", "torchflower", "pitcher_plant"
        }) COMPOST_CHANCE.put(n, 85);
    }

    private static boolean isCompostable(String itemName) {
        return COMPOST_CHANCE.containsKey(itemName);
    }

    private static int composterChance(String itemName) {
        return COMPOST_CHANCE.getOrDefault(itemName, 0);
    }

    /**
     * 【#156】作物/植物的土壤判据（原版 `canSurvive` 的最小实现）。
     *
     * @param crop     即将放置的方块名（无命名空间）
     * @param soilSt   下方方块 stateId
     * @return true = 允许放置；对**非作物**一律返回 true（不影响普通方块）
     */
    private static boolean cropSoilOk(String crop, int soilSt) {
        if (crop == null) return true;
        String soil = BlockStateHelper.getName(soilSt);
        if (soil == null) soil = "air";
        if (soil.startsWith("minecraft:")) soil = soil.substring(10);
        switch (crop) {
            // 原版 `CropBlock`：**只认 farmland**
            case "wheat", "carrots", "potatoes", "beetroots",
                 "melon_stem", "pumpkin_stem", "torchflower_crop", "pitcher_crop":
                return soil.equals("farmland");
            // 下界疣：只认 soul_sand（1.21 也允许 soul_soil）
            case "nether_wart":
                return soil.equals("soul_sand") || soil.equals("soul_soil");
            // 甜浆果：`#dirt` 家族
            case "sweet_berry_bush":
                return switch (soil) {
                    case "grass_block", "dirt", "coarse_dirt", "podzol", "moss_block",
                         "farmland", "rooted_dirt", "mycelium", "mud", "muddy_mangrove_roots" -> true;
                    default -> false;
                };
            // 甘蔗：水/含水方块旁（原版判据是"相邻有水"，这里只挡住明显不合法）
            case "sugar_cane":
                return true;   // 相邻水判据在别处处理
            // 仙人掌：sand / red_sand（且四邻不能是固体，另处处理）
            case "cactus":
                return soil.equals("sand") || soil.equals("red_sand");
            // 竹子：`#bamboo_plantable_on`
            case "bamboo":
                return switch (soil) {
                    case "sand", "red_sand", "dirt", "grass_block", "gravel", "podzol",
                         "coarse_dirt", "mycelium", "moss_block", "mud", "bamboo_sapling" -> true;
                    default -> false;
                };
            default:
                return true;
        }
    }

    /** 【#157】容器开/关音效 id（原版各容器的 `SoundType`/`SoundEvents`）。 */
    private static String chestDoorSound(String blockName, boolean open) {
        String n = blockName == null ? "chest" : blockName;
        if (n.startsWith("minecraft:")) n = n.substring(10);
        if (n.endsWith("shulker_box")) {
            return open ? "minecraft:block.shulker_box.open" : "minecraft:block.shulker_box.close";
        }
        if (n.equals("barrel")) {
            return open ? "minecraft:block.barrel.open" : "minecraft:block.barrel.close";
        }
        if (n.equals("ender_chest")) {
            return open ? "minecraft:block.ender_chest.open" : "minecraft:block.ender_chest.close";
        }
        return open ? "minecraft:block.chest.open" : "minecraft:block.chest.close";
    }

    /**
     * ★★★【#158】敲钟（原版 `BellBlock.onHit` + `BellBlockEntity`）。
     *
     * <p>旧实现完全没有 `bell` 的交互分支 ⇒ 右键钟**毫无反应**（不响、不亮、不发光）。
     * 原版行为：
     * <ol>
     *   <li>若 `powered` 已是 true（正在响）则忽略；</li>
     *   <li>置 `powered=true` 并广播方块状态（客户端据此渲染摆动）；</li>
     *   <li>播 `block.bell.use`（音量 2.0）；</li>
     *   <li>**50 tick 后**把 `powered` 复位（`BellBlockEntity` 的响铃时长）。</li>
     * </ol>
     */
    private void ringBell(int x, int y, int z, int stateId) {
        String powered = BlockStateHelper.getProp(stateId, "powered");
        if ("true".equals(powered)) return;      // 正在响，原版忽略重复敲击
        int ns = BlockStateHelper.withProp(stateId, "powered", "true");
        if (ns != stateId) {
            WorldManager.setBlock(this.currentDim, x, y, z, ns);
            broadcastBlockChange(this.currentDim, x, y, z, ns);
        }
        broadcastSoundAt(this.currentDim, x + 0.5, y + 0.5, z + 0.5,
            "minecraft:block.bell.use", 2.0f, 1.0f);
        final int px = x, py = y, pz = z;
        com.CharunCore.server.plugin.scheduler.ServerScheduler.INSTANCE.runTaskLater(
            com.CharunCore.server.plugin.scheduler.ServerScheduler.ref(this), () -> {
                int cur = WorldManager.getBlockState(this.currentDim, px, py, pz);
                if (!"bell".equals(BlockStateHelper.getName(cur))) return;
                int reset = BlockStateHelper.withProp(cur, "powered", "false");
                WorldManager.setBlock(this.currentDim, px, py, pz, reset);
                broadcastBlockChange(this.currentDim, px, py, pz, reset);
            }, 50L);
    }

    /**
     * 【#171】把方块变成耕地/泥土（原版 `HoeItem.useOn` + `TillableBlockRegistry`）。
     *
     * @return true = 真的改变了方块（调用方据此播声音/扣耐久）
     */
    private boolean tillSoil(int x, int y, int z, int stateId) {
        String n = BlockStateHelper.getName(stateId);
        if (n == null) return false;
        if (n.startsWith("minecraft:")) n = n.substring(10);
        String out = switch (n) {
            case "grass_block", "dirt", "coarse_dirt", "dirt_path", "farmland" -> "farmland";
            case "rooted_dirt", "podzol", "mycelium" -> "dirt";
            case "crimson_nylium", "warped_nylium" -> "netherrack";
            default -> null;
        };
        if (out == null) return false;
        // 上方必须是空气（原版 `level.isEmptyBlock(pos.above())`）
        int above = WorldManager.getBlockState(currentDim, x, y + 1, z);
        if (above != 0) {
            String an = BlockStateHelper.getName(above);
            if (an != null && !an.endsWith("air")) return false;
        }
        int ns = BlockStateHelper.getDefault(out);
        if (ns == 0) return false;
        WorldManager.setBlock(currentDim, x, y, z, ns);
        broadcastBlockChange(currentDim, x, y, z, ns);
        return true;
    }

    private void persistChest(ContainerStore.Pos p) {
        ContainerStore.ChestData d =
            ContainerStore.peekChest(p);
        if (d == null) return;
        Chunk chunk = WorldManager.getChunk(p.dim(), p.x() >> 4, p.z() >> 4);
        if (chunk == null) return;
        java.util.List<org.cloudburstmc.nbt.NbtMap> items = new java.util.ArrayList<>();
        for (int i = 0; i < 27; i++) {
            int id = d.slots[i * 2];
            int cnt = d.slots[i * 2 + 1];
            if (id <= 0 || cnt <= 0) continue;
            String iname = BlockManager.itemIdToName(id);
            if (iname == null) continue;
            org.cloudburstmc.nbt.NbtMapBuilder it = org.cloudburstmc.nbt.NbtMap.builder()
                .putByte("Slot", (byte) i)
                .putString("id", iname.startsWith("minecraft:") ? iname : "minecraft:" + iname)
                .putByte("Count", (byte) Math.min(127, cnt));
            // Bug4/33: 箱子物品组件(附魔/药水/自定义名/耐久)一并落盘, 否则重进丢失 NBT
            org.cloudburstmc.nbt.NbtMap comps = com.CharunCore.server.world.PlayerDataManager.buildItemComponents(
                iname, d.meta.slotDamage[i], d.meta.slotEnchants[i], d.meta.slotPotion[i], d.meta.slotCustomName[i]);
            if (!comps.isEmpty()) it.putCompound("components", comps);
            items.add(it.build());
        }
        org.cloudburstmc.nbt.NbtMap existing = chunk.getBlockEntity(p.x() & 15, p.y(), p.z() & 15);
        org.cloudburstmc.nbt.NbtMapBuilder b = org.cloudburstmc.nbt.NbtMap.builder();
        if (existing != null) {
            for (String k : existing.keySet()) {
                if (k.equals("Items") || k.equals("LootTable") || k.equals("LootTableSeed")) continue;
                b.put(k, existing.get(k));
            }
        } else {
            // 按实际方块名写对应的 block entity id(原版区分 chest/trapped_chest/barrel)
            String bn = BlockStateHelper.getName(
                WorldManager.getBlockState(p.dim(), p.x(), p.y(), p.z()));
            String beId = switch (bn) {
                case "trapped_chest" -> "minecraft:trapped_chest";
                case "barrel" -> "minecraft:barrel";
                default -> "minecraft:chest";
            };
            b.putString("id", beId);
            b.putInt("x", p.x());
            b.putInt("y", p.y());
            b.putInt("z", p.z());
        }
        b.putList("Items", org.cloudburstmc.nbt.NbtType.COMPOUND, items);
        chunk.setBlockEntity(p.x() & 15, p.y(), p.z() & 15, b.build());
    }

    private ContainerStore.FurnaceData getFurnaceData(int windowId) {
        ContainerStore.Pos p = openFurnaces.get(windowId);
        if (p == null) return null;
        return ContainerStore.furnace(p, furnaceTypeAt(p));
    }

    private static String furnaceTypeAt(ContainerStore.Pos p) {
        int st = WorldManager.getBlockState(p.dim(), p.x(), p.y(), p.z());
        String n = BlockStateHelper.getName(st);
        if ("blast_furnace".equals(n) || "smoker".equals(n)) return n;
        return "furnace";
    }

    private int[] getSlotItem(int windowId, int slot) {
        var pluginInv = openPluginMenus.get(windowId);
        if (pluginInv != null) {
            if (slot >= 0 && slot < pluginInv.getSize()) {
                return new int[]{pluginInv.slotId(slot), pluginInv.slotCount(slot)};
            }
            int ps = pluginMenuPlayerSlot(pluginInv, slot);
            if (ps < 0 || ps >= 46) return new int[]{0, 0};
            return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
        }
        if (windowId == 0) {
            if (slot < 0 || slot >= 46) return new int[]{0, 0};
            return new int[]{data.inventoryIds[slot], data.inventoryCounts[slot]};
        } else if (openCraftingGrids.containsKey(windowId)) {
            if (slot >= 1 && slot <= 9) {
                String[] grid = openCraftingGrids.get(windowId);
                String name = grid[slot - 1];
                if (name == null) return new int[]{0, 0};
                int gc = craftingCounts(windowId)[slot - 1];
                if (gc <= 0) gc = 1;
                return new int[]{BlockManager.getItemIdByName(name), gc};
            } else if (slot >= 10) {
                int ps = craftingToPlayerSlot(slot);
                if (ps < 0) return new int[]{0, 0};
                return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
            }
            return new int[]{0, 0};
        } else if (openChests.containsKey(windowId) || openEnderChests.containsKey(windowId)) {
            // Bug51: 双箱窗口按 0-26 本箱 / 27-53 邻箱路由
            ContainerStore.ChestData cdata = chestDataForSlot(windowId, slot);
            if (cdata != null) {
                int ls = isPartnerChestSlot(windowId, slot) ? slot - 27 : slot;
                return new int[]{cdata.slots[ls * 2], cdata.slots[ls * 2 + 1]};
            } else {
                int ps = chestToPlayerSlot(windowId, slot);
                if (ps < 0) return new int[]{0, 0};
                return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
            }
        } else if (openFurnaces.containsKey(windowId)) {
            int[] contents = getFurnaceContents(windowId);
            if (slot >= 0 && slot < 3) {
                return new int[]{contents[slot * 2], contents[slot * 2 + 1]};
            } else {
                int ps = furnaceToPlayerSlot(slot);
                if (ps < 0) return new int[]{0, 0};
                return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
            }
        } else if (openHoppers.containsKey(windowId)) {
            int[] contents = getHopperContents(windowId);
            if (slot >= 0 && slot < 5) {
                return new int[]{contents[slot * 2], contents[slot * 2 + 1]};
            } else {
                int ps = hopperToPlayerSlot(slot);
                if (ps < 0) return new int[]{0, 0};
                return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
            }
        } else if (openDispensers.containsKey(windowId)) {
            int[] contents = getDispenserContents(windowId);
            if (slot >= 0 && slot < 9) {
                return new int[]{contents[slot * 2], contents[slot * 2 + 1]};
            } else {
                int ps = dispenserToPlayerSlot(slot);
                if (ps < 0) return new int[]{0, 0};
                return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
            }
        } else if (openStonecutters.containsKey(windowId)) {
            int[] contents = getStonecutterContents(windowId);
            if (slot >= 0 && slot < 2) {
                return new int[]{contents[slot * 2], contents[slot * 2 + 1]};
            } else {
                int ps = stonecutterToPlayerSlot(slot);
                if (ps < 0) return new int[]{0, 0};
                return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
            }
        } else if (openBeacons.containsKey(windowId)) {
            // #15 信标: 容器槽 0 = 支付物槽; 其余为玩家背包(slot 1 起)。
            if (slot == 0) {
                ContainerStore.BeaconData bd = ContainerStore.beacon(openBeacons.get(windowId));
                int[] c = bd.paymentSlot;
                return new int[]{c[0], c[1]};
            } else {
                int ps = 8 + slot; // 槽1 → 玩家槽9
                if (ps > 44) return new int[]{0, 0};
                return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
            }
        } else if (openGrindstones.containsKey(windowId)) {
            int[] contents = getGrindstoneContents(windowId);
            if (slot >= 0 && slot < 3) {
                return new int[]{contents[slot * 2], contents[slot * 2 + 1]};
            } else {
                int ps = grindstoneToPlayerSlot(slot);
                if (ps < 0) return new int[]{0, 0};
                return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
            }
        } else if (openSmithing.containsKey(windowId)) {
            int[] c = getSmithingContents(windowId);
            // #19 原版 SmithingMenu: 4 容器槽(0-3) + 36 玩家槽(从 4 起)。
            if (slot >= 0 && slot < 4) return new int[]{c[slot * 2], c[slot * 2 + 1]};
            int ps = 9 + (slot - 4); if (ps > 44) return new int[]{0, 0};
            return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
        } else if (openEnchanting.containsKey(windowId)) {
            int[] c = getEnchantingContents(windowId);
            // #44 修复: 附魔台仅 2 容器槽(物品+青金石), 背包从 slot 2 起。
            // 曾用 slot<3 + ps=9+(slot-3) -> 拿起物品错位一格(拿到左边物品), 且背包首格被吞。
            if (slot >= 0 && slot < 2) return new int[]{c[slot * 2], c[slot * 2 + 1]};
            int ps = 9 + (slot - 2); if (ps > 44) return new int[]{0, 0};
            return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
        } else if (openAnvil.containsKey(windowId)) {
            int[] c = getAnvilContents(windowId);
            if (slot >= 0 && slot < 3) return new int[]{c[slot * 2], c[slot * 2 + 1]};
            int ps = 9 + (slot - 3); if (ps > 44) return new int[]{0, 0};
            return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
        } else if (openBrewing.containsKey(windowId)) {
            int[] c = getBrewingContents(windowId);
            if (slot >= 0 && slot < 5) return new int[]{c[slot * 2], c[slot * 2 + 1]};
            int ps = 9 + (slot - 5); if (ps > 44) return new int[]{0, 0};
            return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
        } else if (openHorses.containsKey(windowId)) {
            MobEntity hm = horseFor(windowId);
            int cc = hm == null ? 0 : hm.horseContainerSlots();
            if (slot >= 0 && slot < cc) return new int[]{hm.horseInv[slot * 2], hm.horseInv[slot * 2 + 1]};
            int ps = processorToPlayerSlot(windowId, slot, cc);
            if (ps < 0) return new int[]{0, 0};
            return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
        } else if (openMerchants.containsKey(windowId)) {
            int[] c = getMerchantContents(windowId);
            if (slot >= 0 && slot < 3) return new int[]{c[slot * 2], c[slot * 2 + 1]};
            int ps = merchantToPlayerSlot(slot);
            if (ps < 0) return new int[]{0, 0};
            return new int[]{data.inventoryIds[ps], data.inventoryCounts[ps]};
        }
        return new int[]{0, 0};
    }

    // ── Bug4/33: 槽位组件统一读写 ────────────────────────────────────────────
    // 旧实现把"拿起=组件进光标/放入=组件出光标"散落在 setSlotItem 各分支,
    // 熔炉/漏斗/发射器/切石机/砂轮/锻造台/附魔台/信标等槽位完全没有组件存储,
    // shift-click/数字键/丢出/死亡掉落/掉落物拾取也不搬组件 -> NBT 到处丢失。
    // 现在: readSlotMeta/writeSlotMeta 统一寻址所有窗口槽位, 物品移动一律
    // "读源组件 → 写目标(setSlotItemFull) → 清源", 光标字段只作为中转。

    private static ItemMeta contMeta(ContainerStore.SlotMeta sm, int s) {
        ItemMeta m = ItemMeta.of(sm.slotEnchants[s], sm.slotPotion[s], sm.slotCustomName[s], sm.slotDamage[s], -1, -1,
                sm.slotLore[s], sm.slotUnbreakable[s], sm.slotGlint[s]);
        if (sm.slotPages[s] != null || sm.slotBookTitle[s] != null) {
            m = m.withBook(
                sm.slotPages[s] == null ? null : java.util.Arrays.asList(sm.slotPages[s]),
                sm.slotBookTitle[s], sm.slotBookAuthor[s]);
        }
        return m;
    }

    private ItemMeta playerSlotMeta(int ps) {
        if (ps < 0 || ps >= 46) return ItemMeta.EMPTY;
        ItemMeta m = ItemMeta.of(data.inventoryEnchants[ps], data.inventoryPotion[ps],
                data.inventoryCustomName[ps], data.inventoryDamage[ps],
                data.inventoryTrimMaterial[ps], data.inventoryTrimPattern[ps],
                data.inventoryLore[ps], data.inventoryUnbreakable[ps], data.inventoryGlint[ps]);
        if (data.inventoryPages[ps] != null || data.inventoryBookTitle[ps] != null) {
            m = m.withBook(
                data.inventoryPages[ps] == null ? null
                    : java.util.Arrays.asList(data.inventoryPages[ps]),
                data.inventoryBookTitle[ps], data.inventoryBookAuthor[ps]);
        }
        return m;
    }

    private void writePlayerSlotMeta(int ps, ItemMeta m) {
        if (ps < 0 || ps >= 46) return;
        boolean empty = m == null || m.isEmpty();
        if (empty) {
            data.inventoryEnchants[ps] = new java.util.HashMap<>();
            data.inventoryPotion[ps] = null;
            data.inventoryCustomName[ps] = null;
            data.inventoryDamage[ps] = 0;
            data.inventoryTrimMaterial[ps] = -1;
            data.inventoryTrimPattern[ps] = -1;
            data.inventoryLore[ps] = null;
            data.inventoryUnbreakable[ps] = false;
            data.inventoryGlint[ps] = 0;
            data.inventoryPages[ps] = null;
            data.inventoryBookTitle[ps] = null;
            data.inventoryBookAuthor[ps] = null;
        } else {
            data.inventoryEnchants[ps] = new java.util.HashMap<>(m.enchants());
            data.inventoryPotion[ps] = m.potion();
            data.inventoryCustomName[ps] = m.customName();
            data.inventoryDamage[ps] = m.damage();
            data.inventoryTrimMaterial[ps] = m.trimMaterial();
            data.inventoryTrimPattern[ps] = m.trimPattern();
            data.inventoryLore[ps] = m.lore();
            data.inventoryUnbreakable[ps] = m.unbreakable();
            data.inventoryGlint[ps] = m.glint();
            java.util.List<String> pg = m.pages();
            data.inventoryPages[ps] = (pg == null || pg.isEmpty()) ? null : pg.toArray(new String[0]);
            data.inventoryBookTitle[ps] = m.bookTitle();
            data.inventoryBookAuthor[ps] = m.bookAuthor();
        }
    }

    /** 读任意窗口槽位的物品组件(无则 EMPTY)。 */
    private ItemMeta readSlotMeta(int windowId, int slot) {
        var pluginInv = openPluginMenus.get(windowId);
        if (pluginInv != null) {
            if (slot >= 0 && slot < pluginInv.getSize()) {
                com.CharunCore.server.plugin.api.ItemMeta pm = pluginInv.slotMeta(slot);
                if (pm == null || pm.isEmpty()) return ItemMeta.EMPTY;
                return toInternalMeta(pm);
            }
            return playerSlotMeta(pluginMenuPlayerSlot(pluginInv, slot));
        }
        if (windowId == 0) return playerSlotMeta(slot);
        if (openCraftingGrids.containsKey(windowId)) {
            if (slot >= 1 && slot <= 9) {
                ItemMeta[] ms = openGridMetas.get(windowId);
                if (ms == null || slot - 1 >= ms.length || ms[slot - 1] == null) return ItemMeta.EMPTY;
                return ms[slot - 1];
            }
            return playerSlotMeta(craftingToPlayerSlot(slot));
        }
        if (openChests.containsKey(windowId)) {
            ContainerStore.ChestData cd = chestDataForSlot(windowId, slot);
            if (cd != null) {
                int ls = isPartnerChestSlot(windowId, slot) ? slot - 27 : slot;
                return contMeta(cd.meta, ls);
            }
            return playerSlotMeta(chestToPlayerSlot(windowId, slot));
        }
        if (openEnderChests.containsKey(windowId)) {
            ContainerStore.ChestData cd = ContainerStore.enderChest(this.uuid);
            if (slot >= 0 && slot < 27) return contMeta(cd.meta, slot);
            return playerSlotMeta(chestToPlayerSlot(windowId, slot));
        }
        if (openFurnaces.containsKey(windowId)) {
            ContainerStore.FurnaceData fd = getFurnaceData(windowId);
            if (fd != null && slot >= 0 && slot < 3) return contMeta(fd.meta, slot);
            return playerSlotMeta(furnaceToPlayerSlot(slot));
        }
        if (openHoppers.containsKey(windowId)) {
            ContainerStore.HopperData hd = getHopperData(windowId);
            if (hd != null && slot >= 0 && slot < 5) return contMeta(hd.meta, slot);
            return playerSlotMeta(hopperToPlayerSlot(slot));
        }
        if (openDispensers.containsKey(windowId)) {
            ContainerStore.DispenserData dd = getDispenserData(windowId);
            if (dd != null && slot >= 0 && slot < 9) return contMeta(dd.meta, slot);
            return playerSlotMeta(dispenserToPlayerSlot(slot));
        }
        if (openStonecutters.containsKey(windowId)) {
            ContainerStore.StonecutterData sd = getStonecutterData(windowId);
            if (sd != null && slot >= 0 && slot < 2) return contMeta(sd.meta, slot);
            return playerSlotMeta(stonecutterToPlayerSlot(slot));
        }
        if (openGrindstones.containsKey(windowId)) {
            ContainerStore.GrindstoneData gd = getGrindstoneData(windowId);
            if (gd != null && slot >= 0 && slot < 3) return contMeta(gd.meta, slot);
            return playerSlotMeta(grindstoneToPlayerSlot(slot));
        }
        if (openBeacons.containsKey(windowId)) {
            ContainerStore.BeaconData bd = ContainerStore.beacon(openBeacons.get(windowId));
            if (slot == 0) return contMeta(bd.meta, 0);
            return playerSlotMeta(8 + slot);
        }
        if (openSmithing.containsKey(windowId)) {
            ContainerStore.SmithingData sd = getSmithingData(windowId);
            if (sd != null && slot >= 0 && slot < 4) return contMeta(sd.meta, slot);
            return playerSlotMeta(9 + (slot - 4));
        }
        if (openEnchanting.containsKey(windowId)) {
            ContainerStore.EnchantingData ed = getEnchantingData(windowId);
            if (ed != null && slot >= 0 && slot < 2) return contMeta(ed.meta, slot);
            return playerSlotMeta(9 + (slot - 2));
        }
        if (openAnvil.containsKey(windowId)) {
            ContainerStore.AnvilData ad = getAnvilData(windowId);
            if (ad != null && slot >= 0 && slot < 3) {
                // 书页跟随输入/输出槽: 铁砧里给成书改名, 取走结果时页不丢
                if (slot == 0) {
                    ItemMeta m = ItemMeta.of(ad.leftEnchants, ad.leftPotion, ad.leftName, ad.leftDamage, -1, -1);
                    return (ad.leftPages != null || ad.leftBookTitle != null)
                        ? m.withBook(ad.leftPages == null ? null : java.util.Arrays.asList(ad.leftPages),
                            ad.leftBookTitle, ad.leftBookAuthor) : m;
                }
                if (slot == 1) {
                    ItemMeta m = ItemMeta.of(ad.rightEnchants, ad.rightPotion, ad.rightName, ad.rightDamage, -1, -1);
                    return (ad.rightPages != null || ad.rightBookTitle != null)
                        ? m.withBook(ad.rightPages == null ? null : java.util.Arrays.asList(ad.rightPages),
                            ad.rightBookTitle, ad.rightBookAuthor) : m;
                }
                ItemMeta m = ItemMeta.of(ad.outEnchants, ad.outPotion, ad.outName, ad.outDamage, -1, -1);
                return (ad.outPages != null || ad.outBookTitle != null)
                    ? m.withBook(ad.outPages == null ? null : java.util.Arrays.asList(ad.outPages),
                        ad.outBookTitle, ad.outBookAuthor) : m;
            }
            return playerSlotMeta(9 + (slot - 3));
        }
        if (openBrewing.containsKey(windowId)) {
            ContainerStore.BrewingData bd = getBrewingData(windowId);
            if (bd != null && slot >= 0 && slot < 5) {
                if (slot < 3) {
                    return ItemMeta.of(bd.meta.slotEnchants[slot], bd.potionType[slot],
                            bd.meta.slotCustomName[slot], bd.meta.slotDamage[slot], -1, -1);
                }
                return contMeta(bd.meta, slot);
            }
            return playerSlotMeta(9 + (slot - 5));
        }
        if (openHorses.containsKey(windowId)) {
            MobEntity hm = horseFor(windowId);
            int cc = hm == null ? 0 : hm.horseContainerSlots();
            if (slot < cc) return ItemMeta.EMPTY;
            return playerSlotMeta(processorToPlayerSlot(windowId, slot, cc));
        }
        if (openMerchants.containsKey(windowId)) {
            if (slot < 3) return ItemMeta.EMPTY;
            return playerSlotMeta(merchantToPlayerSlot(slot));
        }
        return ItemMeta.EMPTY;
    }

    /** 写任意窗口槽位的物品组件; m 为 null/EMPTY 时清空。 */
    private void writeSlotMeta(int windowId, int slot, ItemMeta m) {
        var pluginInv = openPluginMenus.get(windowId);
        if (pluginInv != null) {
            if (slot >= 0 && slot < pluginInv.getSize()) {
                boolean empty = m == null || m.isEmpty();
                pluginInv.writeSlotRaw(slot,
                        pluginInv.slotId(slot), pluginInv.slotCount(slot),
                        empty ? null : fromInternalMeta(m));
            } else {
                writePlayerSlotMeta(pluginMenuPlayerSlot(pluginInv, slot), m);
            }
            return;
        }
        boolean empty = m == null || m.isEmpty();
        if (windowId == 0) { writePlayerSlotMeta(slot, m); return; }
        if (openCraftingGrids.containsKey(windowId)) {
            if (slot >= 1 && slot <= 9) {
                ItemMeta[] ms = openGridMetas.computeIfAbsent(windowId, k -> new ItemMeta[9]);
                ms[slot - 1] = empty ? null : m;
                return;
            }
            writePlayerSlotMeta(craftingToPlayerSlot(slot), m);
            return;
        }
        if (openChests.containsKey(windowId) || openEnderChests.containsKey(windowId)) {
            ContainerStore.ChestData cd = chestDataForSlot(windowId, slot);
            if (cd != null) {
                int ls = isPartnerChestSlot(windowId, slot) ? slot - 27 : slot;
                // 原来这里只内联写 4 个组件(damage/enchants/potion/customName) ——
                // lore/unbreakable/glint/书页全部漏写, 放进箱子的附魔书重启即丢。
                // 统一走 writeContMeta(与熔炉/漏斗/发射器同一语义)。
                writeContMeta(cd.meta, ls, m);
                return;
            }
        }
        if (openFurnaces.containsKey(windowId)) {
            ContainerStore.FurnaceData fd = getFurnaceData(windowId);
            if (fd != null && slot >= 0 && slot < 3) { writeContMeta(fd.meta, slot, m); return; }
            writePlayerSlotMeta(furnaceToPlayerSlot(slot), m);
            return;
        }
        if (openHoppers.containsKey(windowId)) {
            ContainerStore.HopperData hd = getHopperData(windowId);
            if (hd != null && slot >= 0 && slot < 5) { writeContMeta(hd.meta, slot, m); return; }
            writePlayerSlotMeta(hopperToPlayerSlot(slot), m);
            return;
        }
        if (openDispensers.containsKey(windowId)) {
            ContainerStore.DispenserData dd = getDispenserData(windowId);
            if (dd != null && slot >= 0 && slot < 9) { writeContMeta(dd.meta, slot, m); return; }
            writePlayerSlotMeta(dispenserToPlayerSlot(slot), m);
            return;
        }
        if (openStonecutters.containsKey(windowId)) {
            ContainerStore.StonecutterData sd = getStonecutterData(windowId);
            if (sd != null && slot >= 0 && slot < 2) { writeContMeta(sd.meta, slot, m); return; }
            writePlayerSlotMeta(stonecutterToPlayerSlot(slot), m);
            return;
        }
        if (openGrindstones.containsKey(windowId)) {
            ContainerStore.GrindstoneData gd = getGrindstoneData(windowId);
            if (gd != null && slot >= 0 && slot < 3) { writeContMeta(gd.meta, slot, m); return; }
            writePlayerSlotMeta(grindstoneToPlayerSlot(slot), m);
            return;
        }
        if (openBeacons.containsKey(windowId)) {
            ContainerStore.BeaconData bd = ContainerStore.beacon(openBeacons.get(windowId));
            if (slot == 0) { writeContMeta(bd.meta, 0, m); return; }
            writePlayerSlotMeta(8 + slot, m);
            return;
        }
        if (openSmithing.containsKey(windowId)) {
            ContainerStore.SmithingData sd = getSmithingData(windowId);
            if (sd != null && slot >= 0 && slot < 4) { writeContMeta(sd.meta, slot, m); return; }
            writePlayerSlotMeta(9 + (slot - 4), m);
            return;
        }
        if (openEnchanting.containsKey(windowId)) {
            ContainerStore.EnchantingData ed = getEnchantingData(windowId);
            if (ed != null && slot >= 0 && slot < 2) { writeContMeta(ed.meta, slot, m); return; }
            writePlayerSlotMeta(9 + (slot - 2), m);
            return;
        }
        if (openAnvil.containsKey(windowId)) {
            ContainerStore.AnvilData ad = getAnvilData(windowId);
            if (ad == null) { writePlayerSlotMeta(9 + (slot - 3), m); return; }
            if (slot == 0) {
                ad.leftEnchants = empty ? new java.util.HashMap<>() : new java.util.HashMap<>(m.enchants());
                ad.leftDamage = empty ? 0 : m.damage();
                ad.leftPotion = empty ? null : m.potion();
                ad.leftName = empty ? null : m.customName();
                ad.leftPages = (empty || m.pages() == null) ? null : m.pages().toArray(new String[0]);
                ad.leftBookTitle = empty ? null : m.bookTitle();
                ad.leftBookAuthor = empty ? null : m.bookAuthor();
            } else if (slot == 1) {
                ad.rightEnchants = empty ? new java.util.HashMap<>() : new java.util.HashMap<>(m.enchants());
                ad.rightDamage = empty ? 0 : m.damage();
                ad.rightPotion = empty ? null : m.potion();
                ad.rightName = empty ? null : m.customName();
                ad.rightPages = (empty || m.pages() == null) ? null : m.pages().toArray(new String[0]);
                ad.rightBookTitle = empty ? null : m.bookTitle();
                ad.rightBookAuthor = empty ? null : m.bookAuthor();
            } else if (slot == 2) {
                ad.outEnchants = empty ? new java.util.HashMap<>() : new java.util.HashMap<>(m.enchants());
                ad.outDamage = empty ? 0 : m.damage();
                ad.outPotion = empty ? null : m.potion();
                ad.outName = empty ? null : m.customName();
                ad.outPages = (empty || m.pages() == null) ? null : m.pages().toArray(new String[0]);
                ad.outBookTitle = empty ? null : m.bookTitle();
                ad.outBookAuthor = empty ? null : m.bookAuthor();
            } else {
                writePlayerSlotMeta(9 + (slot - 3), m);
            }
            return;
        }
        if (openBrewing.containsKey(windowId)) {
            ContainerStore.BrewingData bd = getBrewingData(windowId);
            if (bd == null) { writePlayerSlotMeta(9 + (slot - 5), m); return; }
            if (slot >= 0 && slot < 5) {
                if (slot < 3) {
                    bd.potionType[slot] = empty ? null : m.potion();
                    bd.meta.slotDamage[slot] = empty ? 0 : m.damage();
                    bd.meta.slotEnchants[slot] = (empty || m.enchants().isEmpty())
                            ? new java.util.HashMap<>() : new java.util.HashMap<>(m.enchants());
                    bd.meta.slotCustomName[slot] = empty ? null : m.customName();
                    // 书页字段补齐(酿造台瓶子槽理论上不放书, 但数据模型要完整:
                    // flushAll 新建 SlotMeta 时会拷这三个字段)
                    bd.meta.slotPages[slot] = (empty || m.pages() == null) ? null
                        : m.pages().toArray(new String[0]);
                    bd.meta.slotBookTitle[slot] = empty ? null : m.bookTitle();
                    bd.meta.slotBookAuthor[slot] = empty ? null : m.bookAuthor();
                    // ★★★【酿造台取出的药水无效果 · 2026-10-19】这里原来写 `= null`，
                    //   于是 `slotPotion` 永远为空 → 玩家从酿造台**取出**时
                    //   `writePlayerSlotMeta(ItemMeta.of(sm.slotPotion...))` 拿到 null
                    //   → 背包里的药水没有效果数据（喝下去/喷溅都没反应）。
                    //   `potionType[]` 存的就是效果串，直接同步到 slotPotion 即可
                    //   （酿造逻辑仍读 potionType，互不影响）。
                    bd.meta.slotPotion[slot] = empty ? null : m.potion();
                } else {
                    writeContMeta(bd.meta, slot, m);
                }
                return;
            }
            writePlayerSlotMeta(9 + (slot - 5), m);
            return;
        }
        if (openHorses.containsKey(windowId)) {
            MobEntity hm = horseFor(windowId);
            int cc = hm == null ? 0 : hm.horseContainerSlots();
            if (slot < cc) return;
            writePlayerSlotMeta(processorToPlayerSlot(windowId, slot, cc), m);
            return;
        }
        if (openMerchants.containsKey(windowId)) {
            if (slot < 3) return;
            writePlayerSlotMeta(merchantToPlayerSlot(slot), m);
        }
    }

    private static void writeContMeta(ContainerStore.SlotMeta sm, int s, ItemMeta m) {
        boolean empty = m == null || m.isEmpty();
        sm.slotDamage[s] = empty ? 0 : m.damage();
        sm.slotEnchants[s] = (empty || m.enchants().isEmpty())
                ? new java.util.HashMap<>() : new java.util.HashMap<>(m.enchants());
        sm.slotPotion[s] = empty ? null : m.potion();
        sm.slotCustomName[s] = empty ? null : m.customName();
        sm.slotLore[s] = empty ? null : m.lore();
        sm.slotUnbreakable[s] = !empty && m.unbreakable();
        sm.slotGlint[s] = empty ? 0 : m.glint();
        // 书页: 放进箱子的书与笔/成书, 取出/重启都不得丢页
        sm.slotPages[s] = (empty || m.pages() == null) ? null : m.pages().toArray(new String[0]);
        sm.slotBookTitle[s] = empty ? null : m.bookTitle();
        sm.slotBookAuthor[s] = empty ? null : m.bookAuthor();
    }

    /** 写槽位并携带组件(物品移动的规范入口)。元数据经 pendingWriteMeta 在 setSlotItem
     *  内部生效, 保证依赖元数据的重算(铁砧/锻造台等)读到的是新值。 */
    private ItemMeta pendingWriteMeta = null;

    private void setSlotItemFull(int windowId, int slot, int itemId, int count, ItemMeta meta) {
        boolean empty = itemId <= 0 || count <= 0 || meta == null || meta.isEmpty();
        pendingWriteMeta = empty ? null : meta;
        try {
            setSlotItem(windowId, slot, itemId, count);
        } finally {
            pendingWriteMeta = null;
        }
    }

    /** 把源槽整个搬到目标槽(id/count+组件), 并清空源槽。 */
    private void moveSlotFull(int windowId, int src, int dst) {
        int[] item = getSlotItem(windowId, src);
        ItemMeta m = readSlotMeta(windowId, src);
        setSlotItemFull(windowId, dst, item[0], item[1], m);
        setSlotItem(windowId, src, 0, 0);
    }

    /** 写槽位(id/count)。组件语义: 清槽时同时清组件; 放入普通物品时覆盖为无组件。
     *  需要保留/写入组件的场景必须走 setSlotItemFull。 */
    private void setSlotItem(int windowId, int slot, int itemId, int count) {
        boolean emptied = (itemId <= 0 || count <= 0);
        var pluginInv = openPluginMenus.get(windowId);
        if (pluginInv != null) {
            if (slot >= 0 && slot < pluginInv.getSize()) {
                boolean empty = pendingWriteMeta == null || pendingWriteMeta.isEmpty();
                pluginInv.writeSlotRaw(slot, Math.max(itemId, 0), Math.max(count, 0),
                        empty ? null : fromInternalMeta(pendingWriteMeta));
                sendPluginMenuContent(windowId, pluginInv);
            } else {
                int ps = pluginMenuPlayerSlot(pluginInv, slot);
                if (ps >= 0 && ps < 46) {
                    writePlayerSlotMeta(ps, pendingWriteMeta);
                    data.inventoryIds[ps] = itemId;
                    data.inventoryCounts[ps] = count;
                    sendSlotUpdateRaw(0, ps, itemId, count);
                }
            }
            return;
        }
        if (windowId == 0) {
            if (slot < 0 || slot >= 46) return;
            writePlayerSlotMeta(slot, pendingWriteMeta);
            data.inventoryIds[slot] = itemId;
            data.inventoryCounts[slot] = count;
            return;
        }
        if (openCraftingGrids.containsKey(windowId)) {
            if (slot >= 1 && slot <= 9) {
                String[] grid = openCraftingGrids.get(windowId);
                boolean has = itemId > 0 && count > 0;
                grid[slot - 1] = has ? BlockManager.itemIdToName(itemId) : null;
                craftingCounts(windowId)[slot - 1] = has ? count : 0;
                ItemMeta[] ms = openGridMetas.computeIfAbsent(windowId, k -> new ItemMeta[9]);
                ms[slot - 1] = (pendingWriteMeta == null || pendingWriteMeta.isEmpty()) ? null : pendingWriteMeta;
            } else if (slot >= 10) {
                int ps = craftingToPlayerSlot(slot);
                if (ps < 0) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId;
                data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
            return;
        }
        if (openChests.containsKey(windowId) || openEnderChests.containsKey(windowId)) {
            // Bug51: 双箱窗口按 0-26 本箱 / 27-53 邻箱路由
            ContainerStore.ChestData cd = chestDataForSlot(windowId, slot);
            if (cd != null) {
                int ls = isPartnerChestSlot(windowId, slot) ? slot - 27 : slot;
                cd.setChestSlot(ls, Math.max(itemId, 0), Math.max(count, 0),
                    pendingWriteMeta != null && !pendingWriteMeta.isEmpty() ? pendingWriteMeta.damage() : 0,
                    pendingWriteMeta != null && !pendingWriteMeta.isEmpty() && !pendingWriteMeta.enchants().isEmpty()
                        ? pendingWriteMeta.enchants() : null,
                    pendingWriteMeta != null && !pendingWriteMeta.isEmpty() ? pendingWriteMeta.potion() : null,
                    pendingWriteMeta != null && !pendingWriteMeta.isEmpty() ? pendingWriteMeta.customName() : null,
                    pendingWriteMeta != null ? pendingWriteMeta.lore() : null,
                    pendingWriteMeta != null && pendingWriteMeta.unbreakable(),
                    pendingWriteMeta != null ? pendingWriteMeta.glint() : 0,
                    pendingWriteMeta != null ? pendingWriteMeta.pages() == null ? null
                        : pendingWriteMeta.pages().toArray(new String[0]) : null,
                    pendingWriteMeta != null ? pendingWriteMeta.bookTitle() : null,
                    pendingWriteMeta != null ? pendingWriteMeta.bookAuthor() : null);
                cd.version++;
                // #14: 容器内容变化 -> 邻接比较器(满度信号)重算。普通点击与 shift 均经此处写入。
                ContainerStore.Pos notifyPos = chestDataPosForSlot(windowId, slot);
                if (notifyPos != null) {
                    RedstoneEngine.onBlockChanged(notifyPos.dim(), notifyPos.x(), notifyPos.y(), notifyPos.z());
                }
            } else {
                int ps = chestToPlayerSlot(windowId, slot);
                if (ps < 0) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId;
                data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
            return;
        }
        if (openFurnaces.containsKey(windowId)) {
            ContainerStore.FurnaceData fd = getFurnaceData(windowId);
            if (fd == null) return;
            int[] contents = fd.slots;
            if (slot >= 0 && slot < 3) {
                if (slot == 2 && count < contents[5] && fd.xpStore >= 1.0f) {
                    int xp = (int) fd.xpStore;
                    fd.xpStore -= xp;
                    if (xp > 0) addExperience(xp);
                }
                contents[slot * 2] = itemId;
                contents[slot * 2 + 1] = count;
                writeContMeta(fd.meta, slot, pendingWriteMeta);
                fd.version++;
            } else {
                int ps = furnaceToPlayerSlot(slot);
                if (ps < 0) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId;
                data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
            return;
        }
        if (openHoppers.containsKey(windowId)) {
            ContainerStore.HopperData hd = getHopperData(windowId);
            int[] contents = getHopperContents(windowId);
            if (slot >= 0 && slot < 5) {
                contents[slot * 2] = itemId;
                contents[slot * 2 + 1] = count;
                if (hd != null) { writeContMeta(hd.meta, slot, pendingWriteMeta); hd.version++; }
            } else {
                int ps = hopperToPlayerSlot(slot);
                if (ps < 0) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId;
                data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
            return;
        }
        if (openDispensers.containsKey(windowId)) {
            int[] contents = getDispenserContents(windowId);
            if (slot >= 0 && slot < 9) {
                contents[slot * 2] = itemId;
                contents[slot * 2 + 1] = count;
                ContainerStore.DispenserData dd = getDispenserData(windowId);
                if (dd != null) { writeContMeta(dd.meta, slot, pendingWriteMeta); dd.version++; }
                ContainerStore.persistDispenser(openDispensers.get(windowId));
            } else {
                int ps = dispenserToPlayerSlot(slot);
                if (ps < 0) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId;
                data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
            return;
        }
        if (openStonecutters.containsKey(windowId)) {
            int[] contents = getStonecutterContents(windowId);
            if (slot >= 0 && slot < 2) {
                contents[slot * 2] = itemId;
                contents[slot * 2 + 1] = count;
                ContainerStore.StonecutterData sd = getStonecutterData(windowId);
                if (sd != null) { writeContMeta(sd.meta, slot, pendingWriteMeta); }
                if (slot == 0) recomputeStonecutter(windowId);
                else if (sd != null) sd.version++;
            } else {
                int ps = stonecutterToPlayerSlot(slot);
                if (ps < 0) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId;
                data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
            return;
        }
        if (openGrindstones.containsKey(windowId)) {
            int[] contents = getGrindstoneContents(windowId);
            if (slot >= 0 && slot < 3) {
                contents[slot * 2] = itemId;
                contents[slot * 2 + 1] = count;
                ContainerStore.GrindstoneData gd = getGrindstoneData(windowId);
                if (gd != null) { writeContMeta(gd.meta, slot, pendingWriteMeta); }
                if (slot < 2) recomputeGrindstone(windowId);
                else if (gd != null) gd.version++;
            } else {
                int ps = grindstoneToPlayerSlot(slot);
                if (ps < 0) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId;
                data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
            return;
        }
        if (openBeacons.containsKey(windowId)) {
            // #15 信标支付物槽: 仅接受原版 BEACON_PAYMENT_ITEMS tag(铁锭/金锭/绿宝石/钻石/下界合金锭)。
            ContainerStore.BeaconData bd = ContainerStore.beacon(openBeacons.get(windowId));
            if (slot == 0) {
                String inName = BlockManager.itemIdToName(itemId);
                if (itemId > 0 && !isBeaconPayment(inName)) return; // 非法支付物拒收
                bd.paymentSlot[0] = itemId;
                bd.paymentSlot[1] = count;
                bd.payment = itemId > 0;
                writeContMeta(bd.meta, 0, pendingWriteMeta);
                bd.version++;
                sendSlotUpdate(windowId, 0);
            } else {
                int ps = 8 + slot;
                if (ps > 44) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId;
                data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
            return;
        }
        if (openSmithing.containsKey(windowId)) {
            ContainerStore.SmithingData sd = getSmithingData(windowId);
            if (sd == null) return;
            int[] c = sd.slots;
            // #19 4 容器槽(0-3)
            if (slot >= 0 && slot < 4) { c[slot * 2] = itemId; c[slot * 2 + 1] = count; writeContMeta(sd.meta, slot, pendingWriteMeta); sd.version++; recomputeSmithing(windowId); }
            else { int ps = 9 + (slot - 4); if (ps > 44) return; writePlayerSlotMeta(ps, pendingWriteMeta); data.inventoryIds[ps] = itemId; data.inventoryCounts[ps] = count; sendSlotUpdateRaw(0, ps, itemId, count); }
            return;
        }
        if (openEnchanting.containsKey(windowId)) {
            ContainerStore.EnchantingData ed = getEnchantingData(windowId);
            if (ed == null) return;
            int[] c = ed.slots;
            // 附魔台仅 2 容器槽(物品+青金石)，背包从 slot 2 开始。
            if (slot >= 0 && slot < 2) { c[slot * 2] = itemId; c[slot * 2 + 1] = count; writeContMeta(ed.meta, slot, pendingWriteMeta); ed.version++; recomputeEnchanting(windowId); }
            else { int ps = 9 + (slot - 2); if (ps > 44) return; writePlayerSlotMeta(ps, pendingWriteMeta); data.inventoryIds[ps] = itemId; data.inventoryCounts[ps] = count; sendSlotUpdateRaw(0, ps, itemId, count); }
            return;
        }
        if (openAnvil.containsKey(windowId)) {
            ContainerStore.AnvilData ad = getAnvilData(windowId);
            if (ad == null) return;
            int[] c = ad.slots;
            if (slot >= 0 && slot < 3) {
                c[slot * 2] = itemId; c[slot * 2 + 1] = count; ad.version++;
                writeSlotMeta(windowId, slot, pendingWriteMeta);
                recomputeAnvil(windowId);
            } else {
                int ps = 9 + (slot - 3);
                if (ps > 44) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId; data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
            return;
        }
        if (openBrewing.containsKey(windowId)) {
            ContainerStore.BrewingData bd = getBrewingData(windowId);
            if (bd == null) return;
            int[] c = bd.slots;
            if (slot >= 0 && slot < 5) {
                c[slot * 2] = itemId; c[slot * 2 + 1] = count; bd.version++;
                writeSlotMeta(windowId, slot, pendingWriteMeta);
            } else {
                int ps = 9 + (slot - 5);
                if (ps > 44) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId; data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
            return;
        }
        if (openHorses.containsKey(windowId)) {
            MobEntity hm = horseFor(windowId);
            if (hm == null) return;
            int cc = hm.horseContainerSlots();
            if (slot >= 0 && slot < cc) {
                hm.horseInv[slot * 2] = itemId;
                hm.horseInv[slot * 2 + 1] = count;
            } else {
                int ps = processorToPlayerSlot(windowId, slot, cc);
                if (ps < 0) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId; data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
            return;
        }
        if (openMerchants.containsKey(windowId)) {
            MerchantSession ms = openMerchants.get(windowId);
            if (ms == null) return;
            if (slot >= 0 && slot < 3) {
                ms.slots[slot * 2] = itemId;
                ms.slots[slot * 2 + 1] = count;
                ms.version++;
            } else {
                int ps = merchantToPlayerSlot(slot);
                if (ps < 0) return;
                writePlayerSlotMeta(ps, pendingWriteMeta);
                data.inventoryIds[ps] = itemId; data.inventoryCounts[ps] = count;
                sendSlotUpdateRaw(0, ps, itemId, count);
            }
        }
    }

    /** 原版堆叠上限（`items.json` stackSize）；纯函数 ⇒ 供 `/item` 校验数量用。 */
    public static int getMaxStackSize(int itemId) {
        if (itemId <= 0) return 0;
        // 原版堆叠上限 (items.json stackSize): 末影珍珠/箭 16, 桶/药水 1, 其余 64
        return BlockManager.getStackSize(itemId);
    }

    private void handleContainerClick(int windowId, int slot, int button) {
        if (slot < 0) return;

        if (openCraftingGrids.containsKey(windowId) && slot == 0) {
            handleCraftingResultClick(windowId, button);
            return;
        }

        if (windowId == 0 && slot == 0) {
            handlePlayerCraftingResultClick();
            return;
        }

        // 处理器结果槽: 取走结果必须消耗输入, 否则无限复制
        if (openAnvil.containsKey(windowId) && slot == 2) {
            takeProcessorResult(windowId, button);
            return;
        }
        if (openSmithing.containsKey(windowId) && slot == 3) { // #19 原版结果槽=3
            takeProcessorResult(windowId, button);
            return;
        }
        if (openStonecutters.containsKey(windowId) && slot == 1) {
            takeProcessorResult(windowId, button);
            return;
        }
        if (openGrindstones.containsKey(windowId) && slot == 2) {
            takeProcessorResult(windowId, button);
            return;
        }
        if (openMerchants.containsKey(windowId) && slot == 2) {   // ★ 原版结果槽 = 2
            executeTrade(windowId, button);
            return;
        }


        int[] slotItem = getSlotItem(windowId, slot);

        if (button == 0) {
            if (carriedItemCount <= 0) {
                if (slotItem[1] > 0) {
                    carriedItemId = slotItem[0];
                    carriedItemCount = slotItem[1];
                    loadCarriedFrom(readSlotMeta(windowId, slot));
                    setSlotItem(windowId, slot, 0, 0);
                    sendSlotUpdate(windowId, slot);
                    sendCarriedItem();
                }
            } else {
                if (slotItem[1] <= 0) {
                    ItemMeta cm = carriedSnapshot();
                    setSlotItemFull(windowId, slot, carriedItemId, carriedItemCount, cm);
                    clearCarriedMeta();
                    carriedItemId = 0;
                    carriedItemCount = 0;
                    sendSlotUpdate(windowId, slot);
                    sendCarriedItem();
                } else if (slotItem[0] == carriedItemId && getMaxStackSize(carriedItemId) > 1
                        && java.util.Objects.equals(readSlotMeta(windowId, slot), carriedSnapshot())) {
                    int max = getMaxStackSize(carriedItemId);
                    int canPlace = Math.min(max - slotItem[1], carriedItemCount);
                    if (canPlace > 0) {
                        ItemMeta cm = carriedSnapshot();
                        setSlotItemFull(windowId, slot, carriedItemId, slotItem[1] + canPlace, cm);
                        carriedItemCount -= canPlace;
                        if (carriedItemCount <= 0) {
                            carriedItemId = 0;
                            carriedItemCount = 0;
                            clearCarriedMeta();
                        }
                        sendSlotUpdate(windowId, slot);
                        sendCarriedItem();
                    }
                } else {
                    ItemMeta targetMeta = readSlotMeta(windowId, slot);
                    int curId = carriedItemId, curCnt = carriedItemCount;
                    setSlotItemFull(windowId, slot, curId, curCnt, carriedSnapshot());
                    loadCarriedFrom(targetMeta);
                    carriedItemId = slotItem[0];
                    carriedItemCount = slotItem[1];
                    sendSlotUpdate(windowId, slot);
                    sendCarriedItem();
                }
            }
        } else if (button == 1) {
            if (carriedItemCount <= 0) {
                if (slotItem[1] > 0) {
                    int half = (slotItem[1] + 1) / 2;
                    int remaining = slotItem[1] - half;
                    ItemMeta srcMeta = readSlotMeta(windowId, slot);
                    carriedItemId = slotItem[0];
                    carriedItemCount = half;
                    loadCarriedFrom(srcMeta);
                    if (remaining <= 0) {
                        setSlotItem(windowId, slot, 0, 0);
                    } else {
                        setSlotItemFull(windowId, slot, slotItem[0], remaining, srcMeta);
                    }
                    sendSlotUpdate(windowId, slot);
                    sendCarriedItem();
                }
            } else {
                ItemMeta cm = carriedSnapshot();
                if (slotItem[1] <= 0) {
                    setSlotItemFull(windowId, slot, carriedItemId, 1, cm);
                    carriedItemCount--;
                    if (carriedItemCount <= 0) {
                        carriedItemId = 0;
                        carriedItemCount = 0;
                        clearCarriedMeta();
                    }
                    sendSlotUpdate(windowId, slot);
                    sendCarriedItem();
                } else if (slotItem[0] == carriedItemId && getMaxStackSize(carriedItemId) > 1
                        && java.util.Objects.equals(readSlotMeta(windowId, slot), cm)) {
                    int max = getMaxStackSize(carriedItemId);
                    if (slotItem[1] < max) {
                        setSlotItemFull(windowId, slot, carriedItemId, slotItem[1] + 1, cm);
                        carriedItemCount--;
                        if (carriedItemCount <= 0) {
                            carriedItemId = 0;
                            carriedItemCount = 0;
                            clearCarriedMeta();
                        }
                        sendSlotUpdate(windowId, slot);
                        sendCarriedItem();
                    }
                } else {
                    // 原版(dhi.java:461-464): 光标与目标槽为不同物品或不可并堆时, 右键同样执行整堆交换
                    ItemMeta targetMeta = readSlotMeta(windowId, slot);
                    int curId = carriedItemId, curCnt = carriedItemCount;
                    setSlotItemFull(windowId, slot, curId, curCnt, cm);
                    loadCarriedFrom(targetMeta);
                    carriedItemId = slotItem[0];
                    carriedItemCount = slotItem[1];
                    sendSlotUpdate(windowId, slot);
                    sendCarriedItem();
                }
            }
        }
        if ((openCraftingGrids.containsKey(windowId) && slot >= 1 && slot <= 9)
                || (windowId == 0 && slot >= 1 && slot <= 4)) {
            updateCraftingResult(windowId);
        }
        // Bug39/40/41 诊断: 玩家 2x2 合成格的点击/放置/回显全链路日志(定位"归零"根因用)。
        // #1/#8: 移到 DEBUG_INTERACT 开关后 —— 这是**每次点击**都会走的路径，
        // 常开 println 会同步阻塞主线程，正是"合成有延迟/服务器停顿一下"的直接来源。
        if (DEBUG_INTERACT && windowId == 0 && slot >= 1 && slot <= 4) {
            System.out.println("[2x2诊断] click slot=" + slot + " button=" + button
                + " -> id=" + data.inventoryIds[slot] + " cnt=" + data.inventoryCounts[slot]
                + " carried=" + carriedItemId + "x" + carriedItemCount);
        }
    }

    /** 取走处理器结果槽(铁砧/锻造台/切石机/砂轮): 把输出放入光标并消耗输入, 防止复制。 */
    private void takeProcessorResult(int windowId, int button) {
        boolean isAnvil = openAnvil.containsKey(windowId);
        boolean isSmithing = openSmithing.containsKey(windowId);
        boolean isStonecutter = openStonecutters.containsKey(windowId);
        boolean isGrindstone = openGrindstones.containsKey(windowId);
        int resultSlot;
        if (isAnvil || isGrindstone) resultSlot = 2;
        else if (isSmithing) resultSlot = 3; // #19 锻造台结果槽=3
        else if (isStonecutter) resultSlot = 1;
        else return;
        int[] out = getSlotItem(windowId, resultSlot);
        if (out[1] <= 0) return;
        // Bug4/33: 必须在清结果槽之前读出组件(新语义下清槽会同时清组件)
        ItemMeta outMeta = readSlotMeta(windowId, resultSlot);
        // Bug36: 经验校验/扣费必须在 setSlotItem 之前完成 —— setSlotItem 会触发
        // recomputeAnvil 重算并覆盖 ad.cost; 且原实现从不校验经验不足, 生存模式可白拿。
        int anvilCost = 0;
        if (isAnvil) {
            ContainerStore.AnvilData adPre = getAnvilData(windowId);
            if (adPre != null) anvilCost = adPre.cost;
            if (anvilCost > 0 && gameMode == 0 && data.xpLevel < anvilCost) {
                sendFeedback("经验等级不足, 无法从铁砧取出(需要 " + anvilCost + " 级)", "red");
                return;
            }
        }
        if (carriedItemCount > 0 && carriedItemId != out[0]) return; // 光标物品不匹配, 不拿
        if (carriedItemCount > 0 && !outMeta.isEmpty()) return; // 带组件结果不能并入已有堆
        int max = getMaxStackSize(out[0]);
        int remaining = out[1];
        boolean mergedIntoCursor = false;
        if (carriedItemCount > 0) {
            int can = Math.min(max - carriedItemCount, remaining);
            if (can <= 0) return;
            carriedItemCount += can;
            remaining -= can;
            mergedIntoCursor = true;
        } else {
            carriedItemId = out[0];
            carriedItemCount = remaining;
            loadCarriedFrom(outMeta);
            remaining = 0;
        }
        setSlotItem(windowId, resultSlot, remaining > 0 ? out[0] : 0, remaining);
        sendSlotUpdate(windowId, resultSlot);

        if (isAnvil) {
            ContainerStore.AnvilData ad = getAnvilData(windowId);
            if (ad != null) {
                if (anvilCost > 0 && !mergedIntoCursor && gameMode == 0) spendXpLevels(anvilCost);
                // 合并后的附魔/改名/耐久/药水已在上面经 outMeta 转移到光标
                ad.leftEnchants.clear();
                ad.rightEnchants.clear();
                ad.leftDamage = 0;
                ad.rightDamage = 0;
                ad.outDamage = 0;
                ad.outPotion = null;
                ad.leftPotion = null;
                ad.rightPotion = null;
                ad.outName = null;
                ad.outId = 0;
                ad.outCount = 0;
                ad.leftName = null;
                ad.rightName = null;
                // 书页字段一并清空(否则下一次放入别的书会残留上一本的页)
                ad.leftPages = null; ad.rightPages = null; ad.outPages = null;
                ad.leftBookTitle = null; ad.rightBookTitle = null; ad.outBookTitle = null;
                ad.leftBookAuthor = null; ad.rightBookAuthor = null; ad.outBookAuthor = null;
                ad.rename = "";
                ad.slots[0] = 0; ad.slots[1] = 0; ad.slots[2] = 0; ad.slots[3] = 0; ad.version++;
                recomputeAnvil(windowId);
            }
        } else if (isSmithing) {
            ContainerStore.SmithingData sd = getSmithingData(windowId);
            if (sd != null) {
                // #19 纹饰: 若为 trim 合成, 记录 trim 组件到光标物品(原版 DataComponents.TRIM)。
                // 注意 id 0 是合法值(amethyst/bolt), 哨兵为 -1。
                if (!mergedIntoCursor && sd.outTrimMaterial >= 0 && sd.outTrimPattern >= 0) {
                    carriedTrimMaterial = sd.outTrimMaterial;
                    carriedTrimPattern = sd.outTrimPattern;
                }
                // Bug45 修复: 原版每次锻造只消耗模板/基础/附加各 1 个, 剩余留在槽内;
                // 曾整槽清空 -> 放一组只出一件还吞掉整组。
                consumeOne(sd, 0);
                consumeOne(sd, 1);
                consumeOne(sd, 2);
                sd.version++;
                recomputeSmithing(windowId);
            }
        } else if (isStonecutter) {
            ContainerStore.StonecutterData sd = getStonecutterData(windowId);
            if (sd != null) {
                // 切石机产物必为干净物品: 显式清空光标残留组件
                if (!mergedIntoCursor) clearCarriedMeta();
                if (sd.slots[1] > 0) sd.slots[1]--;
                if (sd.slots[1] <= 0) { sd.slots[0] = 0; sd.slots[1] = 0; writeContMeta(sd.meta, 0, null); }
                writeContMeta(sd.meta, 1, null);
                sd.version++;
                recomputeStonecutter(windowId);
            }
        } else if (isGrindstone) {
            ContainerStore.GrindstoneData gd = getGrindstoneData(windowId);
            if (gd != null) {
                // 磨石结果必为去附魔/去改名的干净物品: 显式清空光标元数据,
                // 防止上一操作残留的附魔被错误带到结果上。
                if (!mergedIntoCursor) clearCarriedMeta();
                if (gd.slots[1] > 0) gd.slots[1]--;
                if (gd.slots[1] <= 0) { gd.slots[0] = 0; gd.slots[1] = 0; writeContMeta(gd.meta, 0, null); }
                if (gd.slots[3] > 0) gd.slots[3]--;
                if (gd.slots[3] <= 0) { gd.slots[2] = 0; gd.slots[3] = 0; writeContMeta(gd.meta, 1, null); }
                writeContMeta(gd.meta, 2, null);
                gd.version++;
                recomputeGrindstone(windowId);
            }
        }
        sendCarriedItem();
    }

    /** Bug45: 锻造台输入槽消耗 1 个, 耗尽才清槽(组件随槽清空)。 */
    private static void consumeOne(ContainerStore.SmithingData sd, int slot) {
        int cnt = sd.slots[slot * 2 + 1];
        if (cnt <= 0) return;
        cnt--;
        sd.slots[slot * 2 + 1] = cnt;
        if (cnt <= 0) {
            sd.slots[slot * 2] = 0;
            writeContMeta(sd.meta, slot, null);
        }
    }

    private void placeOneItem(int windowId, int slot) {
        int[] slotItem = getSlotItem(windowId, slot);
        boolean placed = false;
        if (slotItem[1] <= 0) {
            boolean lastOne = carriedItemCount == 1;
            setSlotItemFull(windowId, slot, carriedItemId, 1, lastOne ? carriedSnapshot() : ItemMeta.EMPTY);
            if (lastOne) clearCarriedMeta();
            carriedItemCount--;
            if (carriedItemCount <= 0) { carriedItemId = 0; carriedItemCount = 0; }
            sendSlotUpdate(windowId, slot);
            sendCarriedItem();
            placed = true;
        } else if (slotItem[0] == carriedItemId && slotItem[1] < getMaxStackSize(carriedItemId)
                && readSlotMeta(windowId, slot).isEmpty() && carriedSnapshot().isEmpty()) {
            setSlotItemFull(windowId, slot, carriedItemId, slotItem[1] + 1, ItemMeta.EMPTY);
            carriedItemCount--;
            if (carriedItemCount <= 0) { carriedItemId = 0; carriedItemCount = 0; }
            sendSlotUpdate(windowId, slot);
            sendCarriedItem();
            placed = true;
        }
        if (placed && (windowId == 0 || openCraftingGrids.containsKey(windowId))
                && slot != 0) {
            updateCraftingResult(windowId);
        }
    }

    /** 数字键交换等: 把点击槽与玩家快捷栏槽 button(0-8) 互换; button==40 表示副手。 */
    private void handleSwapClick(int windowId, int slot, int button) {
        if (button == 40) {
            // 副手键(F): 与副手(槽 45)交换; 无悬停槽时与当前选中快捷栏交换
            int other = (slot < 0) ? 36 + heldItemSlot : slot;
            if ((windowId == 0 && (other < 0 || other >= 46)) || (windowId != 0 && slot < 0)) return;
            int[] a = getSlotItem(windowId, other);
            ItemMeta ma = readSlotMeta(windowId, other);
            int[] b = getSlotItem(0, 45);
            ItemMeta mb = readSlotMeta(0, 45);
            setSlotItemFull(windowId, other, b[0], b[1], mb);
            setSlotItemFull(0, 45, a[0], a[1], ma);
            sendSlotUpdate(windowId, other);
            sendSlotUpdate(0, 45);
            return;
        }
        if (button < 0 || button > 8 || slot < 0) return;
        int[] a = getSlotItem(windowId, slot);
        ItemMeta ma = readSlotMeta(windowId, slot);
        // 数字键 1-9 对应快捷栏槽 36-44 (0-8 是合成格, 不是快捷栏)
        int[] b = getSlotItem(0, 36 + button);
        ItemMeta mb = readSlotMeta(0, 36 + button);
        setSlotItemFull(windowId, slot, b[0], b[1], mb);
        setSlotItemFull(0, 36 + button, a[0], a[1], ma);
        sendSlotUpdate(windowId, slot);
        sendSlotUpdate(0, 36 + button);
    }

    /** 创造模式克隆: 把点击槽物品完整复制到光标(含组件, 不消耗原物品)。 */
    private void handleCloneClick(int windowId, int slot) {
        if (gameMode != 1 || slot < 0) return;
        int[] item = getSlotItem(windowId, slot);
        if (item[1] <= 0) return;
        carriedItemId = item[0];
        // Bug36: 创造中键按原版复制满组(原复制当前数量 -> 1 个物品中键只得 1 个)
        carriedItemCount = getMaxStackSize(item[0]);
        loadCarriedFrom(readSlotMeta(windowId, slot));
        sendCarriedItem();
    }

    /** Q 键丢出: 从点击槽丢 1(button==0) 或全堆(button==1)。带组件物品整组丢(原版堆叠为 1)。 */
    private void handleThrowClick(int windowId, int slot, int button) {
        if (slot < 0) return;
        int[] item = getSlotItem(windowId, slot);
        if (item[1] <= 0) return;
        ItemMeta m = readSlotMeta(windowId, slot);
        int drop = (button == 1 || !m.isEmpty()) ? item[1] : Math.min(1, item[1]);
        dropItemInFront(item[0], drop, m);
        int remain = item[1] - drop;
        setSlotItem(windowId, slot, remain > 0 ? item[0] : 0, remain);
        sendSlotUpdate(windowId, slot);
    }

    /** 双击收集: 把窗口内同类物品收到光标(不越堆叠上限)。 */
    private int windowTotalSlotLimit(int windowId) {
        if (windowId == 0) return 46;
        if (openChestPartners.containsKey(windowId)) return 90;
        if (openChests.containsKey(windowId) || openEnderChests.containsKey(windowId)) return 63;
        if (openCraftingGrids.containsKey(windowId)) return 46;
        int proc = processorContainerCount(windowId);
        if (proc > 0) return proc + 36;
        if (openFurnaces.containsKey(windowId)) return 39;
        if (openHoppers.containsKey(windowId)) return 41;
        if (openDispensers.containsKey(windowId)) return 45;
        return 64;
    }

    private boolean isDragForbiddenSlot(int windowId, int s) {
        if (s < 0) return true;
        if (s == 0 && (windowId == 0 || openCraftingGrids.containsKey(windowId))) return true;
        if (openAnvil.containsKey(windowId) && s == 2) return true;
        if (openSmithing.containsKey(windowId) && s == 3) return true;
        if (openStonecutters.containsKey(windowId) && s == 1) return true;
        if (openGrindstones.containsKey(windowId) && s == 2) return true;
        if (openMerchants.containsKey(windowId) && s == 2) return true;
        return false;
    }

    private void handleDoubleClickCollect(int windowId) {
        if (carriedItemCount <= 0 || carriedItemId <= 0) return;
        int max = getMaxStackSize(carriedItemId);
        if (max <= 1) return;
        ItemMeta cm = carriedSnapshot();
        int limit = windowTotalSlotLimit(windowId);
        for (int i = 0; i < limit && carriedItemCount < max; i++) {
            if (isDragForbiddenSlot(windowId, i)) continue;
            int[] si;
            try {
                si = getSlotItem(windowId, i);
            } catch (Exception e) {
                continue;
            }
            if (si[1] > 0 && si[0] == carriedItemId && java.util.Objects.equals(readSlotMeta(windowId, i), cm)) {
                int can = Math.min(max - carriedItemCount, si[1]);
                carriedItemCount += can;
                int remain = si[1] - can;
                if (remain > 0) setSlotItemFull(windowId, i, si[0], remain, cm);
                else setSlotItem(windowId, i, 0, 0);
                sendSlotUpdate(windowId, i);
            }
        }
        sendCarriedItem();
    }

    /** 拖拽合成(QUICK_CRAFT): 收集经过的槽, 结束时分配光标物品。 */
    private final java.util.Set<Integer> dragSlots = new java.util.LinkedHashSet<>();
    private void handleDragClick(int windowId, int slot, int button) {
        // button: 0=左开始 1=左添加 2=左结束 4=右开始 5=右添加 6=右结束
        //         8=中开始 9=中添加 10=中结束 (创造模式满组铺放)
        if (button == 0 || button == 4 || button == 8) {
            dragSlots.clear();
        } else if (button == 1 || button == 5 || button == 9) {
            if (slot >= 0 && !isDragForbiddenSlot(windowId, slot)) dragSlots.add(slot);
        } else if (button == 2 || button == 6 || button == 10) {
            if (carriedItemCount <= 0) { dragSlots.clear(); return; }
            int total = dragSlots.size();
            if (total == 0) { dragSlots.clear(); return; }
            // 原版 AbstractContainerMenu (dhi.java:377-382): 仅滑过 1 格的左右拖拽等同单击
            if (total == 1 && (button == 2 || button == 6)) {
                int singleSlot = dragSlots.iterator().next();
                dragSlots.clear();
                handleContainerClick(windowId, singleSlot, button == 2 ? 0 : 1);
                return;
            }
            ItemMeta dragMeta = carriedSnapshot();
            int max = getMaxStackSize(carriedItemId);
            if (button == 10) {
                // 创造模式中键拖拽(dragType=2): 每个格补满到 maxStackSize, 光标不消耗
                if (gameMode == 1) {
                    for (int s : dragSlots) {
                        int[] si = getSlotItem(windowId, s);
                        if (si[1] <= 0 || (si[0] == carriedItemId && max > 1
                                && java.util.Objects.equals(readSlotMeta(windowId, s), dragMeta))) {
                            setSlotItemFull(windowId, s, carriedItemId, max, dragMeta);
                            sendSlotUpdate(windowId, s);
                        }
                    }
                }
            } else if (button == 2) {
                // 原版左拖均分(dhi.java:388-398): 每格拿 per, 不足按顺序填, 组件随每个放入物品复制
                int per = Math.max(1, carriedItemCount / total);
                int left = carriedItemCount;
                for (int s : dragSlots) {
                    if (left <= 0) break;
                    int[] si = getSlotItem(windowId, s);
                    if (si[1] <= 0) {
                        int give = Math.min(Math.min(per, max), left);
                        if (give > 0) {
                            setSlotItemFull(windowId, s, carriedItemId, give, dragMeta);
                            left -= give;
                            sendSlotUpdate(windowId, s);
                        }
                    } else if (si[0] == carriedItemId && max > 1
                            && java.util.Objects.equals(readSlotMeta(windowId, s), dragMeta)) {
                        int give = Math.min(Math.min(per, max - si[1]), left);
                        if (give > 0) {
                            setSlotItemFull(windowId, s, carriedItemId, si[1] + give, dragMeta);
                            left -= give;
                            sendSlotUpdate(windowId, s);
                        }
                    }
                }
                carriedItemCount = left;
            } else {
                for (int s : dragSlots) {
                    if (carriedItemCount <= 0) break;
                    int[] si = getSlotItem(windowId, s);
                    if (si[1] <= 0) {
                        setSlotItemFull(windowId, s, carriedItemId, 1, dragMeta);
                        carriedItemCount--;
                        sendSlotUpdate(windowId, s);
                    } else if (si[0] == carriedItemId && si[1] < max && max > 1
                            && java.util.Objects.equals(readSlotMeta(windowId, s), dragMeta)) {
                        setSlotItemFull(windowId, s, carriedItemId, si[1] + 1, dragMeta);
                        carriedItemCount--;
                        sendSlotUpdate(windowId, s);
                    }
                }
            }
            if (carriedItemCount <= 0) { carriedItemId = 0; carriedItemCount = 0; clearCarriedMeta(); }
            sendCarriedItem();
            dragSlots.clear();
            // 拖拽放入合成格后刷新结果预览
            if (windowId == 0 || openCraftingGrids.containsKey(windowId)) {
                updateCraftingResult(windowId);
            }
        }
    }

    private void handleShiftClick(int windowId, int slot) {
        var pluginShift = openPluginMenus.get(windowId);
        if (pluginShift != null) {
            int size = pluginShift.getSize();
            if (slot >= 0 && slot < size) {
                // 菜单 → 玩家背包(入包失败部分掉落脚前, 不丢物品)
                int itemId = pluginShift.slotId(slot);
                int count = pluginShift.slotCount(slot);
                if (itemId > 0 && count > 0) {
                    com.CharunCore.server.plugin.api.ItemMeta pm = pluginShift.slotMeta(slot);
                    returnSlotToPlayer(itemId, count, toInternalMeta(pm));
                    pluginShift.clearSlotRaw(slot);
                }
            } else {
                // 玩家背包 → 菜单第一个空位
                int ps = pluginMenuPlayerSlot(pluginShift, slot);
                if (ps >= 0 && ps < 46 && data.inventoryIds[ps] > 0 && data.inventoryCounts[ps] > 0) {
                    int itemId = data.inventoryIds[ps];
                    int count = data.inventoryCounts[ps];
                    int target = pluginShift.firstEmpty();
                    if (target >= 0) {
                        ItemMeta sm = playerSlotMeta(ps);
                        pluginShift.writeSlotRaw(target, itemId, count, fromInternalMeta(sm));
                        data.inventoryIds[ps] = 0;
                        data.inventoryCounts[ps] = 0;
                        writePlayerSlotMeta(ps, null);
                        sendSlotUpdateRaw(0, ps, 0, 0);
                    }
                }
            }
            sendPluginMenuContent(windowId, pluginShift);
            return;
        }
        if (openCraftingGrids.containsKey(windowId) && slot == 0) {
            craftAllFromResult(windowId);
            return;
        }
        if (windowId == 0 && slot == 0) {
            craftAllFromPlayerGrid();
            return;
        }
        // #7 修复: 处理器结果槽 shift 点击必须走 takeProcessorResult(消耗输入), 否则直接移走
        // 结果槽物品而不扣输入 -> 无限刷物品(铁砧/锻造台/切石机/砂轮/磨石)。
        if (openAnvil.containsKey(windowId) && slot == 2) { takeProcessorResult(windowId, 0); return; }
        if (openSmithing.containsKey(windowId) && slot == 3) { takeProcessorResult(windowId, 0); return; }
        if (openStonecutters.containsKey(windowId) && slot == 1) { takeProcessorResult(windowId, 0); return; }
        if (openGrindstones.containsKey(windowId) && slot == 2) { takeProcessorResult(windowId, 0); return; }
        if (openMerchants.containsKey(windowId) && slot == 2) {   // ★ 原版结果槽 = 2
            // 快捷栏(shift)点击结果槽 = 重复交易直至背包满或次数用尽
            if (carriedItemCount <= 0) {
                int guard = 0;
                while (guard++ < 64 && executeTrade(windowId, 0)) { /* 循环至无法成交 */ }
            }
            return;
        }
        int[] item = getSlotItem(windowId, slot);
        if (item[1] <= 0) return;
        ItemMeta srcMeta = readSlotMeta(windowId, slot);

        if (windowId == 0) {
            // 原版: 快捷栏 <-> 主背包 双向
            int rangeStart = slot >= 36 ? 9 : 36;
            int rangeEnd = slot >= 36 ? 35 : 44;
            shiftMoveSlots(windowId, slot, item, srcMeta, rangeStart, rangeEnd, null);
        } else {
            // 容器区 <-> 玩家区 双向搬运; 目标区间按窗口类型区分。
            int containerCount;           // 容器槽总数(0..containerCount-1)
            int[] forbidden = null;       // 结果槽不可作为目标
            if (openChests.containsKey(windowId) || openEnderChests.containsKey(windowId)) {
                containerCount = openChestPartners.containsKey(windowId) ? 54 : 27;
            } else if (openCraftingGrids.containsKey(windowId)) {
                // 工作台布局: 0=结果, 1-9=网格, 10-45=玩家区
                if (slot >= 1 && slot <= 9) {
                    shiftMoveSlots(windowId, slot, item, srcMeta, 10, 45, new int[]{0});
                } else {
                    shiftMoveSlots(windowId, slot, item, srcMeta, 1, 9, new int[]{0});
                }
                return;
            } else if (openFurnaces.containsKey(windowId)) {
                containerCount = 3;
            } else if (openHoppers.containsKey(windowId)) {
                containerCount = 5;
            } else if (openDispensers.containsKey(windowId)) {
                containerCount = 9;
            } else if (openStonecutters.containsKey(windowId)) {
                containerCount = 2; forbidden = new int[]{1};
            } else if (openGrindstones.containsKey(windowId)) {
                containerCount = 3; forbidden = new int[]{2};
            } else if (openSmithing.containsKey(windowId)) {
                containerCount = 4; forbidden = new int[]{3};
            } else if (openEnchanting.containsKey(windowId)) {
                containerCount = 2;
            } else if (openBeacons.containsKey(windowId)) {
                containerCount = 1;
            } else if (openAnvil.containsKey(windowId)) {
                containerCount = 3; forbidden = new int[]{2};
            } else if (openBrewing.containsKey(windowId)) {
                containerCount = 5;
            } else if (openHorses.containsKey(windowId)) {
                MobEntity hm = horseFor(windowId);
                containerCount = hm == null ? 2 : hm.horseContainerSlots();
                forbidden = new int[]{0, 1};      // 鞍/甲槽不作为 shift 目的地
            } else if (openMerchants.containsKey(windowId)) {
                // ★ 结果槽是 2（槽位顺序修正后），不是 0
                containerCount = 3; forbidden = new int[]{2};
            } else {
                return;
            }
            if (slot < containerCount) {
                // 熔炉: 从容器区进背包; 从背包区进熔炉需按物品选输入/燃料槽(下方处理)
                shiftMoveSlots(windowId, slot, item, srcMeta, containerCount, containerCount + 35, forbidden);
            } else {
                if (openFurnaces.containsKey(windowId)) {
                    String fn = BlockManager.itemIdToName(item[0]);
                    boolean isFuel = fn != null && SmeltingSystem.getFuelBurnTime(fn) > 0;
                    int target = isFuel ? 1 : 0;
                    shiftMoveSlots(windowId, slot, item, srcMeta, target, target, forbidden);
                } else {
                    shiftMoveSlots(windowId, slot, item, srcMeta, 0, containerCount - 1, forbidden);
                }
            }
        }
    }

    /** shift 移动核心: 优先并入同 id 同组件未满堆(可连续拆分跨多格), 剩余再放空槽。 */
    private void shiftMoveSlots(int windowId, int src, int[] item, ItemMeta srcMeta,
                                int start, int end, int[] forbiddenTargets) {
        int remaining = item[1];
        int max = getMaxStackSize(item[0]);
        if (max > 1) {
            for (int i = start; i <= end && remaining > 0; i++) {
                if (i == src || isForbiddenTarget(forbiddenTargets, i)) continue;
                int[] t = getSlotItem(windowId, i);
                if (t[0] == item[0] && t[1] > 0 && t[1] < max
                        && java.util.Objects.equals(readSlotMeta(windowId, i), srcMeta)) {
                    int can = Math.min(max - t[1], remaining);
                    setSlotItemFull(windowId, i, item[0], t[1] + can, srcMeta);
                    remaining -= can;
                    if (remaining > 0) setSlotItemFull(windowId, src, item[0], remaining, srcMeta);
                    else setSlotItem(windowId, src, 0, 0);
                    sendSlotUpdate(windowId, src);
                    sendSlotUpdate(windowId, i);
                }
            }
        }
        for (int i = start; i <= end && remaining > 0; i++) {
            if (i == src || isForbiddenTarget(forbiddenTargets, i)) continue;
            int[] t = getSlotItem(windowId, i);
            if (t[1] <= 0) {
                int put = Math.min(max > 0 ? max : remaining, remaining);
                setSlotItemFull(windowId, i, item[0], put, srcMeta);
                remaining -= put;
                if (remaining > 0) setSlotItemFull(windowId, src, item[0], remaining, srcMeta);
                else setSlotItem(windowId, src, 0, 0);
                sendSlotUpdate(windowId, src);
                sendSlotUpdate(windowId, i);
            }
        }
    }

    private static boolean isForbiddenTarget(int[] arr, int v) {
        if (arr == null) return false;
        for (int x : arr) if (x == v) return true;
        return false;
    }

    private void updateCraftingResult(int windowId) {
        String[] grid;
        if (windowId == 0) {
            grid = getPlayerCraftingGrid3x3();
        } else if (openCraftingGrids.containsKey(windowId)) {
            grid = openCraftingGrids.get(windowId);
        } else {
            return;
        }
        RecipeRegistry.Recipe result =
            CraftingSystem.matchRecipe(grid);
        if (result != null) {
            int itemId = result.resultItemId;
            sendSlotUpdateRaw(windowId, 0, itemId, result.resultCount);
        } else {
            sendSlotUpdateRaw(windowId, 0, 0, 0);
        }
    }

    private void handleCraftingResultClick(int windowId, int button) {
        if (!openCraftingGrids.containsKey(windowId)) return;
        String[] grid = openCraftingGrids.get(windowId);
        RecipeRegistry.Recipe result =
            CraftingSystem.matchRecipe(grid);
        if (result == null) return;

        int resultItemId = result.resultItemId;
        if (resultItemId <= 0) return;
        String craftedName = BlockManager.itemIdToName(resultItemId);
        AdvancementManager.onCraftItem(this, craftedName, result.key);
        StatisticsManager.add(this, "crafted", craftedName, result.resultCount);

        if (carriedItemCount <= 0) {
            carriedItemId = resultItemId;
            carriedItemCount = result.resultCount;
            consumeCraftingGrid(windowId, grid);
            sendCarriedItem();
            for (int i = 1; i <= 9; i++) sendSlotUpdate(windowId, i);
            updateCraftingResult(windowId);
        } else if (carriedItemId == resultItemId) {
            int max = getMaxStackSize(resultItemId);
            if (carriedItemCount + result.resultCount <= max) {
                carriedItemCount += result.resultCount;
                consumeCraftingGrid(windowId, grid);
                sendCarriedItem();
                for (int i = 1; i <= 9; i++) sendSlotUpdate(windowId, i);
                updateCraftingResult(windowId);
            }
        }
    }

    /** Shift 点击结果槽: 反复合成直到原料耗尽或背包放不下 */
    private void craftAllFromResult(int windowId) {
        String[] grid = openCraftingGrids.get(windowId);
        if (grid == null) return;
        boolean any = false;
        for (int guard = 0; guard < 512; guard++) {
            RecipeRegistry.Recipe r =
                CraftingSystem.matchRecipe(grid);
            if (r == null) break;
            int rid = r.resultItemId;
            if (rid <= 0 || !hasInventorySpace(rid, r.resultCount)) break;
            giveItem(rid, r.resultCount);
            consumeCraftingGrid(windowId, grid);
            any = true;
        }
        if (!any) return;
        for (int i = 1; i <= 9; i++) sendSlotUpdate(windowId, i);
        for (int s = 10; s <= 45; s++) sendSlotUpdate(windowId, s);
        updateCraftingResult(windowId);
    }

    private boolean hasInventorySpace(int itemId, int count) {
        int max = getMaxStackSize(itemId);
        if (max <= 0) max = 64;
        for (int i : PICKUP_SLOT_ORDER) {
            if (data.inventoryIds[i] == 0 || data.inventoryCounts[i] == 0) return true;
            if (data.inventoryIds[i] == itemId && data.inventoryCounts[i] + count <= max) return true;
        }
        return false;
    }

    /** 在背包(槽9-44)找配方单元匹配的物品：cell 是 tag 时按 tag 全集匹配（防只认代表物品而失败）。 */
    private int findCraftingSrc(String cell) {
        java.util.Set<String> tagItems = CraftingSystem.getTagItems(cell);
        for (int s = 9; s <= 44; s++) {
            if (data.inventoryIds[s] <= 0 || data.inventoryCounts[s] <= 0) continue;
            String name = BlockManager.itemIdToName(data.inventoryIds[s]);
            if (name == null) continue;
            if (tagItems != null) { if (tagItems.contains(name)) return s; }
            else if (cell.equals(name)) return s;
        }
        return -1;
    }

    /**
     * 配方书一个产物只显示一个条目, 但原版常有多个同产物配方(白桦木板也能合木棍/工作台)。
     * 曾只登记第一个变体 -> 玩家背包里是别的木材时点选静默无效, 这里改为按实际材料挑可做的变体。
     */
    private RecipeRegistry.Recipe pickCraftableVariant(RecipeRegistry.Recipe representative,
                                                       boolean require2x2) {
        if (representative == null) return null;
        for (RecipeRegistry.Recipe r : RecipeRegistry.byResult(representative.resultItemId)) {
            if (require2x2 && !r.fits2x2()) continue;
            if (canSupplyFromInventory(r)) return r;
        }
        return representative;
    }

    /** 配方每种原料的需求量是否都能从背包(9..44)取到。 */
    private boolean canSupplyFromInventory(RecipeRegistry.Recipe r) {
        java.util.Map<Integer, Integer> need = new java.util.HashMap<>();
        for (int gi = 0; gi < 9; gi++) {
            if (r.grid[gi] > 0) need.merge(r.grid[gi], 1, Integer::sum);
        }
        if (need.isEmpty()) return false;
        java.util.Map<Integer, Integer> have = new java.util.HashMap<>();
        for (int s = 9; s <= 44; s++) {
            if (data.inventoryIds[s] > 0 && data.inventoryCounts[s] > 0) {
                have.merge(data.inventoryIds[s], data.inventoryCounts[s], Integer::sum);
            }
        }
        for (var e : need.entrySet()) {
            if (have.getOrDefault(e.getKey(), 0) < e.getValue()) return false;
        }
        return true;
    }

    /** 新配方引擎: 按 itemId 精确找背包槽 */
    private int findCraftingSrcById(int itemId) {
        if (itemId <= 0) return -1;
        for (int s = 9; s <= 44; s++) {
            if (data.inventoryIds[s] == itemId && data.inventoryCounts[s] > 0) return s;
        }
        return -1;
    }

    /** 合成消耗 milk_bucket/bowl 时返还空桶/碗（原版行为，曾丢失副产品） */
    private void refundByproduct(String consumedName, int consume) {
        if (consumedName == null || consume <= 0) return;
        if (consumedName.equals("milk_bucket")) {
            int bid = BlockManager.getItemIdByName("bucket");
            if (bid > 0) giveItem(bid, consume);
        } else if (consumedName.equals("bowl")) {
            int bid = BlockManager.getItemIdByName("bowl");
            if (bid > 0) giveItem(bid, consume);
        }
    }

    /** 合成一次只消耗配方所需的一格 1 个, 多余摆放的格子不扣(原版行为, 防误扣背包) */
    private void consumeCraftingGrid(int windowId, String[] grid) {
        RecipeRegistry.Recipe recipe =
            CraftingSystem.matchRecipe(grid);
        int[] map = CraftingSystem.consumeMap(recipe, grid);
        int[] counts = craftingCounts(windowId);
        for (int i = 0; i < 9; i++) {
            int consume = (map != null) ? map[i] : (grid[i] != null ? 1 : 0);
            if (consume <= 0) continue;
            refundByproduct(grid[i], consume); // 桶/碗返还
            int have = (counts[i] <= 0 ? 1 : counts[i]);
            int left = have - consume;
            if (left <= 0) {
                grid[i] = null;
                counts[i] = 0;
            } else {
                counts[i] = left;
            }
        }
    }

    private String getPlayerCraftingItemName(int slot) {
        int id = data.inventoryIds[slot];
        return id > 0 ? BlockManager.itemIdToName(id) : null;
    }

    private String[] getPlayerCraftingGrid3x3() {
        String[] grid = new String[9];
        grid[0] = getPlayerCraftingItemName(1);
        grid[1] = getPlayerCraftingItemName(2);
        grid[3] = getPlayerCraftingItemName(3);
        grid[4] = getPlayerCraftingItemName(4);
        return grid;
    }

    /** 玩家背包 2×2 合成格: shift 点击结果槽 → 反复合成直到原料耗尽或背包放不下。 */
    private void craftAllFromPlayerGrid() {
        boolean any = false;
        int craftedId = 0;
        for (int guard = 0; guard < 512; guard++) {
            String[] grid = getPlayerCraftingGrid3x3();
            RecipeRegistry.Recipe r =
                CraftingSystem.matchRecipe(grid);
            if (r == null) break;
            if (r.resultItemId <= 0 || !hasInventorySpace(r.resultItemId, r.resultCount)) break;
            giveItem(r.resultItemId, r.resultCount);
            consumePlayerCraftingGrid();
            craftedId = r.resultItemId;
            any = true;
        }
        if (any) {
            AdvancementManager.onCraftItem(this,
                BlockManager.itemIdToName(craftedId));
            for (int i = 1; i <= 4; i++) sendSlotUpdate(0, i);
            updateCraftingResult(0);
            sendCarriedItem();
        }
    }

    private void handlePlayerCraftingResultClick() {
        String[] grid = getPlayerCraftingGrid3x3();
        RecipeRegistry.Recipe result =
            CraftingSystem.matchRecipe(grid);
        if (result == null) return;
        int resultItemId = result.resultItemId;
        if (resultItemId <= 0) return;
        String craftedName = BlockManager.itemIdToName(resultItemId);
        AdvancementManager.onCraftItem(this, craftedName, result.key);
        StatisticsManager.add(this, "crafted", craftedName, result.resultCount);
        if (carriedItemCount <= 0) {
            carriedItemId = resultItemId;
            carriedItemCount = result.resultCount;
            consumePlayerCraftingGrid();
            sendCarriedItem();
            sendSlotUpdate(0, 1); sendSlotUpdate(0, 2);
            sendSlotUpdate(0, 3); sendSlotUpdate(0, 4);
            updateCraftingResult(0);
        } else if (carriedItemId == resultItemId) {
            int max = getMaxStackSize(resultItemId);
            if (carriedItemCount + result.resultCount <= max) {
                carriedItemCount += result.resultCount;
                consumePlayerCraftingGrid();
                sendCarriedItem();
                sendSlotUpdate(0, 1); sendSlotUpdate(0, 2);
                sendSlotUpdate(0, 3); sendSlotUpdate(0, 4);
                updateCraftingResult(0);
            }
        }
    }

    private void consumePlayerCraftingGrid() {
        String[] grid = getPlayerCraftingGrid3x3();
        RecipeRegistry.Recipe recipe =
            CraftingSystem.matchRecipe(grid);
        int[] map = CraftingSystem.consumeMap(recipe, grid);
        // 2×2 网格对应 inventory 槽 1,2,3,4（即 grid 的 0,1,3,4）
        int[] gridToInv = new int[]{1, 2, -1, 3, 4, -1, -1, -1, -1};
        for (int i = 0; i < 9; i++) {
            int consume = (map != null) ? map[i] : (grid[i] != null ? 1 : 0);
            if (consume <= 0) continue;
            refundByproduct(grid[i], consume); // 桶/碗返还
            int inv = gridToInv[i];
            if (inv < 0) continue;
            int have = data.inventoryCounts[inv];
            int left = have - consume;
            if (left <= 0) {
                data.inventoryIds[inv] = 0;
                data.inventoryCounts[inv] = 0;
            } else {
                data.inventoryCounts[inv] = left;
            }
        }
    }

    /**
     * 扫描玩家碰撞箱(AABB)覆盖范围内的传送门方块。
     * 玩家碰撞箱: x/z 各 ±0.3, y 从脚到头(~1.8)。
     * 站在传送门内时中心列是空气, 传送门方块在侧列, 故必须扫整圈。
     */
    private String scanPortalBlock() {
        int minX = (int) Math.floor(x - 0.3), maxX = (int) Math.floor(x + 0.3);
        int minZ = (int) Math.floor(z - 0.3), maxZ = (int) Math.floor(z + 0.3);
        int minY = (int) Math.floor(y) - 1, maxY = (int) Math.floor(y + 1.8); // 下探 1 格以覆盖"站在门上"的返回门
        for (int bx = minX; bx <= maxX; bx++) {
            for (int bz = minZ; bz <= maxZ; bz++) {
                for (int by = minY; by <= maxY; by++) {
                    String n = BlockStateHelper.getName(
                        WorldManager.getBlockState(this.currentDim, bx, by, bz));
                    if (n != null && (n.equals("nether_portal") || n.equals("end_portal")
                            || n.equals("end_gateway"))) {
                        return n;
                    }
                }
            }
        }
        return null;
    }

    /**
     * #5：返回玩家所在 {@code end_gateway} 方块的坐标（用于读它的 BE）。
     *
     * <p>原版折跃门的落点由方块实体决定（{@code ExitPortal} + {@code ExactTeleport}），
     * 而不是"随机外岛"。{@code end_gateway_return}（exact=true / exit=[100,50,0]）就是
     * 末地外岛回主岛的那扇门 —— 不读 BE 就只能随机扔，玩家回不到主岛。
     */
    private int[] scanPortalBlockPos() {
        int minX = (int) Math.floor(x - 0.3), maxX = (int) Math.floor(x + 0.3);
        int minZ = (int) Math.floor(z - 0.3), maxZ = (int) Math.floor(z + 0.3);
        int minY = (int) Math.floor(y) - 1, maxY = (int) Math.floor(y + 1.8);
        for (int bx = minX; bx <= maxX; bx++) {
            for (int bz = minZ; bz <= maxZ; bz++) {
                for (int by = minY; by <= maxY; by++) {
                    String n = BlockStateHelper.getName(
                        WorldManager.getBlockState(this.currentDim, bx, by, bz));
                    if ("end_gateway".equals(n)) return new int[]{bx, by, bz};
                }
            }
        }
        return null;
    }

    /** #26: tickPortalState 的返回值 —— 本 tick 不需要传送。 */
    static final int PORTAL_ACTION_NONE = 0;
    /** #26: 触发末地折跃门（瞬时传送，用负计时器冷却）。 */
    static final int PORTAL_ACTION_GATEWAY = 1;
    /** #26: 触发下界门 ↔ 主世界传送。 */
    static final int PORTAL_ACTION_NETHER = 2;
    /** #26: 走出末地出口传送门 → 播终末 Credits。 */
    static final int PORTAL_ACTION_END_CREDITS = 3;
    /** #26: 进入末地传送门 → 去末地。 */
    static final int PORTAL_ACTION_END = 4;

    /**
     * #26: 传送门状态机（每 tick 调用一次），返回本 tick 应执行的动作。
     *
     * <p>对齐原版 {@code PortalProcessor} 的语义：
     * <ul>
     *   <li>{@code nether_portal}/{@code end_portal}：站着不动累积 80 tick 才传送；</li>
     *   <li><b>传送后必须先离开传送门才能再次触发</b>（{@code portalArmed}）。
     *       这正是修复"进入传送门消失"的关键 —— 此前只靠 {@code portalTimer = -300}
     *       做 5 秒冷却，而目的地恰好把人放在门里，冷却一过倒计时立刻攒满 → 来回震荡。</li>
     *   <li>{@code end_gateway}：瞬时传送，用负计时器做冷却。</li>
     * </ul>
     *
     * <p>提取成独立方法是为了让无头测试能直接驱动真实判定逻辑，
     * 而不是在测试里复刻一份可能漂移的实现。
     */
    int tickPortalState(String portalName) {
        boolean inEndGateway = "end_gateway".equals(portalName);
        boolean inNetherPortal = "nether_portal".equals(portalName);
        boolean inEndPortal = "end_portal".equals(portalName);

        if (inEndGateway) {
            if (portalTimer >= 0) {
                portalTimer = -100;      // gateway 是瞬时传送, 用负计时器作冷却
                return PORTAL_ACTION_GATEWAY;
            }
            portalTimer++;
            return PORTAL_ACTION_NONE;
        }

        if (inNetherPortal || inEndPortal) {
            portalTimer++;
            if (portalTimer < 80) return PORTAL_ACTION_NONE;
            portalTimer = 0;
            // 传送后必须"先离开传送门"才能再次触发（对齐原版 PortalProcessor）。
            // 若不这样：目的地就在门里/门口，冷却一过就会反复传送 → 玩家消失。
            if (!portalArmed) {
                portalTimer = 79;        // 仍站在门里: 只重置倒计时, 不传送
                return PORTAL_ACTION_NONE;
            }
            portalArmed = false;
            if (inNetherPortal) return PORTAL_ACTION_NETHER;
            return this.currentDim == DimensionType.THE_END
                    ? PORTAL_ACTION_END_CREDITS : PORTAL_ACTION_END;
        }

        // 不在任何传送门里: 冷却回涨, 并重新武装
        if (portalTimer < 0) portalTimer++;
        else portalTimer = 0;
        portalArmed = true;
        return PORTAL_ACTION_NONE;
    }

    public void tickSurvival() {
        // Bug34: 传送确认超时重发（原版 updateAwaitingTeleport, 混淆名 u()）。
        // ★ 必须放在 isDead 判断之前：原版的 tickCount(q) 是全局单调递增的，
        //死亡期间同样推进；若在这里 return 之前不递增, 玩家死亡时超时重发会跟着停摆。
        clientTick++;
        updateAwaitingTeleport();

        if (isDead) return;

        // #6：睡觉中的每 tick 维护（天亮/怪物/床被破坏 → 唤醒；全员入睡 → 跳夜）
        if (sleeping) tickSleeping();

        // 【#199】折跃门落点区块一加载完成就落地（绝不往虚空里 tp）
        tickPendingGatewayTeleport();

        // 二轮 #2：inventory_changed 的周期检查（原版是事件驱动，这里 20 tick 扫一次背包）
        if (clientTick % 20 == 0) AdvancementManager.tickInventory(this);
        // 【#96】location 触发器（群系/结构/脚下方块/靴子）
        if (clientTick % 20 == 0) {
            AdvancementManager.tickLocation(this);
            StatisticsManager.add(this, "custom", "play_time", 20);
            StatisticsManager.add(this, "custom", "time_since_rest", 20);
        }

        // Bug44: 每 tick 泵送限量区块(生成在 IO 线程逐个做, 压缩/光照负载摊平),
        // 替代曾一次性倾泻全部视距区块造成的进服初期帧率剧烈波动。
        pumpChunkSends();

        // #27: 视距区块加载每 tick 驱动一次(对齐原版 ServerChunkCache.move)。
        // 必须与"是否收到移动包"解耦 —— 见 updateViewCentre 的注释。
        updateViewCentre();

        if (invulnTicks > 0) {
            invulnTicks--;
            if (invulnTicks == 0) lastDamageAmount = 0.0f;
        }
        if (shieldCooldownTicks > 0) shieldCooldownTicks--;

        // 用 Math.floor 而非 (int): (int) 对负数向零取整, 负坐标/洞底玩家脚部 Y 会取到错误方块,
        // 导致"挖空区域走进去还受窒息"(eyeBlockY 落到上方实心方块)。
        int blockX = (int) Math.floor(x), blockY = (int) Math.floor(y), blockZ = (int) Math.floor(z);
        int feetBlock = WorldManager.getBlockState(this.currentDim,blockX, blockY, blockZ);
        String feetName = BlockStateHelper.getName(feetBlock);

        // 传送门对所有游戏模式生效(旁观除外), 不能因为创造模式提前 return
        if (gameMode != 3) {
            String portalName = scanPortalBlock();
            int portalAction = tickPortalState(portalName);
            if (portalAction == PORTAL_ACTION_GATEWAY) {
                teleportViaEndGateway(ctx);
                return;
            } else if (portalAction == PORTAL_ACTION_NETHER) {
                DimensionType dest =
                    this.currentDim == DimensionType.THE_NETHER
                        ? DimensionType.OVERWORLD
                        : DimensionType.THE_NETHER;
                var portalEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerPortalEvent(
                        this, this.currentDim.key, dest.key));
                if (!portalEvt.isCancelled()) {
                    DimensionType resolved = com.CharunCore.server.plugin.Server.get().getWorld(portalEvt.getToDim()).getDimension();
                    teleportToDimension(ctx, resolved, resolved == DimensionType.THE_NETHER || this.currentDim == DimensionType.THE_NETHER);
                }
                return;
            } else if (portalAction == PORTAL_ACTION_END_CREDITS) {
                EndDragonFight.triggerEndCredits(this);
                return;
            } else if (portalAction == PORTAL_ACTION_END) {
                var portalEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerPortalEvent(
                        this, this.currentDim.key, DimensionType.THE_END.key));
                if (!portalEvt.isCancelled()) {
                    DimensionType resolved = com.CharunCore.server.plugin.Server.get().getWorld(portalEvt.getToDim()).getDimension();
                    teleportToDimension(ctx, resolved, false);
                }
                return;
            }
        }

        // Bug5/8 修复: 容器进度同步/状态效果必须在游戏模式门控之前执行。
        // 曾放在 if (gameMode != 0) return 之后 -> 创造/冒险模式下熔炉火焰与烧炼箭头、
        // 酿造台进度、信标 buff、药水效果全部冻结(每刻同步从未发出)。
        // Bug59: 生存挖掘裂纹阶段广播
        tickDigProgress();
        // Bug52: 延迟进食/饮用结算
        tickEating();
        syncOpenFurnaces();
        syncOpenBrewings();
        syncAttributesIfNeeded();
        tickEffects();
        // #11: 信标 buff 持续(每 ~4 秒重施一次, 原版范围内持续生效)。
        beaconTickTimer++;
        if (beaconTickTimer >= 80) {
            beaconTickTimer = 0;
            for (var beh : ContainerStore.beaconEntries()) {
                ContainerStore.Pos bp = beh.getKey();
                ContainerStore.BeaconData bd = beh.getValue();
                if (bp == null || bd == null || bd.levels < 1 || bd.primary < 0) continue;
                if (bp.dim() != this.currentDim) continue;
                int dx = (int) (this.x - bp.x()), dz = (int) (this.z - bp.z());
                int range = 10 + bd.levels * 10;
                if (dx * dx + dz * dz <= range * range) {
                    applyBeaconEffectToPlayers(bp);
                }
            }
        }

        // 鞘翅：落地 / 入水 / 卸下鞘翅 / 创造飞行 / 睡觉 / 漂浮 / 耐久耗尽 → 停止滑翔（所有模式均需执行）
        boolean elytraWasFlying = fallFlying;
        if (fallFlying) {
            boolean inWater = "water".equals(feetName);
            if (onGround || inWater || sleeping || this.flying || !hasElytraEquipped()
                    || effectLevel("levitation") >= 0
                    || (gameMode != 1 && !hasUsableElytraDurability())) {
                stopElytra();
            } else {
                elytraFlightTicks++;
                if (elytraFlightTicks % 20 == 0 && gameMode != 1) {
                    damageElytraOne();
                }
            }
        }

        if (gameMode != 0) return;

        double dxMove = x - lastX;
        double dzMove = z - lastZ;
        double dyMove = y - lastY;
        double horiz = Math.sqrt(dxMove * dxMove + dzMove * dzMove);
        // 游泳消耗(原版 0.01/tick): 玩家在水中水平移动时额外消耗
        boolean swimmingNow = "water".equals(BlockStateHelper.getName(
            WorldManager.getBlockState(this.currentDim, (int) x, (int) y, (int) z)));
        if (onGround && horiz > 0.0001) {
            addExhaustion((float) (horiz * (sprinting ? 0.1 : 0.01)));
            if (!isSneaking && horiz > 0.12 && clientTick % 6 == 0) {
                com.CharunCore.server.world.TrialAndSculkSystem.emitVibration(
                        this.currentDim, this.x, this.y, this.z, 1, this);
            }
        } else if (swimmingNow && horiz > 0.0001) {
            addExhaustion(0.01f);
        }
        if (!onGround && dyMove > 0.05 && wasOnGround) {
            addExhaustion(sprinting ? 0.2f : 0.05f);
        }
        wasOnGround = onGround;
        lastX = x;
        lastZ = z;

        // 溺水判定必须与客户端一致: 用"眼睛高度"所在方块, 而非脚部上方 1 格。
        // 【修复】原用 blockY+1(脚部上方 1 格): 玩家踩水(眼睛刚出水面)时客户端氧气条满,
        // 服务端却按水中持续扣血 → "满气泡被淹死"。(窒息判定 L4174 已用 y+1.62, 此处对齐)
        int eyeY = (int) Math.floor(y + 1.62);
        String headName = BlockStateHelper.getName(
            WorldManager.getBlockState(this.currentDim, blockX, eyeY, blockZ));
        // 环境伤害约每 10 tick(0.5s)施加一次, 贴近原版节奏(岩浆/火约每 0.5s 一次), 由无敌帧限频。
        envDamageTimer++;
        boolean applyEnvSecond = (envDamageTimer >= 10);
        if (applyEnvSecond) envDamageTimer = 0;

        boolean fireImmune = hasEffect("fire_resistance");
        if ("water".equals(headName)) {
            if (hasEffect("water_breathing") || hasEffect("conduit_power")) {
                data.airTicks = 300;
            } else if (data.airTicks > 0) {
                // 水下呼吸(Respiration): 原版 nextInt(2*等级+1)==0 才扣气泡 -> I 级约 3 倍续航
                int resp = maxArmorEnchant("respiration");
                if (resp <= 0 || java.util.concurrent.ThreadLocalRandom.current()
                        .nextInt(2 * resp + 1) == 0) {
                    data.airTicks--;
                }
            }
            if (data.airTicks <= 0 && applyEnvSecond) {
                damagePlayer(2.0f, "drown");
            }
        } else if (!fireImmune && ("lava".equals(headName) || "lava".equals(feetName))) {
            if (applyEnvSecond) {
                damagePlayer(4.0f, "lava");
            }
        } else {
            data.airTicks = 300;
        }

        // 窒息判定: 只检查"眼睛所在方块"(y+1.62), 与原版一致。
        // 不能用 (int)y+1 —— 当脚部 Y 为小数时, 该格会落入胸口/脚部区域,
        // 把脚下的实心地面误判为头顶方块, 导致站在坑里也被窒息。
        int eyeBlockY = (int) Math.floor(y + 1.62);
        int eyeState = WorldManager.getBlockState(this.currentDim, blockX, eyeBlockY, blockZ);
        if (applyEnvSecond && eyeState != 0 && isSolidOpaque(eyeState)
                && !"water".equals(headName) && !"lava".equals(headName)) {
            damagePlayer(1.0f, "suffocate");
        }

        int blockBelow = WorldManager.getBlockState(this.currentDim,blockX, blockY - 1, blockZ);
        String belowName = BlockStateHelper.getName(blockBelow);

        // 岩浆/火: 即时灼伤 + 点燃(之后持续燃烧); 抗火时完全免疫
        boolean standingInFire = !fireImmune && ("fire".equals(feetName) || "fire".equals(belowName));
        boolean standingInLava = !fireImmune && ("lava".equals(feetName) || "lava".equals(belowName));
        // 水熄灭玩家身上的火: 站在水中或头部在水中立即清零 fireTicks(原版行为)。
        if (fireTicks > 0 && ("water".equals(feetName) || "water".equals(headName))) {
            fireTicks = 0;
            syncOnFire();
        }
        if (applyEnvSecond && (standingInFire || standingInLava)) {
            damagePlayer(1.0f, "inFire");
            int newFire = standingInLava ? 300 : 160;
            if (fireTicks < newFire) {
                boolean wasOff = fireTicks <= 0;
                fireTicks = newFire;
                if (wasOff) syncOnFire();
            }
        }

        // 岩浆块: 即时灼伤但不点燃(抗火免疫)
        if (applyEnvSecond && !fireImmune && "magma_block".equals(belowName)) {
            damagePlayer(1.0f, "inFire");
        }

        // 持续燃烧: 离开火/岩浆后仍按每秒灼伤(原版 fireTicks)
        if (fireTicks > 0 && !standingInFire && !standingInLava) {
            if (applyEnvSecond) damagePlayer(1.0f, "onFire");
            fireTicks--;
            if (fireTicks == 0) syncOnFire();
        }

        if (applyEnvSecond && ("cactus".equals(feetName) || "cactus".equals(belowName) ||
            "sweet_berry_bush".equals(feetName) || "campfire".equals(belowName) ||
            "soul_campfire".equals(belowName) || "wither_rose".equals(feetName))) {
            if ("cactus".equals(feetName) || "cactus".equals(belowName)) damagePlayer(1.0f, "cactus");
            else if ("wither_rose".equals(feetName)) damagePlayer(1.0f, "witherRose");
            else if ("campfire".equals(belowName) || "soul_campfire".equals(belowName))
                damagePlayer(1.0f, "inFire");
            else damagePlayer(1.0f, "sweetBerry");
        }

        // 掉出世界: 原版 outOfWorld 伤害无视护甲且会立刻致死。曾用 y<-64 硬编码 +
        // 直接 health=0(不设 lastDamageType) -> 末地/下界 minY 不同, 死亡消息也是错的。
        if (y < this.currentDim.minY - 4) {
            damagePlayer(1000.0f, "void");
        }

        tickFoodSystem();
        // 失眠计时(原版 player.timeSinceRest): 生存/冒险累计, 创造/旁观不累计
        if (gameMode == 0 || gameMode == 2) data.ticksSinceRest++;

        if (fallDistance > 3.0f && onGround && gameMode == 0 && !elytraWasFlying) {
            float damage = fallDistance - 3.0f;
            int blockBelowFall = WorldManager.getBlockState(this.currentDim,blockX, blockY - 1, blockZ);
            String belowFallName = BlockStateHelper.getName(blockBelowFall);
            if (!"water".equals(belowFallName) && !"hay_block".equals(belowFallName)
                && !"honey_block".equals(belowFallName) && !"slime_block".equals(belowFallName)
                && effectLevel("slow_falling") < 0) {
                // 缓慢下降完全免疫摔落伤害(原版)
                // ★【#125】原版 `Player.getFallDamageSound`：`dmg > 4 ? player.big_fall : player.small_fall`，
                //   紧接着 `playBlockFallSound()`（`floor(y-0.2)` 那格的 fall 音，音量×0.5、音高×0.75）。
                //   此前玩家落地**完全无声**。
                int fdmg = (int) Math.ceil(damage);
                broadcastSoundAt(currentDim, x, y, z,
                    fdmg > 4 ? "minecraft:entity.player.big_fall" : "minecraft:entity.player.small_fall",
                    1.0f, 1.0f);
                String fallBlock = BlockStateHelper.getName(blockBelowFall);
                if (fallBlock != null) {
                    String fs = com.CharunCore.server.utils.BlockManager.blockSound(fallBlock, "fall");
                    if (fs != null) broadcastSoundAt(currentDim, x, y, z, fs, 0.5f, 0.75f);
                }
                // Bug42: 摔落伤害走 damagePlayer —— 曾直接 health-=damage 绕过全部减伤,
                // 摔落缓冲/保护附魔完全无效("附魔的工具和普通工具没差别"的组成部分)。
                damagePlayer(damage, "fall");
            }
            fallDistance = 0.0f;
        }

        if (!onGround && y < lastY) {
            fallDistance += (float)(lastY - y);
        }
        if (onGround) {
            fallDistance = 0.0f;
        }

        // soul_speed: 灵魂沙/灵魂土加速(架构限制: 客户端权威位移, 这里对实体速度做最佳近似)
        applySoulSpeed();
        // 气泡柱(灵魂沙上推 / 岩浆块下吸) —— 经验塔/史莱姆塔的回程电梯全靠它
        applyBubbleColumn();

        if (health <= 0 && !isDead) {
            isDead = true;
            health = 0;
            sendHealthUpdate();
            sendDeathScreen(deathMessageFor(this.lastDamageType));
        }

        // 记分板状态型判据 (health/food/air/level/xp) 跟随玩家属性
        com.CharunCore.server.world.ScoreBoard.tickStats(this);

        lastY = y;
    }

    /** 护甲槽位: 5=头盔 6=胸甲 7=护腿 8=靴子 */
    private static final int ARMOR_SLOT_FIRST = 5;
    private static final int ARMOR_SLOT_LAST = 8;

    /** 护甲值/韧性统一走 {@link BlockManager}, 玩家与生物装备(Bug38)共用同一张表。 */
    private static int armorPointsOf(String n) {
        return BlockManager.armorPointsOf(n);
    }

    private static int armorToughnessOf(String n) {
        return BlockManager.armorToughnessOf(n);
    }

    /** 伤害是否无视护甲。 */
    /**
     * 盾牌能挡下的伤害类型。原版语义: 只挡实体直击与弹射物,
     * 爆炸/火/岩浆/魔法/凋零/饥饿/窒息/虚空都属 minecraft:bypasses_shield。
     * 曾把 "explosion" 列为可格挡、又漏掉箭("arrow")与三叉戟("trident")
     * -> 弓箭完全无视盾牌。
     */
    /** 【#83 红测开关】复现旧行为：盾牌 7 条白名单、无敌帧不穿透、受伤不消耗饥饿。 */
    private static final boolean LEGACY_COMBAT_FINISH = Boolean.getBoolean("charun.legacyCombatFinish");

    /** 【#89 红测开关】复现旧行为：`/spreadplayers` 没有 case、控制台专属命令不拦截。 */
    private static final boolean LEGACY_CONSOLE_CMD = Boolean.getBoolean("charun.legacyConsoleCmd");

    /** 【#88 红测开关】复现旧行为：`tppa`/`tphere`/`tp2`/`rename` 没有 case。 */
    private static final boolean LEGACY_CMD_FILL = Boolean.getBoolean("charun.legacyCmdFill");

    /** 【#87 红测开关】复现旧行为：`/home` 传到世界出生点，`sethome`/`delhome` 不存在。 */
    private static final boolean LEGACY_HOME = Boolean.getBoolean("charun.legacyHome");

    /** 【#84 红测开关】复现旧行为：破坏/放置方块完全没有音效。 */
    private static final boolean LEGACY_BLOCK_SOUND = Boolean.getBoolean("charun.legacyBlockSound");

    private static boolean shieldBlocks(String source) {
        // MARK_COMBAT_FINISH
        // ★★★【#83】原版是**黑名单** `#bypasses_shield`（含嵌套的 `#bypasses_armor`，展开后 28 条），
        //   不是 7 条白名单。差别在于：**爆炸能被盾牌挡**（旧白名单漏了 `explosion`），
        //   而摔落/魔法/岩浆/仙人掌/虚空（都在 `#bypasses_armor` 里）依旧挡不住 —— 与旧行为一致。
        if (source == null) return false;
        return !com.CharunCore.server.world.DamageTypes.bypassesShield(source);
    }

    /** 弹射物类伤害(用于 projectile_protection 附魔减免)。 */
    private static boolean isProjectileSource(String source) {
        if (source == null) return false;
        return switch (source) {
            case "projectile", "arrow", "trident", "fireball", "firework" -> true;
            default -> false;
        };
    }

    private static boolean bypassesArmor(String source) {
        // MARK_DAMAGE_TAGS
        // ★★★【#80】原版由 `#minecraft:bypasses_armor`（**19** 条）决定，不是 7 个字符串。
        //   旧实现漏了 `fall`（摔落）/`on_fire`（着火）/`dragon_breath`/`freeze`/`stalagmite`/
        //   `cramming`/`generic`… ⇒ 穿甲从 30 格摔下来只掉一半血、着火伤害被护甲吃掉。
        return com.CharunCore.server.world.DamageTypes.bypassesArmor(source);
    }

    private boolean isBlockingFrom(double srcX, double srcZ) {
        if (!isBlocking) return false;
        double dx = srcX - this.x, dz = srcZ - this.z;
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return true;
        dx /= len; dz /= len;
        double yawRad = Math.toRadians(this.yaw);
        double fx = -Math.sin(yawRad), fz = Math.cos(yawRad);
        return (fx * dx + fz * dz) > -0.5;
    }

    /** 主/副手持有不死图腾则消耗 1 个并返回 true(原版 TotemItem.useTotem)。 */
    private boolean tryUseTotemOfUndying() {
        if (gameMode == 1 || gameMode == 3) return false;
        int totemId = BlockManager.getItemIdByName("totem_of_undying");
        if (totemId <= 0) return false;
        for (int s : new int[]{36 + heldItemSlot, 45}) {
            if (data.inventoryIds[s] == totemId && data.inventoryCounts[s] > 0) {
                data.inventoryCounts[s]--;
                if (data.inventoryCounts[s] <= 0) {
                    data.inventoryIds[s] = 0;
                    data.inventoryCounts[s] = 0;
                    writePlayerSlotMeta(s, null);
                }
                sendInventoryUpdate();
                return true;
            }
        }
        return false;
    }

    /** 亡灵族生物类型(瞬间治疗/伤害互换、亡灵克星加成适用)。原版 Tag: minecraft:undead。 */
    public static boolean isUndeadType(String typeName) {
        if (typeName == null) return false;
        return typeName.contains("zombie") || typeName.contains("skeleton")
            || typeName.equals("husk") || typeName.equals("stray") || typeName.equals("phantom")
            || typeName.equals("drowned") || typeName.equals("wither")
            || typeName.equals("wither_skeleton") || typeName.equals("zoglin")
            || typeName.equals("ghast") || typeName.equals("magma_cube")
            || typeName.equals("creeper");
    }

    /** 亡灵族(亡灵克星 smite 加成、瞬间治疗/伤害反转适用)。 */
    private static boolean isUndeadMob(LivingEntity e) {
        String t = e instanceof MobEntity m ? m.typeName : null;
        if (t == null) return false;
        return t.contains("zombie") || t.contains("skeleton") || t.contains("husk")
            || t.contains("stray") || t.contains("drowned") || t.contains("phantom")
            || t.contains("wither") || t.equals("zoglin")
            || t.equals("ghast") || t.equals("magma_cube");
    }

    /** 节肢类(节肢克星 bane_of_arthropods 加成)。 */
    private static boolean isArthropod(LivingEntity e) {
        String t = e instanceof MobEntity m ? m.typeName : null;
        if (t == null) return false;
        return t.contains("spider") || t.contains("silverfish") || t.contains("endermite")
            || t.contains("bee") || t.contains("bug");
    }

    /** 急速每级 +20% 挖掘速度, 挖掘疲劳每级 -20%(原版 DIG_SPEED 属性乘数)。 */
    /** 【#84b】眼睛所在格是否水（原版 `isEyeInFluid(WATER)`，眼睛高度 +1.62）。 */
    private boolean isEyeInWater() {
        int bx = (int) Math.floor(x);
        int by = (int) Math.floor(y + 1.62);
        int bz = (int) Math.floor(z);
        String n = BlockStateHelper.getName(WorldManager.getBlockState(currentDim, bx, by, bz));
        return "water".equals(n);
    }

    private float miningSpeedMultiplier() {
        int haste = effectLevel("haste");
        if (haste >= 0) return 1.0f + 0.2f * (haste + 1);
        int fatigue = effectLevel("mining_fatigue");
        if (fatigue >= 0) return Math.max(0.05f, 1.0f - 0.2f * (fatigue + 1));
        return 1.0f;
    }

    /** 原版力量 +3*(等级+1) 近战伤害; 虚弱 -4。曾完全没有实现(力量药水只显图标)。 */
    private float effectMeleeBonus() {
        int str = effectLevel("strength");
        if (str >= 0) return 3.0f * (str + 1);
        if (effectLevel("weakness") >= 0) return -4.0f;
        return 0.0f;
    }

    /** 距上次入眠的游戏刻数(幻翼生成判定用)。 */
    public int insomniaTicks() { return data == null ? 0 : data.ticksSinceRest; }

    /** 头盔槽是否戴雕刻南瓜(原版末影人不会攻击戴南瓜的玩家)。护甲槽 5=头盔。 */
    public boolean wearingCarvedPumpkin() {
        // data 在登录早期/登出后可能为 null; 曾无判空 -> 附近末影人每刻 tick 抛 NPE,
        // 被 EntityManager 捕获后整只末影人当刻的 AI/物理全被跳过。
        if (data == null) return false;
        int id = data.inventoryIds[ARMOR_SLOT_FIRST];
        if (id <= 0) return false;
        return "carved_pumpkin".equals(BlockManager.itemIdToName(id));
    }

    /** 4 个护甲槽中某附魔的最高等级(原版按槽位取最大值而非求和)。 */
    private int maxArmorEnchant(String enchantName) {
        int id = BlockManager.getEnchantId(enchantName);
        if (id < 0) return 0;
        int best = 0;
        for (int s = ARMOR_SLOT_FIRST; s <= ARMOR_SLOT_LAST; s++) {
            if (data.inventoryIds[s] <= 0) continue;
            best = Math.max(best, data.getSlotEnchant(s, id));
        }
        return best;
    }

    /**
     * 棘刺(Thorns): 近战攻击者按 15%×等级 概率被反弹 1-4 点伤害(无视护甲)。
     * damagePlayer 只拿到攻击者坐标, 故按坐标回查最近的敌对生物作为攻击者。
     */
    private void applyThornsToAttacker(double srcX, double srcZ) {
        int thorns = maxArmorEnchant("thorns");
        if (thorns <= 0) return;
        if (java.util.concurrent.ThreadLocalRandom.current().nextFloat() >= 0.15f * thorns) return;
        MobEntity attacker = null;
        double bestSq = Double.MAX_VALUE;
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity m) || m.deathTime > 0 || m.health <= 0) continue;
            if (m.dim != this.currentDim) continue;
            double dx = m.x - srcX, dz = m.z - srcZ;
            double sq = dx * dx + dz * dz;
            if (sq < 3.24 && sq < bestSq) { bestSq = sq; attacker = m; }
        }
        if (attacker == null) return;
        attacker.damage(1.0f + java.util.concurrent.ThreadLocalRandom.current().nextInt(4), "thorns");
        sendSoundAt("minecraft:enchant.thorns.hit", attacker.x, attacker.y, attacker.z, 1.0f, 1.0f);
    }

    private int getShieldSlot() {
        int main = 36 + heldItemSlot;
        if (isShield(data.inventoryIds[main])) return main;
        if (isShield(data.inventoryIds[45])) return 45;
        return -1;
    }

    private static boolean isShield(int id) {
        String n = BlockManager.itemIdToName(id);
        return n != null && n.contains("shield");
    }

    private static boolean isDrinkablePotion(String itemName) {
        return itemName != null && (itemName.equals("potion") || itemName.equals("water_bottle")
                || itemName.equals("awkward_potion") || itemName.equals("splash_potion")
                || itemName.equals("lingering_potion"));
    }

    public void damagePlayer(float damage, String source) {
        damagePlayer(damage, source, Double.NaN, Double.NaN);
    }

    /** 测试/插件用：清掉无敌帧，让下一次伤害完整结算（原版 `invulnerableTime = 0`）。 */
    public void clearInvulnerability() {
        this.invulnTicks = 0;
        this.lastDamageAmount = 0.0f;
    }

    /** Bug42: 火矢点燃玩家(火抗药水免疫点燃, 与原版 setRemainingFire 一致)。 */
    public void ignite(int ticks) {
        if (gameMode == 1 || gameMode == 3 || hasEffect("fire_resistance")) return;
        if (ticks > fireTicks) {
            boolean wasOff = fireTicks <= 0;
            fireTicks = ticks;
            if (wasOff) syncOnFire();
        }
    }

    /** 目标盾牌是否挡得住来自 (srcX,srcZ) 的这次攻击(攻击方据此判定斧头破盾)。 */
    public boolean shieldWillBlock(double srcX, double srcZ, String source) {
        return this.isBlocking && this.shieldCooldownTicks <= 0 && !Double.isNaN(srcX)
            && this.isBlockingFrom(srcX, srcZ) && shieldBlocks(source);
    }

    public void damagePlayer(float damage, String source, double srcX, double srcZ) {
        if (gameMode == 1 || gameMode == 3) return;
        if (isDead) return;
        if (godMode) return;
        // #6：原版 LivingEntity.hurt 会 stopSleeping —— 睡着被打立刻起身
        if (sleeping) stopSleeping();

        // 盾牌格挡 (实体直击/弹射物, 且攻击者在正面锥内); 无盾返回 -1 跳过扣耐久
        if (shieldWillBlock(srcX, srcZ, source)) {
            int ss = getShieldSlot();
            if (ss >= 0) damageHeldItem(ss, 1);
            return;
        }

        if (damage <= 0) return;

        // 插件钩子: 玩家侧伤害此前完全不触发 EntityDamageEvent(只有生物走 LivingEntity.damage 会触发),
        // 环境伤害(溺水/岩浆/摔落/饥饿/虚空)更是直接改血量。
        var dmgEvent = EVENTS.fire(new EntityDamageEvent(this, damage, source));
        if (dmgEvent.isCancelled()) return;
        damage = dmgEvent.getAmount();
        if (damage <= 0) return;

        // 无敌帧: 同一次伤害窗口内只有更强的伤害才能穿透 (原版语义)
        // ★【#83】`#bypasses_invulnerability`（`generic_kill`/`out_of_world`）**完全无视无敌帧**
        //   —— 否则掉虚空时每 10 刻才掉一次血（原版是每 tick 掉）。
        if (invulnTicks > 0
                && !com.CharunCore.server.world.DamageTypes.bypassesInvulnerability(source)) {
            if (damage <= lastDamageAmount) return;
            damage -= lastDamageAmount;
        }

        // 吸收心: 先扣吸收, 剩余才伤血
        if (absorption > 0.0f) {
            float absorbed = Math.min(absorption, damage);
            absorption -= absorbed;
            damage -= absorbed;
            sendHealthUpdate();
            if (damage <= 0.0f) {
                this.lastDamageTime = System.currentTimeMillis();
                this.lastDamageAmount = absorbed;
                this.invulnTicks = 10;
                return;
            }
        }

        float armor = 0.0f, toughness = 0.0f;
        // 【修复】data 可能为 null（登录尚未完成 / 无头测试的假玩家）——
        // 原先直接 data.inventoryIds 抛 NPE，被实体 tick 的 try/catch 吞成海量日志，
        // 且**整段伤害结算被中断**（连血量都不扣）。data 为 null 时按"无护甲"处理。
        if (data != null && !bypassesArmor(source)) {
            for (int s = ARMOR_SLOT_FIRST; s <= ARMOR_SLOT_LAST; s++) {
                int aid = data.inventoryIds[s];
                if (aid <= 0 || data.inventoryCounts[s] <= 0) continue;
                String an = BlockManager.itemIdToName(aid);
                if (an == null) continue;
                if (an.startsWith("minecraft:")) an = an.substring(10);
                armor += armorPointsOf(an);
                toughness += armorToughnessOf(an);
            }
            // 【#105】再叠加 `/attribute` 的覆盖值与修饰符（原版 = 基础值 + 修饰符）。
            // 无覆盖/无修饰符时与上面算出来的整数**完全相等**，对既有行为零影响。
            armor = (int) Math.round(data.attributes.total(
                com.CharunCore.server.world.AttributeRegistry.ARMOR, armor));
            toughness = (int) Math.round(data.attributes.total(
                com.CharunCore.server.world.AttributeRegistry.ARMOR_TOUGHNESS, toughness));
            if (armor > 0) {
                float reduce = Math.min(20.0f,
                    Math.max(armor / 5.0f, armor - damage / (2.0f + toughness / 4.0f)));
                damage *= (1.0f - reduce / 25.0f);
                for (int s = ARMOR_SLOT_FIRST; s <= ARMOR_SLOT_LAST; s++) {
                    if (data.inventoryIds[s] > 0) damageHeldItem(s, 1);
                }
            }
        }

        // 附魔保护 (protection / fire_protection / blast_protection / projectile_protection / feather_falling)
        // ★【#80】附魔的门是 `#bypasses_enchantments`（原版只有 `sonic_boom`），
        //   不是"穿甲就全跳过"。旧实现让**魔法/凋灵/摔落**都不吃保护附魔（原版是吃的）。
        if (data != null && !com.CharunCore.server.world.DamageTypes.bypassesEnchantments(source)) {
            int prot = 0, fireProt = 0, blastProt = 0, projProt = 0, featherFall = 0;
            for (int s = ARMOR_SLOT_FIRST; s <= ARMOR_SLOT_LAST; s++) {
                if (data.inventoryIds[s] <= 0) continue;
                prot     += data.getSlotEnchant(s, BlockManager.getEnchantId("protection"));
                fireProt += data.getSlotEnchant(s, BlockManager.getEnchantId("fire_protection"));
                blastProt+= data.getSlotEnchant(s, BlockManager.getEnchantId("blast_protection"));
                projProt += data.getSlotEnchant(s, BlockManager.getEnchantId("projectile_protection"));
                // Bug42: 摔落缓冲按原版 EPF=3×等级 只对摔落伤害生效
                featherFall += data.getSlotEnchant(s, BlockManager.getEnchantId("feather_falling"));
            }
            int epf = prot;
            // ★【#80】分类改读 `#is_fire` / `#is_explosion` / `#is_projectile` / `#is_fall`
            //   （`is_fire` 含 campfire/hot_floor/fireball，旧实现只认 lava/fire/onFire）。
            if (com.CharunCore.server.world.DamageTypes.isFire(source)) epf += fireProt;
            if (com.CharunCore.server.world.DamageTypes.isExplosion(source)) epf += blastProt;
            if (com.CharunCore.server.world.DamageTypes.isProjectile(source)) epf += projProt;
            if (com.CharunCore.server.world.DamageTypes.isFall(source)) epf += featherFall * 3;
            if (epf > 0) {
                damage -= damage * Math.min(epf, 20) / 25.0f;
            }
        }

        // 抗性提升: 原版 LivingEntity.getDamageAfterMagicAbsorb
        //   damage *= max(1 - (25 - (level+1)*5) / 25, 0)
        // 即抗性 I 减伤 20%、IV 减伤 80%; 仅 outOfWorld(虚空) 属 bypasses_invulnerability 可穿透。
        // 【修复】原式误写成 (level+1)*20 -> 抗性 I 只剩 ×0.2(减伤 80%, 与原版相反),
        // 且抗性 II 及以上直接归零变成**完全免疫**。曾用金苹果/信标只发图标, 服务端完全不加。
        int resistance = effectLevel("resistance");
        // ★【#80】`#bypasses_resistance` = `generic_kill` / `out_of_world`（旧实现只挡 void）。
        if (resistance >= 0 && !com.CharunCore.server.world.DamageTypes.bypassesResistance(source)) {
            int reductionPercent = 25 - (resistance + 1) * 5;
            damage = reductionPercent <= 0 ? 0.0f : damage * reductionPercent / 25.0f;
        }
        if (damage <= 0) return;

        // 不死图腾: 原版在致死伤害结算前检查主/副手图腾, 命中则保命 1 点血并消耗图腾。
        // 曾完全没有实现 -> 图腾只能合成/拿成就, 实际照样死。
        if (this.health - damage <= 0.0f && tryUseTotemOfUndying()) {
            this.health = 1.0f;
            this.invulnTicks = 10;
            this.lastDamageTime = System.currentTimeMillis();
            this.lastDamageAmount = 0.0f;
            addEffect("regeneration", 1, 800);    // 再生 II 40s
            addEffect("absorption", 1, 100);      // 吸收 II 5s(8 点黄心)
            addEffect("fire_resistance", 0, 800); // 火抗 40s
            sendHealthUpdate();
            sendSoundAt("minecraft:item.totem.use", this.x, this.y, this.z, 1.0f, 1.0f);
            broadcastSoundAt(this.currentDim, this.x, this.y, this.z,
                "minecraft:item.totem.use", 1.0f, 1.0f);
            AdvancementManager.onUsedTotem(this);
            return;
        }

        // 【#83】原版 `Player.hurt` 里 `causeFoodExhaustion(damageType.exhaustion())`：
        //   50 个 damage_type 中 **31 个是 0.1**（近战/弹射物/火/岩浆/爆炸…），
        //   19 个是 0（摔落/溺水/饥饿/魔法/凋灵/虚空…）。项目此前完全没接。
        if (!LEGACY_COMBAT_FINISH) {
            float ex = com.CharunCore.server.world.DamageTypes.exhaustion(source);
            if (ex > 0) addExhaustion(ex);
        }
        this.health -= damage;
        this.lastDamageTime = System.currentTimeMillis();
        this.lastDamageType = source;
        this.lastDamageAmount = damage;
        this.invulnTicks = 10;
        sendHealthUpdate();

        for (NetworkHandler p : players.values()) {
            if (p.ctx == null || p.currentDim != this.currentDim) continue;
            p.sendPacket(p.ctx, 0x22, pb -> {
                pb.writeInt(this.eid);
                pb.writeByte(2);
            });
        }
        sendSoundAt("minecraft:entity.player.hurt", this.x, this.y, this.z, 1.0f, 1.0f);

        // 棘刺反弹(仅近战直击, 有攻击者坐标才有意义)
        if (("mob".equals(source) || "player".equals(source)) && !Double.isNaN(srcX)) {
            applyThornsToAttacker(srcX, srcZ);
        }

        if (this.health <= 0 && !isDead) {
            isDead = true;
            health = 0;
            StatisticsManager.add(this, "custom", "deaths", 1);
            if (source != null) StatisticsManager.add(this, "killed_by", source, 1);
            sendDeathScreen(deathMessageFor(source));
        }
    }

    public String deathMessageFor(String source) {
        String cause = source == null ? "unknown" : source;
        return switch (cause) {
            case "fall" -> username + " 摔死了";
            case "lava" -> username + " 试图在岩浆里游泳";
            case "fire", "onFire", "inFire" -> username + " 被烧死了";
            case "drown" -> username + " 淹死了";
            case "void" -> username + " 掉出了世界";
            case "explosion" -> username + " 被炸死了";
            case "starve" -> username + " 饿死了";
            case "cactus" -> username + " 被仙人掌扎死了";
            case "suffocate" -> username + " 在墙里窒息而死";
            case "witherRose" -> username + " 被凋零玫瑰杀死了";
            case "wither" -> username + " 被凋零杀死了";
            case "sweetBerry" -> username + " 被甜浆果刺死了";
            case "magic" -> username + " 被魔法杀死了";
            case "mob" -> username + " 被怪物杀死了";
            default -> username + " 死了";
        };
    }

    /**
     * 【#81】玩家总击退抗性 = Σ 护甲物品的 `knockback_resistance`（下界合金每件 0.1，全套 0.4）。
     *
     * <p>原版 `LivingEntity.knockback`：`strength *= 1 - getAttributeValue(KNOCKBACK_RESISTANCE)`。
     * 项目此前**完全没有这个概念**（属性包里 id16 恒写 0）。
     */
    public double knockbackResistance() {
        if (LEGACY_KNOCKBACK || data == null) return 0;
        double kr = 0;
        for (int s = ARMOR_SLOT_FIRST; s <= ARMOR_SLOT_LAST; s++) {
            if (data.inventoryIds[s] <= 0 || data.inventoryCounts[s] <= 0) continue;
            kr += com.CharunCore.server.utils.ItemCombat.knockbackResistance(
                    BlockManager.itemIdToName(data.inventoryIds[s]));
        }
        return Math.min(1.0, kr);
    }

    /** 【#81 红测开关】复现旧行为：击退完全不受抗性影响。 */
    private static final boolean LEGACY_KNOCKBACK = Boolean.getBoolean("charun.legacyKnockback");

    // MARK_KB
    public void knockback(double kx, double kz, double ky) {
        if (!Double.isFinite(kx) || !Double.isFinite(kz) || !Double.isFinite(ky)) return;
        // 【#81】击退抗性：全套下界合金 0.4 ⇒ 只推动 60%
        double keep = 1.0 - knockbackResistance();
        if (keep <= 0) return;
        final double fx = Math.max(-10.0, Math.min(10.0, kx * keep));
        final double fz = Math.max(-10.0, Math.min(10.0, kz * keep));
        final double fy = Math.max(-10.0, Math.min(10.0, ky));
        // entity_velocity/set_entity_motion = 0x63 (服务端 jar GameProtocols 注册序确认;
        // 0x64=entity_equipment —— 曾误用 0x64 导致击退速度被客户端当装备数据静默吞掉)。
        // velocity 必须用 lpVec3 编码, 不能用 3×Short(旧格式), 否则客户端 lpVec3 解码器越界崩溃。
        sendPacket(ctx, 0x63, pb -> {
            pb.writeVarInt(this.eid);
            pb.writeLpVec3(fx, fy, fz);
        });
    }

    public void addExhaustion(float amount) {
        if (gameMode == 1 || gameMode == 3) return;
        data.exhaustion = Math.min(40.0f, data.exhaustion + amount);
    }

    private void tickFoodSystem() {
        if (gameMode == 1 || gameMode == 3) return;

        // 饥饿效果: 原版 HungerMobEffect 每 tick causeFoodExhaustion(0.005 × (level+1))。
        // 【修复】原写 0.1 —— 那是"疾跑每**移动一格**"的消耗量, 被当成"每 tick"用了,
        // 于是饥饿 I 每 40 刻就吃掉 1 点饱和度(原版要 800 刻), 一瓶饥饿药水足以清空食物条。
        int hunger = effectLevel("hunger");
        if (hunger >= 0) addExhaustion(0.005f * (hunger + 1));
        // 饱和效果: 每 5 tick 回补 (等级+1) 点食物与饱和度
        int sat = effectLevel("saturation");
        if (sat >= 0 && Main.worldAge % 5 == 0) {
            data.food = Math.min(20, data.food + sat + 1);
            data.saturation = Math.min((float) data.food, data.saturation + (sat + 1));
            sendHealthUpdate();
        }

        while (data.exhaustion >= 4.0f) {
            data.exhaustion -= 4.0f;
            if (data.saturation > 0.0f) {
                data.saturation = Math.max(0.0f, data.saturation - 1.0f);
            } else {
                var foodEvent = EVENTS.fire(new com.CharunCore.server.plugin.event.events.FoodLevelChangeEvent(
                        this, Math.max(0, data.food - 1)));
                if (foodEvent.isCancelled()) {
                    data.exhaustion = 0;
                    return;
                }
                data.food = Math.max(0, data.food - 1);
                sendHealthUpdate();
            }
        }

        // 自然恢复需 naturalRegeneration gamerule 为 true(原版默认 true)
        boolean naturalRegen = "true".equals(
            WorldManager.getGameRule("naturalRegeneration"));
        if (naturalRegen) {
            // 【修复】上限曾硬编码 20.0f —— health_boost 生效时自然恢复只能补到 20 就卡住。
            if (data.food >= 20 && data.saturation > 0.0f && health < effectiveMaxHealth()) {
                foodTickTimer++;
                if (foodTickTimer >= 10) {
                    float heal = Math.min(data.saturation, 6.0f) / 6.0f;
                    var regainEvent = EVENTS.fire(new com.CharunCore.server.plugin.event.events.EntityRegainHealthEvent(
                            this, Math.min(effectiveMaxHealth() - health, heal)));
                    if (regainEvent.isCancelled()) {
                        foodTickTimer = 0;
                    } else {
                        health = Math.min(effectiveMaxHealth(), health + heal);
                        addExhaustion(heal);
                        foodTickTimer = 0;
                        sendHealthUpdate();
                    }
                }
            } else if (data.food >= 18 && health < effectiveMaxHealth()) {
                foodTickTimer++;
                if (foodTickTimer >= 80) {
                    health = Math.min(effectiveMaxHealth(), health + 1.0f);
                    addExhaustion(6.0f);
                    foodTickTimer = 0;
                    sendHealthUpdate();
                }
            } else {
                foodTickTimer = 0;
            }
        } else {
            foodTickTimer = 0;
        }

        // 饥饿伤害按难度分级(原版): 和平不扣血; 简单>=10; 普通>=1; 困难可降至 0(饿死)
        if (data.food <= 0) {
            starveTimer++;
            if (starveTimer >= 80) {
                starveTimer = 0;
                int diff = Main.difficulty;
                if (diff >= 1) { // 非和平
                    float floor = switch (diff) {
                        case 1 -> 10.0f; // easy
                        case 2 -> 1.0f;  // normal
                        default -> 0.0f; // hard
                    };
                    if (health > floor) {
                        float amount = Math.min(1.0f, health - floor);
                        if (amount > 0) damagePlayer(amount, "starve");
                    }
                }
            }
        } else {
            starveTimer = 0;
        }
    }

    private void syncOpenFurnaces() {
        for (var entry : openFurnaces.entrySet()) {
            int windowId = entry.getKey();
            ContainerStore.Pos pos = entry.getValue();
            ContainerStore.FurnaceData f =
                ContainerStore.peekFurnace(pos);
            if (f == null) continue;

            sendContainerProperty(windowId, 0, f.burnTime);
            sendContainerProperty(windowId, 1, f.burnTotal);
            sendContainerProperty(windowId, 2, f.cookTime);
            sendContainerProperty(windowId, 3, f.cookTotal);

            int known = containerSyncVersion.getOrDefault(windowId, -1);
            if (known != f.version) {
                containerSyncVersion.put(windowId, f.version);
                sendSlotUpdate(windowId, 0);
                sendSlotUpdate(windowId, 1);
                sendSlotUpdate(windowId, 2);
            }
        }
    }

    private void sendContainerProperty(int windowId, int property, int value) {
        sendPacket(ctx, 0x13, pb -> {
            pb.writeVarInt(windowId);
            pb.writeShort(property);
            pb.writeShort(value);
        });
    }

    private void sendProcessorContent(int windowId, int[] slots, int containerSlotCount) {
        sendPacket(ctx, 0x12, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(0);
            pb.writeVarInt(containerSlotCount + 36);
            for (int i = 0; i < containerSlotCount; i++) {
                int id = slots[i * 2], cnt = slots[i * 2 + 1];
                // Bug8: 处理器容器槽(酿造台瓶中药水等)也带组件下发。
                // 曾一律 writeSlot(无 components) -> 立在酿造台里的药水在 UI 里永远显示
                // "不可合成的药水"(potion_contents 丢失)。
                if (id > 0 && cnt > 0) {
                    ItemMeta m = readSlotMeta(windowId, i);
                    if (m != null && !m.isEmpty()) writeStackWithMeta(pb, id, cnt, m);
                    else pb.writeSlot(id, cnt);
                } else {
                    pb.writeSlot(id, cnt);
                }
            }
            for (int ps = 9; ps <= 44; ps++) writePlayerSlot(pb, ps);
            writeCarriedSlot(pb);
        });
    }

    // ── 村民交易（merchant 容器 + trade_list 包）────────────────────────────
    /**
     * 打开坐骑背包（驴/骡/羊驼）。
     *
     * <p>★★ 原版**不用** `open_screen`(0x39)，而是独立包 `horse_screen_open`：
     * `aez`(ClientboundHorseScreenOpenPacket) 反编译为
     * `w()`=containerId(varint) + `l()`=size(varint) + `readInt()`=**实体 eid**。
     * 包 id **0x28 = 40**，由「按 `aia`(GameProtocols) 客户端 play 列表注册顺序枚举」得到
     * （同法锚点自检：open_screen=57=0x39、set_entity_link=98=0x62）。
     *
     * <p>客户端收到后自己 `new HorseInventoryMenu(containerId, inv, horse, size)`，
     * 槽位布局 = [鞍, 甲, 箱子 3×columns ...]，与 `MobEntity.horseInv` 完全一致。
     * 注意 `size` 只是**箱子槽数**（不含鞍/甲）。
     */
    private void openHorseInventory(MobEntity horse) {
        int windowId = nextWindowId();
        openHorses.put(windowId, horse.id);
        sendPacket(ctx, 0x28, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(horse.horseChestSize());
            pb.writeInt(horse.id);
        });
        sendProcessorContent(windowId, horse.horseInv, horse.horseContainerSlots());
    }

    /** 窗口对应的坐骑（已卸载/死亡则 null）。 */
    private MobEntity horseFor(int windowId) {
        Integer eid = openHorses.get(windowId);
        if (eid == null) return null;
        Entity e = EntityManager.getEntity(eid);
        return (e instanceof MobEntity m) ? m : null;
    }

    private void openMerchant(MobEntity villager) {
        // ★★★【#164】原版：**无业村民不能交易**（`Villager.mobInteract` 里
        //   `getVillagerData().getProfession() == NONE` 时直接返回 PASS）。
        //   旧实现 `initVillager()` 会随机塞一个职业 ⇒ "无业村民也能交易"。
        if (villager.profession == null && !villager.tryClaimJob()) {
            sendFeedback("这个村民还没有职业（附近需要工作站点方块）", "gray");
            return;
        }
        if (villager.villagerTrades == null) villager.initVillager();
        int windowId = nextWindowId();
        MerchantSession s = new MerchantSession(villager.id);
        openMerchants.put(windowId, s);
        merchantWindowId = windowId;
        // 原版交易界面标题 = `merchant.title`（客户端渲染为"交易"）；这里保留职业名的
        // 语义但走 translate：`entity.minecraft.villager.<profession>`。
        org.cloudburstmc.nbt.NbtMap title = containerTitle(villager.profession == null
                ? "entity.minecraft.villager"
                : "entity.minecraft.villager." + villager.profession);
        sendPacket(ctx, 0x39, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(RegistryHelper.menuType("merchant"));
            pb.writeAnonymousNbt(title);
        });
        fillMerchantResult(s, villager);
        sendProcessorContent(windowId, s.slots, 3); // 输入1 + 输入2 + 结果 + 36 玩家
        sendTradeList(windowId, villager);
    }

    /**
     * 把当前选中报价的产物填进容器**结果槽（槽 2 / 内部索引 4,5）**。
     *
     * <p>旧实现从不写结果槽 ⇒ 结果格永远是空的（客户端只能靠 `MerchantScreen`
     * 自己画的浮层提示，实际点击取物还会因槽位反序而落到输入格上）。
     * 售罄（`uses >= maxUses`）时不显示产物。
     */
    private void fillMerchantResult(MerchantSession s, MobEntity villager) {
        s.slots[4] = 0;
        s.slots[5] = 0;
        java.util.List<MobEntity.VillagerTrade> trades = villager.visibleTrades();
        if (s.selectedTrade < 0 || s.selectedTrade >= trades.size()) return;
        MobEntity.VillagerTrade tr = trades.get(s.selectedTrade);
        if (!tr.available()) return;
        s.slots[4] = tr.resultId;
        s.slots[5] = tr.resultCount;
    }

    /** 发送 trade_list(0x32)：列出已解锁的全部报价（含禁用状态）。
     *  774 线格式: ItemCost = [物品id varint][数量 varint][组件谓词列表 varint(0)];
     *  结果 = 完整 ItemStack(不可为空); costB = boolean 前缀的 Optional<ItemCost>。 */
    private void sendTradeList(int windowId, MobEntity villager) {
        sendPacket(ctx, 0x32, pb -> writeTradeList(pb, windowId, villager));
    }

    /**
     * 编码 `merchant_offers`（客户端包 id **0x32 = 50**）的包体。
     *
     * <p>★ 包 id 用「按原版协议注册顺序枚举」验证过：`aia`(GameProtocols) 的 clientbound
     * play 列表里 `ahz.a`=0、`ahz.ac`(open_screen)=57=0x39、`ahz.aL`(set_entity_link)=98=0x62
     * —— 三个锚点全部与项目既有值吻合，同法得到 `ahz.V`(merchant_offers)=**50**。
     *
     * <p>★ 字段顺序逐条来自 `aey`(ClientboundMerchantOffersPacket) 与 `dvl`(MerchantOffer) 的
     * 读写字节码。抽成静态方法是为了让无头用例能对**真实产出字节**做解码往返
     * （发送侧 `ctx == null` 会提前 return，抓不到包）。
     */
    static void writeTradeList(
            com.CharunCore.server.network.protocol.PacketBuffer pb,
            int windowId, MobEntity villager) {
        // ★ 必须与 `executeTrade` 用同一份列表（下标要对得上）
        java.util.List<MobEntity.VillagerTrade> valid = villager.visibleTrades();
        {
            pb.writeVarInt(windowId);
            pb.writeVarInt(valid.size());
            for (MobEntity.VillagerTrade tr : valid) {
                // ItemCost baseCostA: 物品id + 数量 + 空组件谓词
                pb.writeVarInt(tr.costAId);
                pb.writeVarInt(tr.costACount);
                pb.writeVarInt(0);
                // result: 完整 ItemStack (已过滤空结果)
                pb.writeSlot(tr.resultId, tr.resultCount);
                // Optional<ItemCost> costB: boolean 前缀
                if (tr.costBId > 0) {
                    pb.writeBoolean(true);
                    pb.writeVarInt(tr.costBId);
                    pb.writeVarInt(tr.costBCount);
                    pb.writeVarInt(0);
                } else {
                    pb.writeBoolean(false);
                }
                // ★★★ 这个 boolean 是 **rewardExp**（交易后是否掉经验球），
                //   由 `dvl`(MerchantOffer) 的写侧第 4 个字段 `$$0.a($$1.r())` 与
                //   读侧 `boolean $$4 = readBoolean(); if ($$4) offer.s();` 共同确认。
                //   旧实现写成 `!tr.available()`（"交易已用尽"）—— 语义完全错位：
                //   新交易反而 rewardExp=false（不掉经验），用尽的交易却掉经验。
                //   「禁用/售罄」是**客户端**根据 uses>=maxUses 自己算的，不需要这个字段。
                pb.writeBoolean(true);
                pb.writeInt(tr.uses);
                pb.writeInt(tr.maxUses);
                pb.writeInt(tr.xp);
                pb.writeInt(tr.specialPrice);
                pb.writeFloat(tr.priceMult);
                pb.writeInt(tr.demand);
            }
            pb.writeVarInt(villager.villagerLevel);
            pb.writeVarInt(villager.villagerXp);
            pb.writeBoolean(true);   // showProgress（村民才显示等级进度条）
            pb.writeBoolean(true);   // canRestock
        }
    }

    /** 执行当前选中交易：从输入槽/背包扣料、给产出、加经验、升级、补货状态回写。返回是否成交。 */
    private boolean executeTrade(int windowId, int button) {
        MerchantSession s = openMerchants.get(windowId);
        if (s == null) return false;
        MobEntity villager =
            (MobEntity) EntityManager
                .getEntities().get(s.villagerEid);
        if (villager == null) return false;
        java.util.List<MobEntity.VillagerTrade> trades = villager.visibleTrades();
        if (s.selectedTrade < 0 || s.selectedTrade >= trades.size()) return false;
        MobEntity.VillagerTrade tr = trades.get(s.selectedTrade);
        if (!tr.available()) return false;

        // 1. 优先从容器输入槽扣料（客户端自动填入的），不足再从背包补
        int needA = tr.costACount;
        int gotA = takeFromMerchantOrInventory(s, tr.costAId, needA, 0); // in1 = 容器槽 0
        if (gotA < needA) return false;
        int needB = tr.costBId > 0 ? tr.costBCount : 0;
        int gotB = 0;
        if (needB > 0) {
            gotB = takeFromMerchantOrInventory(s, tr.costBId, needB, 2); // in2 = 容器槽 1
            if (gotB < needB) {
                refundToInventory(tr.costAId, gotA); // 回退刚才扣的 A
                return false;
            }
        }

        // 2. 给产出
        giveItem(tr.resultId, tr.resultCount);
        // 3. 更新村民状态
        tr.uses++;
        tr.demand++;
        villager.addVillagerXp(tr.xp);
        // 4. 回写界面（先刷新结果槽，售罄后要变成空）
        fillMerchantResult(s, villager);
        sendProcessorContent(windowId, s.slots, 3);
        sendTradeList(windowId, villager);
        AdvancementManager.onVillagerTrade(this);
        StatisticsManager.add(this, "custom", "traded_with_villager", 1);
        return true;
    }

    /** 先从商人容器槽(idx 2或4)扣，再从玩家背包扣；返回实际扣除数。 */
    private int takeFromMerchantOrInventory(MerchantSession s, int itemId, int need, int slotBase) {
        int got = 0;
        int inSlot = s.slots[slotBase];
        if (inSlot == itemId && s.slots[slotBase + 1] > 0) {
            int take = Math.min(s.slots[slotBase + 1], need);
            s.slots[slotBase + 1] -= take;
            if (s.slots[slotBase + 1] <= 0) { s.slots[slotBase] = 0; s.slots[slotBase + 1] = 0; }
            got += take;
        }
        while (got < need) {
            int removed = removeFromInventory(itemId, 1);
            if (removed <= 0) break;
            got += removed;
        }
        return got;
    }

    private void refundToInventory(int itemId, int count) {
        if (count > 0) giveItem(itemId, count);
    }

    /** 从玩家背包(9..44)移除最多 count 个 itemId，返回移除数。 */
    private int removeFromInventory(int itemId, int count) {
        int removed = 0;
        for (int i : PICKUP_SLOT_ORDER) {
            if (removed >= count) break;
            if (data.inventoryIds[i] == itemId && data.inventoryCounts[i] > 0) {
                int take = Math.min(data.inventoryCounts[i], count - removed);
                data.inventoryCounts[i] -= take;
                if (data.inventoryCounts[i] <= 0) { data.inventoryIds[i] = 0; data.inventoryCounts[i] = 0; }
                removed += take;
            }
        }
        if (removed > 0) sendInventoryUpdate();
        return removed;
    }

    private int merchantToPlayerSlot(int slot) {
        if (slot < 3) return -1; // 0,1,2 为商人容器槽
        int ps = 9 + (slot - 3);
        return ps > 44 ? -1 : ps;
    }

    /** #15 信标支付物白名单（原版 ItemTags.BEACON_PAYMENT_ITEMS）。 */
    private static boolean isBeaconPayment(String name) {
        return name != null && (name.equals("iron_ingot") || name.equals("gold_ingot")
            || name.equals("emerald") || name.equals("diamond") || name.equals("netherite_ingot"));
    }

    /** #29 发送命令方块数据: 通过 block_entity_data(0x09) 下发 Command/Mode/Conditional/Auto/LastOutput,
     *  客户端据此渲染编辑器 UI(原版客户端打开 command block 菜单即请求此数据)。 */
    private void sendCommandBlockData(ContainerStore.Pos pos, boolean canEdit) {
        Chunk cChunk = WorldManager.getChunk(pos.dim(), pos.x() >> 4, pos.z() >> 4);
        if (cChunk == null) return;
        ContainerStore.CommandBlockData cbd = ContainerStore.commandBlock(pos);
        org.cloudburstmc.nbt.NbtMapBuilder cb = org.cloudburstmc.nbt.NbtMap.builder();
        cb.putString("id", "minecraft:command_block");
        cb.putInt("x", pos.x()); cb.putInt("y", pos.y()); cb.putInt("z", pos.z());
        cb.putString("Command", cbd.command);
        // 原版 CommandBlockEntity.Mode 序数: 0=SEQUENCE(脉冲), 1=AUTO(连锁), 2=REDSTONE(重复)。
        // NBT 无独立 mode 键: auto=1 表示连锁(auto), powered=1 表示红石(重复), 均 0 为脉冲。
        cb.putByte("auto", (byte) (cbd.mode == 1 ? 1 : 0));
        cb.putByte("powered", (byte) (cbd.mode == 2 ? 1 : 0));
        cb.putByte("conditionMet", (byte) (cbd.conditional ? 1 : 0));
        cb.putByte("TrackOutput", (byte) (cbd.trackOutput ? 1 : 0));
        cb.putString("LastOutput", cbd.lastOutput == null ? "" : cbd.lastOutput);
        // 权限: 客户端根据 CanExecute 判断按钮是否可点(原版 uses "customName" 无关)。
        cb.putByte("CanExecute", (byte) (canEdit ? 1 : 0));
        org.cloudburstmc.nbt.NbtMap nbt = cb.build();
        cChunk.setBlockEntity(pos.x() & 15, pos.y(), pos.z() & 15, nbt);
        // 1.21.11: block_entity_data = 0x06 (曾误用 0x09=boss_bar -> 客户端按 boss_event 解码
        // 报 "Index 23 out of bounds for length 6" 直接断开)。
        sendPacket(ctx, 0x06, pb -> {
            pb.writePosition(pos.x(), pos.y(), pos.z());
            pb.writeVarInt(com.CharunCore.server.utils.RegistryHelper.blockEntityTypeId("command_block"));
            pb.writeAnonymousNbt(nbt);
        });
    }

    /** #29 处理 serverbound update_command_block(0x35): pos + command + mode + flags。
     *  协议 Mode 枚举(原版 CommandBlockEntity.Mode 序数): 0=SEQUENCE(连锁), 1=AUTO(循环), 2=REDSTONE(脉冲)。
     *  内部 cbd.mode 约定: 1=连锁, 2=循环, 0=脉冲(与 RedstoneEngine 重载回读一致)。 */
    private void handleSetCommandBlock(int[] pos, String command, int mode, byte flags) {
        ContainerStore.Pos cp = new ContainerStore.Pos(this.currentDim, pos[0], pos[1], pos[2]);
        ContainerStore.CommandBlockData cbd = ContainerStore.commandBlock(cp);
        if (!cbd.hasPermission && gameMode != 1 && opLevel() < 2) return; // 无权限拒收
        cbd.command = command == null ? "" : command;
        int internalMode = switch (mode) {
            case 0 -> 1;  // SEQUENCE -> 连锁
            case 1 -> 2;  // AUTO -> 循环
            default -> 0; // REDSTONE -> 脉冲
        };
        cbd.mode = internalMode;
        cbd.trackOutput = (flags & 1) != 0;
        cbd.conditional = (flags & 2) != 0;
        cbd.auto = (flags & 4) != 0;
        cbd.version++;
        // Bug19 修复: 原版脉冲/循环/连锁是三个不同方块(command_block/chain/repeating),
        // 客户端 UI 切模式后经 update_command_block 上报 mode, 服务端必须把方块状态
        // 换成对应方块(保留朝向等属性)。曾按旧序理解(1=连锁,2=循环) -> 点循环出连锁、
        // 点连锁出脉冲, 观感即"无法调成循环或连锁"。
        String wantBlock = switch (internalMode) {
            case 1 -> "chain_command_block";
            case 2 -> "repeating_command_block";
            default -> "command_block";
        };
        int curState = WorldManager.getBlockState(this.currentDim, pos[0], pos[1], pos[2]);
        String curBlock = BlockStateHelper.getName(curState);
        if ((curBlock.equals("command_block") || curBlock.equals("chain_command_block")
                || curBlock.equals("repeating_command_block")) && !wantBlock.equals(curBlock)) {
            int newState = BlockStateHelper.getDefault(wantBlock);
            for (String prop : new String[]{"facing", "conditional", "powered"}) {
                String v = BlockStateHelper.getProp(curState, prop);
                if (v != null && BlockStateHelper.getProp(newState, prop) != null) {
                    newState = BlockStateHelper.withProp(newState, prop, v);
                }
            }
            String condWant = cbd.conditional ? "true" : "false";
            if (BlockStateHelper.getProp(newState, "conditional") != null) {
                newState = BlockStateHelper.withProp(newState, "conditional", condWant);
            }
            WorldManager.setBlock(this.currentDim, pos[0], pos[1], pos[2], newState);
            broadcastBlockChange(this.currentDim, pos[0], pos[1], pos[2], newState);
            RedstoneEngine.onBlockChanged(this.currentDim, pos[0], pos[1], pos[2]);
        }
        // 写回 BE 持久化
        Chunk cChunk = WorldManager.getChunk(cp.dim(), pos[0] >> 4, pos[2] >> 4);
        if (cChunk != null) {
            org.cloudburstmc.nbt.NbtMap cbe = cChunk.getBlockEntity(pos[0] & 15, pos[1], pos[2] & 15);
            org.cloudburstmc.nbt.NbtMapBuilder cbb = org.cloudburstmc.nbt.NbtMap.builder();
            if (cbe != null) for (String k : cbe.keySet()) cbb.put(k, cbe.get(k));
            cbb.putString("Command", cbd.command);
            cbb.putByte("auto", (byte) internalMode);
            cbb.putByte("conditionMet", (byte) (cbd.conditional ? 1 : 0));
            cbb.putByte("TrackOutput", (byte) (cbd.trackOutput ? 1 : 0));
            cChunk.setBlockEntity(pos[0] & 15, pos[1], pos[2] & 15, cbb.build());
        }
        sendFeedback("命令方块已更新: /" + cbd.command, "green");
    }

    /** #15 处理 set_beacon_effect(0x33)：校验金字塔层数 + 支付物后写入效果并广播。 */
    private void handleSetBeaconEffect(int primary, int secondary) {
        if (beaconWindowId < 0) return;
        ContainerStore.Pos pos = openBeacons.get(beaconWindowId);
        if (pos == null) return;
        ContainerStore.BeaconData bd = ContainerStore.beacon(pos);
        // Bug11 修复: 选效果时实时重算金字塔层数(曾只在打开 UI 时算一次,
        // 后补的金字塔/层数变化导致 levels 恒为 0 -> 点击确认永远被拒)。
        bd.levels = computeBeaconLevels(pos.dim(), pos.x(), pos.y(), pos.z());
        // #11 二轮诊断: 确认服务端是否收到选择、条件为何被拒
        System.out.println("[信标诊断] primary=" + primary + " secondary=" + secondary
            + " levels=" + bd.levels + " payment=" + bd.payment
            + " payItem=" + bd.paymentSlot[0] + "x" + bd.paymentSlot[1]);
        if (!bd.payment || bd.paymentSlot[0] <= 0) return;
        if (bd.levels < 1) return;
        if (secondary > -1 && bd.levels < 4) secondary = -1;
        // 主效果范围: 0 基注册表 id, -1 = 无效果
        if (primary < -1 || primary > 32) primary = -1;
        if (secondary < -1 || secondary > 32) secondary = -1;
        if (primary == secondary && primary != -1) secondary = -1;

        bd.primary = primary;
        bd.secondary = secondary;
        // 消耗支付物(取 1 个)
        bd.paymentSlot[1]--;
        if (bd.paymentSlot[1] <= 0) { bd.paymentSlot[0] = 0; bd.paymentSlot[1] = 0; bd.payment = false; }
        bd.version++;
        // 写回信标 BE(Primary/Secondary/Levels) 以便持久化
        Chunk bChunk = WorldManager.getChunk(pos.dim(), pos.x() >> 4, pos.z() >> 4);
        if (bChunk != null) {
            org.cloudburstmc.nbt.NbtMap bbe = bChunk.getBlockEntity(pos.x() & 15, pos.y(), pos.z() & 15);
            org.cloudburstmc.nbt.NbtMapBuilder bb = org.cloudburstmc.nbt.NbtMap.builder();
            if (bbe != null) for (String k : bbe.keySet()) bb.put(k, bbe.get(k));
            bb.putInt("Primary", primary);
            bb.putInt("Secondary", secondary);
            bb.putInt("Levels", bd.levels);
            bChunk.setBlockEntity(pos.x() & 15, pos.y(), pos.z() & 15, bb.build());
        }
        sendContainerProperty(beaconWindowId, 0, bd.levels);
        sendContainerProperty(beaconWindowId, 1, primary);
        sendContainerProperty(beaconWindowId, 2, secondary);
        sendSlotUpdate(beaconWindowId, 0);
        // 施放效果到信标周围 30 格内玩家（简化：直接提示，效果施加受架构限制）。
        applyBeaconEffectToPlayers(pos);
        if (bd.levels > 0) AdvancementManager.onConstructBeacon(this, bd.levels);
    }

    /** #15 信标效果施加（架构近似）：主效果 I 级、副效果 II 级，持续 4 秒，范围 30 格。
     *   #11 强化: 同时写入服务端 activeEffects, 使 buff 实际生效(不止客户端图标)。 */
    private void applyBeaconEffectToPlayers(ContainerStore.Pos pos) {
        ContainerStore.BeaconData bd = ContainerStore.beacon(pos);
        int levels = bd.levels;
        if (levels < 1) return;
        int range = 10 + levels * 10; // 原版: 10 + 层数*10
        for (NetworkHandler p : players.values()) {
            if (p.ctx == null || !p.ctx.channel().isActive() || p.currentDim != pos.dim()) continue;
            int dx = (int) (p.x - pos.x()), dz = (int) (p.z - pos.z());
            if (dx * dx + dz * dz > range * range) continue;
            // 原版：主效果 amp 0、副效果只有 4 层才有、主副相同则主效果升 II 级
            int[] eff = ContainerStore.beaconEffectsFor(bd.primary, bd.secondary, levels);
            if (eff[0] < 0) continue;
            applyEffectToPlayer(p, eff[0], eff[1], ContainerStore.beaconDuration(levels));
            if (eff[2] >= 0) applyEffectToPlayer(p, eff[2], eff[3], ContainerStore.beaconDuration(levels));
        }
    }

    /** Bug11: 信标 buff 周期性重施加(原版 BeaconBlockEntity 每 80 tick 给范围内玩家上效果,
     *  曾只在点击确认瞬间施加一次 4 秒 -> 玩家几乎察觉不到 buff = "无法受到该效果的 buff")。 */
    public static void beaconEffectTick() {
        if ((int) (com.CharunCore.server.Main.worldAge % 80) != 0) return;
        for (var e : ContainerStore.beaconEntries()) {
            ContainerStore.BeaconData bd = e.getValue();
            if (bd == null || bd.primary < 0) continue;
            ContainerStore.Pos pos = e.getKey();
            // ★★★【#11】每轮**从世界重算**金字塔层数（原版 `BeaconBlockEntity.tick` → `updateBase`）。
            //   旧实现读 BE 里的 `Levels`（只在"打开 UI / 确认效果"时写一次）⇒ 金字塔后补、
            //   或从未确认过效果（BE 无 `Levels`）时层数恒 0 ⇒ **效果永远不生效**。
            int levels = ContainerStore.beaconLevels(pos.dim(), pos.x(), pos.y(), pos.z());
            if (levels != bd.levels) { bd.levels = levels; bd.version++; }
            if (levels < 1) continue;

            int[] eff = ContainerStore.beaconEffectsFor(bd.primary, bd.secondary, levels);
            if (eff[0] < 0) continue;
            int range = 10 + levels * 10;
            int duration = ContainerStore.beaconDuration(levels);
            for (NetworkHandler p : players.values()) {
                if (p.ctx == null || !p.ctx.channel().isActive() || p.isDead
                        || p.currentDim != pos.dim()) continue;
                double dx = p.x - pos.x(), dz = p.z - pos.z();
                double dy = p.y - pos.y();
                if (dx * dx + dy * dy + dz * dz > (double) range * range) continue;
                p.applyEffectToPlayer(p, eff[0], eff[1], duration);
                if (eff[2] >= 0) p.applyEffectToPlayer(p, eff[2], eff[3], duration);
            }
        }
    }

    /** 给玩家施加状态效果（实体状态效果系统的基础实现，供信标/药水共用）。
     *  #11 修复: 同时写入 activeEffects, 让 buff 真正在服务端/客户端生效。 */
    private static void applyEffectToPlayer(NetworkHandler p, int effectId, int amplifier, int durationTicks) {
        if (effectId < 0 || p.data == null) return;
        // 原版 ClientboundUpdateMobEffectPacket(0x82 entity_effect):
        // entityId VarInt + effect(registry id, VarInt id+1) + amplifier VarInt + duration VarInt + flags Byte。
        // flags: 1=ambient 2=visible 4=show_icon -> 7 表示可见+图标。
        if (p.ctx == null || !p.ctx.channel().isActive()) return;
        p.sendPacket(p.ctx, 0x82, pb -> {
            pb.writeVarInt(p.eid);
            pb.writeVarInt(effectId); // 0 基 mob_effect 注册表 id
            pb.writeVarInt(amplifier);
            pb.writeVarInt(durationTicks);
            pb.writeByte(7);
        });
        // 同步给其他玩家
        for (NetworkHandler o : players.values()) {
            if (o == p || o.ctx == null || !o.ctx.channel().isActive()) continue;
            if (o.currentDim != p.currentDim) continue;
            o.sendPacket(o.ctx, 0x82, pb -> {
                pb.writeVarInt(p.eid);
                pb.writeVarInt(effectId);
                pb.writeVarInt(amplifier);
                pb.writeVarInt(durationTicks);
                pb.writeByte(7);
            });
        }
        // 服务端 buff 实际生效
        String en = effectNameById(effectId);
        if (en != null) p.addEffect(en, amplifier, durationTicks);
    }

    private int[] getMerchantContents(int windowId) {
        MerchantSession s = openMerchants.get(windowId);
        return s == null ? new int[6] : s.slots;
    }

    /** Bug11: 区块加载时从 BE 注册信标 —— beaconEffectTick 遍历 ContainerStore 的信标表,
     *  曾只在打开 UI 时注册 -> 重启后信标静默失效("效果不能保存")。 */
    public static void registerBeaconFromBE(ContainerStore.Pos pos, org.cloudburstmc.nbt.NbtMap be) {
        ContainerStore.BeaconData bd = ContainerStore.beacon(pos);
        if (be.containsKey("Primary")) bd.primary = be.getInt("Primary", -1);
        if (be.containsKey("Secondary")) bd.secondary = be.getInt("Secondary", -1);
        if (be.containsKey("Levels")) bd.levels = be.getInt("Levels", 0);
        bd.version++;
    }

    // ── 附魔台书架计数 ──────────────────────────────────────────────────────
    private int computeBookshelfCount(int x, int y, int z) {
        // Bug41: 原版 EnchantingTableBlock.BOOKSHELF_OFFSETS = [-2..2]^2 环圈(|dx|==2 或 |dz|==2) × dy∈{0,1}
        // 共 32 个候选位, 中间隔断检查在书架自身高度 dy 处(曾漏同层斜角 -> 满环书架只数到 4 个)。
        int count = 0;
        for (int dy = 0; dy <= 1; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (Math.abs(dx) != 2 && Math.abs(dz) != 2) continue;
                    int s = WorldManager.getBlockState(this.currentDim, x + dx, y + dy, z + dz);
                    String sn = BlockStateHelper.getName(s);
                    if (!"bookshelf".equals(sn) && !"chiseled_bookshelf".equals(sn)) continue;
                    // 中间隔断须为可穿透方块(原版 #enchantment_power_transmitter: air/水/花草等)
                    int m = WorldManager.getBlockState(this.currentDim, x + dx / 2, y + dy, z + dz / 2);
                    String mn = BlockStateHelper.getName(m);
                    boolean transmitter = "air".equals(mn) || "water".equals(mn)
                        || (mn != null && BlockStateHelper.isReplaceable(mn));
                    if (transmitter) count++;
                }
            }
        }
        return Math.min(15, count);
    }

    // ── 0x10 容器按钮点击 (附魔台选项选择) ─────────────────────────────────
    private void handleContainerButtonClick(int windowId, int buttonId) {
        // #18 切石机: 0x10 button click = 选择左侧样式列表中的配方 (原版 StonecutterMenu.clickMenuButton)。
        if (openStonecutters.containsKey(windowId)) {
            ContainerStore.StonecutterData sd = getStonecutterData(windowId);
            if (sd == null || buttonId < 0) return;
            if (buttonId < sd.candidates.length) {
                sd.selectedIndex = buttonId;
                sd.slots[2] = sd.candidates[buttonId];
                sd.slots[3] = 1;
                sd.version++;
                sendProcessorContent(windowId, sd.slots, 2);
            }
            return;
        }
        if (!openEnchanting.containsKey(windowId)) return;
        if (buttonId < 0 || buttonId > 2) return;
        ContainerStore.EnchantingData ed = getEnchantingData(windowId);
        if (ed == null) return;
        if (ed.optionEnchList[buttonId] == null || ed.optionEnchList[buttonId].isEmpty()) return;
        boolean creative = gameMode == 1;
        int cost = ed.optionCost[buttonId];
        // Bug26 修复: 原版 hasInfiniteMaterials(创造)无视经验等级与青金石数量限制,
        // 曾一律按生存校验 -> 创造模式点击选项无任何反应。
        if (!creative && data.xpLevel < cost) return;
        int lapisCount = ed.slots[3];
        int lapisNeed = buttonId + 1; // 原版: 顶部1/中部2/底部3
        if (!creative && lapisCount < lapisNeed) return; // 青金石不足
        int inId = ed.slots[0], inCount = ed.slots[1];
        if (inId <= 0 || inCount <= 0) return;
        if (!creative && !hasEmptySlot()) return; // 背包需有空位

        // 扣经验等级 / 扣青金石 / 扣输入物品
        if (!creative) {
            data.xpLevel -= cost;
            sendExperienceUpdate();
            ed.slots[3] -= lapisNeed;
            if (ed.slots[3] <= 0) { ed.slots[2] = 0; ed.slots[3] = 0; }
            ed.slots[1]--;
            if (ed.slots[1] <= 0) { ed.slots[0] = 0; ed.slots[1] = 0; writeContMeta(ed.meta, 0, null); }
        } else {
            // 创造: 输入物品不消耗, 附魔结果直接进背包
        }
        ed.version++;

        giveEnchantedItem(inId, 1, ed.optionEnchList[buttonId]);
        AdvancementManager.onEnchantItem(this,
            BlockManager.itemIdToName(inId));
        this.enchantSeed = new java.util.Random().nextLong(); // 一次附魔后重掷(原版)
        recomputeEnchanting(windowId);
        // #44 修复: 附魔台仅 2 容器槽(物品+青金石), 曾误用 3 -> 客户端背包槽位错位一格,
        // 附魔后界面刷新错乱/无法继续。打开时用 2, 点击后也必须用 2。
        sendProcessorContent(windowId, ed.slots, 2);
    }

    private boolean hasEmptySlot() {
        for (int i : PICKUP_SLOT_ORDER) {
            if (data.inventoryIds[i] == 0 || data.inventoryCounts[i] == 0) return true;
        }
        return false;
    }

    private int giveEnchantedItem(int itemId, int count,
                                  java.util.List<EnchantSystem.EnchantInstance> enchants) {
        int slot = -1;
        for (int i : PICKUP_SLOT_ORDER) {
            if (data.inventoryIds[i] == 0 || data.inventoryCounts[i] == 0) { slot = i; break; }
        }
        if (slot < 0) return -1;
        // 书作为输入 → 产出附魔书(物品 id 改为 enchanted_book)
        String inName = BlockManager.itemIdToName(itemId);
        int outId = itemId;
        if ("book".equals(inName)) {
            int eb = BlockManager.getItemIdByName("enchanted_book");
            if (eb > 0) outId = eb;
        }
        data.inventoryIds[slot] = outId;
        data.inventoryCounts[slot] = count;
        // 应用全部附魔（原版一个选项可含 1-3 个；曾只写第一个）
        if (enchants != null) {
            for (EnchantSystem.EnchantInstance e : enchants) {
                if (e == null) continue;
                data.inventoryEnchants[slot].put(e.enchantId, e.level);
            }
        }
        sendSlotUpdate(0, slot);
        return slot;
    }

    // ── 附魔台: 根据输入物品 + 书架数 + 玩家等级重新计算 3 个选项 ──────────
    private void recomputeEnchanting(int windowId) {
        ContainerStore.EnchantingData ed = getEnchantingData(windowId);
        if (ed == null) return;
        // #44 修复: 每次重算时重新扫描周围书架(放书架后即使 UI 已打开, 选项等级也应上升;
        // 曾只在打开时算一次 -> 摆好书架再放物品/重开仍用旧书架数)。
        ContainerStore.Pos epos = openEnchanting.get(windowId);
        if (epos != null) {
            ed.bookshelfCount = computeBookshelfCount(epos.x(), epos.y(), epos.z());
        }
        int inId = ed.slots[0], inCount = ed.slots[1];
        if (inId <= 0 || inCount <= 0) {
            for (int i = 0; i < 3; i++) { ed.optionEnchant[i] = 0; ed.optionLevel[i] = 0; ed.optionCost[i] = 0; }
            sendContainerProperty(windowId, 3, new java.util.Random().nextInt()); // 3: seed
            for (int i = 0; i < 3; i++) {
                sendContainerProperty(windowId, i, 0);       // 0-2: cost
                sendContainerProperty(windowId, 4 + i, -1);  // 4-6: enchantClue(-1=无)
                sendContainerProperty(windowId, 7 + i, -1);  // 7-9: levelClue(-1=无)
            }
            return;
        }
        String itemName = BlockManager.itemIdToName(inId);
        long seed = this.enchantSeed; // 稳定种子: 选项随交互不乱跳
        EnchantSystem.Option[] opts =
            EnchantSystem.compute(itemName, ed.bookshelfCount, data.xpLevel, seed);
        for (int i = 0; i < 3; i++) {
            ed.optionEnchant[i] = opts[i].enchantId;
            ed.optionLevel[i] = opts[i].level;
            ed.optionCost[i] = opts[i].cost;
            ed.optionEnchList[i] = new java.util.ArrayList<>(opts[i].enchantments);
        }
        // 原版 EnchantmentMenu data slot 顺序：0-2=cost、3=seed、4-6=enchantClue(附魔注册表id)、7-9=levelClue。
        // 曾把 seed 发到 0、cost 发到 1-3、等级发到 4-6 → 成本/附魔名/等级全错位。
        for (int i = 0; i < 3; i++) {
            sendContainerProperty(windowId, i, ed.optionCost[i]);       // 0-2: 所需经验等级
        }
        sendContainerProperty(windowId, 3, (int) (seed & 0x7fffffff)); // 3: 附魔种子
        for (int i = 0; i < 3; i++) {
            sendContainerProperty(windowId, 4 + i, ed.optionEnchant[i]); // 4-6: 附魔注册表 id
            sendContainerProperty(windowId, 7 + i, ed.optionLevel[i]);   // 7-9: 附魔等级
        }
    }

    // ── 锻造台: 钻石装备 + 下界合金锭 → 下界合金装备 ──────────────────────
    // ── 锻造台 (原版 SmithingMenu): 槽 0=模板 1=基础装备 2=附加材料 3=结果 ──
    private void recomputeSmithing(int windowId) {
        ContainerStore.SmithingData sd = getSmithingData(windowId);
        if (sd == null) return;
        int templateId = sd.slots[0], baseId = sd.slots[2], addId = sd.slots[4];
        sd.slots[6] = 0; sd.slots[7] = 0;
        sd.outTrimMaterial = -1; sd.outTrimPattern = -1;
        // Bug14: 结果槽组件继承基础装备组件(下界合金升级/纹饰都要保留附魔/改名/耐久)
        writeContMeta(sd.meta, 3, contMeta(sd.meta, 1));
        if (baseId > 0 && addId > 0) {
            String baseName = BlockManager.itemIdToName(baseId);
            String addName = BlockManager.itemIdToName(addId);
            String templateName = templateId > 0 ? BlockManager.itemIdToName(templateId) : null;
            // #19 模板校验: 下界合金升级需 netherite_upgrade_smithing_template(原版)。
            boolean netheriteUpgrade = templateId <= 0
                || "netherite_upgrade_smithing_template".equals(templateName)
                || "netherite_upgrade".equals(templateName);
            if (netheriteUpgrade && baseName != null && baseName.startsWith("diamond_") && "netherite_ingot".equals(addName)) {
                String resultName = "netherite_" + baseName.substring("diamond_".length());
                int rid = BlockManager.getItemIdByName(resultName);
                if (rid > 0) { sd.slots[6] = rid; sd.slots[7] = 1; }
            } else if (templateName != null && templateName.endsWith("_smithing_template")
                    && !"netherite_upgrade_smithing_template".equals(templateName)
                    && isArmorForTrim(baseName) && isTrimMaterial(addName)) {
                // 盔甲纹饰: 模板(非升级) + 盔甲 + 材料 -> 输出盔甲(带 trim 组件)。
                // 原版 SmithingTrimRecipe: 附加材料经 TrimMaterials.getFromIngredient 匹配。
                // trimMaterialId/trimPatternId 返回 0 基注册表 id(amethyst/bolt=0), 仅在均有效时出结果。
                int tm = trimMaterialId(addName);
                int tp = trimPatternId(templateName);
                if (tm >= 0 && tp >= 0) {
                    sd.slots[6] = baseId; sd.slots[7] = 1;
                    sd.outTrimMaterial = tm;
                    sd.outTrimPattern = tp;
                }
            }
        }
        sd.version++;
        sendSmithingContent(windowId, sd);
    }

    /** 锻造台窗口: 结果槽带完整组件(继承基础装备 + 纹饰 trim)下发。 */
    private void sendSmithingContent(int windowId, ContainerStore.SmithingData sd) {
        int[] c = sd.slots;
        int tpl = c[0], tpc = c[1], base = c[2], bc = c[3], add = c[4], ac = c[5], res = c[6], rc = c[7];
        boolean tplBook = "enchanted_book".equals(BlockManager.itemIdToName(tpl));
        boolean addBook = "enchanted_book".equals(BlockManager.itemIdToName(add));
        ItemMeta tplMeta = contMeta(sd.meta, 0);
        ItemMeta baseMeta = contMeta(sd.meta, 1);
        ItemMeta addMeta = contMeta(sd.meta, 2);
        ItemMeta resMeta = contMeta(sd.meta, 3);
        boolean resBook = "enchanted_book".equals(BlockManager.itemIdToName(res));
        boolean hasTrim = sd.outTrimMaterial >= 0 && sd.outTrimPattern >= 0;
        sendPacket(ctx, 0x12, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(0);
            pb.writeVarInt(4 + 36);
            writeStackWithMeta(pb, tpl, tpc, tplMeta);
            writeStackWithMeta(pb, base, bc, baseMeta);
            writeStackWithMeta(pb, add, ac, addMeta);
            // Bug4/33: 模板/附加材料也按存储组件下发(放入带附魔物品不再显示白板)。
            // 结果槽 = 继承的基础组件 + 可选 trim。
            if (hasTrim) {
                int[] rp = parsePotionEx(resMeta.potion());
                pb.writeStackWithComponents(res, rc,
                        resMeta.enchants().isEmpty() ? null : resMeta.enchants(), resBook,
                        rp[0], rp[1], rp[2], resMeta.customName(), resMeta.damage(),
                        sd.outTrimMaterial, sd.outTrimPattern, rp[3]);
            } else {
                writeStackWithMeta(pb, res, rc, resMeta);
            }
            for (int ps = 9; ps <= 44; ps++) writePlayerSlot(pb, ps);
            writeCarriedSlot(pb);
        });
    }

    /** #19 可纹饰的盔甲(原版: 头盔/胸甲/护腿/靴子)。 */
    private static boolean isArmorForTrim(String name) {
        if (name == null) return false;
        return (name.endsWith("_helmet") || name.endsWith("_chestplate")
            || name.endsWith("_leggings") || name.endsWith("_boots"))
            && !name.startsWith("leather_");
    }

    // ────────────────────────── #17 盔甲穿戴 ──────────────────────────

    /**
     * #17 盔甲物品 -> 玩家装备槽号（原版 {@code Player#getEquipmentSlotForItem} 的盔甲分支）。
     *
     * <p>玩家背包槽位约定（46 格）：{@code 5}=头盔 {@code 6}=胸甲 {@code 7}=护腿 {@code 8}=靴子，
     * {@code 9..35}=主背包 {@code 36..44}=快捷栏 {@code 45}=副手。
     *
     * <p>注意 {@code elytra} 在原版走 {@code EquipmentSlot.CHEST}，但它**不以
     * {@code _chestplate} 结尾**，必须单独判；{@code turtle_helmet} / {@code netherite_helmet}
     * 等以 {@code _helmet} 结尾，已被通配覆盖。{@code wolf_armor} 是给狼的，不属于玩家槽位。
     *
     * @return 装备槽号；不是玩家可穿戴的盔甲时返回 {@code -1}
     */
    public static int armorSlotForItem(String name) {
        if (name == null) return -1;
        if (name.equals("elytra")) return 6;
        if (name.endsWith("_helmet")) return 5;
        if (name.endsWith("_chestplate")) return 6;
        if (name.endsWith("_leggings")) return 7;
        if (name.endsWith("_boots")) return 8;
        return -1;
    }

    /**
     * #17 原版 {@code ArmorItem#swapWithEquipmentSlot}：把主手物品与**它自己对应的**装备槽
     * 整体互换 —— id / 数量 / 全部物品组件（附魔、药水、自定义名、耐久、纹饰、lore、
     * 不可破坏、光效）一起换，随后同步两个槽位并把装备广播给周围玩家。
     *
     * <p>装备槽由物品名**内部推导**（{@link #armorSlotForItem}），所以不存在"把头盔塞进
     * 胸甲槽"这种误用；非盔甲物品直接返回 {@code false} 且不改动任何状态。
     *
     * <p>互换而非"复制"：手上换下来的是原先穿在身上的那件，装备槽换上的是主手那件。
     * 因此手上原本为空时，装备后主手自然变空（原版行为）。
     *
     * <p>测试钩子：从 {@code use_item} 分支抽出，使无头测试能走**同一条**链路。
     *
     * @param heldSlot 主手所在背包槽（{@code 36 + heldItemSlot}）
     * @return 是否真的发生了穿戴
     */
    boolean equipArmorFromHand(int heldSlot) {
        if (data == null) return false;
        if (heldSlot < 0 || heldSlot >= 46) return false;
        if (data.inventoryCounts[heldSlot] <= 0) return false;
        int armorSlot = armorSlotForItem(BlockManager.itemIdToName(data.inventoryIds[heldSlot]));
        if (armorSlot < 0) return false;

        int hi = data.inventoryIds[heldSlot],  hc = data.inventoryCounts[heldSlot];
        int ai = data.inventoryIds[armorSlot], ac = data.inventoryCounts[armorSlot];
        ItemMeta hm = playerSlotMeta(heldSlot);
        ItemMeta am = playerSlotMeta(armorSlot);

        data.inventoryIds[heldSlot] = ai;
        data.inventoryCounts[heldSlot] = ac;
        data.inventoryIds[armorSlot] = hi;
        data.inventoryCounts[armorSlot] = hc;
        writePlayerSlotMeta(heldSlot, am);
        writePlayerSlotMeta(armorSlot, hm);

        sendSlotUpdate(0, heldSlot);
        sendSlotUpdate(0, armorSlot);
        broadcastEquipment();
        return true;
    }

    /** #19 纹饰材料(原版 TrimMaterials, 简化映射): emerald/diamond/iron/gold/quartz/redstone/lapis/copper/amethyst/netherite/resin。 */
    private static boolean isTrimMaterial(String name) {
        return switch (name) {
            case "emerald","diamond","iron_ingot","gold_ingot","quartz","redstone","lapis_lazuli",
                 "copper_ingot","amethyst_shard","netherite_ingot","resin_brick" -> true;
            default -> false;
        };
    }

    // 原版 1.21.11 trim_material 注册表 id（来自 dumped_registries/reg_4.bin 的真实客户端注册顺序）。
    // 客户端按此 bin 顺序分配 id: amethyst=0,copper=1,diamond=2,emerald=3,gold=4,iron=5,lapis=6,netherite=7,quartz=8,redstone=9,resin=10
    private static int trimMaterialId(String name) {
        return switch (name) {
            case "amethyst_shard" -> 0;
            case "copper_ingot" -> 1;
            case "diamond" -> 2;
            case "emerald" -> 3;
            case "gold_ingot" -> 4;
            case "iron_ingot" -> 5;
            case "lapis_lazuli" -> 6;
            case "netherite_ingot" -> 7;
            case "quartz" -> 8;
            case "redstone" -> 9;
            case "resin_brick" -> 10;
            default -> -1;
        };
    }

    // 原版 1.21.11 trim_pattern 注册表 id（来自 dumped_registries/reg_3.bin 的真实客户端注册顺序）。
    // bolt=0,coast=1,dune=2,eye=3,flow=4,host=5,raiser=6,rib=7,sentry=8,shaper=9,silence=10,snout=11,
    // spire=12,tide=13,vex=14,ward=15,wayfinder=16,wild=17
    private static int trimPatternId(String templateName) {
        return switch (templateName) {
            case "bolt_armor_trim_smithing_template" -> 0;
            case "coast_armor_trim_smithing_template" -> 1;
            case "dune_armor_trim_smithing_template" -> 2;
            case "eye_armor_trim_smithing_template" -> 3;
            case "flow_armor_trim_smithing_template" -> 4;
            case "host_armor_trim_smithing_template" -> 5;
            case "raiser_armor_trim_smithing_template" -> 6;
            case "rib_armor_trim_smithing_template" -> 7;
            case "sentry_armor_trim_smithing_template" -> 8;
            case "shaper_armor_trim_smithing_template" -> 9;
            case "silence_armor_trim_smithing_template" -> 10;
            case "snout_armor_trim_smithing_template" -> 11;   // 猪鼻纹饰
            case "spire_armor_trim_smithing_template" -> 12;
            case "tide_armor_trim_smithing_template" -> 13;
            case "vex_armor_trim_smithing_template" -> 14;
            case "ward_armor_trim_smithing_template" -> 15;
            case "wayfinder_armor_trim_smithing_template" -> 16;
            case "wild_armor_trim_smithing_template" -> 17;
            default -> -1;
        };
    }

    // ── 铁砧: 重命名 + 附魔书合并 + 同种物品修复/合并(原版行为) ──
    /** Bug3/6/12/31: 按原版 AnvilMenu.createResult 重写。
     *  原版逻辑(mapping/remapped_server_1.21.11.jar.src/net/minecraft/world/inventory/AnvilMenu.java):
     *  - 同种可损伤物品合并: 剩余耐久 = r1 + r2 + max*12%, 新损伤 = max - n (clamp>=0, 仅在变好时生效, +2 级)
     *  - 附魔书/物品附魔转移: 同级则 +1, 否则取高; clamp 到 max_level; 消耗 = anvil_cost(书减半,min 1) * 结果等级
     *  - 互斥组附魔冲突时该条不施加(且全部冲突+无修复 -> 无结果)
     *  - 改名: 与当前显示名不同才计 1 级; 清空输入框 = 去掉自定义名
     *  - 可堆叠非工具同物合并: 原版不允许(直接无结果) */
    private void recomputeAnvil(int windowId) {
        ContainerStore.AnvilData ad = getAnvilData(windowId);
        if (ad == null) return;
        int leftId = ad.slots[0], leftCount = ad.slots[1];
        int rightId = ad.slots[2], rightCount = ad.slots[3];
        ad.slots[4] = 0; ad.slots[5] = 0; ad.cost = 0;
        ad.outId = 0; ad.outCount = 0;
        java.util.Map<Integer, Integer> freshOut = new java.util.HashMap<>();
        ad.outEnchants = freshOut;
        ad.outName = null;
        ad.outDamage = 0;
        // 书页跟随左槽(改名/附魔合并都不改内容); 无书则保持 null
        ad.outPages = ad.leftPages == null ? null : ad.leftPages.clone();
        ad.outBookTitle = ad.leftBookTitle;
        ad.outBookAuthor = ad.leftBookAuthor;

        if (leftId <= 0) { ad.version++; sendAnvilContent(windowId); return; }

        String leftName = BlockManager.itemIdToName(leftId);
        String rightName = rightId > 0 ? BlockManager.itemIdToName(rightId) : null;
        boolean rightIsBook = rightId > 0 && "enchanted_book".equals(rightName);

        int outId = leftId;
        int outCount = leftCount;
        int outDamage = ad.leftDamage;
        String outPotion = ad.leftPotion;
        java.util.Map<Integer, Integer> outEnch = new java.util.HashMap<>(ad.leftEnchants);
        int cost = 0;
        boolean changedAny = false;

        if (rightId > 0) {
            int maxDmg = getMaxDurability(leftName);
            boolean sameDamageable = !rightIsBook && rightId == leftId && maxDmg > 0;
            if (!rightIsBook && !sameDamageable) {
                // 原版: 非书、非同种可损伤物品 -> 无结果(材料修复暂未实现)
                ad.version++;
                sendAnvilContent(windowId);
                return;
            }
            if (sameDamageable) {
                int j = maxDmg - ad.leftDamage;
                int k = maxDmg - ad.rightDamage;
                int n = j + k + maxDmg * 12 / 100;
                int newDmg = Math.max(maxDmg - n, 0);
                if (newDmg < ad.leftDamage) {
                    outDamage = newDmg;
                    changedAny = true;
                    cost += 2;
                }
            }
            // 附魔转移/合并(附魔书或带附魔的同种物品)
            boolean anyApplied = false;
            boolean anyConflict = false;
            for (java.util.Map.Entry<Integer, Integer> e : ad.rightEnchants.entrySet()) {
                int enchId = e.getKey();
                int curLvl = outEnch.getOrDefault(enchId, 0);
                int srcLvl = e.getValue();
                // 原版: 目标已有同级 -> 提升一级; 否则取高
                int newLvl = (curLvl == srcLvl) ? srcLvl + 1 : Math.max(srcLvl, curLvl);
                boolean canApply = true;
                for (Integer have : outEnch.keySet()) {
                    if (!have.equals(enchId) && !EnchantSystem.areCompatibleById(have, enchId)) {
                        canApply = false;
                        cost++;
                    }
                }
                if (!canApply) { anyConflict = true; continue; }
                anyApplied = true;
                int cap = EnchantSystem.maxLevelById(enchId);
                if (newLvl > cap) newLvl = cap;
                outEnch.put(enchId, newLvl);
                int unit = EnchantSystem.anvilCostById(enchId);
                if (rightIsBook) unit = Math.max(1, unit / 2);
                cost += unit * newLvl;
            }
            if (anyConflict && !anyApplied) {
                // 全部冲突且无其它变更 -> 无结果(原版 bool3&&!bool2)
                ad.version++;
                sendAnvilContent(windowId);
                return;
            }
            changedAny |= anyApplied;
        }

        // 改名: 输入框为空且物品有自定义名 -> 去名(+1); 非空且与现名不同 -> 改名(+1)
        String currentName = ad.leftName == null ? "" : ad.leftName;
        if (ad.rename == null || ad.rename.isBlank()) {
            if (ad.leftName != null) {
                ad.outName = null;
                cost += 1;
                changedAny = true;
            } else {
                ad.outName = null;
            }
        } else if (!ad.rename.equals(currentName)) {
            ad.outName = ad.rename;
            cost += 1;
            changedAny = true;
        }

        if (changedAny && cost > 0 && cost < 40) {
            // 原版: 消耗 >= 40 级时生存模式无结果(onlyRenaming 时钳到 39 的分支略去)
            ad.outId = outId;
            ad.outCount = Math.min(outCount, 64);
            ad.outEnchants = outEnch;
            ad.outDamage = outDamage;
            ad.outPotion = outPotion;
            ad.slots[4] = outId; ad.slots[5] = ad.outCount;
            ad.cost = cost;
        }
        ad.version++;
        sendAnvilContent(windowId);
    }

    /** 铁砧窗口内容: 3 个铁砧槽带完整组件(耐久/附魔/改名/药水/书页)下发,
     *  修复"铁砧里工具显示全耐久 / 输出端不显示改名"(曾用 writeSlot 丢组件)。 */
    private void sendAnvilContent(int windowId) {
        ContainerStore.AnvilData ad = getAnvilData(windowId);
        if (ad == null) return;
        int[] c = ad.slots;
        int li = c[0], lc = c[1], ri = c[2], rc = c[3], oi = c[4], oc = c[5];
        sendPacket(ctx, 0x12, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(0);
            pb.writeVarInt(3 + 36);
            // 走统一 writeStackWithMeta: 比旧 writeStackWithComponents 多写
            // unbreakable/lore/glint/书页(52/53) —— 铁砧里的成书悬浮提示才有内容
            writeStackWithMeta(pb, li, lc, anvilSlotMeta(ad, 0));
            writeStackWithMeta(pb, ri, rc, anvilSlotMeta(ad, 1));
            writeStackWithMeta(pb, oi, oc, anvilSlotMeta(ad, 2));
            for (int ps = 9; ps <= 44; ps++) writePlayerSlot(pb, ps);
            writeCarriedSlot(pb);
        });
    }

    /** 铁砧第 slot(0=左/1=右/2=输出)槽的内部 ItemMeta(与 readSlotMeta 铁砧分支同源)。 */
    private static ItemMeta anvilSlotMeta(ContainerStore.AnvilData ad, int slot) {
        ItemMeta m;
        String[] pg;
        String bt, ba;
        if (slot == 0) {
            m = ItemMeta.of(ad.leftEnchants, ad.leftPotion, ad.leftName, ad.leftDamage, -1, -1);
            pg = ad.leftPages; bt = ad.leftBookTitle; ba = ad.leftBookAuthor;
        } else if (slot == 1) {
            m = ItemMeta.of(ad.rightEnchants, ad.rightPotion, ad.rightName, ad.rightDamage, -1, -1);
            pg = ad.rightPages; bt = ad.rightBookTitle; ba = ad.rightBookAuthor;
        } else {
            m = ItemMeta.of(ad.outEnchants, ad.outPotion, ad.outName, ad.outDamage, -1, -1);
            pg = ad.outPages; bt = ad.outBookTitle; ba = ad.outBookAuthor;
        }
        return (pg != null || bt != null)
            ? m.withBook(pg == null ? null : java.util.Arrays.asList(pg), bt, ba) : m;
    }

    // ── 酿造台进度同步 ─────────────────────────────────────────────────────
    private void syncOpenBrewings() {
        for (var entry : openBrewing.entrySet()) {
            int windowId = entry.getKey();
            ContainerStore.Pos pos = entry.getValue();
            ContainerStore.BrewingData b =
                ContainerStore.peekBrewing(pos);
            if (b == null) continue;
            // ★ 原版 `BrewingStandMenu` 只有 **2** 个 data 槽
            //   （`checkContainerDataCount(containerData, 2)`）：0 = brewTime、1 = 燃料**次数**(0..20)。
            //   旧实现把槽1 发成 `fuelTime*20/fuelTotal`（连续衰减）⇒ 燃料条平滑滑落而不是一格一格掉；
            //   另外还多发了一个槽2（客户端没有该槽，属无效写）。
            int[] bp2 = ContainerStore.brewingProperties(b);
            sendContainerProperty(windowId, 0, bp2[0]);
            sendContainerProperty(windowId, 1, bp2[1]);
            int known = containerSyncVersion.getOrDefault(windowId, -1);
            if (known != b.version) {
                containerSyncVersion.put(windowId, b.version);
                sendProcessorContent(windowId, b.slots, 5);
                // #8: 酿造台物理方块上的 3 个瓶子/气泡随内容变化刷新(block_entity_data)。
                ContainerStore.persistBrewingAndGet(pos, b);
                int st = WorldManager.getBlockState(pos.dim(), pos.x(), pos.y(), pos.z());
                Chunk bChunk = WorldManager.getChunk(pos.dim(), pos.x() >> 4, pos.z() >> 4);
                if (bChunk != null) {
                    org.cloudburstmc.nbt.NbtMap be = bChunk.getBlockEntity(pos.x() & 15, pos.y(), pos.z() & 15);
                    if (be != null) {
                        for (NetworkHandler p : players.values()) {
                            if (p.ctx == null || !p.ctx.channel().isActive()) continue;
                            if (p.currentDim != pos.dim()) continue;
                            p.broadcastBlockEntityData(pos.x(), pos.y(), pos.z(), st, be);
                        }
                    }
                }
            }
        }
    }

    public void sendHealthUpdate() {
        // update_health/set_health = 0x66 (服务端 jar GameProtocols 注册序确认)。
        // 0x63=set_entity_motion / 0x64=set_equipment / 0x65=set_experience / 0x66=set_health /
        // 0x67=set_held_slot / 0x69=set_passengers —— 本区域曾连环错位(8-30 与 9-24 的
        // "set_experience 3 bytes extra" 断线即装备包误放 0x65 所致), 已全部按注册序校准。
        sendPacket(ctx, 0x66, pb -> {
            pb.writeFloat(health);
            pb.writeVarInt(data.food);
            pb.writeFloat(data.saturation);
        });
    }

    /** 同步自身 onFire 元数据标志(索引0 bit0), 同时保留潜行(bit1)与姿态(索引6)。 */
    public void syncOnFire() {
        this.sendPacket(this.ctx, 0x61, pb -> writePlayerPoseAndSleepMeta(pb, this, false));
        for (NetworkHandler h : players.values()) {
            if (h == this || h.ctx == null) continue;
            h.sendPacket(h.ctx, 0x61, pb -> writePlayerPoseAndSleepMeta(pb, this, false));
        }
    }

    // ── 状态效果系统 ──────────────────────────────────────────────────────────
    private static int effectProtocolId(String name) {
        String n = name.startsWith("minecraft:") ? name.substring(10) : name;
        return switch (n) {
            case "speed" -> 0; case "slowness" -> 1; case "haste" -> 2; case "mining_fatigue" -> 3;
            case "strength" -> 4; case "instant_health" -> 5; case "instant_damage" -> 6; case "jump_boost" -> 7;
            case "nausea" -> 8; case "regeneration" -> 9; case "resistance" -> 10; case "fire_resistance" -> 11;
            case "water_breathing" -> 12; case "invisibility" -> 13; case "blindness" -> 14; case "night_vision" -> 15;
            case "hunger" -> 16; case "weakness" -> 17; case "poison" -> 18; case "wither" -> 19;
            case "health_boost" -> 20; case "absorption" -> 21; case "saturation" -> 22; case "glow" -> 23;
            case "levitation" -> 24; case "luck" -> 25; case "bad_luck" -> 26; case "slow_falling" -> 27;
            case "conduit_power" -> 28; case "dolphins_grace" -> 29; case "bad_omen" -> 30;
            case "hero_of_the_village" -> 31; case "darkness" -> 32;
            case "trial_omen" -> 33; case "raid_omen" -> 34; case "wind_charged" -> 35;
            case "weaving" -> 36; case "oozing" -> 37; case "infested" -> 38;
            case "breath_of_the_nautilus" -> 39;
            default -> -1;
        };
    }

    /** 状态效果等级(不存在返回 -1)。原版以 amplifier 索引, 每级效果线性增强。 */
    private int effectLevel(String name) {
        int[] v = activeEffects.get(name);
        return v == null ? -1 : v[0];
    }

    /** 原版 MobEffectInstance.shouldOverwrite: 仅"等级更高"或"同级且剩余时间更长"才覆盖。 */
    private static boolean effectShouldReplace(int[] existing, int newAmplifier, int newDurationTicks) {
        if (existing[0] < newAmplifier) return true;
        if (existing[0] > newAmplifier) return false;
        return existing[1] < newDurationTicks;
    }

    /** 给予/刷新一个状态效果。durationTicks 为剩余刻数(20=1秒)。 */
    public void addEffect(String name, int amplifier, int durationTicks) {
        String n = name.startsWith("minecraft:") ? name.substring(10) : name;
        int id = effectProtocolId(n);
        if (id < 0) return;
        // health_boost / absorption: 调整上限/吸收心(立即同步)
        if (n.equals("health_boost")) {
            maxHealth = 20.0f + 4.0f * (amplifier + 1);
            health = Math.min(effectiveMaxHealth(), health + 4.0f * (amplifier + 1));
        }
        if (n.equals("absorption")) absorption = 4.0f * (amplifier + 1);
        // 瞬时效果: 立即结算一次(指数缩放 4*2^amp / 6*2^amp, 亡灵反转)
        if (n.equals("instant_health")) {
            if (isUndeadTarget()) damagePlayer(6.0f * (1 << amplifier), "magic");
            else { health = Math.min(effectiveMaxHealth(), health + 4.0f * (1 << amplifier)); sendHealthUpdate(); }
            return;
        }
        if (n.equals("instant_damage")) {
            if (isUndeadTarget()) { health = Math.min(effectiveMaxHealth(), health + 4.0f * (1 << amplifier)); }
            else damagePlayer(6.0f * (1 << amplifier), "magic");
            sendHealthUpdate();
            return;
        }
        int[] existing = activeEffects.get(n);
        if (existing != null && !effectShouldReplace(existing, amplifier, durationTicks)) return;
        activeEffects.put(n, new int[]{amplifier, Math.max(1, durationTicks)});
        AdvancementManager.onEffectsChanged(this, activeEffects.keySet());
        if (n.equals("health_boost") || n.equals("absorption")) {
            recomputeAndSendAttributes();
            sendHealthUpdate();
        }
        sendPacket(ctx, 0x82, pb -> {
            pb.writeVarInt(this.eid);
            pb.writeVarInt(id);
            pb.writeByte((byte) amplifier);
            pb.writeVarInt(Math.max(1, durationTicks));
            pb.writeByte((byte) 0x03); // showParticles + showIcon
        });
    }

    public void removeEffect(String name) {
        String n = name.startsWith("minecraft:") ? name.substring(10) : name;
        int[] cur = activeEffects.remove(n);
        if (cur == null) return;
        if (n.equals("health_boost")) { maxHealth = 20.0f; if (health > maxHealth) health = maxHealth; recomputeAndSendAttributes(); }
        if (n.equals("absorption")) { absorption = 0.0f; sendHealthUpdate(); }
        int id = effectProtocolId(n);
        if (id >= 0) sendPacket(ctx, 0x4C, pb -> { pb.writeVarInt(this.eid); pb.writeVarInt(id); });
    }

    public void clearEffects() {
        for (String n : new java.util.ArrayList<>(activeEffects.keySet())) removeEffect(n);
    }

    public boolean hasEffect(String name) {
        String n = name.startsWith("minecraft:") ? name.substring(10) : name;
        return activeEffects.containsKey(n);
    }

    /** 每 tick 调用: 递减时长, 结算持续治疗/伤害效果, 到期移除并通知客户端。 */
    private void tickEffects() {
        if (activeEffects.isEmpty()) return;
        effectTickCounter++;
        // 漂浮: 位移由客户端权威, 原版靠服务端写 deltaMovement, 这里每刻下发向上速度,
        // 并对冲摔落伤害(玩家从漂浮高度落下不应摔死)。
        int lev = effectLevel("levitation");
        if (lev >= 0) {
            knockback(0.0, 0.0, 0.2 * (lev + 1));
            this.fallDistance = 0.0f;
        }
        int slowFall = effectLevel("slow_falling");
        if (slowFall >= 0) this.fallDistance = 0.0f;
        java.util.Iterator<java.util.Map.Entry<String,int[]>> it = activeEffects.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<String,int[]> e = it.next();
            int[] v = e.getValue();
            v[1]--;
            String n = e.getKey();
            if (n.equals("regeneration")) {
                // 【修复】上限曾硬编码 20.0f —— health_boost 把 maxHealth 抬到 36 后,
                // 再生药水只回血到 20 就卡住(原版 heal(1.0), 由 attribute 上限兜底)。
                int interval = Math.max(1, 50 >> v[0]);
                if (effectTickCounter % interval == 0 && health < effectiveMaxHealth()) {
                    health = Math.min(effectiveMaxHealth(), health + 1.0f); sendHealthUpdate();
                }
            } else if (n.equals("poison")) {
                int interval = Math.max(1, 25 >> v[0]);
                if (effectTickCounter % interval == 0 && health > 1.0f) {
                    // 中毒不会致死(原版最低留 1 点半心), 且要走伤害管线让吸收心生效
                    float amount = Math.min(1.0f, health - 1.0f);
                    if (amount > 0) damagePlayer(amount, "magic");
                }
            } else if (n.equals("wither")) {
                // 原版凋零每 40/(等级+1) tick 造成 1 点伤害; 曾用 2 tick -> 玩家 1 秒内暴毙
                int interval = Math.max(1, 40 >> v[0]);
                if (effectTickCounter % interval == 0 && health > 0.0f) {
                    damagePlayer(1.0f, "wither");
                }
            }
            if (v[1] <= 0) {
                it.remove();
                int id = effectProtocolId(n);
                if (id >= 0) sendPacket(ctx, 0x4C, pb -> { pb.writeVarInt(this.eid); pb.writeVarInt(id); });
            }
        }
    }

    /** 计算当前护甲值与韧性值(分别求和 4 个护甲槽)。 */
    /** 护甲/韧性变化时才重发 UPDATE_ATTRIBUTES(0x81), 否则客户端护甲条恒为 0。 */
    private void syncAttributesIfNeeded() {
        int armor = 0, toughness = 0;
        for (int s = 5; s <= 8; s++) {
            String an = BlockManager.itemIdToName(data.inventoryIds[s]);
            if (an != null) { armor += armorPointsOf(an); toughness += armorToughnessOf(an); }
        }
        int key = (armor << 8) | toughness;
        if (key != lastSentArmorKey) {
            lastSentArmorKey = key;
            sendAttributesUpdate();
        }
    }

    /** 当前护甲值(4 个护甲槽求和)。记分板 armor 判据用。 */
    public int armorValue() {
        int armor = 0;
        for (int s = 5; s <= 8; s++) {
            String an = BlockManager.itemIdToName(data.inventoryIds[s]);
            if (an != null) armor += armorPointsOf(an);
        }
        return armor;
    }

    /** 立即重算护甲/韧性/max_health/吸收并下发 UPDATE_ATTRIBUTES(0x81)。 */
    private void recomputeAndSendAttributes() {
        int armor = 0, toughness = 0;
        for (int s = 5; s <= 8; s++) {
            String an = BlockManager.itemIdToName(data.inventoryIds[s]);
            if (an != null) { armor += armorPointsOf(an); toughness += armorToughnessOf(an); }
        }
        lastSentArmorKey = (armor << 8) | toughness;
        sendAttributesUpdate();
    }

    /** 自身是否亡灵(玩家永远不是; 瞬时效果亡灵反转在此恒为 false, best-effort)。 */
    private boolean isUndeadTarget() {
        return false;
    }

    /**
     * 该属性「装备/状态算出来的基础值」；返回 {@link Double#NaN} 表示用注册表默认值。
     *
     * <p>原版里装备是给 `armor` 加 `ADD_VALUE` 修饰符，本项目把装备直接折叠进基础值 ——
     * 数值等价，且省掉每帧重建修饰符列表。
     */
    private double computedBase(String attr) {
        return switch (attr) {
            case com.CharunCore.server.world.AttributeRegistry.ARMOR -> (double) armorValue();
            case com.CharunCore.server.world.AttributeRegistry.ARMOR_TOUGHNESS -> (double) armorToughnessValue();
            case com.CharunCore.server.world.AttributeRegistry.ATTACK_DAMAGE -> (double) attackDamageValue();
            case com.CharunCore.server.world.AttributeRegistry.MAX_HEALTH -> (double) maxHealth;
            case com.CharunCore.server.world.AttributeRegistry.MAX_ABSORPTION -> (double) absorption;
            case com.CharunCore.server.world.AttributeRegistry.KNOCKBACK_RESISTANCE -> knockbackResistance();
            // ★★★【#150】`movement_speed` 的**玩家默认值是 0.1**，而属性注册表里的默认值是
            //   **0.7**（那是给生物用的，`Attributes.MOVEMENT_SPEED` 注册时写的 0.7，
            //   玩家的 0.1 来自 `Player.createAttributes()`）。
            //   旧实现让 `base()` 回退到注册表默认值 ⇒ 下发 0.7 ⇒ **移动速度 7 倍**：
            //   走起来飞快、FOV 被速度放大（看着像广角）、不停加载新区块 ⇒ 帧率掉到 20。
            //   红测 `-Dcharun.legacyMoveSpeed=true` 恢复 0.7。
            case com.CharunCore.server.world.AttributeRegistry.MOVEMENT_SPEED ->
                LEGACY_MOVE_SPEED ? 0.7 : 0.1;
            default -> Double.NaN;
        };
    }

    /** 对外暴露的「立刻重发属性包」（`/attribute` 改完就调）。 */
    public void sendAttributesSync() {
        if (ctx == null) return;
        sendAttributesUpdate();
    }

    /** 对外暴露的「该属性由装备/状态算出的基础值」（`/attribute base get` 回显用）。 */
    public double attributeComputedBase(String attr) {
        return computedBase(attr);
    }

    /** 玩家某属性的**总数值**（含 `/attribute` 修饰符，已按原版钳位）。 */
    public double attributeTotal(String attr) {
        return data.attributes.total(attr, computedBase(attr));
    }

    /**
     * 生效的生命上限 = `max_health` 属性的总数值。
     *
     * <p>`maxHealth` 字段仍是「基础值」（`health_boost` 改的是它），
     * `/attribute @s max_health base set 30` 通过属性表叠加。无覆盖/无修饰符时
     * 返回值与 `maxHealth` **逐位相同**，所以对既有行为零影响。
     */
    public float effectiveMaxHealth() {
        if (data == null) return maxHealth;
        return (float) data.attributes.total(
            com.CharunCore.server.world.AttributeRegistry.MAX_HEALTH, maxHealth);
    }

    /**
     * 发送玩家属性（`update_attributes` 0x81）。
     *
     * <p>★★★ **属性 id 必须查 `block/vanilla_attributes.txt`**（原版 `attributes` 注册表真值）。
     * 旧实现手写了一张 id 表，把 `movement_speed` 记成 **20** —— 实际 20 是
     * `mining_efficiency`，`movement_speed` 是 **22**。后果：客户端从未收到
     * `movement_speed`，而 `mining_efficiency` 被污染成 0.7（见 #105）。
     *
     * <p>包体（`ahu` + `ahu$a` + `ciq` 的 StreamCodec 组合）：
     * <pre>
     *   varint entityId
     *   varint 属性条数
     *   每条: varint attributeId, double baseValue, varint modifierCount,
     *         每个 modifier: utf id, double amount, varint operation(0/1/2)
     * </pre>
     * ★ 发的是**基础值 + 修饰符**（不是总数值）—— 总数值由客户端自己按同一公式算。
     */
    private void sendAttributesUpdate() {
        if (ctx == null) return;
        sendPacket(ctx, 0x81, pb ->
            writeAttributesUpdate(pb, this.eid, data.attributes, this::computedBase));
    }

    /** 【#150 红测】`-Dcharun.legacyMoveSpeed=true`：恢复"movement_speed 用注册表默认 0.7"。 */
    private static final boolean LEGACY_MOVE_SPEED = Boolean.getBoolean("charun.legacyMoveSpeed");

    /** 【#105 红测开关】`-Dcharun.legacyAttrIds=true` 复现旧的手写 id 表（movement_speed 记成 20）。 */
    private static final boolean LEGACY_ATTR_IDS = Boolean.getBoolean("charun.legacyAttrIds");

    /**
     * 写 `update_attributes`(0x81) 的包体（纯函数，便于用例逐字段解码）。
     *
     * @param eid          实体 id
     * @param attrs        该玩家的属性表（提供基础值覆盖与修饰符）
     * @param computedBase 属性名 → 装备/状态算出的基础值；返回 NaN 表示用注册表默认值
     */
    public static void writeAttributesUpdate(PacketBuffer pb, int eid,
            com.CharunCore.server.world.PlayerAttributes attrs,
            java.util.function.ToDoubleFunction<String> computedBase) {
        pb.writeVarInt(eid);

        if (LEGACY_ATTR_IDS) {
            // ── 旧行为（复现 #105）：手写 id 表 + 固定值，20 被当成 movement_speed ──
            int[] ids = {0, 1, 2, 3, 4, 16, 17, 18, 19, 20};
            pb.writeVarInt(ids.length);
            for (int id : ids) {
                pb.writeVarInt(id);
                pb.writeDouble(id == 20 ? 0.7 : 0.0);
                pb.writeVarInt(0);
            }
            return;
        }

        java.util.List<com.CharunCore.server.world.AttributeRegistry.Def> defs =
            com.CharunCore.server.world.AttributeRegistry.all();
        int count = 0;
        for (com.CharunCore.server.world.AttributeRegistry.Def d : defs) if (d.syncable) count++;
        pb.writeVarInt(count);
        for (com.CharunCore.server.world.AttributeRegistry.Def d : defs) {
            if (!d.syncable) continue;
            double base = attrs.base(d.name, computedBase.applyAsDouble(d.name));
            java.util.List<com.CharunCore.server.world.PlayerAttributes.Mod> mods =
                attrs.modifiers(d.name);
            pb.writeVarInt(d.id);
            pb.writeDouble(base);
            pb.writeVarInt(mods.size());
            for (com.CharunCore.server.world.PlayerAttributes.Mod m : mods) {
                pb.writeString(m.id);
                pb.writeDouble(m.amount);
                pb.writeVarInt(m.operation);
            }
        }
    }

    /** 4 个护甲槽的韧性之和。 */
    private int armorToughnessValue() {
        int t = 0;
        for (int s = 5; s <= 8; s++) {
            String an = BlockManager.itemIdToName(data.inventoryIds[s]);
            if (an != null) t += armorToughnessOf(an);
        }
        return t;
    }

    /** 当前手持武器的 attack_damage 基础值(用于属性包 id2)。 */
    private float attackDamageValue() {
        int wid = data.inventoryIds[36 + heldItemSlot];
        String wn = wid > 0 ? BlockManager.itemIdToName(wid) : null;
        return getAttackDamage(wn);
    }

    public void sendExperienceUpdate() {
        // set_experience = 0x65 (0x66=update_health —— 曾误用 0x66 导致经验包被当血量包解码,
        // 捡经验时客户端越界断线; 0x64=entity_equipment 也不是经验包)。
        sendPacket(ctx, 0x65, pb -> {
            pb.writeFloat(data.xpProgress);
            pb.writeVarInt(data.xpLevel);
            pb.writeVarInt(data.xpTotal);
        });
    }

    public void addExperience(int amount) {
        var expEvent = EVENTS.fire(new PlayerExpChangeEvent(this, amount));
        amount = expEvent.getAmount();
        // 经验修补: 原版从主手/副手/护甲里随机挑一件"有 mending 且已损坏"的物品,
        // 每修 1 点耐久花 2 点经验, 剩余经验才计入等级。曾完全没有实现。
        amount = applyMending(amount);
        if (amount <= 0) return;
        int oldLevel = data.xpLevel;
        data.xpTotal += amount;
        int needed = xpForLevel(data.xpLevel);
        while (data.xpTotal >= needed) {
            data.xpTotal -= needed;
            data.xpLevel++;
            needed = xpForLevel(data.xpLevel);
        }
        data.xpProgress = (float) data.xpTotal / (float) needed;
        sendExperienceUpdate();
        if (data.xpLevel != oldLevel) {
            EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerLevelChangeEvent(
                    this, oldLevel, data.xpLevel));
        }
    }

    /** 可被经验修补槽位: 主手 + 副手(45) + 4 个护甲槽(原版 LivingEntity.getItemsFoil)。 */
    private java.util.List<Integer> mendingSlots() {
        java.util.List<Integer> l = new java.util.ArrayList<>();
        l.add(36 + heldItemSlot);
        l.add(45);
        for (int s = ARMOR_SLOT_FIRST; s <= ARMOR_SLOT_LAST; s++) l.add(s);
        return l;
    }

    /** 消耗经验值为已损装备回耐久, 返回剩余经验值(2 点经验 = 1 点耐久)。 */
    private int applyMending(int xp) {
        if (xp < 2) return xp;
        int mendingId = BlockManager.getEnchantId("mending");
        if (mendingId < 0) return xp;
        java.util.List<Integer> candidates = new java.util.ArrayList<>();
        for (int s : mendingSlots()) {
            int id = data.inventoryIds[s];
            if (id <= 0 || data.inventoryCounts[s] <= 0) continue;
            if (data.getSlotEnchant(s, mendingId) <= 0) continue;
            if (data.inventoryDamage[s] <= 0) continue;
            candidates.add(s);
        }
        if (candidates.isEmpty()) return xp;
        int slot = candidates.get(
            java.util.concurrent.ThreadLocalRandom.current().nextInt(candidates.size()));
        int max = getMaxDurability(BlockManager.itemIdToName(data.inventoryIds[slot]));
        int repair = Math.min(data.inventoryDamage[slot], xp / 2);
        if (max > 0) repair = Math.min(repair, max);
        if (repair <= 0) return xp;
        data.inventoryDamage[slot] -= repair;
        sendSlotUpdate(0, slot);
        return xp - repair * 2;
    }

    private static int xpForLevel(int level) {
        if (level >= 30) return 112 + (level - 30) * 9;
        if (level >= 15) return 37 + (level - 15) * 5;
        return 7 + level * 2;
    }

    /** 铁砧/附魔消耗经验等级(经济正确性)。 */
    private void spendXpLevels(int levels) {
        if (levels <= 0) return;
        int newLevel = Math.max(0, data.xpLevel - levels);
        int total = 0;
        for (int i = 0; i < newLevel; i++) total += xpForLevel(i);
        data.xpLevel = newLevel;
        data.xpTotal = total;
        data.xpProgress = 0.0f;
        sendExperienceUpdate();
    }

    /** 时运加成数量: 二项分布 binomial(fortune+1, 0.5), 允许 0 加成(贴近原版 applyBonus)。 */
    private static int fortuneBonus(int fortune) {
        int trials = fortune + 1;
        int extra = 0;
        java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
        for (int i = 0; i < trials; i++) if (r.nextDouble() < 0.5) extra++;
        return extra;
    }

    private static int getOreXp(String blockName) {
        return switch (blockName) {
            case "coal_ore", "deepslate_coal_ore" -> 1 + new java.util.Random().nextInt(2);
            case "diamond_ore", "deepslate_diamond_ore" -> 3 + new java.util.Random().nextInt(5);
            case "emerald_ore", "deepslate_emerald_ore" -> 3 + new java.util.Random().nextInt(7);
            case "lapis_ore", "deepslate_lapis_ore" -> 2 + new java.util.Random().nextInt(5);
            case "nether_quartz_ore" -> 2 + new java.util.Random().nextInt(4);
            case "redstone_ore", "deepslate_redstone_ore" -> 1 + new java.util.Random().nextInt(5);
            case "nether_gold_ore" -> 1;
            default -> 0;
        };
    }

    /** 作物 age(非作物方块返回 0)。 */
    private static int cropAge(int state) {
        String a = BlockStateHelper.getProp(state, "age");
        try { return a == null ? 0 : Integer.parseInt(a); } catch (NumberFormatException e) { return 0; }
    }

    private static void addDrop(java.util.List<int[]> out, String itemName, int count) {
        int id = BlockManager.getItemIdByName(itemName);
        if (id > 0 && count > 0) out.add(new int[]{id, count});
    }

    /** 时运上限(原版 glowstone 4 / sea_lantern 5)。 */
    private static int fortuneCap(String blockName) {
        return switch (blockName) {
            case "glowstone" -> 4;
            case "sea_lantern" -> 5;
            default -> 0;
        };
    }

    /**
     * 【#66】方块掉落：优先走**原版战利品表**（`json/minecraft/loot_table/blocks/<name>.json`），
     * 表不存在时回退下面的手写实现（`-Dcharun.legacyBlockDrops=true` 强制回退）。
     *
     * <p>★★★ 为什么必须换掉手写路径：
     * <ul>
     *   <li>手写路径只有"主掉落名字映射 + 十几个 switch 特例"，**没有条件概念** ——
     *       精准采集靠外层 `if (silk>0) 掉自己` 粗暴处理，于是"只有精准采集才掉"的方块
     *       （玻璃/海晶灯/冰…）徒手也能掉，而"剪刀专属"（树叶/草/藤）只能靠 `rollLeavesDrop`
     *       这一条特例；</li>
     *   <li>时运是"统一加 `fortuneBonus()` 再按 `fortuneCap` 截断"，而原版每个表的公式不同
     *       （`ore_drops` 乘算 / `uniform_bonus_count` 加算 / `binomial_with_bonus_count` 二项），
     *       农作物和矿石的时运收益完全不是一回事；</li>
     *   <li>`block_state_property` 表达的 `age`/`half` 分支（作物成熟度、双高植物上下半段）
     *       在手写 switch 里是逐条硬编码的。</li>
     * </ul>
     */
    // MARK_RICH_DROPS
    /** 【#69】与 {@link #blockLootDrops} 同源，但保留组件（耐久/附魔/药水/改名）。 */
    private static java.util.List<com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry>
            blockLootDropsRich(String blockName, int state, int heldSlotId, int silk, int fortune) {
        if (!Boolean.getBoolean("charun.legacyBlockDrops")) {
            String table = "blocks/" + blockName;
            if (com.CharunCore.server.worldgen.structure2.LootTableLoader.get(table) != null) {
                com.CharunCore.server.worldgen.structure2.LootTableLoader.Ctx c =
                        new com.CharunCore.server.worldgen.structure2.LootTableLoader.Ctx();
                c.tool = heldSlotId > 0 ? BlockManager.itemIdToName(heldSlotId) : null;
                c.silkTouch = silk;
                c.fortune = fortune;
                BlockStateHelper.BlockData bd = BlockStateHelper.getByState(state);
                if (bd != null) c.blockProps = bd.parseState(state);
                return com.CharunCore.server.worldgen.structure2.LootTableLoader.generateLoot(
                        table, java.util.concurrent.ThreadLocalRandom.current().nextLong(), c);
            }
        }
        java.util.List<com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry> out =
                new java.util.ArrayList<>();
        for (int[] pair : legacyBlockDrops(blockName, state, silk, fortune)) {
            if (pair[0] <= 0 || pair[1] <= 0) continue;
            String nm = BlockManager.itemIdToName(pair[0]);
            if (nm != null) {
                out.add(new com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry(nm, pair[1]));
            }
        }
        return out;
    }

    /**
     * 【#79】外部调用方（活塞破坏方块等）取方块掉落：无工具、无精准采集、无时运。
     *
     * <p>原版活塞对 `PushReaction.DESTROY` 的方块走 `level.destroyBlock(pos, true)`
     * —— **会掉落物品**。项目此前直接 `setBlock(air)` ⇒ 火把/铁轨/花/雪被推掉就凭空消失。
     */
    public static java.util.List<int[]> blockDropsOf(String blockName, int state) {
        return blockLootDrops(blockName, state, 0, 0, 0);
    }

    /** 只要 `(itemId, count)` 的旧视图（用例与老调用方用）。 */
    private static java.util.List<int[]> blockLootDrops(String blockName, int state, int heldSlotId,
                                                        int silk, int fortune) {
        java.util.List<int[]> out = new java.util.ArrayList<>();
        for (com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry e
                : blockLootDropsRich(blockName, state, heldSlotId, silk, fortune)) {
            int id = BlockManager.getItemIdByName(e.itemName);
            if (id > 0 && e.count > 0) out.add(new int[]{id, e.count});
        }
        return out;
    }

    /** 手写回退路径（`-Dcharun.legacyBlockDrops=true` 或表缺失）。 */
    private static java.util.List<int[]> legacyBlockDrops(String blockName, int state,
                                                          int silk, int fortune) {
        // ── 回退：手写实现 ──
        if (silk > 0) {
            int selfId = BlockManager.getItemIdByName(blockName);
            return selfId > 0 ? java.util.List.of(new int[]{selfId, 1}) : java.util.List.of();
        }
        if (isLeaves(blockName)) {
            int[] d = rollLeavesDrop(blockName, fortune);
            return d[0] > 0 ? java.util.List.of(d) : java.util.List.of();
        }
        java.util.List<int[]> drops = rollBlockDrops(blockName, oldStateOrZero(state), fortune,
                java.util.concurrent.ThreadLocalRandom.current());
        if (fortune > 0 && BlockManager.isFortuneable(blockName)) {
            int cap = fortuneCap(blockName);
            for (int[] pair : drops) {
                pair[1] += fortuneBonus(fortune);
                if (cap > 0) pair[1] = Math.min(pair[1], cap);
            }
        }
        return drops;
    }

    /** 回退路径需要 state；这里只是保持旧签名可读（旧实现只用它算作物 age）。 */
    private static int oldStateOrZero(int state) { return state; }

    /**
     * 破坏方块的原版掉落掷骰, 返回 [itemId, count] 列表(作物会同时掉果实与种子)。
     * 主掉落取自 blocks.json 的 drops 字段(stone->cobblestone、deepslate->cobbled_deepslate、
     * wheat->wheat_seeds 等), 这里只补原表表达不了的机制: 砾石掉燧石概率、作物按 age 结算、
     * 多数量方块(黏土 4/萤石 2-4/红石 4-5/青金石 4-8/铜矿 2-3/西瓜 3-7)以保证数量加成是"叠加"而非"替换"。
     */
    private static java.util.List<int[]> rollBlockDrops(String blockName, int state, int fortune,
                                                       java.util.Random r) {
        java.util.List<int[]> out = new java.util.ArrayList<>();
        int age = cropAge(state);
        String drop = BlockManager.getBlockDropItem(blockName);

        switch (blockName) {
            case "gravel": {
                // 原版: 无精准 10% 掉燧石, 时运 I/II/III 提升为 14%/25%/100%(打火石/箭头的前置)
                float flintChance = switch (Math.min(fortune, 3)) {
                    case 1 -> 0.14f;
                    case 2 -> 0.25f;
                    case 3 -> 1.0f;
                    default -> 0.10f;
                };
                addDrop(out, r.nextFloat() < flintChance ? "flint" : "gravel", 1);
                return out;
            }
            case "wheat": {
                if (age >= 7) {
                    addDrop(out, "wheat", 1);
                    addDrop(out, "wheat_seeds", 2 + r.nextInt(2));
                } else {
                    addDrop(out, "wheat_seeds", 1);
                    if (r.nextFloat() < 0.33f) addDrop(out, "wheat_seeds", 1);
                }
                return out;
            }
            case "carrots", "potatoes": {
                addDrop(out, blockName.equals("carrots") ? "carrot" : "potato",
                    age >= 7 ? 1 + r.nextInt(3) : 1);
                return out;
            }
            case "beetroots": {
                if (age >= 3) addDrop(out, "beetroot", 1);
                addDrop(out, "beetroot_seeds", age >= 3 ? 2 + r.nextInt(3) : 1);
                return out;
            }
            case "nether_wart": {
                addDrop(out, "nether_wart", age >= 3 ? 2 + r.nextInt(3) : 1);
                return out;
            }
            case "cocoa": {
                addDrop(out, "cocoa_beans", 1 + age);
                return out;
            }
            case "sweet_berry_bush": {
                addDrop(out, "sweet_berries", age >= 2 ? 2 : 1);
                return out;
            }
            case "melon": {
                addDrop(out, "melon_slice", 3 + r.nextInt(5));
                return out;
            }
            case "clay": {
                addDrop(out, "clay_ball", 4);
                return out;
            }
            case "glowstone": {
                addDrop(out, "glowstone_dust", 2 + r.nextInt(3));
                return out;
            }
            case "sea_lantern": {
                addDrop(out, "prismarine_crystals", 2);
                return out;
            }
            case "snow_block": {
                addDrop(out, "snowball", 4);
                return out;
            }
            case "redstone_ore", "deepslate_redstone_ore": {
                addDrop(out, "redstone", 4 + r.nextInt(2));
                return out;
            }
            case "lapis_ore", "deepslate_lapis_ore": {
                addDrop(out, "lapis_lazuli", 4 + r.nextInt(5));
                return out;
            }
            case "copper_ore", "deepslate_copper_ore": {
                addDrop(out, "raw_copper", 2 + r.nextInt(2));
                return out;
            }
            case "nether_gold_ore", "gold_ore", "deepslate_gold_ore": {
                addDrop(out, blockName.equals("nether_gold_ore") ? "gold_nugget" : "raw_gold",
                    blockName.equals("nether_gold_ore") ? 2 + r.nextInt(5) : 1);
                return out;
            }
            case "amethyst_cluster": {
                addDrop(out, "amethyst_shard", 4);
                return out;
            }
            case "short_grass", "grass", "tall_grass", "large_fern", "fern", "bush": {
                // 原版草类 33% 掉小麦种子(种子是农业起点)
                if (r.nextFloat() < 0.33f) addDrop(out, "wheat_seeds", 1);
                if (blockName.equals("tall_grass") || blockName.equals("large_fern")) {
                    if (r.nextFloat() < 0.33f) addDrop(out, "wheat_seeds", 1);
                }
                return out;
            }
            case "bookshelf": {
                addDrop(out, "book", 3);
                return out;
            }
            default: {
                if (drop == null || drop.equals("air")) return out;
                addDrop(out, drop, 1);
                return out;
            }
        }
    }

    private static boolean isLeaves(String blockName) {
        return blockName.endsWith("_leaves");
    }

    private static String leafToSapling(String blockName) {
        return switch (blockName) {
            case "oak_leaves" -> "oak_sapling";
            case "birch_leaves" -> "birch_sapling";
            case "spruce_leaves" -> "spruce_sapling";
            case "jungle_leaves" -> "jungle_sapling";
            case "acacia_leaves" -> "acacia_sapling";
            case "dark_oak_leaves" -> "dark_oak_sapling";
            case "mangrove_leaves" -> "mangrove_propagule";
            case "cherry_leaves" -> "cherry_sapling";
            case "pale_oak_leaves" -> "pale_oak_sapling";
            default -> null;
        };
    }

    /** 树叶掉落：精准采集(silk)已在调用方处理为掉自身；此处处理树苗/苹果概率。 */
    private static int[] rollLeavesDrop(String blockName, int fortune) {
        java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
        int saplingChance = 5 * (fortune + 1); // 树苗基础 5%，每级时运 +5%
        String sapling = leafToSapling(blockName);
        if (sapling != null && r.nextInt(100) < saplingChance) {
            int id = BlockManager.getItemIdByName(sapling);
            if (id > 0) return new int[] { id, 1 };
        }
        // 苹果：橡木 0.5%×(fortune+1)，深色橡木 2%×(fortune+1)
        if (blockName.equals("oak_leaves") && r.nextInt(200) < (fortune + 1)) {
            int id = BlockManager.getItemIdByName("apple");
            if (id > 0) return new int[] { id, 1 };
        } else if (blockName.equals("dark_oak_leaves") && r.nextInt(100) < 2 * (fortune + 1)) {
            int id = BlockManager.getItemIdByName("apple");
            if (id > 0) return new int[] { id, 1 };
        }
        return new int[] { 0, 0 };
    }

    /** 原版主手基础攻击伤害 (含空手 1.0)。 */
    private static float getAttackDamage(String item) {
        // MARK_ITEM_COMBAT
        // 【#76】改走逐物品表 `block/vanilla_item_attack.txt`（jar 导出，1505 件）。
        //   旧手写 switch 缺**铜制全套 + 锄**，`mace` 写成 7.0（原版 6.0）。
        return (float) com.CharunCore.server.utils.ItemCombat.attackDamage(item);
    }


    /**
     * 攻击冷却毫秒 = 1000 / attackSpeed。
     *
     * <p>★★【#76】改走逐物品表。旧手写分支的硬伤：**锄一律 250ms**（原版木锄 1.0 ⇒ 1000ms，
     * 铁锄 3.0 ⇒ 333ms）、**铁/钻石斧 1000ms**（原版 0.9 ⇒ 1111ms）、
     * **铜制工具全落 default 250ms**（原版 1.0~1.2）。
     */
    private static float getAttackCooldownMs(String item) {
        double speed = com.CharunCore.server.utils.ItemCombat.attackSpeed(item);
        if (speed <= 0) speed = 4.0;
        return (float) (1000.0 / speed);
    }

    private static int getMobXp(Entity entity) {
        // P4-2: 统一经验来源 —— 一律以 MobEntity.getXpDrop() 为准, 避免与原两套 XP 表不一致
        if (entity instanceof MobEntity mob) {
            return mob.getXpDrop();
        }
        return 0;
    }

    /**
     * 原版 Inventory 的槽位遍历顺序是 0..35，其中 0-8 是快捷栏。
     * 协议槽位里快捷栏是 36-44、主背包是 9-35，所以拾取/给予必须先填 36-44 再填 9-35。
     */
    private static final int[] PICKUP_SLOT_ORDER = buildPickupOrder();

    private static int[] buildPickupOrder() {
        int[] order = new int[36];
        int k = 0;
        for (int i = 36; i <= 44; i++) order[k++] = i; // 快捷栏
        for (int i = 9; i <= 35; i++) order[k++] = i;  // 主背包
        return order;
    }

    /**
     * 【测试】模拟玩家完整挖掘一次方块 —— 走与真实挖矿相同的全链路：
     * {@code BlockBreakEvent} → 容器内容溢出 → 置空 → 广播 → 成就/统计 → 掉落物。
     */
    public void testBreakBlock(int x, int y, int z) { breakBlockAt(x, y, z); }

    /** 【#87】无头测试入口：执行一条命令（`ctx = null`，与假玩家一致）。 */
    public void testRunCommand(String cmd) { handleCommand(null, cmd); }

    /** 【测试】把背包里的某物品挪到主手槽（模拟玩家切换手持物品）。 */
    public void holdItem(int itemId) {
        if (data == null) return;
        int held = 36 + heldItemSlot;
        if (data.inventoryIds[held] == itemId && data.inventoryCounts[held] > 0) return;
        for (int i = 0; i < data.inventoryIds.length; i++) {
            if (data.inventoryIds[i] == itemId && data.inventoryCounts[i] > 0) {
                int ti = data.inventoryIds[held], tc = data.inventoryCounts[held];
                data.inventoryIds[held] = data.inventoryIds[i];
                data.inventoryCounts[held] = data.inventoryCounts[i];
                data.inventoryIds[i] = ti; data.inventoryCounts[i] = tc;
                return;
            }
        }
        data.inventoryIds[held] = itemId;
        data.inventoryCounts[held] = 1;
    }

    /** 【测试】模拟用打火石点燃指定位置（下界传送门）。 */
    public boolean testIgnitePortal(int x, int y, int z) { return tryIgniteNetherPortal(x, y, z); }

    /** 【测试】统计背包内某 item 的总数（跨全部槽位）。 */
    public int countItem(int itemId) {
        if (data == null || data.inventoryIds == null) return 0;
        int n = 0;
        for (int i = 0; i < data.inventoryIds.length; i++)
            if (data.inventoryIds[i] == itemId) n += data.inventoryCounts[i];
        return n;
    }

    /** 【测试】从背包扣除某 item 的指定数量；不足则返回 false 且不改动。 */
    public boolean consumeItem(int itemId, int count) {
        if (data == null || data.inventoryIds == null) return false;
        if (count <= 0) return true;
        if (countItem(itemId) < count) return false;
        for (int i = 0; i < data.inventoryIds.length && count > 0; i++) {
            if (data.inventoryIds[i] != itemId) continue;
            int take = Math.min(data.inventoryCounts[i], count);
            data.inventoryCounts[i] -= take;
            count -= take;
            if (data.inventoryCounts[i] <= 0) { data.inventoryIds[i] = 0; data.inventoryCounts[i] = 0; }
        }
        return true;
    }

    public void giveItem(int itemId, int count) {
        int max = getMaxStackSize(itemId);
        if (max <= 0) max = 64;
        String iname = BlockManager.itemIdToName(itemId);
        if (iname != null) StatisticsManager.add(this, "picked_up", iname, count);
        int given = 0;
        for (int i : PICKUP_SLOT_ORDER) {
            if (count <= 0) break;
            if (data.inventoryIds[i] == itemId && data.inventoryCounts[i] > 0
                    && data.inventoryCounts[i] < max) {
                int add = Math.min(max - data.inventoryCounts[i], count);
                data.inventoryCounts[i] += add;
                count -= add;
                given += add;
            }
        }
        for (int i : PICKUP_SLOT_ORDER) {
            if (count <= 0) break;
            if (data.inventoryIds[i] == 0 || data.inventoryCounts[i] == 0) {
                int add = Math.min(max, count);
                data.inventoryIds[i] = itemId;
                data.inventoryCounts[i] = add;
                count -= add;
                given += add;
            }
        }
        sendInventoryUpdate();
        sendHealthUpdate();
        sendExperienceUpdate();
        if (given > 0 && ctx != null) {
            sendSoundAt("minecraft:entity.item.pickup", this.x, this.y + 1.0, this.z, 0.3f, 1.0f);
        }
    }

    /** 给物品(含附魔/药水/改名/耐久等组件数据, 供铁砧关闭退回等场景保留 NBT)。 */
    private int giveItemWithData(int itemId, int count, java.util.Map<Integer, Integer> enchants,
                                 String potion, String name, int damage) {
        int max = Math.max(1, BlockManager.getStackSize(itemId));
        ItemMeta in = ItemMeta.of(enchants, potion, name, damage, -1, -1);
        int left = count;
        if (in.isEmpty()) {
            // Bug47: 无组件物品先并堆, 且目标槽必须同样无组件
            for (int i : PICKUP_SLOT_ORDER) {
                if (left <= 0) break;
                if (data.inventoryIds[i] == itemId && data.inventoryCounts[i] > 0
                        && data.inventoryCounts[i] < max && playerSlotMeta(i).isEmpty()) {
                    int add = Math.min(max - data.inventoryCounts[i], left);
                    data.inventoryCounts[i] += add;
                    left -= add;
                    sendSlotUpdate(0, i);
                }
            }
        }
        int slot = -1;
        for (int i : PICKUP_SLOT_ORDER) {
            if (left <= 0) break;
            if (data.inventoryIds[i] == 0 || data.inventoryCounts[i] <= 0) { slot = i; break; }
        }
        if (left <= 0) return count;
        if (slot < 0) {
            ItemEntity it = new ItemEntity(EntityManager.allocateId(),
                this.x, this.y + 0.5, this.z, itemId, left);
            it.dim = this.currentDim;
            it.vx = 0; it.vy = 0.15; it.vz = 0;
            it.pickupDelay = 20;
            it.applyItemMeta(in);
            EntityManager.addEntity(it);
            return count - left;
        }
        data.inventoryIds[slot] = itemId;
        data.inventoryCounts[slot] = Math.min(max, left);
        writePlayerSlotMeta(slot, in);
        sendSlotUpdate(0, slot);
        return slot;
    }

    /** 抛竿(无浮标时)或收竿(已有浮标时, 若已上钩则结算战利品)。 */
    private void toggleFishing() {
        if (fishingBobberEid >= 0) {
            Entity bob =
                EntityManager.getEntities().get(fishingBobberEid);
            if (bob instanceof FishingBobberEntity fbe) {
                if (fbe.ready) grantFishingLoot();
                EntityManager.removeEntity(fbe.id);
                for (NetworkHandler p : players.values()) {
                    if (p.ctx == null) continue;
                    p.sendPacket(p.ctx, 0x4B, pb -> {
                        pb.writeVarInt(1);
                        pb.writeVarInt(fbe.id);
                    });
                }
            }
            fishingBobberEid = -1;
            return;
        }
        // 抛竿: 在玩家前方 3 格、视线高度处生成浮标
        var fishStartEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerFishEvent(this, null));
        if (fishStartEvt.isCancelled()) return;
        double dx = -Math.sin(Math.toRadians(yaw));
        double dz = Math.cos(Math.toRadians(yaw));
        double bx = x + dx * 3.0;
        double bz = z + dz * 3.0;
        double by = y + 1.0;
        FishingBobberEntity bob =
            new FishingBobberEntity(
                EntityManager.allocateId(), bx, by, bz);
        bob.ownerEid = this.eid;
        bob.dim = this.currentDim;
        bob.hookTicks = 100 + (int) (Math.random() * 500); // 5~35 秒后上钩
        EntityManager.addEntity(bob);
        fishingBobberEid = bob.id;
        sendSoundAt("minecraft:entity.fishing_bobber.throw", x, y + 1.0, z, 0.5f, 1.0f);
    }

    /**
     * 原版 `FishingHook.calculateOpenWater`（字节码 `ddz.b(is)` 终裁）：
     * 浮标周围 **5×4×5**（y = −1..2）逐层判定，每层必须**同质**，
     * 且整体满足"**从下往上先水、后空气、不能反复**"：
     * <pre>
     *   for (dy = -1..2) {
     *       t = 该层类型;
     *       if (t == INVALID) return false;
     *       if (t == ABOVE_WATER && prev == INVALID) return false;   // 第一层必须是水
     *       if (t == INSIDE_WATER && prev == ABOVE_WATER) return false; // 空气下面不能再有水
     *       prev = t;
     *   }
     *   return true;
     * </pre>
     * 单格类型：水 ⇒ INSIDE_WATER；空气/洞穴空气/睡莲 ⇒ ABOVE_WATER；其余 ⇒ INVALID。
     * ★ 项目没有 flowing/source 之分，水一律按水源处理。
     */
    private boolean isOpenWater(int bx, int by, int bz) {
        final int ABOVE = 0, INSIDE = 1, INVALID = 2;
        int prev = INVALID;
        for (int dy = -1; dy <= 2; dy++) {
            int layer = -1;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    int t = waterTypeAt(bx + dx, by + dy, bz + dz);
                    if (layer < 0) layer = t;
                    else if (layer != t) return false;   // 混合层 ⇒ INVALID
                }
            }
            if (layer < 0) return false;
            if (layer == INVALID) return false;
            if (layer == ABOVE && prev == INVALID) return false;
            if (layer == INSIDE && prev == ABOVE) return false;
            prev = layer;
        }
        return true;
    }

    private int waterTypeAt(int wx, int wy, int wz) {
        String n = BlockStateHelper.getName(WorldManager.getBlockState(currentDim, wx, wy, wz));
        if (n == null) return 2;
        if ("water".equals(n)) return 1;                                  // INSIDE_WATER
        if ("air".equals(n) || "cave_air".equals(n) || "lily_pad".equals(n)) return 0;  // ABOVE_WATER
        return 2;                                                          // INVALID
    }

    /**
     * 结算钓鱼战利品。
     *
     * <p>★★★【#68】旧实现是"手写三段概率 + 段内等概率"：鱼 65% / 垃圾 30% / 宝藏 5%，
     * 段内各物品**等概率**。原版 `gameplay/fishing` 完全不是这样：
     * <ul>
     *   <li>主表 **85 / 10 / 5**（fish / junk / treasure），且每条带 `quality`（-1 / -2 / +2）
     *       —— 海之眷顾每级把 treasure 的权重 +2、junk −2；</li>
     *   <li>子表内部**权重不等**：鱼是 cod 60 / salmon 25 / tropical_fish 2 / pufferfish 13，
     *       旧实现四等分 ⇒ 河豚出现率 25% 而不是 13%，热带鱼 25% 而不是 2%；</li>
     *   <li>宝藏池带 `in_open_water` 条件（浮标周围 5×4×5 必须全是水/空气且"先水后空气"），
     *       旧实现无条件 5%。</li>
     * </ul>
     */
    private void grantFishingLoot() {
        Entity bobEnt = fishingBobberEid >= 0
                ? EntityManager.getEntities().get(fishingBobberEid) : null;
        int bx = (int) Math.floor(bobEnt != null ? bobEnt.x : x);
        int by = (int) Math.floor(bobEnt != null ? bobEnt.y : y);
        int bz = (int) Math.floor(bobEnt != null ? bobEnt.z : z);
        if (!Boolean.getBoolean("charun.legacyFishing")) {
            com.CharunCore.server.worldgen.structure2.LootTableLoader.Ctx c =
                    new com.CharunCore.server.worldgen.structure2.LootTableLoader.Ctx();
            int heldSlot = 36 + heldItemSlot;
            c.tool = BlockManager.itemIdToName(data.inventoryIds[heldSlot]);
            // 原版 luck = 玩家 luck 属性 + 海之眷顾等级（项目无 luck 属性，取附魔等级）
            c.luck = data.getSlotEnchant(heldSlot, BlockManager.getEnchantId("luck_of_the_sea"));
            c.inOpenWater = isOpenWater(bx, by, bz);
            java.util.List<com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry> rolled =
                    com.CharunCore.server.worldgen.structure2.LootTableLoader.generateLoot(
                            "gameplay/fishing",
                            java.util.concurrent.ThreadLocalRandom.current().nextLong(), c);
            boolean any = false;
            String lastCaught = null;
            for (com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry e : rolled) {
                if (e.count <= 0) continue;
                int id = BlockManager.getItemIdByName(e.itemName);
                if (id <= 0) continue;
                var fishCaughtEvt = EVENTS.fire(
                        new com.CharunCore.server.plugin.event.events.PlayerFishEvent(this, e.itemName));
                if (fishCaughtEvt.isCancelled()) return;
                // 【#69】带组件（损坏的靴子/附魔弓/水息药水）
                java.util.Map<Integer, Integer> ench = null;
                if (e.enchants != null && !e.enchants.isEmpty()) {
                    ench = new java.util.LinkedHashMap<>();
                    for (java.util.Map.Entry<String, Integer> en : e.enchants.entrySet()) {
                        int eid = BlockManager.getEnchantId(en.getKey());
                        if (eid >= 0) ench.put(eid, en.getValue());
                    }
                }
                giveItemWithData(id, e.count, ench, e.potion, e.customName, e.damage);
                lastCaught = e.itemName;
                any = true;
            }
            if (any) {
                sendSoundAt("minecraft:entity.fishing_bobber.splash", x, y + 1.0, z, 0.5f, 1.0f);
                AdvancementManager.onFishingCaught(this, lastCaught);
                StatisticsManager.add(this, "custom", "fish_caught", 1);
            }
            return;
        }
        // ── 旧实现（`-Dcharun.legacyFishing=true`）──
        double r = Math.random();
        String item;
        if (r < 0.05) {
            String[] treasure = {"bow", "enchanted_book", "name_tag", "nautilus_shell", "saddle"};
            item = treasure[(int) (Math.random() * treasure.length)];
        } else if (r < 0.35) {
            String[] junk = {"stick", "bone", "string", "ink_sac", "leather", "bowl",
                             "rotten_flesh", "paper", "glass_bottle"};
            item = junk[(int) (Math.random() * junk.length)];
        } else {
            String[] fish = {"cod", "salmon", "tropical_fish", "pufferfish"};
            item = fish[(int) (Math.random() * fish.length)];
        }
        int id = BlockManager.getItemIdByName(item);
        if (id > 0) {
            giveItem(id, 1);
            sendSoundAt("minecraft:entity.fishing_bobber.splash", x, y + 1.0, z, 0.5f, 1.0f);
        }
    }

    private boolean isAlwaysEdible(String itemName) {
        return itemName.equals("golden_apple") || itemName.equals("enchanted_golden_apple")
            || itemName.equals("chorus_fruit") || itemName.equals("honey_bottle")
            || itemName.equals("milk_bucket");
    }

    private float getSaturationModifier(String itemName) {
        return switch (itemName) {
            case "golden_apple", "enchanted_golden_apple", "golden_carrot" -> 2.4f;
            case "cooked_beef", "cooked_porkchop", "cooked_mutton", "cooked_salmon" -> 1.6f;
            case "cooked_chicken", "cooked_rabbit", "cooked_cod", "baked_potato",
                 "bread", "beetroot_soup", "mushroom_stew", "rabbit_stew", "pumpkin_pie" -> 1.2f;
            case "apple", "carrot", "melon_slice", "cookie", "beetroot",
                 "sweet_berries", "glow_berries", "dried_kelp", "chorus_fruit" -> 0.6f;
            case "beef", "porkchop", "mutton", "chicken", "rabbit",
                 "cod", "salmon", "tropical_fish", "potato" -> 0.6f;
            case "rotten_flesh", "spider_eye" -> 0.2f;
            default -> 0.6f;
        };
    }

    private int getFoodValue(String itemName) {
        Integer p = FOOD_POINTS.get(itemName);
        if (p != null) return p;
        return switch (itemName) {
            case "apple" -> 4;
            case "golden_apple" -> 8;
            case "enchanted_golden_apple" -> 8;
            case "bread" -> 5;
            case "cooked_beef", "cooked_porkchop", "cooked_mutton", "cooked_chicken", "cooked_rabbit" -> 6;
            case "beef", "porkchop", "mutton", "chicken", "rabbit" -> 3;
            case "cooked_cod", "cooked_salmon" -> 5;
            case "cod", "salmon", "tropical_fish" -> 2;
            case "carrot" -> 3;
            case "golden_carrot" -> 6;
            case "potato" -> 1;
            case "baked_potato" -> 5;
            case "beetroot" -> 1;
            case "beetroot_soup" -> 6;
            case "mushroom_stew" -> 6;
            case "rabbit_stew" -> 10;
            case "cookie" -> 2;
            case "melon_slice" -> 2;
            case "dried_kelp" -> 1;
            case "sweet_berries" -> 2;
            case "glow_berries" -> 2;
            case "cooked_honey" -> 6;
            case "pumpkin_pie" -> 8;
            case "chorus_fruit" -> 4;
            case "spider_eye" -> 2;
            case "rotten_flesh" -> 4;
            case "milk_bucket" -> 0;
            default -> 0;
        };
    }

    /** 紫颂果: 生存 100% 随机传送到附近安全位置(原版外岛核心机动)。 */
    private void chorusFruitTeleport() {
        if (gameMode == 1 || gameMode == 3) return; // 创造/旁观不传送
        java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
        double nx = x + (r.nextDouble() * 16.0 - 8.0);
        double nz = z + (r.nextDouble() * 16.0 - 8.0);
        int bx = (int) Math.floor(nx), bz = (int) Math.floor(nz);
        int foundY = Integer.MIN_VALUE;
        for (int dy = -8; dy <= 8; dy++) {
            int ty = (int) Math.floor(y) + dy;
            if (ty < -63 || ty > 319) continue;
            String here = BlockStateHelper.getName(
                WorldManager.getBlockState(currentDim, bx, ty, bz));
            String above = BlockStateHelper.getName(
                WorldManager.getBlockState(currentDim, bx, ty + 1, bz));
            String below = BlockStateHelper.getName(
                WorldManager.getBlockState(currentDim, bx, ty - 1, bz));
            if ("air".equals(here) && "air".equals(above) && !"air".equals(below)) {
                foundY = ty;
                break;
            }
        }
        if (foundY == Integer.MIN_VALUE) foundY = (int) findSafeArrivalY(currentDim, bx, bz);
        teleportPlayer(this, nx, (double) foundY, nz);
    }

    public void teleportToDimension(io.netty.channel.ChannelHandlerContext ctx,
                                      DimensionType targetDim) {
        teleportToDimension(ctx, targetDim, false);
    }

    public void teleportToDimension(io.netty.channel.ChannelHandlerContext ctx,
                                      DimensionType targetDim,
                                      boolean buildReturnPortal) {
        DimensionType fromDim = this.currentDim;
        if (fromDim == targetDim) return;

        double scale = 1.0;
        if (targetDim == DimensionType.THE_NETHER
                && fromDim == DimensionType.OVERWORLD) {
            scale = 1.0 / 8.0;
        } else if (fromDim == DimensionType.THE_NETHER
                && targetDim == DimensionType.OVERWORLD) {
            scale = 8.0;
        }
        int targetX = (int) Math.round(this.x * scale);
        int targetZ = (int) Math.round(this.z * scale);
        if (targetDim == DimensionType.THE_END) {
            targetX = 100; targetZ = 0;
        } else if (fromDim == DimensionType.THE_END) {
            // Bug58: 从末地返回主世界 —— 原版回到玩家重生点(床/重生锚), 无则回到世界出生点。
            // 曾硬编码 (0,0) -> 出现在出生点之外的随机位置(那里可能恰好有之前建造的平台)。
            if (data.respawnY != Integer.MIN_VALUE) {
                targetX = data.respawnX; targetZ = data.respawnZ;
            } else {
                double[] sp = WorldManager.resolveWorldSpawn();
                targetX = (int) sp[0]; targetZ = (int) sp[2];
            }
        }

        String dimName = targetDim.key;

        EntityManager.onPlayerChangeDimension(this);

        int endPlatformY = -1;
        if (targetDim == DimensionType.THE_END) {
            EndDragonFight.onPlayerEnterEnd(this);
            endPlatformY = EndDragonFight.createObsidianPlatform();
        }

        // Respawn (0x50) = CommonPlayerSpawnInfo + dataKept byte
        sendPacket(ctx, 0x50, pb -> {
            pb.writeVarInt(targetDim.registryId);   // dimension type registry index
            pb.writeString(dimName);                // dimension name
            pb.writeLong(WorldManager.getSeed());   // hashed seed
            pb.writeByte((byte) this.gameMode);     // game mode
            pb.writeByte((byte) -1);                // previous game mode
            pb.writeBoolean(false);                 // is debug
            pb.writeBoolean(false);                 // is flat
            pb.writeBoolean(false);                 // has death location
            pb.writeVarInt(300);                    // portal cooldown
            pb.writeVarInt(targetDim.seaLevel);     // sea level
            pb.writeByte((byte) 0x03);              // dataKept = KEEP_ALL_DATA (attributes|metadata)
        });

        this.currentDim = targetDim;
        // Bug1: 维度切换后客户端重建 LocalPlayer, 权限等级(F3+F4/命令方块编辑)丢失。
        // 与登录时一样补发 entity_event 24+opLevel, 并在 1 秒后兜底重发一次。
        final int dimOpLevel = Math.max(0, Math.min(4, opLevel()));
        sendPacket(ctx, 0x22, pb -> {
            pb.writeInt(eid);
            pb.writeByte((byte) (24 + dimOpLevel));
        });
        // Bug1 强化: 与重生路径保持一致 —— abilities / player_info_update(ADD|GAMEMODE|LISTED) /
        // game_state(3) / declare_commands 都要重发。1.21.5+ 客户端权限集由命令树派生,
        // LocalPlayer.gamemode 由 player_info/game_state 刷新; 只发 entity_event 不够。
        sendAbilitiesUpdate();
        final int dimGm = this.gameMode;
        for (NetworkHandler h : players.values()) {
            if (h.ctx == null || !h.ctx.channel().isActive()) continue;
            h.sendPacket(h.ctx, 0x44, pb -> {
                pb.writeByte(0x01 | 0x04 | 0x08);
                pb.writeVarInt(1); pb.writeUUID(this.uuid); pb.writeString(this.username);
                writeProfileProperties(pb, this.profileProperties);
                pb.writeVarInt(dimGm);
                pb.writeBoolean(true);
            });
        }
        sendPacket(ctx, 0x26, pb -> { pb.writeByte(3); pb.writeFloat(dimGm); });
        sendCommandsPacket(ctx);
        final ChannelHandlerContext dimCtx = ctx;
        // 【修复】ctx 可能为 null（玩家已断开，或无头测试的假玩家）。这个定时任务只是
        // **延迟刷新实体元数据**的装饰性发包，但原先直接 ctx.executor() 会抛 NPE，
        // 从而**中断后续全部逻辑** —— 包括坐标赋值(10574)与 buildReturnPortal(10583)，
        // 表现为"维度变了但人没挪窝"。ctx 为空时跳过即可（它本就无处可发）。
        if (ctx != null) {
            ctx.executor().schedule(() -> {
                if (dimCtx.channel().isActive() && !isDead && this.currentDim == targetDim) {
                    int lvl = Math.max(0, Math.min(4, opLevel()));
                    sendPacket(dimCtx, 0x22, pb -> {
                        pb.writeInt(this.eid);
                        pb.writeByte((byte) (24 + lvl));
                    });
                }
            }, 1, java.util.concurrent.TimeUnit.SECONDS);
        }
        // 成就系统：进入维度事件 (P12)
        AdvancementManager.onEnterDimension(this, dimName);
        EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerChangedWorldEvent(this, dimName));
        this.x = targetX + 0.5;
        this.z = targetZ + 0.5;
        // #38: 从别的维度回主世界/末地时必须落到**露天地表**，不能自顶向下找"第一个洞"
        // （那会先撞上洞穴顶板下的空腔 → 人被塞进洞里）。下界无天可露，保持原语义。
        boolean wantSurface = targetDim == DimensionType.OVERWORLD
                || targetDim == DimensionType.THE_END;
        this.y = endPlatformY > 0
                ? endPlatformY
                : findSafeArrivalY(targetDim, targetX, targetZ, wantSurface);
        this.fallDistance = 0.0f;
        this.isDead = false;
        this.portalTimer = -300;
        // #26: 落在门前一格时，玩家并未站在门内 —— 重新武装，让他可以主动走回门里。
        // （若退化成"门内落脚"的兜底分支，tick 里的 portalArmed 自会保持 false 防震荡。）
        this.portalArmed = true;

        if (buildReturnPortal) {
            int[] existing = findNearbyPortal(targetDim, targetX, (int) this.y, targetZ, 64);
            int px = targetX, pz = targetZ, py = (int) this.y;
            if (existing != null) {
                px = existing[0]; pz = existing[2]; py = existing[1];
            } else {
                buildNetherPortalFrame(targetDim, targetX, (int) this.y, targetZ);
            }
            // #26: 落点必须放在传送门**外侧**（门前一格），不能放进门的传送门方块里。
            // 原版把实体放在门的"出口侧"，玩家走出来即可；项目此前把人塞进门内
            // （py+1 且 XZ 就是门柱所在格），配合 portalTimer 冷却一过就反复传送，
            // 表现为"进入传送门消失"。这里退到门前一格，并选一个可站立的落脚点；
            // 实在找不到（被墙堵死）才退回门内，靠 portalArmed 兜底防震荡。
            int[] stand = findStandableBesidePortal(targetDim, px, py, pz);
            if (stand != null) {
                this.x = stand[0] + 0.5;
                this.y = stand[1];
                this.z = stand[2] + 0.5;
            } else {
                this.x = px + 0.5;
                this.y = py + 1.0;
                this.z = pz + 0.5;
            }
        }

        int tpId = ++this.teleportIdCounter;
        markTeleportPending(this.x, this.y, this.z);
        sendPlayerPositionPacket(ctx, tpId, this.x, this.y, this.z);

        // 关键修复：维度切换/重生后必须发送 Game Event 13 (LEVEL_CHUNKS_LOAD_START)，
        // 否则客户端 ClientLevel 的 LevelLoadStatusManager 不会进入“等待玩家区块编译”状态，
        // 加载地形界面永远不会关闭（只能重进服务器才能看到地形）。
        // 登录流程在 sendLoginPlay 末尾已发送同样的 0x26 包，所以登录正常、传送卡住。
        // 包格式：writeByte(event=13) + writeFloat(param=0.0f)（参见 ClientboundGameEventPacket）。
        sendPacket(ctx, 0x26, pb -> { pb.writeByte(13); pb.writeFloat(0.0f); });
        // SetTime：使用真实世界时间(原版 sendLevelInfo); 末地 fixedTime=18000 锁定夜晚
        long age = Main.worldAge;
        long time = (targetDim == DimensionType.THE_END)
            ? 18000L : Main.dayTime;
        sendPacket(ctx, 0x6F, pb -> { pb.writeLong(age); pb.writeLong(time); pb.writeBoolean(true); });

        loadedChunks.clear();
        resetChunkSendQueue();
        // 【修复】ctx 为空时跳过异步发块（无头测试/已断开连接）。此处只是把区块投递到
        // 玩家所属 event loop，ctx 为空说明没有真实连接可投递。
        if (ctx != null) ctx.executor().execute(() -> sendInitialChunks(ctx));
    }

    /**
     * End gateway travel: main island -> outer end island (and back).
     * Vanilla places the arrival platform at the target and links the two gateways;
     * here we use one fixed outer-island landing spot with a return gateway next to it.
     */
    private void teleportViaEndGateway(io.netty.channel.ChannelHandlerContext ctx) {
        DimensionType end = DimensionType.THE_END;
        if (this.currentDim != end) return;

        boolean onMainIsland = Math.abs(this.x) < 256 && Math.abs(this.z) < 256;
        // ★ #5：先看这扇门自己的 BE（原版 TheEndGatewayBlockEntity 的 ExitPortal/ExactTeleport）。
        //   end_gateway_return 是 exact=true + exit=[100,50,0]，即"外岛 → 主岛"的返回门；
        //   玩家自己搭的折跃门没有 BE，才退回随机落点。
        int[] beExit = null;
        boolean exact = false;
        int[] gp = scanPortalBlockPos();
        if (gp != null) {
            Chunk gc = WorldManager.getChunk(this.currentDim, gp[0] >> 4, gp[2] >> 4);
            org.cloudburstmc.nbt.NbtMap be = gc == null ? null
                : gc.getBlockEntity(gp[0] & 15, gp[1], gp[2] & 15);
            // 注意：NbtMap.getCompound 对缺失键返回**空 map 而非 null**，必须 containsKey 判定
            if (be != null && be.containsKey("ExitPortal")) {
                org.cloudburstmc.nbt.NbtMap ep = be.getCompound("ExitPortal");
                if (ep != null && ep.containsKey("X")) {
                    beExit = new int[]{ep.getInt("X"), ep.getInt("Y"), ep.getInt("Z")};
                    exact = be.getByte("ExactTeleport") != 0;
                }
            }
        }
        int tx, tz, exitY;
        if (beExit != null) {
            java.util.Random r = new java.util.Random(
                java.util.concurrent.ThreadLocalRandom.current().nextLong());
            // 非 exact：在 exit 附近 ±3 格抖动（原版 findExitPosition 的近似）
            tx = beExit[0] + (exact ? 0 : r.nextInt(7) - 3);
            tz = beExit[2] + (exact ? 0 : r.nextInt(7) - 3);
            exitY = beExit[1];
        } else {
            // 原版每个 gateway 出口都是随机点; 曾硬编码成固定 (1000,0)/(4,0)
            // -> 所有外岛门户都把玩家扔到同一个地方, End 探索等于没有出口网络。
            java.util.Random r = new java.util.Random(
                java.util.concurrent.ThreadLocalRandom.current().nextLong());
            int[] exit = onMainIsland
                ? EndDragonFight.randomOuterExit(r)
                : EndDragonFight.randomGatewayExit(r);
            tx = exit[0];
            tz = exit[2];
            exitY = exit[1];
        }

        // ★★★【#199】落点区块**没加载**时绝不能直接算落点。
        //   世界 tick 线程里 `getBlockState` 读未加载区块恒为 0、`setBlock` 是空操作
        //   （见 WorldManager.getChunk 的 isTickThread 分支）⇒ 旧实现会得到
        //   surface = -1 → padY 兜底 74，平台一块也写不进去，然后把玩家 tp 到 y=75
        //   **虚空正中**（实机「折跃门把我干进虚空」）。现在改为：
        //   先记下目的地，丢 IO 线程预载区块，由 tickSurvival 每刻重试，加载完成再真传。
        if (!WorldManager.isChunkCached(end, gwKey(tx >> 4, tz >> 4))) {
            beginGatewayPendingTeleport(end, tx, tz, exitY, exact);
            return;
        }
        applyGatewayTeleport(ctx, end, tx, tz, exitY);
    }

    // ---------------------------------------------------------------------
    // 【#199】折跃门传送的"等区块"状态机
    //
    // 折跃门落点在半径 96~1000 的环上，那一列区块几乎必然没加载。tick 线程既不能读
    // 地形也不能写平台，所以必须把传送拆成两步：
    //   ① 记目的地 + 丢 IO 线程 getChunk（会生成地形与 feature）
    //   ② tickSurvival 每刻检查缓存，一就绪就落地（按**真实地形高度**落，不再猜 y=75）
    // 超时（600 tick = 30s）则放弃并提示，绝不再往虚空里扔人。
    // ---------------------------------------------------------------------
    private boolean gwPending = false;
    private int gwTx, gwTz, gwExitY, gwWaitTicks;
    private boolean gwExact;

    /** 沿径向外推找陆地的状态：方向单位向量 + 当前半径（每次 +16 = 一个区块）。 */
    private double gwDirX, gwDirZ;
    private int gwRadius;
    private boolean gwLoadQueued;

    /**
     * 记录待完成的折跃门传送，并让 IO 线程去生成目标区块。
     *
     * <p>★【#199】不只要"加载目标区块"，还要**沿径向外推找真正的陆地**：
     * 原版 `TheEndGatewayBlockEntity.findExitPosition` 从 1024 格外开始，
     * 跳过"非空 chunk"再跳过"空 chunk"，落在**虚空与陆地的交界**；
     * 我们的末地外岛稀疏，1024 处八个方向只有 2 个有地（实测），
     * 光按 1024 直接落点仍会掉虚空。这里用同样的思路做成异步状态机。
     */
    private void beginGatewayPendingTeleport(DimensionType end, int tx, int tz, int exitY, boolean exact) {
        gwPending = true;
        gwTx = tx; gwTz = tz; gwExitY = exitY; gwExact = exact;
        gwWaitTicks = 0;
        gwLoadQueued = false;
        double len = Math.hypot(tx, tz);
        if (len < 1.0E-3) {
            double a = java.util.concurrent.ThreadLocalRandom.current().nextDouble() * Math.PI * 2.0;
            gwDirX = Math.cos(a); gwDirZ = Math.sin(a);
        } else {
            gwDirX = tx / len; gwDirZ = tz / len;
        }
        double rad = Math.hypot(tx, tz);
        gwRadius = exact ? (int) rad : 1024;
        final int cx = (int) Math.floor(gwDirX * gwRadius) >> 4;
        final int cz = (int) Math.floor(gwDirZ * gwRadius) >> 4;
        WorldManager.getIoExecutor().execute(() -> WorldManager.getChunk(end, cx, cz));
        if (ctx != null) {
            sendActionBar("§7折跃门正在定位落点…");
        }
    }

    /** 每 tick 推进待完成的传送（由 tickSurvival 调用）。 */
    private void tickPendingGatewayTeleport() {
        if (!gwPending) return;
        DimensionType end = DimensionType.THE_END;
        int px, pz;
        if (gwExact) {
            px = gwTx; pz = gwTz;
        } else {
            px = (int) Math.floor(gwDirX * gwRadius);
            pz = (int) Math.floor(gwDirZ * gwRadius);
        }
        if (!WorldManager.isChunkCached(end, gwKey(px >> 4, pz >> 4))) {
            if (!gwLoadQueued) {
                final int cx = px >> 4, cz = pz >> 4;
                gwLoadQueued = true;
                WorldManager.getIoExecutor().execute(() -> WorldManager.getChunk(end, cx, cz));
            }
            if (++gwWaitTicks > 1200) {
                gwPending = false;
                if (ctx != null) sendActionBar("§c折跃门落点区块加载超时，已就地传送");
                applyGatewayTeleport(ctx, end, px, pz, gwExitY);
            }
            return;
        }
        gwLoadQueued = false;
        gwWaitTicks = 0;
        if (gwExact || chunkHasLand(end, px >> 4, pz >> 4)) {
            gwPending = false;
            applyGatewayTeleport(ctx, end, px, pz, gwExitY);
            return;
        }
        // 这一块是空海：沿径向外推一个区块再试（最多到 2200 格）
        gwRadius += 16;
        if (gwRadius > 2200) {
            gwPending = false;
            int fx = (int) Math.floor(gwDirX * 1024), fz = (int) Math.floor(gwDirZ * 1024);
            applyGatewayTeleport(ctx, end, fx, fz, gwExitY);   // 走"铺平台"兜底
        }
    }

    /** 该区块里有没有"陆地"（任意一列在 y 30..120 之间有非空气方块）。 */
    private static boolean chunkHasLand(DimensionType dim, int cx, int cz) {
        Chunk c = WorldManager.getChunkCached(dim, cx, cz);
        if (c == null) return false;
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = 120; y >= 30; y--) {
                    if (c.getBlock(x, y, z) != 0) return true;
                }
            }
        }
        return false;
    }

    /**
     * 真正落地：按**已加载的地形**找可站立高度，必要时补一小块平台，然后发传送包。
     *
     * <p>精确门（`ExactTeleport=1`）不建平台 —— 原版那些落点本就存在（主岛基岩台）。
     */
    private void applyGatewayTeleport(io.netty.channel.ChannelHandlerContext ctx,
                                      DimensionType end, int tx, int tz, int exitY) {
        int landY = buildGatewayLandingPlatform(end, tx, tz, exitY);
        // 若目标列本身是虚空，落地时已被环形外扩挪到最近的有地列
        this.x = gwLandX + 0.5;
        this.y = landY;
        this.z = gwLandZ + 0.5;
        this.fallDistance = 0.0f;

        final int tpId = ++this.teleportIdCounter;
        markTeleportPending(this.x, this.y, this.z);
        final double fx = this.x, fy = this.y, fz = this.z;
        sendPlayerPositionPacket(ctx, tpId, fx, fy, fz);
        sendSoundAt("minecraft:block.end_gateway.spawn", this.x, this.y, this.z, 1.0f, 1.0f);

        resetChunkSendQueue();
        // 【修复】同上：ctx 为空时无连接可投递，跳过异步发块。
        if (ctx != null) ctx.executor().execute(() -> sendInitialChunks(ctx));
    }

    /** 落点正下方 1~3 格内是否有可站立的固体（精确折跃门落点的兜底判定）。 */
    private static boolean solidLanding(DimensionType dim, int x, int y, int z) {
        int st = WorldManager.getBlockState(dim, x, y, z);
        if (st == 0) return false;
        String n = BlockStateHelper.getName(st);
        if (n == null) return false;
        if (n.contains("air") || n.contains("water") || n.contains("lava")) return false;
        // 上两格要能站人（否则落进 chorus 树干/末地石堆里）
        int up1 = WorldManager.getBlockState(dim, x, y + 1, z);
        int up2 = WorldManager.getBlockState(dim, x, y + 2, z);
        return passable(up1) && passable(up2);
    }

    private static boolean passable(int st) {
        if (st == 0) return true;
        String n = BlockStateHelper.getName(st);
        return n != null && (n.contains("air") || n.equals("water"));
    }

    /**
     * 折跃门落点：**按已加载的真实地形**决定站立高度，必要时补一小块平台 + 返程门。
     *
     * <p>★【#199】旧实现只在 {@code (cx,cz)} 这一列从顶往下找第一个非空方块，且
     * {@code getBlockState} 对未加载区块恒返回 0 ⇒ `surface = -1` → 兜底 y=74，
     * 而 tick 线程的 `setBlock` 对未加载区块是空操作 ⇒ **平台没建成，人被 tp 进虚空**。
     * 现在调用方保证区块已加载（见 {@code beginGatewayPendingTeleport}），并且：
     * <ol>
     *   <li>先看目标列 preferY 上下有没有"可站立的固体顶面"；</li>
     *   <li>没有就按环形向外扩 16 格（33×33，与原版 `a(dvt,pos,16,true)` 一致）找最近的一列；</li>
     *   <li>真的一块地都没有（纯虚空）才在 y=75 铺 5×5 末地石 —— 此时区块已加载，
     *       写入一定生效，是"安全兜底"而非"空操作"。</li>
     * </ol>
     *
     * @param preferY BE 里 `ExitPortal` 给的期望高度（精确门就是它）
     * @return 玩家应站立的 Y（脚底）
     */
    private int buildGatewayLandingPlatform(DimensionType dim, int cx, int cz, int preferY) {
        int endStone = BlockStateHelper.getDefault("end_stone");
        int gateway = BlockStateHelper.getDefault("end_gateway");

        int topY = Math.min(dim.minY + dim.height - 2, Math.max(preferY + 24, 90));
        int groundX = cx, groundZ = cz, surface = -1;
        // 环形外扩（半径 0..8，切比雪夫环）找最近的有地列的列
        for (int r = 0; r <= 16 && surface < 0; r++) {
            for (int dx = -r; dx <= r && surface < 0; dx++) {
                for (int dz = -r; dz <= r && surface < 0; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = cx + dx, z = cz + dz;
                    for (int y = topY; y > dim.minY + 1; y--) {
                        if (solidLanding(dim, x, y, z)) {   // 该格是固体（且上方不是固体）
                            surface = y;
                            groundX = x; groundZ = z;
                            break;
                        }
                    }
                }
            }
        }

        int padY;
        if (surface >= 0) {
            padY = surface;
        } else if (Boolean.getBoolean("charun.legacyGatewayVoid")) {
            // 纯虚空旧逻辑：仅 5×5 方块
            padY = 75;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    WorldManager.setBlock(dim, cx + dx, padY, cz + dz, endStone);
                    broadcastBlockChange(dim, cx + dx, padY, cz + dz, endStone);
                }
            }
        } else {
            // 原版 EndIslandFeature：按随机半径生成的倒圆锥台阶小岛
            padY = 74;
            java.util.Random r = new java.util.Random(cx * 341873128712L ^ cz * 132897987541L);
            float radius = r.nextInt(3) + 4.0f;
            int dyLayer = 0;
            while (radius > 0.5f) {
                int rMin = (int) Math.floor(-radius);
                int rMax = (int) Math.ceil(radius);
                for (int dx = rMin; dx <= rMax; dx++) {
                    for (int dz = rMin; dz <= rMax; dz++) {
                        if ((float) (dx * dx + dz * dz) <= (radius + 1.0f) * (radius + 1.0f)) {
                            WorldManager.setBlock(dim, cx + dx, padY + dyLayer, cz + dz, endStone);
                            broadcastBlockChange(dim, cx + dx, padY + dyLayer, cz + dz, endStone);
                        }
                    }
                }
                radius -= r.nextInt(2) + 0.5f;
                dyLayer--;
            }
        }

        // 落点上方 3 格清空（外岛可能落进 chorus 树/末地石堆里）
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 1; dy <= 3; dy++) {
                    int st = WorldManager.getBlockState(dim, groundX + dx, padY + dy, groundZ + dz);
                    if (st != 0) {
                        WorldManager.setBlock(dim, groundX + dx, padY + dy, groundZ + dz, 0);
                        broadcastBlockChange(dim, groundX + dx, padY + dy, groundZ + dz, 0);
                    }
                }
            }
        }

        // 返程网关：立在落点旁边（同一列已加载，能真的建出来）
        int gx = groundX + 4, gy = padY + 1, gz = groundZ;
        if (gateway > 0
                && !"end_gateway".equals(BlockStateHelper.getName(
                        WorldManager.getBlockState(dim, gx, gy, gz)))) {
            com.CharunCore.server.world.entity.EndDragonFight.placeReturnGateway(dim, gx, gy, gz);
        }

        // 落点被外扩挪过（原列是虚空）时，把玩家放到真的那块地上
        if (groundX != cx || groundZ != cz) {
            this.gwLandX = groundX;
            this.gwLandZ = groundZ;
        } else {
            this.gwLandX = cx;
            this.gwLandZ = cz;
        }
        return padY + 1;
    }

    /** 落点被"环形外扩"挪动后的实际列（applyGatewayTeleport 用）。 */
    private int gwLandX, gwLandZ;

    /** 【#199 用例】跑一次落点计算，返回 {实际x, 站立y, 实际z}（不传送）。 */
    public int[] testGatewayLanding(int tx, int tz, int exitY) {
        int y = buildGatewayLandingPlatform(DimensionType.THE_END, tx, tz, exitY);
        return new int[]{gwLandX, y, gwLandZ};
    }

    private static long gwKey(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    /** Search for an existing nether_portal block within a cube radius. Returns {x,y,z} or null. */
    /**
     * 就近寻找已有传送门。曾用 radius×radius×65 全量 WorldManager.getBlockState,
     * 在 Netty 通道线程上一次触发 ~108 万次方块查询并同步生成 ~17×17 个区块,
     * 每次进下界都会把 tick 循环卡住数秒。现在:
     *   - 只读已缓存区块(getBlockStateCached, 未加载直接跳过, 不触发生成)
     *   - 按切比雪夫半径由内向外扩散, 找到第一个就返回(即"最近", 且命中时几乎零开销)
     */
    /**
     * 破坏方块后校验邻近的下界传送门。原版门框不再完整时会清掉传送门方块;
     * 曾完全不校验 -> 拆掉一角黑曜石的传送门依旧能传送, 门框可以只有一半。
     */
    private void invalidatePortalIfFrameBroken(int x, int y, int z) {
        int[][] dirs = {{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
        for (int[] d : dirs) {
            int px = x + d[0], py = y + d[1], pz = z + d[2];
            int st = WorldManager.getBlockStateCached(this.currentDim, px, py, pz);
            if (st == 0) continue;
            if (!"nether_portal".equals(BlockStateHelper.getName(st))) continue;
            clearPortalIfFrameBroken(px, py, pz, st);
            return;
        }
    }

    /** 由一个传送门方块推出整个门矩形, 门框非全黑曜石则清空矩形。 */
    private void clearPortalIfFrameBroken(int px, int py, int pz, int state) {
        boolean alongX = "x".equals(BlockStateHelper.getProp(state, "axis"));
        int stepX = alongX ? 1 : 0, stepZ = alongX ? 0 : 1;
        int minW = 0, maxW = 0, minY = 0, maxY = 0;
        while (isPortalAt(px + (minW - 1) * stepX, py, pz + (minW - 1) * stepZ)) minW--;
        while (isPortalAt(px + (maxW + 1) * stepX, py, pz + (maxW + 1) * stepZ)) maxW++;
        while (isPortalAt(px, py + minY - 1, pz)) minY--;
        while (isPortalAt(px, py + maxY + 1, pz)) maxY++;

        int obsidian = BlockStateHelper.getDefault("obsidian");
        boolean intact = true;
        for (int w = minW - 1; w <= maxW + 1 && intact; w++) {
            if (WorldManager.getBlockStateCached(this.currentDim,
                    px + w * stepX, py + minY - 1, pz + w * stepZ) != obsidian) intact = false;
            if (WorldManager.getBlockStateCached(this.currentDim,
                    px + w * stepX, py + maxY + 1, pz + w * stepZ) != obsidian) intact = false;
        }
        for (int h = minY; h <= maxY && intact; h++) {
            if (WorldManager.getBlockStateCached(this.currentDim,
                    px + (minW - 1) * stepX, py + h, pz + (minW - 1) * stepZ) != obsidian) intact = false;
            if (WorldManager.getBlockStateCached(this.currentDim,
                    px + (maxW + 1) * stepX, py + h, pz + (maxW + 1) * stepZ) != obsidian) intact = false;
        }
        if (intact) return;

        for (int w = minW; w <= maxW; w++) {
            for (int h = minY; h <= maxY; h++) {
                int bx = px + w * stepX, bz = pz + w * stepZ, by = py + h;
                if (!isPortalAt(bx, by, bz)) continue;
                WorldManager.setBlock(this.currentDim, bx, by, bz, 0);
                broadcastBlockChange(this.currentDim, bx, by, bz, 0);
            }
        }
    }

    private boolean isPortalAt(int x, int y, int z) {
        int st = WorldManager.getBlockStateCached(this.currentDim, x, y, z);
        return st != 0 && "nether_portal".equals(BlockStateHelper.getName(st));
    }

    private int[] findNearbyPortal(DimensionType dim, int cx, int cy, int cz, int radius) {
        int yLo = Math.max(dim.minY + 1, cy - 32);
        int yHi = Math.min(dim.minY + dim.height - 2, cy + 32);
        for (int r = 0; r <= radius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    // 只扫本圈边界, 内圈已在更小的 r 处理过
                    if (r > 0 && Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    for (int by = yLo; by <= yHi; by++) {
                        int st = WorldManager.getBlockStateCached(dim, cx + dx, by, cz + dz);
                        if (st == 0) continue;
                        // nether_portal 有 axis=x/z 两种状态, 必须按方块名比较而非状态 id
                        if (!"nether_portal".equals(BlockStateHelper.getName(st))) continue;
                        return new int[]{cx + dx, by, cz + dz};
                    }
                }
            }
        }
        return null;
    }

    /** Build a 4x5 obsidian frame with a lit portal interior, oriented on the X axis. */
    private void buildNetherPortalFrame(DimensionType dim, int bx, int by, int bz) {
        int obsidian = BlockStateHelper.getDefault("obsidian");
        int portal = BlockStateHelper.withProp(
                BlockStateHelper.getDefault("nether_portal"), "axis", "x");

        for (int ox = -1; ox <= 2; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                WorldManager.setBlock(dim, bx + ox, by - 1, bz + oz, obsidian);
            }
        }
        for (int ox = -1; ox <= 2; ox++) {
            for (int oy = 0; oy <= 4; oy++) {
                boolean edge = (ox == -1 || ox == 2 || oy == 4);
                int state = edge ? obsidian : portal;
                if (!edge) {
                    WorldManager.setBlock(dim, bx + ox, by + oy, bz - 1, 0);
                    WorldManager.setBlock(dim, bx + ox, by + oy, bz + 1, 0);
                }
                WorldManager.setBlock(dim, bx + ox, by + oy, bz, state);
                broadcastBlockChange(dim, bx + ox, by + oy, bz, state);
            }
        }
    }

    /**
     * #26: 在传送门 (px,py,pz) 周围找一个"不在门里"的可站立落脚点。
     *
     * <p>{@code buildNetherPortalFrame} 造的门是 {@code axis=x}（门的平面横跨 X 轴、
     * 开口朝 ±Z），传送门方块位于 {@code z = pz} 那一列。因此玩家必须被放到
     * {@code pz±2}（门外一格），而不是门内。
     *
     * <p>返回 {x, y, z}（y 为脚所在格，double 化的整数高度）；找不到返回 null。
     */
    private int[] findStandableBesidePortal(DimensionType dim, int px, int py, int pz) {
        // 优先脚下高度，其次上一层（门前地面可能高/低一格）
        for (int dz : new int[]{-2, 2}) {
            for (int dy : new int[]{0, 1, -1}) {
                int tx = px, tz = pz + dz, ty = py + dy;
                if (WorldManager.getBlockState(dim, tx, ty, tz) == 0
                        && WorldManager.getBlockState(dim, tx, ty + 1, tz) == 0
                        && WorldManager.getBlockState(dim, tx, ty - 1, tz) != 0) {
                    return new int[]{tx, ty, tz};
                }
            }
        }
        // 退一步：门前一格是空气但脚下没实心（悬空）→ 铺一块石头再站上去
        for (int dz : new int[]{-2, 2}) {
            int tx = px, tz = pz + dz, ty = py;
            if (WorldManager.getBlockState(dim, tx, ty, tz) == 0
                    && WorldManager.getBlockState(dim, tx, ty + 1, tz) == 0) {
                int stone = BlockStateHelper.getDefault("stone");
                WorldManager.setBlock(dim, tx, ty - 1, tz, stone);
                broadcastBlockChange(dim, tx, ty - 1, tz, stone);
                return new int[]{tx, ty, tz};
            }
        }
        return null;
    }

    /**
     * #38: 在 tick 线程上探测落点前，必须保证目标区块**已真正加载**。
     *
     * <p>tick 线程的 {@code getBlockState} 走缓存只读分支，未加载区块返回 air；
     * 若不做这一步，{@code findSafeArrivalY} 会对着一根"全空气柱"扫描，
     * 找不到任何地面，最终掉进兜底平台分支（主世界 y=70 —— 地表以下的洞穴）。
     *
     * <p>实现要点：临时清除 tick 线程标记再调用 {@code WorldManager.getChunk}，
     * 让它走正常的生成/读盘路径；随后恢复标记，避免把本方法变成"tick 线程可生成区块"
     * 的后门（那条约束是 BUG7 的修复成果，必须保留）。
     */
    private void ensureChunkLoadedForArrival(DimensionType dim, int bx, int bz) {
        int cx = bx >> 4, cz = bz >> 4;
        if (WorldManager.isChunkCached(dim, ((long) cx << 32) | (cz & 0xFFFFFFFFL))) return;
        boolean wasTick = WorldManager.isOnTickThread();
        try {
            if (wasTick) WorldManager.unmarkTickThread();
            WorldManager.getChunk(dim, cx, cz);
            // 让该区块的 feature 也落地，否则落点算完后 feature 再补生成会把人埋掉
            WorldManager.generateFeatures(dim, cx, cz);
        } catch (Exception e) {
            System.out.println("[传送] 目标区块 (" + cx + "," + cz + "," + dim.key
                    + ") 预加载失败: " + e);
        } finally {
            if (wasTick) WorldManager.markTickThread();
        }
    }

    /** Find a safe Y to arrive at: 2 air blocks above a solid floor, building a platform if needed. */
    private double findSafeArrivalY(DimensionType dim, int bx, int bz) {
        return findSafeArrivalY(dim, bx, bz, false);
    }

    /**
     * 在 (bx,bz) 这一柱里找一个"可以站人"的 y（脚所在格）。
     *
     * <p><b>#38 主因（实测确认）</b>：本方法常在**世界 tick 线程**上被调用（维度传送/
     * 复活）。tick 线程里 {@link WorldManager#getBlockState} 会退化成
     * {@code getBlockStateCached} —— **未加载区块一律返回 0(air)**。于是整根柱子扫下来
     * 块块都是 air，循环一个都没命中，直接掉进底部的"兜底平台"分支：
     * 在主世界 y=70 处凭空垒一块石头平台，玩家就被"传送进了洞穴"（y=70 在地表以下）。
     *
     * <p>因此这里**必须先强制加载目标区块**再做扫描。维度传送/复活是低频操作，
     * 同步加载一个区块的代价可以接受；不加载就永远只能得到错误的 air 柱。
     *
     * <p>{@code isSurface == true} 时只接受**露天地表**（柱中最高固体块的正上方），
     * 对齐原版的 {@code MOTION_BLOCKING} 高度图语义；{@code false} 时保留
     * 自顶向下找第一个开口的原语义（末地平台/下界等本身就处于封闭空间的落点）。
     */
    private double findSafeArrivalY(DimensionType dim, int bx, int bz, boolean isSurface) {
        // ★ #38: 先确保目标区块已加载，否则 tick 线程下整柱读出来全是 air。
        ensureChunkLoadedForArrival(dim, bx, bz);

        int top = dim == DimensionType.THE_NETHER ? 120 : dim.minY + dim.height - 2;
        int bottom = dim.minY + 1;

        if (isSurface) {
            // 从最高点向下找**第一块**固体：它上方就是露天地表。
            for (int yy = top; yy > bottom; yy--) {
                int floor = WorldManager.getBlockState(dim, bx, yy - 1, bz);
                if (floor == 0) continue;
                String fn = BlockStateHelper.getName(floor);
                if (fn != null && (fn.contains("water") || fn.contains("lava"))) continue;
                // 脚格与头格都必须可通行，否则继续往下（例如最高块上方恰好卡着树干）
                if (WorldManager.getBlockState(dim, bx, yy, bz) == 0
                        && WorldManager.getBlockState(dim, bx, yy + 1, bz) == 0) {
                    return yy;
                }
            }
            // 整柱没有空腔（例如被完全填实）→ 落到兜底平台逻辑
        } else {
            for (int yy = top; yy > bottom; yy--) {
                int floor = WorldManager.getBlockState(dim, bx, yy - 1, bz);
                if (floor == 0) continue;
                String fn = BlockStateHelper.getName(floor);
                if (fn != null && (fn.contains("water") || fn.contains("lava"))) continue;
                if (WorldManager.getBlockState(dim, bx, yy, bz) == 0
                        && WorldManager.getBlockState(dim, bx, yy + 1, bz) == 0) {
                    return yy;
                }
            }
        }

        int platformY = dim == DimensionType.THE_END ? 64
                : (dim == DimensionType.THE_NETHER ? 70 : 70);
        int plat = BlockStateHelper.getDefault(
                dim == DimensionType.THE_END ? "obsidian" : "stone");
        for (int ox = -2; ox <= 2; ox++) {
            for (int oz = -2; oz <= 2; oz++) {
                WorldManager.setBlock(dim, bx + ox, platformY - 1, bz + oz, plat);
                WorldManager.setBlock(dim, bx + ox, platformY, bz + oz, 0);
                WorldManager.setBlock(dim, bx + ox, platformY + 1, bz + oz, 0);
            }
        }
        return platformY;
    }

    /** Broadcast a player chat message (profileless_chat 0x21) to ALL online players. */
    private void broadcastPlayerMessage(String rawMsg) {
        org.cloudburstmc.nbt.NbtMap msgComp = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("text", rawMsg)
                .build();
        org.cloudburstmc.nbt.NbtMap contents = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("type", "minecraft:player")
                .putString("id", this.uuid.toString())
                .putString("name", this.username)
                .build();
        org.cloudburstmc.nbt.NbtMap hoverEvent = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("action", "show_entity")
                .putCompound("contents", contents)
                .build();
        org.cloudburstmc.nbt.NbtMap nameComp = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("text", this.username)
                .putString("insertion", this.username)
                .putCompound("hoverEvent", hoverEvent)
                .build();
        for (NetworkHandler p : players.values()) {
            if (p.ctx == null) continue;
            p.sendPacket(p.ctx, 0x21, pb -> {
                pb.writeAnonymousNbt(msgComp);   // message
                pb.writeVarInt(1);                // ChatType.Bound holder: varint(registryId+1), chat=0 → 1
                pb.writeAnonymousNbt(nameComp);   // name
                pb.writeBoolean(false);            // no target
            });
        }
    }

    private void broadcastMetadata() {
        for (NetworkHandler h : players.values()) {
            if (h == this || h.ctx == null) continue;
            h.sendPacket(h.ctx, 0x61, pb -> writePlayerPoseAndSleepMeta(pb, this, false));
        }
    }

    // =========================================================================
    // CHAT BROADCAST
    // =========================================================================

    /**
     * Broadcasts a system chat message (0x77) to ALL online players.
     *
     * FIX: previously sent the server-status JSON string via writeString().
     * The System Chat Message "content" field is anonymousNbt (compound payload,
     * no type byte or name prefix). writeAnonymousNbt() writes the correct format.
     */
    public static void broadcastSystemMessage(String text, String color) {
        org.cloudburstmc.nbt.NbtMap comp = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("text", text)
                .putString("color", color)
                .build();
        broadcastSystemMessageComponent(comp);
    }

    /**
     * #3: 向**全部在线玩家（含发送者本人）**广播一个已构造好的聊天组件 (0x77 system_chat)。
     *
     * <p>对应原版 {@code PlayerList#broadcastSystemMessage(component, false)} 的
     * {@code overlay=false} 语义 —— 成就达成公告所有人都能看到，包括达成者自己。
     */
    public static void broadcastSystemMessageComponent(org.cloudburstmc.nbt.NbtMap comp) {
        if (comp == null) return;
        for (NetworkHandler p : players.values()) {
            if (p.ctx == null) continue;
            p.sendPacket(p.ctx, 0x77, pb -> {
                pb.writeAnonymousNbt(comp);   // anonymousNbt（无类型字节/名前缀）
                pb.writeBoolean(false);        // overlay=false → 显示在聊天栏
            });
        }
    }

    // =========================================================================
    // TIME BROADCAST HELPER
    // =========================================================================

    public static void broadcastTime() {
        for (NetworkHandler p : players.values()) {
            if (p.ctx == null) continue;
            p.sendPacket(p.ctx, 0x6F, pb -> {
                pb.writeLong(Main.worldAge);
                pb.writeLong(Main.dayTime);
                pb.writeBoolean(true);
            });
        }
    }

    // =========================================================================
    // ANIMATION & METADATA BROADCAST
    // =========================================================================

    private void broadcastAnimation(int entityId, int animationId) {
        for (NetworkHandler other : players.values()) {
            if (other == this || other.ctx == null) continue;
            other.sendPacket(other.ctx, 0x02, pb -> {
                pb.writeVarInt(entityId);
                pb.writeByte(animationId);
            });
        }
    }

    /**
     * Update the local sneak state and broadcast entity metadata to others.
     *
     * Two metadata entries are sent:
     *   Index 0 (Entity Flags, type=byte): bit 0x02 = sneaking
     *   Index 6 (Pose, type=VarInt): 0=STANDING, 5=CROUCHING
     *
     * Set Entity Data clientbound ID: 0x61 (0x62=attach_entity/set_entity_link, 曾误用导致断线)。
     * Pose type VarInt ID: 20 (1.21.11 序列化器注册序: BYTE=0..BOOLEAN=8..POSE=20, 服务端 jar 反汇编确认)。
     */
    private void setSneaking(boolean sneak) {
        var sneakEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerToggleSneakEvent(this, sneak));
        if (sneakEvt.isCancelled()) return;
        this.isSneaking = sneak;
        for (NetworkHandler other : players.values()) {
            if (other == this || other.ctx == null) continue;
            other.sendPacket(other.ctx, 0x61, pb -> writePlayerPoseAndSleepMeta(pb, this, false));
        }
    }

    private int elytraFlightTicks = 0;

    /** 玩家是否装备鞘翅（胸甲槽 inventoryIds[6] == elytra 注册 id）。 */
    private boolean hasElytraEquipped() {
        return data != null && data.inventoryIds[6] == BlockManager.getItemIdByName("elytra");
    }

    /** 鞘翅是否还有可用耐久（原版最大耐久 432，剩余<=1 时不可再滑翔）。 */
    private boolean hasUsableElytraDurability() {
        return data != null && data.inventoryDamage[6] < 431;
    }

    /** 鞘翅每秒消耗 1 点耐久（受耐久附魔影响）；损坏到剩 1 点时自动停飞。 */
    private void damageElytraOne() {
        if (data == null || !hasElytraEquipped()) return;
        int unb = data.getSlotEnchant(6, BlockManager.getEnchantId("unbreaking"));
        if (unb > 0 && java.util.concurrent.ThreadLocalRandom.current().nextInt(unb + 1) != 0) return;
        if (data.inventoryDamage[6] < 431) {
            data.inventoryDamage[6] = Math.min(431, data.inventoryDamage[6] + 1);
            sendSlotUpdate(0, 6);
        }
        if (!hasUsableElytraDurability()) stopElytra();
    }

    /** 停止鞘翅滑翔并广播元数据（含本人，驱动客户端退出滑翔姿态）。 */
    private void stopElytra() {
        if (!fallFlying) return;
        fallFlying = false;
        elytraFlightTicks = 0;
        broadcastElytra(true);
    }

    /** 发射烟花火箭（attachedToPlayer=true 时绑定滑翔玩家以提供推进，否则从地面竖直发射）。 */
    private void launchFireworkRocket(boolean attachedToPlayer, double fx, double fy, double fz) {
        double vx = 0.0, vy = 0.05, vz = 0.0;
        if (!attachedToPlayer) {
            var rng = java.util.concurrent.ThreadLocalRandom.current();
            vx = rng.nextGaussian() * 0.002297;
            vz = rng.nextGaussian() * 0.002297;
        }
        var fw = new com.CharunCore.server.world.entity.FireworkRocketEntity(
                com.CharunCore.server.world.entity.EntityManager.allocateId(),
                this, fx, fy, fz, vx, vy, vz,
                attachedToPlayer ? this : null, 1, false);
        com.CharunCore.server.world.entity.EntityManager.addEntity(fw);
        broadcastSoundAt(this.currentDim, fx, fy, fz,
                "minecraft:entity.firework_rocket.launch", 3.0f, 1.0f);
    }

    /** 消耗指定槽位 1 个物品并同步到客户端（通用消费辅助）。 */
    private void consumeOneInSlot(int slot) {
        if (data == null || slot < 0 || slot >= data.inventoryCounts.length) return;
        data.inventoryCounts[slot]--;
        if (data.inventoryCounts[slot] <= 0) {
            data.inventoryIds[slot] = 0;
            data.inventoryCounts[slot] = 0;
            data.inventoryEnchants[slot] = new java.util.HashMap<>();
            data.inventoryPotion[slot] = null;
            data.inventoryCustomName[slot] = null;
            data.inventoryDamage[slot] = 0;
        }
        sendSlotUpdate(0, slot);
    }

    /** 广播鞘翅/潜行实体元数据（index 0 flags + index 6 pose）给其他玩家。 */
    private void broadcastElytra() {
        broadcastElytra(false);
    }

    /**
     * @param includeSelf 是否也发给本人。
     *   ★★ 睡觉必须为 true —— 客户端的"躺下"完全由**自己收到的 pose=SLEEPING** 驱动
     *   （LocalPlayer 检测 isSleeping → 摄像机切到床、黑屏渐入）。旧实现一律跳过本人，
     *   于是实机表现是"点一下床，画面毫无变化，然后天就亮了"。
     */
    private void broadcastElytra(boolean includeSelf) {
        broadcastElytra(includeSelf, false);
    }

    private void broadcastElytra(boolean includeSelf, boolean includeSleepPos) {
        int pose = currentPose();
        int sent = 0;
        for (NetworkHandler other : players.values()) {
            if (other == this && !includeSelf) continue;
            if (other.ctx == null) continue;
            sent++;
            other.sendPacket(other.ctx, 0x61, pb -> writePlayerPoseAndSleepMeta(pb, this, includeSleepPos));
        }
        if (includeSelf && includeSleepPos) {
            System.out.println("[睡觉] pose=" + pose + " 已发 " + sent + " 人（含本人）");
        }
    }

    /**
     * 写入玩家姿态/睡觉元数据（0x61 载荷体）：
     * index 0 (BYTE flags), index 6 (POSE=20), 可选 index 14 (SLEEPING_POS_ID, OPTIONAL_BLOCK_POS=11), 0xFF。
     * 注意：客户端 {@code SynchedEntityData.assignValues} 会对包里**每一项**无条件触发
     * {@code LivingEntity.onSyncedDataUpdated(SLEEPING_POS_ID) → setPosToBed()}（把 Y 抬到 bedY+0.6875），
     * 而床碰撞顶面为 bedY+0.5625；若睡眠期间周期重发 index 14，玩家就会周期性上下抽动。
     * 因此 index 14 只在入睡/起床状态切换以及新玩家视野生成时发送。
     */
    private static void writePlayerPoseAndSleepMeta(PacketBuffer pb, NetworkHandler target, boolean includeSleepPos) {
        final byte flags = (byte) ((target.isSneaking ? 0x02 : 0)
                | (target.fireTicks > 0 ? 0x01 : 0)
                | (target.fallFlying ? 0x80 : 0));
        pb.writeVarInt(target.eid);
        pb.writeByte(0);      // metadata index 0
        pb.writeVarInt(0);    // type = BYTE
        pb.writeByte(flags);
        pb.writeByte(6);      // metadata index 6 (DATA_POSE)
        pb.writeVarInt(20);   // type = POSE (20)
        pb.writeVarInt(target.currentPose());
        if (includeSleepPos && !LEGACY_SLEEP_POS) {
            pb.writeByte(14);   // metadata index 14 (LivingEntity.SLEEPING_POS_ID)
            pb.writeVarInt(11); // type = OPTIONAL_BLOCK_POS (11)
            int[] sp = target.sleeping ? target.sleepingPos : null;
            if (sp != null) {
                pb.writeBoolean(true);
                pb.writePosition(sp[0], sp[1], sp[2]);
            } else {
                pb.writeBoolean(false);
            }
        }
        pb.writeByte(0xFF);   // end of metadata
    }

    /** 当前 pose：2=SLEEPING、1=FALL_FLYING、5=CROUCHING、0=STANDING（原版 Pose 枚举序）。 */
    private int currentPose() {
        if (sleeping) return 2;
        if (fallFlying) return 1;
        return isSneaking ? 5 : 0;
    }

    /** 广播入睡/起床姿态与床头坐标（睡觉必须含本人与 index 14）。 */
    private void broadcastPose() {
        broadcastElytra(true, true);
    }

    // =========================================================================
    // MOVEMENT BROADCAST
    // =========================================================================

    private void handleMove() {
        if (Math.abs(x - lastX) > 1e-9 || Math.abs(y - lastY) > 1e-9 || Math.abs(z - lastZ) > 1e-9) {
            var moveEvent = EVENTS.fire(new PlayerMoveEvent(
                    this, lastX, lastY, lastZ, x, y, z));
            if (moveEvent.isCancelled()) {
                x = lastX; y = lastY; z = lastZ;
                int tpId = ++this.teleportIdCounter;
                markTeleportPending(lastX, lastY, lastZ);
                sendPlayerPositionPacket(ctx, tpId, lastX, lastY, lastZ);
                return;
            }
            if (moveEvent.getToX() != x || moveEvent.getToY() != y || moveEvent.getToZ() != z) {
                x = moveEvent.getToX(); y = moveEvent.getToY(); z = moveEvent.getToZ();
            }
        }
        updateViewCentre();
        broadcastMove();
    }

    /**
     * 视距区块加载 —— 对齐原版 {@code ServerChunkCache.move(player)}（每 tick 由玩家 tick 驱动）。
     *
     * <p><b>#27 根因</b>：此前这段逻辑只写在 {@link #handleMove()} 里，而 {@code handleMove}
     * 仅在客户端发来**位置发生变化**的 {@code 0x1D/0x1E} 包时才被调用。客户端在持续移动中
     * 常只发 {@code 0x1F}（纯旋转）＋ {@code 0x20}（着地状态），或位置增量小于包节流阈值，
     * 于是"移动时永不重算区块中心" —— 只有服务端主动改坐标（tp / 维度切换 / 重生）才会走
     * {@code handleMove()}，表现即报告里的"只有 tp 才能动态加载区块"。
     *
     * <p>修复：把区块中心重算抽成本方法，由 {@link #tickSurvival()} **每 tick** 调用，
     * 与原版一致地与"是否收到移动包"解耦。内部自带 {@code lastChunkX/Z} 变化判定，
     * 未跨区块时是纯字段比较，无任何额外开销。
     */
    private void updateViewCentre() {
        if (ctx == null || !ctx.channel().isActive()) return;
        int curX = ((int) Math.floor(x)) >> 4, curZ = ((int) Math.floor(z)) >> 4;
        if (curX == lastChunkX && curZ == lastChunkZ) return;
        // update_view_position: 通知客户端新的区块中心(移动时必须保留)
        sendPacket(ctx, 0x5C, pb -> { pb.writeVarInt(curX); pb.writeVarInt(curZ); });
        // Bug44: 区块发送改为每 tick 预算泵送(见 tickSurvival 的 pumpChunkSends),
        // 曾一次性把视距内全部区块丢进 IO 线程 -> 每包同步 zlib 压缩 + 完整光照 BFS
        // 造成进服/跨区块后客户端帧率 40-200 剧烈波动。
        int radius = effectiveViewDistance();
        java.util.List<long[]> chunkOrder = new java.util.ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int nx = curX + dx, nz = curZ + dz;
                long key = ((long) nx << 32) | (nz & 0xFFFFFFFFL);
                if (!loadedChunks.contains(key) && !queuedChunkKeys.contains(key) && !inFlightChunkKeys.contains(key)) {
                    chunkOrder.add(new long[]{dx * dx + dz * dz, key, nx, nz});
                }
            }
        }
        chunkOrder.sort((a, b) -> Long.compare(a[0], b[0]));
        for (long[] entry : chunkOrder) {
            queuedChunkKeys.add(entry[1]);
            pendingChunkSends.add(new long[]{entry[1], entry[2], entry[3]});
        }
        // 注意: 移动时不再发送 chunk_batch_start/finished(0x0C/0x0B),
        // 否则客户端会反复进入"加载地形中"界面而无法退出(该配对仅用于登录/重生初始加载)
        loadedChunks.removeIf(key -> {
            int cx = (int)(key >> 32), cz = (int)(long)(key & 0xFFFFFFFFL);
            if (Math.abs(cx - curX) > effectiveViewDistance() + 2 || Math.abs(cz - curZ) > effectiveViewDistance() + 2) {
                if (LEGACY_UNLOAD_CHUNK_ORDER) {
                    sendPacket(ctx, 0x25, pb -> { pb.writeInt(cx); pb.writeInt(cz); });
                } else {
                    // 原版 ClientboundForgetLevelChunkPacket(ael) 调 FriendlyByteBuf.writeChunkPos(ChunkPos):
                    // ChunkPos.toLong() = ((long)cx & 0xFFFFFFFFL) | (((long)cz & 0xFFFFFFFFL) << 32)，大端序先 cz 后 cx
                    long chunkPosLong = ((long) cx & 0xFFFFFFFFL) | (((long) cz & 0xFFFFFFFFL) << 32);
                    sendPacket(ctx, 0x25, pb -> pb.writeLong(chunkPosLong));
                }
                return true;
            }
            return false;
        });
        lastChunkX = curX; lastChunkZ = curZ;
    }

    /** Bug44: 每 tick 最多提交/下发区块配额，IO 完成后先入 readyChunkSends，再由 event loop 成批写出并 flush。 */
    private static final int CHUNK_SEND_BUDGET = 6;
    private static final int MAX_IN_FLIGHT_CHUNKS = 16;

    private void pumpChunkSends() {
        if (ctx == null || !ctx.channel().isActive()) return;
        if (LEGACY_CHUNK_PUMP) {
            pumpChunkSendsLegacy();
            return;
        }
        final DimensionType pumpDim = this.currentDim;
        final int maxDist = effectiveViewDistance() + 2;
        final int curCenterX = lastChunkX;
        final int curCenterZ = lastChunkZ;

        // 1. 先取出 IO 已生成就绪的区块，在 event loop 上打包成一组 0x0C + N×0x2C + 0x0B(N) + flush() 发出
        java.util.List<Object[]> toSend = null;
        Object[] readyEntry;
        while ((toSend == null || toSend.size() < 16) && (readyEntry = readyChunkSends.poll()) != null) {
            long key = (Long) readyEntry[0];
            Chunk chunk = (Chunk) readyEntry[1];
            DimensionType entryDim = (DimensionType) readyEntry[2];
            if (entryDim != pumpDim || loadedChunks.contains(key)) continue;
            if (curCenterX != Integer.MAX_VALUE) {
                int nx = chunk.getX(), nz = chunk.getZ();
                if (Math.abs(nx - curCenterX) > maxDist || Math.abs(nz - curCenterZ) > maxDist) continue;
            }
            if (toSend == null) toSend = new java.util.ArrayList<>(16);
            toSend.add(new Object[]{key, chunk});
        }
        if (toSend != null && !toSend.isEmpty()) {
            final java.util.List<Object[]> finalSend = toSend;
            ctx.executor().execute(() -> {
                if (!ctx.channel().isActive() || this.currentDim != pumpDim) return;
                java.util.List<Object[]> actual = new java.util.ArrayList<>(finalSend.size());
                for (Object[] o : finalSend) {
                    long k = (Long) o[0];
                    if (loadedChunks.add(k)) actual.add(o);
                }
                if (actual.isEmpty()) return;
                sendPacket(ctx, 0x0C, pb -> {});
                for (Object[] o : actual) {
                    final Chunk c = (Chunk) o[1];
                    sendPacket(ctx, 0x2C, pb -> ChunkEncoder.writeChunkPacket(pb, c));
                }
                final int n = actual.size();
                sendPacket(ctx, 0x0B, pb -> pb.writeVarInt(n));
                ctx.flush();
            });
        }

        // 2. 再按在途限流从 pendingChunkSends 提交新的 IO 任务，避免重复提交和积压雪崩
        if (pendingChunkSends.isEmpty()) return;
        int backlog = WorldManager.ioBacklog();
        int maxInFlight = backlog > 64 ? 4 : (backlog > 32 ? 8 : MAX_IN_FLIGHT_CHUNKS);
        long[] entry;
        while (inFlightChunkKeys.size() < maxInFlight && (entry = pendingChunkSends.poll()) != null) {
            final long key = entry[0];
            final int nx = (int) entry[1], nz = (int) entry[2];
            queuedChunkKeys.remove(key);
            if (loadedChunks.contains(key)) continue;
            if (curCenterX != Integer.MAX_VALUE
                    && (Math.abs(nx - curCenterX) > maxDist || Math.abs(nz - curCenterZ) > maxDist)) {
                continue;
            }
            if (!inFlightChunkKeys.add(key)) continue;
            final long[] entryCopy = entry;
            WorldManager.getIoExecutor().execute(() -> {
                try {
                    Chunk c = WorldManager.getChunk(pumpDim, nx, nz);
                    if (c != null) {
                        FluidEngine.scheduleChunkFluids(pumpDim, c);
                        readyChunkSends.add(new Object[]{key, c, pumpDim});
                    } else if (!loadedChunks.contains(key) && this.currentDim == pumpDim) {
                        if (queuedChunkKeys.add(key)) pendingChunkSends.add(entryCopy);
                    }
                } catch (Exception e) {
                    System.err.println("[区块] 生成异常 (" + nx + "," + nz + "): " + e.getMessage());
                } finally {
                    inFlightChunkKeys.remove(key);
                }
            });
        }
    }

    private void pumpChunkSendsLegacy() {
        if (pendingChunkSends.isEmpty() || ctx == null || !ctx.channel().isActive()) return;
        int backlog = WorldManager.ioBacklog();
        int budget = backlog > 96 ? 1 : (backlog > 48 ? 3 : 12);
        long[] entry;
        java.util.List<Object[]> batch = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        java.util.List<long[]> submitted = new java.util.ArrayList<>();
        while (budget-- > 0 && (entry = pendingChunkSends.poll()) != null) {
            final long key = entry[0];
            final int nx = (int) entry[1], nz = (int) entry[2];
            queuedChunkKeys.remove(key);
            if (loadedChunks.contains(key)) continue;
            if (lastChunkX != Integer.MAX_VALUE
                    && (Math.abs(nx - lastChunkX) > effectiveViewDistance() + 2 || Math.abs(nz - lastChunkZ) > effectiveViewDistance() + 2)) {
                continue;
            }
            submitted.add(entry);
            final DimensionType dim = this.currentDim;
            WorldManager.getIoExecutor().execute(() -> {
                try {
                    Chunk c = WorldManager.getChunk(dim, nx, nz);
                    if (c == null) return;
                    FluidEngine.scheduleChunkFluids(dim, c);
                    batch.add(new Object[]{key, c});
                } catch (Exception e) {
                    System.err.println("[区块] 生成异常 (" + nx + "," + nz + "): " + e.getMessage());
                }
            });
        }
        if (submitted.isEmpty()) return;
        final DimensionType pumpDim = this.currentDim;
        ctx.executor().execute(() -> {
            if (!ctx.channel().isActive() || this.currentDim != pumpDim) return;
            java.util.List<Object[]> ready;
            synchronized (batch) { ready = new java.util.ArrayList<>(batch); }
            java.util.Set<Long> done = new java.util.HashSet<>();
            for (Object[] o : ready) done.add((Long) o[0]);
            for (long[] e : submitted) {
                if (!done.contains(e[0]) && !loadedChunks.contains(e[0])) {
                    pendingChunkSends.add(e);
                }
            }
            if (ready.isEmpty()) return;
            sendPacket(ctx, 0x0C, pb -> {});
            for (Object[] o : ready) {
                final Chunk c = (Chunk) o[1];
                sendPacket(ctx, 0x2C, pb -> ChunkEncoder.writeChunkPacket(pb, c));
            }
            final int n = ready.size();
            sendPacket(ctx, 0x0B, pb -> pb.writeVarInt(n));
            for (Object[] o : ready) loadedChunks.add((Long) o[0]);
        });
    }

    /**
     * 视距内**全部**区块偏移（dx,dz ∈ [-radius, radius]，不含中心），按距离升序。
     *
     * <p>★ 抽成静态方法是为了可测：这里曾经写成
     * {@code int dx = (d <= radius) ? -d : d - radius - 1;}，
     * 既重复了 dx=0、又漏掉 dx=+radius 整列 → 实机"某个方向整条视距透明"。
     * 用例 `chunksend` 直接断言"数量 =(2r+1)²-1 且四至都在"。
     */
    public static java.util.List<int[]> viewOffsets(int radius) {
        java.util.List<int[]> out = new java.util.ArrayList<>((2 * radius + 1) * (2 * radius + 1));
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx == 0 && dz == 0) continue;      // 中心块单独同步发送
                out.add(new int[]{dx, dz});
            }
        }
        out.sort((a, b) -> Integer.compare(a[0] * a[0] + a[1] * a[1],
                                          b[0] * b[0] + b[1] * b[1]));
        return out;
    }

    /** 维度切换/重生/登录时清空区块发送队列并复位扫描中心,
     *  防止旧维度的排队条目被当作新维度的坐标生成(浪费)或被距离检查误杀(缺区块)。 */
    private void resetChunkSendQueue() {
        pendingChunkSends.clear();
        queuedChunkKeys.clear();
        inFlightChunkKeys.clear();
        readyChunkSends.clear();
        lastChunkX = Integer.MAX_VALUE;
        lastChunkZ = Integer.MAX_VALUE;
    }

    /** Broadcast position + head rotation to all other online players. */
    private void broadcastMove() {
        // 旁观者不向其他玩家广播移动(隐形, P2-6)
        if (this.gameMode == 3) return;
        for (NetworkHandler h : players.values()) {
            if (h == this || h.ctx == null) continue;

            // Entity Position Sync (0x23): absolute position + look angles (f32)
            h.sendPacket(h.ctx, 0x23, pb -> {
                pb.writeVarInt(this.eid);
                pb.writeDouble(this.x); pb.writeDouble(this.y); pb.writeDouble(this.z);
                pb.writeDouble(0.0); pb.writeDouble(0.0); pb.writeDouble(0.0); // velocity
                pb.writeFloat(this.yaw); pb.writeFloat(this.pitch);
                pb.writeBoolean(true);
            });

            // Set Head Rotation (0x51): head yaw as Angle (u8), must be sent
            // separately — entity_position_sync alone does not update body direction.
            h.sendPacket(h.ctx, 0x51, pb -> {
                pb.writeVarInt(this.eid);
                pb.writeAngle(this.yaw);
            });
        }
    }

    // =========================================================================
    // SPECTATOR 可见性同步 (P2-6)
    // =========================================================================
    /** 模式切换后同步自身对其他玩家的可见性: 进入旁观→销毁实体(隐形); 离开旁观→重新生成。 */
    private void syncEntityVisibilityToOthers(int oldMode) {
        boolean wasSpectator = oldMode == 3;
        boolean isSpectator = this.gameMode == 3;
        if (wasSpectator == isSpectator) return; // 可见性未变, 无需处理
        for (NetworkHandler h : players.values()) {
            if (h == this || h.ctx == null) continue;
            if (isSpectator) {
                h.sendPacket(h.ctx, 0x4B, pb -> { pb.writeVarInt(1); pb.writeVarInt(this.eid); }); // entity_destroy
            } else {
                h.spawnPlayerInstance(this);
            }
        }
    }

    // =========================================================================
    // BLOCK CHANGE & PARTICLES
    // =========================================================================

    public static void broadcastBlockChange(int x, int y, int z, int blockStateId) {
        broadcastBlockChange(DimensionType.OVERWORLD, x, y, z, blockStateId);
    }

    /** 维度感知广播：只发给位于同一维度的玩家（防下界/末地变化错发主世界）。
     *  Bug48: 单块更新统一经玩家 event loop 队列发送, 与 0x2C 区块包严格保序 ——
     *  曾 0x08 从 tick 线程直写、0x2C 从 IO 线程入队, 乱序时新区块包覆盖客户端已收到的
     *  方块改动, 表现为大量透明/缺方块区块。 */
    public static void broadcastBlockChange(DimensionType dim, int x, int y, int z, int blockStateId) {
        int chunkX = x >> 4, chunkZ = z >> 4;
        long chunkKey = ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
        for (NetworkHandler player : players.values()) {
            if (player.ctx == null || !player.ctx.channel().isActive()) continue;
            if (player.currentDim != dim) continue;
            if (player.loadedChunks.contains(chunkKey)) {
                player.ctx.executor().execute(() -> {
                    if (player.ctx.channel().isActive()) {
                        player.sendPacket(player.ctx, 0x08, pb -> {
                            pb.writePosition(x, y, z);
                            pb.writeVarInt(blockStateId);
                        });
                    }
                });
            }
        }
    }

    /** 光照更新广播 (0x2F ClientboundLightUpdatePacket): 发给已加载该区块的同维度玩家(经 event loop 保序)。 */
    public static void broadcastLightUpdate(Chunk chunk) {
        DimensionType dim = chunk.dim;
        long chunkKey = ((long) chunk.getX() << 32) | (chunk.getZ() & 0xFFFFFFFFL);
        for (NetworkHandler player : players.values()) {
            if (player.ctx == null || !player.ctx.channel().isActive()) continue;
            if (player.currentDim != dim) continue;
            if (player.loadedChunks.contains(chunkKey)) {
                player.ctx.executor().execute(() -> {
                    if (player.ctx.channel().isActive()) {
                        player.sendPacket(player.ctx, 0x2F, pb -> ChunkEncoder.writeLightUpdate(pb, chunk));
                    }
                });
            }
        }
    }

    /** 广播 block_action(0x07): pos + byte action + byte param + blockType。用于活塞/箱子/音符盒动画。 */
    public static void broadcastBlockEvent(DimensionType dim, int x, int y, int z, byte action, byte param) {
        int blockId = BlockStateHelper.getBlockNumericId(WorldManager.getBlockState(dim, x, y, z));
        for (NetworkHandler player : players.values()) {
            if (player.ctx == null || !player.ctx.channel().isActive()) continue;
            if (player.currentDim != dim) continue;
            int dx = (int) player.x - x, dz = (int) player.z - z;
            if (dx * dx + dz * dz > 16384) continue;
            player.sendPacket(player.ctx, 0x07, pb -> {
                pb.writePosition(x, y, z);
                pb.writeByte(action);
                pb.writeByte(param);
                pb.writeVarInt(blockId);
            });
        }
    }

    /** 维度感知广播音效(0x19 level_sound_event): 发给同维度 128 格内玩家。 */
    public static void broadcastSoundAt(DimensionType dim, double x, double y, double z,
                                        String soundName, float volume, float pitch) {
        for (NetworkHandler player : players.values()) {
            if (player.ctx == null || !player.ctx.channel().isActive()) continue;
            if (player.currentDim != dim) continue;
            int dx = (int) (player.x - x), dz = (int) (player.z - z);
            if (dx * dx + dz * dz > 16384) continue;
            player.sendSoundAt(soundName, x, y, z, volume, pitch);
        }
    }

    /** Bug18: 拾取动画包 collect(0x7A, 1.21.2+ 线序: collectedId + collectorId + count)。
     *  掉落物被拾取时物品飞向玩家的客户端动画 —— 此前缺失, 拾取只有音效没有动画。 */
    public static void broadcastCollect(DimensionType dim, int collectedEid, int collectorEid, int count) {
        for (NetworkHandler player : players.values()) {
            if (player.ctx == null || !player.ctx.channel().isActive()) continue;
            if (player.currentDim != dim) continue;
            player.sendPacket(player.ctx, 0x7A, pb -> {
                pb.writeVarInt(collectedEid);
                pb.writeVarInt(collectorEid);
                pb.writeVarInt(Math.max(1, count));
            });
        }
    }

    /** 维度感知停止声音 (0x75 stop_sound): 发给同维度 128 格内玩家 (Bug22 唱片机停播)。 */
    public static void broadcastStopSound(DimensionType dim, double x, double y, double z,
                                          String soundName) {
        for (NetworkHandler player : players.values()) {
            if (player.ctx == null || !player.ctx.channel().isActive()) continue;
            if (player.currentDim != dim) continue;
            int dx = (int) (player.x - x), dz = (int) (player.z - z);
            if (dx * dx + dz * dz > 16384) continue;
            player.sendStopSound(soundName);
        }
    }

    /** 插件命令注册/注销后, 向指定玩家重发 Brigadier 命令树以刷新补全。 */
    public static void refreshCommandsFor(NetworkHandler p) {
        if (p != null && p.ctx != null && p.ctx.channel().isActive()) {
            try {
                p.sendCommandsPacket(p.ctx);
            } catch (Exception e) {
                System.err.println("[插件] 重发命令树失败: " + e.getMessage());
            }
        }
    }

    /** 插件命令注册/注销后, 向所有在线玩家重发 Brigadier 命令树以刷新补全。 */
    public static void refreshCommandsForAll() {
        for (NetworkHandler p : players.values()) {
            refreshCommandsFor(p);
        }
    }

    /**
     * Broadcast block-break particle effects to other players.
     *
     * NOTE: In Protocol 774 (1.21.11), 0x26 is "game_state_change" (u8 reason + f32 value).
     * The old "world_event" packet (used for particles in older protocols) no longer exists
     * at this ID. A correct replacement needs to be identified (e.g., packet_particles or
     * packet_level_event if available). Until then, this method is a no-op to avoid
     * disconnecting clients with malformed packets.
     *
     * TODO: Re-implement using the correct 1.21.11 particle packet once identified.
     */
    public static void broadcastBlockBreakParticles(DimensionType dim, int x, int y, int z, int blockStateId) {
        for (NetworkHandler player : players.values()) {
            if (player.ctx == null || !player.ctx.channel().isActive()) continue;
            if (player.currentDim != dim) continue; // Bug56: 跨维度粒子泄漏
            int dx = (int) player.x - x;
            int dz = (int) player.z - z;
            if (dx * dx + dz * dz > 16384) continue;
            player.sendPacket(player.ctx, 0x2d, pb -> {
                pb.writeInt(2001);
                pb.writePosition(x, y, z);
                pb.writeInt(blockStateId);
                pb.writeByte(0);
            });
        }
    }

    public static void broadcastBlockBreakProgress(DimensionType dim, int breakerId, int x, int y, int z, int stage) {
        for (NetworkHandler player : players.values()) {
            if (player.ctx == null || !player.ctx.channel().isActive()) continue;
            if (player.currentDim != dim) continue; // Bug56/59: 裂纹按维度过滤
            int dx = (int) player.x - x;
            int dz = (int) player.z - z;
            if (dx * dx + dz * dz > 16384) continue;
            player.sendPacket(player.ctx, 0x05, pb -> {
                pb.writeVarInt(breakerId);
                pb.writePosition(x, y, z);
                pb.writeByte((byte) stage);
            });
        }
    }

    /** Bug59: crack stages to other players only (own client renders locally), dimension-filtered. */
    private void broadcastBlockBreakProgressExceptSelf(int breakerId, int x, int y, int z, int stage) {
        for (NetworkHandler player : players.values()) {
            if (player == this || player.ctx == null || !player.ctx.channel().isActive()) continue;
            if (player.currentDim != this.currentDim) continue;
            int dx = (int) player.x - x;
            int dz = (int) player.z - z;
            if (dx * dx + dz * dz > 16384) continue;
            player.sendPacket(player.ctx, 0x05, pb -> {
                pb.writeVarInt(breakerId);
                pb.writePosition(x, y, z);
                pb.writeByte((byte) stage);
            });
        }
    }

    public static void broadcastRedstoneParticles(int x, int y, int z) {
        broadcastRedstoneParticles(DimensionType.OVERWORLD, x, y, z);
    }

    /** 维度感知广播：只发给位于同一维度的玩家 */
    public static void broadcastRedstoneParticles(DimensionType dim, int x, int y, int z) {
        for (NetworkHandler player : players.values()) {
            if (player.ctx == null || !player.ctx.channel().isActive()) continue;
            if (player.currentDim != dim) continue;
            int dx = (int) player.x - x;
            int dz = (int) player.z - z;
            if (dx * dx + dz * dz > 4096) continue;
            player.sendPacket(player.ctx, 0x2d, pb -> {
                pb.writeInt(2001);
                pb.writePosition(x, y, z);
                pb.writeInt(BlockStateHelper.getDefault("redstone_wire"));
                pb.writeByte(0);
            });
        }
    }
    // =========================================================================

    /**
     * Spawn Entity (0x01) for a player entity.
     *
     * FIX (from previous session): removed stray writeByte(0) before angles,
     * added missing velocity shorts (3×i16 = 0).
     */
    private void spawnPlayerInstance(NetworkHandler target) {
        // 旁观者对其他玩家不可见(P2-6)
        if (target.gameMode == 3) return;
        this.sendPacket(this.ctx, 0x01, pb -> {
            pb.writeVarInt(target.eid);
            pb.writeUUID(target.uuid);
            pb.writeVarInt(155);             // Entity type: player
            pb.writeDouble(target.x);
            pb.writeDouble(target.y);
            pb.writeDouble(target.z);
            pb.writeLpVec3(0.0, 0.0, 0.0);   // Velocity (LpVec3): zero -> single 0 byte
            pb.writeAngle(target.pitch);     // Pitch
            pb.writeAngle(target.yaw);       // Yaw (body)
            pb.writeAngle(target.yaw);       // Head Yaw
            pb.writeVarInt(0);               // Data
        });

        // Set Head Rotation immediately after spawn
        this.sendPacket(this.ctx, 0x51, pb -> {
            pb.writeVarInt(target.eid);
            pb.writeAngle(target.yaw);
        });

        // If the spawning player is already sneaking, on fire, flying, or sleeping, tell this client about it
        if (target.isSneaking || target.fireTicks > 0 || target.fallFlying || target.sleeping) {
            this.sendPacket(this.ctx, 0x61, pb -> writePlayerPoseAndSleepMeta(pb, target, target.sleeping));
        }

        sendEquipmentTo(this, target);
        sendEquipmentTo(target, this);
    }

    /** 广播自身装备给所有其他玩家 */
    private void broadcastEquipment() {
        for (NetworkHandler h : players.values()) {
            if (h == this || h.ctx == null) continue;
            sendEquipmentTo(h, this);
        }
    }

    /**
     * 向 receiver 发送 source 的装备信息。
     * Set Equipment 格式：每条目 = slotByte(含续bit) + Slot data
     *   slot 高位 1 = 还有后续条目；0 = 最后一条
     *   slot 编号：0=主手, 1=副手, 2=靴, 3=护腿, 4=胸甲, 5=头盔
     *
     * entity_equipment = 0x65 (曾误用 0x64=entity_velocity -> 客户端把装备数据当速度解析)
     */
    private static void sendEquipmentTo(NetworkHandler receiver, NetworkHandler source) {
        if (receiver.ctx == null || source.data == null) return;

        int mhSlot  = 36 + source.heldItemSlot;
        int[] eqIds = {
                source.data.inventoryIds[mhSlot], // 0 主手
                source.data.inventoryIds[45],     // 1 副手
                source.data.inventoryIds[8],      // 2 靴子  (inv slot 8)
                source.data.inventoryIds[7],      // 3 护腿  (inv slot 7)
                source.data.inventoryIds[6],      // 4 胸甲  (inv slot 6)
                source.data.inventoryIds[5],      // 5 头盔  (inv slot 5)
        };
        int[] eqCnt = {
                source.data.inventoryCounts[mhSlot],
                source.data.inventoryCounts[45],
                source.data.inventoryCounts[8],
                source.data.inventoryCounts[7],
                source.data.inventoryCounts[6],
                source.data.inventoryCounts[5],
        };

        // 至少主手要发（空也发，让别人看到拿东西）
        int[] eqSlots = {mhSlot, 45, 8, 7, 6, 5};
        receiver.sendPacket(receiver.ctx, 0x64, pb -> { // entity_equipment=0x64 (0x65=set_experience, 曾误用 0x65 -> 骷髅持弓/盔甲广播被当经验包解码, 报 "3 bytes extra" 断线)
            pb.writeVarInt(source.eid);
            for (int i = 0; i < 6; i++) {
                boolean last = (i == 5);
                pb.writeByte(last ? i : (i | 0x80)); // 高bit=1表示还有后续
                // Bug44: 装备按完整组件下发(纹饰/附魔在他人视角与自身身上可见)
                source.writeStackWithMeta(pb, eqIds[i], eqCnt[i], source.playerSlotMeta(eqSlots[i]));
            }
        });
    }

    // =========================================================================
    // COMMANDS PACKET (brigadier tree)
    // =========================================================================

    /**
     * Sends the clientbound Commands packet so the client shows tab-completion
     * for /time, /tp, /gamemode.
     *
     * Node layout (0-indexed):
     *  0  ROOT
     *  1  "time"        literal
     *  2  "tp"          literal
     *  3  "gamemode"    literal
     *  4  "set"         literal (child of time)
     *  5  "add"         literal (child of time)
     *  6  "query"       literal (child of time)
     *  7  "x"           argument float (child of tp)
     *  8  "survival"    literal, executable (child of gamemode)
     *  9  "creative"    literal, executable
     * 10  "adventure"   literal, executable
     * 11  "spectator"   literal, executable
     * 12  "time_value"  argument integer, executable (child of set/add)
     * 13  "daytime"     literal, executable (child of query)
     * 14  "gametime"    literal, executable
     * 15  "day"         literal, executable
     * 16  "y"           argument float (child of x)
     * 17  "z"           argument float, executable (child of y)
     *
     * Packet ID 0x11 — ❓verify via logs (it is sent during PLAY phase at login).
     *
     * Brigadier flag byte:
     *   bits 0-1: 00=root, 01=literal, 10=argument
     *   bit  2:   executable
     *   bit  3:   has redirect
     *   bit  4:   has suggestions type
     */
    /**
     * 构建命令树节点（原版 Brigadier 树的服务端等价物）。
     * ★ 抽成独立方法以便回归测试能拿到同一份节点表（见 TestCommandTree）。
     */
    void buildCommandNodes(java.util.List<Object[]> nodes,
                           java.util.List<Integer> rootChildren) {

        // ★【#15 修复】带参数的常用命令**不能**只发一个 literal 节点：
        //   客户端只会按命令树遍历 —— 命令节点没有子节点时，输入 "/give " 后客户端
        //   认为"这里没有参数"，**根本不会向服务端请求补全**（也画不出参数提示）。
        //   下列命令改由下方 addLiteralWithChildren 逐个补参数结构。
        for (String cmd : java.util.List.of(
            "heal", "feed", "seed", "home", "back", "list", "help", "top", "bottom",
            "suicide", "ping", "motd", "rules", "afk", "repair", "hat", "enderchest",
            "ec", "workbench", "craft", "invsee", "experience"
        )) {
            rootChildren.add(nodes.size() + 1);
            nodes.add(new Object[]{0x05, new int[]{}, cmd, -1, null});
        }

        // ── 带参数的命令（parserId 取原版 COMMAND_ARGUMENT_TYPE 注册序，已用 harness 核实：
        //    0=bool 1=float 2=double 3=integer 4=long 5=string 6=entity 7=game_profile
        //    8=block_pos 10=vec3 12=block_state 14=item_stack 15=item_predicate
        //    20=message 36=resource_location）──
        // 参数节点 flags: 0x02=argument、0x04=executable、0x10=带建议类型(ask_server)。
        // give 的语法是 `/give [目标] <物品> [数量]`（目标可省略）⇒ 树里必须**双分支**，
        // 否则客户端只认"目标必填"，输入 `/give stone` 时不给物品补全。
        {
            int giveIdx = nodes.size() + 1;
            rootChildren.add(giveIdx);
            nodes.add(new Object[]{(byte) 0x01, new int[]{}, "give", -1, null});
            int targetsIdx = nodes.size() + 1;
            nodes.add(new Object[]{(byte) 0x16, new int[]{}, "targets", 6, null});
            int itemAfterTarget = nodes.size() + 1;
            nodes.add(new Object[]{(byte) 0x16, new int[]{}, "item", 14, null});
            int countAfterTarget = nodes.size() + 1;
            nodes.add(new Object[]{(byte) 0x16, new int[]{}, "count", 3, null});
            int itemDirect = nodes.size() + 1;
            nodes.add(new Object[]{(byte) 0x16, new int[]{}, "item", 14, null});
            int countDirect = nodes.size() + 1;
            nodes.add(new Object[]{(byte) 0x16, new int[]{}, "count", 3, null});
            nodes.get(giveIdx - 1)[1] = new int[]{targetsIdx, itemDirect};
            nodes.get(targetsIdx - 1)[1] = new int[]{itemAfterTarget};
            nodes.get(itemAfterTarget - 1)[1] = new int[]{countAfterTarget};
            nodes.get(itemDirect - 1)[1] = new int[]{countDirect};
        }
        addArgCommand(nodes, rootChildren, "clear", new Object[][]{
            {"targets", 6, true, true}, {"item", 15, false, true}, {"maxCount", 3, false, true}});
        addArgCommand(nodes, rootChildren, "kill", new Object[][]{{"targets", 6, true, true}});
        addArgCommand(nodes, rootChildren, "summon", new Object[][]{
            {"entity", 6, true, true}, {"pos", 10, false, true}});
        addArgCommand(nodes, rootChildren, "xp", new Object[][]{
            {"amount", 3, true, true}, {"targets", 6, false, true}});
        addArgCommand(nodes, rootChildren, "enchant", new Object[][]{
            {"targets", 6, true, true}, {"enchantment", 36, true, true}, {"level", 3, false, true}});
        addArgCommand(nodes, rootChildren, "setblock", new Object[][]{
            {"pos", 8, true, true}, {"block", 12, true, true}});
        addArgCommand(nodes, rootChildren, "fill", new Object[][]{
            {"from", 8, true, true}, {"to", 8, true, true}, {"block", 12, true, true}});
        addArgCommand(nodes, rootChildren, "clone", new Object[][]{
            {"begin", 8, true, true}, {"end", 8, true, true}, {"destination", 8, true, true}});
        addArgCommand(nodes, rootChildren, "spawnpoint", new Object[][]{
            {"targets", 6, true, true}, {"pos", 8, false, true}});
        addArgCommand(nodes, rootChildren, "gamerule", new Object[][]{
            {"rule", 5, true, true}, {"value", 5, false, true}});
        addArgCommand(nodes, rootChildren, "kick", new Object[][]{
            {"targets", 7, true, true}, {"reason", 20, false, true}});
        addArgCommand(nodes, rootChildren, "op", new Object[][]{{"targets", 7, true, true}});
        addArgCommand(nodes, rootChildren, "deop", new Object[][]{{"targets", 7, true, true}});
        addArgCommand(nodes, rootChildren, "msg", new Object[][]{
            {"targets", 6, true, true}, {"message", 20, false, true}});
        addArgCommand(nodes, rootChildren, "tell", new Object[][]{
            {"targets", 6, true, true}, {"message", 20, false, true}});
        addArgCommand(nodes, rootChildren, "w", new Object[][]{
            {"targets", 6, true, true}, {"message", 20, false, true}});
        addArgCommand(nodes, rootChildren, "say", new Object[][]{{"message", 20, true, true}});
        addArgCommand(nodes, rootChildren, "me", new Object[][]{{"action", 20, true, true}});

        var selfSender = new com.CharunCore.server.plugin.api.Player(this);
        java.util.Set<String> emittedPluginCmds = new java.util.HashSet<>();
        for (var pCmd : Server.get().getPluginManager().getCommands().values()) {
            if (!pCmd.testPermissionSilent(selfSender)) continue;
            java.util.List<String> names = new java.util.ArrayList<>();
            names.add(pCmd.getName());
            for (String al : pCmd.getAliasList()) {
                if (al != null && !al.isBlank()) names.add(al.toLowerCase());
            }
            for (String lit : names) {
                if (!emittedPluginCmds.add(lit)) continue;
                addLiteralWithChildren(nodes, rootChildren, lit, true, childNodes -> {
                    int argsIdx = childNodes.size() + 1;
                    childNodes.add(new Object[]{(byte) 0x16, new int[]{}, "args", 20, null});
                    return new int[]{argsIdx};
                });
            }
        }

        addLiteralWithChildren(nodes, rootChildren, "tp", false, childNodes -> {
            int xNode = childNodes.size() + 1;
            childNodes.add(new Object[]{0x06, null, "x", 1, null});
            int yNode = childNodes.size() + 1;
            childNodes.add(new Object[]{0x06, new int[]{}, "y", 1, null});
            childNodes.get(xNode - 1)[1] = new int[]{yNode};
            int zNode = childNodes.size() + 1;
            childNodes.add(new Object[]{0x06, new int[]{}, "z", 1, null});
            childNodes.get(yNode - 1)[1] = new int[]{zNode};
            return new int[]{xNode};
        });

        addLiteralWithChildren(nodes, rootChildren, "gamemode", false, true, childNodes -> {
            int[] gm = new int[8];
            for (int i = 0; i < 8; i++) {
                gm[i] = childNodes.size() + 1;
                childNodes.add(new Object[]{0x05, new int[]{}, java.util.List.of("survival","creative","adventure","spectator","0","1","2","3").get(i), -1, null});
            }
            return gm;
        });
        addLiteralWithChildren(nodes, rootChildren, "gm", false, true, childNodes -> {
            int[] gm = new int[8];
            for (int i = 0; i < 8; i++) {
                gm[i] = childNodes.size() + 1;
                childNodes.add(new Object[]{0x05, new int[]{}, java.util.List.of("survival","creative","adventure","spectator","0","1","2","3").get(i), -1, null});
            }
            return gm;
        });

        addLiteralWithChildren(nodes, rootChildren, "time", false, childNodes -> {
            int setIdx = childNodes.size() + 1;
            childNodes.add(new Object[]{0x01, null, "set", -1, null});
            int[] setKids = addTimeSet(childNodes);
            childNodes.get(setIdx - 1)[1] = setKids;

            int addIdx = childNodes.size() + 1;
            childNodes.add(new Object[]{0x01, null, "add", -1, null});
            int addArg = childNodes.size() + 1;
            childNodes.add(new Object[]{0x06, new int[]{}, "value", 3, null});
            childNodes.get(addIdx - 1)[1] = new int[]{addArg};

            int queryIdx = childNodes.size() + 1;
            childNodes.add(new Object[]{0x01, null, "query", -1, null});
            int[] queryKids = addTimeQuery(childNodes);
            childNodes.get(queryIdx - 1)[1] = queryKids;

            return new int[]{setIdx, addIdx, queryIdx};
        });

        addLiteralWithChildren(nodes, rootChildren, "weather", false, childNodes -> {
            int[] kids = new int[3];
            for (int i = 0; i < 3; i++) kids[i] = childNodes.size() + 1 + i;
            for (String w : java.util.List.of("clear","rain","thunder")) {
                childNodes.add(new Object[]{0x05, new int[]{}, w, -1, null});
            }
            return kids;
        });

        addLiteralWithChildren(nodes, rootChildren, "difficulty", false, childNodes -> {
            int[] kids = new int[8];
            for (int i = 0; i < 8; i++) kids[i] = childNodes.size() + 1 + i;
            for (String d : java.util.List.of("peaceful","easy","normal","hard","0","1","2","3")) {
                childNodes.add(new Object[]{0x05, new int[]{}, d, -1, null});
            }
            return kids;
        });

        addLiteralWithChildren(nodes, rootChildren, "world", false, childNodes -> {
            int[] kids = new int[3];
            for (int i = 0; i < 3; i++) kids[i] = childNodes.size() + 1 + i;
            for (String w : java.util.List.of("overworld","nether","end")) {
                childNodes.add(new Object[]{0x05, new int[]{}, w, -1, null});
            }
            return kids;
        });

        addLiteralWithChildren(nodes, rootChildren, "fly", false, childNodes -> {
            int[] kids = new int[2];
            for (int i = 0; i < 2; i++) kids[i] = childNodes.size() + 1 + i;
            for (String f : java.util.List.of("on","off")) {
                childNodes.add(new Object[]{0x05, new int[]{}, f, -1, null});
            }
            return kids;
        });

        addLiteralWithChildren(nodes, rootChildren, "god", false, childNodes -> {
            int[] kids = new int[2];
            for (int i = 0; i < 2; i++) kids[i] = childNodes.size() + 1 + i;
            for (String g : java.util.List.of("on","off")) {
                childNodes.add(new Object[]{0x05, new int[]{}, g, -1, null});
            }
            return kids;
        });

        addLiteralWithChildren(nodes, rootChildren, "effect", false, childNodes -> {
            int[] kids = new int[2];
            for (int i = 0; i < 2; i++) kids[i] = childNodes.size() + 1 + i;
            for (String e : java.util.List.of("give","clear")) {
                childNodes.add(new Object[]{0x05, new int[]{}, e, -1, null});
            }
            return kids;
        });

        addLiteralWithChildren(nodes, rootChildren, "speed", false, childNodes -> {
            int argIdx = childNodes.size() + 1;
            childNodes.add(new Object[]{0x06, new int[]{}, "value", 3, null});
            return new int[]{argIdx};
        });

        addLiteralWithChildren(nodes, rootChildren, "locate", false, childNodes -> {
            int argIdx = childNodes.size() + 1;
            childNodes.add(new Object[]{0x06, new int[]{}, "structure", 5, null});
            return new int[]{argIdx};
        });

        // #33: /place structure|template <id> [pos]
        addLiteralWithChildren(nodes, rootChildren, "place", false, childNodes -> {
            childNodes.add(new Object[]{0x05, new int[]{}, "structure", -1, null});
            childNodes.add(new Object[]{0x05, new int[]{}, "template", -1, null});
            return new int[]{childNodes.size() - 1, childNodes.size()};
        });

        addNbtCommandsToTree(nodes, rootChildren);

    }

    private void sendCommandsPacket(ChannelHandlerContext ctx) {
        java.util.List<Object[]> nodes = new java.util.ArrayList<>();
        java.util.List<Integer> rootChildren = new java.util.ArrayList<>();
        buildCommandNodes(nodes, rootChildren);

        int totalNodes = 1 + nodes.size();

        // 原版语义: 发给每个玩家的命令树只含他有权执行的命令 —— 因此 OP 能补全全部原版命令,
        // 普通玩家补全到的是自己可用的那一套(而不是看到一堆点了就"权限不足"的命令)。
        java.util.List<Integer> visibleRoots = new java.util.ArrayList<>();
        int myLevel = opLevel();
        for (int idx : rootChildren) {
            Object[] n = nodes.get(idx - 1);
            String nm = (String) n[2];
            // gamemode/gm 始终保留: 客户端的 RESTRICTED_COMMAND 权限集由此类 restricted 节点派生,
            // 剔掉会让创造模式玩家的 F3+F4 切换器失效(之前专门修过)。服务端仍会二次判权限。
            if (nm.equals("gamemode") || nm.equals("gm")) { visibleRoots.add(idx); continue; }
            // 插件命令不在 Permissions 表内, 由 plugin.yml 自己判权限, 不能从树里剔除
            if (!com.CharunCore.server.command.Permissions.knows(nm)) { visibleRoots.add(idx); continue; }
            if (com.CharunCore.server.command.Permissions.requiredLevel(nm) > myLevel) continue;
            visibleRoots.add(idx);
        }


        sendPacket(ctx, 0x10, pb -> encodeCommandTree(pb, nodes, visibleRoots));
    }

    /**
     * 编码命令树（原版 {@code ClientboundCommandsPacket.write} / {@code adt.a(wx)}）。
     * ★ 抽成独立方法以便回归测试能直接对同一份编码字节做「按原版 readNode 解码」的往返校验。
     */
    static void encodeCommandTree(PacketBuffer pb, java.util.List<Object[]> nodes,
                                  java.util.List<Integer> visibleRoots) {
        pb.writeVarInt(1 + nodes.size());

        pb.writeByte(0x00);
        pb.writeVarInt(visibleRoots.size());
        for (int c : visibleRoots) pb.writeVarInt(c);

        for (Object[] node : nodes) {
            int flags = ((Number) node[0]).intValue();
            int[] children = (int[]) node[1];
            String name = (String) node[2];
            int parserId = ((Number) node[3]).intValue();
            pb.writeByte(flags);
            pb.writeVarInt(children.length);
            for (int c : children) pb.writeVarInt(c);
            pb.writeString(name);
            if ((flags & 0x03) == 0x02) {
                pb.writeVarInt(parserId);
                // ★★★【断线修复 · 2026-10-18】原版每个 argument 节点在 parserId 之后还要写
                //   **该 argumentType 自己的 properties**（`adt$a.a(wx)` → `ib.a(type, wx)`）。
                //   旧实现只写了 parserId：
                //   `/give` 的 `count` 是 `brigadier:integer`(3)，客户端会再读 **1 字节 flags**，
                //   于是把下一个字段吃掉 → 整棵树从该节点起**错位 1 字节**；
                //   最后读到 `minecraft:ask_server` 建议字符串时，长度前缀被读成 'm'(109) →
                //   客户端报 `Non [a-z0-9/._-] character in path of location:
                //   inecraft:ask_server…` 并断线（见 disconnect-2026-10-18_21.32.27-client.txt）。
                //   权威注册序用 `tmp-truth/run-harness.sh VanillaArgTypes` 实测导出。
                switch (parserId) {
                    // brigadier:float/double/integer/long —— 1 字节 flags（bit0=有 min，bit1=有 max）
                    case 1, 2, 3, 4 -> pb.writeByte(0);
                    // brigadier:string —— varint StringType（0=SINGLE_WORD）
                    case 5 -> pb.writeVarInt(0);
                    // minecraft:entity / score_holder —— 1 字节 flags（single / playersOnly）
                    case 6, 31 -> pb.writeByte(0);
                    // minecraft:time —— int minLevel
                    case 43 -> pb.writeInt(0);
                    // 其余（block_pos/vec3/block_state/item_stack/item_predicate/message/
                    //       resource_location/dimension…）无 properties，写 0 字节
                    default -> { }
                }
                // ★★★【#15 修复】原版 `ClientboundCommandsPacket.read`（`adt.a(wx, byte)`）
                //   **只在 flag & 0x10 时**才读 suggestionsType（`$$0.q()` = ResourceLocation），
                //   **没有 Optional 的 bool 前缀**：
                //     `amo $$7 = ($$1 & 0x10) != 0 ? $$0.q() : null;`
                //   旧实现无条件多写了一个 `writeByte(0x00)` ⇒ 客户端把该字节当成
                //   下一个节点的 flags，整棵树从第一个 argument 起**全部错位**
                //   ⇒ 表现正是 #15 的"有些指令根本没法用 / Tab 补全不工作"。
                if ((flags & 0x10) != 0) {
                    pb.writeString("minecraft:ask_server");
                }
            }
        }

        pb.writeVarInt(0);
    }

    /**
     * 追加一个"带参数链"的命令节点。
     *
     * @param args 每项 {@code {name, parserId, executable, suggest}}，按顺序串成一条链；
     *             {@code suggest=true} 时该 argument 带 {@code minecraft:ask_server}
     *             建议类型 —— 客户端据此在 Tab 时向服务端发 {@code command_suggestion}(0x0E)。
     */
    private void addArgCommand(java.util.List<Object[]> nodes,
                               java.util.List<Integer> rootChildren,
                               String name, Object[][] args) {
        int rootIdx = nodes.size() + 1;
        rootChildren.add(rootIdx);
        nodes.add(new Object[]{(byte) 0x01, new int[]{}, name, -1, null});

        int firstChild = -1;
        int prevIdx = -1;
        for (int i = 0; i < args.length; i++) {
            String argName = (String) args[i][0];
            int parserId = ((Number) args[i][1]).intValue();
            boolean executable = (Boolean) args[i][2];
            boolean suggest = (Boolean) args[i][3];
            int flags = 0x02 | (executable ? 0x04 : 0) | (suggest ? 0x10 : 0);
            int idx = nodes.size() + 1;
            nodes.add(new Object[]{(byte) flags, new int[]{}, argName, parserId, null});
            if (i == 0) firstChild = idx;
            else nodes.get(prevIdx - 1)[1] = new int[]{idx};
            prevIdx = idx;
        }
        if (firstChild > 0) nodes.get(rootIdx - 1)[1] = new int[]{firstChild};
    }

    @FunctionalInterface
    private interface ChildBuilder {
        int[] build(java.util.List<Object[]> childList);
    }

    private void addLiteralWithChildren(java.util.List<Object[]> nodes,
                                        java.util.List<Integer> rootChildren,
                                        String name, boolean executable,
                                        ChildBuilder builder) {
        addLiteralWithChildren(nodes, rootChildren, name, executable, false, builder);
    }

    private void addLiteralWithChildren(java.util.List<Object[]> nodes,
                                        java.util.List<Integer> rootChildren,
                                        String name, boolean executable, boolean restricted,
                                        ChildBuilder builder) {
        int parentIdx = nodes.size() + 1;
        rootChildren.add(parentIdx);
        // 命令节点 flags: 0x01=literal 0x02=argument 0x04=executable 0x20=restricted。
        // #1 修复: 客户端把带 0x20(FLAG_RESTRICTED) 的命令节点映射为"受限命令"权限
        // (client/commands/restricted), F3+F4 游戏模式切换器据此判定玩家是否有权限;
        // 曾无任何 restricted 节点 -> 客户端 PermissionSet 不含 RESTRICTED_COMMAND -> F3+F4 永远"无权限"。
        int flags = 0x01 | (executable ? 0x04 : 0) | (restricted ? 0x20 : 0);
        nodes.add(new Object[]{(byte) flags, new int[]{}, name, -1, null});

        int[] childIndices = builder.build(nodes);

        nodes.get(parentIdx - 1)[1] = childIndices;
    }

    /** 追加一串链式参数节点(最后一个 executable), 返回首节点索引(1 基, 与 ROOT=0 对应)。 */
    private static int addArgChain(java.util.List<Object[]> nodes, String[] argNames, int[] parserIds) {
        int first = nodes.size() + 1;
        int prev = -1;
        for (int i = 0; i < argNames.length; i++) {
            int idx = nodes.size() + 1;
            boolean last = i == argNames.length - 1;
            nodes.add(new Object[]{(byte) (last ? 0x06 : 0x02), new int[]{}, argNames[i], parserIds[i], null});
            if (prev > 0) nodes.get(prev - 1)[1] = new int[]{idx};
            prev = idx;
        }
        return first;
    }

    /** /data /tag /damage /random 的命令树节点(客户端据此做参数级 tab 补全)。 */
    private void addNbtCommandsToTree(java.util.List<Object[]> nodes, java.util.List<Integer> rootChildren) {
        addLiteralWithChildren(nodes, rootChildren, "data", false, childNodes -> {
            String[] actions = {"get", "merge", "remove", "modify"};
            int[] actionIdx = new int[actions.length];
            for (int i = 0; i < actions.length; i++) {
                actionIdx[i] = childNodes.size() + 1;
                childNodes.add(new Object[]{(byte) 0x01, new int[]{}, actions[i], -1, null});
                String[] kinds = {"block", "entity"};
                int[] kindIdx = new int[2];
                for (int j = 0; j < 2; j++) {
                    kindIdx[j] = childNodes.size() + 1;
                    childNodes.add(new Object[]{(byte) 0x01, new int[]{}, kinds[j], -1, null});
                    int first = j == 0
                        ? addArgChain(childNodes, new String[]{"x", "y", "z", "path"}, new int[]{1, 1, 1, 5})
                        : addArgChain(childNodes, new String[]{"target", "path"}, new int[]{5, 5});
                    childNodes.get(kindIdx[j] - 1)[1] = new int[]{first};
                }
                childNodes.get(actionIdx[i] - 1)[1] = kindIdx;
            }
            return actionIdx;
        });

        addLiteralWithChildren(nodes, rootChildren, "tag", false, childNodes -> {
            int targets = childNodes.size() + 1;
            childNodes.add(new Object[]{(byte) 0x02, new int[]{}, "targets", 5, null});
            int[] ops = new int[3];
            String[] opNames = {"add", "remove", "list"};
            for (int i = 0; i < 3; i++) {
                ops[i] = childNodes.size() + 1;
                childNodes.add(new Object[]{(byte) 0x01, new int[]{}, opNames[i], -1, null});
                if (i < 2) {
                    int nameArg = childNodes.size() + 1;
                    childNodes.add(new Object[]{(byte) 0x06, new int[]{}, "name", 5, null});
                    childNodes.get(ops[i] - 1)[1] = new int[]{nameArg};
                }
            }
            childNodes.get(targets - 1)[1] = ops;
            return new int[]{targets};
        });

        addLiteralWithChildren(nodes, rootChildren, "damage", false, childNodes -> {
            int first = addArgChain(childNodes, new String[]{"targets", "amount", "type"},
                new int[]{5, 2, 5});
            return new int[]{first};
        });

        addLiteralWithChildren(nodes, rootChildren, "random", false, childNodes -> {
            int[] kids = new int[2];
            for (int i = 0; i < 2; i++) {
                kids[i] = childNodes.size() + 1;
                childNodes.add(new Object[]{(byte) 0x01, new int[]{},
                    java.util.List.of("value", "roll").get(i), -1, null});
                int rangeArg = childNodes.size() + 1;
                childNodes.add(new Object[]{(byte) 0x06, new int[]{}, "range", 5, null});
                childNodes.get(kids[i] - 1)[1] = new int[]{rangeArg};
            }
            return kids;
        });

        addLiteralWithChildren(nodes, rootChildren, "whitelist", false, childNodes -> {
            String[] subs = {"add", "remove", "list", "on", "off", "reload"};
            int[] kids = new int[subs.length];
            for (int i = 0; i < subs.length; i++) {
                kids[i] = childNodes.size() + 1;
                boolean needsPlayer = subs[i].equals("add") || subs[i].equals("remove");
                childNodes.add(new Object[]{(byte) (needsPlayer ? 0x01 : 0x05), new int[]{},
                    subs[i], -1, null});
                if (needsPlayer) {
                    int pArg = childNodes.size() + 1;
                    childNodes.add(new Object[]{(byte) 0x06, new int[]{}, "player", 5, null});
                    childNodes.get(kids[i] - 1)[1] = new int[]{pArg};
                }
            }
            return kids;
        });

        addLiteralWithChildren(nodes, rootChildren, "defaultgamemode", false, childNodes -> {
            String[] modes = {"survival", "creative", "adventure", "spectator"};
            int[] kids = new int[modes.length];
            for (int i = 0; i < modes.length; i++) {
                kids[i] = childNodes.size() + 1;
                childNodes.add(new Object[]{(byte) 0x05, new int[]{}, modes[i], -1, null});
            }
            return kids;
        });

        addLiteralWithChildren(nodes, rootChildren, "setworldspawn", false, childNodes ->
            new int[]{addArgChain(childNodes, new String[]{"x", "y", "z"}, new int[]{1, 1, 1})});

        for (String s : java.util.List.of("save-all", "save-on", "save-off")) {
            rootChildren.add(nodes.size() + 1);
            nodes.add(new Object[]{(byte) 0x05, new int[]{}, s, -1, null});
        }

        for (String s : java.util.List.of("title", "playsound", "particle")) {
            rootChildren.add(nodes.size() + 1);
            int lit = nodes.size() + 1;
            nodes.add(new Object[]{(byte) 0x01, new int[]{}, s, -1, null});
            int first = s.equals("title")
                ? addArgChain(nodes, new String[]{"targets", "mode", "value"}, new int[]{5, 5, 5})
                : s.equals("playsound")
                    ? addArgChain(nodes, new String[]{"sound", "source", "targets"}, new int[]{5, 5, 5})
                    : addArgChain(nodes, new String[]{"name", "x", "y", "z"}, new int[]{5, 1, 1, 1});
            nodes.get(lit - 1)[1] = new int[]{first};
        }

        // /advancement grant|revoke <targets> <mode> [node] [node]
        addLiteralWithChildren(nodes, rootChildren, "advancement", false, childNodes -> {
            int[] actions = new int[2];
            for (int i = 0; i < 2; i++) {
                actions[i] = childNodes.size() + 1;
                childNodes.add(new Object[]{(byte) 0x01, new int[]{},
                    java.util.List.of("grant", "revoke").get(i), -1, null});
                int chain = addArgChain(childNodes,
                    new String[]{"targets", "mode", "node", "node2"}, new int[]{5, 5, 5, 5});
                childNodes.get(actions[i] - 1)[1] = new int[]{chain};
            }
            return actions;
        });

        for (String s : java.util.List.of("ban-ip", "pardon-ip")) {
            rootChildren.add(nodes.size() + 1);
            int lit = nodes.size() + 1;
            nodes.add(new Object[]{(byte) 0x01, new int[]{}, s, -1, null});
            int first = s.equals("ban-ip")
                ? addArgChain(nodes, new String[]{"target", "reason"}, new int[]{5, 5})
                : addArgChain(nodes, new String[]{"ip"}, new int[]{5});
            nodes.get(lit - 1)[1] = new int[]{first};
        }

        // /scoreboard objectives add <name> [criterion] [display] | setdisplay <slot> [objective] | list | remove <name>
        addLiteralWithChildren(nodes, rootChildren, "scoreboard", false, childNodes -> {
            int[] subs = new int[2];
            for (int i = 0; i < 2; i++) {
                subs[i] = childNodes.size() + 1;
                childNodes.add(new Object[]{(byte) 0x01, new int[]{},
                    java.util.List.of("objectives", "players").get(i), -1, null});
                int[] acts;
                String[] names = i == 0
                    ? new String[]{"add", "remove", "list", "setdisplay"}
                    : new String[]{"add", "set", "get", "reset", "list", "enable", "operation", "remove"};
                acts = new int[names.length];
                for (int j = 0; j < names.length; j++) {
                    acts[j] = childNodes.size() + 1;
                    childNodes.add(new Object[]{(byte) 0x01, new int[]{}, names[j], -1, null});
                    int chain = i == 0
                        ? addArgChain(childNodes, new String[]{"name", "criterion", "display"},
                            new int[]{5, 5, 5})
                        : addArgChain(childNodes, new String[]{"targets", "objective", "value"},
                            new int[]{5, 5, 3});
                    childNodes.get(acts[j] - 1)[1] = new int[]{chain};
                }
                childNodes.get(subs[i] - 1)[1] = acts;
            }
            return subs;
        });

        addLiteralWithChildren(nodes, rootChildren, "trigger", false, childNodes -> {
            int chain = addArgChain(childNodes, new String[]{"objective", "mode", "value"},
                new int[]{5, 5, 3});
            return new int[]{chain};
        });
    }

    private int[] addTimeSet(java.util.List<Object[]> nodes) {
        java.util.List<Integer> kids = new java.util.ArrayList<>();
        for (String v : java.util.List.of("day","night","noon","midnight","sunrise","sunset")) {
            kids.add(nodes.size() + 1);
            nodes.add(new Object[]{0x05, new int[]{}, v, -1, null});
        }
        int argIdx = nodes.size() + 1;
        kids.add(argIdx);
        nodes.add(new Object[]{0x06, new int[]{}, "value", 3, null});
        return kids.stream().mapToInt(Integer::intValue).toArray();
    }

    private int[] addTimeQuery(java.util.List<Object[]> nodes) {
        int[] kids = new int[3];
        for (int i = 0; i < 3; i++) kids[i] = nodes.size() + 1 + i;
        for (String q : java.util.List.of("daytime","gametime","day")) {
            nodes.add(new Object[]{0x05, new int[]{}, q, -1, null});
        }
        return kids;
    }

    // ── 辅助：面偏移 ──────────────────────────────────
    private int[] faceOffset(int[] pos, int face) {
        return switch (face) {
            case 0 -> new int[]{pos[0], pos[1]-1, pos[2]};
            case 1 -> new int[]{pos[0], pos[1]+1, pos[2]};
            case 2 -> new int[]{pos[0], pos[1], pos[2]-1};
            case 3 -> new int[]{pos[0], pos[1], pos[2]+1};
            case 4 -> new int[]{pos[0]-1, pos[1], pos[2]};
            case 5 -> new int[]{pos[0]+1, pos[1], pos[2]};
            default-> new int[]{pos[0], pos[1]+1, pos[2]};
        };
    }

    /**
     * #23 下界门点燃。
     *
     * <p>旧实现是"以火为中心向四周扫、要求门框**含四角**完整"的自制算法，与原版两处不符：
     * <ol>
     *   <li>原版 {@code PortalShape} <b>从不检查四个角</b>，缺角照样开门；
     *       旧算法把底行/顶行从 {@code minW-1} 扫到 {@code maxW+1}，把四角也纳入必检 → "四角不放就失效"；</li>
     *   <li>原版在 {@code BaseFireBlock#onPlace} 里<b>任何一次火方块被放下</b>都检查一次门框，
     *       而不是只在"右键点到的方块是黑曜石"时才检查。</li>
     * </ol>
     * 现在委托给原版语义的 {@link com.CharunCore.server.world.PortalShape}。
     *
     * @param fireX/fireY/fireZ <b>火所在的位置</b>（不是被点击的黑曜石位置）
     */
    private boolean tryIgniteNetherPortal(int fireX, int fireY, int fireZ) {
        return com.CharunCore.server.world.PortalShape.tryIgnite(this.currentDim, fireX, fireY, fireZ);
    }

    /** Throws an eye of ender toward the nearest stronghold (overworld only). */
    /**
     * 物品最大耐久；0 = 该物品无耐久。
     *
     * <p>★★★【#63 修复】旧实现用**名字前缀**猜（`iron_` → 250、`diamond_` → 1561…），
     * 三处系统性错误：
     * <ol>
     *   <li><b>盔甲耐久 ≠ 工具耐久</b>：铁头盔 165 / 铁镐 250、钻石头盔 363 / 钻石镐 1561，
     *       前缀一命中就把盔甲当工具，全套盔甲耐久错 1.4~4.3 倍；</li>
     *   <li><b>非装备物品被凭空赋耐久</b>：`iron_ingot`/`iron_block`/`iron_ore`/`golden_apple`/
     *       `diamond_block`/`netherite_scrap` 等 33 个物品拿到耐久 ⇒ 会在合成/使用中被"磨损"甚至消失；</li>
     *   <li><b>漏判新物品</b>：1.21 的 `copper_*` 工具（190）、`mace`（500）、`brush`（64）、
     *       `wolf_armor`（64）、`carrot_on_a_stick`（25）、`warped_fungus_on_a_stick`（100）。</li>
     * </ol>
     * 现改为逐物品表（jar 导出 `block/vanilla_item_meta.txt`，运行时依赖）。
     */
    public static int getMaxDurability(String item) {
        return BlockManager.getMaxDurability(item);
    }

    /** 扣除槽位物品耐久; 归零则销毁并播放断裂音效。 */
    public void damageHeldItem(int slot, int amount) {
        if (gameMode == 1 || slot < 0 || slot >= 46) return;
        int itemId = data.inventoryIds[slot];
        if (itemId <= 0) return;
        String name = BlockManager.itemIdToName(itemId);
        int max = getMaxDurability(name);
        if (max <= 0) return;

        // Bug42: 耐久附魔(unbreaking)按原版 1/(等级+1) 概率免耗
        int unb = data.getSlotEnchant(slot, BlockManager.getEnchantId("unbreaking"));
        if (unb > 0) {
            int effective = 0;
            for (int i = 0; i < amount; i++) {
                if (java.util.concurrent.ThreadLocalRandom.current().nextInt(unb + 1) == 0) effective++;
            }
            if (effective == 0) {
                sendSlotUpdate(0, slot); // 耐久条保持
                return;
            }
            amount = effective;
        }

        data.inventoryDamage[slot] += amount;
        if (data.inventoryDamage[slot] >= max) {
            data.inventoryDamage[slot] = 0;
            data.inventoryCounts[slot]--;
            if (data.inventoryCounts[slot] <= 0) {
                data.inventoryCounts[slot] = 0;
                data.inventoryIds[slot] = 0;
            }
            sendSlotUpdate(0, slot);
            sendSoundAt("minecraft:entity.item.break", this.x, this.y, this.z, 0.8f, 0.9f);
            StatisticsManager.add(this, "broken", name, 1);
        } else {
            // 每次耐久变化都同步给客户端, 否则耐久条不动 -> 玩家误以为耐久不消耗。
            sendSlotUpdate(0, slot);
        }
    }

    /** 找到背包里第一个箭矢槽位, 没有返回 -1。 */
    private int findArrowSlot() {
        int arrowId = BlockManager.getItemIdByName("arrow");
        if (arrowId <= 0) return -1;
        for (int i = 9; i < 46; i++) {
            if (data.inventoryIds[i] == arrowId && data.inventoryCounts[i] > 0) return i;
        }
        return -1;
    }

    private void setUsingItem(boolean using) {
        this.usingItem = using;
        final byte flags = (byte) (using ? 0x01 : 0x00);
        for (NetworkHandler p : players.values()) {
            if (p.ctx == null || p.currentDim != this.currentDim) continue;
            p.sendPacket(p.ctx, 0x61, pb -> { // entity_metadata/set_entity_data=0x61 (0x62=attach_entity/set_entity_link 栓绳包,固定 8 字节 2×i32; 曾误用 0x62 -> eid 大于 127 时载荷超出 8 字节, 客户端报 "N bytes extra" 断线)
                pb.writeVarInt(this.eid);
                pb.writeByte(8);      // index 8 = living entity flags
                pb.writeVarInt(0);    // type: byte
                pb.writeByte(flags);
                pb.writeByte(0xFF);
            });
        }
    }

    /**
     * 【#189】松开三叉戟：满 10 刻（0.5s）才真的投掷，否则只是"举了一下又放下"。
     *
     * <p>原版 `TridentItem.releaseUsing` 里 `getUseDuration - remaining >= 10` 才 `releaseSpear`，
     * 不满就什么都不发生（不消耗、不出手）。这也是"误触右键导致武器飞出去"的解药。
     */
    private void releaseTrident() {
        if (tridentChargeStart <= 0) return;
        long heldMs = System.currentTimeMillis() - tridentChargeStart;
        tridentChargeStart = 0;
        setUsingItem(false);
        if (heldMs < 500L) return;
        int slot = 36 + heldItemSlot;
        int itemId = data.inventoryIds[slot];
        String itemName = itemId > 0 ? BlockManager.itemIdToName(itemId) : null;
        if (!"trident".equals(itemName)) return;
        throwTrident();
    }

    /** 松开弓: 按拉弓时长计算力度并发射箭矢。 */
    private void releaseBow() {
        if (bowChargeStart <= 0) return;
        long heldMs = System.currentTimeMillis() - bowChargeStart;
        bowChargeStart = 0;
        setUsingItem(false);

        int slot = 36 + heldItemSlot;
        int itemId = data.inventoryIds[slot];
        String itemName = itemId > 0
            ? BlockManager.itemIdToName(itemId) : null;
        if (!"bow".equals(itemName)) return;

        int arrowSlot = findArrowSlot();
        if (gameMode != 1 && arrowSlot < 0) return;

        int ticks = (int) (heldMs / 50);
        float power = ticks / 20.0f;
        power = (power * power + power * 2.0f) / 3.0f;
        if (power < 0.1f) return;
        if (power > 1.0f) power = 1.0f;

        var shootEvent = EVENTS.fire(new com.CharunCore.server.plugin.event.events.EntityShootBowEvent(this, power));
        if (shootEvent.isCancelled()) return;
        power = shootEvent.getForce();

        double yawRad = Math.toRadians(this.yaw);
        double pitchRad = Math.toRadians(this.pitch);
        double dx = -Math.sin(yawRad) * Math.cos(pitchRad);
        double dy = -Math.sin(pitchRad);
        double dz = Math.cos(yawRad) * Math.cos(pitchRad);
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6) return;

        double speed = power * 3.0;
        java.util.Random rng = new java.util.Random();
        double inacc = (1.0 - power) * 0.0075;
        double vx = dx / len * speed + rng.nextGaussian() * inacc;
        double vy = dy / len * speed + rng.nextGaussian() * inacc;
        double vz = dz / len * speed + rng.nextGaussian() * inacc;

        // Bug42: 弓附魔 —— 力量(power)加伤/冲击(punch)击退/火矢(flame)点燃/无限(infinity)不耗箭
        int bowSlot = slot;
        int powerLvl = data.getSlotEnchant(bowSlot, BlockManager.getEnchantId("power"));
        int punchLvl = data.getSlotEnchant(bowSlot, BlockManager.getEnchantId("punch"));
        int flameLvl = data.getSlotEnchant(bowSlot, BlockManager.getEnchantId("flame"));
        int infinityLvl = data.getSlotEnchant(bowSlot, BlockManager.getEnchantId("infinity"));

        ArrowEntity arrow =
            new ArrowEntity(
                EntityManager.allocateId(),
                this.x, this.y + 1.5, this.z, vx, vy, vz, this);
        arrow.dim = this.currentDim;
        arrow.isCritical = power >= 1.0f;
        arrow.pickupable = gameMode != 1;
        // 力量: 额外伤害 0.25×(等级+1)×每格速度, 交给箭矢结算时使用
        arrow.bonusDamage = powerLvl > 0 ? 0.25 * (powerLvl + 1) : 0.0;
        arrow.knockbackStrength = punchLvl;
        if (flameLvl > 0) arrow.fireTicks = 20 * 8;
        EntityManager.addEntity(arrow);

        boolean infinity = infinityLvl > 0 && gameMode == 0;
        if (gameMode == 0 && !infinity) {
            data.inventoryCounts[arrowSlot]--;
            if (data.inventoryCounts[arrowSlot] <= 0) data.inventoryIds[arrowSlot] = 0;
            sendSlotUpdate(0, arrowSlot);
        }
        if (gameMode == 0 || gameMode == 2) {
            damageHeldItem(slot, 1);
        }

        float pitchSnd = 1.0f / (rng.nextFloat() * 0.4f + 1.2f) + power * 0.5f;
        for (NetworkHandler p : players.values()) {
            if (p.currentDim != this.currentDim) continue;
            p.sendSoundAt("minecraft:entity.arrow.shoot", this.x, this.y, this.z, 1.0f, pitchSnd);
        }
    }

    /** 投掷三叉戟: 生成 TridentEntity; 激流(riptide)在水中/雨中由客户端处理玩家位移。 */
    private void throwTrident() {
        int slot = 36 + heldItemSlot;
        int itemId = data.inventoryIds[slot];
        String itemName = itemId > 0
            ? BlockManager.itemIdToName(itemId) : null;
        if (!"trident".equals(itemName)) return;

        int loyalty = data.getSlotEnchant(slot, BlockManager.getEnchantId("loyalty"));
        int riptide = data.getSlotEnchant(slot, BlockManager.getEnchantId("riptide"));
        int channelingLvl = data.getSlotEnchant(slot, BlockManager.getEnchantId("channeling"));
        int impaling = data.getSlotEnchant(slot, BlockManager.getEnchantId("impaling"));

        // 激流: 在水中或雨中右键 → 将玩家向前发射(客户端自行处理位移, 这里播放音效)
        if (riptide > 0 && (isStandingInWater() || Main.isRaining)) {
            long now = System.currentTimeMillis();
            if (now - this.lastAttackTime < 500) return;
            this.lastAttackTime = now;
            for (NetworkHandler p : players.values()) {
                if (p.currentDim != this.currentDim) continue;
                p.sendSoundAt("minecraft:item.trident.riptide_1", this.x, this.y, this.z, 1.0f, 1.0f);
            }
            return;
        }

        long now = System.currentTimeMillis();
        if (now - this.lastAttackTime < 500) return; // 投掷冷却
        this.lastAttackTime = now;

        double yawRad = Math.toRadians(this.yaw);
        double pitchRad = Math.toRadians(this.pitch);
        double dx = -Math.sin(yawRad) * Math.cos(pitchRad);
        double dy = -Math.sin(pitchRad);
        double dz = Math.cos(yawRad) * Math.cos(pitchRad);
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6) return;
        double speed = 2.5;

        TridentEntity trident =
            new TridentEntity(
                EntityManager.allocateId(),
                this.x, this.y + 1.5, this.z,
                dx / len * speed, dy / len * speed, dz / len * speed, this);
        trident.dim = this.currentDim;
        trident.loyalty = loyalty;
        trident.channeling = channelingLvl > 0;
        trident.impaling = impaling;
        trident.pickupable = gameMode != 1;
        EntityManager.addEntity(trident);

        // 投掷即从手中移除(回归/落地后成为可拾取物品)
        if (gameMode == 0 || gameMode == 2) {
            data.inventoryCounts[slot]--;
            if (data.inventoryCounts[slot] <= 0) {
                data.inventoryIds[slot] = 0;
                data.inventoryCounts[slot] = 0;
            }
            sendSlotUpdate(0, slot);
            damageHeldItem(slot, 1);
        }

        for (NetworkHandler p : players.values()) {
            if (p.currentDim != this.currentDim) continue;
            p.sendSoundAt("minecraft:item.trident.throw", this.x, this.y, this.z, 1.0f, 1.0f);
        }
    }

    /** 松开弩: 满蓄力发射箭矢(支持 multishot 三发 / piercing 穿透)。 */
    private void releaseCrossbow() {
        if (crossbowChargeStart <= 0) return;
        long heldMs = System.currentTimeMillis() - crossbowChargeStart;
        crossbowChargeStart = 0;
        setUsingItem(false);

        int slot = 36 + heldItemSlot;
        int itemId = data.inventoryIds[slot];
        String itemName = itemId > 0
            ? BlockManager.itemIdToName(itemId) : null;
        if (!"crossbow".equals(itemName)) return;

        int arrowSlot = findArrowSlot();
        if (gameMode != 1 && arrowSlot < 0) return;

        int multishot = data.getSlotEnchant(slot, BlockManager.getEnchantId("multishot"));
        int piercing = data.getSlotEnchant(slot, BlockManager.getEnchantId("piercing"));
        // 快速装填(Quick Charge): 原版蓄力 1.25s, 每级 -0.25s。
        // 曾算出 heldMs 却完全不校验 -> 点一下就走也是满蓄力齐射。
        int quickCharge = data.getSlotEnchant(slot, BlockManager.getEnchantId("quick_charge"));
        long requiredMs = 1250L - 250L * Math.max(0, quickCharge);
        if (gameMode == 0 && heldMs < requiredMs) return;

        double yawRad = Math.toRadians(this.yaw);
        double pitchRad = Math.toRadians(this.pitch);
        double baseSpeed = 3.15; // 弩满蓄力箭速(略高于弓)

        java.util.Random rng = new java.util.Random();
        int[] spread = (multishot > 0) ? new int[]{-10, 0, 10} : new int[]{0};
        for (int off : spread) {
            double yawR = yawRad + Math.toRadians(off);
            double dx = -Math.sin(yawR) * Math.cos(pitchRad);
            double dy = -Math.sin(pitchRad);
            double dz = Math.cos(yawR) * Math.cos(pitchRad);
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 1.0E-6) continue;
            double vx = dx / len * baseSpeed + rng.nextGaussian() * 0.0075;
            double vy = dy / len * baseSpeed + rng.nextGaussian() * 0.0075;
            double vz = dz / len * baseSpeed + rng.nextGaussian() * 0.0075;

            ArrowEntity arrow =
                new ArrowEntity(
                    EntityManager.allocateId(),
                    this.x, this.y + 1.5, this.z, vx, vy, vz, this);
            arrow.dim = this.currentDim;
            arrow.baseDamage = 6.0; // 弩箭基础伤害
            arrow.isCritical = false;
            arrow.pickupable = gameMode != 1;
            arrow.piercing = piercing;
            EntityManager.addEntity(arrow);
        }

        if (gameMode == 0 || gameMode == 2) {
            data.inventoryCounts[arrowSlot]--;
            if (data.inventoryCounts[arrowSlot] <= 0) data.inventoryIds[arrowSlot] = 0;
            sendSlotUpdate(0, arrowSlot);
            damageHeldItem(slot, 1);
        }

        float pitchSnd = 1.0f / (rng.nextFloat() * 0.4f + 1.2f) + 0.5f;
        for (NetworkHandler p : players.values()) {
            if (p.currentDim != this.currentDim) continue;
            p.sendSoundAt("minecraft:item.crossbow.shoot", this.x, this.y, this.z, 1.0f, pitchSnd);
        }
        AdvancementManager.onShotCrossbow(this);
        StatisticsManager.add(this, "used", "crossbow", 1);
    }

    /** 召雷: 向维度内玩家下发 lightning_bolt(add_entity type 77) 并对落点周围生物/玩家造成伤害与点燃。 */
    public static void strikeLightning(DimensionType dim, double x, double y, double z) {
        var lightningEvent = EVENTS.fire(new com.CharunCore.server.plugin.event.events.LightningStrikeEvent(
                (float) x, (float) y, (float) z));
        if (lightningEvent.isCancelled()) return;
        int lid = EntityManager.allocateId();
        for (NetworkHandler p : players.values()) {
            if (p.currentDim != dim) continue;
            p.sendPacket(p.ctx, 0x01, pb -> {
                pb.writeVarInt(lid);
                pb.writeUUID(java.util.UUID.randomUUID());
                pb.writeVarInt(77); // lightning_bolt
                pb.writeDouble(x);
                pb.writeDouble(y);
                pb.writeDouble(z);
                pb.writeLpVec3(0, 0, 0);
                pb.writeByte(0);
                pb.writeByte(0);
                pb.writeByte(0);
                pb.writeVarInt(0);
            });
            p.sendSoundAt("minecraft:entity.lightning_bolt.thunder", x, y, z, 1.0f, 1.0f);
        }
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof LivingEntity living)) continue;
            if (living.dim != dim) continue;
            double dx = living.x - x, dy = living.y - y, dz = living.z - z;
            if (dx * dx + dy * dy + dz * dz <= 9.0) {
                living.damage(5.0f, "lightning");
                if (living instanceof MobEntity mob) {
                    mob.fireTicks = Math.max(mob.fireTicks, 80);
                }
            }
        }
        for (NetworkHandler p : players.values()) {
            if (p.currentDim != dim || p.isDead) continue;
            double dx = p.x - x, dy = p.y - y, dz = p.z - z;
            if (dx * dx + dy * dy + dz * dz <= 9.0) p.damagePlayer(5.0f, "lightning", x, z);
        }
    }

    /** 玩家脚部是否处于水中(用于激流判定)。 */
    private boolean isStandingInWater() {
        int bx = (int) Math.floor(this.x);
        int by = (int) Math.floor(this.y);
        int bz = (int) Math.floor(this.z);
        for (int dy = 0; dy <= 1; dy++) {
            int st = WorldManager.getBlockState(this.currentDim, bx, by + dy, bz);
            if ("water".equals(BlockStateHelper.getName(st))) return true;
        }
        return false;
    }

    /** 重锤附魔加成: density 下落加伤 / wind_burst 击退 / breach 破甲(返回额外伤害与击退分量)。 */
    private static final class MaceBonus { float dmg; float kb; float kbUp; }

    private MaceBonus computeMaceBonus(int heldSlot, String weaponName, float fallDist, int breachArmor) {
        MaceBonus b = new MaceBonus();
        if (!"mace".equals(weaponName)) return b;
        int density = data.getSlotEnchant(heldSlot, BlockManager.getEnchantId("density"));
        int windBurst = data.getSlotEnchant(heldSlot, BlockManager.getEnchantId("wind_burst"));
        int breach = data.getSlotEnchant(heldSlot, BlockManager.getEnchantId("breach"));
        if (density > 0 && fallDist > 0) b.dmg += (float) (fallDist * density * 0.5);
        if (breach > 0) b.dmg += breach * (breachArmor > 0 ? breachArmor * 0.15f : 0.5f);
        if (windBurst > 0) { b.kb += fallDist * windBurst * 0.3f; b.kbUp += 0.2f * windBurst; }
        return b;
    }

    private static boolean isAquaticMob(String typeName) {
        if (typeName == null) return false;
        return switch (typeName) {
            case "axolotl", "dolphin", "guardian", "elder_guardian", "squid", "glow_squid",
                 "cod", "salmon", "tropical_fish", "pufferfish", "drowned" -> true;
            default -> false;
        };
    }

    private static int totalArmorPoints(NetworkHandler p) {
        int sum = 0;
        for (int s = 5; s <= 8; s++) {
            int id = p.data.inventoryIds[s];
            if (id > 0) sum += armorPointsOf(BlockManager.itemIdToName(id));
        }
        return sum;
    }

    /** soul_speed: 站在灵魂沙/灵魂土且穿灵魂疾行靴时, 调高 walkSpeed 并下发能力包(客户端据此提速)。 */
    private void applySoulSpeed() {
        float target = 0.1f;
        if (onGround) {
            int bx = (int) Math.floor(this.x);
            int by = (int) Math.floor(this.y) - 1;
            int bz = (int) Math.floor(this.z);
            int st = WorldManager.getBlockState(this.currentDim, bx, by, bz);
            String ground = BlockStateHelper.getName(st);
            if ("soul_sand".equals(ground) || "soul_soil".equals(ground)) {
                // Bug42: 靴子槽位是 8(5=头盔 6=胸甲 7=护腿 8=靴子), 曾读 5(头盔) -> 灵魂疾行无效
                int bootId = data.inventoryIds[8];
                if (bootId > 0) {
                    int ss = data.getSlotEnchant(8, BlockManager.getEnchantId("soul_speed"));
                    if (ss > 0) target = 0.1f + 0.06f * ss;
                }
            }
        }
        if (Math.abs(target - this.walkSpeed) > 1.0E-4f) {
            this.walkSpeed = target;
            sendAbilitiesUpdate();
        }
    }

    /**
     * 气泡柱: 连续水柱底部为灵魂沙 → 上推; 为岩浆块 → 下吸。
     * 判定逻辑与生物/掉落物共用 FluidEngine.bubbleColumnForce(物品电梯是农场基础设施)。
     */
    private void applyBubbleColumn() {
        if (gameMode == 3) return;
        int force = com.CharunCore.server.world.FluidEngine
            .bubbleColumnForce(this.currentDim, this.x, this.y, this.z);
        if (force > 0) {
            knockback(0.0, 0.0, 0.45);
            this.fallDistance = 0.0f;
        } else if (force < 0) {
            knockback(0.0, 0.0, -0.40);
        }
    }

    /** 投掷末影珍珠: 命中处传送玩家并造成 5 点摔落伤害。 */
    private void throwEnderPearl() {
        double yawRad = Math.toRadians(this.yaw);
        double pitchRad = Math.toRadians(this.pitch);
        double dx = -Math.sin(yawRad) * Math.cos(pitchRad);
        double dy = -Math.sin(pitchRad);
        double dz = Math.cos(yawRad) * Math.cos(pitchRad);
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6) return;
        double speed = 1.5;

        EnderPearlEntity pearl =
            new EnderPearlEntity(
                EntityManager.allocateId(),
                this.x, this.y + 1.5, this.z,
                dx / len * speed, dy / len * speed, dz / len * speed, this);
        pearl.dim = this.currentDim;
        EntityManager.addEntity(pearl);
        sendSoundAt("minecraft:entity.ender_pearl.throw", this.x, this.y, this.z, 1.0f, 1.0f);
    }

    /** 广播箱子/木桶/潜影盒开合动画: block_event(0x07) action=1, param=open?1:0。
     *  客户端据此播放箱盖/木桶盖开合, 否则打开容器无动画。 */
    private void sendChestBlockEvent(ContainerStore.Pos pos, boolean open) {
        // ★★★【#157】开/关箱音效（原版 `ChestBlock.startOpen` 里 `level.playSound(CHEST_OPEN)`，
        //   `block_event` 只负责箱盖动画，**不带声音**）⇒ 旧实现只发 block_event，
        //   实机"开箱子没声音"。木桶/潜影盒/末影箱各有自己的音效。
        broadcastSoundAt(pos.dim(), pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5,
            chestDoorSound(BlockStateHelper.getName(
                WorldManager.getBlockState(pos.dim(), pos.x(), pos.y(), pos.z())), open),
            0.5f, 1.0f);
        byte param = (byte) (open ? 1 : 0);
        int blockId = BlockStateHelper.getBlockNumericId(WorldManager.getBlockState(pos.dim(), pos.x(), pos.y(), pos.z()));
        for (NetworkHandler p : players.values()) {
            if (p.ctx == null || !p.ctx.channel().isActive()) continue;
            if (p.currentDim != pos.dim()) continue;
            int dx = (int) p.x - pos.x(), dz = (int) p.z - pos.z();
            if (dx * dx + dz * dz > 16384) continue;
            p.sendPacket(p.ctx, 0x07, pb -> {
                pb.writePosition(pos.x(), pos.y(), pos.z());
                pb.writeByte(1);     // action = 1 (chest open/close)
                pb.writeByte(param); // param = 1 open / 0 close
                pb.writeVarInt(blockId);
            });
        }
    }

    /**
     * 打开某玩家的末影箱(27 格) —— 供 /enderchest 使用。
     * 方块右键那条路径内联在方块交互链里, 带配对大箱/战利品表/开盖动画/观察者计数,
     * 命令场景都不需要, 所以这里只走 generic_9x3 的最小开窗序列。
     */
    private void openEnderChestMenu(java.util.UUID owner) {
        int windowId = nextWindowId();
        ContainerStore.ChestData cd = ContainerStore.enderChest(owner);
        openEnderChests.put(windowId, owner);
        org.cloudburstmc.nbt.NbtMap title = containerTitle("container.enderchest");
        sendPacket(ctx, 0x39, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(RegistryHelper.menuType("generic_9x3"));
            pb.writeAnonymousNbt(title);
        });
        sendPacket(ctx, 0x12, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(0);
            pb.writeVarInt(63);   // 0-26 末影箱 / 27-53 主背包 / 54-62 快捷栏
            for (int i = 0; i < 27; i++) writeChestSlot(pb, cd, i);
            for (int s = 27; s <= 62; s++) writePlayerSlot(pb, s - 18);
            writeCarriedSlot(pb);
        });
    }

    /** 把物品丢在玩家视线前方 (Q 键)。 */
    /** #2 破坏方块核心逻辑 (status=2 挖掘完成 与 status=0 瞬破方块共用)。
     *  容器掉落/方块替换/掉落物/成就/统计/耐久/附魔(精准采集/时运)/经验/红石通知。 */
    /**
     * 【#200】左键"开始挖"即瞬移（原版 `DragonEggBlock.attack`）。返回 true = 已处理。
     */
    private boolean tryDragonEggAttack(int x, int y, int z) {
        if (LEGACY_DRAGON_EGG) return false;                 // 红测
        int st = WorldManager.getBlockState(this.currentDim, x, y, z);
        if (!"dragon_egg".equals(BlockStateHelper.getName(st))) return false;
        teleportDragonEgg(x, y, z, st);
        return true;
    }

    /** 【#200 用例】驱动真实的"左键龙蛋"分支。 */
    /** 红测开关：`-Dcharun.legacyDragonEgg=true` 恢复"敲即破坏、无重力"。 */
    private static final boolean LEGACY_DRAGON_EGG = Boolean.getBoolean("charun.legacyDragonEgg");

    public boolean testDragonEggAttack(int x, int y, int z) {
        return tryDragonEggAttack(x, y, z);
    }

    /**
     * 【#198】龙蛋瞬移（原版 `DragonEggBlock.teleport`）：在原位附近 ±5 格内挑一个
     * "可放置且下方有支撑"的位置，最多试 1000 次；找不到就原地不动。
     *
     * <p>右键与**敲击**（`breakBlockAt` 里拦截）都走这里 —— 原版敲龙蛋不破坏而是瞬移。
     */
    private void teleportDragonEgg(int eggX, int eggY, int eggZ, int stateId) {
        java.util.Random rng = new java.util.Random();
        int eggState = stateId > 0 ? stateId : BlockStateHelper.getDefault("dragon_egg");
        // 原版先清空原位，再在候选位置落块（找不到就原位放回）
        WorldManager.setBlock(this.currentDim, eggX, eggY, eggZ, 0);
        broadcastBlockChange(this.currentDim, eggX, eggY, eggZ, 0);
        // 先找"下方是实心"的落点（观感上像原版：落在台面/地面上）；
        // 一圈都找不到再退回"任意空气格"（原版 `DragonEggBlock.teleport` 只要求空气 +
        // 区块已加载，随后由 FallingBlock 自己掉下去 —— 但让它先悬空再掉，看着像"卡住"）。
        int[] spot = findEggSpot(eggX, eggY, eggZ, true);
        if (spot == null) spot = findEggSpot(eggX, eggY, eggZ, false);
        if (spot != null) {
            WorldManager.setBlock(this.currentDim, spot[0], spot[1], spot[2], eggState);
            broadcastBlockChange(this.currentDim, spot[0], spot[1], spot[2], eggState);
            return;
        }
        WorldManager.setBlock(this.currentDim, eggX, eggY, eggZ, eggState);
        broadcastBlockChange(this.currentDim, eggX, eggY, eggZ, eggState);
    }

    /**
     * 在龙蛋原位 ±8/±4/±8 的盒子里找落点。
     *
     * @param requireSupport true = 要求下方是实心方块；false = 只要空气即可（原版语义）
     */
    private int[] findEggSpot(int eggX, int eggY, int eggZ, boolean requireSupport) {
        java.util.Random rng = new java.util.Random();
        for (int attempt = 0; attempt < 1000; attempt++) {
            int nx = eggX + rng.nextInt(17) - 8;
            int nz = eggZ + rng.nextInt(17) - 8;
            int ny = eggY + rng.nextInt(9) - 4;
            int at = WorldManager.getBlockState(this.currentDim, nx, ny, nz);
            String an = BlockStateHelper.getName(at);
            boolean empty = at == 0 || "air".equals(an) || "cave_air".equals(an);
            if (!empty) continue;
            if (requireSupport) {
                int below = WorldManager.getBlockState(this.currentDim, nx, ny - 1, nz);
                if (below == 0 || !BlockStateHelper.isSolidOpaque(below)) continue;
            }
            return new int[]{nx, ny, nz};
        }
        return null;
    }

    private void breakBlockAt(int x, int y, int z) {
        // #7: 先算出"多格方块"的兄弟格（门的上/下半、床的头/脚），破坏主格时一并清掉。
        // 必须在主格被置空**之前**计算 —— 置空后就读不到属性(part/half)了。
        java.util.List<int[]> partners = multiBlockPartners(this.currentDim, x, y, z);

        int oldState = WorldManager.getBlockState(this.currentDim, x, y, z);
        var breakEvent = EVENTS.fire(new BlockBreakEvent(this, x, y, z, oldState));
        if (breakEvent.isCancelled()) return;
        String preName = BlockStateHelper.getName(oldState);
        // ★【#198】原版龙蛋：**敲它不破坏、而是瞬移**（创造模式才真的打掉）。
        //   反编译 `ecc`（DragonEggBlock）里攻击/使用两条口子都调同一个 `teleport`。
        if ("dragon_egg".equals(preName) && this.gameMode != 1 && !LEGACY_DRAGON_EGG) {
            teleportDragonEgg(x, y, z, oldState);
            return;
        }
        // 容器方块: 有物品的箱子/末影箱不再额外掉落方块本身(内容物已由 dropContainerContents 溢出)
        boolean dropBlock = true;
        if (preName.equals("ender_chest")) {
            dropBlock = false;
        } else if (preName.equals("chest") || preName.equals("trapped_chest")) {
            ContainerStore.Pos cp = new ContainerStore.Pos(this.currentDim, x, y, z);
            dropBlock = ContainerStore.peekChest(cp) == null; // 仅空箱掉箱子
        }
        dropContainerContents(x, y, z);
        WorldManager.setBlock(this.currentDim, x, y, z, 0);
        broadcastBlockChange(this.currentDim, x, y, z, 0); // Bug56: 曾固定发主世界 -> 下界/末地挖不掉
        // Bug51: 破坏大箱子的一半后, 邻箱 type 回退 single
        if ("chest".equals(preName) || "trapped_chest".equals(preName)) {
            updateChestType(x + 1, y, z);
            updateChestType(x - 1, y, z);
            updateChestType(x, y, z + 1);
            updateChestType(x, y, z - 1);
        }
        // 成就系统：破坏方块事件 (P12)
        AdvancementManager.onBlockBreak(this, preName);
        StatisticsManager.add(this, "mined", preName, 1);
        if (preName != null && !preName.endsWith("_wool") && !preName.endsWith("_carpet")) {
            com.CharunCore.server.world.TrialAndSculkSystem.emitVibration(
                    this.currentDim, x + 0.5, y, z + 0.5, 12, this);
        }
        if (oldState != 0) {
            broadcastBlockBreakParticles(this.currentDim, x, y, z, oldState);
            // MARK_BLOCK_SOUND
            // ★【#84】原版 `Level.destroyBlock` → `SoundType.getBreakSound()`，音量 1.0、
            //   音调 `0.8 + rand*0.4`。项目此前**挖方块完全没有声音**。
            if (!LEGACY_BLOCK_SOUND) {
                String bs = BlockManager.blockSound(preName, "break");
                if (bs != null) {
                    broadcastSoundAt(this.currentDim, x + 0.5, y + 0.5, z + 0.5, bs,
                            1.0f, 0.8f + (float) Math.random() * 0.4f);
                }
            }
            if (gameMode == 0) {
                addExhaustion(0.005f);
                String blockName = BlockStateHelper.getName(oldState);
                int heldSlotId = data.inventoryIds[36 + heldItemSlot];
                if (BlockManager.canHarvest(blockName, heldSlotId)) {
                    damageHeldItem(36 + heldItemSlot, 1);
                    int silk = data.getSlotEnchant(36 + heldItemSlot,
                        BlockManager.getEnchantId("silk_touch"));
                    int fortune = data.getSlotEnchant(36 + heldItemSlot,
                        BlockManager.getEnchantId("fortune"));
                    // 【#69】保留组件：损坏的装备/附魔物品/药水不再"洗白"
                    java.util.List<com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry> drops =
                            blockLootDropsRich(blockName, oldState, heldSlotId, silk, fortune);
                    if (dropBlock && breakEvent.isDropItems()) {
                        for (com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry e : drops) {
                            int did = BlockManager.getItemIdByName(e.itemName);
                            if (did <= 0 || e.count <= 0) continue;
                            ItemEntity ie = new ItemEntity(
                                EntityManager.allocateId(),
                                x + 0.5, y + 0.5, z + 0.5, did, e.count);
                            ItemEntity.applyLootComponents(ie, e);
                            EntityManager.addEntity(ie);
                        }
                    }
                    int xp = getOreXp(blockName);
                    if (xp > 0 && silk == 0) addExperience(xp); // 精准采集不给经验(原版)
                }
            }
        }
        RedstoneEngine.onBlockChanged(this.currentDim, x, y, z);
        // 拆掉黑曜石后校验邻近传送门(原版会在门框破损时清掉门)
        invalidatePortalIfFrameBroken(x, y, z);
        // 挂在被破坏方块上的展示框要一起掉落(原版 ItemFrame 在支撑面消失时 self-destruct)。
        // 只检查破坏点周边的框, 避免用 attachedBlockExists 全量扫描触发区块生成。
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof ItemFrameEntity frame) || frame.dim != this.currentDim) continue;
            if (Math.abs(frame.x - (x + 0.5)) > 1.6 || Math.abs(frame.y - (y + 0.5)) > 1.6
                    || Math.abs(frame.z - (z + 0.5)) > 1.6) continue;
            if (!frame.attachedBlockExists()) frame.dropWithFrame();
        }
        // 抽掉支撑后让上方的砂砾/沙子/混凝土粉末立刻下落
        RandomTickEngine.notifyGravityAbove(this.currentDim, x, y, z);
        // #7: 清掉多格方块另一半（床的头/脚、门的上/下半），否则会留下无法破坏的幽灵方块。
        for (int[] pt : partners) {
            WorldManager.setBlock(this.currentDim, pt[0], pt[1], pt[2], 0);
            broadcastBlockChange(this.currentDim, pt[0], pt[1], pt[2], 0);
            broadcastBlockBreakParticles(this.currentDim, pt[0], pt[1], pt[2], pt[3]);
        }
    }

    /**
     * #7: 返回与 (x,y,z) 同属一个"多格方块"的其余格（不含自身），元素为 {x,y,z,原stateId}。
     *
     * <p>已覆盖：门（`half=upper/lower`，上下各一格）、床（`part=head/foot`，沿 facing 各一格）。
     * 这两类如果只破坏一半，另一半会变成客户端仍能渲染、但服务端已无对应模型的"幽灵方块"，
     * 且通常再也打不掉（原版会在任一半被破坏时同时移除两半）。
     *
     * <p>注意：必须读**当前方块自己的属性**来判断，不能靠"上下/前后相邻是不是同类方块"
     * 猜 —— 两扇并排的门、两张挨着的床会互相误判。
     */
    private java.util.List<int[]> multiBlockPartners(DimensionType dim, int x, int y, int z) {
        java.util.List<int[]> out = new java.util.ArrayList<>(1);
        int state = WorldManager.getBlockState(dim, x, y, z);
        if (state == 0) return out;
        String name = BlockStateHelper.getName(state);
        if (name == null) return out;

        if (name.endsWith("_door")) {
            // 上半 -> 另一半在下方; 下半 -> 另一半在上方
            String half = BlockStateHelper.getProp(state, "half");
            int dy = "upper".equals(half) ? -1 : 1;
            addPartner(out, dim, x, y + dy, z);
        } else if (name.endsWith("_bed")) {
            String part = BlockStateHelper.getProp(state, "part");
            String facing = BlockStateHelper.getProp(state, "facing");
            if (part != null && facing != null) {
                int[] off = BlockStateHelper.facingOffset(facing);
                // foot 沿 facing 方向是 head; head 沿反方向是 foot
                int sgn = "foot".equals(part) ? 1 : -1;
                addPartner(out, dim, x + off[0] * sgn, y, z + off[1] * sgn);
            }
        }
        return out;
    }

    /** 把 (x,y,z) 处的方块登记为"兄弟格"（同维度、非空气、同名多格方块才收）。 */
    private void addPartner(java.util.List<int[]> out, DimensionType dim, int x, int y, int z) {
        int st = WorldManager.getBlockState(dim, x, y, z);
        if (st != 0) out.add(new int[]{x, y, z, st});
    }

    private void dropItemInFront(int itemId, int count) {        if (itemId <= 0 || count <= 0) return;
        dropItemInFront(itemId, count, ItemMeta.EMPTY);
    }

    /** Bug4/33: 带组件丢出(附魔/药水/自定义名/耐久随掉落物保留)。 */
    public void dropItemInFront(int itemId, int count, ItemMeta meta) {
        if (itemId <= 0 || count <= 0) return;
        var dropEvent = EVENTS.fire(new PlayerDropItemEvent(this, itemId, count));
        if (dropEvent.isCancelled()) return;
        String droppedName = BlockManager.itemIdToName(itemId);
        if (droppedName != null) StatisticsManager.add(this, "dropped", droppedName, count);
        StatisticsManager.add(this, "custom", "drop", count);
        double yawRad = Math.toRadians(this.yaw);
        double pitchRad = Math.toRadians(this.pitch);
        ItemEntity drop =
            new ItemEntity(
                EntityManager.allocateId(),
                this.x, this.y + 1.3, this.z, itemId, count);
        drop.dim = this.currentDim;
        drop.vx = -Math.sin(yawRad) * Math.cos(pitchRad) * 0.3;
        drop.vy = -Math.sin(pitchRad) * 0.3 + 0.1;
        drop.vz = Math.cos(yawRad) * Math.cos(pitchRad) * 0.3;
        drop.pickupDelay = 40;
        drop.applyItemMeta(meta);
        EntityManager.addEntity(drop);
    }

    /** Bug4/33: 拾取带组件的掉落物。返回实际拾取数量(0=背包满一个都拿不动)。
     *  Bug47: 先并入背包中同物品且组件一致的堆(无附魔/药水/改名/耐久/纹饰才可并堆),
     *  余量再放空槽; 组件不一致的物品永不并堆。 */
    public int pickupItemCount(int itemId, int count, java.util.Map<Integer, Integer> enchants,
                               String potion, String customName, int damage,
                               int trimMaterial, int trimPattern) {
        return pickupItemCount(itemId, count,
                ItemMeta.of(enchants, potion, customName, damage, trimMaterial, trimPattern));
    }

    /** B1: 带 ItemMeta 组件快照的拾取入口(扩展 lore/unbreakable/glint 全保留)。 */
    public int pickupItemCount(int itemId, int count, ItemMeta metaIn) {
        ItemMeta m = metaIn == null ? ItemMeta.EMPTY : metaIn;
        int max = Math.max(1, getMaxStackSize(itemId));
        int picked = 0;
        if (m.isEmpty()) {
            for (int i : PICKUP_SLOT_ORDER) {
                if (count - picked <= 0) break;
                if (data.inventoryIds[i] == itemId && data.inventoryCounts[i] > 0
                        && data.inventoryCounts[i] < max && playerSlotMeta(i).isEmpty()) {
                    int add = Math.min(max - data.inventoryCounts[i], count - picked);
                    data.inventoryCounts[i] += add;
                    picked += add;
                    sendSlotUpdate(0, i);
                }
            }
        }
        for (int i : PICKUP_SLOT_ORDER) {
            if (count - picked <= 0) break;
            if (data.inventoryIds[i] == 0 || data.inventoryCounts[i] <= 0) {
                int add = Math.min(max, count - picked);
                data.inventoryIds[i] = itemId;
                data.inventoryCounts[i] = add;
                writePlayerSlotMeta(i, m);
                picked += add;
                sendSlotUpdate(0, i);
            }
        }
        if (picked > 0) {
            String iname = BlockManager.itemIdToName(itemId);
            if (iname != null) StatisticsManager.add(this, "picked_up", iname, picked);
            sendSoundAt("minecraft:entity.item.pickup", this.x, this.y + 1.0, this.z, 0.3f, 1.0f);
        }
        return picked;
    }

    /** 拾取带组件的掉落物。背包满返回 false(物品留在地上, 原版行为)。 */
    public boolean pickupItemWithData(int itemId, int count, java.util.Map<Integer, Integer> enchants,
                                      String potion, String customName, int damage,
                                      int trimMaterial, int trimPattern) {
        return pickupItemCount(itemId, count, enchants, potion, customName, damage,
                trimMaterial, trimPattern) >= count;
    }

    /** #50: 关容器退物(原版 clearContainer): 退回背包, 放不下掉在脚前。 */
    private void returnSlotToPlayer(int itemId, int count, ItemMeta m) {
        if (itemId <= 0 || count <= 0) return;
        // ★ 传 ItemMeta 本体: 7 参重载丢 lore/unbreakable/glint/书页 ——
        //   关容器时留在箱子里的成书会被褪成白板书。
        int got = pickupItemCount(itemId, count, m);
        if (got < count) dropItemInFront(itemId, count - got, m);
    }

    private void throwEyeOfEnder() {
        int chunkX = (int) Math.floor(this.x) >> 4;
        int chunkZ = (int) Math.floor(this.z) >> 4;
        int[] found = null;
        if (this.currentDim == DimensionType.OVERWORLD) {
            // #9: 与生成器同源的同心环定位(旧 findNearest 环近似数学与实际生成不一致)
            found = locateStrongholdRing(chunkX, chunkZ, WorldManager.getSeed());
        }

        double tx, tz;
        if (found != null) {
            tx = found[0] * 16 + 8.5;
            tz = found[1] * 16 + 8.5;
        } else {
            double yawRad = Math.toRadians(this.yaw);
            tx = this.x - Math.sin(yawRad) * 24.0;
            tz = this.z + Math.cos(yawRad) * 24.0;
        }

        EyeOfEnderEntity eye =
                new EyeOfEnderEntity(
                        EntityManager.allocateId(),
                        this.x, this.y + 1.4, this.z, tx, tz, new java.util.Random());
        eye.dim = this.currentDim;
        EntityManager.addEntity(eye);
        sendSoundAt("minecraft:entity.ender_eye.launch", this.x, this.y, this.z, 1.0f, 1.0f);
    }

    /**
     * 把末影之眼插入末地传送门框：置 eye=true → 广播 → 尝试激活传送门 → 生存模式消耗一颗眼。
     *
     * <p>从 {@code handlePlay} 的右键分支提取而来（原为内联），使无头测试能走**同一条**链路。
     *
     * @return 真正插入返回 true；目标不是门框、或已有眼返回 false
     */
    public boolean insertEyeIntoFrame(int x, int y, int z, int frameState) {
        if (!"end_portal_frame".equals(BlockStateHelper.getName(frameState))) return false;
        if ("true".equals(BlockStateHelper.getProp(frameState, "eye"))) return false;
        int newState = BlockStateHelper.withProp(frameState, "eye", "true");
        WorldManager.setBlock(this.currentDim, x, y, z, newState);
        broadcastBlockChange(this.currentDim, x, y, z, newState);
        tryActivateEndPortal(x, y, z);
        if (gameMode == 0) {                       // 原版: 放入末影之眼消耗物品
            int eSlot = 36 + heldItemSlot;
            data.inventoryCounts[eSlot]--;
            if (data.inventoryCounts[eSlot] <= 0) {
                data.inventoryIds[eSlot] = 0;
                data.inventoryCounts[eSlot] = 0;
            }
            sendSlotUpdate(0, eSlot);
        }
        return true;
    }

    private void tryActivateEndPortal(int x, int y, int z) {
        int frameId = BlockStateHelper.getDefault("end_portal_frame");
        int portalId = BlockStateHelper.getDefault("end_portal");
        int bestCx = -1, bestCz = -1, bestCount = -1;
        for (int cx = x - 4; cx <= x + 4; cx++) {
            for (int cz = z - 4; cz <= z + 4; cz++) {
                int count = 0;
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        int state = WorldManager.getBlockState(this.currentDim,cx + dx, y, cz + dz);
                        if (BlockStateHelper.getName(state).equals("end_portal_frame")) {
                            if ("true".equals(BlockStateHelper.getProp(state, "eye"))) {
                                count++;
                            } else {
                                count = -100;
                            }
                        }
                    }
                }
                if (count > bestCount) { bestCount = count; bestCx = cx; bestCz = cz; }
            }
        }
        if (bestCount >= 12) {
            // 严格校验: 中心 3×3 开口必须为空(无 end_portal_frame), 否则构成不完整结构不激活
            boolean centerClear = true;
            for (int dx = -1; dx <= 1 && centerClear; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if ("end_portal_frame".equals(BlockStateHelper.getName(
                            WorldManager.getBlockState(this.currentDim, bestCx + dx, y, bestCz + dz)))) {
                        centerClear = false;
                        break;
                    }
                }
            }
            if (!centerClear) return;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int px = bestCx + dx, pz = bestCz + dz;
                    WorldManager.setBlock(this.currentDim, px, y, pz, portalId);
                    broadcastBlockChange(this.currentDim, px, y, pz, portalId);
                    Chunk pc = WorldManager.getChunk(this.currentDim, px >> 4, pz >> 4);
                    org.cloudburstmc.nbt.NbtMap pbe = pc != null ? pc.getBlockEntity(px & 15, y, pz & 15) : null;
                    if (pbe != null) broadcastBlockEntityData(px, y, pz, portalId, pbe);
                }
            }
        }
    }

    // ── 问题 4：根据放置上下文调整 stateId ────────────
    /** 该位置是否为指定方块名。 */
    private boolean blockIs(int x, int y, int z, String name) {
        int st = WorldManager.getBlockState(this.currentDim, x, y, z);
        return st != 0 && name.equals(BlockStateHelper.getName(st));
    }

    /**
     * 原版傀儡建造: 先摆身体、最后放南瓜(或雕刻南瓜/杰克灯)即成型。
     *   铁傀儡 = 4 铁块摆 T 形 + 顶部头; 雪傀儡 = 2 雪块叠放 + 顶部头。
     * 此前完全没有这条路径 -> 生存模式无法凭空造傀儡, 村庄防御与"刷铁傀儡塔"都不可用。
     */
    private void trySpawnGolem(int x, int y, int z, String placedName) {
        if (!"pumpkin".equals(placedName) && !"carved_pumpkin".equals(placedName)
                && !"jack_o_lantern".equals(placedName)) return;
        if (blockIs(x, y - 1, z, "iron_block") && blockIs(x - 1, y - 1, z, "iron_block")
                && blockIs(x + 1, y - 1, z, "iron_block") && blockIs(x, y - 2, z, "iron_block")) {
            for (int[] p : new int[][]{{x, y, z}, {x, y - 1, z}, {x - 1, y - 1, z},
                    {x + 1, y - 1, z}, {x, y - 2, z}}) {
                WorldManager.setBlock(this.currentDim, p[0], p[1], p[2], 0);
                broadcastBlockChange(this.currentDim, p[0], p[1], p[2], 0);
                RedstoneEngine.onBlockChanged(this.currentDim, p[0], p[1], p[2]);
            }
            spawnBuiltGolem("iron_golem", 100.0f, x, y - 2, z, "minecraft:block.beacon.power");
            return;
        }
        if (blockIs(x, y - 1, z, "snow_block") && blockIs(x, y - 2, z, "snow_block")) {
            for (int[] p : new int[][]{{x, y, z}, {x, y - 1, z}, {x, y - 2, z}}) {
                WorldManager.setBlock(this.currentDim, p[0], p[1], p[2], 0);
                broadcastBlockChange(this.currentDim, p[0], p[1], p[2], 0);
                RedstoneEngine.onBlockChanged(this.currentDim, p[0], p[1], p[2]);
            }
            spawnBuiltGolem("snow_golem", 4.0f, x, y - 2, z, "minecraft:block.snow.place");
        }
    }

    private void spawnBuiltGolem(String type, float maxHealth, int x, int y, int z, String sound) {
        MobEntity g = new MobEntity(EntityManager.allocateId(), type, x + 0.5, y, z + 0.5);
        g.dim = this.currentDim;
        g.maxHealth = maxHealth;
        g.health = maxHealth;
        EntityManager.addEntity(g);
        sendSoundAt(sound, x + 0.5, y, z + 0.5, 1.0f, 1.0f);
        AdvancementManager.onSummonedEntity(this, type);
        broadcastSystemMessage("§a" + type.replace('_', ' ') + " 被唤醒了", "green");
    }

    private int applyPlacementContext(String name, int stateId, String facing, int face) {
        if (name.equals("lever") || name.endsWith("_button")) {
            if (face == 0) { // 点在方块底部
                stateId = BlockStateHelper.withProp(stateId, "face", "ceiling");
                stateId = BlockStateHelper.withProp(stateId, "facing", facing);
            } else if (face == 1) { // 点在方块顶部
                stateId = BlockStateHelper.withProp(stateId, "face", "floor");
                stateId = BlockStateHelper.withProp(stateId, "facing", facing);
            } else { // 点在方块侧面
                stateId = BlockStateHelper.withProp(stateId, "face", "wall");
                // 【修复】：墙面元件的朝向必须等于被点击的面，而不是玩家视线！
                String wallFacing = face == 2 ? "north" : face == 3 ? "south" : face == 4 ? "west" : "east";
                stateId = BlockStateHelper.withProp(stateId, "facing", wallFacing);
            }
        }
        if (name.endsWith("wall_torch")) {
            String wallFacing = face == 2 ? "north" : face == 3 ? "south" : face == 4 ? "west" : "east";
            stateId = BlockStateHelper.withProp(stateId, "facing", wallFacing);
        }
        if (name.endsWith("_stairs")) {
            stateId = BlockStateHelper.withProp(stateId, "half", face == 0 ? "top" : "bottom");
            stateId = BlockStateHelper.withProp(stateId, "facing", facing);
        }

        // ★★★【2026-10-28 修复】以下方块族此前**完全没被 applyPlacementContext 处理**
        //   （`_slab` / `_door` / `_fence_gate` / `_bed` / `anvil` / `cocoa` 在该方法里出现次数为 0）
        //   ⇒ 放置后永远是默认朝向 / 默认半砖类型。
        //   判据：`block/vanilla_placement_deps.txt`（CFR 扫描 getStateForPlacement 的上下文
        //   依赖 + 继承链上溯，见 tmp-truth/tools/allsrc），并逐一核对原版实现类。
        //   诊断开关 `-Dcharun.noPlaceFixes=true` 可整体跳过（红测用）。
        if (!Boolean.getBoolean("charun.noPlaceFixes")) {
            // (D1) 半砖 SlabBlock：`flag = face==DOWN || (face!=UP && 点击点y-方块底 > 0.5)`
            //   ⚠ 侧面点击原版看**点击点在方块内的 y**，本方法拿不到 ⇒ 侧面按 BOTTOM 近似。
            if (name.endsWith("_slab") && BlockStateHelper.getProp(stateId, "type") != null) {
                stateId = BlockStateHelper.withProp(stateId, "type", face == 0 ? "top" : "bottom");
            }
            // (D2) 门/栅栏门/床/可可豆：`facing = getHorizontalDirection()`（**不反向**）
            //   原版实现类：DoorBlock / FenceGateBlock / BedBlock / CocoaBlock
            //   ⚠ 门的 hinge 看点击点 x 的左右半，本方法拿不到点击点 ⇒ 保持默认。
            if (name.endsWith("_door") || name.endsWith("_fence_gate")
                    || name.endsWith("_bed") || name.equals("cocoa")) {
                stateId = BlockStateHelper.withProp(stateId, "facing", facing);
            }
            // (D3) 铁砧 AnvilBlock：`getHorizontalDirection().getOpposite()`
            if (name.equals("anvil") || name.equals("chipped_anvil") || name.equals("damaged_anvil")) {
                stateId = BlockStateHelper.withProp(stateId, "facing", oppositeFacing(facing));
            }
        }

        // ══════════════════════════════════════════════════════════════════════
        // #35 铁轨: 朝向在放置处(use_item_on)用目标坐标自动连接; 此处仅确保默认值。
        if (name.equals("rail") || name.equals("powered_rail") || name.equals("activator_rail")
                || name.equals("detector_rail")) {
            String shape = BlockStateHelper.getProp(stateId, "shape");
            if (shape != null && (shape.equals("north_south") || shape.equals("east_west"))) {
                String f2 = BlockStateHelper.horizontalFacing(this.yaw);
                stateId = BlockStateHelper.withProp(stateId, "shape",
                    (f2.equals("north") || f2.equals("south")) ? "north_south" : "east_west");
            }
        }
        // 【新增】活塞/发射器/投掷器/漏斗朝向
        if (name.equals("piston") || name.equals("sticky_piston")
                || name.equals("dispenser") || name.equals("dropper") || name.equals("hopper")) {
            String pf;
            if (face == 0) pf = "down";
            else if (face == 1) pf = "up";
            else pf = facing;
            stateId = BlockStateHelper.withProp(stateId, "facing", pf);
        }
        // #34 熔炉/高炉/烟熏炉: 开口朝玩家(原版 FACING = 玩家视线反向)。
        if (name.equals("furnace") || name.equals("blast_furnace") || name.equals("smoker")) {
            String pOpp = BlockStateHelper.horizontalFacing(this.yaw);
            pOpp = switch (pOpp) { // 反向
                case "north" -> "south"; case "south" -> "north";
                case "east" -> "west"; case "west" -> "east";
                default -> pOpp;
            };
            stateId = BlockStateHelper.withProp(stateId, "facing", pOpp);
        }
        // Logger 之类"轴向方块"(axis): 原版 RotatedPillarBlock.getStateForPlacement
        //   = defaultBlockState().setValue(AXIS, ctx.getClickedFace().getAxis())。
        // ★【#4 修复】旧实现 (a) 把 carved_pumpkin / jack_o_lantern 错归到 axis 组
        //   —— 它们其实只有 `facing`（原版 CarvedPumpkinBlock: FACING = 水平朝向反向），
        //   于是 `withProp(stateId,"axis",…)` 对无 axis 属性的方块是**静默 no-op** ⇒ 南瓜永远默认朝向；
        //   (b) 漏了 `_wood`/`_hyphae`/`_stem`/`*_chain`/`basalt`/`deepslate`/`*_froglight` 等一大票
        //   同样是 RotatedPillarBlock 的方块 ⇒ 放下后 axis 恒为默认 y（立着放不出横柱）。
        //   轴向取值改为直接由**被点击面**决定（与旧实现等价但更贴原版，见下）。
        if (name.endsWith("_log") || name.endsWith("_wood") || name.endsWith("_hyphae")
                || name.endsWith("_stem") || name.endsWith("_chain")
                || name.endsWith("bamboo_block") || name.endsWith("_froglight")
                || name.equals("hay_block") || name.equals("bone_block")
                || name.equals("pumpkin") || name.equals("melon")
                || name.equals("basalt") || name.equals("polished_basalt")
                || name.equals("deepslate") || name.equals("infested_deepslate")
                || name.equals("muddy_mangrove_roots") || name.equals("creaking_heart")
                || name.equals("quartz_pillar") || name.equals("purpur_pillar")) {
            // face: 0=down 1=up 2=north 3=south 4=west 5=east → 被点击面的轴向
            String ax = (face == 0 || face == 1) ? "y" : (face == 2 || face == 3) ? "z" : "x";
            if (BlockStateHelper.getProp(stateId, "axis") != null) {
                stateId = BlockStateHelper.withProp(stateId, "axis", ax);
            }
        } else if (name.equals("brewing_stand") || name.equals("barrel")
                || name.equals("crafting_table") || name.equals("fletching_table")
                || name.equals("cartography_table") || name.equals("smithing_table")
                || name.equals("loom") || name.equals("grindstone")) {
            // 水平朝向方块: 按 face 决定水平 facing (点击侧面用对应朝向, 顶/底用玩家朝向)。
            String pf;
            if (face == 2) pf = "north";
            else if (face == 3) pf = "south";
            else if (face == 4) pf = "west";
            else if (face == 5) pf = "east";
            else pf = facing;
            if (BlockStateHelper.getProp(stateId, "facing") != null) {
                stateId = BlockStateHelper.withProp(stateId, "facing", pf);
            }
        } else if (name.equals("comparator") || name.equals("repeater")) {
            // ★★★【#59】原版 `DiodeBlock.getStateForPlacement` = `getHorizontalDirection().getOpposite()`
            //   ⇒ 存的 `facing` 是**输入侧**（朝玩家），信号朝 opposite(facing) 流。
            //   项目此前直接存视线方向（= 原版的 opposite）⇒ 信号方向碰巧对，但客户端按原版语义
            //   渲染时箭头/模型朝反，且任何按原版 facing 写的逻辑都会差 180°。
            stateId = BlockStateHelper.withProp(stateId, "facing", oppositeFacing(facing));
        } else if (name.equals("observer")) {
            // 原版: 观察者支持垂直放置 (facing=up/down)。
            String pf;
            if (face == 0) pf = "up";        // 点击下表面 → 观察者朝上
            else if (face == 1) pf = "down"; // 点击上表面 → 观察者朝下
            else pf = facing;
            stateId = BlockStateHelper.withProp(stateId, "facing", pf);
        }
        // Bug32: 墙面挂件(墙牌/墙旗/墙头)朝向 = 被点击面
        if (name.endsWith("_wall_sign") || name.endsWith("_wall_hanging_sign")
                || name.endsWith("_wall_banner") || name.endsWith("_wall_head")
                || name.endsWith("_wall_skull") || name.equals("ladder")) {
            stateId = BlockStateHelper.withProp(stateId, "facing",
                face == 2 ? "north" : face == 3 ? "south" : face == 4 ? "west" : face == 5 ? "east" : facing);
        }
        // Bug32: 立式告示牌/旗帜/头颅 rotation(0-15) 按玩家视线取 16 分度
        if (BlockStateHelper.getProp(stateId, "rotation") != null
                && !name.contains("wall")) {
            int rot = (int) Math.floor((this.yaw * 16.0 / 360.0) + 0.5) & 15;
            stateId = BlockStateHelper.withProp(stateId, "rotation", String.valueOf(rot));
        }
        // Bug32: 活板门 facing+half(点击底面=贴天花板 top)
        if (name.endsWith("_trapdoor")) {
            String tf = face == 2 ? "north" : face == 3 ? "south" : face == 4 ? "west" : face == 5 ? "east" : facing;
            stateId = BlockStateHelper.withProp(stateId, "facing", tf);
            String half = face == 0 ? "top" : "bottom";
            if (BlockStateHelper.getProp(stateId, "half") != null) {
                stateId = BlockStateHelper.withProp(stateId, "half", half);
            }
        }
        // Bug32: 箱子类/讲台/营火 朝向 = 玩家视线反向(开口朝玩家, 原版 horizontalDirection.getOpposite)
        if (name.equals("chest") || name.equals("trapped_chest") || name.equals("ender_chest")
                || name.equals("lectern") || name.equals("campfire") || name.equals("soul_campfire")) {
            String pOpp = switch (facing) {
                case "north" -> "south"; case "south" -> "north";
                case "east" -> "west"; case "west" -> "east";
                default -> facing;
            };
            if (BlockStateHelper.getProp(stateId, "facing") != null) {
                stateId = BlockStateHelper.withProp(stateId, "facing", pOpp);
            }
        }
        // Bug32: 铁砧朝向 = 玩家水平朝向
        if (name.endsWith("_anvil") && BlockStateHelper.getProp(stateId, "facing") != null) {
            stateId = BlockStateHelper.withProp(stateId, "facing", facing);
        }
        // Bug32: 末地烛/避雷针 全向 facing(曾错误地归入 axis 组)
        // ★【#4 修复】1.21 起避雷针有氧化/打蜡变体 (exposed_/weathered_/oxidized_/waxed_*_lightning_rod),
        //   旧实现只匹配裸名 `lightning_rod` ⇒ 变体放下后 facing 恒为默认 up。
        if (name.equals("end_rod") || name.endsWith("lightning_rod") || name.equals("rod")) {
            String rf = face == 1 ? "up" : face == 0 ? "down"
                : face == 2 ? "north" : face == 3 ? "south" : face == 4 ? "west" : "east";
            stateId = BlockStateHelper.withProp(stateId, "facing", rf);
        }
        // Bug32: 灯笼 hanging 属性(点方块底面=挂式)
        if (name.equals("lantern") || name.equals("soul_lantern")) {
            if (BlockStateHelper.getProp(stateId, "hanging") != null) {
                stateId = BlockStateHelper.withProp(stateId, "hanging", face == 0 ? "true" : "false");
            }
        }
        // ══════════════════════════════════════════════════════════════════════
        // #4 修复：补全「部分红石方块和功能方块摆放无朝向」
        //
        // 语义一律对照反编译原版 `BlockBehaviour.getStateForPlacement(BlockPlaceContext)`：
        //   dpu.g()     = getHorizontalDirection()              (玩家水平朝向)
        //   dpu.g().g() = getHorizontalDirection().getOpposite()
        //   dpu.k()     = getClickedFace()
        // 每个方块都给出了它的原版实现类与混淆名，便于复核。
        // ══════════════════════════════════════════════════════════════════════
        boolean hasFacing = BlockStateHelper.getProp(stateId, "facing") != null;

        // (A) 水平朝向 = 玩家水平朝向的**反向**
        //   StonecutterBlock(`eic`) / ChiseledBookShelfBlock(`eav`) / BeehiveBlock(`dzk`) /
        //   VaultBlock(`ejf`) / GlazedTerracottaBlock(`edf`) / EndPortalFrameBlock(`eck`) /
        //   ShelfBlock(`ehb`) / CarvedPumpkinBlock(`eam`) / CopperGolemStatueBlock(`ebh`) /
        //   CopperChestBlock(`ebg`, 继承 ChestBlock)
        if (name.equals("stonecutter") || name.equals("chiseled_bookshelf")
                || name.equals("bee_nest") || name.equals("beehive")
                || name.equals("vault") || name.equals("end_portal_frame")
                || name.equals("carved_pumpkin") || name.equals("jack_o_lantern")
                || name.endsWith("_glazed_terracotta") || name.endsWith("_shelf")
                || name.endsWith("copper_chest") || name.endsWith("copper_golem_statue")) {
            if (hasFacing) stateId = BlockStateHelper.withProp(stateId, "facing", oppositeFacing(facing));
        }

        // (B) 水平朝向 = 玩家水平朝向（**不反向**）
        //   DecoratedPotBlock(`ebt`: `this.m().b(c, $$0.g())`) /
        //   CalibratedSculkSensorBlock(`eaf`: `super.a($$0).b(b, $$0.g())`) /
        //   FlowerBedBlock(`ecx`: pink_petals / wildflowers / leaf_litter → `getHorizontalDirection()`)
        if (name.equals("decorated_pot") || name.equals("calibrated_sculk_sensor")
                || name.equals("pink_petals") || name.equals("wildflowers")
                || name.equals("leaf_litter")) {
            if (hasFacing) stateId = BlockStateHelper.withProp(stateId, "facing", facing);
        }

        // (C) 朝向 = **被点击面**（原版 `ctx.getClickedFace()`）
        //   ShulkerBoxBlock(`ehd`: `this.m().b(c, $$0.k())`) /
        //   LightningRodBlock(`een`: `.b(a, $$0.k())`，含氧化/打蜡变体) /
        //   AmethystClusterBlock(`dyp`: `.b(d, $$0.k())`，含 *_amethyst_bud) /
        //   BaseCoralWallFanBlock(`dzb`: 扫描最近朝向找有支撑的面 ≈ 点击面) /
        //   TripWireHookBlock(`eja`: 扫描最近朝向找有支撑的面)
        if (name.endsWith("_shulker_box") || name.equals("shulker_box")
                || name.equals("amethyst_cluster") || name.endsWith("_amethyst_bud")
                || name.endsWith("_coral_wall_fan") || name.equals("tripwire_hook")) {
            if (hasFacing) stateId = BlockStateHelper.withProp(stateId, "facing", faceName(face));
        }

        // (D) 钟（BellBlock `dzm`）：
        //   attachment：点击底面→ceiling，点击顶面→floor，其余→single_wall（墙面）；
        //   facing：点顶/底面→`$$0.g()`（玩家水平朝向）；点侧面→`$$0.k().g()`（点击面**反方向**，
        //           钟的 facing 指向墙内）—— 见下方 2026-10-29 的修正说明。
        if (name.equals("bell")) {
            if (BlockStateHelper.getProp(stateId, "attachment") != null) {
                stateId = BlockStateHelper.withProp(stateId, "attachment",
                    face == 0 ? "ceiling" : face == 1 ? "floor" : "single_wall");
            }
            if (hasFacing) {
                // ★★★【2026-10-29 修正】原版 `BellBlock.getStateForPlacement`（`dzm`）：
                //   点顶/底面 → `facing = getHorizontalDirection()`（玩家水平朝向）；
                //   点**侧面** → `facing = clickedFace.getOpposite()` —— 钟的 facing 指向**墙内**
                //   （与墙火把/告示牌相反）⇒ 支撑在 `facing` 方向。
                //   旧实现一律用玩家水平朝向 ⇒ 墙面钟的支撑方向算错，配合逐方块支撑表时被拒放。
                stateId = BlockStateHelper.withProp(stateId, "facing",
                    (face == 0 || face == 1) ? facing : oppositeFacing(faceName(face)));
            }
        }

        // (E) 合成器（CrafterBlock `ebm` + CrafterOrientation `jb`）：
        //   direction = ctx.getNearestLookingDirection().getOpposite()   ← ★ 是**玩家视线主轴**，不是点击面！
        //   facing'   = direction==DOWN ? 玩家水平反向 : direction==UP ? 玩家水平 : UP；
        //   orientation = CrafterOrientation(direction, facing')。
        //   取值枚举（`jb` 逐项核对）：down_east/down_north/down_south/down_west /
        //   up_east/up_north/up_south/up_west / west_up/east_up/north_up/south_up。
        //   ★ 方法名务必按映射表核对：`dpw.d()` = getNearestLookingDirection（**不是** getClickedFace，
        //     后者是 `dpw.k()`）；早期按"点击面"实现会得到相反/错位的 orientation。
        if (name.equals("crafter") && BlockStateHelper.getProp(stateId, "orientation") != null) {
            String dirOpp = oppositeFull(nearestLookingDirection());   // getNearestLookingDirection().getOpposite()
            String ori;
            if (dirOpp.equals("down"))      ori = "down_" + oppositeFacing(facing);
            else if (dirOpp.equals("up"))   ori = "up_" + facing;
            else                            ori = dirOpp + "_up";
            stateId = BlockStateHelper.withProp(stateId, "orientation", ori);
        }

        return stateId;
    }

    /**
     * 对齐原版 {@code Direction.orderedByNearest(Entity)[0]}（混淆名 {@code iz.a(cgk)}）——
     * 玩家**视线主轴**方向。
     * <pre>
     * float f1 = entity.getViewXRot(1) * DEG2RAD;   // ★ Entity.getViewXRot -> i  (俯仰)
     * float f2 = -entity.getViewYRot(1) * DEG2RAD;  // ★ Entity.getViewYRot -> j  (偏航)
     * s1=sin(f1) c1=cos(f1) ; s2=sin(f2) c2=cos(f2)
     * b7=(s2>0)  b8=(s1<0)  b9=(c2>0)
     * v10=|s2| v11=|s1| v12=|c2| ; v13=v10*c1 ; v14=v12*c1
     * d15 = b7?EAST:WEST ; d16 = b8?UP:DOWN ; d17 = b9?SOUTH:NORTH
     * if (v10>v12) { if (v11>v13) [0]=d16; if (v14>v11) [0]=d15; else [0]=d15; }
     * else { if (v11>v14) [0]=d16; if (v13>v11) [0]=d17; else [0]=d17; }
     * </pre>
     * ★ 映射表务必核对：`getViewXRot`(俯仰) → {@code i}、`getViewYRot`(偏航) → {@code j}。
     *   两者写反时"水平注视"仍能碰对，但俯仰/偏航非零时结论全错（本项目曾踩）。
     * <p>项目 `pitch` 直接来自客户端移动包（原版约定：正值 = 向下看），可直接代入。
     */
    private String nearestLookingDirection() {
        final float r = (float) (Math.PI / 180.0);
        float pitchR = this.pitch * r;
        float yawR = -this.yaw * r;
        float s1 = (float) Math.sin(pitchR), c1 = (float) Math.cos(pitchR);
        float s2 = (float) Math.sin(yawR), c2 = (float) Math.cos(yawR);
        boolean b7 = s2 > 0f;      // sin(-yaw) > 0
        boolean b8 = s1 < 0f;      // sin(pitch) < 0 ⇒ 向上看
        boolean b9 = c2 > 0f;      // cos(-yaw) > 0
        float v10 = b7 ? s2 : -s2;      // |sin(yaw)|
        float v11 = b8 ? -s1 : s1;      // |sin(pitch)|
        float v12 = b9 ? c2 : -c2;      // |cos(yaw)|
        float v13 = v10 * c1;           // |sin(yaw)| * cos(pitch)
        float v14 = v12 * c1;           // |cos(yaw)| * cos(pitch)
        String d15 = b7 ? "east" : "west";
        String d16 = b8 ? "up" : "down";
        String d17 = b9 ? "south" : "north";
        if (v10 > v12) {
            if (v11 > v13) return d16;
            if (v14 > v11) return d15;
            return d15;
        }
        if (v11 > v14) return d16;
        if (v13 > v11) return d17;
        return d17;
    }

    /** face 枚举(0=down 1=up 2=north 3=south 4=west 5=east) → 方向名。 */
    private static String faceName(int face) {
        return switch (face) {
            case 0 -> "down"; case 1 -> "up"; case 2 -> "north";
            case 3 -> "south"; case 4 -> "west"; default -> "east";
        };
    }

    /** 水平方向取反（up/down 原样返回）。 */
    private static String oppositeFacing(String d) {
        return switch (d) {
            case "north" -> "south"; case "south" -> "north";
            case "east" -> "west"; case "west" -> "east";
            default -> d;
        };
    }

    /** 六方向取反（对齐 Direction.getOpposite()）。 */
    private static String oppositeFull(String d) {
        return switch (d) {
            case "north" -> "south"; case "south" -> "north";
            case "east" -> "west"; case "west" -> "east";
            case "up" -> "down"; case "down" -> "up";
            default -> d;
        };
    }

    /** #35 铁轨自动连接: 检查目标位置 4 方向相邻铁轨, 返回连接 shape。
     *  原版 RailState.updateDir 自动连线: 直线/弯道。返回 null 表示无相邻铁轨(用玩家朝向)。
     */
    /** Bug23: 铁轨放置自适应朝向。检测四方向同层/上一层/下一层的相邻铁轨:
     *  相邻轨在本侧上一层 -> 该方向爬升(ascending_X); 弯角形状仅普通铁轨(canCurve)允许。 */
    private String autoRailShape(int x, int y, int z, boolean canCurve) {
        // 返回值: 0=无, 1=同层, +2=上一层(爬升), -3=下一层(下降)
        int n = railSideOffset(x, y, z - 1);
        int s = railSideOffset(x, y, z + 1);
        int w = railSideOffset(x - 1, y, z);
        int e = railSideOffset(x + 1, y, z);
        boolean north = n != 0, south = s != 0, west = w != 0, east = e != 0;
        if (!north && !south && !west && !east) return null;

        // 爬升: 本侧相邻轨在上一层 -> ascending_该方向; 或本侧在下一层且对侧有轨 -> 对侧爬升
        if (n == 2) return "ascending_north";
        if (s == 2) return "ascending_south";
        if (e == 2) return "ascending_east";
        if (w == 2) return "ascending_west";
        if (s == -3 && n != 0) return "ascending_north";
        if (n == -3 && s != 0) return "ascending_south";
        if (w == -3 && e != 0) return "ascending_east";
        if (e == -3 && w != 0) return "ascending_west";

        boolean ns = north || south;
        boolean ew = east || west;
        if (ns && ew) {
            if (canCurve) {
                String a = n != 0 ? "north" : "south";
                String b = e != 0 ? "east" : "west";
                return a + "_" + b;
            }
            return "north_south";
        }
        if (ns) return "north_south";
        if (ew) return "east_west";
        return null;
    }

    /** 检测 (x,y,z) 一格的相邻铁轨: 0=无 1=同层 2=上一层 -3=下一层 */
    private int railSideOffset(int x, int y, int z) {
        if (isRailAt(x, y, z)) return 1;
        if (isRailAt(x, y + 1, z)) return 2;
        if (isRailAt(x, y - 1, z)) return -3;
        return 0;
    }

    private boolean isRailAt(int x, int y, int z) {
        String n = BlockStateHelper.getName(WorldManager.getBlockState(this.currentDim, x, y, z));
        return n != null && (n.equals("rail") || n.equals("powered_rail")
            || n.equals("activator_rail") || n.equals("detector_rail"));
    }

    /** 放置带方块实体的方块时创建初始 BE NBT, 保证重启/区块重载后数据不丢。 */
    private void createInitialBlockEntity(int x, int y, int z, String blockName) {
        org.cloudburstmc.nbt.NbtMapBuilder b = null;
        if (blockName.endsWith("_sign") || blockName.endsWith("_wall_sign")
                || blockName.equals("sign") || blockName.equals("wall_sign")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:" + blockName);
            // 原版 SignBlockEntity: front_text/back_text 各含 messages(4 行 JSON 文本)/color/has_glowing_text。
            // #10 修复: 空行必须是空字符串("")而非 {"text":""}, 否则未写字的一面显示字面 {"text":""}。
            for (String side : new String[]{"front_text", "back_text"}) {
                org.cloudburstmc.nbt.NbtMapBuilder tb = org.cloudburstmc.nbt.NbtMap.builder();
                tb.putList("messages", org.cloudburstmc.nbt.NbtType.STRING,
                    java.util.List.of("", "", "", ""));
                tb.putString("color", "black");
                tb.putBoolean("has_glowing_text", false);
                b.put(side, tb.build());
            }
        } else if (blockName.equals("spawner") || blockName.equals("mob_spawner")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:mob_spawner");
            b.putShort("Delay", (short) 20);
            b.putShort("MinSpawnDelay", (short) 200);
            b.putShort("MaxSpawnDelay", (short) 800);
            b.putShort("SpawnCount", (short) 4);
            b.putShort("MaxNearbyEntities", (short) 6);
            b.putShort("RequiredPlayerRange", (short) 16);
            b.putShort("SpawnRange", (short) 4);
        } else if (blockName.equals("beacon")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:beacon");
            b.putInt("Levels", 0);
            b.putInt("Primary", -1);
            b.putInt("Secondary", -1);
        } else if (blockName.equals("campfire") || blockName.equals("soul_campfire")) {
            // 营火 BE(食物槽)由 ContainerStore 管理, 这里仅建空壳保证 id/坐标存在
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:" + blockName);
        } else if (blockName.equals("chest") || blockName.equals("trapped_chest")
                || blockName.equals("barrel") || blockName.endsWith("_shulker_box")) {
            // #13 修复: 箱子/木桶/潜影盒等容器方块放置时须创建 BE, 否则重进游戏后
            // 客户端无 BE 数据 -> 渲染成透明(曾只覆盖 sign/spawner/beacon/campfire)。
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:" + blockName);
            b.putByte("facing", (byte) 2);
            b.putInt("x", x); b.putInt("y", y); b.putInt("z", z);
            org.cloudburstmc.nbt.NbtList items = new org.cloudburstmc.nbt.NbtList(org.cloudburstmc.nbt.NbtType.COMPOUND);
            b.put("Items", items);
        } else if (blockName.equals("furnace") || blockName.equals("blast_furnace") || blockName.equals("smoker")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:" + blockName);
            b.putShort("lit_time", (short) 0);
            b.putShort("lit_total_time", (short) 0);
            b.putShort("cooking_time", (short) 0);
            b.putShort("cooking_total_time", (short) 200);
        } else if (blockName.equals("hopper")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:hopper");
            b.putByte("facing", (byte) 0);
            b.putInt("TransferCooldown", 0);
        } else if (blockName.equals("brewing_stand")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:brewing_stand");
            b.putByte("HasBottle0", (byte) 0);
            b.putByte("HasBottle1", (byte) 0);
            b.putByte("HasBottle2", (byte) 0);
            b.putInt("BrewTime", 0);
            b.putShort("Fuel", (short) 0);
        } else if (blockName.equals("dispenser") || blockName.equals("dropper")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:" + blockName);
            b.putByte("facing", (byte) 3);
            org.cloudburstmc.nbt.NbtList ditem = new org.cloudburstmc.nbt.NbtList(org.cloudburstmc.nbt.NbtType.COMPOUND);
            b.put("Items", ditem);
        } else if (blockName.equals("jukebox")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:jukebox");
        } else if (blockName.equals("enchanting_table")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:enchanting_table");
        } else if (blockName.equals("grindstone") || blockName.equals("stonecutter")
                || blockName.equals("smithing_table") || blockName.equals("cartography_table")
                || blockName.equals("loom")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:" + blockName);
        } else if (blockName.equals("ender_chest")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:ender_chest");
            b.putByte("facing", (byte) 2);
        } else if (blockName.endsWith("_bed")) {
            // Bug9: 床/旗帜/头颅等 BE 渲染方块必须建壳 BE, 否则客户端 BlockEntityRenderer
            // 无数据可渲染 -> 整块透明。
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:bed");
        } else if (blockName.endsWith("_banner") || blockName.endsWith("_wall_banner")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:banner");
        } else if (blockName.endsWith("_skull") || blockName.endsWith("_head")
                || blockName.endsWith("_wall_head")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:skull");
        } else if (blockName.endsWith("_hanging_sign") || blockName.endsWith("_wall_hanging_sign")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:hanging_sign");
            for (String side : new String[]{"front_text", "back_text"}) {
                org.cloudburstmc.nbt.NbtMapBuilder tb = org.cloudburstmc.nbt.NbtMap.builder();
                tb.putList("messages", org.cloudburstmc.nbt.NbtType.STRING,
                    java.util.List.of("", "", "", ""));
                tb.putString("color", "black");
                tb.putBoolean("has_glowing_text", false);
                b.put(side, tb.build());
            }
        } else if (blockName.equals("lectern")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:lectern");
        } else if (blockName.equals("bell")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:bell");
        } else if (blockName.equals("comparator")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:comparator");
        } else if (blockName.equals("daylight_detector")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:daylight_detector");
        } else if (blockName.equals("conduit")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:conduit");
        } else if (blockName.equals("decorated_pot")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:decorated_pot");
        } else if (blockName.equals("chiseled_bookshelf")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:chiseled_bookshelf");
        } else if (blockName.equals("crafter")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:crafter");
        } else if (blockName.equals("trial_spawner")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:trial_spawner");
        } else if (blockName.equals("vault")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:vault");
        } else if (blockName.equals("beehive") || blockName.equals("bee_nest")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:beehive");
        } else if (blockName.equals("suspicious_sand") || blockName.equals("suspicious_gravel")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:brushable_block");
        } else if (blockName.equals("sculk_sensor") || blockName.equals("calibrated_sculk_sensor")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:" + blockName);
        } else if (blockName.equals("sculk_shrieker") || blockName.equals("sculk_catalyst")
                || blockName.equals("creaking_heart")
                || blockName.equals("end_portal") || blockName.equals("end_gateway")) {
            b = org.cloudburstmc.nbt.NbtMap.builder();
            b.putString("id", "minecraft:" + blockName);
        }
        if (b == null) return;
        if (!b.containsKey("x")) b.putInt("x", x);
        if (!b.containsKey("y")) b.putInt("y", y);
        if (!b.containsKey("z")) b.putInt("z", z);
        Chunk chunk = WorldManager.getChunk(this.currentDim, x >> 4, z >> 4);
        if (chunk != null) {
            chunk.setBlockEntity(x & 15, y, z & 15, b.build());
        }
    }

    /** 把告示牌编辑后的 4 行文本写回区块 BE, 并广播给附近玩家(原版用 block_entity_data 包刷新)。 */
    private void updateSignText(int x, int y, int z, boolean isFront, java.util.List<String> lines) {
        Chunk chunk = WorldManager.getChunk(this.currentDim, x >> 4, z >> 4);
        if (chunk == null) return;
        org.cloudburstmc.nbt.NbtMap be = chunk.getBlockEntity(x & 15, y, z & 15);
        org.cloudburstmc.nbt.NbtMapBuilder b = org.cloudburstmc.nbt.NbtMap.builder();
        if (be != null) {
            for (String k : be.keySet()) b.put(k, be.get(k));
        } else {
            int st = WorldManager.getBlockState(this.currentDim, x, y, z);
            String sn = BlockStateHelper.getName(st);
            b.putString("id", "minecraft:" + (sn == null ? "oak_sign" : sn));
            b.putInt("x", x); b.putInt("y", y); b.putInt("z", z);
        }
        // 原版: 每行文本需包装为 {"text": "..."} 的 JSON Component, 客户端回传已是该格式。
        // #10 修复: 空行必须原样保存客户端回传的空字符串(""), 原版空行 = Component.empty()
        // 的 JSON 序列化即空串; 曾把空行改写为 {"text":""} -> 客户端把该字面量当文本渲染,
        // 告示牌上显示出 {"text":""} 字样而非空行。
        java.util.List<String> safe = new java.util.ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            safe.add(i < lines.size() ? lines.get(i) : "");
        }
        String side = isFront ? "front_text" : "back_text";
        org.cloudburstmc.nbt.NbtMapBuilder tb = org.cloudburstmc.nbt.NbtMap.builder();
        tb.putList("messages", org.cloudburstmc.nbt.NbtType.STRING, safe);
        tb.putString("color", "black");
        tb.putBoolean("has_glowing_text", false);
        b.put(side, tb.build());
        // Bug7 修复: 另一侧缺失时补默认空文本。旧存档/旧版本创建的告示牌 BE 只有
        // 单侧(或 legacy Text1-4 字段), 1.20+ 渲染器只认 front_text/back_text ->
        // 重进后"只有最后编辑的一面有字"。
        String otherSide = isFront ? "back_text" : "front_text";
        if (!b.containsKey(otherSide)) {
            b.put(otherSide, org.cloudburstmc.nbt.NbtMap.builder()
                .putList("messages", org.cloudburstmc.nbt.NbtType.STRING, java.util.List.of("", "", "", ""))
                .putString("color", "black")
                .putBoolean("has_glowing_text", false)
                .build());
        }
        org.cloudburstmc.nbt.NbtMap updated = b.build();
        chunk.setBlockEntity(x & 15, y, z & 15, updated);
        // 广播 block_update(0x09 block_entity_data) 让附近客户端刷新告示牌渲染
        int state = WorldManager.getBlockState(this.currentDim, x, y, z);
        broadcastBlockEntityData(x, y, z, state, updated);
    }

    /** 向附近玩家广播方块实体数据(0x09 block_entity_data: pos + typeId + data NBT)。 */
    private void broadcastBlockEntityData(int x, int y, int z, int state, org.cloudburstmc.nbt.NbtMap be) {
        broadcastBlockEntity(this.currentDim, x, y, z, be);
    }

    /** 0x06 block_entity_data 广播(维度显式传入, 供 /data 等命令与控制台共用)。 */
    public static void broadcastBlockEntity(DimensionType dim, int x, int y, int z,
                                            org.cloudburstmc.nbt.NbtMap be) {
        String id = be.getString("id", "minecraft:chest");
        if (id.startsWith("minecraft:")) id = id.substring(10);
        int typeId = blockEntityTypeIdFor(id);
        org.cloudburstmc.nbt.NbtMapBuilder payload = org.cloudburstmc.nbt.NbtMap.builder();
        for (String key : be.keySet()) {
            if (key.equals("id") || key.equals("x") || key.equals("y") || key.equals("z")) continue;
            Object val = be.get(key);
            if (val instanceof String || val instanceof Integer || val instanceof Long
                || val instanceof Byte || val instanceof Short || val instanceof Float
                || val instanceof Double || val instanceof org.cloudburstmc.nbt.NbtMap
                || val instanceof org.cloudburstmc.nbt.NbtList
                || val instanceof int[] || val instanceof long[] || val instanceof byte[]) {
                payload.put(key, val);
            }
        }
        final int fType = typeId;
        final org.cloudburstmc.nbt.NbtMap fPayload = payload.build();
        for (NetworkHandler p : players.values()) {
            if (p.ctx == null || !p.ctx.channel().isActive()) continue;
            if (p.currentDim != dim) continue;
            int dx = (int) p.x - x, dz = (int) p.z - z;
            if (dx * dx + dz * dz > 16384) continue;
            p.sendPacket(p.ctx, 0x06, pb -> {
                pb.writePosition(x, y, z);
                pb.writeVarInt(fType);
                pb.writeAnonymousNbt(fPayload);
            });
        }
    }

    private static int blockEntityTypeIdFor(String name) {
        return com.CharunCore.server.utils.RegistryHelper.blockEntityTypeId(name);
    }

    // ── 问题 3：床放置（foot + head）────────────────────
    private void placeBed(int fx, int fy, int fz, String bedName, String facing) {
        int[] off = BlockStateHelper.facingOffset(facing);
        int hx = fx + off[0], hz = fz + off[1];

        java.util.Map<String,String> footProps = new java.util.LinkedHashMap<>();
        footProps.put("facing", facing); footProps.put("occupied", "false"); footProps.put("part", "foot");
        int footState = BlockStateHelper.getState(bedName, footProps);

        java.util.Map<String,String> headProps = new java.util.LinkedHashMap<>();
        headProps.put("facing", facing); headProps.put("occupied", "false"); headProps.put("part", "head");
        int headState = BlockStateHelper.getState(bedName, headProps);

        WorldManager.setBlock(this.currentDim,fx, fy, fz, footState);
        WorldManager.setBlock(this.currentDim,hx, fy, hz, headState);
        if (!LEGACY_BED_BE) {
            createInitialBlockEntity(fx, fy, fz, bedName);
            createInitialBlockEntity(hx, fy, hz, bedName);
        }
        broadcastBlockChange(this.currentDim, fx, fy, fz, footState);
        broadcastBlockChange(this.currentDim, hx, fy, hz, headState);
    }

    // ── 门放置（下半 + 上半）────────────────────────────
    private void placeDoor(int x, int y, int z, String doorName, String facing) {
        java.util.Map<String,String> lower = new java.util.LinkedHashMap<>();
        lower.put("facing", facing); lower.put("half", "lower");
        lower.put("hinge", "left");  lower.put("open", "false"); lower.put("powered", "false");

        java.util.Map<String,String> upper = new java.util.LinkedHashMap<>(lower);
        upper.put("half", "upper");

        int lowerState = BlockStateHelper.getState(doorName, lower);
        int upperState = BlockStateHelper.getState(doorName, upper);

        WorldManager.setBlock(this.currentDim,x, y,   z, lowerState);
        WorldManager.setBlock(this.currentDim,x, y+1, z, upperState);
        broadcastBlockChange(this.currentDim, x, y,   z, lowerState);
        broadcastBlockChange(this.currentDim, x, y+1, z, upperState);
    }

    // ── 问题 5：方块交互处理 ────────────────────────────
    /**
     * 床交互：主世界白天只设置复活点；夜晚/雷雨时睡觉跳到清晨。
     * 下界/末地睡床会爆炸（原版行为）。
     */
    private void handleBedUse(int x, int y, int z) {
        // ── 非自然维度（下界/末地）：原版 BedBlock.useWithoutItem 会移除**两格**床并爆炸 ──
        if (currentDim != DimensionType.OVERWORLD) {
            int st0 = WorldManager.getBlockState(currentDim, x, y, z);
            int[] d0 = horizontalDelta(BlockStateHelper.getProp(st0, "facing"));
            boolean head = "head".equals(BlockStateHelper.getProp(st0, "part"));
            int ox = head ? x - d0[0] : x + d0[0];
            int oz = head ? z - d0[1] : z + d0[1];
            for (int[] c : new int[][]{{x, z}, {ox, oz}}) {
                int st = WorldManager.getBlockState(currentDim, c[0], y, c[1]);
                String n = BlockStateHelper.getName(st);
                if (n != null && n.endsWith("_bed")) {
                    WorldManager.setBlock(currentDim, c[0], y, c[1], 0);
                    broadcastBlockChange(currentDim, c[0], y, c[1], 0);
                }
            }
            ExplosionEngine.explode(
                    currentDim, x + 0.5, y + 0.5, z + 0.5, 5.0f, true);
            return;
        }

        if (sleeping) return;

        // ★ 归一化到床头（原版：PART != HEAD 时沿 FACING 走一格再重新取 state）
        int st = WorldManager.getBlockState(currentDim, x, y, z);
        if (!"head".equals(BlockStateHelper.getProp(st, "part"))) {
            int[] d = horizontalDelta(BlockStateHelper.getProp(st, "facing"));
            x += d[0];
            z += d[1];
            st = WorldManager.getBlockState(currentDim, x, y, z);
            String n2 = BlockStateHelper.getName(st);
            if (n2 == null || !n2.endsWith("_bed")) return;   // 半张床，吞掉
        }

        // ★★★【#165】距离判据按原版 `ServerPlayer.startSleepInBed`：
        //   `Math.abs(dx) <= 3 && Math.abs(dy) <= 2 && Math.abs(dz) <= 3`，
        //   且**床头/床尾任一**满足即可（`this.i(pos) || this.i(pos.above())` 那套）。
        //   旧实现用"半径 10 格的球" ⇒ 隔着两堵墙也能躺上去。
        if (!withinBedReach(x, y, z)) {
            sendActionBar("§c床太远了");
            return;
        }

        // ★★★【#165】原版 `b(pos, state)`：床的**两格都必须是床**（半张床 / 被堵住 ⇒ OBSTRUCTED）
        if (!isWholeBed(x, y, z)) {
            sendActionBar("这张床被挡住了");
            return;
        }

        // 设重生点（原版在 canSetSpawn 通过后无条件写重生点，与能否入睡无关）
        boolean firstTime = data.respawnY == Integer.MIN_VALUE
                || data.respawnX != x || data.respawnZ != z;
        data.respawnX = x;
        data.respawnY = y;
        data.respawnZ = z;
        data.respawnDimension = "minecraft:overworld";
        if (firstTime) sendActionBar("§7已设置重生点");

        if ("true".equals(BlockStateHelper.getProp(st, "occupied"))) {
            sendActionBar("这张床已被占用");
            return;
        }

        // ★★★【#165】原版 `canSleep` = 夜晚**或雷暴**（`level.isNight() || level.isThundering()`）。
        //   旧实现只判夜晚 ⇒ 白天雷暴时躺不上床。
        long t = Main.dayTime % 24000;
        boolean night = (t >= 12542 && t <= 23459) || Main.isThundering;
        if (!night) {
            sendActionBar("§c你只能在夜间或雷暴时睡觉");
            return;
        }

        if (!isBedSafe(x, y, z)) {
            sendActionBar("你现在不能休息, 周围有怪物在游荡");
            return;
        }

        var bedEvent = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerBedEnterEvent(this, x, y, z));
        if (bedEvent.isCancelled()) return;

        startSleeping(x, y, z);
        AdvancementManager.onSleepInBed(this);
        StatisticsManager.add(this, "custom", "sleep_in_bed", 1);
        broadcastActionBar(username + " 正在睡觉…");
        checkAllSleeping();
    }

    /** 【#165】原版入睡距离：|dx|≤3、|dy|≤2、|dz|≤3，床头/床尾任一满足。 */
    private boolean withinBedReach(int bx, int by, int bz) {
        int st = WorldManager.getBlockState(currentDim, bx, by, bz);
        int[] d = horizontalDelta(BlockStateHelper.getProp(st, "facing"));
        boolean head = "head".equals(BlockStateHelper.getProp(st, "part"));
        int fx = head ? bx - d[0] : bx;
        int fz = head ? bz - d[1] : bz;
        for (int[] c : new int[][]{{bx, bz}, {fx, fz}}) {
            if (Math.abs(this.x - (c[0] + 0.5)) <= 3.0
                && Math.abs(this.y - by) <= 2.0
                && Math.abs(this.z - (c[1] + 0.5)) <= 3.0) return true;
        }
        return false;
    }

    /**
     * 【#165】整张床存在：另一格必须是**同一张床的另一半**。
     * ★ 床是**水平**两格（沿 facing），不是上下两格 —— 第一版写成 `y±1` 直接导致
     *   所有"正常床"都被判成 OBSTRUCTED（用例 `bed` 立刻 4 项失败）。
     */
    private boolean isWholeBed(int bx, int by, int bz) {
        int st = WorldManager.getBlockState(currentDim, bx, by, bz);
        String n = BlockStateHelper.getName(st);
        if (n == null || !n.endsWith("_bed")) return false;
        int[] d = horizontalDelta(BlockStateHelper.getProp(st, "facing"));
        boolean head = "head".equals(BlockStateHelper.getProp(st, "part"));
        int ox = head ? bx - d[0] : bx + d[0];
        int oz = head ? bz - d[1] : bz + d[1];
        int st2 = WorldManager.getBlockState(currentDim, ox, by, oz);
        String n2 = BlockStateHelper.getName(st2);
        if (n2 == null || !n2.equals(n)) return false;
        // 两格的 part 必须互补（防两张床首尾相接被误判成一张）
        String p2 = BlockStateHelper.getProp(st2, "part");
        return p2 != null && !p2.equals(BlockStateHelper.getProp(st, "part"));
    }

    /** 水平朝向 → (dx, dz)。 */
    private static int[] horizontalDelta(String facing) {
        if (facing == null) return new int[]{0, 0};
        return switch (facing) {
            case "north" -> new int[]{0, -1};
            case "south" -> new int[]{0, 1};
            case "west" -> new int[]{-1, 0};
            case "east" -> new int[]{1, 0};
            default -> new int[]{0, 0};
        };
    }

    /**
     * 原版 {@code Player.startSleeping} + {@code ServerPlayer.startSleeping}：
     * pose=SLEEPING、位置对齐床头（y+0.6875）、床 occupied=true。
     */
    private void startSleeping(int bx, int by, int bz) {
        sleeping = true;
        sleepingPos = new int[]{bx, by, bz};
        sleepTicks = 0;
        this.x = bx + 0.5;
        this.y = by + 0.6875;
        this.z = bz + 0.5;
        // ★★★【躺下姿势歪 · 2026-10-19】客户端渲染"躺着"的朝向来自
        //   `Player.getBedOrientation()`（读**玩家所在方块**的 BedBlock.FACING）；
        //   读不到时退回玩家 yaw —— 而 yaw 是进床前的随机朝向，所以模型是歪的。
        //   这里把 yaw 对齐床的 facing（0=south/+Z, 90=west/-X, 180=north/-Z, -90=east/+X），
        //   即使客户端拿不到床方块，躺下方向也是正的。
        int bedState = WorldManager.getBlockState(currentDim, bx, by, bz);
        String bedFacing = BlockStateHelper.getProp(bedState, "facing");
        if (bedFacing != null) {
            this.yaw = switch (bedFacing) {
                case "south" -> 0f;
                case "west" -> 90f;
                case "north" -> 180f;
                case "east" -> -90f;
                default -> this.yaw;
            };
        }
        this.fallDistance = 0.0f;
        setBedOccupied(bx, by, bz, true);
        // 诊断（低频操作，保留）：确认 pose 包是否真的发出去了。
        // 客户端"没有起床按钮" ⇒ isSleeping() 为 false ⇒ pose 没到客户端，
        // 有了这行就能区分"没执行 startSleeping" 与"包发了但客户端不认"。
        System.out.println("[睡觉] " + username + " 入睡 pos=(" + bx + "," + by + "," + bz
            + ") pose=" + currentPose() + " 在线=" + players.size()
            + " 本人ctx=" + (ctx != null));
        // ★【#195】顺序很重要：先同步位置，再发 pose。
        //   客户端处理 `synchronize_player_position` 时会 `setPos` 并触发一次本地姿态重算
        //   （此刻它还不知道自己睡着了 ⇒ 算成 STANDING）。若 pose 先发，就被这次重算冲掉
        //   ⇒ 实机"点了床、人还是站着"。
        syncSelfPosition();
        broadcastPose();
    }

    /**
     * 原版 {@code Player.stopSleeping}：清 sleeping 状态、床 occupied=false、
     * pose 复位；若床已不存在则只清状态。
     */
    public void stopSleeping() {
        if (!sleeping) return;
        if (Boolean.getBoolean("charun.sleepDebug")) {
            StackTraceElement[] st = new Throwable().getStackTrace();
            System.out.println("[睡觉调试] " + username + " 被唤醒，调用点: "
                + (st.length > 1 ? st[1] : "?"));
        }
        sleeping = false;
        EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerBedLeaveEvent(this));
        if (sleepingPos != null) {
            setBedOccupied(sleepingPos[0], sleepingPos[1], sleepingPos[2], false);
            // 醒来站到床上方（原版是床脚侧面；这里取床中心上方，避免卡进床方块）
            this.x = sleepingPos[0] + 0.5;
            this.y = sleepingPos[1] + 0.6;
            this.z = sleepingPos[2] + 0.5;
            sleepingPos = null;
        }
        broadcastPose();
        syncSelfPosition();
    }

    private void setBedOccupied(int bx, int by, int bz, boolean occupied) {
        applyBedOccupied(bx, by, bz, occupied);
        // ★【#195】原版 `BedBlock.setOccupied` 会把**两半**都改（head + foot）；
        //   只改一半时客户端会画出"半张空床"，也是"床看着不对"的来源之一。
        int[][] nbs = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int[] d : nbs) {
            int st = WorldManager.getBlockState(currentDim, bx + d[0], by, bz + d[2]);
            String n = BlockStateHelper.getName(st);
            if (n != null && n.endsWith("_bed") && sameBed(st, WorldManager.getBlockState(currentDim, bx, by, bz))) {
                applyBedOccupied(bx + d[0], by, bz + d[2], occupied);
                return;
            }
        }
    }

    private void applyBedOccupied(int bx, int by, int bz, boolean occupied) {
        int st = WorldManager.getBlockState(currentDim, bx, by, bz);
        String n = BlockStateHelper.getName(st);
        if (n == null || !n.endsWith("_bed")) return;
        int ns = BlockStateHelper.withProp(st, "occupied", occupied ? "true" : "false");
        if (ns == st) return;
        WorldManager.setBlock(currentDim, bx, by, bz, ns);
        broadcastBlockChange(currentDim, bx, by, bz, ns);
    }

    /** 同一种床（同名方块）。 */
    private static boolean sameBed(int a, int b) {
        String na = BlockStateHelper.getName(a), nb = BlockStateHelper.getName(b);
        return na != null && na.equals(nb);
    }

    /** 把自身位置同步给客户端（0x46 synchronize_player_position）。 */
    private void syncSelfPosition() {
        if (ctx == null) return;
        final int tpId = ++this.teleportIdCounter;
        final double tx = this.x, ty = this.y, tz = this.z;
        markTeleportPending(tx, ty, tz);
        sendPlayerPositionPacket(ctx, tpId, tx, ty, tz);
    }

    /**
     * 睡觉中每 tick 检查（原版 {@code ServerLevel} 的睡眠维护）：
     * 床没了 / 天亮 / 附近有敌对生物 → 唤醒；然后判"全员入睡"。
     */
    private void tickSleeping() {
        if (sleepingPos == null) { stopSleeping(); return; }
        sleepTicks++;
        int bx = sleepingPos[0], by = sleepingPos[1], bz = sleepingPos[2];
        int st = WorldManager.getBlockState(currentDim, bx, by, bz);
        String n = BlockStateHelper.getName(st);
        if (n == null || !n.endsWith("_bed")) { stopSleeping(); return; }
        long t = Main.dayTime % 24000;
        if (t < 12542 || t > 23459) { stopSleeping(); return; }
        // ★★★【#100 修复】原版**只在入睡那一刻**查"周围有没有怪物"
        //   （`ServerPlayer.startSleepInBed` 的 NOT_SAFE 分支）。`ddm.tick()` 的字节码里
        //   **完全没有** `getEntities` / `AABB.inflate` 调用 ⇒ 睡着之后怪物靠近**不会**被叫醒。
        //   旧实现每 100 tick 复查一次 ⇒ 夜里刷出只僵尸就把玩家弹出床，与"完全不像原版"吻合。
        if (Boolean.getBoolean("charun.legacySleep")
                && clientTick % 100 == 0 && !isBedSafe(bx, by, bz)) {
            sendActionBar("你现在不能休息, 周围有怪物在游荡");
            stopSleeping();
            return;
        }
        checkAllSleeping();
    }

    /** 原版 {@code SleepStatus}：所有非旁观玩家都睡着才跳过夜晚（默认 100%）。 */
    private static void checkAllSleeping() {
        int need = 0, asleep = 0;
        for (NetworkHandler p : players.values()) {
            if ((p.ctx == null && !p.testPlayer) || p.isDead || p.gameMode == 3) continue;
            if (p.currentDim != DimensionType.OVERWORLD) continue;
            need++;
            if (p.sleeping) asleep++;
        }
        boolean all = need > 0 && asleep >= need;
        if (all) {
            // ★★ 还要"真的躺够 MIN_SLEEP_TICKS"：单人时若同 tick 就跳夜，
            //   客户端连一帧 pose=SLEEPING 都画不出来 —— 实机观感就是"点一下床天就亮了"。
            for (NetworkHandler p : players.values()) {
                if (p.sleeping && p.sleepTicks < MIN_SLEEP_TICKS) { all = false; break; }
            }
        }
        if (!all) { allSleepingLatched = false; return; }
        if (allSleepingLatched) return;      // 只在"翻转为全员入睡"那一刻跳一次
        allSleepingLatched = true;
        skipNight();
    }

    /** 跳过夜晚：dayTime 推到黎明、停雨、清失眠计时、全员起床。 */
    private static void skipNight() {
        Main.dayTime = 0;
        Main.clearWeatherForSleep();
        final long age = Main.worldAge;
        for (NetworkHandler p : players.values()) {
            // ★ 不能只按 ctx 过滤：测试假玩家 ctx==null 但也要起床/清 occupied
            if (p.ctx == null && !p.testPlayer) continue;
            // 0x6F(update_time) 字段顺序是 (gameTime, dayTime, tickDelta)：
            // 曾把 gameTime 也写成 0 -> 客户端世界年龄被重置, 进服后时间/年龄显示错乱。
            if (p.ctx != null) {
                p.sendPacket(p.ctx, 0x6F, pb -> {
                    pb.writeLong(age);
                    pb.writeLong(0);
                    pb.writeBoolean(true);
                });
            }
            p.data.ticksSinceRest = 0;   // 入睡清零失眠计时(幻翼不再来)
            if (p.sleeping) p.stopSleeping();
        }
        allSleepingLatched = false;
        broadcastSystemMessage("天亮了", "yellow");
    }

    /** 重生锚: 下界内右键设置复活点; 手持萤石充能(每块+1, 上限4); 主世界/末地右键爆炸。 */
    private void handleRespawnAnchorUse(int x, int y, int z) {
        int stateId = WorldManager.getBlockState(this.currentDim, x, y, z);
        String charges = BlockStateHelper.getProp(stateId, "charges");
        int c = charges == null ? 0 : Integer.parseInt(charges);

        if (this.currentDim != DimensionType.THE_NETHER) {
            // 在主世界/末地使用重生锚会爆炸(原版行为)
            WorldManager.setBlock(this.currentDim, x, y, z, 0);
            broadcastBlockChange(this.currentDim, x, y, z, 0);
            ExplosionEngine.explode(
                    this.currentDim, x + 0.5, y + 0.5, z + 0.5, 5.0f, true);
            return;
        }

        int held = data.inventoryIds[36 + heldItemSlot];
        String heldName = BlockManager.itemIdToName(held);
        if ("glowstone".equals(heldName)) {
            if (c < 4) {
                int ns = BlockStateHelper.withProp(stateId, "charges", String.valueOf(c + 1));
                WorldManager.setBlock(this.currentDim, x, y, z, ns);
                broadcastBlockChange(this.currentDim, x, y, z, ns);
                if (gameMode == 0) {
                    data.inventoryCounts[36 + heldItemSlot]--;
                    if (data.inventoryCounts[36 + heldItemSlot] <= 0) {
                        data.inventoryIds[36 + heldItemSlot] = 0;
                        data.inventoryCounts[36 + heldItemSlot] = 0;
                    }
                    sendInventoryUpdate();
                }
            }
            return;
        }

        if (c <= 0) { sendFeedback("§c重生锚没有能量", "white"); return; }
        data.respawnX = x; data.respawnY = y; data.respawnZ = z;
        data.respawnDimension = "minecraft:the_nether";
        sendFeedback("§7已设置重生点(重生锚)", "white");
    }

    /** 床附近 8 格内是否有敌对生物。 */
    private boolean isBedSafe(int x, int y, int z) {
        for (Entity e :
                EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity m)) continue;
            if (m.dim != currentDim || !m.isHostile()) continue;
            // 原版：`AABB(pos).inflate(8.0, 5.0, 8.0)`（不是球）
            if (Math.abs(m.x - (x + 0.5)) <= 8.0
                && Math.abs(m.y - y) <= 5.0
                && Math.abs(m.z - (z + 0.5)) <= 8.0) return false;
        }
        return true;
    }

    // ---- /locate 结构定位 (路由到 StructureSet 真实放置数学) ----

    private static StructureSet resolveStructureSet(String name) {
        name = name.toLowerCase();
        // B4: 常见别名容错 —— 基岩版名/无下划线变体(用户 /locate endcity 是基岩语法,
        // Java 版 id 是 end_city; 其余同型) 归一化到 Java 版结构 id 再 resolve。
        name = switch (name) {
            case "endcity" -> "end_city";
            case "buriedtreasure" -> "buried_treasure";
            case "pillageroutpost" -> "pillager_outpost";
            case "bastionremnant" -> "bastion_remnant";
            case "ruinedportal" -> "ruined_portal";
            case "oceanruin" -> "ocean_ruin";
            case "junglepyramid" -> "jungle_pyramid";
            case "desertpyramid" -> "desert_pyramid";
            case "swamp", "swamps" -> "swamp_hut";
            case "witchhut" -> "swamp_hut";
            case "temple", "temples" -> "jungle_pyramid";
            case "ruins" -> "ocean_ruin";
            case "monuments", "oceanmonument" -> "monument";
            case "mansion", "woodlandmansion" -> "mansion";
            case "fortresses" -> "fortress";
            case "endcities" -> "end_city";
            case "netherfossil" -> "nether_fossil";
            case "bastion" -> "bastion_remnant";
            case "pyramid" -> "desert_pyramid";
            default -> name;
        };
        StructureSet direct =
            StructureSet.get(name);
        if (direct != null) return direct;
        if (!name.endsWith("s")) {
            StructureSet pl =
                StructureSet.get(name + "s");
            if (pl != null) return pl;
        }
        java.util.Map<String, StructureSet> all =
            StructureSet.loadAll();
        for (java.util.Map.Entry<String, StructureSet> en : all.entrySet()) {
            StructureSet ss = en.getValue();
            if (ss == null) continue; // 跳过无法加载(如 concentric_rings)的结构集，避免 NPE
            if (en.getKey().contains(name)) return ss;
            for (StructureSelectionEntry e : ss.getStructures()) {
                if (e.structureId().contains(name)) return ss;
            }
        }
        return null;
    }

    /** #9: 要塞定位 —— 与生成器同源(DensityRouterChunkGenerator.isStrongholdRingChunk 使用
     *  同一 StructureSet.get("strongholds").getRings().ringPositions(seed)), 取距玩家最近的环点。 */
    private int[] locateStrongholdRing(int playerChunkX, int playerChunkZ, long seed) {
        StructureSet set = StructureSet.get("strongholds");
        if (set == null || set.getRings() == null) return null;
        long bestDist = Long.MAX_VALUE;
        int[] best = null;
        for (int[] cp : set.getRings().ringPositions(seed)) {
            long dx = (long) cp[0] - playerChunkX;
            long dz = (long) cp[1] - playerChunkZ;
            long dist = dx * dx + dz * dz;
            if (dist < bestDist) {
                bestDist = dist;
                best = cp;
            }
        }
        return best;
    }

    public int[] locateStructure(String name, int playerChunkX, int playerChunkZ, long seed) {
        String norm = name == null ? "" : name.toLowerCase();
        if (norm.startsWith("minecraft:")) norm = norm.substring(10);
        if (!Boolean.getBoolean("charun.legacyLocate")
                && (norm.equals("stronghold") || norm.equals("strongholds"))) {
            return locateStrongholdRing(playerChunkX, playerChunkZ, seed);
        }
        StructureSet set = resolveStructureSet(norm);
        if (set == null || set.getPlacement() == null) return null;
        RandomSpreadStructurePlacement pl = set.getPlacement();
        int maxRing = 200; // 单群系结构(desert_pyramid/mansion/monument 等)锚点×群系组合稀疏, 128 环内常无解
        for (int r = 0; r <= maxRing; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int cx = playerChunkX + dx;
                    int cz = playerChunkZ + dz;
                    if (!pl.isStructureChunk(seed, cx, cz)) continue;
                    if (biomeValidForSet(set, norm, cx, cz)) return new int[]{cx, cz};
                }
            }
        }
        return null;
    }

    private boolean biomeValidForSet(StructureSet set, String requestedName, int cx, int cz) {
        DensityRouterChunkGenerator gen =
            WorldManager.getGenerator(this.currentDim);
        if (gen == null) return true;
        int centerX = (cx << 4) + 8;
        int centerZ = (cz << 4) + 8;
        int surfaceBiome = gen.getColumnBiome(centerX, centerZ);
        if (Boolean.getBoolean("charun.legacyLocate")) {
            for (StructureSelectionEntry e : set.getStructures()) {
                StructureRegistry.ConfiguredStructure cs =
                    StructureRegistry.get(e.structureId());
                if (cs == null) continue;
                java.util.Set<Integer> biomes =
                    BiomeTagResolver.getBiomesForStructure(cs.biomesTag);
                if (biomes != null && biomes.contains(surfaceBiome)) return true;
            }
            return false;
        }
        boolean exactMatchExists = false;
        for (StructureSelectionEntry e : set.getStructures()) {
            String sid = e.structureId();
            if (sid.startsWith("minecraft:")) sid = sid.substring(10);
            if (sid.equalsIgnoreCase(requestedName)) {
                exactMatchExists = true;
                break;
            }
        }
        for (StructureSelectionEntry e : set.getStructures()) {
            StructureRegistry.ConfiguredStructure cs =
                StructureRegistry.get(e.structureId());
            if (cs == null) continue;
            String sid = cs.id;
            if (exactMatchExists && !sid.equalsIgnoreCase(requestedName)) continue;
            if (!gen.isStructureAllowed(sid)) continue;
            java.util.Set<Integer> biomes =
                BiomeTagResolver.getBiomesForStructure(cs.biomesTag);
            if (biomes != null && biomes.contains(gen.structureBiomeAt(cs, centerX, centerZ, surfaceBiome))) {
                return true;
            }
        }
        return false;
    }

    // ─────────────────────────── #33: /place ───────────────────────────

    /**
     * /place structure &lt;id&gt; [pos]
     * /place template  &lt;name&gt; [rotation] [mirror] [pos]
     *
     * <p>原版把 pos 默认为执行者所在坐标。这里同样处理；结构放置走
     * {@link PlaceCommand}（与自然生成同源的分派逻辑），所以既能当运维工具，
     * 也是结构系统的"手动验收"入口。
     */
    private void placeCommand(ChannelHandlerContext ctx, String[] parts) {
        if (parts.length < 3) {
            sendFeedback("用法: /place <structure|template> <id> [pos]", "red");
            sendFeedback("示例: /place structure village_plains", "gray");
            sendFeedback("      /place structure mansion 1000 ~ -200", "gray");
            sendFeedback("      /place template end_city/ship", "gray");
            return;
        }
        String kind = parts[1].toLowerCase();
        String id = parts[2];

        // pos: parts[3..5] 或 ~ 相对当前执行者坐标（本核心没有真玩家对象，取本连接坐标）
        double ox = this.x, oy = this.y, oz = this.z;
        int bx, by, bz;
        if (parts.length >= 5) {
            bx = (int) Math.floor(parseCoord(parts[3], ox));
            by = (int) Math.floor(parseCoord(parts[4], oy));
            bz = (int) Math.floor(parseCoord(parts[5], oz));
        } else {
            bx = (int) Math.floor(ox);
            by = (int) Math.floor(oy);
            bz = (int) Math.floor(oz);
        }

        DimensionType dim = this.currentDim;
        long seed = WorldManager.getSeed();

        com.CharunCore.server.worldgen.PlaceCommand.Result res;
        switch (kind) {
            case "structure" -> res = com.CharunCore.server.worldgen.PlaceCommand.placeStructure(
                worldGenWindowForCommand(bx, bz), dim, id, bx, bz, seed);
            case "template" -> {
                com.CharunCore.server.worldgen.structure2.Rotation rot =
                    parts.length >= 4 ? parseRotation(parts[3]) : null;
                com.CharunCore.server.worldgen.structure2.Mirror mir = null;
                int posIdx = 4;
                if (parts.length >= 4 && parseRotation(parts[3]) != null) posIdx = 4;
                if (parts.length >= 5 && parseMirror(parts[4]) != null) {
                    mir = parseMirror(parts[4]);
                    posIdx = 5;
                }
                res = com.CharunCore.server.worldgen.PlaceCommand.placeTemplate(
                    worldGenWindowForCommand(bx, bz), id, bx, by, bz,
                    rot, mir, seed);
            }
            default -> {
                sendFeedback("未知的 /place 子类型: " + kind + " (可用: structure, template)", "red");
                return;
            }
        }

        if (res == null) {
            sendFeedback("放置失败: 生成窗口不可用(目标区块未加载)", "red");
            return;
        }
        sendFeedback(res.message, res.ok ? "green" : "red");
        if (res.ok) {
            // 放置写进了生成器窗口，需要把受影响区块重新下发给客户端才看得见
            refreshChunksAfterPlace(bx, bz);
        }
    }

    /** 解析 "~" / "~5" / 绝对坐标。 */
    private static double parseCoord(String s, double base) {
        if (s == null || s.isEmpty()) return base;
        if (s.startsWith("~")) {
            if (s.length() == 1) return base;
            try { return base + Double.parseDouble(s.substring(1)); } catch (NumberFormatException e) { return base; }
        }
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return base; }
    }

    private static com.CharunCore.server.worldgen.structure2.Rotation parseRotation(String s) {
        if (s == null) return null;
        return switch (s.toLowerCase()) {
            case "none" -> com.CharunCore.server.worldgen.structure2.Rotation.NONE;
            case "clockwise_90", "90" -> com.CharunCore.server.worldgen.structure2.Rotation.CLOCKWISE_90;
            case "180" -> com.CharunCore.server.worldgen.structure2.Rotation.CLOCKWISE_180;
            case "counterclockwise_90", "270" -> com.CharunCore.server.worldgen.structure2.Rotation.COUNTERCLOCKWISE_90;
            default -> null;
        };
    }

    private static com.CharunCore.server.worldgen.structure2.Mirror parseMirror(String s) {
        if (s == null) return null;
        return switch (s.toLowerCase()) {
            case "none" -> com.CharunCore.server.worldgen.structure2.Mirror.NONE;
            case "left_right" -> com.CharunCore.server.worldgen.structure2.Mirror.LEFT_RIGHT;
            case "front_back" -> com.CharunCore.server.worldgen.structure2.Mirror.FRONT_BACK;
            default -> null;
        };
    }

    /** 取目标点所在区块为中心的 3x3 生成窗口（与 generate() 内部口径一致）。 */
    private com.CharunCore.server.worldgen.WorldGenLevel worldGenWindowForCommand(int bx, int bz) {
        DensityRouterChunkGenerator gen = WorldManager.getGenerator(this.currentDim);
        if (gen == null) return null;
        int cx = bx >> 4, cz = bz >> 4;
        java.util.Map<Long, Chunk> window = new java.util.HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                window.put(com.CharunCore.server.worldgen.WorldGenLevel.key(cx + dx, cz + dz),
                    gen.generateBaseOnly(cx + dx, cz + dz));
            }
        }
        com.CharunCore.server.worldgen.noisechunk.NoiseSettings settings =
            (this.currentDim == DimensionType.THE_NETHER)
                ? com.CharunCore.server.worldgen.noisechunk.NoiseSettings.NETHER
                : (this.currentDim == DimensionType.THE_END)
                ? com.CharunCore.server.worldgen.noisechunk.NoiseSettings.END
                : com.CharunCore.server.worldgen.noisechunk.NoiseSettings.OVERWORLD;
        return new com.CharunCore.server.worldgen.WorldGenLevel(cx, cz, window,
            WorldManager.getSeed(), this.currentDim.seaLevel, this.currentDim.minY, settings.height());
    }

    /** /place 之后把目标区块重新下发（写入的是生成器缓存区块，客户端需要重收）。 */
    private void refreshChunksAfterPlace(int bx, int bz) {
        DensityRouterChunkGenerator gen = WorldManager.getGenerator(this.currentDim);
        if (gen == null) return;
        int cx = bx >> 4, cz = bz >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                gen.invalidateFeatures(cx + dx, cz + dz);
            }
        }
        worldGenWindowForCommand(bx, bz);
    }

    /** 营火内容变化后持久化 BE 并广播 block_entity_data(#15 架上食物实时显示)。 */
    private void persistCampfireAndBroadcast(ContainerStore.Pos cp, ContainerStore.CampfireData cd) {
        org.cloudburstmc.nbt.NbtMap be = ContainerStore.persistCampfireAndGet(cp, cd);
        if (be == null) return;
        int st = WorldManager.getBlockState(this.currentDim, cp.x(), cp.y(), cp.z());
        for (NetworkHandler p : players.values()) {
            if (p.ctx == null || !p.ctx.channel().isActive()) continue;
            if (p.currentDim != cp.dim()) continue;
            p.broadcastBlockEntityData(cp.x(), cp.y(), cp.z(), st, be);
        }
    }

    /** 玩家是否站在告示牌正面(原版 SignBlockEntity.isFacingFrontText)。
     *  墙牌: 朝向 yaw = facing.toYRot(); 立牌: 朝向 yaw = rotation*22.5°(0=北,4=东,8=南,12=西)。 */
    private boolean signFacingFront(int x, int y, int z, int stateId) {
        try {
            String signName = BlockStateHelper.getName(stateId);
            boolean wall = signName != null && (signName.endsWith("_wall_sign") || signName.equals("wall_sign"));
            float yaw;
            if (wall) {
                String facing = BlockStateHelper.getProp(stateId, "facing");
                yaw = switch (facing) {
                    case "north" -> 180.0f; case "south" -> 0.0f; case "west" -> 90.0f; case "east" -> -90.0f;
                    default -> 0.0f;
                };
            } else {
                String rot = BlockStateHelper.getProp(stateId, "rotation");
                int r = 0;
                if (rot != null) { try { r = Integer.parseInt(rot.trim()); } catch (NumberFormatException ignored) {} }
                yaw = r * 22.5f;
            }
            double d1 = this.x - (x + 0.5);
            double d2 = this.z - (z + 0.5);
            float playerAngle = (float) (Math.atan2(d2, d1) * 57.29577951308232) - 90.0f;
            float diff = Math.abs(180.0f - Math.abs(Math.abs(yaw - playerAngle) % 360.0f - 180.0f));
            return diff <= 90.0f;
        } catch (Exception e) {
            return true;
        }
    }

    private void handleBlockInteraction(int x, int y, int z, int stateId, int heldItemId) {
        String name = BlockStateHelper.getName(stateId);
        int newState = stateId;
        // #8: 每次右键方块都会走到这里，日志改由 DEBUG_INTERACT 控制（默认关闭）。
        if (DEBUG_INTERACT) {
            System.out.println("[DBG interact] " + name + " @ " + x + "," + y + "," + z);
        }

        if (name.endsWith("_door") || name.endsWith("_trapdoor")) {
            // 门：同步切换上下两半的 open 属性
            newState = BlockStateHelper.toggleBool(stateId, "open");
            String half = BlockStateHelper.getProp(stateId, "half");
            int otherY = "lower".equals(half) ? y + 1 : y - 1;
            int otherState = WorldManager.getBlockState(this.currentDim,x, otherY, z);
            int otherNew   = BlockStateHelper.toggleBool(otherState, "open");
            WorldManager.setBlock(this.currentDim,x, otherY, z, otherNew);
            broadcastBlockChange(this.currentDim, x, otherY, z, otherNew);

        } else if (name.equals("lever")) {
            newState = BlockStateHelper.toggleBool(stateId, "powered");
            // 拉杆触发红石更新
            WorldManager.setBlock(this.currentDim,x, y, z, newState);
            broadcastBlockChange(this.currentDim, x, y, z, newState);
            RedstoneEngine.onBlockChanged(this.currentDim, x, y, z);
            return;

        } else if (name.endsWith("_button")) {
            newState = BlockStateHelper.withProp(stateId, "powered", "true");
            WorldManager.setBlock(this.currentDim,x, y, z, newState);
            broadcastBlockChange(this.currentDim, x, y, z, newState);
            RedstoneEngine.onBlockChanged(this.currentDim, x, y, z);
            // 2秒后复位
            final int bx = x, by = y, bz = z, offState = BlockStateHelper.withProp(stateId, "powered", "false");
            ctx.executor().schedule(() -> {
                WorldManager.setBlock(this.currentDim,bx, by, bz, offState);
                broadcastBlockChange(this.currentDim, bx, by, bz, offState);
                RedstoneEngine.onBlockChanged(this.currentDim, bx, by, bz);
            }, 2, java.util.concurrent.TimeUnit.SECONDS);
            return;

        } else if (name.endsWith("_gate") || name.endsWith("_fence_gate")) {
            newState = BlockStateHelper.toggleBool(stateId, "open");

        } else if (name.equals("comparator")) {
            // 比较器右键: 切换 比较(compare) / 减法(subtract) 模式
            String cur = BlockStateHelper.getProp(stateId, "mode");
            newState = BlockStateHelper.withProp(stateId, "mode",
                "compare".equals(cur) ? "subtract" : "compare");
            WorldManager.setBlock(this.currentDim,x, y, z, newState);
            broadcastBlockChange(this.currentDim, x, y, z, newState);
            RedstoneEngine.onBlockChanged(this.currentDim, x, y, z);
            return;

        } else if (name.equals("note_block")) {
            // 原版: 右键音符盒调音 (note 0-24 循环), 并发出当前音色声音
            String cur = BlockStateHelper.getProp(stateId, "note");
            int note = cur != null ? Integer.parseInt(cur) : 0;
            note = (note + 1) % 25;
            newState = BlockStateHelper.withProp(stateId, "note", String.valueOf(note));
            WorldManager.setBlock(this.currentDim, x, y, z, newState);
            broadcastBlockChange(this.currentDim, x, y, z, newState);
            RedstoneEngine.playNoteManual(this.currentDim, x, y, z, newState);
            return;

        } else if (name.equals("repeater")) {
            // 原版: 右键中继器在 1/2/4 档延迟间循环 (delay 属性 1->2->3->4->1, 对应 2/4/6/8 tick)。
            // 曾未处理右键 -> 放置逻辑覆盖 -> 无法调档。
            String cur = BlockStateHelper.getProp(stateId, "delay");
            int d = cur != null ? Integer.parseInt(cur) : 1;
            d = (d >= 4) ? 1 : d + 1;
            newState = BlockStateHelper.withProp(stateId, "delay", String.valueOf(d));
            WorldManager.setBlock(this.currentDim, x, y, z, newState);
            broadcastBlockChange(this.currentDim, x, y, z, newState);
            return;

        } else if (name.equals("daylight_detector")) {
            // 原版: 右键切换 inverted(昼/夜感应模式)，并立即按昼夜重算 power
            boolean inv = "true".equals(BlockStateHelper.getProp(stateId, "inverted"));
            newState = BlockStateHelper.withProp(stateId, "inverted", inv ? "false" : "true");
            WorldManager.setBlock(this.currentDim, x, y, z, newState);
            broadcastBlockChange(this.currentDim, x, y, z, newState);
            RedstoneEngine.onBlockChanged(this.currentDim, x, y, z);
            return;

        } else if (name.equals("composter")) {
            int level = Integer.parseInt(BlockStateHelper.getProp(stateId, "level"));
            String heldName = BlockManager.itemIdToName(heldItemId);
            boolean consumed = gameMode == 0 ? consumeHeldItem(heldItemId) : (heldName != null);
            if (level < 8 && heldName != null && isCompostable(heldName) && consumed) {
                int chance = composterChance(heldName);
                if (java.util.concurrent.ThreadLocalRandom.current().nextInt(100) < chance) {
                    int nl = level + 1;
                    newState = BlockStateHelper.withProp(stateId, "level", String.valueOf(nl));
                    WorldManager.setBlock(this.currentDim,x, y, z, newState);
                    broadcastBlockChange(this.currentDim, x, y, z, newState);
                    if (nl == 8) {
                        spawnDrop(x, y + 1, z,
                            BlockManager.getItemIdByName("bone_meal"), 1);
                    }
                    return;
                }
            }
            return;

        } else if (name.equals("cauldron") || name.equals("water_cauldron") || name.equals("lava_cauldron")) {
            String heldName = BlockManager.itemIdToName(heldItemId);
            if ("water_bucket".equals(heldName)) {
                int ws = BlockStateHelper.withProp(
                    BlockStateHelper.getDefault("water_cauldron"), "level", "3");
                WorldManager.setBlock(this.currentDim,x, y, z, ws);
                broadcastBlockChange(this.currentDim, x, y, z, ws);
                if (gameMode == 0) replaceHeldWith(heldItemId,
                    BlockManager.getItemIdByName("bucket"));
                else giveItem(BlockManager.getItemIdByName("bucket"), 1);
                return;
            }
            if ("lava_bucket".equals(heldName)) {
                int ls = BlockStateHelper.getDefault("lava_cauldron");
                WorldManager.setBlock(this.currentDim,x, y, z, ls);
                broadcastBlockChange(this.currentDim, x, y, z, ls);
                if (gameMode == 0) replaceHeldWith(heldItemId,
                    BlockManager.getItemIdByName("bucket"));
                else giveItem(BlockManager.getItemIdByName("bucket"), 1);
                return;
            }
            if ("glass_bottle".equals(heldName) && !"lava_cauldron".equals(name)) {
                int lvl = "water_cauldron".equals(name)
                    ? Integer.parseInt(BlockStateHelper.getProp(stateId, "level")) : 0;
                if (lvl > 0) {
                    int ns = lvl == 1 ? BlockStateHelper.getDefault("cauldron")
                        : BlockStateHelper.withProp(
                            BlockStateHelper.getDefault("water_cauldron"),
                            "level", String.valueOf(lvl - 1));
                    WorldManager.setBlock(this.currentDim,x, y, z, ns);
                    broadcastBlockChange(this.currentDim, x, y, z, ns);
                    if (gameMode == 0) replaceHeldWith(heldItemId,
                            BlockManager.getItemIdByName("water_bottle"));
                    else giveItem(BlockManager.getItemIdByName("water_bottle"), 1);
                }
                return;
            }
            if ("bucket".equals(heldName) && "water_cauldron".equals(name)) {
                if ("3".equals(BlockStateHelper.getProp(stateId, "level"))) {
                    int ns = BlockStateHelper.getDefault("cauldron");
                    WorldManager.setBlock(this.currentDim,x, y, z, ns);
                    broadcastBlockChange(this.currentDim, x, y, z, ns);
                    if (gameMode == 0) replaceHeldWith(heldItemId,
                        BlockManager.getItemIdByName("water_bucket"));
                    else giveItem(BlockManager.getItemIdByName("water_bucket"), 1);
                    AdvancementManager.onFilledBucket(this, "water_bucket");
                }
                return;
            }
            return;
        }

        int usedHeldId = (heldItemSlot >= 0 && heldItemSlot < 9) ? data.inventoryIds[36 + heldItemSlot] : 0;
        String usedHeldName = usedHeldId > 0 ? BlockManager.itemIdToName(usedHeldId) : null;
        if (usedHeldName != null) {
            AdvancementManager.onItemUsedOnBlock(this, name, usedHeldName);
        }

        if (name.equals("vault")) {
            if (com.CharunCore.server.world.TrialAndSculkSystem.interactVault(this, x, y, z, usedHeldName)) {
                return;
            }
        }
        if (name.equals("bell")) {
            ringBell(x, y, z, stateId);
            StatisticsManager.add(this, "custom", "bell_ring", 1);
            return;
        } else if (name.endsWith("_bed")) {
            handleBedUse(x, y, z);
            return;
        } else if (name.equals("respawn_anchor")) {
            handleRespawnAnchorUse(x, y, z);
            return;
        } else if (name.equals("nether_portal")) {
            return;

        } else if (name.equals("end_portal")) {
            return;

        } else if (name.equals("chest") || name.endsWith("_chest") || name.equals("ender_chest")
                || name.equals("barrel") || name.endsWith("_shulker_box")) {
            boolean isEnder = name.equals("ender_chest");
            int windowId = nextWindowId();
            int[] slotIds = new int[27];
            int[] slotCounts = new int[27];
            // ★★★【#155】战利品生成已下沉到 `ContainerStore.lootFromBE`（首次载入时按
            //   BE 的 `LootTable` 生成，漏斗/比较器/开箱共用一条路径）。
            //   旧实现在这里生成到**局部数组** `slotIds/slotCounts`，随后立刻被
            //   `chestData` 覆盖 ⇒ 战利品被丢弃；同时还把 BE 的 `LootTable` 删掉
            //   ⇒ 箱子永远为空（实机"村庄箱子里没有战利品"）。

            ContainerStore.Pos chestPos =
                new ContainerStore.Pos(this.currentDim, x, y, z);
            if (!isEnder) {
                Chunk ltChunk = WorldManager.getChunk(this.currentDim, x >> 4, z >> 4);
                org.cloudburstmc.nbt.NbtMap ltBe = ltChunk != null ? ltChunk.getBlockEntity(x & 15, y, z & 15) : null;
                if (ltBe != null && ltBe.containsKey("LootTable") && !ltBe.containsKey("Items")) {
                    String ltId = ltBe.getString("LootTable", "");
                    if (!ltId.isEmpty()) AdvancementManager.onContainerLoot(this, ltId);
                }
            }
            if (isEnder) StatisticsManager.add(this, "custom", "open_enderchest", 1);
            else if (name.equals("barrel")) StatisticsManager.add(this, "custom", "open_barrel", 1);
            else if (name.endsWith("_shulker_box")) StatisticsManager.add(this, "custom", "open_shulker_box", 1);
            else if (name.equals("trapped_chest")) StatisticsManager.add(this, "custom", "trigger_trapped_chest", 1);
            else StatisticsManager.add(this, "custom", "open_chest", 1);
            ContainerStore.ChestData chestData = isEnder
                ? ContainerStore.enderChest(this.uuid)
                : ContainerStore.chest(chestPos);
            // chest() 已在首次访问时从 BE 载入; 此后内存为权威 (防漏斗先存入的物品被覆盖)
            for (int i = 0; i < 27; i++) {
                slotIds[i] = chestData.slots[i * 2];
                slotCounts[i] = chestData.slots[i * 2 + 1];
            }
            // Bug51: 大箱子按原版顺序固定: type=right 在前(0-26), type=left 在后(27-53), 无论玩家点击哪一半
            ContainerStore.Pos partnerPos = null;
            if (!isEnder) {
                partnerPos = ContainerStore.findChestPartner(chestPos);
                if (partnerPos != null) {
                    String myType = BlockStateHelper.getProp(
                        WorldManager.getBlockState(this.currentDim, x, y, z), "type");
                    if ("left".equals(myType)) {
                        ContainerStore.Pos tmp = chestPos;
                        chestPos = partnerPos;
                        partnerPos = tmp;
                    }
                }
            }
            ContainerStore.ChestData partnerData = partnerPos != null ? ContainerStore.chest(partnerPos) : null;
            final int[] pSlotIds = new int[27];
            final int[] pSlotCounts = new int[27];
            if (partnerData != null) {
                for (int i = 0; i < 27; i++) {
                    pSlotIds[i] = partnerData.slots[i * 2];
                    pSlotCounts[i] = partnerData.slots[i * 2 + 1];
                }
            }
            var chestOpenEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.InventoryOpenEvent(
                    this, windowId, name));
            if (chestOpenEvt.isCancelled()) return;
            if (isEnder) openEnderChests.put(windowId, this.uuid);
            else {
                openChests.put(windowId, chestPos);
                if (partnerPos != null) openChestPartners.put(windowId, partnerPos);
                chestObservers.computeIfAbsent(chestPos, k -> java.util.concurrent.ConcurrentHashMap.newKeySet()).add(this);
                ContainerStore.incrementViewers(chestPos); // P9-B2 陷阱箱查看者计数
                persistChest(chestPos); // 打开即持久化(奖励箱生成后立即落盘, 防未关闭即卸载丢物品 P9-B7)
                // 打开箱盖动画: block_event action=1 param=1 (open=true)
                sendChestBlockEvent(chestPos, true);
                // Bug51: 大箱子另一半同样计数/开盖动画
                if (partnerPos != null) {
                    chestObservers.computeIfAbsent(partnerPos, k -> java.util.concurrent.ConcurrentHashMap.newKeySet()).add(this);
                    ContainerStore.incrementViewers(partnerPos);
                    sendChestBlockEvent(partnerPos, true);
                }
            }
            final int[] fSlotIds = slotIds;
            final int[] fSlotCounts = slotCounts;
            final boolean doubleChest = partnerData != null;
            final int stateCount = doubleChest ? 90 : 63;
            // ★【#10 修复】容器标题必须发 `translate` 组件：原版客户端按玩家语言渲染
            // （中文客户端显示"箱子/大箱子/末影箱/潜影盒/木桶"）。旧实现发的是硬编码英文
            // 纯文本 `text`，中文客户端也只能显示英文 —— 这正是"服务器内 UI 全是英文"。
            org.cloudburstmc.nbt.NbtMap title = containerTitle(
                name.endsWith("_shulker_box") ? "container.shulkerBox"
                    : name.equals("barrel") ? "container.barrel"
                    : isEnder ? "container.enderchest"
                    : (partnerData != null ? "container.chestDouble" : "container.chest"));
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(RegistryHelper.menuType(doubleChest ? "generic_9x6" : "generic_9x3"));
                pb.writeAnonymousNbt(title);
            });
            // 单箱窗口共 63 格: 0-26 箱子 / 27-53 主背包 / 54-62 快捷栏
            // Bug51: 大箱子窗口共 90 格: 0-26 本箱 / 27-53 邻箱 / 54-80 主背包 / 81-89 快捷栏
            sendPacket(ctx, 0x12, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(0);
                pb.writeVarInt(stateCount);
                for (int i = 0; i < 27; i++) {
                    writeChestSlot(pb, chestData, i);
                }
                if (doubleChest) {
                    for (int i = 0; i < 27; i++) {
                        writeChestSlot(pb, partnerData, i);
                    }
                    for (int s = 54; s <= 89; s++) {
                        int ps = s - 45;
                        writePlayerSlot(pb, ps);
                    }
                } else {
                    for (int s = 27; s <= 62; s++) {
                        int ps = s - 18;
                        writePlayerSlot(pb, ps);
                    }
                }
                writeCarriedSlot(pb);
            });
            return;
        } else if (name.equals("dispenser") || name.equals("dropper")) {
            int windowId = nextWindowId();
            ContainerStore.Pos dpos =
                new ContainerStore.Pos(this.currentDim, x, y, z);
            ContainerStore.DispenserData dd =
                ContainerStore.dispenser(dpos);
            openDispensers.put(windowId, dpos);
            containerSyncVersion.put(windowId, dd.version);
            final int[] fDSlots = dd.slots;
            org.cloudburstmc.nbt.NbtMap dtitle = containerTitle(
                name.equals("dropper") ? "container.dropper" : "container.dispenser");
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(RegistryHelper.menuType("generic_3x3"));
                pb.writeAnonymousNbt(dtitle);
            });
            sendPacket(ctx, 0x12, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(0);
                pb.writeVarInt(45); // 9 发射器/投掷器 + 36 玩家
                for (int i = 0; i < 9; i++) pb.writeSlot(fDSlots[i * 2], fDSlots[i * 2 + 1]);
                for (int ps = 9; ps <= 44; ps++) writePlayerSlot(pb, ps);
                writeCarriedSlot(pb);
            });
            return;
        } else if (name.equals("stonecutter")) {
            int windowId = nextWindowId();
            ContainerStore.Pos sp =
                new ContainerStore.Pos(this.currentDim, x, y, z);
            ContainerStore.StonecutterData sd =
                ContainerStore.stonecutter(sp);
            openStonecutters.put(windowId, sp);
            containerSyncVersion.put(windowId, sd.version);
            final int[] fS = sd.slots;
            org.cloudburstmc.nbt.NbtMap stitle = containerTitle("container.stonecutter");
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(RegistryHelper.menuType("stonecutter"));
                pb.writeAnonymousNbt(stitle);
            });
            sendProcessorContent(windowId, fS, 2);
            return;
        } else if (name.equals("grindstone")) {
            int windowId = nextWindowId();
            ContainerStore.Pos gp =
                new ContainerStore.Pos(this.currentDim, x, y, z);
            ContainerStore.GrindstoneData gd =
                ContainerStore.grindstone(gp);
            openGrindstones.put(windowId, gp);
            containerSyncVersion.put(windowId, gd.version);
            final int[] fG = gd.slots;
            org.cloudburstmc.nbt.NbtMap gtitle = containerTitle("container.grindstone_title");
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(RegistryHelper.menuType("grindstone"));
                pb.writeAnonymousNbt(gtitle);
            });
            sendProcessorContent(windowId, fG, 3);
            return;
        } else if (name.equals("crafting_table")) {
            int windowId = nextWindowId();
            var openEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.InventoryOpenEvent(
                    this, windowId, "crafting_table"));
            if (openEvt.isCancelled()) return;
            openCraftingGrids.put(windowId, new String[9]);
            openCraftingCounts.put(windowId, new int[9]);
            org.cloudburstmc.nbt.NbtMap title = containerTitle("container.crafting");
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(RegistryHelper.menuType("crafting"));
                pb.writeAnonymousNbt(title);
            });
            sendCraftingTableContent(windowId);
            return;
        } else if (name.equals("furnace") || name.equals("blast_furnace") || name.equals("smoker")) {
            int windowId = nextWindowId();
            var openEvt = EVENTS.fire(new com.CharunCore.server.plugin.event.events.InventoryOpenEvent(
                    this, windowId, name));
            if (openEvt.isCancelled()) return;
            ContainerStore.Pos furnacePos =
                new ContainerStore.Pos(this.currentDim, x, y, z);
            ContainerStore.FurnaceData furnaceData =
                ContainerStore.furnace(furnacePos, name);
            openFurnaces.put(windowId, furnacePos);
            containerSyncVersion.put(windowId, furnaceData.version);
            final int[] fFurnaceSlots = furnaceData.slots;
            String displayTitle = name.equals("blast_furnace") ? "container.blast_furnace"
                : name.equals("smoker") ? "container.smoker" : "container.furnace";
            org.cloudburstmc.nbt.NbtMap title = containerTitle(displayTitle);
            int menuType = RegistryHelper.menuType(name);
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(menuType);
                pb.writeAnonymousNbt(title);
            });
            sendPacket(ctx, 0x12, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(0);
                pb.writeVarInt(39);
                for (int i = 0; i < 3; i++) pb.writeSlot(fFurnaceSlots[i * 2], fFurnaceSlots[i * 2 + 1]);
                for (int i = 0; i < 36; i++) pb.writeSlot(data.inventoryIds[9 + i], data.inventoryCounts[9 + i]);
                writeCarriedSlot(pb);
            });
            return;
        } else if (name.equals("hopper")) {
            int windowId = nextWindowId();
            ContainerStore.Pos hopperPos =
                new ContainerStore.Pos(this.currentDim, x, y, z);
            ContainerStore.HopperData hopperData =
                ContainerStore.hopper(hopperPos);
            openHoppers.put(windowId, hopperPos);
            final int[] fHopperSlots = hopperData.slots;
            org.cloudburstmc.nbt.NbtMap title = containerTitle("container.hopper");
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(RegistryHelper.menuType("hopper"));
                pb.writeAnonymousNbt(title);
            });
            sendPacket(ctx, 0x12, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(0);
                pb.writeVarInt(41); // 5 漏斗 + 36 玩家
                for (int i = 0; i < 5; i++) {
                    pb.writeSlot(fHopperSlots[i * 2], fHopperSlots[i * 2 + 1]);
                }
                for (int ps = 9; ps <= 44; ps++) {
                    writePlayerSlot(pb, ps);
                }
                writeCarriedSlot(pb);
            });
            return;
        } else if (name.equals("smithing_table")) {
            int windowId = nextWindowId();
            ContainerStore.Pos sp =
                new ContainerStore.Pos(this.currentDim, x, y, z);
            ContainerStore.SmithingData sd =
                ContainerStore.smithing(sp);
            openSmithing.put(windowId, sp);
            containerSyncVersion.put(windowId, sd.version);
            org.cloudburstmc.nbt.NbtMap stitle = containerTitle("container.upgrade");
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(RegistryHelper.menuType("smithing"));
                pb.writeAnonymousNbt(stitle);
            });
            // #19 原版 SmithingMenu 4 容器槽: 0=模板 1=基础装备 2=附加材料(下界合金锭) 3=结果。
            sendProcessorContent(windowId, sd.slots, 4);
            recomputeSmithing(windowId);
            return;
        } else if (name.equals("enchanting_table")) {
            int windowId = nextWindowId();
            ContainerStore.Pos ep =
                new ContainerStore.Pos(this.currentDim, x, y, z);
            ContainerStore.EnchantingData ed =
                ContainerStore.enchanting(ep);
            openEnchanting.put(windowId, ep);
            containerSyncVersion.put(windowId, ed.version);
            ed.bookshelfCount = computeBookshelfCount(x, y, z);
            org.cloudburstmc.nbt.NbtMap etitle = org.cloudburstmc.nbt.NbtMap.builder()
                    .putString("text", "Enchanting Table").build();
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(RegistryHelper.menuType("enchantment"));
                pb.writeAnonymousNbt(etitle);
            });
            sendProcessorContent(windowId, ed.slots, 2);
            recomputeEnchanting(windowId);
            return;
        } else if (name.equals("anvil")) {
            int windowId = nextWindowId();
            ContainerStore.Pos ap =
                new ContainerStore.Pos(this.currentDim, x, y, z);
            ContainerStore.AnvilData ad =
                ContainerStore.anvil(ap);
            ad.rename = ""; // Bug31: 每次打开铁砧清掉上一次会话残留的改名文本(原版菜单为一次性实例)
            openAnvil.put(windowId, ap);
            containerSyncVersion.put(windowId, ad.version);
            org.cloudburstmc.nbt.NbtMap atitle = org.cloudburstmc.nbt.NbtMap.builder()
                    .putString("text", "Anvil").build();
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(RegistryHelper.menuType("anvil"));
                pb.writeAnonymousNbt(atitle);
            });
            recomputeAnvil(windowId);
            return;
        } else if (name.equals("brewing_stand")) {
            int windowId = nextWindowId();
            ContainerStore.Pos bp =
                new ContainerStore.Pos(this.currentDim, x, y, z);
            ContainerStore.BrewingData bd =
                ContainerStore.brewing(bp);
            StatisticsManager.add(this, "custom", "interact_with_brewingstand", 1);
            openBrewing.put(windowId, bp);
            containerSyncVersion.put(windowId, bd.version);
            org.cloudburstmc.nbt.NbtMap btitle = org.cloudburstmc.nbt.NbtMap.builder()
                    .putString("text", "Brewing Stand").build();
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(RegistryHelper.menuType("brewing_stand"));
                pb.writeAnonymousNbt(btitle);
            });
            sendProcessorContent(windowId, bd.slots, 5);
            return;
        } else if (name.endsWith("_sign") || name.endsWith("_wall_sign")
                || name.equals("sign") || name.equals("wall_sign")) {
            // 右键告示牌打开编辑器(0x3A open_sign_editor: pos + isFrontText)。
            // #7 修复: 曾恒发 isFrontText=true -> 背面编辑也打开正面, 两面试图显示同一份文本。
            // 按玩家位置 vs 告示牌朝向判断(对齐原版 SignBlockEntity.isFacingFrontText)。
            boolean isFront = signFacingFront(x, y, z, stateId);
            final boolean fFront = isFront;
            sendPacket(ctx, 0x3A, pb -> {
                pb.writePosition(x, y, z);
                pb.writeBoolean(fFront);
            });
            return;
        } else if (name.equals("beacon")) {
            // 信标 UI: 打开 menu(原版 BeaconMenu, 玩家可放置支付物并选效果)。
            int windowId = nextWindowId();
            ContainerStore.Pos bp = new ContainerStore.Pos(this.currentDim, x, y, z);
            ContainerStore.BeaconData bd = ContainerStore.beacon(bp);
            StatisticsManager.add(this, "custom", "interact_with_beacon", 1);
            openBeacons.put(windowId, bp);
            beaconWindowId = windowId;
            org.cloudburstmc.nbt.NbtMap btitle = org.cloudburstmc.nbt.NbtMap.builder().putString("text", "Beacon").build();
            sendPacket(ctx, 0x39, pb -> {
                pb.writeVarInt(windowId);
                pb.writeVarInt(RegistryHelper.menuType("beacon"));
                pb.writeAnonymousNbt(btitle);
            });
            // 信标容器内容(空, 客户端按 beacon 菜单渲染支付槽)
            sendPacket(ctx, 0x12, pb -> {
                pb.writeVarInt(windowId); pb.writeVarInt(0); pb.writeVarInt(37);
                pb.writeSlot(0, 0);
                for (int ps = 9; ps <= 44; ps++) writePlayerSlot(pb, ps);
                writeCarriedSlot(pb);
            });
            // Bug11: 从区块 BE 回读已保存的效果(曾只在选择时写 BE, 打开时不读 -> 重启后效果丢失)
            Chunk bch = WorldManager.getChunk(this.currentDim, x >> 4, z >> 4);
            org.cloudburstmc.nbt.NbtMap bbe = bch != null
                ? bch.getBlockEntity(x & 15, y, z & 15) : null;
            if (bbe != null) {
                if (bbe.containsKey("Primary")) bd.primary = bbe.getInt("Primary", 0);
                if (bbe.containsKey("Secondary")) bd.secondary = bbe.getInt("Secondary", 0);
            }
            // 发送信标数据: 0=levels(金字塔层) 1=primary 2=secondary (原版 BeaconMenu DATA_COUNT=3)。
            // 层级需实时计算: 原版按下方基岩/铁块/金块/绿宝石块/钻石块金字塔判定 1-4 层。
            int levels = computeBeaconLevels(this.currentDim, x, y, z);
            bd.levels = levels;
            bd.version++;
            sendContainerProperty(windowId, 0, levels);
            sendContainerProperty(windowId, 1, bd.primary);
            sendContainerProperty(windowId, 2, bd.secondary);
            return;
        } else if (name.equals("command_block") || name.equals("chain_command_block")
                || name.equals("repeating_command_block")) {
            // #29 命令方块: 右键打开编辑器 UI。仅 OP(权限等级>=2) 或创造可编辑(原版 CommandBlockEditScreen)。
            // 修复: 原版命令方块 UI 不通过 open_screen(0x39) 打开 —— 客户端收到 block_entity_data(0x09)
            // 且 typeId=command_block 时自动弹出 CommandBlockEditScreen。曾误发 0x39 且 menuType 无
            // command_block 注册项(返回 0=generic_9x1) -> 弹错箱子/漏斗 UI 并因包流错乱断开。
            boolean canEdit = gameMode == 1 || opLevel() >= 2;
            ContainerStore.Pos cp = new ContainerStore.Pos(this.currentDim, x, y, z);
            ContainerStore.CommandBlockData cbd = ContainerStore.commandBlock(cp);
            cbd.hasPermission = canEdit;
            // 发送 block_entity_data(0x09): 客户端据此识别命令方块并自动打开编辑界面。
            sendCommandBlockData(cp, canEdit);
            return;
        } else if (name.equals("jukebox")) {
            // 唱片机: 手持唱片放入(播放), 空手右键取出(停止)。
            String heldItemName = heldItemId > 0 ? BlockManager.itemIdToName(heldItemId) : null;
            if (heldItemName != null && heldItemName.startsWith("music_disc_")) {
                // 放入唱片: 记录到 BE, 播放音效(0x19 level_sound_event, 唱片 id)。
                Chunk jChunk = WorldManager.getChunk(this.currentDim, x >> 4, z >> 4);
                if (jChunk != null) {
                    org.cloudburstmc.nbt.NbtMap jbe = jChunk.getBlockEntity(x & 15, y, z & 15);
                    org.cloudburstmc.nbt.NbtMapBuilder jb = org.cloudburstmc.nbt.NbtMap.builder();
                    if (jbe != null) for (String k : jbe.keySet()) jb.put(k, jbe.get(k));
                    else {
                        jb.putString("id", "minecraft:jukebox");
                        jb.putInt("x", x); jb.putInt("y", y); jb.putInt("z", z);
                    }
                    org.cloudburstmc.nbt.NbtMap recordItem = org.cloudburstmc.nbt.NbtMap.builder()
                        .putString("id", "minecraft:" + heldItemName)
                        .putByte("Count", (byte) 1).build();
                    jb.putCompound("RecordItem", recordItem);
                    jChunk.setBlockEntity(x & 15, y, z & 15, jb.build());
                    // #33 修复: 原版 JukeboxBlock 用 has_record 方块状态属性渲染唱片机顶部唱片,
                    // 曾只写 BE RecordItem -> 客户端不显示唱片也不播放。设 has_record=true 并广播。
                    int jState = WorldManager.getBlockState(this.currentDim, x, y, z);
                    if (BlockStateHelper.getProp(jState, "has_record") != null) {
                        int ns = BlockStateHelper.withProp(jState, "has_record", "true");
                        WorldManager.setBlock(this.currentDim, x, y, z, ns);
                        broadcastBlockChange(this.currentDim, x, y, z, ns);
                    }
                    // 广播音效: 唱片对应 sound event(1.21 唱片机曲目 sound_event = music_disc.<歌曲>,
                    // 如 music_disc_13 -> music_disc.13; 曾用 item.music_disc_13.play -> 客户端不播放)。
                    String songEvent = "minecraft:music_disc." + heldItemName.substring("music_disc_".length());
                    NetworkHandler.broadcastSoundAt(this.currentDim, x + 0.5, y + 0.5, z + 0.5,
                        songEvent, 4.0f, 1.0f);
                    if (gameMode == 0) {
                        int slot = 36 + heldItemSlot;
                        data.inventoryCounts[slot]--;
                        if (data.inventoryCounts[slot] <= 0) {
                            data.inventoryIds[slot] = 0;
                            data.inventoryCounts[slot] = 0;
                        }
                        sendSlotUpdate(0, slot);
                    }
                }
            } else {
                // 取出唱片: 弹出为掉落物
                Chunk jChunk = WorldManager.getChunk(this.currentDim, x >> 4, z >> 4);
                if (jChunk != null) {
                    org.cloudburstmc.nbt.NbtMap jbe = jChunk.getBlockEntity(x & 15, y, z & 15);
                    if (jbe != null && jbe.containsKey("RecordItem")) {
                        org.cloudburstmc.nbt.NbtMap rec = jbe.getCompound("RecordItem");
                        String recId = rec.getString("id", "");
                        if (recId.startsWith("minecraft:")) recId = recId.substring(10);
                        String songEvent = recId.startsWith("music_disc_")
                            ? "minecraft:music_disc." + recId.substring("music_disc_".length()) : null;
                        int recItemId = BlockManager.getItemIdByName(recId);
                        if (recItemId > 0) dropItemInFront(recItemId, 1);
                        org.cloudburstmc.nbt.NbtMapBuilder jb = org.cloudburstmc.nbt.NbtMap.builder();
                        for (String k : jbe.keySet()) if (!k.equals("RecordItem")) jb.put(k, jbe.get(k));
                        jChunk.setBlockEntity(x & 15, y, z & 15, jb.build());
                        // #33 取出: 复位 has_record=false 移除顶部唱片渲染
                        int jState2 = WorldManager.getBlockState(this.currentDim, x, y, z);
                        if (BlockStateHelper.getProp(jState2, "has_record") != null) {
                            int ns2 = BlockStateHelper.withProp(jState2, "has_record", "false");
                            WorldManager.setBlock(this.currentDim, x, y, z, ns2);
                            broadcastBlockChange(this.currentDim, x, y, z, ns2);
                        }
                        // Bug22 修复: 取出唱片时停掉正在播放的曲目 (原只复位 has_record 不发送 stop_sound
                        // -> 客户端唱片机循环音效持续播放不停止)。
                        if (songEvent != null) {
                            NetworkHandler.broadcastStopSound(this.currentDim, x + 0.5, y + 0.5, z + 0.5, songEvent);
                        }
                        NetworkHandler.broadcastSoundAt(this.currentDim, x + 0.5, y + 0.5, z + 0.5,
                            "minecraft:block.note_block.hat", 1.0f, 1.0f);
                    }
                }
            }
            return;
        }

        WorldManager.setBlock(this.currentDim,x, y, z, newState);
        broadcastBlockChange(this.currentDim, x, y, z, newState);
    }

    // =========================================================================
    // LOGIN SEQUENCE
    // =========================================================================

    private void sendLoginPlay(ChannelHandlerContext ctx) {
        loadPlayerData();
        players.put(this.uuid, this);
        this.eid = com.CharunCore.server.world.entity.EntityManager.allocateId();

        // 0x30 Login (Play) — matches SpawnInfo structure from protocol 774
        sendPacket(ctx, 0x30, pb -> {
            pb.writeInt(this.eid);               // entityId
            pb.writeBoolean(false);              // isHardcore
            pb.writeVarInt(3);                   // worldNames count
            pb.writeString("minecraft:overworld");
            pb.writeString("minecraft:the_nether");
            pb.writeString("minecraft:the_end");
            pb.writeVarInt(ServerConfig.maxPlayers); // maxPlayers
            pb.writeVarInt(ServerConfig.viewDistance); // viewDistance
            pb.writeVarInt(ServerConfig.simulationDistance); // simulationDistance
            pb.writeBoolean(false);              // reducedDebugInfo
            pb.writeBoolean(true);               // enableRespawnScreen
            pb.writeBoolean(false);              // doLimitedCrafting
            // SpawnInfo (inline):
            pb.writeVarInt(this.currentDim.registryId); // dimension type registry index
            pb.writeString(this.currentDim.key);        // dimension name
            pb.writeLong(WorldManager.getSeed());       // hashedSeed
            pb.writeByte((byte) this.gameMode);  // gamemode
            pb.writeByte(-1);                    // previousGamemode (-1 = none)
            pb.writeBoolean(false);              // isDebug
            pb.writeBoolean(false);               // isFlat
            pb.writeBoolean(false);              // death location present
            // (no death coords since present=false)
            pb.writeVarInt(0);                   // portalCooldown
            pb.writeVarInt(this.currentDim.seaLevel); // seaLevel
            pb.writeBoolean(false);              // enforcesSecureChat
        });

        // #28: tab-list 广播抽成独立方法，便于无头测试直接驱动生产代码（而非在测试里复刻）。
        broadcastLoginPlayerInfo();

        sendPacket(ctx, 0x18, pb -> { pb.writeString("minecraft:brand"); pb.writeString("CharunCore"); });

        // Recipe book: #13/#35 — 登录时全量推送配方显示(0x48, 含切石机/熔炉显示条目) +
        // declare_recipes(0x83, 槽位过滤集 + 切石机界面样式列表数据源), 之后再开启配方书面板。
        sendRecipeBook(ctx);
        sendDeclareRecipes(ctx);

        // Time, abilities, center chunk
        // 用真实 dayTime(非固定 6000), 否则进服先收到正午再被 tick 广播真实时间 -> 天空闪一下。
        sendPacket(ctx, 0x6F, pb -> { pb.writeLong(Main.worldAge); pb.writeLong(Main.dayTime); pb.writeBoolean(true); });
        // entity_event 24+等级 = 客户端权限等级(F3+F4/命令方块编辑等以此判定)。
        // 注意: ops.json 非空时按名单严格匹配(名字或UUID); 名单里没有的玩家=0 权限,
        // 不再像旧硬编码 28 一样人人 Lv4。控制台打印便于排查"F3+F4 无权限"。
        int loginOpLevel = Math.max(0, Math.min(4, opLevel()));
        System.out.println("[权限] " + username + " opLevel=" + loginOpLevel
            + " (uuid=" + this.uuid + ")");
        sendPacket(ctx, 0x22, pb -> {
            pb.writeInt(eid);
            pb.writeByte((byte) (24 + loginOpLevel));
        });
        // #28: 登录必须下发 abilities。此前整条登录流程**从不调用** sendAbilitiesUpdate，
        // 客户端 abilities 保持默认全 0 —— 旁观者因此既没有 mayfly 也没有 flying，
        // 配合 player_info 里写死的创造模式，穿墙判定彻底失效（"旁观重进穿不过方块"）。
        sendAbilitiesUpdate();
        // 【#103】登录必须下发世界边界，否则客户端 border 保持"默认 6e7 大正方形"，
        // 服务端设过的边界在客户端画不出来（且客户端不会自行钳制移动）。
        sendInitializeBorder();
        // 【#104】登录把已有队伍全部下发（否则客户端名牌/颜色/友伤显示全丢）
        sendAllTeams();
        // 兜底: 进服后 1 秒重发一次, 覆盖客户端 LocalPlayer 重建导致的权限态丢失
        final ChannelHandlerContext loginCtx = ctx;
        ctx.executor().schedule(() -> {
            if (loginCtx.channel().isActive() && !isDead) {
                int lvl = Math.max(0, Math.min(4, opLevel()));
                sendPacket(loginCtx, 0x22, pb -> {
                    pb.writeInt(this.eid);
                    pb.writeByte((byte) (24 + lvl));
                });
            }
        }, 1, java.util.concurrent.TimeUnit.SECONDS);
        sendPacket(ctx, 0x26, pb -> { pb.writeByte(13); pb.writeFloat(0.0f); });
        sendPacket(ctx, 0x5C, pb -> { pb.writeVarInt((int) this.x >> 4); pb.writeVarInt((int) this.z >> 4); });

        // Inventory
        sendPacket(ctx, 0x12, pb -> {
            pb.writeVarInt(0); pb.writeVarInt(1); pb.writeVarInt(46);
            for (int i = 0; i < 46; i++) writePlayerSlot(pb, i);
            writeCarriedSlot(pb);
        });

        // BUG2: 背包已同步, 按现持有物品解锁首批配方(例如已有木板则解锁木棍配方)
        checkRecipeUnlocks();

        // Synchronize player position
        int loginTpId = ++this.teleportIdCounter;
        markTeleportPending(this.x, this.y, this.z);
        sendPlayerPositionPacket(ctx, loginTpId, this.x, this.y, this.z);

        // Spawn existing players on this client, spawn this player on theirs
        for (NetworkHandler other : players.values()) {
            if (other == this) continue;
            this.spawnPlayerInstance(other);
            other.spawnPlayerInstance(this);
        }

        // Brigadier command tree (enables tab-completion)
        sendCommandsPacket(ctx);

        // Chunks
        sendInitialChunks(ctx);

        // 初次发送玩家属性(护甲条等), 之后仅装备变化时由 syncAttributesIfNeeded 重发
        lastSentArmorKey = -1;
        syncAttributesIfNeeded();

        // 成就系统：登录后下发全量成就树与进度 (P12)
        AdvancementManager.onLogin(this);

        // 记分板: 进服时下发 objective / 分数 / 显示槽 (/scoreboard 与插件共用同一份持久状态)
        com.CharunCore.server.world.ScoreBoard.syncTo(this);

        // Keep-alive scheduler: 每秒探测, 60 秒无应答判超时断开。
        // #7: 大量区块下发时客户端网络线程被压缩/解码堵住, 应答会延迟到 30s+,
        // 曾被误判超时踢出("生成大量区块时总是莫名断开") -> 区块队列积压期间豁免超时。
        ctx.executor().scheduleAtFixedRate(() -> {
            if (ctx.channel().isActive()) {
                long now = System.currentTimeMillis();
                if (now - lastKeepaliveResponse > 60000) {
                    boolean chunkBurst = !pendingChunkSends.isEmpty();
                    if (chunkBurst) {
                        lastKeepaliveResponse = now - 45000; // 积压期间续期, 不累计到下次
                        return;
                    }
                    System.out.println("[网络] " + username + " keep-alive 超时, 断开连接");
                    ctx.close();
                    return;
                }
                sendPacket(ctx, 0x2B, pb -> pb.writeLong(now));
            }
        }, 5, 1, java.util.concurrent.TimeUnit.SECONDS);

        // #11 周期性自动存档: 原版每 ~30s 自动保存玩家数据, 防止退出/崩溃时物品栏丢失
        // (曾仅在 channelInactive 保存一次 -> 服务端强杀/断电时创造模式刚拿的物品不落盘)。
        ctx.executor().scheduleAtFixedRate(() -> {
            if (ctx.channel().isActive() && data != null) {
                savePlayerData();
            }
        }, 30, 30, java.util.concurrent.TimeUnit.SECONDS);

        // Join message (AFTER login is fully sent)
        var joinEvent = EVENTS.fire(new PlayerJoinEvent(
                this, username + " 加入了游戏"));
        if (!joinEvent.getJoinMessage().isEmpty()) {
            broadcastSystemMessage(joinEvent.getJoinMessage(), "yellow");
        }
    }

    // =========================================================================
    // CHUNK LOADING
    // =========================================================================

    private void sendInitialChunks(ChannelHandlerContext ctx) {
        // 区块中心一律用 Math.floor 再 >>4：`(int) -0.5` 向零取整得 0，
        // 会把负坐标玩家定位到错误的区块(与 updateViewCentre 保持同一口径)。
        int centerX = (int) Math.floor(x) >> 4, centerZ = (int) Math.floor(z) >> 4;
        System.out.println("[区块] 初始加载区块中心 (" + centerX + "," + centerZ + ") 坐标 (" + (int)x + "," + (int)z + ") 维度=" + this.currentDim);
        // update_view_position (0x5C): 告知客户端初始区块中心
        sendPacket(ctx, 0x5C, pb -> { pb.writeVarInt(centerX); pb.writeVarInt(centerZ); });
        // ChunkBatchStart (0x0C): 进入"加载地形中"界面（必须配对 ChunkBatchFinished 才能退出）
        sendPacket(ctx, 0x0C, pb -> {});

        DimensionType sendDim = this.currentDim;

        // ---- 同步立即发送中心区块（客户端"加载地形中"的解除关键）----
        try {
            Chunk centerChunk = WorldManager.getChunk(sendDim, centerX, centerZ);
            FluidEngine.scheduleChunkFluids(sendDim, centerChunk);
            long cKey = ((long)centerX << 32) | ((long)centerZ & 0xFFFFFFFFL);
            loadedChunks.add(cKey);
            sendPacket(ctx, 0x2C, pb -> ChunkEncoder.writeChunkPacket(pb, centerChunk));
            ctx.flush();
            System.out.println("[区块] 中心区块 (" + centerX + "," + centerZ + ") 已同步发送, sections=" + centerChunk.getSectionCount());
        } catch (Exception e) {
            System.err.println("[区块] 中心区块发送异常: " + e.getMessage());
            e.printStackTrace();
        }

        // ---- 其余区块入队, 由 tickSurvival 的 pumpChunkSends 每 tick 限量发送 ----
        // Bug44: 曾一次性把全部视距区块丢进 IO 线程同步生成+压缩 -> 进服初期帧率剧烈波动。
        int radius = effectiveViewDistance();
        java.util.List<long[]> order = new java.util.ArrayList<>();
        // ★★★【区块缺失修复 · 2026-10-18】旧实现用 `d` 扫两段来枚举 dx：
        //   `int dx = (d <= radius) ? -d : d - radius - 1;`
        //   d=r+1 时又得到 0（重复中心列），且最大只到 r-1
        //   ⇒ **`dx = +r` 那一整列（2r+1 个区块）永远不入队**，
        //   实机表现就是"某个方向上整条视距都是透明的"。
        //   改为直接枚举 dx,dz ∈ [-r,r]（与 updateViewCentre 同一口径），
        //   并抽成 `viewOffsets(radius)` 以便用例把"覆盖完整"钉死。
        for (int[] off : viewOffsets(radius)) {
            int nx = centerX + off[0], nz = centerZ + off[1];
            long key = ((long) nx << 32) | (nz & 0xFFFFFFFFL);
            if (!loadedChunks.contains(key) && !queuedChunkKeys.contains(key)) {
                order.add(new long[]{(long) off[0] * off[0] + off[1] * off[1], key, nx, nz});
            }
        }
        order.sort((a, b) -> Long.compare(a[0], b[0]));
        for (long[] e : order) {
            queuedChunkKeys.add(e[1]);
            pendingChunkSends.add(new long[]{e[1], e[2], e[3]});
        }
        // ChunkBatchFinished: ★ batchSize 的语义是"**本批实际发出的区块数**"，
        // 不是"应发的总区块数"（反编译原版 PlayerChunkSender(ayd).sendNextChunks:
        // `$$5.b(new ado($$4.size()))` —— 传入的就是本批 for 循环真正发出去的条数）。
        //
        // #24 根因：此处曾写 `fc + 1`（视距内全部区块数）。客户端 ClientChunkCache 用
        // batchSize 累加"已接收"、据此计算加载进度；写总量而实际此刻只发出了中心块 1 个
        // → 客户端认为还差几百个区块没到 → "加载地形中"界面永远填不满 → 重进卡加载页
        // （终端却显示所有区块已加载完，因为服务端确实把包都排进队列了）。
        //
        // 修复：本批实际只同步发了中心块 1 个，故 batchSize = 1；其余区块随后每 tick
        // 由 pumpChunkSends 以独立批次流式补发，每次也各自配一对 Start/Finished。
        final DimensionType batchDim = sendDim;
        ctx.executor().execute(() -> {
            if (this.currentDim == batchDim && ctx.channel().isActive()) {
                sendPacket(ctx, 0x0B, pb -> pb.writeVarInt(1));
                System.out.println("[区块] 初始批次完成: 本批发出 1 个(中心块), 其余 "
                    + order.size() + " 个走流式批次, 维度=" + batchDim);
            }
        });
    }

    // =========================================================================
    // CONFIG PACKETS
    // =========================================================================

    private void sendConfigPackets(ChannelHandlerContext ctx) {
        sendPacket(ctx, 0x0E, pb -> {
            pb.writeVarInt(1);
            pb.writeString("minecraft"); pb.writeString("core"); pb.writeString("1.21.11");
        });
        RegistryHelper.sendAllDumpedRegistries((pid, action) -> sendPacket(ctx, pid, action));
        File tagsFile = new File("dumped_registries/tags.bin");
        if (tagsFile.exists()) {
            try {
                byte[] tagsData = Files.readAllBytes(tagsFile.toPath());
                sendPacket(ctx, 0x0D, pb -> pb.writeRawBytes(tagsData));
            } catch (Exception e) { e.printStackTrace(); }
        }
        sendPacket(ctx, 0x03, pb -> {});
    }

    // =========================================================================
    // PLAYER DATA
    // =========================================================================

    private void loadPlayerData() {
        this.data = PlayerDataManager.load(uuid);
        if (this.data == null) this.data = new PlayerData();
        StatisticsManager.preload(this.uuid);
        this.x = data.x; this.y = data.y; this.z = data.z;
        this.gameMode = data.gameMode;
        this.currentDim = switch (data.dimension == null ? "" : data.dimension) {
            case "minecraft:the_nether" -> DimensionType.THE_NETHER;
            case "minecraft:the_end" -> DimensionType.THE_END;
            default -> DimensionType.OVERWORLD;
        };

        if (!data.spawnInitialized) {
            double[] sp = WorldManager.resolveWorldSpawn();
            this.currentDim = DimensionType.OVERWORLD;
            this.gameMode = ServerConfig.defaultGameModeId();
            data.gameMode = this.gameMode;
            this.x = sp[0]; this.y = sp[1]; this.z = sp[2];
            data.x = this.x; data.y = this.y; data.z = this.z;
            data.spawnInitialized = true;
            System.out.println("[登录] " + username + " 首次进服, 出生点 ("
                    + (int) this.x + ", " + (int) this.y + ", " + (int) this.z + ")");
        } else {
            ensureNotTrapped();
        }
    }

    /** 若玩家保存的位置被方块埋住或悬在虚空, 就地拉到该 XZ 的安全高度。 */
    private void ensureNotTrapped() {
        int bx = (int) Math.floor(this.x), by = (int) Math.floor(this.y), bz = (int) Math.floor(this.z);
        if (by < currentDim.minY || by > currentDim.minY + currentDim.height - 3) {
            this.y = findSafeArrivalY(currentDim, bx, bz);
            this.data.y = this.y;
            return;
        }
        if (isSuffocating(currentDim, bx, by, bz)) {
            double safe = findSafeArrivalY(currentDim, bx, bz);
            System.out.println("[登录] " + username + " 位置被埋 (" + bx + "," + by + "," + bz
                    + "), 已上移到 y=" + (int) safe);
            this.y = safe;
            this.data.y = safe;
        }
    }

    private boolean isSuffocating(DimensionType dim, int bx, int by, int bz) {
        // 仅当脚部与眼睛两格都是实心方块时才算被埋(登录防卡墙用)。
        // 眼睛格用 by+1 (站立时眼睛约在脚部之上 1~2 格), 不把单独脚部实心地面误判为窒息。
        return isSolidOpaque(WorldManager.getBlockState(dim, bx, by, bz))
                && isSolidOpaque(WorldManager.getBlockState(dim, bx, by + 1, bz));
    }

    private boolean isSolidOpaque(int stateId) {
        return BlockStateHelper.isSolidOpaque(stateId);
    }

    /** 放置目标格是否可放入: 空气/液体/非实心(草/花/火把等可替换)才允许。 */
/** 放置目标格是否可放入: 空气/液体/可替换(草、花、雪层等)才允许。
     *  原 !isSolidOpaque 过宽: 火/火把/红石粉等我非完整方块也可放入 -> "火焰堆叠/隔空放非完整方块"。 */
    private boolean canPlaceInto(int stateId) {
        // 原版: 只能放入空气/水/岩浆/可替换方块(草、花、雪层、菌丝等)。
        // 原 !isSolidOpaque 过宽: 火/火把/红石粉等非完整方块也算可放入 -> "火焰堆叠/隔空放非完整方块"。
        if (stateId == 0) return true;
        String n = BlockStateHelper.getName(stateId);
        if (n == null || n.equals("air") || n.equals("cave_air") || n.equals("void_air")) return true;
        if (n.equals("water") || n.equals("lava")) return true;
        return BlockStateHelper.isReplaceable(n);
    }

    /** Bug51: 箱子/陷阱箱相邻合并时同步原版 type 属性(single/left/right)。
     *  客户端靠该属性渲染大箱子模型, 曾不设置 → 两个箱子永远各自独立, 无法成大箱子。
     *  <p>规则全部走 {@link ContainerStore#computeChestPair}, 与打开箱子时的
     *  {@code findChestPartner} 同一实现 —— 曾在本方法内另写一份更宽松的判定(不校验
     *  邻居 facing / 邻居上方遮挡), 导致"渲染成大箱子但打开仍是 27 格"。 */
    private void updateChestType(int x, int y, int z) {
        ContainerStore.Pos self = new ContainerStore.Pos(this.currentDim, x, y, z);
        ContainerStore.ChestPair pair = ContainerStore.computeChestPair(self);
        // pair == null(上方被压住 / 邻居没了) 必须回退 single, 否则邻箱会残留 left/right
        // 变成"渲染成半截大箱子、但没有另一半"的幽灵状态。
        applyChestType(self, pair == null ? "single" : pair.myType());
        if (pair != null) {
            applyChestType(new ContainerStore.Pos(this.currentDim,
                    x + pair.dx(), y, z + pair.dz()), pair.otherType());
        }
    }

    /** 把指定箱子的 type 写成 want(非箱子时不动), 需要时广播给客户端。 */
    private void applyChestType(ContainerStore.Pos p, String want) {
        if (want == null) return;
        int st = WorldManager.getBlockState(p.dim(), p.x(), p.y(), p.z());
        String name = BlockStateHelper.getName(st);
        if (!"chest".equals(name) && !"trapped_chest".equals(name)) return;
        String cur = BlockStateHelper.getProp(st, "type");
        if (want.equals(cur)) return;
        int ns = BlockStateHelper.withProp(st, "type", want);
        if (ns == st) return;
        WorldManager.setBlock(p.dim(), p.x(), p.y(), p.z(), ns);
        broadcastBlockChange(p.dim(), p.x(), p.y(), p.z(), ns);
    }

    /** Bug60: 玩家死亡时向所有追踪者移除玩家实体模型(原版死亡动画后实体消失)。 */
    // Bug52: delayed eating/drinking state
    private long eatingFinishAt = 0L;
    private int eatingSlot = -1;
    private int eatingMode = 0; // 1=drink 2=eat

    private void tickEating() {
        if (eatingFinishAt == 0L) return;
        if (System.currentTimeMillis() < eatingFinishAt) return;
        int slot = eatingSlot;
        eatingFinishAt = 0L;
        eatingSlot = -1;
        int mode = eatingMode;
        eatingMode = 0;
        setUsingItem(false);
        if (slot < 0 || slot >= 46 || data.inventoryCounts[slot] <= 0) return;
        int itemId = data.inventoryIds[slot];
        String itemName = BlockManager.itemIdToName(itemId);
        var consumeEvent = EVENTS.fire(new com.CharunCore.server.plugin.event.events.PlayerItemConsumeEvent(this, itemName));
        if (consumeEvent.isCancelled()) return;
        sendSoundAt("minecraft:entity.player.burp", x, y, z, 0.5f, 1.0f);
        if (mode == 1) {
            String pt = canonicalPotionValue(data.inventoryPotion[slot]);
            if (pt != null) {
                for (String e : pt.split(",")) {
                    String[] kv = e.split("\\|");
                    if (kv.length >= 3) {
                        try { addEffect(kv[0], Integer.parseInt(kv[1]), Integer.parseInt(kv[2])); }
                        catch (NumberFormatException ignored) {}
                    }
                }
            }
            data.inventoryCounts[slot]--;
            if (data.inventoryCounts[slot] <= 0) {
                data.inventoryIds[slot] = 0;
                data.inventoryEnchants[slot] = new java.util.HashMap<>();
                data.inventoryPotion[slot] = null;
            }
            giveItem(BlockManager.getItemIdByName("glass_bottle"), 1);
            sendInventoryUpdate();
            return;
        }
        // 蜂蜜瓶: 原版不回饥饿值但会清中毒, 所以必须排在 foodValue<=0 提前返回之前
        if (itemName.equals("honey_bottle")) {
            removeEffect("poison");
        }
        int foodValue = getFoodValue(itemName);
        if (foodValue <= 0) return;
        data.food = Math.min(20, data.food + foodValue);
        // 原版饱和度回复量 = foodPoints * saturationModifier * 2 (曾漏掉 *2 -> 所有食物只回一半饱和)
        data.saturation = Math.min(data.food,
            data.saturation + foodValue * getSaturationModifier(itemName) * 2.0f);
        if (itemName.equals("golden_apple") || itemName.equals("enchanted_golden_apple")) {
            health = Math.min(effectiveMaxHealth(), health + 4.0f);
            if (itemName.equals("enchanted_golden_apple")) {
                addEffect("regeneration", 1, 600);
                addEffect("absorption", 3, 4800);
                addEffect("resistance", 0, 6000);
                addEffect("fire_resistance", 0, 6000);
            } else {
                addEffect("regeneration", 1, 100);
                addEffect("absorption", 0, 2400);
            }
        }
        if (itemName.equals("rotten_flesh") || itemName.equals("spider_eye")
            || itemName.equals("poisonous_potato")) {
            addExhaustion(2.0f);
        }
        if (itemName.equals("chorus_fruit")) {
            chorusFruitTeleport();
        }
        sendHealthUpdate();
        data.inventoryCounts[slot]--;
        if (data.inventoryCounts[slot] <= 0) {
            data.inventoryIds[slot] = 0;
        }
        if (itemName.endsWith("_bucket") && !itemName.equals("milk_bucket")) {
            giveItem(BlockManager.getItemIdByName("bucket"), 1);
        }
        AdvancementManager.onConsumeItem(this, itemName);
        sendInventoryUpdate();
    }

    /** 玩家投掷风弹 (wind_charge)。 */
    private void throwWindCharge() {
        double yawRad = Math.toRadians(this.yaw);
        double pitchRad = Math.toRadians(this.pitch);
        double dx = -Math.sin(yawRad) * Math.cos(pitchRad);
        double dy = -Math.sin(pitchRad);
        double dz = Math.cos(yawRad) * Math.cos(pitchRad);
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6) return;
        double speed = 1.1;
        com.CharunCore.server.world.entity.WindChargeEntity wc =
                new com.CharunCore.server.world.entity.WindChargeEntity(
                        EntityManager.allocateId(),
                        this.x, this.y + 1.5, this.z,
                        dx / len * speed, dy / len * speed, dz / len * speed, false);
        wc.dim = this.currentDim;
        wc.playerOwner = this;
        EntityManager.addEntity(wc);
        sendSoundAt("minecraft:entity.wind_charge.throw", this.x, this.y + 1.5, this.z, 0.7f, 1.0f);
    }

    /** Bug52: throw splash/lingering potion. */
    private void throwPotion(boolean lingering) {
        double yawRad = Math.toRadians(this.yaw);
        double pitchRad = Math.toRadians(this.pitch);
        double dx = -Math.sin(yawRad) * Math.cos(pitchRad);
        double dy = -Math.sin(pitchRad);
        double dz = Math.cos(yawRad) * Math.cos(pitchRad);
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6) return;
        double speed = 0.5;
        int slot = 36 + heldItemSlot;
        PotionEntity pot = new PotionEntity(EntityManager.allocateId(),
            lingering ? "lingering_potion" : "splash_potion",
            this.x, this.y + 1.5, this.z,
            dx / len * speed, dy / len * speed + 0.1, dz / len * speed,
            this, lingering, canonicalPotionValue(data.inventoryPotion[slot]));
        EntityManager.addEntity(pot);
        sendSoundAt("minecraft:entity.potion.throw", this.x, this.y + 1.5, this.z, 0.5f, 0.5f);
    }

    // Bug59: ongoing survival dig crack sync
    private int digProgressX, digProgressY, digProgressZ;
    private long digProgressStart;
    private float digProgressDurMs;
    private int digProgressStage = -1;

    private void clearDigProgress() {
        if (digProgressDurMs > 0.0f) {
            broadcastBlockBreakProgressExceptSelf(this.eid,
                digProgressX, digProgressY, digProgressZ, (byte) -1);
        }
        digProgressDurMs = 0.0f;
        digProgressStage = -1;
    }

    private void tickDigProgress() {
        if (digProgressDurMs <= 0.0f) return;
        long elapsed = System.currentTimeMillis() - digProgressStart;
        if (elapsed > digProgressDurMs + 500) {
            clearDigProgress();
            return;
        }
        int stage = (int) (elapsed / digProgressDurMs * 10.0f);
        if (stage < 0) stage = 0;
        if (stage > 9) stage = 9;
        if (stage != digProgressStage) {
            digProgressStage = stage;
            broadcastBlockBreakProgressExceptSelf(this.eid,
                digProgressX, digProgressY, digProgressZ, (byte) stage);
        }
    }

    private void despawnPlayerEntityForTrackers() {
        for (NetworkHandler p : players.values()) {
            if (p == this || p.ctx == null || p.currentDim != this.currentDim) continue;
            p.sendPacket(p.ctx, 0x4B, pb -> {
                pb.writeVarInt(1);
                pb.writeVarInt(this.eid);
            });
        }
    }

    /** 目标格是否落在玩家碰撞箱(AABB)内, 防止把方块放进自己身体。 */
    private boolean intersectsPlayer(int bx, int by, int bz) {        double pminX = x - 0.3, pmaxX = x + 0.3;
        double pminZ = z - 0.3, pmaxZ = z + 0.3;
        double pminY = y, pmaxY = y + 1.8;
        return (bx + 1 > pminX && bx < pmaxX)
            && (bz + 1 > pminZ && bz < pmaxZ)
            && (by + 1 > pminY && by < pmaxY);
    }

    /** Bug54: 目标格是否与同维度任意实体碰撞箱相交(原版 isUnobstructed 语义, 包含放置者自己:
     *  原版不能把有碰撞的方块放进自己的碰撞箱)。物品/经验球/箭等不阻挡放置。 */
    private boolean intersectsAnyEntity(int bx, int by, int bz) {
        double minX = bx, maxX = bx + 1, minY = by, maxY = by + 1, minZ = bz, maxZ = bz + 1;
        for (NetworkHandler p : players.values()) {
            if (p == null || p.ctx == null || !p.ctx.channel().isActive()) continue;
            if (p.currentDim != this.currentDim) continue;
            if (p.x + 0.3 > minX && p.x - 0.3 < maxX
                    && p.z + 0.3 > minZ && p.z - 0.3 < maxZ
                    && p.y + 1.8 > minY && p.y < maxY) return true;
        }
        for (com.CharunCore.server.world.entity.Entity e : com.CharunCore.server.world.entity.EntityManager.getEntities().values()) {
            if (e == null || e.dim != this.currentDim) continue;
            if (e instanceof com.CharunCore.server.world.entity.ItemEntity) continue;
            if (e instanceof com.CharunCore.server.world.entity.ArrowEntity) continue;
            if (e instanceof com.CharunCore.server.world.entity.ExperienceOrbEntity) continue;
            double half = e.width / 2.0;
            if (e.x + half > minX && e.x - half < maxX
                    && e.z + half > minZ && e.z - half < maxZ
                    && e.y + e.height > minY && e.y < maxY) return true;
        }
        return false;
    }

    /** 该非完整方块是否需要实心支撑才能放置(原版 canSurvive)。统一走 SupportEngine。 */
    private static boolean blockNeedsSupport(String name) {
        return com.CharunCore.server.world.SupportEngine.needsSupport(name);
    }

    /** 某方块是否可为非完整方块提供支撑(原版 canSurvive 的近似)。统一走 SupportEngine。 */
    private static boolean isSupportBlock(int state) {
        return com.CharunCore.server.world.SupportEngine.isSupportBlock(state);
    }

    /** 校验非完整方块的支撑面。clicks = 被点击的方块(state), 用于墙面支撑。统一走 SupportEngine。 */
    private boolean hasPlacementSupport(int ppX, int ppY, int ppZ, String blockName, int clickedState) {
        if (!blockNeedsSupport(blockName)) return true;
        // ★ 用**待放置的 state** 判定（原版 canSurvive 是 per-state 的）：
        //   上半段看正下方同方块、墙面挂件看 facing 反方向、吊挂看上方。
        if (clickedState != 0) {
            return com.CharunCore.server.world.SupportEngine
                .hasSupportState(this.currentDim, ppX, ppY, ppZ, clickedState);
        }
        return com.CharunCore.server.world.SupportEngine.hasSupport(this.currentDim, ppX, ppY, ppZ, blockName);
    }

    /** Bug34: 移动包坐标合法性 —— 非有限值/极端越界一律拒收，高空正常/异常飞行 Y 不再被 +/-2048 截断触发脱节假死。 */
    private static boolean validPlayerPos(double rx, double ry, double rz) {
        return Double.isFinite(rx) && Double.isFinite(ry) && Double.isFinite(rz)
            && Math.abs(rx) <= 3.0e7 && Math.abs(rz) <= 3.0e7
            && ry > -4096.0 && ry < 3.2e7;
    }

    /** 停服时刷盘所有在线玩家档案与统计, 防止最后 30s 内的物品栏/位置丢失。 */
    public static void saveAllOnlinePlayers() {
        for (NetworkHandler p : players.values()) {
            try { p.savePlayerData(); } catch (Throwable ignored) {}
        }
    }

    private void savePlayerData() {
        if (this.data == null || this.uuid == null) return;
        // Bug34: 绝不把非有限坐标写进 playerdata(否则重启后玩家出生在 NaN, 物理坏死)。
        if (Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)) {
            data.x = x; data.y = y; data.z = z;
        }
        data.gameMode = this.gameMode;
        data.dimension = this.currentDim.key;
        data.username = this.username;
        PlayerDataManager.save(uuid, data);
        StatisticsManager.saveAll();
    }

    // =========================================================================
    // PACKET SENDER
    // =========================================================================

    /**
     * Sends a packet to the client.
     *
     * Format: [VarInt(bodyLen) | VarInt(packetId) | payload]
     *
     * Uses a single contiguous ByteBuf to avoid the wrappedBuffer refCount bug
     * that caused IllegalReferenceCountException: refCnt: 0.
     */
    private static final boolean PACKET_LOG = Boolean.parseBoolean(System.getProperty("charun.debugPkt", "0"));
    private int pktSeq = 0;

    public void sendPacket(ChannelHandlerContext ctx, int id, java.util.function.Consumer<PacketBuffer> action) {
        // 【修复】ctx 可能为 null：玩家断开后 ctx 被置空，但广播（实体生成/移动等）
        // 仍可能在本 tick 内遍历到该玩家 → 原先直接 ctx.writeAndFlush 抛 NPE，
        // 被实体 tick 的 try/catch 吞成海量 "[实体] tick 异常" 日志（无头测试下每 tick 数千条）。
        if (ctx == null) return;
        // 1. Write body (packetId + payload) into a temporary buffer
        ByteBuf bodyBuf = Unpooled.buffer();
        PacketBuffer bodyPb = new PacketBuffer(bodyBuf);
        bodyPb.writeVarInt(id);
        action.accept(bodyPb);
        int bodyLen = bodyBuf.readableBytes();



        if (PACKET_LOG && ctx != null) {
            System.out.println("[pkt] seq=" + (pktSeq++) + " id=0x" + Integer.toHexString(id)
                + " bodyLen=" + bodyLen + " player=" + username);
        }

        // 2. Write header (length VarInt) + body into the final buffer,
        //    applying zlib framing when compression has been negotiated.
        ByteBuf out = Unpooled.buffer();
        PacketBuffer outPb = new PacketBuffer(out);
        int threshold = this.compressionThreshold;
        if (threshold >= 0) {
            if (bodyLen >= threshold) {
                byte[] compressed = Compression.compress(bodyBuf);
                outPb.writeVarInt(PacketBuffer.varIntSize(bodyLen) + compressed.length);
                outPb.writeVarInt(bodyLen);
                out.writeBytes(compressed);
            } else {
                outPb.writeVarInt(bodyLen + 1);
                outPb.writeVarInt(0);
                out.writeBytes(bodyBuf);
            }
        } else {
            outPb.writeVarInt(bodyLen);
            out.writeBytes(bodyBuf);
        }
        bodyBuf.release(); // temp buffer no longer needed

        // 3. #4: 用 write() 入队而非 writeAndFlush()。
        //
        // 【根因】旧实现每发一个包就 writeAndFlush 一次 —— flush() 会立刻把 TCP 缓冲区
        // 推给网卡（绕过 Nagle 合并）。一个世界 tick 内可能产生几十上百个包（实体移动/
        // 块更新/区块数据/音效…），于是变成 N 次系统调用 + N 个 TCP 小包。客户端在某一帧
        // 突然收到成堆的包 → 卡一下；下一 tick 又几乎空闲 → 帧率飙高。正是玩家实测的
        // "帧率忽高忽低，一会 400 一会 30"（#4）的锯齿来源。
        //
        // 【修复】tick 线程内只入队，等本 tick 末尾由 flushAllConnections() 统一 flush
        // 一次 —— Netty 的 ChannelOutboundBuffer 会把相邻小包合并成一个大包，
        // 系统调用与 TCP 段数都降一个数量级。
        //
        // IO 线程路径（响应客户端点击/移动包）必须**立即 flush**，否则交互会有 50ms 级延迟，
        // 因为那种场景没有"tick 末尾"这个汇合点。
        ctx.write(out);
        if (!WorldManager.isOnTickThread()) {
            STAT_IMMEDIATE_FLUSH.incrementAndGet();
            ctx.flush();
        } else {
            STAT_TICK_WRITES.incrementAndGet();
        }
    }

    /**
     * #4: 出站统计（供无头测试断言"tick 内合并 flush"）。
     * 生产环境不读取，仅在测试里反射取值。
     */
    public static final java.util.concurrent.atomic.AtomicLong STAT_IMMEDIATE_FLUSH =
            new java.util.concurrent.atomic.AtomicLong();
    /** #4: tick 上下文内的出站包计数（这些包不立即 flush）。 */
    public static final java.util.concurrent.atomic.AtomicLong STAT_TICK_WRITES =
            new java.util.concurrent.atomic.AtomicLong();
    /** #4: {@link #flushAllConnections()} 实际触发的 flush 次数。 */
    public static final java.util.concurrent.atomic.AtomicLong STAT_BATCH_FLUSH =
            new java.util.concurrent.atomic.AtomicLong();

    /**
     * #4: 把某连接已入队的出站包统一 flush 一次。
     *
     * <p>由世界 tick 末尾对每个在线玩家调用；配合 {@link #sendPacket} 的
     * "tick 内只 write 不 flush" 策略，把一整个 tick 的包合并成尽量少的 TCP 段。
     */
    public void flushConnection() {
        ChannelHandlerContext c = this.ctx;
        if (c == null) return;
        try {
            c.flush();
            STAT_BATCH_FLUSH.incrementAndGet();
        } catch (Throwable ignored) {
            // 连接可能在 flush 前已断开；忽略即可（下一 tick 的 isActive 判定会剔除）
        }
    }

    /** #4: 对全部在线玩家统一 flush（世界 tick 末尾调用一次）。 */
    public static void flushAllConnections() {
        for (NetworkHandler p : players.values()) {
            p.flushConnection();
        }
    }

    /** 完整消费一个 DataComponentPatch(774 ItemStack 协议): added 组件数 + 每组件(type+dataLen+data) + removed 组件数 + 每组件 type。 */
    private static void skipComponentPatch(PacketBuffer in) {
        int added = in.readVarInt();
        for (int c = 0; c < added; c++) {
            in.readVarInt();                 // component type
            int len = in.readVarInt();       // data length
            in.getBuffer().skipBytes(len);   // data
        }
        int removed = in.readVarInt();
        for (int c = 0; c < removed; c++) {
            in.readVarInt();                 // component type
        }
    }

    /**
     * 跳过一个 1.21.11 HashedStack（用于 serverbound_container_click 等包）。
     * 线格式：Optional byte(0=空/1=有) → 若有则 [item(varint) + count(varint) + HashedPatchMap]。
     * HashedPatchMap = addedMap(size + {compType(varint), hash(int)}*) + removedSet(size + {compType(varint)}*)。
     */
    private static int skipHashedStack(PacketBuffer in) {
        int present = in.readByte() & 0xFF; // Optional: 0=empty, 1=present
        if (present == 0) return 0;          // 空 HashedStack
        int itemId = in.readVarInt();         // holderRegistry(ITEM) → 实际就是 item registry id
        int count = in.readVarInt();
        // skip HashedPatchMap
        int addedCount = in.readVarInt();
        for (int i = 0; i < addedCount; i++) {
            in.readVarInt();                  // component type (registry id)
            in.readInt();                     // hash (4 bytes)
        }
        int removedCount = in.readVarInt();
        for (int i = 0; i < removedCount; i++) {
            in.readVarInt();                  // component type (registry id)
        }
        return itemId;
    }
}
