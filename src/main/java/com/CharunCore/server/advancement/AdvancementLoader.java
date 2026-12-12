package com.CharunCore.server.advancement;

import com.CharunCore.server.utils.BlockManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 二轮 #2：从 {@code json/minecraft/advancement/**} 加载**全部**进度（1584 个）。
 *
 * <p>原实现是 {@code AdvancementManager.buildRegistry()} 里手写的 ~30 条子集，
 * 与"进度系统完全不是原版"的实测表现一致（进度界面只有零散几个节点、大部分成就永远不亮）。
 *
 * <h2>本加载器覆盖的字段</h2>
 * <ul>
 *   <li>{@code parent} → 树结构；</li>
 *   <li>{@code display}：title/description（**保留 translate 组件**，见 #10 的教训）、
 *       icon{id,count}、frame、background、show_toast、announce_to_chat、hidden、x/y；</li>
 *   <li>{@code criteria}：每个 criterion 的 trigger + 条件（items / entity / recipe / to）；</li>
 *   <li>{@code requirements}：**外层 AND、内层 OR**（原版 {@code AdvancementRequirements} 语义）；</li>
 *   <li>{@code rewards.recipes}：达成后解锁的配方。</li>
 * </ul>
 *
 * <p>★ 1459 个 {@code recipes/*} 进度**没有 display** —— 协议里 {@code displayData} 必须是
 * empty，否则客户端会把它们画成图标缺失的节点。
 */
final class AdvancementLoader {

    private AdvancementLoader() {}

    static List<AdvancementDef> load() {
        File root = new File("json/minecraft/advancement");
        if (!root.isDirectory()) return List.of();
        List<File> files = new ArrayList<>();
        collect(root, files);
        List<AdvancementDef> out = new ArrayList<>(files.size());
        for (File f : files) {
            try {
                AdvancementDef def = parse(root, f);
                if (def != null) out.add(def);
            } catch (Exception ignored) {
                // 单个 JSON 损坏不影响整体
            }
        }
        return out;
    }

    private static void collect(File dir, List<File> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) collect(f, out);
            else if (f.getName().endsWith(".json")) out.add(f);
        }
    }

    private static String idOf(File root, File f) {
        String rel = root.toURI().relativize(f.toURI()).getPath();
        if (rel.endsWith(".json")) rel = rel.substring(0, rel.length() - 5);
        return "minecraft:" + rel;
    }

    private static AdvancementDef parse(File root, File f) throws Exception {
        JsonObject o;
        try (FileReader r = new FileReader(f)) {
            o = JsonParser.parseReader(r).getAsJsonObject();
        }
        String id = idOf(root, f);
        AdvancementDef.Builder b = new AdvancementDef.Builder().id(id);

        if (o.has("parent") && o.get("parent").isJsonPrimitive()) {
            b.parent(o.get("parent").getAsString());
        }

        // ── criteria ──────────────────────────────────────────────────────
        List<AdvancementCriterion> crits = new ArrayList<>();
        Set<String> critNames = new LinkedHashSet<>();
        if (o.has("criteria") && o.get("criteria").isJsonObject()) {
            for (var e : o.getAsJsonObject("criteria").entrySet()) {
                String cname = e.getKey();
                JsonObject c = e.getValue().getAsJsonObject();
                String trigger = c.has("trigger") ? strip(c.get("trigger").getAsString()) : "";
                JsonObject cond = c.has("conditions") && c.get("conditions").isJsonObject()
                    ? c.getAsJsonObject("conditions") : new JsonObject();
                crits.add(parseCriterion(cname, trigger, cond));
                critNames.add(cname);
            }
        }
        b.criterionDefs(crits);
        b.criteria(List.copyOf(critNames));
        if (!critNames.isEmpty()) b.criterion(critNames.iterator().next());

        // ── requirements：外层 AND、内层 OR（原版语义）────────────────────
        List<List<String>> reqs = new ArrayList<>();
        if (o.has("requirements") && o.get("requirements").isJsonArray()) {
            for (JsonElement g : o.getAsJsonArray("requirements")) {
                List<String> group = new ArrayList<>();
                if (g.isJsonArray()) {
                    for (JsonElement x : g.getAsJsonArray()) group.add(x.getAsString());
                } else if (g.isJsonPrimitive()) {
                    group.add(g.getAsString());
                }
                if (!group.isEmpty()) reqs.add(group);
            }
        }
        if (reqs.isEmpty() && !critNames.isEmpty()) {
            for (String n : critNames) reqs.add(List.of(n));   // 缺省：每个 criterion 一组（AND）
        }
        b.requirements(reqs);
        if (reqs.isEmpty()) b.root();

        // ── display ───────────────────────────────────────────────────────
        if (o.has("display") && o.get("display").isJsonObject()) {
            JsonObject d = o.getAsJsonObject("display");
            b.hasDisplay(true);
            String[] t = componentText(d.get("title"));
            String[] ds = componentText(d.get("description"));
            b.title(t[0]).description(ds[0]);
            b.translate("1".equals(t[1]), "1".equals(ds[1]));
            if (d.has("icon") && d.get("icon").isJsonObject()) {
                JsonObject icon = d.getAsJsonObject("icon");
                String item = icon.has("id") ? strip(icon.get("id").getAsString()) : "stone";
                b.icon(BlockManager.getItemIdByName(item));
            }
            String frame = d.has("frame") ? d.get("frame").getAsString() : "task";
            b.frame(switch (frame) {
                case "goal" -> AdvancementFrame.GOAL;
                case "challenge" -> AdvancementFrame.CHALLENGE;
                default -> AdvancementFrame.TASK;
            });
            b.background(d.has("background") ? d.get("background").getAsString() : null);
            b.showToast(!d.has("show_toast") || d.get("show_toast").getAsBoolean());
            b.announceChat(!d.has("announce_to_chat") || d.get("announce_to_chat").getAsBoolean());
            b.hidden(d.has("hidden") && d.get("hidden").getAsBoolean());
            b.pos(d.has("x") ? d.get("x").getAsFloat() : 0.0f,
                  d.has("y") ? d.get("y").getAsFloat() : 0.0f);
        } else {
            // 无 display：不进 UI、不弹 toast、不广播（recipes/* 全是这种）
            b.hasDisplay(false).showToast(false).announceChat(false).hidden(true);
        }

        // ── rewards.recipes ───────────────────────────────────────────────
        if (o.has("rewards") && o.get("rewards").isJsonObject()) {
            JsonObject rw = o.getAsJsonObject("rewards");
            if (rw.has("recipes") && rw.get("recipes").isJsonArray()) {
                List<String> rs = new ArrayList<>();
                for (JsonElement e : rw.getAsJsonArray("recipes")) rs.add(strip(e.getAsString()));
                b.rewardRecipes(rs);
            }
            // 【#96】`rewards.experience`：23 个进度带这个字段，旧实现**完全没解析**
            if (rw.has("experience") && rw.get("experience").isJsonPrimitive()) {
                b.rewardExperience(rw.get("experience").getAsInt());
            }
        }
        return b.build();
    }

    /**
     * 【#96 红测开关】复现旧行为：location 条件不解析、经验奖励不发放。
     *
     * <p>★★★ 必须放在**本类**而不是 {@code AdvancementManager}：后者在 static init 里就调
     * {@link #loadAll()} 构建注册表，此时读它自己的静态字段还是默认值（0/false）——
     * 典型的**静态初始化顺序**陷阱（MEMORY A5 里"静态字段缓存 init 表 = 恒 0"同源）。
     */
    static final boolean LEGACY_ADV_LOCATION =
            Boolean.getBoolean("charun.legacyAdvLocation");

    private static void parseItemPredObject(JsonObject it, List<AdvancementCriterion.ItemPred> out) {
        if (it == null) return;
        int minCount = 1;
        java.util.List<String> names = new java.util.ArrayList<>();
        if (it.has("items")) {
            JsonElement v = it.get("items");
            if (v.isJsonArray()) {
                for (JsonElement x : v.getAsJsonArray()) {
                    if (x.isJsonPrimitive()) names.add(x.getAsString());
                }
            } else if (v.isJsonPrimitive()) {
                names.add(v.getAsString());
            }
        }
        if (it.has("count")) {
            JsonElement cnt = it.get("count");
            if (cnt.isJsonPrimitive()) minCount = cnt.getAsInt();
            else if (cnt.isJsonObject() && cnt.getAsJsonObject().has("min")) {
                minCount = cnt.getAsJsonObject().get("min").getAsInt();
            }
        }
        if (names.isEmpty()) return;
        for (String raw : names) {
            String item = null, tag = null;
            if (raw.startsWith("#")) tag = strip(raw.substring(1));
            else item = strip(raw);
            out.add(new AdvancementCriterion.ItemPred(item, tag, minCount));
        }
    }

    private static void parseEntityPredArray(JsonElement el, Set<String> entities) {
        if (el == null || !el.isJsonArray()) return;
        for (JsonElement e : el.getAsJsonArray()) {
            if (!e.isJsonObject()) continue;
            JsonObject en = e.getAsJsonObject();
            JsonObject pred = en.has("predicate") && en.get("predicate").isJsonObject()
                ? en.getAsJsonObject("predicate") : en;
            if (pred.has("type")) {
                JsonElement t = pred.get("type");
                if (t.isJsonPrimitive()) entities.add(strip(t.getAsString()));
                else if (t.isJsonArray()) {
                    for (JsonElement x : t.getAsJsonArray()) {
                        if (x.isJsonPrimitive()) entities.add(strip(x.getAsString()));
                    }
                }
            }
        }
    }

    private static AdvancementCriterion parseCriterion(String name, String trigger,
                                                       JsonObject cond) {
        List<AdvancementCriterion.ItemPred> items = new ArrayList<>();
        Set<String> entities = new LinkedHashSet<>();
        String dimension = null, recipe = null;

        if (cond.has("items") && cond.get("items").isJsonArray()) {
            for (JsonElement e : cond.getAsJsonArray("items")) {
                if (e.isJsonObject()) parseItemPredObject(e.getAsJsonObject(), items);
            }
        }
        // 【#7 修复】consume_item / filled_bucket / fishing_rod_hooked / used_totem / shot_crossbow /
        // player_interacted_with_entity 等均使用单数 "item" 对象。
        if (cond.has("item") && cond.get("item").isJsonObject()) {
            parseItemPredObject(cond.getAsJsonObject("item"), items);
        }

        if (cond.has("entity")) parseEntityPredArray(cond.get("entity"), entities);
        if (cond.has("child")) parseEntityPredArray(cond.get("child"), entities);
        if (cond.has("parent")) parseEntityPredArray(cond.get("parent"), entities);
        if (cond.has("partner")) parseEntityPredArray(cond.get("partner"), entities);
        if (cond.has("to") && cond.get("to").isJsonPrimitive()) {
            dimension = cond.get("to").getAsString();
        }
        // ★★★【#162】`recipe_unlocked` 用 `recipe`，而 `recipe_crafted` 用 **`recipe_id`**
        //   （27 条判据全用它）。旧实现只读 `recipe` ⇒ 那 27 条的 `recipeId` 恒为 null ⇒
        //   判据退化成"任意合成事件都满足"（实机：合成木板解锁"只用陶片做装饰罐"）。
        if (cond.has("recipe") && cond.get("recipe").isJsonPrimitive()) {
            recipe = strip(cond.get("recipe").getAsString());
        }
        if (recipe == null && cond.has("recipe_id") && cond.get("recipe_id").isJsonPrimitive()) {
            recipe = strip(cond.get("recipe_id").getAsString());
        }

        // ── 【#96 / #7】location 触发器的多值条件 ──────────────────────────────
        String biome = null, structure = null, stepBlock = null, feetItem = null;
        Set<String> biomes = new LinkedHashSet<>();
        Set<String> structures = new LinkedHashSet<>();
        if (!LEGACY_ADV_LOCATION
                && cond.has("player") && cond.get("player").isJsonArray()) {
            for (JsonElement e : cond.getAsJsonArray("player")) {
                if (!e.isJsonObject()) continue;
                JsonObject p = e.getAsJsonObject();
                JsonObject pred = p.has("predicate") && p.get("predicate").isJsonObject()
                    ? p.getAsJsonObject("predicate") : null;
                if (pred == null) continue;
                if (pred.has("location") && pred.get("location").isJsonObject()) {
                    JsonObject loc = pred.getAsJsonObject("location");
                    if (loc.has("biomes")) {
                        if (biome == null) biome = firstId(loc.get("biomes"));
                        addIds(biomes, loc.get("biomes"));
                    }
                    if (loc.has("structures")) {
                        if (structure == null) structure = firstId(loc.get("structures"));
                        addIds(structures, loc.get("structures"));
                    }
                }
                if (stepBlock == null && pred.has("stepping_on")
                        && pred.get("stepping_on").isJsonObject()) {
                    JsonObject so = pred.getAsJsonObject("stepping_on");
                    if (so.has("block") && so.get("block").isJsonObject()
                            && so.getAsJsonObject("block").has("blocks")) {
                        stepBlock = firstId(so.getAsJsonObject("block").get("blocks"));
                    }
                }
                if (feetItem == null && pred.has("equipment") && pred.get("equipment").isJsonObject()) {
                    JsonObject eq = pred.getAsJsonObject("equipment");
                    if (eq.has("feet") && eq.get("feet").isJsonObject()
                            && eq.getAsJsonObject("feet").has("items")) {
                        feetItem = firstId(eq.getAsJsonObject("feet").get("items"));
                    }
                }
            }
        }

        // ── 【#153】方块条件（`placed_block` / `item_used_on_block` / `enter_block`）──
        Set<String> blocks = new LinkedHashSet<>();
        if (cond.has("block") && cond.get("block").isJsonPrimitive()) {
            blocks.add(strip(cond.get("block").getAsString()));
        }
        if (cond.has("location") && cond.get("location").isJsonArray()) {
            for (JsonElement e : cond.getAsJsonArray("location")) {
                if (!e.isJsonObject()) continue;
                JsonObject lo = e.getAsJsonObject();
                String condType = lo.has("condition") && lo.get("condition").isJsonPrimitive()
                    ? lo.get("condition").getAsString() : "";
                if (lo.has("block") && lo.get("block").isJsonPrimitive()) {
                    blocks.add(strip(lo.get("block").getAsString()));
                }
                if (lo.has("predicate") && lo.get("predicate").isJsonObject()) {
                    JsonObject pd = lo.getAsJsonObject("predicate");
                    if ("minecraft:match_tool".equals(condType) || "match_tool".equals(condType)) {
                        parseItemPredObject(pd, items);
                    }
                    if (pd.has("block") && pd.get("block").isJsonObject()) {
                        JsonObject bl = pd.getAsJsonObject("block");
                        if (bl.has("blocks")) addIds(blocks, bl.get("blocks"));
                    }
                    if (pd.has("biomes")) addIds(biomes, pd.get("biomes"));
                }
            }
        }

        // ── 【#7】effects_changed / construct_beacon / container_loot ──
        Set<String> requiredEffects = new LinkedHashSet<>();
        if (cond.has("effects") && cond.get("effects").isJsonObject()) {
            for (String effKey : cond.getAsJsonObject("effects").keySet()) {
                requiredEffects.add(strip(effKey));
            }
        }
        int minLevel = 0;
        if (cond.has("level")) {
            JsonElement lv = cond.get("level");
            if (lv.isJsonPrimitive()) minLevel = lv.getAsInt();
            else if (lv.isJsonObject() && lv.getAsJsonObject().has("min")) {
                minLevel = lv.getAsJsonObject().get("min").getAsInt();
            }
        }
        String lootTable = null;
        if (cond.has("loot_table") && cond.get("loot_table").isJsonPrimitive()) {
            lootTable = strip(cond.get("loot_table").getAsString());
        }

        boolean anyParsed = !items.isEmpty() || !entities.isEmpty() || dimension != null
            || recipe != null || biome != null || structure != null || stepBlock != null
            || feetItem != null || !blocks.isEmpty() || !biomes.isEmpty() || !structures.isEmpty()
            || !requiredEffects.isEmpty() || minLevel > 0 || lootTable != null;
        boolean unknownCond = !cond.isEmpty() && !anyParsed;

        return new AdvancementCriterion(name, trigger, items,
            entities.isEmpty() ? null : entities, dimension, recipe,
            trigger.equals("impossible") || unknownCond, biome, structure, stepBlock, feetItem,
            blocks.isEmpty() ? null : blocks,
            biomes.isEmpty() ? null : biomes,
            structures.isEmpty() ? null : structures,
            requiredEffects.isEmpty() ? null : requiredEffects,
            minLevel,
            lootTable);
    }

    /** 【#153】把「字符串 / 数组」里的方块 id 全加进集合；`#tag` **保留 `#` 前缀**。 */
    private static void addIds(Set<String> out, JsonElement e) {
        if (e == null) return;
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) addIds(out, x);
            return;
        }
        if (!e.isJsonPrimitive()) return;
        String v = e.getAsString();
        if (v.startsWith("#")) out.add("#" + strip(v.substring(1)));
        else out.add(strip(v));
    }

    /** 从「字符串 / 数组 / `#tag`」三种写法里取第一个裸 id（去命名空间、去 `#`）。 */
    private static String firstId(JsonElement e) {
        if (e == null) return null;
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) {
                String v = firstId(x);
                if (v != null) return v;
            }
            return null;
        }
        if (!e.isJsonPrimitive()) return null;
        String s = e.getAsString();
        if (s.startsWith("#")) s = s.substring(1);
        return strip(s);
    }

    /**
     * 组件 → [文本, 是否 translate]。
     * ★ #10 的教训：客户端**只渲染 translate 组件**，纯 text 会显示为空，
     * 所以这里必须把 translate key 原样保留下来，由协议层包成 {@code {"translate": key}}。
     */
    private static String[] componentText(JsonElement el) {
        if (el == null) return new String[]{"", "0"};
        if (el.isJsonPrimitive()) return new String[]{el.getAsString(), "0"};
        if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            if (o.has("translate")) return new String[]{o.get("translate").getAsString(), "1"};
            if (o.has("text")) return new String[]{o.get("text").getAsString(), "0"};
        }
        return new String[]{"", "0"};
    }

    private static String strip(String s) {
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }
}
