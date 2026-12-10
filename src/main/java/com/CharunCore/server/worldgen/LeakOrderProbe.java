package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.density.functions.EndIslandDensityFunction;

/**
 * 【修复 #2 验证】复现 WorldManager 的真实构造顺序 (OW → Nether → End),
 * 然后生成主世界区块, 统计 EndIslandDensityFunction 的调用量。
 *
 * <p>修复前: End 生成器最后构造, 其 lambda 顶掉了静态 resolver →
 * 主世界要塞搜索走末地噪声路由 → endIslands 在主世界被大量调用 (泄漏)。
 * 修复后: resolver 按维度隔离, 主世界只用自己的 sampler → 应为 0。
 */
public final class LeakOrderProbe {
    private static void sleepMs(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    public static void main(String[] args) throws Exception {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;

        EndIslandDensityFunction.COUNT = true;

        // 1) 按 WorldManager 顺序构造三个维度生成器
        EndIslandDensityFunction.CALLS.set(0);
        DensityRouterChunkGenerator ow = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        DensityRouterChunkGenerator ne = new DensityRouterChunkGenerator(seed, DimensionType.THE_NETHER);
        DensityRouterChunkGenerator en = new DensityRouterChunkGenerator(seed, DimensionType.THE_END);
        sleepMs(9000);  // 等主世界环带预热线程跑完
        long afterConstruct = EndIslandDensityFunction.CALLS.get();

        // 2) 稳态生成主世界区块
        EndIslandDensityFunction.CALLS.set(0);
        int n = 6;
        long t0 = System.nanoTime();
        for (int x = 0; x < n; x++)
            for (int z = 0; z < n; z++) ow.generate(7000 + x, 7000 + z);
        long dt = System.nanoTime() - t0;
        long steady = EndIslandDensityFunction.CALLS.get();

        EndIslandDensityFunction.COUNT = false;

        System.out.printf("[LeakOrder] 构造+预热(含三维度): %,d 次%n", afterConstruct);
        System.out.printf("[LeakOrder] 稳态主世界 %d 区块: %,d 次 (%.2f/区块)  %.1f ms%n",
            n * n, steady, steady / (double) (n * n), dt / 1e6);
        System.out.println(steady == 0 && afterConstruct == 0
            ? "结论: [已修复] 构造预热与稳态生成均为 0 次 endIslands —— 维度隔离生效。"
            : "结论: [仍泄漏] 构造预热 " + afterConstruct + " 次 / 稳态 " + steady + " 次 endIslands。");

        System.exit(0);
    }
}
