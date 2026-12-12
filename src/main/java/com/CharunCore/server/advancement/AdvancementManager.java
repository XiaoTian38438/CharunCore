package com.CharunCore.server.advancement;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import org.cloudburstmc.nbt.NbtMap;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * 成就系统中央协调器 (P12 best-effort 从零实现)。
 *
 * <p>职责：
 * <ol>
 *   <li><b>数据层</b>：内置少量关键 advancement 定义 (story / nether / adventure / husbandry 各一叶子成就 + 对应根节点)，
 *       形成客户端可显示的树。</li>
 *   <li><b>进度层</b>：维护每个玩家 {@link PlayerAdvancementState}，按 requirements 判定完成。</li>
 *   <li><b>触发层</b>：游戏事件 (破坏/放置/击杀/进入维度/合成) 由 NetworkHandler 调用本类的 onXxx 方法，
 *       命中后授予 criterion，首次整体完成时通过协议包 0x80 (advancements) 下发 toast。</li>
 *   <li><b>协议层</b>：按原版 1.21.11 {@code ClientboundUpdateAdvancementsPacket} 线格式编码 0x80 包
 *       (结构源自 json/1.21.11/protocol.json 的 packet_advancements，并经
 *       mapping/cfr-source 的 ClientboundUpdateAdvancementsPacket / Advancement / DisplayInfo / AdvancementProgress 核对)。</li>
 *   <li><b>持久化</b>：已授予成就 id 集合写入 PlayerData.unlockedAdvancements，随玩家数据落盘 (GSON)。</li>
 * </ol>
 *
 * <p>线程：本系统仅在 Netty IO 线程 (每连接单线程) 的事件回调中访问，STATES 用 ConcurrentHashMap 仅作防御。</p>
 */
public final class AdvancementManager {

    /** 成就包协议 id (ClientboundUpdateAdvancementsPacket = 0x80, protocol.json:10110)。 */
    private static final int PACKET_ADVANCEMENTS = 0x80;

    // ── 注册表 (内置关键成就) ───────────────────────────────────────────────
    /**
     * 树形布局坐标。★ 必须声明在 {@link #REGISTRY} **之前** —— 静态字段按文本顺序初始化，
     * `REGISTRY = loadRegistry()` 会立刻调用 {@code computeLayout}，若它还没初始化就是 null ⇒ NPE。
     */
    private static final java.util.Map<String, float[]> LAYOUT = new java.util.HashMap<>();

    private static final List<AdvancementDef> REGISTRY = loadRegistry();
    private static final Map<String, AdvancementDef> BY_ID = new java.util.HashMap<>();
    static {
        for (AdvancementDef d : REGISTRY) BY_ID.put(d.id, d);
    }

    // ── 每玩家进度 ─────────────────────────────────────────────────────────
    private static final Map<UUID, PlayerAdvancementState> STATES = new ConcurrentHashMap<>();

    private AdvancementManager() {}

    // =========================================================================
    // 生命周期
    // =========================================================================

    /**
     * 玩家登录完成、连接进入 PLAY 后调用：加载已持久化的已完成成就，并下发全量同步
     * (reset=true，含全部 advancement 映射 + 当前进度)。客户端据此构建成就树并显示已完成项。
     */
    public static void onLogin(NetworkHandler nh) {
        if (nh == null || nh.uuid == null || nh.ctx == null) return;
        PlayerAdvancementState state = new PlayerAdvancementState();
        if (nh.data != null && nh.data.unlockedAdvancements != null) {
            for (String id : nh.data.unlockedAdvancements) state.markDone(id);
        }
        STATES.put(nh.uuid, state);
        sendFullSync(nh);
    }

    /** 玩家断开时清理内存状态 (落盘由 NetworkHandler.savePlayerData 负责)。 */
    public static void onLogout(UUID uuid) {
        if (uuid != null) STATES.remove(uuid);
    }

    // =========================================================================
    // 事件入口 (由 NetworkHandler 在对应游戏事件处调用)
    // =========================================================================

    /** 破坏方块。blockName 为破坏前方块名 (来自 BlockStateHelper.getName)。 */
    public static void onBlockBreak(NetworkHandler nh, String blockName) {
        if (blockName == null) return;
        fire(nh, AdvancementTrigger.BLOCK_BREAK, def -> blockMatches(def, blockName));
    }

    /** 放置方块。blockName 为放置后方块名 (来自 BlockStateHelper.getName)。 */
    public static void onBlockPlace(NetworkHandler nh, String blockName) {
        if (blockName == null) return;
        fire(nh, AdvancementTrigger.BLOCK_PLACE, def -> blockMatches(def, blockName));
        // ★★★【#153】必须带上方块名 —— 15 条 `placed_block` 判据全部指定了具体方块
        //   （`pitcher_crop` / `wheat` / `melon_stem` / `creaking_heart` …）。
        //   旧实现用 `Ctx.none()` ⇒ **放任意方块都满足全部 15 条** ⇒
        //   实机"放一个侦测器立马解锁一堆进度"。
        fireEvent(nh, "placed_block", AdvancementCriterion.Ctx.block(blockName));
    }

    /** 击杀生物。mobType 为生物名 (如 "zombie"), 匹配 def.matchMobs (null=任意)。 */
    public static void onMobKill(NetworkHandler nh, String mobType) {
        fire(nh, AdvancementTrigger.ENTITY_KILL, def -> def.matchMobs == null
            || (mobType != null && def.matchMobs.contains(mobType)));
        if (mobType != null) {
            fireEvent(nh, "player_killed_entity", AdvancementCriterion.Ctx.entity(mobType));
        }
    }

    /** 合成物品。itemName 为合成产物名 (来自 itemIdToName)。 */
    public static void onCraftItem(NetworkHandler nh, String itemName) {
        onCraftItem(nh, itemName, null);
    }

    /** 合成物品（含配方 id）。 */
    public static void onCraftItem(NetworkHandler nh, String itemName, String recipeId) {
        if (itemName == null) return;
        fire(nh, AdvancementTrigger.CRAFT_ITEM, def -> itemMatches(def, itemName));
        String rid = recipeId != null ? recipeId : itemName;
        fireEvent(nh, "recipe_crafted", AdvancementCriterion.Ctx.itemAndRecipe(itemName, 1, rid));
        fireEvent(nh, "crafter_recipe_crafted", AdvancementCriterion.Ctx.recipe(rid));
    }

    /** 附魔物品 (附魔台/铁砧)。itemName 为被附魔物品名。 */
    public static void onEnchantItem(NetworkHandler nh, String itemName) {
        if (itemName == null) return;
        fire(nh, AdvancementTrigger.ENCHANT_ITEM, def -> true);
        fireEvent(nh, "enchanted_item", AdvancementCriterion.Ctx.item(itemName, 1));
    }

    /** 食用食物 (原版 minecraft:consume_item)。 */
    public static void onConsumeItem(NetworkHandler nh, String itemName) {
        if (itemName == null) return;
        fire(nh, AdvancementTrigger.CONSUME_ITEM, def -> itemMatches(def, itemName));
        fireEvent(nh, "consume_item", AdvancementCriterion.Ctx.item(itemName, 1));
    }

