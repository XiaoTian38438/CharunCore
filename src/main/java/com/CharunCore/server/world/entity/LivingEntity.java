package com.CharunCore.server.world.entity;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.plugin.event.EventManager;
import com.CharunCore.server.plugin.event.events.EntityDamageEvent;

public class LivingEntity extends Entity {
    public float maxHealth = 20.0f;
    public int attackTime = 0;
    public int invulnTicks = 0;
    public String lastDamageSource = null;
    public NetworkHandler lastAttacker = null;
    /** 生物互敌: 最近一次攻击本实体的生物 + 剩余仇恨刻数(原版 Mob 的 retaliation target)。 */
    public MobEntity lastAttackerMob = null;
    public int mobAggroTicks = 0;

    public LivingEntity(int id, int type, double x, double y, double z) {
        super(id, type, x, y, z);
    }

    /** 漂浮(潜影蟹子弹施加): >0 为剩余生效刻数。 */
    public int levitationTicks = 0;
    public int levitationAmplifier = 0;

    public void applyLevitation(int amplifier, int ticks) {
        levitationTicks = Math.max(levitationTicks, ticks);
        levitationAmplifier = Math.max(levitationAmplifier, amplifier);
    }

    public void damage(float amount, String source) {
        if (deathTime > 0) return;
        if (invulnTicks > 0 && !"fall".equals(source) && !"void".equals(source)) return;
        var damageEvent = EventManager.INSTANCE.fire(
                new EntityDamageEvent(this, amount, source));
        if (damageEvent.isCancelled()) return;
        amount = damageEvent.getAmount();
        if (amount <= 0) return;
        this.health -= amount;
        this.hurtTime = 10;
        this.invulnTicks = 10;
        this.lastDamageSource = source;
        EntityManager.broadcastEntityHurt(this);
        if (this.health <= 0) {
            this.health = 0;
            this.deathTime = 1;
            var deathEvt = EventManager.INSTANCE.fire(
                    new com.CharunCore.server.plugin.event.events.EntityDeathEvent(this, 0));
            EntityManager.broadcastEntityDeath(this);
            onDeath();
        }
    }

    /**
     * attacker 非空时写入仇恨, 供生物互敌还手(原版 Mob.doHurtTarget -> setTarget)。
     * 必须先记仇恨再调 2 参版本: 子类(MobEntity)覆盖的是 2 参方法, 逃跑/激怒/末影人瞬移
     * 等反应都在那里, 直接复制基体逻辑会把这些反应整个跳过。
     */
    public void damage(float amount, String source, MobEntity attacker) {
        if (attacker != null && attacker != this) {
            this.lastAttackerMob = attacker;
            this.mobAggroTicks = 60;
        }
        damage(amount, source);
    }

    protected void onDeath() {
    }

    @Override
    public void tick() {
        super.tick();
        if (levitationTicks > 0) {
            levitationTicks--;
            // 原版: 漂浮期间竖直速度固定为 0.2*(等级+1) 向上, 且不受重力影响
            this.vy = 0.2 * (levitationAmplifier + 1);
            this.onGround = false;
            if (levitationTicks <= 0) levitationAmplifier = 0;
        }
        // 气泡柱对生物同样生效(生物被冲上电梯是经验塔/刷怪塔的常见需求)
        int bubble = com.CharunCore.server.world.FluidEngine.bubbleColumnForce(dim, x, y, z);
        if (bubble > 0) { this.vy = 0.38; this.onGround = false; }
        else if (bubble < 0) { this.vy = -0.30; this.onGround = false; }
        if (invulnTicks > 0) invulnTicks--;
        if (mobAggroTicks > 0) mobAggroTicks--;
        if (attackTime > 0) attackTime--;
        if (fireTicks > 0 && fireTicks % 20 == 0) {
            damage(1.0f, "fire");
        }
        if (isInFluid("lava")) {
            fireTicks = Math.max(fireTicks, 160);
            damage(4.0f, "lava");
        }
    }
}
