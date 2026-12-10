package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import java.lang.reflect.Method;

/**
 * #5 / #53 / exploit 回归：{@code RedstoneEngine.isRedstoneConductor} 必须与原版
 * {@code BlockBehaviour.isRedstoneConductor} **逐 state 一致**。
 *
 * <p>权威数据来源：原版 jar 实测（{@code tmp-truth/harness/BlockRedstoneCond.java}，
 * 用动态代理桩化 {@code BlockGetter} 接口后跑原版 {@code isRedstoneConductor}，
 * 全 29671 个 state 枚举，导出 {@code block/vanilla_redstone_cond.txt}）。
 *
 * <p>★★★ 本用例分两段，**故意分开**，因为两段的判别力不同：
 * <ol>
 *   <li><b>A 段：独立硬编码断言</b> —— 不读任何数据表，只用「同方块不同 state 必须给出
 *       不同判定」这条原版语义手写期望值。这是真正的红测：旧的**方块级**实现
 *       （{@code REDSTONE_CONDUCTORS} 名字集合）对同一个方块的 6 个 state 只会给出
 *       同一个答案，因此 {@code *_slab[type=double]} 与 {@code *_slab[type=bottom]}
 *       必然有一个错 ⇒ 必 FAIL。</li>
 *   <li><b>B 段：全表对拍</b> —— 逐 state 与 jar 导出的表比。⚠ 这段是「表 vs 表」，
 *       同源，判别力弱于 A 段，只用来抓"表被截断/只加载了一部分"这类回归；
 *       所以必须同时断言**实际比了多少条**（29671），否则路径错会 0 比对假绿灯。</li>
 * </ol>
 *
 * <p>旧实现（#5）用 {@code isSolidOpaque} 当代理，284/1140 个方块判定不一致，
 * 其中<b>活塞/活塞头/粘性活塞被误判为导体</b> ⇒ 通电活塞把 15 级"传"给前方 TNT
 * ⇒ <b>TNT 复制（生电 exploit）失效</b>。
 */
public final class TestRedstoneConductor {

    /** 原版：17 种潜影盒全部 6 个朝向都是导体（方块级表整族缺失）。 */
    private static final String[] SHULKER = {
            "shulker_box", "white_shulker_box", "orange_shulker_box", "magenta_shulker_box",
            "light_blue_shulker_box", "yellow_shulker_box", "lime_shulker_box", "pink_shulker_box",
            "gray_shulker_box", "light_gray_shulker_box", "cyan_shulker_box", "purple_shulker_box",
            "blue_shulker_box", "brown_shulker_box", "green_shulker_box", "red_shulker_box",
            "black_shulker_box"
    };

    /** 原版：`type=double` 是导体，`type=bottom/top` 不是。 */
    private static final String[] SLABS = {
            "oak_slab", "stone_slab", "smooth_stone_slab", "cobblestone_slab", "sandstone_slab",
            "deepslate_tile_slab", "polished_blackstone_slab", "bamboo_mosaic_slab",
            "acacia_slab", "mud_brick_slab", "quartz_slab", "purpur_slab"
    };

    /** 原版实测的非导体（旧 {@code isSolidOpaque} 代理会把这些判成导体）。 */
    private static final String[] NOT_CONDUCTOR = {
            "piston", "sticky_piston", "piston_head", "moving_piston", "tnt",
            "redstone_block", "redstone_wire", "glass", "lever", "observer",
            "repeater", "comparator", "chest", "hopper", "scaffolding"
    };

    /** 原版实测的导体。 */
    private static final String[] CONDUCTOR = {
            "stone", "dirt", "oak_planks", "white_wool", "oak_log", "crafting_table", "note_block"
    };

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#53 isRedstoneConductor 逐 state 与原版一致");

        Method isCond = reflect();

        // ══════════════════════════════════════════════════════════════════
        // A 段：独立硬编码断言（真正的红测）
        // ══════════════════════════════════════════════════════════════════
        int aChecked = 0, aBad = 0;
        StringBuilder aFirst = new StringBuilder();

