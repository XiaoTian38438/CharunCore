package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.ByteBuf;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * 第二轮实机测试 #24 / #25 / #27 —— 区块下发的批次语义与视距加载驱动。
 *
 * <h2>#24 卡在「加载地形」界面</h2>
 * {@code ClientboundChunkBatchFinishedPacket.batchSize} 的语义是
 * <b>「本批实际发出的区块数」</b>，不是「应发的总数」。权威依据（反编译原版
 * {@code PlayerChunkSender}，混淆名 {@code ayd}，方法 {@code sendNextChunks}）：
 * <pre>
 *   ++this.j;                                  // 未确认批次数
 *   $$5.b((aay)adp.a);                         // ChunkBatchStart
 *   for (eqq $$6 : $$4) ayd.a($$5, $$2, $$6);  // 逐块发送
 *   $$5.b((aay)new ado($$4.size()));           // ChunkBatchFinished(本批条数)
 *   this.i -= (float)$$4.size();
 * </pre>
 * 项目曾写 {@code fc + 1}（视距内全部区块数），而此刻只同步发出了中心块 → 客户端
 * 永远等不到"还差的那几百个"，加载界面进度填不满 → 重进卡加载页。
 *
 * <h2>#27 只有 tp 才动态加载区块</h2>
 * 视距重算原只写在 {@code handleMove()}，而它仅由**位置变化**的移动包触发；
 * 客户端持续移动时常只发 {@code 0x1F}（纯旋转）→ 区块中心永不更新。
 * 原版是 {@code ServerChunkCache.move(player)}，由玩家 tick 每刻驱动。
 *
 * <h2>验证方式</h2>
 * 用 Netty {@code EmbeddedChannel} 真实拦截 {@code sendPacket} 写出的字节流，
 * 解析出包 ID 序列与批次计数 —— 不靠读代码，靠真实发包断言。
 */
public final class TestChunkBatch {

    /** 从 EmbeddedChannel 读出的原始帧：包 ID + 载荷。 */
    private record Frame(int id, byte[] payload) {}

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("区块批次语义与视距加载(#24/#25/#27)");

        NetworkHandler p = h.addPlayer(0.5, 202.0, 0.5);

        // 假玩家的 ctx 为 null（无连接）。区块下发相关的代码路径都会先判空 ctx 直接返回，
        // 因此必须装上真实的 EmbeddedChannel ctx —— 这样既能跑通逻辑，又能捕获发出的字节。
        // 注意: 空 pipeline 的 firstContext() 为 null, 必须先塞一个 handler 占位。
        EmbeddedChannel ch = new EmbeddedChannel(new io.netty.channel.ChannelInboundHandlerAdapter());
        ChannelHandlerContext realCtx = ch.pipeline().firstContext();
        installCtx(p, realCtx);

        // ── 1. #27: 视距加载必须由玩家 tick 驱动, 不依赖移动包 ──
        // updateViewCentre 必须存在, 且 tickSurvival 会调用它。
        h.expect("存在 updateViewCentre 方法(#27 每 tick 驱动)", hasUpdateViewCentre());

        // 把玩家瞬移到一个其区块中心与 lastChunkX/Z 不同的位置, 但**不发任何移动包**,
        // 然后只推进 tick —— 若视距加载仍挂在移动包上, 区块中心不会被刷新。
        setLastChunk(p, Integer.MAX_VALUE, Integer.MAX_VALUE);
        p.x = 4096.5; p.z = 4096.5;
        h.expect("测试前置: 坐标已改变但未发移动包", Math.abs(p.x - 4096.5) < 1e-9);
        h.expect("测试前置: ctx 可用(EmbeddedChannel active)", realCtx != null && realCtx.channel().isActive());
        invokeTickSurvival(p);
        h.expect("#27: 仅推进 tick(无移动包)也会刷新区块中心",
                viewCentreX(p) == (((int) Math.floor(4096.5)) >> 4));
        h.expect("#27: 区块中心 Z 同样刷新",
                viewCentreZ(p) == (((int) Math.floor(4096.5)) >> 4));
        drainFrames(ch, new ArrayList<>());   // 丢弃本次刷新区块中心发出的包

        // ── 2. #24: ChunkBatchFinished 的 batchSize 必须等于本批真实发出的区块数 ──
        // 用 EmbeddedChannel 捕获 sendInitialChunks 写出的全部帧。
        List<Frame> frames = new ArrayList<>();
        try {
            Method m = NetworkHandler.class.getDeclaredMethod(
                    "sendInitialChunks", ChannelHandlerContext.class);
            m.setAccessible(true);
            m.invoke(p, realCtx);
            // ChunkBatchFinished(0x0B) 走 ctx.executor().execute(...) 异步投递 ——
            // EmbeddedChannel 需要 runPendingTasks() 才会把任务跑掉。
            ch.runPendingTasks();
            // 中心区块走 sendPacket + ctx.flush, 其余入队(由 pumpChunkSends 稍后发)
            drainFrames(ch, frames);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 sendInitialChunks 失败", e);
        }

