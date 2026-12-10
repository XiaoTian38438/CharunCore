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
import com.CharunCore.server.worldgen.structure2.StructureTemplate;
import com.CharunCore.server.worldgen.structure2.StructureTemplateManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 分件断点的**真实差分**定位（不是模板统计，而是逐方块比对）。
 *
 * <p>背景：审查器报 {@code village_plains/分件断点 x29}，但 {@link PieceAudit}
 * 统计 195 个 piece 全部含实心方块、0 个空气件 —— 两者矛盾，说明断点判定有问题。
 *
 * <p>本工具对每个 piece 做与审查器完全相同的差分（禁结构基线 vs 正常生成），
 * 并额外输出：模板实心方块数、包围盒、y 范围、该 piece 是否与 start 包围盒一致，
 * 以及**差分为零但模板有实心方块**的 piece 坐标 —— 用于区分
 * "区块没生成到" / "y 被裁掉" / "旋转错位" 三种成因。
 */
public final class PieceDiffProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        com.CharunCore.server.world.light.LightEngine.init();

        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        String target = args.length > 1 ? args[1] : "village_plains";
        int r = args.length > 2 ? Integer.parseInt(args[2]) : 12;

        DimensionType dim = DimensionType.OVERWORLD;
        int minY = dim.minY, height = dim.height;

        Map<String, StructureSet> sets = StructureSet.loadAll();
        StructureSet set = null;
        for (Map.Entry<String, StructureSet> en : sets.entrySet()) {
            for (var e : en.getValue().getStructures()) {
                if (e.structureId().replace("minecraft:", "").equals(target)) { set = en.getValue(); break; }
            }
            if (set != null) break;
        }
        if (set == null) { System.out.println("找不到 set"); System.exit(0); }
        int sr = Math.max(r, set.getPlacement() == null ? r : set.getPlacement().getSpacing() * 3);

        List<int[]> anchors = new ArrayList<>();
        for (int cx = -sr; cx <= sr; cx++)
            for (int cz = -sr; cz <= sr; cz++)
                if (set.getPlacementLike().isStructureChunk(seed, cx, cz)) anchors.add(new int[]{cx, cz});
        System.out.println(target + " 锚点数 = " + anchors.size());

        StructureManager2 mgr = StructureManager2.getInstance();
        StructureTemplateManager tmpl = StructureTemplateManager.getInstance();

        Map<String, int[]> stat = new LinkedHashMap<>();  // {实例, piece总数, 有实心方块, 差分为零}
        for (int[] a : anchors) {
            int cx = a[0], cz = a[1];
            mgr.clear();
            DensityRouterChunkGenerator genBase = new DensityRouterChunkGenerator(seed, dim);
            DensityRouterChunkGenerator genFull = new DensityRouterChunkGenerator(seed, dim);
            StructureManager2.DISABLED = true;
            genBase.generate(cx, cz);
            StructureManager2.DISABLED = false;
            genFull.generate(cx, cz);

            for (StructureStartLike sl : new ArrayList<>(mgr.getStartsForChunk(dim, cx, cz))) {
                if (!(sl instanceof StructureStart ss)) continue;
                if (!ss.getStructureId().replace("minecraft:", "").equals(target)) continue;
                BoundingBox bb = ss.getBoundingBox();
                if (bb == null) continue;
                // 按 start 包围盒补齐覆盖区块(与审查器一致)
                for (int bx = bb.minX >> 4; bx <= bb.maxX >> 4; bx++) {
                    for (int bz = bb.minZ >> 4; bz <= bb.maxZ >> 4; bz++) {
                        StructureManager2.DISABLED = true;
                        genBase.generate(bx, bz);
                        StructureManager2.DISABLED = false;
                        genFull.generate(bx, bz);
                    }
                }
                int[] s = stat.computeIfAbsent(ss.getStructureId(), k -> new int[4]);
                s[0]++;
                System.out.println("  实例 @ anchor(" + cx + "," + cz + ") startBox=["
                    + bb.minX + "," + bb.minY + "," + bb.minZ + " -> " + bb.maxX + "," + bb.maxY + "," + bb.maxZ
                    + "] pieces=" + ss.getPieces().size());
                for (PoolElementStructurePiece piece : ss.getPieces()) {
                    BoundingBox pb = piece.getBoundingBox();
                    if (pb == null) continue;
                    s[1]++;
                    int solid = solidCount(tmpl, piece);
                    if (solid > 0) s[2]++;
                    boolean diff = false;
                    outer:
                    for (int x = pb.minX; x <= pb.maxX; x++) {
                        for (int z = pb.minZ; z <= pb.maxZ; z++) {
                            Chunk fc = genFull.generate(x >> 4, z >> 4);
                            Chunk bc = genBase.generate(x >> 4, z >> 4);
                            if (fc == null || bc == null) continue;
                            for (int y = Math.max(pb.minY, minY); y <= Math.min(pb.maxY, minY + height - 1); y++) {
                                if (fc.getBlock(x & 15, y, z & 15) != bc.getBlock(x & 15, y, z & 15)) {
                                    diff = true; break outer;
                                }
                            }
                        }
                    }
                    if (diff) continue;
                    s[3]++;
                    // 差分为零 -> 打印细节用于归因
                    String tplId = piece.getElement() instanceof
                        com.CharunCore.server.worldgen.structure2.SinglePoolElement spe ? spe.getTemplateId() : "?";
                    boolean outsideStart = pb.minX < bb.minX || pb.maxX > bb.maxX
                        || pb.minY < bb.minY || pb.maxY > bb.maxY
                        || pb.minZ < bb.minZ || pb.maxZ > bb.maxZ;
                    boolean yOutOfWorld = pb.minY < minY || pb.maxY > minY + height - 1;
                    // 【关键】采样 piece 盒内 5 点, 看 genFull 到底放了什么。
                    // 若模板主材质(如 cobblestone)与该处基线地形恰好相同 -> 差分天然为 0,
                    // 属于"差分不可见"的假阳性, 不是真的没落位。
                    StringBuilder probe = new StringBuilder();
                    int sameAsTemplate = 0, sampled = 0;
                    for (int fx = pb.minX; fx <= pb.maxX; fx += Math.max(1, (pb.maxX - pb.minX) / 2)) {
                        for (int fz = pb.minZ; fz <= pb.maxZ; fz += Math.max(1, (pb.maxZ - pb.minZ) / 2)) {
                            for (int fy = pb.minY; fy <= pb.maxY; fy++) {
                                Chunk fc2 = genFull.generate(fx >> 4, fz >> 4);
                                Chunk bc2 = genBase.generate(fx >> 4, fz >> 4);
                                if (fc2 == null || bc2 == null) continue;
                                int st = fc2.getBlock(fx & 15, fy, fz & 15);
                                int bs = bc2.getBlock(fx & 15, fy, fz & 15);
                                if (fy == pb.minY && (fx == pb.minX || fz == pb.minZ)) {
                                    probe.append(String.format(" (%d,%d,%d)=%s/base=%s",
                                        fx, fy, fz,
                                        BlockStateHelper.getName(st),
                                        BlockStateHelper.getName(bs)));
                                }
                                sampled++;
                                if (st == bs && st != 0) sameAsTemplate++;
                            }
                        }
                    }
                    System.out.printf("    [断点] pieceBox=[%d,%d,%d->%d,%d,%d] 实心方块=%d tpl=%s 超出start=%b y越界=%b 与基线相同=%d/%d%n",
                        pb.minX, pb.minY, pb.minZ, pb.maxX, pb.maxY, pb.maxZ, solid, tplId,
                        outsideStart, yOutOfWorld, sameAsTemplate, sampled);
                    if (probe.length() > 0) System.out.println("      采样:" + probe);
                }
            }
        }
        System.out.println();
        stat.forEach((k, v) -> System.out.printf("  %-20s 实例=%d piece=%d 有实心方块=%d 差分为零=%d%n",
            k, v[0], v[1], v[2], v[3]));
        System.exit(0);
    }

    private static int solidCount(StructureTemplateManager tmpl, PoolElementStructurePiece piece) {
        if (!(piece.getElement() instanceof
                com.CharunCore.server.worldgen.structure2.SinglePoolElement spe)) return -1;
        StructureTemplate t = tmpl.getOrCreate(spe.getTemplateId());
        if (t == null) return -1;
        int solid = 0;
        for (var info : t.blocks()) {
            String n = BlockStateHelper.getName(info.blockStateId());
            if (n == null || n.equals("air") || n.endsWith(":air") || n.equals("structure_void")) continue;
            solid++;
        }
        return solid;
    }
}
