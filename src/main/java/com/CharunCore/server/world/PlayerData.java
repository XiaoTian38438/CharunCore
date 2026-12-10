// --- PlayerData.java 增改部分 ---
package com.CharunCore.server.world;

public class PlayerData {
    public double x = 8.5, y = 61.0, z = 8.5; // standing on grass_block at y=60
    public float yaw = 0, pitch = 0;
    public int[] inventoryIds = new int[46];
    public int[] inventoryCounts = new int[46];
    /** 每个槽位已消耗的耐久 (0 = 全新)。仅对有 max_damage 的工具/武器/护甲有意义。 */
    public int[] inventoryDamage = new int[46];
    /** 每个槽位携带的附魔: 附魔 id -> 等级。用于精准采集 / 时运 / 保护等。 */
    @SuppressWarnings("unchecked")
    public java.util.Map<Integer, Integer>[] inventoryEnchants = new java.util.Map[46];
    /** 每个槽位携带的药水类型: "效果名|等级|持续刻" 或 null。酿造产出时写入, 饮用时结算。 */
    public String[] inventoryPotion = new String[46];
    /** 每个槽位物品自定义名称(铁砧改名), null 或空串表示无。 */
    public String[] inventoryCustomName = new String[46];
    /** 书页（每槽一个 String[]，null = 无书页）；下标与 inventoryIds 一致。 */
    public String[][] inventoryPages = new String[46][];
    /** 成书标题（null = 未签名，仍是书与笔）。 */
    public String[] inventoryBookTitle = new String[46];
    /** 成书作者。 */
    public String[] inventoryBookAuthor = new String[46];
    /** #19 每个槽位盔甲纹饰: trim material/pattern 注册 id (-1=无)。 */
    public int[] inventoryTrimMaterial = new int[46];
    public int[] inventoryTrimPattern = new int[46];
    public int heldSlot = 0; // 【增】当前选中的快捷栏 (0-8)

    // ── 【#93】客户端信息（ServerboundClientInformationPacket / 原版 `awp`）──
    //    ★ 旧实现**完全没处理**这个包 ⇒ 客户端渲染距离、主手、聊天可见性、皮肤部件全部被忽略。
    public String clientLanguage = "en_us";
    public int clientViewDistance = 0;   // 0 = 未知（用服务端配置）；原版按 byte 传输
    public int chatVisibility = 0;       // 0 全部 / 1 仅系统 / 2 隐藏
    public boolean chatColors = true;
    public int skinParts = 0x7F;         // 原版默认全部显示
    public int mainHand = 1;             // 0 左手 / 1 右手（原版默认右手）
    public boolean textFiltering = false;
    public boolean allowsListing = true;
    public int particleStatus = 0;       // 0 全部 / 1 减少 / 2 最少
    /**
     * 配方书状态（对标原版 {@code ServerRecipeBook}）。
     * 4 个类别按 {@code RecipeBookType} 声明序：0=CRAFTING 1=SMELTING 2=BLAST_FURNACE 3=SMOKER
     * —— 与 {@code sendRecipeBookSettings} 写出顺序一致。
     * 用位掩码存储，便于随玩家数据落盘。
     */
    public int recipeBookOpenMask = 0b0001;   // 默认只开合成面板（保持旧行为）
    public int recipeBookFilterMask = 0;      // 默认都不过滤
    /** 已"看过"的配方 id（影响客户端的"新配方"高亮）。 */
    public final java.util.Set<String> recipeBookSeen = new java.util.HashSet<>();
    /**
     * 【#105】玩家可写属性表（= 原版 `LivingEntity.attributes` 的 `AttributeMap`）。
     *
     * <p>只保存 `/attribute` 改出来的**基础值覆盖**与**修饰符**；装备/药水带来的
     * 部分仍由 `NetworkHandler` 现算后作为基础值传入。运行期状态，不落盘。
     */
    public final com.CharunCore.server.world.PlayerAttributes attributes =
            new com.CharunCore.server.world.PlayerAttributes();
    public float health = 20.0f;
    public int   food   = 20;
    public int   airTicks = 300;
    public int   xpLevel = 0;
    public int   xpTotal = 0;
    public float xpProgress = 0.0f;
    public float saturation = 5.0f;
    public float exhaustion = 0.0f;
    /**
     * 距上次入眠的游戏刻数(原版 player.timeSinceRest)。幻翼生成的唯一依据:
     * ≥72000 刻(3 个游戏日不睡)后, 夜间/黄昏会开始尝试刷幻翼; 睡觉或重生清零。
     */
    public int ticksSinceRest = 0;
    public int   gameMode = 0;                      // 生存服务器默认生存模式
                                                 // 持久化：GSON 序列化本 public 字段；NetworkHandler.loadPlayerData 读取 data.gameMode、
                                                 // savePlayerData 写回 data.gameMode，因此 gameMode 已随玩家数据落盘 (P2-7 已核实)。
    public String dimension = "minecraft:overworld"; // 退出时所在维度
    // MARK_HOME
    // 【#87】家坐标（`/sethome`）。GSON 序列化 public 字段 ⇒ 自动随玩家数据落盘。
    // ★ 旧实现 `/home` 直接传送到**世界出生点**（`WorldManager.getSpawnPoint()`），
    //   不是玩家自己的家；`sethome`/`delhome` 在 `Permissions` 里登记了等级却从未实现。
    public boolean homeSet = false;
    public double homeX = 0.0, homeY = 64.0, homeZ = 0.0;
    public String homeDim = "minecraft:overworld";
    /** 玩家用户名(迁移/审计用), 不参与游戏逻辑。 */
    public String username;
    /** 已授予 (整体完成) 的成就 key 集合，随玩家数据落盘 (GSON)，用于登录时恢复进度与去重。 */
    public java.util.Set<String> unlockedAdvancements = new java.util.HashSet<>();
    /** 是否已确定过出生点。false 表示首次进服, 需要搜索安全陆地出生点。 */
    public boolean spawnInitialized = false;
    /** 玩家个人复活点 (床/重生锚)。y = Integer.MIN_VALUE 表示未设置, 使用世界出生点。 */
    public int respawnX = 0, respawnY = Integer.MIN_VALUE, respawnZ = 0;
    public String respawnDimension = "minecraft:overworld";
    /** 插件持久数据 (PersistentDataContainer 底存, String→String, 随 GSON 落盘)。 */
    public java.util.Map<String, String> pluginData = new java.util.HashMap<>();
    /** 插件 ItemMeta 扩展组件: lore(\n 分隔) / 不可破坏 / 发光覆盖 (-1 无, 0 false, 1 true)。 */
    public String[] inventoryLore = new String[46];
    public boolean[] inventoryUnbreakable = new boolean[46];
    public int[] inventoryGlint = new int[46];

    public PlayerData() {
        for (int i = 0; i < 46; i++) {
            inventoryEnchants[i] = new java.util.HashMap<>();
            inventoryTrimMaterial[i] = -1;
            inventoryTrimPattern[i] = -1;
        }
    }

    /** 读取某槽位上某附魔的等级 (0 = 无)。 */
    public int getSlotEnchant(int slot, int enchantId) {
        java.util.Map<Integer, Integer> m = inventoryEnchants[slot];
        return m == null ? 0 : m.getOrDefault(enchantId, 0);
    }
}