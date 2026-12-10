package com.CharunCore.server.worldgen.feature.vanilla;

import com.CharunCore.server.utils.RegistryHelper;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 原版 1.21.11 主世界 55 群系的 placed feature 有序注册表转录。
 * 来源: mapping/cfr-source net/minecraft/data/worldgen/biome/OverworldBiomes.java + BiomeData.java
 *       + net/minecraft/data/worldgen/BiomeDefaultFeatures.java + placement/*.java 的 ResourceKey 字符串。
 * 步骤顺序即 GenerationStep.Decoration 枚举序(0=raw_generation .. 10=top_layer_modification);
 * 同一步骤内顺序为原版 addFeature 调用序, 装饰 RNG 对齐依赖它, 不可重排。
 * 洞穴雕刻器(carver)不属于 placed feature, 不在转录范围。
 */
public final class BiomeFeatureLists {

    public static final int STEP_COUNT = 11;

    private static final Map<Integer, String[][]> BY_BIOME_ID = new HashMap<Integer, String[][]>();

    private BiomeFeatureLists() {
    }

    /** 原版 BiomeFilter 判定: 该群系任一 step 的特征表里是否登记了这个 placed 特征。 */
    public static boolean listsFeature(int biomeId, String placedName) {
        for (int s = 0; s < STEP_COUNT; s++) {
            if (featuresForStep(biomeId, s).contains(placedName)) return true;
        }
        return false;
    }

    /** 该群系是否被登记过（任一 step 非空）。 */
    public static boolean listsAnyFeature(int biomeId) {
        String[][] steps = BY_BIOME_ID.get(biomeId);
        if (steps == null) return false;
        for (String[] s : steps) {
            if (s != null && s.length > 0) return true;
        }
        return false;
    }

    /**
     * ★★ 维度 → 该维度 {@code BiomeSource.possibleBiomes()} 的群系名集合。
     *
     * <p>数据来源（1.21.11，权威）：
     * <ul>
     *   <li><b>主世界</b>：{@code dyc.b()}（MultiNoiseBiomeSourceParameterList）里
     *       {@code preset=overworld} 那一条的实际群系列表，去重后 <b>54</b> 个。
     *       这是 {@code ChunkGenerator} 构造时喂给 {@code FeatureSorter} 的真实输入。</li>
     *   <li><b>下界</b>：同 {@code dyc.b()} 的 {@code preset=nether}，共 5 个。</li>
     *   <li><b>末地</b>：{@code TheEndBiomeSource.collectPossibleBiomes}（{@code dyf.b}）
     *       按字段声明序 {@code end, highlands, midlands, islands, barrens}，共 5 个。</li>
     * </ul>
     *
     * <p>★★ <b>为什么必须按维度分组</b>：原版
     * {@code ChunkGenerator}（{@code eqg}）构造里是
     * <pre>
     *   private static List a(dxs src, Function fn):
     *       List.copyOf(src.c())        // c() = biomeSource.possibleBiomes()  ← 维度相关！
     *       dxy.a(list, fn, true)       // FeatureSorter.buildFeaturesPerStep
     * </pre>
     * 即 {@code FeatureSorter} 只看到<b>本维度</b>的群系。把三个维度的群系混在一起喂进去，
     * step 内下标就会整体漂移 —— 实测 {@code amethyst_geode} 由正确的 <b>2</b> 变成 <b>3</b>，
     * 导致 {@code setFeatureSeed} 用错种子、晶洞位置整体错位。
     */
    private static final String[] OVERWORLD_BIOMES = {
        "mushroom_fields", "deep_frozen_ocean", "frozen_ocean", "deep_cold_ocean", "cold_ocean",
        "deep_ocean", "ocean", "deep_lukewarm_ocean", "lukewarm_ocean", "warm_ocean",
        "stony_shore", "swamp", "mangrove_swamp", "snowy_slopes", "snowy_plains",
        "snowy_beach", "windswept_gravelly_hills", "grove", "windswept_hills", "snowy_taiga",
        "windswept_forest", "taiga", "plains", "meadow", "beach",
        "forest", "old_growth_spruce_taiga", "flower_forest", "birch_forest", "dark_forest",
        "pale_garden", "savanna_plateau", "savanna", "jungle", "badlands",
        "desert", "wooded_badlands", "jagged_peaks", "stony_peaks", "frozen_river",
        "river", "ice_spikes", "old_growth_pine_taiga", "sunflower_plains", "old_growth_birch_forest",
        "sparse_jungle", "bamboo_jungle", "eroded_badlands", "windswept_savanna", "cherry_grove",
        "frozen_peaks", "dripstone_caves", "lush_caves", "deep_dark"
    };
    private static final String[] NETHER_BIOMES = {
        "nether_wastes", "soul_sand_valley", "crimson_forest", "warped_forest", "basalt_deltas"
    };
    private static final String[] END_BIOMES = {
        "the_end", "end_highlands", "end_midlands", "small_end_islands", "end_barrens"
    };

