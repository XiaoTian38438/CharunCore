package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/**
 * 【性能优化 B 诊断】量化 3×3 邻域 base 地形的重复生成。
 *
 * <p>{@code generate(cx,cz)} 会为窗口内 3×3 的所有区块补 {@code generateBase()}。
 * 若同一区块在"作为中心"与"作为邻居"两种身份下被重复计算, 总 base 调用次数
 * 会明显超过实际区块数。
 *
 * <p>对比三种访问次序:
 * <ol>
 *   <li>线性(GenProfile 口径): (0..N, 100) —— 邻居区块永远不当中心</li>
 *   <li>网格(真实世界加载): N×N 逐行 —— 邻居区块随后会当中心</li>
 *   <li>热态重访: 同一批区块再跑一遍(测缓存命中率)</li>
 * </ol>
 */
public final class BaseGenDiag {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = 1234567L;
        int n = Integer.parseInt(args.length > 0 ? args[0] : "24");

        System.out.println("== 场景1: 线性访问 " + n + " 区块 (0.." + (n - 1) + ", z=100) ==");
        run("linear", seed, n, false);

        System.out.println();
        System.out.println("== 场景2: 网格访问 " + n + "×" + n + " 区块 ==");
        run("grid", seed, n, false);

        System.out.println();
        System.out.println("== 场景3: 网格热态重访(第二轮, 全额缓存) ==");
        run("grid-revisit", seed, n, true);

        System.exit(0);
    }

    private static void run(String tag, long seed, int n, boolean revisit) {
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        DensityRouterChunkGenerator.countBase = true;
        DensityRouterChunkGenerator.resetBaseCounters();

        java.util.List<int[]> order = new java.util.ArrayList<>();
        if (tag.startsWith("linear")) {
            for (int i = 0; i < n; i++) order.add(new int[]{i, 100});
        } else {
            for (int x = 0; x < n; x++)
                for (int z = 0; z < n; z++) order.add(new int[]{x, z});
        }

        // 第一轮(冷)
        long t0 = System.nanoTime();
        for (int[] c : order) gen.generate(c[0], c[1]);
        long t1 = System.nanoTime();
        long coldCalls = DensityRouterChunkGenerator.baseCalls.get();

        // 可选第二轮(热)
        long hotCalls = 0;
        if (revisit) {
            DensityRouterChunkGenerator.resetBaseCounters();
            long t2 = System.nanoTime();
            for (int[] c : order) gen.generate(c[0], c[1]);
            long t3 = System.nanoTime();
            hotCalls = DensityRouterChunkGenerator.baseCalls.get();
            System.out.printf("  第一轮(冷): %,d base调用 / %d 区块 = %.2f 次/区块   %.1f ms/区块%n",
                coldCalls, order.size(), coldCalls / (double) order.size(),
                (t1 - t0) / 1e6 / order.size());
            System.out.printf("  第二轮(热): %,d base调用 / %d 区块 = %.2f 次/区块   %.1f ms/区块%n",
                hotCalls, order.size(), hotCalls / (double) order.size(),
                (t3 - t2) / 1e6 / order.size());
        } else {
            System.out.printf("  %,d base调用 / %d 区块 = %.2f 次/区块   %.1f ms/区块%n",
                coldCalls, order.size(), coldCalls / (double) order.size(),
                (t1 - t0) / 1e6 / order.size());
        }
        DensityRouterChunkGenerator.countBase = false;
    }
}
