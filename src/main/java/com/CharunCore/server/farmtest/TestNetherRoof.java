package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.surfacerule.NetherSurfaceRules;

import java.util.TreeMap;

/**
 * #35：下界顶部应该是一层基岩（天花板）。
 *
 * <h2>症状</h2>
 * 实机看到下界顶部没有封口的基岩层 —— y=127 有 20% 是下界岩（可以从顶部"钻出去"），
 * 而且整条顶部基岩梯度比原版**整体下移了一格**。
 *
 * <h2>根因（反编译原版坐实，非推测）</h2>
 * <pre>
 * nether.json:  noise = { min_y: 0, height: 128 }   →  地形顶部方块 y = 0 + 128 - 1 = 127
 *   （注意这是 noise_settings 的 height，不是 DimensionType 的 height=256）
 * 原版 VerticalAnchor$BelowTop.resolveY
 *     = getHeight() - 1 + getMinY() - offset
 *     = 128 - 1 + 0 - offset = 127 - offset
 *   → below_top:0 = 127、below_top:5 = 122
 * 原版 bedrock_roof 规则（外层套 NOT）：
 *     true_at_and_below  = below_top 5 = 122
 *     false_at_and_above = below_top 0 = 127
 * 即 y=127 处 100% 基岩，向下 126/125/124/123 递减 80/60/40/20%，y&lt;=122 归零。
 * </pre>
 * 项目 {@code NetherSurfaceRules.TOP_Y} 误写成 <b>128</b>（把 height 当成了顶部方块 y），
 * 代入后 trueAt=123 / falseAt=128 → y=128 根本不存在 → y=127 只有 80% 基岩、
 * 梯度整体上移一格、y=123 及以下完全没有基岩。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ y=127 必须 <b>100% 基岩</b>（原版该层是确定性的，不带随机）；</li>
 *   <li>★ y=122 及以下<b>不得出现基岩</b>；</li>
 *   <li>顶部基岩比例 127&gt;126&gt;125&gt;124&gt;123 严格单调递减；</li>
 *   <li>各层基岩比例贴近原版 100/80/60/40/20%（±3%）；</li>
 *   <li>底部基岩梯度仍然正确（y=0 全基岩 … y=5 归零），即"顶部与底部镜像"；</li>
 *   <li>★ y=122 应为 <b>下界岩</b>（原版 rule 3 的 {@code y_above below_top 5} 阈值），
 *       而不是落进群系规则变成玄武岩/灵魂沙。</li>
 * </ol>
 * 红测：把 {@code TOP_Y} 改回 128，断言 1/2/3/4/6 会同时打挂。
 */
public final class TestNetherRoof {

    /** 扫描区块网格边长（8×8 = 64 区块 = 16384 根竖直柱）。 */
    private static final int GRID = 8;

    /**
     * 下界**地形**的顶部方块 y。
     *
     * <p>注意别和 {@link DimensionType#height} 搞混：原版下界维度是 y=0..255
     * （{@code DimensionType.THE_NETHER.height == 256}），但 {@code logical_height=128}，
     * 且 {@code noise_settings/nether.json} 的 {@code noise.height = 128} —— 地形只填 0..127，
     * y=128..255 是空气（所以玩家能在基岩顶棚上造东西）。本用例只关心**地形**，
     * 故顶部方块取 127。
     */
    private static final int NETHER_TERRAIN_TOP_Y = 127;

    /** 比例容差（64 区块 × 256 列/区块，20% 层的 3σ 约 0.9%）。 */
    private static final double TOL = 0.03;

