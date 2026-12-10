package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.entity.MobEntity;
import com.CharunCore.server.utils.BlockStateHelper;

/**
 * 【#159】生物寻路（原版 `PathNavigation` 的最小实现）。
 *
 * <h2>实机反馈（同一条链，6 条）</h2>
 * <ul>
 *   <li>无目标时**原地转圈**而不是游荡；</li>
 *   <li>攻击时有时原地转圈；</li>
 *   <li>打不到目标时**不另寻路**，还是原地转圈；</li>
 *   <li>被威胁/被攻击时**不逃跑**，原地转圈。</li>
 * </ul>
 * 根因是同一处：旧实现只有"朝目标直线冲 + 撞墙就跳"（逃跑/游荡连跳都没有），
 * 于是只要目标与生物之间有任何遮挡，生物就会一边对着目标一边撞墙 —— 客户端看到的就是转圈。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>中间有一道带缺口的墙时，A* 能找到**绕行**路径并真正到达目标；</li>
 *   <li>绕行时水平方向确实偏离过直线（不是硬顶墙）；</li>
 *   <li>完全封死的墙 ⇒ 放弃（不无限重算、不原地转圈）；</li>
 *   <li>无目标游荡会产生**真实位移**（不是只改朝向）。</li>
 * </ol>
 */
public final class TestMobNavigation {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 64, 0);
        FarmHarness.section("#159 生物寻路（A*）：绕障 / 放弃 / 游荡位移");

        // ── 场景：地板 + z=5 的墙，x=3 处留一个缺口 ──
        for (int x = -8; x <= 8; x++) {
            for (int z = -4; z <= 14; z++) {
                h.set(x, 63, z, "stone");
                for (int y = 64; y <= 66; y++) h.set(x, y, z, "air");
            }
        }
        for (int x = -4; x <= 4; x++) {
            if (x == 3) continue;                 // 缺口
            h.set(x, 64, 5, "stone");
            h.set(x, 65, 5, "stone");
        }

        // ── 1) 带缺口的墙：能绕过去 ──
        MobEntity zombie = h.spawnMob("zombie", 0, 64, 0);
        zombie.navClear();
        boolean reached = false;
        double maxAbsX = 0;
        int steps = 0;
        for (int i = 0; i < 600; i++) {
            if (!zombie.navFollowTarget(0.5, 64, 10.5, 0.2)) break;
            double nx = zombie.x + zombie.vx;
            double nz = zombie.z + zombie.vz;
            if (!solid(h, nx, 64, zombie.z)) zombie.x = nx;
            if (!solid(h, zombie.x, 64, nz)) zombie.z = nz;
            maxAbsX = Math.max(maxAbsX, Math.abs(zombie.x - 0.5));
            steps++;
            double ddx = zombie.x - 0.5, ddz = zombie.z - 10.5;
            if (ddx * ddx + ddz * ddz < 2.0) { reached = true; break; }
        }
        h.note("带缺口：走了 " + steps + " 步，终点 (" + String.format("%.1f", zombie.x)
            + "," + String.format("%.1f", zombie.z) + ")，最大横向偏离 "
            + String.format("%.1f", maxAbsX));
        h.expect("★ A* 能绕过带缺口的墙并到达目标（实测 "
            + (reached ? "到达" : "未到达") + "）", reached);
        h.expect("★ 绕行时确实横向偏离过直线（> 1.5 格，实测 "
            + String.format("%.2f", maxAbsX) + "）", maxAbsX > 1.5);

        // ── 2) 完全封死：应放弃，且不再产生位移 ──
        for (int x = -4; x <= 4; x++) {
            h.set(x, 64, 5, "stone");
            h.set(x, 65, 5, "stone");
        }
        MobEntity creeper = h.spawnMob("creeper", 0, 64, 0);
        creeper.navClear();
        boolean gaveUp = false;
        for (int i = 0; i < 40; i++) {
            if (!creeper.navFollowTarget(0.5, 64, 10.5, 0.2)) { gaveUp = true; break; }
        }
        double bx = creeper.x, bz = creeper.z;
        for (int i = 0; i < 20; i++) creeper.navFollowTarget(0.5, 64, 10.5, 0.2);
        double drift = Math.hypot(creeper.x - bx, creeper.z - bz);
        h.expect("★ 完全封死时放弃寻路（不无限重算）", gaveUp);
        h.expect("★ 放弃后不再产生位移（不原地转圈，实测漂移 "
            + String.format("%.3f", drift) + " 格）", drift < 0.01);

        // ── 3) 无目标游荡：要有真实位移 ──
        // 重铺一遍地面/空气：全量跑时前面的用例可能已 teardown 掉世界，
        // 那样 `navCanStand` 找不到下方实心块 ⇒ A* 直接失败（用例假红）。
        for (int x = -10; x <= 10; x++) {
            for (int z = -10; z <= 10; z++) {
                h.set(x, 63, z, "stone");
                for (int y = 64; y <= 66; y++) h.set(x, y, z, "air");
            }
        }
        MobEntity cow = h.spawnMob("cow", 0, 64, 0);
        double sx = cow.x, sz = cow.z;
        double travelled = 0;
        double px = cow.x, pz = cow.z;
        for (int i = 0; i < 400; i++) {
            // 直接驱动该实体（EntityManager.tick 会按"所在区块是否加载"过滤，
            // 无头世界里那个过滤不一定命中；这里只验证 AI + 物理本身）。
            cow.tick();
            travelled += Math.hypot(cow.x - px, cow.z - pz);
            px = cow.x; pz = cow.z;
        }
        double net = Math.hypot(cow.x - sx, cow.z - sz);
        h.note("游荡 400 tick：累计位移 " + String.format("%.1f", travelled)
            + " 格，净位移 " + String.format("%.1f", net) + " 格");
        h.expect("★ 无目标时会真的走动（累计位移 > 2 格，实测 "
            + String.format("%.2f", travelled) + "）", travelled > 2.0);

        h.report("#159 生物寻路");
    }

    /** 该位置是否是实心方块（用世界方块判断，而不是靠 AABB）。 */
    private static boolean solid(FarmHarness h, double x, int y, double z) {
        int st = WorldManager.getBlockState(h.dim,
            (int) Math.floor(x), y, (int) Math.floor(z));
        return BlockStateHelper.isSolidOpaque(st);
    }
}
