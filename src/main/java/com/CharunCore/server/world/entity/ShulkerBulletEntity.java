package com.CharunCore.server.world.entity;

import com.CharunCore.server.network.NetworkHandler;

/**
 * 潜影贝子弹（shulker_bullet）。命中玩家施加漂浮(Levitation)，命中生物同样生效，
 * 本身不造成生命值伤害 —— 与原版一致。飞行可被方块阻挡后消失。
 */
public class ShulkerBulletEntity extends Entity {

    private static final double DRAG = 0.99;

    public LivingEntity owner;
    /** 漂浮效果等级与时长(原版 10 秒 = 200 刻)。 */
    public int levitationAmplifier = 0;
    public int levitationTicks = 200;

    private int life = 0;

    public ShulkerBulletEntity(int id, double x, double y, double z,
                               double vx, double vy, double vz) {
        super(id, 0, x, y, z);
        this.typeName = "shulker_bullet";
        this.noPhysics = true;
        this.width = 0.3;
        this.height = 0.3;
        this.vx = vx;
        this.vy = vy;
        this.vz = vz;
    }

    @Override
    public void tick() {
        life++;
        if (life > 200) { remove(); return; }

        double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
        int steps = Math.max(1, Math.min(8, (int) Math.ceil(speed / 0.3)));
        double sx = vx / steps, sy = vy / steps, sz = vz / steps;

        for (int i = 0; i < steps; i++) {
            double nx = x + sx, ny = y + sy, nz = z + sz;
            Object hit = findEntityHit(nx, ny, nz);
            if (hit != null) { onHit(hit); return; }
            if (isSolidAt(nx, ny, nz)) { remove(); return; }
            x = nx; y = ny; z = nz;
        }
        vx *= DRAG; vy *= DRAG; vz *= DRAG;
    }

    private Object findEntityHit(double nx, double ny, double nz) {
        Object best = null;
        double bestSq = Double.MAX_VALUE;
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof LivingEntity living) || living == owner) continue;
            if (living.dim != this.dim) continue;
            if (living.deathTime > 0 || living.health <= 0) continue;
            double hw = living.width / 2.0 + 0.3;
            if (Math.abs(nx - living.x) > hw || Math.abs(nz - living.z) > hw) continue;
            if (ny < living.y - 0.3 || ny > living.y + living.height + 0.3) continue;
            double dx = nx - living.x, dy = ny - living.y, dz = nz - living.z;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq < bestSq) { bestSq = sq; best = living; }
        }
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.isDead || p.gameMode == 3) continue;
            if (p.currentDim != this.dim) continue;
            double hw = 0.6;
            if (Math.abs(nx - p.x) > hw || Math.abs(nz - p.z) > hw) continue;
            if (ny < p.y - 0.3 || ny > p.y + 1.8 + 0.3) continue;
            double dx = nx - p.x, dy = ny - p.y, dz = nz - p.z;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq < bestSq) { bestSq = sq; best = p; }
        }
        return best;
    }

    private void onHit(Object target) {
        if (target instanceof NetworkHandler player) {
            player.addEffect("levitation", levitationAmplifier, levitationTicks);
        } else if (target instanceof LivingEntity living) {
            living.applyLevitation(levitationAmplifier, levitationTicks);
        }
        remove();
    }
}
