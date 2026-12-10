package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/** 区块生成耗时分解: 地形 vs 特征 vs 结构。 */
public final class GenProfile {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = 1234567L;
        int n = 24;
        for (DimensionType dim : DimensionType.values()) {
            DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, dim);
            // 预热
            for (int i = 0; i < 3; i++) gen.generate(i, 0);


            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) gen.generateBaseOnly(i, 100);
            long tBase = System.nanoTime() - t0;

            // 特征-only(禁结构)
            com.CharunCore.server.worldgen.structure2.StructureManager2.DISABLED = true;
            DensityRouterChunkGenerator gen3 = new DensityRouterChunkGenerator(seed, dim);
            t0 = System.nanoTime();
            for (int i = 0; i < n; i++) gen3.generate(i, 100);
            long tFeat = System.nanoTime() - t0;
            com.CharunCore.server.worldgen.structure2.StructureManager2.DISABLED = false;

            DensityRouterChunkGenerator gen2 = new DensityRouterChunkGenerator(seed, dim);
            DensityRouterChunkGenerator.setProfiling(true);
            t0 = System.nanoTime();
            for (int i = 0; i < n; i++) gen2.generate(i, 100);
            long tFull = System.nanoTime() - t0;

            System.out.printf("%-10s 地形 %6.1f | +特征 %6.1f | +特征+结构 %6.1f ms/区块   (特征 %6.1f, 结构 %6.1f)%n",
                dim.key, tBase / 1e6 / n, tFeat / 1e6 / n, tFull / 1e6 / n,
                (tFeat - tBase) / 1e6 / n, (tFull - tFeat) / 1e6 / n);
        }
        System.exit(0);
    }
}