        // A1 双半砖是导体、单半砖不是 —— 方块级实现无法区分
        for (String b : SLABS) {
            int def = BlockStateHelper.getDefault(b);
            if (def <= 0) continue;
            int dbl = BlockStateHelper.withProp(def, "type", "double");
            int bot = BlockStateHelper.withProp(def, "type", "bottom");
            int top = BlockStateHelper.withProp(def, "type", "top");
            aChecked += 3;
            if (!invoke(isCond, dbl)) { aBad++; note(aFirst, b + "[type=double] 应为导体"); }
            if (invoke(isCond, bot))  { aBad++; note(aFirst, b + "[type=bottom] 不应为导体"); }
            if (invoke(isCond, top))  { aBad++; note(aFirst, b + "[type=top] 不应为导体"); }
        }

        // A2 潜影盒全部 state 都是导体 —— 方块级表整族缺失
        int shulkerStates = 0;
        for (String b : SHULKER) {
            int def = BlockStateHelper.getDefault(b);
            if (def <= 0) continue;
            BlockStateHelper.BlockData bd = BlockStateHelper.getByState(def);
            for (int s = bd.minStateId; s <= bd.maxStateId; s++) {
                aChecked++;
                shulkerStates++;
                if (!invoke(isCond, s)) { aBad++; note(aFirst, b + " state " + s + " 应为导体"); }
            }
        }

        // A3 点名非导体 / 导体（#5 exploit 直接相关）
        for (String b : NOT_CONDUCTOR) {
            int def = BlockStateHelper.getDefault(b);
            if (def <= 0) continue;
            aChecked++;
            if (invoke(isCond, def)) { aBad++; note(aFirst, b + " 不应为导体"); }
        }
        for (String b : CONDUCTOR) {
            int def = BlockStateHelper.getDefault(b);
            if (def <= 0) continue;
            aChecked++;
            if (!invoke(isCond, def)) { aBad++; note(aFirst, b + " 应为导体"); }
        }

        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        h.expect("★A 逐 state 硬编码断言（不读数据表）：核对 " + aChecked + " 个 state（含潜影盒 "
                        + shulkerStates + " 个），不一致 " + aBad
                        + (aBad > 0 ? " —— 首批: " + aFirst : ""),
                aChecked > 100 && aBad == 0);

        // 分组小结，便于定位是哪一类错
        h.expect("★A1 双半砖是导体、单半砖不是（" + SLABS.length + " 种台阶 × 3 种 type）",
                slabOk(isCond));

