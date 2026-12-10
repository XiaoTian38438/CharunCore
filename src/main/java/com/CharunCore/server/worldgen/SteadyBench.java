package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/**
 * 【性能】干净的稳态基准：**先等要塞环带预热线程跑完**，再测纯生成吞吐。
 *
 * <p>与 {@link RealisticProfile} / {@link HotspotBench} 的区别：后两者在**构造后立刻**开始生成，
 * 与后台的环带预热线程争抢 CPU（预热约 4~5 s），把稳态数字抬高。本工具先 sleep 等预热结束，
 * 每轮 purge 区块缓存保持内存有界，从而给出可复现的 ms/区块。
 *
 * <p>用法: {@code SteadyBench [网格=16] [轮数=3]}
 */
public final class SteadyBench {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 16;
        int rounds = args.length > 1 ? Integer.parseInt(args[1]) : 3;
        long seed = 1234567L;

        for (DimensionType dim : DimensionType.values()) {
            DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, dim);
            // 等后台环带预热线程结束，避免其争抢 CPU 污染稳态测量
            try { Thread.sleep(9000); } catch (InterruptedException ignored) {}

            // JIT 预热（不计入）
            for (int x = 0; x < n; x++)
                for (int z = 0; z < n; z++) gen.generate(x, z);
            gen.purgeChunkCache(gen.chunkCacheKeys());

            double best = Double.MAX_VALUE, sum = 0;
            for (int r = 0; r < rounds; r++) {
                int offX = 3000 + r * 53;
                int offZ = 3000 + r * 97;
                long t0 = System.nanoTime();
                for (int x = 0; x < n; x++)
                    for (int z = 0; z < n; z++) gen.generate(offX + x, offZ + z);
                double msPer = (System.nanoTime() - t0) / 1e6 / ((double) n * n);
                best = Math.min(best, msPer);
                sum += msPer;
                gen.purgeChunkCache(gen.chunkCacheKeys());
            }
            System.out.printf("%-20s 网格 %dx%d x%d轮: 最优 %.1f ms/区块  平均 %.1f ms/区块%n",
                dim.key, n, n, rounds, best, sum / rounds);
        }
        System.exit(0);
    }
}
