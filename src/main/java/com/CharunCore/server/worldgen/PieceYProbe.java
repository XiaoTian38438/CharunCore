package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.structure2.SinglePoolElement;
import com.CharunCore.server.worldgen.structure2.StructureTemplate;
import com.CharunCore.server.worldgen.structure2.StructureTemplateManager;

/**
 * 定位 pillager_outpost 断点 piece 的成因。
 *
 * <p>现象：feature_tent2 / feature_targets 的 piece 有实心方块(39/15/15)，
 * 但 piece 包围盒区域在世界里全是空气。
 *
 * <p>要打印：模板内部方块的 y 分布、piece 包围盒 y、groundLevelDelta、
 * 以及 piece 的放置原点 y —— 判断是不是"方块都在模板底部以上，但 piece 被放在了
 * 地形表面之上/之下导致悬空"，或"模板 y 偏移与 piece 包围盒不一致"。
 */
public final class PieceYProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        StructureTemplateManager tm = StructureTemplateManager.getInstance();

        for (String id : new String[]{"pillager_outpost/feature_tent2",
                                     "pillager_outpost/feature_targets",
                                     "pillager_outpost/feature_logs"}) {
            StructureTemplate t = tm.getOrCreate(id);
            if (t == null) { System.out.println(id + " -> null"); continue; }
            int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
            int[] histY = new int[Math.max(1, t.sizeY)];
            for (var b : t.blocks()) {
                String n = BlockStateHelper.getName(b.blockStateId());
                if (n == null || n.equals("air") || n.endsWith(":air")) continue;
                minY = Math.min(minY, b.y());
                maxY = Math.max(maxY, b.y());
                if (b.y() >= 0 && b.y() < histY.length) histY[b.y()]++;
            }
            System.out.printf("%s size=%dx%dx%d 实心y范围=[%d..%d]%n",
                id, t.sizeX, t.sizeY, t.sizeZ, minY, maxY);
            StringBuilder sb = new StringBuilder("  y分布: ");
            for (int y = 0; y < histY.length; y++) {
                if (histY[y] > 0) sb.append(y).append('=').append(histY[y]).append(' ');
            }
            System.out.println(sb);
            // 打印前 8 个实心方块
            int c = 0;
            for (var b : t.blocks()) {
                String n = BlockStateHelper.getName(b.blockStateId());
                if (n == null || n.equals("air") || n.endsWith(":air")) continue;
                System.out.printf("    (%d,%d,%d)=%s%n", b.x(), b.y(), b.z(), n);
                if (++c >= 8) break;
            }
        }
        System.exit(0);
    }
}
