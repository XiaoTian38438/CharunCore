package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/** 逐项对照原版 VanillaRng 输出：decoration seed + feature 前几次 draw。 */
public final class ProbeRngCalib3 {
    public static void main(String[] args) {
        long SEED = 1234567L;
        for (int cz = 0; cz <= 2; cz++) {
            for (int cx = 0; cx <= 2; cx++) {
                int dcx = cx*16, dcz = cz*16;
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, dcx, dcz);
                w.setFeatureSeed(deco, 3, 2);
                float f = w.nextFloat();
                int dx = w.nextInt(16), dz = w.nextInt(16);
                System.out.printf("chunk(%d,%d) deco=%d  float=%.6f pass=%s sq=(%d,%d)%n",
                    cx, cz, deco, f, (f < 1f/24f), dcx+dx, dcz+dz);
            }
        }
        System.out.flush();
        System.exit(0);
    }
    private ProbeRngCalib3() {}
}
