package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.structure2.BiomeTagResolver;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;

import java.util.List;
import java.util.Set;

/**
 * #45 归因探针：逐个"实例=0"的地表结构，打印**生成器真实使用**的列群系
 * （{@code computeColBiome[8+8*16]}，与 registerStructuresForChunk 完全同源）
 * 与该结构 has_structure 标签的匹配情况。
 *
 * <p>用法: {@code SurfaceStructDiag <structureId> [seed] [radius]}
 */
public final class SurfaceStructDiag {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        String target = args.length > 0 ? args[0] : "desert_pyramid";
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int r = args.length > 2 ? Integer.parseInt(args[2]) : 40;

        // 找到包含该结构的 set
        String setName = null;
        StructureSet set = null;
        for (var en : StructureSet.loadAll().entrySet()) {
            for (var e : en.getValue().getStructures()) {
                if (e.structureId().equals(target)) { setName = en.getKey(); set = en.getValue(); }
            }
        }
        System.out.println("目标结构 = " + target + "  set = " + setName);
        if (set == null) { System.out.println("未找到"); return; }

        StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(target);
        System.out.println("cs=" + cs + " type=" + (cs == null ? "?" : cs.type)
                + " tag=" + (cs == null ? "?" : cs.biomesTag)
                + " jigsaw=" + (cs == null ? "?" : cs.isJigsaw())
                + " pool=" + (cs == null ? "?" : cs.startPool));
        Set<Integer> allowed = BiomeTagResolver.getBiomesForStructure(cs == null ? null : cs.biomesTag);
        System.out.println("allowed 群系集合 = " + allowed + " (size=" + allowed.size() + ")");

        int anchors = 0, matched = 0, withStart = 0, placed = 0;
        for (int cx = -r; cx <= r; cx++) {
            for (int cz = -r; cz <= r; cz++) {
                if (!set.getPlacementLike().isStructureChunk(seed, cx, cz)) continue;
                anchors++;
                StructureManager2 mgr = StructureManager2.getInstance();
                mgr.clear();
                DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
                Chunk c = gen.generate(cx, cz);
                int colBiome = gen.computeColBiomeForTest(c)[8 + 8 * 16];
                int b3d = c.getBiome(8, 70, 8);
                boolean ok = allowed.contains(colBiome);
                if (ok) matched++;
                List<StructureStartLike> starts = mgr.getStartsForChunk(DimensionType.OVERWORLD, cx, cz);
                boolean hs = false;
                for (StructureStartLike s : starts) if (s.getStructureId().equals(target)) hs = true;
                if (hs) withStart++;
                // 非 jigsaw 结构不注册 start，直接测包围盒内的差分
                int diff = 0;
                if (ok) {
                    diff = measureDiffAt(seed, cx, cz);
                    if (diff > 0) placed++;
                }
                if (anchors <= 25) {
                    System.out.println("  锚点(" + cx + "," + cz + ") colBiome=" + colBiome
                            + " 在标签内=" + ok + " 注册start=" + hs + " 落位差分=" + diff);
                }
                if (ok) {
                    // 直接读生成后锚点区块中心附近（金字塔 baseY 上下）的方块
                    DensityRouterChunkGenerator g2 = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
                    Chunk cc = g2.generate(cx, cz);
                    StringBuilder sb = new StringBuilder();
                    for (int y = 60; y <= 95; y++) {
                        int b = cc.getBlock(8, y, 8);
                        if (b != 0) sb.append(y).append(":").append(b).append(" ");
                    }
                    System.out.println("  [探针] 锚点(" + cx + "," + cz + ") 中心列(y60-95)非空方块: "
                            + (sb.length() == 0 ? "(全空)" : sb.toString()));
                }
            }
        }
        System.out.println("\n锚点=" + anchors + " 群系匹配=" + matched
                + " 注册start=" + withStart + " 真实落位=" + placed);
        System.exit(0);
    }

    /** 在锚点区块周围 5x5 窗口内做 base/full 差分，判断结构是否真的落位。 */
    private static int measureDiffAt(long seed, int cx, int cz) {
        DensityRouterChunkGenerator base = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        DensityRouterChunkGenerator full = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        int total = 0;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                StructureManager2.DISABLED = true;
                Chunk b = base.generate(cx + dx, cz + dz);
                StructureManager2.DISABLED = false;
                Chunk f = full.generate(cx + dx, cz + dz);
                int minY = b.getMinY(), maxY = b.getMinY() + b.getSectionCount() * 16 - 1;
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
