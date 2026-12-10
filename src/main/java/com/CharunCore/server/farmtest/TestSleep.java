package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.entity.MobEntity;

import io.netty.channel.embedded.EmbeddedChannel;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * #6：睡觉机制完全不像原版。
 *
 * <h2>原版语义（反编译 {@code BedBlock.useWithoutItem} + {@code ServerPlayer.startSleeping}
 * / {@code stopSleeping} + {@code ServerLevel} 的 SleepStatus）</h2>
 * <ol>
 *   <li>右键床：非自然维度（下界/末地）→ 移除**两格**床并爆炸；主世界 → 先设重生点；</li>
 *   <li>夜间 + 附近无敌对生物 → {@code startSleeping}：pose=SLEEPING、位置对齐床头、
 *       床 {@code occupied=true}；<b>不是立刻跳时间</b>；</li>
 *   <li>所有非旁观玩家都睡着（默认 playersSleepingPercentage=100）才跳夜；</li>
 *   <li>跳夜后全体起床、床 occupied=false、清失眠计时、停雨；</li>
 *   <li>睡着期间：天亮 / 床被破坏 / 附近出现敌对生物 / 受到伤害 → 唤醒。</li>
 * </ol>
 *
 * <h2>本用例断言</h2>
 * 用反射直接驱动 {@code handleBedUse} / {@code tickSleeping}（它们是无头可测的纯逻辑，
 * 真实包路径只是把它们接起来），覆盖上面 5 条。
 *
 * <p>红测：把 {@code startSleeping} 改回"立即跳时间" → 断言 2/3/4 打挂；
 * 去掉 {@code damagePlayer} 里的 {@code stopSleeping} → 断言 8 打挂。
 */
public final class TestSleep {

    private static final String BED = "red_bed";

