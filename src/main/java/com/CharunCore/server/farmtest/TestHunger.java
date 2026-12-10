package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * #18：玩家不掉饱食度。
 *
 * <h2>根因（反编译坐实，非推测）</h2>
 * 1.21 起 {@code ServerboundPlayerCommandPacket.Action} 枚举**被重排**：旧版前两项
 * {@code PRESS_SHIFT_KEY}/{@code RELEASE_SHIFT_KEY} 已被删除（下蹲改由
 * {@code player_input}(0x2a) 的 shift 位上报表），后面各项整体前移。
 * 用 cfr 反编译 {@code ServerboundPlayerCommandPacket$Action}（混淆名 {@code ajj$a}）确认
 * 只有 7 个常量，声明序即协议值：
 * <pre>
 *   0=STOP_SLEEPING  1=START_SPRINTING  2=STOP_SPRINTING
 *   3=START_RIDING_JUMP  4=STOP_RIDING_JUMP  5=OPEN_INVENTORY  6=START_FALL_FLYING
 * </pre>
 * 而旧代码按**旧版编号**判断：{@code 3}→开始疾跑、{@code 4}→停止疾跑、
 * {@code 0}→开始潜行（还会下马）、{@code 1}→停止潜行。
 * 于是客户端"开始疾跑"发来的 {@code action=1} 被当成**停止潜行**，
 * 而 {@code 3}/{@code 4} 实际是骑乘跳跃 —— <b>{@code sprinting} 永远为 false</b>。
 * 后果：疾跑疲劳(0.1/格)从不结算，只剩步行(0.01/格)，5 点饱和度要走上千格才掉 1 格食物，
 * 玩家实测感受就是"不掉饱食度"；连带疾跑击退(0.8 vs 0.4)与疾跑暴击判定一起失效。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 走**真实 0x29 包分发**：action=1 置 sprinting、action=2 清 sprinting；</li>
 *   <li>★ action=3/4（骑乘跳跃）**不得**改动 sprinting（旧映射正是错在这里）；</li>
 *   <li>★ action=1 不得把正在潜行的玩家踢出潜行态（旧映射的第二个副作用）；</li>
 *   <li>★ action=6（START_FALL_FLYING）仍能开始滑翔（switch 重写未破坏原分支）；</li>
 *   <li>★ 疾跑疲劳是步行的 10 倍（实测两者每 tick 累积量）；</li>
 *   <li>★ 端到端：同一条"走 0.2 格/tick"的轨迹，开着疾跑时食物条真的会掉，
 *       而旧实现（sprinting 恒 false）在同样刻数内一点都不掉。</li>
 * </ol>
 * 红测：把 0x29 的 switch 还原成旧编号（1→stop sneak / 3→start sprint）→ 断言 1~3 与两条端到端断言全部打挂。
 */
public final class TestHunger {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(20, 10, "stone");
        FarmHarness.section("#18 玩家掉饱食度（疾跑疲劳）");
        boolean savedTickPlayer = FarmHarness.TICK_PLAYER;
        FarmHarness.TICK_PLAYER = true;

        NetworkHandler p = h.player;
        p.gameMode = 0;
        p.isDead = false;
        p.health = 20f;
        p.onGround = true;
        p.isSneaking = false;
        p.sprinting = false;

        // ── 1. 真实 0x29 分发：sprint 开/关 ────────────────────────────────
        p.sprinting = false;
        dispatchPlayerCommand(p, 1);                      // START_SPRINTING
        h.expect("★ action=1(START_SPRINTING) 让 sprinting=true", p.sprinting);
        dispatchPlayerCommand(p, 2);                      // STOP_SPRINTING
        h.expect("★ action=2(STOP_SPRINTING) 让 sprinting=false", !p.sprinting);

        // ── 2. 骑乘跳跃(3/4) 不得改动 sprinting ───────────────────────────
        p.sprinting = false;
        dispatchPlayerCommand(p, 3);
        boolean afterJumpStart = p.sprinting;
        dispatchPlayerCommand(p, 4);
        h.expect("★ action=3(START_RIDING_JUMP) 不改动 sprinting（旧映射在此误置 true）",
            !afterJumpStart);
        h.expect("★ action=4(STOP_RIDING_JUMP) 不改动 sprinting", !p.sprinting);

        // ── 3. action=1 不得踢出潜行态 ────────────────────────────────────
        p.isSneaking = true;
        dispatchPlayerCommand(p, 1);
        h.expect("★ action=1 不会把潜行中的玩家踢出潜行（旧映射在此 setSneaking(false)）",
            p.isSneaking);
        p.isSneaking = false;
        p.sprinting = false;

        // ── 4. action=6 仍能开始滑翔（switch 重写未破坏） ─────────────────
        clearArmor(p);
        p.data.inventoryIds[6] = BlockManager.getItemIdByName("elytra");
        p.data.inventoryCounts[6] = 1;
        p.onGround = false;
        dispatchPlayerCommand(p, 6);
        h.expect("★ action=6(START_FALL_FLYING) 仍能开始滑翔（穿鞘翅 + 不在落地态）",
            readFallFlying(p));
        writeFallFlying(p, false);
        p.onGround = true;
        clearArmor(p);

