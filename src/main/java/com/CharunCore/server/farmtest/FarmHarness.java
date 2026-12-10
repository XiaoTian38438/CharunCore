package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.ServerConfig;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.FluidEngine;
import com.CharunCore.server.world.RandomTickEngine;
import com.CharunCore.server.world.RedstoneEngine;
import com.CharunCore.server.world.SpawnerSystem;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.ItemEntity;
import com.CharunCore.server.world.entity.MobEntity;
import com.CharunCore.server.world.light.LightEngine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 生电农场无头模拟测试框架。
 *
 * <p>不启动 Netty、不接客户端，直接驱动服务端各子系统 tick：
 * EntityManager / SpawnerSystem / FluidEngine / ContainerStore / RedstoneEngine /
 * RandomTickEngine / LightEngine —— 与 Main 的世界 tick 顺序完全一致。
 *
 * <p>用法：
 * <pre>
 *   FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
 *   h.buildArena(40);                 // 清空 40x40x40 并铺一层地板
 *   ... 搭机器 ...
 *   h.tick(6000);
 *   h.expect("iron_ingot 数量 > 0", h.countItems("iron_ingot") > 0);
 * </pre>
 */
public final class FarmHarness {

    // ── 静态初始化（整个 JVM 一次） ────────────────────────────────────────
    private static boolean booted = false;

