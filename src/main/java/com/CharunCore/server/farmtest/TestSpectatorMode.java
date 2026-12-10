package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;

import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * #28: 玩家以旁观模式重进游戏后无法穿过方块。
 *
 * <p>症状（用户实测）：旁观模式下用 `WASD` 飞不穿墙，被方块挡住（原版旁观应可自由穿墙）。
 *
 * <p>根因（两处叠加，缺一不可）：
 * <ol>
 *   <li>登录时 tab 列表包 {@code player_info_update(0x44)} 的 <b>gamemode 字段硬编码为 1</b>
 *       （创造）。客户端 {@code PlayerInfo} 里的 gamemode 是 {@code LocalPlayer.isSpectator()}
 *       的唯一来源。</li>
 *   <li>整条登录流程 <b>从不调用 {@code sendAbilitiesUpdate()}</b>，客户端 abilities 保持默认 0。</li>
 * </ol>
 * 客户端 {@code LocalPlayer.tick()} 里 {@code noPhysics}（穿墙）由
 * {@code isSpectator()} 与 {@code abilities.flying} 共同驱动 —— 两个条件都不成立，
 * 于是旁观者被方块挡住。原版 {@code ServerPlayer.onUpdateAbilities()} 对旁观者下发
 * {@code mayfly|flying|invulnerable}。
 *
 * <p>本用例用 {@link EmbeddedChannel} 真实拦截登录/切模式时发出的字节流，
 * 解析 {@code 0x44} 与 {@code 0x3e}(abilities) 的字段值。
 */
