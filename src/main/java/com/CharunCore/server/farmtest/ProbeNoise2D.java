package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.ImprovedNoise;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.WorldgenRandom;

/**
 * 对拍 {@code Biome.BIOME_INFO_NOISE} 的 2D 采样。
 *
 * <p>真值来自原版 harness（{@code NoiseProbe}，反射 {@code dxo.e} 即
 * {@code Biome.BIOME_INFO_NOISE}，调用 {@code fkg.a(double,double,boolean)}）。
 */
public final class ProbeNoise2D {

    public static void main(String[] args) {
        double[][] pts = {
            {0.0, 0.0}, {0.2, 0.2}, {1.0, 1.0}, {3.5, -2.25}, {12.0, 7.0},
            {-4.0, 9.0}, {100.0, 50.0}, {0.5, 0.5}, {2.0, 3.0}, {-1.5, -1.5}
        };
        double[] truth = {
            0.0, 0.3789716250634572, 0.4648274367622214, -0.2561999215700237, 0.0,
            -0.36694277328178454, -0.23119622266967363, -0.3071565136272162,
            0.3667605910295448, -0.2716576645800442
        };
        ImprovedNoise n = new ImprovedNoise(
            new WorldgenRandom(new LegacyRandomSource(2345L)));
        int bad = 0;
        for (int i = 0; i < pts.length; i++) {
            double ours = n.noise2D(pts[i][0], pts[i][1]);
            double diff = Math.abs(ours - truth[i]);
            boolean ok = diff < 1e-9;
            if (!ok) bad++;
            System.out.printf("%s (%.1f,%.1f) ours=%.16f truth=%.16f diff=%.3e%n",
                ok ? "OK  " : "BAD ", pts[i][0], pts[i][1], ours, truth[i], diff);
        }
        System.out.println("不匹配点数 = " + bad + " / " + pts.length);
        // 范围自检：2D Perlin 的取值应落在 [-1,1]
        double min = 1, max = -1;
        for (int x = -300; x <= 300; x++) {
            for (int z = -300; z <= 300; z += 7) {
                double v = n.noise2D(x * 0.25, z * 0.25);
                if (v < min) min = v;
                if (v > max) max = v;
            }
        }
        System.out.printf("采样范围 [%.4f, %.4f]（应在 [-1,1]）%n", min, max);
        System.out.flush();
        System.exit(0);
    }

    private ProbeNoise2D() {}
}
