package com.CharunCore.server.world;

import com.CharunCore.server.utils.BlockManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

public class EnchantSystem {

    /** 单个附魔实例, 对齐原版 EnchantmentInstance (附魔 id + 等级)。 */
    public static final class EnchantInstance {
        public final int enchantId;
        public final int level;
        public EnchantInstance(int enchantId, int level) {
            this.enchantId = enchantId;
            this.level = level;
        }
    }

    /** 附魔台一个槽位的结果: 经验等级消耗 + 本槽施加的全部附魔 (1-3, 对齐 selectEnchantment)。 */
    public static final class Option {
        public int cost;
        public final List<EnchantInstance> enchantments = new ArrayList<>();
        /** 主附魔字段 (取列表中第一个), 兼容旧调用方直接读 enchantId/level。 */
        public int enchantId = -1;
        public int level = 0;
    }

    /** 附魔定义 (对齐原版 min_cost/max_cost 与 weight/rarity)。 */
    private static final class Def {
        final int minBase, minPer, maxBase, maxPer, maxLevel, weight;
        final String category;
        final String group;
        Def(int minBase, int minPer, int maxBase, int maxPer, int maxLevel, int weight, String category, String group) {
            this.minBase = minBase; this.minPer = minPer;
            this.maxBase = maxBase; this.maxPer = maxPer;
            this.maxLevel = maxLevel; this.weight = weight;
            this.category = category; this.group = group;
        }
    }

    private static final Map<String, Def> DEFS = new HashMap<>();
    private static final Set<String> TREASURE = new java.util.HashSet<>();
    /** `enchantable/*` 的 tag 短名 → 物品名集合（惰性展开，含嵌套 tag）。 */
    private static final Map<String, Set<String>> ITEM_TAG_CACHE = new HashMap<>();

