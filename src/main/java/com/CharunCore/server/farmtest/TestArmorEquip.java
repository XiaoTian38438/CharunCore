package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/**
 * #17：玩家无法通过手持盔甲右键穿上。
 *
 * <h2>根因（实测坐实，非推测）</h2>
 * {@code NetworkHandler#handlePlay} 的 {@code use_item}(0x40) 分支里逐个处理了
 * 末影之眼 / 盾牌 / 弓 / 弩 / 三叉戟 / 末影珍珠 / 喷溅药水 / 饮用类 / 牛奶 / 钓竿 / 食物，
 * <b>唯独没有任何盔甲分支</b> —— 主手拿着盔甲右键，服务端把整包读完就什么都不做，
 * 客户端于是看不到任何装备变化（背包里那件盔甲还在手上）。
 * 原版链路是 {@code ItemStack#use -> Item#use -> ArmorItem#use -> swapWithEquipmentSlot}。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 名称 → 装备槽映射：24 件常规盔甲（6 材质 × 4 部位）+ turtle_helmet + elytra；</li>
 *   <li>★ 非玩家可穿戴物品（剑/盾/狼铠/null/空串）**不**映射到任何槽位；</li>
 *   <li>★ 走**真实的 0x40 包分发链路**（反射调用 {@code handlePlay}）：
 *       空装备槽 → 穿上且主手变空（是"搬运"不是"复制"）；</li>
 *   <li>★ 已穿着时**整体互换**（手上换下原先那件），组件（附魔/自定义名/耐久）跟着物品走；</li>
 *   <li>★ 头盔进 5 号槽、胸甲进 6 号槽（槽位由物品名内部推导，不可能塞错）；</li>
 *   <li>★ 非盔甲物品右键不产生任何装备变化（负面对照）。</li>
 * </ol>
 * 红测：注释掉 {@code use_item} 分支里的 {@code if (equipArmorFromHand(slot)) return;} →
 * 断言 3~5 全部打挂（装备槽恒为空、主手物品不动）。
 */
public final class TestArmorEquip {

    private static final String[] MATS = {
        "leather", "chainmail", "iron", "golden", "diamond", "netherite",
    };
    /** 部位后缀 -> 期望的玩家背包装备槽号。 */
    private static final String[][] PARTS = {
        {"_helmet", "5"}, {"_chestplate", "6"}, {"_leggings", "7"}, {"_boots", "8"},
    };

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#17 手持盔甲右键穿戴");

        // ── 1. 名称 -> 装备槽映射 ─────────────────────────────────────────
        StringBuilder bad = new StringBuilder();
        for (String m : MATS) {
            for (String[] part : PARTS) {
                String name = m + part[0];
                int want = Integer.parseInt(part[1]);
                int got = NetworkHandler.armorSlotForItem(name);
                if (got != want) bad.append(name).append("->").append(got).append(' ');
            }
        }
        h.expect("★ 24 件常规盔甲全部映射到正确槽位（头盔5/胸甲6/护腿7/靴子8）"
            + (bad.isEmpty() ? "" : "；错误：" + bad), bad.isEmpty());
        h.expect("turtle_helmet -> 头盔槽 5（原版可穿戴）",
            NetworkHandler.armorSlotForItem("turtle_helmet") == 5);
        h.expect("★ elytra -> 胸甲槽 6（不以 _chestplate 结尾，必须单独判）",
            NetworkHandler.armorSlotForItem("elytra") == 6);
        h.expect("★ 非玩家盔甲不映射：iron_sword / shield / wolf_armor / null / 空串",
            NetworkHandler.armorSlotForItem("iron_sword") < 0
                && NetworkHandler.armorSlotForItem("shield") < 0
                && NetworkHandler.armorSlotForItem("wolf_armor") < 0
                && NetworkHandler.armorSlotForItem(null) < 0
                && NetworkHandler.armorSlotForItem("") < 0);

