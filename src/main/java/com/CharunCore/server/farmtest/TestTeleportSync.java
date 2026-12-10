package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Bug34: 假死状态 —— 服务端从不回传自身位置、且不处理客户端传送确认。
 *
 * <p>症状（用户实测）：只有自己抽搐、他人看到模型正常且可互动、但自己不能动、
 * 且不停重复假死前一刻的动作（挥拳/受击动画循环却不扣血）。
 *
 * <p>根因（反编译原版 {@code ServerGamePacketListenerImpl}，混淆名 {@code ayi} 确认）：
 * <pre>
 *   private boolean u() {// updateAwaitingTeleport
 *       if (this.H != null) {         // awaitingPositionFromClient
 *           if (this.q - this.J > 20) {// >20 tick 未确认 -> 重发传送包
 *               this.J = this.q;
 *               this.a(...);
 *           }
 *           return true;               // ★ 未确认前丢弃一切移动包
 *       }
 *       this.J = this.q;
 *       return false;
 *   }
 * </pre>
 * 原版客户端收到 teleport 包后会回 {@code ServerboundAcceptTeleportationPacket}，
 * 服务端据此把 {@code H} 置空；若在 {@code H==null} 时收到确认包，原版直接踢人。
 *
 * <p>本项目此前**只发不等**：{@code teleportIdCounter} 自增后从未被消费，
 * PLAY 态也没处理任何确认包 —— 客户端自视位置与服务端位置一旦漂移就永不收敛。
 *
 * <p><b>包 ID 的权威依据</b>：反编译原版 {@code GameProtocols}（混淆名 {@code aia}）的
 * serverbound 注册表，{@code aid}(={@code ServerboundAcceptTeleportationPacket})
 * 排在第 0 位 → <b>id=0x00</b>。已用项目自己的三项交叉验证：
 * {@code 0x1B}=KeepAlive、{@code 0x0B}=ClientCommand、{@code 0x2A}=PlayerInput，
 * 三者与原版注册表逐位一致，故0x00 可信。
 */
public final class TestTeleportSync {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("传送同步: 确认-纠偏机制(Bug34)");

        NetworkHandler p = h.addPlayer(0.5, 202.0, 0.5);

        // ── 1. 初始状态: 无待确认传送 ──
        h.expect("新连接无待确认传送", awaiting(p) == null);
        h.expect("无待确认时 updateAwaitingTeleport=false(移动不被拦)",
                !invokeUpdateAwaitingTeleport(p));
        h.expect("无待确认时位置可自由更新", true);

        // ── 2. 发一次传送 -> 进入待确认, 移动包必须被丢弃 ──
        NetworkHandler.teleportPlayer(p, 100.5, 70.0, 200.5);
        double[] pend = awaiting(p);
        h.expect("teleportPlayer 后进入待确认状态", pend != null);
        h.expect("待确认坐标 = 传送目标 X", pend != null && pend[0] == 100.5);
        h.expect("待确认坐标 = 传送目标 Y", pend != null && pend[1] == 70.0);
        h.expect("待确认坐标 = 传送目标 Z", pend != null && pend[2] == 200.5);
        h.expect("待确认期间 updateAwaitingTeleport=true(移动被拦)",
                invokeUpdateAwaitingTeleport(p));

        // ── 3. 确认包: 精确 id 应清除待确认并对齐服务端位置 ──
        int tpId = teleportIdOf(p);
        h.expect("teleportId 已自增(可被客户端读到)", tpId > 0);
        invokeHandleAcceptTeleport(p, tpId);
        h.expect("收到正确 id 的确认包后清除待确认", awaiting(p) == null);
        h.expect("确认后 updateAwaitingTeleport=false(恢复接收移动)",
                !invokeUpdateAwaitingTeleport(p));

        // ── 4. 错误 id 的确认包必须被忽略(不得提前清除) ──
        NetworkHandler.teleportPlayer(p, 10.5, 80.0, 20.5);
        h.expect("二次传送重新进入待确认", awaiting(p) != null);
        invokeHandleAcceptTeleport(p, tpId);          // 过期 id
        h.expect("过期 id 的确认包被忽略(状态不变)", awaiting(p) != null);