    /** 该维度 {@code possibleBiomes()} 的群系名（有序，与原版 {@code List.copyOf(set)} 同序）。 */
    public static String[] possibleBiomeNames(com.CharunCore.server.world.DimensionType dim) {
        if (dim == com.CharunCore.server.world.DimensionType.THE_NETHER) return NETHER_BIOMES;
        if (dim == com.CharunCore.server.world.DimensionType.THE_END) return END_BIOMES;
        return OVERWORLD_BIOMES;
    }

    /** 该维度已登记的群系 id 升序（= 原版注册顺序）。未在本维度出现的群系被排除。 */
    public static int[] registeredBiomeIds(com.CharunCore.server.world.DimensionType dim) {
        java.util.Set<Integer> want = new java.util.HashSet<>();
        for (String n : possibleBiomeNames(dim)) {
            int id = RegistryHelper.biomeNameToId(n);
            if (BY_BIOME_ID.containsKey(id)) want.add(id);
        }
        int[] ids = new int[want.size()];
        int k = 0;
        for (int id : want) ids[k++] = id;
        java.util.Arrays.sort(ids);
        return ids;
    }

    /**
     * 已登记的<b>全部</b>群系 id 升序。
     * <p>★ 只应用于「登记完整性」自检，<b>不要</b>拿它去喂 FeatureSorter ——
     * 那正是晶洞下标错位的根因（见 {@link #possibleBiomeNames}）。
     */
    public static int[] registeredBiomeIds() {
        int[] ids = new int[BY_BIOME_ID.size()];
        int k = 0;
        for (int id : BY_BIOME_ID.keySet()) ids[k++] = id;
        java.util.Arrays.sort(ids);
        return ids;
    }

    /**
     * 该群系登记的全部 step 特征列表（外层索引 = step）。未登记群系返回 {@code null}。
     *
     * <p>供 {@code TestBiomeFeatureRegistration} 与 biome JSON 逐项对照，
     * 防止手写登记表与原版数据漂移。
     */
    public static java.util.List<java.util.List<String>> allFeatures(int biomeId) {
        String[][] steps = BY_BIOME_ID.get(biomeId);
        if (steps == null) return null;
        java.util.List<java.util.List<String>> out = new java.util.ArrayList<>();
        for (String[] s : steps) {
            java.util.List<String> l = new java.util.ArrayList<>();
            if (s != null) java.util.Collections.addAll(l, s);
            out.add(l);
        }
        return out;
    }

    /** 按 Decoration step 返回该群系此步骤的 placed feature 名列表(无 minecraft: 前缀)。未登记群系/越界返回空列表。 */
    public static List<String> featuresForStep(int biomeId, int step) {
        if (step < 0 || step >= STEP_COUNT) {
            return Collections.emptyList();
        }
        String[][] steps = BY_BIOME_ID.get(biomeId);
        if (steps == null || steps[step] == null || steps[step].length == 0) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(Arrays.asList(steps[step]));
    }

