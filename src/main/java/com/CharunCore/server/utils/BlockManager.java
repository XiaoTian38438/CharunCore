package com.CharunCore.server.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.FileReader;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

public class BlockManager {

    private static final Map<Integer, Integer> blockIdToState   = new HashMap<>();
    private static final Map<String, Integer>  nameToState      = new HashMap<>();
    private static final Map<Integer, String>  itemIdToName     = new HashMap<>();
    private static final Map<String, Integer>  itemByName       = new HashMap<>();
    private static final Map<String, Integer>  ITEM_STACK       = new HashMap<>();
    /**
     * 【#63】逐物品最大耐久（jar 导出 `block/vanilla_item_meta.txt`），按 **item id** 索引。
     * {@code -1} = 表未列出 ⇒ 回退旧的前缀启发式；{@code 0} = 明确无耐久。
     * 原版 84 个可损坏物品：工具/武器/盔甲/弓弩/三叉戟/盾/鞘翅/打火石/剪刀/鱼竿/刷子/
     * 萝卜钓竿/诡异菌钓竿/狼铠/锤。**盔甲耐久与工具不同**（铁头盔 165 vs 铁镐 250），
     * 所以不能用前缀猜 —— 旧实现正是这么错的（#63）。
     */
    private static int[] ITEM_MAX_DAMAGE = null;
    private static final Map<String, java.util.Set<Integer>> blockHarvestTools = new HashMap<>();
    private static final Map<String, Integer> enchantNameToId  = new HashMap<>();
    private static final Map<Integer, String> enchantIdToName  = new HashMap<>();
    private static final java.util.Set<String> fortuneableBlocks = new java.util.HashSet<>();

    /**
     * 工具挖掘等级 (tier)：对照原版 Tiers — wood=0, copper/stone=1, iron=2, diamond=3, netherite=4。
     * gold 与原版一致等同 wood(0)。用于 canHarvest 的等级比对（修复木镐挖钻石矿）。
     * 无等级的"工具"（剪刀/剑）不在此表，由调用方按类别单独处理。
     */
    private static final Map<String, Integer> TOOL_TIER = new HashMap<>();
    static {
        String[] tiers = {"wooden", "copper", "stone", "iron", "golden", "diamond", "netherite"};
        int[] level = {0, 1, 1, 2, 0, 3, 4};
        for (int i = 0; i < tiers.length; i++) {
            String p = tiers[i];
            TOOL_TIER.put(p + "_pickaxe", level[i]);
            TOOL_TIER.put(p + "_axe", level[i]);
            TOOL_TIER.put(p + "_shovel", level[i]);
            TOOL_TIER.put(p + "_hoe", level[i]);
        }
    }
    static {
        for (String n : new String[]{
            "coal_ore", "deepslate_coal_ore",
            "diamond_ore", "deepslate_diamond_ore",
            "emerald_ore", "deepslate_emerald_ore",
            "lapis_ore", "deepslate_lapis_ore",
            "redstone_ore", "deepslate_redstone_ore",
            "nether_quartz_ore", "nether_gold_ore",
            "iron_ore", "deepslate_iron_ore",
            "gold_ore", "deepslate_gold_ore",
            "copper_ore", "deepslate_copper_ore",
            "ancient_debris",
            "glowstone", "sea_lantern", "clay", "melon"
        }) fortuneableBlocks.add(n);
    }

    public static void init() {
        loadBlocks();
        loadItems();
        loadEnchantments();
        loadHardness();
        loadCollisionShapes();
    }

    // Bug47: 方块名 -> 碰撞形状 id (0 = 无碰撞箱,如火把/红石粉/花/水)
    private static final java.util.Map<String, Integer> COLLISION_SHAPES = new java.util.HashMap<>();

    private static void loadCollisionShapes() {
        try (FileReader r = new FileReader(Paths.get("json", "1.21.11", "blockCollisionShapes.json").toString())) {
            com.google.gson.JsonObject root = com.google.gson.JsonParser.parseReader(r).getAsJsonObject();
            JsonObject blocks = root.getAsJsonObject("blocks");
            for (String k : blocks.keySet()) {
                String name = k.startsWith("minecraft:") ? k.substring(10) : k;
                JsonElement v = blocks.get(k);
                // 同一方块的不同方块状态可能有多个碰撞形状(数组), getAsInt() 会在
                // "Array must have size 1, but has size 16" 处抛异常 -> 整张表都没载入,
                // hasCollision() 对所有方块恒为 false。取首个形状即可满足判定用途。
                int shapeId = v.isJsonArray()
                    ? (v.getAsJsonArray().size() > 0 ? v.getAsJsonArray().get(0).getAsInt() : 0)
                    : v.getAsInt();
                COLLISION_SHAPES.put(name, shapeId);
            }
            System.out.println("[数据] 已加载 " + COLLISION_SHAPES.size() + " 个方块碰撞形状");
        } catch (Exception e) {
            System.err.println("[数据] blockCollisionShapes.json 加载失败: " + e.getMessage());
        }
    }

    /** 该方块是否有碰撞箱(用于"不能放在玩家脚下"判定; 火把/红石粉等无碰撞方块原版可放脚下)。 */
    public static boolean hasCollision(String name) {
        if (name == null) return false;
        Integer id = COLLISION_SHAPES.get(name.startsWith("minecraft:") ? name.substring(10) : name);
        return id != null && id != 0;
    }