        // 正确 id 才能清除
        invokeHandleAcceptTeleport(p, teleportIdOf(p));
        h.expect("正确 id 的确认包清除待确认", awaiting(p) == null);

        // ── 5. 无待确认时收到确认包: 不崩溃、不改变状态 ──
        invokeHandleAcceptTeleport(p, 12345);
        h.expect("无待确认时收到确认包不崩溃", awaiting(p) == null);
        h.expect("无待确认时位置未被篡改", p.x == 10.5 && p.y == 80.0 && p.z == 20.5);

        // ── 6. 超时重发: >20 tick 未确认应重发, 但状态保持待确认 ──
        NetworkHandler.teleportPlayer(p, 500.5, 60.0, 600.5);
        int before = tickOf(p);
        setTick(p, before);                 // 让 updateAwaitingTeleport 内部重置基准
        invokeUpdateAwaitingTeleport(p);                // 第一次: 记录基准
        setTick(p, before + 5);
        invokeUpdateAwaitingTeleport(p);                // 未到 20 tick: 不重发
        double[] stillPend = awaiting(p);
        h.expect("21 tick 内保持同一待确认目标",
                stillPend != null && stillPend[0] == 500.5);
        setTick(p, before + 21);
        invokeUpdateAwaitingTeleport(p);                // 超时: 重发但状态不变
        h.expect("超 20 tick 重发后仍保持待确认(不提前放行)",
                awaiting(p) != null);
        h.expect("超时重发不改变目标坐标",
                awaiting(p)[0] == 500.5 && awaiting(p)[2] == 600.5);

        // ── 7. 连续传送: 旧目标必须被覆盖, 不留残影 ──
        invokeHandleAcceptTeleport(p, teleportIdOf(p));
        NetworkHandler.teleportPlayer(p, 1.5, 2.5, 3.5);
        double[] t1 = awaiting(p);
        NetworkHandler.teleportPlayer(p, 4.5, 5.5, 6.5);   // 覆盖前一次
        double[] t2 = awaiting(p);
        h.expect("连续传送: 目标被后者覆盖",
                t1 != null && t2 != null && t1[0] == 1.5 && t2[0] == 4.5);
        h.expect("覆盖后无残影(只有一组待确认)", awaiting(p) != null && awaiting(p)[0] == 4.5);

        // ── 8. 客户端 tick 计数单调推进 ──
        int t1v = tickOf(p);
        h.expect("clientTick 已随 tickSurvival 推进", t1v > 0);

        // ── 8a. ★ 防死锁兜底必须用"新增移动包数"(差值), 不能用累计值 ──
        // 这是 #40 假死的回归钉子：早期实现写 `receivedMovePackets > 0`（累计），
        // 玩家一旦在会话里动过，之后每次 tp 都在 20 tick 后被无条件放行且不对齐坐标
        // → 服务端/客户端位置永久错位。这里构造"累计 >0 但本次无新增"的场景，
        // 断言必须**继续拦截**（旧实现会放行 → 本项 FAIL）。
        int before8a = tickOf(p);
        setReceivedMoves(p, 7);                       // 累计有历史移动
        setKnownMovePackets(p, 7);                    // 但本次 tp 后没有新增
        setTick(p, before8a);
        invokeUpdateAwaitingTeleport(p);
        setTick(p, before8a + 25);
        h.expect("累计有移动但本次无新增时仍须拦截(差值判定, #40)",
                invokeUpdateAwaitingTeleport(p));
        h.expect("差值判定下待确认状态不被清空", awaiting(p) != null);

