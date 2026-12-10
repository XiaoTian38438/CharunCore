package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

import java.util.HashMap;
import java.util.Map;

/**
 * #46：废弃矿井的挖空方块必须是 {@code CAVE_AIR}，不是 {@code AIR}。
 *
 * <h2>根因（字节码证据，非推测）</h2>
 * 原版 {@code StructurePiece}（混淆 {@code ffs}）定义
 * <pre>
 *   protected static final BlockState CAVE_AIR = Blocks.CAVE_AIR.defaultBlockState();
 * </pre>
 * 矿井的四个分件内部类全部引用该继承字段（{@code javap -c} 统计 {@code getstatic ffs.e}）：
 * <pre>
 *   fhs$a MineShaftCorridor  : 10 次
 *   fhs$b MineShaftCrossing  : 15 次
 *   fhs$d MineShaftRoom      :  5 次
 *   fhs$e MineShaftStairs    :  6 次
 * </pre>
 * 即原版走廊/交叉口/房间/楼梯的内腔一律挖成 {@code CAVE_AIR}。
 *
 * <p>项目旧实现在 {@code MineshaftPieces} 的四个 build* 方法里写 {@code int air = 0;}
 * （stateId 0 = 普通空气），于是 6x6 区块内 {@code cave_air} 产出恒为 <b>0</b>，
 * 而真值 <b>7911</b> 格 —— 占 #46 缺口 onlyTruth 的 64%（12283 中的 7732）。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 真实生成区域（6x6 区块）里 {@code cave_air} 产出 &gt; 0（旧实现恒 0）；</li>
 *   <li>★ 矿井伴生方块仍在（木板 &gt; 100），证明挖空改动没把结构改坏；</li>
 *   <li>★ 蛛网仍在（&gt; 10）—— 回归 {@code isAirLike} 读取侧：若只改写入不改读取，
 *       蛛网会因"目标格是 cave_air 而非 air"全部落空，实测会从 28 掉到 0。</li>
 * </ol>
 *
 * <p>红测：把 {@code MineshaftPieces} 的 {@code int air = CAVE_AIR;} 还原成 {@code int air = 0;}
 * → 断言 1 打挂（cave_air 归 0）。
 */
public final class TestMineshaftCaveAir {

    private static final long SEED = 1234567L;
    private static final int GRID = 6;

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#46 矿井挖空必须写 CAVE_AIR");

        // 注意：不能用 static final 缓存 stateId（类加载早于 BlockStateHelper.init()）。
        final int caveAir = BlockStateHelper.getDefault("cave_air");
        final int oakPlanks = BlockStateHelper.getDefault("oak_planks");
        final int cobweb = BlockStateHelper.getDefault("cobweb");
        final int air = 0;

        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);

        Map<Long, Chunk> chunks = new HashMap<>();
        for (int cx = 0; cx < GRID; cx++) {
            for (int cz = 0; cz < GRID; cz++) {
                chunks.put((((long) cx) << 32) | (cz & 0xFFFFFFFFL), gen.generate(cx, cz));
            }
        }

        long nCaveAir = 0, nAir = 0, nPlanks = 0, nCobweb = 0;
        for (Chunk c : chunks.values()) {
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    for (int y = -64; y < 320; y++) {
                        int st = c.getBlock(lx, y, lz);
                        if (st == caveAir) nCaveAir++;
                        else if (st == air) nAir++;
                        else if (st == oakPlanks) nPlanks++;
                        else if (st == cobweb) nCobweb++;
                    }
                }
            }
        }

        h.note(GRID + "x" + GRID + " 区块：cave_air=" + nCaveAir + " air=" + nAir
            + " oak_planks=" + nPlanks + " cobweb=" + nCobweb);

        h.expect("★ 矿井挖空产出 cave_air > 0（旧实现写 air，恒 0；实测 " + nCaveAir + "）",
            nCaveAir > 0);
        h.expect("矿井木板仍在（> 100，实测 " + nPlanks + "）", nPlanks > 100);
        h.expect("★ 蛛网仍在（> 10，实测 " + nCobweb + "）—— 回归 isAirLike 读取侧",
            nCobweb > 10);

        h.report("#46 矿井挖空方块类型");
    }

    private TestMineshaftCaveAir() {}
}
