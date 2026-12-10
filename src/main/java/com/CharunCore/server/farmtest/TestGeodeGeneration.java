package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.FeatureDecoration;
import com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists;

import java.util.HashMap;
import java.util.Map;

/**
 * #46 续 5：晶洞（amethyst_geode）改走 JSON 管线后必须有产出。
 *
 * <h2>根因（两个，实测确认）</h2>
 * <ol>
 *   <li>{@code FeatureTypes} 的 switch 里<b>没有 geode 分支</b> —— configured_feature
 *       {@code amethyst_geode.json} 走管线时落到 default，记 unsupported；</li>
 *   <li>旧快管线里晶洞由 {@code AmethystGeodeGenerator} 硬编码驱动，自带
 *       <b>错误种子</b> {@code featureRandom(decorationSeed, 9, 0)}（原版用全局特征索引，
 *       step=2）以及 {@code rng.nextInt(24) != 0} 闸门 —— 实测 6×6 区块产出恒 0。</li>
 * </ol>
 *
 * <h2>修法</h2>
 * 在 {@code FeatureTypes} 实现 {@code geode}（对照原版 {@code GeodeFeature}，混淆 {@code eyd}，
 * 逐条按 {@code javap -c} 字节码翻译），并让
 * {@code DensityRouterChunkGenerator.placeFeatures} 用真实 decorationSeed +
 * {@link FeatureDecoration#globalIndex} 得到的全局索引（step={@link BiomeFeatureLists#GEODE_STEP}）
 * 驱动 {@code FeaturePipeline.place("amethyst_geode", ...)}。
 *
 * <h2>断言</h2>
 * <ol>
 *   <li>机制级：{@code GEODE_STEP == 2}；全局表里登记了 amethyst_geode（否则管线不跑）；</li>
 *   <li>产出：6×6 区块内 smooth_basalt / calcite / amethyst_block 三种标志方块均 &gt; 0；</li>
 *   <li>反测（{@code -Dcharun.noGeodePipeline}）：三者归 0，证明方块确实来自新管线。</li>
 * </ol>
 */
public final class TestGeodeGeneration {

    private static final long SEED = 20251012L;
    private static final int GRID = 6;

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#46 晶洞必须走 JSON 管线产出");

        h.expect("机制级：GEODE_STEP == 2（原版 UNDERGROUND_DECORATION）",
            BiomeFeatureLists.GEODE_STEP == 2);

        int idx = FeatureDecoration.globalIndex("amethyst_geode", BiomeFeatureLists.GEODE_STEP);
        h.note("amethyst_geode 在 step 2 的全局索引 = " + idx);
        h.expect("机制级：全局表含 amethyst_geode(step2)，否则管线不执行", idx >= 0);

        // 注意：不能用 static final 缓存 stateId（类加载早于 BlockStateHelper.init()）。
        final int smoothBasalt = BlockStateHelper.getDefault("smooth_basalt");
        final int calcite = BlockStateHelper.getDefault("calcite");
        final int amethyst = BlockStateHelper.getDefault("amethyst_block");
        final int smallBud = BlockStateHelper.getDefault("small_amethyst_bud");
        final int medBud = BlockStateHelper.getDefault("medium_amethyst_bud");
        final int largeBud = BlockStateHelper.getDefault("large_amethyst_bud");
        final int cluster = BlockStateHelper.getDefault("amethyst_cluster");

        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        Map<Long, Chunk> chunks = new HashMap<>();
        for (int cx = 0; cx < GRID; cx++) {
            for (int cz = 0; cz < GRID; cz++) {
                chunks.put((((long) cx) << 32) | (cz & 0xFFFFFFFFL), gen.generate(cx, cz));
            }
        }

        long nSmooth = 0, nCalcite = 0, nAmethyst = 0, nBuds = 0;
        for (Chunk c : chunks.values()) {
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    for (int y = -64; y < 64; y++) {
                        int st = c.getBlock(lx, y, lz);
                        if (st == smoothBasalt) nSmooth++;
                        else if (st == calcite) nCalcite++;
                        else if (st == amethyst) nAmethyst++;
                        else if (st == smallBud || st == medBud
                                 || st == largeBud || st == cluster) nBuds++;
                    }
                }
            }
        }

        h.note(GRID + "x" + GRID + " 区块 y=-64..63：smooth_basalt=" + nSmooth
            + " calcite=" + nCalcite + " amethyst_block=" + nAmethyst + " buds/cluster=" + nBuds);

        boolean pipelineOn = System.getProperty("charun.noGeodePipeline") == null;
        if (pipelineOn) {
            h.expect("晶洞外层 smooth_basalt > 0（实测 " + nSmooth + "）", nSmooth > 0);
            h.expect("晶洞中层 calcite > 0（实测 " + nCalcite + "）", nCalcite > 0);
            h.expect("晶洞内层 amethyst_block > 0（实测 " + nAmethyst + "）", nAmethyst > 0);
        } else {
            h.expect("反测：关闭管线后标志方块归 0（smooth=" + nSmooth
                + " calcite=" + nCalcite + " amethyst=" + nAmethyst + "）",
                nSmooth == 0 && nCalcite == 0 && nAmethyst == 0);
        }

        h.report("#46 晶洞 JSON 管线产出");
    }

    private TestGeodeGeneration() {}
}
