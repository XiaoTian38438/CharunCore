package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.worldgen.structure2.LootTableLoader;
import com.CharunCore.server.worldgen.structure2.LootTableLoader.Ctx;
import com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * #65 回归：**战利品表求值器必须能正确处理 1324 张表的全部语法**。
 *
 * <p>权威数据：项目自带 {@code json/minecraft/loot_table/**}（原版 1.21.11，**1324** 张）。
 *
 * <p>★★★ 旧实现只认 {@code type=item} + {@code set_count}，其余**静默丢弃**：
 * <ul>
 *   <li>{@code alternatives} **79 张表**（stone/矿石/树叶/玻璃… 的"精准采集 vs 普通破坏"分支）
 *       ⇒ 这些方块**一件都不掉**；</li>
 *   <li>{@code loot_table} 18 处嵌套、{@code tag} 1 处 ⇒ 掉不出东西；</li>
 *   <li>所有条件（{@code survives_explosion} 834 次、{@code match_tool} 138 次…）被忽略
 *       ⇒ 爆炸照掉、徒手也能拿到需要剪刀/精准采集才掉的东西。</li>
 * </ul>
 *
 * <p>分段判别力：
 * <ul>
 *   <li><b>A</b> 1324 张表全部可解析（断言条数）；</li>
 *   <li><b>B</b> 引用完整性（item 名可解析 / 嵌套表存在 / tag 存在）；</li>
 *   <li><b>C</b> 1324 张 × 3 种上下文求值不抛异常；</li>
 *   <li><b>D</b> 定点硬编码（真红测：stone 徒手→圆石、剪刀→树叶本身、玻璃徒手→空…）；</li>
 *   <li><b>E</b> 79 张 alternatives 表在 3 种上下文里**至少一种**能产出（旧实现全空）。</li>
 * </ul>
 */
public final class TestLootTable {

    /** 定点期望：{表 id, 上下文, 期望产物名, 期望数量}；数量 -1 = 只要求"有"。 */
    private static final Object[][] CASE = {
            {"blocks/stone", "bare", "cobblestone", 1},
            {"blocks/stone", "silk", "stone", 1},
            {"blocks/glass", "bare", null, 0},              // 徒手挖玻璃什么都不掉
            {"blocks/glass", "silk", "glass", 1},
            {"blocks/coal_ore", "bare", "coal", 1},
            {"blocks/diamond_ore", "bare", "diamond", 1},
            {"blocks/deepslate_diamond_ore", "bare", "diamond", 1},
            {"blocks/acacia_leaves", "shears", "acacia_leaves", 1},
            {"blocks/stone", "explosion", null, 0},          // survives_explosion ⇒ 爆炸不掉
    };

    private TestLootTable() {}

    public static void run() {
        BlockManager.init();
        LootTableLoader.clearCacheForTest();
        FarmHarness.section("#65 战利品表求值器（1324 张表 / entry 类型 / 条件 / 函数）");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        File root = new File("json/minecraft/loot_table");
        if (!root.isDirectory()) root = new File("../json/minecraft/loot_table");
        if (!root.isDirectory()) {
            h.expect("★A 找不到 json/minecraft/loot_table 目录", false);
            h.report("#65 战利品表");
            FarmHarness.teardownAll();
            return;
        }
        List<String> ids = new ArrayList<>();
        collectIds(root, root, ids);
        ids.sort(String::compareTo);

        // ── A 全部可解析 ──
        int parsed = 0, parseFail = 0;
        StringBuilder aMsg = new StringBuilder();
        for (String id : ids) {
            if (LootTableLoader.get(id) != null) parsed++;
            else {
                parseFail++;
                if (aMsg.length() < 200) aMsg.append(id).append(' ');
            }
        }
        h.expect("★A 1324 张表全部可解析：实际 " + ids.size() + " 张，解析成功 " + parsed
                + "，失败 " + parseFail + (parseFail > 0 ? "：" + aMsg : ""),
                ids.size() == 1324 && parsed == 1324);

        // ── B 引用完整性 ──
        int badItems = 0, badRefs = 0, badTags = 0, checkedItems = 0;
        StringBuilder bMsg = new StringBuilder();
        for (String id : ids) {
            JsonObject t = LootTableLoader.get(id);
            if (t == null) continue;
            int[] acc = new int[4];
            checkRefs(t, acc, bMsg);
            checkedItems += acc[0];
            badItems += acc[1];
            badRefs += acc[2];
            badTags += acc[3];
        }
        h.expect("★B 引用完整性：核对 " + checkedItems + " 个物品引用，无法解析 " + badItems
                        + " / 悬空嵌套表 " + badRefs + " / 空标签 " + badTags
                        + (badItems + badRefs + badTags > 0 ? "：" + bMsg : ""),
                badItems == 0 && badRefs == 0 && badTags == 0);

        // ── C 全表求值不抛异常 ──
        int evaluated = 0, threw = 0, nonEmpty = 0;
        StringBuilder cMsg = new StringBuilder();
        Ctx[] ctxs = {Ctx.bare(), Ctx.withTool("shears"), silkCtx()};
        for (String id : ids) {
            for (Ctx c : ctxs) {
                try {
                    List<LootEntry> r = LootTableLoader.generateLoot(id, 12345L, c);
                    evaluated++;
                    if (!r.isEmpty()) nonEmpty++;
                } catch (Throwable t) {
                    threw++;
                    if (cMsg.length() < 200) cMsg.append(id).append(':').append(t).append(' ');
                }
            }
        }
        h.expect("★C 全表求值：" + evaluated + " 次（1324 张 × 3 上下文）不抛异常（异常 " + threw
                + "，非空 " + nonEmpty + "）" + (threw > 0 ? "：" + cMsg : ""),
                evaluated == 1324 * 3 && threw == 0);

        // ── D 定点硬编码 ──
        int dBad = 0;
        StringBuilder dMsg = new StringBuilder();
        for (Object[] row : CASE) {
            String id = (String) row[0], mode = (String) row[1];
            String wantItem = (String) row[2];
            int wantCount = (Integer) row[3];
            List<LootEntry> got = LootTableLoader.generateLoot(id, 1L, ctxOf(mode));
            if (wantItem == null) {
                if (!got.isEmpty()) {
                    dBad++;
                    if (dMsg.length() < 240) dMsg.append(id).append('[').append(mode).append("] 应为空，实际 ")
                            .append(got.get(0).itemName).append(" x").append(got.get(0).count).append("; ");
                }
                continue;
            }
            boolean ok = false;
            for (LootEntry e : got) {
                if (e.itemName.equals(wantItem) && (wantCount < 0 || e.count == wantCount)) { ok = true; break; }
            }
            if (!ok) {
                dBad++;
                if (dMsg.length() < 240) dMsg.append(id).append('[').append(mode).append("] 期望 ")
                        .append(wantItem).append(" x").append(wantCount).append(" 实际 ")
                        .append(got.isEmpty() ? "空" : got.get(0).itemName + " x" + got.get(0).count).append("; ");
            }
        }
        h.expect("★D 定点 " + CASE.length + " 条（含精准采集/剪刀/爆炸分支），不符 " + dBad
                + (dBad > 0 ? "：" + dMsg : ""), dBad == 0);

        // ── E alternatives 表必须能产出 ──
        List<String> altIds = new ArrayList<>();
        // ★ 只取 `blocks/*`：`shearing/*`、`gameplay/chicken_lay`、`charged_creeper/root`
        //   这些表要"实体上下文"（是否被剪过/是否闪电苦力怕），本实现没有建模，
        //   判空是**正确行为**而不是死表 —— 放进 E 段只会制造假失败。
        for (String id : ids) {
            if (!id.startsWith("blocks/")) continue;
            JsonObject t = LootTableLoader.get(id);
            if (t != null && hasAlternatives(t)) altIds.add(id);
        }
        int allEmpty = 0;
        StringBuilder eMsg = new StringBuilder();
        // ★ 第 4 个上下文补上"已知方块状态"：双子叶植物的 `half=lower`、花盆的 `cracked=false`
        //   都是 pool 级 `block_state_property` 门 —— 上下文不给属性时（未知状态）**应当不掉**，
        //   所以必须有一个"属性齐全"的上下文才能验证这些表不是死表。
        //   ★ 还要遍历 `age`：`pitcher_crop` 的每个分支都要求 `age` 等于 0/1/2/3/4 之一，
        //     只给 age=7 时整张表是空的（第一版第二次栽在这里）。
        java.util.List<Ctx> eCtxList = new java.util.ArrayList<>();
        eCtxList.add(Ctx.bare());
        eCtxList.add(Ctx.withTool("shears"));
        eCtxList.add(silkCtx());
        for (String age : new String[]{"0", "1", "2", "3", "4", "7"}) {
            Ctx c = Ctx.bare();
            c.blockProps = java.util.Map.of("half", "lower", "age", age, "cracked", "false");
            eCtxList.add(c);
        }
        Ctx[] eCtxs = eCtxList.toArray(new Ctx[0]);
        // ★ 必须多试几个种子：`tall_grass` 的普通破坏分支只有 **12.5%** 概率掉种子，
        //   单一种子会把它误判成"死表"（第一版就栽在这里）。
        long[] seeds = {1L, 7L, 12345L, 99999L};
        for (String id : altIds) {
            boolean any = false;
            outer:
            for (Ctx c : eCtxs) {
                for (long sd : seeds) {
                    if (!LootTableLoader.generateLoot(id, sd, c).isEmpty()) { any = true; break outer; }
                }
            }
            if (!any) {
                allEmpty++;
                if (eMsg.length() < 200) eMsg.append(id).append(' ');
            }
        }
        h.expect("★E alternatives 表 " + altIds.size() + " 张，在 4 种上下文 × 4 个种子里全空的 " + allEmpty
                + "（应为 0 —— 旧实现这些表一件都不掉）" + (allEmpty > 0 ? "：" + eMsg : ""),
                altIds.size() >= 70 && allEmpty == 0);

        h.report("#65 战利品表求值器");
        FarmHarness.teardownAll();
    }

    private static Ctx silkCtx() {
        Ctx c = Ctx.withTool("diamond_pickaxe");
        c.silkTouch = 1;
        return c;
    }

    private static Ctx ctxOf(String mode) {
        return switch (mode) {
            case "silk" -> silkCtx();
            case "shears" -> Ctx.withTool("shears");
            case "explosion" -> {
                Ctx c = Ctx.bare();
                c.explosion = true;
                yield c;
            }
            default -> Ctx.bare();
        };
    }

    /** 递归统计：{物品引用数, 无法解析的 item, 悬空嵌套表, 空标签}。 */
    private static void checkRefs(JsonElement el, int[] acc, StringBuilder msg) {
        if (el == null) return;
        if (el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) checkRefs(e, acc, msg);
            return;
        }
        if (!el.isJsonObject()) return;
        JsonObject o = el.getAsJsonObject();
        if (o.has("pools")) checkRefs(o.get("pools"), acc, msg);
        String type = o.has("type") && o.get("type").isJsonPrimitive() ? o.get("type").getAsString() : null;
        if (type != null) {
            switch (type) {
                case "minecraft:item" -> {
                    if (o.has("name") && o.get("name").isJsonPrimitive()) {
                        String n = strip(o.get("name").getAsString());
                        acc[0]++;
                        if (BlockManager.getItemIdByName(n) <= 0) {
                            acc[1]++;
                            if (msg.length() < 200) msg.append("item:").append(n).append(' ');
                        }
                    }
                }
                case "minecraft:tag" -> {
                    if (o.has("name") && o.get("name").isJsonPrimitive()) {
                        String n = strip(o.get("name").getAsString());
                        acc[0]++;
                        String[] items = invokeItemTag(n);
                        if (items.length == 0) {
                            acc[3]++;
                            if (msg.length() < 200) msg.append("tag:").append(n).append(' ');
                        }
                    }
                }
                case "minecraft:loot_table" -> {
                    if (o.has("value") && o.get("value").isJsonPrimitive()) {
                        String n = strip(o.get("value").getAsString());
                        acc[0]++;
                        if (LootTableLoader.get(n) == null) {
                            acc[2]++;
                            if (msg.length() < 200) msg.append("ref:").append(n).append(' ');
                        }
                    }
                }
                default -> { }
            }
        }
        for (String k : new String[]{"children", "entries", "functions", "conditions", "terms", "term"}) {
            if (o.has(k)) checkRefs(o.get(k), acc, msg);
        }
    }

    /** `LootTableLoader.itemTag` 是包内可见，这里用反射拿（测试不在同包）。 */
    private static String[] invokeItemTag(String tag) {
        try {
            java.lang.reflect.Method m = LootTableLoader.class
                    .getDeclaredMethod("itemTag", String.class);
            m.setAccessible(true);
            return (String[]) m.invoke(null, tag);
        } catch (Exception e) {
            return new String[0];
        }
    }

    private static boolean hasAlternatives(JsonElement el) {
        if (el == null) return false;
        if (el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) if (hasAlternatives(e)) return true;
            return false;
        }
        if (!el.isJsonObject()) return false;
        JsonObject o = el.getAsJsonObject();
        if (o.has("type") && o.get("type").isJsonPrimitive()
                && "minecraft:alternatives".equals(o.get("type").getAsString())) return true;
        for (String k : new String[]{"pools", "children", "entries"}) {
            if (o.has(k) && hasAlternatives(o.get(k))) return true;
        }
        return false;
    }

    private static void collectIds(File root, File dir, List<String> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) { collectIds(root, f, out); continue; }
            if (!f.getName().endsWith(".json")) continue;
            String rel = root.toPath().relativize(f.toPath()).toString().replace('\\', '/');
            out.add(rel.substring(0, rel.length() - 5));
        }
    }

    private static String strip(String s) {
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }
}
