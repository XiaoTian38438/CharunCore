package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.worldgen.structure2.MineshaftPieces;
import com.CharunCore.server.worldgen.structure2.RandomSpreadStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureSet;

import java.util.List;

/**
 * 列出区域内全部矿井锚点的分件包围盒，用于检查「真值有、我方无」的区块
 * 是否被某个锚点的分件覆盖。
 */
public final class ProbeMineshaftAnchorsAll {

    public static void main(String[] args) {
        BlockStateHelper.init();
        long seed = 1234567L;
        int r = args.length > 0 ? Integer.parseInt(args[0]) : 32;

        StructureSet ms = StructureSet.get("mineshafts");
        RandomSpreadStructurePlacement p = ms.getPlacement();

        System.out.println("=== 矿井锚点分件包围盒（seed=" + seed + ", chunk ∈ [-" + r + ".." + (r - 1) + "]²） ===");
        int n = 0;
        for (int ax = -r; ax < r; ax++) {
            for (int az = -r; az < r; az++) {
                if (!p.isStructureChunk(seed, ax, az)) continue;
                WorldgenRandom rng = new WorldgenRandom(new LegacyRandomSource(0L));
                rng.setLargeFeatureSeed(seed, ax, az);
                List<MineshaftPieces.Piece> mp = MineshaftPieces.generate(rng, (ax << 4) + 2, (az << 4) + 2, false);
                int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
                int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
                for (MineshaftPieces.Piece pc : mp) {
                    minX = Math.min(minX, pc.box.minX); maxX = Math.max(maxX, pc.box.maxX);
                    minY = Math.min(minY, pc.box.minY); maxY = Math.max(maxY, pc.box.maxY);
                    minZ = Math.min(minZ, pc.box.minZ); maxZ = Math.max(maxZ, pc.box.maxZ);
                }
                System.out.printf("锚点(%3d,%3d) 件=%-4d 区块x[%d..%d] z[%d..%d]  X[%d..%d] Y[%d..%d] Z[%d..%d]%n",
                    ax, az, mp.size(), minX >> 4, maxX >> 4, minZ >> 4, maxZ >> 4,
                    minX, maxX, minY, maxY, minZ, maxZ);
                n++;
            }
        }
        System.out.println("锚点总数 = " + n);
        System.out.flush();
        System.exit(0);
    }

    private ProbeMineshaftAnchorsAll() {}
}
