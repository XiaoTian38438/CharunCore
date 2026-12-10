package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists;
import com.CharunCore.server.worldgen.feature.vanilla.BlockPredicates;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 下界装饰走 JSON 特征管线（#46 未完项 6）。
 *
 * <h2>背景</h2>
 * 下界原来只跑手写 {@code NetherFeatures}。与真值存档（DIM-1）逐方块对拍 6×6 区块
 * 发现 <b>6 类方块完全为 0</b>：
 * {@code nether_quartz_ore}(428) / {@code blackstone}(690) / {@code gravel}(682) /
 * {@code basalt}(365) / {@code nether_gold_ore}(144) / {@code ancient_debris}(7)
 * —— 全部来自 {@code ore_*} / {@code netherrack_replace_blobs} / {@code basalt_columns}
 * 特征，手写版一个都没实现。另 {@code magma_block} 只有真值 17%、{@code glowstone} 25%。
 *
 * <h2>修法</h2>
 * <ol>
 *   <li>{@code DensityRouterChunkGenerator} 下界分支接 {@code FeatureDecoration.decorate(...,
 *       THE_NETHER)}（步骤顺序与原版 {@code applyBiomeDecoration} 一致；下界矿脉在
 *       <b>step 7</b>，不是主世界的 step 6）；</li>
 *   <li>顺带修掉 {@code simple_block} 的可存活判定：原来用 {@code plantLike}，而它
 *       <b>不含蘑菇/花/作物</b>（那些方块既不是 replaceable，也匹配不到后缀规则）⇒
 *       特征把蘑菇直接放进半空。实测下界红蘑菇每区块 51~65 个，真值 4 区块共 7 个；
 *       {@code patch_fire} 超量 10 倍。</li>
 * </ol>
 */
public final class TestNetherFeatures {

    private static final long SEED = 1234567L;
    private static final int GRID = 4;

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("下界装饰: JSON 特征管线 + simple_block 可存活判定");

        // ── §A 机制级 ────────────────────────────────────────────────
        h.expect("★ 机制: JSON_NETHER 默认开启",
            DensityRouterChunkGenerator.JSON_NETHER);
        h.expect("★ 机制: 下界 5 个群系已登记",
            BiomeFeatureLists.registeredBiomeIds(DimensionType.THE_NETHER).length == 5);
        // 下界矿脉在 step 7（原版 UNDERGROUND_DECORATION），不是主世界的 step 6
        boolean oreAtStep7 = false;
        for (int b : BiomeFeatureLists.registeredBiomeIds(DimensionType.THE_NETHER)) {
            if (BiomeFeatureLists.featuresForStep(b, 7).contains("ore_quartz_nether")) {
                oreAtStep7 = true;
            }
        }
        h.expect("★ 机制: 下界矿脉登记在 step 7（ore_quartz_nether）", oreAtStep7);

        // ── §B needsSupportBelow 正反面 ──────────────────────────────
        h.expect("★ 蘑菇需要下方支撑", BlockPredicates.needsSupportBelow("red_mushroom")
            && BlockPredicates.needsSupportBelow("brown_mushroom"));
        h.expect("★ 花需要下方支撑", BlockPredicates.needsSupportBelow("poppy")
            && BlockPredicates.needsSupportBelow("dandelion")
            && BlockPredicates.needsSupportBelow("blue_orchid"));
        h.expect("★ 作物需要下方支撑", BlockPredicates.needsSupportBelow("wheat")
            && BlockPredicates.needsSupportBelow("pumpkin"));
        h.expect("★ 火需要下方支撑（否则悬空燃烧）",
            BlockPredicates.needsSupportBelow("fire")
                && BlockPredicates.needsSupportBelow("soul_fire"));
        h.expect("★ 反面: 睡莲浮水 / 孢子花挂顶 / 藤蔓贴面 不要求下方固体",
            !BlockPredicates.needsSupportBelow("lily_pad")
                && !BlockPredicates.needsSupportBelow("spore_blossom")
                && !BlockPredicates.needsSupportBelow("glow_lichen")
                && !BlockPredicates.needsSupportBelow("vine"));
        h.expect("★ 反面: 石头/木板等完整方块不要求支撑",
            !BlockPredicates.needsSupportBelow("stone")
                && !BlockPredicates.needsSupportBelow("oak_planks"));