    private static String[][] part(int step, String... names) {
        String[][] p = new String[STEP_COUNT][];
        p[step] = names;
        return p;
    }

    private static String[][] merge(String[][]... parts) {
        int[] lens = new int[STEP_COUNT];
        for (String[][] p : parts) {
            for (int s = 0; s < STEP_COUNT; s++) {
                if (p[s] != null) {
                    lens[s] += p[s].length;
                }
            }
        }
        String[][] out = new String[STEP_COUNT][];
        for (int s = 0; s < STEP_COUNT; s++) {
            String[] a = new String[lens[s]];
            int k = 0;
            for (String[][] p : parts) {
                if (p[s] != null) {
                    for (String n : p[s]) {
                        a[k++] = n;
                    }
                }
            }
            out[s] = a;
        }
        return out;
    }

    /** 【审计】按 biome id 取该群系的完整 step 列表（`null` = 未登记）。 */
    public static String[][] stepsFor(int biomeId) {
        return BY_BIOME_ID.get(biomeId);
    }

    private static void register(String biomeName, String[][] steps) {
        BY_BIOME_ID.put(RegistryHelper.biomeNameToId(biomeName), steps);
    }

    private static final String[][] GEODE = part(2, "amethyst_geode");
    /** 原版 amethyst_geode 注册在 Decoration step 2（UNDERGROUND_DECORATION）。 */
    public static final int GEODE_STEP = 2;

    /** 原版 {@code GenerationStep.Decoration.UNDERGROUND_ORES} 的序号（矿脉/石变体/散矿）。 */
    public static final int ORE_STEP = 6;

    /** 原版 {@code GenerationStep.Decoration.VEGETAL_DECORATION} 的序号（树/地被/花草）。 */
    public static final int VEGETAL_STEP = 9;
    private static final String[][] MONSTER_ROOMS = part(3, "monster_room", "monster_room_deep");
    private static final String[][] VARIETY_ORES = part(6, "ore_dirt", "ore_gravel",
        "ore_granite_upper", "ore_granite_lower", "ore_diorite_upper", "ore_diorite_lower",
        "ore_andesite_upper", "ore_andesite_lower", "ore_tuff");
    private static final String[][] GLOW_LICHEN = part(9, "glow_lichen");
    private static final String[][] SPRINGS = part(8, "spring_water", "spring_lava");
    private static final String[][] FREEZE_TOP = part(10, "freeze_top_layer");

    private static final String[][] LAKES = part(1, "lake_lava_underground", "lake_lava_surface");
    private static final String[][] FOSSILS = part(3, "fossil_upper", "fossil_lower");
    private static final String[][] FROZEN_SPRING = part(8, "spring_lava_frozen");
    private static final String[][] EMERALD = part(6, "ore_emerald");
    private static final String[][] INFESTED = part(7, "ore_infested");

    private static final String[][] DEFAULT_ORES = part(6,
        "ore_coal_upper", "ore_coal_lower", "ore_iron_upper", "ore_iron_middle", "ore_iron_small",
        "ore_gold", "ore_gold_lower", "ore_redstone", "ore_redstone_lower",
        "ore_diamond", "ore_diamond_medium", "ore_diamond_large", "ore_diamond_buried",
        "ore_lapis", "ore_lapis_buried", "ore_copper", "underwater_magma");
    private static final String[][] DEFAULT_ORES_LARGE_COPPER = part(6,
        "ore_coal_upper", "ore_coal_lower", "ore_iron_upper", "ore_iron_middle", "ore_iron_small",
        "ore_gold", "ore_gold_lower", "ore_redstone", "ore_redstone_lower",
        "ore_diamond", "ore_diamond_medium", "ore_diamond_large", "ore_diamond_buried",
        "ore_lapis", "ore_lapis_buried", "ore_copper_large", "underwater_magma");
    private static final String[][] SOFT_DISKS = part(6, "disk_sand", "disk_clay", "disk_gravel");