        // ══════════════════════════════════════════════════════════════════
        // B 段：逐 state 全表对拍（抓"表被截断/只加载一部分"）
        // ══════════════════════════════════════════════════════════════════
        int compared = 0, mismatch = 0, deltaVsBlockLevel = 0;
        StringBuilder bFirst = new StringBuilder();
        java.io.File f = new java.io.File("block/vanilla_redstone_cond.txt");
        if (!f.isFile()) {
            f = new java.io.File("../block/vanilla_redstone_cond.txt");
        }
        if (f.isFile()) {
            try (java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(f),
                        java.nio.charset.StandardCharsets.UTF_8))) {
                String ln;
                while ((ln = r.readLine()) != null) {
                    // 格式 `R <stateId> <0|1>`（★ 两个空格，不能用"两段 indexOf"）
                    String[] p = ln.trim().split("\\s+");
                    if (p.length < 3 || !"R".equals(p[0])) continue;
                    int id;
                    boolean expect;
                    try {
                        id = Integer.parseInt(p[1]);
                        expect = Integer.parseInt(p[2]) != 0;
                    } catch (NumberFormatException nfe) {
                        continue;
                    }
                    boolean got = invoke(isCond, id);
                    compared++;
                    if (got != expect) {
                        mismatch++;
                        if (bFirst.length() < 400) {
                            bFirst.append(BlockStateHelper.getName(id)).append('#').append(id)
                                  .append("(期望").append(expect).append("实际").append(got).append(") ");
                        }
                    }
                    // ★ 用**引擎的答案**与方块级名字表比，而不是用文件里的期望值 ——
                    //   后者恒 226，等于只断言"表里有值"，零判别力（回退旧实现仍会绿）。
                    if (got != legacyBlockLevel(id)) deltaVsBlockLevel++;
                }
            } catch (Exception e) {
                h.expect("★B 逐 state 全表对拍：读取失败 " + e.getMessage(), false);
            }
        }
        // ★ 必须断言"实际比了多少条"，否则文件路径错 = 0 比对 = 假绿灯
        h.expect("★B 逐 state 全表对拍：实际比对 " + compared + " 个 state，不一致 " + mismatch
                        + (mismatch > 0 ? " —— 首批: " + bFirst : ""),
                compared == 29671 && mismatch == 0);
        // 原版逐 state 表与方块级名字表的差集 = 226（17×6 潜影盒 + 62×2 双半砖）
        h.expect("★B 引擎真的用了逐 state 表（与方块级名字表差集 " + deltaVsBlockLevel + " 个 state）",
                deltaVsBlockLevel == 226);

        // 关键方块点名断言（#5 / exploit 的直接相关方块）
        h.expect("★ 活塞/活塞头/粘性活塞 不是导体（否则 TNT 复制失效）",
                !cond(isCond, "piston") && !cond(isCond, "piston_head")
                        && !cond(isCond, "sticky_piston") && !cond(isCond, "moving_piston"));
        h.expect("★ 石头/泥土/橡木木板/羊毛 是导体",
                cond(isCond, "stone") && cond(isCond, "dirt")
                        && cond(isCond, "oak_planks") && cond(isCond, "white_wool"));

        FarmHarness.teardownAll();
        h.report("#53 红石导体逐 state");
    }

    private static boolean slabOk(Method m) {
        for (String b : SLABS) {
            int def = BlockStateHelper.getDefault(b);
            if (def <= 0) continue;
            if (!invoke(m, BlockStateHelper.withProp(def, "type", "double"))) return false;
            if (invoke(m, BlockStateHelper.withProp(def, "type", "bottom"))) return false;
            if (invoke(m, BlockStateHelper.withProp(def, "type", "top"))) return false;
        }
        return true;
    }

    /** 旧的方块级名字表（= 修复前的实现），只用于量出"逐 state 表多判了多少 state"。 */
    private static boolean legacyBlockLevel(int state) {
        String n = BlockStateHelper.getName(state);
        if (n == null) return false;
        int i = n.indexOf(':');
        if (i >= 0) n = n.substring(i + 1);
        if (n.endsWith("_shulker_box") || n.equals("shulker_box")) return false;
        if (n.endsWith("_slab")) return false;
        return LEGACY_BLOCK_LEVEL.contains(n);
    }

    /**
     * 旧的方块级导体名字集合（366 项，由默认态 dump 导出）。
     * ⚠ 这里**故意保留一份独立的拷贝**，不要改成反射读引擎里的表 ——
     * 那样就成了"自己比自己"，差集恒 0，断言失去判别力。
     */
    private static final java.util.Set<String> LEGACY_BLOCK_LEVEL = java.util.Set.of(
            "acacia_log", "acacia_planks", "acacia_wood", "amethyst_block", "ancient_debris", "andesite",
            "bamboo_block", "bamboo_mosaic", "bamboo_planks", "barrel", "barrier", "basalt",
            "bedrock", "bee_nest", "beehive", "birch_log", "birch_planks", "birch_wood",
            "black_concrete", "black_concrete_powder", "black_glazed_terracotta", "black_terracotta", "black_wool", "blackstone",
            "blast_furnace", "blue_concrete", "blue_concrete_powder", "blue_glazed_terracotta", "blue_ice", "blue_terracotta",
            "blue_wool", "bone_block", "bookshelf", "brain_coral_block", "bricks", "brown_concrete",
            "brown_concrete_powder", "brown_glazed_terracotta", "brown_mushroom_block", "brown_terracotta", "brown_wool", "bubble_coral_block",
            "budding_amethyst", "calcite", "cartography_table", "carved_pumpkin", "chain_command_block", "cherry_log",
            "cherry_planks", "cherry_wood", "chiseled_bookshelf", "chiseled_copper", "chiseled_deepslate", "chiseled_nether_bricks",
            "chiseled_polished_blackstone", "chiseled_quartz_block", "chiseled_red_sandstone", "chiseled_resin_bricks", "chiseled_sandstone", "chiseled_stone_bricks",
            "chiseled_tuff", "chiseled_tuff_bricks", "clay", "coal_block", "coal_ore", "coarse_dirt",
            "cobbled_deepslate", "cobblestone", "command_block", "copper_block", "copper_ore", "cracked_deepslate_bricks",
            "cracked_deepslate_tiles", "cracked_nether_bricks", "cracked_polished_blackstone_bricks", "cracked_stone_bricks", "crafter", "crafting_table",
            "creaking_heart", "crimson_hyphae", "crimson_nylium", "crimson_planks", "crimson_stem", "crying_obsidian",
            "cut_copper", "cut_red_sandstone", "cut_sandstone", "cyan_concrete", "cyan_concrete_powder", "cyan_glazed_terracotta",
            "cyan_terracotta", "cyan_wool", "dark_oak_log", "dark_oak_planks", "dark_oak_wood", "dark_prismarine",
            "dead_brain_coral_block", "dead_bubble_coral_block", "dead_fire_coral_block", "dead_horn_coral_block", "dead_tube_coral_block", "deepslate",
            "deepslate_bricks", "deepslate_coal_ore", "deepslate_copper_ore", "deepslate_diamond_ore", "deepslate_emerald_ore", "deepslate_gold_ore",
            "deepslate_iron_ore", "deepslate_lapis_ore", "deepslate_redstone_ore", "deepslate_tiles", "diamond_block", "diamond_ore",
            "diorite", "dirt", "dispenser", "dried_kelp_block", "dripstone_block", "dropper",
            "emerald_block", "emerald_ore", "end_stone", "end_stone_bricks", "exposed_chiseled_copper", "exposed_copper",
            "exposed_cut_copper", "fire_coral_block", "fletching_table", "furnace", "gilded_blackstone", "gold_block",
            "gold_ore", "granite", "grass_block", "gravel", "gray_concrete", "gray_concrete_powder",
            "gray_glazed_terracotta", "gray_terracotta", "gray_wool", "green_concrete", "green_concrete_powder", "green_glazed_terracotta",
            "green_terracotta", "green_wool", "hay_block", "honeycomb_block", "horn_coral_block", "infested_chiseled_stone_bricks",
            "infested_cobblestone", "infested_cracked_stone_bricks", "infested_deepslate", "infested_mossy_stone_bricks", "infested_stone", "infested_stone_bricks",
            "iron_block", "iron_ore", "jack_o_lantern", "jigsaw", "jukebox", "jungle_log",
            "jungle_planks", "jungle_wood", "lapis_block", "lapis_ore", "light_blue_concrete", "light_blue_concrete_powder",
            "light_blue_glazed_terracotta", "light_blue_terracotta", "light_blue_wool", "light_gray_concrete", "light_gray_concrete_powder", "light_gray_glazed_terracotta",
            "light_gray_terracotta", "light_gray_wool", "lime_concrete", "lime_concrete_powder", "lime_glazed_terracotta", "lime_terracotta",
            "lime_wool", "lodestone", "loom", "magenta_concrete", "magenta_concrete_powder", "magenta_glazed_terracotta",
            "magenta_terracotta", "magenta_wool", "magma_block", "mangrove_log", "mangrove_planks", "mangrove_roots",
            "mangrove_wood", "melon", "moss_block", "mossy_cobblestone", "mossy_stone_bricks", "mud",
            "mud_bricks", "muddy_mangrove_roots", "mushroom_stem", "mycelium", "nether_bricks", "nether_gold_ore",
            "nether_quartz_ore", "nether_wart_block", "netherite_block", "netherrack", "note_block", "oak_log",
            "oak_planks", "oak_wood", "obsidian", "ochre_froglight", "orange_concrete", "orange_concrete_powder",
            "orange_glazed_terracotta", "orange_terracotta", "orange_wool", "oxidized_chiseled_copper", "oxidized_copper", "oxidized_cut_copper",
            "packed_ice", "packed_mud", "pale_moss_block", "pale_oak_log", "pale_oak_planks", "pale_oak_wood",
            "pearlescent_froglight", "pink_concrete", "pink_concrete_powder", "pink_glazed_terracotta", "pink_terracotta", "pink_wool",
            "podzol", "polished_andesite", "polished_basalt", "polished_blackstone", "polished_blackstone_bricks", "polished_deepslate",
            "polished_diorite", "polished_granite", "polished_tuff", "prismarine", "prismarine_bricks", "pumpkin",
            "purple_concrete", "purple_concrete_powder", "purple_glazed_terracotta", "purple_terracotta", "purple_wool", "purpur_block",
            "purpur_pillar", "quartz_block", "quartz_bricks", "quartz_pillar", "raw_copper_block", "raw_gold_block",
            "raw_iron_block", "red_concrete", "red_concrete_powder", "red_glazed_terracotta", "red_mushroom_block", "red_nether_bricks",
            "red_sand", "red_sandstone", "red_terracotta", "red_wool", "redstone_lamp", "redstone_ore",
            "reinforced_deepslate", "repeating_command_block", "resin_block", "resin_bricks", "respawn_anchor", "rooted_dirt",
            "sand", "sandstone", "sculk", "sculk_catalyst", "shroomlight", "slime_block",
            "smithing_table", "smoker", "smooth_basalt", "smooth_quartz", "smooth_red_sandstone", "smooth_sandstone",
            "smooth_stone", "snow_block", "soul_sand", "soul_soil", "spawner", "sponge",
            "spruce_log", "spruce_planks", "spruce_wood", "stone", "stone_bricks", "stripped_acacia_log",
            "stripped_acacia_wood", "stripped_bamboo_block", "stripped_birch_log", "stripped_birch_wood", "stripped_cherry_log", "stripped_cherry_wood",
            "stripped_crimson_hyphae", "stripped_crimson_stem", "stripped_dark_oak_log", "stripped_dark_oak_wood", "stripped_jungle_log", "stripped_jungle_wood",
            "stripped_mangrove_log", "stripped_mangrove_wood", "stripped_oak_log", "stripped_oak_wood", "stripped_pale_oak_log", "stripped_pale_oak_wood",
            "stripped_spruce_log", "stripped_spruce_wood", "stripped_warped_hyphae", "stripped_warped_stem", "structure_block", "suspicious_gravel",
            "suspicious_sand", "target", "terracotta", "test_block", "test_instance_block", "trial_spawner",
            "tube_coral_block", "tuff", "tuff_bricks", "vault", "verdant_froglight", "warped_hyphae",
            "warped_nylium", "warped_planks", "warped_stem", "warped_wart_block", "waxed_chiseled_copper", "waxed_copper_block",
            "waxed_cut_copper", "waxed_exposed_chiseled_copper", "waxed_exposed_copper", "waxed_exposed_cut_copper", "waxed_oxidized_chiseled_copper", "waxed_oxidized_copper",
            "waxed_oxidized_cut_copper", "waxed_weathered_chiseled_copper", "waxed_weathered_copper", "waxed_weathered_cut_copper", "weathered_chiseled_copper", "weathered_copper",
            "weathered_cut_copper", "wet_sponge", "white_concrete", "white_concrete_powder", "white_glazed_terracotta", "white_terracotta",
            "white_wool", "yellow_concrete", "yellow_concrete_powder", "yellow_glazed_terracotta", "yellow_terracotta", "yellow_wool"
    );

    private static Method reflect() {
        try {
            Method m = Class.forName("com.CharunCore.server.world.RedstoneEngine")
                    .getDeclaredMethod("isRedstoneConductor", int.class);
            m.setAccessible(true);
            return m;
        } catch (Exception e) {
            throw new RuntimeException("无法反射 isRedstoneConductor", e);
        }
    }

    private static boolean invoke(Method m, int state) {
        try { return (Boolean) m.invoke(null, state); }
        catch (Exception e) { return false; }
    }

    private static boolean cond(Method m, String name) {
        int d = BlockStateHelper.getDefault(name);
        return d > 0 && invoke(m, d);
    }

    private static void note(StringBuilder sb, String s) {
        if (sb.length() < 400) sb.append(s).append("; ");
    }

    private TestRedstoneConductor() {}
}