    // MARK_JSON_DRIVEN
    /**
     * 【#70】从原版数据加载 43 项附魔定义。
     *
     * <p>★★★ 原来是一张 **39 行手写表**，三类系统性错误（用例 `enchantdata` 红测逐条抓出）：
     * <ul>
     *   <li><b>缺 4 个</b>：`luck_of_the_sea` / `lure` / `swift_sneak` / `lunge`；</li>
     *   <li><b>2 个名字写错</b>：`curse_of_binding` / `curse_of_vanishing`（原版 `binding_curse` /
     *       `vanishing_curse`）⇒ `BlockManager.getEnchantId` 返回 -1 ⇒ 附魔台给出无效附魔；</li>
     *   <li><b>5 处数值抄错</b>：breach / piercing / quick_charge / riptide / wind_burst 的
     *       `max_cost` 与 `weight`。</li>
     * </ul>
     * 且"宝藏附魔"是**手写清单**（含 `mending`！）⇒ **附魔台永远给不出经验修补**。
     * 现改为：`json/minecraft/enchantment/*.json` 全量加载，
     * 宝藏 = 全部 − `#minecraft:in_enchanting_table`（与原版同一份判据）。
     */
    private static void loadEnchantmentData() {
        java.io.File dir = new java.io.File("json/minecraft/enchantment");
        if (!dir.isDirectory()) dir = new java.io.File("../json/minecraft/enchantment");
        java.io.File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        if (files == null) {
            System.err.println("[警告] 找不到 json/minecraft/enchantment，附魔台将不可用");
            return;
        }
        for (java.io.File f : files) {
            String name = f.getName().substring(0, f.getName().length() - 5);
            try (java.io.Reader r = new java.io.InputStreamReader(
                    java.nio.file.Files.newInputStream(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8)) {
                com.google.gson.JsonObject o =
                        com.google.gson.JsonParser.parseReader(r).getAsJsonObject();
                com.google.gson.JsonObject mn = o.getAsJsonObject("min_cost");
                com.google.gson.JsonObject mx = o.getAsJsonObject("max_cost");
                String sup = o.has("supported_items") ? o.get("supported_items").getAsString() : "";
                String excl = firstString(o.get("exclusive_set"));
                DEFS.put(name, new Def(
                        mn.get("base").getAsInt(), mn.get("per_level_above_first").getAsInt(),
                        mx.get("base").getAsInt(), mx.get("per_level_above_first").getAsInt(),
                        o.get("max_level").getAsInt(), o.get("weight").getAsInt(),
                        shortTag(sup, "enchantable/"), shortTag(excl, "exclusive_set/")));
            } catch (Exception e) {
                System.err.println("[警告] 附魔 " + name + " 加载失败: " + e.getMessage());
            }
        }
        Set<String> inTable = enchantTag("in_enchanting_table");
        for (String n : DEFS.keySet()) {
            if (!inTable.contains(n)) TREASURE.add(n);
        }
        System.out.println("[数据] 附魔定义 " + DEFS.size() + " 项（附魔台可用 "
                + (DEFS.size() - TREASURE.size()) + " 项）");
    }

    /** `#minecraft:enchantable/armor` → `armor`；空/null → null。 */
    private static String shortTag(String s, String prefix) {
        if (s == null || s.isEmpty()) return null;
        String v = s.startsWith("#") ? s.substring(1) : s;
        if (v.startsWith("minecraft:")) v = v.substring(10);
        int i = v.lastIndexOf('/');
        return i >= 0 ? v.substring(i + 1) : v;
    }

    /** `exclusive_set` 可能是字符串或数组（取第一个，本项目数据集全是单个 tag）。 */
    private static String firstString(com.google.gson.JsonElement e) {
        if (e == null) return null;
        if (e.isJsonPrimitive()) return e.getAsString();
        if (e.isJsonArray() && e.getAsJsonArray().size() > 0) {
            return e.getAsJsonArray().get(0).getAsString();
        }
        return null;
    }

    /** 展开 `tags/enchantment/<name>.json`（值可能是 `#tag` / `minecraft:xxx` / `{id,required}`）。 */
    private static Set<String> enchantTag(String name) {
        Set<String> out = new java.util.HashSet<>();
        expandTagFile("json/minecraft/tags/enchantment/" + name + ".json",
                "json/minecraft/tags/enchantment/", out, 0, true);
        return out;
    }

    /** 展开 `tags/item/<path>.json`（`path` 形如 `enchantable/armor`）。 */
    private static Set<String> itemTag(String path) {
        Set<String> cached = ITEM_TAG_CACHE.get(path);
        if (cached != null) return cached;
        Set<String> out = new java.util.HashSet<>();
        expandTagFile("json/minecraft/tags/item/" + path + ".json",
                "json/minecraft/tags/item/", out, 0, false);
        ITEM_TAG_CACHE.put(path, out);
        return out;
    }

    /**
     * 递归展开一个 tag 文件。
     *
     * @param rel   相对路径（`json/minecraft/tags/<kind>/<name>.json`）
     * @param base  该 kind 的目录前缀（用于展开 `#other_tag`）
     * @param out   输出集合
     * @param depth 深度（防环）
     * @param ench  true = 附魔 tag（值是附魔名），false = 物品 tag（值是物品名）
     */
    private static void expandTagFile(String rel, String base, Set<String> out, int depth, boolean ench) {
        if (depth > 6) return;
        java.io.File f = new java.io.File(rel);
        if (!f.isFile()) f = new java.io.File("../" + rel);
        if (!f.isFile()) return;
        try (java.io.Reader r = new java.io.InputStreamReader(
                java.nio.file.Files.newInputStream(f.toPath()),
                java.nio.charset.StandardCharsets.UTF_8)) {
            com.google.gson.JsonObject o = com.google.gson.JsonParser.parseReader(r).getAsJsonObject();
            if (!o.has("values")) return;
            for (com.google.gson.JsonElement el : o.getAsJsonArray("values")) {
                String v;
                if (el.isJsonPrimitive()) v = el.getAsString();
                else if (el.isJsonObject() && el.getAsJsonObject().has("id")) {
                    v = el.getAsJsonObject().get("id").getAsString();
                } else continue;
                if (v.startsWith("#")) {
                    String sub = v.substring(1);
                    if (sub.startsWith("minecraft:")) sub = sub.substring(10);
                    expandTagFile(base + sub + ".json", base, out, depth + 1, ench);
                } else {
                    String bare = v.startsWith("minecraft:") ? v.substring(10) : v;
                    out.add(bare);
                }
            }
        } catch (Exception ignored) {
            // 读不出来就当空 tag（调用方会退化）
        }
    }

    /** 该物品是否能接受这个附魔（按 `supported_items` 的 tag 判定）。 */
    private static boolean supportsTag(String tagShort, String itemName) {
        if (tagShort == null) return false;
        return itemTag("enchantable/" + tagShort).contains(itemName);
    }

    /** 该物品能否被附魔（属于任一 `enchantable/*` tag）。 */
    private static boolean isEnchantable(String itemName) {
        if (itemName == null) return false;
        for (String t : ENCHANTABLE_TAGS) {
            if (itemTag("enchantable/" + t).contains(itemName)) return true;
        }
        return false;
    }

    static {
        loadEnchantmentData();
    }

    /** 附魔名称 → 最大等级（原版 Enchantment.getMaxLevel）。未知返回 1。供铁砧合并等使用。 */
    public static int getEnchantMaxLevel(String name) {
        if (name == null) return 1;
        if (name.startsWith("minecraft:")) name = name.substring(10);
        Def d = DEFS.get(name);
        return d != null ? d.maxLevel : 1;
    }

    // ── Bug6/12: 铁砧按注册表 id 操作附魔所需的定义查询 ─────────────────────
    private static final Map<Integer, String> ID_TO_NAME = new HashMap<>();
    private static final Map<Integer, Integer> ID_TO_ANVIL_COST = new HashMap<>();
    private static final Map<String, Integer> NAME_TO_ID = new HashMap<>();

    static {
        try (java.io.Reader r = new java.io.InputStreamReader(
                new java.io.FileInputStream("data/enchantment.json"),
                java.nio.charset.StandardCharsets.UTF_8)) {
            com.google.gson.JsonObject root = com.google.gson.JsonParser.parseReader(r).getAsJsonObject();
            for (com.google.gson.JsonElement e : root.getAsJsonObject("minecraft:enchantment").getAsJsonArray("value")) {
                com.google.gson.JsonObject o = e.getAsJsonObject();
                int id = o.get("id").getAsInt();
                String name = o.get("name").getAsString();
                ID_TO_NAME.put(id, name.startsWith("minecraft:") ? name.substring(10) : name);
                NAME_TO_ID.put(name.startsWith("minecraft:") ? name.substring(10) : name, id);
                ID_TO_ANVIL_COST.put(id, o.getAsJsonObject("element").get("anvil_cost").getAsInt());
            }
        } catch (Exception ignored) {}
    }

    /** 附魔注册表 id → 最大等级; 未知返回 1。 */
    public static int maxLevelById(int enchantId) {
        String n = ID_TO_NAME.get(enchantId);
        return getEnchantMaxLevel(n);
    }

    /** 附魔注册表 id → 原版 anvil_cost (铁砧消耗权重); 未知返回 1。 */
    public static int anvilCostById(int enchantId) {
        return ID_TO_ANVIL_COST.getOrDefault(enchantId, 1);
    }

    /** 原版 Enchantment.areCompatible: 同一互斥组(exclusive_set)的两个附魔不兼容。 */
    public static boolean areCompatibleById(int a, int b) {
        Def da = a == b ? null : DEFS.get(ID_TO_NAME.get(a));
        Def db = DEFS.get(ID_TO_NAME.get(b));
        String ga = da == null ? null : da.group;
        String gb = db == null ? null : db.group;
        return ga == null || gb == null || !ga.equals(gb);
    }

    /**
     * 物品命中的**第一个** `enchantable/*` tag（`none` = 不可附魔）。
     *
     * <p>★ 旧实现用名字后缀猜（`_sword`/`_pickaxe`/…）⇒ **钓鱼竿返回 none**、
     * 12 个护甲附魔混成 `armor`（靴子能附"水下呼吸"）。现在只作兼容入口，
     * 真正的判定走 {@link #supportsTag}（`supported_items` 的 tag）。
     */
    private static String itemCategory(String itemName) {
        if (itemName == null) return "none";
        for (String t : ENCHANTABLE_TAGS) {
            if (itemTag("enchantable/" + t).contains(itemName)) return t;
        }
        return "none";
    }

    /** `tags/item/enchantable/` 下的所有 tag 短名（启动时扫一次）。 */
    private static final String[] ENCHANTABLE_TAGS = listEnchantableTags();

    private static String[] listEnchantableTags() {
        java.io.File dir = new java.io.File("json/minecraft/tags/item/enchantable");
        if (!dir.isDirectory()) dir = new java.io.File("../json/minecraft/tags/item/enchantable");
        java.io.File[] fs = dir.listFiles((d, n) -> n.endsWith(".json"));
        if (fs == null) return new String[0];
        java.util.List<String> out = new java.util.ArrayList<>();
        for (java.io.File f : fs) out.add(f.getName().substring(0, f.getName().length() - 5));
        java.util.Collections.sort(out);
        return out.toArray(new String[0]);
    }

    // MARK_ENCHANTABILITY_TABLE
    /**
     * 【#71】逐物品附魔能力值（jar 导出 `block/vanilla_item_enchant.txt`，1505 项 / 77 个非零）。
     *
     * <p>★★★ 旧实现是**名字前缀表**（`iron_`=14、`golden_`=22…），与 #63 的耐久表同一类错误：
     * <ul>
     *   <li><b>护甲 ≠ 同材质工具</b>：铁护甲 **9**（不是 14）、金护甲 **25**（不是 22）；</li>
     *   <li><b>铜制工具/护甲完全没覆盖</b>：`copper_*` 工具 **13**、护甲 **8**，旧实现回落到 1；</li>
     *   <li><b>`mace` 15</b>、`shield`/`elytra` **0**（旧实现给 1）；</li>
     *   <li>`bow`/`crossbow`/`fishing_rod`/`trident`/`book` 确实是 1（这部分对）。</li>
     * </ul>
     * 表缺失或未列出该物品时回退 {@link #legacyEnchantability}。
     */
    private static Map<String, Integer> ITEM_ENCHANT = null;

    private static Map<String, Integer> itemEnchantTable() {
        if (ITEM_ENCHANT != null) return ITEM_ENCHANT;
        if (Boolean.getBoolean("charun.legacyEnchantability")) {
            ITEM_ENCHANT = Map.of();
            return ITEM_ENCHANT;
        }
        Map<String, Integer> m = new HashMap<>();
        java.io.File f = new java.io.File("block/vanilla_item_enchant.txt");
        if (!f.isFile()) f = new java.io.File("../block/vanilla_item_enchant.txt");
        if (!f.isFile()) {
            ITEM_ENCHANT = m;
            return ITEM_ENCHANT;
        }
        int rows = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                java.nio.file.Files.newInputStream(f.toPath()),
                java.nio.charset.StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length != 4 || !"E".equals(q[0])) continue;
                try {
                    m.put(q[2], Integer.parseInt(q[3]));
                    rows++;
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 vanilla_item_enchant.txt: " + e.getMessage());
            m.clear();
        }
        ITEM_ENCHANT = m;
        if (rows > 0) System.out.println("[数据] 附魔能力表 " + rows + " 项");
        return ITEM_ENCHANT;
    }

