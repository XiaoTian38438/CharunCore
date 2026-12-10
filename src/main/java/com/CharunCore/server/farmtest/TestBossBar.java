package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.command.VanillaCommands;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.BossBarManager;
import com.CharunCore.server.world.DimensionType;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * #106：`/bossbar` 完全缺失（`boss_event`(0x09) 只有一个插件侧写死实现，没有命令、没有状态管理）。
 *
 * <h2>包体（`adk` 的 StreamCodec，逐条 `javap -c`）</h2>
 * <pre>
 *   UUID id + varint operation + payload
 *   operation（`adk$d` 声明序）：0 ADD / 1 REMOVE / 2 UPDATE_PROGRESS /
 *                                3 UPDATE_NAME / 4 UPDATE_STYLE / 5 UPDATE_PROPERTIES
 *   ADD              Component(name) + float progress + varint color + varint overlay + byte flags
 *   REMOVE           （无）
 *   UPDATE_PROGRESS  float progress
 *   UPDATE_NAME      Component(name)
 *   UPDATE_STYLE     varint color + varint overlay
 *   UPDATE_PROPERTIES byte flags
 * </pre>
 * ★ flags（`adk.a(boolean,boolean,boolean)`）：bit0 darkenScreen / bit1 playBossMusic / bit2 createWorldFog。
 * ★★ `progress` 是 **0..1 比例**，不是 value。
 *
 * <h2>真值</h2>
 * <pre>
 *   color   PINK 0 / BLUE 1 / RED 2 / GREEN 3 / YELLOW 4 / PURPLE 5 / WHITE 6
 *   overlay PROGRESS 0 / NOTCHED_6 1 / NOTCHED_10 2 / NOTCHED_12 3 / NOTCHED_20 4
 *   CustomBossEvent 默认：color = WHITE(6)、overlay = PROGRESS(0)、value = 0、max = 100
 * </pre>
 * ★★★ **默认色是 WHITE(6) 不是 PURPLE(5)**；新建血条 value=0（**空**的，不是满的）。
 *
 * <h2>红测</h2>
 * `-Dcharun.legacyBossbar=true` ⇒ `BossBarManager.get/all` 恒空（= 命令不存在），
 * 命令层断言全红；纯 writer 的包体断言仍绿（它与插件 API 共用，不受开关影响）。
 */
public final class TestBossBar {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#106 Boss 血条（/bossbar）");

        NetworkHandler p = h.player();
        OpList.addOp(p.username, 4);
        BossBarManager.reset();