    /**
     * 碰撞形状表是否已载入。
     *
     * <p>【#12】{@code hasCollision} 现在被用作"方块是否阻挡移动"的**权威判据**
     * （原版 {@code WalkNodeEvaluator.isBlocked} 用的就是碰撞箱是否为空）。
     * 但若 {@code blockCollisionShapes.json} 载入失败，整张表为空 →
     * {@code hasCollision} 对一切方块恒返回 false → 所有实体都会穿过地面掉下去。
     * 因此调用方必须先问这个开关，未载入时回退到 {@code isSolidOpaque} 的近似判定。
     */
    public static boolean collisionShapesLoaded() {
        return !COLLISION_SHAPES.isEmpty();
    }

    /**
     * 从 json/1.21.11/blocks.json 载入原版硬度、掉落物与不可破坏表。
     * drops 字段是原版战利品表的首个掉落物品 id(如 stone->cobblestone、deepslate->cobbled_deepslate),
     * 用它替代原先的硬编码映射可自动覆盖上千个方块。
     */
    private static void loadHardness() {
        try (FileReader r = new FileReader(Paths.get("json", "1.21.11", "blocks.json").toString())) {
            JsonArray array = JsonParser.parseReader(r).getAsJsonArray();
            int n = 0;
            for (JsonElement el : array) {
                JsonObject obj = el.getAsJsonObject();
                String name = obj.get("name").getAsString();
                if (obj.has("hardness")) {
                    blockHardness.put(name, obj.get("hardness").getAsFloat());
                    n++;
                }
                if (obj.has("resistance")) {
                    blockResistance.put(name, obj.get("resistance").getAsFloat());
                }
                // hardness=-1 或 diggable=false → 生存模式绝对挖不掉(基岩/传送门/命令方块等)
                boolean unbreak = obj.has("hardness") && obj.get("hardness").getAsFloat() < 0.0f
                    || obj.has("diggable") && !obj.get("diggable").getAsBoolean();
                if (unbreak) UNBREAKABLE.add(name);
                // drops 字段是原版主掉落物品 id 数组(单元素): stone->cobblestone 等
                if (obj.has("drops") && obj.get("drops").isJsonArray()) {
                    JsonArray drops = obj.getAsJsonArray("drops");
                    for (JsonElement de : drops) {
                        if (!de.isJsonPrimitive()) continue;
                        String item = itemIdToName.getOrDefault(de.getAsInt(), null);
                        if (item != null && !item.equals("unknown")) {
                            blockDropItem.put(name, item);
                            break;
                        }
                    }
                }
            }
            // blocks.json 的 drops 对床/浮冰/蓝冰/雪片层等给出空表, 但原版确实掉落自身
            for (String color : new String[]{"white","orange","magenta","light_blue","yellow","lime","pink",
                    "gray","light_gray","cyan","purple","blue","brown","green","red","black"}) {
                blockDropItem.put(color + "_bed", color + "_bed");
            }
            blockDropItem.putIfAbsent("snow", "snowball");
            blockDropItem.put("packed_ice", "packed_ice");
            blockDropItem.put("blue_ice", "blue_ice");
            System.out.println("[数据] 已从 blocks.json 载入 " + n + " 个方块硬度, "
                + blockDropItem.size() + " 个掉落物映射, " + UNBREAKABLE.size() + " 个不可破坏方块");
        } catch (Exception e) {
            System.err.println("[数据] blocks.json 硬度加载失败(沿用内置表): " + e.getMessage());
        }
    }

    /** 生存模式下无法被破坏的方块(原版 hardness=-1)。创造模式仍可破坏。 */
    private static final java.util.Set<String> UNBREAKABLE = new java.util.HashSet<>();
    /** 方块名 -> 原版主掉落物品名。缺键表示该方块不掉落任何东西。 */
    private static final Map<String, String> blockDropItem = new HashMap<>();

    public static boolean isUnbreakable(String blockName) {
        return blockName != null && UNBREAKABLE.contains(blockName);
    }

    /** 原版主掉落物品名; 返回 null 表示不掉落。 */
    public static String getBlockDropItem(String blockName) {
        return blockName == null ? null : blockDropItem.get(blockName);
    }

    private static void loadBlocks() {
        try {
            String path = Paths.get("block", "blocks.json").toString();
            JsonArray array = JsonParser.parseReader(new FileReader(path)).getAsJsonArray();
            for (JsonElement el : array) {
                JsonObject obj   = el.getAsJsonObject();
                int    id           = obj.get("id").getAsInt();
                int    defaultState = obj.get("defaultState").getAsInt();
                String name         = obj.get("name").getAsString();
                blockIdToState.put(id,   defaultState);
                nameToState.put(name,    defaultState);
                if (obj.has("harvestTools")) {
                    JsonObject ht = obj.getAsJsonObject("harvestTools");
                    java.util.Set<Integer> s = new java.util.HashSet<>();
                    for (java.util.Map.Entry<String, JsonElement> e : ht.entrySet()) {
                        if (e.getValue().getAsBoolean()) s.add(Integer.parseInt(e.getKey()));
                    }
                    blockHarvestTools.put(name, s);
                }
            }
            System.out.println("[数据] 已加载 " + blockIdToState.size() + " 个方块定义");
        } catch (Exception e) {
            System.err.println("[错误] 无法加载 blocks.json: " + e.getMessage());
        }
    }

    private static void loadEnchantments() {
        try {
            String path = Paths.get("data", "enchantment.json").toString();
            JsonObject root = JsonParser.parseReader(new FileReader(path)).getAsJsonObject();
            JsonObject enc = root.getAsJsonObject("minecraft:enchantment");
            JsonArray value = enc.getAsJsonArray("value");
            for (JsonElement el : value) {
                JsonObject o = el.getAsJsonObject();
                int id = o.get("id").getAsInt();
                String name = o.get("name").getAsString();
                if (name.startsWith("minecraft:")) name = name.substring(10);
                enchantNameToId.put(name, id);
                enchantIdToName.put(id, name);
            }
            System.out.println("[数据] 已加载 " + enchantNameToId.size() + " 个附魔定义");
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 enchantment.json: " + e.getMessage());
        }
    }

