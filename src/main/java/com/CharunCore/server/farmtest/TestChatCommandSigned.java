package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Method;

/**
 * 协议补缺：`chat_command_signed`(0x07)。
 *
 * <h2>为什么要补</h2>
 * 1.21 起客户端有两条命令包：{@code chat_command}(<b>0x06</b>) 与
 * {@code chat_command_signed}(<b>0x07</b>)。客户端按**服务端是否启用聊天签名**二选一：
 * 若 {@code enforce-secure-profile=true}，指令走 0x07 —— 而项目原先只处理 0x06，
 * 那种配置下**所有指令都会静默失效**。
 *
 * <p>`aij` 反编译：{@code this(readUtf(), readInstant(), readLong(), new ek(buf), new yp.b(buf))}
 * = command, timestamp, salt, ArgumentSignatures, LastSeenMessages.Ack。
 * ★ **命令串是第一个字段**，签名/回执本项目不校验，读完命令丢弃剩余字节即可。
 */
public final class TestChatCommandSigned {

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("协议补缺：chat_command_signed(0x07)");

        NetworkHandler p = h.player;
        Method handlePlay = NetworkHandler.class.getDeclaredMethod("handlePlay",
            ChannelHandlerContext.class, PacketBuffer.class, int.class);
        handlePlay.setAccessible(true);

        Main.difficulty = 1;
        // ★ 权限门：测试工作目录的 ops.json 非空，假玩家不在名单 → opLevel=0，
        //   `/difficulty` 需要 Lv5 会被拦（与实现无关地失败）。
        //   清空内存 OP 表（不写盘）= 开发模式全员 Lv5。
        com.CharunCore.server.command.OpList.clearForTest();

        // ★ 注意：`chat_command` 包里的命令串**不带前导斜杠**（原版客户端自己剥掉 `/`），
        //   `handleCommand` 的 switch 也是按 "difficulty" 匹配。写成 "/difficulty hard"
        //   会落到 default 分支、静默无效果 —— 这也是本用例第一版全 FAIL 的原因。

        // ── ① 基线：0x06 未签名命令包照常工作 ────────────────────────────
        send(handlePlay, p, 0x06, pb -> pb.writeString("difficulty hard"));
        h.expect("★ 基线：0x06 命令包 → difficulty=3", Main.difficulty == 3);

        // ── ② 0x07 签名命令包：命令 + 时间戳 + salt + 签名 + 回执 ─────────
        send(handlePlay, p, 0x07, pb -> {
            pb.writeString("difficulty peaceful");   // command（第一个字段，★ 不带前导斜杠）
            pb.writeLong(1730000000000L);             // timestamp(Instant)
            pb.writeLong(42L);                        // salt
            pb.writeVarInt(2);                        // ArgumentSignatures: 2 条
            pb.writeString("sig-a");                  //   （本项目不校验，仅为占位字节）
            pb.writeString("sig-b");
            pb.writeVarInt(1);                        // LastSeenMessages.Ack
            pb.writeString("ack");                    //   （同上）
        });
        h.expect("★ 0x07 签名命令包 → 命令被执行（difficulty=0）", Main.difficulty == 0);

        // ── ③ 0x07 且尾部完全为空（最小载荷）────────────────────────────
        send(handlePlay, p, 0x07, pb -> pb.writeString("difficulty normal"));
        h.expect("★ 0x07 无尾部字节也能执行（difficulty=2，normal；实际 " + Main.difficulty + "）",
            Main.difficulty == 2);

        // ── ④ 反面对照：0x07 带垃圾尾字节不该抛异常 ──────────────────────
        boolean threw = false;
        try {
            send(handlePlay, p, 0x07, pb -> {
                pb.writeString("difficulty hard");
                pb.writeByte(0xDE); pb.writeByte(0xAD); pb.writeByte(0xBE); pb.writeByte(0xEF);
            });
        } catch (Throwable t) {
            threw = true;
        }
        h.expect("★ 反面对照：0x07 带任意尾字节不抛异常", !threw);
        h.expect("★ 且命令仍被执行（difficulty=3）", Main.difficulty == 3);

        Main.difficulty = 1;
        com.CharunCore.server.command.OpList.reloadForTest();   // 恢复磁盘 OP 现场
        h.report("协议补缺：chat_command_signed");
    }

    private interface Writer { void write(PacketBuffer pb); }

    private static void send(Method handlePlay, NetworkHandler p, int id, Writer w) {
        try {
            io.netty.buffer.ByteBuf buf = Unpooled.buffer();
            PacketBuffer pb = new PacketBuffer(buf);
            w.write(pb);
            handlePlay.invoke(p, null, pb, id);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private TestChatCommandSigned() {}
}
