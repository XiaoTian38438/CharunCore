package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;

/**
 * #84b 回归：**剑的特殊挖掘速度 + 水下/悬空惩罚**。
 *
 * <p>原版 `SwordItem.getDestroySpeed`：
 * <pre>
 *   if (state.is(COBWEB)) return 15.0F;
 *   if (state.is(#sword_efficient)) return 1.5F;   // 树叶/藤蔓/南瓜/西瓜/可可/缠怨藤…
 * </pre>
 * <p>原版 `Player.getDestroySpeed` 末尾：
 * <pre>
 *   if (isEyeInFluid(WATER) &amp;&amp; !hasAquaAffinity) f /= 5.0F;
 *   if (!onGround) f /= 5.0F;                       // 两者可叠加 = /25
 * </pre>
 */
public final class TestBreakEnv {

    private static int id(String item) {
        return BlockManager.getItemIdByName(item);
    }

    private static double sec(String block, String tool) {
        int it = tool == null ? 0 : id(tool);
        return BlockManager.getBreakSeconds(block, it, 0);
    }

    private static double secEnv(String block, String tool, boolean water, boolean ground,
                                 boolean aqua) {
        int it = tool == null ? 0 : id(tool);
        return BlockManager.getBreakSeconds(block, it, 0, water, ground, aqua);
    }

    private static String fmt(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return String.format("%.4f", v);
    }

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#84b 剑速 / 水下悬空惩罚");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 剑对蛛网 speed=15 ──
        double cobwebSword = sec("cobweb", "iron_sword");
        double cobwebHand = sec("cobweb", null);
        // ★ 蛛网硬度是 **4.0**（第一版按 0.5 算，被用例当场否掉）
        h.expect("★A 蛛网：铁剑 " + fmt(cobwebSword) + " 秒（应 0.4 = 4×1.5/15）、空手 "
                        + fmt(cobwebHand) + " 秒（应 20 = 4×5）",
                Math.abs(cobwebSword - 0.4) < 1e-4 && Math.abs(cobwebHand - 20.0) < 1e-4);

        // ── B 剑对 #sword_efficient（树叶，需递归展开 #leaves）speed=1.5 ──
        double leavesSword = sec("oak_leaves", "iron_sword");
        double leavesHand = sec("oak_leaves", null);
        h.expect("★B 橡树叶：铁剑 " + fmt(leavesSword) + " 秒（应 0.2 = 0.2×1.5/1.5）、空手 "
                        + fmt(leavesHand) + " 秒（应 0.3）",
                Math.abs(leavesSword - 0.2) < 1e-4 && Math.abs(leavesHand - 0.3) < 1e-4);

        // ── C 环境惩罚系数 ──
        float fNormal = BlockManager.environmentFactor(false, true, false);
        float fWater = BlockManager.environmentFactor(true, true, false);
        float fAir = BlockManager.environmentFactor(false, false, false);
        float fBoth = BlockManager.environmentFactor(true, false, false);
        float fAqua = BlockManager.environmentFactor(true, true, true);
        h.expect("★C 环境系数：常态 " + fNormal + "（1）、水下 " + fWater + "（0.2）、悬空 " + fAir
                        + "（0.2）、水下+悬空 " + fBoth + "（0.04）、水下速掘 " + fAqua + "（1）",
                Math.abs(fNormal - 1.0f) < 1e-6 && Math.abs(fWater - 0.2f) < 1e-6
                        && Math.abs(fAir - 0.2f) < 1e-6 && Math.abs(fBoth - 0.04f) < 1e-6
                        && Math.abs(fAqua - 1.0f) < 1e-6);

        // ── D 端到端：石镐挖石头在各环境下的秒数 ──
        double base = secEnv("stone", "stone_pickaxe", false, true, false);     // 0.5625
        double water = secEnv("stone", "stone_pickaxe", true, true, false);     // 2.8125
        double air = secEnv("stone", "stone_pickaxe", false, false, false);     // 2.8125
        double both = secEnv("stone", "stone_pickaxe", true, false, false);     // 14.0625
        double aqua = secEnv("stone", "stone_pickaxe", true, true, true);       // 0.5625
        h.expect("★D 端到端（石镐挖石头）：常态 " + fmt(base) + " / 水下 " + fmt(water)
                        + " / 悬空 " + fmt(air) + " / 两者 " + fmt(both) + " / 水下速掘 " + fmt(aqua),
                Math.abs(base - 0.5625) < 1e-3 && Math.abs(water - 2.8125) < 1e-3
                        && Math.abs(air - 2.8125) < 1e-3 && Math.abs(both - 14.0625) < 1e-3
                        && Math.abs(aqua - 0.5625) < 1e-3);

        h.report("#84b 剑速 / 环境惩罚");
    }

    private TestBreakEnv() { }
}