    /** 【#71】物品附魔能力值（原版 `DataComponents.ENCHANTABLE` 的 value）。 */
    public static int enchantabilityOf(String name) {
        if (name == null) return 0;
        String n = name.startsWith("minecraft:") ? name.substring(10) : name;
        Integer v = itemEnchantTable().get(n);
        if (v != null) return v;
        return legacyEnchantability(n);
    }

    /** 物品附魔能力值 (对齐原版 DataComponents.ENCHANTABLE 的 value)。 */
    private static int enchantability(String name) {
        return enchantabilityOf(name);
    }

    /** 旧实现（名字前缀表）：仅在表缺失 / `-Dcharun.legacyEnchantability=true` 时使用。 */
    public static int legacyEnchantability(String name) {
        if (name == null) return 1;
        if (name.equals("book") || name.equals("bow") || name.equals("crossbow")
                || name.equals("fishing_rod") || name.equals("trident") || name.equals("shield")) return 1;
        if (name.startsWith("wooden_") || name.startsWith("leather_") || name.startsWith("netherite_")) return 15;
        if (name.startsWith("golden_")) return 22;
        if (name.startsWith("stone_")) return 5;
        if (name.startsWith("iron_")) return 14;
        if (name.startsWith("chainmail_")) return 12;
        if (name.startsWith("turtle_")) return 9;
        if (name.startsWith("diamond_")) return 10;
        return 1;
    }

