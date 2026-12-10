package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 21：紧目标反解——找 origin ∈ (14±2, ?, 9±2) 的 (chunk, idx)。
 * 依据：真值团 #2 质量中心 (19,10,14)，晶洞偏移均值 ≈ +5 ⇒ origin ≈ (14,5,9)。
 * 同时打印该点的 y 与 full origin。
 */
public final class ProbeGeodeTight {
    static final long SEED = 1234567L;
    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        int N = 16, maxIdx = 512;
        int TX = 14, TZ = 9, R = 3;
        System.out.println("=== 紧目标反解 origin≈("+TX+","+TZ+")±"+R+" (N="+N+", idx<"+maxIdx+") ===");
        int hits = 0;
        for (int cz = 0; cz < N; cz++) {
            for (int cx = 0; cx < N; cx++) {
                int ox0 = cx*16, oz0 = cz*16;
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, ox0, oz0);
                for (int idx = 0; idx < maxIdx; idx++) {
                    WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                    r.setFeatureSeed(deco, idx, 2);
                    if (!(r.nextFloat() < 1.0F/24.0F)) continue;
                    int dx = r.nextInt(16), dz = r.nextInt(16);
                    int oy = -58 + r.nextInt(89);
                    int ox = ox0+dx, oz = oz0+dz;
                    if (Math.abs(ox-TX)<=R && Math.abs(oz-TZ)<=R) {
                        System.out.printf("  ★ 区块(%d,%d) idx=%-3d origin=(%d,%d,%d)%n", cx, cz, idx, ox, oy, oz);
                        hits++;
                    }
                }
            }
        }
        System.out.println("命中=" + hits);
        System.out.flush();
        System.exit(0);
    }
    private ProbeGeodeTight() {}
}
