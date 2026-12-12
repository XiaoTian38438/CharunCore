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

        // ── D 协议回归：0x35 move_minecart_along_track 字节长度严格对标 MinecartStep(2×ROTATION_BYTE + float) ──
        com.CharunCore.server.world.entity.EntityManager.addEntity(m);
        com.CharunCore.server.network.NetworkHandler viewer = h.addPlayer(cx + 0.5, by + 1, cz + 0.5);
        io.netty.channel.embedded.EmbeddedChannel ch = new io.netty.channel.embedded.EmbeddedChannel(
                new io.netty.channel.ChannelInboundHandlerAdapter());
        try {
            java.lang.reflect.Field f = com.CharunCore.server.network.NetworkHandler.class.getDeclaredField("ctx");
            f.setAccessible(true);
            f.set(viewer, ch.pipeline().firstContext());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        java.lang.reflect.Method syncMethod;
        try {
            syncMethod = com.CharunCore.server.world.entity.EntityManager.class.getDeclaredMethod("syncTracking");
            syncMethod.setAccessible(true);
            m.x += 0.25;
            m.yaw = 90.0f;
            syncMethod.invoke(null);
            // 排干初始 spawn 包后再推一格抓稳态 0x35
            Object outMsg;
            while ((outMsg = ch.readOutbound()) != null) {
                if (outMsg instanceof io.netty.buffer.ByteBuf b) b.release();
            }
            m.x += 0.25;
            syncMethod.invoke(null);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        Object outMsg;
        int stepPayloadBytes = -1;
        while ((outMsg = ch.readOutbound()) != null) {
            if (!(outMsg instanceof io.netty.buffer.ByteBuf buf)) continue;
            try {
                byte[] all = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), all);
                int[] pos = {0};
                readVarInt(all, pos); // packet length
                int pktId = readVarInt(all, pos);
                if (pktId == 0x35) {
                    int eid = readVarInt(all, pos);
                    int cnt = readVarInt(all, pos);
                    if (eid == m.id && cnt == 1) {
                        stepPayloadBytes = all.length - pos[0];
                    }
                }
            } finally {
                buf.release();
            }
        }
        // 1 个 MinecartStep = 3*double(24) + 3*double(24) + 2*byte(2) + float(4) = 54 字节 (旧版错写 2 个 float = 60 字节)
        h.expect("D1 ★ 0x35 move_minecart_along_track 单个 MinecartStep 载荷正好 54 字节（无 6 字节溢出，实测="
                + stepPayloadBytes + "）", stepPayloadBytes == 54);
        FarmHarness.teardownAll();
        h.report("#24 minecart");
    }

    private static int readVarInt(byte[] a, int[] pos) {
        int val = 0, shift = 0;
        while (pos[0] < a.length) {
            byte b = a[pos[0]++];
            val |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) break;
            shift += 7;
        }
        return val;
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
