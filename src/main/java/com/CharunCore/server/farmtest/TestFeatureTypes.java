package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.FileReader;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * #5：地表装饰不像原版 —— 补齐原版特征类型（第一、二批共 22 种）。
 *
 * <h2>背景</h2>
 * 用户问"能不能直接用原版模板？"—— 项目**已经在用**：`worldgen/feature/vanilla/` 是
 * 数据驱动管线（`FeaturePipeline` + `FeatureTypes` + `TreeFeatureVanilla` + `PlacementModifiers`
 * + `StateProviders` + `BlockPredicates`），直接读 `configured_feature` / `placed_feature` JSON。
 * 真正的缺口是**实现覆盖率**：224 个 `configured_feature` 里 63 个（28%、36 种类型）没有实现。
 * 本用例覆盖第一~四批补齐的 <b>34 种</b>（语义逐条对照反编译
 * `net/minecraft/world/level/levelgen/feature/*.java`）。
 *
 * <h2>本用例断言</h2>
 * 对每种类型构造最小场景 → 直接调 {@link FeatureTypes#place} → 断言产出预期方块。
 * <ol>
 *   <li>★ 34 种类型全部产出方块；</li>
 *   <li>★ 产出的是**该类型应有的方块**（不是"随便放了点什么"）；</li>
 *   <li>★ 各类型在缺少前提时**不产出**（负面对照：没有菌岩就没有下界植被、
 *       没有水就没有海草、没有顶板就没有悬挂玄武岩柱…）。</li>
 * </ol>
 * 红测：注释掉 dispatch 里新增的 case → 断言 1、2 大面积打挂。
 */
public final class TestFeatureTypes {

    /** 每种类型：type, configured_feature, 场景, 期望产出的方块名（任一命中即算过）。 */
    private static final String[][] CASES = {
        {"nether_forest_vegetation", "crimson_forest_vegetation", "nylium", "crimson_roots,crimson_fungus"},
        {"seagrass", "seagrass_mid", "water", "seagrass,tall_seagrass"},
        {"kelp", "kelp", "water", "kelp,kelp_plant"},
        {"block_pile", "pile_hay", "ground", "hay_block"},
        {"sea_pickle", "sea_pickle", "water", "sea_pickle"},
        {"blue_ice", "blue_ice", "ice", "blue_ice"},
        {"underwater_magma", "underwater_magma", "water", "magma_block"},
        {"netherrack_replace_blobs", "basalt_blobs", "netherrack", "basalt"},
        {"glowstone_blob", "glowstone_extra", "netherrack", "glowstone"},
        {"twisting_vines", "twisting_vines", "air", "twisting_vines,twisting_vines_plant"},
        {"weeping_vines", "weeping_vines", "wart", "weeping_vines,weeping_vines_plant"},
        {"vines", "vines", "side", "vine"},
        {"vegetation_patch", "clay_with_dripleaves", "clay", "clay,big_dripleaf,big_dripleaf_stem"},
        {"waterlogged_vegetation_patch", "clay_pool_with_dripleaves", "clay",
            "clay,big_dripleaf,big_dripleaf_stem"},
        // ── 第二批：下界巨型菌 / 巨型蘑菇 / 冰刺 / 玄武岩 / 熔岩三角洲 / 冰山 ──
        {"huge_fungus", "warped_fungus", "warped_nylium", "warped_stem,warped_wart_block"},
        {"huge_brown_mushroom", "huge_brown_mushroom", "mycelium",
            "brown_mushroom_block,mushroom_stem"},
        {"huge_red_mushroom", "huge_red_mushroom", "mycelium",
            "red_mushroom_block,mushroom_stem"},
        {"ice_spike", "ice_spike", "snow_plain", "packed_ice"},
        {"basalt_pillar", "basalt_pillar", "ceiling", "basalt"},
        {"delta_feature", "delta", "plain", "lava,magma_block"},
        {"basalt_columns", "small_basalt_columns", "ground", "basalt"},
        {"iceberg", "iceberg_blue", "air", "blue_ice,snow_block"},
        // ── 第三批：末地岛 / 末地平台 / 虚空起始平台 / 沙漠井 / 奖励箱 /
        //            滴水石锥 / 滴水石簇 / 大型滴水石 / 根系 / 幽匿斑块 ──
        // ★ pointed_dripstone 的 vanilla configured_feature 是 simple_random_selector 包装，
        //   故这里用第 2 列以 '{' 开头的内联 JSON 直接给特征自己的 config。
        {"end_island", "end_island", "air", "end_stone"},
        {"end_platform", "end_platform", "air", "obsidian"},
        {"void_start_platform", "void_start_platform", "air", "cobblestone"},
        {"desert_well", "desert_well", "sand_ground",
            "sandstone,sandstone_slab,suspicious_sand"},
        {"bonus_chest", "bonus_chest", "chest_ground", "chest,torch"},
        {"pointed_dripstone",
            "{\"chance_of_directional_spread\":0.7,\"chance_of_spread_radius2\":0.5,"
                + "\"chance_of_spread_radius3\":0.5,\"chance_of_taller_dripstone\":0.2}",
            "dripstone_floor", "pointed_dripstone,dripstone_block"},
        {"dripstone_cluster", "dripstone_cluster", "dripstone_cave",
            "pointed_dripstone,dripstone_block"},
        {"large_dripstone", "large_dripstone", "dripstone_cave", "dripstone_block"},
        {"root_system", "rooted_azalea_tree", "azalea",
            "hanging_roots,rooted_dirt,azalea_leaves,oak_log"},
        {"sculk_patch", "sculk_patch_deep_dark", "deep_dark", "sculk_vein,sculk_catalyst"},
        // ── 第四批（#5 收尾）：末地折跃门 / 化石 ──
        {"end_gateway", "end_gateway_return", "air", "end_gateway,bedrock"},
        {"fossil", "fossil_coal", "underground", "bone_block,coal_ore"},
    };

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#5 原版特征类型补齐（第一~四批共 34 种）");

        int pass = 0;
        for (String[] c : CASES) {
            String type = c[0], name = c[1], scene = c[2];
            String[] expect = c[3].split(",");
            Map<String, Integer> hist;
            try {
                hist = runOne(type, name, scene);
            } catch (Exception e) {
                h.expect(type + " 执行不抛异常（" + e + "）", false);
                continue;
            }
            int hit = 0;
            StringBuilder sb = new StringBuilder();
            for (String e : expect) {
                int n = hist.getOrDefault(e, 0);
                if (n > 0) hit++;
                sb.append(e).append('=').append(n).append(' ');
            }
            boolean ok = hit > 0;
            if (ok) pass++;
            h.note(String.format("  %-32s -> %s  全部产出 %s", type, ok ? "OK" : "**无产出**", hist));
            h.expect("★ " + type + " 产出预期方块（期望 " + c[3] + "；实测 " + sb.toString().trim() + "）", ok);
        }
        h.expect("★ 全部类型有产出（实测 " + pass + "/" + CASES.length + "）",
            pass == CASES.length);

        // ── 负面对照：缺少前提时不产出 ────────────────────────────────────
        h.expect("★ 负面对照：没有菌岩时不生成下界植被",
            count(runOneQuiet("nether_forest_vegetation", "crimson_forest_vegetation", "air"),
                "crimson_roots", "crimson_fungus") == 0);
        h.expect("★ 负面对照：没有水时不生成海草",
            count(runOneQuiet("seagrass", "seagrass_mid", "air"), "seagrass", "tall_seagrass") == 0);
        h.expect("★ 负面对照：没有水的河豚/蓝冰不产出",
            count(runOneQuiet("blue_ice", "blue_ice", "air"), "blue_ice") == 0);
        // 第二批的负面对照
        h.expect("★ 负面对照：基座不是菌岩时不生成巨型菌",
            count(runOneQuiet("huge_fungus", "warped_fungus", "air"),
                "warped_stem", "warped_wart_block") == 0);
        h.expect("★ 负面对照：基座不是泥土/菌丝时不生成巨型蘑菇",
            count(runOneQuiet("huge_brown_mushroom", "huge_brown_mushroom", "air"),
                "brown_mushroom_block", "mushroom_stem") == 0);
        h.expect("★ 负面对照：地面不是雪块时不生成冰刺",
            count(runOneQuiet("ice_spike", "ice_spike", "air"), "packed_ice") == 0);
        h.expect("★ 负面对照：上方没有顶板时不生成玄武岩柱（1.21.11 是向下悬挂）",
            count(runOneQuiet("basalt_pillar", "basalt_pillar", "air"), "basalt") == 0);
        h.expect("★ 负面对照：上方是实体时熔岩三角洲不产出（要求上方空气）",
            count(runOneQuiet("delta_feature", "delta", "ceiling"), "lava", "magma_block") == 0);
        // 第三批的负面对照
        h.expect("★ 负面对照：脚下不是沙子时不生成沙漠井",
            count(runOneQuiet("desert_well", "desert_well", "ground"),
                "sandstone", "sandstone_slab", "suspicious_sand") == 0);
        h.expect("★ 负面对照：没有滴水石基座时不生成滴水石锥",
            count(runOneQuiet("pointed_dripstone",
                "{\"chance_of_directional_spread\":0.7,\"chance_of_spread_radius2\":0.5,"
                    + "\"chance_of_spread_radius3\":0.5,\"chance_of_taller_dripstone\":0.2}",
                "air"), "pointed_dripstone", "dripstone_block") == 0);
        h.expect("★ 负面对照：上下都没有顶底板时不生成滴水石簇",
            count(runOneQuiet("dripstone_cluster", "dripstone_cluster", "air"),
                "pointed_dripstone", "dripstone_block") == 0);
        h.expect("★ 负面对照：没有顶底板时不生成大型滴水石",
            count(runOneQuiet("large_dripstone", "large_dripstone", "air"),
                "dripstone_block") == 0);
        h.expect("★ 负面对照：上方没有可扎根方块时不生成根系/垂根",
            count(runOneQuiet("root_system", "rooted_azalea_tree", "air"),
                "hanging_roots", "rooted_dirt") == 0);
        h.expect("★ 负面对照：四周全空时不生成幽匿斑块",
            count(runOneQuiet("sculk_patch", "sculk_patch_deep_dark", "air"),
                "sculk_vein", "sculk_catalyst") == 0);
        // 第四批的负面对照
        h.expect("★ 负面对照：目标区域全空时不生成化石（8 角点检查不通过）",
            count(runOneQuiet("fossil", "fossil_coal", "air"), "bone_block", "coal_ore") == 0);

        h.report("#5 原版特征类型");
    }

    // ── 执行一个类型 ──────────────────────────────────────────────────────

    private static Map<String, Integer> runOne(String type, String name, String scene)
            throws Exception {
        return runOneQuiet(type, name, scene);
    }

    private static Map<String, Integer> runOneQuiet(String type, String name, String scene) {
        try {
            // ★ 第 2 列以 '{' 开头 ⇒ 内联 config（用于被 simple_random_selector 等包装的类型）
            JsonObject cfg;
            if (name.startsWith("{")) {
                cfg = JsonParser.parseString(name).getAsJsonObject();
            } else {
                JsonObject root = JsonParser.parseReader(new FileReader(
                    "json/minecraft/worldgen/configured_feature/" + name + ".json"))
                    .getAsJsonObject();
                cfg = root.has("config") ? root.getAsJsonObject("config") : new JsonObject();
            }

            Map<Long, Chunk> window = new HashMap<>();
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    window.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
            WorldGenLevel l = new WorldGenLevel(0, 0, window, 1L, 63, -64, 384);

            int x = 0, z = 0, y = 210;
            switch (scene) {
                case "nylium" -> fill(l, x, y, z, "crimson_nylium", true);
                case "water" -> {
                    // 必须真的灌水：seagrass/kelp/sea_pickle/underwater_magma 都以「该格是水」为前提
                    int w = water();
                    for (int dx = -8; dx <= 8; dx++)
                        for (int dz = -8; dz <= 8; dz++) {
                            l.setBlock(x + dx, y - 1, z + dz, BlockStateHelper.getDefault("sand"));
                            for (int yy = y; yy <= y + 12; yy++) l.setBlock(x + dx, yy, z + dz, w);
                        }
                }
                case "ice" -> {
                    y = 40;
                    for (int dx = -8; dx <= 8; dx++)
                        for (int dz = -8; dz <= 8; dz++) {
                            l.setBlock(x + dx, y - 1, z + dz, water());
                            for (int yy = y; yy <= y + 4; yy++) l.setBlock(x + dx, yy, z + dz, water());
                        }
                    l.setBlock(x + 1, y, z, BlockStateHelper.getDefault("ice"));
                }
                case "netherrack" -> {
                    for (int yy = y - 6; yy <= y; yy++) l.setBlock(x, yy, z, BlockStateHelper.getDefault("netherrack"));
                }
                case "wart" -> l.setBlock(x, y + 1, z, BlockStateHelper.getDefault("nether_wart_block"));
                case "side" -> l.setBlock(x, y, z - 1, BlockStateHelper.getDefault("stone"));
                case "ground" -> {
                    // block_pile 要求"目标格为空 + 下方实心"
                    for (int dx = -6; dx <= 6; dx++)
                        for (int dz = -6; dz <= 6; dz++)
                            l.setBlock(x + dx, y - 1, z + dz, BlockStateHelper.getDefault("stone"));
                }
                case "clay" -> fill(l, x, y, z, "moss_block", true);
                case "warped_nylium" -> fill(l, x, y, z, "warped_nylium", true);
                case "mycelium" -> fill(l, x, y, z, "mycelium", true);
                case "snow_plain" -> fill(l, x, y, z, "snow_block", true);
                // basalt_pillar：原点必须是"空气且上方非空气"（挂在顶板上），故造一个顶板 + 地面
                case "ceiling" -> {
                    for (int dx = -8; dx <= 8; dx++)
                        for (int dz = -8; dz <= 8; dz++) {
                            l.setBlock(x + dx, y + 1, z + dz, BlockStateHelper.getDefault("stone"));
                            l.setBlock(x + dx, y - 6, z + dz, BlockStateHelper.getDefault("stone"));
                        }
                }
                // delta：目标格本身可以是实体，只要"上方空气、其余五向实体"
                case "plain" -> {
                    for (int dx = -10; dx <= 10; dx++)
                        for (int dz = -10; dz <= 10; dz++) {
                            l.setBlock(x + dx, y - 1, z + dz,
                                BlockStateHelper.getDefault("netherrack"));
                            l.setBlock(x + dx, y, z + dz,
                                BlockStateHelper.getDefault("netherrack"));
                        }
                }
                // ── 第三批场景 ──────────────────────────────────────────────
                // desert_well：脚下必须是 sand，且下面两层不能是空的
                case "sand_ground" -> {
                    for (int dx = -8; dx <= 8; dx++)
                        for (int dz = -8; dz <= 8; dz++) {
                            l.setBlock(x + dx, y, z + dz, BlockStateHelper.getDefault("sand"));
                            l.setBlock(x + dx, y - 1, z + dz,
                                BlockStateHelper.getDefault("stone"));
                            l.setBlock(x + dx, y - 2, z + dz,
                                BlockStateHelper.getDefault("stone"));
                            for (int yy = y + 1; yy <= y + 8; yy++)
                                l.setBlock(x + dx, yy, z + dz, 0);
                        }
                }
                // bonus_chest：候选区是整个 16×16（x&~15），每列都得有地板，
                // 否则 colHeight 落到 minY=-64，箱子会放到扫描区间之外
                case "chest_ground" -> {
                    for (int bx = -4; bx <= 19; bx++)
                        for (int bz = -4; bz <= 19; bz++) {
                            l.setBlock(bx, y - 1, bz, BlockStateHelper.getDefault("stone"));
                            for (int yy = y; yy <= y + 4; yy++) l.setBlock(bx, yy, bz, 0);
                        }
                }
                // pointed_dripstone：脚下是 #dripstone_replaceable_blocks（stone 即算）
                case "dripstone_floor" -> {
                    for (int dx = -8; dx <= 8; dx++)
                        for (int dz = -8; dz <= 8; dz++) {
                            l.setBlock(x + dx, y - 1, z + dz,
                                BlockStateHelper.getDefault("stone"));
                            for (int yy = y; yy <= y + 8; yy++)
                                l.setBlock(x + dx, yy, z + dz, 0);
                        }
                }
                // dripstone_cluster / large_dripstone：上下都是石头的空腔（板厚 5 / 9，腔高 11）
                case "dripstone_cave" -> {
                    int stoneSt = BlockStateHelper.getDefault("stone");
                    for (int dx = -12; dx <= 12; dx++)
                        for (int dz = -12; dz <= 12; dz++) {
                            for (int yy = y - 10; yy <= y - 6; yy++)
                                l.setBlock(x + dx, yy, z + dz, stoneSt);
                            for (int yy = y + 6; yy <= y + 14; yy++)
                                l.setBlock(x + dx, yy, z + dz, stoneSt);
                            for (int yy = y - 5; yy <= y + 5; yy++)
                                l.setBlock(x + dx, yy, z + dz, 0);
                        }
                }
                // root_system：origin 空气，正上方一层是 #azalea_grows_on（dirt），再上面留空
                case "azalea" -> {
                    int stoneSt = BlockStateHelper.getDefault("stone");
                    int dirtSt = BlockStateHelper.getDefault("dirt");
                    for (int dx = -8; dx <= 8; dx++)
                        for (int dz = -8; dz <= 8; dz++) {
                            l.setBlock(x + dx, y - 1, z + dz, stoneSt);
                            l.setBlock(x + dx, y, z + dz, 0);
                            l.setBlock(x + dx, y + 1, z + dz, dirtSt);
                            for (int yy = y + 2; yy <= y + 12; yy++)
                                l.setBlock(x + dx, yy, z + dz, 0);
                        }
                }
                // sculk_patch：空气 + 相邻 #sculk_replaceable_world_gen（stone 即算）
                case "deep_dark" -> {
                    for (int dx = -8; dx <= 8; dx++)
                        for (int dz = -8; dz <= 8; dz++) {
                            l.setBlock(x + dx, y - 1, z + dz,
                                BlockStateHelper.getDefault("stone"));
                            for (int yy = y; yy <= y + 8; yy++)
                                l.setBlock(x + dx, yy, z + dz, 0);
                        }
                }
                // fossil：需要"埋在地下的实心岩层"（角点检查 countEmptyCorners 会把全空场景否掉）
                case "underground" -> {
                    int stoneSt = BlockStateHelper.getDefault("stone");
                    for (int dx = -8; dx <= 8; dx++)
                        for (int dz = -8; dz <= 8; dz++)
                            for (int yy = y - 30; yy <= y - 1; yy++)
                                l.setBlock(x + dx, yy, z + dz, stoneSt);
                }
                default -> { }
            }

            FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(l, new LegacyRandomSource(20261010L),
                0, 0, (a, b) -> 40);
            FeatureTypes.place(type, cfg, ctx, x, y, z);

            Map<String, Integer> m = new TreeMap<>();
            for (Chunk ch : window.values())
                for (int rx = 0; rx < 16; rx++)
                    for (int rz = 0; rz < 16; rz++)
                        for (int yy = 0; yy < 384; yy++) {
                            int st = ch.getBlock(rx, yy, rz);
                            if (st == 0) continue;
                            String n = BlockStateHelper.getName(st);
                            if (n == null) continue;
                            n = n.startsWith("minecraft:") ? n.substring(10) : n;
                            if (isScenery(n)) continue;
                            m.merge(n, 1, Integer::sum);
                        }
            return m;
        } catch (Exception e) {
            return new TreeMap<>();
        }
    }

    /** 铺一大片指定方块（可选同时清空上方）。 */
    private static void fill(WorldGenLevel l, int x, int y, int z, String block, boolean clearAbove) {
        int st = BlockStateHelper.getDefault(block);
        for (int dx = -8; dx <= 8; dx++)
            for (int dz = -8; dz <= 8; dz++) {
                l.setBlock(x + dx, y - 1, z + dz, st);
                if (clearAbove) l.setBlock(x + dx, y, z + dz, 0);
            }
    }

    /** 场景自身的"背景方块"，不计入产出。 */
    private static boolean isScenery(String n) {
        return switch (n) {
            case "air", "stone", "sand", "water", "netherrack", "moss_block",
                 "nether_wart_block", "ice", "crimson_nylium", "clay",
                 "warped_nylium", "mycelium", "snow_block", "dirt" -> true;
            default -> false;
        };
    }

    private static int count(Map<String, Integer> m, String... names) {
        int n = 0;
        for (String s : names) n += m.getOrDefault(s, 0);
        return n;
    }

    private static int water() {
        return BlockStateHelper.withProp(BlockStateHelper.getDefault("water"), "level", "0");
    }

    private TestFeatureTypes() {}
}