    private static int minCost(String e, int lvl) {
        Def d = DEFS.get(e);
        return d.minBase + d.minPer * (lvl - 1);
    }

    private static int maxCost(String e, int lvl) {
        Def d = DEFS.get(e);
        return d.maxBase + d.maxPer * (lvl - 1);
    }

    /** 对齐 EnchantmentHelper.getEnchantmentCost: 槽位 n 的经验等级消耗 (也是 selectEnchantment 的 power 预算)。 */
    public static int getEnchantmentCost(Random r, int slot, int bookshelf) {
        if (bookshelf > 15) bookshelf = 15;
        int n3 = r.nextInt(8) + 1 + (bookshelf >> 1) + r.nextInt(bookshelf + 1);
        if (slot == 0) return Math.max(n3 / 3, 1);
        if (slot == 1) return n3 * 2 / 3 + 1;
        return Math.max(n3, bookshelf * 2);
    }

    private static final class Cand {
        final String name; final int id; final int level; final int weight; final String group;
        Cand(String name, int id, int level, int weight, String group) {
            this.name = name; this.id = id; this.level = level; this.weight = weight; this.group = group;
        }
    }

    /** 对齐 EnchantmentHelper.getAvailableEnchantmentResults: 在 power 预算内可获得的 (附魔, 最高等级) 候选。 */
    private static List<Cand> getAvailableEnchantmentResults(int power, String itemName, boolean isBook) {
        List<Cand> list = new ArrayList<>();
        for (Map.Entry<String, Def> e : DEFS.entrySet()) {
            String name = e.getKey();
            Def d = e.getValue();
            if (TREASURE.contains(name)) continue;                       // 宝藏附魔不在附魔台出现
            if (!isBook && !supportsTag(d.category, itemName)) continue;  // 按 supported_items tag
            int id = BlockManager.getEnchantId(name);
            if (id < 0) continue;
            for (int lvl = d.maxLevel; lvl >= 1; lvl--) {
                if (power >= minCost(name, lvl) && power <= maxCost(name, lvl)) {
                    list.add(new Cand(name, id, lvl, d.weight, d.group));
                    break;
                }
            }
        }
        return list;
    }

