package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.command.VanillaCommands;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.TeamManager;

import java.util.List;

/**
 * #104：`/team` 完全缺失（没有队伍模型、没发 `set_player_team`、PvP 不看友伤开关）。
 *
 * <h2>真值（`fum` = PlayerTeam / `agz` = ClientboundSetPlayerTeamPacket，全部 `javap -c`）</h2>
 * <ul>
 *   <li>{@code packOptions()} 只压 **2 位**：bit0 = allowFriendlyFire、bit1 = seeFriendlyInvisibles
 *       （`fum.n()` 只有两个 {@code ior}）—— nametag/collision/color 都是**独立字段**。</li>
 *   <li>{@code Visibility} 序 ALWAYS(0)/NEVER(1)/HIDE_FOR_OTHER_TEAMS(2)/HIDE_FOR_OWN_TEAM(3)；
 *       {@code CollisionRule} 序 ALWAYS(0)/NEVER(1)/PUSH_OTHER_TEAMS(2)/PUSH_OWN_TEAM(3)。</li>
 *   <li>{@code ChatFormatting} 序 …RED(**12**)/LIGHT_PURPLE(13)/YELLOW(14)/WHITE(15)/…/**RESET(21)**；
 *       ★ 队伍默认色是 **RESET(21)**，不是 WHITE。</li>
 * </ul>
 *
 * <h2>包体（`agz.write` + `agz$b.write`）</h2>
 * <pre>
 *   name(utf) + method(byte) + [parameters] + [players]
 *   method: 0 ADD / 1 REMOVE / 2 CHANGE / 3 JOIN / 4 LEAVE
 *   parameters 出现在 {0,2}：displayName(NBT) + options(byte) + nametagVisibility(varint)
 *                          + collisionRule(varint) + color(varint) + prefix(NBT) + suffix(NBT)
 *   players    出现在 {0,3,4}：varint 数量 + 每个 utf
 * </pre>
 *
 * <h2>断言策略</h2>
 * 队伍状态（纯数据）+ **包体逐字段解码**（用项目自己的匿名 NBT 读取器，只验证**字段顺序**）
 * + ★ **真实 0x19(attack) 包**驱动 PvP，验证 `friendlyFire=false` 时**真的不掉血**。
 *
 * <h2>红测</h2>
 * `-Dcharun.legacyTeamFF=true` ⇒ `allowFriendlyFire` 恒 true（= 旧行为：同队照样互相打）。
 */
public final class TestTeam {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#104 计分板队伍（/team）");

        NetworkHandler p = h.player();
        OpList.addOp(p.username, 4);
        TeamManager.reset();