        try {
            // ── A 常量与枚举序 ──
            h.expect("A ★ operation 序号 ADD0/REMOVE1/PROGRESS2/NAME3/STYLE4/PROPS5",
                NetworkHandler.BOSS_ADD == 0 && NetworkHandler.BOSS_REMOVE == 1
                    && NetworkHandler.BOSS_UPDATE_PROGRESS == 2 && NetworkHandler.BOSS_UPDATE_NAME == 3
                    && NetworkHandler.BOSS_UPDATE_STYLE == 4 && NetworkHandler.BOSS_UPDATE_PROPERTIES == 5);
            h.expect("A ★ 颜色 7 项，5=purple / 6=white（实测 "
                + NetworkHandler.BOSS_COLORS.length + "，"
                + NetworkHandler.BOSS_COLORS[5] + "/" + NetworkHandler.BOSS_COLORS[6] + "）",
                NetworkHandler.BOSS_COLORS.length == 7
                    && "purple".equals(NetworkHandler.BOSS_COLORS[5])
                    && "white".equals(NetworkHandler.BOSS_COLORS[6]));
            h.expect("A ★ 样式 5 项，0=progress（原版叫 PROGRESS 不叫 SOLID，实测 "
                + NetworkHandler.BOSS_OVERLAYS.length + "，" + NetworkHandler.BOSS_OVERLAYS[0] + "）",
                NetworkHandler.BOSS_OVERLAYS.length == 5
                    && "progress".equals(NetworkHandler.BOSS_OVERLAYS[0]));

            // ── B 新建默认值 ──
            BossBarManager.Bar bar = BossBarManager.add("test_bar", "末影龙");
            h.expect("B ★ add 成功", bar != null);
            h.expect("B ★★ 默认色 WHITE(6)（实测 " + bar.color + "）", bar.color == 6);
            h.expect("B ★ 默认样式 PROGRESS(0)（实测 " + bar.overlay + "）", bar.overlay == 0);
            h.expect("B ★★ 默认 value=0 / max=100（实测 " + bar.value + "/" + bar.max + "）",
                bar.value == 0 && bar.max == 100);
            h.expect("B 默认 visible=true 且无观众（实测 " + bar.visible + "/" + bar.players.size() + "）",
                bar.visible && bar.players.isEmpty());
            h.expect("B ★ id 补命名空间：test_bar → minecraft:test_bar（实测 " + bar.id + "）",
                "minecraft:test_bar".equals(bar.id));
            h.expect("B 重复 add 返回 null", BossBarManager.add("test_bar", "dup") == null);
            h.expect("B ★ get 能取到同一对象", BossBarManager.get("test_bar") == bar);

            // ── C progress 比例 ──
            bar.value = 50;   // ★ 必须显式赋值：B 段刚验证过默认 value = 0
            h.expect("C ★ value 50 / max 100 ⇒ 0.5（实测 " + bar.progress() + "）",
                Math.abs(bar.progress() - 0.5f) < 1e-6);
            bar.value = 200;
            h.expect("C ★ value 200 / max 100 ⇒ 钳到 1.0（实测 " + bar.progress() + "）",
                Math.abs(bar.progress() - 1.0f) < 1e-6);
            bar.value = 0;
            h.expect("C value 0 ⇒ 0.0（实测 " + bar.progress() + "）", bar.progress() == 0.0f);

            // ── D 包体：ADD ──
            bar.value = 25;      // progress 0.25
            bar.color = 2;       // RED
            bar.overlay = 3;     // NOTCHED_12
            PacketBuffer pb = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeBossEvent(pb, bar.uuid, NetworkHandler.BOSS_ADD,
                bar.name, bar.progress(), bar.color, bar.overlay, 0);
            UUID rid = readUuid(pb);
            int op = pb.readVarInt();
            String nm = nbtText(pb);
            float prog = pb.readFloat();
            int col = pb.readVarInt();
            int ovl = pb.readVarInt();
            int flags = pb.readByte() & 0xFF;
            h.expect("D ★ UUID 回读一致（" + rid + "）", rid.equals(bar.uuid));
            h.expect("D ★ operation = 0（实测 " + op + "）", op == 0);
            h.expect("D ★ 名称 = 末影龙（实测 " + nm + "）", "末影龙".equals(nm));
            h.expect("D ★ progress = 0.25（实测 " + prog + "）", Math.abs(prog - 0.25f) < 1e-6);
            h.expect("D ★ color = 2 / overlay = 3（实测 " + col + "/" + ovl + "）",
                col == 2 && ovl == 3);
            h.expect("D ★ flags = 0（实测 " + flags + "）", flags == 0);
            h.expect("D ★ 解完正好无剩余字节（实测剩 " + pb.readableBytes() + "）",
                pb.readableBytes() == 0);

            // ── E 包体：REMOVE（无 payload，总长 = 16 + 1）──
            PacketBuffer pr = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeBossEvent(pr, bar.uuid, NetworkHandler.BOSS_REMOVE,
                null, 0f, 0, 0, 0);
            h.expect("E ★ REMOVE 总长 17 字节（16 UUID + 1 varint，实测 "
                + pr.readableBytes() + "）", pr.readableBytes() == 17);
            UUID rrid = readUuid(pr);
            int rop = pr.readVarInt();
            h.expect("E ★ REMOVE op = 1（实测 " + rop + "）", rop == 1);
            h.expect("E ★ REMOVE 的 UUID 也一致", rrid.equals(bar.uuid));
            h.expect("E ★ 解完正好无剩余字节（实测剩 " + pr.readableBytes() + "）",
                pr.readableBytes() == 0);

            // ── F 包体：UPDATE_PROGRESS ──
            PacketBuffer pp = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeBossEvent(pp, bar.uuid, NetworkHandler.BOSS_UPDATE_PROGRESS,
                "忽略", 0.75f, 9, 9, 9);
            readUuid(pp);
            int pop = pp.readVarInt();
            float pval = pp.readFloat();
            h.expect("F ★ UPDATE_PROGRESS op = 2（实测 " + pop + "）", pop == 2);
            h.expect("F ★ 只写 float 0.75（实测 " + pval + "）", Math.abs(pval - 0.75f) < 1e-6);
            h.expect("F ★ 解完正好无剩余字节（实测剩 " + pp.readableBytes() + "）",
                pp.readableBytes() == 0);

            // ── G 包体：UPDATE_NAME ──
            PacketBuffer pn = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeBossEvent(pn, bar.uuid, NetworkHandler.BOSS_UPDATE_NAME,
                "凋灵", 0f, 0, 0, 0);
            readUuid(pn);
            int nop = pn.readVarInt();
            String nname = nbtText(pn);
            h.expect("G ★ UPDATE_NAME op = 3（实测 " + nop + "）", nop == 3);
            h.expect("G ★ 名称 = 凋灵（实测 " + nname + "）", "凋灵".equals(nname));
            h.expect("G ★ 解完正好无剩余字节（实测剩 " + pn.readableBytes() + "）",
                pn.readableBytes() == 0);

            // ── H 包体：UPDATE_STYLE ──
            PacketBuffer ps = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeBossEvent(ps, bar.uuid, NetworkHandler.BOSS_UPDATE_STYLE,
                null, 0f, 6, 1, 0);
            readUuid(ps);
            int sop = ps.readVarInt();
            int scol = ps.readVarInt();
            int sovl = ps.readVarInt();
            h.expect("H ★ UPDATE_STYLE op = 4（实测 " + sop + "）", sop == 4);
            h.expect("H ★ color = 6 / overlay = 1（实测 " + scol + "/" + sovl + "）",
                scol == 6 && sovl == 1);
            h.expect("H ★ 解完正好无剩余字节（实测剩 " + ps.readableBytes() + "）",
                ps.readableBytes() == 0);

            // ── I 包体：UPDATE_PROPERTIES（bit0 darken / bit1 music / bit2 fog）──
            PacketBuffer pb2 = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeBossEvent(pb2, bar.uuid, NetworkHandler.BOSS_UPDATE_PROPERTIES,
                null, 0f, 0, 0, 0b101);   // darken + fog
            readUuid(pb2);
            int iop = pb2.readVarInt();
            int f2 = pb2.readByte() & 0xFF;
            h.expect("I ★ UPDATE_PROPERTIES op = 5（实测 " + iop + "）", iop == 5);
            h.expect("I ★ flags = 0b101（实测 " + f2 + "）", f2 == 0b101);
            h.expect("I ★ 解完正好无剩余字节（实测剩 " + pb2.readableBytes() + "）",
                pb2.readableBytes() == 0);

            // ── J 命令：add / list ──
            BossBarManager.reset();
            p.testRunCommand("bossbar add arena_boss 竞技场首领");
            BossBarManager.Bar ab = BossBarManager.get("arena_boss");
            h.expect("J ★ /bossbar add 建出条目（实测 " + (ab == null ? "null" : ab.id) + "）", ab != null);
            if (ab == null) {
                // ★ 红测（`-Dcharun.legacyBossbar=true`）下 `get` 恒 null ⇒ 直接 `ab.name` 会 NPE
                //   把整轮打断（后面 20 多条断言一条都跑不到）。用一个**不受开关影响**的探针对象
                //   承接后续断言：命令对 `arena_boss` 无效 ⇒ 探针状态不变 ⇒ 断言照常 FAIL。
                ab = BossBarManager.add("bossbar_probe", "probe");
            }
            if (ab == null) {
                // ★ 红测（`-Dcharun.legacyBossbar=true`）下 `get` 恒 null ⇒ 直接 `ab.name` 会 NPE
                //   把整轮打断（后面 20 多条断言一条都跑不到）。用一个**不受开关影响**的探针对象
                //   承接后续断言：命令对 `arena_boss` 无效 ⇒ 探针状态不变 ⇒ 断言照常 FAIL。
                ab = BossBarManager.add("bossbar_probe", "probe");
            }
            h.expect("J ★ 名称 = 竞技场首领（实测 " + (ab == null ? "?" : ab.name) + "）",
                ab != null && "竞技场首领".equals(ab.name));
            h.expect("J ★ list 后 size = 1（实测 " + BossBarManager.size() + "）", BossBarManager.size() == 1);

            // ── K 命令：set name / color / style ──
            p.testRunCommand("bossbar set arena_boss name 新名字");
            h.expect("K ★ set name 生效（实测 " + ab.name + "）", "新名字".equals(ab.name));
            p.testRunCommand("bossbar set arena_boss color red");
            h.expect("K ★ set color red ⇒ 2（实测 " + ab.color + "）", ab.color == 2);
            p.testRunCommand("bossbar set arena_boss style notched_10");
            h.expect("K ★ set style notched_10 ⇒ 2（实测 " + ab.overlay + "）", ab.overlay == 2);
            p.testRunCommand("bossbar set arena_boss color nosuchcolor");
            h.expect("K ★ 非法颜色被拒，color 仍为 2（实测 " + ab.color + "）", ab.color == 2);

            // ── L 命令：value / max ──
            p.testRunCommand("bossbar set arena_boss value 30");
            h.expect("L ★ set value 30（实测 " + ab.value + "）", ab.value == 30);
            p.testRunCommand("bossbar set arena_boss max 60");
            h.expect("L ★ set max 60 ⇒ progress 0.5（实测 " + ab.progress() + "）",
                ab.max == 60 && Math.abs(ab.progress() - 0.5f) < 1e-6);
            p.testRunCommand("bossbar set arena_boss value -1");
            h.expect("L ★ 负数 value 被拒（实测 " + ab.value + "）", ab.value == 30);
            p.testRunCommand("bossbar set arena_boss max 0");
            h.expect("L ★ max 0 被拒（实测 " + ab.max + "）", ab.max == 60);
            // ★ 原版：值未变就报错（这里只锁"不改变状态"）
            p.testRunCommand("bossbar set arena_boss value 30");
            h.expect("L ★ 相同 value 不改状态（实测 " + ab.value + "）", ab.value == 30);

            // ── M 命令：visible ──
            p.testRunCommand("bossbar set arena_boss visible false");
            h.expect("M ★ set visible false（实测 " + ab.visible + "）", !ab.visible);
            p.testRunCommand("bossbar set arena_boss visible true");
            h.expect("M ★ set visible true（实测 " + ab.visible + "）", ab.visible);
            p.testRunCommand("bossbar set arena_boss visible abc");
            h.expect("M ★ 非法布尔被拒，仍为 true", ab.visible);

            // ── N 命令：players ──
            p.testRunCommand("bossbar set arena_boss players " + p.username);
            h.expect("N ★ players 加入自己（实测 " + ab.players.size() + "）", ab.players.size() == 1);
            h.expect("N ★ 观众 UUID = 玩家 UUID", ab.players.contains(p.uuid));
            p.testRunCommand("bossbar set arena_boss players");
            h.expect("N ★ 省略 targets ⇒ 清空观众（实测 " + ab.players.size() + "）", ab.players.isEmpty());

            // ── O 命令：get 四个子命令都不抛异常 ──
            p.testRunCommand("bossbar get arena_boss value");
            p.testRunCommand("bossbar get arena_boss max");
            p.testRunCommand("bossbar get arena_boss visible");
            p.testRunCommand("bossbar get arena_boss players");
            p.testRunCommand("bossbar get nosuch value");
            h.expect("O ★ 未知 id 的 get 不建出条目（实测 size " + BossBarManager.size() + "）",
                BossBarManager.size() == 1);

            // ── P 命令：remove ──
            p.testRunCommand("bossbar remove arena_boss");
            h.expect("P ★ remove 后 get 为 null", BossBarManager.get("arena_boss") == null);
            h.expect("P ★ remove 后 size 归零（实测 " + BossBarManager.size() + "）",
                BossBarManager.size() == 0);

            // ── Q 权限与接线 ──
            h.expect("Q ★ /bossbar 权限等级 2（实测 " + Permissions.requiredLevel("bossbar") + "）",
                Permissions.requiredLevel("bossbar") == 2);
            h.expect("Q ★ /bossbar 已被 isHandled 识别", VanillaCommands.isHandled("bossbar"));

            // ── R 玩家登出清理 ──
            BossBarManager.Bar rb = BossBarManager.add("quit_test", "退场");
            Set<UUID> one = new LinkedHashSet<>();
            one.add(p.uuid);
            BossBarManager.setPlayers(rb, one);
            h.expect("R 设置观众后 size = 1（实测 " + rb.players.size() + "）", rb.players.size() == 1);
            BossBarManager.onPlayerQuit(p.uuid);
            h.expect("R ★ 登出后从所有血条摘除（实测 " + rb.players.size() + "）", rb.players.isEmpty());
        } finally {
            BossBarManager.reset();
        }
        h.report("#106 Boss 血条（/bossbar）");
    }

    /**
     * 独立实现的匿名 NBT 文本组件解码器（**不复用**项目的读取器，避免自证）。
     *
     * <p>★★ 网络 NBT **不带根名**：`TAG_Compound(10)` 之后直接是子项 + `TAG_End(0)`，
     * 形状为 `10 | 08 | short 名长 | 名 | short 值长 | 值 | 00`。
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
        String k = new String(key, java.nio.charset.StandardCharsets.UTF_8);
        if (!"text".equals(k)) throw new IllegalStateException("期望键 text，实测 " + k);
        short valLen = b.readShort();
        byte[] val = new byte[valLen];
        b.readBytes(val);
        byte end = b.readByte();
        if (end != 0) throw new IllegalStateException("期望 TAG_End(0)，实测 " + end);
        return new String(val, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 读 16 字节 UUID（原版 `writeUUID` = 两个 long；`PacketBuffer` 没有 readUUID）。 */
    private static UUID readUuid(PacketBuffer pb) {
        long hi = pb.readLong();
        long lo = pb.readLong();
        return new UUID(hi, lo);
    }

    private TestBossBar() {}
}
