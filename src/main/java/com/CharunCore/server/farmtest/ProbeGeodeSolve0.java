package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 17：装饰点 = 区块最小角（+0，已由 SectionPos.origin() 字节码定案）时，
 * 反解「rarity 通过 + origin 落在真值盒附近」的 (chunk, idx)。
 */
public final class ProbeGeodeSolve0 {
    static final long SEED = 1234567L;
    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        int maxIdx = args.length > 0 ? Integer.parseInt(args[0]) : 64;
        int box = args.length > 1 ? Integer.parseInt(args[1]) : 12;
        // 真值盒 X[14..24] Z[9..20] ⇒ 球心≈(19,10,14)；origin 可在球心 ±(半径) 内。
        int TX = 19, TZ = 14;
        System.out.println("=== +0 模式：rarity 通过 且 origin 在真值盒 ±" + box + " 内 (idx 0.." + maxIdx + ") ===");
        int hits = 0;
        for (int cz = 0; cz <= 3; cz++) {
            for (int cx = 0; cx <= 3; cx++) {
                int ox0 = cx*16, oz0 = cz*16;
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, ox0, oz0);
                for (int idx = 0; idx < maxIdx; idx++) {
                    WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                    r.setFeatureSeed(deco, idx, 2);
                    if (!(r.nextFloat() < 1.0F/24.0F)) continue;
                    int dx = r.nextInt(16), dz = r.nextInt(16);
                    int ox = ox0+dx, oz = oz0+dz;
                    if (Math.abs(ox-TX)<=box && Math.abs(oz-TZ)<=box) {
                        System.out.printf("  ★ 区块(%d,%d) idx=%d ->(%3d,%3d) Δ=(%+d,%+d)%n",
                            cx, cz, idx, ox, oz, ox-TX, oz-TZ);
                        hits++;
                    }
                }
            }
        }
        System.out.println("命中 = " + hits);
        System.out.flush();
        System.exit(0);
    }
    private ProbeGeodeSolve0() {}
}