    public static synchronized void boot() {
        if (booted) return;
        booted = true;
        try {
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (Throwable t) {
            System.out.println("[FarmTest] NMS bootstrap 跳过: " + t);
        }
        ServerConfig.load();
        BlockStateHelper.init();
        BlockManager.init();
        LightEngine.init();
        Main.difficulty = 2;                 // 普通难度（生电默认）
        WorldManager.setAutosave(false);     // 测试绝不落盘污染真实存档
        EntityManager.NATURAL_SPAWNING = false;  // 关掉自然刷怪，避免夜测场地自己刷怪
        System.out.println("[FarmTest] 引导完成, 种子=" + WorldManager.getSeed());
    }

    // ── 实例字段 ──────────────────────────────────────────────────────────
    public final DimensionType dim;
    public final int ox, oy, oz;             // 测试场地原点（地板上表面 = oy）
    public final NetworkHandler player;      // 假玩家（ctx=null，驱动刷怪/加载）

    private final List<String> failures = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private int checks = 0;

    public FarmHarness(DimensionType dim, int ox, int oy, int oz) {
        boot();
        this.dim = dim;
        this.ox = ox;
        this.oy = oy;
        this.oz = oz;
        this.player = addPlayer(ox + 0.5, oy + 2, oz + 0.5);
    }

    // ── 假玩家 ────────────────────────────────────────────────────────────
    public NetworkHandler addPlayer(double x, double y, double z) {
        NetworkHandler p = new NetworkHandler();
        p.uuid = UUID.randomUUID();
        p.username = "FarmBot" + (NetworkHandler.players.size() + 1);
        p.eid = EntityManager.allocateId();
        p.x = x; p.y = y; p.z = z;
        p.lastX = x; p.lastY = y; p.lastZ = z;
        p.currentDim = dim;
        p.gameMode = 0;          // 生存（刷怪/饥饿都按生存走）
        p.isDead = false;
        p.health = 20.0f;
        // 真实玩家登录时一定会装配 PlayerData；假玩家此前漏了这一步，
        // 导致所有走 data.* 的路径（护甲减伤/附魔保护/物品栏）在测试里抛 NPE。
        p.data = new com.CharunCore.server.world.PlayerData();
        p.testPlayer = true;      // 无真实连接，但"全员入睡"等统计要算上它
        NetworkHandler.players.put(p.uuid, p);
        return p;
    }

    public void removePlayers() {
        NetworkHandler.players.clear();
    }

    /**
     * 【测试】用例之间回收内存 —— 清实体 + 清区块缓存 + 清玩家 + 清容器。
     *
     * <p>背景：每个用例都会把测试场地周围区块生成并驻留、并刷出若干生物；多用例叠加后
     * 内存持续增长，最终整批测试在**末影人塔**段被 SIGTERM。此方法在各用例之间调用，
     * 把常驻状态归零（各用例会按需重新生成）。
     */
    /**
     * 发一条**真实的** `interact`（`ServerboundInteractPacket`，1.21.11 = **0x19**）包。
     *
     * <p>★ 1.21.11 的 `interact` id 是 **0x19**，不是 0x3E —— 曾有一批生物交互
     * 挂在 0x3E 上，实机里完全无响应（那条 else-if 永远不匹配）。
     * 走真实包分发才能发现这类问题；直接反射调 `handleMobInteract` 是发现不了的。
     *
     * <p>包格式：{@code varint entityId, varint action(0=INTERACT,1=ATTACK,2=INTERACT_AT),
     * [action==2 时 3 个 float], action∈{0,2} 时 varint hand, boolean usingSecondaryAction}。
     */
    public static void interactEntity(NetworkHandler p, int targetEid, boolean secondary) {
        try {
            java.lang.reflect.Method m = NetworkHandler.class.getDeclaredMethod("handlePlay",
                io.netty.channel.ChannelHandlerContext.class,
                com.CharunCore.server.network.protocol.PacketBuffer.class, int.class);
            m.setAccessible(true);
            io.netty.buffer.ByteBuf buf = io.netty.buffer.Unpooled.buffer();
            com.CharunCore.server.network.protocol.PacketBuffer pb =
                new com.CharunCore.server.network.protocol.PacketBuffer(buf);
            pb.writeVarInt(targetEid);
            pb.writeVarInt(0);                       // action = INTERACT
            pb.writeVarInt(0);                       // hand = MAIN_HAND
            pb.writeByte(secondary ? 1 : 0);         // usingSecondaryAction
            m.invoke(p, null, pb, 0x19);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static void teardownAll() {
        EntityManager.clearAll();
        WorldManager.purgeAllChunks();
        // 【#172】静态的火焰调度队列也必须清掉，否则上一个用例调度的 tick 会在
        // 下一个用例的同一坐标"迟到引爆"（单独跑绿、全量跑红）。
        // 【#172】静态的火焰调度队列也必须清掉，否则上一个用例调度的 tick 会在
        // 下一个用例的同一坐标"迟到引爆"（单独跑绿、全量跑红）。
        FluidEngine.clearScheduledTicks();
        NetworkHandler.players.clear();
        ContainerStore.clearAll();
    }

    /** 刷怪塔/末影人塔测试需要打开自然刷怪(默认关闭, 避免污染其它测试)。 */
    public void naturalSpawning(boolean on) {
        EntityManager.NATURAL_SPAWNING = on;
    }

    /**
     * 是否在 tick 中驱动假玩家的 {@code tickSurvival()}。
     *
     * <p><b>默认 false</b>（保持既有用例行为完全不变）。需要验证**玩家侧**机制时必须打开：
     * 传送门传送（站门内 80 tick 触发）、饥饿/饱和度消耗、环境伤害（溺水/岩浆/窒息/
     * 虚空）、着火、盾牌冷却等 —— 这些全在 {@code tickSurvival} 里，不驱动就是死代码。
     */
    public static volatile boolean TICK_PLAYER = false;

    // ── 世界构建 ──────────────────────────────────────────────────────────

    /** 直接写区块，不触发红石/流体/光照通知（大批量铺设用，极快）。 */
    public void rawSet(int x, int y, int z, int stateId) {
        Chunk c = WorldManager.getChunk(dim, x >> 4, z >> 4);
        c.setBlock(x & 15, y, z & 15, stateId);
    }

    public void rawSet(int x, int y, int z, String name) {
        rawSet(x, y, z, stateOf(name));
    }

    public void rawSet(int x, int y, int z, String name, Map<String, String> props) {
        rawSet(x, y, z, BlockStateHelper.getState(name, props));
    }

    public void rawFill(int x0, int y0, int z0, int x1, int y1, int z1, String name) {
        int st = stateOf(name);
        for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++)
            for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++)
                for (int y = Math.min(y0, y1); y <= Math.max(y0, y1); y++)
                    rawSet(x, y, z, st);
    }

    /** 带完整通知的放置（等价于玩家右键放方块 / 红石改动）。 */
    public void set(int x, int y, int z, String name) {
        WorldManager.setBlock(dim, x, y, z, stateOf(name));
    }

    public void set(int x, int y, int z, String name, Map<String, String> props) {
        WorldManager.setBlock(dim, x, y, z, BlockStateHelper.getState(name, props));
    }

    public void set(int x, int y, int z, int stateId) {
        WorldManager.setBlock(dim, x, y, z, stateId);
    }

    public static Map<String, String> props(Object... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), String.valueOf(kv[i + 1]));
        return m;
    }

    public int stateOf(String name) {
        int st = BlockStateHelper.getDefault(name);
        if (st < 0) throw new IllegalArgumentException("未知方块: " + name);
        return st;
    }

    public int state(int x, int y, int z) {
        return WorldManager.getBlockState(dim, x, y, z);
    }

    public String name(int x, int y, int z) {
        int s = state(x, y, z);
        return s == 0 ? "air" : String.valueOf(BlockStateHelper.getName(s));
    }

    public boolean isAir(int x, int y, int z) {
        String n = name(x, y, z);
        return n == null || n.equals("air") || n.equals("cave_air") || n.equals("void_air");
    }

    /**
     * 搭建空白测试场地：清空 (r*2+1)^2 × height 的空气盒，并在 oy-1 铺一层实心地板。
     * 同时 force-load 覆盖范围内的区块，避免 30s 卸载定时器把测试区块丢掉。
     */
    public void buildArena(int r) {
        buildArena(r, 40, "stone");
    }

    public void buildArena(int r, int height, String floorBlock) {
        int cx0 = (ox - r - 1) >> 4, cx1 = (ox + r + 1) >> 4;
        int cz0 = (oz - r - 1) >> 4, cz1 = (oz + r + 1) >> 4;
        for (int cx = cx0; cx <= cx1; cx++)
            for (int cz = cz0; cz <= cz1; cz++) {
                WorldManager.preGenerateChunk(dim, cx, cz);
                WorldManager.addForceLoad(dim, cx, cz);
            }
        rawFill(ox - r, oy, oz - r, ox + r, oy + height, oz + r, "air");
        rawFill(ox - r, oy - 1, oz - r, ox + r, oy - 1, oz + r, floorBlock);
        ensureLight(cx0, cx1, cz0, cz1);
    }

    /**
     * 重算光照。必须先 clearLight() —— 光照是"每区块只算一次"的缓存,
     * 用 rawSet 批量改方块不会自动失效(生产环境走 WorldManager.setBlock 的增量光照,
     * 不受影响), 测试里盖完屋顶必须显式作废缓存, 否则房内还是天光 15。
     */
    /** 预生成并强制加载一片区块(远离原点搭机器时用)。 */
    public void forceLoadRegion(int cx0, int cx1, int cz0, int cz1) {
        for (int cx = cx0; cx <= cx1; cx++)
            for (int cz = cz0; cz <= cz1; cz++) {
                WorldManager.preGenerateChunk(dim, cx, cz);
                WorldManager.addForceLoad(dim, cx, cz);
            }
    }

    public void ensureLight(int cx0, int cx1, int cz0, int cz1) {
        // 两趟: 先把范围内所有区块的光照作废, 再统一重算。
        // 曾"边清边算" -> 先算的区块会从"还没作废"的邻居导入过期光照
        // (盖屋顶后屋内仍是天光 15 的根因)。
        for (int cx = cx0; cx <= cx1; cx++)
            for (int cz = cz0; cz <= cz1; cz++) {
                Chunk c = WorldManager.getChunkCached(dim, cx, cz);
                if (c != null) c.clearLight();
            }
        for (int cx = cx0; cx <= cx1; cx++)
            for (int cz = cz0; cz <= cz1; cz++) {
                Chunk c = WorldManager.getChunkCached(dim, cx, cz);
                if (c != null) c.ensureLight();
            }
    }

    public void ensureLightAround(int r) {
        ensureLight((ox - r) >> 4, (ox + r) >> 4, (oz - r) >> 4, (oz + r) >> 4);
    }

    // ── 垂直扫描（用于"落点必须在露天地表"类断言） ─────────────────────────

    /**
     * 在给定维度/坐标扫描整根竖直柱，返回自下而上**每一个固体方块**的 y 列表。
     *
     * <p>用途：判断某个落点是否位于"露天地表"——原版把玩家放在 {@code MOTION_BLOCKING}
     * 高度图上，只可能落在柱中**最高的那块**实心方块之上；若落在更低的实心方块上，
     * 说明上方还有方块挡着，人是在洞里/埋在地下（#38 的症状）。
     */
    public static List<Integer> solidColumn(DimensionType dim, int x, int z) {
        List<Integer> ys = new ArrayList<>();
        int top = dim.minY + dim.height - 1;
        for (int y = dim.minY; y <= top; y++) {
            if (WorldManager.getBlockState(dim, x, y, z) != 0) ys.add(y);
        }
        return ys;
    }

    /** 该柱中最高的固体方块（没有则返回 {@link Integer#MIN_VALUE}）。 */
    public static int topSolidY(DimensionType dim, int x, int z) {
        List<Integer> ys = solidColumn(dim, x, z);
        return ys.isEmpty() ? Integer.MIN_VALUE : ys.get(ys.size() - 1);
    }

    /**
     * 该柱在 {@code [fromY, toY]} 高度带内是否存在"可站人"的空腔
     * （即 y 与 y+1 为空气、y-1 为实心 —— 与 {@code findSafeArrivalY} 的判定同源）。
     */
    public static boolean hasOpenPocket(DimensionType dim, int x, int z, int fromY, int toY) {
        for (int y = fromY; y <= toY; y++) {
            if (isStandable(dim, x, y, z)) return true;
        }
        return false;
    }

    /** y 处能否站人：脚格/头格为空气，脚下为实心。 */
    public static boolean isStandable(DimensionType dim, int x, int y, int z) {
        return WorldManager.getBlockState(dim, x, y, z) == 0
            && WorldManager.getBlockState(dim, x, y + 1, z) == 0
            && WorldManager.getBlockState(dim, x, y - 1, z) != 0;
    }

    /**
     * 该柱中**最高**的可站人位置（露天地表）。
     * 它应等于 {@link #topSolidY} —— 若某柱存在"比最高实心块更低的可站位置"，
     * 说明地下还有空腔（即老实现会误判成洞穴落点）。
     */
    public static int highestStandableY(DimensionType dim, int x, int z) {
        for (int y = dim.minY + dim.height - 2; y > dim.minY; y--) {
            if (isStandable(dim, x, y, z)) return y;
        }
        return Integer.MIN_VALUE;
    }

    /**
     * 该柱中**除露天地表外**是否还存在地下空腔（洞穴）。
     *
     * <p>判定：从最高可站位置往下的任意一个可站位置，其**头顶之上仍有实心方块**
     * （即被"封在洞里"）。只检查 y+2 是不够的 —— 空腔底面（如洞穴地板）上方
     * 通常还有好几格空气，直到顶板才见实心。
     */
    public static boolean hasUndergroundPocket(DimensionType dim, int x, int z) {
        int surface = highestStandableY(dim, x, z);
        if (surface == Integer.MIN_VALUE) return false;
        int top = dim.minY + dim.height - 1;
        for (int y = surface - 1; y > dim.minY; y--) {
            if (!isStandable(dim, x, y, z)) continue;
            for (int up = y + 2; up <= top; up++) {
                if (WorldManager.getBlockState(dim, x, up, z) != 0) return true;   // 被封在洞里
            }
        }
        return false;
    }

    // ── tick ──────────────────────────────────────────────────────────────

    /** 驱动 n 个游戏刻（与 Main 的世界 tick 子系统顺序一致）。 */
    public void tick(int n) {
        for (int i = 0; i < n; i++) tickOnce();
    }

    public void tickOnce() {
        // 【#102】与主循环逐项对齐：`Main.scheduleWorldTask` 的冻结闸门在这里也要有，
        //   否则 `/tick freeze` 在无头环境里无法验证（A4：harness 必须与 Main 主循环对齐）。
        if (!com.CharunCore.server.TickController.beginTick()) return;
        Main.worldAge++;
        Main.dayTime = (Main.dayTime + 1) % 24000;
        WorldManager.markTickThread();
        try {
            EntityManager.tick();
            SpawnerSystem.tick();
            // ★ 与 Main 主循环对齐：`runGuarded("EndDragonFight", EndDragonFight::tick)`。
            //   漏掉它会让 Boss 血条刷新与 `checkRespawn`（四水晶复活）在测试里**永远不跑**，
            //   导致"无法复活末影龙"这类问题在无头测试中无法复现/验证。
            com.CharunCore.server.world.entity.EndDragonFight.tick();
            FluidEngine.tick();
            ContainerStore.tick();
            RedstoneEngine.tick();
            RandomTickEngine.tick();
            LightEngine.tick();
        } finally {
            WorldManager.unmarkTickThread();
        }
        // 玩家侧逻辑（传送门/饥饿/环境伤害…）不在世界 tick 里，需显式驱动
        if (TICK_PLAYER && player != null) {
            try { player.tickSurvival(); } catch (Throwable t) {
                System.err.println("[FarmTest] tickSurvival 异常: " + t);
            }
        }
    }

    // ── 实体 ──────────────────────────────────────────────────────────────

    public MobEntity spawnMob(String type, int x, int y, int z) {
        MobEntity m = new MobEntity(EntityManager.allocateId(), type, x + 0.5, y, z + 0.5);
        m.dim = dim;
        EntityManager.addEntity(m);
        return m;
    }

    public com.CharunCore.server.world.entity.MinecartEntity spawnMinecart(
            String variant, int x, int y, int z) {
        com.CharunCore.server.world.entity.MinecartEntity mc =
                new com.CharunCore.server.world.entity.MinecartEntity(
                        EntityManager.allocateId(), variant, x + 0.5, y + 0.1, z + 0.5);
        mc.dim = dim;
        EntityManager.addEntity(mc);
        return mc;
    }

    public ItemEntity dropItem(int x, int y, int z, String itemName, int count) {
        int id = BlockManager.getItemIdByName(itemName);
        ItemEntity ie = new ItemEntity(EntityManager.allocateId(), x + 0.5, y + 0.5, z + 0.5, id, count);
        ie.dim = dim;
        // 测试用: 清除构造时的随机水平初速, 保证"投到哪一格"是确定的
        // (真实农场里水流输送的物品本来就是贴着水面平移, 不会横着乱飞)
        ie.vx = 0.0; ie.vz = 0.0; ie.vy = 0.0;
        EntityManager.addEntity(ie);
        return ie;
    }

    public List<ItemEntity> items() {
        List<ItemEntity> out = new ArrayList<>();
        for (Entity e : EntityManager.getAllEntities())
            if (e instanceof ItemEntity ie && e.dim == dim) out.add(ie);
        return out;
    }

    /** 统计场上（含容器内）某物品的总数量。 */
    public int countItems(String itemName) {
        int id = BlockManager.getItemIdByName(itemName);
        int n = 0;
        for (ItemEntity ie : items()) if (ie.itemId == id) n += ie.count;
        return n;
    }

    /** 只统计掉落物形态的物品。 */
    public int countDropped(String itemName) {
        return countItems(itemName);
    }

    public Map<String, Integer> itemHistogram() {
        Map<String, Integer> m = new HashMap<>();
        for (ItemEntity ie : items()) {
            String n = String.valueOf(BlockManager.itemIdToName(ie.itemId));
            m.merge(n, ie.count, Integer::sum);
        }
        return m;
    }

    // ── 玩家背包 / 合成 / 维度（"出生到通关"链路测试用） ──────────────────

    /** 把物品直接放进玩家背包（等价于拾取）。 */
    public void give(String itemName, int count) {
        int id = BlockManager.getItemIdByName(itemName);
        if (id <= 0) throw new IllegalArgumentException("未知物品: " + itemName);
        player.giveItem(id, count);
    }

    /** 玩家背包内某物品总数。 */
    public int invCount(String itemName) {
        int id = BlockManager.getItemIdByName(itemName);
        return id <= 0 ? 0 : player.countItem(id);
    }

    /**
     * 用合成台按「结果物品」合成一次：自动按配方扣原料、加成品。
     * 走 {@code RecipeRegistry.byResult} 的**真实配方匹配**（不硬编码产物）。
     *
     * @return 成功合成 true；找不到配方或原料不足 false
     */
    public boolean craft(String resultItemName) {
        int rid = BlockManager.getItemIdByName(resultItemName);
        if (rid <= 0) return false;
        for (com.CharunCore.server.world.RecipeRegistry.Recipe r
                : com.CharunCore.server.world.RecipeRegistry.byResult(rid)) {
            Map<Integer, Integer> need = new LinkedHashMap<>();
            for (int cell : r.grid) if (cell != 0) need.merge(cell, 1, Integer::sum);
            boolean ok = true;
            for (Map.Entry<Integer, Integer> e : need.entrySet())
                if (player.countItem(e.getKey()) < e.getValue()) { ok = false; break; }
            if (!ok) continue;
            for (Map.Entry<Integer, Integer> e : need.entrySet())
                player.consumeItem(e.getKey(), e.getValue());
            player.giveItem(rid, r.resultCount);
            return true;
        }
        return false;
    }

    /** 模拟玩家完整挖掘一次方块（走事件/掉落/统计全链路）。 */
    public void breakBlock(int x, int y, int z) { player.testBreakBlock(x, y, z); }

    /** 把背包里的物品放到主手槽（模拟玩家切换手持物品）。 */
    public void holdItem(String itemName) {
        int id = BlockManager.getItemIdByName(itemName);
        if (id <= 0) throw new IllegalArgumentException("未知物品: " + itemName);
        player.holdItem(id);
    }

    /** 模拟玩家用打火石点燃指定位置（下界传送门）。 */
    public boolean useItemOn(int x, int y, int z) { return player.testIgnitePortal(x, y, z); }

    /** 模拟玩家把末影之眼插入末地传送门框（含激活与消耗）。 */
    public boolean insertEye(int x, int y, int z) {
        int st = WorldManager.getBlockState(dim, x, y, z);
        return player.insertEyeIntoFrame(x, y, z, st);
    }

    /** 切换假玩家所在维度（传送门/传送的简化等价）。 */
    public void changeDim(DimensionType d) { player.currentDim = d; }

    /** 假玩家（供链路测试直接驱动）。 */
    public NetworkHandler player() { return player; }

    public List<MobEntity> mobs() {
        List<MobEntity> out = new ArrayList<>();
        for (Entity e : EntityManager.getAllEntities())
            if (e instanceof MobEntity m && e.dim == dim) out.add(m);
        return out;
    }

    public List<MobEntity> mobs(String type) {
        List<MobEntity> out = new ArrayList<>();
        for (MobEntity m : mobs()) if (type.equals(m.entityName)) out.add(m);
        return out;
    }

    public int countMobs(String type) { return mobs(type).size(); }

    public int countMobs() { return mobs().size(); }

    public void hurt(MobEntity m, float amount) {
        m.damage(amount, "generic");
    }

    /** 直接击杀（模拟摔落/处死机制）。 */
    public void kill(MobEntity m) {
        m.damage(1000.0f, "generic");
    }

    /**
     * 模拟**玩家**击杀。
     *
     * <p>★★★【#67】原版实体战利品表大量使用 `killed_by_player` 门（烈焰棒、末影珍珠、铁锭、
     * 凋灵骷髅头…都是"只有玩家击杀才掉"）。{@link #kill} 走的是 `damage(1000, "generic")`，
     * `lastAttacker` 为 null ⇒ 那些池整池不通过。要用玩家击杀语义的用例必须走这个入口，
     * 否则会拿到"原版本来就不该掉"的东西（或反过来误判成不掉）。
     */
    public void killByPlayer(MobEntity m) {
        m.lastAttacker = player;
        m.damage(1000.0f, "player");
    }


    public void clearEntities() {
        for (Entity e : new ArrayList<>(EntityManager.getAllEntities()))
            if (e.dim == dim) EntityManager.removeEntity(e.id);
    }

    // ── 容器 ──────────────────────────────────────────────────────────────

    public ContainerStore.ChestData chest(int x, int y, int z) {
        return ContainerStore.chest(new ContainerStore.Pos(dim, x, y, z));
    }

    public ContainerStore.FurnaceData furnace(int x, int y, int z, String type) {
        return ContainerStore.furnace(new ContainerStore.Pos(dim, x, y, z), type);
    }

    public ContainerStore.HopperData hopper(int x, int y, int z) {
        return ContainerStore.hopper(new ContainerStore.Pos(dim, x, y, z));
    }

    /** 箱子内某物品总数。ChestData.slots 布局: [2*i]=itemId, [2*i+1]=count。 */
    public int chestCount(ContainerStore.ChestData c, String itemName) {
        int id = BlockManager.getItemIdByName(itemName);
        int n = 0;
        for (int i = 0; i < 27; i++) {
            if (c.slots[2 * i] == id) n += c.slots[2 * i + 1];
        }
        return n;
    }

    public void chestPut(ContainerStore.ChestData c, int slot, String itemName, int count) {
        c.setChestSlot(slot, BlockManager.getItemIdByName(itemName), count, 0, null, null, null);
    }

    public Map<String, Integer> chestHistogram(ContainerStore.ChestData c) {
        Map<String, Integer> m = new HashMap<>();
        for (int i = 0; i < 27; i++) {
            int id = c.slots[2 * i], cnt = c.slots[2 * i + 1];
            if (id > 0 && cnt > 0) m.merge(String.valueOf(BlockManager.itemIdToName(id)), cnt, Integer::sum);
        }
        return m;
    }

    // ── 断言 / 报告 ───────────────────────────────────────────────────────

    public void expect(String what, boolean ok) {
        checks++;
        if (ok) {
            notes.add("  [PASS] " + what);
        } else {
            failures.add("  [FAIL] " + what);
            System.out.println("  [FAIL] " + what);
        }
    }

    public void note(String s) { notes.add("  [note] " + s); }

    public int failureCount() { return failures.size(); }

    public void report(String title) {
        System.out.println("\n===== " + title + " =====");
        for (String s : notes) System.out.println(s);
        if (failures.isEmpty()) {
            System.out.println("  结果: PASS (" + checks + " 项检查全通过)");
        } else {
            System.out.println("  结果: FAIL (" + failures.size() + "/" + checks + ")");
            for (String f : failures) System.out.println(f);
        }
    }

    public static void section(String s) {
        System.out.println("\n-------- " + s + " --------");
    }
}
