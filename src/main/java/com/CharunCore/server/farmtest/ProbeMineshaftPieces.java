package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.structure2.MineshaftPieces;
import com.CharunCore.server.worldgen.structure2.RandomSpreadStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureSet;

import java.util.List;

/**
 * #46 矿井分件树规模对照：对指定锚点区块复算 project 的分件树，
 * 打印件数 / 包围盒 / 深度分布 / 各件类型，用于与真值足迹对照。
 *
 * 复算路径与原版一致：structureSeed = picker.nextLong()（picker 已含 largeFeatureSeed）。
 */
public final class ProbeMineshaftPieces {

    public static void main(String[] args) {
        BlockStateHelper.init();
        long seed = 1234567L;
        int ax = args.length > 0 ? Integer.parseInt(args[0]) : -4;
        int az = args.length > 1 ? Integer.parseInt(args[1]) : 1;

        StructureSet ms = StructureSet.get("mineshafts");
        RandomSpreadStructurePlacement p = ms.getPlacement();
        System.out.println("=== 锚点 (" + ax + "," + az + ") isStructureChunk="
            + p.isStructureChunk(seed, ax, az) + " ===");

        // ★ 按原版语义播种：new evp(new eur(0L)).c(levelSeed, ax, az)
        //   （等价于 WorldgenRandom.setLargeFeatureSeed(levelSeed, ax, az)）
        com.CharunCore.server.world.gen.WorldgenRandom rng =
            new com.CharunCore.server.world.gen.WorldgenRandom(
                new com.CharunCore.server.world.gen.LegacyRandomSource(0L));
        rng.setLargeFeatureSeed(seed, ax, az);
        System.out.println("levelSeed=" + seed + "  anchor=(" + ax + "," + az + ")"
            + "  房间起点=(" + ((ax << 4) + 2) + "," + ((az << 4) + 2) + ")");

        List<MineshaftPieces.Piece> mp = MineshaftPieces.generate(rng, (ax << 4) + 2, (az << 4) + 2, false);
        System.out.println("件数 = " + mp.size());
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        int maxDepth = 0;
        java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
        for (MineshaftPieces.Piece pc : mp) {
            minX = Math.min(minX, pc.box.minX); maxX = Math.max(maxX, pc.box.maxX);
            minY = Math.min(minY, pc.box.minY); maxY = Math.max(maxY, pc.box.maxY);
            minZ = Math.min(minZ, pc.box.minZ); maxZ = Math.max(maxZ, pc.box.maxZ);
            maxDepth = Math.max(maxDepth, pc.genDepth);
            kinds.merge(String.valueOf(pc.kind), 1, Integer::sum);
        }
        System.out.println("包围盒 X[" + minX + ".." + maxX + "] Y[" + minY + ".." + maxY
            + "] Z[" + minZ + ".." + maxZ + "]  跨度="
            + (maxX - minX + 1) + "x" + (maxY - minY + 1) + "x" + (maxZ - minZ + 1));
        System.out.println("最大深度=" + maxDepth + "  类型分布=" + kinds);
        System.out.println("SPAWNER_PLACED=" + MineshaftPieces.SPAWNER_PLACED);
        // 逐件 dump（与原版 harness 同格式）
        for (int i = 0; i < mp.size(); i++) {
            MineshaftPieces.Piece pc = mp.get(i);
            System.out.printf("P%-4d %-6s %d,%d,%d %d,%d,%d%n", i,
                pc.kind, pc.box.minX, pc.box.minY, pc.box.minZ,
                pc.box.maxX, pc.box.maxY, pc.box.maxZ);
        }
        System.out.flush();
        System.exit(0);
    }

    private ProbeMineshaftPieces() {}
}
