package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 【#184】玩家放置的栅栏 / 石墙 / 玻璃板 / 铁栏杆要**自动连接**。
 *
 * <p>与 #22（{@code TestBlockConnections}：结构旋转时连接属性的映射）是**两条不同的链**：
 * <ul>
 *   <li>#22：模板里**烘焙好**的连接，在结构 rotate / mirror 后方向错了；</li>
 *   <li>#184（本用例）：玩家**新放**的方块，服务端根本不写 north/south/east/west ——
 *       一律用 {@code defaultState}（全 false），客户端永远画成孤立的一根柱子。</li>
 * </ul>
 * 原版这两条都要：{@code FenceBlock.getStateForPlacement} 在放置时按邻居定初值，
 * {@code updateShape} 在邻居变化时重算。我们此前一条都没有。
 *
 * <p>规则见 {@link com.CharunCore.server.world.BlockConnect}。
 * 红测：{@code -Dcharun.legacyConnect=true} ⇒ 连接类断言全红。
 */
public final class TestBlockAutoConnect {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 64, 0);
        FarmHarness.section("#184 方块自动连接：栅栏 / 玻璃板 / 石墙");

        for (int x = -2; x <= 14; x++) {
            for (int z = -2; z <= 4; z++) {
                h.set(x, 63, z, "stone");
                for (int y = 64; y <= 68; y++) h.set(x, y, z, "air");
            }
        }

        // ── 1) 两根栅栏相邻：互相连接 ──
        h.set(0, 64, 0, "oak_fence");
        h.set(1, 64, 0, "oak_fence");
        String f0e = prop(h, 0, 64, 0, "east");
        String f1w = prop(h, 1, 64, 0, "west");
        h.note("栅栏 (0,64,0).east=" + f0e + "  (1,64,0).west=" + f1w
            + "  (0,64,0).north=" + prop(h, 0, 64, 0, "north"));
        h.expect("★ 相邻两根栅栏互相连接", "true".equals(f0e) && "true".equals(f1w));
        h.expect("★ 没有邻居的方向不连接", "false".equals(prop(h, 0, 64, 0, "north")));

        // ── 2) 栅栏贴着实心方块：也连接（原版 isSideSolid）
        //    ★ 注意方向映射：north = z-1，south = z+1。这里放的是 z+1 ⇒ 断言 **south**。
        h.set(0, 64, 1, "stone");
        h.note("(0,64,0).south after stone = " + prop(h, 0, 64, 0, "south"));
        h.expect("★ 栅栏贴着实心方块要连接（south=true）",
            "true".equals(prop(h, 0, 64, 0, "south")));

        // ── 3) 拿掉实心方块：连接要撤回 ──
        h.set(0, 64, 1, "air");
        h.expect("★ 支撑被拿掉后连接撤回（south=false）",
            "false".equals(prop(h, 0, 64, 0, "south")));

        // ── 4) 拆掉一根栅栏：另一根的连接也要撤回 ──
        h.set(1, 64, 0, "air");
        h.expect("★ 邻居被拆后连接撤回（east=false）",
            "false".equals(prop(h, 0, 64, 0, "east")));

        // ── 5) 栅栏不连玻璃板（原版只认栅栏 / 栅栏门 / 实心面） ──
        h.set(5, 64, 0, "oak_fence");
        h.set(6, 64, 0, "glass_pane");
        h.note("栅栏 (5,64,0).east=" + prop(h, 5, 64, 0, "east")
            + " / 玻璃板 (6,64,0).west=" + prop(h, 6, 64, 0, "west"));
        h.expect("★ 栅栏不连玻璃板", "false".equals(prop(h, 5, 64, 0, "east")));

        // ── 6) 玻璃板：连同类、连实心 ──
        h.set(6, 64, 1, "glass_pane");
        h.set(7, 64, 0, "stone");
        h.note("玻璃板 (6,64,0): south=" + prop(h, 6, 64, 0, "south")
            + " east=" + prop(h, 6, 64, 0, "east")
            + " ；(6,64,1).north=" + prop(h, 6, 64, 1, "north"));
        h.expect("★ 玻璃板连玻璃板", "true".equals(prop(h, 6, 64, 0, "south"))
            && "true".equals(prop(h, 6, 64, 1, "north")));
        h.expect("★ 玻璃板连实心方块", "true".equals(prop(h, 6, 64, 0, "east")));

        // ── 7) 铁栏杆同玻璃板 ──
        h.set(9, 64, 0, "iron_bars");
        h.set(9, 64, 1, "iron_bars");
        h.expect("★ 铁栏杆连铁栏杆", "true".equals(prop(h, 9, 64, 0, "south")));

        // ── 8) 石墙：side 三档 + up（原版 WallBlock.updateShape 精确语义）──
        //   ★ 原版 tall 取决于**正上方 (x,y+1,z)** 底面是否遮盖该方向臂，而不是邻格上方。
        h.set(11, 64, 0, "cobblestone_wall");
        h.set(11, 64, 1, "cobblestone_wall");
        String w0s = prop(h, 11, 64, 0, "south");
        h.expect("★ 石墙连石墙（low）", "low".equals(w0s));
        h.expect("★ 孤立/端头石墙没有邻居的方向是 none", "none".equals(prop(h, 11, 64, 0, "north")));
        h.expect("★ 端头石墙 up=true（不是 false）", "true".equals(prop(h, 11, 64, 0, "up")));

        // 只在邻格 (11,65,1) 叠墙时，(11,64,0) 正上方仍为空气 ⇒ south 保持 low
        h.set(11, 65, 1, "cobblestone_wall");
        h.expect("★ 仅邻格上方叠墙、本格上方为空 ⇒ 本格 south 保持 low",
            "low".equals(prop(h, 11, 64, 0, "south")));
        // 在 (11,65,0) 也叠墙 ⇒ 两格连成两层墙，向下传播使 (11,64,0).south 变 tall
        h.set(11, 65, 0, "cobblestone_wall");
        h.expect("★ 两层墙柱：正上方墙也连 south ⇒ 下层 south 变 tall",
            "tall".equals(prop(h, 11, 64, 0, "south")));
        h.expect("★ 上层端头墙 up=true 传给下层 up=true",
            "true".equals(prop(h, 11, 64, 0, "up")) && "true".equals(prop(h, 11, 65, 0, "up")));

        // ── 9) 栅栏门：栅栏要连它 ──
        h.set(13, 64, 0, "oak_fence");
        h.set(13, 64, 1, "oak_fence_gate");
        h.expect("★ 栅栏连栅栏门", "true".equals(prop(h, 13, 64, 0, "south")));

        // ── 10) Bug C 专项：石墙 vs 栅栏/栅栏门/墙角/直线两层墙/火把 ──
        for (int x = 16; x <= 26; x++) {
            for (int z = -2; z <= 4; z++) {
                h.set(x, 63, z, "stone");
                for (int y = 64; y <= 68; y++) h.set(x, y, z, "air");
            }
        }
        // 10a) 孤立石墙 up=true
        h.set(17, 64, 0, "cobblestone_wall");
        h.expect("★ 孤立石墙 up=true", "true".equals(prop(h, 17, 64, 0, "up")));

        // 10b) 墙角（north + east）up=true
        h.set(17, 64, 2, "cobblestone_wall");
        h.set(17, 64, 1, "cobblestone_wall");
        h.set(18, 64, 2, "cobblestone_wall");
        h.expect("★ 墙角 north=low, east=low, up=true",
            "low".equals(prop(h, 17, 64, 2, "north"))
                && "low".equals(prop(h, 17, 64, 2, "east"))
                && "true".equals(prop(h, 17, 64, 2, "up")));

        // 10c) 墙挨木栅栏：不连接；挨垂直栅栏门：连接；挨平行栅栏门：不连接
        h.set(20, 64, 2, "cobblestone_wall");
        h.set(21, 64, 2, "oak_fence");
        h.expect("★ 石墙不连木栅栏（east=none）", "none".equals(prop(h, 20, 64, 2, "east")));
        h.set(21, 64, 2, com.CharunCore.server.utils.BlockStateHelper.getState(
            "oak_fence_gate", java.util.Map.of("facing", "north")));
        h.expect("★ 石墙连轴向垂直的栅栏门（east=low）", "low".equals(prop(h, 20, 64, 2, "east")));
        h.set(21, 64, 2, com.CharunCore.server.utils.BlockStateHelper.getState(
            "oak_fence_gate", java.util.Map.of("facing", "east")));
        h.expect("★ 石墙不连轴向平行的栅栏门（east=none）", "none".equals(prop(h, 20, 64, 2, "east")));

        // 10d) 直线两层墙：中段下层 west=tall, east=tall, up=false；插火把后两层中段 up=true
        h.set(23, 64, 0, "cobblestone_wall");
        h.set(24, 64, 0, "cobblestone_wall");
        h.set(25, 64, 0, "cobblestone_wall");
        h.expect("★ 直线单层墙中段 west=low, east=low, up=false",
            "low".equals(prop(h, 24, 64, 0, "west"))
                && "low".equals(prop(h, 24, 64, 0, "east"))
                && "false".equals(prop(h, 24, 64, 0, "up")));
        h.set(23, 65, 0, "cobblestone_wall");
        h.set(24, 65, 0, "cobblestone_wall");
        h.set(25, 65, 0, "cobblestone_wall");
        h.expect("★ 直线两层墙下层中段 west=tall, east=tall, up=false",
            "tall".equals(prop(h, 24, 64, 0, "west"))
                && "tall".equals(prop(h, 24, 64, 0, "east"))
                && "false".equals(prop(h, 24, 64, 0, "up")));
        h.set(24, 66, 0, "torch");
        h.expect("★ 墙顶放火把：上层与下层中段 up 都升为 true",
            "true".equals(prop(h, 24, 65, 0, "up"))
                && "true".equals(prop(h, 24, 64, 0, "up")));

        // ── 11) 真实玩家放置广播：0x3F 放石墙时 0x08 不得回发 stale defaultState ──
        h.set(20, 64, 0, "air");
        h.set(21, 64, 0, "air");
        h.set(20, 64, 0, "cobblestone_wall");
        NetworkHandler p = h.player();
        EmbeddedChannel ch = new EmbeddedChannel(new io.netty.channel.ChannelInboundHandlerAdapter());
        try {
            Field ctxF = NetworkHandler.class.getDeclaredField("ctx");
            ctxF.setAccessible(true);
            ctxF.set(p, ch.pipeline().firstContext());
            Field lcF = NetworkHandler.class.getDeclaredField("loadedChunks");
            lcF.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Set<Long> loaded = (java.util.Set<Long>) lcF.get(p);
            loaded.add(((long) (21 >> 4) << 32) | ((0 >> 4) & 0xFFFFFFFFL));
            p.x = 21.5; p.y = 64; p.z = 2.5;
            p.gameMode = 1;
            p.heldItemSlot = 0;
            p.data.inventoryIds[36] = BlockManager.getItemIdByName("cobblestone_wall");
            p.data.inventoryCounts[36] = 64;
            ByteBuf in = Unpooled.buffer();
            PacketBuffer inPb = new PacketBuffer(in);
            inPb.writeVarInt(0);
            inPb.writePosition(21, 63, 0);
            inPb.writeVarInt(1); // TOP face -> place at (21, 64, 0)
            inPb.writeFloat(0.5f); inPb.writeFloat(1.0f); inPb.writeFloat(0.5f);
            inPb.writeBoolean(false); inPb.writeBoolean(false);
            inPb.writeVarInt(1);
            Method hp = NetworkHandler.class.getDeclaredMethod("handlePlay",
                ChannelHandlerContext.class, PacketBuffer.class, int.class);
            hp.setAccessible(true);
            hp.invoke(p, ch.pipeline().firstContext(), inPb, 0x3F);
            in.release();
            ch.runPendingTasks();
        } catch (Exception e) {
            throw new RuntimeException("放置石墙测试失败", e);
        }
        int lastPlacedState = readLastBlockUpdate(ch, 21, 64, 0);
        h.expect("★ 玩家放石墙最后发往客户端的 0x08 已连接（west=low，未被 defaultState 覆盖）",
            lastPlacedState > 0 && "low".equals(BlockStateHelper.getProp(lastPlacedState, "west")));
        ch.close();

        FarmHarness.teardownAll();
        h.report("#184 方块自动连接");
    }

    private static int readLastBlockUpdate(EmbeddedChannel ch, int tx, int ty, int tz) {
        int res = -1;
        Object msg;
        while ((msg = ch.readOutbound()) != null) {
            if (!(msg instanceof ByteBuf buf)) continue;
            try {
                PacketBuffer pb = new PacketBuffer(buf);
                pb.readVarInt(); // len
                if (pb.readVarInt() != 0x08) continue;
                int[] pos = pb.readPosition();
                int st = pb.readVarInt();
                if (pos[0] == tx && pos[1] == ty && pos[2] == tz) res = st;
            } catch (Throwable ignored) {
            } finally {
                buf.release();
            }
        }
        return res;
    }

    private static String prop(FarmHarness h, int x, int y, int z, String p) {
        return BlockStateHelper.getProp(h.state(x, y, z), p);
    }
}
