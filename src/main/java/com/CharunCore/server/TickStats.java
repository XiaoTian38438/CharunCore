package com.CharunCore.server;

/**
 * tick 抖动测量器（回答"玩家帧率忽高忽低"这类问题时先要拿到的东西）。
 *
 * <p>实机表现是客户端卡顿/画面抖动，但服务端当时**没有任何数据**能说明是
 * "某个子系统偶发慢" 还是 "整 tick 均匀慢" 还是 "调度器补跑导致的突发"。
 * 本类只做三件事：
 * <ol>
 *   <li>按子系统累计 {@link System#nanoTime()}（每 tick 约 12 次调用，成本可忽略）；</li>
 *   <li>记录每 tick 总耗时，统计 p50/p95/max 与超预算 tick 数；</li>
 *   <li>每 200 tick（10 秒）打一行汇总；出现 >90ms 的 tick 时**立刻**打一行告警，
 *       带上当时最慢的三个子系统 —— 这样实机卡一下就能在日志里对上号。</li>
 * </ol>
 *
 * <p>★ 另一条同样重要的证据：{@link #behind} —— 世界 tick 用
 * {@code scheduleAtFixedRate(50ms)} 驱动，任务一旦超过 50ms 就会"追赶"，连续补跑，
 * 客户端看到的就是突发卡顿而不是均匀掉帧。behind 计数直接反映这件事。
 *
 * <p>开关：{@code -Dcharun.tickStats=false} 可关（默认开，开销可忽略）。
 */
public final class TickStats {

    private static final boolean ON = !"false".equals(System.getProperty("charun.tickStats"));

    /** 目标 tick 周期（毫秒），由 Main 在改 tick rate 时同步。 */
    private static volatile double periodMs = 50.0;

    private static final int WINDOW = 200;      // 10 秒
    private static final int MAX_SECTIONS = 16;

    // ── 每 tick 的临时累加（只在世界 tick 线程上读写）──
    private static final String[] secNames = new String[MAX_SECTIONS];
    private static final long[] secNano = new long[MAX_SECTIONS];
    private static int secCount;

    private static long tickStart;
    private static int tickIndex;
    private static long behind;

    // ── 窗口聚合 ──
    private static final long[] windowTickNano = new long[WINDOW];
    private static int windowPos;
    private static int windowFilled;
    private static long windowMaxNano;
    private static String windowWorstTick = "";
    private static int over45, over90;
    private static final long[] windowSecNano = new long[MAX_SECTIONS];
    private static final String[] windowSecNames = new String[MAX_SECTIONS];
    private static int windowSecCount;

    // ── 最近一次汇总的只读快照（用例断言用）──
    private static double lastP50, lastP95, lastMax;
    private static int lastOver45, lastOver90, lastBehind, reports;

    public static double lastP50Ms() { return lastP50; }
    public static double lastP95Ms() { return lastP95; }
    public static double lastMaxMs() { return lastMax; }
    public static int lastOver45Count() { return lastOver45; }
    public static int lastOver90Count() { return lastOver90; }
    public static int lastBehindCount() { return lastBehind; }
    public static int reportCount() { return reports; }
    public static boolean enabled() { return ON; }
    /** 用例用：清空窗口与累计，保证断言不受前面 tick 影响。 */
    public static void resetForTest() {
        java.util.Arrays.fill(windowTickNano, 0);
        java.util.Arrays.fill(windowSecNano, 0);
        java.util.Arrays.fill(windowSecNames, null);
        windowSecCount = 0; windowMaxNano = 0; windowWorstTick = "";
        over45 = over90 = 0; behind = 0; windowFilled = 0; windowPos = 0;
        secCount = 0; tickStart = 0; tickIndex = 0;
    }

    private TickStats() {}

    public static void setPeriodMs(double ms) {
        periodMs = ms;
    }

    // ── 每 tick 生命周期 ───────────────────────────────────────────────────

    public static void beginTick() {
        if (!ON) return;
        tickStart = System.nanoTime();
        secCount = 0;
    }

    /** 记录一个子系统的耗时。name 相同的调用会累加（同一 tick 内多次调用）。 */
    public static void section(String name, long nanos) {
        if (!ON) return;
        for (int i = 0; i < secCount; i++) {
            if (secNames[i].equals(name)) { secNano[i] += nanos; return; }
        }
        if (secCount < MAX_SECTIONS) {
            secNames[secCount] = name;
            secNano[secCount] = nanos;
            secCount++;
        }
    }

    /** 世界 tick 结束：记总耗时、判超预算、必要时立刻告警、每 200 tick 汇总一次。 */
    public static void endTick() {
        if (!ON || tickStart == 0) return;
        long total = System.nanoTime() - tickStart;
        tickStart = 0;
        record(total);
    }

