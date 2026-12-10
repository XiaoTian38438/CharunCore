package com.CharunCore.server.world.menu;

import com.CharunCore.server.utils.BlockManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 菜单逻辑共用的小工具。 */
public final class MenuUtil {

    private MenuUtil() {}

    // 【#63】这里原本有一张手写的 `MAX_DMG` 表，已删除。它不只是"缺项"，而是**整表错位**：
    //   · `_axe = 镐耐久+1`（铁斧 251）、`_shovel = 镐耐久-27`（铁铲 223）—— 原版斧/铲与镐**同耐久**；
    //   · `_hoe` 用的是另一套数字（铁锄 48，原版 250）；
    //   · 盔甲二维表的列顺序与 `tools` 数组错位（铁头盔算成 77、下界合金头盔算成 550）。
    //   现统一走 `BlockManager.getMaxDurability`（逐物品表，见 bug_memory 第 51 节）。

    /**
     * ★★★【#63】改为委托 {@link BlockManager#getMaxDurability(String)}：本类原有的手写表
     * 只覆盖几十个名字、且 `mace` 写成 250（原版 **500**）、完全没有铜制工具，
     * 与 `NetworkHandler` 的前缀表**两套互相矛盾**（铁砧修复时按 250 判、手里按 165 判）。
     */
    public static int getMaxDurability(String itemName) {
        return com.CharunCore.server.utils.BlockManager.getMaxDurability(itemName);
    }

    /** 切石机：返回该输入的所有可行产物 id（group 列表）。 */
    /**
     * 【#64】切石机配方（**含产出数量**）：JSON 数据驱动，缺失时回退下面的手写 switch。
     * 返回 {@code List<int[]{项目 itemId, 数量}>}，顺序 = 原版配方 id 字典序。
     */
    public static java.util.List<int[]> stonecutterRecipes(String in) {
        java.util.List<int[]> r = StonecuttingRecipes.forInput(in);
        if (!r.isEmpty()) return r;
        // 回退：旧手写 switch（数量恒 1）
        int[] ids = stonecutterResults(in);
        java.util.List<int[]> out = new java.util.ArrayList<>(ids.length);
        for (int id : ids) out.add(new int[]{id, 1});
        return out;
    }

