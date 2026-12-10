package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.NormalNoise;

/**
 * 对照原版 fke（NormalNoise）的晶洞噪声值。
 * 原版建法：fke.a(new evp(new eur(1234567)), -4, {1.0})
 *   → fke.b → new fke(rng, params, true) → PerlinNoise.createLegacy
 * 项目 isNew=false 才是 createLegacy。
 */
public final class ProbeGeodeNoiseCmp {

    public static void main(String[] args) {
        long SEED = 1234567L;
        for (boolean isNew : new boolean[]{false, true}) {
            LegacyRandomSource rng = new LegacyRandomSource(SEED);
            NormalNoise nn = new NormalNoise(rng, new NormalNoise.NoiseParameters(-4, new double[]{1.0}), isNew);
            System.out.println("=== project isNew=" + isNew + "  maxValue=" + nn.maxValue() + " ===");
            int ox = 15, oy = 5, oz = 10;
            int[][] ds = {{0,0,0},{5,4,4},{-5,-4,-4},{0,0,4},{4,0,0},{0,4,0},{8,8,8},{2,-3,7}};
            for (int[] d : ds) {
                double v = nn.getValue(ox + d[0], oy + d[1], oz + d[2]);
                System.out.printf("  noise(%d,%d,%d) = %.17f   (*0.05 = %.17f)%n",
                    ox + d[0], oy + d[1], oz + d[2], v, v * 0.05);
            }
        }
        System.exit(0);
    }

    private ProbeGeodeNoiseCmp() {}
}