    /** 每层期望的基岩比例（下界 y 轴，0 为底、127 为顶）。 */
    private static final int[] EXPECT_Y = {
        0,  1,  2,  3,  4,  5,  122, 123, 124, 125, 126, 127,
    };
    private static final double[] EXPECT_RATIO = {
        1.00, 0.80, 0.60, 0.40, 0.20, 0.00, 0.00, 0.20, 0.40, 0.60, 0.80, 1.00,
    };

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.THE_NETHER, 0, 64, 0);
        FarmHarness.section("#35 下界顶部基岩天花板");

        // 注意：绝不能用 static final 缓存 stateId —— 类加载早于 BlockStateHelper.init()，
        // 那时方块表还是空的（AGENTS.md 记录过这个坑，曾造成"洞穴超量 3.7 倍"的假象）。
        final int bedrock = BlockStateHelper.getDefault("bedrock");
        final int netherrack = BlockStateHelper.getDefault("netherrack");
        h.expect("bedrock/netherrack 方块表已就绪", bedrock > 0 && netherrack > 0);

        h.expect("下界地形顶部方块 y = 127（noise_settings height 128，实测 "
                + NETHER_TERRAIN_TOP_Y + "）", NETHER_TERRAIN_TOP_Y == 127);
        h.expect("NetherSurfaceRules.TOP_Y 已对齐到 127（实测 "
                + NetherSurfaceRules.TOP_Y + "）", NetherSurfaceRules.TOP_Y == 127);

        // ── 生成纯地形（关结构，只看 surface_rule 本身） ──────────────────
        long seed = 1234567L;
        DensityRouterChunkGenerator gen =
                new DensityRouterChunkGenerator(seed, DimensionType.THE_NETHER);

        // 每层的方块名直方图
        TreeMap<String, Integer>[] layer = new TreeMap[128];
        for (int y = 0; y < 128; y++) layer[y] = new TreeMap<>();
        int columns = 0;

        long t0 = System.currentTimeMillis();
        StructureManager2.DISABLED = true;
        try {
            for (int cx = 0; cx < GRID; cx++) {
                for (int cz = 0; cz < GRID; cz++) {
                    Chunk c = gen.generate(cx, cz);
                    for (int rx = 0; rx < 16; rx++) {
                        for (int rz = 0; rz < 16; rz++) {
                            columns++;
                            for (int y = 0; y < 128; y++) {
                                int st = c.getBlock(rx, y, rz);
                                String n = st == 0 ? "air" : String.valueOf(BlockStateHelper.getName(st));
                                layer[y].merge(n, 1, Integer::sum);
                            }
                        }
                    }
                }
            }
        } finally {
            StructureManager2.DISABLED = false;
        }
        h.note("扫描 " + (GRID * GRID) + " 区块 / " + columns + " 列，耗时 "
                + (System.currentTimeMillis() - t0) + " ms");

        // ── 打印剖面表 ────────────────────────────────────────────────────
        h.note("层  y=127..118 (顶部) 与 y=5..0 (底部) 方块构成：");
        int[] printTop = {127, 126, 125, 124, 123, 122, 121, 120, 119, 118};
        int[] printBot = {5, 4, 3, 2, 1, 0};
        for (int y : printTop) h.note("    y=" + y + "  " + hist(layer[y], columns));
        h.note("    ...");
        for (int y : printBot) h.note("    y=" + y + "  " + hist(layer[y], columns));

        // ── 断言 1：y=127 必须 100% 基岩 ─────────────────────────────────
        int bTop = count(layer[127], "bedrock");
        h.expect("★ y=127 全基岩（原版该层确定性，实测 "
                + bTop + "/" + columns + String.format(" = %.1f%%", pct(bTop, columns)) + "）",
            bTop == columns);

        // ── 断言 2：地板与天花板之间的整条带（y=5..122）不得出现基岩 ──────
        // 注意下界 y=0..4 是**地板**基岩梯度，必须排除在"天花板"断言之外。
        int bMid = 0;
        for (int y = 5; y <= 122; y++) bMid += count(layer[y], "bedrock");
        h.expect("★ y=5..122（地板与天花板之间）无基岩（实测该带内基岩总数 " + bMid + "）", bMid == 0);

        // ── 断言 3：顶部梯度严格单调递减 ─────────────────────────────────
        int[] topSeq = {127, 126, 125, 124, 123};
        boolean mono = true;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < topSeq.length; i++) {
            int n = count(layer[topSeq[i]], "bedrock");
            sb.append("y").append(topSeq[i]).append("=").append(n);
            if (i > 0) sb.append(' ');
            if (i > 0 && n >= count(layer[topSeq[i - 1]], "bedrock")) mono = false;
        }
        h.expect("★ 顶部基岩 127>126>125>124>123 严格递减（" + sb + "）", mono);

        // ── 断言 4：各层比例贴近原版 ─────────────────────────────────────
        for (int i = 0; i < EXPECT_Y.length; i++) {
            int y = EXPECT_Y[i];
            int n = count(layer[y], "bedrock");
            double r = (double) n / columns;
            h.expect("y=" + y + " 基岩比例 ≈ " + String.format("%.2f", EXPECT_RATIO[i])
                    + "（实测 " + String.format("%.3f", r) + "，±" + TOL + "）",
                Math.abs(r - EXPECT_RATIO[i]) <= TOL);
        }

        // ── 断言 5：底部梯度仍然正确（顶部/底部镜像） ────────────────────
        h.expect("y=0 全基岩（实测 " + count(layer[0], "bedrock") + "/" + columns + "）",
            count(layer[0], "bedrock") == columns);
        h.expect("y=5 无基岩（实测 " + count(layer[5], "bedrock") + "）",
            count(layer[5], "bedrock") == 0);

        // ── 断言 6：y=122 是下界岩（rule 3 阈值 = below_top 5 = 122） ─────
        int nr122 = count(layer[122], "netherrack");
        h.expect("★ y=122 为下界岩（rule 3 `y_above below_top 5` 阈值，实测 "
                + nr122 + "/" + columns + String.format(" = %.1f%%", pct(nr122, columns)) + "）",
            nr122 >= columns * 0.98);

        h.report("#35 下界顶部基岩天花板");
    }

    // ── 小工具 ────────────────────────────────────────────────────────────

    private static int count(TreeMap<String, Integer> m, String name) {
        return m.getOrDefault(name, 0);
    }

    private static double pct(int n, int total) {
        return total == 0 ? 0 : 100.0 * n / total;
    }

    /** 把一层的直方图渲染成 "bedrock=46134(80.1%) netherrack=11466" 形式（只列前 3 名）。 */
    private static String hist(TreeMap<String, Integer> m, int total) {
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (var e : m.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue())).toList()) {
            if (shown++ == 3) break;
            sb.append(e.getKey()).append('=').append(e.getValue());
            if (!"air".equals(e.getKey())) {
                sb.append(String.format("(%.1f%%)", pct(e.getValue(), total)));
            }
            sb.append(' ');
        }
        return sb.toString().trim();
    }

    private TestNetherRoof() {}
}
