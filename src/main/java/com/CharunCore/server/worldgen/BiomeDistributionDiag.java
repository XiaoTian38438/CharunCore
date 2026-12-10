package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 群系分布探针：统计一片区域内各群系 ID 的出现频次。
 * 用于排查"某结构永不生成"是否因为目标群系根本生成不出来。
 *
 * <p>用法: {@code BiomeDistributionDiag [seed] [radius]}
 */
public final class BiomeDistributionDiag {

    private static final Map<Integer, String> NAMES = new LinkedHashMap<>();
    static {
        String[] n = {"badlands", "bamboo_jungle", "basalt_deltas", "beach", "birch_forest",
            "cherry_grove", "cold_ocean", "crimson_forest", "dark_forest", "deep_cold_ocean",
            "deep_dark", "deep_frozen_ocean", "deep_lukewarm_ocean", "deep_ocean", "desert",
            "dripstone_caves", "end_barrens", "end_highlands", "end_midlands", "eroded_badlands",
            "flower_forest", "forest", "frozen_ocean", "frozen_peaks", "frozen_river",
            "grove", "ice_spikes", "jagged_peaks", "jungle", "lukewarm_ocean",
            "lush_caves", "mangrove_swamp", "meadow", "mushroom_fields", "nether_wastes",
            "ocean", "old_growth_birch_forest", "old_growth_pine_taiga", "old_growth_spruce_taiga", "pale_garden",
            "plains", "river", "savanna", "savanna_plateau", "small_end_islands",
            "snowy_beach", "snowy_plains", "snowy_slopes", "snowy_taiga", "soul_sand_valley",
            "sparse_jungle", "stony_peaks", "stony_shore", "sunflower_plains", "swamp",
            "taiga", "the_end", "the_void", "warm_ocean", "warped_forest"};
        for (int i = 0; i < n.length; i++) NAMES.put(i, n[i]);
    }

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        int r = args.length > 1 ? Integer.parseInt(args[1]) : 200;

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        Map<Integer, Integer> hist = new LinkedHashMap<>();
        int total = 0;
        // 直接按 quart 网格扫气候采样器（不生成区块地形），覆盖范围可极大。
        int qr = r * 4;
        for (int qx = -qr; qx <= qr; qx += 2) {
            for (int qz = -qr; qz <= qr; qz += 2) {
                int b = gen.sampleOverworldBiomeQuart(qx, 16, qz);
                hist.merge(b, 1, Integer::sum);
                total++;
            }
        }
        System.out.println("群系分布 (总采样 " + total + ")  radius=" + r);
        final int ftotal = total;
        hist.entrySet().stream()
            .sorted((a, b) -> b.getValue() - a.getValue())
            .forEach(e -> System.out.printf("  %-4d %-24s %6d  %5.2f%%%n",
                e.getKey(), NAMES.getOrDefault(e.getKey(), "?"), e.getValue(),
                100.0 * e.getValue() / ftotal));
        System.exit(0);
    }
}
