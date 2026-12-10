package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.BoatEntity;
import com.CharunCore.server.world.entity.EntityManager;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import java.lang.reflect.Method;

/**
 * #62：**船实体**（从零补齐）——浮力 / 划桨 / 单桨转向 / 上船 / 划桨包 / 破坏掉落。
 *
 * <p>补齐前：`oak_boat` 放下只会生成一个裸 `Entity`（`typeName` = 物品名、`type` = 0），
 * 既没有浮力、也没有划桨、更不能骑 ⇒ 玩家看到"船放下去是个不动的模型"，
 * 且 `paddle_boat`(0x22) 即使收到也没有任何东西可驱动。
 */
public final class TestBoat {

    public static void run() {
        FarmHarness.section("#62 船实体：浮力 / 划桨 / 转向 / 上下船 / 破坏掉落");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);

        int x = 2, y = 201, z = 8;
        // 一池水：3×3 水面 + 石头底
        h.rawFill(x - 3, y - 1, z - 3, x + 3, y + 2, z + 3, "air");
        h.rawFill(x - 3, y - 1, z - 3, x + 3, y - 1, z + 3, "stone");
        h.rawFill(x - 2, y, z - 2, x + 2, y, z + 2, "water");

        BoatEntity boat = new BoatEntity(EntityManager.allocateId(), "oak_boat",
                x + 0.5, y + 0.2, z + 0.5);
        boat.dim = DimensionType.OVERWORLD;
        boat.yaw = 0.0f;                 // 项目 yaw 约定：0 = 南(+z)
        EntityManager.addEntity(boat);

        // ── A 浮力：20 刻后不能沉到池底 ──
        h.tick(20);
        boolean floats = boat.y > y - 0.5 && !boat.dead;

        // ── B 双桨前进：沿 yaw（南 = +z）位移 ──
        double z0 = boat.z;
        boat.paddleLeft = true;
        boat.paddleRight = true;
        h.tick(10);
        double dz = boat.z - z0;
        boat.paddleLeft = false;
        boat.paddleRight = false;
        boolean forward = dz > 0.2;

        // ── C 单桨转向：只划左桨 ⇒ yaw 变 ──
        float yaw0 = boat.yaw;
        boat.paddleLeft = true;
        h.tick(5);
        float dyaw = Math.abs(boat.yaw - yaw0);
        boat.paddleLeft = false;
        boolean turns = dyaw > 1.0f;

        // ── D 上船 + paddle_boat(0x22) 真实字节 ──
        NetworkHandler p = h.addPlayer(x + 0.5, y + 1, z + 0.5);
        p.riddenEntity = boat;
        boat.mount(p.eid);
        boolean mounted = boat.passengerEid == p.eid;
        dispatch(p, 0x22, pb -> { pb.writeBoolean(true); pb.writeBoolean(false); });
        boolean pkt = boat.paddleLeft && !boat.paddleRight;

        // ── E 破坏掉回船物品 ──
        int before = h.countDropped("oak_boat");
        boat.breakBoat();
        int after = h.countDropped("oak_boat");
        boolean drops = after == before + 1 && boat.dead;

        h.expect("★A 船在水里上浮（20 刻后 y=" + String.format("%.3f", boat.y) + " > " + (y - 0.5) + "）", floats);
        h.expect("★B 双桨前进：10 刻内沿朝向位移 " + String.format("%.3f", dz) + " 格（> 0.2）", forward);
        h.expect("★C 单桨转向：5 刻内 yaw 变化 " + String.format("%.2f", dyaw) + "°（> 1）", turns);
        h.expect("★D 上船 + paddle_boat(0x22) 生效：passenger=" + boat.passengerEid
                + " paddleLeft=" + boat.paddleLeft + " paddleRight=" + boat.paddleRight, mounted && pkt);
        h.expect("★E 破坏掉回 oak_boat（" + before + " → " + after + "）", drops);

        FarmHarness.teardownAll();
        h.report("#62 船实体");
    }

    private static void dispatch(NetworkHandler p, int id, java.util.function.Consumer<PacketBuffer> body) {
        io.netty.buffer.ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        body.accept(pb);
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("handlePlay",
                    ChannelHandlerContext.class, PacketBuffer.class, int.class);
            m.setAccessible(true);
            m.invoke(p, null, pb, id);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 handlePlay(0x" + Integer.toHexString(id) + ") 失败", e);
        } finally {
            buf.release();
        }
    }

    private TestBoat() {}
}
