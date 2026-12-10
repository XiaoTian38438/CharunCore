package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * #15「有些指令不支持 Tab 补全，且有些指令根本没法用」。
 *
 * <p><b>真根因（反编译坐实）</b>：命令树编码多写了一个字节。
 * 原版 {@code ClientboundCommandsPacket.read}（{@code adt.a(wx, byte)}）对 argument 节点是：
 * <pre>
 *   String name = buf.readUtf();          // $$0.p()
 *   int parserId = buf.readVarInt();      // $$0.l()
 *   SuggestionsType s = (flags &amp; 0x10) != 0 ? buf.readResourceLocation() : null;  // $$0.q()
 * </pre>
 * —— <b>没有 Optional 的 bool 前缀</b>。项目旧实现无条件多写 {@code writeByte(0x00)}，
 * 客户端会把该字节当成下一个节点的 flags，整棵树从第一个 argument 起全部错位
 * ⇒ 命令不可用 / 补全不工作。
 *
 * <p>本用例把生产编码结果**按原版 readNode 逻辑解码**，断言往返一致且无剩余字节：
 * 旧实现必然在这里错位或留下剩余字节。
 */
public final class TestCommandTree {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#15 命令树编码与原版 readNode 往返一致");

        NetworkHandler nh = h.player();
        List<Object[]> nodes = new ArrayList<>();
        List<Integer> rootChildren = new ArrayList<>();
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("buildCommandNodes",
                List.class, List.class);
            m.setAccessible(true);
            m.invoke(nh, nodes, rootChildren);
        } catch (Exception e) {
            throw new RuntimeException("无法构建命令树", e);
        }

        h.expect("命令树非空（根下有 " + rootChildren.size() + " 个命令）", rootChildren.size() > 0);

        // 编码（生产代码路径）
        PacketBuffer pb = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("encodeCommandTree",
                PacketBuffer.class, List.class, List.class);
            m.setAccessible(true);
            m.invoke(null, pb, nodes, rootChildren);
        } catch (Exception e) {
            throw new RuntimeException("无法编码命令树", e);
        }

        // ── 按原版 readNode 解码 ────────────────────────────────────────
        int total = pb.readVarInt();
        h.expect("totalNodes = 1 + 节点数（" + total + " vs " + (1 + nodes.size()) + "）",
            total == 1 + nodes.size());

        int rootFlags = pb.readByte();
        h.expect("根节点 flags == 0x00（实际 0x" + Integer.toHexString(rootFlags) + "）", rootFlags == 0);

        int nRootChildren = pb.readVarInt();
        List<Integer> decodedRoots = new ArrayList<>();
        for (int i = 0; i < nRootChildren; i++) decodedRoots.add(pb.readVarInt());
        h.expect("根子节点表与源一致（" + decodedRoots.size() + " 项）",
            decodedRoots.equals(rootChildren));

        int mismatches = 0;
        StringBuilder first = new StringBuilder();
        for (int i = 0; i < nodes.size(); i++) {
            Object[] src = nodes.get(i);
            int flags = pb.readByte();
            int nChildren = pb.readVarInt();
            int[] children = new int[nChildren];
            for (int k = 0; k < nChildren; k++) children[k] = pb.readVarInt();

            int srcFlags = ((Number) src[0]).intValue();
            int[] srcChildren = (int[]) src[1];
            boolean bad = flags != srcFlags || !java.util.Arrays.equals(children, srcChildren);

            int type = flags & 0x03;
            if (type == 0x02) {
                String name = pb.readString();
                int parserId = pb.readVarInt();
                // ★★★ 必须按原版 `ib.a(argumentType, buf)` 读**该类型的 properties**。
                //   旧解码器与写入侧共享同一个错误假设（都认为"parserId 之后直接是
                //   suggestions"），于是自洽通过 —— 而客户端会多读 1 字节 flags，
                //   整棵树错位 1 字节，最终在 ask_server 处崩
                //   （disconnect-2026-10-18_21.32.27：长度前缀被读成 'm'=109）。
                //   ★ 这正是"参照侧与实现侧共享同一份项目代码 ⇒ 假绿灯"的又一例。
                switch (parserId) {
                    case 1, 2, 3, 4 -> pb.readByte();   // float/double/integer/long: flags
                    case 5 -> pb.readVarInt();          // string: StringType
                    case 6, 31 -> pb.readByte();        // entity / score_holder: flags
                    case 43 -> pb.readInt();            // time: minLevel
                    default -> { }                      // 其余无 properties
                }
                String sugg = null;
                if ((flags & 0x10) != 0) sugg = pb.readString();
                bad |= !name.equals(src[2]) || parserId != ((Number) src[3]).intValue();
                if (bad && first.length() < 200) {
                    first.append("节点#").append(i).append(" name=").append(name)
                         .append(" parser=").append(parserId).append(" sugg=").append(sugg).append("; ");
                }
            } else if (type == 0x01) {
                String name = pb.readString();
                bad |= !name.equals(src[2]);
                if (bad && first.length() < 200) {
                    first.append("节点#").append(i).append(" literal=").append(name).append("; ");
                }
            }
            if (bad) mismatches++;
        }

        h.expect("★ 全部 " + nodes.size() + " 个节点按原版 readNode 解码后与源一致（不一致 "
                + mismatches + (mismatches > 0 ? "，首批: " + first : "") + "）", mismatches == 0);

        int tail = pb.readVarInt();
        h.expect("尾部以 VarInt 0 结束（实际 " + tail + "）", tail == 0);
        h.expect("★ 解码后无剩余字节（旧实现多写 0x00 会在此处留下残留）",
            pb.readableBytes() == 0);

        // ── 结构断言：常用命令必须真的带参数节点，且参数带 ask_server ──────────
        java.util.Map<String, Integer> rootByName = new java.util.HashMap<>();
        for (int idx : rootChildren) {
            rootByName.put((String) nodes.get(idx - 1)[2], idx);
        }
        StringBuilder missing = new StringBuilder();
        int checkedCmds = 0;
        for (String cmd : new String[]{"give", "clear", "kill", "summon", "xp", "enchant",
                "setblock", "fill", "clone", "spawnpoint", "gamerule", "kick", "op", "deop",
                "msg", "tell", "w", "say", "me", "tp", "gamemode", "time", "weather",
                "difficulty", "world", "fly", "god", "effect", "place", "locate"}) {
            Integer idx = rootByName.get(cmd);
            if (idx == null) { missing.append(cmd).append("(缺节点) "); continue; }
            int[] kids = (int[]) nodes.get(idx - 1)[1];
            if (kids == null || kids.length == 0) { missing.append(cmd).append("(无参数) "); continue; }
            checkedCmds++;
        }
        h.expect("★ 常用命令都有参数子节点（核对 " + checkedCmds + "/30"
                + (missing.length() > 0 ? "，缺: " + missing : "") + "）", missing.length() == 0);

        int askServerArgs = 0;
        int argNodes = 0;
        for (Object[] n : nodes) {
            int f = ((Number) n[0]).intValue();
            if ((f & 0x03) == 0x02) {
                argNodes++;
                if ((f & 0x10) != 0) askServerArgs++;
            }
        }
        h.expect("★ 参数节点共 " + argNodes + " 个，其中带 ask_server 建议类型 " + askServerArgs
                + " 个（客户端据此才会发 command_suggestion 请求）",
            argNodes > 0 && askServerArgs > 0);

        FarmHarness.teardownAll();
        h.report("#15 命令树编码");
    }

    private TestCommandTree() {}
}
