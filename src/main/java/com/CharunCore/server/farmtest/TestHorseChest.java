package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

/**
 * 生物交互最后一项：**驴 / 骡 / 羊驼 装箱**。
 *
 * <h2>原版链路</h2>
 * <ul>
 *   <li>`AbstractChestedHorse.mobInteract`：拿**箱子**右键 → 装箱；</li>
 *   <li>`AbstractHorse.mobInteract`：**潜行右键** → 打开背包；</li>
 *   <li>开界面**不用** `open_screen`(0x39)，而是独立包 `horse_screen_open`(**0x28**)：
 *       `varint containerId + varint 箱子槽数 + int 实体 eid`；</li>
 *   <li>客户端据此 `new HorseInventoryMenu(containerId, inv, horse, size)`，
 *       槽位布局 = `[鞍(0), 甲(1), 箱子(2..)]`（`dil` 构造器逐行确认）。</li>
 * </ul>
 *
 * <p>本用例验证：装箱消耗、列数、容器槽数、**真实点击把物品搬进坐骑箱子**、
 * 未装箱时潜行右键不开界面、关窗后窗口表清理。
 */
public final class TestHorseChest {

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("坐骑装箱（驴/骡/羊驼）");

        NetworkHandler p = h.player;
        p.gameMode = 0;

        Method click = NetworkHandler.class.getDeclaredMethod(
            "handleContainerClick", int.class, int.class, int.class);
        click.setAccessible(true);
        // ★ shift 搬运走**另一个**方法（容器点击包里 mode=1 = QUICK_MOVE），
        //   不是 `handleContainerClick(slot, button=1)`（那是右键取一半）。
        Method shiftClick = NetworkHandler.class.getDeclaredMethod(
            "handleShiftClick", int.class, int.class);
        shiftClick.setAccessible(true);
        Method count = NetworkHandler.class.getDeclaredMethod("processorContainerCount", int.class);
        count.setAccessible(true);
        Method handlePlay = NetworkHandler.class.getDeclaredMethod(
            "handlePlay", ChannelHandlerContext.class, PacketBuffer.class, int.class);
        handlePlay.setAccessible(true);
        Field horsesF = NetworkHandler.class.getDeclaredField("openHorses");
        horsesF.setAccessible(true);

        int chest = BlockManager.getItemIdByName("chest");
        int stone = BlockManager.getItemIdByName("stone");
        h.expect("自检：chest / stone 物品存在", chest > 0 && stone > 0);

        int held = 36 + p.heldItemSlot;

        // ── ① 驴：装箱 ────────────────────────────────────────────────────
        MobEntity donkey = h.spawnMob("donkey", h.ox + 3, h.oy, h.oz + 3);
        h.expect("自检：驴已生成", donkey != null);
        h.expect("自检：canEquipChest 认可驴/骡/羊驼、不认可马",
            MobEntity.canEquipChest("donkey") && MobEntity.canEquipChest("mule")
                && MobEntity.canEquipChest("llama") && !MobEntity.canEquipChest("horse"));

        // 反面对照：未装箱时潜行右键不开界面
        FarmHarness.interactEntity(p, donkey.id, true);
        h.expect("★ 反面对照：未装箱的驴潜行右键不开界面", windowCount(p, horsesF) == 0);

