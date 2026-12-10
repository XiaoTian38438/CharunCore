package com.CharunCore.server;

/**
 * `/tick` 的后端状态机（原版 `TickRateManager`，`MinecraftServer.tickRateManager()`）。
 *
 * <h2>原版语义（`TickRateManager`，1.21.11）</h2>
 * <ul>
 *   <li>{@code targetTickRate} 默认 **20**，可设范围 **1..10000**（`TickRateManager.MIN_TICKRATE/MAX_TICKRATE`）；</li>
 *   <li>{@code frozen} 为真时**整个游戏 tick 不推进**（连时间/天气都不动）；</li>
 *   <li>{@code /tick step [n]} 只能在 frozen 下用，放行 **n** 个 tick（默认 1）后继续冻结；</li>
 *   <li>{@code /tick sprint <n>} 用**尽可能快**的速度跑 n 个 tick（原版是循环不 sleep），
 *       `sprint stop` 立刻停止。</li>
 * </ul>
 *
 * <h2>本实现的取舍</h2>
 * 主循环是 `scheduleAtFixedRate(period = 1000/rate ms)`，做不到"不 sleep 的紧循环"。
 * 冲刺改成**每次调度补跑若干 tick**（{@link #SPRINT_BURST} 上限），效果是"明显加速"而不是
 * 原版的"拉满"。★ 这是已知近似，不要当成逐 tick 等价。
 *
 * <p>★★★ `FarmHarness.tickOnce` 也过 {@link #beginTick()} 这道闸门 —— 否则"冻结"在无头
 * 环境里无法验证，且 harness 与主循环会分叉（A4）。
 */
public final class TickController {

    public static final int MIN_RATE = 1;
    public static final int MAX_RATE = 10000;
    public static final int DEFAULT_RATE = 20;

    /** 冲刺阶段每次调度最多补跑的 tick 数。 */
    public static final int SPRINT_BURST = 100;

    private static volatile int rate = DEFAULT_RATE;
    private static volatile boolean frozen = false;
    private static volatile int pendingSteps = 0;
    /** 时钟侧的 step 额度（与 {@link #pendingSteps} 分开计，见 {@link #clockAllowed()}）。 */
    private static volatile int clockSteps = 0;
    private static volatile long sprintRemaining = 0;

    /** 已推进的游戏 tick 计数（含 step / sprint）。 */
    private static volatile long ticks = 0;

    /** 【#102 红测开关】`-Dcharun.legacyTickGate=true` 复现旧行为：没有冻结闸门。 */
    private static final boolean LEGACY_NO_GATE = Boolean.getBoolean("charun.legacyTickGate");

    private TickController() {}

    public static int rate() { return rate; }
    public static boolean frozen() { return frozen; }
    public static int pendingSteps() { return pendingSteps; }
    public static int clockSteps() { return clockSteps; }
    public static long sprintRemaining() { return sprintRemaining; }
    public static long ticks() { return ticks; }

    /** @return false 表示超出原版范围（1..10000），调用方应拒绝。 */
    public static boolean setRate(int r) {
        if (r < MIN_RATE || r > MAX_RATE) return false;
        rate = r;
        return true;
    }

    public static void freeze() { frozen = true; }

    public static void unfreeze() {
        frozen = false;
        pendingSteps = 0;
        clockSteps = 0;
    }

    /** @return false 表示当前没冻结（原版 `/tick step` 在未冻结时报错）。 */
    public static boolean step(int n) {
        if (!frozen) return false;
        int k = Math.max(1, n);
        pendingSteps += k;
        clockSteps += k;
        return true;
    }

    public static void sprint(long n) { sprintRemaining = Math.max(0, n); }

    public static void stopSprint() { sprintRemaining = 0; }

    /** 用例专用：恢复默认（避免冻结状态泄漏到后续用例）。 */
    public static void reset() {
        rate = DEFAULT_RATE;
        frozen = false;
        pendingSteps = 0;
        clockSteps = 0;
        sprintRemaining = 0;
    }

    /**
     * 本次调度是否应当推进**一个**游戏 tick。
     *
     * <p>冻结时只有 {@code /tick step} 攒下的额度能放行；解冻后额度清零。
     */
    public static boolean beginTick() {
        // 【#102 红测开关】复现旧行为：主循环没有冻结闸门（`/tick freeze` 完全无效）。
        if (LEGACY_NO_GATE) { ticks++; return true; }
        if (frozen) {
            if (pendingSteps <= 0) return false;
            pendingSteps--;
            ticks++;
            return true;
        }
        ticks++;
        return true;
    }

    /**
     * 冲刺阶段：取出本次调度最多 {@code max} 个补跑 tick 的额度。
     *
     * @return 需要额外补跑的 tick 数（0 = 不在冲刺）
     */
    public static int drainSprint(int max) {
        if (sprintRemaining <= 0) return 0;
        int n = (int) Math.min(sprintRemaining, max);
        sprintRemaining -= n;
        ticks += n;
        return n;
    }

    /**
     * 时钟（时间/天气）闸门：与 {@link #beginTick()} **不共用** step 额度。
     *
     * <p>本项目把「时间推进」和「世界 tick」放在两个独立定时任务里（BUG7），
     * 所以 `/tick step n` 必须给两边各发 n 个额度，否则 step 之后时间会停住。
     */
    public static boolean clockAllowed() {
        if (frozen) {
            if (clockSteps <= 0) return false;
            clockSteps--;
            return true;
        }
        return true;
    }

    /** 主循环周期（毫秒）：原版是 1000/targetTickRate。 */
    public static long periodMs() { return Math.max(1L, 1000L / rate); }
}
