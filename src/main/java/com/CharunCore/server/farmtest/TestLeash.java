package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.MobEntity;

import java.io.DataInputStream;
import java.lang.reflect.Method;

/**
 * 生物交互：**拴绳** + **命名牌的客户端同步**。
 *
 * <h2>为什么拴绳之前完全不能用</h2>
 * 拴绳在协议上要两条东西同时到位：
 * <ol>
 *   <li>{@code interact}(0x3E) 里识别 {@code lead} 物品并记录持有者；</li>
 *   <li>广播 {@code set_entity_link}(<b>0x62</b>) 让客户端把绳子画出来 ——
 *       只做服务端状态、不发这条包，客户端根本看不到绳子。</li>
 * </ol>
 *
 * <h2>为什么命名牌之前"改了名但看不到"</h2>
 * 客户端显示名字要 {@code set_entity_data}(0x61) 里同时给两项：
 * {@code DATA_CUSTOM_NAME}(索引 2，OPTIONAL_COMPONENT=6) 与
 * {@code DATA_CUSTOM_NAME_VISIBLE}(索引 3，BOOLEAN=8)。缺任一项都不显示。
 *
 * <p>本用例用**编码 → 解码往返**验证 metadata 字节（发送侧 {@code ctx == null} 会提前
 * return，抓不到包，只能直接校验编码）。
 */
public final class TestLeash {

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("拴绳 + 命名牌客户端同步");

        NetworkHandler p = h.player;
        p.gameMode = 0;
        int held = 36 + p.heldItemSlot;
        Method tickLeash = MobEntity.class.getDeclaredMethod("tickLeash");
        tickLeash.setAccessible(true);

        int lead = BlockManager.getItemIdByName("lead");
        h.expect("自检：lead 物品存在", lead > 0);

        MobEntity cow = h.spawnMob("cow", h.ox + 3, h.oy, h.oz + 3);
        h.expect("自检：牛已生成", cow != null);

        // ① 反面对照：空手右键 → 不上绳
        p.data.inventoryIds[held] = 0;
        p.data.inventoryCounts[held] = 0;
        FarmHarness.interactEntity(p, cow.id, false);
        h.expect("★ 反面对照：空手右键不产生拴绳", cow.leashHolderEid == 0);

        // ② 手里有 lead → 上绳 + 消耗 1 个
        p.data.inventoryIds[held] = lead;
        p.data.inventoryCounts[held] = 2;
        FarmHarness.interactEntity(p, cow.id, false);
        h.expect("★ 右键上绳：持有者 = 玩家 eid", cow.leashHolderEid == p.eid);
        h.expect("★ 拴绳被消耗 1 个（剩 1）", p.data.inventoryCounts[held] == 1);

        // ③ 跟随：距离 5 格 → 产生跟随目标并指向持有者
        p.x = cow.x + 5; p.y = cow.y; p.z = cow.z;
        tickLeash.invoke(cow);
        h.expect("★ 距离 5 格 → 产生跟随目标", cow.hasMoveTarget);
        h.expect("★ 跟随目标 = 持有者坐标", Math.abs(cow.moveTargetX - p.x) < 1e-6);

        // ④ 距离 3 格 → 放开目标（原版 4 格内自由活动）
        p.x = cow.x + 3;
        tickLeash.invoke(cow);
        h.expect("★ 距离 3 格 → 放开跟随目标", !cow.hasMoveTarget);

        // ⑤ 距离 11 格 → 自动断裂
        p.x = cow.x + 11;
        tickLeash.invoke(cow);
        h.expect("★ 距离 > 10 格 → 拴绳自动断裂", cow.leashHolderEid == 0);

