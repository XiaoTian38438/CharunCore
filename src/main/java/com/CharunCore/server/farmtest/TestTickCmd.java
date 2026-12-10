package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.TickController;
import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.command.VanillaCommands;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/**
 * #102：`/tick` 命令（原版 `TickCommand` + `TickRateManager`）此前**完全不存在**。
 *
 * <h2>原版语义</h2>
 * <ul>
 *   <li>`targetTickRate` 默认 **20**，范围 **1..10000**；</li>
 *   <li>`frozen` 为真时**整个游戏 tick 不推进**（时间/天气/实体全停）；</li>
 *   <li>`/tick step [n]` 只能冻结时用，放行 n 个 tick（默认 1）；</li>
 *   <li>`/tick sprint <n>` 以最快速度跑 n 个 tick，`sprint stop` 立刻停；</li>
 *   <li>权限等级 **3**。</li>
 * </ul>
 *
 * <h2>本实现的结构</h2>
 * `TickController`（= 原版 `TickRateManager`）持状态；`Main.scheduleClockTask` /
 * `Main.scheduleWorldTask` 各挂一道闸门；`Main.setTickRate` 取消并重建两个定时任务
 * （`scheduleAtFixedRate` 的周期不可变）。
 * ★★★ `FarmHarness.tickOnce` 也必须过同一道闸门 —— 否则"冻结"在无头环境里无法验证，
 * 且 harness 与主循环会分叉（A4）。
 *
 * <h2>断言策略</h2>
 * 全部是**可观察副作用**：`Main.worldAge` 是否推进、`TickController` 的额度是否按预期增减。
 * ★ 时钟侧（`clockAllowed`）只断言 `step` 是否**同时**发放额度，不断言"被消费"——
 * 测试 JVM 里 `Main` 的时钟定时任务可能真的在后台跑，会把额度吃掉（不稳定）。
 *
 * <h2>红测</h2>
 * `-Dcharun.legacyTickGate=true` ⇒ `TickController.beginTick()` 恒返回 true（= 没有冻结闸门，
 * 等价于"`/tick` 根本没接进主循环"）。
 */
public final class TestTickCmd {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#102 /tick（冻结 / 单步 / 冲刺 / 速率）");

        NetworkHandler p = h.player();
        OpList.addOp(p.username, 4);
        TickController.reset();
        long age0 = Main.worldAge;

        try {
            // ── A 默认状态 ──
            h.expect("A 默认目标速率 20 tps（实测 " + TickController.rate() + "）",
                TickController.rate() == 20);
            h.expect("A 默认周期 50 ms（实测 " + TickController.periodMs() + "）",
                TickController.periodMs() == 50);
            h.expect("A 默认未冻结", !TickController.frozen());
            h.expect("A 未冻结时 `/tick step` 必须被拒（原版同样报错）",
                !TickController.step(1));

            // ── B 冻结：tickOnce 不再推进 ──
            p.testRunCommand("tick freeze");
            h.expect("B `/tick freeze` 后 frozen=true", TickController.frozen());
            long before = Main.worldAge;
            for (int i = 0; i < 5; i++) h.tickOnce();
            h.expect("B ★ 冻结后 5 次 tickOnce 不推进 worldAge（实测 +"
                + (Main.worldAge - before) + "）", Main.worldAge == before);

            // ── C step：放行 n 个，然后重新冻住 ──
            p.testRunCommand("tick step 3");
            h.expect("C step 后额度 = 3（实测 " + TickController.pendingSteps() + "）",
                TickController.pendingSteps() == 3);
            h.expect("C step 同时给时钟侧发 3 个额度（实测 " + TickController.clockSteps() + "）",
                TickController.clockSteps() == 3);
            long b2 = Main.worldAge;
            for (int i = 0; i < 3; i++) h.tickOnce();
            h.expect("C ★ step 3 ⇒ 恰好推进 3 个 tick（实测 +" + (Main.worldAge - b2) + "）",
                Main.worldAge - b2 == 3);
            long b3 = Main.worldAge;
            h.tickOnce();
            h.expect("C ★ 额度用完后重新冻住（实测 +" + (Main.worldAge - b3) + "）",
                Main.worldAge == b3);
            h.expect("C 额度已耗尽（实测 " + TickController.pendingSteps() + "）",
                TickController.pendingSteps() == 0);

            // ── D unfreeze：恢复推进 ──
            p.testRunCommand("tick unfreeze");
            h.expect("D `/tick unfreeze` 后 frozen=false", !TickController.frozen());
            long b4 = Main.worldAge;
            for (int i = 0; i < 4; i++) h.tickOnce();
            h.expect("D ★ 解冻后 4 次 tickOnce 推进 4（实测 +" + (Main.worldAge - b4) + "）",
                Main.worldAge - b4 == 4);

            // ── E 冲刺额度 ──
            p.testRunCommand("tick sprint 7");
            h.expect("E `/tick sprint 7` ⇒ 剩余 7（实测 " + TickController.sprintRemaining() + "）",
                TickController.sprintRemaining() == 7);
            int got = TickController.drainSprint(TickController.SPRINT_BURST);
            h.expect("E ★ drainSprint 一次取走全部 7 个（实测 " + got + "）", got == 7);
            h.expect("E 冲刺额度归零（实测 " + TickController.sprintRemaining() + "）",
                TickController.sprintRemaining() == 0);
            h.expect("E 额度为 0 时 drainSprint 返回 0", TickController.drainSprint(100) == 0);
            p.testRunCommand("tick sprint 100");
            p.testRunCommand("tick sprint stop");
            h.expect("E `/tick sprint stop` 清零（实测 " + TickController.sprintRemaining() + "）",
                TickController.sprintRemaining() == 0);

            // ── F 速率边界（原版 1..10000）──
            p.testRunCommand("tick rate 40");
            h.expect("F `/tick rate 40` ⇒ rate=40、周期 25 ms（实测 " + TickController.rate()
                + " / " + Main.tickPeriodMs() + "）",
                TickController.rate() == 40 && Main.tickPeriodMs() == 25);
            p.testRunCommand("tick rate 0");
            h.expect("F ★ 速率 0 被拒（保持 40，实测 " + TickController.rate() + "）",
                TickController.rate() == 40);
            p.testRunCommand("tick rate 10001");
            h.expect("F ★ 速率 10001 被拒（保持 40，实测 " + TickController.rate() + "）",
                TickController.rate() == 40);
            p.testRunCommand("tick rate 1");
            h.expect("F 速率 1 ⇒ 周期 1000 ms（实测 " + Main.tickPeriodMs() + "）",
                Main.tickPeriodMs() == 1000);

            // ── G 权限与接线 ──
            h.expect("G 权限：/tick = Lv" + Permissions.requiredLevel("tick") + "（原版 3）",
                Permissions.requiredLevel("tick") == 3);
            h.expect("G ★ /tick 已接线（isHandled；否则落 default 报未知命令）",
                VanillaCommands.isHandled("tick"));
        } finally {
            // ★ 必须复原：冻结/速率泄漏会让后续用例的 tickOnce 全部失效
            p.testRunCommand("tick unfreeze");
            p.testRunCommand("tick rate 20");
            TickController.reset();
            Main.worldAge = age0;
        }

        h.report("#102 /tick");
    }

    private TestTickCmd() {}
}