    /** 触发不死图腾。 */
    public static void onUsedTotem(NetworkHandler nh) {
        if (nh == null) return;
        fireEvent(nh, "used_totem", AdvancementCriterion.Ctx.item("totem_of_undying", 1));
    }

    /** 上床睡觉。 */
    public static void onSleepInBed(NetworkHandler nh) {
        if (nh == null) return;
        fireEvent(nh, "slept_in_bed", AdvancementCriterion.Ctx.none());
    }

    /** 酿造药水（酿造台产出/取出药水）。 */
    public static void onBrewedPotion(NetworkHandler nh) {
        if (nh == null) return;
        fireEvent(nh, "brewed_potion", AdvancementCriterion.Ctx.none());
    }

    /** 弩射击。 */
    public static void onShotCrossbow(NetworkHandler nh) {
        if (nh == null) return;
        fireEvent(nh, "shot_crossbow", AdvancementCriterion.Ctx.item("crossbow", 1));
    }

    /** 与村民交易。 */
    public static void onVillagerTrade(NetworkHandler nh) {
        if (nh == null) return;
        fireEvent(nh, "villager_trade", AdvancementCriterion.Ctx.none());
    }

    /** 钓鱼收获。 */
    public static void onFishingCaught(NetworkHandler nh, String itemName) {
        if (nh == null) return;
        fireEvent(nh, "fishing_rod_hooked",
                itemName != null ? AdvancementCriterion.Ctx.item(itemName, 1) : AdvancementCriterion.Ctx.none());
    }

    /** 召唤实体（铁傀儡/雪傀儡/凋灵/末影龙）。 */
    public static void onSummonedEntity(NetworkHandler nh, String mobType) {
        if (nh == null || mobType == null) return;
        fireEvent(nh, "summoned_entity", AdvancementCriterion.Ctx.entity(mobType));
    }

    /** 驯服动物。 */
    public static void onTameAnimal(NetworkHandler nh, String mobType) {
        if (nh == null || mobType == null) return;
        fireEvent(nh, "tame_animal", AdvancementCriterion.Ctx.entity(mobType));
    }

    /** 繁殖动物。 */
    public static void onBredAnimals(NetworkHandler nh, String mobType) {
        if (nh == null || mobType == null) return;
        fireEvent(nh, "bred_animals", AdvancementCriterion.Ctx.entity(mobType));
    }

    /** 状态效果变化（狂乱的鸡尾酒 / 为什么会变成这样呢）。 */
    public static void onEffectsChanged(NetworkHandler nh, java.util.Set<String> activeEffects) {
        if (nh == null) return;
        fireEvent(nh, "effects_changed", AdvancementCriterion.Ctx.effects(activeEffects));
    }

    /** 装桶。 */
    public static void onFilledBucket(NetworkHandler nh, String bucketItem) {
        if (nh == null || bucketItem == null) return;
        fireEvent(nh, "filled_bucket", AdvancementCriterion.Ctx.item(bucketItem, 1));
    }

    /** 对指定方块使用物品。 */
    public static void onItemUsedOnBlock(NetworkHandler nh, String blockName, String itemName) {
        if (nh == null || blockName == null) return;
        String biome = null;
        if (nh.data != null) {
            int bx = (int) Math.floor(nh.data.x), by = (int) Math.floor(nh.data.y), bz = (int) Math.floor(nh.data.z);
            com.CharunCore.server.world.chunk.Chunk chunk =
                com.CharunCore.server.world.WorldManager.getChunkCached(nh.currentDim, bx >> 4, bz >> 4);
            if (chunk != null) biome = normalizeBiomeName(chunk.getBiome(bx & 15, by, bz & 15));
        }
        fireEvent(nh, "item_used_on_block",
            new AdvancementCriterion.Ctx(itemName, itemName != null ? 1 : 0, null, null, null,
                biome, null, null, null, blockName, null, 0, null));
    }

    /** 进入特定方块（水、细雪、传送门等）。 */
    public static void onEnterBlock(NetworkHandler nh, String blockName) {
        if (nh == null || blockName == null) return;
        fireEvent(nh, "enter_block", AdvancementCriterion.Ctx.block(blockName));
    }

    /** 建造并激活信标。 */
    public static void onConstructBeacon(NetworkHandler nh, int level) {
        if (nh == null || level <= 0) return;
        fireEvent(nh, "construct_beacon", AdvancementCriterion.Ctx.beacon(level));
    }

    /** 开启带战利品表箱子/容器。 */
    public static void onContainerLoot(NetworkHandler nh, String lootTable) {
        if (nh == null || lootTable == null) return;
        fireEvent(nh, "player_generates_container_loot", AdvancementCriterion.Ctx.loot(lootTable));
    }

    /** 命中标靶方块。 */
    public static void onTargetHit(NetworkHandler nh) {
        if (nh == null) return;
        fireEvent(nh, "target_hit", AdvancementCriterion.Ctx.none());
    }

    /** 治愈僵尸村民。 */
    public static void onCuredZombieVillager(NetworkHandler nh) {
        if (nh == null) return;
        fireEvent(nh, "cured_zombie_villager", AdvancementCriterion.Ctx.none());
    }

    /** 在幽匿催发体附近击杀生物。 */
    public static void onKilledNearSculkCatalyst(NetworkHandler nh) {
        if (nh == null) return;
        fireEvent(nh, "kill_mob_near_sculk_catalyst", AdvancementCriterion.Ctx.none());
    }

    private static boolean itemMatches(AdvancementDef def, String itemName) {
        if (def.matchBlocks != null && def.matchBlocks.contains(itemName)) return true;
        if (def.matchSuffixes != null) {
            for (String sfx : def.matchSuffixes) if (itemName.endsWith(sfx)) return true;
        }
        return false;
    }

    /** 进入维度。dimKey 为目标维度 key (如 "minecraft:the_nether")。 */
    public static void onEnterDimension(NetworkHandler nh, String dimKey) {
        if (dimKey == null) return;
        fire(nh, AdvancementTrigger.ENTER_DIMENSION, def -> dimKey.equals(def.matchDimension));
        fireEvent(nh, "changed_dimension", AdvancementCriterion.Ctx.dim(dimKey));
    }

    // =========================================================================
    // 内部：匹配与授予
    // =========================================================================

    private static boolean blockMatches(AdvancementDef def, String blockName) {
        if (def.matchBlocks != null && def.matchBlocks.contains(blockName)) return true;
        if (def.matchSuffixes != null) {
            for (String sfx : def.matchSuffixes) if (blockName.endsWith(sfx)) return true;
        }
        return false;
    }

