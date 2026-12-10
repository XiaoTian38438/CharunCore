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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "实例=0"归因探针。
 *
 * <p>审查器报告一堆 structure_set 实例=0，需要区分三种成因：
 * <ol>
 *   <li><b>群系过滤</b>（原版行为）：锚点中心群系不在该结构的 has_structure 标签里。</li>
 *   <li><b>候选网格没抽到合适锚点</b>：抽样太少，抽到的锚点恰好都不匹配。</li>
 *   <li><b>真的坏了</b>：群系匹配、start 也注册了，但一个方块都没落。</li>
 * </ol>
 *
 * 做法：对每个 set 枚举其搜索区内**全部**锚点（审查器只抽 3 个），逐个打印
 * 中心群系 + 是否在标签内 + 是否注册到 start。这样能直接看出是抽样问题还是过滤问题。
 */
public final class BiomeGateProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        int r = args.length > 1 ? Integer.parseInt(args[1]) : 12;

        Map<String, StructureSet> sets = StructureSet.loadAll();
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        StructureManager2 mgr = StructureManager2.getInstance();

        Map<String, int[]> tally = new LinkedHashMap<>();   // {匹配群系的锚点, 落位实例数}
        for (Map.Entry<String, StructureSet> en : sets.entrySet()) {
            StructureSet set = en.getValue();
            if (set == null || set.getPlacementLike() == null) continue;
            // 只关心主世界的 set
            boolean ow = false;
            for (var e : set.getStructures()) {
                String id = e.structureId().replace("minecraft:", "");
                if (!id.equals("end_city") && !id.equals("nether_fossil")
                    && !id.equals("fortress") && !id.equals("bastion_remnant")) { ow = true; break; }
            }
            if (!ow) continue;
            int sr = Math.max(r, set.getPlacement() == null ? r : set.getPlacement().getSpacing() * 3);

            int totalAnchor = 0, biomeOk = 0, withStart = 0, placed = 0;
            List<String> okSamples = new ArrayList<>();
            for (int cx = -sr; cx <= sr; cx++) {
                for (int cz = -sr; cz <= sr; cz++) {
                    if (!set.getPlacementLike().isStructureChunk(seed, cx, cz)) continue;
                    totalAnchor++;
                    mgr.clear();
                    Chunk chunk = gen.generate(cx, cz);
                    if (chunk == null) continue;
                    // 用区块内 5 个采样点判断群系，避免单一列误判
                    boolean match = false;
                    String biomes = "";
                    for (var e : set.getStructures()) {
                        Set<Integer> allowed = BiomeTagResolver.getBiomesForStructure(
                            StructureRegistry.get(e.structureId()).biomesTag);
                        for (int sx : new int[]{2, 8, 14}) {
                            for (int sz : new int[]{2, 8, 14}) {
                                int b = chunk.getBiome(sx, 70, sz);
                                if (allowed != null && allowed.contains(b)) { match = true; }
                            }
                        }
                        break;
                    }
                    int b0 = chunk.getBiome(8, 70, 8);
                    biomes = com.CharunCore.server.utils.RegistryHelper.biomeIdToName(b0);
                    if (match) {
                        biomeOk++;
                        if (okSamples.size() < 3) okSamples.add("(" + cx + "," + cz + ")=" + biomes);
                    }
                    List<StructureStartLike> st = mgr.getStartsForChunk(DimensionType.OVERWORLD, cx, cz);
                    boolean any = false;
                    for (StructureStartLike s : st) {
                        if (set.getStructures().stream().anyMatch(
                                x -> x.structureId().equals(s.getStructureId()))) { any = true; break; }
                    }
                    if (any) { withStart++; placed++; }
                }
            }
            tally.put(en.getKey(), new int[]{totalAnchor, biomeOk, withStart});
            System.out.printf("%-24s 锚点=%-5d 群系匹配=%-5d 注册start=%-4d  %s%n",
                en.getKey(), totalAnchor, biomeOk, withStart,
                biomeOk > 0 ? ("匹配样例 " + okSamples) : "无匹配群系锚点");
        }
        System.exit(0);
    }
}
