package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 20：真值 3 个晶洞的 origin 反解（+0 模式，idx 全扫）。
 * 真值团:
 *   #1 X[117..127] Y[-6..14] Z[75..93]   中心(122,4,84)
 *   #2 X[14..24]   Y[4..17]  Z[9..20]    中心(19,10,14)
 *   #3 X[125..127] Y[-46..-28] Z[50..63] 中心(126,-37,56)（被 128 边界截断，实际更大）
 */
public final class ProbeGeodeMatch3 {
    static final long SEED = 1234567L;
    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        int N = 8, maxIdx = 128;
        int[][] targets = {{122,4,84},{19,10,14},{126,-37,56}};
        System.out.println("=== +0 模式：所有 rarity 通过点 (idx<"+maxIdx+") 与其最近真值团 ===");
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
                    int ox = ox0+dx, oz = oz0+dz;
                    for (int[] t : targets) {
                        if (Math.abs(ox-t[0])<=10 && Math.abs(oz-t[2])<=10)
                            System.out.printf("  区块(%d,%d) idx=%-3d ->(%3d,%3d) ~真值(%d,%d,%d)%n",
                                cx, cz, idx, ox, oz, t[0], t[1], t[2]);
                    }
                }
            }
        }
        System.out.println();
        System.out.println("=== 固定 idx=3，看 8x8 内通过的区块 ===");
        for (int cz = 0; cz < N; cz++) {
            for (int cx = 0; cx < N; cx++) {
                int ox0 = cx*16, oz0 = cz*16;
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, ox0, oz0);
                WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                r.setFeatureSeed(deco, 3, 2);
                if (!(r.nextFloat() < 1.0F/24.0F)) continue;
                int dx = r.nextInt(16), dz = r.nextInt(16);
                System.out.printf("  区块(%d,%d) idx=3 ->(%3d,%3d)%n", cx, cz, ox0+dx, oz0+dz);
            }
        }
        System.out.flush();
        System.exit(0);
    }
    private ProbeGeodeMatch3() {}
}