        // ── §C 端到端: 6 类原本完全缺失的方块必须出现 ─────────────────
        Map<String, Integer> on = scan();

        String[] must = {"nether_quartz_ore", "nether_gold_ore", "blackstone", "gravel",
                         "magma_block", "ancient_debris"};
        for (String m : must) {
            h.expect("★ 产出: " + m + " > 0（手写版完全为 0）", on.getOrDefault(m, 0) > 0);
        }
        h.note("JSON 管线产出: " + on);

        // ── §D 可存活不变量: 所有蘑菇下方必须是固体 ───────────────────
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.THE_NETHER);
        int mushroom = 0, floating = 0;
        int red = BlockStateHelper.getDefault("red_mushroom");
        int brown = BlockStateHelper.getDefault("brown_mushroom");
        for (int cx = 0; cx < GRID; cx++) {
            for (int cz = 0; cz < GRID; cz++) {
                Chunk c = gen.generate(cx, cz);
                for (int y = 1; y < 255; y++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int st = c.getBlock(lx, y, lz);
                            if (st != red && st != brown) continue;
                            mushroom++;
                            String below = BlockStateHelper.getName(c.getBlock(lx, y - 1, lz));
                            if (below == null || "air".equals(below) || "cave_air".equals(below)) {
                                floating++;
                            }
                        }
                    }
                }
            }
        }
        h.note("蘑菇总数 = " + mushroom + "，其中悬空 = " + floating);
        h.expect("★ 不变量: 没有悬空蘑菇（canSurvive 生效）", floating == 0);

        // ── §E 反测: 关掉 JSON 管线 → 6 类归 0 ────────────────────────
        DensityRouterChunkGenerator.JSON_NETHER = false;
        Map<String, Integer> off;
        try {
            off = scan();
        } finally {
            DensityRouterChunkGenerator.JSON_NETHER = true;
        }
        // ★ 反测只对这 4 类成立：手写版对它们**完全没实现**（实测 0）。
        //   gravel / magma_block 手写版也会产出（前者来自地形、后者来自 NetherFeatures），
        //   所以那两类改成"JSON 显著更多"的断言 —— 不能写成 0，否则是自欺的断言。
        String[] strictlyZero = {"nether_quartz_ore", "nether_gold_ore", "blackstone",
                                 "ancient_debris"};
        boolean allZero = true;
        StringBuilder sb = new StringBuilder();
        for (String m : strictlyZero) {
            int v = off.getOrDefault(m, 0);
            sb.append(m).append('=').append(v).append(' ');
            if (v != 0) allZero = false;
        }
        sb.append("| magma_block=").append(off.getOrDefault("magma_block", 0))
          .append(" gravel=").append(off.getOrDefault("gravel", 0));
        h.note("手写版(反测) 产出: " + sb);
        h.expect("★ 反测: 手写版这 4 类确实为 0（证明方块来自新接的管线）", allZero);
        h.expect("★ 反测: 手写版 magma_block 明显少于 JSON 管线（后者才是原版量级）",
            off.getOrDefault("magma_block", 0) * 2 < on.getOrDefault("magma_block", 0));

        h.report("下界装饰 NetherFeatures");
        h.removePlayers();
    }

    /** 生成 GRID×GRID 个下界区块，统计关心方块的总数。 */
    private static Map<String, Integer> scan() {
        String[] watch = {"nether_quartz_ore", "nether_gold_ore", "blackstone", "gravel",
                          "basalt", "magma_block", "ancient_debris", "glowstone",
                          "red_mushroom", "fire"};
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String w : watch) out.put(w, 0);
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.THE_NETHER);
        for (int cx = 0; cx < GRID; cx++) {
            for (int cz = 0; cz < GRID; cz++) {
                Chunk c = gen.generate(cx, cz);
                for (int y = 0; y < 256; y++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            String nm = BlockStateHelper.getName(c.getBlock(lx, y, lz));
                            if (nm == null) continue;
                            if (nm.contains("[")) nm = nm.substring(0, nm.indexOf('['));
                            Integer cur = out.get(nm);
                            if (cur != null) out.put(nm, cur + 1);
                        }
                    }
                }
            }
        }
        return out;
    }

    private TestNetherFeatures() {}
}