    private static void fire(NetworkHandler nh, AdvancementTrigger trigger, Predicate<AdvancementDef> match) {
        if (nh == null || nh.ctx == null) return;
        PlayerAdvancementState state = STATES.get(nh.uuid);
        if (state == null) return;
        for (AdvancementDef def : REGISTRY) {
            if (def.isRoot) continue;
            if (def.trigger != trigger) continue;
            if (!match.test(def)) continue;
            if (state.isDone(def.id)) continue;
            if (state.grant(def.id, def.criterionName)) {
                persist(nh, def.id);
                sendProgress(nh, def);
                announce(nh, def);   // #3: 全服广播
                grantRewards(nh, def);   // 【#96】经验/配方奖励
            }
        }
    }

    /**
     * #3: 成就达成时向**全服**广播一条聊天公告（原版本人只收 toast，但公告所有人可见）。
     *
     * <p>语义取自反编译原版：
     * <pre>
     *   // PlayerAdvancementTracker#grantCriterion
     *   if (display != null &amp;&amp; display.shouldAnnounceChat()
     *           &amp;&amp; level.getGameRules().getBoolean(ANNOUNCE_ADVANCEMENTS)) {
     *       server.getPlayerList().broadcastSystemMessage(
     *           display.getType().createAnnouncement(holder, player), false);
     *   }
     * </pre>
     * 文案键 {@code chat.type.advancement.<task|goal|challenge>}（见
     * {@link AdvancementFrame#announcementSuffix()}），成就标题按原版
     * {@code chat.square_brackets} 包成 {@code [标题]}。
     */
    static void announce(NetworkHandler nh, AdvancementDef def) {
        if (def == null || !def.announceChat) return;
        String key = "chat.type.advancement." + def.frame.announcementSuffix();
        String template = ANNOUNCE_TEMPLATES.getOrDefault(key,
                "%s has made the advancement %s");

        // ★★★【#10 修复】原版公告是 `Component.translatable(key, playerName, advancementTitle)`，
        //   客户端按语言渲染（中文："<玩家> 达成了进度 [<标题>]" / 英文："... has made the advancement ..."）。
        //   旧实现把英文模板（ANNOUNCE_TEMPLATES）**拼成纯文本 extra**，中文客户端也只能显示英文。
        //   改为 `{translate: key, with: [玩家名, [标题]]}`。
        org.cloudburstmc.nbt.NbtMap nameComp = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("text", nh.username == null ? "?" : nh.username)
                .build();
        // 标题按原版 `chat.square_brackets` 包一层：`[%s]`
        org.cloudburstmc.nbt.NbtMap bracket = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("translate", "chat.square_brackets")
                .putList("with", org.cloudburstmc.nbt.NbtType.COMPOUND, java.util.List.of(
                    (def.titleTranslate && def.title != null
                        ? org.cloudburstmc.nbt.NbtMap.builder()
                            .putString("translate", def.title).build()
                        : org.cloudburstmc.nbt.NbtMap.builder()
                            .putString("text", def.title == null ? def.id : def.title)
                            .build())))
                .build();

        org.cloudburstmc.nbt.NbtMap msg = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("translate", key)
                .putList("with", org.cloudburstmc.nbt.NbtType.COMPOUND,
                    java.util.List.of(nameComp, bracket))
                .build();
        NetworkHandler.broadcastSystemMessageComponent(msg);
    }

    /**
     * #3: 成就公告模板（取自原版 {@code assets/minecraft/lang/en_us.json}，
     * 权威值经反编译 {@code net.minecraft.advancements.AdvancementType} 核对）。
     */
    private static final Map<String, String> ANNOUNCE_TEMPLATES = Map.of(
            "chat.type.advancement.task", "%s has made the advancement %s",
            "chat.type.advancement.goal", "%s has reached the goal %s",
            "chat.type.advancement.challenge", "%s has completed the challenge %s"
    );

    private static void persist(NetworkHandler nh, String advId) {
        if (nh.data != null) {
            if (nh.data.unlockedAdvancements == null) nh.data.unlockedAdvancements = new HashSet<>();
            if (nh.data.unlockedAdvancements.add(advId)) {
                // B3: 成就达成同步到控制台(玩家指令/聊天/成就控制台可见)
                System.out.println("[成就] " + nh.username + " 达成了进度 " + advId);
            }
        }
    }

    // =========================================================================
    // /advancement 命令接口
    // =========================================================================

