package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Method;

/**
 * #4「部分红石方块和功能方块摆放无朝向」。
 *
 * <p>语义一律对照反编译原版 {@code BlockBehaviour.getStateForPlacement(BlockPlaceContext)}：
 * <pre>
 *   ctx.getHorizontalDirection()             = 玩家水平朝向（下称 P）
 *   ctx.getHorizontalDirection().getOpposite()= 反向(P)
 *   ctx.getClickedFace()                     = 被点击的面
 * </pre>
 * 本用例**驱动真实的 {@code use_item_on}(0x3F) 包**逐块断言放置后的朝向属性。
 *
 * <p>玩家 yaw=0 ⇒ 水平朝向 = <b>south</b>，故：
 * <ul>
 *   <li>(A) 水平反向类 ⇒ facing = <b>north</b></li>
 *   <li>(B) 水平同类   ⇒ facing = <b>south</b></li>
 *   <li>(C) 点击面类   ⇒ 点顶面 = up / 点南面 = south</li>
 * </ul>
 */
public final class TestPlaceOrientation {

    private static final int SLOT = 36;

    static FarmHarness h;
    static NetworkHandler p;
    static int sx, sy, sz;
    static int seq = 0;

    public static void run() {
        h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(24);
        FarmHarness.section("#4 红石/功能方块摆放朝向");

        p = h.player;
        p.heldItemSlot = 0;
        p.gameMode = 1;
        p.yaw = 0f;                       // ⇒ horizontalFacing = south
        sx = h.ox + 4; sy = h.oy + 1; sz = h.oz + 4;
        h.set(sx, sy, sz, "stone");       // 支撑方块（不可替换 ⇒ 方块落到面外侧）

        h.expect("前置：yaw=0 时玩家水平朝向 = south",
            "south".equals(BlockStateHelper.horizontalFacing(p.yaw)));

        // ── (A) 水平朝向 = 玩家水平朝向的**反向** ⇒ north ──────────────────
        FarmHarness.section("(A) 水平反向类 ⇒ facing=north（玩家朝 south）");
        for (String b : new String[]{
                "stonecutter", "chiseled_bookshelf", "bee_nest", "beehive", "vault",
                "end_portal_frame", "white_glazed_terracotta", "oak_shelf",
                "carved_pumpkin", "jack_o_lantern", "copper_chest", "copper_golem_statue"}) {
            check(b, 1, "facing", "north", b + "(玩家朝south)");
        }
        // ★ 换一个玩家朝向再测一遍：否则"期望=north"会与方块**默认 facing=north** 巧合命中，
        //   红测时这些断言仍然 PASS（无判别力）。玩家朝 west ⇒ 期望 facing=east。
        p.yaw = 90f;
        h.expect("前置：yaw=90 时玩家水平朝向 = west",
            "west".equals(BlockStateHelper.horizontalFacing(p.yaw)));
        for (String b : new String[]{
                "stonecutter", "chiseled_bookshelf", "bee_nest", "beehive", "vault",
                "end_portal_frame", "white_glazed_terracotta", "oak_shelf",
                "carved_pumpkin", "jack_o_lantern", "copper_chest", "copper_golem_statue"}) {
            check(b, 1, "facing", "east", b + "(玩家朝west)");
        }
        p.yaw = 0f;

        // ── (B) 水平朝向 = 玩家水平朝向（**不反向**）⇒ south ───────────────
        FarmHarness.section("(B) 水平同类 ⇒ facing=south");
        for (String b : new String[]{
                "decorated_pot", "calibrated_sculk_sensor", "pink_petals",
                "wildflowers", "leaf_litter"}) {
            check(b, 1, "facing", "south", b);
        }

        // ── (C) 朝向 = **被点击面** ────────────────────────────────────────
        FarmHarness.section("(C) 点击面类：点顶=up / 点南=south");
        check("white_shulker_box", 1, "facing", "up", "白潜影盒(点顶)");
        check("white_shulker_box", 3, "facing", "south", "白潜影盒(点南)");
        check("amethyst_cluster", 1, "facing", "up", "紫水晶簇(点顶)");
        check("large_amethyst_bud", 1, "facing", "up", "大型紫水晶芽(点顶)");
        check("exposed_lightning_rod", 1, "facing", "up", "斑驳避雷针(点顶)");
        check("waxed_oxidized_lightning_rod", 3, "facing", "south", "打蜡氧化避雷针(点南)");
        check("tripwire_hook", 3, "facing", "south", "绊线钩(点南)");

        // ── (D) 钟：attachment + facing ────────────────────────────────────
        FarmHarness.section("(D) 钟：attachment(floor/ceiling/single_wall) + facing=south");
        check("bell", 1, "attachment", "floor", "钟(点顶→floor)");
        check("bell", 0, "attachment", "ceiling", "钟(点底→ceiling)");
        check("bell", 3, "attachment", "single_wall", "钟(点南→single_wall)");
        check("bell", 1, "facing", "south", "钟(点顶→facing=south)");

        // ── (E) 合成器 crafter：orientation ────────────────────────────────
        FarmHarness.section("(E) 合成器 orientation（CrafterOrientation）");
        // ★ 原版 direction = getNearestLookingDirection().getOpposite()，**与点击面无关**：
        //   玩家水平朝南 ⇒ nearest=SOUTH ⇒ direction=NORTH(水平) ⇒ facing'=UP ⇒ north_up
        check("crafter", 1, "orientation", "north_up", "合成器(水平朝南,点顶)");
        check("crafter", 0, "orientation", "north_up", "合成器(水平朝南,点底)");
        check("crafter", 3, "orientation", "north_up", "合成器(水平朝南,点南)");
        // 玩家**低头看**(pitch=90) ⇒ nearest=DOWN ⇒ direction=UP ⇒ "up_" + 水平朝向(south)
        float savedPitch = p.pitch;
        p.pitch = 90f;
        check("crafter", 1, "orientation", "up_south", "合成器(低头90°,点顶)");
        p.pitch = -90f;
        check("crafter", 1, "orientation", "down_north", "合成器(抬头90°,点顶)");
        p.pitch = savedPitch;

        // ── (F) 轴向方块 axis（旧实现漏了 _wood/_stem/_chain/basalt/…）─────
        FarmHarness.section("(F) 轴向方块 axis = 被点击面的轴向");
        check("oak_wood", 1, "axis", "y", "橡木(点顶→y)");
        check("oak_wood", 3, "axis", "z", "橡木(点南→z)");
        check("oak_wood", 5, "axis", "x", "橡木(点东→x)");
        check("crimson_stem", 3, "axis", "z", "绯红菌柄(点南→z)");
        check("copper_chain", 5, "axis", "x", "铜链(点东→x)");
        check("basalt", 3, "axis", "z", "玄武岩(点南→z)");
        check("ochre_froglight", 5, "axis", "x", "赭色蛙明灯(点东→x)");
        check("deepslate", 3, "axis", "z", "深板岩(点南→z)");

        // ── (G) 负面对照：无朝向属性的方块不被改动 ─────────────────────────
        FarmHarness.section("(G) 负面对照");
        place("stone", 1);
        h.expect("★ 石头(无朝向属性)放置后仍为 stone",
            "stone".equals(BlockStateHelper.getName(h.state(sx, sy + 1, sz))));

        FarmHarness.teardownAll();
        h.report("#4 摆放朝向");
    }

