package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.structure2.MineshaftPieces;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * #46 未完项 4：刷怪笼"落位 0 vs placeSpawner 435"复测。
 * 分类型统计我方矿井方块，并读 SPAWNER_PLACED 计数器区分
 * "没调用" / "调用了但写出被拒" / "写了又被后续件覆盖"。
 */
public final class ProbeSpawnerCount {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        Map<String, Integer> hist = new LinkedHashMap<>();
        long before = MineshaftPieces.SPAWNER_PLACED;
        int chunks = 0;
        for (int cx = -n; cx < 0; cx++) {
            for (int cz = -n; cz < 0; cz++) {
                Chunk c = gen.generate(cx, cz);
                chunks++;
                for (int y = -64; y < 320; y++) {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            int st = c.getBlock(x, y, z);
                            if (st == 0) continue;
                            String nm = BlockStateHelper.getName(st);
                            if (nm == null) continue;
                            String base = nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
                            switch (base) {
                                case "spawner", "cobweb", "rail", "powered_rail", "detector_rail",
                                     "activator_rail", "chest", "oak_planks", "oak_fence", "torch",
                                     "cave_air" -> hist.merge(base, 1, Integer::sum);
                                default -> {}
                            }
                        }
                    }
                }
            }
        }
        long placed = MineshaftPieces.SPAWNER_PLACED - before;
        System.out.println("=== 我方矿井方块分类型统计 (" + chunks + " 区块, X/Z[-" + n + "..-1]) ===");
        hist.forEach((k, v) -> System.out.println("  " + k + " = " + v));
        System.out.println("placeSpawner 调用次数(本次生成) = " + placed);
        System.out.println("spawner 落盘数 = " + hist.getOrDefault("spawner", 0));
        System.out.flush();
        System.exit(0);
    }

    private ProbeSpawnerCount() {}
}
