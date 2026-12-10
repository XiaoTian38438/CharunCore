package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/**
 * 【性能优化 A】JFR 热点采样用持续负载。
 *
 * <p>目的: 给 {@code jdk.ExecutionSample} 提供一个**长时间、稳态、代表真实世界加载**的
 * 采样窗口, 以便用 JFR 定位单次 base 地形生成的 ~51ms 热点。
 *
 * <p>与 {@link RealisticProfile} 的区别:
 * <ul>
 *   <li>不是测一次就退出, 而是**反复重跑不同坐标的网格**, 累计几十秒, 让采样器收够样本;</li>
 *   <li>每轮换一段 (offsetX, offsetZ), 避免只命中同一批区块, 覆盖更多地形类型;</li>
 *   <li>预热充分(单态调用点早已被 JIT 编译), 采样到的是真实热路径, 不是解释器。</li>
 * </ul>
 *
 * <p>用法: {@code java -XX:StartFlightRecording=... HotspotBench [持续时间秒=45] [网格=20]}
 */
public final class HotspotBench {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();

        int seconds = args.length > 0 ? Integer.parseInt(args[0]) : 45;
        int n = args.length > 1 ? Integer.parseInt(args[1]) : 20;
        long seed = 1234567L;

        DimensionType dim = DimensionType.OVERWORLD;
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, dim);

        // 预热: 让 JIT 把热路径全部编译到 C2, 确保采样的是稳态代码。
        System.out.println("[HotspotBench] 预热中...");
        long warmStart = System.nanoTime();
        for (int i = 0; i < 6; i++) {
            for (int x = 0; x < n; x++)
                for (int z = 0; z < n; z++) gen.generate(x, z);
            gen.purgeChunkCache(gen.chunkCacheKeys());   // 每轮清缓存, 否则跨轮线性增长直至 OOM
        }
        System.out.printf("[HotspotBench] 预热完成 %.1f ms (%d 区块)%n",
            (System.nanoTime() - warmStart) / 1e6, 6 * n * n);

        // 采样主体: 反复跑不同 offset 的网格, 直到累计达到目标时长。
        com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.CALLS.set(0);
        com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.MISSES.set(0);
        com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.BASE_MISSES.set(0);
        com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.CALLS.set(0);
        com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.MISSES.set(0);
        com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.BASE_MISSES.set(0);
        long deadline = System.nanoTime() + seconds * 1_000_000_000L;
        long rounds = 0;
        long chunks = 0;
        long t0 = System.nanoTime();
        while (System.nanoTime() < deadline) {
            int offX = (int) (rounds * 37 % 4096);
            int offZ = (int) (rounds * 91 % 4096);
            for (int x = 0; x < n; x++)
                for (int z = 0; z < n; z++) gen.generate(offX + x, offZ + z);
            gen.purgeChunkCache(gen.chunkCacheKeys());   // 同上: 保持内存有界
            chunks += (long) n * n;
            rounds++;
        }
        long elapsed = System.nanoTime() - t0;

        System.out.printf("[诊断] 其中 generateBase 内未命中 %,d 次 => 每区块 %.1f%n",
            com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.BASE_MISSES.get(),
            com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.BASE_MISSES.get() / (double) chunks);
        System.out.printf("[诊断] 其中 generateBase 内未命中 %,d 次 => 每区块 %.1f%n",
            com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.BASE_MISSES.get(),
            com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.BASE_MISSES.get() / (double) chunks);
        System.out.printf("[诊断] getBiome 调用 %,d 次，未命中 %,d 次；本次共 %,d 区块 => 每区块 调用 %.1f / 未命中 %.1f%n",
            com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.CALLS.get(),
            com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.MISSES.get(),
            chunks,
            com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.CALLS.get() / (double) chunks,
            com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.MISSES.get() / (double) chunks);
        System.out.printf("[HotspotBench] 采样结束: %d 轮, %,d 区块, %.1f s, %.2f ms/区块%n",
            rounds, chunks, elapsed / 1e9, elapsed / 1e6 / chunks);
        System.exit(0);
    }
}