    // ────────────────────────── 工具 ──────────────────────────

    private static void check(String block, int face, String prop, String expect, String label) {
        int st = place(block, face);
        int[] pos = placedPos(face);
        String got = BlockStateHelper.getProp(st, prop);
        String gotName = BlockStateHelper.getName(st);
        h.expect("★ " + label + " → " + prop + "=" + expect + "（实际 " + gotName + ":" + prop + "=" + got + "）",
            expect.equals(got));
    }

    /** 放置并返回目标格的 stateId。 */
    private static int place(String block, int face) {
        // 清掉上一次的产物
        for (int f = 0; f <= 5; f++) {
            int[] q = placedPos(f);
            if (!(q[0] == sx && q[1] == sy && q[2] == sz)) h.set(q[0], q[1], q[2], "air");
        }
        h.set(sx, sy, sz, "stone");
        p.data.inventoryIds[SLOT] = BlockManager.getItemIdByName(block);
        p.data.inventoryCounts[SLOT] = 64;
        p.x = sx + 0.5; p.y = sy + 1; p.z = sz + 0.5;
        dispatchUseOn(p, sx, sy, sz, face, ++seq);
        int[] q = placedPos(face);
        return h.state(q[0], q[1], q[2]);
    }

    private static int[] placedPos(int face) {
        return switch (face) {
            case 0 -> new int[]{sx, sy - 1, sz};
            case 1 -> new int[]{sx, sy + 1, sz};
            case 2 -> new int[]{sx, sy, sz - 1};
            case 3 -> new int[]{sx, sy, sz + 1};
            case 4 -> new int[]{sx - 1, sy, sz};
            default -> new int[]{sx + 1, sy, sz};
        };
    }

    /** 走真实的 use_item_on(0x3F)。 */
    private static void dispatchUseOn(NetworkHandler p, int x, int y, int z, int face, int sequence) {
        ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        pb.writeVarInt(0);
        pb.writePosition(x, y, z);
        pb.writeVarInt(face);
        pb.writeFloat(0.5f); pb.writeFloat(0.5f); pb.writeFloat(0.5f);
        pb.writeBoolean(false); pb.writeBoolean(false);
        pb.writeVarInt(sequence);
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("handlePlay",
                ChannelHandlerContext.class, PacketBuffer.class, int.class);
            m.setAccessible(true);
            m.invoke(p, null, pb, 0x3F);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 handlePlay(0x3F) 失败", e);
        } finally {
            buf.release();
        }
    }

    private TestPlaceOrientation() {}
}
