package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 15：列出「区块(0,0)」下 idx 0..63 的 rarity/in_square 结果，
 * 与真值 bbox 中心 (19,10,14) 对照（origin ≈ 中心 − 5）。
 *
 * <p>同时打印 **不进 FeatureSorter** 的朴素假设：
 * {@code decoSeed = setDecorationSeed(seed, cx*16, cz*16)} 与
 * {@code setDecorationSeed(seed, cx*16+8, cz*16+8)} 两种。
 */
public final class ProbeGeodeChunk00 {

    static final long SEED = 1234567L;

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        System.out.println("=== 区块(0,0) 的 idx -> origin 表（真值 origin 应≈(14..16, 5..7, 9..11)）===");
        for (String mode : new String[]{"M8", "C0"}) {
            System.out.println("--- 模式 " + mode + " ---");
            int dx0 = mode.equals("M8") ? 8 : 0;
            int dz0 = mode.equals("M8") ? 8 : 0;
            for (int idx = 0; idx < 64; idx++) {
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, dx0, dz0);
                WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                r.setFeatureSeed(deco, idx, 2);
                boolean pass = r.nextFloat() < 1.0F / 24.0F;
                int ox = r.nextInt(16), oz = r.nextInt(16);
                int y = -58 + r.nextInt(89);
                if (pass) {
                    System.out.printf("  idx=%-3d PASS origin=(%d,%d,y=%d)%n", idx, dx0 + ox, dz0 + oz, y);
                }
            }
        }
        System.out.println();
        System.out.println("★ 真值 bbox X[14..24] Y[4..17] Z[9..20] → origin≈(14..16, 4..7, 9..11)");
        System.out.flush();
        System.exit(0);
    }

    private ProbeGeodeChunk00() {}
}
