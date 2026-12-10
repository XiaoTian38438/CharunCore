package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import com.CharunCore.server.network.protocol.PacketBuffer;

import java.lang.reflect.Method;

/**
 * #9 "玩家放置方块应默认覆盖草，但现在放的是完整方块，只能放在草旁边"。
 *
 * <p>原版 {@code BlockPlaceContext}（混淆名 {@code dpu}）的坐标语义：
 * <pre>
 * this.b = clickedPos;                                        // HitResult.getBlockPos()
 * this.a = level.getBlockState(clickedPos).canBeReplaced(this); // 点击格是否可替换
 * public BlockPos getClickedPos() { return this.a ? super.getClickedPos() : this.b; }
 * //                              ^^^^^^^^^^^^^ 可替换 ⇒ 放"点击格本身"；否则按面偏移
 * </pre>
 * 即 **先看点击到的格子是否可替换**（草/蕨/雪层…），可替换就**直接替换它**，
 * 不可替换才落到该面外侧。旧实现一律 {@code faceOffset(pos, face)} ⇒ 点草丛被放到草丛上方。
 *
 * <p>本用例**驱动真实的 use_item_on(0x3F) 包**（反射调 {@code handlePlay}，ctx=null），
 * 断言放置坐标落在"点击格"还是"面外侧"。
 */
public final class TestBlockPlaceReplace {

    private static final int SLOT_MAIN = 36;   // 主手 = 36 + heldItemSlot(0)

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(16);
        FarmHarness.section("#9 放置坐标语义：可替换方块 ⇒ 替换点击格；否则 ⇒ 面外侧");

        NetworkHandler p = h.player;
        p.heldItemSlot = 0;
        p.gameMode = 1;                       // 创造，避免耐久/消耗干扰
        p.data.inventoryIds[SLOT_MAIN] = BlockManager.getItemIdByName("stone");
        p.data.inventoryCounts[SLOT_MAIN] = 64;      // 手持完整方块（创造模式不消耗）

        int bx = h.ox, by = h.oy, bz = h.oz;

        // ── 场景 A：点草丛（可替换）→ 方块应落在"点击格本身" ────────────────
        for (String grass : new String[]{"short_grass", "tall_grass", "fern", "bush", "dead_bush"}) {
            h.set(bx, by, bz, grass);
            // 面朝上 (face=1/UP)：若实现错误地把方块放到面外侧，会落在 (bx, by+1, bz)
            dispatchUseOn(p, bx, by, bz, 1, 1);
            int atClicked = h.state(bx, by, bz);
            int above = h.state(bx, by + 1, bz);
            boolean placedAtClicked = BlockStateHelperName(atClicked).equals("stone");
            boolean placedAbove = BlockStateHelperName(above).equals("stone");
            h.expect("★ 点 " + grass + " → stone 落在点击格(" + bx + "," + by + "," + bz + ")"
                + "，不是上方；实际 点击格=" + BlockStateHelperName(atClicked)
                + " 上方=" + BlockStateHelperName(above), placedAtClicked && !placedAbove);

            // ── 场景 B：同位置换成石头（不可替换）→ 方块应落在"面外侧" ──────
            h.set(bx, by, bz, "stone");
            h.set(bx, by + 1, bz, "air");
            dispatchUseOn(p, bx, by, bz, 1, 2);
            boolean stoneStill = BlockStateHelperName(h.state(bx, by, bz)).equals("stone");
            boolean placedOnTop = BlockStateHelperName(h.state(bx, by + 1, bz)).equals("stone");
            h.expect("★ 点实心 stone（不可替换）→ stone 落在面外侧上方(" + bx + "," + (by + 1) + "," + bz + ")，"
                + "点击格保持 stone；实际 点击格=" + BlockStateHelperName(h.state(bx, by, bz))
                + " 上方=" + BlockStateHelperName(h.state(bx, by + 1, bz)), stoneStill && placedOnTop);
            h.set(bx, by + 1, bz, "air");
        }

        // ── 场景 C：负面对照 —— 雪层/藤蔓等原版可替换方块同样应"替换点击格" ──
        h.set(bx, by, bz, "air");
        h.set(bx, by, bz, "snow", FarmHarness.props("layers", "1"));
        dispatchUseOn(p, bx, by, bz, 1, 3);
        h.expect("★ 点薄雪层(snow layers=1，原版可替换) → stone 替换点击格",
            BlockStateHelperName(h.state(bx, by, bz)).equals("stone"));

        h.set(bx, by, bz, "air");
        dispatchUseOn(p, bx, by, bz, 1, 4);
        h.expect("点空气 → stone 落在点击格（空气可替换）",
            BlockStateHelperName(h.state(bx, by, bz)).equals("stone"));

        // ── 场景 D：机制级不变量 —— 结果永远是"点击格 ∪ 面外侧"之一，且只有一格被写 ──
        //   先把四周清成 air，否则上一条场景留在 (by+1) 的 stone 会污染计数。
        h.set(bx, by - 1, bz, "air");
        h.set(bx, by, bz, "air");
        h.set(bx, by + 1, bz, "air");
        h.set(bx, by, bz, "short_grass");
        dispatchUseOn(p, bx, by, bz, 1, 5);
        int changed = 0;
        if (BlockStateHelperName(h.state(bx, by, bz)).equals("stone")) changed++;
        if (BlockStateHelperName(h.state(bx, by - 1, bz)).equals("stone")) changed++;
        if (BlockStateHelperName(h.state(bx, by + 1, bz)).equals("stone")) changed++;
        h.expect("★ 单次放置只写 1 格（不复制到相邻）", changed == 1);

        FarmHarness.teardownAll();
        h.report("#9 放置坐标语义 (replaceClicked)");
    }

    private static String BlockStateHelperName(int stateId) {
        String n = com.CharunCore.server.utils.BlockStateHelper.getName(stateId);
        return n == null ? "" : n;
    }

    /**
     * 走**真实的** {@code use_item_on}(0x3F) 分发：构造合法负载后反射调用
     * {@code handlePlay(ctx=null, in, 0x3F)}。ctx=null 时 {@code sendPacket} 内部提前返回，
     * 无需真实 Netty 通道（与 TestArmorEquip#dispatchUseItem 同一套路）。
     */
    private static void dispatchUseOn(NetworkHandler p, int x, int y, int z, int face, int sequence) {
        ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        pb.writeVarInt(0);                       // hand = MAIN_HAND
        pb.writePosition(x, y, z);
        pb.writeVarInt(face);
        // BlockHitResult 尾部: cursor xyz(3×float) + insideBlock(bool) + worldBorderHit(bool) = 14 字节
        pb.writeFloat(0.5f); pb.writeFloat(0.5f); pb.writeFloat(0.5f);
        pb.writeBoolean(false); pb.writeBoolean(false);
        pb.writeVarInt(sequence);
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("handlePlay",
                ChannelHandlerContext.class, PacketBuffer.class, int.class);
            m.setAccessible(true);
            m.invoke(p, null, pb, 0x3F);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 handlePlay(use_item_on) 失败", e);
        } finally {
            buf.release();
        }
    }

    private TestBlockPlaceReplace() {}
}
