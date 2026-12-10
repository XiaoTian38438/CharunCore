package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;

import java.lang.reflect.Field;

/**
 * #4：玩家帧率忽高忽低（不是设备性能问题）。
 *
 * <h2>根因</h2>
 * {@code sendPacket()} 旧实现是 <b>每发一个包就 {@code ctx.writeAndFlush(out)}</b>。
 * {@code flush()} 会立刻把 TCP 缓冲区推给网卡（绕过 Nagle 合并）。一个世界 tick 内
 * 可能产生几十上百个包（实体移动 / 方块更新 / 区块数据 / 音效广播…），于是变成
 * <b>N 次系统调用 + N 个 TCP 小包</b>。客户端在某一帧突然收到成堆的包 → 处理卡一下；
 * 下一 tick 又几乎空闲 → 帧率飙高。这正是"一会 400 帧、一会 30 帧"的锯齿来源。
 *
 * <h2>修复</h2>
 * tick 线程内只 {@code write()} 入队，等本 tick 末尾由 {@code flushAllConnections()}
 * 统一 flush 一次；IO 线程路径（响应客户端交互包）保持立即 flush 以免引入 50ms 延迟。
 *
 * <h2>验证方式</h2>
 * 用 {@link EmbeddedChannel} 装一个统计 {@code flush} 次数的出站处理器，分别在
 * "tick 线程上下文"与"非 tick 上下文"下发 200 个包，断言：
 * <ul>
 *   <li>tick 上下文：flush 次数 == 0（全部入队，等 tick 末尾统一 flush）；</li>
 *   <li>非 tick 上下文：每包立即 flush（保证交互低延迟）；</li>
 *   <li>{@code flushAllConnections()} 能把 tick 内累积的包一次性发出。</li>
 * </ul>
 */
