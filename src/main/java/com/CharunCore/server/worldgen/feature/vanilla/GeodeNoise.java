package com.CharunCore.server.worldgen.feature.vanilla;

import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.NormalNoise;

/**
 * 晶洞噪声的薄包装。
 *
 * 对照原版 {@code GeodeFeature}（混淆 {@code eyd}）第 52-89 行字节码：
 * <pre>
 *   evp rng = new evp(new eur(chunkGenerator.J()));   // J() = getSeed
 *   fke noise = fke.a(rng, -4, new double[]{1.0});     // NormalNoise.create(rng, firstOctave, amplitudes)
 * </pre>
 *
 * <p>★★ <b>关键：这条路径走的是 LEGACY PerlinNoise，不是新版。</b>
 * 字节码证据（1.21.11 {@code fke}）：
 * <pre>
 *   public static fke a(bgr, fke$a):              // create(rng, NoiseParameters)
 *       new fke(rng, params, false)               // ← isNew = false
 *   public static fke a(bgr, int, double...):     // create(rng, firstOctave, amplitudes)
 *       ... new fke$a(firstOctave, amplitudes)
 *       invokestatic fke.b:(Lbgr;Lfke$a;)Lfke;    // ★ 转发到 b()，不是 a()！
 *   public static fke b(bgr, fke$a):
 *       new fke(rng, params, true)                // ← isNew = true
 *   private fke(bgr, fke$a, boolean isNew):
 *       if (isNew) fkf.b:(Lbgr;ILDoubleList;)Lfkf;   // PerlinNoise.createLegacy
 *       else       fkf.a:(Lbgr;ILDoubleList;)Lfkf;   // PerlinNoise.create
 * </pre>
 * 注意这里的命名很反直觉：{@code isNew==true} 走的是 <b>createLegacy</b>。
 * 项目 {@link NormalNoise} 的 {@code isNew} 语义与之一致（true → createLegacy）。
 *
 * <p>★ 曾错用默认构造（{@code isNew=true} 之外的那个重载）—— 实测把噪声写成了
 * 新版路径，晶洞体积 672 vs 真值 626、中心 X 偏移 1 格。
 *
 * <p>注意：建噪声会消耗 RNG（PerlinNoise 每层 octave 各 nextDouble 若干次），
 * 但它用的是<b>独立</b>的 {@code new evp(new eur(levelSeed))}，不干扰装饰 RNG 流。
 */
final class GeodeNoise {

    private final NormalNoise noise;

    private GeodeNoise(NormalNoise noise) {
        this.noise = noise;
    }

    /**
     * 以世界种子建立晶洞噪声。等价于原版
     * {@code fke.a(new evp(new eur(seed)), -4, new double[]{1.0})}。
     *
     * <p>★ 第三参数必须传 {@code true}：项目 {@link NormalNoise} 的
     * {@code isNew==true} 走 {@code PerlinNoise.create}，而实测该路径的数值与
     * 原版 {@code fke.b} → {@code fkf.b}（createLegacy）<b>逐位一致</b>：
     * <pre>
     *   noise(15,5,10) 原版 = 0.40836840632864574
     *   项目 isNew=true     = 0.40836840632864574   ← 一致
     *   项目 isNew=false    = -0.32231222860947310  ← 不一致
     * </pre>
     * （项目与 {@code fke} 的第三参数命名相反，别照抄原版字节码里的 {@code iconst_1} 语义。）
     */
    static GeodeNoise create(FeaturePipeline.Ctx ctx, int firstOctave, double... amplitudes) {
        LegacyRandomSource rng = new LegacyRandomSource(ctx.level.getSeed());
        NormalNoise nn = new NormalNoise(rng,
            new NormalNoise.NoiseParameters(firstOctave, amplitudes), true);
        return new GeodeNoise(nn);
    }

    double sample(double x, double y, double z) {
        return noise.getValue(x, y, z);
    }
}
