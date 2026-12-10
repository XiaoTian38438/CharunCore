package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.biome.Climate;
import com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource;
import com.CharunCore.server.worldgen.density.NoiseRouter;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;

/**
 * #115 诊断：我方**气候六元组** vs 原版 jar 逐点对比。
 *
 * <p>真值：`block/vanilla_climate_at.txt`（`tmp-truth/harness/VanillaClimateAt2.java` 导出，
 * 走 `RandomState` ⇒ 噪声已实例化，值是真的）。格式
 * `qx qy qz temperature humidity continentalness erosion depth weirdness`（quantize 后的 long）。
 *
 * <p>为什么要逐点比：参数表（7593 条）已证明与原版完全一致，群系填充的 y 约定也已与
 * `ChunkAccess.fillBiomesFromNoise` 字节码核对一致 —— 那么群系差异只能来自**六元组取值**。
 *
 * <p>用法：{@code ProbeClimateDiff}
 */
public final class ProbeClimateDiff {

    private static final String[] NAMES = {"temperature", "humidity", "continentalness", "erosion", "depth", "weirdness"};

    public static void main(String[] args) {
        File f = resolveTruth();
        if (f == null) { System.out.println("block/vanilla_climate_at.txt 缺失"); return; }

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        NoiseRouter router;
        try {
            Field fr = DensityRouterChunkGenerator.class.getDeclaredField("router");
            fr.setAccessible(true);
            router = (NoiseRouter) fr.get(gen);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        Climate.Sampler sampler = new MultiNoiseBiomeSource().createSampler(router);

        long[] maxAbs = new long[6];
        double[] sumAbs = new double[6];
        long[] exact = new long[6];
        long n = 0;
        int shown = 0;

        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] p = line.split("\\s+");
                if (p.length < 9) continue;
                int qx = Integer.parseInt(p[0]);
                int qy = Integer.parseInt(p[1]);
                int qz = Integer.parseInt(p[2]);
                long[] tv = new long[6];
                for (int i = 0; i < 6; i++) tv[i] = Long.parseLong(p[3 + i]);

                Climate.TargetPoint tp = sampler.sample(qx, qy, qz);
                long[] ov = {tp.temperature(), tp.humidity(), tp.continentalness(),
                             tp.erosion(), tp.depth(), tp.weirdness()};
                n++;
                StringBuilder bad = null;
                for (int i = 0; i < 6; i++) {
                    long d = Math.abs(tv[i] - ov[i]);
                    if (d == 0) exact[i]++;
                    if (d > maxAbs[i]) maxAbs[i] = d;
                    sumAbs[i] += d;
                    if (d > 0) {
                        if (bad == null) bad = new StringBuilder();
                        bad.append(String.format(" %s: 真值=%d 我方=%d (差 %d)", NAMES[i], tv[i], ov[i], d));
                    }
                }
                if (bad != null && shown++ < 10) {
                    System.out.println("  (" + qx + "," + qy + "," + qz + ")" + bad);
                }
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        System.out.println("=== 气候六元组对比（" + n + " 个点）===");
        System.out.printf("  %-16s %10s %10s %10s%n", "参数", "完全一致", "平均|差|", "最大|差|");
        for (int i = 0; i < 6; i++) {
            System.out.printf("  %-16s %9.2f%% %10.1f %10d%n", NAMES[i],
                n == 0 ? 0.0 : 100.0 * exact[i] / n, n == 0 ? 0.0 : sumAbs[i] / n, maxAbs[i]);
        }
        System.out.flush();
        System.exit(0);
    }

    private static File resolveTruth() {
        for (String c : new String[]{"block/vanilla_climate_at.txt", "../block/vanilla_climate_at.txt",
                "C:/Users/tian_/Desktop/CharunCore/block/vanilla_climate_at.txt"}) {
            File f = new File(c);
            if (f.isFile()) return f;
        }
        return null;
    }

    private ProbeClimateDiff() {}
}
