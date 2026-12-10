package com.CharunCore.server.world.entity;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;

public class Entity {
    public int id;
    public int type;
    public double x, y, z;
    /** 上一次同步给客户端的位置/朝向, 供 rel_entity_move 增量编码。 */
    public transient double prevX, prevY, prevZ;
    /** 本 tick 相对上一次同步的位置增量(syncTracking 每 tick 计算一次)。 */
    public transient double dxMove, dyMove, dzMove;
    /** 本 tick 是否需要以 full teleport(0x23) 同步(位移过大或朝向变化)。 */
    public transient boolean needsTeleport = false;
    /** 本 tick yaw 是否变化(是否发送 head_rotation 0x51)。 */
    public transient boolean needHeadRot = false;
    /** 是否已至少同步过一次位置(用于静止实体跳过重复发包)。 */
    public transient boolean syncedOnce = false;
    /**
     * 客户端"自己跑物理"的实体（掉落物）专用的**上次同步位置**。
     *
     * <p>★★★ 这类实体的位置增量必须是**自上次同步以来的累计位移**，不能是"本 tick 位移"：
     * 客户端对掉落物跑自己的流体/重力物理，`rel_entity_move` 是相对**客户端当前位置**叠加的，
     * 每 tick 发一次等于把位移算两遍 ⇒ 客户端冲过头 → 下一次同步又拉回 ⇒ "水中掉落物来回抽搐"。
     */
    public transient double syncX, syncY, syncZ;
    /** 本 tick 计算好的"待发送累计位移"（掉落物用）。 */
    public transient double syncDx, syncDy, syncDz;
    /** 本 tick 是否需要发送掉落物的位置同步。 */
    public transient boolean syncDue = false;
    public float yaw, pitch;
    public float prevYaw, prevPitch;
    public boolean onGround;
    public double vx, vy, vz;
    public float health = 20.0f;
    public int airTicks = 300;
    public int fireTicks = 0;
    /** 原版 "Tags": /tag 与 /summon 的 NBT 都可读写, 用于命令/地图逻辑标记实体。 */
    public final java.util.List<String> tags = new java.util.ArrayList<>();
    private int fireDamageTickCounter = 0;  // 着火伤害计时：每 20 tick 造 1 点火伤
    public float fallDistance = 0;
    public int hurtTime = 0;
    public int deathTime = 0;
    public DimensionType dim = DimensionType.OVERWORLD;
    public double width = 0.6;
    public double height = 1.8;
    /** 【#177】飞行生物：跳过重力（由 AI 直接给 `vy`）。 */
    public boolean noGravity = false;

    public boolean noPhysics = false;
    public String typeName = null;
    /** TNT 实体剩余引信刻数 (-1 = 非点燃 TNT)。 */
    public int tntFuse = -1;

    public Entity(int id, int type, double x, double y, double z) {
        this.id = id;
        this.type = type;
        this.x = x; this.y = y; this.z = z;
    }

    /**
     * 该位置是否阻挡移动（实体碰撞、寻路、上台阶、窒息判定的统一谓词）。
     *
     * <h2>【#12 修复】判据从"硬编码方块名白名单"改为**原版碰撞形状数据**</h2>
     * 原版 {@code WalkNodeEvaluator.isBlocked} / {@code Entity.collides} 的判据是
     * <b>该方块的碰撞箱是否为空</b>：草、花、树苗、蘑菇、作物、藤蔓、海草、火把、水、岩浆
     * 都是"无碰撞箱"→ 可穿过；台阶/楼梯/栅栏/玻璃/树叶有碰撞箱 → 阻挡。
     *
     * <p>旧实现手写了一份白名单，**漏了 38 类装饰方块**（实测 {@code Probe12} 对 65 项
     * 装饰方块的判定：38 项"无碰撞箱却被判成实心"）—— 郁金香/雏菊/牡丹/向日葵/丁香/玫瑰丛、
     * 甘蔗、各种蘑菇与菌类、下界苗/菌索、垂滴叶、洞穴藤蔓/垂泪藤/缠怨藤、发光地衣、幽匿脉络、
     * 垂根、海草、海带、甜浆果丛、小麦/胡萝卜/土豆/甜菜根、落叶、野花……
     * 后果正是实机看到的"生物 AI 把草等装饰物看成完整方块"（绕路/卡住/原地打转）。
     * 反向还漏了一处：荷叶有碰撞箱却被判成可穿过（原版可站上去）。
     *
     * <p>兜底：碰撞形状表载入失败时回退到 {@link BlockStateHelper#isSolidOpaque} 的近似判定，
     * 否则"一切皆可穿过"会让所有实体掉出世界。
     */
    protected boolean isSolidAt(double wx, double wy, double wz) {
        int state = WorldManager.getBlockState(dim, (int) Math.floor(wx), (int) Math.floor(wy), (int) Math.floor(wz));
        if (state == 0) return false;
        String n = BlockStateHelper.getName(state);
        if (n == null) return false;
        if (BlockManager.collisionShapesLoaded()) {
            return BlockManager.hasCollision(n);
        }
        return BlockStateHelper.isSolidOpaque(state);
    }