    public static boolean canHarvest(String blockName, int heldItemId) {
        java.util.Set<Integer> tools = blockHarvestTools.get(blockName);
        if (tools == null || tools.isEmpty()) return true; // 无工具要求 → 空手也可挖(掉落)
        if (heldItemId <= 0) return false;
        String heldCat = toolCategory(heldItemId);
        if (heldCat == null) return false; // 手持非工具, 不能挖需要工具的方块
        int heldTier = toolTier(heldItemId);
        // 在 harvestTools 集合中, 与本手持类别相同的工具里取最低所需等级;
        // 若集合中存在同类别的"无等级"工具(剪刀/剑), 则该类无需等级比对。
        int requiredTier = Integer.MAX_VALUE;
        boolean tierlessMatch = false;
        for (int t : tools) {
            String tc = toolCategory(t);
            if (tc == null || !tc.equals(heldCat)) continue;
            int tier = toolTier(t);
            if (tier < 0) tierlessMatch = true;          // 剪刀/剑之类无等级工具
            else requiredTier = Math.min(requiredTier, tier);
        }
        if (tierlessMatch) return true;                   // 手持同类无等级工具即可
        if (requiredTier == Integer.MAX_VALUE) return false; // 该类别无允许工具
        return heldTier >= requiredTier;                  // 等级比对(木镐 < 铁级 → 失败)
    }

    /** 由物品 id 推断工具类别(pickaxe/axe/shovel/hoe/shears), 非工具返回 null。 */
    public static String toolCategory(int itemId) {
        String n = itemIdToName(itemId);
        if (n == null) return null;
        if (n.contains("pickaxe")) return "pickaxe";
        if (n.contains("axe")) return "axe";
        if (n.contains("shovel")) return "shovel";
        if (n.contains("hoe")) return "hoe";
        if (n.contains("shears")) return "shears";
        // ★【#84b】漏了剑 ⇒ `canHarvest("cobweb", sword)` 恒 false，蛛网按"不对工具"算 5 倍。
        //   原版蛛网的 `harvestTools` 就是 7 把剑 + 剪刀。
        if (n.contains("sword")) return "sword";
        return null;
    }

    /**
     * 手持物品的挖掘等级 (0=wood, 1=copper/stone, 2=iron, 3=diamond, 4=netherite)。
     * 非分级工具(剪刀/剑)或无工具返回 -1。
     */
    public static int toolTier(int itemId) {
        String n = itemIdToName(itemId);
        if (n == null) return -1;
        Integer tier = TOOL_TIER.get(n);
        return tier == null ? -1 : tier;
    }

    public static int getEnchantId(String name) {
        if (name == null) return -1;
        if (name.startsWith("minecraft:")) name = name.substring(10);
        return enchantNameToId.getOrDefault(name, -1);
    }

    /** 附魔 id → 名称（供铁砧合并等需要按 id 查最大等级的场景）。 */
    public static String getEnchantName(int id) {
        return enchantIdToName.get(id);
    }

    public static boolean isFortuneable(String blockName) {
        return fortuneableBlocks.contains(blockName);
    }

    // ── 挖掘速度 / 反作弊 ──────────────────────────────────────────────────
    private static final Map<String, Float> blockHardness = new HashMap<>();

