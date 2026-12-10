package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.gen.RandomSource;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 原版 {@code processor_list}（结构模板处理器）。
 * 支持 block_rot / protected_blocks（作用于目标世界格，按本 list 隔离）/
 * rule（always_true / block_match / blockstate_match / random_block_match / tag_match /
 * location_predicate / output_state.Properties / append_loot）/ capped。
 */
public final class ProcessorList {

    /** 丢弃该方块（{@code block_rot} 不保留）。 */
    public static final int DROP = -1;

    /** 空处理器（原版 {@code minecraft:empty}）。 */
    public static final ProcessorList EMPTY = new ProcessorList(List.of(), List.of());

    public static final class Context {
        final int[] capRemaining;
        public String pendingLootTable;

        Context(List<Step> steps) {
            int caps = 0;
            for (Step s : steps) {
                if (s instanceof CappedStep) caps++;
            }
            this.capRemaining = caps > 0 ? new int[caps] : null;
            if (this.capRemaining != null) {
                int idx = 0;
                for (Step s : steps) {
                    if (s instanceof CappedStep cs) this.capRemaining[idx++] = cs.limit;
                }
            }
        }
    }

    private interface Step {
        int apply(String bn, int st, String worldBn, RandomSource rng, Context ctx);
    }

    private static final class CappedStep implements Step {
        final int limit;
        final int capIdx;
        final List<Rule> delegate;

        CappedStep(int limit, int capIdx, List<Rule> delegate) {
            this.limit = limit;
            this.capIdx = capIdx;
            this.delegate = delegate;
        }

        @Override
        public int apply(String bn, int st, String worldBn, RandomSource rng, Context ctx) {
            if (ctx != null && ctx.capRemaining != null && ctx.capRemaining[capIdx] <= 0) return st;
            for (Rule r : delegate) {
                int next = r.apply(bn, st, worldBn, rng, ctx);
                if (next != st) {
                    if (ctx != null && ctx.capRemaining != null) ctx.capRemaining[capIdx]--;
                    return next;
                }
            }
            return st;
        }
    }

    private interface Rule extends Step {}

    private final List<Step> steps;
    private final List<String> protectedTags;

    private ProcessorList(List<Step> steps, List<String> protectedTags) {
        this.steps = steps;
        this.protectedTags = protectedTags;
    }

    public Context newContext() {
        return new Context(steps);
    }

    public boolean isEmpty() { return steps.isEmpty() && protectedTags.isEmpty(); }

    /** 诊断/测试用：规则条数。 */
    public int ruleCount() { return steps.size(); }

    /** 目标世界原有方块是否被本 processor_list 的 protected_blocks 保护。 */
    public boolean isWorldBlockProtected(String worldBlockName) {
        if (worldBlockName == null || protectedTags.isEmpty()) return false;
        for (String t : protectedTags) {
            if (BlockManager.inTagCached(t, worldBlockName)) return true;
        }
        return false;
    }

    /** 向后兼容旧签名：按空世界格执行规则。 */
    public int apply(String blockName, int stateId, RandomSource rng) {
        return apply(blockName, stateId, "air", rng, null);
    }

    /** 依次过一遍所有处理器；返回新 stateId，{@link #DROP} 表示丢弃。 */
    public int apply(String blockName, int stateId, String worldBlockName, RandomSource rng, Context ctx) {
        if (ctx != null) ctx.pendingLootTable = null;
        int cur = stateId;
        String curName = blockName;
        for (Step s : steps) {
            int next = s.apply(curName, cur, worldBlockName, rng, ctx);
            if (next == DROP) return DROP;
            if (next != cur) {
                cur = next;
                curName = BlockStateHelper.getName(cur);
            }
        }
        return cur;
    }

    // ── 加载 ────────────────────────────────────────────────────────────

    private static final Map<String, ProcessorList> CACHE = new HashMap<>();

    public static ProcessorList get(String id) {
        if (id == null || id.isEmpty()) return EMPTY;
        String name = id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
        if (name.equals("empty")) return EMPTY;
        ProcessorList cached = CACHE.get(name);
        if (cached != null) return cached;
        ProcessorList loaded = load(name);
        CACHE.put(name, loaded);
        return loaded;
    }

