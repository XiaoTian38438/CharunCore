package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;

/**
 * 方块域轴④d-3：**红石时序**（延迟以游戏刻计）。
 *
 * <p>本域没有"逐 state 表"可对拍，只能**测**：给定电路，逐 tick 观察状态翻转的时刻。
 * 权威常量来自原版字节码：
 * <ul>
 *   <li>中继器 `RepeaterBlock.getDelay(state)` = `state.getValue(DELAY) * 2`
 *       （`egg.h` 字节码：`getValue(DELAY)` → `iconst_2` → `imul`）
 *       ⇒ delay=1..4 对应 **2/4/6/8 游戏刻**；</li>
 *   <li>比较器：同为 `DiodeBlock`，无 DELAY 属性 ⇒ 固定 **2 刻**；</li>
 *   <li>观察者：`ObserverBlock.tick` 里 `scheduleTick(pos, state, 2)` ⇒ **2 刻**；</li>
 *   <li>红石火把：`neighborChanged` 后经 `scheduleTick(..., 2)` 才翻转 ⇒ **2 刻**。</li>
 * </ul>
 *
 * <p>★ 时序错不影响"静态能不能亮"，但会毁掉**时钟**（脉冲宽度/周期）与**竞争**类机器，
 * 这类问题用逐 state 对拍永远看不出来，只能测时间。
 */
public final class TestRedstoneTiming {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#56 红石时序：中继器 2N / 比较器 2 / 观察者 2 / 火把 2（游戏刻）");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 中继器 delay=1..4 → 2/4/6/8 刻（上升沿 + 下降沿）──
        int bad = 0;
        StringBuilder det = new StringBuilder();
        for (int delay = 1; delay <= 4; delay++) {
            int z = 70 + delay * 4;
            int x = 2, y = 1;
            h.rawFill(x - 2, y - 1, z - 2, x + 5, y + 2, z + 2, "air");
            h.rawFill(x - 2, y - 1, z - 2, x + 5, y - 1, z + 2, "stone");
            // ★#59：facing = 输入侧（输入在 x = 西侧）⇒ facing=west
            h.set(x + 1, y, z, "repeater", FarmHarness.props("facing", "west",
                    "delay", String.valueOf(delay), "locked", "false", "powered", "false"));
            h.tick(4);
            int up = ticksUntil(h, x + 1, y, z, "powered", true, 30);
            h.set(x, y, z, "redstone_block");           // 给输入
            up = ticksUntil(h, x + 1, y, z, "powered", true, 30);
            h.set(x, y, z, 0);                          // 撤输入
            int down = ticksUntil(h, x + 1, y, z, "powered", false, 30);
            int want = delay * 2;
            det.append("delay=").append(delay).append(" 升").append(up).append("/降").append(down)
               .append("(期望").append(want).append(") ");
            if (up != want || down != want) bad++;
        }
        h.expect("★A 中继器 delay=1..4 → 2/4/6/8 游戏刻：" + det, bad == 0);

        // ── B 比较器 → 2 刻 ──
        int z2 = 90, x2 = 2, y2 = 1;
        h.rawFill(x2 - 2, y2 - 1, z2 - 2, x2 + 5, y2 + 2, z2 + 2, "air");
        h.rawFill(x2 - 2, y2 - 1, z2 - 2, x2 + 5, y2 - 1, z2 + 2, "stone");
        // ★#59：facing = 输入侧（输入在 x2 = 西侧）
        h.set(x2 + 1, y2, z2, "comparator", FarmHarness.props("facing", "west",
                "mode", "compare", "powered", "false"));
        h.tick(4);
        h.set(x2, y2, z2, "redstone_block");
        int cmpUp = ticksUntil(h, x2 + 1, y2, z2, "powered", true, 30);
        h.set(x2, y2, z2, 0);
        int cmpDown = ticksUntil(h, x2 + 1, y2, z2, "powered", false, 30);
        h.expect("★B 比较器 2 刻：升=" + cmpUp + " 降=" + cmpDown + "（期望 2/2）",
                cmpUp == 2 && cmpDown == 2);