        // 反面对照：拿泥土右键不装箱
        p.data.inventoryIds[held] = BlockManager.getItemIdByName("dirt");
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, donkey.id, false);
        h.expect("★ 反面对照：拿泥土右键不装箱", !donkey.hasChest);

        // 拿箱子右键 → 装箱 + 消耗
        p.data.inventoryIds[held] = chest;
        p.data.inventoryCounts[held] = 2;
        FarmHarness.interactEntity(p, donkey.id, false);
        h.expect("★ 驴 + 箱子 → 已装箱", donkey.hasChest);
        h.expect("★ 驴箱子列数 = 5（原版 getInventoryColumns）", donkey.horseChestColumns == 5);
        h.expect("★ 箱子槽数 = 3×5 = 15", donkey.horseChestSize() == 15);
        h.expect("★ 容器总槽数 = 鞍 + 甲 + 15 = 17", donkey.horseContainerSlots() == 17);
        h.expect("★ 箱子被消耗 1 个", p.data.inventoryCounts[held] == 1);
        h.expect("★ 已装箱后再拿箱子右键不会重复装箱（列数不变）",
            equipAgain(p, donkey, chest, held) && donkey.horseChestColumns == 5);

        // ── ② 潜行右键开界面 ──────────────────────────────────────────────
        FarmHarness.interactEntity(p, donkey.id, true);
        int wid = onlyWindowId(p, horsesF);
        h.expect("★ 已装箱的驴潜行右键打开窗口", wid >= 0);
        h.expect("★ 窗口容器槽数 = 17", (int) count.invoke(p, wid) == 17);
        h.expect("★ 窗口绑定到该驴", windowMobEid(p, horsesF, wid) == donkey.id);

        // ── ③ 真实点击：把石头搬进坐骑箱子第 0 格（容器槽 2）────────────
        int cc = donkey.horseContainerSlots();
        p.giveItem(stone, 3);
        int src = findSlot(p, stone);
        h.expect("自检：石头在玩家背包里", src >= 0);
        // ★ 注意：`findSlot` 返回的是 `data.inventoryIds` 下标(9..44)，
        //   而点击用的是**协议槽位号** —— 坐骑窗口的玩家区从 `cc` 开始，
        //   对应数据下标 9..44。二者差一个 `cc - 9` 的偏移（曾直接把数据下标当协议槽，导致点了空气）。
        int protoSrc = cc + (src - 9);
        click.invoke(p, wid, protoSrc, 0);            // 拿起
        click.invoke(p, wid, 2, 0);                   // 放进容器槽 2 = 箱子第 0 格
        h.expect("★ 石头进了坐骑箱子第 0 格（内部索引 4,5）",
            donkey.horseInv[4] == stone && donkey.horseInv[5] == 3);
        h.expect("★ 玩家背包里的石头被搬空", countOf(p, stone) == 0);

        // 反面对照：鞍槽(0)/甲槽(1) 不作为 shift 目的地（这里验证 shift 不会把石头塞进鞍槽）
        p.giveItem(stone, 1);
        int src2 = findSlot(p, stone);
        if (src2 >= 0) {
            int chestBefore = chestSlotsSum(donkey);
            // shift 点击玩家背包槽：应搬进箱子区而不是鞍/甲槽
            shiftClick.invoke(p, wid, cc + (src2 - 9));
            h.expect("★ shift 搬运进入箱子区（不塞鞍槽/甲槽）",
                chestSlotsSum(donkey) > chestBefore
                    && donkey.horseInv[0] == 0 && donkey.horseInv[2] == 0);
        }

        // ── ④ 关窗清理 ────────────────────────────────────────────────────
        io.netty.buffer.ByteBuf cb = Unpooled.buffer();
        PacketBuffer cpb = new PacketBuffer(cb);
        cpb.writeByte(wid);
        handlePlay.invoke(p, null, cpb, 0x12);        // serverbound close_window
        h.expect("★ 关窗后窗口表被清理", windowCount(p, horsesF) == 0);

        // ── ⑤ 羊驼：列数按 eid 派生，必须在 1..5 ─────────────────────────
        MobEntity llama = h.spawnMob("llama", h.ox + 6, h.oy, h.oz + 6);
        if (llama != null) {
            p.data.inventoryIds[held] = chest;
            p.data.inventoryCounts[held] = 1;
            FarmHarness.interactEntity(p, llama.id, false);
            h.expect("★ 羊驼 + 箱子 → 已装箱", llama.hasChest);
            h.expect("★ 羊驼列数在 1..5 之间", llama.horseChestColumns >= 1 && llama.horseChestColumns <= 5);
            h.expect("★ 羊驼箱子槽数 = 3×列数",
                llama.horseChestSize() == 3 * llama.horseChestColumns);
        }

        h.report("坐骑装箱");
    }

    /** 再拿一个箱子右键一次（真实 0x19 包），返回该生物是否仍处于已装箱状态。 */
    private static boolean equipAgain(NetworkHandler p, MobEntity mob, int chest, int held) {
        p.data.inventoryIds[held] = chest;
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, mob.id, false);
        return mob.hasChest;
    }

    private static int windowCount(NetworkHandler p, Field f) {
        try {
            return ((Map<?, ?>) f.get(p)).size();
        } catch (Exception e) {
            return -1;
        }
    }

    private static int onlyWindowId(NetworkHandler p, Field f) {
        try {
            Map<?, ?> m = (Map<?, ?>) f.get(p);
            if (m.size() != 1) return -1;
            return (Integer) m.keySet().iterator().next();
        } catch (Exception e) {
            return -1;
        }
    }

    private static int windowMobEid(NetworkHandler p, Field f, int wid) {
        try {
            Object v = ((Map<?, ?>) f.get(p)).get(wid);
            return v == null ? -1 : (Integer) v;
        } catch (Exception e) {
            return -1;
        }
    }

    /** 箱子区（容器槽 2 起）物品总数。 */
    private static int chestSlotsSum(MobEntity mob) {
        int n = 0;
        for (int i = 2; i < mob.horseContainerSlots(); i++) n += mob.horseInv[i * 2 + 1];
        return n;
    }

    private static int findSlot(NetworkHandler p, int itemId) {
        for (int i = 9; i <= 44; i++) {
            if (p.data.inventoryIds[i] == itemId && p.data.inventoryCounts[i] > 0) return i;
        }
        return -1;
    }

    private static int countOf(NetworkHandler p, int itemId) {
        int n = 0;
        for (int i = 0; i < p.data.inventoryIds.length; i++) {
            if (p.data.inventoryIds[i] == itemId) n += p.data.inventoryCounts[i];
        }
        return n;
    }

    private TestHorseChest() {}
}