        // ── 5. 疾跑疲劳 = 步行的 10 倍 ────────────────────────────────────
        float walkExh = measureExhaustionPerTick(h, p, false);
        float sprintExh = measureExhaustionPerTick(h, p, true);
        h.note(String.format("  每 tick 疲劳: 步行=%.5f  疾跑=%.5f  比值=%.1f",
            walkExh, sprintExh, walkExh > 0 ? sprintExh / walkExh : 0));
        h.expect("★ 步行产生疲劳（>0）", walkExh > 0f);
        h.expect("★ 疾跑疲劳是步行的 10 倍（原版 0.1/格 vs 0.01/格）",
            Math.abs(sprintExh / walkExh - 10f) < 0.01f);

        // ── 6. 端到端：同轨迹下"开疾跑"食物条真的会掉 ──────────────────────
        // 5 点饱和度 × 4 疲劳/点 = 20 疲劳才把饱和度清零，再多 4 点才轮到扣食物。
        // 疾跑 0.2 格/tick → 0.02 疲劳/tick → 1400 tick ≈ 28 疲劳 → 食物应降 2。
        // （取 1200 会正好压在 24.0 的浮点边界上：0.02f 累加 1200 次只有 23.9999…，
        //   折算 5 次就停住 —— 这不是被测代码的问题，是浮点累加，故放宽到 1400。）
        int dropTicks = 1400;
        int sprintFood = foodAfterWalking(h, p, true, dropTicks);
        int walkFood = foodAfterWalking(h, p, false, dropTicks);
        h.note("  同走 " + dropTicks + " tick(0.2 格/tick): 疾跑后 food=" + sprintFood
            + "  步行后 food=" + walkFood);
        h.expect("★ 端到端：疾跑 " + dropTicks + " tick 后食物条确实下降（<20）", sprintFood < 20);
        h.expect("★ 端到端：步行同样刻数几乎不消耗（>=" + (sprintFood + 1) + "，"
            + "即疾跑消耗显著更大）", walkFood > sprintFood);

        FarmHarness.TICK_PLAYER = savedTickPlayer;
        FarmHarness.teardownAll();
        h.report("#18 玩家掉饱食度");
    }

    // ────────────────────────── 工具 ──────────────────────────

    /**
     * 沿一条"每 tick 水平移动 0.2 格 + onGround"的固定轨迹驱动 {@code tickSurvival}，
     * 返回单 tick 累积的疲劳（取前若干 tick 的均值，避开 4 点折算的台阶）。
     */
    private static float measureExhaustionPerTick(FarmHarness h, NetworkHandler p, boolean sprint) {
        resetFood(p);
        p.sprinting = false;
        dispatchPlayerCommand(p, sprint ? 1 : 2);   // ★ 经真实 0x29 包设置疾跑态
        p.onGround = true;
        p.x = 0.5; p.y = 201; p.z = 0.5;
        p.lastX = p.x; p.lastZ = p.z;
        p.tickSurvival();                       // 第一 tick 对齐 lastX/lastZ
        p.data.exhaustion = 0f;
        int n = 50;
        for (int i = 0; i < n; i++) {
            p.x += 0.2;
            p.onGround = true;
            p.tickSurvival();
        }
        return p.data.exhaustion / n;
    }

    /** 沿同轨迹走 {@code ticks} 刻，返回结束时的食物值（初始 20 / 饱和 5）。 */
    private static int foodAfterWalking(FarmHarness h, NetworkHandler p, boolean sprint, int ticks) {
        resetFood(p);
        p.sprinting = false;
        dispatchPlayerCommand(p, sprint ? 1 : 2);   // ★ 经真实 0x29 包设置疾跑态
        p.onGround = true;
        p.x = 0.5; p.y = 201; p.z = 0.5;
        p.lastX = p.x; p.lastZ = p.z;
        for (int i = 0; i < ticks; i++) {
            p.x += 0.2;
            p.onGround = true;
            p.tickSurvival();
            if (p.isDead) break;
        }
        return p.data.food;
    }

    private static void resetFood(NetworkHandler p) {
        p.data.food = 20;
        p.data.saturation = 5f;
        p.data.exhaustion = 0f;
        p.health = 20f;
        p.isDead = false;
        p.gameMode = 0;
    }

    private static void clearArmor(NetworkHandler p) {
        for (int s = 5; s <= 8; s++) {
            p.data.inventoryIds[s] = 0;
            p.data.inventoryCounts[s] = 0;
        }
    }

    /** 构造合法 0x29 负载并反射调用 {@code handlePlay}。 */
    private static void dispatchPlayerCommand(NetworkHandler p, int action) {
        ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        pb.writeVarInt(p.eid);          // entity id
        pb.writeVarInt(action);         // Action ordinal
        pb.writeVarInt(0);              // mount jump height
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("handlePlay",
                ChannelHandlerContext.class, PacketBuffer.class, int.class);
            m.setAccessible(true);
            m.invoke(p, null, pb, 0x29);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 handlePlay(entity_action) 失败", e);
        } finally {
            buf.release();
        }
    }

    private static boolean readFallFlying(NetworkHandler p) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("fallFlying");
            f.setAccessible(true);
            return f.getBoolean(p);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void writeFallFlying(NetworkHandler p, boolean v) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("fallFlying");
            f.setAccessible(true);
            f.setBoolean(p, v);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private TestHunger() {}
}
