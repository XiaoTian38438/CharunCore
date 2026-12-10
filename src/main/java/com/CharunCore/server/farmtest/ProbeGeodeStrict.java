package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 16：对真值晶洞 origin（bbox 中心 (19,10,14) 反推 origin≈(14,5,9)，
 * 允许 origin∈[13..17]×[3..8]×[8..12]）做**严格**反解：
 * 在 (区块, idx, 排序约定, y 绘制位置) 多种组合下，找唯一能同时满足
 * rarity PASS / origin 落在窗口 / y 落在 [4..7] 的组合。
 */
public final class ProbeGeodeStrict {

    static final long SEED = 1234567L;
    static final int OX0 = 13, OX1 = 17, OY0 = 3, OY1 = 8, OZ0 = 8, OZ1 = 12;

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        System.out.println("=== 严格反解（origin∈X[" + OX0 + ".." + OX1 + "] Y[" + OY0 + ".." + OY1
            + "] Z[" + OZ0 + ".." + OZ1 + "]）===");
        int n = 0;
        for (int mode = 0; mode < 2; mode++) {           // 0 = +8, 1 = +0
            for (int cz = -1; cz <= 2; cz++) {
                for (int cx = -1; cx <= 2; cx++) {
                    int bx = (cx << 4) + (mode == 0 ? 8 : 0);
                    int bz = (cz << 4) + (mode == 0 ? 8 : 0);
                    for (int idx = 0; idx < 2048; idx++) {
                        WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                        long deco = w.setDecorationSeed(SEED, bx, bz);
                        WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                        r.setFeatureSeed(deco, idx, 2);
                        if (!(r.nextFloat() < 1.0F / 24.0F)) continue;
                        int ox = bx + r.nextInt(16);
                        int oz = bz + r.nextInt(16);
                        int oy = -58 + r.nextInt(89);
                        if (ox >= OX0 && ox <= OX1 && oz >= OZ0 && oz <= OZ1) {
                            System.out.printf("  模式%s 区块(%d,%d) idx=%-4d origin=(%d,%d) y=%d  %s%n",
                                mode == 0 ? "+8" : "+0", cx, cz, idx, ox, oz, oy,
                                (oy >= OY0 && oy <= OY1) ? "★ y也命中" : "");
                            n++;
                        }
                    }
                }
            }
        }
        System.out.println("命中 " + n + " 个");
        System.out.flush();
        System.exit(0);
    }

    private ProbeGeodeStrict() {}
}