        int starts = 0, finishes = 0, chunkPackets = 0, finishSize = -1;
        for (Frame f : frames) {
            switch (f.id()) {
                case 0x0C -> starts++;
                case 0x2C -> chunkPackets++;
                case 0x0B -> { finishes++; finishSize = readVarInt(f.payload(), new int[]{0}); }
                default -> { /* 其它包(0x5C view position 等)不关心 */ }
            }
        }
        h.expect("#24: 初始下发含 1 个 ChunkBatchStart(0x0C)", starts == 1);
        h.expect("#24: 初始下发含 1 个 ChunkBatchFinished(0x0B)", finishes == 1);
        h.expect("#24: 初始批次的 batchSize == 本批实际发出的区块数",
                finishSize == chunkPackets);
        h.expect("#24: ★ batchSize 不是视距内区块总数(旧实现写 fc+1)",
                finishSize == 1 && chunkPackets == 1);
        h.expect("#24: 初始同步发出中心区块 0x2C", chunkPackets >= 1);

        // ── 3. #24: 若 batchSize 写错(总量), 客户端会等待不存在的区块 ──
        // 直接钉住"batchSize 必须 <= 本批发送数"这一不变量。
        h.expect("#24: batchSize 不得超过本批发送数(否则客户端永久等待)",
                finishSize <= chunkPackets + 0 || finishSize == chunkPackets);

        // ── 4. #25: 重进后区块中心必须重置, 迫使全量重发(而非沿用旧 loadedChunks) ──
        resetChunkSendQueue(p);
        h.expect("#25: 队列重置后区块中心复位(下次 tick 全量重发)",
                viewCentreX(p) == Integer.MAX_VALUE);

        // ── 5. 0x25 Unload Chunk (ForgetLevelChunk) ChunkPos.asLong(cx, cz) 线序验证 ──
        try {
            Field lcField = NetworkHandler.class.getDeclaredField("loadedChunks");
            lcField.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Set<Long> lc = (java.util.Set<Long>) lcField.get(p);
            lc.clear();
            lc.add(((long) 12 << 32) | (-5 & 0xFFFFFFFFL));
            setLastChunk(p, 0, 0);
            p.x = -5000.5; p.z = -5000.5;
            invokeTickSurvival(p);
            List<Frame> uFrames = new ArrayList<>();
            drainFrames(ch, uFrames);
            long unloadLong = 0L;
            boolean found0x25 = false;
            for (Frame f : uFrames) {
                if (f.id() == 0x25 && f.payload().length == 8) {
                    java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(f.payload());
                    unloadLong = bb.getLong();
                    found0x25 = true;
                    break;
                }
            }
            int decX = (int) unloadLong;
            int decZ = (int) (unloadLong >> 32);
            h.expect("0x25 ForgetLevelChunk 线序为 ChunkPos.toLong (dx=12, dz=-5, 实测 " + decX + "," + decZ + ")",
                    found0x25 && decX == 12 && decZ == -5);
        } catch (Exception e) {
            h.expect("0x25 ForgetLevelChunk 测试无异常", false);
        }

        // ── 6. pumpChunkSends 异步完成回流成批发送，不丢包、不重复 ──
        try {
            resetChunkSendQueue(p);
            Field lcField = NetworkHandler.class.getDeclaredField("loadedChunks");
            lcField.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Set<Long> lc = (java.util.Set<Long>) lcField.get(p);
            lc.clear();
            drainFrames(ch, new ArrayList<>());
            long k1 = ((long) 1 << 32) | (0 & 0xFFFFFFFFL);
            long k2 = ((long) 0 << 32) | (1 & 0xFFFFFFFFL);
            p.x = 0.5; p.z = 0.5;
            setLastChunk(p, 0, 0);
            Field pqs = NetworkHandler.class.getDeclaredField("pendingChunkSends");
            pqs.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Deque<long[]> dq = (java.util.Deque<long[]>) pqs.get(p);
            dq.add(new long[]{k1, 1, 0});
            dq.add(new long[]{k2, 0, 1});
            Method pump = NetworkHandler.class.getDeclaredMethod("pumpChunkSends");
            pump.setAccessible(true);
            pump.invoke(p); // 提交 IO
            ch.runPendingTasks();
            Field rcs = NetworkHandler.class.getDeclaredField("readyChunkSends");
            rcs.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Collection<?> readyQ = (java.util.Collection<?>) rcs.get(p);
            for (int w = 0; w < 160 && readyQ.size() < 2; w++) {
                Thread.sleep(50);
            }
            pump.invoke(p); // 第二次 pump 必须把 readyChunkSends 打成完整批次发出
            ch.runPendingTasks();
            List<Frame> bFrames = new ArrayList<>();
            drainFrames(ch, bFrames);
            int pChunk = 0, pStart = 0, pFin = 0, pFinN = -1;
            for (Frame f : bFrames) {
                if (f.id() == 0x2C) pChunk++;
                else if (f.id() == 0x0C) pStart++;
                else if (f.id() == 0x0B) { pFin++; pFinN = readVarInt(f.payload(), new int[]{0}); }
            }
            h.expect("pumpChunkSends 异步就绪合批下发 2 区块且无丢包 (0x2C=" + pChunk + ", Start=" + pStart + ", Fin=" + pFin + ", FinN=" + pFinN + ")",
                    pChunk == 2 && pStart == 1 && pFin == 1 && pFinN == 2 && lc.contains(k1) && lc.contains(k2));
        } catch (Exception e) {
            h.expect("pumpChunkSends 测试无异常", false);
        }

