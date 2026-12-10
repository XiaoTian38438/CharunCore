package com.CharunCore.server.world.entity;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 烟花火箭实体 (minecraft:firework_rocket)。
 * 支持两种模式：
 * 1) 附着在正在鞘翅滑翔的玩家身上（attachedPlayer != null），通过元数据 index 9 绑定玩家 eid，
 *    使客户端与服务端同步推进火箭寿命并在结束时引爆；
 * 2) 从方块表面或发射器射出的自由飞行火箭，竖直加速升空并在寿命到期或碰撞方块后引爆。
 */
public class FireworkRocketEntity extends Entity {

    public final NetworkHandler attachedPlayer;
    public final int attachedEntityId;
    public final boolean shotAtAngle;
    public final int itemId;
    public int life = 0;
    public final int lifetime;

    public FireworkRocketEntity(int id, NetworkHandler shooter, double x, double y, double z,
                                double vx, double vy, double vz,
                                NetworkHandler attachedPlayer, int flightDuration, boolean shotAtAngle) {
        super(id, 0, x, y, z);
        this.typeName = "firework_rocket";
        this.noPhysics = true;
        this.width = 0.25;
        this.height = 0.25;
        this.vx = vx;
        this.vy = vy;
        this.vz = vz;
        this.attachedPlayer = attachedPlayer;
        this.attachedEntityId = attachedPlayer != null ? attachedPlayer.eid : -1;
        this.shotAtAngle = shotAtAngle;
        this.itemId = Math.max(0, BlockManager.getItemIdByName("firework_rocket"));
        int dur = Math.max(1, flightDuration);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        this.lifetime = 10 * dur + rng.nextInt(6) + rng.nextInt(7);
        if (attachedPlayer != null) {
            this.dim = attachedPlayer.currentDim;
        } else if (shooter != null) {
            this.dim = shooter.currentDim;
        }
    }

    @Override
    public void tick() {
        if (attachedPlayer != null) {
            if (attachedPlayer.ctx == null && attachedPlayer.isDead) {
                remove();
                return;
            }
            if (attachedPlayer.currentDim != this.dim) {
                remove();
                return;
            }
            this.x = attachedPlayer.x;
            this.y = attachedPlayer.y + 0.5;
            this.z = attachedPlayer.z;
        } else {
            if (!shotAtAngle) {
                vx *= 1.15;
                vz *= 1.15;
                vy += 0.04;
            }
            double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
            int steps = Math.max(1, Math.min(8, (int) Math.ceil(speed / 0.35)));
            double sx = vx / steps, sy = vy / steps, sz = vz / steps;
            for (int i = 0; i < steps; i++) {
                double nx = x + sx, ny = y + sy, nz = z + sz;
                if (isSolidAt(nx, ny, nz)) {
                    explode();
                    return;
                }
                x = nx; y = ny; z = nz;
            }
        }

        life++;
        if (life > lifetime || y > 1024 || y < -128) {
            explode();
        }
    }

    public void explode() {
        EntityManager.broadcastEntityEvent(this, (byte) 17);
        EntityManager.broadcastSoundAt(this, "minecraft:entity.firework_rocket.blast", 3.0f, 1.0f);
        remove();
    }
}