        try {
            // ── A 权限与接线 ──
            h.expect("A 权限：/team = Lv" + Permissions.requiredLevel("team") + "（原版 2）",
                Permissions.requiredLevel("team") == 2);
            h.expect("A ★ /team 已接线（isHandled）", VanillaCommands.isHandled("team"));

            // ── B add / 重复 add ──
            p.testRunCommand("team add red 红队");
            TeamManager.Team red = TeamManager.get("red");
            h.expect("B /team add red 红队 ⇒ 队伍存在且显示名=红队",
                red != null && "红队".equals(red.displayName));
            p.testRunCommand("team add red again");
            h.expect("B ★ 重复 add 被拒（队伍数仍为 1，实测 " + TeamManager.all().size() + "）",
                TeamManager.all().size() == 1);
            h.expect("B ★ 默认色是 reset（序号 21），不是 white（15）（实测 "
                + red.colorOrdinal() + "）", red.colorOrdinal() == 21);

            // ── C join / leave ──
            p.testRunCommand("team join red @s");
            h.expect("C join 后 @s 在 red 队（实测 " + (TeamManager.teamOf(p.username) != null) + "）",
                red.members.contains(p.username));
            p.testRunCommand("team leave @s");
            h.expect("C leave 后不在任何队伍（实测 " + red.members.size() + " 人）",
                !red.members.contains(p.username) && TeamManager.teamOf(p.username) == null);
            p.testRunCommand("team join red @s");

            // ── D options 只有两位 ──
            h.expect("D 默认 options = 3（友伤开 + 可见隐身队友）", red.options() == 3);
            p.testRunCommand("team modify red friendlyFire false");
            h.expect("D ★ friendlyFire=false ⇒ options = 2（只剩 bit1，实测 " + red.options() + "）",
                red.options() == 2 && !red.friendlyFire);
            p.testRunCommand("team modify red seeFriendlyInvisibles false");
            h.expect("D ★ 两个都关 ⇒ options = 0（实测 " + red.options() + "）", red.options() == 0);

            // ── E color / visibility / collisionRule 序号 ──
            p.testRunCommand("team modify red color red");
            h.expect("E color=red ⇒ 序号 12（实测 " + red.colorOrdinal() + "）", red.colorOrdinal() == 12);
            p.testRunCommand("team modify red nametagVisibility never");
            h.expect("E nametagVisibility=never ⇒ 序号 1（实测 " + red.nametagVisibilityOrdinal() + "）",
                red.nametagVisibilityOrdinal() == 1);
            p.testRunCommand("team modify red collisionRule push_own_team");
            h.expect("E collisionRule=push_own_team ⇒ 序号 3（实测 " + red.collisionRuleOrdinal() + "）",
                red.collisionRuleOrdinal() == 3);
            p.testRunCommand("team modify red color definitely_not_a_color");
            h.expect("E ★ 非法颜色被拒（仍为 red，实测 " + red.color + "）", "red".equals(red.color));

            // ── F 包体逐字段解码（ADD，1 名成员）──
            red.members.clear();
            red.members.add("Bot");
            PacketBuffer pb = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeTeamPacket(pb, "red", NetworkHandler.TEAM_ADD, red, red.members);
            h.expect("F ★ name = red（utf）", "red".equals(pb.readString()));
            h.expect("F ★ method = 0（ADD）", pb.readByte() == NetworkHandler.TEAM_ADD);
            h.expect("F ★ displayName 是 NBT 组件", nbtText(pb).equals("红队"));
            h.expect("F ★ options = 0（byte）", pb.readByte() == 0);
            h.expect("F ★ nametagVisibility 序号 = 1", pb.readVarInt() == 1);
            h.expect("F ★ collisionRule 序号 = 3", pb.readVarInt() == 3);
            h.expect("F ★ color 序号 = 12（red）", pb.readVarInt() == 12);
            h.expect("F ★ prefix 是空 NBT 组件", nbtText(pb).isEmpty());
            h.expect("F ★ suffix 是空 NBT 组件", nbtText(pb).isEmpty());
            h.expect("F ★ players = 1 名 + 名字 Bot（实测 " + pb.getBuffer().readableBytes() + " 字节剩余）",
                pb.readVarInt() == 1 && "Bot".equals(pb.readString()));
            h.expect("F ★ 解完无剩余字节（实测 " + pb.getBuffer().readableBytes() + "）",
                pb.getBuffer().readableBytes() == 0);

            // REMOVE 不带 parameters/players
            PacketBuffer pr = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeTeamPacket(pr, "red", NetworkHandler.TEAM_REMOVE, null, null);
            h.expect("F ★ REMOVE = name(4 字节) + method(1 字节) 共 5 字节（实测 "
                + pr.getBuffer().readableBytes() + "）", pr.getBuffer().readableBytes() == 5);

            // ── G empty / remove ──
            red.members.clear();
            red.members.add("Bot");
            p.testRunCommand("team empty red");
            h.expect("G /team empty 清成员但保留队伍（实测 " + red.members.size()
                + " 人，队伍仍在 " + (TeamManager.get("red") != null) + "）",
                red.members.isEmpty() && TeamManager.get("red") != null);
            p.testRunCommand("team remove red");
            h.expect("G /team remove 解散队伍（实测 " + (TeamManager.get("red") != null) + "）",
                TeamManager.get("red") == null);

            // ── H allowFriendlyFire 纯函数（4 种情况）──
            TeamManager.reset();
            TeamManager.Team t = TeamManager.create("blue", "蓝队");
            t.friendlyFire = false;
            TeamManager.join("blue", "A");
            TeamManager.join("blue", "B");
            TeamManager.Team t2 = TeamManager.create("green", "绿队");
            t2.friendlyFire = false;
            TeamManager.join("green", "C");
            h.expect("H 同队 + 友伤关 ⇒ 不可伤害", !TeamManager.allowFriendlyFire("A", "B"));
            t.friendlyFire = true;
            h.expect("H 同队 + 友伤开 ⇒ 可伤害", TeamManager.allowFriendlyFire("A", "B"));
            h.expect("H 不同队（两队都关友伤）⇒ 可伤害", TeamManager.allowFriendlyFire("A", "C"));
            h.expect("H 一方无队伍 ⇒ 可伤害", TeamManager.allowFriendlyFire("A", "Nobody"));

            // ── I ★ 端到端：真实 0x19(attack) 打同队玩家 ──
            TeamManager.reset();
            TeamManager.Team duel = TeamManager.create("duel", "决斗");
            duel.friendlyFire = false;
            NetworkHandler p2 = h.addPlayer(p.x + 2.0, p.y, p.z);
            p2.gameMode = 0;
            p2.health = 20.0f;
            TeamManager.join("duel", p.username);
            TeamManager.join("duel", p2.username);
            attack(p, p2);
            h.expect("I ★ 同队 + 友伤关：真实攻击包打不掉血（实测 " + p2.health + "）",
                Math.abs(p2.health - 20.0f) < 1e-4);

            duel.friendlyFire = true;
            p2.health = 20.0f;
            attack(p, p2);
            h.expect("I ★ 友伤开：同样一击必须掉血（实测 " + p2.health + "）", p2.health < 20.0f);

            // ★ 换一个**从未被打过**的目标：同一目标连续挨打会吃无敌帧，
            //   `health = 20` 重置也挡不住，断言会变成 19.99 那种"擦边通过"。
            NetworkHandler p3 = h.addPlayer(p.x - 2.0, p.y, p.z);
            p3.gameMode = 0;
            p3.health = 20.0f;
            attack(p, p3);
            h.expect("I ★ 无队伍的目标照常受伤（实测 " + p3.health + "）", p3.health < 20.0f);
        } finally {
            TeamManager.reset();
        }

