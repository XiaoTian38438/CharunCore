package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.PoolElementStructurePiece;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureStart;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;
import com.CharunCore.server.worldgen.structure2.StructureTemplate;
import com.CharunCore.server.worldgen.structure2.StructureTemplateManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 验证"jigsaw 回填空气覆盖兄弟 piece"假设（决定性）。
 *
 * <p>结构：pillager_outpost。piece 列表里 plate（16x4x32 / 16x30x16, 全 air+jigsaw）
 * 与 cage/tent/logs（实心方块）**包围盒互相重叠**。
 *
 * <p>关键代码：
 * <ul>
 *   <li>{@code StructureStart.placeInChunk} 对每个相交区块重复调用所有相交 piece；</li>
 *   <li>{@code StructureTemplate:108-111} jigsaw 分支**无条件 setBlock(...,0)**；</li>
 *   <li>但 air 模板块在 {@code :119} 被跳过。</li>
 * </ul>
 * 若 plate 的 jigsaw 坐标正好落在 cage 的实心方块坐标上，则 plate 后放会把 cage 抹掉。
 *
 * <p>做法：把 piece 两两配对，统计"piece A 的 jigsaw 世界坐标"落在
 * "piece B 的实心方块世界坐标"上的对数。这直接给出覆盖证据。
 */
public final class OverlapProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        com.CharunCore.server.world.light.LightEngine.init();

        long seed = 1234567L;
        DimensionType dim = DimensionType.OVERWORLD;
        int cx = 43, cz = 46;
        var tm = StructureTemplateManager.getInstance();
        var mgr = StructureManager2.getInstance();
        mgr.clear();
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, dim);
        gen.generate(cx, cz);

        StructureStart found = null;
        for (StructureStartLike sl : new ArrayList<>(mgr.getStartsForChunk(dim, cx, cz))) {
            if (sl instanceof StructureStart ss && ss.getStructureId().contains("pillager")) found = ss;
        }
        if (found == null) { System.out.println("未找到 start"); System.exit(0); }

        List<PoolElementStructurePiece> pieces = found.getPieces();

        // 收集每个 piece 的 jigsaw 世界坐标 与 实心方块世界坐标
        List<int[]> jigsaws = new ArrayList<>();   // {x,y,z,pieceIdx}
        List<int[]> solids = new ArrayList<>();    // {x,y,z,pieceIdx}
        for (int i = 0; i < pieces.size(); i++) {
            PoolElementStructurePiece p = pieces.get(i);
            if (!(p.getElement() instanceof
                    com.CharunCore.server.worldgen.structure2.SinglePoolElement spe)) continue;
            StructureTemplate t = tm.getOrCreate(spe.getTemplateId());
            if (t == null) continue;
            int ox = p.getPositionX(), oy = p.getPositionY(), oz = p.getPositionZ();
            for (var b : t.blocks()) {
                String n = BlockStateHelper.getName(b.blockStateId());
                if (n == null) continue;
                int[] tp = t.transformPosition(b.x(), b.y(), b.z(), p.getRotation(), com.CharunCore.server.worldgen.structure2.Mirror.NONE);
                int wx = ox + tp[0], wy = oy + tp[1], wz = oz + tp[2];
                if (n.equals("jigsaw")) jigsaws.add(new int[]{wx, wy, wz, i});
                else if (!n.equals("air") && !n.endsWith(":air")
                         && !n.equals("structure_void") && !n.equals("structure_block")) {
                    solids.add(new int[]{wx, wy, wz, i});
                }
            }
        }
        System.out.println("jigsaw 世界坐标数 = " + jigsaws.size()
            + "   实心方块世界坐标数 = " + solids.size());

        // 统计覆盖: 某 piece 的 jigsaw 是否落在**其他** piece 的实心方块上
        int covered = 0;
        StringBuilder detail = new StringBuilder();
        for (int[] j : jigsaws) {
            for (int[] s : solids) {
                if (s[3] == j[3]) continue;         // 同 piece 不算
                if (j[0] == s[0] && j[1] == s[1] && j[2] == s[2]) {
                    covered++;
                    if (covered <= 12) {
                        detail.append(String.format("  jigsaw(piece#%d)@(%d,%d,%d) 覆盖 实心(piece#%d)%n",
                            j[3], j[0], j[1], j[2], s[3]));
                    }
                }
            }
        }
        System.out.println("跨 piece 覆盖对数 = " + covered);
        System.out.print(detail);

        // piece 顺序: plate 是否排在 cage/tent 之后?
        System.out.println();
        System.out.println("--- piece 顺序(jigsaw 数 / 实心数) ---");
        for (int i = 0; i < pieces.size(); i++) {
            PoolElementStructurePiece p = pieces.get(i);
            String tpl = p.getElement() instanceof
                com.CharunCore.server.worldgen.structure2.SinglePoolElement spe ? spe.getTemplateId() : "?";
            int js = 0, so = 0;
            for (int[] j : jigsaws) if (j[3] == i) js++;
            for (int[] s : solids) if (s[3] == i) so++;
            System.out.printf("  #%02d %-38s jigsaw=%-3d 实心=%-4d %s%n",
                i, tpl, js, so, js > 0 && so == 0 ? "<== 纯连接板(会写空气)" : "");
        }
        System.exit(0);
    }
}
