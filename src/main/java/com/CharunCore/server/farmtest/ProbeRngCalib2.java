package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/** 项目侧 Xoroshiro / WorldgenRandom 校准。 */
public final class ProbeRngCalib2 {
    public static void main(String[] args) {
        XoroshiroRandomSource r = new XoroshiroRandomSource(0L);
        System.out.println("proj Xoroshiro(0).nextLong#1 = " + r.nextLong());
        XoroshiroRandomSource r2 = new XoroshiroRandomSource(0L);
        r2.setSeed(1234567L);
        System.out.println("proj Xoroshiro.setSeed(1234567).nextLong#1 = " + r2.nextLong());
        WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
        System.out.println("proj setDecorationSeed(1234567,16,0) = " + w.setDecorationSeed(1234567L, 16, 0));
        System.out.println("   期望(原版) = 5567917284169643383");
        System.out.flush();
        System.exit(0);
    }
    private ProbeRngCalib2() {}
}