        h.report("#104 计分板队伍");
    }

    /**
     * 独立实现的匿名 NBT 文本组件解码器（**不复用**项目的读取器，避免自证）。
     *
     * <p>本项目组件一律写成 {@code {"text": "..."}}，**网络 NBT 不带根名**（与 `FriendlyByteBuf.writeNbt`
     * 一致，`PacketBuffer.writeAnonymousNbt` 也是 `byte 10` 后直接写子项），编码是
     * {@code TAG_Compound(10) + TAG_String(8) + 名长/名 + 值长/值 + TAG_End(0)}。
     * ★ 第一版按"根 compound 有空名 short"解，读到 `2048` —— 网络 NBT 没有那 2 字节。
     * 解码时**校验标签结构**，结构不符直接抛（比"读出来是空串"更能暴露字段错位）。
     */
    private static String nbtText(PacketBuffer pb) {
        io.netty.buffer.ByteBuf b = pb.getBuffer();
        byte tag = b.readByte();
        if (tag != 10) throw new IllegalStateException("期望 TAG_Compound(10)，实测 " + tag);
        byte childTag = b.readByte();
        if (childTag != 8) throw new IllegalStateException("期望 TAG_String(8)，实测 " + childTag);
        short keyLen = b.readShort();
        byte[] key = new byte[keyLen];
        b.readBytes(key);
        if (!"text".equals(new String(key, java.nio.charset.StandardCharsets.UTF_8))) {
            throw new IllegalStateException("期望键 text，实测 " + new String(key, java.nio.charset.StandardCharsets.UTF_8));
        }
        short valLen = b.readShort();
        byte[] val = new byte[valLen];
        b.readBytes(val);
        byte end = b.readByte();
        if (end != 0) throw new IllegalStateException("期望 TAG_End(0)，实测 " + end);
        return new String(val, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 走真实的 0x19(interact) 包，action = 1（ATTACK）。 */
    private static void attack(NetworkHandler p, NetworkHandler target) {
        try {
            java.lang.reflect.Method m = NetworkHandler.class.getDeclaredMethod("handlePlay",
                io.netty.channel.ChannelHandlerContext.class, PacketBuffer.class, int.class);
            m.setAccessible(true);
            PacketBuffer pb = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            pb.writeVarInt(target.eid);
            pb.writeVarInt(1);      // action = ATTACK
            pb.writeByte(0);        // usingSecondaryAction = false
            m.invoke(p, null, pb, 0x19);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 handlePlay(interact/ATTACK) 失败", e);
        }
    }

    private TestTeam() {}
}
