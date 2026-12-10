package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * #14「无法通过指令调整难度（根本没有这个指令）」。
 *
 * <p>实现已存在（{@code handleCommand} 的 {@code difficulty} 分支）：
 * 改全局 {@code Main.difficulty} 并向全体广播 0x0A（change_difficulty：
 * byte difficulty + boolean locked）。本用例把它锁住，防止回归：
 * <ol>
 *   <li>{@code /difficulty hard} → {@code Main.difficulty == 3} 且广播 0x0A（载荷 3）。</li>
 *   <li>{@code /difficulty peaceful} → 0。</li>
 *   <li>非法值不改难度（不能把难度设成脏值）。</li>
 *   <li>无参数时只查询，不改难度。</li>
 * </ol>
 *
 * <p>注意 {@code /difficulty} 在 {@code Permissions} 里是 Lv5 命令，用例开始时
 * 调 {@code OpList.clearForTest()} 进入"未配置 OP 的开发模式"(全员 Lv5)，
 * 结束时 {@code reloadForTest()} 恢复磁盘现场 —— 否则工作目录里真实的 ops.json
 * 会让假玩家(FarmBotN, 随机 UUID)以 Lv0 被权限门拦截。
 */
public final class TestDifficultyCommand {

    private record Frame(int id, byte[] payload) {}

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#14 /difficulty 指令");

        NetworkHandler p = h.player();
        EmbeddedChannel ch = new EmbeddedChannel(new io.netty.channel.ChannelInboundHandlerAdapter());
        ChannelHandlerContext realCtx = ch.pipeline().firstContext();
        p.ctx = realCtx;

        int saved = Main.difficulty;

        // 测试工作目录里的 ops.json 非空(真实配置), 假玩家 FarmBotN 不在名单 → opLevel=0,
        // 会被 /difficulty 的 Lv5 权限门拦截(与实现无关地失败)。清空内存 OP 表(不写盘),
        // 等价于"未配置任何 OP 的全新服务器"= 开发模式全员 Lv5。
        com.CharunCore.server.command.OpList.clearForTest();

        // 1. hard
        drain(ch);
        run(p, realCtx, "difficulty hard");
        boolean hardOk = Main.difficulty == 3 && hasDifficultyFrame(drain(ch), 3);
        h.expect("★ /difficulty hard → Main.difficulty=3 且广播 0x0A(载荷 3)（实际 "
                + Main.difficulty + "）", hardOk);

        // 2. peaceful
        drain(ch);
        run(p, realCtx, "difficulty peaceful");
        boolean peacefulOk = Main.difficulty == 0 && hasDifficultyFrame(drain(ch), 0);
        h.expect("★ /difficulty peaceful → Main.difficulty=0 且广播 0x0A(载荷 0)（实际 "
                + Main.difficulty + "）", peacefulOk);

        // 3. 非法值不改
        Main.difficulty = 2;
        drain(ch);
        run(p, realCtx, "difficulty notadifficulty");
        h.expect("★ 非法难度值不改变难度（仍为 2，实际 " + Main.difficulty + "）", Main.difficulty == 2);

        // 4. 无参只查询
        drain(ch);
        run(p, realCtx, "difficulty");
        h.expect("★ 无参数时仅查询、不改难度（仍为 2，实际 " + Main.difficulty + "）", Main.difficulty == 2);

        Main.difficulty = saved;
        com.CharunCore.server.command.OpList.reloadForTest();   // 恢复磁盘上的 OP 现场
        FarmHarness.teardownAll();
        h.report("#14 /difficulty 指令");
    }

    private static void run(NetworkHandler p, ChannelHandlerContext ctx, String cmd) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod(
                "handleCommand", ChannelHandlerContext.class, String.class);
            m.setAccessible(true);
            m.invoke(p, ctx, cmd);
        } catch (Exception e) {
            throw new RuntimeException("执行 /" + cmd + " 失败", e);
        }
    }

    /** 是否收到了 0x0A(change_difficulty)，且第 1 个字节 == expected。 */
    private static boolean hasDifficultyFrame(List<Frame> frames, int expected) {
        for (Frame f : frames) {
            if (f.id() != 0x0A) continue;
            int[] pos = {0};
            readVarInt(f.payload(), pos);      // length
            readVarInt(f.payload(), pos);      // packet id
            if (pos[0] < f.payload().length && f.payload()[pos[0]] == (byte) expected) return true;
        }
        return false;
    }

    private static List<Frame> drain(EmbeddedChannel ch) {
        List<Frame> out = new ArrayList<>();
        Object msg;
        while ((msg = ch.readOutbound()) != null) {
            if (msg instanceof ByteBuf b) {
                byte[] all = new byte[b.readableBytes()];
                b.getBytes(b.readerIndex(), all);
                int[] pos = {0};
                readVarInt(all, pos);
                out.add(new Frame(readVarInt(all, pos), all));
                b.release();
            }
        }
        return out;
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

    private TestDifficultyCommand() {}
}
