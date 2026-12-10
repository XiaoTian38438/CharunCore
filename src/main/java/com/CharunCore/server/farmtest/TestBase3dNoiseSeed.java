package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.gen.BlendedNoise;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.RandomSupport;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.density.DensityFunction;

import java.util.Map;

/**
 * #46：base_3d_noise（old_blended_noise）种子链的维度隔离与对照口径。
 *
 * <h2>调查结论（反编译 + 实测双重坐实，非推测）</h2>
 * 原版 {@code base_3d_noise} 就是 {@code minecraft:old_blended_noise}，
 * 其 RandomSource 在 NoiseRouter 构建期由 {@code wrapNew} 一次性固定：
 * <pre>
 *   useLegacyRandomSource == true  -> factory.a(0L)                  // 下界 / 末地
 *   useLegacyRandomSource == false -> factory.a("minecraft:terrain")  // 主世界
 * </pre>
 * 该标志是 {@code NoiseGeneratorSettings} 的每维度属性（混淆类 {@code euv} 字段 {@code t}，
 * 主世界 noise_settings 里为 {@code false}），原版在 RandomState 构造那刻固定进 NoiseRouter。
 *
 * <h2>★ 真正的根因在诊断工具，不在生产代码</h2>
 * 本项目把该标志做成全局可变静态量
 * {@code DensityFunction.NoiseHolder.USE_LEGACY_RANDOM}，
 * 存在一条初始化顺序陷阱：
 * <ol>
 *   <li>{@code DensityRouterChunkGenerator} 构造里（OVERWORLD 且 seed!=0）调用
 *       {@code WorldManager.getIoExecutor()} 做要塞环带预热；</li>
 *   <li>这触发 {@code WorldManager} 的<b>静态初始化块</b>，按
 *       overworld → nether → end 顺序新建三个生成器；</li>
 *   <li>每个生成器构造都执行
 *       {@code setUseLegacyRandomSource(dim==NETHER||dim==END)}，
 *       全局标志被 END 置为 {@code true} 并一直留在 true。</li>
 * </ol>
 * <b>但是</b>：{@code base_3d_noise} 在生成器构造期间就被<b>急切</b>初始化
 * （实测 {@code initialized=true}，发生在 bootstrap阶段问值域时），
 * 那一刻标志仍是正确的 {@code false} —— 所以<b>生产代码一直是对的</b>，
 * 实测主世界 base_3d@(1,68,0) 恒为 {@code 0.28472266782893474}。
 *
 * <p>真正的 bug 是 {@code DfJsonDiffDiag}：它把
 * {@code setUseLegacyRandomSource(false)} 写在
 * {@code new DensityRouterChunkGenerator(...)} <b>之后</b>，
 * 此时全局标志已被WorldManager 静态块改成 true，
 * 于是它的 JSON "参照侧" 也走了 legacy 分支，
 * 报出一个纯属工具自身缺陷的假 DIFF：
 * <pre>
 *   sloped_cheese@base_3d: json=-0.018591  ours=0.284723   ←参照侧取错链
 * </pre>
 * 该假 DIFF 曾把排查方向误导到"洞穴密度公式/噪声种子"上。
 * 修正诊断顺序后，8 个洞穴密度分量全部逐位吻合
 * （{@code base_3d_noise} 0/1560 不同，{@code max|Δ|=0.00000}）。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 主世界 base_3d_noise 等于按原版 evr/evf 手工复刻的链（7 个采样点全中）；</li>
 *   <li>★ 且<b>不等于</b> {@code LegacyRandomSource(worldSeed)} 的旧错值；</li>
 *   <li>★ 三维度生成器都建完之后主世界仍正确（守住那条初始化顺序陷阱）；</li>
 *   <li>★ 下界/末地仍走 legacy 链（标志不能被钉死成 false）；</li>
 *   <li>★ 由 {@code sloped_cheese} 按 JSON 公式反推的 base_3d_noise 精确等于 0
 *       —— 证明 density 链只差这一个加数，其余项无误差。</li>
 * </ol>
 *
 *红测：把 {@code BlendedNoiseAsDF.noise()} 改回读全局
 * {@code DensityFunction.NoiseHolder.useLegacyRandomSource()} → 当前<b>不会</b>打挂
 * （因为急切初始化已经抢在标志被改写之前完成）。
 * 真正的红测在 {@code TestCaveDensityParity}：把 {@code DfJsonDiffDiag} 的
 * {@code setUseLegacyRandomSource(false)} 挪回new Generator 之后，
 * 则参照侧重新走 legacy 链、base_3d_noise 立刻变回 0/1560 之外的大量偏差。
 */
public final class TestBase3dNoiseSeed {

    private static final long SEED = 1234567L;
    private static final String OW_KEY = "minecraft:overworld/base_3d_noise";

    /** 旧实现的错值（LegacyRandomSource 链）与正确值，均为实测全精度值。 */
    private static final double WRONG_AT_1_68_0 = -0.018591;
    private static final double RIGHT_AT_1_68_0 = 0.28472266782893473902049663593061268329620361328125;

