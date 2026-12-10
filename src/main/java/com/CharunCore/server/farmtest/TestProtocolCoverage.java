package com.CharunCore.server.farmtest;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashSet;
import java.util.Set;
import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import java.lang.reflect.Method;
import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import java.lang.reflect.Method;

/**
 * 协议层 P0-3：**服务端 play 包覆盖审计**。
 *
 * <p>权威清单：`proto/vanilla_serverbound_play.txt`（**55 个包**），从
 * `ServerGamePacketListener`（混淆 `aib`）的方法签名逐个导出 —— 那个接口
 * **每个服务端 play 包恰好一个 handleXxx 方法**，是最完整的真值来源。
 *
 * <p>本用例三段：
 * <ol>
 *   <li><b>A</b> 清单条数 = 55；</li>
 *   <li><b>B</b> 项目**已处理**的 36 个包：逐个断言 `NetworkHandler.java` 里仍有
 *       `id == 0xNN` 分支（源码 grep，能抓到"分派链被改坏/删掉"）；</li>
 *   <li><b>C</b> 已处理 ∪ 未处理 = 55，且两者不重叠（防清单漂移）。</li>
 * </ol>
 *
 * <p>★ 未处理的 19 个是**功能缺口**，不是协议损坏：`handlePlay` 是 if/else 链、
 * 没有 default 分支，未知 id 被直接忽略；帧在更上层已按长度切好，不会串包。
 */
public final class TestProtocolCoverage {

    /** {id, 包名} —— 项目**已处理**的 36 个服务端 play 包（2026-10-31 审计）。 */
    private static final Object[][] HANDLED = {
            {0x00, "AcceptTeleportation"},
            {0x04, "ChangeGameMode"},
            {0x06, "ChatCommand"},
            {0x07, "ChatCommandSigned"},
            {0x08, "Chat"},
            {0x0A, "ChunkBatchReceived"},
            {0x0B, "ClientCommand"},
            {0x0E, "CommandSuggestion"},
            {0x10, "ContainerButtonClick"},
            {0x11, "ContainerClick"},
            {0x12, "ContainerClose"},
            {0x17, "EditBook"},
            {0x19, "Interact"},
            {0x1D, "MovePlayer(pos)"},
            {0x1E, "MovePlayer(pos_rot)"},
            {0x1F, "MovePlayer(rot)"},
            {0x20, "MovePlayer(status)"},
            {0x21, "MoveVehicle"},
            {0x23, "PickItemFromBlock"},
            {0x24, "PickItemFromEntity"},
            {0x26, "PlaceRecipe"},
            {0x27, "PlayerAbilities"},
            {0x28, "PlayerAction"},
            {0x29, "PlayerCommand"},
            {0x2A, "PlayerInput"},
            {0x2D, "RecipeBookChangeSettings"},
            {0x2E, "RecipeBookSeenRecipe"},
            {0x2F, "RenameItem"},
            {0x32, "SelectTrade"},
            {0x33, "SetBeacon"},
            {0x34, "SetCarriedItem"},
            {0x35, "SetCommandBlock"},
            {0x37, "SetCreativeModeSlot"},
            {0x3B, "SignUpdate"},
            {0x3C, "Swing"},
            {0x3F, "UseItemOn"},
            {0x40, "UseItem"},
            // ── #60 补齐（2026-10-31）──
            {0x03, "ChangeDifficulty"},
            {0x05, "ChatAck"},
            {0x0C, "ClientTickEnd"},
            {0x13, "ContainerSlotStateChanged"},
            {0x1C, "LockDifficulty"},
            {0x2B, "PlayerLoaded"},
            {0x22, "PaddleBoat"},          // #62：船实体补齐后接上
            {0x31, "SeenAdvancements"},    // 进度界面打开/关闭（只计数，不改玩法状态）
    };

    /** 项目**尚未处理**的包（19 个）。补了实现就把名字挪到 HANDLED。 */
    private static final String[] UNHANDLED = {
            "SelectBundleItem", "SetCommandMinecart", "SetStructureBlock", "SetTestBlock",
            "TestInstanceBlockAction", "EntityTagQuery", "BlockEntityTagQuery",
            "SetJigsawBlock", "JigsawGenerate", "ChatSessionUpdate",
            "ConfigurationAcknowledged", "DebugSubscriptionRequest",
            "TeleportToEntity",
    };

