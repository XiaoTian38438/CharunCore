package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;

import java.util.HashMap;
import java.util.Map;

/**
 * #46 续 18：**端到端重放**（真实 placed 链）。
 *
 * <p>对指定区块，按原版放置链调用 {@code FeaturePipeline.place("amethyst_geode", ...)}，
 * 种子 = setDecorationSeed(seed, chunkX*16, chunkZ*16) → setFeatureSeed(deco, idx, 2)，
 * 然后把生成的晶洞 bbox 与真值 X[14..24] Y[4..17] Z[9..20] 对比。
 *
 * <p>本探针同时是「几何正确性」与「idx 正确性」的联合验证。
 */
public final class ProbeGeodeReplay {
    static final long SEED = 1234567L;
    static final int TX0 = 14, TX1 = 24, TY0 = 4, TY1 = 17, TZ0 = 9, TZ1 = 20;

    public static void main(String[] args) {
        BlockStateHelper.init();
        int ccx = args.length > 0 ? Integer.parseInt(args[0]) : 1;
        int ccz = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        int maxIdx = args.length > 2 ? Integer.parseInt(args[2]) : 64;

        int[] mark = {
            BlockStateHelper.getDefault("smooth_basalt"),
            BlockStateHelper.getDefault("calcite"),
            BlockStateHelper.getDefault("amethyst_block"),
            BlockStateHelper.getDefault("budding_amethyst"),
        };

        int dcx = ccx << 4, dcz = ccz << 4;
        System.out.printf("=== 端到端重放 区块(%d,%d) 装饰点=(%d,%d) idx 0..%d ===%n",
            ccx, ccz, dcx, dcz, maxIdx);
        System.out.printf("真值 bbox X[%d..%d] Y[%d..%d] Z[%d..%d] 中心=(%d,%d,%d)%n%n",
            TX0, TX1, TY0, TY1, TZ0, TZ1, (TX0+TX1)/2, (TY0+TY1)/2, (TZ0+TZ1)/2);

        WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
        long deco = w.setDecorationSeed(SEED, dcx, dcz);

        for (int idx = 0; idx < maxIdx; idx++) {
            Map<Long, Chunk> win = new HashMap<>();
            for (int ax = -1; ax <= 1; ax++)
                for (int az = -1; az <= 1; az++)
                    win.put(key(ccx+ax, ccz+az), new Chunk(ccx+ax, ccz+az));
            WorldGenLevel lv = new WorldGenLevel(ccx, ccz, win, SEED, 63, -64, 384);

            WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
            r.setFeatureSeed(deco, idx, 2);
            boolean placed = FeaturePipeline.place("amethyst_geode", lv, dcx, dcz, r, (bx,bz)->1);
            if (!placed) continue;

            int[] bb = bbox(lv, mark);
            if (bb == null) continue;
            int cxm=(bb[0]+bb[1])/2, cym=(bb[2]+bb[3])/2, czm=(bb[4]+bb[5])/2;
            int dist = Math.abs(cxm-19)+Math.abs(cym-10)+Math.abs(czm-14);
            System.out.printf("  idx=%-3d bbox X[%d..%d] Y[%d..%d] Z[%d..%d] 中心=(%d,%d,%d) 距=%d%n",
                idx, bb[0], bb[1], bb[2], bb[3], bb[4], bb[5], cxm, cym, czm, dist);
        }
        System.out.flush();
        System.exit(0);
    }

    static int[] bbox(WorldGenLevel lv, int[] mark) {
        int x0=Integer.MAX_VALUE,x1=Integer.MIN_VALUE,y0=Integer.MAX_VALUE,y1=Integer.MIN_VALUE,
            z0=Integer.MAX_VALUE,z1=Integer.MIN_VALUE; boolean any=false;
        for (int y=-64;y<320;y++)
          for (int x=0;x<32;x++)
            for (int z=0;z<32;z++) {
                int st = lv.getBlock(x, y, z);
                for (int m : mark) if (st==m) { any=true;
                    if(x<x0)x0=x; if(x>x1)x1=x; if(y<y0)y0=y; if(y>y1)y1=y; if(z<z0)z0=z; if(z>z1)z1=z; }
            }
        return any ? new int[]{x0,x1,y0,y1,z0,z1} : null;
    }

    static long key(int x,int z){ return (((long)x)<<32)^(z&0xffffffffL); }

    private ProbeGeodeReplay() {}
}
