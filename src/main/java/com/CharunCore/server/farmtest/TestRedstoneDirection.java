package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;

/**
 * 方块域轴④d-4：**运行期方向探针** —— 搭真实电路，看**哪一侧**真的亮了。
 *
 * <p>★★★ 为什么必须有这个用例：逐 state 表对拍（`signals` / `strong`）只能验
 * **"规则形状"**（实现是不是读了 `facing` 这个属性），**验不出"物理方向"** ——
 * 把"朝 facing"写成"朝 opposite(facing)"，表对拍依旧 0 不一致（两侧用的是同一个整数下标）。
 * #58 的观察者翻转就是这样被表漏掉、只能靠本用例实测抓出来的。
 *
 * <p>本用例断言的是**物理不变量**（与 facing 到底叫什么无关）：
 * <ul>
 *   <li><b>中继器/比较器</b>：输入在 `opposite(facing)` 侧，输出在 `facing` 侧
 *       （原版 `DiodeBlock.getStateForPlacement` = `getHorizontalDirection().getOpposite()`
 *       ⇒ 项目存放的 facing 就是输出侧）；</li>
 *   <li><b>观察者</b>：**监视一面、输出另一面** —— 原版 `updateNeighborsInFront` 通知的是
 *       `pos.relative(FACING.getOpposite())`，而监视的是 `FACING` 侧
 *       ⇒ 改变 facing 侧那一块时，**对面**的灯亮、facing 侧的线不带电。</li>
 * </ul>
 */
public final class TestRedstoneDirection {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#58 运行期方向探针：中继器/比较器/观察者 哪一侧亮");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 中继器：输入在 opposite(facing)，输出在 facing ──
        int x = 2, y = 1, z = 130;
        h.rawFill(x - 3, y - 1, z - 2, x + 4, y + 2, z + 2, "air");
        h.rawFill(x - 3, y - 1, z - 2, x + 4, y - 1, z + 2, "stone");
        // #59 之后 facing = **输入侧**：输入在西 ⇒ facing=west、输出朝东
        h.set(x, y, z, "repeater", FarmHarness.props("facing", "west",
                "delay", "1", "locked", "false", "powered", "false"));
        h.set(x + 1, y, z, "redstone_lamp");        // 输出侧
        h.tick(4);
        h.set(x - 1, y, z, "redstone_block");       // 输入侧
        boolean repOut = everLit(h, x + 1, y, z, 12);
        h.expect("★A 中继器 facing=east：输入在西 ⇒ **东侧**灯亮", repOut);

        // ── B 比较器：同上 ──
        int z2 = 140;
        h.rawFill(x - 3, y - 1, z2 - 2, x + 4, y + 2, z2 + 2, "air");
        h.rawFill(x - 3, y - 1, z2 - 2, x + 4, y - 1, z2 + 2, "stone");
        h.set(x, y, z2, "comparator", FarmHarness.props("facing", "west",
                "mode", "compare", "powered", "false"));
        h.set(x + 1, y, z2, "redstone_lamp");
        h.tick(4);
        h.set(x - 1, y, z2, "redstone_block");
        boolean cmpOut = everLit(h, x + 1, y, z2, 12);
        h.expect("★B 比较器 facing=east：输入在西 ⇒ **东侧**灯亮", cmpOut);

