package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * #26: 进入下界传送门消失。
 *
 * <p>症状（用户实测）：走进下界传送门后人不见了 —— 实际上是**在两地之间来回震荡**，
 * 客户端一直处于"正在加载另一维度"的状态，看起来像凭空消失。
 *
 * <p>根因（两处叠加）：
 * <ol>
 *   <li>{@code teleportToDimension} 把玩家放在**门内**（{@code this.y = py + 1.0}
 *       且 XZ 就是门柱所在格），只靠 {@code portalTimer = -300} 做 5 秒冷却。
 *       冷却一过，玩家仍站在门里 → 80 tick 倒计时瞬间攒满 → **又被传回去**。</li>
 *   <li>原版 {@code PortalProcessor} 的语义是"传送后必须**先离开传送门**才能再次触发"，
 *       项目完全没有这个"重新武装"概念，所以震荡无法自愈。</li>
 * </ol>
 *
 * <p>修复：(a) 新增 {@code portalArmed}，只有真正离开门（tick 扫不到传送门方块）
 * 才重新武装；(b) 落点改为门前一格（{@code pz±2}，门为 {@code axis=x} 开口朝 ±Z）
 * 的可站立位置，而不是门内。
 */
public final class TestPortalTravel {

    public static void run() {
        FarmHarness h = new FarmHarness(
                com.CharunCore.server.world.DimensionType.OVERWORLD, 2800, 200, 2800);
        FarmHarness.section("#26 传送门: 传送后必须先离开门才能再次触发, 且不得落在门内");

        NetworkHandler p = h.player;

        // ── 1. 初始状态：门是"已武装"的 ──
        h.expect("#26 新玩家传送门处于已武装状态", isArmed(p));

        // ── 2. ★ 直接驱动真实状态机 tickPortalState（不是测试里复刻一份） ──
        // 2a. 站在下界门里：累积 80 tick 后应触发传送
        setArmed(p, true);
        setPortalTimer(p, 79);
        h.expect("#26 门内第 80 tick 触发下界传送",
                tickPortal(p, "nether_portal") == ACT_NETHER);
        h.expect("#26 触发后立即解除武装", !isArmed(p));
        h.expect("#26 触发后倒计时归零", portalTimerOf(p) == 0);

        // 2b. ★ 核心钉子：仍在门里、未武装 —— 即使再站 80 tick 也绝不能传送
        //     这正是修复前"进入传送门消失"的成因（来回震荡）。
        setPortalTimer(p, 79);
        h.expect("#26 未武装时门内 80 tick 不得再次传送(防来回震荡)",
                tickPortal(p, "nether_portal") == ACT_NONE);
        h.expect("#26 未武装时保持阻塞(倒计时被钉在 79)", portalTimerOf(p) == 79);
        h.expect("#26 连续 5 次 tick 都不会传送",
                tickPortal(p, "nether_portal") == ACT_NONE
                && tickPortal(p, "nether_portal") == ACT_NONE
                && tickPortal(p, "nether_portal") == ACT_NONE
                && tickPortal(p, "nether_portal") == ACT_NONE
                && tickPortal(p, "nether_portal") == ACT_NONE);

        // 2c. 玩家离开传送门 -> 重新武装
        h.expect("#26 离开传送门时本 tick 不传送",
                tickPortal(p, null) == ACT_NONE);
        h.expect("#26 离开传送门后重新武装", isArmed(p));

        // 2d. 再次走入 -> 又能触发（闭环）
        setPortalTimer(p, 79);
        h.expect("#26 重新走入门后可再次触发", tickPortal(p, "nether_portal") == ACT_NETHER);

        // ── 3. 末地门语义 ────────────────────────────────────────────────────
        setArmed(p, true); setPortalTimer(p, 79);
        p.currentDim = com.CharunCore.server.world.DimensionType.OVERWORLD;
        h.expect("#26 主世界末地门 -> 去末地",
                tickPortal(p, "end_portal") == ACT_END);
        setArmed(p, true); setPortalTimer(p, 79);
        p.currentDim = com.CharunCore.server.world.DimensionType.THE_END;
        h.expect("#26 末地出口门 -> 播终末 Credits",
                tickPortal(p, "end_portal") == ACT_END_CREDITS);
        p.currentDim = com.CharunCore.server.world.DimensionType.OVERWORLD;

        // ── 4. 末地折跃门：瞬时传送，带负计时器冷却 ────────────────────────
        setPortalTimer(p, 0);
        h.expect("#26 折跃门立即传送", tickPortal(p, "end_gateway") == ACT_GATEWAY);
        h.expect("#26 折跃门传送后进入负冷却", portalTimerOf(p) < 0);

        // ── 5. 门内外判定：scanPortalBlock 的 AABB 语义 ────────────────────
        h.expect("#26 scanPortalBlock 存在(门内外判定入口)", hasScanPortalBlock());
        h.rawFill(2810, 199, 2810, 2814, 205, 2814, "air");
        h.rawFill(2810, 198, 2810, 2814, 198, 2814, "stone");
        placePortal(h, 2812, 200, 2812);
        p.x = 2812.5; p.y = 200.0; p.z = 2812.5;
        h.expect("#26 站在门柱那一格时判定为'在传送门内'",
                "nether_portal".equals(invokeScanPortalBlock(p)));
        p.x = 2812.5; p.y = 200.0; p.z = 2800.5;
        h.expect("#26 远离传送门时判定为'不在门内'",
                invokeScanPortalBlock(p) == null);
        p.x = 2812.5; p.y = 200.0; p.z = 2812.5;

        // ── 6. 落点不得在门内（findStandableBesidePortal） ──────────────────
        int[] stand = invokeFindStandableBesidePortal(p,
                com.CharunCore.server.world.DimensionType.OVERWORLD, 2812, 200, 2812);
        h.expect("#26 门前必须能找到一个可站立落脚点", stand != null);
        if (stand != null) {
            h.expect("#26 落脚点不在门的传送门方块格内(z 方向退开 >= 2 格)",
                    Math.abs(stand[2] - 2812) >= 2);
            h.expect("#26 落脚点脚下是实心地面",
                    com.CharunCore.server.world.WorldManager.getBlockState(
                            com.CharunCore.server.world.DimensionType.OVERWORLD,
                            stand[0], stand[1] - 1, stand[2]) != 0);
            h.expect("#26 落脚点脚/头两格可通行",
                    com.CharunCore.server.world.WorldManager.getBlockState(
                            com.CharunCore.server.world.DimensionType.OVERWORLD,
                            stand[0], stand[1], stand[2]) == 0
                    && com.CharunCore.server.world.WorldManager.getBlockState(
                            com.CharunCore.server.world.DimensionType.OVERWORLD,
                            stand[0], stand[1] + 1, stand[2]) == 0);
        }

        // 门前被完全堵死时，兜底退回门内（此时只有 portalArmed 能防震荡）
        h.rawFill(2812, 199, 2810, 2812, 205, 2810, "stone");
        h.rawFill(2812, 199, 2814, 2812, 205, 2814, "stone");
        int[] blocked = invokeFindStandableBesidePortal(p,
                com.CharunCore.server.world.DimensionType.OVERWORLD, 2812, 200, 2812);
        h.expect("#26 门前被堵死时不崩溃(返回 null 走门内兜底)", blocked == null
                || Math.abs(blocked[2] - 2812) >= 2);

        h.report("#26 传送门往返");
        h.removePlayers();
    }

