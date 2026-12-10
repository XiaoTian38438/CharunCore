package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.structure2.BiomeTagResolver;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * #45 决定性验证：对每个"审计报告实例=0"的结构，用**正确口径**核对它到底
 * 能不能真实落位。
 *
 * <h2>为什么原审计会误报</h2>
 * <ol>
 *   <li>{@code StructureManager2.DISABLED} 只挡 jigsaw 的 {@code placeStructuresForChunk}，
 *       <b>不挡 {@code NonJigsawPlacer.place}</b> —— 差分工具做不出"无结构基线"；</li>
 *   <li>原审计每个 set 只抽 3 个锚点，地表结构目标群系占比常 &lt;5%，全不命中属正常；</li>
 *   <li>群系口径混用（{@code Chunk.getBiome} 2 参版恒返回 plains，与生成器的
 *       {@code computeColBiome} 不同源）。</li>
 * </ol>
 *
 * <h2>本工具的口径</h2>
 * 枚举锚点 → 取生成器同源的列群系（{@code computeColBiome[8+8*16]}）判断是否过门 →
 * <b>生成锚点区块并翻遍整块，统计"非地形常见方块"（石材/木材/建材）出现数</b>。
 * 由于地形本身只出 stone/dirt/grass 等，突兀的建材/装饰方块数即可判定结构是否落位。
 *
 * <p>用法: {@code RealPlacementDiag [seed] [radius]}
 */
public final class RealPlacementDiag {

    /** 地形常见方块（这些不算"结构痕迹"）。 */
    private static final Set<String> TERRAIN = Set.of(
        "air", "stone", "deepslate", "dirt", "grass_block", "sand", "sandstone",
        "gravel", "water", "lava", "bedrock", "clay", "andesite", "diorite", "granite",
        "tuff", "calcite", "netherrack", "basalt", "blackstone", "end_stone",
        "snow_block", "powder_snow", "ice", "packed_ice", "blue_ice", "obsidian",
        "cobblestone", "mossy_cobblestone", "terracotta", "magma_block",
        "soul_sand", "soul_soil", "crimson_nylium", "warped_nylium", "nether_wart_block",
        "warped_wart_block", "shroomlight", "glowstone", "grass", "tall_grass", "fern",
        "dead_bush", "cactus", "sugar_cane", "oak_log", "oak_leaves", "spruce_log",
        "spruce_leaves", "birch_log", "birch_leaves", "jungle_log", "jungle_leaves",
        "acacia_log", "acacia_leaves", "dark_oak_log", "dark_oak_leaves", "mangrove_log",
        "mangrove_leaves", "cherry_log", "cherry_leaves", "brown_mushroom_block",
        "red_mushroom_block", "mushroom_stem", "sea_lantern", "prismarine", "tube_coral_block",
        "brain_coral_block", "bubble_coral_block", "fire_coral_block", "horn_coral_block",
        "kelp", "seagrass", "dripleaf", "moss_block", "azalea_leaves", "flowering_azalea_leaves",
        "lily_pad", "bamboo", "snow", "mud", "pointed_dripstone", "dripstone_block",
        "copper_ore", "iron_ore", "coal_ore", "gold_ore", "diamond_ore", "redstone_ore",
        "lapis_ore", "emerald_ore", "raw_iron_block", "raw_copper_block", "raw_gold_block",
        "amethyst_block", "budding_amethyst");

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        com.CharunCore.server.world.light.LightEngine.init();
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        int r = args.length > 1 ? Integer.parseInt(args[1]) : 60;

        Map<String, StructureSet> sets = StructureSet.loadAll();
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);

        System.out.println("seed=" + seed + " radius=" + r);
        System.out.println("结构\t\t\t锚点\t群系匹配\t落位(建材痕迹>0)");
        for (var en : sets.entrySet()) {
            StructureSet set = en.getValue();
            if (set == null || set.getPlacementLike() == null) continue;
            if (set.getRings() != null) continue;  // 要塞单独测(间距过大)
            // 只测主世界结构
            String firstId = set.getStructures().isEmpty() ? "" : set.getStructures().get(0).structureId();
            if (firstId.equals("end_city") || firstId.equals("fortress")
                    || firstId.equals("bastion_remnant") || firstId.equals("nether_fossil")) continue;

            int anchors = 0, matched = 0, placed = 0;
            Set<Integer> allowedCache = null;
            String samplePlaced = "";
            for (int cx = -r; cx <= r; cx++) {
                for (int cz = -r; cz <= r; cz++) {
                    if (!set.getPlacementLike().isStructureChunk(seed, cx, cz)) continue;
                    anchors++;
                    StructureManager2.getInstance().clear();
                    DensityRouterChunkGenerator g = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
                    Chunk c = g.generate(cx, cz);
                    int colBiome = g.computeColBiomeForTest(c)[8 + 8 * 16];

                    boolean okAny = false;
                    for (var e : set.getStructures()) {
                        var cs = StructureRegistry.get(e.structureId());
                        if (cs == null) continue;
                        Set<Integer> allowed = BiomeTagResolver.getBiomesForStructure(cs.biomesTag);
                        if (allowed.contains(colBiome)) okAny = true;
                    }
                    if (!okAny) continue;
                    matched++;

                    // 直接翻整块，统计"非地形"方块
                    int structBlocks = 0;
                    int minY = c.getMinY(), maxY = c.getMinY() + c.getSectionCount() * 16 - 1;
                    for (int y = Math.max(minY, -64); y <= Math.min(maxY, 200); y++)
                        for (int lz = 0; lz < 16; lz++)
                            for (int lx = 0; lx < 16; lx++) {
                                int st = c.getBlock(lx, y, lz);
                                if (st == 0) continue;
                                String nm = BlockStateHelper.getName(st);
                                if (nm != null && !TERRAIN.contains(nm)) structBlocks++;
                            }
                    if (structBlocks > 50) {
                        placed++;
                        if (samplePlaced.isEmpty()) samplePlaced = "(" + cx + "," + cz + ")=" + structBlocks;
                    }
                }
            }
            System.out.printf("%-28s\t%d\t%d\t\t%d   %s%n",
                    en.getKey(), anchors, matched, placed, samplePlaced);
        }
        System.exit(0);
    }
}