    /** G8: 支持 template_pool element 内联 {@code "processors": {"processors": [...]}} 或字符串引用。 */
    public static ProcessorList fromJson(JsonElement el) {
        if (el == null || el.isJsonNull()) return EMPTY;
        if (el.isJsonPrimitive()) return get(el.getAsString());
        if (el.isJsonObject()) {
            JsonObject obj = el.getAsJsonObject();
            if (!obj.has("processors") || !obj.get("processors").isJsonArray()) return EMPTY;
            return parseArray(obj.getAsJsonArray("processors"));
        }
        if (el.isJsonArray()) {
            return parseArray(el.getAsJsonArray());
        }
        return EMPTY;
    }

    private static ProcessorList load(String name) {
        File f = new File("json/minecraft/worldgen/processor_list/" + name + ".json");
        if (!f.isFile()) f = new File("../json/minecraft/worldgen/processor_list/" + name + ".json");
        if (!f.isFile()) return EMPTY;
        try (FileReader r = new FileReader(f)) {
            JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
            if (!root.has("processors") || !root.get("processors").isJsonArray()) return EMPTY;
            return parseArray(root.getAsJsonArray("processors"));
        } catch (Exception e) {
            System.err.println("[警告] processor_list 解析失败 " + name + ": " + e.getMessage());
            return EMPTY;
        }
    }

    private static ProcessorList parseArray(com.google.gson.JsonArray arr) {
        if (arr == null || arr.isEmpty()) return EMPTY;
        List<Step> out = new ArrayList<>();
        List<String> protTags = new ArrayList<>();
        int capCounter = 0;
        for (JsonElement el : arr) {
            JsonObject p = el.getAsJsonObject();
            String type = p.has("processor_type") ? p.get("processor_type").getAsString() : "";
            switch (type) {
                case "minecraft:block_rot" -> {
                    float integrity = p.has("integrity") ? p.get("integrity").getAsFloat() : 1.0f;
                    out.add((bn, st, wbn, rng, ctx) -> rng.nextFloat() < integrity ? st : DROP);
                }
                case "minecraft:protected_blocks" -> {
                    String tag = p.has("value") ? strip(p.get("value").getAsString()) : "";
                    if (!tag.isEmpty()) protTags.add(tag);
                }
                case "minecraft:rule" -> {
                    if (!p.has("rules")) break;
                    List<Rule> parsed = parseRules(p.getAsJsonArray("rules"));
                    out.add((bn, st, wbn, rng, ctx) -> {
                        for (Rule rule : parsed) {
                            int res = rule.apply(bn, st, wbn, rng, ctx);
                            if (res != st) return res;
                        }
                        return st;
                    });
                }
                case "minecraft:capped" -> {
                    int limit = p.has("limit") ? p.get("limit").getAsInt() : Integer.MAX_VALUE;
                    if (p.has("delegate") && p.get("delegate").isJsonObject()) {
                        JsonObject del = p.getAsJsonObject("delegate");
                        if ("minecraft:rule".equals(del.has("processor_type") ? del.get("processor_type").getAsString() : "")
                                && del.has("rules")) {
                            out.add(new CappedStep(limit, capCounter++, parseRules(del.getAsJsonArray("rules"))));
                        }
                    }
                }
                default -> { }
            }
        }
        return new ProcessorList(out, protTags);
    }

    private static List<Rule> parseRules(com.google.gson.JsonArray arr) {
        List<Rule> list = new ArrayList<>();
        for (JsonElement re : arr) {
            Rule r = parseRule(re.getAsJsonObject());
            if (r != null) list.add(r);
        }
        return list;
    }

    @Deprecated
    public static boolean isProtected(String blockName) {
        return false;
    }