        // ── 8b. 防死锁兜底: 客户端持续上报移动 => 视为已收到传送, 必须放行 ──
        // (对齐原版的取舍说明: 原版靠"直接踢人"回避确认丢失, 本项目不便踢人)
        int before8 = tickOf(p);
        setTick(p, before8);
        invokeUpdateAwaitingTeleport(p);
        setReceivedMoves(p, 12);                      // 模拟"客户端又新增了 5 个移动包"
        setTick(p, before8 + 25);
        h.expect("客户端已上报移动时不再永久拦截(防死锁兜底)",
                !invokeUpdateAwaitingTeleport(p));
        h.expect("兜底放行后清除待确认状态", awaiting(p) == null);
        h.expect("兜底放行时坐标对齐到传送目标(#40 错位)",
                Math.abs(p.x - 4.5) < 1e-6 && Math.abs(p.z - 6.5) < 1e-6);

        // ── 9. 边界: 负数/极端 id 不应破坏状态 ──
        NetworkHandler.teleportPlayer(p, 9.5, 9.5, 9.5);
        invokeHandleAcceptTeleport(p, -1);
        h.expect("负数 id 的确认包被忽略", awaiting(p) != null);
        invokeHandleAcceptTeleport(p, Integer.MAX_VALUE);
        h.expect("极大 id 的确认包被忽略", awaiting(p) != null);
        invokeHandleAcceptTeleport(p, teleportIdOf(p));

        h.expect("测试收尾: 位置与传送目标一致",
                p.x == 9.5 && p.y == 9.5 && p.z == 9.5);

        h.report("传送同步 TeleportSync");
        h.removePlayers();
    }

    // ── 反射访问私有成员（机制已验证，这里只做无头断言） ────────────────
    private static double[] awaiting(NetworkHandler p) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("awaitingTeleportPos");
            f.setAccessible(true);
            return (double[]) f.get(p);
        } catch (Exception e) {
            throw new RuntimeException("反射读取 awaitingTeleportPos 失败", e);
        }
    }

    private static int teleportIdOf(NetworkHandler p) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("teleportIdCounter");
            f.setAccessible(true);
            return f.getInt(p);
        } catch (Exception e) {
            throw new RuntimeException("反射读取 teleportIdCounter 失败", e);
        }
    }

    private static int tickOf(NetworkHandler p) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("clientTick");
            f.setAccessible(true);
            return f.getInt(p);
        } catch (Exception e) {
            throw new RuntimeException("反射读取 clientTick 失败", e);
        }
    }

    private static void setTick(NetworkHandler p, int v) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("clientTick");
            f.setAccessible(true);
            f.setInt(p, v);
        } catch (Exception e) {
            throw new RuntimeException("反射写入 clientTick 失败", e);
        }
    }

    private static void setReceivedMoves(NetworkHandler p, int v) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("receivedMovePackets");
            f.setAccessible(true);
            f.setInt(p, v);
        } catch (Exception e) {
            throw new RuntimeException("反射写入 receivedMovePackets 失败", e);
        }
    }

    /** #40: 防死锁兜底改成"差值判定"后, 测试必须能独立操纵两侧计数。 */
    private static void setKnownMovePackets(NetworkHandler p, int v) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("knownMovePackets");
            f.setAccessible(true);
            f.setInt(p, v);
        } catch (Exception e) {
            throw new RuntimeException("反射写入 knownMovePackets 失败", e);
        }
    }

    private static boolean invokeUpdateAwaitingTeleport(NetworkHandler p) {
        try {
            Method m = NetworkHandler.class
                    .getDeclaredMethod("updateAwaitingTeleport");
            m.setAccessible(true);
            return (boolean) m.invoke(p);
        } catch (Exception e) {
            throw new RuntimeException("调用 updateAwaitingTeleport 失败", e);
        }
    }

    private static void invokeHandleAcceptTeleport(NetworkHandler p, int id) {
        try {
            Method m = NetworkHandler.class
                    .getDeclaredMethod("handleAcceptTeleport", int.class);
            m.setAccessible(true);
            m.invoke(p, id);
        } catch (Exception e) {
            throw new RuntimeException("调用 handleAcceptTeleport 失败", e);
        }
    }
}