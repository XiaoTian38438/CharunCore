package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.PoolElementStructurePiece;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import com.CharunCore.server.worldgen.structure2.StructureStart;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;
import com.CharunCore.server.worldgen.structure2.StructureTemplateManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 分件断点定位：把"某个 piece 一个方块都没落"拆开成两种可能 ——
 *
 * <ul>
 *   <li><b>模板本身全是空气</b>：差分必然为 0，属于审查器误报（原版 keepJigsaws=false
 *       会回填空气，而 {@code StructureTemplate} 第 119 行明确跳过 air 模板块，
 *       不写入世界，所以这种 piece 天然"看不见"）。</li>
 *   <li><b>模板有实心方块但没落</b>：这才是真的被区块边界切断。</li>
 * </ul>
 *
 * 做法：不生成地形，直接遍历 piece 的模板 blocks，统计非空气方块数。
 */
public final class PieceAudit {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        com.CharunCore.server.world.light.LightEngine.init();

        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        String target = args.length > 1 ? args[1] : "village_plains";
        int r = args.length > 2 ? Integer.parseInt(args[2]) : 12;

        DimensionType dim = DimensionType.OVERWORLD;
        java.util.Map<String, StructureSet> sets = StructureSet.loadAll();
        List<int[]> anchors = new ArrayList<>();
        for (Map.Entry<String, StructureSet> en : sets.entrySet()) {
            boolean want = false;
            for (var e : en.getValue().getStructures()) {
                if (e.structureId().replace("minecraft:", "").equals(target)) { want = true; break; }
            }
            if (!want) continue;
            int sr = Math.max(r, en.getValue().getPlacement() == null ? r
                : en.getValue().getPlacement().getSpacing() * 3);
            for (int cx = -sr; cx <= sr; cx++)
                for (int cz = -sr; cz <= sr; cz++)
                    if (en.getValue().getPlacementLike().isStructureChunk(seed, cx, cz)) anchors.add(new int[]{cx, cz});
            break;
        }
        System.out.println(target + " 锚点数 = " + anchors.size());

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, dim);
        StructureManager2 mgr = StructureManager2.getInstance();
        StructureTemplateManager tmpl = StructureTemplateManager.getInstance();

        int airOnly = 0, realBreak = 0, ok = 0;
        for (int[] a : anchors) {
            mgr.clear();
            gen.generate(a[0], a[1]);
            for (StructureStartLike sl : new ArrayList<>(mgr.getStartsForChunk(dim, a[0], a[1]))) {
                if (!(sl instanceof StructureStart ss)) continue;
                if (!ss.getStructureId().replace("minecraft:", "").equals(target)) continue;
                for (PoolElementStructurePiece piece : ss.getPieces()) {
                    var el = piece.getElement();
                    if (!(el instanceof com.CharunCore.server.worldgen.structure2.SinglePoolElement spe)) {
                        // 非单模板元素(过程化/空元素)无法用模板统计, 交给差分判定
                        ok++;
                        continue;
                    }
                    var tpl = tmpl.getOrCreate(spe.getTemplateId());
                    if (tpl == null) {
                        System.out.println("  piece 模板缺失: " + spe.getTemplateId());
                        realBreak++;
                        continue;
                    }
                    int solid = 0;
                    int jigsaw = 0, marker = 0;
                    for (var info : tpl.blocks()) {
                        String n = BlockStateHelper.getName(info.blockStateId());
                        if (n == null) continue;
                        if (n.equals("air") || n.endsWith(":air")) continue;
                        if (n.equals("structure_void")) continue;
                        // jigsaw 按原版 keepJigsaws=false 回填空气, 不产生可见方块
                        if (n.equals("jigsaw")) { jigsaw++; continue; }
                        // structure_block 走 dataMarker 延后处理, 也不落方块
                        if (n.equals("structure_block")) { marker++; continue; }
                        solid++;
                    }
                    BoundingBox pb = piece.getBoundingBox();
                    if (solid == 0) {
                        airOnly++;
                        System.out.printf("  [无实心件] box=[%d,%d,%d->%d,%d,%d] jigsaw=%d marker=%d template=%s%n",
                            pb.minX, pb.minY, pb.minZ, pb.maxX, pb.maxY, pb.maxZ,
                            jigsaw, marker, spe.getTemplateId());
                    } else {
                        ok++;
                    }
                }
            }
        }
        System.out.println();
        System.out.println("piece 统计: 有实心方块=" + ok + "  纯空气件=" + airOnly + "  模板缺失(真异常)=" + realBreak);
        System.exit(0);
    }
}
