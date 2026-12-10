package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/**
 * 区块生成死循环看门狗。
 *
 * <p>背景：`TruthBlockTally` / `MagmaCount` / `BiomeParityDiag(主世界)` 在
 * `gen.generate(cx,cz)` 循环里会卡死 300s+，而 `RealisticProfile` / `measureLogVolume`
 * 用同样的调用却不卡。怀疑**某组坐标触发死循环**（可能是 P0：会卡住服务器主线程）。
 *
 * <p>做法：每个区块在**独立守护线程**里生成，主线程 `join(timeout)`；
 * 超时就打印该线程的完整栈并退出，从而抓到确切坐标与卡住的函数。
 */
public final class GenWatchdog {

    public static void main(String[] args) throws Exception {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        int r = args.length > 1 ? Integer.parseInt(args[1]) : 8;
        long timeoutMs = args.length > 2 ? Long.parseLong(args[2]) : 3000L;

        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);

        int done = 0;
        for (int cx = -r; cx <= r; cx++) {
            for (int cz = -r; cz <= r; cz++) {
                final int fx = cx, fz = cz;
                final Throwable[] err = new Throwable[1];
                Thread t = new Thread(() -> {
                    try { gen.generate(fx, fz); } catch (Throwable e) { err[0] = e; }
                }, "gen-" + fx + "-" + fz);
                t.setDaemon(true);
                t.start();
                t.join(timeoutMs);
                if (t.isAlive()) {
                    System.out.println("!!! HUNG at chunk (" + fx + "," + fz + ")");
                    for (StackTraceElement e : t.getStackTrace()) {
                        System.out.println("    at " + e);
                    }
                    return;
                }
                if (err[0] != null) {
                    System.out.println("EXCEPTION at (" + fx + "," + fz + "): " + err[0]);
                    err[0].printStackTrace(System.out);
                }
                done++;
            }
        }
        System.out.println("OK: " + done + " 个区块全部在 " + timeoutMs + "ms 内完成");
        System.out.flush();
        System.exit(0);   // 同 GenOne：不 exit 会被误判为"卡死"
    }
}
