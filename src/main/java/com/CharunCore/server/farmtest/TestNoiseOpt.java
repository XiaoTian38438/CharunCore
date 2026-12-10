package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.gen.ImprovedNoise;
import com.CharunCore.server.world.gen.Mth;
import com.CharunCore.server.world.gen.NoiseParameters;
import com.CharunCore.server.world.gen.NormalNoise;
import com.CharunCore.server.world.gen.PerlinNoise;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.density.DensityFunction;

import java.lang.reflect.Field;

/**
 * 【P1-14 性能】`PerlinNoise` 两处优化的**差分等价性**验证。
 *
 * <ol>
 *   <li>{@code wrap()} 加了恒等快路径（{@code |v| < 2²⁴} 直接返回）——</li>
 *   <li>{@code getValue()} 把"非零振幅 octave"压成紧凑数组，系数预计算——</li>
 * </ol>
 * 两者都必须是**逐位等价**的重构，不能有任何数值漂移。这里用
 * "把旧实现原样写一遍 + 逐坐标对比 doubleToLongBits"来证明。
 */
public final class TestNoiseOpt {

    /** 旧实现的 wrap（未加快路径）。 */
    private static double wrapOld(double v) {
        return v - Mth.lfloor(v / 33554432.0 + 0.5) * 33554432.0;
    }

    /** 旧实现的 PerlinNoise.getValue（逐层 null 判断 + 现场递推系数）。 */
    private static double perlinOld(ImprovedNoise[] levels, double[] amplitudes,
                                    double lowestIn, double lowestVal,
                                    double x, double y, double z) {
        double result = 0.0;
        double inputFactor = lowestIn;
        double valueFactor = lowestVal;
        for (int b = 0; b < levels.length; b++) {
            ImprovedNoise noise = levels[b];
            if (noise != null) {
                double v = noise.noise(
                        wrapOld(x * inputFactor),
                        wrapOld(y * inputFactor),
                        wrapOld(z * inputFactor),
                        0.0, 0.0);
                result += amplitudes[b] * v * valueFactor;
            }
            inputFactor *= 2.0;
            valueFactor /= 2.0;
        }
        return result;
    }

    public static void run() {
        try {
            run0();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void run0() throws Exception {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);

        // ── A wrap：快路径 vs 旧公式（含 2²⁴ 边界）──
        long wrapCmp = 0, wrapBad = 0;
        double[] fixed = {0.0, 0.5, -0.5, 16777215.999, 16777216.0, 16777217.0,
                -16777215.999, -16777216.0, -16777217.0, 33554432.0, -33554432.0,
                1e9, -1e9, 5e8, -5e8};
        for (double v : fixed) {
            wrapCmp++;
            if (Double.doubleToLongBits(PerlinNoise.wrap(v))
                    != Double.doubleToLongBits(wrapOld(v))) wrapBad++;
        }
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < 200_000; i++) {
            double v = (r.nextDouble() * 2.0 - 1.0) * 6.0e7;
            wrapCmp++;
            if (Double.doubleToLongBits(PerlinNoise.wrap(v))
                    != Double.doubleToLongBits(wrapOld(v))) wrapBad++;
        }
        h.expect("★A wrap 快路径 vs 旧公式 比对 " + wrapCmp + " 条，不一致 " + wrapBad
                + "（应 > 200000 且 0）", wrapCmp > 200_000 && wrapBad == 0);

        // ── B PerlinNoise.getValue：紧凑数组 vs 旧循环 ──
        Field fLevels = PerlinNoise.class.getDeclaredField("noiseLevels");
        Field fAmps = PerlinNoise.class.getDeclaredField("amplitudes");
        Field fLowIn = PerlinNoise.class.getDeclaredField("lowestFreqInputFactor");
        Field fLowVal = PerlinNoise.class.getDeclaredField("lowestFreqValueFactor");
        fLevels.setAccessible(true);
        fAmps.setAccessible(true);
        fLowIn.setAccessible(true);
        fLowVal.setAccessible(true);

        String[] names = {"minecraft:temperature", "minecraft:vegetation",
                "minecraft:continentalness", "minecraft:erosion", "minecraft:ridge",
                "minecraft:offset", "minecraft:surface", "minecraft:cave_cheese"};
        long cmp = 0, bad = 0;
        int nonEmpty = 0;
        StringBuilder firstBad = new StringBuilder();
        for (String nm : names) {
            NormalNoise.NoiseParameters np = NoiseParameters.get(nm);
            if (np == null) continue;
            NormalNoise nn = new NormalNoise(
                    DensityFunction.NoiseHolder.sharedFactory().fromHashOf(nm), np);
            Field fFirst = NormalNoise.class.getDeclaredField("first");
            fFirst.setAccessible(true);
            PerlinNoise pn = (PerlinNoise) fFirst.get(nn);
            ImprovedNoise[] levels = (ImprovedNoise[]) fLevels.get(pn);
            double[] amps = (double[]) fAmps.get(pn);
            double lowIn = fLowIn.getDouble(pn);
            double lowVal = fLowVal.getDouble(pn);
            int nz = 0;
            for (ImprovedNoise n : levels) if (n != null) nz++;
            if (nz < levels.length) nonEmpty++;

            for (int i = 0; i < 3000; i++) {
                double x = (r.nextDouble() * 2 - 1) * 4000.0;
                double y = (r.nextDouble() * 2 - 1) * 400.0;
                double z = (r.nextDouble() * 2 - 1) * 4000.0;
                double a = pn.getValue(x, y, z);
                double b = perlinOld(levels, amps, lowIn, lowVal, x, y, z);
                cmp++;
                if (Double.doubleToLongBits(a) != Double.doubleToLongBits(b)) {
                    bad++;
                    if (firstBad.length() == 0) {
                        firstBad.append(nm).append(" @").append(x).append(',').append(y)
                                .append(',').append(z).append(" 新=").append(a).append(" 旧=").append(b);
                    }
                }
            }
        }
        h.expect("★B PerlinNoise 逐位比对 " + cmp + " 条，不一致 " + bad
                + "（应 > 20000 且 0）", cmp > 20_000 && bad == 0);
        h.expect("★C 覆盖到「含零振幅层」的噪声 " + nonEmpty + " 个（应 ≥ 4，否则压缩路径没被走到）",
                nonEmpty >= 4);
        if (firstBad.length() > 0) System.out.println("[首个不一致] " + firstBad);

        h.report("P1-14 噪声热路径重构");
    }

    private TestNoiseOpt() { }
}