    private static Cand weightedPick(Random r, List<Cand> cands) {
        int total = 0;
        for (Cand c : cands) total += c.weight;
        int roll = r.nextInt(total);
        for (Cand c : cands) {
            roll -= c.weight;
            if (roll < 0) return c;
        }
        return cands.get(cands.size() - 1);
    }

    private static void filterCompatible(List<Cand> cands, List<Cand> chosen) {
        Set<String> groups = new java.util.HashSet<>();
        for (Cand c : chosen) if (c.group != null) groups.add(c.group);
        cands.removeIf(c -> c.group != null && groups.contains(c.group));
    }

    /** 对齐 EnchantmentHelper.selectEnchantment: power 预算 → 加权选 1 个, 再按递减预算叠加 (最多 3, 书最多 2)。 */
    private static List<EnchantInstance> selectEnchantment(Random r, String itemName, int cost, boolean isBook) {
        int ench = enchantability(itemName);
        int power = cost + 1 + r.nextInt(ench / 4 + 1) + r.nextInt(ench / 4 + 1);
        float f = (r.nextFloat() + r.nextFloat() - 1.0f) * 0.15f;
        power = Math.round(power + power * f);
        if (power < 1) power = 1;

        List<EnchantInstance> result = new ArrayList<>();
        List<Cand> candidates = getAvailableEnchantmentResults(power, itemName, isBook);
        if (candidates.isEmpty()) return result;

        List<Cand> chosen = new ArrayList<>();
        Cand first = weightedPick(r, candidates);
        chosen.add(first);
        while (r.nextInt(50) <= power) {
            filterCompatible(candidates, chosen);
            if (candidates.isEmpty()) break;
            Cand next = weightedPick(r, candidates);
            chosen.add(next);
            power /= 2;
        }
        if (isBook && chosen.size() > 1) {
            chosen.remove(r.nextInt(chosen.size())); // 书最多 2 个附魔
        }
        for (Cand c : chosen) result.add(new EnchantInstance(c.id, c.level));
        return result;
    }

