package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/** 最小：只生成一个区块并打印耗时（排查"generate 卡死"）。 */
public final class GenOne {
    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        int cx = args.length > 0 ? Integer.parseInt(args[0]) : 0;
        int cz = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        long t0 = System.nanoTime();
        var c = gen.generate(cx, cz);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("generate(" + cx + "," + cz + ") = " + ms + "ms, chunk=" + (c != null));
        if (c != null) {
            long t1 = System.nanoTime();
            int n = 0;
            for (int y = -64; y < 200; y++)
                for (int x = 0; x < 16; x++)
                    for (int z = 0; z < 16; z++)
                        if (c.getBlock(x, y, z) != 0) n++;
            System.out.println("  非空气 = " + n + "，扫描耗时 " + (System.nanoTime() - t1) / 1_000_000 + "ms");
        }
        // ★ 必须显式退出：`WorldManager` 有后台线程池（IO/调度），不 shutdown 时 JVM 不会退出，
        //   诊断工具会被 timeout 杀掉 —— 看起来像"生成卡死"，实际早就跑完了。
        System.out.flush();
        System.exit(0);
    }
}
