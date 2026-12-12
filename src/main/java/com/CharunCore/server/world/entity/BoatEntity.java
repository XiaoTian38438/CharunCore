package com.CharunCore.server.world.entity;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.network.NetworkHandler;

/**
 * 船实体（#62 从零补齐）。
 *
 * <p>此前 `oak_boat` 等物品放下只会生成一个**裸 `Entity`**（`typeName` = 物品名、`type` = 0），
 * 既没有浮力也没有划桨、更不能骑 ⇒ "船放下去是个不动的模型"。
 *
 * <p>物理模型（对齐原版 `Boat`）：
 * <ul>
 *   <li><b>水里</b>：浮力上浮（净 +0.02/刻）、水平阻力 0.9、限速 0.4；</li>
 *   <li><b>陆上</b>：重力与摩擦走基类 `Entity.tick()`，限速 0.2；</li>
 *   <li><b>划桨</b>：`paddle_boat`(0x22) 给左右两支桨；**两支同划** = 沿朝向加速，
 *       **只划一支** = 转向（每刻 ±2°）—— 这就是原版的"单桨打转"手感；</li>
 *   <li><b>骑乘</b>：右键上船（`set_passengers` 0x69），潜行下船；</li>
 *   <li><b>破坏</b>：左键一下掉回船物品（原版船没有耐久）。</li>
 * </ul>
 */
public class BoatEntity extends Entity {

    /** 物品名（oak_boat / birch_boat / … / bamboo_raft），也是掉落的物品名。 */
    public String variant;
    /** 当前骑乘者 entity id（-1 = 空）。 */
    public int passengerEid = -1;
    /** 本刻划桨输入（来自 `paddle_boat` 0x22）。 */
    public boolean paddleLeft, paddleRight;
    /** 最近收到客户端 `vehicle_move`(0x21) 的世界 tick（客户端驱动时不做服务端物理回扯）。 */
    public volatile long lastClientMoveTick = Long.MIN_VALUE / 2;
    public boolean dead = false;

    public BoatEntity(int id, String variant, double x, double y, double z) {
        super(id, 0, x, y, z);
        this.variant = variant;
        this.typeName = variant;
        // 原版船碰撞箱 1.375 × 0.5625
        this.width = 1.375;
        this.height = 0.5625;
        this.noPhysics = false;      // 走基类的重力/水阻/碰撞/上台阶
    }

    public void markClientDriven() {
        this.lastClientMoveTick = com.CharunCore.server.Main.worldAge;
    }

    public boolean isClientDriven() {
        return passengerEid >= 0 && (com.CharunCore.server.Main.worldAge - lastClientMoveTick) <= 10;
    }

    @Override
    public void tick() {
        if (dead) return;
        if (!isClientDriven()) {
            boolean inWater = isInFluid("water");

            // ── 浮力：基类在水里是 -0.02/刻，船要净上浮 ──
            if (inWater) {
                vy += 0.04;
                if (vy > 0.1) vy = 0.1;
            }

            // ── 划桨 ──
            int strokes = (paddleLeft ? 1 : 0) + (paddleRight ? 1 : 0);
            if (strokes > 0) {
                double rad = Math.toRadians(yaw);
                // 项目 yaw 约定：0 = 南(+z)，90 = 西(-x)（见 BlockStateHelper.horizontalFacing）
                double ax = -Math.sin(rad) * 0.04 * strokes;
                double az =  Math.cos(rad) * 0.04 * strokes;
                vx += ax;
                vz += az;
                // 单桨 → 转向（原版"只划一边会打转"）
                if (paddleLeft != paddleRight) yaw += paddleLeft ? -2.0f : 2.0f;
            } else if (inWater) {
                vx *= 0.9;
                vz *= 0.9;
            }

            // ── 限速 ──
            double sp = Math.hypot(vx, vz);
            double max = inWater ? 0.40 : 0.20;
            if (sp > max) {
                vx = vx / sp * max;
                vz = vz / sp * max;
            }

            super.tick();
        }
        syncPassengerPos();
    }

    /** 同步乘客玩家位置（让区块加载/距离追踪与船体一致，避免开远后被 0x4B 卸载）。 */
    private void syncPassengerPos() {
        if (passengerEid < 0) return;
        for (com.CharunCore.server.network.NetworkHandler h
                : com.CharunCore.server.network.NetworkHandler.players.values()) {
            if (h.eid == passengerEid && h.riddenEntity == this) {
                h.syncPassengerPosition(this.x, this.y + 0.5, this.z);
                return;
            }
        }
    }

    /** 玩家上船（由 NetworkHandler 调用，负责发 set_passengers）。 */
    public void mount(int eid) {
        this.passengerEid = eid;
        this.paddleLeft = this.paddleRight = false;
    }

    /** 玩家下船。 */
    public void dismount() {
        this.passengerEid = -1;
        this.paddleLeft = this.paddleRight = false;
    }

    /** 左键破坏：解除骑乘、掉回船物品并移除实体（原版船一击即碎）。 */
    public void breakBoat() {
        if (dead) return;
        dead = true;
        if (passengerEid >= 0) {
            for (com.CharunCore.server.network.NetworkHandler h
                    : com.CharunCore.server.network.NetworkHandler.players.values()) {
                if (h.eid == passengerEid && h.riddenEntity == this) {
                    h.riddenEntity = null;
                    break;
                }
            }
            com.CharunCore.server.network.NetworkHandler.broadcastSetPassengers(this.id, new int[0]);
            passengerEid = -1;
        }
        String item = variant == null ? "oak_boat" : variant;
        int itemId = BlockManager.getItemIdByName(item);
        if (itemId > 0) {
            EntityManager.spawnItemDrop(x, y + 0.2, z, itemId, 1, null);
        }
        EntityManager.removeEntity(this.id);
    }
}
