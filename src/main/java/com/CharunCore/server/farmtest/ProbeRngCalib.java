package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.world.gen.WorldgenRandom;

/** RNG 校准：打印 Xoroshiro(0).nextLong() 与 Legacy(0).nextInt()，与 Python 模拟对照。 */
public final class ProbeRngCalib {
    public static void main(String[] args) {
        XoroshiroRandomSource x = new XoroshiroRandomSource(0L);
        System.out.println("Xoroshiro(0) nextLong #1 = " + x.nextLong());
        System.out.println("Xoroshiro(0) nextLong #2 = " + x.nextLong());
        System.out.println("Xoroshiro(0) nextInt  #3 = " + x.nextInt());

        XoroshiroRandomSource x2 = new XoroshiroRandomSource(1234567L);
        System.out.println("Xoroshiro(1234567) nextLong #1 = " + x2.nextLong());

        // setDecorationSeed(1234567, 8, 8)
        WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
        long d = w.setDecorationSeed(1234567L, 8, 8);
        System.out.println("setDecorationSeed(1234567, 8, 8) = " + d);

        WorldgenRandom w2 = new WorldgenRandom(new XoroshiroRandomSource(0L));
        long d2 = w2.setDecorationSeed(1234567L, 0, 0);
        System.out.println("setDecorationSeed(1234567, 0, 0) = " + d2);

        // setFeatureSeed(d, 3, 2) -> 第一个 nextFloat
        WorldgenRandom w3 = new WorldgenRandom(new XoroshiroRandomSource(0L));
        w3.setFeatureSeed(d, 3, 2);
        System.out.println("after setFeatureSeed(deco8,3,2): nextFloat=" + w3.nextFloat()
            + " nextInt(16)=" + w3.nextInt(16) + " nextInt(16)=" + w3.nextInt(16));

        System.out.flush();
        System.exit(0);
    }
    private ProbeRngCalib() {}
}
