package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.structure2.StructureTemplate;
import com.CharunCore.server.worldgen.structure2.StructureTemplateManager;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 验证"连接板 piece 清空内部结构"的假设。
 *
 * <p>观察：pillager_outpost 的 feature_plate / base_plate 模板实心方块数 = 0
 * （全是 jigsaw + air），但包围盒很大，覆盖了 cage/tent/logs 等 piece 的位置。
 * 而 {@code StructureTemplate:108-111} 对 jigsaw **无条件写空气**：
 * <pre>level.setBlock(originX + jp[0], originY + jp[1], originZ + jp[2], 0);</pre>
 *
 * <p>由于 placeInChunk 会对**每个相交区块**都调用一次（同一 piece 被重复放置），
 * 若 plate 的 jigsaw 位置与其他 piece 的实心方块位置重叠，就会把已放好的方块清成空气。
 *
 * <p>本探针打印 plate 模板的模板块构成 + 其 jigsaw 坐标是否落在其他 piece 盒内。
 */
public final class PlateProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        StructureTemplateManager tm = StructureTemplateManager.getInstance();

        for (String id : new String[]{"pillager_outpost/feature_plate",
                                     "pillager_outpost/base_plate"}) {
            StructureTemplate t = tm.getOrCreate(id);
            if (t == null) { System.out.println(id + " -> null"); continue; }
            Map<String, Integer> kinds = new LinkedHashMap<>();
            int total = t.blocks().size();
            for (var b : t.blocks()) {
                String n = BlockStateHelper.getName(b.blockStateId());
                if (n == null) n = "?";
                kinds.merge(n, 1, Integer::sum);
            }
            System.out.printf("%s size=%dx%dx%d blocks=%d%n", id, t.sizeX, t.sizeY, t.sizeZ, total);
            System.out.println("   构成: " + kinds);
            // 打印前 12 个方块坐标，看 jigsaw 分布
            int c = 0;
            StringBuilder sb = new StringBuilder("   前若干: ");
            for (var b : t.blocks()) {
                if (c >= 12) break;
                String n = BlockStateHelper.getName(b.blockStateId());
                sb.append(String.format("(%d,%d,%d)=%s ", b.x(), b.y(), b.z(), n));
                c++;
            }
            System.out.println(sb);
            System.out.println();
        }
        System.exit(0);
    }
}
