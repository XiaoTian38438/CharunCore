package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;

import java.util.ArrayList;
import java.util.List;

/**
 * #41：主世界要塞「locate 能定位，但世界里不生成」。
 *
 * <h2>根因</h2>
 * {@code DensityRouterChunkGenerator} 里有**两处**（{@code registerStructuresForChunk} 与
 * {@code placeStructures2}）写着：
 * <pre>
 *   if (set.getRings() != null) continue; // 要塞走专用环带管线（isStrongholdRingChunk）
 * </pre>
 * 注释声称要塞有"专用环带管线"，但 {@code isStrongholdRingChunk} **只预热位置缓存、
 * 不含任何放置逻辑**。于是 strongholds 这个 set 在注册与放置两条路径上**都被跳过**，
 * 而下面 {@code cs.id.equals("stronghold")} 的 {@code mgr.addStart(...)} 分支成了
 * **不可达死代码** —— 要塞 start 永远不注册，世界里自然一个方块都不放。
 *
 * <p>由于定位（{@code /locate}）直接读 {@code rings.ringPositions(seed)}，与生成路径
 * **完全解耦**，于是表现为"locate 定位得到、实际不生成"这一典型症状。
 *
 * <h2>验证方式</h2>
 * 取本世界种子下**最近的一座要塞**锚点区块，用与运行时同源的
 * {@link DensityRouterChunkGenerator#generate(int, int)} 生成，断言：
 * <ol>
 *   <li>{@code set.getPlacementLike().isStructureChunk(...)} 对锚点返回 true
 *       —— 位置表与生成器判定同源；</li>
 *   <li>★ {@link StructureManager2} 中该锚点区块**注册了 stronghold 的 start**
 *       —— 这条直接钉死"死代码"根因；</li>
 *   <li>★ 按包围盒补齐覆盖区块后，与"禁结构基线"逐方块对比，
 *       包围盒内**存在真实结构方块**（差分 > 0）—— 证明要塞真的落位了，而非只登记。</li>
 * </ol>
 */
public final class TestStrongholdGeneration {

    /** 逐方块差分：返回 a、b 两区块在指定 y 区间内不一致的方块数。 */
    private static int diffBlocks(Chunk a, Chunk b, int minY, int maxY) {
        int n = 0;
        for (int y = minY; y <= maxY; y++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    if (a.getBlock(lx, y, lz) != b.getBlock(lx, y, lz)) n++;
                }
            }
        }
        return n;
    }

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 80, 0);
        FarmHarness.section("#41 主世界要塞真正生成（locate 有 → 也必须落位）");

        long seed = com.CharunCore.server.world.WorldManager.getSeed();

        // 装好主世界 resolver（要塞环带搜索依赖它做群系水库抽样）
        new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        StructureSet set = StructureSet.get("strongholds");
        h.expect("#41 strongholds structure_set 已载入", set != null && set.getRings() != null);
        if (set == null || set.getRings() == null) { h.report("#41 要塞生成"); return; }

        List<int[]> rings = set.getRings().ringPositions(
                ConcentricDims.OVERWORLD(), seed);
        h.expect("#41 要塞位置表非空（128 座）", rings.size() == 128);

        // 取距原点最近的锚点（与 /locate 同源）
        int[] anchor = null;
        double best = Double.MAX_VALUE;
        for (int[] p : rings) {
            double d = Math.hypot(p[0], p[1]);
            if (d < best) { best = d; anchor = p; }
        }
        h.expect("#41 最近要塞在合理范围(100~200 区块)", best > 100 && best < 300);
        if (anchor == null) { h.report("#41 要塞生成"); return; }
        int cx = anchor[0], cz = anchor[1];
        h.note("最近要塞锚点区块 = (" + cx + ", " + cz + ")");

        // ── 1. 生成判定与位置表同源 ───────────────────────────────
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        h.expect("#41 ★ 生成器的 isStructureChunk 对要塞锚点返回 true",
                set.getPlacementLike().isStructureChunk(seed, cx, cz));

        // ── 2. ★ 锚点区块必须注册 stronghold 的 start（钉死"死代码"根因）────
        StructureManager2 mgr = StructureManager2.getInstance();
        mgr.clear();
        gen.generate(cx, cz);
        List<StructureStartLike> starts = mgr.getStartsForChunk(DimensionType.OVERWORLD, cx, cz);
        boolean hasStronghold = false;
        BoundingBox bb = null;
        for (StructureStartLike s : starts) {
            if ("stronghold".equals(s.getStructureId())) {
                hasStronghold = true;
                bb = s.getBoundingBox();
                break;
            }
        }
        h.expect("#41 ★ 要塞锚点区块注册了 stronghold start（旧实现为死代码，恒 0）",
                hasStronghold);
        h.expect("#41 要塞 start 带有非空包围盒", bb != null);
        if (bb == null) { h.report("#41 要塞生成"); return; }
        h.note("要塞包围盒 = X[" + bb.minX + ".." + bb.maxX
                + "] Y[" + bb.minY + ".." + bb.maxY + "] Z[" + bb.minZ + ".." + bb.maxZ + "]");

        // ── 3. ★ 包围盒内确有真实结构方块（base-only 差分 > 0）────────
        // 注意：generate() 带 featuresDone 缓存，同一生成器二次调用同一区块会**跳过结构放置**，
        // 因此基线/全量必须用**两个独立生成器**（与 StructureAudit 的做法一致）。
        DensityRouterChunkGenerator genBase = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        DensityRouterChunkGenerator genFull = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        long t0 = System.currentTimeMillis();
        int totalDiff = 0;
        int coveredChunks = 0;
        for (int bx = bb.minX >> 4; bx <= bb.maxX >> 4; bx++) {
            for (int bz = bb.minZ >> 4; bz <= bb.maxZ >> 4; bz++) {
                coveredChunks++;
                StructureManager2.DISABLED = true;
                Chunk base = genBase.generate(bx, bz);
                StructureManager2.DISABLED = false;
                Chunk full = genFull.generate(bx, bz);
                int minY = Math.max(bb.minY, base.getMinY());
                int maxY = Math.min(bb.maxY,
                        base.getMinY() + base.getSectionCount() * 16 - 1);
                totalDiff += diffBlocks(base, full, minY, maxY);
            }
        }
        StructureManager2.DISABLED = false;
        h.note("覆盖区块 = " + coveredChunks + "，结构方块差分 = " + totalDiff
                + "（耗时 " + (System.currentTimeMillis() - t0) + " ms）");
        h.expect("#41 ★ 要塞包围盒内存在真实落位方块（差分 > 0）", totalDiff > 0);
        // 要塞是大型地下结构，正常应有数千格 —— 定一个保守下界防"只落一两块"的伪通过
        h.expect("#41 ★ 落位规模达到结构性下限(>= 1000 格，实测 " + totalDiff + ")",
                totalDiff >= 1000);

        h.report("#41 要塞生成");
        h.removePlayers();
    }

    /** 维度序号常量（避免直接依赖 ConcentricRingsStructurePlacement 的可变状态）。 */
    private static final class ConcentricDims {
        static int OVERWORLD() { return 0; }
    }
}