        // ── C 红石火把：支撑块被强充能后 2 刻熄灭，撤电后 2 刻点亮 ──
        int z3 = 100, x3 = 2, y3 = 1;
        h.rawFill(x3 - 2, y3 - 1, z3 - 2, x3 + 5, y3 + 2, z3 + 2, "air");
        h.rawFill(x3 - 2, y3 - 1, z3 - 2, x3 + 5, y3 - 1, z3 + 2, "stone");
        h.set(x3, y3, z3, "stone");                     // 支撑块
        h.set(x3, y3 + 1, z3, "redstone_torch", FarmHarness.props("lit", "true"));
        h.tick(4);
        // ★ 必须用**真正的强充能源**：红石块只是弱电源（#55），不会点亮支撑块。
        //   用侧墙拉杆（face=wall, facing=east ⇒ 依附西侧的支撑块）强充能。
        h.set(x3 + 1, y3, z3, "lever", FarmHarness.props("face", "wall", "facing", "east",
                "powered", "false"));
        h.tick(2);
        h.set(x3 + 1, y3, z3, "lever", FarmHarness.props("face", "wall", "facing", "east",
                "powered", "true"));
        int torchOff = ticksUntil(h, x3, y3 + 1, z3, "lit", false, 30);
        h.set(x3 + 1, y3, z3, "lever", FarmHarness.props("face", "wall", "facing", "east",
                "powered", "false"));
        int torchOn = ticksUntil(h, x3, y3 + 1, z3, "lit", true, 30);
        // 【#56 已修】第二跳（updateNeighborsInFront）+ 火把翻转调度 2 刻
        h.expect("★C 红石火把 2 刻：灭=" + torchOff + " 亮=" + torchOn + "（期望 2/2）",
                torchOff == 2 && torchOn == 2);

        // ── D 观察者：脉冲宽 2 刻（先量到上升沿，再量到下降沿）──
        int z4 = 110, x4 = 2, y4 = 1;
        h.rawFill(x4 - 3, y4 - 1, z4 - 2, x4 + 5, y4 + 2, z4 + 2, "air");
        h.rawFill(x4 - 3, y4 - 1, z4 - 2, x4 + 5, y4 - 1, z4 + 2, "stone");
        h.set(x4, y4, z4, "observer", FarmHarness.props("facing", "east", "powered", "false"));
        h.set(x4 + 1, y4, z4, "stone");                 // 被观察的方块（项目按 facing 侧监视）
        h.tick(6);
        h.set(x4 + 1, y4, z4, "cobblestone");           // 制造变化
        int obsUp = ticksUntil(h, x4, y4, z4, "powered", true, 30);
        int obsDown = ticksUntil(h, x4, y4, z4, "powered", false, 30);
        // 观察者脉冲宽度原版 = 2 刻；上升沿本身也应在 2 刻内
        // 【#57 已修】`registerTracked` 的基线改用 putIfAbsent（原来每次邻居变化都覆盖基线）
        h.expect("★D 观察者：上升 " + obsUp + " 刻，脉宽 " + obsDown + " 刻（期望 ≤2 / 2）",
                obsUp >= 1 && obsUp <= 2 && obsDown == 2);

        // ── E 活塞（只报告，不断言：头部落位由 moving 实体负责）──
        int z5 = 120, x5 = 2, y5 = 1;
        h.rawFill(x5 - 3, y5 - 1, z5 - 2, x5 + 5, y5 + 2, z5 + 2, "air");
        h.rawFill(x5 - 3, y5 - 1, z5 - 2, x5 + 5, y5 - 1, z5 + 2, "stone");
        h.set(x5, y5, z5, "piston", FarmHarness.props("facing", "east", "extended", "false"));
        h.tick(4);
        h.set(x5 - 1, y5, z5, "redstone_block");
        int pisUp = ticksUntil(h, x5, y5, z5, "extended", true, 30);
        h.set(x5 - 1, y5, z5, 0);
        int pisDown = ticksUntil(h, x5, y5, z5, "extended", false, 30);
        h.note("[E·报告] 活塞 伸=" + pisUp + " 缩=" + pisDown + " 刻（原版伸=0/缩=0 的状态翻转，头部另计）");

        FarmHarness.teardownAll();
        h.report("#56 红石时序");
    }

    /** 逐 tick 等到某方块的某个属性变成期望值，返回经过的刻数；超时返回 -1。 */
    private static int ticksUntil(FarmHarness h, int x, int y, int z,
                                  String prop, boolean want, int max) {
        for (int t = 0; t <= max; t++) {
            String v = BlockStateHelper.getProp(h.state(x, y, z), prop);
            boolean cur = "true".equals(v);
            if (cur == want) return t;
            h.tickOnce();
        }
        return -1;
    }

    private TestRedstoneTiming() {}
}
