package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.structure2.BiomeTagResolver;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureSelectionEntry;
import com.CharunCore.server.worldgen.structure2.StructureSet;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 结构"候选筛选"链路定位：逐层统计 structure_set -> 网格锚点 -> 维度白名单 -> 群系标签
 * 各环节淘汰了多少，用来定位"某类结构完全不生成"卡在哪一步。
 */
public final class StructurePlacementDiag {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = 1234567L;

        Map<String, StructureSet> sets = StructureSet.loadAll();
        System.out.println("structure_set 载入: " + sets.size() + " 个");
        if (sets.isEmpty()) {
            System.out.println("!!! structure_set 一个都没载入 -> 所有 jigsaw 结构都不可能生成");
            System.exit(0);
        }

        int r = 32;
        for (Map.Entry<String, StructureSet> en : sets.entrySet()) {
            StructureSet set = en.getValue();
            if (set == null || set.getPlacementLike() == null) continue;
            StringBuilder members = new StringBuilder();
            for (StructureSelectionEntry e : set.getStructures()) {
                StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(e.structureId());
                members.append(e.structureId()).append("(w").append(e.weight())
                       .append(cs == null ? ",注册表缺失!" : "").append(") ");
            }
            int anchors = 0;
            for (int cx = -r; cx <= r; cx++) {
                for (int cz = -r; cz <= r; cz++) {
                    if (set.getPlacementLike().isStructureChunk(seed, cx, cz)) anchors++;
                }
            }
            System.out.printf("%-46s 锚点 %-4d 成员: %s%n", en.getKey(), anchors, members);
        }

        // 逐结构: 注册表里有哪些、以及它们的群系标签能否解析
        // 【注意】这里必须用 **structure_set 里的成员 id**(= json 文件名), 不能用 type 名。
        // 曾误用 type 名(jungle_temple/woodland_mansion/ocean_monument)去查, 结果全部返回
        // null 被打印成"未注册", 实际三者都已正常注册 —— 差点当成真缺口去补实现。
        System.out.println();
        System.out.println("已注册结构(按 structure_set 成员 id 查询):");
        List<String> memberIds = new ArrayList<>();
        for (StructureSet set : sets.values()) {
            if (set == null || set.getStructures() == null) continue;
            for (StructureSelectionEntry e : set.getStructures()) memberIds.add(e.structureId());
        }
        java.util.Collections.sort(memberIds);
        for (String id : memberIds) {
            if (id.startsWith("minecraft:")) id = id.substring(10);
            StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(id);
            if (cs == null) {
                System.out.printf("  %-24s 未注册 !! (json 缺失)%n", id);
                continue;
            }
            var biomes = BiomeTagResolver.getBiomesForStructure(cs.biomesTag);
            System.out.printf("  %-24s type=%-18s biomesTag=%-22s 群系 %s%n",
                id, cs.type, String.valueOf(cs.biomesTag),
                biomes == null ? "解析失败(-1)" : (biomes.size() + " 个"));
        }
        System.exit(0);
    }
}
