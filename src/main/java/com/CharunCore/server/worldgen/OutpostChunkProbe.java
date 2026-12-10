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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 决定性探针：前哨站断点 piece 为什么没落位。
 *
 * <p>已排除：模板为空、place() 失效（手工 place 成功落 52/21/21 方块）。
 * 剩下唯一可能 —— 生成流程里 <b>placeInChunk 没被调用到这些 piece</b>。
 *
 * <p>本探针直接打印：start 包围盒覆盖的区块列表、每个 piece 的包围盒与所在区块、
 * 以及每个区块实际是否含前哨站材质（dark_oak_log 等）。
 * 若"含材质的区块"与"piece 所在区块"不重叠 -> AABB 相交判定漏掉了 piece。
 */
public final class OutpostChunkProbe {

    private static final Set<String> OUTPOST_MATS = new LinkedHashSet<>(List.of(
        "dark_oak_log", "dark_oak_fence", "cobblestone", "sandstone", "pumpkin",
        "hay_block", "ladder", "torch", "cobblestone_stairs", "oak_stairs"));

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        com.CharunCore.server.world.light.LightEngine.init();

        long seed = 1234567L;
        DimensionType dim = DimensionType.OVERWORLD;
        int cx = 43, cz = 46;   // 已知的 pillager_outpost 锚点

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, dim);
        StructureManager2 mgr = StructureManager2.getInstance();
        mgr.clear();

        // 生成锚点区块拿到 start
        gen.generate(cx, cz);
        StructureStart found = null;
        for (StructureStartLike sl : new ArrayList<>(mgr.getStartsForChunk(dim, cx, cz))) {
            if (sl instanceof StructureStart ss && ss.getStructureId().contains("pillager")) found = ss;
        }
        if (found == null) { System.out.println("未找到前哨站 start"); System.exit(0); }
        BoundingBox bb = found.getBoundingBox();
        System.out.println("start box=[" + bb.minX + "," + bb.minY + "," + bb.minZ
            + " -> " + bb.maxX + "," + bb.maxY + "," + bb.maxZ + "]");
        System.out.println("start 覆盖区块 x=[" + (bb.minX >> 4) + ".." + (bb.maxX >> 4)
            + "] z=[" + (bb.minZ >> 4) + ".." + (bb.maxZ >> 4) + "]");
        System.out.println("锚点区块 = (" + cx + "," + cz + ")");

        System.out.println();
        System.out.println("--- piece 清单 ---");
        int idx = 0;
        for (PoolElementStructurePiece piece : found.getPieces()) {
            BoundingBox pb = piece.getBoundingBox();
            if (pb == null) continue;
            int pcx0 = pb.minX >> 4, pcx1 = pb.maxX >> 4;
            int pcz0 = pb.minZ >> 4, pcz1 = pb.maxZ >> 4;
            boolean solid = StructureAudit.hasSolidBlock(piece);
            String tpl = piece.getElement() instanceof
                com.CharunCore.server.worldgen.structure2.SinglePoolElement spe
                ? spe.getTemplateId() : "?";
            System.out.printf("  #%02d %-38s box=[%d,%d,%d->%d,%d,%d] 区块 x[%d..%d] z[%d..%d] 实心=%b%n",
                idx++, tpl, pb.minX, pb.minY, pb.minZ, pb.maxX, pb.maxY, pb.maxZ,
                pcx0, pcx1, pcz0, pcz1, solid);
        }

        System.out.println();
        System.out.println("--- 逐区块生成并统计前哨站材质 ---");
        // 注意: 必须在 start 注册之后生成, 且按 start 包围盒自适应(与审查器一致)
        for (int bx = bb.minX >> 4; bx <= bb.maxX >> 4; bx++) {
            for (int bz = bb.minZ >> 4; bz <= bb.maxZ >> 4; bz++) {
                Chunk c = gen.generate(bx, bz);
                if (c == null) { System.out.println("  (" + bx + "," + bz + ") -> null"); continue; }
                int hits = 0;
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int y = dim.minY; y < dim.minY + dim.height; y++) {
                            String n = BlockStateHelper.getName(c.getBlock(lx, y, lz));
                            if (n != null && OUTPOST_MATS.contains(n)) hits++;
                        }
                    }
                }
                System.out.printf("  区块(%3d,%3d) 前哨站材质方块=%-6d %s%n",
                    bx, bz, hits, hits > 0 ? "<== 有结构" : "");
            }
        }
        System.exit(0);
    }
}
