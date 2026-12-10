package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.PoolElementStructurePiece;
import com.CharunCore.server.worldgen.structure2.SinglePoolElement;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureStart;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;
import com.CharunCore.server.worldgen.structure2.StructureTemplate;
import com.CharunCore.server.worldgen.structure2.StructureTemplateManager;

import java.util.ArrayList;

/**
 * 决定性检查：断点 piece 的世界区域**绝对内容**（不是差分）。
 *
 * <p>对每个 piece 同时给出三个数字：
 * <ol>
 *   <li>模板实心方块数（排除 air/jigsaw/structure_void/structure_block）</li>
 *   <li>世界该 piece 盒内的非空气方块数</li>
 *   <li>世界该 piece 盒内、与"禁结构基线"不同的方块数</li>
 * </ol>
 *
 * (2)==0 且 (1)>0  ->  piece 真的**没落位**（真 bug）
 * (2)>0  但 (3)==0 ->  piece 落了，但方块与基线地形完全相同（差分不可见）
 */
public final class PieceWorldProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        com.CharunCore.server.world.light.LightEngine.init();

        long seed = 1234567L;
        DimensionType dim = DimensionType.OVERWORLD;
        String want = args.length > 0 ? args[0] : "pillager";
        int cx = args.length > 2 ? Integer.parseInt(args[1]) : 43;
        int cz = args.length > 2 ? Integer.parseInt(args[2]) : 46;
        var tm = StructureTemplateManager.getInstance();

        var mgr = StructureManager2.getInstance();
        mgr.clear();
        DensityRouterChunkGenerator genFull = new DensityRouterChunkGenerator(seed, dim);
        DensityRouterChunkGenerator genBase = new DensityRouterChunkGenerator(seed, dim);

        StructureManager2.DISABLED = true;
        genBase.generate(cx, cz);
        StructureManager2.DISABLED = false;
        genFull.generate(cx, cz);

        StructureStart found = null;
        for (StructureStartLike sl : new ArrayList<>(mgr.getStartsForChunk(dim, cx, cz))) {
            if (sl instanceof StructureStart ss && ss.getStructureId().contains(want)) found = ss;
        }
        if (found == null) {
            System.out.println("未找到 start: " + want + " @ (" + cx + "," + cz + ")  实际有: ");
            for (StructureStartLike sl : mgr.getStartsForChunk(dim, cx, cz))
                System.out.println("   " + sl.getStructureId());
            System.exit(0);
        }
        BoundingBox bb = found.getBoundingBox();
        for (int bx = bb.minX >> 4; bx <= bb.maxX >> 4; bx++)
            for (int bz = bb.minZ >> 4; bz <= bb.maxZ >> 4; bz++) {
                StructureManager2.DISABLED = true;
                genBase.generate(bx, bz);
                StructureManager2.DISABLED = false;
                genFull.generate(bx, bz);
            }

        int idx = 0, emptyWorld = 0, invisibleDiff = 0, ok = 0;
        for (PoolElementStructurePiece piece : found.getPieces()) {
            BoundingBox pb = piece.getBoundingBox();
            if (pb == null) continue;
            String tpl = piece.getElement() instanceof SinglePoolElement spe
                ? spe.getTemplateId() : "?";
            int tplSolid = 0;
            StructureTemplate t = piece.getElement() instanceof SinglePoolElement spe
                ? tm.getOrCreate(spe.getTemplateId()) : null;
            if (t != null) {
                for (var b : t.blocks()) {
                    String n = BlockStateHelper.getName(b.blockStateId());
                    if (n == null || n.equals("air") || n.endsWith(":air")
                        || n.equals("jigsaw") || n.equals("structure_void")
                        || n.equals("structure_block")) continue;
                    tplSolid++;
                }
            }
            int worldNonAir = 0, worldDiff = 0;
            for (int x = pb.minX; x <= pb.maxX; x++) {
                for (int z = pb.minZ; z <= pb.maxZ; z++) {
                    Chunk fc = genFull.generate(x >> 4, z >> 4);
                    Chunk bc = genBase.generate(x >> 4, z >> 4);
                    if (fc == null || bc == null) continue;
                    for (int y = pb.minY; y <= pb.maxY; y++) {
                        int s = fc.getBlock(x & 15, y, z & 15);
                        int bs = bc.getBlock(x & 15, y, z & 15);
                        String n = BlockStateHelper.getName(s);
                        if (n != null && !n.equals("air") && !n.endsWith(":air")) worldNonAir++;
                        if (s != bs) worldDiff++;
                    }
                }
            }
            boolean bad = tplSolid > 0 && worldNonAir == 0;
            if (bad) emptyWorld++;
            else if (tplSolid > 0 && worldDiff == 0) invisibleDiff++;
            else if (tplSolid > 0) ok++;
            System.out.printf("#%02d %-38s 模板实心=%-4d 世界非空气=%-5d 差分=%-5d %s%n",
                idx++, tpl, tplSolid, worldNonAir, worldDiff,
                bad ? "<<< 世界为空 = 真未落位" : (invisibleDiff > 0 && worldDiff == 0 ? "(差分不可见)" : ""));
        }
        System.out.println();
        System.out.println("汇总: 正常=" + ok + "  世界为空(真未落位)=" + emptyWorld
            + "  已落位但差分不可见=" + invisibleDiff);
        System.exit(0);
    }
}