public final class TestSpectatorMode {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 3000, 200, 3000);
        FarmHarness.section("#28 旁观模式: player_info 必须带真实 gamemode, abilities 必须含 mayfly|flying");

        NetworkHandler p = h.player;
        EmbeddedChannel ch = installCtx(p);

        // ── 1. 生存模式：abilities 不得含 mayfly / flying；tab 列表 gamemode = 0 ──
        p.gameMode = 0;
        drainFrames(ch);
        invokeSendAbilitiesUpdate(p);
        ch.runPendingTasks();
        List<Frame> f1 = drainFrames(ch);
        Frame ab0 = find(f1, 0x3E);
        h.expect("#28 生存模式已发出 abilities(0x3e)", ab0 != null);
        if (ab0 != null) {
            h.expect("#28 生存模式不得含 mayfly(0x04)", (ab0.u8(0) & 0x04) == 0);
            h.expect("#28 生存模式不得含 flying(0x02)", (ab0.u8(0) & 0x02) == 0);
        }

        // ── 2. ★ 旁观模式：abilities 必须含 mayfly(0x04) + flying(0x02) + invulnerable(0x01) ──
        p.gameMode = 3;
        drainFrames(ch);
        invokeSendAbilitiesUpdate(p);
        ch.runPendingTasks();
        List<Frame> f2 = drainFrames(ch);
        Frame ab3 = find(f2, 0x3E);
        h.expect("#28 旁观模式已发出 abilities(0x3e)", ab3 != null);
        if (ab3 != null) {
            int fl = ab3.u8(0);
            h.expect("#28 ★ 旁观必须含 mayfly(0x04) —— 否则客户端不认为可自由飞", (fl & 0x04) != 0);
            h.expect("#28 ★ 旁观必须含 flying(0x02) —— 客户端 noPhysics(穿墙) 的直接开关",
                    (fl & 0x02) != 0);
            h.expect("#28 旁观必须含 invulnerable(0x01)", (fl & 0x01) != 0);
            h.expect("#28 旁观不得含 instabuild(0x08)", (fl & 0x08) == 0);
        }

        // ── 3. ★ tab 列表(0x44) 的 gamemode 必须是真实值, 不是写死的 1 ──
        // 这是 isSpectator() 的唯一来源；写死 1（创造）会让旁观者永远不被当成旁观者。
        for (int mode : new int[]{0, 1, 2, 3}) {
            p.gameMode = mode;
            drainFrames(ch);
            invokeBroadcastSelfPlayerInfo(p, ch);
            ch.runPendingTasks();
            int gm = lastPlayerInfoGameMode(drainFrames(ch));
            h.expect("#28 ★ player_info 的 gamemode 必须 = 真实模式 " + mode + " (实测 " + gm + ")",
                    gm == mode);
        }

        // ── 4. 创造模式：仍应有 mayfly + instabuild（回归钉子，别修旁观时改坏创造） ──
        p.gameMode = 1;
        p.allowFlight = true;
        drainFrames(ch);
        invokeSendAbilitiesUpdate(p);
        ch.runPendingTasks();
        Frame ab1 = find(drainFrames(ch), 0x3E);
        h.expect("#28 创造模式仍含 mayfly(0x04)", ab1 != null && (ab1.u8(0) & 0x04) != 0);
        h.expect("#28 创造模式仍含 instabuild(0x08)", ab1 != null && (ab1.u8(0) & 0x08) != 0);

        // ── 5. 旁观切回生存：abilities 必须收回 mayfly/flying ──────────────
        p.gameMode = 3;
        drainFrames(ch);
        invokeSendAbilitiesUpdate(p);
        ch.runPendingTasks();
        drainFrames(ch);
        p.gameMode = 0;
        p.allowFlight = false;      // ★ 上一步把 allowFlight 打开过，这里复位，否则是测试自身污染
        p.flying = false;
        invokeSendAbilitiesUpdate(p);
        ch.runPendingTasks();
        Frame ab0b = find(drainFrames(ch), 0x3E);
        h.expect("#28 旁观->生存后收回 mayfly/flying",
                ab0b != null && (ab0b.u8(0) & 0x06) == 0);

        // ── 6. 回归钉子：allowFlight=true 的生存玩家(如 /fly)仍应可飞 ──────
        p.gameMode = 0;
        p.allowFlight = true;
        drainFrames(ch);
        invokeSendAbilitiesUpdate(p);
        ch.runPendingTasks();
        Frame abFly = find(drainFrames(ch), 0x3E);
        h.expect("#28 allowFlight=true 的生存玩家仍含 mayfly(0x04)",
                abFly != null && (abFly.u8(0) & 0x04) != 0);
        h.expect("#28 生存玩家不得含 invulnerable(0x01)",
                abFly != null && (abFly.u8(0) & 0x01) == 0);
        h.expect("#28 生存玩家不得含 instabuild(0x08)",
                abFly != null && (abFly.u8(0) & 0x08) == 0);
        p.allowFlight = false;

        // ── 7. ★ 端到端：跑完整 sendLoginPlay，帧流里必须出现 0x3e(abilities) ──
        // 前述断言都是"直接调 sendAbilitiesUpdate"，抓不到"登录流程压根没调它"这个
        // 原始病根（#28 的第二处根因）。这里驱动真实登录序列，钉住登录必须自己发 abilities。
        //
        // ⚠ 注意：sendLoginPlay 之前的初始化流程会调 loadPlayerData()，把 this.gameMode
        // 覆盖为**存档里的** data.gameMode。所以要先把存档设成旁观(3)，否则测的是默认模式。
        p.gameMode = 3;
        p.data.gameMode = 3;
        p.data.spawnInitialized = true;      // 别再走"首次进服"分支重置模式
        p.allowFlight = false;
        p.flying = false;
        // ⚠ sendLoginPlay 会间接调 loadPlayerData()，它会**从磁盘重新 load** 覆盖
        // 内存里的 data 对象。因此必须先把存档写盘，否则改动会被丢弃。
        com.CharunCore.server.world.PlayerDataManager.save(p.uuid, p.data);
        drainFrames(ch);
        invokeSendLoginPlay(p, ch);
        ch.runPendingTasks();
        List<Frame> login = drainFrames(ch);
        Frame loginAb = find(login, 0x3E);
        h.expect("#28 ★ 完整登录流程必须发出 abilities(0x3e)", loginAb != null);
        if (loginAb != null) {
            int fl = loginAb.u8(0);
            h.expect("#28 ★ 登录时旁观者 abilities 即含 mayfly|flying —— 不重登也要能穿墙",
                    (fl & 0x06) == 0x06);
        }
        // 登录时也会广播 0x44（broadcastLoginPlayerInfo），旁观模式必须写 3
        h.expect("#28 ★ 登录流程的 player_info 广播 gamemode = 3（旁观）",
                lastPlayerInfoGameMode(login) == 3);

        h.report("#28 旁观模式穿墙");
        h.removePlayers();
    }

    // ── 辅助 ─────────────────────────────────────────────────────────────

    private static EmbeddedChannel installCtx(NetworkHandler p) {
        EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        try {
            Field f = NetworkHandler.class.getDeclaredField("ctx");
            f.setAccessible(true);
            f.set(p, ch.pipeline().firstContext());
        } catch (Exception e) {
            throw new RuntimeException("安装 EmbeddedChannel 失败", e);
        }
        return ch;
    }

    private static void invokeSendAbilitiesUpdate(NetworkHandler p) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("sendAbilitiesUpdate");
            m.setAccessible(true);
            m.invoke(p);
        } catch (Exception e) {
            throw new RuntimeException("调用 sendAbilitiesUpdate 失败", e);
        }
    }

    /** 反射驱动完整的登录包序列 {@code sendLoginPlay(ctx)}。 */
    private static void invokeSendLoginPlay(NetworkHandler p, EmbeddedChannel ch) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod(
                    "sendLoginPlay", ChannelHandlerContext.class);
            m.setAccessible(true);
            m.invoke(p, ch.pipeline().firstContext());
            ch.runPendingTasks();
        } catch (Exception e) {
            throw new RuntimeException("调用 sendLoginPlay 失败", e);
        }
    }

    /**
     * 直接驱动**生产代码** {@code broadcastLoginPlayerInfo()}（登录时的 0x44 广播）。
     *
     * <p>★ 不能在测试里复刻写入格式 —— 那样把 gamemode 改回写死的 1，测试依然通过，
     * 就是"假绿灯"。必须调真实方法。
     */
    private static void invokeBroadcastSelfPlayerInfo(NetworkHandler p, EmbeddedChannel ch) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("broadcastLoginPlayerInfo");
            m.setAccessible(true);
            m.invoke(p);
        } catch (Exception e) {
            throw new RuntimeException("调用 broadcastLoginPlayerInfo 失败", e);
        }
    }

    /**
     * 从 0x44 载荷里取出 gamemode。
     *
     * <p>布局: {@code actions(u8) count(varint) [uuid(16), name(str), props, gamemode(varint), listed(bool)]}。
     *
     * <p>★ 不用"从头逐字段推进"的写法 —— props 的 signature 变长字段极易算错偏移。
     * 这里改用 <b>从尾部反推</b>：载荷最后 1 字节是 {@code listed(bool)}，它前面就是
     * {@code gamemode(varint，值 0..3 恒为 1 字节)}。故 gamemode 位于
     * {@code payload[len-2]}。
     */
    private static int lastPlayerInfoGameMode(List<Frame> frames) {
        for (int i = frames.size() - 1; i >= 0; i--) {
            Frame f = frames.get(i);
            if (f.id() != 0x44) continue;
            byte[] b = f.payload();
            if (b.length < 2) return -999;
            return b[b.length - 2] & 0x7F;               // gamemode（0..3，单字节 VarInt）
        }
        return -999;
    }

    private static int readVarInt(byte[] b, int[] pos) {
        int value = 0, size = 0;
        while (true) {
            byte cur = b[pos[0]++];
            value |= (cur & 0x7F) << (size++ * 7);
            if (size > 5) throw new IllegalArgumentException("VarInt too big");
            if ((cur & 0x80) != 0x80) return value;
        }
    }

    // ── 帧捕获 ───────────────────────────────────────────────────────────

    private static final class Frame {
        private final int id;
        private final byte[] payload;
        Frame(int id, byte[] payload) { this.id = id; this.payload = payload; }
        int id() { return id; }
        byte[] payload() { return payload; }
        int u8(int i) { return i < payload.length ? payload[i] & 0xFF : -1; }
    }

    /**
     * 从 EmbeddedChannel 抽出全部 ByteBuf 并解成 (包ID, 载荷)。
     *
     * <p>★ 修复点：帧格式是 {@code VarInt(长度) + VarInt(包ID) + 载荷}，必须先跳过
     * <b>长度前缀</b>再读包 ID。首版直接拿第一个 VarInt 当包 ID，实际读到的是长度，
     * 于是所有断言都取不到帧（表现为主张 0x3e/0x44 的帧全为 null）。
     */
    private static List<Frame> drainFrames(EmbeddedChannel ch) {
        List<Frame> out = new ArrayList<>();
        Object msg;
        while ((msg = ch.readOutbound()) != null) {
            if (!(msg instanceof io.netty.buffer.ByteBuf buf)) continue;
            try {
                byte[] all = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), all);
                int[] pos = {0};
                readVarInt(all, pos);                    // 长度前缀（此处不需要其值）
                int id = readVarInt(all, pos);           // 包 ID
                byte[] payload = new byte[all.length - pos[0]];
                System.arraycopy(all, pos[0], payload, 0, payload.length);
                out.add(new Frame(id, payload));
            } finally {
                buf.release();
            }
        }
        return out;
    }

    private static Frame find(List<Frame> frames, int id) {
        for (int i = frames.size() - 1; i >= 0; i--) if (frames.get(i).id() == id) return frames.get(i);
        return null;
    }
}