    public static int[] stonecutterResults(String in) {
        if (in == null) return new int[0];
        String[] cands;
        switch (in) {
            case "stone": cands = new String[]{"stone_slab","stone_stairs","stone_bricks","stone_brick_slab","stone_brick_stairs","stone_brick_wall","chiseled_stone_bricks"}; break;
            case "granite": cands = new String[]{"granite_slab","granite_stairs","granite_wall","polished_granite","polished_granite_slab","polished_granite_stairs","polished_granite_wall"}; break;
            case "diorite": cands = new String[]{"diorite_slab","diorite_stairs","diorite_wall","polished_diorite","polished_diorite_slab","polished_diorite_stairs","polished_diorite_wall"}; break;
            case "andesite": cands = new String[]{"andesite_slab","andesite_stairs","andesite_wall","polished_andesite","polished_andesite_slab","polished_andesite_stairs","polished_andesite_wall"}; break;
            case "sandstone": cands = new String[]{"sandstone_slab","sandstone_stairs","sandstone_wall","chiseled_sandstone","cut_sandstone","cut_sandstone_slab"}; break;
            case "red_sandstone": cands = new String[]{"red_sandstone_slab","red_sandstone_stairs","red_sandstone_wall","chiseled_red_sandstone","cut_red_sandstone","cut_red_sandstone_slab"}; break;
            case "quartz_block": cands = new String[]{"quartz_slab","quartz_stairs","quartz_pillar","chiseled_quartz_block","smooth_quartz"}; break;
            case "cobblestone": cands = new String[]{"cobblestone_slab","cobblestone_stairs","cobblestone_wall"}; break;
            case "stone_bricks": cands = new String[]{"stone_brick_slab","stone_brick_stairs","stone_brick_wall","chiseled_stone_bricks"}; break;
            case "bricks": cands = new String[]{"brick_slab","brick_stairs","brick_wall"}; break;
            case "nether_bricks": cands = new String[]{"nether_brick_slab","nether_brick_stairs","nether_brick_wall","chiseled_nether_bricks"}; break;
            case "red_nether_bricks": cands = new String[]{"red_nether_brick_slab","red_nether_brick_stairs","red_nether_brick_wall"}; break;
            case "blackstone": cands = new String[]{"blackstone_slab","blackstone_stairs","blackstone_wall","polished_blackstone","polished_blackstone_slab","polished_blackstone_stairs","polished_blackstone_wall","chiseled_polished_blackstone"}; break;
            case "polished_blackstone": cands = new String[]{"polished_blackstone_slab","polished_blackstone_stairs","polished_blackstone_wall"}; break;
            case "polished_blackstone_bricks": cands = new String[]{"polished_blackstone_brick_slab","polished_blackstone_brick_stairs","polished_blackstone_brick_wall","chiseled_polished_blackstone"}; break;
            case "prismarine": cands = new String[]{"prismarine_slab","prismarine_stairs","prismarine_bricks","prismarine_brick_slab","prismarine_brick_stairs","prismarine_wall"}; break;
            case "purpur_block": cands = new String[]{"purpur_slab","purpur_stairs","purpur_pillar"}; break;
            case "end_stone": cands = new String[]{"end_stone_bricks"}; break;
            case "deepslate": cands = new String[]{"deepslate_slab","deepslate_stairs","deepslate_wall","deepslate_bricks","deepslate_brick_slab","deepslate_brick_stairs","deepslate_brick_wall","chiseled_deepslate","cracked_deepslate_bricks","cracked_deepslate_tiles"}; break;
            case "cobbled_deepslate": cands = new String[]{"cobbled_deepslate_slab","cobbled_deepslate_stairs","cobbled_deepslate_wall"}; break;
            case "basalt": cands = new String[]{"polished_basalt"}; break;
            case "copper_block": cands = new String[]{"cut_copper_slab","cut_copper_stairs","cut_copper","exposed_cut_copper","weathered_cut_copper","oxidized_cut_copper"}; break;
            case "mossy_stone_bricks": cands = new String[]{"mossy_stone_brick_slab","mossy_stone_brick_stairs","mossy_stone_brick_wall"}; break;
            case "mossy_cobblestone": cands = new String[]{"mossy_cobblestone_slab","mossy_cobblestone_stairs","mossy_cobblestone_wall"}; break;
            case "tuff": cands = new String[]{"tuff_slab","tuff_stairs","tuff_bricks","tuff_brick_slab","tuff_brick_stairs","tuff_brick_wall","chiseled_tuff"}; break;
            case "calcite": cands = new String[]{"calcite_slab","calcite_stairs"}; break;
            default: cands = new String[]{in + "_slab", in + "_stairs", in + "_bricks", in + "_wall", in + "_pillar"};
        }
        java.util.ArrayList<Integer> out = new java.util.ArrayList<>();
        for (String c : cands) {
            int id = BlockManager.getItemIdByName(c);
            if (id > 0) out.add(id);
        }
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    /** 切石机全部配方条目(input -> 每个可行产物), 供配方书(recipe_book_add type=3)推送左侧样式列表。 */
    public static java.util.List<StonecutterEntry> stonecutterEntries() {
        java.util.List<StonecutterEntry> out = new java.util.ArrayList<>();
        String[] inputs = {
            "stone","granite","diorite","andesite","sandstone","red_sandstone","quartz_block",
            "cobblestone","stone_bricks","bricks","nether_bricks","red_nether_bricks","blackstone",
            "polished_blackstone","polished_blackstone_bricks","prismarine","purpur_block","end_stone",
            "deepslate","cobbled_deepslate","basalt","copper_block","mossy_stone_bricks",
            "mossy_cobblestone","tuff","calcite"
        };
        for (String in : inputs) {
            int inId = BlockManager.getItemIdByName(in);
            if (inId <= 0) continue;
            for (int rid : stonecutterResults(in)) {
                out.add(new StonecutterEntry(in, BlockManager.itemIdToName(rid)));
            }
        }
        return out;
    }

    /** 切石机配方书条目: 输入物品名 + 产物物品名。 */
    public static class StonecutterEntry {
        public final String input;
        public final String result;
        public StonecutterEntry(String input, String result) {
            this.input = input; this.result = result;
        }
    }

    /** 信标可选主/副效果协议 id（对齐 MobEffect 协议 id）。 */
    public static int[] beaconEffects() {
        return new int[]{0,2,4,7,9,10,11,12,15}; // speed,haste,strength,jump_boost,regeneration,resistance,fire_resistance,water_breathing,night_vision (0 基注册表 id)
    }

    /** 锻造台升级模板物品名。 */
    public static boolean isSmithingTemplate(String name) {
        return name != null && (name.equals("netherite_upgrade") || name.endsWith("upgrade_smithing_template"));
    }
}
