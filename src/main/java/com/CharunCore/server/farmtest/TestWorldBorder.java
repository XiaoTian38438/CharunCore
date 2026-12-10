package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.command.VanillaCommands;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldBorder;

/**
 * #103：`/worldborder` 完全缺失（`WorldBorder` 类都不存在）。
 *
 * <h2>真值（`eqa` = `WorldBorder`，`javap -c` 逐字段读）</h2>
 * <pre>
 *   DEFAULT_SIZE = 5.9999968E7    MAX_SIZE = 2.9999984E7（也是 absoluteMaxSize 默认 29999984）
 *   damagePerBlock = 0.2   safeZone = 5.0   warningTime = 15（tick）   warningBlocks = 5
 *   minX = cx - size/2     maxX = cx + size/2
 *   isInside = x &gt;= minX &amp;&amp; x &lt; maxX &amp;&amp; z &gt;= minZ &amp;&amp; z &lt; maxZ
 *   distanceToBorder = min(x-minX, maxX-x, z-minZ, maxZ-z)
 *   clampX = clamp(x, minX, maxX - 1e-5)
 * </pre>
 * ★★ `eqa$c`（设置记录）里 `warning_time` 默认 **300**，而 `WorldBorder` 字段初始化是 **15** ——
 * 活对象用 15（`r()` 返回字段 j）。两处不一致是原版现状，别拿记录默认值当活值。
 *
 * <h2>6 个包（字段序全部取自 `javap -c`）</h2>
 * `initialize_border`(0x2A) / `set_border_center`(0x56) / `set_border_lerp_size`(0x57) /
 * `set_border_size`(0x58) / `set_border_warning_delay`(0x59) / `set_border_warning_distance`(0x5A)。
 * ★★★ 字段序/类型错一个字节客户端就 "Failed to decode" 断线 ⇒ 本轮把 `initialize_border` 的
 * 包体抽成纯函数 {@link NetworkHandler#writeInitializeBorder}，用例**逐字段解码**核对。
 *
 * <h2>❌ 未实现</h2>
 * 越界伤害（`outside_border`）：原版应用点在 `ServerPlayer`/`ServerLevel` 的 tick 里，
 * 本轮未逐字节确认，**不凭猜写公式**。`damagePerBlock`/`safeZone` 只做状态存取。
 *
 * <h2>红测</h2>
 * `-Dcharun.legacyBorderClamp=true` ⇒ 移动包不做边界钳制（= 旧行为）。
 */
public final class TestWorldBorder {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#103 世界边界（/worldborder）");

        NetworkHandler p = h.player();
        OpList.addOp(p.username, 4);
        WorldBorder.reset();

