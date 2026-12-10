package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.biome.Climate;
import com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource;
import com.CharunCore.server.worldgen.density.DensityFunction;
import com.CharunCore.server.worldgen.density.NoiseRouter;

/**
 * 【性能 P1-14】群系气候采样成本探针。
 *
 * <p>JFR 采样显示 {@code generateBase} 的 **72.8%** 落在
 * {@code MultiNoiseBiomeSource.getBiome} → {@code Climate.Sampler.sample}。
 * 本工具把 6 个气候参数**逐个**计时，定位到底是哪个参数贵，
 * 并给出每次采样与每个参数的 ns 成本（不做断言，纯度量）。
 *
 * <p>用法: {@code ClimateCostProbe [样本数=200000]}
 */
public final class ClimateCostProbe {

    public static void main(String[] args) throws Exception {
        BlockStateHelper.init();
        BlockManager.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 200_000;

        DensityRouterChunkGenerator gen =
                new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        java.lang.reflect.Field fBio = DensityRouterChunkGenerator.class
                .getDeclaredField("biomeSource");
        fBio.setAccessible(true);
        MultiNoiseBiomeSource src = (MultiNoiseBiomeSource) fBio.get(gen);
        java.lang.reflect.Field fRouter = DensityRouterChunkGenerator.class
                .getDeclaredField("router");
        fRouter.setAccessible(true);
        NoiseRouter router = (NoiseRouter) fRouter.get(gen);

        Climate.Sampler sampler = src.createSampler(router);

        // 预生成坐标（quart 空间，覆盖真实世界范围），避免计时循环里做运算
        int[] qx = new int[n], qy = new int[n], qz = new int[n];
        java.util.Random r = new java.util.Random(42);
        for (int i = 0; i < n; i++) {
            qx[i] = r.nextInt(2048) - 1024;
            qy[i] = r.nextInt(96) - 24;
            qz[i] = r.nextInt(2048) - 1024;
        }

        DensityFunction[] params = {
            router.temperature(), router.vegetation(), router.continents(),
            router.erosion(), router.depth(), router.ridges()
        };
        String[] names = {"temperature", "vegetation", "continents", "erosion", "depth", "ridges"};

        // 预热
        for (int rep = 0; rep < 3; rep++) {
            for (int i = 0; i < n; i++) {
                DensityFunction.SinglePointContext c = new DensityFunction.SinglePointContext(
                        qx[i] << 2, qy[i] << 2, qz[i] << 2);
                for (DensityFunction p : params) p.compute(c);
                sampler.sample(qx[i], qy[i], qz[i]);
            }
        }

        System.out.printf("样本 %,d，预热 3 轮%n%n", n);

        // ① 整次采样
        long best = Long.MAX_VALUE;
        long sink = 0;
        for (int rep = 0; rep < 3; rep++) {
            long t0 = System.nanoTime();
            // ★ 结果必须被消费：`TargetPoint` 是 record，逃逸分析会把整条计算当死代码消掉
            for (int i = 0; i < n; i++) sink += sampler.sample(qx[i], qy[i], qz[i]).hashCode();
            best = Math.min(best, System.nanoTime() - t0);
        }
        System.out.println("[探针] 消费校验 sink=" + sink);
        double perSample = best / (double) n;
        System.out.printf("Climate.Sampler.sample  %8.1f ns/次  (%d 次/区块 → %.2f ms/区块)%n",
                perSample, 1536, perSample * 1536 / 1e6);

        // ② 逐参数
        System.out.println("\n逐参数（各参数单独计时，ns/次）:");
        double sum = 0;
        for (int k = 0; k < params.length; k++) {
            DensityFunction p = params[k];
            long b = Long.MAX_VALUE;
            for (int rep = 0; rep < 3; rep++) {
                long t0 = System.nanoTime();
                for (int i = 0; i < n; i++) {
                    p.compute(new DensityFunction.SinglePointContext(
                            qx[i] << 2, qy[i] << 2, qz[i] << 2));
                }
                b = Math.min(b, System.nanoTime() - t0);
            }
            double v = b / (double) n;
            sum += v;
            System.out.printf("  %-14s %8.1f  %s%n", names[k], v, p.getClass().getSimpleName());
        }
        System.out.printf("  %-14s %8.1f  (合计，含 context 分配开销)%n", "SUM", sum);

        // ③ 群系查找（RTree）
        long b3 = Long.MAX_VALUE;
        for (int rep = 0; rep < 3; rep++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) {
                src.getBiome(sampler.sample(qx[i], qy[i], qz[i]));
            }
            b3 = Math.min(b3, System.nanoTime() - t0);
        }
        System.out.printf("%n采样+群系查找  %8.1f ns/次%n", b3 / (double) n);
    }

    private ClimateCostProbe() { }
}
