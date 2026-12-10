package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;

/**
 * #82 回归：**挖掘耗时**（原版 `Player.getDestroyProgress`）。
 *
 * <p>★★★ 原版：
 * <pre>
 *   f = stack.getDestroySpeed(state);       // 正确工具=等级速度，否则 **1.0**
 *   if (f &gt; 1.0F) f += efficiency² + 1;     // 效率附魔只在 f&gt;1 时加成
 *   秒 = hardness × (canHarvest ? 1.5 : 5) / f
 * </pre>
 * <p>旧实现用 `tool.equals(getRequiredTool(blockName))` 判"对工具"——**只看类别不看等级**：
 * <ul>
 *   <li>**木镐挖钻石矿**（原版等级不够）被当成"对工具" ⇒ 15.0 秒变 **2.25**；</li>
 *   <li>**石镐挖黑曜石** ⇒ 250 秒变 **18.75**；</li>
 *   <li>`getRequiredTool` 还把 **`furnace`/`smoker`/`blast_furnace` 归成 axe**（原版是镐）；</li>
 *   <li>**效率附魔对挖掘速度完全无效**。</li>
 * </ul>
 */
public final class TestBreakTime {

    private static int id(String item) {
        return BlockManager.getItemIdByName(item);
    }

    private static double sec(String block, String tool) {
        return sec(block, tool, 0);
    }

    private static double sec(String block, String tool, int eff) {
        int it = tool == null ? 0 : id(tool);
        return BlockManager.getBreakSeconds(block, it, eff);
    }

    private static String fmt(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return String.format("%.4f", v);
    }

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#82 挖掘耗时（工具等级 / 效率附魔）");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 等级足够时的基本公式 hardness*1.5/speed ──
        Object[][] aCases = {
                // {方块, 工具, 期望秒, 说明}
                {"stone", "stone_pickaxe", 0.5625},      // 1.5*1.5/4
                {"stone", "diamond_pickaxe", 0.28125},   // 1.5*1.5/8
                {"stone", "netherite_pickaxe", 0.25},    // 1.5*1.5/9
                {"stone", "golden_pickaxe", 0.1875},     // 1.5*1.5/12
                {"diamond_ore", "iron_pickaxe", 0.75},   // 3*1.5/6
                {"obsidian", "diamond_pickaxe", 9.375},  // 50*1.5/8
                {"dirt", "iron_shovel", 0.125},          // 0.5*1.5/6
                {"dirt", null, 0.75},                    // 无工具要求：0.5*1.5/1
        };
        int aBad = 0;
        StringBuilder aDet = new StringBuilder();
        for (Object[] c : aCases) {
            double got = sec((String) c[0], (String) c[1]);
            double want = (Double) c[2];
            if (Math.abs(got - want) > 1e-4) {
                aBad++;
                aDet.append(c[0]).append("/").append(c[1] == null ? "空手" : c[1])
                        .append("=").append(fmt(got)).append("(应").append(fmt(want)).append(") ");
            }
        }
        h.expect("★A 等级足够 8 条（石/钻石/下界合金/金镐挖石头、铁镐挖钻石矿…）不符 " + aBad
                + (aBad > 0 ? "：" + aDet : ""), aBad == 0);

        // ── B ★核心：等级不够 ⇒ 5 倍系数 + 工具速度归 1.0 ──
        Object[][] bCases = {
                {"diamond_ore", "wooden_pickaxe", 15.0},   // 3*5（旧实现 2.25）
                {"diamond_ore", "stone_pickaxe", 15.0},    // 3*5
                {"diamond_ore", "copper_pickaxe", 15.0},   // 铜镐也不够
                {"obsidian", "stone_pickaxe", 250.0},      // 50*5（旧实现 18.75）
                {"obsidian", "iron_pickaxe", 250.0},       // 铁镐也不够
                // ★ 远古残骸是**钻石级**即可（第一版写成"需要下界合金"，被全表否掉）
                {"ancient_debris", "iron_pickaxe", 150.0},    // 30*5（铁镐不够）
                {"ancient_debris", "diamond_pickaxe", 5.625},  // 30*1.5/8（够）
                {"stone", null, 7.5},                      // 空手 1.5*5
        };
        int bBad = 0;
        StringBuilder bDet = new StringBuilder();
        for (Object[] c : bCases) {
            double got = sec((String) c[0], (String) c[1]);
            double want = (Double) c[2];
            if (Math.abs(got - want) > 1e-4) {
                bBad++;
                bDet.append(c[0]).append("/").append(c[1] == null ? "空手" : c[1])
                        .append("=").append(fmt(got)).append("(应").append(fmt(want)).append(") ");
            }
        }
        h.expect("★B 等级不够 7 条（木/石镐挖钻石矿 = 15 秒、石/铁镐挖黑曜石 = 250 秒）不符 "
                + bBad + (bBad > 0 ? "：" + bDet : ""), bBad == 0);

