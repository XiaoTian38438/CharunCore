package com.CharunCore.server.farmtest;

import com.CharunCore.server.TickStats;

/**
 * 【#186】tick 抖动测量器自身的正确性。
 *
 * <p>背景：实机反馈过"玩家帧率忽高忽低（不是设备性能问题）"，但服务端当时**没有任何数据** ——
 * 分不清是"某子系统偶发慢"、"整 tick 均匀慢"还是"调度器落后补跑造成的突发"。
 * 新加的 {@link TickStats} 每 10 秒打一行 p50/p95/max + 超预算次数 + 落后补跑次数 + 热点子系统，
 * 并在单个 tick >90ms 时立刻打一行告警（带最慢的 4 个子系统）。
 *
 * <p>测量器本身错了会误导所有后续优化，所以这里**注入确定耗时**验证统计口径：
 * <ul>
 *   <li>200 tick 里 190 个 5ms、10 个 120ms ⇒ 超 90ms 计数必须正好 10；</li>
 *   <li>p95 必须 > 45ms（10/200 = 5% 正好压在分位线上）；</li>
 *   <li>max 必须 ≈ 120ms；</li>
 *   <li>满 200 tick 必须恰好触发一次汇总（不是 199 也不是 201）。</li>
 * </ul>
 */
public final class TestTickStats {

    public static void run() {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#186 tick 抖动测量器");

        h.expect("★ 测量器默认开启", TickStats.enabled());
        if (!TickStats.enabled()) { h.report("#186 tick 抖动测量器"); return; }

        TickStats.resetForTest();
        h.expect("★ reset 后还没有汇总", TickStats.reportCount() == 0);

        long ms = 1_000_000L;
        for (int i = 0; i < 200; i++) {
            TickStats.beginTick();
            TickStats.section("EntityManager", 2 * ms);
            TickStats.section("FluidEngine", 1 * ms);
            TickStats.section("EntityManager", 1 * ms);      // 同一 tick 内重复出现要累加
            // 前 190 个 5ms，后 10 个 120ms
            TickStats.record((i < 190 ? 5 : 120) * ms);
        }

        h.note("汇总次数=" + TickStats.reportCount()
            + " p50=" + String.format("%.1f", TickStats.lastP50Ms())
            + " p95=" + String.format("%.1f", TickStats.lastP95Ms())
            + " max=" + String.format("%.1f", TickStats.lastMaxMs())
            + " over45=" + TickStats.lastOver45Count()
            + " over90=" + TickStats.lastOver90Count());

        h.expect("★ 满 200 tick 恰好汇总一次", TickStats.reportCount() == 1);
        h.expect("★ 超过 90ms 的 tick 计数 = 10（实测 " + TickStats.lastOver90Count() + "）",
            TickStats.lastOver90Count() == 10);
        h.expect("★ 超过 45ms 的 tick 计数 = 10（5ms 那 190 个不该被算进去，实测 "
            + TickStats.lastOver45Count() + "）", TickStats.lastOver45Count() == 10);
        h.expect("★ p95 > 45ms（5% 分位正好落在 120ms 段，实测 "
            + String.format("%.1f", TickStats.lastP95Ms()) + "）", TickStats.lastP95Ms() > 45);
        h.expect("★ p50 = 5ms（中位数，实测 " + String.format("%.1f", TickStats.lastP50Ms()) + "）",
            Math.abs(TickStats.lastP50Ms() - 5.0) < 0.6);
        h.expect("★ max ≈ 120ms（实测 " + String.format("%.1f", TickStats.lastMaxMs()) + "）",
            TickStats.lastMaxMs() > 119 && TickStats.lastMaxMs() < 130);

        // 落后补跑计数：每 2 刻落后 1.5 个周期 ⇒ 200 刻里应记 100 次
        TickStats.resetForTest();
        TickStats.setPeriodMs(50);
        for (int i = 0; i < 200; i++) {
            TickStats.beginTick();
            if ((i & 1) == 0) TickStats.noteBehind((long) (50 * 1.5 * ms));   // 落后 1.5 周期
            else TickStats.noteBehind((long) (50 * 0.5 * ms));                // 没落后
            TickStats.record(5 * ms);
        }
        h.expect("★ 落后补跑只统计真正超期的（应 100 次，实测 "
                + TickStats.lastBehindCount() + "）", TickStats.lastBehindCount() == 100);

        TickStats.resetForTest();
        FarmHarness.teardownAll();
        h.report("#186 tick 抖动测量器");
    }

    private TestTickStats() {}
}