    /**
     * 方块名 → **爆炸抗性**（原版 {@code Block.getExplosionResistance()}）。
     *
     * <p>★★★【2026-10-28 修复】此前 {@code ExplosionEngine.blastResistance} 是**硬编码
     * switch + default 1.0f**，而原版 1166 个方块里 **1062 个（91.1%）抗爆值 ≠ 1.0**：
     * <pre>
     *   command_block / structure_block / end_gateway / light  原版 3.6e6（爆炸免疫）→ 我方 1.0（被炸掉）
     *   bricks / stone_bricks / iron_bars                      原版 6.0           → 我方 1.0（过度破坏）
     *   oak_sapling / 各种花                                   原版 0.0           → 我方 1.0（破坏不足）
     * </pre>
     * 实测分布：**过度破坏 589 个 / 破坏不足 426 个**。
     * 数据源 {@code json/1.21.11/blocks.json} 的 {@code resistance} 字段，
     * 已与 jar 的 {@code getExplosionResistance()} 逐条对拍 **1166/1166 = 100%** 一致。
     */
    private static final Map<String, Float> blockResistance = new HashMap<>();
    static {
        // 常见方块硬度 (原版值, 单位: 秒·速度因子)。未知方块默认 0.5。
        blockHardness.put("air", 0.0f);
        blockHardness.put("dirt", 0.5f);
        blockHardness.put("grass_block", 0.6f);
        blockHardness.put("sand", 0.5f);
        blockHardness.put("gravel", 0.6f);
        blockHardness.put("coarse_dirt", 0.5f);
        blockHardness.put("podzol", 0.5f);
        blockHardness.put("mycelium", 0.6f);
        blockHardness.put("snow", 0.1f);
        blockHardness.put("snow_block", 0.2f);
        blockHardness.put("clay", 0.6f);
        blockHardness.put("soul_sand", 0.5f);
        blockHardness.put("soul_soil", 0.5f);
        blockHardness.put("netherrack", 0.4f);
        blockHardness.put("magma_block", 0.5f);
        blockHardness.put("glowstone", 0.3f);
        blockHardness.put("cobweb", 4.0f);
        blockHardness.put("oak_log", 2.0f);
        blockHardness.put("spruce_log", 2.0f);
        blockHardness.put("birch_log", 2.0f);
        blockHardness.put("jungle_log", 2.0f);
        blockHardness.put("acacia_log", 2.0f);
        blockHardness.put("dark_oak_log", 2.0f);
        blockHardness.put("mangrove_log", 2.0f);
        blockHardness.put("cherry_log", 2.0f);
        blockHardness.put("pale_oak_log", 2.0f);
        blockHardness.put("crimson_stem", 2.0f);
        blockHardness.put("warped_stem", 2.0f);
        blockHardness.put("oak_planks", 2.0f);
        blockHardness.put("oak_wood", 2.0f);
        blockHardness.put("stone", 2.0f);
        blockHardness.put("cobblestone", 2.0f);
        blockHardness.put("andesite", 1.5f);
        blockHardness.put("diorite", 1.5f);
        blockHardness.put("granite", 1.5f);
        blockHardness.put("deepslate", 3.0f);
        blockHardness.put("cobbled_deepslate", 3.5f);
        blockHardness.put("sandstone", 0.8f);
        blockHardness.put("obsidian", 50.0f);
        blockHardness.put("crying_obsidian", 50.0f);
        blockHardness.put("enchanting_table", 5.0f);
        blockHardness.put("anvil", 5.0f);
        blockHardness.put("iron_block", 5.0f);
        blockHardness.put("gold_block", 3.0f);
        blockHardness.put("diamond_block", 5.0f);
        blockHardness.put("netherite_block", 50.0f);
        blockHardness.put("bedrock", 3600000.0f);
        blockHardness.put("coal_ore", 3.0f);
        blockHardness.put("deepslate_coal_ore", 4.5f);
        blockHardness.put("iron_ore", 3.0f);
        blockHardness.put("deepslate_iron_ore", 4.5f);
        blockHardness.put("copper_ore", 3.0f);
        blockHardness.put("deepslate_copper_ore", 4.5f);
        blockHardness.put("gold_ore", 3.0f);
        blockHardness.put("deepslate_gold_ore", 4.5f);
        blockHardness.put("redstone_ore", 3.0f);
        blockHardness.put("deepslate_redstone_ore", 4.5f);
        blockHardness.put("emerald_ore", 3.0f);
        blockHardness.put("deepslate_emerald_ore", 4.5f);
        blockHardness.put("lapis_ore", 3.0f);
        blockHardness.put("deepslate_lapis_ore", 4.5f);
        blockHardness.put("diamond_ore", 3.0f);
        blockHardness.put("deepslate_diamond_ore", 4.5f);
        blockHardness.put("nether_quartz_ore", 3.0f);
        blockHardness.put("nether_gold_ore", 3.0f);
        blockHardness.put("ancient_debris", 30.0f);
        blockHardness.put("end_stone", 3.0f);
        blockHardness.put("iron_bars", 5.0f);
        blockHardness.put("glass", 0.3f);
        blockHardness.put("bookshelf", 1.5f);
        blockHardness.put("crafting_table", 2.5f);
        blockHardness.put("furnace", 3.5f);
        blockHardness.put("smoker", 3.5f);
        blockHardness.put("blast_furnace", 3.5f);
        blockHardness.put("chest", 2.5f);
        blockHardness.put("ender_chest", 22.5f);
        blockHardness.put("mob_spawner", 5.0f);
        blockHardness.put("ice", 0.5f);
        blockHardness.put("packed_ice", 0.5f);
        blockHardness.put("blue_ice", 0.5f);
        blockHardness.put("terracotta", 1.25f);
        blockHardness.put("nether_brick", 2.0f);
        blockHardness.put("bricks", 2.0f);
        blockHardness.put("stone_bricks", 1.5f);
        blockHardness.put("end_stone_bricks", 3.0f);
        blockHardness.put("prismarine", 1.5f);
    }

    public static float getBlockHardness(String blockName) {
        return blockHardness.getOrDefault(blockName, 0.5f);
    }

    /**
     * 爆炸抗性（原版 {@code Block.getExplosionResistance()}）。
     *
     * <p>表未载入时回退到 1.0（原版多数普通方块的量级），**绝不返回 0**
     * —— 那会让一切方块被最弱的爆炸无条件抹掉。
     *
     * @param blockName 方块名（可带 {@code minecraft:} 前缀）
     * @return 抗爆值；{@code null} 名返回 1.0
     */
    public static float getExplosionResistance(String blockName) {
        if (blockName == null) return 1.0f;
        String n = blockName.startsWith("minecraft:") ? blockName.substring(10) : blockName;
        Float v = blockResistance.get(n);
        return v == null ? 1.0f : v;
    }

    /** 抗爆表条目数（0 = JSON 未载入，{@link #getExplosionResistance} 全部走回退值）。 */
    public static int explosionResistanceTableSize() {
        return blockResistance.size();
    }

    /** 最佳工具速度 (netherite 9.0) — 用于反作弊下界估算, 合法玩家永远 >= 此值。 */
    public static float bestToolSpeed() {
        return 9.0f;
    }

    /**
     * 最佳情况下挖穿该方块所需秒数 (用最佳工具速度, 假设用对工具)。
     * 用于服务端反作弊: 合法玩家实际耗时 >= 此值, 改包瞬破会被拒绝。
     */
    public static float getBreakSecondsBestCase(String blockName) {
        if (isUnbreakable(blockName)) return Float.MAX_VALUE;
        float h = getBlockHardness(blockName);
        if (h <= 0.0f) return 0.0f;
        return (h * 1.5f) / bestToolSpeed();
    }

