package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

/**
 * 【#177】飞行生物要真的会飞：不落重力、能悬停、能水平移动。
 *
 * <p>实机反馈：「很多会飞的生物不会飞」。根因是 `Entity.tickPhysics` 对所有生物一律
 * `vy -= 0.08`，而飞行类（蜜蜂/鹦鹉/幻翼/恶魂/烈焰人/悦灵）在原版里 `isNoGravity()=true`
 * 且由 `MoveControl` 自己给竖直速度 ⇒ 旧实现离地就开始掉，落地后只能"贴地爬"。
 *
 * <p>本用例把两只生物放在**离地 40 格**的空中，各 tick 100 次：
 * <ul>
 *   <li>幻翼：应保持在放出的高度附近（不落地），且有水平位移；</li>
 *   <li>牛（对照）：必须掉到地面 —— 保证"取消重力"只对飞行生物生效，没有把重力整体关掉。</li>
 * </ul>
 * 红测：`-Dcharun.noFly=true` 让飞行生物重新吃重力 ⇒ 第一条断言打挂。
 */
public final class TestFlyingMobs {

    private static final int GROUND = 60;

    public static void run() {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#177 飞行生物（不落重力 + 悬停 + 水平移动）");

        // 一块 41×41 的地面，保证下方有落脚点
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                h.set(x, GROUND, z, "stone");
                for (int y = GROUND + 1; y <= GROUND + 50; y++) h.set(x, y, z, "air");
            }
        }

        int startIntY = GROUND + 40;
        double startY = startIntY;

        // ── 幻翼：悬停 ────────────────────────────────────────────────
        MobEntity phantom = h.spawnMob("phantom", 0, startIntY, 0);
        double x0 = phantom.x, z0 = phantom.z;
        double minY = startY, maxY = startY;
        for (int i = 0; i < 100; i++) {
            phantom.tick();
            minY = Math.min(minY, phantom.y);
            maxY = Math.max(maxY, phantom.y);
        }
        double moved = Math.hypot(phantom.x - x0, phantom.z - z0);
        h.note("幻翼：y " + fmt(minY) + ".." + fmt(maxY) + "（起点 " + fmt(startY)
            + "），水平位移 " + fmt(moved));
        // 容差：游荡目标本身就有 `y ± 3` 的高度变化（原版 `FlyingRandomStrollGoal`），
        // 而目标是**以当前高度为基准**重掷的 ⇒ 竖直方向是纯随机游走，没有均值回归，
        // 100 tick 累计上浮 1.5~7.5 格都出现过（三轮实测 1.48 / 3.41 / 7.51）。
        // 所以断言拆成"不许下沉"（有判别力：旧行为 −39）+ "不许无限上浮"（上限 20）。
        h.expect("★★ 幻翼 100 tick 内没有下沉（最低点 ≥ " + fmt(startY - 6) + "，实测 " + fmt(minY) + "）",
            minY >= startY - 6);
        h.expect("★★ 幻翼没有一路飘到天上（最高点 ≤ " + fmt(startY + 20) + "，实测 " + fmt(maxY) + "）",
            maxY <= startY + 20);
        h.expect("★ 幻翼没有掉到地面（y > " + (GROUND + 10) + "，实测 " + fmt(phantom.y) + "）",
            phantom.y > GROUND + 10);
        // ★ 水平游荡来自 `FlyingRandomStrollGoal`：**每 tick 1/200** 概率重掷目标，
        //   100 tick 里一次都没掷到是完全可能的（全量套件里偶发过"水平位移 0.00"）。
        //   断言改成"终究会动"：给它最多 1800 tick（此时漏掷概率约 0.01%），不再靠运气。
        int extraTicks = 0;
        while (moved <= 0.5 && extraTicks < 1800) {
            phantom.tick();
            extraTicks++;
            moved = Math.hypot(phantom.x - x0, phantom.z - z0);
        }
        h.expect("★ 幻翼终究会有水平位移（实测 " + fmt(moved) + " 格，用了 "
            + (100 + extraTicks) + " tick）", moved > 0.5);

        // ── 蜜蜂：同样不该落地 ────────────────────────────────────────
        MobEntity bee = h.spawnMob("bee", 8, startIntY, 8);
        for (int i = 0; i < 100; i++) bee.tick();
        h.note("蜜蜂：y " + fmt(bee.y));
        h.expect("★★ 蜜蜂 100 tick 后仍在空中（实测 " + fmt(bee.y) + "）", bee.y > GROUND + 10);

        // ── 对照：牛必须掉下来（证明重力没被整体关掉）──────────────────
        MobEntity cow = h.spawnMob("cow", -8, startIntY, -8);
        for (int i = 0; i < 100; i++) cow.tick();
        h.note("牛（对照）：y " + fmt(cow.y));
        h.expect("★★ 对照：牛会正常落地（y ≤ " + (GROUND + 2) + "，实测 " + fmt(cow.y) + "）",
            cow.y <= GROUND + 2);

        FarmHarness.teardownAll();
        h.report("#177 飞行生物");
    }

    private static String fmt(double v) {
        return String.format("%.2f", v);
    }
}
