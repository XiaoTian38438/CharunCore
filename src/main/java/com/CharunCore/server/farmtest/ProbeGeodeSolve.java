package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 15：在 (chunk, idx) 全空间里「同时」满足 rarity 通过 + origin 接近真值 的解。
 *
 * <p>真值盒 X[14..24] Y[4..17] Z[9..20] ⇒ origin 应在 (14..16, 5..8, 9..11) 附近
 * （晶洞扫描 min/max_gen_offset=±16，但噪声球实际半径 ~8）。
 *
 * <p>如果「按原版 rarity=nextFloat()<1/24」在整个 idx∈0..255 都找不到解，
 * 说明 rarity 判据本身（或 step/idx）仍然不对。
 */
public final class ProbeGeodeSolve {
    static final long SEED = 1234567L;
    static final int TX = 15, TZ = 10;   // 目标 origin（盒中心 - 偏移）

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        int step = 2;
        int maxIdx = args.length > 0 ? Integer.parseInt(args[0]) : 256;
        int box = args.length > 1 ? Integer.parseInt(args[1]) : 8;
        System.out.println("=== (chunk,idx) 搜索：rarity 通过 且 origin 落在 ±" + box + " 内 ===");
        int found = 0;
        for (int cz = 0; cz <= 3; cz++) {
            for (int cx = 0; cx <= 3; cx++) {
                int dcx = cx*16+8, dcz = cz*16+8;
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, dcx, dcz);
                for (int idx = 0; idx < maxIdx; idx++) {
                    WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                    r.setFeatureSeed(deco, idx, step);
                    boolean pass = r.nextFloat() < 1.0F/24.0F;
                    if (!pass) continue;
                    int dx = r.nextInt(16), dz = r.nextInt(16);
                    int ox = dcx + dx, oz = dcz + dz;
                    if (Math.abs(ox-TX) <= box && Math.abs(oz-TZ) <= box) {
                        System.out.printf("  ★ 区块(%d,%d) idx=%d ->(%3d,%3d)%n", cx, cz, idx, ox, oz);
                        found++;
                    }
                }
            }
        }
        System.out.println("命中 = " + found);
        System.out.flush();
        System.exit(0);
    }
    private ProbeGeodeSolve() {}
}