    /**
     * 计算附魔台 3 个槽位选项, 对齐原版 EnchantmentMenu 行为。
     * 调用方须传入玩家稳定种子 (data.enchantmentSeed), 仅在一次附魔后重掷, 以复现原版"物品与书架确定则选项固定"。
     *
     * @param itemName   输入物品名 (book / *_sword / *_pickaxe / 盔甲 / bow ...)
     * @param bookshelf  有效书架数 (0-15)
     * @param playerLevel 玩家经验等级 (仅用于展示/门槛, 原版算法本身不用于计算)
     * @param seed       稳定附魔种子
     */
    // MARK_ENCHANT_API
    /**
     * 【#70】只读快照 {@code {minBase, minPer, maxBase, maxPer, maxLevel, weight}}；
     * 未知附魔返回 {@code null}。供用例逐项对拍 `json/minecraft/enchantment/*.json`。
     */
    public static int[] statsOf(String name) {
        Def d = DEFS.get(name);
        if (d == null) return null;
        return new int[]{d.minBase, d.minPer, d.maxBase, d.maxPer, d.maxLevel, d.weight};
    }

    /** 【#70】该附魔的适用类别（旧实现是自造的 category 字符串，改造后为 `supported_items` 的 tag 短名）。 */
    public static String supportedTagOf(String name) {
        Def d = DEFS.get(name);
        return d == null ? null : d.category;
    }

    /** 【#70】是否"宝藏附魔"（原版 = 不在 `#minecraft:in_enchanting_table` 里）。 */
    public static boolean isTreasure(String name) {
        return TREASURE.contains(name);
    }

    /** 【#70】已定义的附魔名集合。 */
    public static Set<String> names() {
        return DEFS.keySet();
    }

    /** 【#70】某物品是否能接受该附魔（旧实现按自造 category 精确匹配）。 */
    public static boolean supports(String enchantName, String itemName) {
        Def d = DEFS.get(enchantName);
        if (d == null) return false;
        return supportsTag(d.category, itemName);
    }

    public static Option[] compute(String itemName, int bookshelf, int playerLevel, long seed) {
        Option[] out = { new Option(), new Option(), new Option() };
        boolean isBook = "book".equals(itemName);
        if (!isBook && !isEnchantable(itemName)) return out;

        int[] cost = new int[3];
        Random r = new Random(seed);
        for (int i = 0; i < 3; i++) {
            cost[i] = getEnchantmentCost(r, i, bookshelf);
            if (cost[i] < i + 1) cost[i] = 0; // 槽位 n 至少需 n+1 级 (对齐 EnchantmentMenu:117-123)
        }
        for (int i = 0; i < 3; i++) {
            out[i].cost = cost[i];
            if (cost[i] <= 0) continue;
            Random r2 = new Random(seed + i); // 对齐 getEnchantmentList: random.setSeed(seed + n)
            List<EnchantInstance> list = selectEnchantment(r2, itemName, cost[i], isBook);
            out[i].enchantments.addAll(list);
            if (!list.isEmpty()) {
                out[i].enchantId = list.get(0).enchantId;
                out[i].level = list.get(0).level;
            }
        }
        return out;
    }
}
