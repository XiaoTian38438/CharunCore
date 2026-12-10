package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 第二轮实机测试 #16（续）—— "从容器 shift 拿出物品会出现两个"。
 *
 * <p>已有 {@link TestProcessorSlots} 覆盖了 8 类**处理器窗口**；本用例补上
 * **常用容器**（箱子 / 末影箱 / 熔炉 / 漏斗 / 工作台）与**完整 shift-click 流程**：
 * <ol>
 *   <li>各类容器窗口的 {@code sendSlotUpdate} 必须真的发出 0x14（set_container_slot）。</li>
 *   <li>真实 shift-click（{@code handleShiftClick}）后：
 *       源槽（容器）被清空、目标槽（背包）收到物品、**总数守恒**（不出现"两个"）。</li>
 * </ol>
 * 症状机理：服务端数据改对了但**槽位更新包没发** ⇒ 客户端保留预测 ⇒ 源槽还在 + 目标槽多一个。
 */
public final class TestContainerShift {

    private record Frame(int id, byte[] payload) {}

    /** 待覆盖的容器窗口：注册 Map 字段名 + 容器槽数。 */
    private record Cont(String mapField, int containerCount) {}

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("常用容器 shift-click 槽位同步(#16 续)");

        NetworkHandler p = h.addPlayer(0.5, 202.0, 0.5);
        EmbeddedChannel ch = new EmbeddedChannel(new io.netty.channel.ChannelInboundHandlerAdapter());
        ChannelHandlerContext realCtx = ch.pipeline().firstContext();
        p.ctx = realCtx;

        Cont[] conts = {
            new Cont("openChests", 27),
            new Cont("openEnderChests", 27),
            new Cont("openFurnaces", 3),
            new Cont("openHoppers", 5),
            new Cont("openDispensers", 9),
        };

        StringBuilder bad = new StringBuilder();
        int checked = 0;
        for (Cont c : conts) {
            int windowId = 300 + c.containerCount();
            registerWindow(p, c.mapField(), windowId);
            drain(ch);
            try {
                Method m = NetworkHandler.class.getDeclaredMethod("sendSlotUpdate", int.class, int.class);
                m.setAccessible(true);
                m.invoke(p, windowId, 0);
            } catch (Exception e) {
                bad.append(c.mapField()).append("(异常) ");
                continue;
            }
            List<Frame> frames = drain(ch);
            boolean sent = false;
            for (Frame f : frames) if (f.id() == 0x14) sent = true;
            checked++;
            if (!sent) bad.append(c.mapField()).append(" ");
        }
        h.expect("★ " + checked + " 类常用容器的槽位更新(0x14)都真实发出"
                + (bad.length() > 0 ? "（异常: " + bad + "）" : ""), bad.length() == 0);

        // ── 完整 shift-click：箱子槽 0 的 16 个物品 → 玩家背包 ──────────────
        int wId = 350;
        registerWindow(p, "openChests", wId);
        int totalBefore = countAll(p, wId, 27);
        putChestSlot(p, wId, 0, 16);
        int chestBefore = chestSlotCount(p, wId, 0);
        int invBefore = countInventory(p);
        drain(ch);

        try {
            Method m = NetworkHandler.class.getDeclaredMethod("handleShiftClick", int.class, int.class);
            m.setAccessible(true);
            m.invoke(p, wId, 0);          // slot 0 在容器区 → 搬进玩家背包
        } catch (Exception e) {
            h.note("handleShiftClick 调用异常: " + e);
        }

        int chestAfter = chestSlotCount(p, wId, 0);
        int invAfter = countInventory(p);
        List<Frame> frames = drain(ch);
        boolean slotUpdated = false;
        for (Frame f : frames) if (f.id() == 0x14) slotUpdated = true;

        h.expect("★ shift-click 后容器源槽被清空（前 " + chestBefore + " → 后 " + chestAfter + "）",
            chestBefore == 16 && chestAfter == 0);
        h.expect("★ shift-click 后背包收到物品且不重复（背包前 " + invBefore + " → 后 " + invAfter
                + "，增量应为 16）", invAfter - invBefore == 16);
        h.expect("★ shift-click 后服务端发出槽位同步包 0x14（否则客户端保留预测 → 显示两个）",
            slotUpdated);

