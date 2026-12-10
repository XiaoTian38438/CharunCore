package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Method;

/**
 * 全量协议审查补缺：`player_abilities`(0x27) / `pick_item_from_block`(0x23) /
 * `pick_item_from_entity`(0x24)。
 *
 * <h2>为什么补这三个</h2>
 * 按「`aia`(GameProtocols) 服务端 play 列表注册顺序」逐条核对项目的 66 个服务端包，
 * 发现 35 个未处理；其中影响基础体验的三项此前**完全不存在**：
 * <ul>
 *   <li><b>player_abilities</b>：客户端回报飞行状态的包没处理 ⇒ {@code flying} 字段
 *       永远是 {@code false}（且原注释写成"abilities 0x02"，而 0x02 是 {@code animate}）；</li>
 *   <li><b>pick_item_from_block</b>：创造模式中键取方块毫无反应；</li>
 *   <li><b>pick_item_from_entity</b>：中键取生物毫无反应。</li>
 * </ul>
 *
 * <p>本用例全部走**真实包分发**（{@code handlePlay(ctx=null, pb, id)}）。
 */
public final class TestPickItem {

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("协议补缺：abilities / 中键取物");

        NetworkHandler p = h.player;
        Method handlePlay = NetworkHandler.class.getDeclaredMethod("handlePlay",
            ChannelHandlerContext.class, PacketBuffer.class, int.class);
        handlePlay.setAccessible(true);

        int held = 36 + p.heldItemSlot;

        // ── ① player_abilities(0x27)：byte flags，bit1(值2) = FLYING ─────────
        h.expect("自检：初始 flying=false", !p.flying);
        send(handlePlay, p, 0x27, pb -> pb.writeByte(2));
        h.expect("★ flags 含 bit1 → flying=true", p.flying);
        send(handlePlay, p, 0x27, pb -> pb.writeByte(0));
        h.expect("★ flags 不含 bit1 → flying=false", !p.flying);
        send(handlePlay, p, 0x27, pb -> pb.writeByte(0xFF));
        h.expect("★ flags=0xFF（其余位不该影响判定）→ flying=true", p.flying);

        // ── ② pick_item_from_block(0x23)：仅创造/旁观 ─────────────────────
        int bx = h.ox + 2, by = h.oy + 1, bz = h.oz + 2;
        h.set(bx, by, bz, "stone");
        int stone = BlockManager.getItemIdByName("stone");
        h.expect("自检：stone 物品存在", stone > 0);

        // 反面对照：生存模式中键取物无效
        p.gameMode = 0;
        p.data.inventoryIds[held] = 0;
        p.data.inventoryCounts[held] = 0;
        send(handlePlay, p, 0x23, pb -> { pb.writePosition(bx, by, bz); pb.writeByte(0); });
        h.expect("★ 反面对照：生存模式中键取方块无效", p.data.inventoryIds[held] != stone);

        // 创造模式：取到当前手持格
        p.gameMode = 1;
        send(handlePlay, p, 0x23, pb -> { pb.writePosition(bx, by, bz); pb.writeByte(0); });
        h.expect("★ 创造中键取石头 → 放进当前手持格",
            p.data.inventoryIds[held] == stone && p.data.inventoryCounts[held] == 1);

        // 快捷栏已有 → 切换过去而不是覆盖。
        // ★ 先把当前手持格清空，否则扫描 36..44 会先命中当前格（那就是"没切换"）。
        p.data.inventoryIds[held] = 0;
        p.data.inventoryCounts[held] = 0;
        p.data.inventoryIds[44] = stone;      // 快捷栏第 9 格
        p.data.inventoryCounts[44] = 5;
        int prevSlot = p.heldItemSlot;
        h.expect("自检：目标槽不是当前手持槽", prevSlot != 8);
        send(handlePlay, p, 0x23, pb -> { pb.writePosition(bx, by, bz); pb.writeByte(0); });
        h.expect("★ 快捷栏已有该物品 → 切换到那一格（不覆盖原物品）",
            p.heldItemSlot == 8 && p.data.inventoryCounts[44] == 5
                && p.heldItemSlot != prevSlot);

        // 带属性的方块：取物品形态时要去掉 "[...]" 后缀
        // ★ 上一步可能切换过手持槽，必须重算"当前手持格"
        held = 36 + p.heldItemSlot;
        h.set(bx, by, bz, "oak_log", FarmHarness.props("axis", "y"));
        int oakLog = BlockManager.getItemIdByName("oak_log");
        p.data.inventoryIds[held] = 0;
        p.data.inventoryCounts[held] = 0;
        send(handlePlay, p, 0x23, pb -> { pb.writePosition(bx, by, bz); pb.writeByte(1); });
        h.expect("★ 带属性的方块 → 取到物品形态（去掉 [axis=y]）",
            p.data.inventoryIds[held] == oakLog);

        // ── ③ pick_item_from_entity(0x24) ─────────────────────────────────
        MobEntity cow = h.spawnMob("cow", h.ox + 4, h.oy, h.oz + 4);
        h.expect("自检：牛已生成", cow != null);
        int cowItem = BlockManager.getItemIdByName("cow_spawn_egg");
        if (cowItem <= 0) cowItem = BlockManager.getItemIdByName("cow");
        h.expect("自检：能取到牛的对应物品", cowItem > 0);
        p.data.inventoryIds[held] = 0;
        p.data.inventoryCounts[held] = 0;
        send(handlePlay, p, 0x24, pb -> { pb.writeVarInt(cow.id); pb.writeByte(0); });
        h.expect("★ 创造中键取生物 → 放进当前手持格",
            p.data.inventoryIds[held] == cowItem && p.data.inventoryCounts[held] == 1);
        h.expect("★ 手持槽未被改变（物品放进当前格）", 36 + p.heldItemSlot == held);

        // 反面对照：不存在的实体 eid 不该抛异常/改物品
        p.data.inventoryIds[held] = 0;
        p.data.inventoryCounts[held] = 0;
        send(handlePlay, p, 0x24, pb -> { pb.writeVarInt(999999); pb.writeByte(0); });
        h.expect("★ 反面对照：取不存在的实体 → 无变化、不抛异常",
            p.data.inventoryIds[held] == 0);

        h.report("协议补缺：abilities / 中键取物");
    }

    private interface Writer { void write(PacketBuffer pb); }

    private static void send(Method handlePlay, NetworkHandler p, int id, Writer w) {
        try {
            io.netty.buffer.ByteBuf buf = Unpooled.buffer();
            PacketBuffer pb = new PacketBuffer(buf);
            w.write(pb);
            handlePlay.invoke(p, null, pb, id);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private TestPickItem() {}
}