    public static void run() {
        FarmHarness.section("#60 协议层：服务端 play 包覆盖审计");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 清单条数 ──
        File f = new File("proto/vanilla_serverbound_play.txt");
        if (!f.isFile()) f = new File("../proto/vanilla_serverbound_play.txt");
        Set<String> vanilla = new LinkedHashSet<>();
        if (f.isFile()) {
            try {
                for (String ln : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                    String s = ln.trim();
                    if (!s.isEmpty()) vanilla.add(s.replace("Serverbound", "").replace("Packet", ""));
                }
            } catch (Exception e) {
                h.expect("★A 读取 proto/vanilla_serverbound_play.txt 失败: " + e.getMessage(), false);
            }
        }
        h.expect("★A 原版 serverbound play 包清单 = 55 条（实测 " + vanilla.size() + "）", vanilla.size() == 55);

        // ── B 已处理：源码里必须仍有对应 id 分支 ──
        String src = "";
        File nh = new File("src/main/java/com/CharunCore/server/network/NetworkHandler.java");
        if (!nh.isFile()) nh = new File("../src/main/java/com/CharunCore/server/network/NetworkHandler.java");
        try { src = new String(Files.readAllBytes(nh.toPath()), StandardCharsets.UTF_8); }
        catch (Exception e) { h.expect("★B 读取 NetworkHandler.java 失败: " + e.getMessage(), false); }

        int bad = 0;
        StringBuilder missing = new StringBuilder();
        for (Object[] row : HANDLED) {
            int id = (Integer) row[0];
            String hex = String.format("id == 0x%02X", id);
            String hexLower = String.format("id == 0x%02x", id);
            if (!src.contains(hex) && !src.contains(hexLower)) {
                bad++;
                if (missing.length() < 300) missing.append(row[1]).append(String.format("(0x%02X) ", id));
            }
        }
        h.expect("★B 已处理的 " + HANDLED.length + " 个包在 NetworkHandler 里都有 id 分支（缺 " + bad
                + (bad > 0 ? "：" + missing : "") + "）", bad == 0);

        // ── B2 逐 id 与 jar 导出的**真值表**核对（抓"id 挂错包"这类致命 bug）──
        java.util.Map<Integer, String> truth = new java.util.HashMap<>();
        File tf = new File("proto/vanilla_serverbound_play_ids.txt");
        if (!tf.isFile()) tf = new File("../proto/vanilla_serverbound_play_ids.txt");
        if (tf.isFile()) {
            try {
                for (String ln : Files.readAllLines(tf.toPath(), StandardCharsets.UTF_8)) {
                    String[] q = ln.trim().split("\\s+");
                    if (q.length == 3 && "P".equals(q[0])) {
                        truth.put(Integer.parseInt(q[1]), q[2].replace("minecraft:", ""));
                    }
                }
            } catch (Exception e) {
                h.expect("★B2 读取 proto/vanilla_serverbound_play_ids.txt 失败: " + e.getMessage(), false);
            }
        }
        int idBad = 0;
        StringBuilder idBadMsg = new StringBuilder();
        for (Object[] row : HANDLED) {
            int id = (Integer) row[0];
            String want = snakeOf((String) row[1]);
            String got = truth.get(id);
            if (got == null || !got.equals(want)) {
                idBad++;
                if (idBadMsg.length() < 300) idBadMsg.append(String.format("0x%02X 项目=%s 真值=%s; ", id, want, got));
            }
        }
        h.expect("★B2 已处理的 " + HANDLED.length + " 个 id 与 jar 真值表**逐个一致**（不符 " + idBad
                + (idBad > 0 ? "：" + idBadMsg : "") + "）", idBad == 0);

        // ── E 端到端：新补的 6 个包发**真实字节**，走 handlePlay 分发 ──
        NetworkHandler p = h.addPlayer(0.5, 201, 0.5);
        int oldDiff = Main.difficulty;
        boolean e2eOk = true;
        StringBuilder e2e = new StringBuilder();
        try {
            dispatch(p, 0x03, pb -> pb.writeByte(3));                  // change_difficulty
            if (Main.difficulty != 3) { e2eOk = false; e2e.append("难度没变(3); "); }
            dispatch(p, 0x1C, pb -> pb.writeBoolean(true));            // lock_difficulty
            dispatch(p, 0x05, pb -> pb.writeVarInt(0));                // chat_ack
            dispatch(p, 0x0C, pb -> { });                              // client_tick_end
            dispatch(p, 0x13, pb -> { pb.writeVarInt(0); pb.writeVarInt(0); pb.writeBoolean(false); });
            dispatch(p, 0x2B, pb -> { });                              // player_loaded
            dispatch(p, 0x31, pb -> { pb.writeVarInt(0); pb.writeString("minecraft:story/root"); }); // seen_advancements OPENED_TAB
            dispatch(p, 0x31, pb -> pb.writeVarInt(1));                // CLOSED_SCREEN（无后续字段）
            dispatch(p, 0x03, pb -> pb.writeByte(1));                  // 再改回 easy
            if (Main.difficulty != 1) { e2eOk = false; e2e.append("难度没回 1; "); }
        } catch (Throwable t) {
            e2eOk = false;
            e2e.append(t.getClass().getSimpleName()).append(':').append(t.getMessage());
        } finally {
            Main.difficulty = oldDiff;
        }
        h.expect("★E 新补的 6 个包发真实字节走 handlePlay 不抛异常、难度真的生效（" + e2e + "）", e2eOk);

        // ── C 两个集合正好覆盖 55，且不重叠 ──
        Set<String> handledNames = new LinkedHashSet<>();
        for (Object[] row : HANDLED) handledNames.add(((String) row[1]).replace("(pos)", "")
                .replace("(pos_rot)", "").replace("(rot)", "").replace("(status)", ""));
        int dup = 0;
        for (String u : UNHANDLED) if (handledNames.contains(u)) dup++;
        Set<String> all = new LinkedHashSet<>(handledNames);
        for (String u : UNHANDLED) all.add(u);
        int notInVanilla = 0;
        StringBuilder extra = new StringBuilder();
        for (String c : all) {
            if (!vanilla.contains(c)) { notInVanilla++; if (extra.length() < 200) extra.append(c).append(' '); }
        }
        h.expect("★C 已处理 " + handledNames.size() + " 个包 + 未处理 " + UNHANDLED.length
                        + " 个 = " + all.size() + "（应为 55），重叠 " + dup + " / 清单外 " + notInVanilla
                        + (notInVanilla > 0 ? "：" + extra : ""),
                dup == 0 && notInVanilla == 0 && all.size() == 55 && vanilla.size() == 55);

        h.note("[报告] 服务端 play 包 55：已处理 42 个（45 个 id，MovePlayer 占 4 个）/ 未处理 13 —— "
                + "SelectBundleItem 收纳袋、"
                + "SetCommandMinecart 命令矿车、SetStructureBlock 结构方块、SetJigsawBlock/JigsawGenerate 拼图方块、"
                + "TeleportToEntity 旁观传送、EntityTagQuery/BlockEntityTagQuery、"
                + "ChatSessionUpdate、ConfigurationAcknowledged、DebugSubscriptionRequest、"
                + "SetTestBlock/TestInstanceBlockAction");

        FarmHarness.teardownAll();
        h.report("#60 协议覆盖");
    }