    public static void run() {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#6 睡觉机制（原版 BedBlock.useWithoutItem + SleepStatus）");

        long savedDayTime = Main.dayTime;
        // 脚在 (bx,by,bz)，头在 (bx,by,bz+1)（facing=south）
        int bx = 8, by = 201, bz = 8;
        placeBed(h.dim, bx, by, bz);
        NetworkHandler p = h.player();
        p.gameMode = 0;
        // ★ FarmHarness 的假玩家默认站在 harness 原点 (0,200,0)，离床 12 格 —— 会被
        //   "床太远"（>10 格）拦掉。先挪到床边。
        p.x = bx + 0.5;
        p.y = by;
        p.z = bz + 0.5;

        // ── ① 双人场景：只有一人入睡时**不**跳夜 ──────────────────
        //   ★ 单人游戏里"一躺下天就亮"是原版行为（SleepStatus 满足 100%），
        //   所以"必须等全员入睡"这条只能在双人场景验证。
        NetworkHandler p2 = h.addPlayer(bx + 4.5, by, bz + 0.5);
        p2.gameMode = 0;
        placeBed(h.dim, bx + 4, by, bz);

        Main.dayTime = 13000;
        p.yaw = 45f;                                  // ★ 故意设成"歪的"，验证入睡时会被对齐
        EmbeddedChannel ch = installCtx(p);           // 拦截发给本人的包
        bedUse(p, bx, by, bz + 1);                    // p1 点床头那一格
        h.expect("★ 夜间右键床进入睡觉态", p.sleeping);
        // ★★ 关键：客户端"躺下"不仅看 pose=SLEEPING(2)，LivingEntity.isSleeping() 读的是
        //   元数据 index 14 (SLEEPING_POS_ID, type 11 = OPTIONAL_BLOCK_POS)！
        //   缺失 index 14 ⇒ 客户端 LocalPlayer.updatePlayerPose() 每 tick 把 pose 翻回 STANDING。
        int[] meta = readLastSleepMeta(ch);
        h.expect("★ 本人收到 pose=SLEEPING(2) 元数据", meta[0] == 2);
        h.expect("★ 本人收到 SLEEPING_POS_ID(index 14, type 11) = 床头(" + bx + "," + by + "," + (bz + 1) + ")",
            meta[1] == 1 && meta[2] == 1 && meta[3] == bx && meta[4] == by && meta[5] == bz + 1);
        // ★ 客户端"躺着是歪的"：渲染朝向来自床的 facing，读不到就退回 yaw。
        //   placeBed 用的是 facing=south → yaw 必须被对齐到 0（原先是 45，故意歪着）。
        h.expect("★ 入睡时 yaw 对齐床朝向（facing=south → yaw=0，实测 " + p.yaw + "）",
            Math.abs(p.yaw) < 1e-3f);
        h.expect("★ 床头 occupied=true", "true".equals(prop(h.dim, bx, by, bz + 1, "occupied")));
        // ★【#195】原版把**两半**都设 occupied；只设一半客户端会画出半张空床。
        h.expect("★ 床脚 occupied 也必须是 true（实测 "
                + prop(h.dim, bx, by, bz, "occupied") + "）",
            "true".equals(prop(h.dim, bx, by, bz, "occupied")));
        // ── 睡眠期间不重发 SLEEPING_POS_ID（防客户端周期调用 setPosToBed 上下抽动）──
        while (ch.readOutbound() != null) {}
        for (int i = 0; i < 40; i++) tickSleeping(p);
        int[] midMeta = readLastSleepMeta(ch);
        h.expect("★ 躺下 40 刻内不再重发 SLEEPING_POS_ID（不触发客户端 setPosToBed 上下抽动）且仍在睡",
            midMeta[1] == 0 && midMeta[0] == -1 && p.sleeping);
        h.expect("★ 玩家位置对齐床头（y+0.6875）", Math.abs(p.y - (by + 0.6875)) < 1e-6);
        h.expect("★ 入睡同时写入重生点", p.data.respawnX == bx && p.data.respawnY == by);
        h.expect("★ 双人时只有一人入睡**不**跳夜（dayTime 仍 13000）", Main.dayTime == 13000);

        // ── ② 第二人也入睡 → 跳夜 + 全体起床 ───────────────────────
        bedUse(p2, bx + 4, by, bz + 1);
        h.expect("★ 两人都躺下", p.sleeping && p2.sleeping);
        // ★★ 但**不能立刻天亮**：要真的躺够 MIN_SLEEP_TICKS(20)，否则客户端连一帧
        //   pose=SLEEPING 都渲染不出来 —— 这正是"点一下床就天亮"的实机观感来源。
        h.expect("★ 刚躺下时**不**跳夜（要先躺下）", Main.dayTime == 13000);
        // ★ 两人必须**同步** tick，否则 p2 少一刻、永远差 1（第一版就踩了这个）
        tickSleeping(p); tickSleeping(p2);
        h.expect("★ 只躺 1 tick 仍不跳夜", Main.dayTime == 13000);
        // ★★★【#100】原版判据是 `sleepCounter >= 100`（`ddm.gP()` 字节码 `bipush 100`），
        //   不是 60。这里逐段推进，把"99 不够 / 100 才够"钉死。
        for (int i = 0; i < 97; i++) { tickSleeping(p); tickSleeping(p2); }   // 累计 98
        h.expect("★ 躺 98 tick 仍**不**跳夜（原版要 100）", Main.dayTime == 13000);
        tickSleeping(p); tickSleeping(p2);                                    // 99
        h.expect("★ 躺 99 tick 仍**不**跳夜（差 1 刻）", Main.dayTime == 13000);
        tickSleeping(p); tickSleeping(p2);                                    // 100
        h.expect("★ 躺满 100 tick(5s) → 跳夜（黎明）", Main.dayTime == 0);
        h.expect("★ 跳夜后两人都自动起床", !p.sleeping && !p2.sleeping);
        int[] wakeMeta = readLastSleepMeta(ch);
        h.expect("★ 起床后同步 pose=0 且清空 SLEEPING_POS_ID(present=false)",
            wakeMeta[0] == 0 && wakeMeta[1] == 1 && wakeMeta[2] == 0);
        h.expect("★ 跳夜后床 occupied=false",
            "false".equals(prop(h.dim, bx, by, bz + 1, "occupied")));

        // ── ③ 白天右键床脚 → 只设重生点，不入睡（且归一化到床头）─────
        Main.dayTime = 6000;
        p.data.respawnY = Integer.MIN_VALUE;
        bedUse(p, bx, by, bz);                        // 点"脚"那一格
        h.expect("★ 白天右键床不进入睡觉态", !p.sleeping);
        h.expect("★ 白天右键仍设重生点，且坐标归一化到床头",
            p.data.respawnX == bx && p.data.respawnY == by && p.data.respawnZ == bz + 1);

        // ── ④ 附近有敌对生物 → 不能睡 ───────────────────────────────
        Main.dayTime = 13000;
        MobEntity zombie = h.spawnMob("zombie", bx + 2, by, bz + 2);
        h.expect("★ 僵尸可生成（场景有效）", zombie != null);
        bedUse(p, bx, by, bz);
        h.expect("★ 附近有敌对生物时无法入睡", !p.sleeping);

        // ── ④b 睡着**之后**怪物靠近 → 原版**不会**被叫醒（只在入睡那一刻查）──
        //   `ServerPlayer.tick()` 的字节码里没有任何 getEntities/AABB 查询，
        //   所以旧实现"每 100 tick 复查怪物"是非原版行为（夜里刷只僵尸就把人弹出床）。
        if (zombie != null) { zombie.x += 1000; zombie.z += 1000; }   // ① 先挪远，才能入睡
        bedUse(p, bx, by, bz);
        if (p.sleeping) {
            if (zombie != null) { zombie.x = bx + 2; zombie.z = bz + 2; }   // ② 睡下后才靠近
            for (int i = 0; i < 120; i++) tickSleeping(p);
            h.expect("★ 睡着后怪物靠近仍继续睡（原版只在入睡那一刻查）", p.sleeping);
            p.stopSleeping();
        } else {
            h.expect("★ 睡着后怪物靠近仍继续睡（前置：本次未入睡，无法验证）", false);
        }
        if (zombie != null) { zombie.x += 1000; zombie.z += 1000; }

        // ── ⑤ 睡着后受伤 → 立刻起床 ─────────────────────────────────
        if (zombie != null) { zombie.x += 1000; zombie.z += 1000; }   // 挪远，避免干扰
        bedUse(p, bx, by, bz);
        h.expect("★ 清场后可以入睡", p.sleeping);
        p.damagePlayer(1.0f, "generic");
        h.expect("★ 睡着时受伤立刻起床（LivingEntity.hurt → stopSleeping）", !p.sleeping);

        // ── ⑥ 睡着后床被破坏 → 唤醒 ─────────────────────────────────
        Main.dayTime = 13000;
        bedUse(p, bx, by, bz);
        h.expect("★ 再次入睡（用于测床被破坏）", p.sleeping);
        // 破坏**床头**（sleepingPos 记的是床头，破坏脚那一格不算"床没了"）
        WorldManager.setBlock(h.dim, bx, by, bz + 1, 0);
        tickSleeping(p);
        h.expect("★ 床头被破坏后自动唤醒", !p.sleeping);

        // ── ⑦ 非自然维度右键床 → 两格都移除 ────────────────────────
        FarmHarness.teardownAll();
        FarmHarness hn = new FarmHarness(DimensionType.THE_NETHER, 0, 100, 0);
        placeBed(hn.dim, 8, 101, 8);
        NetworkHandler pn = hn.player();
        pn.x = 8.5; pn.y = 101; pn.z = 8.5;
        bedUse(pn, 8, 101, 8);
        h.expect("★ 下界右键床：床脚被移除", !isBed(hn.dim, 8, 101, 8));
        h.expect("★ 下界右键床：床头也被移除（原版移除两格）", !isBed(hn.dim, 8, 101, 9));

        Main.dayTime = savedDayTime;
        h.report("#6 睡觉机制");
    }