        try {
            // ── A 出厂值 ──
            h.expect("A 默认尺寸 " + WorldBorder.size() + "（原版 5.9999968E7）",
                WorldBorder.size() == 5.9999968E7);
            h.expect("A 默认 absoluteMaxSize " + WorldBorder.absoluteMaxSize() + "（原版 29999984）",
                WorldBorder.absoluteMaxSize() == 29999984);
            h.expect("A 默认伤害 0.2 / 缓冲 5.0（实测 " + WorldBorder.damagePerBlock()
                + " / " + WorldBorder.safeZone() + "）",
                WorldBorder.damagePerBlock() == 0.2 && WorldBorder.safeZone() == 5.0);
            h.expect("A 默认 warningTime=15 / warningBlocks=5（实测 "
                + WorldBorder.warningTime() + " / " + WorldBorder.warningBlocks() + "）",
                WorldBorder.warningTime() == 15 && WorldBorder.warningBlocks() == 5);

            // ── B 几何 ──
            WorldBorder.setSize(100.0);
            h.expect("B size=100 ⇒ X[-50, 50]（实测 [" + WorldBorder.minX() + ", "
                + WorldBorder.maxX() + "]）",
                WorldBorder.minX() == -50.0 && WorldBorder.maxX() == 50.0);
            h.expect("B isInside(49.9, 0) = true", WorldBorder.isInside(49.9, 0));
            h.expect("B ★ 右边界开区间：isInside(50, 0) = false（原版 x < maxX）",
                !WorldBorder.isInside(50.0, 0));
            h.expect("B distanceToBorder(0,0) = 50（实测 " + WorldBorder.distanceToBorder(0, 0) + "）",
                WorldBorder.distanceToBorder(0, 0) == 50.0);
            h.expect("B 界外为负：distanceToBorder(60,0) = -10（实测 "
                + WorldBorder.distanceToBorder(60, 0) + "）",
                Math.abs(WorldBorder.distanceToBorder(60, 0) + 10.0) < 1e-9);
            h.expect("B ★ clampX(80) = maxX - 1e-5（实测 " + WorldBorder.clampX(80) + "）",
                Math.abs(WorldBorder.clampX(80) - (50.0 - 1.0E-5)) < 1e-12);

            // ── C 命令：set / add ──
            p.testRunCommand("worldborder set 100");
            h.expect("C /worldborder set 100 ⇒ size=100（实测 " + WorldBorder.size() + "）",
                WorldBorder.size() == 100.0);
            p.testRunCommand("worldborder add 20");
            h.expect("C /worldborder add 20 ⇒ size=120（实测 " + WorldBorder.size() + "）",
                WorldBorder.size() == 120.0);

            // ── D 过渡（lerp）：立刻读到的尺寸仍在旧值附近 ──
            p.testRunCommand("worldborder set 50 10");
            double during = WorldBorder.size();
            // ★ 不能用 "严格介于 (50,120)"：`(end-now)/total` 在同一毫秒内恰好等于 1.0，
            //   读到的就是 120.0（旧断言因此在全量回归里偶发 FAIL）。
            h.expect("D ★ set 50 10 ⇒ 尺寸未立即跳到 50（实测 " + during + "）",
                during > 50.0 && during <= 120.0);
            h.expect("D lerp 已登记结束时间（实测 " + WorldBorder.lerpEndMs() + "）",
                WorldBorder.lerpEndMs() > System.currentTimeMillis());
            // 等 120ms（10 秒过渡的 1.2%）再读：尺寸必须**变小**，证明 lerp 真的在推进
            try { Thread.sleep(120); } catch (InterruptedException ignored) { }
            double after = WorldBorder.size();
            h.expect("D ★ 120ms 后尺寸在向 50 收敛（" + during + " → " + after + "）",
                after < during);

            // ── E 参数校验 ──
            // ★★★ D 段留下了一个 **10 秒的 lerp 还在跑**，`size()` 每一刻都在变小 ⇒
            //   直接 `before = size()` 再断言"被拒后尺寸不变"必然偶发 FAIL（实测单跑必红、
            //   全量回归偶尔绿）。先 `setSize(120)` **结束 lerp**（它会清 `lerpEndMs`）再采样。
            WorldBorder.setSize(120.0);
            double before = WorldBorder.size();
            p.testRunCommand("worldborder set 0");
            h.expect("E ★ set 0 被拒（原版 set 下界 1；实测 " + WorldBorder.size() + "）",
                Math.abs(WorldBorder.size() - before) < 1e-9);
            p.testRunCommand("worldborder set 40000000");
            h.expect("E ★ set 40000000 被拒（上界 MAX_SIZE；实测 " + WorldBorder.size() + "）",
                Math.abs(WorldBorder.size() - before) < 1e-9);
            WorldBorder.setSize(100.0);
            p.testRunCommand("worldborder add -999");
            h.expect("E ★ add 结果 ≤ 0 被拒（实测 " + WorldBorder.size() + "）",
                WorldBorder.size() == 100.0);

            // ── F center ──
            p.testRunCommand("worldborder center 1000 -2000");
            h.expect("F center(1000,-2000) ⇒ minX=" + WorldBorder.minX() + "（应 950）",
                WorldBorder.centerX() == 1000.0 && WorldBorder.centerZ() == -2000.0
                    && WorldBorder.minX() == 950.0);

            // ── G damage / warning ──
            p.testRunCommand("worldborder damage amount 0.5");
            p.testRunCommand("worldborder damage buffer 3");
            h.expect("G damage amount/buffer ⇒ 0.5 / 3（实测 " + WorldBorder.damagePerBlock()
                + " / " + WorldBorder.safeZone() + "）",
                WorldBorder.damagePerBlock() == 0.5 && WorldBorder.safeZone() == 3.0);
            p.testRunCommand("worldborder warning distance 7");
            p.testRunCommand("worldborder warning time 20");
            h.expect("G warning distance/time ⇒ 7 / 20（实测 " + WorldBorder.warningBlocks()
                + " / " + WorldBorder.warningTime() + "）",
                WorldBorder.warningBlocks() == 7 && WorldBorder.warningTime() == 20);

            // ── H ★ 包体逐字段解码（initialize_border = 46 字节）──
            WorldBorder.reset();
            WorldBorder.setSize(100.0);
            WorldBorder.setCenter(12.5, -7.5);
            PacketBuffer pb = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeInitializeBorder(pb);
            int len = pb.getBuffer().readableBytes();
            h.expect("H ★ initialize_border 包体 = 39 字节（实测 " + len + "）", len == 39);
            h.expect("H ★ centerX=12.5", pb.getBuffer().readDouble() == 12.5);
            h.expect("H ★ centerZ=-7.5", pb.getBuffer().readDouble() == -7.5);
            h.expect("H ★ oldSize=100", pb.getBuffer().readDouble() == 100.0);
            h.expect("H ★ newSize=100", pb.getBuffer().readDouble() == 100.0);
            h.expect("H ★ lerpTime=0（**VarLong**，0 ⇒ 1 字节）", pb.readVarLong() == 0L);
            h.expect("H ★ absoluteMaxSize=29999984（varint）",
                pb.readVarInt() == 29999984);
            h.expect("H ★ warningBlocks=5（varint）", pb.readVarInt() == 5);
            h.expect("H ★ warningTime=15（varint）", pb.readVarInt() == 15);
            h.expect("H ★ 解完正好无剩余字节（实测剩 " + pb.getBuffer().readableBytes() + "）",
                pb.getBuffer().readableBytes() == 0);

            // ── I ★ 玩家越界移动被服务端钳回 ──
            WorldBorder.reset();
            WorldBorder.setSize(100.0);
            WorldBorder.setCenter(0.0, 0.0);
            moveTo(p, 500.0, 64.0, -500.0);
            boolean clamped = Math.abs(p.x - (50.0 - 1.0E-5)) < 1e-6
                && Math.abs(p.z - (-50.0)) < 1e-6;
            h.expect("I ★ 越界移动包被钳回边界内：实测 (" + p.x + ", " + p.z
                + ")，应 (50-1e-5, -50)", clamped);
            moveTo(p, 10.0, 64.0, 10.0);
            h.expect("I 界内移动不受影响（实测 (" + p.x + ", " + p.z + ")）",
                Math.abs(p.x - 10.0) < 1e-9 && Math.abs(p.z - 10.0) < 1e-9);

            // ── J 权限与接线 ──
            h.expect("J 权限：/worldborder = Lv" + Permissions.requiredLevel("worldborder")
                + "（原版 2）", Permissions.requiredLevel("worldborder") == 2);
            h.expect("J ★ /worldborder 已接线（isHandled）", VanillaCommands.isHandled("worldborder"));
        } finally {
            WorldBorder.reset();
        }

        h.report("#103 世界边界");
    }

    /** 走**真实的 0x1D（move_player_pos）包分发**，验证服务端钳制。 */
    private static void moveTo(NetworkHandler p, double x, double y, double z) {
        try {
            java.lang.reflect.Method m = NetworkHandler.class.getDeclaredMethod("handlePlay",
                io.netty.channel.ChannelHandlerContext.class, PacketBuffer.class, int.class);
            m.setAccessible(true);
            PacketBuffer pb = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            pb.writeDouble(x);
            pb.writeDouble(y);
            pb.writeDouble(z);
            pb.writeByte(1);           // onGround
            m.invoke(p, null, pb, 0x1D);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 handlePlay(move_player_pos) 失败", e);
        }
    }

    private TestWorldBorder() {}
}
