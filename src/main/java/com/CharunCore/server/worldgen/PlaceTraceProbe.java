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
 * 断点 piece 的最终定位：**直接手工调用 piece.place()**，看方块能否落进世界。
 *
 * <p>如果手工 place 后世界仍无变化 -> 是 placeInWorld 内部问题(worldY 边界 /
 * 模板为空 / transform 越界)；如果手工 place 成功 -> 是 placeInChunk 没被调用到
 * (即该 piece 与目标区块的 AABB 相交判定有问题)。
 *
 * <p>这能把"没落位"的成因一分为二，不用再猜。
 */
public final class PlaceTraceProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        com.CharunCore.server.world.light.LightEngine.init();

        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        String target = args.length > 1 ? args[1] : "pillager_outpost";
        int r = args.length > 2 ? Integer.parseInt(args[2]) : 12;

        DimensionType dim = DimensionType.OVERWORLD;
        var mgr = StructureManager2.getInstance();
        var tm = StructureTemplateManager.getInstance();
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, dim);

        // 找锚点
        java.util.Map<String, com.CharunCore.server.worldgen.structure2.StructureSet> sets =
            com.CharunCore.server.worldgen.structure2.StructureSet.loadAll();
        com.CharunCore.server.worldgen.structure2.StructureSet set = null;
        for (var en : sets.entrySet()) {
            for (var e : en.getValue().getStructures()) {
                if (e.structureId().replace("minecraft:", "").equals(target)) { set = en.getValue(); break; }
            }
            if (set != null) break;
        }
        if (set == null) { System.out.println("set 未找到"); System.exit(0); }
        int sr = Math.max(r, set.getPlacement() == null ? r : set.getPlacement().getSpacing() * 3);

        int traced = 0;
        outer:
        for (int cx = -sr; cx <= sr; cx++) {
            for (int cz = -sr; cz <= sr; cz++) {
                if (!set.getPlacementLike().isStructureChunk(seed, cx, cz)) continue;
                mgr.clear();
                gen.generate(cx, cz);
                for (StructureStartLike sl : new ArrayList<>(mgr.getStartsForChunk(dim, cx, cz))) {
                    if (!(sl instanceof StructureStart ss)) continue;
                    if (!ss.getStructureId().replace("minecraft:", "").equals(target)) continue;
                    for (PoolElementStructurePiece piece : ss.getPieces()) {
                        BoundingBox pb = piece.getBoundingBox();
                        if (pb == null) continue;
                        if (!com.CharunCore.server.worldgen.StructureAudit.hasSolidBlock(piece)) continue;
                        // 找差分为零的 piece
                        boolean anyDiff = false;
                        for (int x = pb.minX; x <= pb.maxX && !anyDiff; x++) {
                            for (int z = pb.minZ; z <= pb.maxZ && !anyDiff; z++) {
                                Chunk fc = gen.generate(x >> 4, z >> 4);
                                if (fc == null) continue;
                                for (int y = Math.max(pb.minY, dim.minY);
                                     y <= Math.min(pb.maxY, dim.minY + dim.height - 1); y++) {
                                    String n = BlockStateHelper.getName(fc.getBlock(x & 15, y, z & 15));
                                    if (n != null && !n.equals("air") && !n.endsWith(":air")) {
                                        anyDiff = true; break;
                                    }
                                }
                            }
                        }
                        if (anyDiff) continue;

                        traced++;
                        String tplId = piece.getElement() instanceof
                            com.CharunCore.server.worldgen.structure2.SinglePoolElement spe
                            ? spe.getTemplateId() : "?";
                        StructureTemplate t = piece.getElement() instanceof
                            com.CharunCore.server.worldgen.structure2.SinglePoolElement spe
                            ? tm.getOrCreate(spe.getTemplateId()) : null;
                        System.out.println("=== 断点 piece tpl=" + tplId
                            + " box=[" + pb.minX + "," + pb.minY + "," + pb.minZ
                            + " -> " + pb.maxX + "," + pb.maxY + "," + pb.maxZ + "]"
                            + " pos=(" + piece.getPositionX() + "," + piece.getPositionY()
                            + "," + piece.getPositionZ() + ")"
                            + " rot=" + piece.getRotation()
                            + " gld=" + piece.getGroundLevelDelta());
                        if (t == null) { System.out.println("   模板为 null!"); continue; }
                        System.out.println("   模板 " + t.sizeX + "x" + t.sizeY + "x" + t.sizeZ
                            + " blocks=" + t.blocks().size());

                        // 关键: 该 piece 的盒是否与 start 所在区块相交?
                        int pcx = pb.minX >> 4, pcz = pb.minZ >> 4;
                        System.out.println("   piece 盒所在主区块=(" + pcx + "," + pcz + ")"
                            + "  锚点区块=(" + piece.getPositionX() / 16 + "," + piece.getPositionZ() / 16 + ")");

                        // 手工 place 到一个**有真实区块窗口**的 level
                        java.util.Map<Long, Chunk> win = new java.util.HashMap<>();
                        for (int wx = pcx - 1; wx <= pcx + 1; wx++) {
                            for (int wz = pcz - 1; wz <= pcz + 1; wz++) {
                                Chunk c = gen.generate(wx, wz);
                                if (c != null) win.put(com.CharunCore.server.worldgen.WorldGenLevel.key(wx, wz), c);
                            }
                        }
                        var level = new com.CharunCore.server.worldgen.WorldGenLevel(
                            pcx, pcz, win, seed, 63, dim.minY, dim.height);
                        piece.place(level, tm);
                        int placed = 0;
                        String firstBlock = null;
                        for (int x = pb.minX; x <= pb.maxX; x++) {
                            for (int z = pb.minZ; z <= pb.maxZ; z++) {
                                for (int y = pb.minY; y <= pb.maxY; y++) {
                                    int st = level.getBlock(x, y, z);
                                    String n = BlockStateHelper.getName(st);
                                    if (n != null && !n.equals("air")) {
                                        placed++;
                                        if (firstBlock == null) {
                                            firstBlock = String.format("(%d,%d,%d)=%s", x, y, z, n);
                                        }
                                    }
                                }
                            }
                        }
                        System.out.println("   >>> 手工 place() 后窗口内非空气方块=" + placed
                            + "  首个=" + firstBlock);
                        if (traced >= 3) break outer;
                    }
                }
            }
        }
        if (traced == 0) System.out.println("未找到差分为零的 piece");
        System.exit(0);
    }
}