    /** 工具速度 (原版 Tier 速度: gold 12.0 最快但挖掘等级 0, netherite 9.0)。 */
    public static float toolSpeed(int heldItemId) {
        String name = itemIdToName(heldItemId);
        if (name == null) return 1.0f;
        if (name.startsWith("golden_")) return 12.0f;
        if (name.startsWith("netherite_")) return 9.0f;
        if (name.startsWith("diamond_")) return 8.0f;
        if (name.startsWith("iron_")) return 6.0f;
        if (name.startsWith("stone_")) return 4.0f;
        if (name.startsWith("copper_")) return 3.0f;
        if (name.startsWith("wooden_")) return 2.0f;
        return 1.0f;
    }

    /**
     * 手持指定物品挖穿该方块的估算秒数 (原版公式: 对工具 hardness*1.5/speed, 不对工具 hardness*5/hand)。
     * 用于生存挖掘裂纹阶段同步 —— 曾用 best-case 导致观战者裂纹中途消失。
     */
    /** 【#84】方块音效表（`block/vanilla_block_sound.txt`）：名字 → `{break, step, place}`。 */
    private static Map<String, String[]> BLOCK_SOUND = null;

    private static Map<String, String[]> blockSoundTable() {
        if (BLOCK_SOUND != null) return BLOCK_SOUND;
        Map<String, String[]> m = new HashMap<>();
        java.io.File f = new java.io.File("block/vanilla_block_sound.txt");
        if (!f.isFile()) f = new java.io.File("../block/vanilla_block_sound.txt");
        if (!f.isFile()) {
            BLOCK_SOUND = m;
            return BLOCK_SOUND;
        }
        int rows = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                java.nio.file.Files.newInputStream(f.toPath()),
                java.nio.charset.StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length < 6 || !"S".equals(q[0])) continue;
                // 列序：break step place hit fall；`intentionally_empty` 的方块没有音效
                // ★ 实际值是裸的 `intentionally_empty`（没有 `block.` 前缀和 `.break` 后缀），
                //   第一版按后缀过滤 ⇒ 水/岩浆会被当成 `minecraft:intentionally_empty` 发出去。
                if ("intentionally_empty".equals(q[2])) continue;
                // 列序：break step place **hit fall** —— 五种全存（#125：原先只存前三种，
                // `hit`/`fall` 直接丢掉，落地/挖掘音效无从取用）。
                m.put(q[1], new String[]{q[2], q[3], q[4], q[5], q[6]});
                rows++;
            }
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 vanilla_block_sound.txt: " + e.getMessage());
            m.clear();
        }
        BLOCK_SOUND = m;
        if (rows > 0) System.out.println("[数据] 方块音效表 " + rows + " 项");
        return BLOCK_SOUND;
    }

    /**
     * 【#84】方块音效 id（原版 `SoundType`，逐方块数据）。
     *
     * @param kind {@code break} / {@code step} / {@code place} / {@code hit} / {@code fall}
     * @return 完整声音 id（如 `minecraft:block.stone.break`）；无音效返回 null
     */
    /** 【#84 红测开关】复现旧行为：完全没有方块音效。 */
    private static final boolean LEGACY_BLOCK_SOUND = Boolean.getBoolean("charun.legacyBlockSound");

    public static String blockSound(String blockName, String kind) {
        if (LEGACY_BLOCK_SOUND || blockName == null) return null;
        String n = blockName.startsWith("minecraft:") ? blockName.substring(10) : blockName;
        String[] row = blockSoundTable().get(n);
        if (row == null) return null;
        String id = switch (kind) {
            case "step" -> row[1];
            case "place" -> row[2];
            case "hit" -> row[3];
            case "fall" -> row[4];
            default -> row[0];
        };
        if (id == null || id.isEmpty()) return null;
        return id.startsWith("minecraft:") ? id : "minecraft:" + id;
    }

    public static float getBreakSeconds(String blockName, int heldItemId) {
        return getBreakSeconds(blockName, heldItemId, 0);
    }

    /**
     * 【#82】带**效率附魔**的挖掘秒数。
     *
     * <p>★★★ 原版 `Player.getDestroyProgress`：
     * <pre>
     *   f = stack.getDestroySpeed(state);          // 正确工具=等级速度，否则 **1.0**
     *   if (f &gt; 1.0F) f += efficiency² + 1;        // 效率附魔只在 f&gt;1 时加成
     *   progress/tick = f / hardness / (canHarvest ? 30 : 100);
     * </pre>
     * ⇒ 秒 = `hardness × (canHarvest ? 1.5 : 5) / f`。
     *
     * <p>★★★【#82】旧实现用 `tool.equals(getRequiredTool(blockName))` 判"对工具"——
     * **只看类别不看等级**。木镐挖钻石矿（原版等级不够 ⇒ 不掉落且按 5 倍算）被当成"对工具"，
     * 秒数从 **15.0 变成 2.25**（差 6.7 倍）；石镐挖黑曜石同理（250 → 18.75）。
     */
    public static float getBreakSeconds(String blockName, int heldItemId, int efficiency) {
        if (isUnbreakable(blockName)) return Float.MAX_VALUE;
        float h = getBlockHardness(blockName);
        if (h <= 0.0f) return 0.0f;
        if (LEGACY_BREAKTIME) {
            String tool = getToolType(heldItemId);
            if (tool.equals(getRequiredTool(blockName))) {
                return (h * 1.5f) / toolSpeed(heldItemId);
            }
            return h * 5.0f;
        }
        // MARK_BREAKTIME
        // ★★★ 类别 + **等级**都要对：`canHarvest` 里已有 `heldTier >= requiredTier` 比对。
        boolean correct = canHarvest(blockName, heldItemId);
        float f = correct ? toolSpeed(heldItemId) : 1.0f;
        // MARK_BREAK_ENV
        // ★【#84b】原版 `SwordItem.getDestroySpeed`：**蛛网 15.0**、`#sword_efficient`（树叶/藤蔓/
        //   南瓜/西瓜/可可/缠怨藤…）**1.5**，其余 1.0。项目 `toolSpeed` 对剑一律 1.0 ⇒
        //   空手挖蛛网 0.75 秒、剑也是 0.75 秒（原版剑 **0.05 秒**，快 15 倍）。
        if (!LEGACY_BREAK_ENV && isSword(heldItemId)) {
            String bare = stripNs(blockName);
            if ("cobweb".equals(bare)) {
                f = 15.0f;
            } else if (inTagCached("sword_efficient", bare)) {
                f = 1.5f;
            }
        }
        if (f > 1.0f && efficiency > 0) f += (float) (efficiency * efficiency + 1);
        return h * (correct ? 1.5f : 5.0f) / f;
    }

    /**
     * 【#84b】带**环境惩罚**的挖掘秒数。
     *
     * <p>原版 `Player.getDestroySpeed` 末尾：
     * <pre>
     *   if (isEyeInFluid(WATER) &amp;&amp; !hasAquaAffinity) f /= 5.0F;   // 水下（无水下速掘）
     *   if (!onGround) f /= 5.0F;                                  // 悬空
     * </pre>
     * 两者可叠加（水下悬空 = /25）。
     */
    public static float getBreakSeconds(String blockName, int heldItemId, int efficiency,
                                        boolean inWater, boolean onGround, boolean aquaAffinity) {
        float sec = getBreakSeconds(blockName, heldItemId, efficiency);
        if (sec >= Float.MAX_VALUE) return sec;
        // ★ 只留一份实现：环境系数统一走 `environmentFactor`（红测开关才翻转得动）
        float f = environmentFactor(inWater, onGround, aquaAffinity);
        return f >= 1.0f ? sec : sec / f;
    }

    /** 环境惩罚倍率（纯函数，测试用）：返回 `f` 的系数，`<1` 表示变慢。 */
    public static float environmentFactor(boolean inWater, boolean onGround, boolean aquaAffinity) {
        if (LEGACY_BREAK_ENV) return 1.0f;
        float f = 1.0f;
        if (inWater && !aquaAffinity) f *= 0.2f;
        if (!onGround) f *= 0.2f;
        return f;
    }

    /** 【#84b 红测开关】复现旧行为：无环境惩罚、剑无特殊速度。 */
    private static final boolean LEGACY_BREAK_ENV = Boolean.getBoolean("charun.legacyBreakEnv");

    private static boolean isSword(int itemId) {
        String n = itemIdToName(itemId);
        return n != null && n.endsWith("_sword");
    }

    private static String stripNs(String n) {
        if (n == null) return "";
        return n.startsWith("minecraft:") ? n.substring("minecraft:".length()) : n;
    }

    /** 方块 tag 缓存（`json/minecraft/tags/block/<tag>.json`，支持 `#other` 递归）。 */
    private static final Map<String, java.util.Set<String>> BLOCK_TAGS = new HashMap<>();

    /** 【#90】方块是否属于某 tag（`json/minecraft/tags/block/<tag>.json`，支持 `#other` 递归）。 */
    public static boolean inTagCached(String tag, String blockName) {
        java.util.Set<String> set = BLOCK_TAGS.get(tag);
        if (set == null) {
            set = new java.util.HashSet<>();
            expandBlockTag(tag, set, 0);
            BLOCK_TAGS.put(tag, set);
        }
        return set.contains(blockName);
    }

    private static void expandBlockTag(String tag, java.util.Set<String> out, int depth) {
        if (depth > 4) return;
        java.io.File f = new java.io.File("json/minecraft/tags/block/" + tag + ".json");
        if (!f.isFile()) f = new java.io.File("../json/minecraft/tags/block/" + tag + ".json");
        if (!f.isFile()) return;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                java.nio.file.Files.newInputStream(f.toPath()),
                java.nio.charset.StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String ln;
            while ((ln = r.readLine()) != null) sb.append(ln);
            com.google.gson.JsonObject o =
                    com.google.gson.JsonParser.parseString(sb.toString()).getAsJsonObject();
            if (!o.has("values")) return;
            for (com.google.gson.JsonElement el : o.getAsJsonArray("values")) {
                String v = el.getAsString();
                if (v.startsWith("#")) expandBlockTag(stripNs(v.substring(1)), out, depth + 1);
                else out.add(stripNs(v));
            }
        } catch (Exception ignored) {
            // tag 读不出来当空表
        }
    }

    /** 【#82 红测开关】回退旧逻辑（只看工具类别，且忽略效率附魔）。 */
    private static final boolean LEGACY_BREAKTIME = Boolean.getBoolean("charun.legacyBreakTime");

    /** 判断手持物品是否为某种工具 (pickaxe/axe/shovel), 用于"对工具"判定。 */
    public static String getToolType(int heldItemId) {
        String name = itemIdToName(heldItemId);
        if (name == null) return "none";
        if (name.endsWith("_pickaxe")) return "pickaxe";
        if (name.endsWith("_axe")) return "axe";
        if (name.endsWith("_shovel")) return "shovel";
        if (name.endsWith("_hoe")) return "hoe";
        if (name.endsWith("_sword")) return "sword";
        return "hand";
    }

    /** 方块需要的工具类型 (与 harvest 工具映射一致)。 */
    public static String getRequiredTool(String blockName) {
        if (blockName.endsWith("_ore") || blockName.endsWith("_log") || blockName.endsWith("_wood")
                || blockName.equals("stone") || blockName.equals("cobblestone") || blockName.equals("andesite")
                || blockName.equals("diorite") || blockName.equals("granite") || blockName.equals("deepslate")
                || blockName.equals("cobbled_deepslate") || blockName.equals("obsidian")
                || blockName.equals("crying_obsidian") || blockName.equals("enchanting_table")
                || blockName.equals("anvil") || blockName.equals("iron_block") || blockName.equals("gold_block")
                || blockName.equals("diamond_block") || blockName.equals("netherite_block")
                || blockName.equals("iron_bars") || blockName.equals("mob_spawner")
                || blockName.equals("sandstone") || blockName.equals("nether_brick") || blockName.equals("bricks")
                || blockName.equals("stone_bricks") || blockName.equals("end_stone_bricks")
                || blockName.equals("prismarine") || blockName.equals("end_stone"))
            return "pickaxe";
        if (blockName.endsWith("_planks") || blockName.equals("bookshelf") || blockName.equals("crafting_table")
                || blockName.equals("chest") || blockName.equals("furnace") || blockName.equals("smoker")
                || blockName.equals("blast_furnace"))
            return "axe";
        if (blockName.equals("dirt") || blockName.equals("grass_block") || blockName.equals("sand")
                || blockName.equals("gravel") || blockName.equals("clay") || blockName.equals("soul_sand")
                || blockName.equals("soul_soil") || blockName.equals("snow_block") || blockName.equals("snow")
                || blockName.equals("coarse_dirt") || blockName.equals("podzol") || blockName.equals("mycelium")
                || blockName.equals("netherrack") || blockName.equals("magma_block") || blockName.equals("glowstone")
                || blockName.equals("ice") || blockName.equals("packed_ice") || blockName.equals("blue_ice")
                || blockName.equals("terracotta"))
            return "shovel";
        return "none";
    }

    public static boolean usesCorrectTool(String blockName, int heldItemId) {
        String req = getRequiredTool(blockName);
        if ("none".equals(req)) return true;
        return req.equals(getToolType(heldItemId));
    }

    private static void loadItems() {
        try {
            String path = Paths.get("block", "items.json").toString();
            JsonArray array = JsonParser.parseReader(new FileReader(path)).getAsJsonArray();
            for (JsonElement el : array) {
                JsonObject obj = el.getAsJsonObject();
                int    id   = obj.get("id").getAsInt();
                String name = obj.get("name").getAsString();
                itemIdToName.put(id, name);
                itemByName.put(name, id);
            }
            System.out.println("[数据] 已加载 " + itemIdToName.size() + " 个物品定义");
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 items.json: " + e.getMessage());
        }
        // 物品堆叠上限: 从 json/1.21.11/items.json 读 stackSize (block/items.json 无此字段)
        try {
            java.io.File f = new java.io.File("json/1.21.11/items.json");
            if (f.exists()) {
                JsonArray arr = JsonParser.parseReader(new java.io.FileReader(f)).getAsJsonArray();
                int n = 0;
                for (JsonElement el : arr) {
                    JsonObject obj = el.getAsJsonObject();
                    String name = obj.get("name").getAsString();
                    if (name.startsWith("minecraft:")) name = name.substring(10);
                    int stack = obj.has("stackSize") ? obj.get("stackSize").getAsInt() : 64;
                    ITEM_STACK.put(name, stack);
                    n++;
                }
                System.out.println("[数据] 物品堆叠上限已加载 " + n + " 项");
            }
        } catch (Exception e) {
            System.err.println("[警告] 无法加载物品堆叠上限: " + e.getMessage());
        }
    }

    /** 物品堆叠上限 (原版: 大多数 64, 末影珍珠/箭/蛋等 16, 桶/药水/末影之眼等 1)。 */
    public static int getStackSize(String itemName) {
        if (itemName == null) return 64;
        String n = itemName.startsWith("minecraft:") ? itemName.substring(10) : itemName;
        Integer v = ITEM_STACK.get(n);
        return v != null ? v : 64;
    }

    /** 【#63】惰性加载 `block/vanilla_item_meta.txt`（`I <id> <name> <stack> <maxDamage> ...`）。 */
    private static int[] itemMaxDamageTable() {
        if (ITEM_MAX_DAMAGE != null) return ITEM_MAX_DAMAGE;
        if (Boolean.getBoolean("charun.legacyItemDurability")) {
            ITEM_MAX_DAMAGE = new int[0];      // 空表 ⇒ 全部回退前缀启发式
            return ITEM_MAX_DAMAGE;
        }
        java.io.File f = new java.io.File("block/vanilla_item_meta.txt");
        if (!f.isFile()) f = new java.io.File("../block/vanilla_item_meta.txt");
        if (!f.isFile()) {
            ITEM_MAX_DAMAGE = new int[0];
            return ITEM_MAX_DAMAGE;
        }
        int[] tmp = new int[256];
        int max = -1;
        int rows = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.InputStreamReader(new java.io.FileInputStream(f),
                        java.nio.charset.StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] p = ln.trim().split("\\s+");
                if (p.length < 5 || !"I".equals(p[0])) continue;
                int id, dmg;
                try {
                    id = Integer.parseInt(p[1]);
                    dmg = Integer.parseInt(p[4]);
                } catch (NumberFormatException ex) {
                    continue;
                }
                if (id < 0) continue;
                if (id >= tmp.length) {
                    int cap = tmp.length;
                    while (cap <= id) cap <<= 1;
                    tmp = java.util.Arrays.copyOf(tmp, cap);   // copyOf 自动补 0，别再加 fill
                }
                tmp[id] = dmg + 1;             // +1 ⇒ 0 保留给"表未列出"
                if (id > max) max = id;
                rows++;
            }
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 vanilla_item_meta.txt: " + e.getMessage());
            ITEM_MAX_DAMAGE = new int[0];
            return ITEM_MAX_DAMAGE;
        }
        if (max < 0 || rows == 0) {
            ITEM_MAX_DAMAGE = new int[0];
            return ITEM_MAX_DAMAGE;
        }
        ITEM_MAX_DAMAGE = java.util.Arrays.copyOf(tmp, max + 1);
        return ITEM_MAX_DAMAGE;
    }

    /**
     * 【#63】原版 `ItemStack.getMaxDamage()` 的逐物品值；{@code 0} = 该物品无耐久。
     * 表缺失或未列出该物品时回退 {@code legacyDurability(name)}（旧前缀启发式）。
     */
    public static int getMaxDurability(int itemId) {
        int[] t = itemMaxDamageTable();
        if (itemId >= 0 && itemId < t.length && t[itemId] > 0) return t[itemId] - 1;
        if (t.length > 0) return 0;            // 表在、但该 id 未列出 ⇒ 明确无耐久
        return -1;                             // 表缺失 ⇒ 调用方回退旧逻辑
    }

    public static int getMaxDurability(String itemName) {
        if (itemName == null) return 0;
        String n = itemName.startsWith("minecraft:") ? itemName.substring(10) : itemName;
        Integer id = itemByName.get(n);
        if (id == null) return 0;
        int v = getMaxDurability(id);
        if (v >= 0) return v;
        return legacyDurability(n);
    }

    /** 旧实现（前缀启发式）：仅在 `-Dcharun.legacyItemDurability=true` 或表缺失时使用。 */
    public static int legacyDurability(String item) {
        if (item == null) return 0;
        String n = item.startsWith("minecraft:") ? item.substring(10) : item;
        if (n.startsWith("wooden_")) return 59;
        if (n.startsWith("stone_")) return 131;
        if (n.startsWith("iron_")) return 250;
        if (n.startsWith("golden_")) return 32;
        if (n.startsWith("diamond_")) return 1561;
        if (n.startsWith("netherite_")) return 2031;
        return switch (n) {
            case "bow" -> 384;
            case "crossbow" -> 465;
            case "trident" -> 250;
            case "shield" -> 336;
            case "fishing_rod" -> 64;
            case "flint_and_steel" -> 64;
            case "shears" -> 238;
            case "elytra" -> 432;
            case "leather_helmet", "leather_boots" -> 55;
            case "leather_chestplate" -> 80;
            case "leather_leggings" -> 75;
            case "chainmail_helmet", "chainmail_boots" -> 165;
            case "chainmail_chestplate" -> 240;
            case "chainmail_leggings" -> 225;
            case "turtle_helmet" -> 275;
            default -> 0;
        };
    }

    public static int getStackSize(int itemId) {
        String name = itemIdToName.get(itemId);
        return getStackSize(name);
    }

    public static int getDefaultState(int blockId) {
        return blockIdToState.getOrDefault(blockId, 1);
    }

    public static int getDefaultStateForItem(int itemId) {
        if (itemIdToName.isEmpty()) {
            return blockIdToState.getOrDefault(itemId, 0);
        }
        String name = itemIdToName.get(itemId);
        if (name == null) return 0;
        if (name.equals("redstone")) {
            name = "redstone_wire";
        } else if (name.equals("string")) {
            name = "tripwire";
        } else if (name.equals("wheat_seeds")) {
            name = "wheat";
        } else if (name.equals("melon_seeds")) {
            name = "melon_stem";
        }
        Integer state = nameToState.get(name);
        if (state == null) return 0;
        return state;
    }

    public static String itemIdToName(int itemId) {
        return itemIdToName.getOrDefault(itemId, "unknown");
    }

    public static int getItemIdByName(String name) {
        for (Map.Entry<Integer, String> e : itemIdToName.entrySet()) {
            if (e.getValue().equals(name)) return e.getKey();
        }
        return 0;
    }

    public static java.util.Set<String> getAllItemNames() {
        return new java.util.HashSet<>(itemIdToName.values());
    }

    /**
     * 护甲值(原版 ArmorItem.getDefenseAmount)。
     * <p>原为 NetworkHandler.armorPointsOf 私有方法, 提到这里作为唯一来源:
     * 玩家护甲结算与生物装备护甲(Bug38)都必须用同一张表, 否则玩家与怪物数值会分叉。
     */
    public static int armorPointsOf(String n) {
        return switch (n) {
            case "leather_helmet", "leather_boots", "golden_boots", "chainmail_boots" -> 1;
            case "leather_leggings" -> 2;
            case "leather_chestplate", "golden_leggings" -> 3;
            case "chainmail_helmet", "iron_helmet", "golden_helmet",
                 "iron_boots", "turtle_helmet" -> 2;
            case "diamond_helmet", "netherite_helmet",
                 "diamond_boots", "netherite_boots" -> 3;
            case "chainmail_leggings" -> 4;
            case "chainmail_chestplate", "golden_chestplate", "iron_leggings" -> 5;
            case "iron_chestplate", "diamond_leggings", "netherite_leggings" -> 6;
            case "diamond_chestplate", "netherite_chestplate" -> 8;
            default -> 0;
        };
    }

    /** 护甲韧性值(原版 ArmorItem.getToughness)。 */
    public static int armorToughnessOf(String n) {
        if (n.startsWith("diamond_")) return 2;
        if (n.startsWith("netherite_")) return 3;
        if (n.startsWith("turtle_")) return 2;
        return 0;
    }

    /** 按物品 id 取护甲值(未知物品返回 0)。 */
    public static int armorPointsOfId(int itemId) {
        if (itemId <= 0) return 0;
        return armorPointsOf(itemIdToName(itemId));
    }
}
