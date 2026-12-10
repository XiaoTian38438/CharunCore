package com.CharunCore.server.world;

/**
 * 世界边界（原版 `WorldBorder`，混淆 `eqa`）。
 *
 * <h2>真值（`eqa` CFR + `eqa$c` 默认值，1.21.11）</h2>
 * <pre>
 *   DEFAULT_SIZE      = 5.9999968E7   （`eqa.a`）
 *   MAX_SIZE          = 2.9999984E7   （`eqa.b`；也是 `absoluteMaxSize` 的默认值 `n=29999984`）
 *   damagePerBlock    = 0.2           （字段 h）
 *   safeZone          = 5.0           （字段 i）
 *   warningTime       = 15            （字段 j，单位 tick）
 *   warningBlocks     = 5             （字段 k）
 *   中心              = (0, 0)
 * </pre>
 * ★ `eqa$c`（WorldBorderSettings 记录）里 `warning_time` 的默认值是 **300**，
 * 但 `WorldBorder` 的**字段初始化**是 **15** —— 活对象用 15（`r()` 返回字段 j）。两处不一致是原版现状。
 *
 * <h2>几何（`eqa` 方法映射）</h2>
 * <pre>
 *   minX = centerX - size/2      maxX = centerX + size/2
 *   minZ = centerZ - size/2      maxZ = centerZ + size/2
 *   isInside(x,z)     = x >= minX &amp;&amp; x &lt; maxX &amp;&amp; z >= minZ &amp;&amp; z &lt; maxZ      （`a(double,double,double)`，margin=0）
 *   distanceToBorder  = min(x-minX, maxX-x, z-minZ, maxZ-z)              （`b(double,double)`）
 *   clamp(x)          = clamp(x, minX, maxX - 1e-5)                       （`c(double,double,double)`）
 * </pre>
 *
 * <h2>未实现（明确记录）</h2>
 * ❌ 越界伤害（`outside_border`）：原版的应用点在 `ServerPlayer`/`ServerLevel` 的 tick 里，
 * 本轮没有逐字节确认，**不凭猜写公式**。`damagePerBlock`/`safeZone` 只做状态存取与 `/worldborder damage` 回显。
 */
public final class WorldBorder {

    public static final double DEFAULT_SIZE = 5.9999968E7;
    public static final double MAX_SIZE = 2.9999984E7;

    private static volatile double centerX = 0.0;
    private static volatile double centerZ = 0.0;
    /** 当前尺寸；lerp 进行中时由 {@link #size()} 按时间插值。 */
    private static volatile double size = DEFAULT_SIZE;
    private static volatile double lerpFrom = DEFAULT_SIZE;
    private static volatile double lerpTo = DEFAULT_SIZE;
    /** lerp 结束时间（毫秒）；0 或已过期 = 不在 lerp。 */
    private static volatile long lerpEndMs = 0L;
    /** lerp 总时长（毫秒），用于插值比例。 */
    private static volatile long lerpTotalMs = 0L;

    private static volatile double damagePerBlock = 0.2;
    private static volatile double safeZone = 5.0;
    private static volatile int warningBlocks = 5;
    private static volatile int warningTime = 15;
    private static volatile int absoluteMaxSize = (int) MAX_SIZE;

    private WorldBorder() {}

    // ── 状态 ────────────────────────────────────────────────────────────

    public static double centerX() { return centerX; }
    public static double centerZ() { return centerZ; }
    public static double damagePerBlock() { return damagePerBlock; }
    public static double safeZone() { return safeZone; }
    public static int warningBlocks() { return warningBlocks; }
    public static int warningTime() { return warningTime; }
    public static int absoluteMaxSize() { return absoluteMaxSize; }

    /** lerp 结束时间戳（毫秒）；0 = 当前不在 lerp。 */
    public static long lerpEndMs() { return lerpEndMs; }

    /** 当前尺寸（lerp 中按时间线性插值，与原版 `d.getSize()` 一致）。 */
    public static double size() {
        long end = lerpEndMs;
        if (end <= 0) return lerpTo;
        long now = System.currentTimeMillis();
        if (now >= end) {
            lerpEndMs = 0L;
            lerpFrom = lerpTo;
            return lerpTo;
        }
        // 剩余时间 / 总时间 —— 总时间由 lerpFrom 设置时记录
        long total = lerpTotalMs;
        if (total <= 0) return lerpTo;
        double p = (double) (end - now) / (double) total;
        return lerpTo + (lerpFrom - lerpTo) * p;
    }

    public static double minX() { return centerX - size() / 2.0; }
    public static double maxX() { return centerX + size() / 2.0; }
    public static double minZ() { return centerZ - size() / 2.0; }
    public static double maxZ() { return centerZ + size() / 2.0; }

    /** 原版 `WorldBorder.isWithinBounds(x, z)`。 */
    public static boolean isInside(double x, double z) {
        return x >= minX() && x < maxX() && z >= minZ() && z < maxZ();
    }

    /** 原版 `WorldBorder.getDistanceToBorder(x, z)`：界内为正，界外为负。 */
    public static double distanceToBorder(double x, double z) {
        double dNorth = z - minZ();
        double dSouth = maxZ() - z;
        double dWest = x - minX();
        double dEast = maxX() - x;
        return Math.min(Math.min(dWest, dEast), Math.min(dNorth, dSouth));
    }

    /** 原版 `WorldBorder.clampX`：右边界减 1e-5（与 `clampVec3` 一致）。 */
    public static double clampX(double x) {
        return Math.max(minX(), Math.min(maxX() - 1.0E-5, x));
    }

    public static double clampZ(double z) {
        return Math.max(minZ(), Math.min(maxZ() - 1.0E-5, z));
    }

    // ── 变更 ────────────────────────────────────────────────────────────

    /** 立即设置尺寸（原版 `setSize(double)`，等价 lerpTime = 0）。 */
    public static void setSize(double newSize) {
        lerpFrom = size();
        lerpTo = newSize;
        size = newSize;
        lerpEndMs = 0L;
        lerpTotalMs = 0L;
    }

    /**
     * 带过渡地设置尺寸（原版 `setSize(double, long lerpTimeMs)`）。
     *
     * @param lerpTimeMs 过渡毫秒数；0 表示立即
     */
    public static void setSize(double newSize, long lerpTimeMs) {
        if (lerpTimeMs <= 0L) { setSize(newSize); return; }
        lerpFrom = size();
        lerpTo = newSize;
        lerpTotalMs = lerpTimeMs;
        lerpEndMs = System.currentTimeMillis() + lerpTimeMs;
    }

    public static void setCenter(double x, double z) {
        centerX = x;
        centerZ = z;
    }

    public static void setDamagePerBlock(double v) { damagePerBlock = v; }
    public static void setSafeZone(double v) { safeZone = v; }
    public static void setWarningBlocks(int v) { warningBlocks = v; }
    public static void setWarningTime(int v) { warningTime = v; }
    public static void setAbsoluteMaxSize(int v) { absoluteMaxSize = v; }

    /** 用例专用：恢复出厂状态。 */
    public static void reset() {
        centerX = 0.0; centerZ = 0.0;
        size = DEFAULT_SIZE; lerpFrom = DEFAULT_SIZE; lerpTo = DEFAULT_SIZE;
        lerpEndMs = 0L; lerpTotalMs = 0L;
        damagePerBlock = 0.2; safeZone = 5.0;
        warningBlocks = 5; warningTime = 15;
        absoluteMaxSize = (int) MAX_SIZE;
    }
}