        // ── 2. 走真实 0x40 分发链路 ───────────────────────────────────────
        NetworkHandler p = h.player;
        p.heldItemSlot = 0;
        final int HELD = 36;                 // 快捷栏第 0 格
        final int HELM = 5, CHEST = 6, LEGS = 7, BOOTS = 8;

        // 2.1 空装备槽 -> 穿上，主手变空
        clearSlot(p, HELD);
        clearArmor(p);
        put(p, HELD, "iron_chestplate", 1);
        dispatchUseItem(p, 0);
        h.expect("★ 手持铁胸甲右键 -> 胸甲槽穿上 iron_chestplate",
            name(p, CHEST).equals("iron_chestplate"));
        h.expect("★ 穿戴后主手变空（是“搬运”不是“复制”）",
            p.data.inventoryCounts[HELD] == 0);
        h.expect("相邻槽位未被误伤（头盔/护腿/靴子仍为空）",
            p.data.inventoryCounts[HELM] == 0 && p.data.inventoryCounts[LEGS] == 0
                && p.data.inventoryCounts[BOOTS] == 0);

        // 2.2 已穿着 -> 整体互换
        clearSlot(p, HELD);
        clearArmor(p);
        put(p, CHEST, "diamond_chestplate", 1);
        put(p, HELD, "iron_chestplate", 1);
        dispatchUseItem(p, 0);
        h.expect("★ 已穿着时整体互换：胸甲槽变成 iron_chestplate",
            name(p, CHEST).equals("iron_chestplate"));
        h.expect("★ 原先穿着的 diamond_chestplate 回到主手（不是凭空消失）",
            name(p, HELD).equals("diamond_chestplate")
                && p.data.inventoryCounts[HELD] == 1);

        // 2.3 组件跟着物品走
        clearSlot(p, HELD);
        clearArmor(p);
        int heldId = BlockManager.getItemIdByName("iron_chestplate");
        int wornId = BlockManager.getItemIdByName("diamond_chestplate");
        p.data.inventoryIds[HELD] = heldId;
        p.data.inventoryCounts[HELD] = 1;
        p.data.inventoryEnchants[HELD] = new HashMap<>(Map.of(0, 3));   // 保护 III
        p.data.inventoryCustomName[HELD] = "手上来件";
        p.data.inventoryDamage[HELD] = 11;
        p.data.inventoryIds[CHEST] = wornId;
        p.data.inventoryCounts[CHEST] = 1;
        p.data.inventoryEnchants[CHEST] = new HashMap<>(Map.of(3, 4));  // 爆炸保护 IV
        p.data.inventoryCustomName[CHEST] = "身上那件";
        p.data.inventoryDamage[CHEST] = 200;
        dispatchUseItem(p, 0);
        h.expect("★ 穿上后装备槽保留主手那件的附魔(保护III)/自定义名/耐久(11)",
            p.data.inventoryIds[CHEST] == heldId
                && Integer.valueOf(3).equals(p.data.inventoryEnchants[CHEST].get(0))
                && "手上来件".equals(p.data.inventoryCustomName[CHEST])
                && p.data.inventoryDamage[CHEST] == 11);
        h.expect("★ 换下来的那件把附魔(爆炸保护IV)/名字/耐久(200)带回主手",
            p.data.inventoryIds[HELD] == wornId
                && Integer.valueOf(4).equals(p.data.inventoryEnchants[HELD].get(3))
                && "身上那件".equals(p.data.inventoryCustomName[HELD])
                && p.data.inventoryDamage[HELD] == 200);

        // 2.4 各部位落到各自的槽
        clearSlot(p, HELD);
        clearArmor(p);
        put(p, HELD, "iron_helmet", 1);
        dispatchUseItem(p, 0);
        h.expect("★ 铁头盔进头盔槽 5（不是胸甲槽）",
            name(p, HELM).equals("iron_helmet") && p.data.inventoryCounts[CHEST] == 0);

        clearSlot(p, HELD);
        clearArmor(p);
        put(p, HELD, "netherite_leggings", 1);
        dispatchUseItem(p, 0);
        h.expect("★ 下界合金护腿进护腿槽 7", name(p, LEGS).equals("netherite_leggings"));

