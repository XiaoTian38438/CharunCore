package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.structure2.BiomeTagResolver;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructurePlacementMath;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureSelectionEntry;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;
import com.CharunCore.server.world.gen.RandomSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * #34/#45 诊断：下界 nether_complexes 结构集（fortress + bastion_remnant）
 * 的**抽签分布**与**实际落位结果**。
 *
 * <p>分别回答两个问题：
 * <ol>
 *   <li>bastion 到底有没有在权重抽签里被选中过？（统计各结构被选中的次数）</li>
 *   <li>被选中的锚点，生成后有没有真实方块落位？（用 base/full 差分判定）</li>
 * </ol>
 *
 * <p>用法: {@code BastionDiag [seed] [searchRadius]}
 */
public final class BastionDiag {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        com.CharunCore.server.world.light.LightEngine.init();

        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        int r = args.length > 1 ? Integer.parseInt(args[1]) : 40;

        StructureSet set = StructureSet.get("nether_complexes");
        System.out.println("nether_complexes set = " + set);
        if (set == null) { System.out.println("set 缺失"); return; }
        System.out.println("spacing=" + set.getPlacement().getSpacing()
                + " separation=" + set.getPlacement().getSeparation());
        for (StructureSelectionEntry e : set.getStructures()) {
            StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(e.structureId());
            System.out.println("  " + e.structureId() + " w=" + e.weight()
                    + " cs=" + (cs != null)
                    + (cs != null ? (" jigsaw=" + cs.isJigsaw() + " pool=" + cs.startPool
                        + " biomes=" + BiomeTagResolver.getBiomesForStructure(cs.biomesTag).size()) : ""));
        }

        // 1) 枚举锚点 + 抽签分布
        int anchors = 0;
        Map<String, Integer> picked = new LinkedHashMap<>();
        picked.put("fortress", 0);
        picked.put("bastion_remnant", 0);
        for (int cx = -r; cx <= r; cx++) {
            for (int cz = -r; cz <= r; cz++) {
                if (!set.getPlacementLike().isStructureChunk(seed, cx, cz)) continue;
                anchors++;
                RandomSource picker = StructurePlacementMath.withLargeFeatureSeed(seed, cx, cz);
                int totalWeight = 0;
                for (StructureSelectionEntry e : set.getStructures())
                    totalWeight += e.weight();
                int roll = picker.nextInt(totalWeight);
                int acc = 0;
                for (StructureSelectionEntry e : set.getStructures()) {
                    acc += e.weight();
                    if (roll < acc) { picked.merge(e.structureId(), 1, Integer::sum); break; }
                }
            }
        }
        System.out.println("\n锚点数 = " + anchors + "，抽签分布(忽略群系过滤): " + picked);

        // 2) 对每个锚点实际生成，统计落位
        System.out.println("\n--- 逐锚点生成结果(含群系过滤) ---");
        Map<String, Integer> placed = new LinkedHashMap<>();
        Map<String, Integer> regd = new LinkedHashMap<>();
        int idx = 0;
        for (int cx = -r; cx <= r; cx++) {
            for (int cz = -r; cz <= r; cz++) {
                if (!set.getPlacementLike().isStructureChunk(seed, cx, cz)) continue;
                idx++;
                StructureManager2 mgr = StructureManager2.getInstance();
                mgr.clear();
                DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.THE_NETHER);
                Chunk c = gen.generate(cx, cz);
                // 群系过滤（与生成器一致: computeColBiome 的第 8+8*16 列，非 Chunk.getBiome）
                int chunkBiome = gen.computeColBiomeForTest(c)[8 + 8 * 16];
                List<StructureStartLike> starts = mgr.getStartsForChunk(DimensionType.THE_NETHER, cx, cz);
                if (starts.isEmpty()) {
                    System.out.println("  锚点(" + cx + "," + cz + ") biome=" + chunkBiome
                            + " -> 无 start(被群系过滤或未注册)");
                    continue;
                }
                for (StructureStartLike s : starts) {
                    String id = s.getStructureId();
                    regd.merge(id, 1, Integer::sum);
                    BoundingBox bb = s.getBoundingBox();
                    int diff = bb == null ? -1 : measureDiff(gen, seed, bb);
                    if (diff > 0) placed.merge(id, 1, Integer::sum);
                    System.out.println("  锚点(" + cx + "," + cz + ") biome=" + chunkBiome
                            + " -> " + id + " bb=" + (bb == null ? "null"
                                : ("Y[" + bb.minY + ".." + bb.maxY + "]"))
                            + " 落位差分=" + diff);
                }
            }
        }
        System.out.println("\n注册统计: " + regd);
        System.out.println("真实落位统计: " + placed);
        System.exit(0);
    }

    private static int measureDiff(DensityRouterChunkGenerator gen, long seed, BoundingBox bb) {
        DensityRouterChunkGenerator base = new DensityRouterChunkGenerator(seed, DimensionType.THE_NETHER);
        DensityRouterChunkGenerator full = new DensityRouterChunkGenerator(seed, DimensionType.THE_NETHER);
        int total = 0;
        for (int bx = bb.minX >> 4; bx <= bb.maxX >> 4; bx++) {
            for (int bz = bb.minZ >> 4; bz <= bb.maxZ >> 4; bz++) {
                StructureManager2.DISABLED = true;
                Chunk b = base.generate(bx, bz);
                StructureManager2.DISABLED = false;
                Chunk f = full.generate(bx, bz);
                int minY = Math.max(bb.minY, b.getMinY());
                int maxY = Math.min(bb.maxY, b.getMinY() + b.getSectionCount() * 16 - 1);
                for (int y = minY; y <= maxY; y++)
                    for (int lz = 0; lz < 16; lz++)
                        for (int lx = 0; lx < 16; lx++)
                            if (b.getBlock(lx, y, lz) != f.getBlock(lx, y, lz)) total++;
            }
        }
        StructureManager2.DISABLED = false;
        return total;
    }
}