        // ── C 观察者：监视 facing 侧，输出 opposite(facing) ──
        // ★ 必须用**红石粉**读功率：灯/机关走的是 `providesPower`（方向盲），判不出方向。
        int z3 = 150;
        h.rawFill(x - 3, y - 1, z3 - 2, x + 4, y + 2, z3 + 2, "air");
        h.rawFill(x - 3, y - 1, z3 - 2, x + 4, y - 1, z3 + 2, "stone");
        h.set(x, y, z3, "observer", FarmHarness.props("facing", "east", "powered", "false"));
        h.set(x + 1, y, z3, "stone");               // 被监视的方块（facing 侧）
        h.set(x - 1, y, z3, "redstone_wire");       // 输出侧（opposite(facing)）
        h.tick(6);
        h.set(x + 1, y, z3, "cobblestone");         // 制造变化
        int maxBack = 0;
        StringBuilder trace = new StringBuilder();
        for (int tt = 0; tt < 8; tt++) {
            h.tickOnce();
            int pw = wirePower(h, x - 1, y, z3);
            maxBack = Math.max(maxBack, pw);
            if (tt < 3) trace.append("t").append(tt).append("=").append(pw).append(' ');
        }
        h.expect("★C 观察者 facing=east：改**东侧**方块 ⇒ **西侧**粉被供电到 15（实测峰值 "
                + maxBack + "；" + trace + "）", maxBack == 15);

        // ── D 观察者**不**朝监视侧输出：把监视侧那一格放成粉，脉冲期间它必须仍是 0 ──
        //   ★ 这一段才是真正能分辨"输出侧写反"的对照：旧实现朝 facing 输出 ⇒ 这里会变 15。
        int z4 = 160;
        h.rawFill(x - 3, y - 1, z4 - 2, x + 4, y + 2, z4 + 2, "air");
        h.rawFill(x - 3, y - 1, z4 - 2, x + 4, y - 1, z4 + 2, "stone");
        h.set(x, y, z4, "observer", FarmHarness.props("facing", "east", "powered", "false"));
        h.set(x + 1, y, z4, "redstone_wire");       // 监视侧（同时作为"会不会被输出到"的探针）
        h.tick(6);
        h.set(x, y + 1, z4, "stone");               // 从侧面制造一次更新来触发脉冲
        int maxWatch = 0;
        for (int t = 0; t < 8; t++) {
            h.tickOnce();
            maxWatch = Math.max(maxWatch, wirePower(h, x + 1, y, z4));
        }
        h.expect("★D 观察者**不**朝监视侧输出：监视侧粉 power 恒 0（实测峰值 " + maxWatch + "）",
                maxWatch == 0);

        // ── E 反向对照：机关不能"方向盲"——中继器侧面的灯必须不亮 ──
        int z5 = 170;
        h.rawFill(x - 3, y - 1, z5 - 2, x + 4, y + 2, z5 + 2, "air");
        h.rawFill(x - 3, y - 1, z5 - 2, x + 4, y - 1, z5 + 2, "stone");
        h.set(x, y, z5, "repeater", FarmHarness.props("facing", "west",
                "delay", "1", "locked", "false", "powered", "false"));
        h.set(x, y + 1, z5, "redstone_lamp");       // 中继器**侧面**（正上方）
        h.set(x + 1, y, z5, "redstone_lamp");       // 输出侧
        h.tick(4);
        h.set(x - 1, y, z5, "redstone_block");      // 只从背面给输入
        boolean sideLit = everLit(h, x, y + 1, z5, 12);
        boolean outLit = "true".equals(BlockStateHelper.getProp(h.state(x + 1, y, z5), "lit"));
        h.expect("★E 中继器侧面的灯**不**应亮（方向盲则会亮）：侧=" + sideLit + " 输出=" + outLit,
                !sideLit && outLit);

        FarmHarness.teardownAll();
        h.report("#58 方向探针");
    }

    /** 逐 tick 观察某灯有没有在 max 刻内亮过。 */
    private static boolean everLit(FarmHarness h, int x, int y, int z, int max) {
        for (int t = 0; t < max; t++) {
            h.tickOnce();
            if ("true".equals(BlockStateHelper.getProp(h.state(x, y, z), "lit"))) return true;
        }
        return false;
    }

    private static int wirePower(FarmHarness h, int x, int y, int z) {
        String p = BlockStateHelper.getProp(h.state(x, y, z), "power");
        if (p == null) return -1;
        try { return Integer.parseInt(p); } catch (Exception e) { return -1; }
    }

    private TestRedstoneDirection() {}
}