        clearSlot(p, HELD);
        clearArmor(p);
        put(p, HELD, "leather_boots", 1);
        dispatchUseItem(p, 0);
        h.expect("★ 皮革靴子进靴子槽 8", name(p, BOOTS).equals("leather_boots"));

        clearSlot(p, HELD);
        clearArmor(p);
        put(p, HELD, "elytra", 1);
        dispatchUseItem(p, 0);
        h.expect("★ 鞘翅进胸甲槽 6", name(p, CHEST).equals("elytra"));

        // ── 3. 负面对照：非盔甲不产生任何装备变化 ─────────────────────────
        clearSlot(p, HELD);
        clearArmor(p);
        put(p, HELD, "iron_sword", 1);
        dispatchUseItem(p, 0);
        h.expect("★ 负面对照：手持铁剑右键不会进任何装备槽",
            p.data.inventoryCounts[HELM] == 0 && p.data.inventoryCounts[CHEST] == 0
                && p.data.inventoryCounts[LEGS] == 0 && p.data.inventoryCounts[BOOTS] == 0);
        h.expect("★ 负面对照：铁剑仍留在主手",
            name(p, HELD).equals("iron_sword") && p.data.inventoryCounts[HELD] == 1);

        // 空手右键不应抛异常、也不改装备
        clearSlot(p, HELD);
        clearArmor(p);
        put(p, CHEST, "golden_chestplate", 1);
        boolean threw = false;
        try {
            dispatchUseItem(p, 0);
        } catch (Throwable t) {
            threw = true;
        }
        h.expect("★ 负面对照：空手右键不抛异常且装备不变",
            !threw && name(p, CHEST).equals("golden_chestplate"));

        FarmHarness.teardownAll();
        h.report("#17 手持盔甲右键穿戴");
    }

    // ────────────────────────── 工具 ──────────────────────────

    private static void put(NetworkHandler p, int slot, String item, int count) {
        p.data.inventoryIds[slot] = BlockManager.getItemIdByName(item);
        p.data.inventoryCounts[slot] = count;
    }

    private static String name(NetworkHandler p, int slot) {
        if (p.data.inventoryCounts[slot] <= 0) return "";
        String n = BlockManager.itemIdToName(p.data.inventoryIds[slot]);
        return n == null ? "" : n;
    }

    private static void clearSlot(NetworkHandler p, int slot) {
        p.data.inventoryIds[slot] = 0;
        p.data.inventoryCounts[slot] = 0;
        p.data.inventoryEnchants[slot] = new HashMap<>();
        p.data.inventoryPotion[slot] = null;
        p.data.inventoryCustomName[slot] = null;
        p.data.inventoryDamage[slot] = 0;
        p.data.inventoryTrimMaterial[slot] = -1;
        p.data.inventoryTrimPattern[slot] = -1;
        p.data.inventoryLore[slot] = null;
        p.data.inventoryUnbreakable[slot] = false;
        p.data.inventoryGlint[slot] = 0;
    }

    private static void clearArmor(NetworkHandler p) {
        for (int s = 5; s <= 8; s++) clearSlot(p, s);
    }

    /**
     * 走**真实的** {@code use_item}(0x40) 分发：构造合法负载后反射调用
     * {@code handlePlay(ctx=null, in, 0x40)}。ctx=null 时 {@code sendPacket} 内部提前返回，
     * 所以不需要真实的 Netty 通道。
     */
    private static void dispatchUseItem(NetworkHandler p, int sequence) {
        io.netty.buffer.ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        pb.writeVarInt(0);              // hand = MAIN_HAND
        pb.writeVarInt(sequence);
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("handlePlay",
                ChannelHandlerContext.class, PacketBuffer.class, int.class);
            m.setAccessible(true);
            m.invoke(p, null, pb, 0x40);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 handlePlay(use_item) 失败", e);
        } finally {
            buf.release();
        }
    }

    private TestArmorEquip() {}
}
