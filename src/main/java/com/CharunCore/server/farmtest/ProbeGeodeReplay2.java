package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.PlacementModifiers;

import java.util.HashMap;
import java.util.Map;

/**
 * #46 续 19：诊断版重放 —— 打印 rarity/in_square/height_range 各步的中间值，
 * 定位「为何 chunk(1,0) 全 idx 都没产出晶洞」。
 */
public final class ProbeGeodeReplay2 {
    static final long SEED = 1234567L;

    public static void main(String[] args) {
        BlockStateHelper.init();
        int ccx = 1, ccz = 0, maxIdx = 64;
        int dcx = ccx << 4, dcz = ccz << 4;

        WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
        long deco = w.setDecorationSeed(SEED, dcx, dcz);
        System.out.printf("区块(%d,%d) 装饰点=(%d,%d) deco=%d%n%n", ccx, ccz, dcx, dcz, deco);

        for (int idx = 0; idx < maxIdx; idx++) {
            WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
            r.setFeatureSeed(deco, idx, 2);
            float f = r.nextFloat();
            boolean pass = f < 1.0F/24.0F;
            int dx = r.nextInt(16), dz = r.nextInt(16);
            int oy = -58 + r.nextInt(89);
            System.out.printf("idx=%-3d nextFloat=%.6f pass=%-5s in_square=(%d,%d) y=%d%n",
                idx, f, pass, dcx+dx, dcz+dz, oy);

            if (!pass) continue;
            Map<Long, Chunk> win = new HashMap<>();
            for (int ax = -1; ax <= 1; ax++)
                for (int az = -1; az <= 1; az++)
                    win.put(key(ccx+ax, ccz+az), new Chunk(ccx+ax, ccz+az));
            WorldGenLevel lv = new WorldGenLevel(ccx, ccz, win, SEED, 63, -64, 384);
            WorldgenRandom r2 = new WorldgenRandom(new XoroshiroRandomSource(0L));
            r2.setFeatureSeed(deco, idx, 2);
            boolean placed = FeaturePipeline.place("amethyst_geode", lv, dcx, dcz, r2, (bx,bz)->1);
            System.out.printf("      -> placed=%s%n", placed);
        }
        System.out.flush();
        System.exit(0);
    }
    static long key(int x,int z){ return (((long)x)<<32)^(z&0xffffffffL); }
    private ProbeGeodeReplay2() {}
}
