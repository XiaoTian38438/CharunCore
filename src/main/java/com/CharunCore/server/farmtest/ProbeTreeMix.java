package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * #117 诊断：`birch_log` 167% / `birch_leaves` 157% 到底是「**选择器选错**」还是「**树没放成**」。
 *
 * <p>线索：`forest` 只有一个树特征 `trees_birch_and_oak_leaf_litter`，它的 `random_selector` 是
 * `fallen_birch 0.0025 / birch 0.2 / fancy_oak 0.1 / fallen_oak 0.0125 / default=oak`，
 * 即 **birch ≈ 20%**。但真值 324 区块里 `birch_log 140 / oak_log 943`（**12.9%**），
 * 我方 `234 / 742`（**24.0%**）—— 两边都不是 20%，说明还有别的因素。
 *
 * <p>做法：开 `-Dcharun.featureTrace=true` 生成若干区块，读 `FeaturePipeline.TRACE_EXEC`
 * （每个 placed 特征被调用次数）⇒ 得到**我方实际选择分布**；
 * 与"我方实际落下的 birch/oak 原木数"对比，就能区分：
 * <ul>
 *   <li>选择分布 ≈ 20% 且原木比 ≈ 24% ⇒ 选择器没问题，问题在**树的空间检查/落位**；</li>
 *   <li>选择分布本身就偏 birch ⇒ 选择器/放置链有问题。</li>
 * </ul>
 *
 * <p>用法：{@code ProbeTreeMix [chunks=12] [seed=1234567] [start=-12]}（需带 -Dcharun.featureTrace=true）
 */
public final class ProbeTreeMix {

    private static final String[] KEYS = {
        "birch_bees_0002_leaf_litter", "oak_bees_0002_leaf_litter",
        "fancy_oak_bees_0002_leaf_litter", "fallen_birch_tree", "fallen_oak_tree",
        "trees_birch_and_oak_leaf_litter"
    };

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 12;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = args.length > 2 ? Integer.parseInt(args[2]) : -n;
        System.out.println("FEATURE_TRACE = " + FeaturePipeline.FEATURE_TRACE
            + "（必须为 true，用 -Dcharun.featureTrace=true）");

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        int birchLog = BlockStateHelper.getDefault("birch_log");
        int oakLog = BlockStateHelper.getDefault("oak_log");
        int birchLeaves = BlockStateHelper.getDefault("birch_leaves");
        int oakLeaves = BlockStateHelper.getDefault("oak_leaves");
        int leafLitter = BlockStateHelper.getDefault("leaf_litter");

        long bl = 0, ol = 0, bleaf = 0, oleaf = 0, litter = 0;
        int chunks = 0;
        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                Chunk c = gen.generate(cx, cz);
                chunks++;
                for (int y = -64; y < 200; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            int s = c.getBlock(x, y, z);
                            if (s == birchLog) bl++;
                            else if (s == oakLog) ol++;
                            else if (s == birchLeaves) bleaf++;
                            else if (s == oakLeaves) oleaf++;
                            else if (s == leafLitter) litter++;
                        }
                    }
                }
            }
        }

        System.out.println("=== 区块 " + chunks + " ===");
        System.out.println("--- placed 特征执行次数（TRACE_EXEC）---");
        List<Map.Entry<String, Integer>> hits = new ArrayList<>();
        for (Map.Entry<String, Integer> e : FeaturePipeline.TRACE_EXEC.entrySet()) {
            for (String k : KEYS) {
                if (e.getKey().equals(k)) { hits.add(e); break; }
            }
        }
        hits.sort((a, b) -> b.getValue() - a.getValue());
        for (Map.Entry<String, Integer> e : hits) {
            System.out.printf("  %-40s exec=%d  blocks=%d%n", e.getKey(), e.getValue(),
                FeaturePipeline.TRACE_BLOCKS.getOrDefault(e.getKey(), 0));
        }
        System.out.println("--- 我方实际落块 ---");
        System.out.printf("  birch_log=%d  oak_log=%d  birch_leaves=%d  oak_leaves=%d  leaf_litter=%d%n",
            bl, ol, bleaf, oleaf, litter);
        System.out.printf("  birch 原木占比 = %.1f%%（真值 324 区块为 12.9%%）%n",
            100.0 * bl / Math.max(1, bl + ol));
        System.out.flush();
        System.exit(0);
    }

    private ProbeTreeMix() {}
}