    /** 全部成就 id(供 tab 补全与参数校验)。 */
    public static java.util.List<String> advancementIds() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (AdvancementDef d : REGISTRY) out.add(d.id);
        return out;
    }

    /**
     * #3: 供无头测试断言"根节点不会被 {@code fire()} 触发"。
     * 根节点无 criterion，{@code fire()} 里以 {@code def.isRoot} 直接跳过。
     */
    public static boolean isRootNotFired(String id) {
        AdvancementDef d = BY_ID.get(normalizeId(id));
        return d != null && d.isRoot;
    }

    /** #3: 供无头测试查询某成就的 {@code announceChat} 标志。 */
    public static boolean announceChatOf(String id) {
        AdvancementDef d = BY_ID.get(normalizeId(id));
        return d != null && d.announceChat;
    }

    /** #3: 供无头测试查询某成就的 frame（决定广播文案键）。 */
    public static AdvancementFrame frameOf(String id) {
        AdvancementDef d = BY_ID.get(normalizeId(id));
        return d == null ? null : d.frame;
    }

    /** 测试/命令用：按 id 取定义（JSON 加载后的完整定义）。 */
    public static AdvancementDef defOf(String rawId) {
        return BY_ID.get(normalizeId(rawId));
    }

    /** 测试用：给假玩家建立进度状态（等价 onLogin 的状态部分，不发包）。 */
    public static void registerStateForTest(NetworkHandler nh) {
        if (nh == null || nh.uuid == null) return;
        PlayerAdvancementState state = new PlayerAdvancementState();
        if (nh.data != null && nh.data.unlockedAdvancements != null) {
            for (String id : nh.data.unlockedAdvancements) state.markDone(id);
        }
        STATES.put(nh.uuid, state);
    }

    /** 测试用：查询某玩家是否已整体完成某进度。 */
    public static boolean isDoneForTest(NetworkHandler nh, String rawId) {
        PlayerAdvancementState st = STATES.get(nh.uuid);
        return st != null && st.isDone(normalizeId(rawId));
    }

    public static boolean criterionDoneForTest(NetworkHandler nh, String rawId, String criterion) {
        if (nh == null || criterion == null) return false;
        PlayerAdvancementState st = STATES.get(nh.uuid);
        return st != null && st.isCriterionDone(normalizeId(rawId), criterion);
    }

    /** 已加载的进度总数。 */
    public static int registrySize() {
        return REGISTRY.size();
    }

    /** 物品标签查询（转发给 ItemTagIndex，供用例验证 tag 展开是否正确）。 */
    public static boolean itemInTag(String tag, String item) {
        return ItemTagIndex.inTag(tag, item);
    }

    /** 【#96】按 id 取定义（测试/命令用）。 */
    public static AdvancementDef get(String id) { return BY_ID.get(normalizeId(id)); }

    /** 【#96】全部定义（测试用，按加载顺序）。 */
    public static java.util.List<AdvancementDef> all() { return REGISTRY; }

    /**
     * 【#96】测试钩子：直接用给定的 location 上下文触发（不读世界，便于无头验证）。
     */
    public static void testFireLocation(NetworkHandler nh, String biome,
                                        java.util.Set<String> structures,
                                        String stepBlock, String feetItem) {
        fireEvent(nh, "location",
            AdvancementCriterion.Ctx.location(biome, structures, stepBlock, feetItem));
    }

    public static boolean exists(String id) {
        return id != null && BY_ID.containsKey(normalizeId(id));
    }

    /** 原版接受带或不带 minecraft: 前缀的 id。 */
    static String normalizeId(String id) {
        return id.startsWith("minecraft:") ? id : "minecraft:" + id;
    }

    private static PlayerAdvancementState stateFor(NetworkHandler nh) {
        if (nh == null || nh.uuid == null) return null;
        return STATES.computeIfAbsent(nh.uuid, k -> new PlayerAdvancementState());
    }

    /** 授予一条成就(填上它的 criterion, 客户端才会真正显示为已完成)。 */
    public static boolean grantOne(NetworkHandler nh, String rawId) {
        String id = normalizeId(rawId);
        AdvancementDef def = BY_ID.get(id);
        PlayerAdvancementState state = stateFor(nh);
        if (def == null || state == null) return false;
        if (state.isDone(id)) return false;
        if (def.criteria.isEmpty()) {
            // 根节点没有 criterion: 只标整体完成, 否则它与重登后 markDone 的结果不一致
            state.markDone(id);
        } else {
            for (String c : def.criteria) state.grant(id, c);
        }
        persist(nh, id);
        grantRewards(nh, def);   // 【#96】/advancement grant 也走原版奖励结算
        return true;
    }

    public static boolean revokeOne(NetworkHandler nh, String rawId) {
        String id = normalizeId(rawId);
        AdvancementDef def = BY_ID.get(id);
        PlayerAdvancementState state = stateFor(nh);
        if (def == null || state == null) return false;
        if (!state.isDone(id)) return false;
        state.revoke(id);
        if (nh.data != null && nh.data.unlockedAdvancements != null) nh.data.unlockedAdvancements.remove(id);
        return true;
    }

    /** /advancement grant everything。 */
    public static int grantEverything(NetworkHandler nh) {
        int n = 0;
        for (AdvancementDef d : REGISTRY) if (grantOne(nh, d.id)) n++;
        return n;
    }

    /** /advancement revoke everything。 */
    public static int revokeEverything(NetworkHandler nh) {
        PlayerAdvancementState state = stateFor(nh);
        if (state == null) return 0;
        int n = state.getCompletedAdvancements().size();
        state.revokeAll();
        if (nh.data != null && nh.data.unlockedAdvancements != null) nh.data.unlockedAdvancements.clear();
        return n;
    }

    /** 某成就的所有祖先(不含自身), 由近到远。 */
    public static java.util.List<String> ancestorsOf(String rawId) {
        java.util.List<String> out = new java.util.ArrayList<>();
        AdvancementDef d = BY_ID.get(normalizeId(rawId));
        java.util.Set<String> guard = new java.util.HashSet<>();
        while (d != null && d.parentId != null && guard.add(d.parentId)) {
            out.add(d.parentId);
            d = BY_ID.get(d.parentId);
        }
        return out;
    }

    /** 某成就的所有子孙(含自身)。 */
    public static java.util.List<String> descendantsOf(String rawId) {
        String root = normalizeId(rawId);
        java.util.List<String> out = new java.util.ArrayList<>();
        java.util.List<String> frontier = new java.util.ArrayList<>();
        frontier.add(root);
        while (!frontier.isEmpty()) {
            String cur = frontier.remove(0);
            if (BY_ID.containsKey(cur)) out.add(cur);
            for (AdvancementDef d : REGISTRY) {
                if (cur.equals(d.parentId) && !out.contains(d.id)) frontier.add(d.id);
            }
        }
        return out;
    }

    /** 变更后必须让客户端重算显示: 全量同步(reset=true)。 */
    public static void resync(NetworkHandler nh) {
        if (nh == null || nh.ctx == null) return;
        sendFullSync(nh);
    }

    // =========================================================================
    // 协议编码 (0x80 ClientboundUpdateAdvancementsPacket)
    // =========================================================================

    /** 登录全量同步：reset=true，发送全部映射与进度。 */
    private static void sendFullSync(NetworkHandler nh) {
        PlayerAdvancementState state = STATES.get(nh.uuid);
        nh.sendPacket(nh.ctx, PACKET_ADVANCEMENTS, pb -> {
            pb.writeBoolean(true); // reset
            // advancementMapping (全部)
            pb.writeVarInt(REGISTRY.size());
            for (AdvancementDef d : REGISTRY) encodeAdvancement(pb, d);
            // removed identifiers
            pb.writeVarInt(0);
            // progressMapping (全部)
            pb.writeVarInt(REGISTRY.size());
            for (AdvancementDef d : REGISTRY) encodeProgress(pb, d, state);
            // showAdvancements
            pb.writeBoolean(true);
        });
    }

    /** 增量同步：reset=false，仅发送单条成就的进度 (客户端已持有映射，据此弹 toast)。 */
    private static void sendProgress(NetworkHandler nh, AdvancementDef def) {
        if (nh.ctx == null) return;      // 无连接（测试假玩家）不发包
        PlayerAdvancementState state = STATES.get(nh.uuid);
        nh.sendPacket(nh.ctx, PACKET_ADVANCEMENTS, pb -> {
            pb.writeBoolean(false); // reset
            pb.writeVarInt(0);      // advancementMapping (空)
            pb.writeVarInt(0);      // removed identifiers (空)
            pb.writeVarInt(1);      // progressMapping: 仅本成就
            encodeProgress(pb, def, state);
            pb.writeBoolean(true);  // showAdvancements
        });
    }

    /** 编码单个 advancement 的映射条目 (key + value 容器，对应 protocol.json advancementMapping)。 */
    /** 【#176 诊断】把单条 advancement 的映射条目写进给定 buffer（供字节级对拍用例使用）。 */
    public static void encodeAdvancementForTest(PacketBuffer pb, AdvancementDef def) {
        encodeAdvancement(pb, def);
    }

    /** 【#176 诊断】同上，进度条目。 */
    public static void encodeProgressForTest(PacketBuffer pb, AdvancementDef def,
                                             PlayerAdvancementState state) {
        encodeProgress(pb, def, state);
    }

    // =========================================================================
    // 【#188】树形布局：x = 深度，y = 叶子序号（内部节点取首末子节点的中点）
    //
    // 原版进程界面靠坐标摆放节点，而 1.21 的 datapack 里根本没有 x/y（Mojang 1.20.2 把它们
    // 挪走了）。客户端 `gsj` 的构造器是 `x * 28` 直接算像素位置 —— 我们一直发 0，
    // 于是**每个节点都落在原点**，实机上就是"整页只有一个图标"。
    // 这里按树做 DFS：叶子依次占 y = 0,1,2…，父节点 y 取首末子节点的中点（与原版
    // `AdvancementPositioner` 的观感一致），x 用深度。
    // =========================================================================
    private static float[] layoutPos(AdvancementDef def) {
        float[] p = LAYOUT.get(def.id);
        return p != null ? p : new float[]{def.x, def.y};
    }

    /** 计算整棵树的布局；无 display 的节点（1459 个 recipes/*）不占位，但它的子节点照常下沉。 */
    private static void computeLayout(java.util.List<AdvancementDef> all) {
        LAYOUT.clear();
        java.util.Map<String, java.util.List<String>> kids = new java.util.HashMap<>();
        java.util.Map<String, AdvancementDef> byId = new java.util.HashMap<>();
        for (AdvancementDef d : all) {
            byId.put(d.id, d);
            if (d.parentId != null) {
                kids.computeIfAbsent(d.parentId, k -> new java.util.ArrayList<>()).add(d.id);
            }
        }
        for (java.util.List<String> l : kids.values()) l.sort(String::compareTo);

        java.util.Set<String> visited = new java.util.HashSet<>();
        int[] cursor = {0};
        for (AdvancementDef d : all) {
            if (d.parentId == null) place(d.id, 0, kids, byId, visited, cursor);
        }
        // 兜底：父节点不在注册表里的孤儿（按根处理），避免它们留在 (0,0)
        for (AdvancementDef d : all) {
            if (!visited.contains(d.id)) place(d.id, 0, kids, byId, visited, cursor);
        }
    }

    private static float place(String id, int depth,
                               java.util.Map<String, java.util.List<String>> kids,
                               java.util.Map<String, AdvancementDef> byId,
                               java.util.Set<String> visited, int[] cursor) {
        if (!visited.add(id)) {
            float[] old = LAYOUT.get(id);
            return old != null ? old[1] : 0f;
        }
        java.util.List<String> ch = kids.getOrDefault(id, java.util.List.of());
        float y;
        if (ch.isEmpty()) {
            y = cursor[0]++;
        } else {
            float first = 0f, last = 0f;
            boolean any = false;
            for (String c : ch) {
                AdvancementDef cd = byId.get(c);
                int childDepth = (cd != null && cd.hasDisplay) ? depth + 1 : depth;
                float cy = place(c, childDepth, kids, byId, visited, cursor);
                if (!any) { first = cy; any = true; }
                last = cy;
            }
            y = any ? (first + last) / 2f : cursor[0]++;
        }
        LAYOUT.put(id, new float[]{depth, y});
        return y;
    }

    /** 用例/诊断用：某节点的布局坐标（null = 未参与布局）。 */
    public static float[] layoutPosForTest(String id) {
        float[] p = LAYOUT.get(id);
        return p == null ? null : new float[]{p[0], p[1]};
    }

    public static int layoutSize() {
        return LAYOUT.size();
    }

    private static void encodeAdvancement(PacketBuffer pb, AdvancementDef def) {
        pb.writeString(def.id);
        // parentId: Optional<Identifier>
        if (def.parentId == null) pb.writeBoolean(false);
        else { pb.writeBoolean(true); pb.writeString(def.parentId); }
        // displayData: Optional<DisplayInfo>
        // ★ 1459 个 recipes/* 进度没有 display —— 必须写 false，否则客户端画出"图标缺失"的节点
        pb.writeBoolean(def.hasDisplay);
        if (!def.hasDisplay) {
            pb.writeVarInt(def.requirements.size());
            for (List<String> group : def.requirements) {
                pb.writeVarInt(group.size());
                for (String c : group) pb.writeString(c);
            }
            pb.writeBoolean(false);
            return;
        }
        pb.writeAnonymousNbt(component(def.title, def.titleTranslate));
        pb.writeAnonymousNbt(component(def.description, def.descTranslate));
        pb.writeSlot(def.iconItemId, 1);
        pb.writeVarInt(def.frame.wireId());
        int flags = 0;
        if (def.background != null) flags |= 1;
        if (def.showToast)        flags |= 2;
        if (def.hidden)            flags |= 4;
        pb.writeInt(flags);
        if (def.background != null) pb.writeString(def.background);
        // ★【#188】树形坐标由服务端算（见 layoutPos()）。datapack JSON 里**没有** x/y 字段
        //   （1.20.2 起挪到客户端布局），而客户端里节点位置是按 `display.x * 28` 现算的 ——
        //   全 0 时就**所有节点重叠在原点**（实机截图：整页只看得见根节点）。
        float[] pos = layoutPos(def);
        pb.writeFloat(pos[0]);
        pb.writeFloat(pos[1]);
        // requirements
        pb.writeVarInt(def.requirements.size());
        for (List<String> group : def.requirements) {
            pb.writeVarInt(group.size());
            for (String c : group) pb.writeString(c);
        }
        // sendsTelemetryEvent
        pb.writeBoolean(false);
    }

    /** 编码单个 advancement 的进度条目 (对应 protocol.json progressMapping 的 value)。 */
    private static void encodeProgress(PacketBuffer pb, AdvancementDef def, PlayerAdvancementState state) {
        pb.writeString(def.id);
        pb.writeVarInt(def.criteria.size());
        for (String c : def.criteria) {
            pb.writeString(c);
            boolean done = state != null && state.isCriterionDone(def.id, c);
            if (done) {
                pb.writeBoolean(true);
                pb.writeLong(System.currentTimeMillis());
            } else {
                pb.writeBoolean(false);
            }
        }
    }

    /** 组件：translate key 必须发 {@code {"translate": key}}（#10 的教训：纯 text 客户端不渲染）。 */
    private static NbtMap component(String text, boolean translate) {
        if (translate) return NbtMap.builder().putString("translate", text).build();
        return NbtMap.builder().putString("text", text == null ? "" : text).build();
    }

    // =========================================================================
    // 注册表构建 (内置关键成就)
    // =========================================================================

    /**
     * 二轮 #2：**JSON 优先**。{@code json/minecraft/advancement/**} 共 1584 个进度，
     * 加载成功就完全替代手写的 ~30 条子集；加载失败（目录缺失/全部损坏）才回退。
     */
    private static List<AdvancementDef> loadRegistry() {
        List<AdvancementDef> loaded = AdvancementLoader.load();
        if (loaded != null && !loaded.isEmpty()) {
            computeLayout(loaded);
            System.out.println("[进度] 已从 JSON 加载 " + loaded.size() + " 个进度"
                + "（物品标签 " + ItemTagIndex.tagCount() + " 个）");
            return loaded;
        }
        System.err.println("[进度] JSON 加载为空，回退手写注册表");
        List<AdvancementDef> fallback = buildRegistry();
        computeLayout(fallback);
        return fallback;
    }

    /**
     * 二轮 #2：数据驱动的 criterion 求值入口。
     *
     * <p>语义：trigger 匹配 → 逐个 criterion 授予 → 用 {@code requirements}
     * （<b>外层 AND、内层 OR</b>）判定整体是否完成 → 完成后持久化 + 进度同步 + 全服公告。
     */
    static void fireEvent(NetworkHandler nh, String trigger, AdvancementCriterion.Ctx ctx) {
        if (nh == null) return;
        if (nh.ctx == null && !nh.testPlayer) return;
        PlayerAdvancementState state = STATES.get(nh.uuid);
        if (state == null) return;
        for (AdvancementDef def : REGISTRY) {
            if (def.isRoot || def.criterionDefs.isEmpty()) continue;
            if (state.isDone(def.id)) continue;
            boolean touched = false, completed = false;
            for (AdvancementCriterion c : def.criterionDefs) {
                if (state.isCriterionDone(def.id, c.name())) continue;
                if (!c.matches(trigger, ctx)) continue;
                if (state.grant(def.id, c.name(), def.requirements)) completed = true;
                touched = true;
            }
            if (!touched) continue;
            sendProgress(nh, def);
            if (!completed) continue;
            persist(nh, def.id);
            announce(nh, def);
            grantRewards(nh, def);   // 【#96】经验/配方奖励
        }
    }

    // ══════════════════════ 【#96】完成奖励 + location 触发 ══════════════════════

    /**
     * 进度完成时的**奖励结算**（原版 {@code PlayerAdvancementTracker#grantCriterion} 里的
     * {@code rewards.grant(player)}）。
     *
     * <p>★ 旧实现只解析了 {@code rewards.recipes} 且**从未使用**；{@code rewards.experience}
     * 连解析都没有 ⇒ **23 个带经验奖励的进度**（如 {@code nether/summon_wither}）达成后
     * 一点经验都不给。
     */
    static void grantRewards(NetworkHandler nh, AdvancementDef def) {
        // 红测：旧实现完全没有奖励结算
        if (AdvancementLoader.LEGACY_ADV_LOCATION) return;
        if (def == null || nh == null) return;
        if (def.rewardExperience > 0) {
            try {
                nh.addExperience(def.rewardExperience);
            } catch (Throwable t) {
                System.err.println("[进度] 经验奖励发放失败 " + def.id + ": " + t);
            }
        }
        if (def.rewardRecipes != null && !def.rewardRecipes.isEmpty() && nh.data != null) {
            nh.data.recipeBookSeen.addAll(def.rewardRecipes);
        }
    }

    /**
     * 【#96】{@code location} 触发器：玩家所在群系 / 结构 / 脚下方块 / 靴子。
     *
     * <p>原版这条 trigger 覆盖 **65 个 criterion / 8 个进度**
     * （{@code adventuring_time} 54 个群系、{@code explore_nether} 5 个、
     * {@code find_end_city}/{@code find_bastion}/{@code find_fortress}/
     * {@code follow_ender_eye}/{@code minecraft_trials_edition} 各 1 个结构、
     * {@code walk_on_powder_snow_with_leather_boots} 的 stepping_on + equipment）。
     * 旧实现**没有这个触发点** ⇒ 这些进度永远不可能完成。
     */
    public static void tickLocation(NetworkHandler nh) {
        if (nh == null || nh.data == null) return;
        if (nh.ctx == null && !nh.testPlayer) return;
        PlayerAdvancementState state = STATES.get(nh.uuid);
        if (state == null) return;

        int bx = (int) Math.floor(nh.data.x);
        int by = (int) Math.floor(nh.data.y);
        int bz = (int) Math.floor(nh.data.z);

        com.CharunCore.server.world.chunk.Chunk chunk =
            com.CharunCore.server.world.WorldManager.getChunkCached(
                nh.currentDim, bx >> 4, bz >> 4);
        if (chunk == null) return;   // 区块没加载就别触发（也不主动生成）

        String biome = normalizeBiomeName(chunk.getBiome(bx & 15, by, bz & 15));

        String stepBlock = null;
        int below = com.CharunCore.server.world.WorldManager.getBlockState(
            nh.currentDim, bx, by - 1, bz);
        if (below != 0) stepBlock = com.CharunCore.server.utils.BlockStateHelper.getName(below);

        // 靴子槽 = 8（5 头盔 / 6 胸甲 / 7 护腿 / 8 靴子）
        String feetItem = nh.data.inventoryCounts[8] > 0
            ? com.CharunCore.server.utils.BlockManager.itemIdToName(nh.data.inventoryIds[8])
            : null;

        fireEvent(nh, "location",
            AdvancementCriterion.Ctx.location(biome, structuresAt(nh.currentDim, bx, by, bz),
                stepBlock, feetItem));
        int inBlock = com.CharunCore.server.world.WorldManager.getBlockState(nh.currentDim, bx, by, bz);
        if (inBlock != 0) {
            String inName = com.CharunCore.server.utils.BlockStateHelper.getName(inBlock);
            if (inName != null && !"air".equals(inName)) {
                fireEvent(nh, "enter_block", AdvancementCriterion.Ctx.block(inName));
            }
        }
    }

    /**
     * 群系 id → **无命名空间**的名字。
     *
     * <p>★★★ {@code RegistryHelper.biomeIdToName} 返回的是 {@code "minecraft:badlands"}，
     * 而 criterion 里的 {@code biomes} 经 {@code strip()} 后是 {@code "badlands"} ——
     * 直接比较**永远不相等**。这个坑是写完用例才发现的：用例拿 criterion 自己的值去 fire，
     * 天生自洽 ⇒ 测不出真实入口的口径差异（自证陷阱的变体）。
     */
    public static String normalizeBiomeName(int biomeId) {
        String n = com.CharunCore.server.utils.RegistryHelper.biomeIdToName(biomeId);
        return n != null && n.startsWith("minecraft:") ? n.substring(10) : n;
    }

    /** 玩家所在位置命中的结构 id 集合（查 ±1 区块的 start 包围盒）。 */
    static java.util.Set<String> structuresAt(com.CharunCore.server.world.DimensionType dim,
                                              int x, int y, int z) {
        java.util.Set<String> out = new java.util.HashSet<>();
        com.CharunCore.server.worldgen.structure2.StructureManager2 mgr =
            com.CharunCore.server.worldgen.structure2.StructureManager2.getInstance();
        int cx = x >> 4, cz = z >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (com.CharunCore.server.worldgen.structure2.StructureStartLike st
                        : mgr.getStartsForChunk(dim, cx + dx, cz + dz)) {
                    if (!st.isValid()) continue;
                    if (!(st instanceof com.CharunCore.server.worldgen.structure2.StructureStart ss)) continue;
                    for (com.CharunCore.server.worldgen.structure2.PoolElementStructurePiece pc
                            : ss.getPieces()) {
                        com.CharunCore.server.worldgen.structure2.BoundingBox bb = pc.getBoundingBox();
                        if (bb == null) continue;
                        if (x >= bb.minX && x <= bb.maxX && y >= bb.minY && y <= bb.maxY
                                && z >= bb.minZ && z <= bb.maxZ) {
                            String id = st.getStructureId();
                            if (id.startsWith("minecraft:")) id = id.substring(10);
                            out.add(id);
                        }
                    }
                }
            }
        }
        return out;
    }

    /**
     * 二轮 #2：{@code inventory_changed} 的周期检查。
     *
     * <p>原版是"背包变化"事件驱动；项目里改背包的点有几十处，逐个挂钩不现实且易漏。
     * 改为**每 20 tick 扫一次背包**——成就最多晚 1 秒弹出，语义等价。
     *
     * <p>★ 1632 个 criterion 用这个 trigger（含 1458 个 {@code recipes/*}），
     * 是"进度系统像不像原版"的关键。
     */
    public static void tickInventory(NetworkHandler nh) {
        if (nh == null || nh.data == null) return;
        if (nh.ctx == null && !nh.testPlayer) return;
        PlayerAdvancementState state = STATES.get(nh.uuid);
        if (state == null) return;
        java.util.Map<String, Integer> inv = new java.util.HashMap<>();
        for (int slot = 0; slot < 45; slot++) {
            int id = nh.data.inventoryIds[slot];
            if (id == 0) continue;
            String name = com.CharunCore.server.utils.BlockManager.itemIdToName(id);
            if (name == null) continue;
            if (name.startsWith("minecraft:")) name = name.substring(10);
            inv.merge(name, nh.data.inventoryCounts[slot], Integer::sum);
        }
        if (inv.isEmpty()) return;
        for (AdvancementDef def : REGISTRY) {
            if (def.isRoot || def.criterionDefs.isEmpty()) continue;
            if (state.isDone(def.id)) continue;
            boolean touched = false, completed = false;
            for (AdvancementCriterion c : def.criterionDefs) {
                if (!"inventory_changed".equals(c.trigger())) continue;
                if (state.isCriterionDone(def.id, c.name())) continue;
                for (var e : inv.entrySet()) {
                    if (!c.matches("inventory_changed",
                            AdvancementCriterion.Ctx.item(e.getKey(), e.getValue()))) continue;
                    if (state.grant(def.id, c.name(), def.requirements)) completed = true;
                    touched = true;
                    break;
                }
            }
            if (!touched) continue;
            sendProgress(nh, def);
            if (!completed) continue;
            persist(nh, def.id);
            announce(nh, def);
            grantRewards(nh, def);   // 【#96】经验/配方奖励
        }
    }

    private static List<AdvancementDef> buildRegistry() {
        List<AdvancementDef> list = new ArrayList<>();

        // ===== story 分支 =====
        list.add(root("minecraft:story/root", "冒险起点", "采集木头，开始你的旅程", "crafting_table", AdvancementFrame.TASK, 0.0f, 0.0f));
        list.add(leaf("minecraft:story/mine_stone", "minecraft:story/root", "石器时代", "挖掘一块石头", "stone", AdvancementFrame.TASK,
                0.0f, 1.0f, AdvancementTrigger.BLOCK_BREAK, Set.of("stone")));
        list.add(leaf("minecraft:story/upgrade_tools", "minecraft:story/mine_stone", "更好的升级", "合成一把石镐", "stone_pickaxe", AdvancementFrame.TASK,
                0.0f, 2.0f, AdvancementTrigger.CRAFT_ITEM, Set.of("stone_pickaxe")));
        list.add(leaf("minecraft:story/smelt_iron", "minecraft:story/upgrade_tools", "进取", "熔炼一块铁锭", "iron_ingot", AdvancementFrame.TASK,
                1.0f, 2.0f, AdvancementTrigger.CRAFT_ITEM, Set.of("iron_ingot")));
        list.add(leaf("minecraft:story/iron_tools", "minecraft:story/smelt_iron", "我不想再当农夫", "合成一把铁镐", "iron_pickaxe", AdvancementFrame.TASK,
                1.0f, 3.0f, AdvancementTrigger.CRAFT_ITEM, Set.of("iron_pickaxe")));
        list.add(leaf("minecraft:story/obtain_armor", "minecraft:story/iron_tools", "整装待发", "合成一件铁胸甲", "iron_chestplate", AdvancementFrame.TASK,
                2.0f, 3.0f, AdvancementTrigger.CRAFT_ITEM, Set.of("iron_helmet", "iron_chestplate", "iron_leggings", "iron_boots")));
        list.add(leaf("minecraft:story/form_obsidian", "minecraft:story/iron_tools", "冰桶挑战", "挖掘一块黑曜石", "obsidian", AdvancementFrame.TASK,
                2.0f, 2.0f, AdvancementTrigger.BLOCK_BREAK, Set.of("obsidian")));
        list.add(leaf("minecraft:story/enter_the_nether", "minecraft:story/form_obsidian", "下界", "建造并激活下界传送门", "obsidian", AdvancementFrame.TASK,
                3.0f, 2.0f, AdvancementTrigger.ENTER_DIMENSION, null, "minecraft:the_nether"));
        list.add(leaf("minecraft:story/enter_the_end", "minecraft:story/enter_the_nether", "末地", "进入末地", "end_stone", AdvancementFrame.TASK,
                4.0f, 2.0f, AdvancementTrigger.ENTER_DIMENSION, null, "minecraft:the_end"));

        // ===== nether 分支 =====
        list.add(root("minecraft:nether/root", "下界", "进入下界", "netherrack", AdvancementFrame.TASK, 5.0f, 0.0f));
        list.add(leaf("minecraft:nether/obtain_blaze_rod", "minecraft:nether/root", "勇闯地狱", "击杀一只烈焰人", "blaze_rod", AdvancementFrame.TASK,
                5.0f, 1.0f, AdvancementTrigger.ENTITY_KILL, null, null, Set.of("blaze")));
        list.add(leaf("minecraft:nether/get_wither_skull", "minecraft:nether/obtain_blaze_rod", "恐怖大头", "获得凋灵骷髅头颅", "wither_skeleton_skull", AdvancementFrame.TASK,
                6.0f, 1.0f, AdvancementTrigger.ENTITY_KILL, null, null, Set.of("wither_skeleton")));
        list.add(leaf("minecraft:nether/fast_travel", "minecraft:nether/root", "曲速旅行", "利用下界在主世界快速移动", "map", AdvancementFrame.TASK,
                5.0f, -1.0f, AdvancementTrigger.ENTER_DIMENSION, null, "minecraft:the_nether"));
        list.add(leaf("minecraft:nether/brew_potion", "minecraft:nether/root", "本地酿造厂", "酿造一瓶药水", "potion", AdvancementFrame.TASK,
                4.0f, 1.0f, AdvancementTrigger.CRAFT_ITEM, Set.of("potion")));
        list.add(leaf("minecraft:nether/all_potions", "minecraft:nether/brew_potion", "狂乱的鸡尾酒", "同时拥有所有药水效果", "milk_bucket", AdvancementFrame.CHALLENGE,
                4.0f, 2.0f, AdvancementTrigger.CONSUME_ITEM, Set.of("potion")));

        // ===== end 分支 =====
        list.add(root("minecraft:end/root", "末地", "或者这是开始？", "end_stone", AdvancementFrame.TASK, 7.0f, 0.0f));
        list.add(leaf("minecraft:end/kill_dragon", "minecraft:end/root", "解放末地", "击杀末影龙", "dragon_head", AdvancementFrame.TASK,
                7.0f, 1.0f, AdvancementTrigger.ENTITY_KILL, null, null, Set.of("ender_dragon")));
        list.add(leaf("minecraft:end/elytra", "minecraft:end/kill_dragon", "天空是我们的极限", "找到鞘翅", "elytra", AdvancementFrame.GOAL,
                7.0f, 2.0f, AdvancementTrigger.CRAFT_ITEM, Set.of("elytra")));
        list.add(leaf("minecraft:end/dragon_breath", "minecraft:end/kill_dragon", "你需要来点薄荷", "收集龙息", "dragon_breath", AdvancementFrame.GOAL,
                8.0f, 2.0f, AdvancementTrigger.CRAFT_ITEM, Set.of("dragon_breath")));

        // ===== adventure 分支 =====
        list.add(root("minecraft:adventure/root", "冒险", "冒险吧！", "compass", AdvancementFrame.TASK, 9.0f, 0.0f));
        list.add(leaf("minecraft:adventure/kill_a_mob", "minecraft:adventure/root", "怪物猎人", "击杀一只怪物", "iron_sword", AdvancementFrame.TASK,
                9.0f, 1.0f, AdvancementTrigger.ENTITY_KILL, null, null, null));
        list.add(leaf("minecraft:adventure/ol_betsy", "minecraft:adventure/kill_a_mob", "老伙计贝琪", "合成一把弩", "crossbow", AdvancementFrame.TASK,
                9.0f, 2.0f, AdvancementTrigger.CRAFT_ITEM, Set.of("crossbow")));
        list.add(leaf("minecraft:adventure/sleep_in_bed", "minecraft:adventure/root", "甜蜜的梦", "在床上睡觉", "red_bed", AdvancementFrame.TASK,
                10.0f, 1.0f, AdvancementTrigger.BLOCK_PLACE, Set.of("red_bed", "white_bed", "blue_bed")));
        list.add(leaf("minecraft:adventure/totem_of_undying", "minecraft:adventure/kill_a_mob", "超越死亡", "使用不死图腾", "totem_of_undying", AdvancementFrame.GOAL,
                8.0f, 2.0f, AdvancementTrigger.CRAFT_ITEM, Set.of("totem_of_undying")));

        // ===== husbandry 分支 =====
        list.add(root("minecraft:husbandry/root", "农牧", "世界充满生命", "wheat", AdvancementFrame.TASK, 11.0f, 0.0f));
        list.add(leaf("minecraft:husbandry/plant_seed", "minecraft:husbandry/root", "种下种子", "种植农作物或树苗", "wheat_seeds", AdvancementFrame.TASK,
                11.0f, 1.0f, AdvancementTrigger.BLOCK_PLACE,
                Set.of("wheat", "carrot", "potato", "beetroot", "bamboo", "cocoa", "torchflower", "pitcher_crop"),
                Set.of("_sapling")));
        list.add(leaf("minecraft:husbandry/fishy_business", "minecraft:husbandry/root", "美味的鱼儿", "捕到一条鱼", "fishing_rod", AdvancementFrame.TASK,
                12.0f, 1.0f, AdvancementTrigger.CRAFT_ITEM, Set.of("fishing_rod")));
        list.add(leaf("minecraft:husbandry/balanced_diet", "minecraft:husbandry/plant_seed", "均衡膳食", "品尝所有能吃的东西", "bread", AdvancementFrame.CHALLENGE,
                11.0f, 2.0f, AdvancementTrigger.CONSUME_ITEM, Set.of("bread", "apple", "cooked_beef", "cooked_porkchop", "golden_apple", "cake", "cookie")));
        list.add(leaf("minecraft:husbandry/rooted", "minecraft:husbandry/root", "根深蒂固", "获取下界疣", "nether_wart", AdvancementFrame.TASK,
                12.0f, 2.0f, AdvancementTrigger.BLOCK_BREAK, Set.of("nether_wart")));

        return list;
    }

    private static AdvancementDef root(String id, String title, String desc, String icon, AdvancementFrame frame, float x, float y) {
        return new AdvancementDef.Builder()
                .id(id).title(title).description(desc)
                .icon(id(icon)).frame(frame).showToast(false).pos(x, y)
                .root().build();
    }

    private static AdvancementDef leaf(String id, String parent, String title, String desc, String icon, AdvancementFrame frame,
                                       float x, float y, AdvancementTrigger trigger, Set<String> matchBlocks) {
        return new AdvancementDef.Builder()
                .id(id).parent(parent).title(title).description(desc)
                .icon(id(icon)).frame(frame).showToast(true).pos(x, y)
                .trigger(trigger).criterion("0")
                .matchBlocks(matchBlocks).build();
    }

    private static AdvancementDef leaf(String id, String parent, String title, String desc, String icon, AdvancementFrame frame,
                                       float x, float y, AdvancementTrigger trigger, Set<String> matchBlocks, String matchDimension) {
        return new AdvancementDef.Builder()
                .id(id).parent(parent).title(title).description(desc)
                .icon(id(icon)).frame(frame).showToast(true).pos(x, y)
                .trigger(trigger).criterion("0")
                .matchBlocks(matchBlocks).matchDimension(matchDimension).build();
    }

    private static AdvancementDef leaf(String id, String parent, String title, String desc, String icon, AdvancementFrame frame,
                                       float x, float y, AdvancementTrigger trigger, Set<String> matchBlocks, Set<String> matchSuffixes) {
        return new AdvancementDef.Builder()
                .id(id).parent(parent).title(title).description(desc)
                .icon(id(icon)).frame(frame).showToast(true).pos(x, y)
                .trigger(trigger).criterion("0")
                .matchBlocks(matchBlocks).matchSuffixes(matchSuffixes).build();
    }

    private static AdvancementDef leaf(String id, String parent, String title, String desc, String icon, AdvancementFrame frame,
                                       float x, float y, AdvancementTrigger trigger, Set<String> matchBlocks, Set<String> matchSuffixes, Set<String> matchMobs) {
        return new AdvancementDef.Builder()
                .id(id).parent(parent).title(title).description(desc)
                .icon(id(icon)).frame(frame).showToast(true).pos(x, y)
                .trigger(trigger).criterion("0")
                .matchBlocks(matchBlocks).matchSuffixes(matchSuffixes).matchMobs(matchMobs).build();
    }

    /** 解析物品名到协议 registry id；失败时回退到 1 (stone? 仍非 0，避免空图标)。 */
    private static int id(String name) {
        int v = BlockManager.getItemIdByName(name);
        return v > 0 ? v : 1;
    }
}
