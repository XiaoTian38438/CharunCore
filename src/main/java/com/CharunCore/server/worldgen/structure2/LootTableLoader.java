package com.CharunCore.server.worldgen.structure2;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 原版战利品表（{@code json/minecraft/loot_table/**}，共 **1324** 张）的求值器。
 *
 * <h2>为什么需要它</h2>
 * 项目此前的实现只认 {@code type=item} + {@code set_count}，其余结构**静默丢弃**：
 * <ul>
 *   <li>{@code alternatives} **79 张表**（树叶/紫水晶簇/玻璃… 的"精准采集 vs 普通破坏"分支）
 *       ⇒ 整张表一件都不掉；</li>
 *   <li>{@code loot_table} 18 处嵌套引用（试炼密室奖励）⇒ 掉不出东西；</li>
 *   <li>{@code tag} 1 处（苦力怕掉唱片，按物品标签随机）⇒ 掉不出东西；</li>
 *   <li><b>所有条件</b>（{@code survives_explosion} 834 次、{@code match_tool} 138 次、
 *       {@code block_state_property} 87 次…）一律忽略 ⇒ 爆炸也照掉、徒手也能拿到
 *       需要剪刀/精准采集才掉的东西。</li>
 * </ul>
 *
 * <h2>覆盖范围（按 {@code blocks/*} 与 {@code chests/*} 实际用到的语法实现）</h2>
 * <ul>
 *   <li><b>entry</b>：item / tag(expand) / alternatives / sequence / group / empty / loot_table</li>
 *   <li><b>condition</b>：survives_explosion / random_chance / random_chance_with_enchanted_bonus /
 *       killed_by_player / match_tool(含附魔等级) / block_state_property / table_bonus /
 *       any_of / all_of / inverted；entity_properties / location_check /
 *       damage_source_properties 在无上下文时视为通过</li>
 *   <li><b>function</b>：set_count(int / {min,max} / {type:constant|uniform}) / explosion_decay /
 *       limit_count / apply_bonus(ore_drops)；其余（copy_components / set_potion / enchant_*）
 *       只影响物品组件、不影响数量</li>
 * </ul>
 *
 * <p>★ 求值是**确定性**的：同一 (表 id, 种子, 上下文) 必得同一结果（单一 {@link Random} 流，
 * 与原版 {@code LootContext.getRandom()} 同序）。
 */
public final class LootTableLoader {

    private static final String LOOT_DIR = "json/minecraft/loot_table/";
    /**
     * 【红测开关】复现 #65 之前的实现：只认 {@code type=item} + {@code set_count}，
     * 条件一律忽略、alternatives/嵌套表/tag 一律丢弃。用例 {@code loottable} 用它做判别力验证。
     */
    private static final boolean LEGACY = Boolean.getBoolean("charun.legacyLoot");
    /**
     * 【#69 红测开关】复现"组件被丢弃"的旧行为：只跳过**组件类**函数，
     * `set_count` / `explosion_decay` / `apply_bonus` 照常执行。
     */
    // MARK_COMP_SWITCH
    private static final boolean LEGACY_COMPONENTS = Boolean.getBoolean("charun.legacyComponents");
    private static final java.util.Set<String> COMPONENT_FUNCS = java.util.Set.of(
            "set_damage", "set_potion", "set_name", "set_enchantments",
            "enchant_randomly", "enchant_with_levels", "set_stew_effect",
            "set_ominous_bottle_amplifier", "exploration_map", "copy_components", "copy_state");
    private static final Map<String, JsonObject> cache = new HashMap<>();
    private static final Map<String, String[]> TAG_CACHE = new HashMap<>();

    private LootTableLoader() {}

    /** 求值上下文：工具/附魔/爆炸/击杀者/方块状态。缺省 = 徒手普通破坏。 */
    public static final class Ctx {
        public String tool = null;
        public int silkTouch = 0;
        public int fortune = 0;
        public int looting = 0;
        public boolean explosion = false;
        public float explosionRadius = 1f;
        public boolean killedByPlayer = false;
        public Map<String, String> blockProps = Map.of();
        public long luck = 0;
        /** 实体上下文（`entity_properties` 用）：是否着火、是否幼年。 */
        public boolean onFire = false;
        public boolean baby = false;
        /**
         * 钓鱼上下文（`entity_properties.type_specific.fishing_hook.in_open_water`）：
         * 浮标周围是否**开阔水域**。判定见 {@code NetworkHandler.isOpenWater}。
         */
        public boolean inOpenWater = false;

        public static Ctx bare() { return new Ctx(); }

        public static Ctx withTool(String item) {
            Ctx c = new Ctx();
            c.tool = item;
            return c;
        }

        public Ctx silk() {
            this.silkTouch = 1;
            return this;
        }
    }

    public static JsonObject get(String id) {
        if (id == null) return null;
        id = id.startsWith("minecraft:") ? id.substring(10) : id;
        if (cache.containsKey(id)) return cache.get(id);
        JsonObject loaded = load(id);
        cache.put(id, loaded);
        return loaded;
    }

    /** 已加载并解析成功的表数量（用例自检用）。 */
    public static int cachedCount() { return cache.size(); }

    public static void clearCacheForTest() { cache.clear(); }

    private static JsonObject load(String id) {
        String path = LOOT_DIR + id + ".json";
        File file = new File(path);
        if (!file.exists()) file = new File("../" + path);
        if (!file.exists()) return null;
        try (FileInputStream fis = new FileInputStream(file);
             InputStreamReader reader = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 把战利品表生成结果按**原版语义**分配进容器槽位。
     *
     * <p><b>修复 #32</b>：原版 {@code LootTable#fill} 对容器（箱子/桶/发射器…）是这样写物品的：
     * <pre>
     *   List&lt;Integer&gt; free = container 的可用槽位（普通容器 = 全部 0..size-1）
     *   for (ItemStack stack : rolledItems) {
     *       if (free.isEmpty()) break;                       // 装不下就停
     *       int slot = free.remove(random.nextInt(free.size()));  // 从剩余槽位里**随机抽一个**
     *       container.setItem(slot, stack);
     *   }
     * </pre>
     * 即物品落在**随机且互不相同**的槽位上，因此开箱看到的是「东一件西一件」。
     */
    public static Map<Integer, LootEntry> generateLootSlots(String lootTableId, long seed, int slotCount) {
        return generateLootSlots(lootTableId, seed, slotCount, Ctx.bare());
    }

    public static Map<Integer, LootEntry> generateLootSlots(String lootTableId, long seed, int slotCount, Ctx ctx) {
        Map<Integer, LootEntry> out = new java.util.TreeMap<>();
        if (slotCount <= 0) return out;
        List<LootEntry> rolled = generateLoot(lootTableId, seed, ctx);
        if (rolled.isEmpty()) return out;

        Random rng = new Random(seed ^ 0x5DEECE66DL);
        List<Integer> free = new ArrayList<>(slotCount);
        for (int i = 0; i < slotCount; i++) free.add(i);

        for (LootEntry e : rolled) {
            if (free.isEmpty()) break;
            int idx = rng.nextInt(free.size());
            int slot = free.remove(idx);
            out.put(slot, e);
        }
        return out;
    }

    public static List<LootEntry> generateLoot(String lootTableId, long seed) {
        return generateLoot(lootTableId, seed, Ctx.bare());
    }

    public static List<LootEntry> generateLoot(String lootTableId, long seed, Ctx ctx) {
        List<LootEntry> out = new ArrayList<>();
        JsonObject table = get(lootTableId);
        if (table == null) return out;
        Random rng = new Random(seed);
        rollTable(table, rng, ctx == null ? Ctx.bare() : ctx, out, 0);
        return out;
    }

    // ── 求值核心 ──────────────────────────────────────────────────────────

    private static void rollTable(JsonObject table, Random rng, Ctx ctx, List<LootEntry> out, int depth) {
        if (depth > 8) return;                       // 递归保护（嵌套 loot_table）
        JsonArray pools = table.getAsJsonArray("pools");
        if (pools == null) return;
        for (JsonElement poolElem : pools) {
            JsonObject pool = poolElem.getAsJsonObject();
            if (!conditionsPass(pool.getAsJsonArray("conditions"), rng, ctx)) continue;
            int rolls = readRolls(pool.get("rolls"), rng, 1);
            int bonus = readRolls(pool.get("bonus_rolls"), rng,
                    Boolean.getBoolean("charun.legacyLootBonusRoll") ? 1 : 0);
            int total = Math.max(0, rolls + bonus);
            JsonArray entries = pool.getAsJsonArray("entries");
            if (entries == null) continue;
            for (int r = 0; r < total; r++) {
                rollEntryList(entries, rng, ctx, out, depth);
            }
        }
    }

    /** 一次抽取：按 weight 选一个 entry 求值。 */
    private static void rollEntryList(JsonArray entries, Random rng, Ctx ctx,
                                      List<LootEntry> out, int depth) {
        int totalWeight = 0;
        for (JsonElement e : entries) {
            JsonObject entry = e.getAsJsonObject();
            if (!conditionsPass(entry.getAsJsonArray("conditions"), rng, ctx)) continue;
            totalWeight += weightOf(entry, ctx.luck);
        }
        if (totalWeight <= 0) return;
        int roll = rng.nextInt(totalWeight);
        int acc = 0;
        for (JsonElement e : entries) {
            JsonObject entry = e.getAsJsonObject();
            if (!conditionsPass(entry.getAsJsonArray("conditions"), rng, ctx)) continue;
            acc += weightOf(entry, ctx.luck);
            if (roll < acc) {
                emitEntry(entry, rng, ctx, out, depth);
                return;
            }
        }
    }

    /**
     * 原版 {@code LootPoolEntry.getWeight(float luck)} = {@code max(0, floor(weight + quality * luck))}。
     *
     * <p>★★★【#68】`gameplay/fishing` 的三条主分支靠 **quality** 拉开运气差异：
     * junk `quality=-2`、fish `-1`、treasure `+2`。忽略 quality 就等于"海之眷顾附魔完全没用"，
     * 而且 85/10/5 的原始比例只有在 luck=0 时才成立。
     */
    private static int weightOf(JsonObject entry, long luck) {
        if (Boolean.getBoolean("charun.debugEqualWeight")) return 1;   // 红测：等概率
        int w = entry.has("weight") ? Math.max(0, entry.get("weight").getAsInt()) : 1;
        if (luck != 0 && entry.has("quality")) {
            double q = entry.get("quality").getAsDouble();
            w = (int) Math.floor(w + q * luck);
            if (w < 0) w = 0;
        }
        return w;
    }

    private static void emitEntry(JsonObject entry, Random rng, Ctx ctx, List<LootEntry> out, int depth) {
        String type = entry.has("type") ? entry.get("type").getAsString() : "minecraft:item";
        if (LEGACY && !"minecraft:item".equals(type)) return;   // 旧实现：非 item 直接丢
        switch (type) {
            case "minecraft:item" -> {
                String name = str(entry, "name");
                if (name == null) return;
                name = strip(name);
                LootEntry le = new LootEntry(name, 1);
                applyFunctions(entry.getAsJsonArray("functions"), rng, ctx, le);
                if (le.count > 0) out.add(le);
            }
            case "minecraft:tag" -> {
                String tag = str(entry, "name");
                if (tag == null) return;
                String[] items = itemTag(strip(tag));
                if (items.length == 0) return;
                // 原版：tag entry 等价于"等权重的 item 列表"，按一次抽取选一个
                String pick = items[rng.nextInt(items.length)];
                LootEntry le = new LootEntry(pick, 1);
                applyFunctions(entry.getAsJsonArray("functions"), rng, ctx, le);
                if (le.count > 0) out.add(le);
            }
            case "minecraft:alternatives" -> {
                // 原版：**按顺序**取第一个条件通过的子项（不是加权）
                JsonArray children = entry.getAsJsonArray("children");
                if (children == null) return;
                for (JsonElement c : children) {
                    JsonObject child = c.getAsJsonObject();
                    if (conditionsPass(child.getAsJsonArray("conditions"), rng, ctx)) {
                        emitEntry(child, rng, ctx, out, depth + 1);
                        return;
                    }
                }
            }
            case "minecraft:sequence" -> {
                JsonArray children = entry.getAsJsonArray("children");
                if (children == null) return;
                for (JsonElement c : children) {
                    JsonObject child = c.getAsJsonObject();
                    if (conditionsPass(child.getAsJsonArray("conditions"), rng, ctx)) {
                        emitEntry(child, rng, ctx, out, depth + 1);
                    }
                }
            }
            case "minecraft:group" -> {
                JsonArray children = entry.getAsJsonArray("children");
                if (children == null) return;
                for (JsonElement c : children) emitEntry(c.getAsJsonObject(), rng, ctx, out, depth + 1);
            }
            case "minecraft:loot_table" -> {
                String ref = str(entry, "value");
                if (ref == null) return;
                JsonObject nested = get(strip(ref));
                if (nested == null) return;
                rollTable(nested, rng, ctx, out, depth + 1);
            }
            case "minecraft:empty", "minecraft:dynamic" -> { /* 无掉落 */ }
            default -> { /* 未知类型：忽略 */ }
        }
    }

    // ── 条件 ──────────────────────────────────────────────────────────────

    private static boolean conditionsPass(JsonArray conditions, Random rng, Ctx ctx) {
        if (LEGACY) return true;                 // 旧实现：条件一律忽略
        if (conditions == null) return true;
        for (JsonElement c : conditions) {
            if (!conditionPasses(c.getAsJsonObject(), rng, ctx)) return false;
        }
        return true;
    }

    private static boolean conditionPasses(JsonObject cond, Random rng, Ctx ctx) {
        String name = strip(String.valueOf(str(cond, "condition")));
        switch (name) {
            case "survives_explosion":
                return !ctx.explosion;
            case "random_chance":
                return rng.nextFloat() < (float) dbl(cond, "chance", 1.0);
            case "random_chance_with_enchanted_bonus":
            case "random_chance_with_looting": {
                double chance = dbl(cond, "chance", 0.0);
                double per = dbl(cond, "looting_multiplier", 0.0);
                return rng.nextFloat() < (float) (chance + per * ctx.looting);
            }
            case "killed_by_player":
                return ctx.killedByPlayer;
            case "match_tool": {
                JsonObject pred = cond.has("predicate") ? cond.getAsJsonObject("predicate") : null;
                if (pred == null) return true;
                if (pred.has("items")) {
                    JsonElement items = pred.get("items");
                    boolean hit = false;
                    if (items.isJsonArray()) {
                        for (JsonElement i : items.getAsJsonArray()) {
                            if (strip(i.getAsString()).equals(ctx.tool)) { hit = true; break; }
                        }
                    } else if (items.isJsonPrimitive()) {
                        hit = strip(items.getAsString()).equals(ctx.tool);
                    }
                    if (!hit) return false;
                }
                return enchantPredicatePasses(pred, ctx);
            }
            case "block_state_property": {
                // ★ 两种写法都要认：单属性 `property`+`value`，以及多属性 `properties:{k:v}`
                if (cond.has("properties") && cond.get("properties").isJsonObject()) {
                    JsonObject props = cond.getAsJsonObject("properties");
                    for (Map.Entry<String, JsonElement> en : props.entrySet()) {
                        String actual = ctx.blockProps.get(en.getKey());
                        // ★★ 上下文**没给**该属性 = 未知状态 ⇒ 判**不通过**。
                        //   曾写成"不否决（true）"，结果 `decorated_pot` 的 alternatives 选中了
                        //   `dynamic`(cracked=true) 分支 ⇒ 整张表一件不掉（用例 E 段抓出来的）。
                        if (actual == null) return false;
                        if (!en.getValue().getAsString().equals(actual)) return false;
                    }
                    return true;
                }
                String prop = str(cond, "property");
                if (prop == null) return true;
                String actual = ctx.blockProps.get(prop);
                if (actual == null) return false;        // 未知状态 ⇒ 不通过（见上）
                JsonElement want = cond.get("value");
                if (want == null) return true;
                if (want.isJsonArray()) {
                    for (JsonElement w : want.getAsJsonArray()) if (w.getAsString().equals(actual)) return true;
                    return false;
                }
                return want.getAsString().equals(actual);
            }
            case "table_bonus": {
                JsonElement tbl = cond.get("chances");
                if (tbl == null || !tbl.isJsonArray()) return true;
                JsonArray arr = tbl.getAsJsonArray();
                int idx = Math.min(Math.max(ctx.fortune, 0), arr.size() - 1);
                return rng.nextFloat() < (float) arr.get(idx).getAsDouble();
            }
            case "any_of": {
                JsonArray terms = cond.getAsJsonArray("terms");
                if (terms == null) return true;
                for (JsonElement t : terms) {
                    if (conditionPasses(t.getAsJsonObject(), rng, ctx)) return true;
                }
                return false;
            }
            case "all_of": {
                JsonArray terms = cond.getAsJsonArray("terms");
                if (terms == null) return true;
                for (JsonElement t : terms) {
                    if (!conditionPasses(t.getAsJsonObject(), rng, ctx)) return false;
                }
                return true;
            }
            case "inverted": {
                JsonObject term = cond.has("term") ? cond.getAsJsonObject("term") : null;
                return term == null || !conditionPasses(term, rng, ctx);
            }
            case "entity_properties": {
                // 只实现 `flags.is_on_fire` / `flags.is_baby`（实体表里最常见的两个门：
                // 着火 → furnace_smelt 成烤肉；幼年 → 不掉羊毛/不掉成体掉落）。
                JsonObject pred = cond.has("predicate") ? cond.getAsJsonObject("predicate") : null;
                // ★★ 只认 `flags.is_on_fire` / `flags.is_baby`；**其他谓词（vehicle/equipment/
                //    type…）我们拿不到上下文 ⇒ 判 false**。判 true 会让 `zombie` 的
                //    "骑僵尸马" 分支无条件掉落（多给东西比少给更难排查）。
                // ★ 空谓词 `{}` = 无条件成立（`blocks/snow` 就靠这个门）；
                //   带 flags 的按 flags 判；其余谓词拿不到上下文 ⇒ false。
                if (pred == null || pred.isEmpty()) return true;
                if (pred.has("type_specific")) {
                    // `{type_specific: {type: "minecraft:fishing_hook", in_open_water: true}}`
                    // —— `gameplay/fishing` 的**宝藏池**唯一的门（`weight 5` 的 treasure entry）。
                    JsonObject ts = pred.getAsJsonObject("type_specific");
                    // ★ strip() 已去掉 `minecraft:` 前缀 ⇒ 比较的必须是裸名（第一版写成带前缀，
                    //   恒不相等 ⇒ 宝藏池永远不通过，用例 B2 实测 0.003 而非 0.05）
                    if (!"fishing_hook".equals(strip(String.valueOf(str(ts, "type"))))) return false;
                    if (ts.has("in_open_water")
                            && ts.get("in_open_water").getAsBoolean() != ctx.inOpenWater) return false;
                    return true;
                }
                if (!pred.has("flags")) return false;
                JsonObject flags = pred.getAsJsonObject("flags");
                if (flags.has("is_on_fire") && flags.get("is_on_fire").getAsBoolean() != ctx.onFire) return false;
                if (flags.has("is_baby") && flags.get("is_baby").getAsBoolean() != ctx.baby) return false;
                return true;
            }
            // 需要完整世界/实体上下文的条件：本实现没有这些信息，一律视为通过
            // （它们只出现在 entities/* 与 chests/* 里，不会让方块多掉东西）。
            case "location_check":
            case "damage_source_properties":
            case "value_check":
                return true;
            default:
                return true;
        }
    }

    /** {@code match_tool.predicate.predicates.minecraft:enchantments} 的最低等级要求。 */
    private static boolean enchantPredicatePasses(JsonObject pred, Ctx ctx) {
        if (!pred.has("predicates")) return true;
        JsonObject ps = pred.getAsJsonObject("predicates");
        if (!ps.has("minecraft:enchantments")) return true;
        JsonElement ench = ps.get("minecraft:enchantments");
        if (!ench.isJsonArray()) return true;
        for (JsonElement e : ench.getAsJsonArray()) {
            JsonObject o = e.getAsJsonObject();
            String id = strip(String.valueOf(str(o, "enchantments")));
            int min = 1;
            if (o.has("levels")) {
                JsonObject lv = o.getAsJsonObject("levels");
                if (lv.has("min")) min = lv.get("min").getAsInt();
            }
            int have = switch (id) {
                case "silk_touch" -> ctx.silkTouch;
                case "fortune" -> ctx.fortune;
                default -> 0;
            };
            if (have < min) return false;
        }
        return true;
    }

    // ── 函数（只关心数量）─────────────────────────────────────────────────

    /**
     * 就地改写 {@code le}（名字/数量/组件）—— `furnace_smelt` 会改名，`set_damage`/`set_potion`
     * 等会填组件（【#69】）。
     */
    private static void applyFunctions(JsonArray functions, Random rng, Ctx ctx, LootEntry le) {
        int count = le.count;
        String currentItem = le.itemName;
        if (functions == null) return;
        for (JsonElement fe : functions) {
            JsonObject f = fe.getAsJsonObject();
            // ★★ 函数自己也能带 `conditions`（`furnace_smelt` 全靠这个门：
            //   "尸体着火" 或 "主手武器有 smelts_loot 附魔"）。旧实现完全忽略，
            //   会让生牛肉无条件变成熟牛肉。
            if (!conditionsPass(f.getAsJsonArray("conditions"), rng, ctx)) continue;
            String fn = strip(String.valueOf(str(f, "function")));
            if (LEGACY_COMPONENTS && COMPONENT_FUNCS.contains(fn)) continue;
            switch (fn) {
                case "set_count" -> {
                    count = readCount(f.get("count"), rng);
                    if (f.has("add") && f.get("add").getAsBoolean()) count += 1;
                }
                case "limit_count" -> {
                    JsonObject lim = f.has("limit") ? f.getAsJsonObject("limit") : null;
                    if (lim != null) {
                        int min = lim.has("min") ? lim.get("min").getAsInt() : Integer.MIN_VALUE;
                        int max = lim.has("max") ? lim.get("max").getAsInt() : Integer.MAX_VALUE;
                        count = Math.max(min, Math.min(max, count));
                    }
                }
                case "explosion_decay" -> {
                    if (ctx.explosion) {
                        int kept = 0;
                        for (int i = 0; i < count; i++) {
                            if (rng.nextFloat() < 1f / Math.max(1f, ctx.explosionRadius)) kept++;
                        }
                        count = kept;
                    }
                }
                case "apply_bonus" -> {
                    // ★ 三个公式都按原版字节码实现（`foz$d`/`foz$e`/`foz$a` 的 `a(bgr,int,int)`）：
                    //   OreDrops           : level>0 ? base * (max(0, nextInt(level+2)-1) + 1) : base
                    //   UniformBonusCount  : base + nextInt(multiplier*level + 1)   （multiplier 默认 1）
                    //   BinomialWithBonus  : base + Binomial(extra+level, probability)
                    String formula = strip(String.valueOf(str(f, "formula")));
                    String ench = strip(String.valueOf(str(f, "enchantment")));
                    int level = "looting".equals(ench) ? ctx.looting : ctx.fortune;
                    if (level <= 0) break;
                    JsonObject params = f.has("parameters") ? f.getAsJsonObject("parameters") : null;
                    switch (formula) {
                        case "ore_drops" -> {
                            int t = rng.nextInt(level + 2) - 1;
                            if (t < 0) t = 0;
                            count *= (t + 1);
                        }
                        case "uniform_bonus_count" -> {
                            int mult = params != null && params.has("bonusMultiplier")
                                    ? params.get("bonusMultiplier").getAsInt() : 1;
                            count += rng.nextInt(mult * level + 1);
                        }
                        case "binomial_with_bonus_count" -> {
                            int extra = params != null && params.has("extra")
                                    ? params.get("extra").getAsInt() : 0;
                            float prob = params != null && params.has("probability")
                                    ? params.get("probability").getAsFloat() : 0f;
                            int n = 0;
                            for (int i = 0; i < extra + level; i++) if (rng.nextFloat() < prob) n++;
                            count += n;
                        }
                        default -> { }
                    }
                }
                case "enchanted_count_increase" -> {
                    // 原版 `fpi`：`count += uniform(min..max) * 等级`（等级取 `enchantment` 字段）
                    String ench = strip(String.valueOf(str(f, "enchantment")));
                    int level = "looting".equals(ench) ? ctx.looting
                            : "fortune".equals(ench) ? ctx.fortune : 0;
                    if (level > 0) {
                        int add = readCount(f.get("count"), rng);
                        count += add * level;
                    }
                }
                case "furnace_smelt" -> {
                    // 原版：把掉落物换成"熔炼产物"（牛→熟牛肉）。用项目自己的熔炼表，
                    // 与熔炉行为保持一致。
                    String cur = currentItem;
                    if (cur != null) {
                        com.CharunCore.server.world.SmeltingSystem.SmeltResult r =
                                com.CharunCore.server.world.SmeltingSystem.getSmeltingResult(cur);
                        if (r != null && r.resultItem != null) currentItem = r.resultItem;
                    }
                }
                // MARK_COMPONENT_FUNCS
                case "set_potion" -> {
                    String id = str(f, "id");
                    if (id != null) le.potion = strip(id);
                }
                case "set_ominous_bottle_amplifier" -> { /* 只影响饮用效果，无组件需求 */ }
                case "set_damage" -> {
                    // 原版 `SetItemDamageFunction`：`damage` 是**比例**（0..1），
                    // 实际损耗 = floor(maxDurability * ratio)；`add=true` 时叠加。
                    double ratio = readRatio(f.get("damage"), rng);
                    boolean add = !f.has("add") || f.get("add").getAsBoolean();
                    int max = com.CharunCore.server.utils.BlockManager.getMaxDurability(currentItem);
                    if (max > 0 && ratio > 0) {
                        int dmg = (int) Math.floor(max * ratio);
                        le.damage = add ? le.damage + dmg : dmg;
                        if (le.damage >= max) le.damage = max - 1;   // 原版不会给到 0 耐久
                        if (le.damage < 0) le.damage = 0;
                    }
                }
                case "set_name" -> {
                    String txt = jsonText(f.get("name"));
                    if (txt != null && !txt.isEmpty()) le.customName = txt;
                }
                case "set_enchantments" -> {
                    if (f.has("enchantments") && f.get("enchantments").isJsonObject()) {
                        boolean add = !f.has("add") || f.get("add").getAsBoolean();
                        if (!add) le.enchants = null;
                        for (Map.Entry<String, JsonElement> en
                                : f.getAsJsonObject("enchantments").entrySet()) {
                            int lvl = readCount(en.getValue(), rng);
                            if (lvl > 0) putEnchant(le, strip(en.getKey()), lvl);
                        }
                    }
                }
                case "enchant_randomly" -> {
                    // 原版：从 `options`（tag/名字/数组）按 weight 挑 **1** 个，等级 1..maxLevel
                    List<String> allow = readOptions(f, "options");
                    Enchantments.Def d = Enchantments.pick(rng, allow,
                            le.enchants == null ? List.of() : new ArrayList<>(le.enchants.keySet()));
                    if (d != null) putEnchant(le, d.name, 1 + rng.nextInt(Math.max(1, d.maxLevel)));
                }
                case "enchant_with_levels" -> {
                    // ★ 近似：原版 `EnchantWithLevelsFunction` 走 `EnchantmentHelper.enchantItem`
                    //   的完整成本模型（书架加成 + 逐级 cost）。这里按"等级越高附魔越多、
                    //   单个等级越高"近似 —— 对**战利品**的可观察差异只有"附了哪些魔"。
                    int levels = Math.max(1, readCount(f.get("levels"), rng));
                    List<String> allow = readOptions(f, "options");
                    int n = Math.min(3, Math.max(1, levels / 12));
                    for (int i = 0; i < n; i++) {
                        Enchantments.Def d = Enchantments.pick(rng, allow,
                                le.enchants == null ? List.of()
                                        : new ArrayList<>(le.enchants.keySet()));
                        if (d == null) break;
                        int cap = Math.max(1, Math.min(d.maxLevel, levels / 8 + 1));
                        putEnchant(le, d.name, 1 + rng.nextInt(cap));
                    }
                }
                default -> { /* copy_components / copy_state 需要源物品上下文，暂忽略 */ }
            }
        }
        le.itemName = currentItem;
        le.count = Math.max(count, 0);
    }

    private static int readCount(JsonElement c, Random rng) {
        if (c == null) return 1;
        if (c.isJsonPrimitive()) return c.getAsInt();
        if (!c.isJsonObject()) return 1;
        JsonObject o = c.getAsJsonObject();
        String type = o.has("type") ? strip(o.get("type").getAsString()) : "uniform";
        if ("constant".equals(type)) return o.has("value") ? o.get("value").getAsInt() : 1;
        int min = o.has("min") ? o.get("min").getAsInt() : 1;
        int max = o.has("max") ? o.get("max").getAsInt() : min;
        if (max <= min) return min;
        return min + rng.nextInt(max - min + 1);
    }

    /** 读 0..1 的比例（`set_damage` 的 `damage`）：数字或 `{min,max}` 均匀。 */
    private static double readRatio(JsonElement e, Random rng) {
        if (e == null) return 0;
        if (e.isJsonPrimitive()) return e.getAsDouble();
        if (!e.isJsonObject()) return 0;
        JsonObject o = e.getAsJsonObject();
        double min = o.has("min") ? o.get("min").getAsDouble() : 0;
        double max = o.has("max") ? o.get("max").getAsDouble() : min;
        if (max <= min) return min;
        return min + rng.nextDouble() * (max - min);
    }

    /** 读 `options`：`"#tag"` / `"minecraft:name"` / `["a","b"]` / 缺失 ⇒ null（全部）。 */
    private static List<String> readOptions(JsonObject f, String key) {
        if (!f.has(key)) return null;
        JsonElement e = f.get(key);
        List<String> out = new ArrayList<>();
        if (e.isJsonPrimitive()) {
            String v = e.getAsString();
            if (v.startsWith("#")) {
                List<String> t = Enchantments.tag(v.substring(1));
                if (!t.isEmpty()) return t;
                return null;                     // tag 读不出来 ⇒ 退回全部
            }
            out.add(strip(v));
            return out;
        }
        if (e.isJsonArray()) {
            for (JsonElement el : e.getAsJsonArray()) out.add(strip(el.getAsString()));
            return out.isEmpty() ? null : out;
        }
        return null;
    }

    /** JSON 文本组件 → 字符串（`{text}` / `{translate}` / 裸字符串）。 */
    private static String jsonText(JsonElement e) {
        if (e == null) return null;
        if (e.isJsonPrimitive()) return e.getAsString();
        if (!e.isJsonObject()) return null;
        JsonObject o = e.getAsJsonObject();
        if (o.has("text")) return o.get("text").getAsString();
        if (o.has("translate")) return o.get("translate").getAsString();
        return null;
    }

    private static void putEnchant(LootEntry le, String name, int level) {
        int cap = Math.max(1, Enchantments.maxLevel(name));
        if (level > cap) level = cap;
        if (level <= 0) return;
        if (le.enchants == null) le.enchants = new java.util.LinkedHashMap<>();
        le.enchants.merge(name, level, Math::max);
    }

    private static int readRolls(JsonElement rolls, Random rng) {
        return readRolls(rolls, rng, 1);
    }

    private static int readRolls(JsonElement rolls, Random rng, int defaultVal) {
        if (rolls == null || rolls.isJsonNull()) return defaultVal;
        if (rolls.isJsonPrimitive()) return rolls.getAsInt();
        if (!rolls.isJsonObject()) return defaultVal;
        JsonObject o = rolls.getAsJsonObject();
        if (o.has("value") && !o.has("min")) return o.get("value").getAsInt();
        int min = o.has("min") ? o.get("min").getAsInt() : 1;
        int max = o.has("max") ? o.get("max").getAsInt() : min;
        if (max <= min) return min;
        return min + rng.nextInt(max - min + 1);
    }

    // ── 物品标签 ──────────────────────────────────────────────────────────

    /** 展开 {@code json/minecraft/tags/item/<name>.json}（只支持直接列表，嵌套 `#tag` 跳过）。 */
    static String[] itemTag(String tagName) {
        if (TAG_CACHE.containsKey(tagName)) return TAG_CACHE.get(tagName);
        String[] result = new String[0];
        for (String base : new String[]{"json/minecraft/tags/item/", "../json/minecraft/tags/item/"}) {
            File f = new File(base + tagName + ".json");
            if (!f.isFile()) continue;
            try (FileInputStream fis = new FileInputStream(f);
                 InputStreamReader r = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
                JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
                JsonArray vals = o.getAsJsonArray("values");
                if (vals != null) {
                    List<String> list = new ArrayList<>();
                    for (JsonElement v : vals) {
                        String s = v.getAsString();
                        if (s.startsWith("#")) continue;      // 嵌套标签暂不展开
                        list.add(strip(s));
                    }
                    result = list.toArray(new String[0]);
                }
            } catch (Exception ignored) { }
            break;
        }
        TAG_CACHE.put(tagName, result);
        return result;
    }

    // ── 工具 ──────────────────────────────────────────────────────────────

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static double dbl(JsonObject o, String key, double def) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsDouble() : def;
    }

    private static String strip(String s) {
        return s == null ? null : (s.startsWith("minecraft:") ? s.substring(10) : s);
    }

    public static class LootEntry {
        // MARK_COMPONENT_FIELDS
        public String itemName;
        public int count;
        /** 【#69】绝对耐久损耗（`set_damage` 已按 `maxDurability * ratio` 换算）；0 = 全新。 */
        public int damage = 0;
        /** 【#69】附魔（名字 → 等级）；null = 无。 */
        public java.util.Map<String, Integer> enchants = null;
        /** 【#69】药水名（`set_potion`，已去命名空间）；null = 非药水。 */
        public String potion = null;
        /** 【#69】自定义显示名（`set_name`）。 */
        public String customName = null;

        public LootEntry(String itemName, int count) {
            this.itemName = itemName;
            this.count = count;
        }
    }
}