    protected boolean collidesHorizontally(double nx, double nz) {
        double half = width / 2.0;
        for (double oy = 0.05; oy < height; oy += Math.max(0.5, height / 2.0)) {
            for (double ox = -half; ox <= half; ox += half * 2) {
                for (double oz = -half; oz <= half; oz += half * 2) {
                    if (isSolidAt(nx + ox, y + oy, nz + oz)) return true;
                }
            }
        }
        return false;
    }

    /**
     * 【生电 F6】水流推力: 处于流动水中时沿下游方向加速(原版
     * {@code Entity.updateFluidHeightAndDoFluidPushing} 的等价实现)。
     *
     * <p>必须在 AI 之后调用 —— 本引擎的生物 AI 直接覆写 vx/vz, 若在 AI 之前施加推力
     * 会被整段丢弃(表现就是"水流冲不动怪")。
     */
    public void applyFluidPush() {
        if (noPhysics) return;
        if (isInFluid("water")) {
            double[] flow = com.CharunCore.server.world.FluidEngine.flowVector(
                    dim, (int) Math.floor(x), (int) Math.floor(y + 0.1), (int) Math.floor(z));
            if (flow != null) {
                vx += flow[0] * WATER_PUSH;
                vz += flow[2] * WATER_PUSH;
            }
        }
    }

    /** 原版 water 的 getFluidMotionScale ≈ 0.014; 本引擎的阻力模型下取 0.07 才能到
     *  原版量级的下游速度(约 1 格/秒), 否则水流冲怪慢到看不出效果。 */
    public static final double WATER_PUSH = 0.07;

    /**
     * 落地音效（原版 `LivingEntity.causeFallDamage` 三连音里的前两个）。
     *
     * <p>① `getFallDamageSound(dmg)` = {@code dmg > 4 ? generic.big_fall : generic.small_fall}，音量/音高 1.0；
     * ② `playBlockFallSound()`：取 `floor(y - 0.2)` 那一格，非空气则播它的 `fall` 音，
     *    音量 ×0.5、音高 ×0.75（`SoundType.getVolume()/getPitch()` 未入表，按 1.0 计）。
     */
    private void playFallSounds(int dmg) {
        String fallDmg = dmg > 4 ? "minecraft:entity.generic.big_fall"
                                 : "minecraft:entity.generic.small_fall";
        com.CharunCore.server.network.NetworkHandler.broadcastSoundAt(dim, x, y, z, fallDmg, 1.0f, 1.0f);

        int bx = (int) Math.floor(x);
        int by = (int) Math.floor(y - 0.2);
        int bz = (int) Math.floor(z);
        int st = com.CharunCore.server.world.WorldManager.getBlockState(dim, bx, by, bz);
        String name = com.CharunCore.server.utils.BlockStateHelper.getName(st);
        if (name == null || "air".equals(name) || "cave_air".equals(name)) return;
        String snd = com.CharunCore.server.utils.BlockManager.blockSound(name, "fall");
        if (snd != null) {
            com.CharunCore.server.network.NetworkHandler.broadcastSoundAt(dim, x, y, z, snd, 0.5f, 0.75f);
        }
    }

