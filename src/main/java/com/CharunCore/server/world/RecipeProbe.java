package com.CharunCore.server.world;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;

/** 【诊断】打印若干物品的合成配方情况，用于定位"某物品合不出来"。 */
public final class RecipeProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        RecipeRegistry.loadAll();

        String[] names = {"crafting_table", "stick", "wooden_pickaxe", "oak_planks",
                          "oak_log", "stone_pickaxe", "furnace", "chest", "torch", "bowl", "barrel"};
        for (String n : names) {
            int id = BlockManager.getItemIdByName(n);
            java.util.List<RecipeRegistry.Recipe> rs = RecipeRegistry.byResult(id);
            System.out.printf("%-18s itemId=%-6d 配方数=%d%n", n, id, rs.size());
            for (RecipeRegistry.Recipe r : rs) {
                StringBuilder g = new StringBuilder();
                for (int i = 0; i < 9; i++) {
                    if (i % 3 == 0) g.append('|');
                    g.append(r.grid[i]).append(',');
                }
                g.append('|');
                System.out.printf("     key=%s shapeless=%s grid=%s%n", r.key, r.shapeless, g);
            }
        }
    }
}
