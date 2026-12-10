package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 16：装饰中心 +8 模式下，列出 4x4 区块内 **所有** rarity 通过的 (idx, origin)。
 *
 * <p>目的：确认「真值晶洞位置」是否在某个 idx 的真实通过点上。
 * 真值盒 X[14..24] Y[4..17] Z[9..20] ⇒ origin 应≈(15,10)。
 */
public final class ProbeGeodeAllPass {
    static final long SEED = 1234567L;
    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        int step = 2;
        int maxIdx = args.length > 0 ? Integer.parseInt(args[0]) : 64;
        System.out.println("=== +8 模式：所有 rarity 通过的 (chunk,idx)->origin (idx 0.." + maxIdx + ") ===");
        for (int cz = 0; cz <= 3; cz++) {
            for (int cx = 0; cx <= 3; cx++) {
                int dcx = cx*16+8, dcz = cz*16+8;
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, dcx, dcz);
                for (int idx = 0; idx < maxIdx; idx++) {
                    WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                    r.setFeatureSeed(deco, idx, step);
                    if (!(r.nextFloat() < 1.0F/24.0F)) continue;
                    int dx = r.nextInt(16), dz = r.nextInt(16);
                    System.out.printf("  区块(%d,%d) idx=%d ->(%3d,%3d)%n", cx, cz, idx, dcx+dx, dcz+dz);
                }
            }
        }
        System.out.flush();
        System.exit(0);
    }
    private ProbeGeodeAllPass() {}
}