        int totalAfter = countAll(p, wId, 27);
        h.note("箱内总数 " + totalBefore + " → " + totalAfter + "（含本次放入的 16）");

        FarmHarness.teardownAll();
        h.report("#16 常用容器 shift-click 同步");
    }

    // ── 辅助 ──────────────────────────────────────────────────────────

    /**
     * 往玩家的某个"已打开窗口"Map 里塞一个 windowId。
     *
     * <p>★ value 类型必须与字段声明一致（`openChests` 等是 `Map<Integer, ContainerStore.Pos>`、
     * `openEnderChests` 是 `Map<Integer, UUID>`）—— 塞错类型会在 `sendSlotUpdate`
     * 内部强转时抛异常（第一版就踩了这个坑，导致全部断言以"异常"收场）。
     */
    private static void registerWindow(NetworkHandler p, String mapField, int windowId) {
        try {
            Field f = NetworkHandler.class.getDeclaredField(mapField);
            f.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Object, Object> m = (Map<Object, Object>) f.get(p);
            Object v;
            if ("openEnderChests".equals(mapField)) {
                v = java.util.UUID.randomUUID();
            } else {
                com.CharunCore.server.world.DimensionType dim =
                    com.CharunCore.server.world.DimensionType.OVERWORLD;
                com.CharunCore.server.world.ContainerStore.Pos pos =
                    new com.CharunCore.server.world.ContainerStore.Pos(dim, 0, 201, 0);
                // 确保该位置的容器数据存在（否则 setSlotItem 内部会 NPE）
                com.CharunCore.server.world.ContainerStore.chest(pos);
                com.CharunCore.server.world.ContainerStore.hopper(pos);
                com.CharunCore.server.world.ContainerStore.furnace(pos, "furnace");
                com.CharunCore.server.world.ContainerStore.dispenser(pos);
                v = pos;
            }
            m.put(windowId, v);
        } catch (Exception e) {
            throw new RuntimeException("注册窗口失败 " + mapField, e);
        }
    }

    private static int chestSlotCount(NetworkHandler p, int windowId, int slot) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("getSlotItem", int.class, int.class);
            m.setAccessible(true);
            int[] r = (int[]) m.invoke(p, windowId, slot);
            return r[1];
        } catch (Exception e) {
            return -1;
        }
    }

    private static void putChestSlot(NetworkHandler p, int windowId, int slot, int count) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("setSlotItem", int.class, int.class, int.class, int.class);
            m.setAccessible(true);
            int itemId = com.CharunCore.server.utils.BlockManager.getItemIdByName("cobblestone");
            m.invoke(p, windowId, slot, itemId, count);
        } catch (Exception e) {
            h_note("putChestSlot 异常: " + e);
        }
    }

    private static void h_note(String s) { System.out.println("[note] " + s); }

    private static int countInventory(NetworkHandler p) {
        int n = 0;
        if (p.data == null || p.data.inventoryCounts == null) return 0;
        for (int c : p.data.inventoryCounts) n += Math.max(0, c);
        return n;
    }

    private static int countAll(NetworkHandler p, int windowId, int containerCount) {
        int n = 0;
        for (int s = 0; s < containerCount; s++) {
            int c = chestSlotCount(p, windowId, s);
            if (c > 0) n += c;
        }
        return n;
    }

    private static List<Frame> drain(io.netty.channel.embedded.EmbeddedChannel ch) {
        List<Frame> out = new ArrayList<>();
        Object msg;
        while ((msg = ch.readOutbound()) != null) {
            if (msg instanceof ByteBuf b) {
                byte[] all = new byte[b.readableBytes()];
                b.getBytes(b.readerIndex(), all);
                int[] pos = {0};
                readVarInt(all, pos);
                out.add(new Frame(readVarInt(all, pos), all));
                b.release();
            }
        }
        return out;
    }

    private static int readVarInt(byte[] b, int[] pos) {
        int value = 0, size = 0;
        while (true) {
            byte cur = b[pos[0]++];
            value |= (cur & 0x7F) << (size++ * 7);
            if (size > 5) throw new IllegalStateException("VarInt 过长");
            if ((cur & 0x80) != 0x80) return value;
        }
    }

    private TestContainerShift() {}
}