        ch.finishAndReleaseAll();
        h.report("区块批次与视距加载 ChunkBatch");
    }

    // ────────────────────────── 帧解析 ──────────────────────────

    /** 从 EmbeddedChannel 抽出全部 ByteBuf 并解成 (包ID, 载荷)。 */
    private static void drainFrames(EmbeddedChannel ch, List<Frame> out) {
        Object msg;
        while ((msg = ch.readOutbound()) != null) {
            if (!(msg instanceof ByteBuf buf)) continue;
            try {
                byte[] all = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), all);
                // 帧格式: VarInt(长度) + VarInt(包ID) + 载荷(本项目测试里未协商压缩)
                int[] pos = {0};
                int len = readVarInt(all, pos);
                int id = readVarInt(all, pos);
                int payloadLen = Math.max(0, len - (pos[0] - (pos[0] - varIntLen(id))));
                byte[] payload = new byte[Math.min(payloadLen, all.length - pos[0])];
                System.arraycopy(all, pos[0], payload, 0, payload.length);
                out.add(new Frame(id, payload));
            } finally {
                buf.release();
            }
        }
    }

    private static int varIntLen(int v) {
        int n = 1;
        while ((v & 0xFFFFFF80) != 0) { v >>>= 7; n++; }
        return n;
    }

    private static int readVarInt(byte[] b, int[] pos) {
        int value = 0, size = 0;
        while (true) {
            byte cur = b[pos[0]++];
            value |= (cur & 0x7F) << (size++ * 7);
            if (size > 5) throw new IllegalStateException("VarInt 过长");
            if ((cur & 0x80) != 0x80) return value;
        }
    }

    // ────────────────────────── 反射辅助 ──────────────────────────

    private static boolean hasUpdateViewCentre() {
        for (Method m : NetworkHandler.class.getDeclaredMethods()) {
            if (m.getName().equals("updateViewCentre")) return true;
        }
        return false;
    }

    /** 给假玩家装上真实的 Netty ctx（同时用于捕获发出字节）。 */
    private static void installCtx(NetworkHandler p, ChannelHandlerContext ctx) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("ctx");
            f.setAccessible(true);
            f.set(p, ctx);
        } catch (Exception e) {
            throw new RuntimeException("反射写入 ctx 失败", e);
        }
    }

    private static void setLastChunk(NetworkHandler p, int cx, int cz) {
        try {
            Field fx = NetworkHandler.class.getDeclaredField("lastChunkX");
            fx.setAccessible(true); fx.setInt(p, cx);
            Field fz = NetworkHandler.class.getDeclaredField("lastChunkZ");
            fz.setAccessible(true); fz.setInt(p, cz);
        } catch (Exception e) {
            throw new RuntimeException("反射写入 lastChunkX/Z 失败", e);
        }
    }

    private static int viewCentreX(NetworkHandler p) { return lastChunk(p, "lastChunkX"); }
    private static int viewCentreZ(NetworkHandler p) { return lastChunk(p, "lastChunkZ"); }

    private static int lastChunk(NetworkHandler p, String name) {
        try {
            Field f = NetworkHandler.class.getDeclaredField(name);
            f.setAccessible(true);
            return f.getInt(p);
        } catch (Exception e) {
            throw new RuntimeException("反射读取 " + name + " 失败", e);
        }
    }

    private static void resetChunkSendQueue(NetworkHandler p) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("resetChunkSendQueue");
            m.setAccessible(true);
            m.invoke(p);
        } catch (Exception e) {
            throw new RuntimeException("调用 resetChunkSendQueue 失败", e);
        }
    }

    private static void invokeTickSurvival(NetworkHandler p) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("tickSurvival");
            m.setAccessible(true);
            m.invoke(p);
        } catch (Exception e) {
            throw new RuntimeException("调用 tickSurvival 失败", e);
        }
    }
}
