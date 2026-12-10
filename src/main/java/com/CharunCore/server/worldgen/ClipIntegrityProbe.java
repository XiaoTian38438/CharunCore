package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;

import java.util.ArrayList;

/**
 * 落位完整性对照探针。
 *
 * <p>目的: 回答"裁剪版落位方块数比去重版少, 到底是<b>丢块</b>还是<b>审查生成次序的假象</b>"。
 *
 * <p>关键点: {@code StructureAudit} 逐区块调 {@code gen.generate(bx,bz)}, 每次以 (bx,bz)
 * 为窗口中心。{@code WorldGenLevel} 的写入窗口是 3x3, 所以一次生成实际会把结构写进
 * (bx±1, bz±1)。去重版"每个 piece 只写一次"时, 这次写入会落在 3x3 窗口覆盖到的所有
 * 区块里; 而区块缓存命中后不会重算。于是<b>去重版会把邻块的方块也一次填满</b>,
 * 裁剪版则要求邻块自己以中心身份生成时才补上。
 *
 * <p>本探针做两轮统计, 同一套生成器:
 * <ol>
 *   <li>轮 A(仿审查): 按包围盒行序 generate。复现审查器口径。</li>
 *   <li>轮 B(仿真实): 以结构包围盒<b>外扩 1 圈</b>行序 generate, 保证每个目标区块都
 *       至少以中心身份生成过一次。这是真实游戏里区块被玩家逐步加载的情形。</li>
 * </ol>
 * 若轮 B 的差分方块数 >= 轮 A 且接近模板实心总量, 说明裁剪版没丢块, 只是审查口径失真。
 */
