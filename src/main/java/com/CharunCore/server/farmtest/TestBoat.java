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

        // ── E 破坏掉回船物品（并自动解除乘客骑乘） ──
        int before = h.countDropped("oak_boat");
        boat.breakBoat();
        int after = h.countDropped("oak_boat");
        boolean drops = after == before + 1 && boat.dead && p.riddenEntity == null;

        // ── F 放船：0x40 对着水面放竹筏 & 0x3F 对着地面不浮空且不重复放两艘 ──
        p.gameMode = 1;
        p.heldItemSlot = 0;
        p.data.inventoryIds[36] = com.CharunCore.server.utils.BlockManager.getItemIdByName("bamboo_raft");
        p.data.inventoryCounts[36] = 1;
        p.x = x + 0.5; p.y = y + 1.0; p.z = z - 2.0; p.yaw = 0.0f; p.pitch = 45.0f;
        int boatsBefore = EntityManager.getEntities().values().stream().filter(e -> e instanceof BoatEntity).mapToInt(e -> 1).sum();
        dispatch(p, 0x40, pb -> { pb.writeVarInt(0); pb.writeVarInt(1); });
        BoatEntity raft = EntityManager.getEntities().values().stream()
                .filter(e -> e instanceof BoatEntity).map(e -> (BoatEntity) e)
                .reduce((a, b) -> b).orElse(null);
        boolean placedWater = raft != null && "bamboo_raft".equals(raft.variant) && raft.y > y + 0.5 && raft.y < y + 1.2;

        // 测试 0x3F 对着地面石头 + 紧接补发 0x40 只放 1 艘且高度贴地 (stone 在 y-1 => top = y)
        int boatsMid = EntityManager.getEntities().values().stream().filter(e -> e instanceof BoatEntity).mapToInt(e -> 1).sum();
        p.data.inventoryIds[36] = com.CharunCore.server.utils.BlockManager.getItemIdByName("oak_boat");
        p.data.inventoryCounts[36] = 1;
        long packedGround = (((long) (x & 0x3FFFFFF)) << 38) | (((long) ((z + 3) & 0x3FFFFFF)) << 12) | ((y - 1) & 0xFFFL);
        dispatch(p, 0x3F, pb -> {
            pb.writeVarInt(0);
            pb.getBuffer().writeLong(packedGround);
            pb.writeVarInt(1); // top face -> fp.y = y
            pb.writeFloat(0.5f); pb.writeFloat(1.0f); pb.writeFloat(0.5f);
            pb.writeBoolean(false);
            pb.writeBoolean(false);
            pb.writeVarInt(2);
        });
        dispatch(p, 0x40, pb -> { pb.writeVarInt(0); pb.writeVarInt(3); });
        int boatsAfterGround = EntityManager.getEntities().values().stream().filter(e -> e instanceof BoatEntity).mapToInt(e -> 1).sum();
        BoatEntity groundBoat = EntityManager.getEntities().values().stream()
                .filter(e -> e instanceof BoatEntity).map(e -> (BoatEntity) e)
                .reduce((a, b) -> b).orElse(null);
        boolean placedGround = (boatsAfterGround == boatsMid + 1) && groundBoat != null
                && Math.abs(groundBoat.y - y) < 0.1;

        // ── G 开船(0x21 vehicle_move 同步船体+乘客) & 断线清理乘客 ──
        boolean driveAndDismountOk = false;
        if (raft != null) {
            p.riddenEntity = raft;
            raft.mount(p.eid);
            double tx = raft.x + 3.0, ty = raft.y, tz = raft.z + 2.0;
            dispatch(p, 0x21, pb -> {
                pb.writeDouble(tx); pb.writeDouble(ty); pb.writeDouble(tz);
                pb.writeFloat(45.0f); pb.writeFloat(0.0f);
                pb.writeBoolean(false);
            });
            boolean moved = Math.abs(raft.x - tx) < 1e-6 && Math.abs(p.x - tx) < 1e-6 && raft.isClientDriven();
            dispatch(p, 0x2A, pb -> pb.getBuffer().writeByte(0x20)); // Shift 下船
            boolean dismounted = p.riddenEntity == null && raft.passengerEid == -1;
            // 断线清理占用
            p.riddenEntity = raft;
            raft.mount(p.eid);
            try {
                p.channelInactive(null);
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
            boolean cleanupOnQuit = p.riddenEntity == null && raft.passengerEid == -1;
            driveAndDismountOk = moved && dismounted && cleanupOnQuit;
        }

        h.expect("★A 船在水里上浮（20 刻后 y=" + String.format("%.3f", boat.y) + " > " + (y - 0.5) + "）", floats);
        h.expect("★B 双桨前进：10 刻内沿朝向位移 " + String.format("%.3f", dz) + " 格（> 0.2）", forward);
        h.expect("★C 单桨转向：5 刻内 yaw 变化 " + String.format("%.2f", dyaw) + "°（> 1）", turns);
        h.expect("★D 上船 + paddle_boat(0x22) 生效：passenger=" + boat.passengerEid
                + " paddleLeft=" + boat.paddleLeft + " paddleRight=" + boat.paddleRight, mounted && pkt);
        h.expect("★E 破坏掉回 oak_boat 并解除乘客骑乘（" + before + " → " + after + "）", drops);
        h.expect("★F1 对水面发 use_item(0x40) 可放置 bamboo_raft 于水面", boatsBefore >= 0 && placedWater);
        h.expect("★F2 对地面 0x3F+0x40 仅生成 1 艘船且贴地不悬空", placedGround);
        h.expect("★G 0x21 开船同步船/乘客位置 + Shift 下船 + 断线释放船乘客位", driveAndDismountOk);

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
