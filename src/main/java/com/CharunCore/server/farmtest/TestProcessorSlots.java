package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * 第二轮实机测试 #16 —— "从容器 shift 拿出物品会出现两个；关闭 UI 后正常"。
 *
 * <h2>根因</h2>
 * {@code sendSlotUpdate(windowId, slot)}（0x14 set_slot 的唯一出口）内部是一条
 * 按窗口类型分派的 else-if 链。<b>处理器类窗口</b>——附魔台 / 铁砧 / 锻造台 /
 * 信标 / 酿造台 / 石切机 / 砂轮 / 商人——在链里<b>没有分支</b>，直接落到末尾的
 * {@code else { return; }}：槽位更新<b>一条都不发</b>。
 *
 * <p>而 {@code handleShiftClick} 对这些窗口的搬运逻辑是**完整的**（数据已正确改动），
 * 于是：服务端数据正确、客户端一条更新都收不到、保留自己的预测 →
 * 表现为"源槽物品还在 + 目标槽多出一个"（= 两个）；关闭 UI 时有一次全量同步，
 * 把服务端真值覆盖回客户端 → "关闭 UI 后正常"。症状完全吻合。
 *
 * <h2>验证方式</h2>
 * 用 Netty {@code EmbeddedChannel} 真实拦截 {@code sendSlotUpdate} 写出的 0x14 包，
 * 断言**确实发出了更新**（不是靠读代码判断存在分支）。
 */
public final class TestProcessorSlots {

    private record Frame(int id, byte[] payload) {}

    /** 各处理器窗口：注册 Map 字段名、菜单类型名、容器槽数。 */
    private record Proc(String mapField, String menuType, int containerCount) {}

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("处理器窗口槽位更新(#16)");

        NetworkHandler p = h.addPlayer(0.5, 202.0, 0.5);
        EmbeddedChannel ch = new EmbeddedChannel(new io.netty.channel.ChannelInboundHandlerAdapter());
        ChannelHandlerContext realCtx = ch.pipeline().firstContext();
        p.ctx = realCtx;

        Proc[] procs = {
            new Proc("openEnchanting", "enchantment", 2),
            new Proc("openAnvil", "anvil", 3),
            new Proc("openSmithing", "smithing", 4),
            new Proc("openBeacons", "beacon", 1),
            new Proc("openBrewing", "brewing_stand", 5),
            new Proc("openStonecutters", "stonecutter", 2),
            new Proc("openGrindstones", "grindstone", 3),
            new Proc("openMerchants", "merchant", 3),
        };

        // 每个处理器窗口：注册一个 windowId，然后调用 sendSlotUpdate 并断言发了 0x14。
        for (Proc proc : procs) {
            int windowId = 200 + proc.containerCount();
            registerWindow(p, proc.mapField(), windowId);
            h.expect("#16 前置: 窗口已注册 " + proc.mapField(), hasWindow(p, proc.mapField(), windowId));

            List<Frame> before = new ArrayList<>();
            drainFrames(ch, before);
            int cnt = before.size();

            // 对容器槽 0 与玩家区首槽各发一次更新
            invokeSendSlotUpdate(p, windowId, 0);
            invokeSendSlotUpdate(p, windowId, proc.containerCount());
            List<Frame> frames = new ArrayList<>();
            drainFrames(ch, frames);

            long setSlots = frames.stream().filter(f -> f.id() == 0x14).count();
            h.expect("#16: " + proc.mapField() + " 容器槽更新真的发出(0x14)",
                    cnt == 0 ? frames.size() >= 1 : setSlots >= 2);
            h.expect("#16: " + proc.mapField() + " 玩家区槽位更新也发出",
                    setSlots >= 1);
        }

        // 对照：窗口 0（玩家背包）本来就正常，确认测试装置本身能捕获 0x14。
        List<Frame> base = new ArrayList<>();
        drainFrames(ch, base);
        invokeSendSlotUpdate(p, 0, 9);
        List<Frame> baseFrames = new ArrayList<>();
        drainFrames(ch, baseFrames);
        h.expect("对照: 窗口0 槽位更新正常发出 0x14",
                baseFrames.stream().anyMatch(f -> f.id() == 0x14));

        // 旧实现回归钉子：这些窗口若落到 `else { return; }`，下面这条会 FAIL。
        boolean anyMissing = false;
        for (Proc proc : procs) {
            int windowId = 200 + proc.containerCount();
            List<Frame> pre = new ArrayList<>();
            drainFrames(ch, pre);
            invokeSendSlotUpdate(p, windowId, 0);
            List<Frame> post = new ArrayList<>();
            drainFrames(ch, post);
            if (post.stream().noneMatch(f -> f.id() == 0x14)) anyMissing = true;
        }
        h.expect("#16 ★ 全部 8 类处理器窗口都必须发出槽位更新(旧实现静默 return)",
                !anyMissing);

        ch.finishAndReleaseAll();
        h.report("处理器窗口槽位 ProcessorSlots");
    }

    // ────────────────────────── 反射辅助 ──────────────────────────

    @SuppressWarnings("unchecked")
    private static void registerWindow(NetworkHandler p, String mapField, int windowId) {
        try {
            Field f = NetworkHandler.class.getDeclaredField(mapField);
            f.setAccessible(true);
            Object map = f.get(p);
            Method put = map.getClass().getMethod("put", Object.class, Object.class);
            // 值类型均为 ContainerStore.Pos(dim, x, y, z)
            Class<?> posCls = Class.forName("com.CharunCore.server.world.ContainerStore$Pos");
            var ctor = posCls.getDeclaredConstructor(DimensionType.class, int.class, int.class, int.class);
            ctor.setAccessible(true);
            put.invoke(map, windowId, ctor.newInstance(DimensionType.OVERWORLD, 0, 200, 0));
        } catch (Exception e) {
            throw new RuntimeException("注册窗口 " + mapField + " 失败", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static boolean hasWindow(NetworkHandler p, String mapField, int windowId) {
        try {
            Field f = NetworkHandler.class.getDeclaredField(mapField);
            f.setAccessible(true);
            Object map = f.get(p);
            Method contains = map.getClass().getMethod("containsKey", Object.class);
            return (boolean) contains.invoke(map, windowId);
        } catch (Exception e) {
            throw new RuntimeException("查询窗口 " + mapField + " 失败", e);
        }
    }

    private static void invokeSendSlotUpdate(NetworkHandler p, int windowId, int slot) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("sendSlotUpdate", int.class, int.class);
            m.setAccessible(true);
            m.invoke(p, windowId, slot);
        } catch (Exception e) {
            throw new RuntimeException("调用 sendSlotUpdate 失败", e);
        }
    }

    private static void drainFrames(EmbeddedChannel ch, List<Frame> out) {
        Object msg;
        while ((msg = ch.readOutbound()) != null) {
            if (!(msg instanceof ByteBuf buf)) continue;
            try {
                byte[] all = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), all);
                int[] pos = {0};
                readVarInt(all, pos);           // 长度
                int id = readVarInt(all, pos);  // 包 ID
                byte[] payload = new byte[Math.max(0, all.length - pos[0])];
                System.arraycopy(all, pos[0], payload, 0, payload.length);
                out.add(new Frame(id, payload));
            } finally {
                buf.release();
            }
        }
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
}