    public boolean isInFluid(String fluidName) {
        int state = WorldManager.getBlockState(dim, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        return fluidName.equals(BlockStateHelper.getName(state));
    }

    public void damage(float amount, String source) {}

    public void tick() {
        if (fireTicks > 0) {
            fireTicks--;
            // 原版：着火实体每 20 tick（1 秒）受 1 点火伤（fireImmune 的实体在子类中跳过）
            fireDamageTickCounter++;
            if (fireDamageTickCounter >= 20) {
                fireDamageTickCounter = 0;
                damage(1.0f, "onFire");
            }
        } else {
            fireDamageTickCounter = 0;
        }
        if (hurtTime > 0) hurtTime--;
        if (deathTime > 0) {
            deathTime++;
            if (deathTime > 20) {
                remove();
            }
            return;
        }

        if (noPhysics) {
            x += vx; y += vy; z += vz;
            return;
        }

        // 结构生物在区块生成线程提前入表: 所在区块尚未注册进 WorldManager 时
        // getBlockState 返回空气, 实体会凭空下坠(落到地面时已掉进地形里)。
        // 区块未加载则冻结本 tick(不积重力), 加载后自然落地。
        if (WorldManager.getChunkCached(dim, ((int) Math.floor(x)) >> 4, ((int) Math.floor(z)) >> 4) == null) {
            return;
        }

        boolean inWater = isInFluid("water");

        // ★★★【#177】飞行生物**不受重力**（原版飞行类用 `FlyingMoveControl` 自己控制竖直速度，
        //   `isNoGravity()` 对恶魂/蝙蝠/蜜蜂等为 true）。旧实现所有生物一律 `vy -= 0.08`
        //   ⇒ 蜜蜂/鹦鹉/幻翼/恶魂离地后很快掉下来，实机表现就是"飞行生物不会飞"。
        if (!noGravity) {
            vy -= inWater ? 0.02 : 0.08;
        } else if (!inWater) {
            vy *= 0.98;                 // 飞行时只做阻尼，避免竖直速度无限累积
        }
        if (inWater) {
            vy *= 0.8;
            vx *= 0.8;
            vz *= 0.8;
        }
        if (vy < -3.0) vy = -3.0;

        double nx = x + vx;
        double nz = z + vz;
        if (vx != 0 && !collidesHorizontally(nx, z)) {
            x = nx;
        } else if (vx != 0) {
            if (canStepUp(nx, z)) { x = nx; y += 1.0; }
            vx = 0;
        }
        if (vz != 0 && !collidesHorizontally(x, nz)) {
            z = nz;
        } else if (vz != 0) {
            if (canStepUp(x, nz)) { z = nz; y += 1.0; }
            vz = 0;
        }

        double ny = y + vy;
        if (vy < 0) {
            double floorY = Math.floor(ny);
            if (isSolidAt(x, ny, z) || isSolidAt(x, floorY, z)) {
                double landY = Math.floor(ny) + 1.0;
                if (y >= landY - 0.001) {
                    y = landY;
                    if (fallDistance > 3 && this instanceof LivingEntity le) {
                        // ★【#125】原版 `LivingEntity.causeFallDamage`：`i = calculateFallDamage()`
                        //   若 > 0 则依次播 `getFallDamageSound(i)`(1.0/1.0) → `playBlockFallSound()`
                        //   (方块 fall 音，音量×0.5、音高×0.75，取 `floor(y-0.2)` 那格) → 受伤音。
                        //   此前**落地完全无声**。
                        int dmg = (int) Math.ceil(fallDistance - 3.0);
                        playFallSounds(dmg);
                        le.damage(fallDistance - 3, "fall");
                    }
                    fallDistance = 0;
                    vy = 0;
                    onGround = true;
                } else {
                    y = ny;
                    onGround = false;
                }
            } else {
                y = ny;
                onGround = false;
                fallDistance += (float) -vy;
            }
        } else if (vy > 0) {
            if (isSolidAt(x, y + height + vy, z)) {
                vy = 0;
            } else {
                y = ny;
            }
            onGround = false;
        } else {
            onGround = isSolidAt(x, y - 0.05, z);
            if (!onGround) {
                y = ny;
            }
        }

        if (onGround) {
            vx *= 0.6;
            vz *= 0.6;
        } else {
            vx *= 0.91;
            vz *= 0.91;
        }
        if (Math.abs(vx) < 0.003) vx = 0;
        if (Math.abs(vz) < 0.003) vz = 0;

        if (y < dim.minY - 16) {
            remove();
        }
    }

    private boolean canStepUp(double nx, double nz) {
        if (!onGround) return false;
        if (isSolidAt(nx, y + 1.0, nz)) return false;
        if (isSolidAt(nx, y + 1.0 + height, nz)) return false;
        return true;
    }

    public void remove() {
        EntityManager.removeEntity(id);
    }

    public int getChunkX() { return (int) Math.floor(x) >> 4; }
    public int getChunkZ() { return (int) Math.floor(z) >> 4; }
}
