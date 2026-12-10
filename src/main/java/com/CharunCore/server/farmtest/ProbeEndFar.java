package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 末地外岛探测：主岛（±128 格）已对拍真值 99.9%，但真值档没有外岛可测。
 * 本探针沿 +X 方向按距离采样，看我们的末地到底有没有外岛 / 紫颂树。
 */
public final class ProbeEndFar {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int[] dists = {16, 32, 48, 64, 96, 128, 160, 200, 256, 320, 400};
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(1234567L, DimensionType.THE_END);
        System.out.println("=== 末地外岛探测 (seed=1234567, 沿 +X 采样, 每处 3x3 区块) ===");
        System.out.printf("%-10s %-10s %10s %10s %10s %10s%n",
            "chunkX", "blockX", "end_stone", "chorus", "end_stone_bricks", "purpur");
        for (int d : dists) {
            long es = 0, ch = 0, bricks = 0, purpur = 0;
            for (int dx = 0; dx < 3; dx++) {
                for (int dz = 0; dz < 3; dz++) {
                    Chunk c = gen.generate(d + dx, dz);
                    for (int y = 0; y < 256; y++) {
                        for (int lz = 0; lz < 16; lz++) {
                            for (int lx = 0; lx < 16; lx++) {
                                String nm = BlockStateHelper.getName(c.getBlock(lx, y, lz));
                                if (nm == null) continue;
                                if (nm.contains("[")) nm = nm.substring(0, nm.indexOf('['));
                                switch (nm) {
                                    case "end_stone" -> es++;
                                    case "chorus_plant", "chorus_flower" -> ch++;
                                    case "end_stone_bricks" -> bricks++;
                                    case "purpur_block", "purpur_pillar", "purpur_stairs" -> purpur++;
                                    default -> {}
                                }
                            }
                        }
                    }
                }
            }
            System.out.printf("%-10d %-10d %10d %10d %10d %10d%n", d, d * 16, es, ch, bricks, purpur);
        }
        System.out.flush();
        System.exit(0);
    }

    private ProbeEndFar() {}
}