        // ── C 工具类别：熔炉要镐不要斧（旧实现 getRequiredTool 归成 axe）──
        double furnacePick = sec("furnace", "stone_pickaxe");   // 3.5*1.5/4 = 1.3125
        double furnaceAxe = sec("furnace", "stone_axe");       // 3.5*5 = 17.5
        h.expect("★C 熔炉：石镐 " + fmt(furnacePick) + " 秒（应 1.3125）、石斧 " + fmt(furnaceAxe)
                        + " 秒（应 17.5，斧不是正确工具）",
                Math.abs(furnacePick - 1.3125) < 1e-4 && Math.abs(furnaceAxe - 17.5) < 1e-4);

        // ── D 效率附魔：f>1 才加成 f += eff²+1 ──
        double eff0 = sec("stone", "stone_pickaxe", 0);    // 0.5625
        double eff1 = sec("stone", "stone_pickaxe", 1);    // 1.5*1.5/(4+2)  = 0.375
        double eff5 = sec("stone", "stone_pickaxe", 5);    // 1.5*1.5/(4+26) = 0.075
        // 空手 f=1.0 不加成（原版 `if (f > 1.0F)`）
        double handEff5 = sec("stone", null, 5);           // 7.5
        h.expect("★D 效率附魔：石镐 0级 " + fmt(eff0) + " / 1级 " + fmt(eff1) + "（应 0.375）/ "
                        + "5级 " + fmt(eff5) + "（应 0.075）；空手+效率5 " + fmt(handEff5)
                        + "（应 7.5，f=1 不加成）",
                Math.abs(eff1 - 0.375) < 1e-4 && Math.abs(eff5 - 0.075) < 1e-4
                        && Math.abs(handEff5 - 7.5) < 1e-4);

        // ── E 全表一致性：canHarvest=false ⇒ 恰好 h*5 ──
        int eChecked = 0, eBad = 0;
        StringBuilder eDet = new StringBuilder();
        String[] probes = {"wooden_pickaxe", "stone_axe", null};
        for (String block : new String[]{"stone", "diamond_ore", "obsidian", "iron_ore",
                "ancient_debris", "deepslate", "furnace", "chest", "dirt", "gravel"}) {
            float hd = BlockManager.getBlockHardness(block);
            for (String tool : probes) {
                int it = tool == null ? 0 : id(tool);
                boolean ok = BlockManager.canHarvest(block, it);
                double got = BlockManager.getBreakSeconds(block, it);
                eChecked++;
                double want = ok ? hd * 1.5 / BlockManager.toolSpeed(it) : hd * 5.0;
                if (Math.abs(got - want) > 1e-4) {
                    eBad++;
                    if (eDet.length() < 200) {
                        eDet.append(block).append("/").append(tool == null ? "空手" : tool)
                                .append("=").append(fmt(got)).append("(应").append(fmt(want)).append(") ");
                    }
                }
            }
        }
        h.expect("★E 全表一致性（10 方块 × 3 工具 = " + eChecked
                + " 组：canHarvest=false 必须恰好 h×5）不符 " + eBad
                + (eBad > 0 ? "：" + eDet : ""), eBad == 0);

        h.report("#82 挖掘耗时");
    }

    private TestBreakTime() { }
}
