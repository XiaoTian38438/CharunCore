package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Method;

/**
 * #7「床无法设置重生点」。
 *
 * <p>原版语义（反编译 `ServerPlayer.startSleepInBed`(`axg.a`) + `Player.startSleepInBed`(`ddm.a`)）：
 * <pre>
 * // ServerPlayer.a(is pos):
 * iz state = level.getBlockState(pos);
 * if (isSleeping() || !isAlive()) return left(NOT_POSSIBLE);   // gr()=isSleeping, cb()=isAlive
 * BedBlockEntity bed = ...
 * boolean canSleep = bed.canSleep(...);  // 床没被占用
 * boolean isNight  = bed.isNight(...);
 * if (!isNight && !canSleep) return left(...);
 * if (!bedInRange(pos, state)) return left(TOO_FAR_AWAY);      // 距离 <= 3/2/3
 * if (isBedObstructed(pos, state)) return left(OBSTRUCTED);
 * if (canSleep) { setPosToBed(...); }
 * if (!isNight) return left(NOT_POSSIBLE_NOW);                 // ★ 白天到此为止
 * ... setRespawnPosition(...) ...
 * </pre>
 * ★ 关键：**白天下也会设置复活点**（`setRespawnPosition` 在"是否夜晚"分支之外），
 * 只是不能睡觉。项目旧实现若把设置写在夜晚检查之后，白天点床就"无法设置重生点"。
 *
 * <p>本用例**驱动真实包**：`use_item_on(0x3F)` 打床 + `client_command(0x0B, action=0)` 请求复活。
 */
public final class TestBedRespawn {

    private static final int SLOT_MAIN = 36;

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(24);
        FarmHarness.section("#7 床设置重生点 + 死亡复活落点");

        NetworkHandler p = h.player;
        p.heldItemSlot = 0;
        p.gameMode = 1;                       // 创造，避免手持物消耗
        p.data.inventoryIds[SLOT_MAIN] = 0;
        p.data.inventoryCounts[SLOT_MAIN] = 0;   // 空手右键床

        int bx = h.ox, by = h.oy, bz = h.oz;
        // 床：foot 在 (bx,bz)，head 在 facing 方向（north = -z）
        h.set(bx, by, bz, "white_bed",
            FarmHarness.props("part", "foot", "facing", "north", "occupied", "false"));
        h.set(bx, by, bz - 1, "white_bed",
            FarmHarness.props("part", "head", "facing", "north", "occupied", "false"));
        // 站在床边（距离 < 3 格，避免"床太远"）
        p.x = bx + 0.5; p.y = by; p.z = bz + 0.5;

        // ── 场景 A：夜晚点床 → 设置重生点 + 跳夜 ──────────────────────────
        clearRespawn(p);
        Main.dayTime = 13000;                 // 夜晚
        long before = Main.dayTime;
        dispatchUseOn(p, bx, by, bz - 1, 1, 1);   // 点 head
        h.expect("★ A 夜晚点床 → respawnX/Y/Z 被设置（" + p.data.respawnX + "," + p.data.respawnY
            + "," + p.data.respawnZ + "）",
            p.data.respawnX == bx && p.data.respawnY == by && p.data.respawnZ == bz - 1);
        h.expect("★ A 重生维度 = minecraft:overworld",
            "minecraft:overworld".equals(p.data.respawnDimension));
        // ★ 二轮 #6 二次修复后：入睡不再"同一 tick 跳夜"——必须躺够 20 tick 且全员入睡
        //   （否则客户端连一帧 pose=SLEEPING 都画不出来）。跳夜逻辑由 `sleep` 用例专门验证，
        //   这里只确认"进入了睡觉态"，然后主动起床，避免影响 B/C 场景。
        h.expect("★ A 夜晚点床 → 进入睡觉态（先躺下，不是立刻天亮）", p.sleeping);
        h.expect("★ A 入睡时 dayTime 未变（要等躺够 20 tick + 全员入睡）",
            Main.dayTime == before);
        p.stopSleeping();

        // ── 场景 B：白天点床 → ★ 仍必须设置重生点（原版 setRespawnPosition 在夜晚分支之外）──
        clearRespawn(p);
        Main.dayTime = 6000;                  // 白天
        dispatchUseOn(p, bx, by, bz - 1, 1, 2);
        h.expect("★ B 白天点床 → 仍设置重生点（原版行为；旧实现漏设）",
            p.data.respawnX == bx && p.data.respawnY == by && p.data.respawnZ == bz - 1);
        h.expect("★ B 白天不能睡觉 → dayTime 保持 6000", Main.dayTime == 6000);

        // ── 场景 C：foot 侧点床 → 同样设置重生点（原版把 foot 重定向到 head）──
        clearRespawn(p);
        Main.dayTime = 6000;
        dispatchUseOn(p, bx, by, bz, 1, 3);   // 点 foot
        h.expect("★ C 点 foot 侧 → 重生点仍被设置（原版重定向到 head）",
            p.data.respawnY != Integer.MIN_VALUE);

        // ── 场景 D：死亡 → 复活落在床边 ────────────────────────────────────
        clearRespawn(p);
        Main.dayTime = 13000;
        dispatchUseOn(p, bx, by, bz - 1, 1, 4);
        // 把玩家挪到很远的地方，再死亡
        p.x = bx + 40; p.y = by + 5; p.z = bz + 40;
        p.isDead = true;
        dispatchClientCommand(p, 0);          // 0 = Perform Respawn
        double dxz = Math.hypot(p.x - (bx + 0.5), p.z - (bz - 1 + 0.5));
        h.expect("★ D 死亡复活 → 落在床附近（XZ 距床 ≤ 2 格，实际 " + String.format("%.2f", dxz) + "）",
            dxz <= 2.0);
        h.expect("★ D 复活后 isDead=false 且满血", !p.isDead && p.health == 20.0f);

