package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.structure2.StructureTemplate;
import com.CharunCore.server.worldgen.structure2.StructureTemplateManager;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 验证「分件断点」假设：村庄里那些 animals/cows_1 / cat_tabby / unemployed /
 * iron_golem 的极小 piece，其唯一实心方块是否为 structure_block。
 *
 * <p>如果是，说明它们是原版的**实体/村民标记 piece** —— 方块靠 dataMarker 记录，
 * 由 {@code StructureMarkerProcessor} 延后处理，本就不该出现在"落位方块"差分里。
 * 审查器把这类 piece 判成"没落位"属于误报。
 */
public final class MarkerPieceProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        StructureTemplateManager tm = StructureTemplateManager.getInstance();

        String[] ids = {
            "village/common/animals/cows_1", "village/common/animals/cat_tabby",
            "village/common/animals/pigs_1", "village/common/animals/sheep_1",
            "village/common/animals/horses_5", "village/common/animals/cat_siamese",
            "village/common/animals/cat_ragdoll",
            "village/plains/villagers/unemployed", "village/common/iron_golem",
            "village/plains/terminators/terminator_02",
        };
        Map<String, Integer> summary = new LinkedHashMap<>();
        for (String id : ids) {
            StructureTemplate t = tm.getOrCreate(id);
            if (t == null) { System.out.println(id + " -> 模板缺失"); continue; }
            int structureBlock = 0, other = 0, jigsaw = 0, air = 0;
            StringBuilder otherNames = new StringBuilder();
            java.util.Set<String> markers = new java.util.LinkedHashSet<>();
            for (var info : t.blocks()) {
                String n = BlockStateHelper.getName(info.blockStateId());
                if (n == null || n.equals("air") || n.endsWith(":air")) { air++; continue; }
                if (n.equals("structure_void")) continue;
                if (n.equals("structure_block")) {
                    structureBlock++;
                    if (info.nbt() != null && info.nbt().containsKey("metadata")) {
                        markers.add(info.nbt().getString("metadata"));
                    }
                    continue;
                }
                if (n.equals("jigsaw")) { jigsaw++; continue; }
                other++;
                if (otherNames.length() < 60) otherNames.append(n).append(' ');
            }
            System.out.printf("%-44s size=%dx%dx%d air=%d structure_block=%d jigsaw=%d 其他=%d %s%n",
                id, t.sizeX, t.sizeY, t.sizeZ, air, structureBlock, jigsaw, other, otherNames);
            if (!markers.isEmpty()) System.out.println("      markers=" + markers);
            summary.merge(structureBlock > 0 && other == 0 ? "纯marker件" : "含真方块件", 1, Integer::sum);
        }
        System.out.println();
        System.out.println("分类: " + summary);
        System.exit(0);
    }
}
