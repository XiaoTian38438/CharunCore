package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.SupportEngine;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 方块域轴④b：**支撑需求（原版 canSurvive）全 1166 方块审计**。
 *
 * <h2>真值怎么来的（关键手法）</h2>
 * {@code canSurvive(LevelReader, BlockPos)} 的参数 `LevelReader`（混淆 `dwr`）是**接口**
 * ⇒ 用 {@code java.lang.reflect.Proxy} 桩化（`getBlockState`=`a_` 返回布置好的方块，
 * `getFluidState`=`b_` 返回该方块的流体状态），即可在**无真实世界**的情况下
 * 逐方块直接跑原版 `canSurvive`。
 * 导出 {@code block/vanilla_can_survive.txt}（`S &lt;name&gt; &lt;mask&gt;`），
 * 场景 0..7 = 全空气 / 下·上·北·南·西·东=stone / 下方=water；
 * **mask 第 0 位为 0 ⇒ 该方块需要支撑**。
 *
 * <h2>审计结论与当前状态</h2>
 * 原版需要支撑 **319** 个，而 {@code SupportEngine} 的硬编码名字列表只覆盖 143 个
 * ⇒ **MISS 207**（`torch`、`poppy`/`dandelion`/`allium` 等具体花名、`*_door`、`*_sign`、
 * `comparator`/`repeater`、`lantern`、`kelp`/`seagrass` 等会**悬空**）；
 * **EXTRA 31**（`*_carpet`、`potted_*`、`tripwire` 被过度限制 ⇒ **放不下去**）。
 *
 * <p>逐方块表 {@code block/vanilla_needs_support.txt}（319 行）已就绪且**与原版 100% 对齐**
 * （本用例在表模式下断言 MISS=0 / EXTRA=0），但**默认未启用**：
 * 支撑机制是 **state 盲的**（门的上下半段同名 ⇒ 上半段会被误删；钟/告示牌/灯笼是墙面或吊挂
 * 挂件 ⇒ 会被拒放）。启用前必须先把支撑机制改成 state 感知。
 * 开关：{@code -Dcharun.vanillaSupport=true}；测试钩子 {@link SupportEngine#setUseVanillaTableForTest}。
 */
public final class TestSupport {

    /** 旧硬编码列表的基线（= 当前默认行为），作为待办量化。 */
    private static final int LEGACY_MISS = 207;
    private static final int LEGACY_EXTRA = 31;

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("支撑需求 vs 原版 canSurvive");

        File f = new File("../block/vanilla_can_survive.txt");
        if (!f.isFile()) f = new File("block/vanilla_can_survive.txt");
        h.expect("自检: 原版 canSurvive 参考文件存在", f.isFile());
        if (!f.isFile()) { h.report("支撑需求"); h.removePlayers(); return; }

        Map<String, Integer> mask = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                if (!ln.startsWith("S ")) continue;
                String[] p = ln.split(" ");
                if (p.length < 3) continue;
                mask.put(p[1], Integer.parseInt(p[2]));
            }
        } catch (Exception e) {
            h.expect("读取参考表", false);
        }
        h.note("参考方块数 = " + mask.size());
        h.expect("★ 参考表覆盖全部 1166 个方块", mask.size() == 1166);

        int vanNeed = 0;
        for (int m : mask.values()) if ((m & 1) == 0) vanNeed++;
        h.note("原版需要支撑的方块数 = " + vanNeed);
        h.expect("★ 原版需要支撑 = 319", vanNeed == 319);

        // ── ① 默认（旧列表）：量化缺口，作为待办基线 ──
        SupportEngine.setUseVanillaTableForTest(false);
        int[] legacy = measure(mask);
        h.note("旧硬编码列表: MISS = " + legacy[0] + "，EXTRA = " + legacy[1]);
        h.expect("★ 旧列表 MISS = 207（待修：这些方块会悬空）", legacy[0] == LEGACY_MISS);
        h.expect("★ 旧列表 EXTRA = 31（待修：这些方块放不下去）", legacy[1] == LEGACY_EXTRA);

        // ── ② 逐方块表：必须与原版 100% 对齐 ──
        SupportEngine.setUseVanillaTableForTest(true);
        int[] table = measure(mask);
        h.note("逐方块表: MISS = " + table[0] + "，EXTRA = " + table[1]);
        h.expect("★ 逐方块表 MISS = 0（表已与原版 canSurvive 完全对齐）", table[0] == 0);
        h.expect("★ 逐方块表 EXTRA = 0", table[1] == 0);

        // 机制断言（在表模式下）
        h.expect("★ 机制: 裸 torch 需要支撑（旧列表 endsWith(\"_torch\") 匹配不到）",
            SupportEngine.needsSupport("torch"));
        h.expect("★ 机制: 具体花名需要支撑（poppy / dandelion / allium）",
            SupportEngine.needsSupport("poppy") && SupportEngine.needsSupport("dandelion")
                && SupportEngine.needsSupport("allium"));
        h.expect("★ 机制: 门 / 告示牌 / 比较器 / 灯笼需要支撑",
            SupportEngine.needsSupport("oak_door") && SupportEngine.needsSupport("oak_sign")
                && SupportEngine.needsSupport("comparator") && SupportEngine.needsSupport("lantern"));
        h.expect("★ 机制: 地毯 / 花盆 / 绊线**不**需要支撑（旧列表过度限制）",
            !SupportEngine.needsSupport("white_carpet") && !SupportEngine.needsSupport("moss_carpet")
                && !SupportEngine.needsSupport("potted_oak_sapling")
                && !SupportEngine.needsSupport("tripwire"));
        h.expect("★ 机制: 石头/泥土不需要支撑",
            !SupportEngine.needsSupport("stone") && !SupportEngine.needsSupport("dirt"));

        // 恢复钩子（跟随系统属性）
        SupportEngine.setUseVanillaTableForTest(null);
        // ★ 默认模式：逐方块表**默认启用**（`-Dcharun.legacySupport=true` 才回退旧列表）
        boolean legacyMode = Boolean.getBoolean("charun.legacySupport");
        h.expect("★ 默认模式 = 逐方块表（torch 需要支撑）" + (legacyMode ? "（当前被 -Dcharun.legacySupport 回退）" : ""),
            SupportEngine.needsSupport("torch") == !legacyMode);
        h.note("钩子已恢复；当前模式 = " + (legacyMode ? "旧列表" : "逐方块表"));

        h.report("支撑需求");
        h.removePlayers();
    }

    private static int[] measure(Map<String, Integer> mask) {
        List<String> miss = new ArrayList<>(), extra = new ArrayList<>();
        for (Map.Entry<String, Integer> e : mask.entrySet()) {
            boolean vanNeeds = (e.getValue() & 1) == 0;
            boolean ourNeeds = SupportEngine.needsSupport(e.getKey());
            if (vanNeeds && !ourNeeds) miss.add(e.getKey());
            if (!vanNeeds && ourNeeds) extra.add(e.getKey());
        }
        return new int[]{miss.size(), extra.size()};
    }

    private TestSupport() {}
}
