package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.density.functions.EndIslandDensityFunction;

/**
 * 【性能优化 A 诊断】统计 {@code EndIslandDensityFunction.compute} 的调用量，
 * **区分「构造+环带预热」与「稳态区块生成」两个阶段**。
 *
 * <p>背景：该函数只应属于末地噪声路由器，但主世界生成器在构造时会启动
 * **要塞环带后台预热线程**，该线程的群系搜索会经由 climate sampler 走到它。
 * 因此关键在于分清：
 * <ul>
 *   <li>构造阶段的一次性开销（预热线程）—— 只发生一次，可与生成重叠；</li>
 *   <li>稳态生成时的持续开销 —— 若 &gt; 0 才是真正的每区块性能 bug。</li>
 * </ul>
 *
 * <p>实测（seed=1234567）：构造+预热 ≈ 38 万次；稳态生成 36 区块 = **0** 次。
 * 即该调用**不是**每区块开销，而是一次性启动成本。
 */
public final class EndLeakProbe {

    private static void sleepMs(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;

        EndIslandDensityFunction.COUNT = true;

        // 阶段 1：构造 + 环带后台预热（一次性）
        EndIslandDensityFunction.CALLS.set(0);
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        sleepMs(8000);   // 等预热线程跑完
        long construct = EndIslandDensityFunction.CALLS.get();

        // 阶段 2：稳态区块生成
        EndIslandDensityFunction.CALLS.set(0);
        int n = 6;
        long t0 = System.nanoTime();
        for (int x = 0; x < n; x++)
            for (int z = 0; z < n; z++) gen.generate(6000 + x, 6000 + z);
        long dt = System.nanoTime() - t0;
        long steady = EndIslandDensityFunction.CALLS.get();

        EndIslandDensityFunction.COUNT = false;

        System.out.printf("构造+环带预热(一次性): %,d 次%n", construct);
        System.out.printf("稳态生成 %d 区块: %,d 次 (%.2f/区块)  耗时 %.1f ms%n",
            n * n, steady, steady / (double) (n * n), dt / 1e6);
        System.out.println(steady == 0
            ? "结论: 稳态生成**不**调用 endIslands —— 非每区块开销, 仅为一次性启动成本。"
            : "结论: 稳态生成仍在调用 endIslands —— 存在每区块性能问题。");

        System.exit(0);
    }
}
