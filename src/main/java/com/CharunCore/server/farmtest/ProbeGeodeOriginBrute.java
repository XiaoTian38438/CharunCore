package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 9：用「+8 中块坐标」公式穷举 (区块, idx)，找出真值晶洞
 * (中心 (19,10,13)) 对应的组合。
 *
 * <p>判据：origin 落在中心 ±0..6 的窗口内（分布点在 origin..origin+6）。
 */
public final class ProbeGeodeOriginBrute {

    static final long SEED = 1234567L;
    static final int TX = 19, TZ = 13;

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        System.out.println("=== 穷举 (区块, idx) 反解真值晶洞 origin（pos=(cx*16+8,·,cz*16+8)）===");
        int hits = 0;
        for (int cz = 0; cz <= 3; cz++) {
            for (int cx = 0; cx <= 3; cx++) {
                int decoX = (cx << 4) + 8;
                int decoZ = (cz << 4) + 8;
                for (int idx = 0; idx < 128; idx++) {
                    WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                    long deco = w.setDecorationSeed(SEED, decoX, decoZ);
                    WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                    r.setFeatureSeed(deco, idx, 2);
                    if (!(r.nextFloat() < 1.0F / 24.0F)) continue;
                    int dx = r.nextInt(16);
                    int dz = r.nextInt(16);
                    int x = decoX + dx, z = decoZ + dz;
                    // origin..origin+6 覆盖真值中心
                    if (x >= TX - 6 && x <= TX && z >= TZ - 6 && z <= TZ) {
                        System.out.printf("★ 区块(%d,%d) idx=%-3d origin=(%d,%d)  Δ=(%d,%d)%n",
                            cx, cz, idx, x, z, x - TX, z - TZ);
                        hits++;
                    }
                }
            }
        }
        System.out.println("命中 " + hits + " 个");
        System.out.flush();
        System.exit(0);
    }

    private ProbeGeodeOriginBrute() {}
}