    /** 纯记账（与时钟解耦，便于用例注入确定的耗时）。 */
    public static void record(long total) {
        if (!ON) return;
        tickIndex++;

        windowTickNano[windowPos++] = total;
        if (windowPos >= WINDOW) windowPos = 0;
        if (windowFilled < WINDOW) windowFilled++;
        if (total > windowMaxNano) {
            windowMaxNano = total;
            windowWorstTick = describeSections();
        }
        double ms = total / 1e6;
        if (ms > 45) over45++;
        if (ms > 90) {
            over90++;
            System.out.printf("[TickStats] ★ 慢 tick %.1f ms（预算 %.0f ms，第 %d 刻）%s%n",
                ms, periodMs, tickIndex, describeSections());
        }
        for (int i = 0; i < secCount; i++) {
            int slot = findOrAddWindowSection(secNames[i]);
            if (slot >= 0) windowSecNano[slot] += secNano[i];
        }

        if (windowFilled >= WINDOW && windowPos == 0) report();
    }

    /** 世界 tick 实际开始时间落后计划多少（>1 个周期 ⇒ 调度器在追赶）。 */
    public static void noteBehind(long nanosBehind) {
        if (!ON) return;
        if (nanosBehind > periodMs * 1e6) behind++;
    }

    // ── 汇总 ───────────────────────────────────────────────────────────────

    private static void report() {
        long[] copy = java.util.Arrays.copyOf(windowTickNano, windowFilled);
        java.util.Arrays.sort(copy);
        double p50 = copy[copy.length / 2] / 1e6;
        double p95 = copy[Math.min(copy.length - 1, (int) (copy.length * 0.95))] / 1e6;
        double max = copy[copy.length - 1] / 1e6;
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("[TickStats] %d tick | 预算 %.0fms | p50 %.1f / p95 %.1f / max %.1f ms"
                + " | >45ms %d 次, >90ms %d 次, 落后补跑 %d 次",
            windowFilled, periodMs, p50, p95, max, over45, over90, behind));
        // 平均耗时最高的三个子系统（窗口内平均到每 tick）
        int[] order = new int[windowSecCount];
        for (int i = 0; i < windowSecCount; i++) order[i] = i;
        for (int i = 0; i < windowSecCount; i++) {
            for (int j = i + 1; j < windowSecCount; j++) {
                if (windowSecNano[order[j]] > windowSecNano[order[i]]) {
                    int t = order[i]; order[i] = order[j]; order[j] = t;
                }
            }
        }
        sb.append(" | 热点: ");
        for (int i = 0; i < Math.min(3, windowSecCount); i++) {
            int s = order[i];
            sb.append(String.format("%s %.2fms/tick", windowSecNames[s],
                windowSecNano[s] / 1e6 / windowFilled));
            if (i < Math.min(3, windowSecCount) - 1) sb.append(", ");
        }
        System.out.println(sb);
        if (!windowWorstTick.isEmpty()) {
            System.out.println("[TickStats]   最慢一刻明细: " + windowWorstTick);
        }
        lastP50 = p50; lastP95 = p95; lastMax = max;
        lastOver45 = over45; lastOver90 = over90; lastBehind = (int) behind;
        reports++;

        // 重置窗口
        java.util.Arrays.fill(windowTickNano, 0);
        java.util.Arrays.fill(windowSecNano, 0);
        java.util.Arrays.fill(windowSecNames, null);
        windowSecCount = 0;
        windowMaxNano = 0;
        windowWorstTick = "";
        over45 = over90 = 0;
        behind = 0;
        windowFilled = 0;
        windowPos = 0;
    }

    /** 立刻打印一份当前窗口的汇总（`/tick stats` 用）。 */
    public static void reportNow() {
        if (!ON) { System.out.println("[TickStats] 已被 -Dcharun.tickStats=false 关闭"); return; }
        if (windowFilled == 0) { System.out.println("[TickStats] 还没有数据"); return; }
        report();
    }

    private static String describeSections() {
        StringBuilder sb = new StringBuilder("[");
        int[] order = new int[secCount];
        for (int i = 0; i < secCount; i++) order[i] = i;
        for (int i = 0; i < secCount; i++) {
            for (int j = i + 1; j < secCount; j++) {
                if (secNano[order[j]] > secNano[order[i]]) {
                    int t = order[i]; order[i] = order[j]; order[j] = t;
                }
            }
        }
        for (int i = 0; i < Math.min(4, secCount); i++) {
            int s = order[i];
            sb.append(String.format("%s=%.1fms", secNames[s], secNano[s] / 1e6));
            if (i < Math.min(4, secCount) - 1) sb.append(' ');
        }
        return sb.append(']').toString();
    }

    private static int findOrAddWindowSection(String name) {
        for (int i = 0; i < windowSecCount; i++) {
            if (name.equals(windowSecNames[i])) return i;
        }
        if (windowSecCount >= MAX_SECTIONS) return -1;
        windowSecNames[windowSecCount] = name;
        return windowSecCount++;
    }
}