    private static final String[][] PLAIN_GRASS = part(9, "patch_tall_grass_2");
    private static final String[][] PLAIN_VEG = part(9, "trees_plains", "flower_plains", "patch_grass_plain");
    private static final String[][] BUSHES = part(9, "patch_bush");
    private static final String[][] DEFAULT_FLOWERS = part(9, "flower_default");
    private static final String[][] DEFAULT_GRASS = part(9, "patch_grass_badlands");
    private static final String[][] FOREST_GRASS = part(9, "patch_grass_forest");
    private static final String[][] MUSHROOMS = part(9, "brown_mushroom_normal", "red_mushroom_normal");
    private static final String[][] EXTRA_WITH_WATER = part(9, "patch_pumpkin", "patch_sugar_cane", "patch_firefly_bush_near_water");
    private static final String[][] EXTRA_PUMPKIN_ONLY = part(9, "patch_pumpkin");
    private static final String[][] WATER_TREES = part(9, "trees_water");

    private static final String[][] GLOBAL_OVERWORLD =
        merge(LAKES, GEODE, MONSTER_ROOMS, VARIETY_ORES, GLOW_LICHEN, SPRINGS, FREEZE_TOP);

    static {
        register("the_void", merge(part(10, "void_start_platform")));

        register("plains", merge(GLOBAL_OVERWORLD, PLAIN_GRASS, BUSHES,
            DEFAULT_ORES, SOFT_DISKS, PLAIN_VEG, MUSHROOMS, EXTRA_WITH_WATER));
        register("sunflower_plains", merge(GLOBAL_OVERWORLD, PLAIN_GRASS, part(9, "patch_sunflower"),
            DEFAULT_ORES, SOFT_DISKS, PLAIN_VEG, MUSHROOMS, EXTRA_WITH_WATER));

        register("snowy_plains", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            part(9, "trees_snowy"), DEFAULT_FLOWERS, DEFAULT_GRASS, MUSHROOMS, EXTRA_WITH_WATER));
        register("ice_spikes", merge(part(4, "ice_spike", "ice_patch"), GLOBAL_OVERWORLD,
            DEFAULT_ORES, SOFT_DISKS, part(9, "trees_snowy"), DEFAULT_FLOWERS, DEFAULT_GRASS, MUSHROOMS, EXTRA_WITH_WATER));

        register("desert", merge(FOSSILS, GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            DEFAULT_FLOWERS, DEFAULT_GRASS, part(9, "patch_dry_grass_desert", "patch_dead_bush_2"), MUSHROOMS,
            part(9, "patch_sugar_cane_desert", "patch_pumpkin", "patch_cactus_desert"), part(4, "desert_well")));

        register("swamp", merge(FOSSILS, GLOBAL_OVERWORLD, DEFAULT_ORES, part(6, "disk_clay"),
            part(9, "trees_swamp", "flower_swamp", "patch_grass_normal", "patch_dead_bush", "patch_waterlily",
                "brown_mushroom_swamp", "red_mushroom_swamp"),
            MUSHROOMS,
            part(9, "patch_sugar_cane_swamp", "patch_pumpkin", "patch_firefly_bush_swamp", "patch_firefly_bush_near_water_swamp"),
            part(9, "seagrass_swamp")));

        register("mangrove_swamp", merge(FOSSILS, GLOBAL_OVERWORLD, DEFAULT_ORES, part(6, "disk_grass", "disk_clay"),
            part(9, "trees_mangrove", "patch_grass_normal", "patch_dead_bush", "patch_waterlily"),
            part(9, "seagrass_swamp", "patch_firefly_bush_near_water")));