public class ClipIntegrityProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        com.CharunCore.server.world.light.LightEngine.init();

        long seed = 1234567L;
        DimensionType dim = DimensionType.OVERWORLD;
        String want = args.length > 0 ? args[0] : "village";

        if (args.length > 1 && args[1].equals("--all")) {
            var anchors = findAllAnchors(seed, want);
            System.out.println("找到 " + anchors.size() + " 个 " + want + " 锚点");
            System.out.println("锚点        轮A(审计)  轮B(真实)  轮C(仅bbox)");
            for (int[] a : anchors) {
                int[] r = measureTri(seed, dim, want, a[0], a[1]);
                if (r == null) continue;
                System.out.printf("锚点(%d,%d)  轮A=%d  轮B=%d  轮C=%d%n", a[0], a[1], r[0], r[1], r[2]);
            }
            System.exit(0);
        }

        int cx, cz;
        if (args.length > 2) {
            cx = Integer.parseInt(args[1]);
            cz = Integer.parseInt(args[2]);
        } else {
            int[] a = findAnchor(seed, want);
            if (a == null) { System.out.println("搜索区内找不到 " + want + " 锚点"); System.exit(0); }
            cx = a[0]; cz = a[1];
            System.out.println("自动定位锚点: (" + cx + "," + cz + ")");
        }
        int[] r = measureTri(seed, dim, want, cx, cz);
        if (r == null) System.exit(0);
        System.out.println();
        System.out.println("解读: 轮B/C 显著高于轮A -> 差异来自审查生成次序, 非丢块;");
        System.out.println("      三轮一致且等于模板实心总量 -> 无丢块无重复。");
        System.exit(0);
    }

    /**
     * 对单个 (cx,cz) 锚点做三轮差分测量, 返回 {轮A, 轮B, 轮C}。
     * 生成器每轮重置, 保证互不污染。
     */
    private static int[] measureTri(long seed, DimensionType dim, String want, int cx, int cz) {
        var mgr = StructureManager2.getInstance();
        mgr.clear();
        DensityRouterChunkGenerator genFull = new DensityRouterChunkGenerator(seed, dim);
        DensityRouterChunkGenerator genBase = new DensityRouterChunkGenerator(seed, dim);

        StructureManager2.DISABLED = true;
        genBase.generate(cx, cz);
        StructureManager2.DISABLED = false;
        genFull.generate(cx, cz);

        StructureStartLike target = null;
        for (StructureStartLike sl : new ArrayList<>(mgr.getStartsForChunk(dim, cx, cz))) {
            if (sl.getStructureId() != null && sl.getStructureId().contains(want)) { target = sl; break; }
        }
        if (target == null) {
            System.out.println("未找到 start: " + want + " @ (" + cx + "," + cz + ")");
            return null;
        }
        BoundingBox bb = target.getBoundingBox();
        System.out.println("结构=" + target.getStructureId()
            + "  锚点=(" + cx + "," + cz + ")"
            + "  bb=[" + bb.minX + ".." + bb.maxX + "] x [" + bb.minZ + ".." + bb.maxZ + "]"
            + "  区块范围 x[" + (bb.minX >> 4) + ".." + (bb.maxX >> 4) + "]"
            + " z[" + (bb.minZ >> 4) + ".." + (bb.maxZ >> 4) + "]");

        // ---- 轮 A: 仿审查器口径(严格按 bbox 行序) ----
        genFull.purgeChunkCache(new ArrayList<>(genFull.chunkCacheKeys()));
        genBase.purgeChunkCache(new ArrayList<>(genBase.chunkCacheKeys()));
        StructureManager2.DISABLED = true;
        genBase.generate(cx, cz);
        StructureManager2.DISABLED = false;
        genFull.generate(cx, cz);
        for (int bx = bb.minX >> 4; bx <= bb.maxX >> 4; bx++)
            for (int bz = bb.minZ >> 4; bz <= bb.maxZ >> 4; bz++) {
                StructureManager2.DISABLED = true;
                genBase.generate(bx, bz);
                StructureManager2.DISABLED = false;
                genFull.generate(bx, bz);
            }
        int diffA = countDiff(genFull, genBase, bb, dim);
        System.out.println("轮A(仿审查, 严格bbox行序)     差分方块=" + diffA);

        // ---- 轮 B: 外扩 1 圈, 保证每个目标区块都以中心身份生成过(仿真实加载) ----
        genFull.purgeChunkCache(new ArrayList<>(genFull.chunkCacheKeys()));
        genBase.purgeChunkCache(new ArrayList<>(genBase.chunkCacheKeys()));
        int x0 = (bb.minX >> 4) - 1, x1 = (bb.maxX >> 4) + 1;
        int z0 = (bb.minZ >> 4) - 1, z1 = (bb.maxZ >> 4) + 1;
        for (int bx = x0; bx <= x1; bx++)
            for (int bz = z0; bz <= z1; bz++) {
                StructureManager2.DISABLED = true;
                genBase.generate(bx, bz);
                StructureManager2.DISABLED = false;
                genFull.generate(bx, bz);
            }
        int diffB = countDiff(genFull, genBase, bb, dim);
        System.out.println("轮B(外扩1圈, 仿真实加载)     差分方块=" + diffB);

        // ---- 轮 C: 逐区块中心生成(最保守: 每次只生成目标区块本身, 不动别的) ----
        genFull.purgeChunkCache(new ArrayList<>(genFull.chunkCacheKeys()));
        genBase.purgeChunkCache(new ArrayList<>(genBase.chunkCacheKeys()));
        for (int bx = (bb.minX >> 4); bx <= (bb.maxX >> 4); bx++)
            for (int bz = (bb.minZ >> 4); bz <= (bb.maxZ >> 4); bz++) {
                StructureManager2.DISABLED = true;
                genBase.generate(bx, bz);
                StructureManager2.DISABLED = false;
                genFull.generate(bx, bz);
            }
        int diffC = countDiff(genFull, genBase, bb, dim);
        System.out.println("轮C(仅bbox内区块)            差分方块=" + diffC);

        return new int[]{diffA, diffB, diffC};
    }


    /** 在 villages set 的候选结构区块里找一个真有 start 的锚点。 */
    private static int[] findAnchor(long seed, String setKeyFragment) {
        var sets = StructureSet.loadAll();
        StructureSet set = null;
        for (var en : sets.entrySet()) {
            if (en.getKey().contains(setKeyFragment)) { set = en.getValue(); break; }
        }
        if (set == null) {
            System.out.println("找不到 set: " + setKeyFragment + "  可用: ");
            for (var en : sets.entrySet()) System.out.println("   " + en.getKey());
            return null;
        }
        if (set.getPlacementLike() == null) return null;
        var mgr = StructureManager2.getInstance();
        int sr = 40;
        for (int x = -sr; x <= sr; x++) {
            for (int z = -sr; z <= sr; z++) {
                if (!set.getPlacementLike().isStructureChunk(seed, x, z)) continue;
                mgr.clear();
                DensityRouterChunkGenerator g = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
                g.generate(x, z);
                for (StructureStartLike sl : mgr.getStartsForChunk(DimensionType.OVERWORLD, x, z)) {
                    if (sl.getStructureId() != null && sl.getStructureId().contains(setKeyFragment)) {
                        return new int[]{x, z};
                    }
                }
            }
        }
        return null;
    }

    /** 枚举搜索区内全部 village 锚点(去重), 供多样本对照。 */
    public static java.util.List<int[]> findAllAnchors(long seed, String setKeyFragment) {
        var sets = StructureSet.loadAll();
        StructureSet set = null;
        for (var en : sets.entrySet()) {
            if (en.getKey().contains(setKeyFragment)) { set = en.getValue(); break; }
        }
        java.util.List<int[]> out = new ArrayList<>();
        if (set == null || set.getPlacementLike() == null) return out;
        var mgr = StructureManager2.getInstance();
        java.util.Set<String> seenBbox = new java.util.HashSet<>();
        int sr = 40;
        for (int x = -sr; x <= sr; x++) {
            for (int z = -sr; z <= sr; z++) {
                if (!set.getPlacementLike().isStructureChunk(seed, x, z)) continue;
                mgr.clear();
                DensityRouterChunkGenerator g = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
                g.generate(x, z);
                for (StructureStartLike sl : mgr.getStartsForChunk(DimensionType.OVERWORLD, x, z)) {
                    if (sl.getStructureId() == null || !sl.getStructureId().contains(setKeyFragment)) continue;
                    BoundingBox b = sl.getBoundingBox();
                    String k = b == null ? ("@" + x + "," + z)
                        : (b.minX + "," + b.minZ + "," + b.maxX + "," + b.maxZ);
                    if (seenBbox.add(k)) out.add(new int[]{x, z});
                }
            }
        }
        return out;
    }

    private static int countDiff(DensityRouterChunkGenerator full, DensityRouterChunkGenerator base,
                                 BoundingBox bb, DimensionType dim) {
        int placed = 0;
        int minY = dim.minY, maxY = dim.minY + dim.height - 1;
        for (int x = bb.minX; x <= bb.maxX; x++) {
            for (int z = bb.minZ; z <= bb.maxZ; z++) {
                Chunk fc = full.generate(x >> 4, z >> 4);
                Chunk bc = base.generate(x >> 4, z >> 4);
                if (fc == null || bc == null) continue;
                for (int y = Math.max(bb.minY, minY); y <= Math.min(bb.maxY, maxY); y++) {
                    if (fc.getBlock(x & 15, y, z & 15) != bc.getBlock(x & 15, y, z & 15)) placed++;
                }
            }
        }
        return placed;
    }
}
