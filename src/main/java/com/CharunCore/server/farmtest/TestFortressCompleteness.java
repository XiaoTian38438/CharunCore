package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureSelectionEntry;
import com.CharunCore.server.worldgen.structure2.StructureSet;

import java.util.HashSet;
import java.util.Set;

/**
 * 【#181】下界要塞"不连接且不完全"：**区块生成顺序不应影响最终方块**。
 *
 * <p>先做的对拍证明几何没问题：seed 1234567、锚点区块 (100,-50) ⇒ 我方
 * 44 件、包围盒 `1523..1698 / 49..64 / -864..-766`，与原版 harness `VanillaFortress` **逐值一致**。
 * 既然几何对，问题只能出在**落块**：分件跨 ~11×7 区块，若允许写进"还没生成的邻居区块"，
 * 那部分方块会在邻居自己生成时被地形覆盖 ⇒ 走廊断口、整体残缺。
 *
 * <p>本用例先按放置规则找一个**真的**要塞锚点（不是手挑的坐标），
 * 然后在它覆盖范围内取 6×6 区块，**正序**与**逆序**各生成一遍，
 * 比较 `nether_bricks` 的坐标集合：两次必须完全相同且非空。
 * 红测 `-Dcharun.legacyStructWrite=true` 恢复"允许写 ±1 区块"⇒ 两个集合会不同。
 */
public final class TestFortressCompleteness {

    private static final long SEED = 1234567L;
    private static final int N = 6;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.THE_NETHER, 0, 200, 0);
        FarmHarness.section("#181 下界要塞落块（生成顺序不应影响结果）");

        int brick = BlockStateHelper.getDefault("nether_bricks");
        h.expect("nether_bricks state 有效", brick > 0);

        int[] anchor = findFortressAnchor(brick);
        h.note(anchor == null ? "找不到要塞锚点" : "要塞锚点区块 = (" + anchor[0] + "," + anchor[1] + ")");
        h.expect("★ 能按放置规则找到一个要塞锚点", anchor != null);
        if (anchor == null) { h.report("#181 下界要塞落块"); return; }

        int baseCx = anchor[0] + 1, baseCz = anchor[1] + 1;
        Set<Long> forward = genOrder(brick, baseCx, baseCz, true);
        Set<Long> backward = genOrder(brick, baseCx, baseCz, false);

        int onlyF = 0, onlyB = 0;
        for (long k : forward) if (!backward.contains(k)) onlyF++;
        for (long k : backward) if (!forward.contains(k)) onlyB++;
        h.note("正序 " + forward.size() + " 块 / 逆序 " + backward.size()
            + " 块；只正序有 " + onlyF + "，只逆序有 " + onlyB);

        h.expect("★ 窗口里确实有要塞砖块（正序 " + forward.size() + " 块）", forward.size() > 200);
        h.expect("★★ 两种生成顺序得到**相同**的砖块集合（差异 " + (onlyF + onlyB) + " 块）",
            onlyF == 0 && onlyB == 0);

        FarmHarness.teardownAll();
        h.report("#181 下界要塞落块");
    }

    /** 按放置规则枚举候选锚点，逐个真生成一区块，找出第一个确实落了要塞砖的。 */
    private static int[] findFortressAnchor(int brick) {
        for (StructureSet set : StructureSet.loadAll().values()) {
            if (set == null || set.getRings() != null) continue;
            boolean fort = false;
            for (StructureSelectionEntry e : set.getStructures()) {
                if (e.structureId().contains("fortress")) { fort = true; break; }
            }
            if (!fort) continue;
            int tried = 0;
            for (int cx = -64; cx <= 64 && tried < 60; cx++) {
                for (int cz = -64; cz <= 64 && tried < 60; cz++) {
                    if (!set.getPlacementLike().isStructureChunk(SEED, cx, cz)) continue;
                    tried++;
                    if (chunkHasBricks(cx, cz, brick)) return new int[]{cx, cz};
                }
            }
        }
        return null;
    }

    private static boolean chunkHasBricks(int cx, int cz, int brick) {
        FarmHarness.teardownAll();
        StructureManager2.getInstance().clear();
        Chunk c = new DensityRouterChunkGenerator(SEED, DimensionType.THE_NETHER).generate(cx, cz);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = 36; y <= 90; y++) {
                    if (c.getBlock(x, y, z) == brick) return true;
                }
            }
        }
        return false;
    }

    private static Set<Long> genOrder(int brick, int baseCx, int baseCz, boolean forward) {
        FarmHarness.teardownAll();
        StructureManager2 mgr = StructureManager2.getInstance();
        mgr.clear();
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(SEED, DimensionType.THE_NETHER);
        Set<Long> out = new HashSet<>();
        for (int i = 0; i < N * N; i++) {
            int idx = forward ? i : (N * N - 1 - i);
            int cx = baseCx + idx % N;
            int cz = baseCz + idx / N;
            Chunk c = gen.generate(cx, cz);
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    for (int y = 36; y <= 90; y++) {
                        if (c.getBlock(x, y, z) == brick) {
                            out.add(((long) ((cx << 4) + x) << 32)
                                ^ (((cz << 4) + z) & 0xFFFFFFFFL) ^ ((long) y << 8));
                        }
                    }
                }
            }
        }
        return out;
    }
}
