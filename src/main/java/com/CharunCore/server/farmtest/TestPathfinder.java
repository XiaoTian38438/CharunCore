package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.Pathfinder;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 寻路 {@code lineClear} 死循环回归（Bug 新发现，2026-10-07）。
 *
 * <p>旧实现用 2D Bresenham 走 X/Z、每轮 `cy += sy` 走 Y，终止条件却是三轴同时到终点。
 * 当**垂直距离 > 水平距离**（`|dy| > max(|dx|,|dz|)`）时 X/Z 先到终点并继续越走越远，
 * 永不回退，而 Y 早已停住 —— 循环条件永不成立，**服务器主线程卡死**。
 *
 * <p>实测触发链：`MobEntity.tick → Pathfinder.step → lineClear`，
 * 场景是"僵尸在坑里 / 目标高 2 格"这种最常见的跟随，属于随时可能触发的 P0。
 *
 * <p>本用例用**独立线程 + 超时看门狗**跑寻路：一旦回归，测试会干净地报 FAIL
 * 而不是把整个测试套件挂死。
 */
public final class TestPathfinder {

    private static final long TIMEOUT_MS = 5000;

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("寻路: 垂直优先场景不得死循环");

        h.buildArena(16, 8, "stone");
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // ── 1. ★ 旧实现的死循环场景: 水平 1 格、垂直 2 格 ──
        int[] r1 = safeStep(h, ox + 1.5, oy, oz + 1.5, ox + 0.5, oy + 2.0, oz + 0.5);
        h.expect("★ 垂直2/水平1: 返回且不挂死", r1 != SENTINEL);
        h.expect("  方向数组合法(null 或长度3)", r1 == null || r1.length == 3);

        // ── 2. 垂直 3 / 水平 0(正上方) ──
        int[] r2 = safeStep(h, ox + 0.5, oy, oz + 0.5, ox + 0.5, oy + 3.0, oz + 0.5);
        h.expect("★ 垂直3/水平0(正上方): 返回且不挂死", r2 != SENTINEL);
        // ★【村民寻路 · 2026-10-21】原版 `maxUpStep=1` 且起跳必须有支撑：
        //   空中没有垫脚方块时，**不允许**沿空气柱向上"爬"。
        h.expect("★ 垂直3格无支撑 → 不得给出向上步（原版 maxUpStep=1）",
            r2 == null || r2[1] <= 0);

        // ── 3. 垂直 8(上界) / 水平 1 ──
        int[] r3 = safeStep(h, ox + 2.5, oy, oz + 2.5, ox + 1.5, oy + 8.0, oz + 2.5);
        h.expect("★ 垂直8/水平1(上界): 返回且不挂死", r3 != SENTINEL);

        // ── 4. 垂直 5 / 水平 4 ──
        int[] r4 = safeStep(h, ox + 5.5, oy, oz + 5.5, ox + 1.5, oy + 5.0, oz + 1.5);
        h.expect("垂直5/水平4: 返回且不挂死", r4 != SENTINEL);

        // ── 5. 水平为主(旧实现本就正常, 防回归) ──
        int[] r5 = safeStep(h, ox + 1.5, oy, oz + 1.5, ox + 9.5, oy, oz + 1.5);
        h.expect("水平8/垂直0: 返回且不挂死", r5 != SENTINEL);

        // ── 6. 同格(零距离) ──
        int[] r6 = safeStep(h, ox + 3.5, oy, oz + 3.5, ox + 3.5, oy, oz + 3.5);
        h.expect("零距离: 返回且不挂死", r6 != SENTINEL);

        // ── 7. 超出搜索窗(应快速返回 null, 不进入搜索) ──
        int[] r7 = safeStep(h, ox + 0.5, oy, oz + 0.5, ox + 40.5, oy, oz + 0.5);
        h.expect("超出 14 格搜索窗: 返回 null", r7 == null);

        // ── 8. 直线可达时返回正确的单步方向 ──
        int[] r8 = safeStep(h, ox + 1.5, oy, oz + 1.5, ox + 5.5, oy, oz + 1.5);
        h.expect("直线可达: 返回朝向目标的单步 X 增量",
                r8 != null && r8.length == 3 && r8[0] == 1);

        h.report("寻路 Pathfinder");
        h.removePlayers();
    }

    /** 在独立线程里跑 step, 超时即判定为死循环。 */
    private static int[] safeStep(FarmHarness h, double sx, double sy, double sz,
                                  double tx, double ty, double tz) {
        AtomicReference<int[]> out = new AtomicReference<>();
        AtomicReference<Boolean> done = new AtomicReference<>(false);
        Thread t = new Thread(() -> {
            out.set(Pathfinder.step(h.dim, sx, sy, sz, tx, ty, tz));
            done.set(true);
        }, "pathfinder-probe");
        t.setDaemon(true);
        t.start();
        try {
            t.join(TIMEOUT_MS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        if (!done.get()) {
            // 卡死: 不 join, 让守护线程随 JVM 结束(不能强停, 以免影响后续用例)
            return SENTINEL;
        }
        return out.get();
    }

    /** 死循环哨兵(区别于正常的 null 返回)。 */
    private static final int[] SENTINEL = new int[]{Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
}