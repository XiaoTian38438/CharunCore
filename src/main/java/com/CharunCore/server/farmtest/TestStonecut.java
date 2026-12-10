package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.menu.MenuHost;
import com.CharunCore.server.world.menu.MenuUtil;
import com.CharunCore.server.world.menu.StonecutterMenu;
import com.CharunCore.server.world.menu.StonecuttingRecipes;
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
 * #64 回归：**切石机配方必须来自原版数据，且保留产出数量**。
 *
 * <p>权威数据：项目自带的 {@code json/minecraft/recipe/**}（原版 1.21.11 数据，共 **254** 条
 * {@code minecraft:stonecutting}），与 {@code AdvancementLoader} 同一套运行时数据目录。
 *
 * <p>★★★ 旧实现两个硬伤（本用例的判别点）：
 * <ol>
 *   <li><b>产出数量恒为 1</b>：{@code StonecutterMenu} 直接写 {@code sd.slots[3] = 1}，
 *       而原版 254 条里 **107 条不是 1**（2 个 67 条 / 4 个 32 条 / 8 个 8 条）
 *       ⇒ 切台阶少给一半、切砖/墙少给 3~7 份；</li>
 *   <li><b>候选表手写</b>（{@code MenuUtil.stonecutterResults} 的 switch），只覆盖几十个方块
 *       ⇒ tuff / deepslate 变种 / copper 家族大量切不出来。</li>
 * </ol>
 *
 * <p>分段判别力：
 * <ul>
 *   <li><b>A 段</b>：逐条对拍 254 条（输入 → 产物 + 数量），断言实际比了多少条；</li>
 *   <li><b>C 段</b>：硬编码断言（不读文件），旧实现必挂 —— 这才是真红测；</li>
 *   <li><b>B2 段</b>：新旧实现差集必须 &gt; 0（证明引擎真的用了 JSON 表，而不是旧 switch 碰巧对）；</li>
 *   <li><b>D 段</b>：端到端走 {@code StonecutterMenu.recompute}，看结果槽的数量。</li>
 * </ul>
 */
public final class TestStonecut {

    /** 原版真值（写死，不读文件）：输入 → {产物, 数量}。 */
    private static final Object[][] KEY = {
            {"stone", "stone_slab", 2},
            {"stone", "stone_stairs", 1},
            {"stone", "stone_bricks", 1},
            {"stone", "stone_brick_slab", 2},
            {"stone", "chiseled_stone_bricks", 1},
            {"cobblestone", "cobblestone_slab", 2},
            {"cobblestone", "cobblestone_stairs", 1},
            {"cobbled_deepslate", "cobbled_deepslate_slab", 2},
            {"cobbled_deepslate", "cobbled_deepslate_wall", 1},
            {"polished_deepslate", "deepslate_brick_slab", 2},   // ★ 输入是 polished_deepslate，不是 deepslate
            {"andesite", "andesite_slab", 2},
            {"andesite", "andesite_wall", 1},
            {"tuff", "tuff_slab", 2},
            {"tuff", "polished_tuff", 1},
            {"blackstone", "blackstone_slab", 2},
            {"quartz_block", "quartz_slab", 2},
            {"sandstone", "cut_sandstone_slab", 2},
            {"purpur_block", "purpur_slab", 2},
            {"bricks", "brick_slab", 2},
            {"copper_block", "cut_copper_slab", 8},   // ★ 数量 8：旧实现给 1
    };

    private TestStonecut() {}

    public static void run() {
        BlockManager.init();
        StonecuttingRecipes.resetForTest();
        FarmHarness.section("#64 切石机配方（JSON 数据驱动 + 产出数量）");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── C 段：硬编码断言（真红测）──
        int cBad = 0;
        StringBuilder cMsg = new StringBuilder();
        for (Object[] row : KEY) {
            String in = (String) row[0], out = (String) row[1];
            int cnt = (Integer) row[2];
            int outId = BlockManager.getItemIdByName(out);
            List<int[]> got = MenuUtil.stonecutterRecipes(in);
            boolean found = false;
            for (int[] r : got) {
                if (r[0] == outId) { found = r[1] == cnt; break; }
            }
            if (!found) {
                cBad++;
                if (cMsg.length() < 240) cMsg.append(in).append("→").append(out)
                        .append("(x").append(cnt).append(") ");
            }
        }
        h.expect("★C 硬编码 " + KEY.length + " 条切石配方（含数量），不符 " + cBad
                + (cBad > 0 ? "：" + cMsg : ""), cBad == 0);

        // 数量必须真的能区分：stone→stone_slab 是 2 而不是 1
        int slabId = BlockManager.getItemIdByName("stone_slab");
        int slabCnt = -1;
        for (int[] r : MenuUtil.stonecutterRecipes("stone")) if (r[0] == slabId) slabCnt = r[1];
        h.expect("★C1 stone → stone_slab 数量 = " + slabCnt + "（原版 2；旧实现恒 1）", slabCnt == 2);

        // ── A 段：逐条对拍 254 条 ──
        File root = new File("json/minecraft/recipe");
        if (!root.isDirectory()) root = new File("../json/minecraft/recipe");
        if (!root.isDirectory()) {
            h.expect("★A 找不到 json/minecraft/recipe 目录", false);
            h.report("#64 切石机配方");
            FarmHarness.teardownAll();
            return;
        }
        List<File> files = new ArrayList<>();
        collect(root, files);
        int compared = 0, mismatch = 0, nonUnit = 0;
        Set<String> inputs = new HashSet<>();
        StringBuilder aMsg = new StringBuilder();
        for (File f : files) {
            JsonObject o;
            try (FileReader r = new FileReader(f)) {
                o = JsonParser.parseReader(r).getAsJsonObject();
            } catch (Exception e) {
                continue;
            }
            if (!"minecraft:stonecutting".equals(str(o, "type"))) continue;
            JsonElement ing = o.get("ingredient");
            JsonObject res = o.getAsJsonObject("result");
            if (ing == null || res == null) continue;
            String outName = str(res, "id");
            if (outName == null) continue;
            if (outName.startsWith("minecraft:")) outName = outName.substring(10);
            int outId = BlockManager.getItemIdByName(outName);
            int cnt = res.has("count") ? res.get("count").getAsInt() : 1;
            List<String> ins = new ArrayList<>();
            if (ing.isJsonArray()) {
                for (JsonElement e : ing.getAsJsonArray()) ins.add(strip(e.getAsString()));
            } else {
                ins.add(strip(ing.getAsString()));
            }
            for (String in : ins) {
                inputs.add(in);
                compared++;
                if (cnt != 1) nonUnit++;
                boolean ok = false;
                for (int[] r : MenuUtil.stonecutterRecipes(in)) {
                    if (r[0] == outId && r[1] == cnt) { ok = true; break; }
                }
                if (!ok) {
                    mismatch++;
                    if (aMsg.length() < 240) aMsg.append(in).append("→").append(outName)
                            .append("(x").append(cnt).append(") ");
                }
            }
        }
        h.expect("★A 逐条对拍切石配方：实际比对 " + compared + " 条（254 条配方 / " + inputs.size()
                        + " 种输入；其中数量≠1 的 " + nonUnit + " 条），不一致 " + mismatch
                        + (mismatch > 0 ? "：" + aMsg : ""),
                compared >= 254 && mismatch == 0);

        h.expect("★A2 加载的配方条数 = " + StonecuttingRecipes.recipeCount() + "（原版 254）",
                StonecuttingRecipes.recipeCount() == 254);

        // ── B2 段：新旧实现差集必须 > 0（证明真的用了 JSON 表）──
        int deltaInputs = 0, deltaOutputs = 0;
        StringBuilder bMsg = new StringBuilder();
        for (String in : inputs) {
            Set<Integer> newIds = new HashSet<>();
            for (int[] r : MenuUtil.stonecutterRecipes(in)) newIds.add(r[0]);
            Set<Integer> oldIds = new HashSet<>();
            for (int id : MenuUtil.stonecutterResults(in)) oldIds.add(id);
            if (!newIds.equals(oldIds)) {
                deltaInputs++;
                if (bMsg.length() < 200) bMsg.append(in).append(' ');
            }
            for (int id : newIds) if (!oldIds.contains(id)) deltaOutputs++;
        }
        h.expect("★B2 新旧实现的产物集合差异：" + deltaInputs + " 种输入不同 / 新增 " + deltaOutputs
                        + " 个产物（应 > 0，证明引擎真的读了 JSON 表）"
                        + (deltaInputs > 0 ? "，例：" + bMsg : ""),
                deltaInputs > 0);

        // ── D 段：端到端走 StonecutterMenu ──
        ContainerStore.StonecutterData sd = new ContainerStore.StonecutterData();
        int inId = BlockManager.getItemIdByName("stone");
        sd.slots[0] = inId;
        sd.slots[1] = 1;
        sd.selectedIndex = 0;
        StonecutterMenu.recompute(new CapturingHost(), 0, sd);
        List<int[]> cands = MenuUtil.stonecutterRecipes("stone");
        boolean e2e = cands.size() > 0
                && sd.slots[2] == cands.get(0)[0] && sd.slots[3] == cands.get(0)[1];
        h.expect("★D 端到端：输入 stone、选中第 0 项 ⇒ 结果槽 = " + sd.slots[2] + " x" + sd.slots[3]
                + "（期望 " + (cands.isEmpty() ? "-" : cands.get(0)[0] + " x" + cands.get(0)[1]) + "）", e2e);

        // 选中"台阶"那一项时，数量必须是 2
        int slabIdx = -1;
        for (int i = 0; i < cands.size(); i++) if (cands.get(i)[0] == slabId) slabIdx = i;
        if (slabIdx >= 0) {
            sd.selectedIndex = slabIdx;
            StonecutterMenu.recompute(new CapturingHost(), 0, sd);
            h.expect("★D2 端到端：选中 stone_slab ⇒ 结果槽数量 = " + sd.slots[3] + "（期望 2）",
                    sd.slots[3] == 2);
        } else {
            h.expect("★D2 找不到 stone_slab 候选（stone 的候选数 " + cands.size() + "）", false);
        }

        h.report("#64 切石机配方");
        FarmHarness.teardownAll();
    }

    private static String strip(String s) {
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static void collect(File dir, List<File> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) collect(f, out);
            else if (f.getName().endsWith(".json")) out.add(f);
        }
    }

    /** 只记录调用，不做任何发包。 */
    private static final class CapturingHost implements MenuHost {
        int lastIndex = -1, lastValue = 0, lastCount = -1;
        @Override public void sendProperty(int windowId, int index, int value) {
            lastIndex = index;
            lastValue = value;
        }
        @Override public void sendContent(int windowId, int[] slots, int count) { lastCount = count; }
        @Override public int xpLevel() { return 0; }
        @Override public boolean creative() { return false; }
        @Override public void takeXp(int levels) { }
    }
}
