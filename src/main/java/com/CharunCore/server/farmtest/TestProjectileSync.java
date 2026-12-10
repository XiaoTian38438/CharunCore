package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.ArrowEntity;
import com.CharunCore.server.world.entity.EntityManager;

/**
 * 【#178】投掷物的位置同步不能"每 60 tick 强制传送"。
 *
 * <p>实机反馈：「弓箭等所有投掷物射出时不会连贯，一卡一卡、一抖一抖，但抛物线没问题」。
 * 抛物线正确说明**服务端物理没问题**，问题在**客户端插值**：
 * 箭每 tick 走 2~3 格，客户端靠逐 tick 的 `rel_entity_move` 做 3 tick 插值才平滑；
 * 而 `syncTracking` 里"每 60 tick 对所有实体错峰重锚"会对飞行中的箭也发
 * `teleport_entity`(0x23) ⇒ 插值被打断 + 强制吸附 ⇒ 画面上的抖动。
 *
 * <p>本用例统计一支飞行中的箭在 200 tick 内被强制传送的次数：应恒为 **0**。
 * 红测：`-Dcharun.legacyProjectileTp=true` 恢复旧行为 ⇒ 会出现若干次。
 */
public final class TestProjectileSync {

    public static void run() {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#178 投掷物同步（不应周期强制传送）");

        // 高空空气区：让箭飞够久，且不会撞地
        int y0 = 150;
        for (int x = -8; x <= 260; x++) {
            for (int z = -8; z <= 8; z++) {
                for (int y = y0 - 4; y <= y0 + 8; y++) h.set(x, y, z, "air");
                h.set(x, y0 - 5, z, "stone");
            }
        }

        ArrowEntity arrow = new ArrowEntity(EntityManager.allocateId(),
            0.5, y0, 0.5, 1.2, 0.0, 0.0, null);
        arrow.dim = DimensionType.OVERWORLD;
        EntityManager.addEntity(arrow);

        int tpCount = 0, ticks = 200;
        int fastTicks = 0;
        double maxStep = 0;
        for (int i = 0; i < ticks; i++) {
            // ★ 必须推进世界时钟：`syncTracking` 的"每 60 tick 错峰重锚"用
            //   `Main.worldAge % 60 == id % 60` 判定，不推进就永远不触发（红测会假绿）。
            com.CharunCore.server.Main.worldAge++;
            // 让箭保持"一直在飞"：
            //  · 箭自身受重力会下坠、落地后 `inGround` 就完全不动了 —— 那种情况下本就**不该**重锚，
            //    测不到本例要测的东西；
            //  · 所以每 tick 托回起始高度、并强制给水平位移（抵消阻力 + 保证 dxMove 足够大）。
            arrow.y = y0;
            arrow.vx = 2.0;
            arrow.x += 1.0;
            EntityManager.tick();
            // 第 1 tick 的 tp 是"首次同步"（prevX/Y/Z 全 0），不是周期重锚，不计入
            if (i > 0 && arrow.needsTeleport) tpCount++;
            double step = Math.abs(arrow.dxMove) + Math.abs(arrow.dyMove) + Math.abs(arrow.dzMove);
            if (i > 0) {
                maxStep = Math.max(maxStep, step);
                if (step >= 0.9) fastTicks++;
            }
        }
        h.note("箭飞行 " + ticks + " tick：强制传送 " + tpCount + " 次，单 tick 最大位移 "
            + String.format("%.2f", maxStep) + " 格，快速 tick 数 " + fastTicks
            + "，终点 x=" + String.format("%.2f", arrow.x));
        h.expect("★★ 飞行中的箭**不应**被周期强制传送（实测 " + tpCount + " 次）", tpCount == 0);
        h.expect("★ 箭确实在快速移动（单 tick 位移 > 0.9 格，实测 "
            + String.format("%.2f", maxStep) + "）", maxStep > 0.9);

        EntityManager.removeEntity(arrow.id);
        FarmHarness.teardownAll();
        h.report("#178 投掷物同步");
    }
}
