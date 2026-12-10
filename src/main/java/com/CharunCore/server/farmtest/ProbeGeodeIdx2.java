package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/** 固定 idx=2（候选真值索引），扫描 8x8 全部通过的区块及 y/origin。 */
public final class ProbeGeodeIdx2 {
    static final long SEED = 1234567L;
    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        int idx = args.length>0?Integer.parseInt(args[0]):2;
        int N = 16;
        System.out.println("=== idx="+idx+" 在 "+N+"x"+N+" 上 rarity 通过的区块 ===");
        for (int cz = 0; cz < N; cz++) {
            for (int cx = 0; cx < N; cx++) {
                int ox0 = cx*16, oz0 = cz*16;
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, ox0, oz0);
                w.setFeatureSeed(deco, idx, 2);
                float f = w.nextFloat();
                if (!(f < 1f/24f)) continue;
                int dx = w.nextInt(16), dz = w.nextInt(16);
                int oy = -58 + w.nextInt(89);
                System.out.printf("  区块(%d,%d) origin=(%3d,%3d,%3d)%n", cx, cz, ox0+dx, oy, oz0+dz);
            }
        }
        System.out.flush();
        System.exit(0);
    }
    private ProbeGeodeIdx2() {}
}