    /** camelCase → snake_case；MovePlayer 的四种变体单独映射（表里是 move_player_pos 等）。 */
    private static String snakeOf(String camel) {
        switch (camel) {
            case "MovePlayer(pos)": return "move_player_pos";
            case "MovePlayer(pos_rot)": return "move_player_pos_rot";
            case "MovePlayer(rot)": return "move_player_rot";
            case "MovePlayer(status)": return "move_player_status_only";
            default: break;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < camel.length(); i++) {
            char c = camel.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) sb.append('_');
                sb.append(Character.toLowerCase(c));
            } else sb.append(c);
        }
        return sb.toString();
    }

    /** 构造负载 → 反射调用 `handlePlay(ctx=null, in, id)`（ctx=null 时 sendPacket 内部提前返回）。 */
    private static void dispatch(NetworkHandler p, int id, java.util.function.Consumer<PacketBuffer> body) {
        io.netty.buffer.ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        body.accept(pb);
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("handlePlay",
                    ChannelHandlerContext.class, PacketBuffer.class, int.class);
            m.setAccessible(true);
            m.invoke(p, null, pb, id);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 handlePlay(0x" + Integer.toHexString(id) + ") 失败", e);
        } finally {
            buf.release();
        }
    }

    /** camelCase → snake_case；MovePlayer 的四种变体单独映射（表里是 move_player_pos 等）。 */
    private TestProtocolCoverage() {}
}