        // ⑥ 再拴一次 → 右键解开 + 返还
        p.x = cow.x; p.z = cow.z;
        p.data.inventoryIds[held] = lead;
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, cow.id, false);
        h.expect("自检：第二次上绳成功", cow.leashHolderEid == p.eid);
        int before = countOf(p, lead);
        FarmHarness.interactEntity(p, cow.id, true);
        h.expect("★ 潜行右键 → 解开", cow.leashHolderEid == 0);
        h.expect("★ 解开时返还拴绳", countOf(p, lead) == before + 1);
        // 反面对照：非潜行右键已拴的动物不会解开
        p.data.inventoryIds[held] = lead;
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, cow.id, false);
        h.expect("自检：重新上绳", cow.leashHolderEid == p.eid);
        FarmHarness.interactEntity(p, cow.id, false);
        h.expect("★ 反面对照：非潜行右键不会解开拴绳", cow.leashHolderEid == p.eid);
        FarmHarness.interactEntity(p, cow.id, true);

        // ⑦ 反面对照：boss 不能被拴
        MobEntity dragon = h.spawnMob("ender_dragon", h.ox + 20, h.oy + 5, h.oz + 20);
        if (dragon != null) {
            p.data.inventoryIds[held] = lead;
            p.data.inventoryCounts[held] = 1;
            FarmHarness.interactEntity(p, dragon.id, false);
            h.expect("★ 反面对照：末影龙不能被拴", dragon.leashHolderEid == 0);
        }

        // ⑧ 命名牌 metadata：编码 → 解码往返
        cow.customName = "TestCow";
        io.netty.buffer.ByteBuf buf = io.netty.buffer.Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        EntityManager.writeCustomNameMetadata(pb, cow);
        byte[] bytes = new byte[pb.readableBytes()];
        buf.readBytes(bytes);

        DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(bytes));
        int idx1 = in.readUnsignedByte();
        int type1 = readVarInt(in);
        boolean present = in.readUnsignedByte() != 0;
        int nbtType = in.readUnsignedByte();
        String text = readCompoundText(in);
        int idx2 = in.readUnsignedByte();
        int type2 = readVarInt(in);
        boolean visible = in.readUnsignedByte() != 0;

        h.expect("★ metadata 条目1 索引 = 2（DATA_CUSTOM_NAME）", idx1 == 2);
        h.expect("★ metadata 条目1 序列化器 = 6（OPTIONAL_COMPONENT）", type1 == 6);
        h.expect("★ Optional 存在位 = true", present);
        h.expect("★ 组件载荷是 NBT compound（0x0A）", nbtType == 0x0A);
        h.expect("★ 组件 text = 自定义名", "TestCow".equals(text));
        h.expect("★ metadata 条目2 索引 = 3（DATA_CUSTOM_NAME_VISIBLE）", idx2 == 3);
        h.expect("★ metadata 条目2 序列化器 = 8（BOOLEAN）", type2 == 8);
        h.expect("★ 名字可见 = true", visible);
        h.expect("★ 两条条目之外没有多余字节", in.available() == 0);

        h.report("拴绳 + 命名牌同步");
    }

    private static int readVarInt(DataInputStream in) throws java.io.IOException {
        int value = 0, position = 0;
        while (true) {
            int b = in.readUnsignedByte();
            value |= (b & 0x7F) << position;
            if ((b & 0x80) == 0) return value;
            position += 7;
            if (position > 35) throw new java.io.IOException("varint too long");
        }
    }

    /**
     * 读一个**无名字前缀**的 compound，取其中 {@code text} 字段。
     * 仅覆盖本用例用到的类型（TAG_String）—— 写侧也只放了一个 text。
     */
    private static String readCompoundText(DataInputStream in) throws java.io.IOException {
        String text = null;
        while (true) {
            int t = in.readUnsignedByte();
            if (t == 0) return text;                       // TAG_End
            if (t != 8) throw new java.io.IOException("unexpected NBT type " + t);
            int nameLen = in.readUnsignedShort();
            byte[] nb = new byte[nameLen];
            in.readFully(nb);
            String name = new String(nb, java.nio.charset.StandardCharsets.UTF_8);
            int vLen = in.readUnsignedShort();
            byte[] vb = new byte[vLen];
            in.readFully(vb);
            if ("text".equals(name)) {
                text = new String(vb, java.nio.charset.StandardCharsets.UTF_8);
            }
        }
    }

    private static int countOf(NetworkHandler p, int itemId) {
        int n = 0;
        for (int i = 0; i < p.data.inventoryIds.length; i++) {
            if (p.data.inventoryIds[i] == itemId) n += p.data.inventoryCounts[i];
        }
        return n;
    }

    private TestLeash() {}
}