    // ── 辅助 ─────────────────────────────────────────────────────────────

    private static void placePortal(FarmHarness h, int x, int y, int z) {
        for (int ox = -1; ox <= 2; ox++) {
            for (int oy = 0; oy <= 4; oy++) {
                boolean edge = (ox == -1 || ox == 2 || oy == 4);
                if (edge) {
                    h.rawSet(x + ox, y + oy, z, "obsidian");
                } else {
                    h.rawSet(x + ox, y + oy, z, "nether_portal", FarmHarness.props("axis", "x"));
                }
            }
        }
    }

    private static boolean isArmed(NetworkHandler p) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("portalArmed");
            f.setAccessible(true);
            return f.getBoolean(p);
        } catch (Exception e) {
            throw new RuntimeException("反射读取 portalArmed 失败", e);
        }
    }

    private static void setArmed(NetworkHandler p, boolean v) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("portalArmed");
            f.setAccessible(true);
            f.setBoolean(p, v);
        } catch (Exception e) {
            throw new RuntimeException("反射写入 portalArmed 失败", e);
        }
    }

    private static void setPortalTimer(NetworkHandler p, int v) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("portalTimer");
            f.setAccessible(true);
            f.setInt(p, v);
        } catch (Exception e) {
            throw new RuntimeException("反射写入 portalTimer 失败", e);
        }
    }

    static final int ACT_NONE = 0;
    static final int ACT_GATEWAY = 1;
    static final int ACT_NETHER = 2;
    static final int ACT_END_CREDITS = 3;
    static final int ACT_END = 4;

    /** ★ 直接驱动生产代码里的状态机（不是测试里复刻 —— 复刻会掩盖"tick 没接上守卫"的 bug）。 */
    private static int tickPortal(NetworkHandler p, String portalName) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("tickPortalState", String.class);
            m.setAccessible(true);
            return (int) m.invoke(p, portalName);
        } catch (Exception e) {
            throw new RuntimeException("调用 tickPortalState 失败", e);
        }
    }

    private static int portalTimerOf(NetworkHandler p) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("portalTimer");
            f.setAccessible(true);
            return f.getInt(p);
        } catch (Exception e) {
            throw new RuntimeException("反射读取 portalTimer 失败", e);
        }
    }

    private static boolean hasScanPortalBlock() {
        try {
            NetworkHandler.class.getDeclaredMethod("scanPortalBlock");
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private static String invokeScanPortalBlock(NetworkHandler p) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("scanPortalBlock");
            m.setAccessible(true);
            return (String) m.invoke(p);
        } catch (Exception e) {
            throw new RuntimeException("调用 scanPortalBlock 失败", e);
        }
    }

    private static int[] invokeFindStandableBesidePortal(NetworkHandler p,
            com.CharunCore.server.world.DimensionType dim, int px, int py, int pz) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("findStandableBesidePortal",
                    com.CharunCore.server.world.DimensionType.class, int.class, int.class, int.class);
            m.setAccessible(true);
            return (int[]) m.invoke(p, dim, px, py, pz);
        } catch (Exception e) {
            throw new RuntimeException("调用 findStandableBesidePortal 失败", e);
        }
    }
}