        register("forest", merge(GLOBAL_OVERWORLD, part(9, "forest_flowers"), DEFAULT_ORES, SOFT_DISKS,
            part(9, "trees_birch_and_oak_leaf_litter"), BUSHES, DEFAULT_FLOWERS, FOREST_GRASS, MUSHROOMS, EXTRA_WITH_WATER));
        register("flower_forest", merge(GLOBAL_OVERWORLD, part(9, "flower_forest_flowers"), DEFAULT_ORES, SOFT_DISKS,
            part(9, "trees_flower_forest", "flower_flower_forest"), DEFAULT_GRASS, MUSHROOMS, EXTRA_WITH_WATER));
        register("birch_forest", merge(GLOBAL_OVERWORLD, part(9, "forest_flowers"), DEFAULT_ORES, SOFT_DISKS,
            part(9, "wildflowers_birch_forest", "trees_birch"), BUSHES, DEFAULT_FLOWERS, FOREST_GRASS, MUSHROOMS, EXTRA_WITH_WATER));
        register("old_growth_birch_forest", merge(GLOBAL_OVERWORLD, part(9, "forest_flowers"), DEFAULT_ORES, SOFT_DISKS,
            part(9, "wildflowers_birch_forest", "birch_tall"), BUSHES, DEFAULT_FLOWERS, FOREST_GRASS, MUSHROOMS, EXTRA_WITH_WATER));
        register("dark_forest", merge(GLOBAL_OVERWORLD, part(9, "dark_forest_vegetation", "forest_flowers"),
            DEFAULT_ORES, SOFT_DISKS, DEFAULT_FLOWERS, FOREST_GRASS, MUSHROOMS, part(9, "patch_leaf_litter"), EXTRA_WITH_WATER));
        register("pale_garden", merge(GLOBAL_OVERWORLD,
            part(9, "pale_garden_vegetation", "pale_moss_patch", "pale_garden_flowers"),
            DEFAULT_ORES, SOFT_DISKS, part(9, "flower_pale_garden"), FOREST_GRASS, EXTRA_WITH_WATER));

        String[][] oldGrowthTaigaHead = merge(GLOBAL_OVERWORLD, part(2, "forest_rock"),
            part(9, "patch_large_fern"), DEFAULT_ORES, SOFT_DISKS);
        String[][] oldGrowthTaigaTail =
            part(9, "patch_grass_taiga", "patch_dead_bush", "brown_mushroom_old_growth", "red_mushroom_old_growth");
        register("old_growth_pine_taiga", merge(oldGrowthTaigaHead, part(9, "trees_old_growth_pine_taiga"),
            DEFAULT_FLOWERS, oldGrowthTaigaTail, MUSHROOMS, EXTRA_WITH_WATER, part(9, "patch_berry_common")));
        register("old_growth_spruce_taiga", merge(oldGrowthTaigaHead, part(9, "trees_old_growth_spruce_taiga"),
            DEFAULT_FLOWERS, oldGrowthTaigaTail, MUSHROOMS, EXTRA_WITH_WATER, part(9, "patch_berry_common")));

        String[][] taigaBody = merge(GLOBAL_OVERWORLD, part(9, "patch_large_fern"), DEFAULT_ORES, SOFT_DISKS,
            part(9, "trees_taiga"), DEFAULT_FLOWERS,
            part(9, "patch_grass_taiga_2", "brown_mushroom_taiga", "red_mushroom_taiga"), EXTRA_WITH_WATER);
        register("taiga", merge(taigaBody, part(9, "patch_berry_common")));
        register("snowy_taiga", merge(taigaBody, part(9, "patch_berry_rare")));