    // ── 驱动私有逻辑（反射）────────────────────────────────────────────

    private static Method bedUseM, tickM;

    private static void bedUse(NetworkHandler p, int x, int y, int z) {
        try {
            if (bedUseM == null) {
                bedUseM = NetworkHandler.class.getDeclaredMethod(
                    "handleBedUse", int.class, int.class, int.class);
                bedUseM.setAccessible(true);
            }
            bedUseM.invoke(p, x, y, z);
        } catch (Exception e) {
            throw new RuntimeException("handleBedUse 反射失败: " + e, e);
        }
    }

    private static void tickSleeping(NetworkHandler p) {
        try {
            if (tickM == null) {
                tickM = NetworkHandler.class.getDeclaredMethod("tickSleeping");
                tickM.setAccessible(true);
            }
            tickM.invoke(p);
        } catch (Exception e) {
            throw new RuntimeException("tickSleeping 反射失败: " + e, e);
        }
    }

    // ── 包拦截（验证"本人收到躺下"）────────────────────────────────────

    private static EmbeddedChannel installCtx(NetworkHandler p) {
        EmbeddedChannel ch = new EmbeddedChannel(new io.netty.channel.ChannelInboundHandlerAdapter());
        try {
            Field f = NetworkHandler.class.getDeclaredField("ctx");
            f.setAccessible(true);
            f.set(p, ch.pipeline().firstContext());
        } catch (Exception e) {
            throw new RuntimeException("安装 EmbeddedChannel 失败", e);
        }
        return ch;
    }