    private static final int[][] PTS = {
        {1, 68, 0}, {1, 40, 0}, {64, 70, 64}, {-120, 80, -120},
        {-200, 75, -200}, {0, -60, 0}, {300, 120, -450}
    };

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#46 base_3d_noise(old_blended_noise) 种子链维度隔离");

        // ── 复刻 WorldManager 的真实构造顺序：主世界 → 下界 → 末地 ──
        DensityFunction.NoiseHolder.setWorldSeed(SEED, 0L);
        DensityFunction.NoiseHolder.setUseLegacyRandomSource(false);
        DensityRouterChunkGenerator ow = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        DensityRouterChunkGenerator nether = new DensityRouterChunkGenerator(SEED, DimensionType.THE_NETHER);
        DensityRouterChunkGenerator end = new DensityRouterChunkGenerator(SEED, DimensionType.THE_END);

        Map<String, DensityFunction> map = ow.getDensityMap();
        DensityFunction owB3 = map.get(OW_KEY);
        boolean flagNowLegacy = DensityFunction.NoiseHolder.useLegacyRandomSource();

        BlendedNoise expectOw = vanillaTerrainBlendedNoise(0.25, 0.125, 80.0, 160.0, 8.0);
        BlendedNoise wrongLegacy = new BlendedNoise(new LegacyRandomSource(SEED), 0.25, 0.125, 80.0, 160.0, 8.0);

        // ── 1 / 2. 关键坐标：等于原版链、不等于旧错值 ───────────────────
        double v0 = at(owB3, 1, 68, 0);
        double want0 = expectOw.compute(1, 68, 0);
        double wrong0 = wrongLegacy.compute(1, 68, 0);
        h.expect("★ 主世界 base_3d_noise@(1,68,0) 与原版链逐位一致 (实测 " + f(v0)
                + "，期望 " + f(want0) + "；旧实现错值 " + f(wrong0) + ")",
            near(v0, want0));
        h.expect("★ 且**不等于** LegacyRandomSource 旧错值 " + f(WRONG_AT_1_68_0)
                + "（若相等说明又被全局标志污染）", !near(v0, wrong0));

        // ── 3. 全部采样点 ──────────────────────────────────────────────
        int bad = 0, hitWrong = 0;
        StringBuilder detail = new StringBuilder();
        for (int[] p : PTS) {
            double got = at(owB3, p[0], p[1], p[2]);
            if (!near(got, expectOw.compute(p[0], p[1], p[2]))) {
                bad++;
                detail.append(String.format(" (%d,%d,%d: %.6f≠%.6f)", p[0], p[1], p[2], got,
                    expectOw.compute(p[0], p[1], p[2])));
            }
            if (near(got, wrongLegacy.compute(p[0], p[1], p[2]))) hitWrong++;
        }
        h.expect("★ " + PTS.length + " 个采样点全部与原版链一致" + (bad == 0 ? "" : "，偏差:" + detail),
            bad == 0);
        h.expect("★ 无采样点落在 Legacy 旧错值上（命中 " + hitWrong + "/" + PTS.length + "）",
            hitWrong == 0);

        // ── 4. 旧 bug 的触发条件：三维度都建完后再求值 ──────────────────
        h.expect("★ 三维度生成器都建完后主世界仍正确（此时全局 legacy 标志=" + flagNowLegacy
                + "，旧实现在此被污染）", near(at(owB3, 1, 68, 0), RIGHT_AT_1_68_0));

        // ── 5. 下界/末地必须仍是 legacy 链 ─────────────────────────────
        double nv = at(nether.getDensityMap().get("minecraft:nether/base_3d_noise"), 1, 40, 0);
        double wantNv = new BlendedNoise(new LegacyRandomSource(SEED), 0.25, 0.375, 80.0, 60.0, 8.0)
            .compute(1, 40, 0);
        h.expect("★ 下界 base_3d_noise 仍走 LegacyRandomSource 链", near(nv, wantNv));

        double ev = at(end.getDensityMap().get("minecraft:end/base_3d_noise"), 1, 40, 0);
        double wantEv = new BlendedNoise(new LegacyRandomSource(SEED), 0.25, 0.25, 80.0, 160.0, 4.0)
            .compute(1, 40, 0);
        h.expect("★ 末地 base_3d_noise 仍走 LegacyRandomSource 链", near(ev, wantEv));

        // ── 6. 由 sloped_cheese 反推base_3d_noise ──────────────────────
        // JSON: sloped_cheese = add(mul(4, quarter_negative(mul(timesFactor, factor))), base_3d_noise)
        //   timesFactor   = add(depth, mul(jaggedness, half_negative(noise(jagged))))
        //   quarter_negative(v) = v < 0 ? v*0.25 : v     ← 只有负值才缩放
        // 主世界 jaggedness 的 spline 全为 0 => timesFactor == depth。
        DensityFunction sc = map.get("minecraft:overworld/sloped_cheese");
        DensityFunction depth = map.get("minecraft:overworld/depth");
        DensityFunction factor = map.get("minecraft:overworld/factor");
        double scV = at(sc, 1, 68, 0);
        double tdf = at(depth, 1, 68, 0) * at(factor, 1, 68, 0);
        double qNeg = tdf < 0.0 ? tdf * 0.25 : tdf;
        double implied = scV - 4.0 * qNeg;
        h.expect("★ 由 sloped_cheese 反推的 base_3d_noise 与直接求值精确相等（差 "
                + (implied - v0) + "）—— 证明 density 链只差这一个加数，其余项零误差",
            near(implied - v0, 0.0));