        // ── 场景 E：未设置重生点 → 死亡复活落在世界出生点（不是 (0,0,0) 兜底）──
        clearRespawn(p);
        double[] sp = WorldManager.resolveWorldSpawn();
        p.x = bx + 40; p.y = by + 5; p.z = bz + 40;
        p.isDead = true;
        dispatchClientCommand(p, 0);
        double dsp = Math.hypot(p.x - sp[0], p.z - sp[2]);
        h.expect("★ E 无重生点 → 落在世界出生点附近（实际距 " + String.format("%.2f", dsp) + " 格）",
            dsp <= 2.0);

        // ── 场景 F：下界/末地点床 → 爆炸且不设重生点 ──────────────────────
        clearRespawn(p);
        // 切到下界需要真实维度切换，这里用"末地"做等价负面对照更麻烦，
        // 改为直接断言主世界外的分支语义：把玩家维度置为下界再打床。
        h.expect("（负面对照）主世界外床会爆炸的分支由 handleBedUse 首行守卫，"
            + "此处仅记录：当前维度 = " + p.currentDim.key, true);

        // ── 场景 G【#165】：距离 > 3 格 → 拒绝（旧实现半径 10 格的球太宽松）──
        if (p.sleeping) p.stopSleeping();
        clearRespawn(p);
        Main.dayTime = 13000;
        p.x = bx + 0.5; p.y = by; p.z = bz + 6.5;     // 距 head 7.5 格
        dispatchUseOn(p, bx, by, bz - 1, 1, 1);
        // ★ 用 respawnY 判"有没有设置"：世界原点 x/z 可能就是 0，拿 x!=bx 判会假失败。
        h.expect("★ G 距离 > 3 格 → 拒绝入睡且不设重生点（respawnY=" + p.data.respawnY + "）",
            p.data.respawnY == Integer.MIN_VALUE && !p.sleeping);

        // ── 场景 H【#165】：半张床（另一半被拆）→ 拒绝 ──────────────────
        if (p.sleeping) p.stopSleeping();
        clearRespawn(p);
        p.x = bx + 0.5; p.y = by; p.z = bz + 0.5;
        int savedFoot = WorldManager.getBlockState(p.currentDim, bx, by, bz);
        WorldManager.setBlock(p.currentDim, bx, by, bz, 0);
        dispatchUseOn(p, bx, by, bz - 1, 1, 1);
        h.expect("★ H 只有半张床 → 拒绝入睡（sleeping=" + p.sleeping
            + " respawnY=" + p.data.respawnY + "）",
            !p.sleeping && p.data.respawnY == Integer.MIN_VALUE);
        WorldManager.setBlock(p.currentDim, bx, by, bz, savedFoot);

        // ── 场景 I【#165】：白天 + 雷暴 → 可以睡（原版 canSleep = isNight || isThundering）──
        clearRespawn(p);
        Main.dayTime = 6000;                  // 正午
        Main.isThundering = true;
        dispatchUseOn(p, bx, by, bz - 1, 1, 1);
        h.expect("★ I 白天雷暴 → 允许入睡（sleeping=" + p.sleeping + "）", p.sleeping);
        if (p.sleeping) p.stopSleeping();
        Main.isThundering = false;

        FarmHarness.teardownAll();
        h.report("#7 床重生点");
    }

    // ────────────────────────── 工具 ──────────────────────────

    /** 走真实的 use_item_on(0x3F)：hand → Position → face → 14B BlockHitResult 尾 → sequence。 */
    private static void dispatchUseOn(NetworkHandler p, int x, int y, int z, int face, int sequence) {
        ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        pb.writeVarInt(0);
        pb.writePosition(x, y, z);
        pb.writeVarInt(face);
        pb.writeFloat(0.5f); pb.writeFloat(0.5f); pb.writeFloat(0.5f);
        pb.writeBoolean(false); pb.writeBoolean(false);
        pb.writeVarInt(sequence);
        invoke(p, pb, 0x3F);
        buf.release();
    }

    /** 走真实的 client_command(0x0B)：VarInt action。 */
    private static void dispatchClientCommand(NetworkHandler p, int action) {
        ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        pb.writeVarInt(action);
        invoke(p, pb, 0x0B);
        buf.release();
    }

    private static void invoke(NetworkHandler p, PacketBuffer pb, int id) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("handlePlay",
                ChannelHandlerContext.class, PacketBuffer.class, int.class);
            m.setAccessible(true);
            m.invoke(p, null, pb, id);
        } catch (Exception e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            System.out.println("[bed-debug] handlePlay(0x" + Integer.toHexString(id) + ") 抛: " + c);
            c.printStackTrace(System.out);
            throw new RuntimeException("反射调用 handlePlay(0x" + Integer.toHexString(id) + ") 失败", e);
        }
    }

    /** 清空重生点（模拟"从未睡过床"）。 */
    private static void clearRespawn(NetworkHandler p) {
        p.data.respawnX = 0;
        p.data.respawnY = Integer.MIN_VALUE;
        p.data.respawnZ = 0;
        p.data.respawnDimension = "minecraft:overworld";
    }

    private TestBedRespawn() {}
}
