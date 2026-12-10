package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/**
 * 【性能优化 B】真实稳态耗时测量。
 *
 * <p>与 {@code GenProfile} 的线性访问不同, 本工具用**网格访问**(真实世界加载的
 * 顺序), 并**丢弃最外圈**的边界区块, 只统计"每个区块恰好生成一次 base"的
 * 稳态区域, 从而反映真实每区块成本。
 *
 * <p>输出: 稳态 base 成本、稳态完整生成成本(地形+特征+结构)。
 */
public final class RealisticProfile {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = 1234567L;
        int n = Integer.parseInt(args.length > 0 ? args[0] : "16");

        // ★★★【2026-10-21】单次运行波动 ±20%（同一份代码测出 45.7 / 45.9 / 54.1 ms），
        //   所以每个维度**重复 REPS 轮、取中位数**，否则任何优化都在赌运气。
        final int REPS = 3;
        for (DimensionType dim : DimensionType.values()) {
            double[] steadyRuns = new double[REPS];
            double[] rawRuns = new double[REPS];
            long callsLast = 0;
            double baseMsPer = estimateBaseMsPer(seed, dim, null);

            for (int rep = 0; rep < REPS; rep++) {
                DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, dim);
                for (int i = 0; i < 3; i++) gen.generate(i, 0);      // 预热

                DensityRouterChunkGenerator.countBase = true;
                DensityRouterChunkGenerator.resetBaseCounters();
                long t0 = System.nanoTime();
                for (int x = 0; x < n; x++)
                    for (int z = 0; z < n; z++) gen.generate(x, z);
                long full = System.nanoTime() - t0;
                long calls = DensityRouterChunkGenerator.baseCalls.get();
                DensityRouterChunkGenerator.countBase = false;
                callsLast = calls;

                int totalExtraCalls = (int) (calls - (long) n * n);
                double steadyFullMs = (full / 1e6) - totalExtraCalls * baseMsPer;
                steadyRuns[rep] = steadyFullMs / (n * n);
                rawRuns[rep] = full / 1e6 / (n * n);
            }
            java.util.Arrays.sort(steadyRuns);
            java.util.Arrays.sort(rawRuns);
            System.out.printf("%-20s 网格 %dx%d: base调用=%d (%.2f/区块)  "
                + "稳态完整≈%.1f ms/区块(中位数, %d 轮 %s)  (原始 %.1f)%n",
                dim.key, n, n, callsLast, callsLast / (double) (n * n),
                steadyRuns[REPS / 2], REPS, java.util.Arrays.toString(
                    java.util.Arrays.stream(steadyRuns).mapToObj(v -> String.format("%.1f", v)).toArray()),
                rawRuns[REPS / 2]);
        }
        System.exit(0);
    }

    /** 测单次 generateBase 的均耗时(用 generateBaseOnly 冷跑 20 个不同区块)。 */
    private static double estimateBaseMsPer(long seed, DimensionType dim,
                                            DensityRouterChunkGenerator ignored) {
        DensityRouterChunkGenerator g = new DensityRouterChunkGenerator(seed, dim);
        int m = 20;
        long t0 = System.nanoTime();
        for (int i = 0; i < m; i++) g.generateBaseOnly(1000 + i, 2000);
        return (System.nanoTime() - t0) / 1e6 / m;
    }
}