        // ── 7. ★ 诊断口径守卫：JSON 参照侧与生产必须同链 ────────────────
        // 这才是 #46 真正的红测点。DfJsonDiffDiag 曾把
        // setUseLegacyRandomSource(false) 写在 new Generator 之后，
        // 全局标志已被 WorldManager 静态块改成 true，
        // 参照侧因此走 legacy 链、报出假 DIFF。这里复刻那个错误顺序，
        // 证明它确实会产生 -0.018591 这个假值，而正确顺序不会。
        double wrongOrderRef = refSideWithFlagSetAfterGenerator();
        double rightOrderRef = refSideWithFlagSetBeforeGenerator();
        h.expect("★ 参照侧在**正确顺序**下与生产一致（差 "
                + (rightOrderRef - v0) + "）", near(rightOrderRef, v0));
        h.expect("★ 参照侧在**错误顺序**下确实会取到 legacy 链的假值 "
                + f(wrongOrderRef) + "（这正是 #46 那次假 DIFF 的来源）",
            near(wrongOrderRef, wrong0));

        System.out.println("  [诊断] 修复后全局 legacy 标志仍会被 END 置 true，但惰性求值已与它无关");
        System.out.println("  [诊断] base_3d@(1,68,0): 正确=" + f(want0) + "  旧错=" + f(wrong0));
    }

    /** 原版链：{@code Xoroshiro(upgradeSeedTo128bit(seed)).forkPositional().fromHashOf("minecraft:terrain")}。
     *  {@code forkPositional} 对应 {@code evr.e()}（连调两次 nextLong），
     *  {@code fromHashOf} 对应 {@code evr.a.a(String)}：md5 后 xor factory 的 seedLo/seedHi，
     *  <b>不</b>再做 mixStafford13。 */
    private static BlendedNoise vanillaTerrainBlendedNoise(double xz, double ys, double xzf,
double yf, double smear) {
        RandomSupport.Seed128bit up = RandomSupport.upgradeSeedTo128bit(SEED);
        RandomSource r = new XoroshiroRandomSource(up).forkPositional().fromHashOf("minecraft:terrain");
        return new BlendedNoise(r, xz, ys, xzf, yf, smear);
    }

    /**
     * 复刻 {@code DfJsonDiffDiag.old_blended_noise} 的求值逻辑
     * （tmp-truth/tools/vanilla-src/eve.java:77-83 对应的原版 wrapNew）。
     *
     * @param flagBefore true=先设标志再建生成器（正确）；false=建完再设（DfJsonDiffDiag 的旧写法）
     */
    private static double refSideWithFlagSetBeforeGenerator() {
        DensityFunction.NoiseHolder.setWorldSeed(SEED, 0L);
        DensityFunction.NoiseHolder.setUseLegacyRandomSource(false);
        new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);   // 正确：标志已就位
        return jsonSideBase3d();
    }

    private static double refSideWithFlagSetAfterGenerator() {
        // 复刻 dfd.log 的真实条件。DfJsonDiffDiag.main()只调了 setWorldSeed + new Generator，
        // 从未设置 legacy 标志；而那个 new Generator 内部会调用
        // WorldManager.getIoExecutor()，触发 WorldManager 静态块按
        // overworld->nether->end 重建三个生成器，全局标志被 END 留在 true。
        // （FarmHarness 早已初始化过 WorldManager，所以这里显式模拟那三步，
        //   否则静态块不会重跑，条件就不可复现了。）
        DensityFunction.NoiseHolder.setWorldSeed(SEED, 0L);
        DensityFunction.NoiseHolder.setUseLegacyRandomSource(false);
        new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        new DensityRouterChunkGenerator(SEED, DimensionType.THE_NETHER);  // 静态块做的第二件事
        new DensityRouterChunkGenerator(SEED, DimensionType.THE_END);     // 静态块做的第三件事：标志留成 true
        return jsonSideBase3d();
    }

    private static double jsonSideBase3d() {
        RandomSource r = DensityFunction.NoiseHolder.useLegacyRandomSource()
            ? new LegacyRandomSource(DensityFunction.NoiseHolder.worldSeed())
            : DensityFunction.NoiseHolder.sharedFactory().fromHashOf("minecraft:terrain");
        return new BlendedNoise(r, 0.25, 0.125, 80.0, 160.0, 8.0).compute(1, 68, 0);
    }

    private static double at(DensityFunction df, int x, int y, int z) {
        return df.compute(new DensityFunction.SinglePointContext(x, y, z));
    }

    private static boolean near(double a, double b) { return Math.abs(a - b) < 1e-12; }

    private static String f(double d) { return String.format("%.6f", d); }
}
