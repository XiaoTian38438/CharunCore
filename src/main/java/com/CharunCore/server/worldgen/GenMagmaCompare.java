package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/** 用**当前代码**重新生成 [lo,hi)² 区块并统计 magma/lava（与真值同区域对比）。 */
public final class GenMagmaCompare {
    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        int lo = args.length > 0 ? Integer.parseInt(args[0]) : 0;
        int hi = args.length > 1 ? Integer.parseInt(args[1]) : 16;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        long magma = 0, lava = 0, chunks = 0;
        java.util.TreeMap<Integer, long[]> byBand = new java.util.TreeMap<>();
        for (int cx = lo; cx < hi; cx++) {
            for (int cz = lo; cz < hi; cz++) {
                var c = gen.generate(cx, cz);
                if (c == null) continue;
                chunks++;
                for (int y = -64; y < 200; y++) {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            String n = BlockStateHelper.getName(c.getBlock(x, y, z));
                            if (n == null) continue;
                            boolean m = n.equals("magma_block");
                            boolean l = n.startsWith("lava");
                            if (!m && !l) continue;
                            if (m) magma++; else lava++;
                            long[] arr = byBand.computeIfAbsent(y >> 4 << 4, k -> new long[2]);
                            if (m) arr[0]++; else arr[1]++;
                        }
                    }
                }
            }
        }
        System.out.println("生成区块数 = " + chunks);
        System.out.println("magma_block = " + magma + "  (" + String.format("%.2f", (double) magma / Math.max(1, chunks)) + "/区块)");
        System.out.println("lava        = " + lava + "  (" + String.format("%.1f", (double) lava / Math.max(1, chunks)) + "/区块)");
        System.out.println("y 分布:");
        byBand.forEach((y, v) -> {
            if (v[0] > 0 || v[1] > 0)
                System.out.println("  y " + y + ".." + (y + 15) + " : magma=" + v[0] + " lava=" + v[1]);
        });
        System.out.flush();
        System.exit(0);
    }
}