    /**
     * 从 outbound 帧里解出最后一条 0x61 的 pose 与 SLEEPING_POS_ID。
     * @return {@code {pose, hasSleepPosField(0/1), present(0/1), x, y, z}}
     */
    private static int[] readLastSleepMeta(EmbeddedChannel ch) {
        int pose = -1, hasSleepPos = 0, present = 0, sx = 0, sy = 0, sz = 0;
        Object msg;
        while ((msg = ch.readOutbound()) != null) {
            if (!(msg instanceof io.netty.buffer.ByteBuf buf)) continue;
            try {
                byte[] all = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), all);
                int[] pos = {0};
                readVarInt(all, pos);                 // 长度前缀
                if (readVarInt(all, pos) != 0x61) continue;
                readVarInt(all, pos);                 // eid
                while (pos[0] < all.length) {
                    int idx = all[pos[0]++] & 0xFF;
                    if (idx == 0xFF) break;
                    int type = readVarInt(all, pos);
                    if (idx == 6 && type == 20) {
                        pose = readVarInt(all, pos);
                    } else if (idx == 14 && type == 11) {
                        hasSleepPos = 1;
                        present = (all[pos[0]++] != 0) ? 1 : 0;
                        if (present == 1 && pos[0] + 8 <= all.length) {
                            long packed = 0;
                            for (int b = 0; b < 8; b++) packed = (packed << 8) | (all[pos[0]++] & 0xFFL);
                            sx = (int) (packed >> 38);
                            sz = (int) (packed << 26 >> 38);
                            sy = (int) (packed << 52 >> 52);
                        }
                    } else if (type == 0) {
                        pos[0] += 1;                  // byte 型：1 字节值
                    } else if (type == 20 || type == 1) {
                        readVarInt(all, pos);
                    } else {
                        break;
                    }
                }
            } catch (Throwable ignored) {
                // 非 0x61 或解析失败：忽略该帧
            } finally {
                buf.release();
            }
        }
        return new int[]{pose, hasSleepPos, present, sx, sy, sz};
    }

    private static int readPoseFromMetadata(EmbeddedChannel ch) {
        return readLastSleepMeta(ch)[0];
    }

    private static int readVarInt(byte[] a, int[] pos) {
        int value = 0, shift = 0;
        while (pos[0] < a.length) {
            byte b = a[pos[0]++];
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return value;
            shift += 7;
            if (shift > 35) return value;
        }
        return value;
    }

    // ── 场景 ────────────────────────────────────────────────────────────

    /** 脚 (x,y,z) + 头 (x,y,z+1)，facing=south、occupied=false。 */
    private static void placeBed(DimensionType dim, int x, int y, int z) {
        WorldManager.setBlock(dim, x, y - 1, z, BlockStateHelper.getDefault("stone"));
        WorldManager.setBlock(dim, x, y - 1, z + 1, BlockStateHelper.getDefault("stone"));
        WorldManager.setBlock(dim, x, y, z, bedState("foot"));
        WorldManager.setBlock(dim, x, y, z + 1, bedState("head"));
    }

    private static int bedState(String part) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("facing", "south");
        m.put("occupied", "false");
        m.put("part", part);
        return BlockStateHelper.getState(BED, m);
    }

    private static boolean isBed(DimensionType dim, int x, int y, int z) {
        String n = BlockStateHelper.getName(WorldManager.getBlockState(dim, x, y, z));
        return n != null && n.endsWith("_bed");
    }

    private static String prop(DimensionType dim, int x, int y, int z, String key) {
        return BlockStateHelper.getProp(WorldManager.getBlockState(dim, x, y, z), key);
    }

    private TestSleep() {}
}
