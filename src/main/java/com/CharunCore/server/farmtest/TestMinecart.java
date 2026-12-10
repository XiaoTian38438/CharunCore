package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MinecartEntity;

/**
 * #24 矿车：沿轨移动必须**单调前进**，不能"先回中心再出发"。
 *
 * <p>用户报："玩家无法朝着面向的方向开动矿车 / 矿车试图移动时出现高频抖动"。
 *
 * <p>旧实现每 tick 走两步：
 * <pre>
 *   ① 若离当前格中心 &gt; 0.02 ⇒ 朝**中心**移动（把车吸回去）
 *   ② 若在中心 ⇒ `x = cx` 吸附，再朝下一格移动 step
 * </pre>
 * 于是 tick N 从中心前进 `step` 到 `center+step`；tick N+1 又"朝中心"退回 `step` ——
 * **在中心附近来回抖，永远出不了这一格**。既"开不动"又"高频抖动"，一个 bug 两个症状。
 *
 * <p>修法：**始终朝「当前格中心 + dir」前进**，只在接近中心时才允许转向。
 */
public final class TestMinecart {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#24 矿车：沿轨单调前进（不再来回抖）");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);

        int bx = h.ox, by = h.oy + 1, bz = h.oz + 8;

        // ── 铺一条 12 格的 east_west 直轨 ──
        for (int i = 0; i < 12; i++) {
            h.set(bx + i, by, bz, "rail", FarmHarness.props("shape", "east_west"));
        }
        h.expect("轨道已铺好（" + h.name(bx + 5, by, bz) + "）",
            "rail".equals(h.name(bx + 5, by, bz)));

        // ── A 正常：20 tick 内 x 必须单调递增，且总位移 > 2 格 ──
        MinecartEntity.LEGACY_MINECART_MOVE = false;
        double[] xs = runCart(h, bx, by, bz, 20);
        int backSteps = 0;
        for (int i = 1; i < xs.length; i++) if (xs[i] < xs[i - 1] - 1e-9) backSteps++;
        double total = xs[xs.length - 1] - xs[0];
        h.note("20 tick 的 x 轨迹（前 8 个）: " + fmt(xs, 8));
        h.expect("A1 ★ 没有任何 tick 往回走（倒退次数 " + backSteps + "）", backSteps == 0);
        h.expect("A2 ★ 20 tick 总位移 " + String.format("%.3f", total) + " 格 > 2", total > 2.0);
        h.expect("A3 每 tick 位移不超过速度上限 0.6", maxStep(xs) <= 0.6 + 1e-9);

        // ── B 红测：恢复旧"先回中心再出发" ⇒ 必然出现倒退，且总位移接近 0 ──
        MinecartEntity.LEGACY_MINECART_MOVE = true;
        double[] lxs = runCart(h, bx, by, bz, 20);
        MinecartEntity.LEGACY_MINECART_MOVE = false;
        int lBack = 0;
        for (int i = 1; i < lxs.length; i++) if (lxs[i] < lxs[i - 1] - 1e-9) lBack++;
        double lTotal = Math.abs(lxs[lxs.length - 1] - lxs[0]);
        h.note("红测 20 tick 的 x 轨迹（前 8 个）: " + fmt(lxs, 8));
        h.expect("B1 ★ 红测：出现倒退（" + lBack + " 次）⇒ 判别力已证", lBack > 0);
        h.expect("B2 ★ 红测：净位移 " + String.format("%.3f", lTotal) + " 格 ≈ 0（抖回原地）",
            lTotal < 0.6);

        // ── C 弯道：east_west → south_east → north_south，向东开应转成向南 ──
        int cx = bx, cz = bz + 6;
        h.set(cx, by, cz, "rail", FarmHarness.props("shape", "east_west"));
        // ★ 向东行驶 ⇒ 从弯道的**西侧**进入、**南侧**出去 ⇒ 形状必须是 `south_west`
        //   （`south_east` 连的是南+东两侧，西侧进不去，车会被"前方无轨"停住 —— 第一版就写错了）。
        h.set(cx + 1, by, cz, "rail", FarmHarness.props("shape", "south_west"));
        for (int i = 1; i <= 6; i++) {
            h.set(cx + 1, by, cz + i, "rail", FarmHarness.props("shape", "north_south"));
        }
        MinecartEntity m = new MinecartEntity(9101, "minecart", cx + 0.5, by + 0.0625, cz + 0.5);
        m.dim = DimensionType.OVERWORLD;
        m.dirX = 1; m.dirZ = 0; m.speed = 0.3;
        for (int i = 0; i < 12; i++) m.tick();
        h.note("弯道后位置 = (" + String.format("%.2f", m.x) + ", " + String.format("%.2f", m.z) + ")");
        h.expect("C1 ★ 向东进入弯道后 z 增大（实际 z=" + String.format("%.2f", m.z)
            + "，起点 z=" + (cz + 0.5) + "）", m.z > cz + 0.6);
        h.expect("C2 转向后 dirZ = +1（实测 " + m.dirZ + "）", m.dirZ == 1);

        h.report("#24 minecart");
    }

    /** 在 (bx,by,bz) 放一辆向东 0.3 速的矿车，跑 n tick，返回每 tick 后的 x（含初始值）。 */
    private static double[] runCart(FarmHarness h, int bx, int by, int bz, int n) {
        MinecartEntity m = new MinecartEntity(9100, "minecart", bx + 0.5, by + 0.0625, bz + 0.5);
        m.dim = DimensionType.OVERWORLD;
        m.dirX = 1; m.dirZ = 0; m.speed = 0.3;
        double[] xs = new double[n + 1];
        xs[0] = m.x;
        for (int i = 0; i < n; i++) {
            m.tick();
            xs[i + 1] = m.x;
        }
        return xs;
    }

    private static double maxStep(double[] xs) {
        double mx = 0;
        for (int i = 1; i < xs.length; i++) mx = Math.max(mx, Math.abs(xs[i] - xs[i - 1]));
        return mx;
    }

    private static String fmt(double[] xs, int n) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < Math.min(n, xs.length); i++) {
            if (i > 0) sb.append(", ");
            sb.append(String.format("%.2f", xs[i]));
        }
        return sb.append("...]").toString();
    }

    private TestMinecart() { }
}