        String[][] savanna = merge(GLOBAL_OVERWORLD, part(9, "patch_tall_grass"), DEFAULT_ORES, SOFT_DISKS,
            part(9, "trees_savanna", "flower_warm", "patch_grass_savanna"), MUSHROOMS, EXTRA_WITH_WATER);
        register("savanna", savanna);
        register("savanna_plateau", savanna);
        register("windswept_savanna", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            part(9, "trees_windswept_savanna"), DEFAULT_FLOWERS, part(9, "patch_grass_normal"), MUSHROOMS, EXTRA_WITH_WATER));

        register("jungle", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            part(9, "bamboo_light"), part(9, "trees_jungle"), part(9, "flower_warm"), part(9, "patch_grass_jungle"),
            MUSHROOMS, EXTRA_WITH_WATER, part(9, "vines"), part(9, "patch_melon")));
        register("sparse_jungle", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            part(9, "trees_sparse_jungle"), part(9, "flower_warm"), part(9, "patch_grass_jungle"),
            MUSHROOMS, EXTRA_WITH_WATER, part(9, "vines"), part(9, "patch_melon_sparse")));
        // ★ 逐项与 json/minecraft/worldgen/biome/bamboo_jungle.json 的 features[9] 对齐：
        //   glow_lichen(来自 GLOBAL_OVERWORLD), bamboo, bamboo_vegetation, flower_warm,
        //   patch_grass_jungle, brown/red_mushroom_normal(MUSHROOMS),
        //   patch_pumpkin+patch_sugar_cane+patch_firefly_bush_near_water(EXTRA_WITH_WATER),
        //   vines, **patch_melon**
        //   —— patch_melon 曾漏登记；缺一个特征会让 step 9 的下标整体漂移，
        //     使 trees_* 的 setFeatureSeed 用错种子（实测云杉木 both 仅 5/582）。
        register("bamboo_jungle", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            part(9, "bamboo", "bamboo_vegetation"), part(9, "flower_warm"), part(9, "patch_grass_jungle"),
            MUSHROOMS, EXTRA_WITH_WATER, part(9, "vines", "patch_melon")));

        register("windswept_hills", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            part(9, "trees_windswept_hills"), BUSHES, DEFAULT_FLOWERS, DEFAULT_GRASS, MUSHROOMS, EXTRA_WITH_WATER,
            EMERALD, INFESTED));
        register("windswept_gravelly_hills", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            part(9, "trees_windswept_hills"), BUSHES, DEFAULT_FLOWERS, DEFAULT_GRASS, MUSHROOMS, EXTRA_WITH_WATER,
            EMERALD, INFESTED));
        register("windswept_forest", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            part(9, "trees_windswept_forest"), BUSHES, DEFAULT_FLOWERS, DEFAULT_GRASS, MUSHROOMS, EXTRA_WITH_WATER,
            EMERALD, INFESTED));

        String[][] badlandsCore = merge(GLOBAL_OVERWORLD, DEFAULT_ORES, part(6, "ore_gold_extra"), SOFT_DISKS,
            part(9, "patch_grass_badlands", "patch_dry_grass_badlands", "patch_dead_bush_badlands"),
            MUSHROOMS,
            part(9, "patch_sugar_cane_badlands", "patch_pumpkin", "patch_cactus_decorated", "patch_firefly_bush_near_water"));
        register("badlands", badlandsCore);
        register("eroded_badlands", badlandsCore);
        register("wooded_badlands", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, part(6, "ore_gold_extra"), SOFT_DISKS,
            part(9, "trees_badlands"),
            part(9, "patch_grass_badlands", "patch_dry_grass_badlands", "patch_dead_bush_badlands"),
            MUSHROOMS,
            part(9, "patch_sugar_cane_badlands", "patch_pumpkin", "patch_cactus_decorated", "patch_firefly_bush_near_water")));

        register("meadow", merge(GLOBAL_OVERWORLD, PLAIN_GRASS, DEFAULT_ORES, SOFT_DISKS,
            part(9, "patch_grass_meadow", "flower_meadow", "trees_meadow", "wildflowers_meadow"), EMERALD, INFESTED));
        register("cherry_grove", merge(GLOBAL_OVERWORLD, PLAIN_GRASS, DEFAULT_ORES, SOFT_DISKS,
            part(9, "patch_grass_plain", "flower_cherry", "trees_cherry"), EMERALD, INFESTED));

        register("grove", merge(GLOBAL_OVERWORLD, FROZEN_SPRING, DEFAULT_ORES, SOFT_DISKS,
            part(9, "trees_grove"), EXTRA_PUMPKIN_ONLY, EMERALD, INFESTED));
        register("snowy_slopes", merge(GLOBAL_OVERWORLD, FROZEN_SPRING, DEFAULT_ORES, SOFT_DISKS,
            EXTRA_PUMPKIN_ONLY, EMERALD, INFESTED));
        String[][] peaks = merge(GLOBAL_OVERWORLD, FROZEN_SPRING, DEFAULT_ORES, SOFT_DISKS, EMERALD, INFESTED);
        register("frozen_peaks", peaks);
        register("jagged_peaks", peaks);
        register("stony_peaks", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS, EMERALD, INFESTED));

        register("frozen_river", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            WATER_TREES, BUSHES, DEFAULT_FLOWERS, DEFAULT_GRASS, MUSHROOMS, EXTRA_WITH_WATER));
        register("river", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            WATER_TREES, BUSHES, DEFAULT_FLOWERS, DEFAULT_GRASS, MUSHROOMS, EXTRA_WITH_WATER, part(9, "seagrass_river")));

        String[][] beach = merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            DEFAULT_FLOWERS, DEFAULT_GRASS, MUSHROOMS, EXTRA_WITH_WATER);
        register("beach", beach);
        register("snowy_beach", beach);
        register("stony_shore", beach);

        String[][] oceanBase = merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            WATER_TREES, DEFAULT_FLOWERS, DEFAULT_GRASS, MUSHROOMS, EXTRA_WITH_WATER);
        register("warm_ocean", merge(oceanBase, part(9, "warm_ocean_vegetation", "seagrass_warm", "sea_pickle")));
        register("lukewarm_ocean", merge(oceanBase, part(9, "seagrass_warm", "kelp_warm")));
        register("deep_lukewarm_ocean", merge(oceanBase, part(9, "seagrass_deep_warm", "kelp_warm")));
        register("ocean", merge(oceanBase, part(9, "seagrass_normal", "kelp_cold")));
        register("deep_ocean", merge(oceanBase, part(9, "seagrass_deep", "kelp_cold")));
        register("cold_ocean", merge(oceanBase, part(9, "seagrass_cold", "kelp_cold")));
        register("deep_cold_ocean", merge(oceanBase, part(9, "seagrass_deep_cold", "kelp_cold")));

        String[][] frozenOcean = merge(part(2, "iceberg_packed", "iceberg_blue"), GLOBAL_OVERWORLD, part(4, "blue_ice"),
            DEFAULT_ORES, SOFT_DISKS, WATER_TREES, DEFAULT_FLOWERS, DEFAULT_GRASS, MUSHROOMS, EXTRA_WITH_WATER);
        register("frozen_ocean", frozenOcean);
        register("deep_frozen_ocean", frozenOcean);

        register("mushroom_fields", merge(GLOBAL_OVERWORLD, DEFAULT_ORES, SOFT_DISKS,
            part(9, "mushroom_island_vegetation", "brown_mushroom_taiga", "red_mushroom_taiga"),
            part(9, "patch_sugar_cane", "patch_firefly_bush_near_water")));

        register("dripstone_caves", merge(GLOBAL_OVERWORLD, PLAIN_GRASS, DEFAULT_ORES_LARGE_COPPER, SOFT_DISKS,
            PLAIN_VEG, MUSHROOMS, EXTRA_PUMPKIN_ONLY,
            part(2, "large_dripstone"), part(7, "dripstone_cluster", "pointed_dripstone")));

        register("lush_caves", merge(GLOBAL_OVERWORLD, PLAIN_GRASS, DEFAULT_ORES, part(6, "ore_clay"), SOFT_DISKS,
            part(9, "lush_caves_ceiling_vegetation", "cave_vines", "lush_caves_clay", "lush_caves_vegetation",
                "rooted_azalea_tree", "spore_blossom", "classic_vines_cave_feature")));

        register("deep_dark", merge(GEODE, MONSTER_ROOMS, VARIETY_ORES, GLOW_LICHEN, FREEZE_TOP,
            PLAIN_GRASS, DEFAULT_ORES, SOFT_DISKS, PLAIN_VEG, MUSHROOMS, EXTRA_PUMPKIN_ONLY,
            part(7, "sculk_vein", "sculk_patch_deep_dark")));

        // ==================== 下界 / 末地 / 其它维度 ====================
        // ★ 必须登记，但**不能**和主世界混在一起喂给 FeatureSorter！
        //   原版 eqg（ChunkGenerator）构造里是
        //       dxy.a(List.copyOf(biomeSource.possibleBiomes()), fn, true)
        //   —— possibleBiomes() 是**维度相关**的：主世界 54 个、下界 5 个、末地 5 个。
        //   把三个维度混在一起（64/65 个）会让 step 内下标漂移：
        //   实测 amethyst_geode 由正确的 2 变成 3，晶洞整体错位。
        //   → 分组见 BiomeFeatureLists.possibleBiomeNames(DimensionType)。
        //   转录来源：原版 data/minecraft/worldgen/biome/*.json 的 features 字段（逐字）。
        register("nether_wastes", merge(
            part(7, "spring_open", "patch_fire", "patch_soul_fire", "glowstone_extra", "glowstone",
                "brown_mushroom_nether", "red_mushroom_nether", "ore_magma", "spring_closed",
                "ore_gravel_nether", "ore_blackstone", "ore_gold_nether", "ore_quartz_nether",
                "ore_ancient_debris_large", "ore_debris_small"),
            part(9, "spring_lava", "brown_mushroom_normal", "red_mushroom_normal")));

        register("soul_sand_valley", merge(
            part(2, "basalt_pillar"),
            part(7, "spring_open", "patch_fire", "patch_soul_fire", "glowstone_extra", "glowstone",
                "patch_crimson_roots", "ore_magma", "spring_closed", "ore_soul_sand",
                "ore_gravel_nether", "ore_blackstone", "ore_gold_nether", "ore_quartz_nether",
                "ore_ancient_debris_large", "ore_debris_small"),
            part(9, "spring_lava")));

        register("basalt_deltas", merge(
            part(4, "delta", "small_basalt_columns", "large_basalt_columns"),
            part(7, "basalt_blobs", "blackstone_blobs", "spring_delta", "patch_fire",
                "patch_soul_fire", "glowstone_extra", "glowstone", "brown_mushroom_nether",
                "red_mushroom_nether", "ore_magma", "spring_closed_double", "ore_gold_deltas",
                "ore_quartz_deltas", "ore_ancient_debris_large", "ore_debris_small")));

        register("crimson_forest", merge(
            part(7, "spring_open", "patch_fire", "glowstone_extra", "glowstone", "ore_magma",
                "spring_closed", "ore_gravel_nether", "ore_blackstone", "ore_gold_nether",
                "ore_quartz_nether", "ore_ancient_debris_large", "ore_debris_small"),
            part(9, "spring_lava", "brown_mushroom_normal", "red_mushroom_normal",
                "weeping_vines", "crimson_fungi", "crimson_forest_vegetation")));

        register("warped_forest", merge(
            part(7, "spring_open", "patch_fire", "patch_soul_fire", "glowstone_extra", "glowstone",
                "ore_magma", "spring_closed", "ore_gravel_nether", "ore_blackstone",
                "ore_gold_nether", "ore_quartz_nether", "ore_ancient_debris_large", "ore_debris_small"),
            part(9, "spring_lava", "brown_mushroom_normal", "red_mushroom_normal",
                "warped_fungi", "warped_forest_vegetation", "nether_sprouts", "twisting_vines")));

        register("the_end", merge(part(4, "end_spike"), part(10, "end_platform")));
        register("end_highlands", merge(part(4, "end_gateway_return"), part(9, "chorus_plant")));
        // end_barrens / end_midlands 在原版 JSON 里 features 全空 —— 但它们仍参与
        // FeatureSorter 的群系迭代（只是不贡献任何节点），故无需登记。
        register("small_end_islands", part(0, "end_island_decorated"));
        register("the_void", part(10, "void_start_platform"));
    }
}
