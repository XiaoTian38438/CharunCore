package com.CharunCore.server.world.entity;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.ExplosionEngine;

/**
 * 火球投射物: 恶魂的 fireball(命中后爆炸并破坏方块) 与烈焰人的 small_fireball(不爆炸, 点燃目标)。
 * 直线飞行、无重力, 与原版 FireballProjectile 一致。
 */
public class FireballEntity extends Entity {

    private static final double DRAG = 0.99;

    /** 发射者(只会是恶魂/烈焰人这类生物, 不是玩家)。 */
    public LivingEntity owner;
    public double baseDamage = 4.0;
    /** true = 恶魂大火球: 命中方块/实体后以威力 1 引爆并可破坏方块。 */
    public final boolean explodes;
    /** 命中后点燃目标的刻数(烈焰人火球的主要威胁来源)。 */
    public int fireTicks = 100;

    private int life = 0;

    public FireballEntity(int id, double x, double y, double z,
                          double vx, double vy, double vz, boolean explodes) {
        super(id, 0, x, y, z);
        this.typeName = explodes ? "fireball" : "small_fireball";
        this.explodes = explodes;
        this.noPhysics = true;
        this.width = explodes ? 1.0 : 0.5;
        this.height = explodes ? 1.0 : 0.5;
        this.vx = vx;
        this.vy = vy;
        this.vz = vz;
    }

    @Override
    public void tick() {
        life++;
        if (life > 600) {
            remove();
            return;
        }

        double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
        int steps = Math.max(1, Math.min(8, (int) Math.ceil(speed / 0.3)));
        double sx = vx / steps, sy = vy / steps, sz = vz / steps;

        for (int i = 0; i < steps; i++) {
            double nx = x + sx, ny = y + sy, nz = z + sz;

            Object hit = findEntityHit(nx, ny, nz);
            if (hit != null) {
                onHit(hit);
                return;
            }
            if (isSolidAt(nx, ny, nz)) {
                detonate();
                return;
            }
            x = nx; y = ny; z = nz;
        }

        vx *= DRAG;
        vy *= DRAG;
        vz *= DRAG;
    }

    private Object findEntityHit(double nx, double ny, double nz) {
        Object best = null;
        double bestSq = Double.MAX_VALUE;
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof LivingEntity living)) continue;
            if (living.dim != this.dim) continue;
            if (living.deathTime > 0 || living.health <= 0) continue;
            if (life < 3 && owner != null
                && Math.abs(living.x - owner.x) < 2.0
                && Math.abs(living.z - owner.z) < 2.0) continue;

            double hw = living.width / 2.0 + 0.4;
            if (nx < living.x - hw || nx > living.x + hw) continue;
            if (nz < living.z - hw || nz > living.z + hw) continue;
            if (ny < living.y - 0.4 || ny > living.y + living.height + 0.4) continue;

            double dx = nx - living.x, dy = ny - living.y, dz = nz - living.z;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq < bestSq) { bestSq = sq; best = living; }
        }
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.isDead || p.gameMode == 3) continue;
            if (p.currentDim != this.dim) continue;
            if (life < 3 && owner != null
                && Math.abs(p.x - owner.x) < 2.0
                && Math.abs(p.z - owner.z) < 2.0) continue;
            double hw = 0.6;
            if (nx < p.x - hw || nx > p.x + hw) continue;
            if (nz < p.z - hw || nz > p.z + hw) continue;
            if (ny < p.y - 0.4 || ny > p.y + 1.8 + 0.4) continue;
            double dx = nx - p.x, dy = ny - p.y, dz = nz - p.z;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq < bestSq) { bestSq = sq; best = p; }
        }
        return best;
    }

    private void onHit(Object target) {
        if (target instanceof NetworkHandler player) {
            int dmg = (int) Math.ceil(baseDamage);
            player.damagePlayer(dmg, "fireball", x, z);
            if (fireTicks > 0 && !player.isDead) player.ignite(fireTicks);
            double horiz = Math.sqrt(vx * vx + vz * vz);
            if (horiz > 0.001 && !player.isDead) {
                player.knockback(vx / horiz * 0.8, vz / horiz * 0.8, 0.3);
            }
            detonate();
            return;
        }
        if (target instanceof LivingEntity living) {
            living.damage((float) baseDamage, "fireball");
            if (fireTicks > 0) living.fireTicks = Math.max(living.fireTicks, fireTicks);
            double horiz = Math.sqrt(vx * vx + vz * vz);
            if (horiz > 0.001 && !(living instanceof EnderDragonEntity)) {
                living.vx += vx / horiz * 0.8;
                living.vz += vz / horiz * 0.8;
            }
            detonate();
        }
    }

    /** 恶魂火球爆炸(威力 1, 可破坏方块); 烈焰人小火焰球只发出撞击音效。 */
    private void detonate() {
        if (explodes) {
            ExplosionEngine.explode(this.dim, x, y, z, 1.0f, true);
        } else {
            NetworkHandler near = nearestListener();
            if (near != null) {
                near.sendSoundAt("minecraft:entity.small_fireball.hit",
                    x, y, z, 1.0f, 1.0f);
            }
        }
        remove();
    }

    private NetworkHandler nearestListener() {
        NetworkHandler best = null;
        double bestSq = Double.MAX_VALUE;
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.currentDim != this.dim) continue;
            double dx = p.x - x, dy = p.y - y, dz = p.z - z;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq < bestSq) { bestSq = sq; best = p; }
        }
        return best;
    }
}