    private static Rule parseRule(JsonObject rule) {
        if (!rule.has("input_predicate") || !rule.has("output_state")) return null;
        JsonObject ip = rule.getAsJsonObject("input_predicate");
        JsonObject os = rule.getAsJsonObject("output_state");
        if (!os.has("Name")) return null;
        String to = strip(os.get("Name").getAsString());
        int toState = BlockStateHelper.getDefault(to);
        if (os.has("Properties") && os.get("Properties").isJsonObject()) {
            Map<String, String> pm = new HashMap<>();
            for (var en : os.getAsJsonObject("Properties").entrySet()) {
                pm.put(en.getKey(), en.getValue().getAsString());
            }
            int ps = BlockStateHelper.getState(to, pm);
            if (ps > 0) toState = ps;
        }
        if (toState == 0 && !"air".equals(to)) return null;
        final int finalOutState = toState;

        String locType = "minecraft:always_true";
        String locBlock = null;
        if (rule.has("location_predicate") && rule.get("location_predicate").isJsonObject()) {
            JsonObject lp = rule.getAsJsonObject("location_predicate");
            if (lp.has("predicate_type")) locType = lp.get("predicate_type").getAsString();
            if (lp.has("block")) locBlock = strip(lp.get("block").getAsString());
        }
        final String fLocType = locType;
        final String fLocBlock = locBlock;

        String lootTable = null;
        if (rule.has("block_entity_modifier") && rule.get("block_entity_modifier").isJsonObject()) {
            JsonObject bem = rule.getAsJsonObject("block_entity_modifier");
            if ("minecraft:append_loot".equals(bem.has("type") ? bem.get("type").getAsString() : "")
                    && bem.has("loot_table")) {
                lootTable = bem.get("loot_table").getAsString();
            }
        }
        final String fLoot = lootTable;

        String predType = ip.has("predicate_type") ? ip.get("predicate_type").getAsString() : "";
        String wantBlock = ip.has("block") ? strip(ip.get("block").getAsString()) : null;
        String wantTag = ip.has("tag") ? strip(ip.get("tag").getAsString()) : null;
        float prob = ip.has("probability") ? ip.get("probability").getAsFloat() : 1.0f;

        int wantStateId = -1;
        if ("minecraft:blockstate_match".equals(predType) && ip.has("block_state") && ip.get("block_state").isJsonObject()) {
            JsonObject bs = ip.getAsJsonObject("block_state");
            String bn = bs.has("Name") ? strip(bs.get("Name").getAsString()) : "";
            if (!bn.isEmpty()) {
                if (bs.has("Properties") && bs.get("Properties").isJsonObject()) {
                    Map<String, String> pm = new HashMap<>();
                    for (var en : bs.getAsJsonObject("Properties").entrySet()) {
                        pm.put(en.getKey(), en.getValue().getAsString());
                    }
                    wantStateId = BlockStateHelper.getState(bn, pm);
                } else {
                    wantStateId = BlockStateHelper.getDefault(bn);
                }
            }
        }
        final int fWantStateId = wantStateId;

        return (bn, st, wbn, rng, ctx) -> {
            if ("minecraft:block_match".equals(fLocType) && (fLocBlock == null || !fLocBlock.equals(wbn))) {
                return st;
            }
            boolean match = switch (predType) {
                case "minecraft:always_true" -> true;
                case "minecraft:block_match" -> wantBlock != null && wantBlock.equals(bn);
                case "minecraft:blockstate_match" -> fWantStateId >= 0 && st == fWantStateId;
                case "minecraft:random_block_match" -> {
                    if (wantBlock != null) yield wantBlock.equals(bn) && rng.nextFloat() < prob;
                    if (wantTag != null && BlockManager.inTagCached(wantTag, bn)) yield rng.nextFloat() < prob;
                    yield false;
                }
                case "minecraft:tag_match" -> wantTag != null && BlockManager.inTagCached(wantTag, bn);
                default -> false;
            };
            if (!match) return st;
            if (fLoot != null && ctx != null) ctx.pendingLootTable = fLoot;
            return finalOutState;
        };
    }

    private static String strip(String s) {
        if (s == null) return "";
        return s.startsWith("minecraft:") ? s.substring("minecraft:".length()) : s;
    }
}