public final class TestFlushBatching {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 900, 200, 900);
        FarmHarness.section("#4 出站包批量 flush（tick 内合并，避免包突发）");

        NetworkHandler p = h.addPlayer(900.5, 202.0, 900.5);
        EmbeddedChannel ch = new EmbeddedChannel(new io.netty.channel.ChannelInboundHandlerAdapter());
        installCtx(p, ch);

        // ★ 计数器观测（NetworkHandler 内置 STAT_*）+ 行为观测（readOutbound 探查
        //   数据是否在 flush 前就逃逸）双管齐下。
        long imm0 = NetworkHandler.STAT_IMMEDIATE_FLUSH.get();
        long tick0 = NetworkHandler.STAT_TICK_WRITES.get();
        long batch0 = NetworkHandler.STAT_BATCH_FLUSH.get();

        // ── 1. ★ tick 线程上下文：发 200 个包，不得有任何立即 flush ────────────
        WorldManager.markTickThread();
        try {
            for (int i = 0; i < 200; i++) {
                p.sendPacket(p.ctx, 0x6F, pb -> {
                    pb.writeLong(1L); pb.writeLong(2L); pb.writeBoolean(true);
                });
            }
        } finally {
            WorldManager.unmarkTickThread();
        }
        ch.runPendingTasks();
        long tickWrites = NetworkHandler.STAT_TICK_WRITES.get() - tick0;
        long immAfterTick = NetworkHandler.STAT_IMMEDIATE_FLUSH.get() - imm0;
        h.expect("#4 ★ tick 线程内发 200 个包，全部走\"只入队\"分支（实测 " + tickWrites + "）",
                tickWrites >= 200);
        h.expect("#4 ★ tick 线程内一次都没有立即 flush（实测 " + immAfterTick + "）",
                immAfterTick == 0);
        // ★ 行为级钉子（不依赖计数器）：tick 内只 write 未 flush 时，
        //   EmbeddedChannel 的出站缓冲里**不应有任何**可读数据（数据还压在
        //   ChannelOutboundBuffer 里没推出去）。旧实现每包 writeAndFlush，
        //   此处会读到 200 —— 这正是"包突发"的现象。
        int escapedBeforeFlush = drainOutbound(ch);
        h.expect("#4 ★ [行为] tick 内未 flush 前，出站数据没有提前逃逸（实测已逃逸 "
                        + escapedBeforeFlush + " 个，旧实现为 200）",
                escapedBeforeFlush == 0);

        // ── 2. ★ tick 末尾统一 flush：flushAllConnections 让包真正出去 ───────
        NetworkHandler.flushAllConnections();
        ch.runPendingTasks();
        h.expect("#4 ★ flushAllConnections() 触发了批量 flush",
                NetworkHandler.STAT_BATCH_FLUSH.get() - batch0 >= 1);

        // 出站应能读到刚才积压的包（合并后仍完整送达）
        int drained = 0;
        Object m;
        while ((m = ch.readOutbound()) != null) {
            if (m instanceof io.netty.buffer.ByteBuf b) { b.release(); drained++; }
        }
        h.expect("#4 ★ tick 内入队的 200 个包在 flush 后全部可读（无丢失，实测 " + drained + "）",
                drained >= 200);

        // ── 3. 非 tick 上下文（IO 线程响应交互）：必须每包立即 flush ─────────
        long imm1 = NetworkHandler.STAT_IMMEDIATE_FLUSH.get();
        long tick1 = NetworkHandler.STAT_TICK_WRITES.get();
        for (int i = 0; i < 5; i++) {
            p.sendPacket(p.ctx, 0x6F, pb -> {
                pb.writeLong(1L); pb.writeLong(2L); pb.writeBoolean(true);
            });
        }
        ch.runPendingTasks();
        h.expect("#4 非 tick 线程(交互响应)每包立即 flush，保证低延迟（实测新增 "
                        + (NetworkHandler.STAT_IMMEDIATE_FLUSH.get() - imm1) + " 次）",
                NetworkHandler.STAT_IMMEDIATE_FLUSH.get() - imm1 >= 5);
        // ★ 行为级钉子：非 tick 下每包 writeAndFlush，数据应已立刻可用（无需再 flush）。
        int escapedNonTick = drainOutbound(ch);
        h.expect("#4 ★ [行为] 非 tick 下数据立即可用（立即 flush 生效，实测 " + escapedNonTick + " 个）",
                escapedNonTick >= 5);
        h.expect("#4 非 tick 路径不计入 tick 入队统计",
                NetworkHandler.STAT_TICK_WRITES.get() - tick1 == 0);
        while ((m = ch.readOutbound()) != null) {
            if (m instanceof io.netty.buffer.ByteBuf b) b.release();
        }

        // ── 4. 回归钉子：ctx 为 null 时不得抛异常 ──────────────────────────
        boolean ok = true;
        try {
            setCtx(p, null);
            p.sendPacket(null, 0x6F, pb -> pb.writeBoolean(true));
        } catch (Throwable t) {
            ok = false;
        }
        h.expect("#4 ctx=null（已断开的广播目标）时 sendPacket 静默返回不抛异常", ok);

        ch.finishAndReleaseAll();
        h.report("#4 出站包批量 flush");
        h.removePlayers();
    }

    /** 排空出站缓冲，返回可读对象个数（顺带释放 ByteBuf）。 */
    private static int drainOutbound(EmbeddedChannel ch) {
        int n = 0;
        Object m;
        while ((m = ch.readOutbound()) != null) {
            if (m instanceof io.netty.buffer.ByteBuf b) b.release();
            n++;
        }
        return n;
    }

    private static void installCtx(NetworkHandler p, EmbeddedChannel ch) {
        setCtx(p, ch.pipeline().firstContext());
    }

    private static void setCtx(NetworkHandler p, ChannelHandlerContext ctx) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("ctx");
            f.setAccessible(true);
            f.set(p, ctx);
        } catch (Exception e) {
            throw new RuntimeException("反射写入 ctx 失败", e);
        }
    }
}
