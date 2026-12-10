package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.entity.EntityManager;

/**
 * #18 掉落物水中抽搐：**客户端自己跑物理，服务端不能每 tick 发增量**。
 *
 * <p>症状：水中掉落物在玩家附近"来回抽搐"；玩家离远（收不到位置包）反而顺畅地顺水漂走。
 *
 * <p>机理：`rel_entity_move(0x33)` 的位移是**相对客户端当前位置**叠加的，而客户端同时还在跑
 * 掉落物自己的流体/重力物理 ⇒ 位移被算两遍 ⇒ 客户端冲过头 → 下一次同步又拉回来 → 抽搐。
 * 原版 `ServerEntity.updateInterval` 对掉落物是 **20 tick**，且发的是**自上次同步以来的累计位移**。
 *
 * <p>本用例对纯函数 {@link EntityManager#planItemSync} 做判定：
 * ① 同步频率必须是 1/20 而不是每 tick；② 发出去的必须是**累计**位移（否则 20 tick 只补了最后一 tick 的位移）。
 */
public final class TestItemSync {

    public static void run() {
        FarmHarness.section("#18 掉落物位置同步：低频 + 累计位移");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        int saved = EntityManager.ITEM_SYNC_TICKS;
        try {
            // ── A 频率：200 tick 内只应发 200/20 = 10 次 ──
            EntityManager.ITEM_SYNC_TICKS = 20;
            int sends = 0;
            java.util.List<Integer> dueTicks = new java.util.ArrayList<>();
            for (int age = 0; age < 200; age++) {
                boolean send = EntityManager.planItemSync(0, 0, 0, 0, 0, 0, age, 7, false).send();
                if (send) { sends++; dueTicks.add(age); }
            }
            h.expect("A1 200 tick 内同步次数 = 10（实测 " + sends + "）", sends == 10);
            h.expect("A2 同步发生在 (age+id) % 20 == 0 的 tick 上（首个 = "
                    + (dueTicks.isEmpty() ? "-" : dueTicks.get(0)) + "）",
                !dueTicks.isEmpty() && dueTicks.get(0) == 13);

            // ── B 累计位移：20 tick 内漂 0.05/tick ⇒ 同步时要发 20×0.05 = 1.0，不是 0.05 ──
            double sx = 0, sy = 0, sz = 0;
            double px = 0, py = 0, pz = 0;
            int ticks = 0;
            double sentDx = Double.NaN;
            // ★ 从"刚同步完的下一 tick"（age=14）开始，跑到下一次 due（age=33，因为 (33+7)%20==0）
            for (int age = 14; age < 40; age++) {
                px += 0.05;
                EntityManager.ItemSyncPlan plan =
                    EntityManager.planItemSync(px, py, pz, sx, sy, sz, age, 7, false);
                if (plan.send()) {
                    sentDx = plan.dx();
                    sx = px; sy = py; sz = pz;      // 模拟"发完就推进上次同步位置"
                    ticks++;
                    break;
                }
            }
            h.expect("B1 20 tick 后的同步位移是**累计**值 ≈ 1.0（实测 " + String.format("%.3f", sentDx) + "）",
                !Double.isNaN(sentDx) && Math.abs(sentDx - 1.0) < 1e-6);
            h.expect("B2 累计值远大于单 tick 位移 0.05（> 0.5 才算累计）", sentDx > 0.5);
            h.expect("B3 该窗口只发 1 次", ticks == 1);

            // ── C 强制传送（位移过大 / 60 tick 重锚定）必须立刻发，且带累计位移 ──
            EntityManager.ItemSyncPlan tp =
                EntityManager.planItemSync(5.5, 64, -3.25, 0, 64, 0, 1, 7, true);
            h.expect("C1 teleport=true ⇒ 立刻发", tp.send());
            h.expect("C2 传送时位移 = 累计（5.5 / 0 / -3.25）",
                Math.abs(tp.dx() - 5.5) < 1e-9 && Math.abs(tp.dy()) < 1e-9
                    && Math.abs(tp.dz() + 3.25) < 1e-9);

            // ── D 红测：ITEM_SYNC_TICKS = 1 复现"每 tick 都发"的旧行为 ──
            EntityManager.ITEM_SYNC_TICKS = 1;
            int redSends = 0;
            double redDx = 0;
            double rx = 0;
            for (int age = 0; age < 200; age++) {
                rx += 0.05;
                EntityManager.ItemSyncPlan p =
                    EntityManager.planItemSync(rx, 0, 0, rx - 0.05, 0, 0, age, 7, false);
                if (p.send()) { redSends++; redDx = p.dx(); }
            }
            h.expect("D1 红测（周期=1）：200 tick 发 200 次（实测 " + redSends + "）", redSends == 200);
            h.expect("D2 红测：每次只带单 tick 位移 0.05（实测 "
                    + String.format("%.3f", redDx) + "）⇒ 判别力已证",
                Math.abs(redDx - 0.05) < 1e-9);
        } finally {
            EntityManager.ITEM_SYNC_TICKS = saved;
        }

        h.report("#18 itemsync");
    }
}
