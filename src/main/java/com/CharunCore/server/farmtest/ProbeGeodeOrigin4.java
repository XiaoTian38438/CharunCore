package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

/** 生成 4x4 区块，配合 -Dcharun.geodeDebug=1 观察管线 origin。 */
public final class ProbeGeodeOrigin4 {
    public static void main(String[] args) {
        BlockStateHelper.init();
        long seed = 1234567L;
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 4;
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        for (int cz = 0; cz < n; cz++) {
            for (int cx = 0; cx < n; cx++) {
                Chunk c = gen.generate(cx, cz);
            }
        }
        System.out.println("done " + n + "x" + n);
        System.out.flush();
        System.exit(0);
    }
    private ProbeGeodeOrigin4() {}
}
