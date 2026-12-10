package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.structure2.MineshaftPieces;
import com.CharunCore.server.worldgen.structure2.StructureManager2;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * #48 度量探针：在指定区块矩形内统计矿井方块，可切换新旧支撑柱逻辑。
 *
 * <p>用法：{@code ProbeMineLog <seed> <x0> <z0> <x1> <z1> [legacy]}
 * 输出 {@code CNT {oak_log=.., oak_planks=.., ...}} 与 原木柱长分布。
 *
 * <p>★ 这是**对照真值档**用的：㉟ 记录真值在区块 -32..-1 内
 * {@code oak_log=879 / oak_planks≈2526}，可直接与输出比较。
 */
public final class ProbeMineLog {

    public static void main(String[] args) {
        long seed = Long.parseLong(args[0]);
        int x0 = Integer.parseInt(args[1]), z0 = Integer.parseInt(args[2]);
        int x1 = Integer.parseInt(args[3]), z1 = Integer.parseInt(args[4]);
        boolean legacy = args.length > 5 && args[5].startsWith("legacy");

        BlockStateHelper.init();
        new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);   // 走完整引导
        System.out.println("[ProbeMineLog] seed=" + seed + " 区块 x[" + x0 + ".." + x1 + "] z["
            + z0 + ".." + z1 + "] legacy=" + legacy);

        final int log = BlockStateHelper.getDefault("oak_log");
        final int planks = BlockStateHelper.getDefault("oak_planks");
        final int fence = BlockStateHelper.getDefault("oak_fence");
        final int chain = BlockStateHelper.getDefault("iron_chain");
        final int cobweb = BlockStateHelper.getDefault("cobweb");
        final int rail = BlockStateHelper.getDefault("rail");

        MineshaftPieces.setLegacyPillar(legacy);
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        StructureManager2.getInstance().clear();

        Map<Long, Chunk> chunks = new HashMap<>();
        for (int cx = x0; cx <= x1; cx++)
            for (int cz = z0; cz <= z1; cz++)
                chunks.put(WorldGenLevel.key(cx, cz), gen.generate(cx, cz));

        Map<String, Integer> cnt = new TreeMap<>();
        Map<Integer, Integer> hist = new TreeMap<>();   // 柱长 -> 根数
        for (Chunk c : chunks.values()) {
            for (int rx = 0; rx < 16; rx++)
                for (int rz = 0; rz < 16; rz++) {
                    int run = 0;
                    for (int y = -64; y <= 319; y++) {
                        int st = c.getBlock(rx, y, rz);
                        if (st == log) { cnt.merge("oak_log", 1, Integer::sum); run++; }
                        else {
                            if (run > 0) hist.merge(run, 1, Integer::sum);
                            run = 0;
                            if (st == planks) cnt.merge("oak_planks", 1, Integer::sum);
                            else if (st == fence) cnt.merge("oak_fence", 1, Integer::sum);
                            else if (st == chain) cnt.merge("iron_chain", 1, Integer::sum);
                            else if (st == cobweb) cnt.merge("cobweb", 1, Integer::sum);
                            else if (st == rail) cnt.merge("rail", 1, Integer::sum);
                        }
                    }
                    if (run > 0) hist.merge(run, 1, Integer::sum);
                }
        }
        MineshaftPieces.setLegacyPillar(false);
        System.out.println("CNT " + cnt);
        System.out.println("HIST " + hist);
        System.exit(0);
    }

    private ProbeMineLog() {}
}
