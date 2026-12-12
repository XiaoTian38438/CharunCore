package com.CharunCore.server.world.entity;

import com.CharunCore.server.network.NetworkHandler;

/**
 * 风弹投射物：{@code wind_charge}（玩家投掷，高击退发射，不伤方格）与
 * {@code breeze_wind_charge}（旋风人发射，击退 + 轻伤 + 风爆音效）。
 */
public class WindChargeEntity extends Entity {

    public LivingEntity mobOwner;
    public NetworkHandler playerOwner;
    public final boolean fromBreeze;
    private int life = 0;

    public WindChargeEntity(int id, double x, double y, double z,
                            double vx, double vy, double vz, boolean fromBreeze) {
        super(id, 0, x, y, z);
        this.fromBreeze = fromBreeze;
        this.typeName = fromBreeze ? "breeze_wind_charge" : "wind_charge";
        this.noPhysics = true;
        this.width = 0.3125;
        this.height = 0.3125;
        this.vx = vx;
        this.vy = vy;
        this.vz = vz;
    }

    @Override
    public void tick() {
        life++;
        if (life > 200) {
            remove();
            return;
        }
        double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
        int steps = Math.max(1, Math.min(8, (int) Math.ceil(speed / 0.35)));
        double sx = vx / steps, sy = vy / steps, sz = vz / steps;
        for (int i = 0; i < steps; i++) {
            double nx = x + sx, ny = y + sy, nz = z + sz;
            Object hit = findHit(nx, ny, nz);
            if (hit != null) {
                x = nx; y = ny; z = nz;
                burst(hit);
                return;
            }
            if (isSolidAt(nx, ny, nz)) {
                x = nx; y = ny; z = nz;
                burst(null);
                return;
            }
            x = nx; y = ny; z = nz;
        }
    }

    private Object findHit(double nx, double ny, double nz) {
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof LivingEntity living)) continue;
            if (living.dim != this.dim || living.deathTime > 0 || living.health <= 0) continue;
            if (life < 4 && mobOwner == living) continue;
            double hw = living.width / 2.0 + 0.35;
            if (nx >= living.x - hw && nx <= living.x + hw
                    && nz >= living.z - hw && nz <= living.z + hw
                    && ny >= living.y - 0.25 && ny <= living.y + living.height + 0.25) {
                return living;
            }
        }
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.isDead || p.gameMode == 3 || p.currentDim != this.dim) continue;
            if (life < 4 && playerOwner == p) continue;
            if (Math.abs(nx - p.x) <= 0.65 && Math.abs(nz - p.z) <= 0.65
                    && ny >= p.y - 0.25 && ny <= p.y + 2.0) {
                return p;
            }
        }
        return null;
    }

    private void burst(Object directHit) {
        String sound = fromBreeze ? "minecraft:entity.breeze.wind_burst"
                : "minecraft:entity.wind_charge.wind_burst";
        NetworkHandler.broadcastSoundAt(dim, x, y, z, sound, 1.0f, 1.0f);
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx != null && p.currentDim == dim) {
                p.sendParticle("minecraft:gust_emitter_small", x, y, z, 4, 0.2, 0.2, 0.2, 0.0);
            }
        }
        if (fromBreeze) {
            if (directHit instanceof NetworkHandler hp) hp.damagePlayer(1.0f, "mob", x, z);
            else if (directHit instanceof LivingEntity hl) hl.damage(1.0f, "mob");
        }
        double radius = fromBreeze ? 3.0 : 3.5;
        double pushScale = fromBreeze ? 0.6 : 1.05;
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof LivingEntity living)) continue;
            if (living.dim != dim || living.deathTime > 0) continue;
            double dx = living.x - x, dy = (living.y + 0.5) - y, dz = living.z - z;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d > radius || d < 1e-4) continue;
            double str = (1.0 - d / radius) * pushScale;
            double kr = (living instanceof MobEntity m) ? m.knockbackResistance() : 0.0;
            double eff = str * (1.0 - kr);
            living.vx += (dx / d) * eff;
            living.vy = Math.max(living.vy, 0.35 + eff * 0.45);
            living.vz += (dz / d) * eff;
            living.onGround = false;
        }
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.isDead || p.gameMode == 3 || p.currentDim != dim) continue;
            double dx = p.x - x, dy = (p.y + 0.5) - y, dz = p.z - z;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d > radius) continue;
            if (d < 1e-4) d = 0.1;
            double str = (1.0 - d / radius) * pushScale;
            p.knockback((dx / d) * str * 0.55, (dz / d) * str * 0.55, 0.45 + str * 0.45);
        }
        remove();
    }
}
