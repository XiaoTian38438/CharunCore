package com.CharunCore.server.world.entity;

import java.util.Random;

import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.ExplosionEngine;
import com.CharunCore.server.world.WorldManager;

public class MobEntity extends LivingEntity {
    public final String entityName;
    private static final Random aiRng = new Random();
    private int aiTimer = 0;
    private int attackCooldown = 0;
    private int sonicBoomCooldown = 0;
    /**
     * 生物状态效果: 名称 → {amplifier, 剩余刻数}。此前生物完全没有效果容器,
     * 药水溅射只对玩家生效 -> 毒箭/虚弱药水/瞬间伤害对怪物无效, 生电 Potion 塔也做不了。
     */
    public final java.util.Map<String, int[]> activeEffects = new java.util.HashMap<>();
    private int effectTickCounter = 0;

    public void addEffect(String name, int amplifier, int durationTicks) {
        if (name == null || durationTicks <= 0) return;
        String n = name.startsWith("minecraft:") ? name.substring(10) : name;
        int[] old = activeEffects.get(n);
        if (old != null && (old[0] > amplifier || (old[0] == amplifier && old[1] >= durationTicks))) {
            return;
        }
        activeEffects.put(n, new int[]{amplifier, durationTicks});
    }

    public int effectLevel(String name) {
        int[] v = activeEffects.get(name);
        return v == null ? -1 : v[0];
    }

    /** 亡灵族: 瞬间治疗与伤害互换、虚弱/迟缓照常(原版 Tag)。 */
    public boolean isUndead() {
        return com.CharunCore.server.network.NetworkHandler.isUndeadType(entityName);
    }

    /** 史莱姆/岩浆怪体型(原版 1..3, 0 为最小不再分裂)。 */
    public int slimeSize = 0;

    /**
     * 物种特有周期行为: 鸡下蛋、末影人遇水受伤并瞬移脱离。
     * 缺了它们, 依赖鸡蛋的玩法(曲奇/刷石机红石触发)不可用, 末影人也不再怕水。
     */
    private void tickSpeciesBehaviour() {
        if (deathTime > 0) return;
        if ("villager".equals(entityName)) {
            com.CharunCore.server.world.VillageSystem.tickVillager(this);
            return;
        }
        if ("chicken".equals(entityName) && !baby && aiRng.nextInt(6000) == 0) {
            int eggId = com.CharunCore.server.utils.BlockManager.getItemIdByName("egg");
            if (eggId > 0) {
                EntityManager.addEntity(new ItemEntity(EntityManager.allocateId(),
                    x, y, z, eggId, 1));
            }
            return;
        }
        if ("enderman".equals(entityName)) {
            String feet = BlockStateHelper.getName(WorldManager.getBlockStateCached(dim,
                (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)));
            String head = BlockStateHelper.getName(WorldManager.getBlockStateCached(dim,
                (int) Math.floor(x), (int) Math.floor(y) + 1, (int) Math.floor(z)));
            if ("water".equals(feet) || "water".equals(head)) {
                damage(1.0f, "magic");   // 原版每刻 1 点
                endermanTeleport();
            }
            tickEndermanGriefing();
        }
    }

    /**
     * 猪灵/僵尸猪灵/猪灵蛮兵的群体仇恨(原版 {@code PiglinAi} / {@code ZombifiedPiglin}:
     * 攻击一只后 16 格内所有同类一起敌对)。缺了它 -> 打一只猪灵旁边全当没看见,
     * 刷金塔/猪灵交易塔的仇恨行为完全不对。
     */
    private void angerNearbySameKind() {
        boolean group = switch (entityName) {
            // 原版"群体愤怒"(UniversalAngerGoal / AlertOthersGoal)：
            // 僵尸猪灵被攻击会惊动 16 格内同类；蜜蜂被攻击会惊动附近蜂群。
            case "piglin", "piglin_brute", "zombified_piglin", "bee" -> true;
            default -> false;
        };
        if (!group) return;
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity m) || m == this) continue;
            if (!m.entityName.equals(entityName) || m.dim != dim) continue;
            double dx = m.x - x, dy = m.y - y, dz = m.z - z;
            if (dx * dx + dy * dy + dz * dz > 256.0) continue;   // 16 格
            m.angeredTimer = Math.max(m.angeredTimer, 240);
        }
    }

    /** 中立生物是否处于被激怒状态(被打过之后的一段时间内)。 */
    public boolean isAngered() { return angeredTimer > 0; }

    // ================= 拴绳 =================

    /**
     * 原版 {@code Entity.tickLeash} 的简化实现。
     *
     * <ul>
     *   <li>持有者消失 / 死亡 / 换维度 → 解开；</li>
     *   <li>距离 <b>&gt; 10</b> 格 → 断裂（原版绳子长度 6，超过 10 就断）；</li>
     *   <li>距离 <b>&gt; 4</b> 格 → 把持有者坐标写进 {@code hasMoveTarget}，交给既有 A* 跟随；</li>
     *   <li>距离 &le; 4 格 → 放开移动目标，让动物自己待着（原版也是这个距离内自由活动）。</li>
     * </ul>
     */
    private void tickLeash() {
        NetworkHandler holder = null;
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.eid == leashHolderEid) { holder = p; break; }
        }
        double hx, hy, hz;
        if (holder != null) {
            if (holder.isDead || holder.currentDim != this.dim) { detachLeash(); return; }
            hx = holder.x; hy = holder.y; hz = holder.z;
        } else {
            Entity e = EntityManager.getEntity(leashHolderEid);
            if (e == null) { detachLeash(); return; }
            hx = e.x; hy = e.y; hz = e.z;
        }
        double dx = hx - x, dy = hy - y, dz = hz - z;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist > 10.0) { detachLeash(); return; }     // 原版：超长断裂
        if (dist > 4.0) {
            hasMoveTarget = true;
            moveTargetX = hx;
            moveTargetZ = hz;
        } else if (hasMoveTarget) {
            hasMoveTarget = false;                      // 够近就放开，别一直追
        }
    }

    /** 解开拴绳（含广播 {@code set_entity_link} 让客户端断开绳子渲染）。 */
    public void detachLeash() {
        if (leashHolderEid == 0) return;
        leashHolderEid = 0;
        hasMoveTarget = false;
        EntityManager.broadcastLeash(this);
    }

    /** 末影人搬着的方块名(原版 EnderMan.carriedBlock), null = 空手。 */
    public String carriedBlock = null;

    /** 原版 {@code #minecraft:enderman_holdable} 的常用子集。 */
    private static final java.util.Set<String> ENDERMAN_HOLDABLE = java.util.Set.of(
        "grass_block", "dirt", "podzol", "coarse_dirt", "rooted_dirt", "mud",
        "muddy_mangrove_roots", "sand", "red_sand", "gravel", "clay",
        "pumpkin", "carved_pumpkin", "jack_o_lantern", "melon", "cactus",
        "brown_mushroom", "red_mushroom", "tnt",
        "dandelion", "poppy", "blue_orchid", "allium", "azure_bluet", "red_tulip",
        "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy", "cornflower",
        "lily_of_the_valley", "wither_rose",
        "crimson_fungus", "warped_fungus", "crimson_roots", "warped_roots", "nether_sprouts");

    /**
     * 末影人搬方块(原版 {@code EnderMan.EndermanTakeBlockGoal} /
     * {@code EndermanLeaveBlockGoal}, 两者 canUse 都是 1/2000 每刻)。
     *
     * <p>此前完全没有这条路径 —— 末影人不会拆草方块/沙砾/花，也不会把方块放到别处，
     * 末影人"偷方块/堵门/搭桥"这些标志性行为全部缺失。
     */
    private void tickEndermanGriefing() {
        if (com.CharunCore.server.Main.difficulty == 0) return;   // 和平不破坏
        if (carriedBlock == null) {
            // 原版 EnderMan.EndermanTakeBlockGoal:
            //   canUse = nextInt(reducedTickDelay(20)=10) == 0  -> 1/10 每刻
            //   目标体 = x∈[X-2,X+1], y∈[Y,Y+2], z∈[Z-2,Z+1](Y 为脚所在层)
            if (aiRng.nextInt(10) != 0) return;
            int tx = (int) Math.floor(x - 2.0 + aiRng.nextDouble() * 4.0);
            int ty = (int) Math.floor(y + aiRng.nextDouble() * 3.0);
            int tz = (int) Math.floor(z - 2.0 + aiRng.nextDouble() * 4.0);
            int st = WorldManager.getBlockStateCached(dim, tx, ty, tz);
            if (st == 0) return;
            String n = BlockStateHelper.getName(st);
            if (n == null || !ENDERMAN_HOLDABLE.contains(n)) return;
            WorldManager.setBlock(dim, tx, ty, tz, 0);
            carriedBlock = n;
        } else {
            // 原版 EnderMan.EndermanLeaveBlockGoal:
            //   canUse = nextInt(reducedTickDelay(2000)=1000) == 0 -> 1/1000 每刻
            //   目标体 = x∈[X-1,X], y∈[Y,Y+1], z∈[Z-1,Z]; 要求目标为空气、
            //   下方非空气且为满碰撞方块(不能放在基岩上)
            if (aiRng.nextInt(1000) != 0) return;
            int tx = (int) Math.floor(x - 1.0 + aiRng.nextDouble() * 2.0);
            int ty = (int) Math.floor(y + aiRng.nextDouble() * 2.0);
            int tz = (int) Math.floor(z - 1.0 + aiRng.nextDouble() * 2.0);
            int st = WorldManager.getBlockStateCached(dim, tx, ty, tz);
            if (st != 0) return;
            int belowSt = WorldManager.getBlockStateCached(dim, tx, ty - 1, tz);
            if (belowSt == 0) return;
            String bn = BlockStateHelper.getName(belowSt);
            if (bn == null || "bedrock".equals(bn)) return;
            if (!BlockStateHelper.isSolidOpaque(belowSt)) return;
            int state = BlockStateHelper.getDefault(carriedBlock);
            if (state <= 0) { carriedBlock = null; return; }
            WorldManager.setBlock(dim, tx, ty, tz, state);
            carriedBlock = null;
        }
    }

    /** 史莱姆/岩浆怪死亡分裂: 大个体裂成 2-4 个小个体, 最小的不再分裂(原版)。 */
    private void splitSlime() {
        boolean isSlime = "slime".equals(entityName) || "magma_cube".equals(entityName);
        if (!isSlime || slimeSize <= 1) return;   // 最小号不再分裂
        int children = 2 + aiRng.nextInt(3);
        String childType = "slime".equals(entityName) ? "slime" : "magma_cube";
        for (int i = 0; i < children; i++) {
            MobEntity c = new MobEntity(EntityManager.allocateId(), childType,
                x + (aiRng.nextDouble() - 0.5), y + 0.2, z + (aiRng.nextDouble() - 0.5));
            c.dim = dim;
            c.slimeSize = slimeSize - 1;
            c.maxHealth = Math.max(1.0f, (float) (c.slimeSize * c.slimeSize));
            c.health = c.maxHealth;
            double s = 0.52 * c.slimeSize + 0.32;
            c.width = s;
            c.height = s;
            c.countsHostile = countsHostile;
            EntityManager.addEntity(c);
        }
    }

    /** 效果周期结算: 中毒扣血(不致死)、再生回血、凋零扣血。 */
    private void tickMobEffects() {
        if (activeEffects.isEmpty()) return;
        effectTickCounter++;
        var it = activeEffects.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            int[] v = e.getValue();
            v[1]--;
            switch (e.getKey()) {
                case "regeneration" -> {
                    if (effectTickCounter % Math.max(1, 50 >> v[0]) == 0 && health < maxHealth) {
                        health = Math.min(maxHealth, health + 1.0f);
                    }
                }
                case "poison" -> {
                    if (effectTickCounter % Math.max(1, 25 >> v[0]) == 0 && health > 1.0f) {
                        health -= 1.0f;
                        if (health < 1.0f) health = 1.0f;
                    }
                }
                case "wither" -> {
                    if (effectTickCounter % Math.max(1, 40 >> v[0]) == 0 && health > 0.0f) {
                        health -= 1.0f;
                        if (health <= 0) { health = 0; deathTime = 1; onDeath(); }
                    }
                }
                default -> { }
            }
            if (v[1] <= 0) it.remove();
        }
    }

    public boolean hasEffect(String name) {
        return effectLevel(name) >= 0;
    }

    /**
     * 跳跃初速。
     *
     * <h2>【#12 修复】0.42 -> 0.49</h2>
     * 原版 {@code LivingEntity.jumpFromGround} 用 {@code 0.42}，但原版的重力是在**移动之后**
     * 施加的（{@code travel} 先 {@code move(deltaMovement)} 再 {@code setDeltaMovement(..., dy - 0.08, ...)}），
     * 所以首刻整跳 0.42，最大升高 **1.2519 格**（玩家跳跃高度 1.25 的由来）。
     *
     * <p>本引擎 {@code Entity.tickPhysics} 是**先施重力再移动**（{@code vy -= 0.08} 后 {@code ny = y + vy}），
     * 于是首刻只升 0.34：0.34+0.26+0.18+0.10+0.02 = **0.90 格 < 1.0**
     * → <b>生物跳不上高 1 格的台阶，一直原地打转</b>（实机症状）。
     *
     * <p>在"重力先于移动"的框架下取 {@code 0.49}：
     * 0.41+0.33+0.25+0.17+0.09+0.01 = **1.26 格**，几乎精确复现原版 1.25，滞空同为 ~6 刻。
     * （选择改常量而不是翻转物理顺序：后者会同时改变所有实体的自由落体/抛射物/摔落伤害，
     *   回归面太大，而本次要修的只是"跳跃够不够高"。）
     */
    private static final double JUMP_VELOCITY = 0.49;

    private int fleeTimer = 0;
    private int jumpCooldown = 0;
    private int angeredTimer = 0;
    private int pathTimer = 0;
    private int[] pathStep = null;
    /** 生物互敌(原版 NearestAttackableTargetGoal + HurtByTargetGoal): 当前非玩家目标 + 扫描节流。 */
    private MobEntity mobTarget = null;
    private double mobTargetDistSq = Double.MAX_VALUE;
    private int mobTargetScan = 0;
    /** 村民恐慌: 逼近的僵尸/掠夺者类。 */
    private MobEntity fleeFrom = null;
    /** 僵尸村民治疗倒计时(原版 ConversionTime): >0 表示已被喂下金苹果, 到 0 转回村民; -1=未开始。 */
    public int cureTimer = -1;
    /** 村民繁殖(原版 VillagerAIPickup + Breeding): 已积累食物点与意愿, 由 VillageSystem 维护。 */
    public int villagerFood = 0;
    public boolean villagerWilling = false;
    // ── 村民原版"记忆"(1.21 Villager Brain 的关键几项), 铁傀儡生成与繁殖完全依赖它们 ──
    /** LAST_SLEPT: 上次入睡的游戏刻。铁傀儡生成要求 24000 刻(20 分钟)内睡过觉。 */
    public long lastSleptTick = -1;
    /** GOLEM_DETECTED_RECENTLY 到期刻(原版 599 刻 ~30 秒)。 */
    public long golemDetectedUntil = -1;
    /** 上次"闲聊"刻(原版 Villager.gossip, 两次间隔 >=1200 刻)。 */
    public long lastGossipTick = -1;
    /** HOME: 自己认领的床坐标(原版 PoiTypes.HOME), hasHomeBed=false 表示无床。 */
    public boolean hasHomeBed = false;
    public int homeBedX = 0, homeBedY = 0, homeBedZ = 0;
    /** 恐慌截止刻: 看到敌对生物/受伤时置位, 期间每 100 刻尝试召唤铁傀儡。 */
    public long panicUntil = -1;
    /** AI 定点移动目标(村民夜间回床等): hasMoveTarget=true 时优先走向该点。 */
    public boolean hasMoveTarget = false;
    public double moveTargetX = 0.0, moveTargetZ = 0.0;
    private int moveTargetPathTimer = 0;
    private int[] moveTargetStep = null;
    /** 苦力怕引信(原版 1.5 秒): -1=未点燃, >=0 表示 fuse 剩余 tick。 */
    private int fuseTimer = -1;
    public boolean baby = false;
    /** 羊是否已被剪毛(剪后不再掉毛, 吃草恢复)。 */
    public boolean sheared = false;
    /** 驯养状态(狼/猫): 主人 UUID + 坐下。原版 TameableAnimal。 */
    public boolean tamed = false;
    /** 骑乘：当前乘客的 eid（-1 = 无）。原版 `Entity.passengers`。 */
    public int passengerEid = -1;
    /** 是否已装鞍（马/猪/炽足兽/骡/驴）。 */
    public boolean saddled = false;
    /** 命名牌设置的自定义名（null = 未命名）。 */
    public String customName = null;
    /**
     * 拴绳持有者 eid（**0 = 未被拴**，与原版 {@code set_entity_link} 的 destId=0 语义一致）。
     *
     * <p>原版 {@code Entity.leashHolder} 是实体引用；这里存 eid，既可以是玩家也可以是生物，
     * 因为 `NetworkHandler.players` 与 `EntityManager` 都能按 eid 反查。
     */
    public int leashHolderEid = 0;

    // ================= 坐骑背包（驴/骡/羊驼装箱）=================

    /** 是否已装箱。 */
    public boolean hasChest = false;
    /**
     * 箱子列数：**驴/骡 = 5**（原版 `getInventoryColumns()`），**羊驼 = 1..5**。
     * 原版羊驼按 `strength` 取列数，本项目没有 strength 字段，装箱时按 `id` 稳定派生。
     */
    public int horseChestColumns = 0;
    /**
     * 坐骑背包（17 个槽，交替数组 `[id,count, id,count, ...]`）：
     * <pre>槽 0 = 鞍，槽 1 = 马铠（驴/骡/羊驼不可用），槽 2.. = 箱子</pre>
     * 顺序与原版 `dil`(HorseInventoryMenu) 构造器一致：
     * {@code dhn(horseInv, saddle)} → {@code dhn(horseInv, armor)} → 箱子 3 行 × 列数。
     */
    public final int[] horseInv = new int[34];

    /** 箱子槽数（= 3 × 列数）；未装箱为 0。 */
    public int horseChestSize() { return hasChest ? 3 * horseChestColumns : 0; }

    /** 容器总槽数 = 鞍 + 甲 + 箱子槽。 */
    public int horseContainerSlots() { return 2 + horseChestSize(); }

    /** 该生物能不能装箱（原版 `AbstractChestedHorse`）。 */
    public static boolean canEquipChest(String name) {
        return "donkey".equals(name) || "mule".equals(name)
            || "llama".equals(name) || "trader_llama".equals(name);
    }
    /** 原版 NoAI: 停止一切索敌/移动/攻击决策, 物理与状态效果照常(/summon 与 /data 可设)。 */
    public boolean noAI = false;
    /** 【#161】该实体是盔甲架（无 AI，不可被推动/寻路）。 */
    public boolean ARMOR_STAND_NOAI = false;
    public java.util.UUID owner = null;
    public boolean sitting = false;
    /** 繁殖: >0 表示处于发情期(爱心), 每 tick 自减。 */
    public int loveTimer = 0;
    /** 繁殖后冷却(不可再繁殖), 每 tick 自减。 */
    public int breedCooldown = 0;
    /** 幼体成长计时(仅 baby 用), 达到 BABY_MATURE 转为成年。 */
    public int babyAge = 0;
    /** 发情期时长(tick): 30 秒。 */
    private static final int LOVE_MAX = 600;
    /** 繁殖冷却(tick): 5 分钟, 期间不可再次繁殖。 */
    private static final int BREED_CD = 6000;
    /** 幼体成熟所需 tick: 原版 20 分钟(24000), 此处加速为 2 分钟便于体验。 */
    private static final int BABY_MATURE = 2400;
    /** 距离最近玩家 >32 格后累计的存活刻数, 用于随机消失判定。 */
    public int despawnCounter = 0;
    /** 模板实体(结构自带生物)持久标记: 原版模板实体 NBT 带 PersistenceRequired, 不参与自然消失。 */
    public boolean persistRequired = false;
    /** #30 修复: 是否计入"敌对生物上限"并随敌对生物一起消失。末地末影人/下界僵尸猪灵等
     *  中立生物经敌对刷怪器生成, 原版仍占用末地/下界怪物上限且会消失; 曾仅按 isHostile()
     *  判定 -> 这类中立怪不计数也不消失 -> 末地末影人无限刷。生成时置 true。 */
    public boolean countsHostile = false;
    /** BUG8: 上次广播给客户端的"着火"状态, 仅在状态翻转时重发, 避免每 tick 刷包。 */
    private boolean lastFireBroadcast = false;
    /** 猪灵以物易物: 拾取金锭后倒计时(原版 120 tick=6 秒), 到 0 吐出战利品; -1=未拾取。 */
    private int barterTimer = -1;
    // ── 随机游走(wander)状态: 每 tick 按记忆方向重设速度 ──
    // 曾只在决策 tick 设置 vx/vz, Entity.tick 碰撞把速度清零后实体就站住不动,
    // 直到下一次决策(10~40 tick 后) —— 这就是"生物原地站着不走"的根因。
    private float wanderYaw = 0;

    // ── 【#159】A* 寻路状态（原版 `PathNavigation` 的最小实现）─────────────
    //   旧实现只有"朝目标直线冲 + 撞墙就跳"，于是：追不到目标时贴墙原地转、
    //   被攻击时朝反方向贴墙转、无目标游荡也是随机方向撞墙再换向。
    //   这里给每个生物维护一条折线路径（扁平化 xyz 三元组）。
    private int[] navPath = null;
    private int navLen = 0;
    private int navIdx = 0;
    /** 上次寻路的终点（用于判断"目标动了"是否需要重算）。 */
    private int navTx = Integer.MIN_VALUE, navTy = Integer.MIN_VALUE, navTz = Integer.MIN_VALUE;
    /** 寻路失败后的冷却（tick），避免每 tick 都跑一次 A*。 */
    private int navFailCd = 0;
    /** 上次成功跟随到的位置，用于"原地打转"检测。 */
    private double navLastX = 0, navLastZ = 0;
    private int navStuckTicks = 0;
    /** 【#159】随机游走的目标点（原版 `RandomStrollGoal` 的 wanted 坐标）。 */
    private double navWanderTargetX = 0, navWanderTargetY = 0, navWanderTargetZ = 0;
    private boolean navWanderHasTarget = false;

    private boolean wanderMoving = false;
    private boolean lastMoveBlocked = false;
    /** 上 tick AI 输出的期望速度: 物理(super.tick)把速度碰撞清零后据此检测"卡墙"。 */
    private double wantedVx = 0, wantedVz = 0;

    // ── 村民交易系统（仅 entityName=="villager" 使用）──────────────────────
    public String profession = null;      // 职业名（13 职业之一），null = 无业
    /** 【#164】村民生物群系类型（desert/jungle/plains/savanna/snow/swamp/taiga）。 */
    public String villagerType = "plains";
    public int villagerLevel = 1;          // 1..5（novice..master）
    public int villagerXp = 0;             // 当前等级内累计经验
    public java.util.List<VillagerTrade> villagerTrades = null; // 可交易列表（懒初始化）
    private long lastRestockDay = -1;
    private int restockCount = 0;
    /** 每次升级所需累计经验（level→level+1），原版阈值。 */
    private static final int[] XP_TO_NEXT = {10, 70, 150, 250};

    // ── 装备槽（Bug38/#55: 结构模板装备曾被整体丢弃）─────────────────────
    // 原版槽位序号(EquipmentSlot): 0=mainhand 1=offhand 2=feet 3=legs 4=chest 5=head
    // 已用反编译原版 EquipmentSlot(cgv) 核对: a=mainhand b=offhand c=feet d=legs e=chest f=head
    public static final int SLOT_MAINHAND = 0, SLOT_OFFHAND = 1,
            SLOT_FEET = 2, SLOT_LEGS = 3, SLOT_CHEST = 4, SLOT_HEAD = 5;
    public static final int EQUIP_SLOT_COUNT = 6;

    /** 装备槽 -> 物品 id；0 表示空。 */
    public final int[] equipment = new int[EQUIP_SLOT_COUNT];
    /** 装备槽 -> 耐久损失（箭/盾等），0=未损耗。仅用于持久化与下发。 */
    public final int[] equipmentDamage = new int[EQUIP_SLOT_COUNT];

    /** 该实体是否有任何装备（避免为每只生物都发 0x64 包）。 */
    public boolean hasEquipment() {
        for (int id : equipment) if (id > 0) return true;
        return false;
    }

    public void setEquipment(int slot, int itemId) {
        if (slot < 0 || slot >= EQUIP_SLOT_COUNT) return;
        equipment[slot] = Math.max(0, itemId);
    }

    /** 装备提供的护甲值（仅计胸/腿/头/靴，原版 ArmorItem.getDefenseAmount）。 */
    public int armorValue() {
        int sum = 0;
        for (int slot : new int[]{SLOT_FEET, SLOT_LEGS, SLOT_CHEST, SLOT_HEAD}) {
            sum += com.CharunCore.server.utils.BlockManager.armorPointsOfId(equipment[slot]);
        }
        return sum;
    }

    /**
     * 原版生物生成时的**默认手持物**（各 Monster 构造器里硬编码 `setItemSlot(MAINHAND, ...)`）。
     *
     * <p>★★【骷髅不持弓修复 · 2026-10-19】此前**生产代码里没有任何 `setEquipment` 调用**
     * （只有 farmtest 在用），所有怪物生成时都是空手 —— 骷髅/流浪者没有弓、
     * 掠夺者没有弩、卫道士没有斧，远程怪全部退化成近战杂兵。
     */
    private void initDefaultEquipment() {
        String main = switch (entityName) {
            case "skeleton", "stray" -> "bow";
            case "wither_skeleton" -> "stone_sword";
            case "pillager" -> "crossbow";
            case "vindicator" -> "iron_axe";
            case "piglin" -> "golden_sword";
            case "piglin_brute" -> "golden_axe";
            default -> null;
        };
        if (main == null) return;
        int id = com.CharunCore.server.utils.BlockManager.getItemIdByName(main);
        if (id > 0) equipment[SLOT_MAINHAND] = id;
    }

    public MobEntity(int id, String entityName, double x, double y, double z) {
        super(id, 0, x, y, z);
        this.entityName = entityName;
        initDefaultEquipment();
        switch (entityName) {
            case "zombie", "skeleton", "creeper", "blaze", "husk", "drowned",
                 "stray", "zombified_piglin", "zombie_villager" -> { this.maxHealth = 20.0f; }
            case "spider", "cave_spider" -> { this.maxHealth = 16.0f; }
            case "enderman" -> { this.maxHealth = 40.0f; }
            case "witch" -> { this.maxHealth = 26.0f; }
            case "slime", "magma_cube" -> { this.maxHealth = 16.0f; }
            case "ghast" -> { this.maxHealth = 10.0f; }
            case "wither_skeleton" -> { this.maxHealth = 20.0f; }
            // 下界群系生物: 此前只有类型 id 没有生命值/伤害/掉落, 全部退化成 2 点伤害的杂兵
            case "hoglin", "zoglin" -> { this.maxHealth = 40.0f; }
            case "piglin_brute" -> { this.maxHealth = 30.0f; }
            case "strider" -> { this.maxHealth = 10.0f; }
            case "glow_squid", "axolotl" -> { this.maxHealth = 10.0f; }
            case "cow", "sheep", "pig", "mooshroom" -> { this.maxHealth = 10.0f; }
            case "chicken" -> { this.maxHealth = 4.0f; }
            case "rabbit" -> { this.maxHealth = 3.0f; }
            case "squid" -> { this.maxHealth = 10.0f; }
            case "wolf" -> { this.maxHealth = 8.0f; }
            case "villager" -> { this.maxHealth = 20.0f; }
            case "pillager", "vindicator", "evoker" -> { this.maxHealth = 24.0f; }
            case "iron_golem" -> { this.maxHealth = 100.0f; }
            case "snow_golem" -> { this.maxHealth = 4.0f; }
            case "cat", "ocelot" -> { this.maxHealth = 10.0f; }
            case "horse", "donkey", "mule" -> { this.maxHealth = 22.0f; }
            case "llama", "trader_llama" -> { this.maxHealth = 22.0f; }
            case "shulker" -> { this.maxHealth = 30.0f; }
            default -> { this.maxHealth = 20.0f; }
        }
        // MARK_ENTITY_ATTR
        // 【#75】生命值/追踪范围/护甲改为**逐实体表**（jar 导出 `block/vanilla_entity_attr.txt`）。
        //   ★★★ 旧手写 switch 在已实现的 45 项里错 9 项（`cave_spider` 16→**12**、`sheep` 10→**8**、
        //   `strider` 10→**20**、`piglin_brute` 30→**50**、`axolotl` 10→**14**…），
        //   而且**追踪范围写死 16**（僵尸原版 **35**、末影人 **64**、恶魂 **100**、烈焰人 **48**）、
        //   **护甲属性完全没接**（僵尸天生 2 点、凋灵 4 点，此前一律按 0 算）。
        if (!LEGACY_ENTITY_ATTR) applyEntityAttributes();
        this.health = this.maxHealth;
        // ★★★【#161】盔甲架在原版是 `ArmorStand extends LivingEntity`，**没有 AI**：
        //   旧实现把它当普通生物生成 ⇒ 会走动、会追击、能被怪打（实机"生成出活的盔甲架"）。
        if ("armor_stand".equals(entityName)) {
            this.noAI = true;
            ARMOR_STAND_NOAI = true;
        }
        if (entityName.equals("villager")) initVillager();
        // MARK_ENTITY_SIZE
        // 【#74】尺寸改为**逐实体表**（jar 导出 `block/vanilla_entity_size.txt`，157 个实体）。
        //   ★★★ 旧手写 switch 在项目已实现的 38 种里错了 **18 种**：
        //   `cave_spider` 照抄 spider（1.4x0.9，原版 **0.7x0.5**）、`cow` 高 1.3（原版 **1.4**）、
        //   `skeleton` 1.95（**1.99**）、`ravager` 宽 2.2（**1.95**）、`horse` 1.39（**1.396**）、
        //   `wither`/`wolf`/`shulker`/`blaze`/`glow_squid`/`hoglin` 完全漏项 ⇒ 退化成默认 0.6x1.95。
        //   ★ 尺寸不是显示细节：它决定刷怪位置校验（能否塞进某格）、碰撞/挤压、传送与骑乘落点。
        double[] sz = entitySizeOf(entityName);
        this.width = sz[0];
        this.height = sz[1];
        // 史莱姆/岩浆怪体型(原版 1/2/4, 血量 = size²): 没有体型就谈不上分裂
        if ("slime".equals(entityName) || "magma_cube".equals(entityName)) {
            this.slimeSize = switch (aiRng.nextInt(3)) { case 1 -> 2; case 2 -> 4; default -> 1; };
            this.maxHealth = (float) (slimeSize * slimeSize);
            this.health = this.maxHealth;
            // ★【#74】原版 `SlimeEntity.getDimensions(size)` = `0.52 * size`（**没有 +0.32**）。
            //   旧公式给 size1 = 0.84（原版 0.52）、size4 = 2.4（原版 2.08）⇒ 碰撞箱偏大 60%。
            double s = LEGACY_ENTITY_SIZE ? (0.52 * slimeSize + 0.32) : (0.52 * slimeSize);
            this.width = s;
            this.height = s;
        }
        // ★★★【#177】飞行生物：跳过重力，由 AI 直接控制竖直速度（见 `flightVertical`）。
        if (isFlyingMob() && !NO_FLY) {
            this.noGravity = true;
            this.flyHomeY = y;
        }
    }

    /** 【#177 红测】`-Dcharun.noFly=true`：让飞行生物重新吃重力（复现"不会飞"）。 */
    private static final boolean NO_FLY = Boolean.getBoolean("charun.noFly");

    /** 飞行生物的"悬停高度"（出生时的 y），无目标时缓慢回到这里。 */
    private double flyHomeY = Double.NaN;

    /**
     * 【#177】飞行生物的竖直控制：朝目标高度平滑靠近。
     * 原版由 `FlyingMoveControl`/`MoveControl` 完成，这里用比例控制 + 限幅。
     */
    private void flightVertical(double ty) {
        if (!isFlyingMob() || NO_FLY) return;
        double want = ty - y;
        double v = Math.max(-0.20, Math.min(0.20, want * 0.15));
        vy = v;
        onGround = false;
    }

    /** 【#75 红测开关】回退旧的手写生命值/速度 switch，并关闭追踪范围/护甲属性。 */
    private static final boolean LEGACY_ENTITY_ATTR = Boolean.getBoolean("charun.legacyEntityAttr");
    /** 【#75】逐实体属性表（`block/vanilla_entity_attr.txt`）：名字 → `{hp, speed, atk, follow, armor}`。 */
    private static java.util.Map<String, double[]> ENTITY_ATTR = null;
    /** 原版 `MOVEMENT_SPEED` 属性值 → 本项目的 blocks/tick 位移折算（0.23 → 0.18，与旧默认一致）。 */
    private static final double SPEED_SCALE = 0.78;
    /** 天生护甲值（原版 `Attributes.ARMOR`）；装备护甲另算，见 {@link #armorValue()}。 */
    public double baseArmor = 0;
    /** 索敌/追击范围（原版 `Attributes.FOLLOW_RANGE`）。 */
    public double followRange = 16.0;
    /** 天生击退抗性（原版 `Attributes.KNOCKBACK_RESISTANCE`）：铁傀儡/监守者 1.0 = 完全免疫。 */
    public double baseKnockbackResistance = 0;
    /** 攻击附加击退（原版 `Attributes.ATTACK_KNOCKBACK`）：掠夺兽/监守者 1.5。 */
    public double attackKnockback = 0;

    private static java.util.Map<String, double[]> entityAttrTable() {
        if (ENTITY_ATTR != null) return ENTITY_ATTR;
        java.util.Map<String, double[]> m = new java.util.HashMap<>();
        java.io.File f = new java.io.File("block/vanilla_entity_attr.txt");
        if (!f.isFile()) f = new java.io.File("../block/vanilla_entity_attr.txt");
        if (!f.isFile()) {
            ENTITY_ATTR = m;
            return ENTITY_ATTR;
        }
        // 列序固定：hp / movement_speed / attack_damage / follow_range / armor
        // MARK_KNOCKBACK
        // 【#81】加两列：`knockback_resistance`（铁傀儡/监守者 1.0 = 完全免疫）与
        //   `attack_knockback`（疣猪兽 1.0 / 掠夺兽、监守者 1.5）。
        final String[] KEYS = {"max_health", "movement_speed", "attack_damage", "follow_range", "armor",
                "knockback_resistance", "attack_knockback"};
        int rows = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                java.nio.file.Files.newInputStream(f.toPath()),
                java.nio.charset.StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length != 4 || !"A".equals(q[0])) continue;
                int idx = -1;
                for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(q[2])) { idx = i; break; }
                if (idx < 0) continue;
                try {
                    double v = Double.parseDouble(q[3]);
                    double[] row = m.get(q[1]);
                    if (row == null) {
                        row = new double[]{Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN,
                                Double.NaN, Double.NaN};
                        m.put(q[1], row);
                    }
                    row[idx] = v;
                    rows++;
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 vanilla_entity_attr.txt: " + e.getMessage());
            m.clear();
        }
        ENTITY_ATTR = m;
        if (rows > 0) System.out.println("[数据] 实体属性表 " + rows + " 项 / " + m.size() + " 实体");
        return ENTITY_ATTR;
    }

    /** 取某项属性；缺失或 NaN 返回 null。 */
    private static Double attrOf(String name, int idx) {
        double[] row = entityAttrTable().get(name);
        if (row == null) return null;
        double v = row[idx];
        return Double.isNaN(v) ? null : v;
    }

    /** 生命值由**体型**决定的（史莱姆/岩浆怪 = size²），不吃表里的模板值。 */
    private static boolean sizeScaledHp(String n) {
        return "slime".equals(n) || "magma_cube".equals(n);
    }

    /** 生命值原版是**随机**的（马 15+nextInt(8)），表里的 53 只是模板，套上去反而错。 */
    private static boolean randomHp(String n) {
        return switch (n) {
            case "horse", "donkey", "mule", "llama", "trader_llama" -> true;
            default -> false;
        };
    }

    /** 飞行生物的位移速度由 `MoveControl` 决定（恶魂 `0.05`），不吃 `MOVEMENT_SPEED` 属性。 */
    private static boolean flyingSpeedExempt(String n) {
        return switch (n) {
            case "ghast", "phantom", "bat", "bee", "allay", "parrot", "wither", "ender_dragon",
                 "vex", "blaze" -> true;
            default -> false;
        };
    }

    /** 【#75】把真值表套到本实体上（生命值 / 追踪范围 / 天生护甲）。 */
    private void applyEntityAttributes() {
        if (!sizeScaledHp(entityName) && !randomHp(entityName)) {
            Double hp = attrOf(entityName, 0);
            if (hp != null) this.maxHealth = hp.floatValue();
        }
        Double fr = attrOf(entityName, 3);
        if (fr != null) this.followRange = fr;
        Double ar = attrOf(entityName, 4);
        if (ar != null) this.baseArmor = ar;
        Double kr = attrOf(entityName, 5);
        if (kr != null) this.baseKnockbackResistance = kr;
        Double ak = attrOf(entityName, 6);
        if (ak != null) this.attackKnockback = ak;
    }

    /**
     * 【#81】总击退抗性 = 天生属性 + 装备（下界合金每件 0.1）。
     *
     * <p>原版 `LivingEntity.knockback`：`strength *= 1 - getAttributeValue(KNOCKBACK_RESISTANCE)`。
     * 项目此前**完全没有这个概念** ⇒ 铁傀儡（1.0，原版纹丝不动）被空手打退 3 格。
     */
    /** 【#81 红测开关】复现旧行为：生物击退固定 0.25、且不抗击退。 */
    private static final boolean LEGACY_KNOCKBACK = Boolean.getBoolean("charun.legacyKnockback");

    public double knockbackResistance() {
        if (LEGACY_KNOCKBACK) return 0;   // 红测：复现"完全没有任何击退抗性"
        double kr = baseKnockbackResistance;
        for (int slot : new int[]{SLOT_FEET, SLOT_LEGS, SLOT_CHEST, SLOT_HEAD}) {
            int id = equipment[slot];
            if (id <= 0) continue;
            kr += com.CharunCore.server.utils.ItemCombat.knockbackResistance(
                    com.CharunCore.server.utils.BlockManager.itemIdToName(id));
        }
        return Math.min(1.0, kr);
    }

    /** 【#75】基础位移速度（blocks/tick）。 */
    public double baseMoveSpeed() {
        if (LEGACY_ENTITY_ATTR || flyingSpeedExempt(entityName)) return legacyMoveSpeed();
        Double v = attrOf(entityName, 1);
        if (v == null) return legacyMoveSpeed();
        return v * SPEED_SCALE;
    }

    /** 旧的手写速度表（仅回退用）。 */
    private double legacyMoveSpeed() {
        return switch (entityName) {
            case "spider", "cave_spider" -> 0.21;
            case "enderman" -> 0.30;
            case "creeper" -> 0.15;
            default -> 0.18;
        };
    }

    /** 【#75】总护甲 = 天生属性 + 装备（原版 `Attributes.ARMOR` + 各装备 defense）。 */
    public double totalArmor() {
        return baseArmor + armorValue();
    }

    /**
     * 原版 `CombatRules.getDamageAfterAbsorb(damage, armor, toughness)`：
     * <pre>
     *   f = 2 + toughness/4
     *   g = clamp(armor - damage/f, armor*0.2, 20)
     *   return damage * (1 - g/25)
     * </pre>
     * ★★★ 生物护甲此前**完全不参与减伤**（`armorValue()` 只有测试在用）⇒ 穿全套铁甲的小怪
     * 和裸怪一样挨打。
     */
    private float absorbByArmor(float amount) {
        double armor = totalArmor();
        if (armor <= 0) return amount;
        double f = 2.0;
        double g = Math.max(armor * 0.2, Math.min(20.0, armor - amount / f));
        return (float) (amount * (1.0 - g / 25.0));
    }

    /** 护甲只挡**物理**来源；魔法/窒息/饥饿/摔落/爆炸穿透照旧。 */
    private static boolean physicalSource(String src) {
        return "player".equals(src) || "mob".equals(src) || "arrow".equals(src)
                || "generic".equals(src) || "trident".equals(src);
    }

    /** 【#74 红测开关】回退旧的手写尺寸 switch。 */
    private static final boolean LEGACY_ENTITY_SIZE = Boolean.getBoolean("charun.legacyEntitySize");
    /** 【#74】逐实体尺寸表（`block/vanilla_entity_size.txt`）：名字 → `{width, height}`。 */
    private static java.util.Map<String, double[]> ENTITY_SIZE = null;

    private static java.util.Map<String, double[]> entitySizeTable() {
        if (ENTITY_SIZE != null) return ENTITY_SIZE;
        java.util.Map<String, double[]> m = new java.util.HashMap<>();
        java.io.File f = new java.io.File("block/vanilla_entity_size.txt");
        if (!f.isFile()) f = new java.io.File("../block/vanilla_entity_size.txt");
        if (!f.isFile()) {
            ENTITY_SIZE = m;
            return ENTITY_SIZE;
        }
        int rows = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                java.nio.file.Files.newInputStream(f.toPath()),
                java.nio.charset.StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length != 4 || !"Z".equals(q[0])) continue;
                try {
                    m.put(q[1], new double[]{Double.parseDouble(q[2]), Double.parseDouble(q[3])});
                    rows++;
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 vanilla_entity_size.txt: " + e.getMessage());
            m.clear();
        }
        ENTITY_SIZE = m;
        if (rows > 0) System.out.println("[数据] 实体尺寸表 " + rows + " 项");
        return ENTITY_SIZE;
    }

    private static double[] entitySizeOf(String name) {
        if (LEGACY_ENTITY_SIZE) return legacyEntitySize(name);
        double[] v = entitySizeTable().get(name);
        return v != null ? v : new double[]{0.6, 1.95};
    }

    /** 旧的手写尺寸表（仅回退用）。 */
    private static double[] legacyEntitySize(String name) {
        return switch (name) {
            case "chicken" -> new double[]{0.4, 0.7};
            case "cow", "sheep", "mooshroom" -> new double[]{0.9, 1.3};
            case "pig" -> new double[]{0.9, 0.9};
            case "rabbit" -> new double[]{0.4, 0.5};
            case "spider", "cave_spider" -> new double[]{1.4, 0.9};
            case "enderman" -> new double[]{0.6, 2.9};
            case "creeper" -> new double[]{0.6, 1.7};
            case "iron_golem" -> new double[]{1.4, 2.7};
            case "snow_golem" -> new double[]{1.0, 1.8};
            case "cat", "ocelot" -> new double[]{0.6, 0.7};
            case "horse", "donkey", "mule" -> new double[]{1.39, 1.6};
            case "llama", "trader_llama" -> new double[]{0.9, 1.87};
            case "ravager" -> new double[]{2.2, 2.2};
            case "ghast" -> new double[]{4.0, 4.0};
            case "phantom" -> new double[]{0.9, 0.5};
            default -> new double[]{0.6, 1.95};
        };
    }

    public boolean isHostile() {
        boolean day = Main.dayTime < 12500 || Main.dayTime > 23000;
        return switch (entityName) {
            // 原版: 蜘蛛白天中立(光照充足时), 夜晚主动敌对
            case "spider", "cave_spider" -> !day;
            case "zombie", "skeleton", "creeper",
                 "witch", "slime", "blaze", "ghast", "magma_cube", "phantom",
                 "pillager", "vindicator", "ravager", "husk", "drowned", "stray",
                 "wither_skeleton", "zombie_villager", "silverfish", "endermite",
                 "hoglin", "zoglin", "piglin_brute", "shulker",
                 "breeze", "bogged", "warden" -> true;
            default -> false;
        };
    }

    /**
     * 是否属于"被动物"（原版 {@code Animal} / {@code WaterAnimal} / {@code Ambient}）。
     *
     * <p>语义 = 不主动攻击、不因距离被自然消失（原版 {@code Animal.removeWhenFarAway} 恒 false）。
     * 会"被激怒后还手"的成员（羊驼/北极熊/蜜蜂/熊猫）也在这里 —— 那是
     * {@link #acceptsRetaliation()} 的职责，两件事互不冲突。
     *
     * <p>【#13 修复】原名单只有 12 项，**漏了 {@code donkey} / {@code ocelot} 等**
     * —— 而 {@code EntityManager.passivePoolFor} 恰恰会生成 donkey 与 ocelot。
     * 后果：它们被当成敌对生物 → ① 计入敌对刷怪上限（挤占怪物名额）；
     * ② 被 {@code despawnMobs} 按 32~128 格随机淘汰（原版动物不该消失）；
     * ③ 不进入 {@code trySpawnPassiveMobs} 的被动计数 → 被动上限失效。
     * 实测（红测复现）：白天露天平台上被统计出 7 只"敌对生物"，全部是 donkey。
     * <p>不含 {@code wolf}（项目把狼明确归入 {@link #isNeutral()} 的中立集合）。
     */
    public boolean isPassive() {
        return switch (entityName) {
            case "cow", "sheep", "pig", "chicken", "rabbit", "mooshroom",
                 "horse", "donkey", "mule", "llama", "trader_llama",
                 "cat", "ocelot", "parrot", "fox", "panda", "polar_bear", "bee",
                 "goat", "camel", "sniffer", "armadillo", "frog", "tadpole",
                 "turtle", "axolotl", "allay",
                 "villager", "wandering_trader", "strider",
                 "squid", "glow_squid", "dolphin", "bat",
                 "cod", "salmon", "pufferfish", "tropical_fish" -> true;
            default -> false;
        };
    }

    /**
     * 是否属于"中立生物"—— 未被激怒时不主动攻击玩家，**被玩家打过之后会还手**。
     *
     * <p>语义对应原版 {@code net.minecraft.world.entity.NeutralMob}：实现它的类会被挂上
     * {@code HurtByTargetGoal} + {@code ResetUniversalAngerTargetGoal}，从而
     * "被玩家打 → 记仇 → 反击 → 一段时间后消气"。
     *
     * <h2>【#20 修复】原名单漏了 iron_golem / bee / polar_bear</h2>
     * 反编译扫描服务端 jar（常量池里引用 {@code NeutralMob} 的类，1.21.11）得到**完整实现集合**：
     * <pre>
     *   IronGolem、Bee、Wolf、PolarBear、EnderMan、ZombifiedPiglin
     *   （羊驼/海豚/猪灵/山羊/河豚**都不实现**它 —— 它们各有别的机制）
     * </pre>
     * 旧名单只有 wolf/zombified_piglin/enderman/piglin/piglin_brute →
     * <b>铁傀儡、蜜蜂、北极熊被玩家打后既不记仇也不还手</b>
     * （{@code damage()} 里的 {@code isNeutral() && "player".equals(source)} 不成立 →
     * {@code angeredTimer} 永不置位 → {@code chasePlayer} 条件
     * {@code isHostile() || (isNeutral() && angeredTimer > 0)} 也永不成立）。
     * 铁傀儡尤其明显：原版打它会被 13 点伤害反打，这里却站着不动。
     *
     * <p>注：{@code piglin}/{@code piglin_brute} 在原版走另一套（{@code PiglinAi} 的 angerTime），
     * 项目用同一套 angeredTimer 近似，保留无害。
     */
    public boolean isNeutral() {
        return switch (entityName) {
            // 原版 NeutralMob 的完整实现集合
            case "wolf", "zombified_piglin", "enderman",
                 "iron_golem", "bee", "polar_bear" -> true;
            // 猪灵/猪灵蛮兵: 原版中立(走 PiglinAi 的 angerTime), 被玩家攻击后才敌对
            case "piglin", "piglin_brute" -> true;
            default -> false;
        };
    }

    /**
     * 原版生物互敌关系(各 Monster 类 initGoals 里的 NearestAttackableTargetGoal 目标选择器),
     * 只覆盖本核心已有的生物。此前 AI 只认玩家 -> 铁傀儡从不打怪(村庄防御/铁Farm 全废)、
     * 僵尸不追村民(无法感染)、驯服狼不护主。
     */
    public static boolean hunts(String hunter, String prey) {
        if (hunter.equals(prey)) return false;
        return switch (hunter) {
            case "iron_golem" -> switch (prey) {
                case "zombie", "zombie_villager", "husk", "drowned", "skeleton", "stray",
                     "wither_skeleton", "creeper", "spider", "cave_spider", "enderman",
                     "silverfish", "endermite", "slime", "magma_cube", "blaze", "ghast",
                     "piglin", "piglin_brute", "hoglin", "zoglin", "zombified_piglin",
                     "pillager", "vindicator", "evoker", "ravager", "vex", "phantom" -> true;
                default -> false;
            };
            // 僵尸/尸壳/溺尸: 村民是唯一的非玩家目标(击杀后按难度转僵尸村民)
            case "zombie", "zombie_villager", "husk", "drowned" -> prey.equals("villager");
            case "skeleton", "stray" -> prey.equals("villager");
            // 女巫也把村民当目标(原版 NearestAttackableWitchTargetGoal)
            case "witch" -> prey.equals("villager");
            case "pillager", "vindicator", "evoker", "ravager" ->
                prey.equals("villager") || prey.equals("iron_golem");
            // 狼: 骷髅是天生敌对(原版 WolfGoal); 野生狼额外捕猎兔/羊
            case "wolf" -> prey.equals("skeleton") || prey.equals("stray");
            case "piglin", "piglin_brute" -> switch (prey) {
                case "zombie", "zombie_villager", "husk", "drowned", "skeleton", "stray",
                     "wither_skeleton", "hoglin", "zoglin", "zombified_piglin" -> true;
                default -> false;
            };
            case "hoglin" -> prey.equals("piglin") || prey.equals("piglin_brute");
            default -> false;
        };
    }

    /** 本生物是否存在"捕猎其他生物"的关系(用于无关生物跳过每 8 tick 的全表扫描)。 */
    private static boolean huntsAnything(String hunter) {
        return switch (hunter) {
            case "iron_golem", "zombie", "zombie_villager", "husk", "drowned", "skeleton",
                 "stray", "witch", "pillager", "vindicator", "evoker", "ravager", "wolf",
                 "piglin", "piglin_brute", "hoglin" -> true;
            default -> false;
        };
    }

    /** 野生狼的捕猎目标(驯服后不再吃主人的羊/兔)。 */
    private boolean huntsAsWildWolf(String prey) {
        return !tamed && (prey.equals("rabbit") || prey.equals("sheep"));
    }

    /** 被别的生物打了之后是否会还手(原版 HurtByTargetGoal 的适用集合)。 */
    private boolean acceptsRetaliation() {
        return switch (entityName) {
            case "cow", "sheep", "pig", "chicken", "rabbit", "mooshroom", "squid",
                 "glow_squid", "bat", "horse", "donkey", "mule", "villager", "strider",
                 "axolotl", "allay", "turtle", "cod", "salmon", "pufferfish", "tropical_fish",
                 "ghast", "shulker", "slime", "magma_cube", "endermite", "silverfish",
                 "snow_golem", "item", "phantom" -> false;
            default -> true;
        };
    }

    /** 会被僵尸/掠夺者类吓得四散逃开的生物(原版 VillagerPanicTrigger 的村民侧)。 */
    private boolean isPanicPrey() {
        return "villager".equals(entityName);
    }

    private static boolean isScaryToVillager(String name) {
        return switch (name) {
            case "zombie", "zombie_villager", "husk", "drowned", "skeleton", "stray",
                 "wither_skeleton", "pillager", "vindicator", "evoker", "ravager",
                 "vex", "hoglin", "zoglin", "piglin", "piglin_brute" -> true;
            default -> false;
        };
    }

    public boolean burnsInDaylight() {
        return switch (entityName) {
            case "zombie", "skeleton", "husk", "stray", "zombie_villager" -> true;
            default -> false;
        };
    }

    /** 是否可被繁殖的被动生物(不含村民/马, 二者有独立逻辑)。 */
    public boolean isBreedable() {
        return switch (entityName) {
            case "cow", "sheep", "pig", "chicken", "rabbit", "mooshroom" -> true;
            default -> false;
        };
    }

    /** 某食物是否能喂养该可繁殖生物(原版食物表)。 */
    public static boolean isBreedFood(String mob, String food) {
        return switch (mob) {
            case "cow", "sheep", "mooshroom" -> "wheat".equals(food);
            case "pig" -> "carrot".equals(food) || "potato".equals(food) || "beetroot".equals(food);
            case "chicken" -> "wheat_seeds".equals(food) || "pumpkin_seeds".equals(food)
                             || "melon_seeds".equals(food) || "beetroot_seeds".equals(food);
            case "rabbit" -> "dandelion".equals(food) || "carrot".equals(food) || "golden_carrot".equals(food);
            default -> false;
        };
    }

    /** 按生物类型恢复成年体型(幼体成长为成年时调用)。 */
    public void applyAdultSize() {
        switch (entityName) {
            case "chicken" -> { this.width = 0.4; this.height = 0.7; }
            case "cow", "sheep", "mooshroom" -> { this.width = 0.9; this.height = 1.3; }
            case "pig" -> { this.width = 0.9; this.height = 0.9; }
            case "rabbit" -> { this.width = 0.4; this.height = 0.5; }
            case "spider", "cave_spider" -> { this.width = 1.4; this.height = 0.9; }
            case "enderman" -> { this.width = 0.6; this.height = 2.9; }
            case "creeper" -> { this.width = 0.6; this.height = 1.7; }
            default -> { this.width = 0.6; this.height = 1.95; }
        }
    }

    private float getAttackDamage() {
        return rawAttackDamage() * difficultyDamageMultiplier() + mobEffectMeleeBonus();
    }

    /** 生物侧力量/虚弱状态效果(药水、恼鬼等施加)。 */
    private float mobEffectMeleeBonus() {
        int str = effectLevel("strength");
        if (str >= 0) return 3.0f * (str + 1);
        if (effectLevel("weakness") >= 0) return -4.0f;
        return 0.0f;
    }

    /** 原版 Monster 伤害随难度缩放: 和平 0 / 简单 0.5 / 普通 1.0 / 困难 1.5。 */
    private float difficultyDamageMultiplier() {
        if (!isHostile()) return 1.0f;
        return switch (com.CharunCore.server.Main.difficulty) {
            case 0 -> 0.0f;
            case 1 -> 0.5f;
            case 3 -> 1.5f;
            default -> 1.0f;
        };
    }

    public float rawAttackDamage() {
        // MARK_MOB_WEAPON
        // 【#76】原版生物近战 = `ATTACK_DAMAGE` 属性 + **主手武器加成**（物品主手表值 − 1，
        //   因为物品表里的值已含玩家基础 1 点）。
        //   例：卫道士 5 + 铁斧(9−1) = 13（旧手写表 13 恰好对）、
        //       猪灵 5 + 金剑(4−1) = **8**（旧表落 default 2）、
        //       猪灵蛮兵 7 + 金斧(7−1) = **13**（旧表 7）、
        //       凋灵骷髅 2 + 石剑(5−1) = **6**（旧表 8）、铁傀儡 **15**（旧表 13）。
        if (!LEGACY_ENTITY_ATTR && !com.CharunCore.server.utils.ItemCombat.legacy()) {
            Double base = attrOf(entityName, 2);
            if (base != null && !sizeScaledHp(entityName)) {
                return (float) (base + weaponAttackBonus());
            }
        }
        return legacyRawAttackDamage();
    }

    /** 主手武器给近战伤害的加成（物品主手表值 − 1）。 */
    private double weaponAttackBonus() {
        int id = equipment[SLOT_MAINHAND];
        if (id <= 0) return 0;
        return com.CharunCore.server.utils.ItemCombat.weaponBonus(
                com.CharunCore.server.utils.BlockManager.itemIdToName(id));
    }

    /** 旧的手写近战伤害表（仅回退用）。 */
    private float legacyRawAttackDamage() {
        return switch (entityName) {
            case "zombie", "husk", "drowned", "zombie_villager" -> 3.0f;
            case "skeleton", "stray" -> 2.0f;
            case "creeper" -> 6.0f;
            case "spider" -> 2.0f;
            case "cave_spider" -> 2.0f;
            case "enderman" -> 7.0f;
            case "witch" -> 3.0f;
            case "slime" -> 2.0f;
            case "blaze" -> 6.0f;
            case "ghast" -> 17.0f;
            case "magma_cube" -> 4.0f;
            case "phantom" -> 3.0f;
            case "pillager" -> 5.0f;
            case "vindicator" -> 13.0f;
            case "ravager" -> 12.0f;
            case "wither_skeleton" -> 8.0f;
            // 铁傀儡: 原版随挥击高度 7~21 伤害, 这里取中值(此前落到 default 2.0 -> 打一只僵尸要 10 拳,
            // 村庄防御与铁傀儡农场实际不可用)
            case "iron_golem" -> 13.0f;
            case "wolf" -> 4.0f;
            case "hoglin" -> 5.5f;
            case "zoglin" -> 6.0f;
            case "piglin_brute" -> 7.0f;
            default -> 2.0f;
        };
    }

    public int getXpDrop() {
        if (isPassive()) return 1 + aiRng.nextInt(3);
        // 原版经验表: 烈焰人 10, 其余常规敌对 5
        return switch (entityName) {
            case "blaze" -> 10;
            case "wither_skeleton" -> 5;
            default -> 5;
        };
    }

    @Override
    public void damage(float amount, String source) {
        // 【#75】护甲减伤（原版 CombatRules.getDamageAfterAbsorb），物理来源才挡
        if (!LEGACY_ENTITY_ATTR && physicalSource(source)) amount = absorbByArmor(amount);
        // MARK_WITCH
        // 【#83】原版 `Witch.getDamageAfterMagicAbsorb`：
        //   `if (source.is(DamageTypeTags.WITCH_RESISTANT_TO)) damage *= 0.15F;`
        //   （`magic` / `indirect_magic` / `sonic_boom` / `thorns`）
        //   项目此前女巫和其他生物一样吃满魔法伤害 ⇒ 一瓶伤害药水能秒掉女巫。
        if ("witch".equals(entityName)
                && com.CharunCore.server.world.DamageTypes.isWitchResistant(source)) {
            amount *= 0.15f;
        }
        super.damage(amount, source);
        // 【#20 修复】"被打就逃"只适用于**非中立的**被动物。
        // bee/polar_bear/iron_golem 既是 isPassive() 又是 isNeutral() —— 旧条件让它们挨打后
        // 置 fleeTimer=60 转身逃跑，而下面 `fleeTimer > 0` 的分支优先于 `chasePlayer`，
        // 于是"记仇"被"逃跑"吃掉：实测蜜蜂被打后一路飞走 14 格、全程没还手。
        // 原版这类中立动物挨打是**反击**（HurtByTargetGoal），不是逃跑。
        if (deathTime == 0 && isPassive() && !isNeutral()) {
            fleeTimer = 60;
        }
        // B3: 低血逃跑 —— 敌对生物血量 <30% 时优先逃离战场(比原版聪明, 避免无脑送死)
        if (deathTime == 0 && isHostile() && health > 0 && health < maxHealth * 0.3f) {
            fleeTimer = Math.max(fleeTimer, 80);
        }
        if (deathTime == 0 && isNeutral() && "player".equals(source)) {
            angeredTimer = 240; // 被玩家攻击后约 12 秒敌对
            angerNearbySameKind();
        }
        // 原版: 末影人受击 33% 概率瞬移(8-32 格)。同步由 EntityManager.sendMove 每 tick
        // 绝对坐标广播完成, 客户端会看到瞬移跳变。
        if (deathTime == 0 && entityName.equals("enderman") && "player".equals(source)) {
            if (aiRng.nextInt(3) == 0) endermanTeleport();
        }
    }

    /** B4: 远处实体降频 tick 用的纯物理步进(无 AI)。物理照跑保持移动连续,
     *  只省寻路/索敌/游荡决策的开销; 卡墙时仍会起跳, 不会死站。 */
    public void tickPhysics() {
        super.tick();
        lastMoveBlocked = (wantedVx != 0 && vx == 0) || (wantedVz != 0 && vz == 0);
        if (jumpCooldown > 0) jumpCooldown--;
        if (deathTime == 0 && lastMoveBlocked && onGround) tryJumpObstacle();
    }

    @Override
    public void tick() {
        super.tick();
        // B4: 卡墙检测 —— 上 tick 有期望速度、物理后 vx/vz 被碰撞清零 = 撞墙。
        // wander 分支据此跳/换向; 追击分支也复用(寻路失败时直接跳)。
        lastMoveBlocked = (wantedVx != 0 && vx == 0) || (wantedVz != 0 && vz == 0);
        // #4 防卡地: 脚底陷入实心方块时上浮校正(结构方块生成于脚下/区块更新后可能被埋)。
        if (deathTime == 0 && isSolidAt(x, y + 0.1, z)) {
            int fy = (int) Math.floor(y);
            for (int i = 0; i < 3 && fy < 319; i++) {
                if (!isSolidAt(x, fy + 0.1, z)) break;
                fy++;
            }
            if (!isSolidAt(x, fy + 0.1, z)) {
                y = fy + 1.001;
                vy = 0;
                needsTeleport = true;
            }
        }
        if (entityName.equals("villager")) villagerRestockIfDue();
        if (entityName.equals("villager")) tickVillagerJob();

        // 猪灵以物易物(barter): 非战斗状态下, 检测 4 格内金锭掉落物并拾取;
        // 拾取后 120 tick(6 秒)在脚下吐出随机战利品(原版行为, 非下界/非和平才以物易物)。
        if (entityName.equals("piglin") && barterTimer < 0 && deathTime == 0) {
            int goldId = com.CharunCore.server.utils.BlockManager.getItemIdByName("gold_ingot");
            if (goldId > 0) {
                for (Entity e : EntityManager.getAllEntities()) {
                    if (!(e instanceof ItemEntity item)) continue;
                    if (item.dim != this.dim || item.itemId != goldId) continue;
                    if (item.pickupDelay > 0) continue;
                    double dx = item.x - x, dy = item.y - y, dz = item.z - z;
                    if (dx * dx + dy * dy + dz * dz < 4.0 * 4.0) {
                        item.remove();
                        barterTimer = 120;
                        break;
                    }
                }
            }
        }
        if (entityName.equals("piglin") && barterTimer >= 0) {
            barterTimer--;
            if (barterTimer == 0) {
                String loot = rollBarterLoot();
                if (loot != null) {
                    int lootId = com.CharunCore.server.utils.BlockManager.getItemIdByName(loot);
                    if (lootId > 0) {
                        ItemEntity drop = new ItemEntity(
                            EntityManager.allocateId(), x, y + 0.5, z, lootId, 1);
                        drop.dim = this.dim;
                        drop.pickupDelay = 20;
                        EntityManager.addEntity(drop);
                    } else {
                        // 战利品表里若有拼错/不存在的物品名, 原先会**静默不掉任何东西**
                        // (玩家视角: 猪灵吞了金锭)。这里显式告警一次, 避免同类问题再潜伏。
                        warnUnknownBarterLoot(loot);
                    }
                }
            }
        }
        // 原版: 末影人接触水(或雨)持续受伤害。这里按水中每 tick 1 点(drown 源),
        // 40 血约 2 秒死亡, 与原版"末影人怕水"行为一致。
        if (deathTime == 0 && entityName.equals("enderman") && isInFluid("water")) {
            damage(1.0f, "drown");
        }

        if (deathTime > 0) return;
        if (attackCooldown > 0) attackCooldown--;
        if (sonicBoomCooldown > 0) sonicBoomCooldown--;
        tickMobEffects();
        tickSpeciesBehaviour();
        if (cureTimer > 0) {
            cureTimer--;
            if (cureTimer == 0) {
                finishCure();
                return;
            }
        }
        if (noAI) {
            this.vx = 0;
            this.vz = 0;
            return;
        }
        if (jumpCooldown > 0) jumpCooldown--;
        if (angeredTimer > 0) angeredTimer--;

        NetworkHandler nearestPlayer = null;
        // 【#75】索敌半径 = 原版 FOLLOW_RANGE（此前写死 16 ⇒ 僵尸看不见 16 格外的玩家，
        //   而原版僵尸是 35、末影人 64、恶魂 100）。
        double nearestDistSq = followRange * followRange;

        for (NetworkHandler player : NetworkHandler.players.values()) {
            if (player.isDead || player.currentDim != this.dim) continue;
            // 原版: 创造/旁观玩家不作为索敌目标(怪物不追击, 游荡行为不受影响)。
            // 曾为调试改成追击创造 -> 追着飞走的创造玩家冲进未加载区块, 是生物系统卡死的触发器之一。
            if (player.gameMode == 1 || player.gameMode == 3) continue;
            double dx = player.x - x;
            double dy = player.y - y;
            double dz = player.z - z;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq < nearestDistSq) {
                nearestDistSq = distSq;
                nearestPlayer = player;
            }
        }

        // ★【生物交互 · 拴绳】原版 `Entity.tickLeash`：距离 > 10 断裂，> 4 时被牵回。
        //   必须放在 AI 分支链**之前**：靠写 `hasMoveTarget` 复用已有的 A* 跟随，
        //   否则拴着的动物仍会自己乱逛（hasMoveTarget 在链尾，会被游荡分支抢走）。
        if (leashHolderEid != 0) tickLeash();

        // 生物互敌索敌(节流): 铁傀儡打怪 / 僵尸追村民 / 狼护主 / 被打了还手
        if (deathTime == 0 && (huntsAnything(entityName) || isPanicPrey() || acceptsRetaliation())) {
            if (--mobTargetScan <= 0) {
                mobTargetScan = 8 + (id & 7);
                scanMobTargets();
            } else if (mobTarget != null
                && (mobTarget.deathTime > 0 || mobTarget.health <= 0
                    || mobTarget.dim != this.dim)) {
                mobTarget = null;
                mobTargetDistSq = Double.MAX_VALUE;
            }
        }
        // 玩家与互敌生物二选一: 谁近打谁(否则铁傀儡在有玩家时反而不打僵尸, 村庄防御失效)
        boolean chasePlayer =
            (isHostile() || (isNeutral() && angeredTimer > 0)) && nearestPlayer != null;
        if (chasePlayer && mobTarget != null && mobTargetDistSq < nearestDistSq) {
            chasePlayer = false;
        }

        // 潜影贝: 原地不动、周期性开壳射击(原版不追击、不游走)
        if ("shulker".equals(entityName)) {
            this.vx = 0; this.vz = 0;
            if (nearestPlayer != null && nearestDistSq < 256.0 && attackCooldown <= 0) {
                EntityManager.broadcastEntityAttack(this);
                shootAt(nearestPlayer);
                attackCooldown = 40;
            }
            return;
        }

        // 末影人: 被玩家注视即激怒(原版 EnderMan.isLookedAtByPlayer), 戴雕刻南瓜时不被针对。
        // 曾只有"被打"才敌对 -> 末影人完全没有"别看它"的核心机制。
        if ("enderman".equals(entityName) && angeredTimer <= 0 && isLookedAtByPlayer()) {
            angeredTimer = 60;
            EntityManager.broadcastEntityAttack(this);
        }

        // B3: 低血逃跑优先于追击 —— 血量 <30% 的敌对生物/被咬的被动生物背向威胁逃离。
        // 威胁源先看玩家, 玩家不在附近时退化为"打过我的那只生物" —— 原实现只认玩家,
        // 于是附近没玩家时牛羊被狼咬、村民被僵尸打只会站着挨打。
        double fleeTx = Double.NaN, fleeTz = Double.NaN;
        if (nearestPlayer != null) {
            fleeTx = nearestPlayer.x;
            fleeTz = nearestPlayer.z;
        } else if (lastAttackerMob != null && mobAggroTicks > 0 && lastAttackerMob.deathTime == 0) {
            fleeTx = lastAttackerMob.x;
            fleeTz = lastAttackerMob.z;
        }
        if (fleeTimer > 0 && !Double.isNaN(fleeTx)) {
            fleeTimer--;
            double dx = x - fleeTx;
            double dz = z - fleeTz;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.001) dist = 0.001;
            // ★★★【#159】逃跑必须**绕障**：旧实现朝反方向直线冲，撞墙就原地转圈
            //   （实机"被攻击后原地转圈不逃跑"）。这里把逃跑点量化到 4 格网格，
            //   避免每 tick 目标都变导致 A* 反复重算。
            double fx = Math.floor((x + dx / dist * 8.0) / 4.0) * 4.0 + 2.0;
            double fz = Math.floor((z + dz / dist * 8.0) / 4.0) * 4.0 + 2.0;
            double fy = resolveSurfaceY(fx, y, fz);
            if (!navFollowTarget(fx, fy, fz, 0.25)) {
                vx = (dx / dist) * 0.25;
                vz = (dz / dist) * 0.25;
                this.yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                this.yaw = ((this.yaw % 360) + 360) % 360;
                tryJumpObstacle();
            }
        } else if (chasePlayer) {
            // B2: EntityTargetEvent —— 插件可取消索敌或改写目标
            var targetEvent = com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                    new com.CharunCore.server.plugin.event.events.EntityTargetEvent(this, nearestPlayer, nearestPlayer));
            if (targetEvent.isCancelled()) return;
            nearestPlayer = targetEvent.getTarget();
            if (nearestPlayer == null) return;
            double dx = nearestPlayer.x - x;
            double dz = nearestPlayer.z - z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.001) dist = 0.001;

            // 苦力怕 fuse: 靠近玩家(<2.5 格)点燃引信, 1.5 秒后爆炸(原版行为)。
            // 引信期间停止攻击逻辑, 持续靠近玩家。
            if (entityName.equals("creeper")) {
                if (fuseTimer < 0 && dist < 2.5 && Math.abs(nearestPlayer.y - y) < 2.0) {
                    fuseTimer = 30;
                    EntityManager.broadcastCreeperSwell(this, 1);
                    EntityManager.broadcastSoundAt(
                        this, "minecraft:entity.creeper.primed", 1.0f, 1.0f);
                }
                if (fuseTimer >= 0) {
                    fuseTimer--;
                    double speed = 0.20;
                    vx = (dx / dist) * speed;
                    vz = (dz / dist) * speed;
                    this.yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                    this.yaw = ((this.yaw % 360) + 360) % 360;
                    tryJumpObstacle();
                    if (fuseTimer == 0) {
                        EntityManager.broadcastCreeperSwell(this, -1);
                        explode(nearestPlayer);
                        return;
                    }
                    // 原版: 引信期间玩家逃出 6 格 → 中止爆炸
                    if (dist > 6.0) {
                        fuseTimer = -1;
                        EntityManager.broadcastCreeperSwell(this, -1);
                    }
                    return;
                }
            }

            // 远程生物发射射弹。恶魂在远距离作战(原版约 20..100 格), 其余保持中距离。
            boolean ranged = isRanged();
            double rangedMin = "ghast".equals(entityName) ? 8.0 : 4.0;
            double rangedMax = "ghast".equals(entityName) ? 100.0 : 18.0;
            if (ranged && dist > rangedMin && dist < rangedMax && attackCooldown <= 0) {
                EntityManager.broadcastEntityAttack(this);
                shootAt(nearestPlayer);
                attackCooldown = switch (entityName) {
                    case "ghast" -> 100;    // 约 5 秒一发
                    case "blaze" -> 100;    // 三连火球齐射后约 5 秒
                    case "witch", "bogged" -> 60;
                    case "breeze" -> 45;
                    default -> 40;
                };
                if ("breeze".equals(entityName) && onGround) {
                    vy = 0.52; onGround = false; // 旋风人伴随弹跳位移
                }
                aiTimer = 5;
            } else if ("warden".equals(entityName) && dist > 2.5 && dist <= 15.0 && sonicBoomCooldown <= 0) {
                fireSonicBoom(nearestPlayer);
                sonicBoomCooldown = 80;
            } else if (dist < 1.8 && Math.abs(nearestPlayer.y - y) < 2.5 && attackCooldown <= 0) {
                EntityManager.broadcastEntityAttack(this);
                float damage = getAttackDamage();
                nearestPlayer.damagePlayer(damage, "mob", x, z);
                // 凋灵骷髅/洞穴蜘蛛的近战附加效果(此前完全没有 -> 洞穴蜘蛛无毒, 打玩家像普通蜘蛛)
                String[] rider = meleeRiderEffect();
                if (rider != null && !nearestPlayer.isDead) {
                    nearestPlayer.addEffect(rider[0],
                        Integer.parseInt(rider[1]), Integer.parseInt(rider[2]));
                }
                // 【#81】生物攻击附加击退（`attack_knockback`），玩家抗性在 knockback() 内结算
                if (!LEGACY_KNOCKBACK && attackKnockback > 0 && !nearestPlayer.isDead) {
                    double kdx = nearestPlayer.x - x, kdz = nearestPlayer.z - z;
                    double kh = Math.sqrt(kdx * kdx + kdz * kdz);
                    if (kh > 0.001) {
                        double kbs = attackKnockback * 0.5;
                        nearestPlayer.knockback(kdx / kh * kbs, kdz / kh * kbs, 0.0);
                    }
                }
                if (entityName.equals("creeper")) {
                    explode(nearestPlayer);
                    return;
                }
                attackCooldown = 20;
                // 原版: 怪物近战攻击不击退玩家(击退仅来自玩家侧/爆炸等)
            } else {
                double speed = baseMoveSpeed();
                // 迟缓/冲刺: 原版 MOVEMENT_SPEED 每级 ∓20%
                int slowLvl = effectLevel("slowness");
                int speedLvl = effectLevel("speed");
                if (slowLvl >= 0) speed *= Math.max(0.2f, 1.0f - 0.2f * (slowLvl + 1));
                if (speedLvl >= 0) speed *= 1.0f + 0.2f * (speedLvl + 1);
                // 远程生物(骷髅/流浪者/女巫/溺尸)保持交战距离: 玩家逼近(<5)时面向玩家倒退拉开距离(原版行为)。
                // 恶魂/烈焰人不会后退 —— 曾一并套用后退逻辑导致恶魂总是贴脸飘走。
                if (isRanged() && keepsDistance() && dist < 5.0) {
                    vx = -(dx / dist) * speed;
                    vz = -(dz / dist) * speed;
                    this.yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                    this.yaw = ((this.yaw % 360) + 360) % 360;
                    tryJumpObstacle();
                } else {
                // ★★★【#159】A* 寻路（绕障）。旧实现用 `Pathfinder.step` 每 8 tick 取一步，
                //   一旦前方被挡就退化成"直线 homing" ⇒ 贴墙原地转圈、永远绕不过墙角
                //   （实机"打不到目标时不另寻路而是原地转圈"）。
                double mvx = dx / dist, mvz = dz / dist;
                double navTxGoal = nearestPlayer.x, navTyGoal = nearestPlayer.y, navTzGoal = nearestPlayer.z;
                // 若目标超出单次 A* 搜索窗 (>24 格)，沿方向步进投射到 20 格处真实地表接力寻路 (#4)
                if (dist > 24.0) {
                    navTxGoal = x + mvx * 20.0;
                    navTzGoal = z + mvz * 20.0;
                    navTyGoal = resolveSurfaceY(navTxGoal, y, navTzGoal);
                }
                boolean navOk = navFollowTarget(navTxGoal, navTyGoal, navTzGoal, speed);
                if (navOk) {
                    mvx = vx; mvz = vz;          // navFollowTarget 已设好 vx/vz/yaw
                } else {
                    vx = mvx * speed;
                    vz = mvz * speed;
                }
                // 幻翼: 地面寻路对它无意义, 直接三维逼近玩家(俯冲)后才进得了 1.8 格近战判定
                if ("phantom".equals(entityName)) {
                    double dy = (nearestPlayer.y + 1.0) - (y + 0.5);
                    double d3 = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d3 > 0.001) {
                        double fs = 0.20;
                        vx = dx / d3 * fs;
                        vy = dy / d3 * fs;
                        vz = dz / d3 * fs;
                        this.onGround = false;
                    }
                }
                if (!navOk) {
                    this.yaw = (float) Math.toDegrees(Math.atan2(-mvx, mvz));
                    this.yaw = ((this.yaw % 360) + 360) % 360; // #41 归一化
                    tryJumpObstacle();
                }
                aiTimer = 5;
                }
            }
        } else if (mobTarget != null) {
            // 生物互敌: 远程射击 / 近战命中 / 逼近
            double dx = mobTarget.x - x;
            double dz = mobTarget.z - z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.001) dist = 0.001;
            boolean ranged = isRanged();
            if (ranged && dist > 4.0 && dist < 18.0 && attackCooldown <= 0) {
                EntityManager.broadcastEntityAttack(this);
                shootAt(mobTarget);
                attackCooldown = "witch".equals(entityName) ? 60 : 40;
                aiTimer = 5;
            } else if (dist < 2.2 && Math.abs(mobTarget.y - y) < 2.5 && attackCooldown <= 0) {
                meleeHurtMob(mobTarget);
            } else {
                double speed = chaseBaseSpeed();
                if (ranged && dist <= 4.0) speed = -speed; // 远程怪贴脸时拉开距离
                // 【#159】生物互敌也走寻路：旧实现直线冲 ⇒ 隔着墙角永远打不到（原地转圈）
                if (speed > 0 && navFollowTarget(mobTarget.x, mobTarget.y, mobTarget.z, speed)) {
                    // navFollowTarget 已设好 vx/vz/yaw
                } else {
                    vx = (dx / dist) * speed;
                    vz = (dz / dist) * speed;
                    this.yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                    this.yaw = ((this.yaw % 360) + 360) % 360;
                    tryJumpObstacle();
                }
            }
        } else if (fleeFrom != null && isPanicPrey()) {
            // 村民恐慌: 僵尸/掠夺者逼近时四散逃开(原版 VillagerPanicTrigger)
            double dx = x - fleeFrom.x;
            double dz = z - fleeFrom.z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.001) dist = 0.001;
            // 【#159】村民恐慌也绕障（量化逃跑点，避免每 tick 重算）
            double px = Math.floor((x + dx / dist * 7.0) / 4.0) * 4.0 + 2.0;
            double pz = Math.floor((z + dz / dist * 7.0) / 4.0) * 4.0 + 2.0;
            double py = resolveSurfaceY(px, y, pz);
            if (!navFollowTarget(px, py, pz, 0.22)) {
                vx = (dx / dist) * 0.22;
                vz = (dz / dist) * 0.22;
                this.yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                this.yaw = ((this.yaw % 360) + 360) % 360;
                tryJumpObstacle();
            }
        } else if (fleeTimer > 0 && nearestPlayer != null) {
            fleeTimer--;
            double dx = x - nearestPlayer.x;
            double dz = z - nearestPlayer.z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.001) dist = 0.001;
            double px = Math.floor((x + dx / dist * 8.0) / 4.0) * 4.0 + 2.0;
            double pz = Math.floor((z + dz / dist * 8.0) / 4.0) * 4.0 + 2.0;
            double py = resolveSurfaceY(px, y, pz);
            if (!navFollowTarget(px, py, pz, 0.25)) {
                vx = (dx / dist) * 0.25;
                vz = (dz / dist) * 0.25;
                this.yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                this.yaw = ((this.yaw % 360) + 360) % 360;
                tryJumpObstacle();
            }
        } else if (inFlowingWater()) {
            // 【生电 F6】在流动水里: 交给水流搬运, 不做陆地游荡决策。
            // 本引擎 AI 直接覆写 vx/vz, 若这里再写一次速度, 每刻叠加的水流推力会被清零
            // —— 表现就是"水流冲不动怪", 刷怪塔的水道冲怪/掉落物汇流全部失效。
        } else if (hasMoveTarget) {
            // 定点移动(村民夜间回床/拴绳): 使用统一 A* 寻路 + 真实地表解析
            double dx = moveTargetX - x, dz = moveTargetZ - z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.9) {
                hasMoveTarget = false;
            } else {
                double ty = resolveSurfaceY(moveTargetX, y, moveTargetZ);
                if (!navFollowTarget(moveTargetX, ty, moveTargetZ, 0.16)) {
                    if (--moveTargetPathTimer <= 0) {
                        moveTargetPathTimer = 10;
                        moveTargetStep = Pathfinder.step(dim, x, y, z, moveTargetX, y, moveTargetZ);
                    }
                    double mvx = moveTargetStep != null ? moveTargetStep[0] : dx / dist;
                    double mvz = moveTargetStep != null ? moveTargetStep[2] : dz / dist;
                    int up = moveTargetStep != null ? moveTargetStep[1] : 0;
                    double mlen = Math.sqrt(mvx * mvx + mvz * mvz);
                    if (mlen < 0.001) { mvx = dx / dist; mvz = dz / dist; mlen = 1.0; }
                    vx = (mvx / mlen) * 0.16;
                    vz = (mvz / mlen) * 0.16;
                    this.yaw = (float) Math.toDegrees(Math.atan2(-mvx, mvz));
                    this.yaw = ((this.yaw % 360) + 360) % 360;
                    if (up > 0 && onGround && jumpCooldown <= 0) {
                        vy = JUMP_VELOCITY; onGround = false; jumpCooldown = 10;
                    } else {
                        tryJumpObstacle();
                    }
                }
            }
        } else {
            if (fleeTimer > 0) fleeTimer--;
            aiTimer--;
            if (aiTimer <= 0) {
                // 【#4 / #10】按生物介质选择游荡点：水生游向水域，飞行游向空域，陆地采样真实地形表面
                boolean aquatic = isAquaticMob();
                aiTimer = aquatic ? (15 + aiRng.nextInt(30)) : (20 + aiRng.nextInt(45));
                wanderMoving = aquatic ? (aiRng.nextInt(10) != 0) : (aiRng.nextInt(4) != 0);
                if (wanderMoving) {
                    Pathfinder.Mode mode = isFlyingMob() ? Pathfinder.Mode.FLY
                            : (isAquaticMob() ? Pathfinder.Mode.SWIM : Pathfinder.Mode.WALK);
                    double[] picked = Pathfinder.pickWanderTarget(dim, x, y, z, mode,
                            mobClearance(), canOpenDoors(), isFreezeImmune(),
                            java.util.concurrent.ThreadLocalRandom.current());
                    if (picked != null) {
                        navWanderTargetX = picked[0];
                        navWanderTargetY = picked[1];
                        navWanderTargetZ = picked[2];
                        navWanderHasTarget = true;
                        navClear();
                    } else {
                        // 无可用目标时不彻底放弃：退回局部微移方向
                        double ang = aiRng.nextFloat() * Math.PI * 2;
                        double r = 3.0 + aiRng.nextInt(4);
                        navWanderTargetX = x + Math.cos(ang) * r;
                        navWanderTargetZ = z + Math.sin(ang) * r;
                        navWanderTargetY = isFlyingMob() ? y + (aiRng.nextInt(5) - 2) : y;
                        navWanderHasTarget = true;
                        navClear();
                    }
                } else {
                    // 短暂待机时随机小幅环顾，表现生动不僵直 (#10)
                    this.yaw = (this.yaw + (aiRng.nextFloat() - 0.5f) * 90f + 360f) % 360f;
                }
            }
            if (wanderMoving && navWanderHasTarget) {
                double speed = isPassive() ? 0.10 : 0.12;
                if (!navFollowTarget(navWanderTargetX, navWanderTargetY,
                        navWanderTargetZ, speed)) {
                    vx = 0; vz = 0;
                    navWanderHasTarget = false;
                    aiTimer = Math.min(aiTimer, 8);
                }
            } else {
                vx = 0; vz = 0;
            }
        }

        // 陆地生物落水主动上浮游动（原版 FloatGoal），水生生物在水中由目标高度驱动游动
        if (deathTime == 0 && !isFlyingMob() && isInFluid("water")) {
            if (isAquaticMob()) {
                if (!navWanderHasTarget) vy = Math.max(-0.04, Math.min(0.04, vy));
            } else if (vy < 0.08) {
                vy = 0.08;
            }
        }

        // B4: 记录期望速度供下 tick 卡墙检测
        wantedVx = vx; wantedVz = vz;

        // B3: 趋利避害 —— 前方是危险/深崖时绕开（已身处危险中则允许逃出；水生/飞行生物除外）
        if (deathTime == 0 && (vx != 0 || vz != 0) && !isFlyingMob() && !isAquaticMob()) {
            steerAroundHazard();
        }

        if (burnsInDaylight() && dim == DimensionType.OVERWORLD) {
            long t = Main.dayTime;
            boolean day = t < 12000 || t > 23500;
            if (day && EntityManager.hasSkyAccess(this)) {
                var combustEvt = com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                        new com.CharunCore.server.plugin.event.events.EntityCombustEvent(this, 100));
                if (!combustEvt.isCancelled() && combustEvt.getDuration() > 0) {
                    fireTicks = Math.max(fireTicks, combustEvt.getDuration());
                }
            }
        }

        // BUG8: 着火状态翻转时, 立即广播给客户端, 使燃烧中的怪物真正显示火焰。
        boolean onFire = fireTicks > 0;
        if (onFire != lastFireBroadcast) {
            lastFireBroadcast = onFire;
            EntityManager.broadcastEntityFire(this, onFire);
        }

        if (health <= 0 && deathTime == 0) {
            deathTime = 1;
            onDeath();
        }

        // ── 繁殖 / 幼体成长 (被动可繁殖生物) ──
        if (baby) {
            babyAge++;
            if (babyAge >= BABY_MATURE) {
                baby = false;
                babyAge = 0;
                applyAdultSize();
                EntityManager.broadcastBaby(this);
            }
        } else if (isBreedable()) {
            if (breedCooldown > 0) breedCooldown--;
            if (loveTimer > 0) {
                loveTimer--;
                if (loveTimer > 0 && breedCooldown <= 0) {
                    // 寻找附近同种且同样处于发情期、不在冷却的伴侣
                    for (Entity e
                            : EntityManager.getEntities().values()) {
                        if (!(e instanceof MobEntity o) || o == this) continue;
                        if (!o.entityName.equals(this.entityName) || o.baby) continue;
                        if (o.loveTimer <= 0 || o.breedCooldown > 0) continue;
                        double dx = o.x - x, dy = o.y - y, dz = o.z - z;
                        if (dx * dx + dy * dy + dz * dz > 4.0) continue; // 2 格内配对
                        com.CharunCore.server.network.NetworkHandler feeder = findNearestPlayer(16.0);
                        var breedEvt = com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                                new com.CharunCore.server.plugin.event.events.EntityBreedEvent(null, this, o, feeder));
                        if (breedEvt.isCancelled()) {
                            this.loveTimer = 0;
                            o.loveTimer = 0;
                            break;
                        }
                        EntityManager.spawnBaby(this, o);
                        this.breedCooldown = BREED_CD;
                        o.breedCooldown = BREED_CD;
                        this.loveTimer = 0;
                        o.loveTimer = 0;
                        if (feeder != null) {
                            com.CharunCore.server.advancement.AdvancementManager.onBredAnimals(feeder, this.entityName);
                            com.CharunCore.server.world.StatisticsManager.add(feeder, "custom", "animals_bred", 1);
                        }
                        break;
                    }
                }
            }
        }
    }

    private boolean isRanged() {
        return switch (entityName) {
            case "skeleton", "stray", "wither_skeleton", "witch", "drowned",
                 "ghast", "blaze", "pillager", "shulker", "breeze", "bogged" -> true;
            default -> false;
        };
    }

    /** 会主动拉开/维持射程的远程生物(恶魂、烈焰人、旋风人不无脑后退)。 */
    private boolean keepsDistance() {
        return switch (entityName) {
            case "skeleton", "stray", "wither_skeleton", "witch", "drowned", "pillager", "bogged" -> true;
            default -> false;
        };
    }

    /**
     * 是否有玩家把准星指着自己(视线到实体的垂距小于实体半径, 距离 ≤32)。
     * 头戴雕刻南瓜时原版末影人不会敌对, 这里同样豁免。
     */
    private boolean isLookedAtByPlayer() {
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.isDead || p.currentDim != this.dim) continue;
            if (p.wearingCarvedPumpkin()) continue;
            double dx = this.x - p.x;
            double dy = (this.y + this.height / 2.0) - (p.y + 1.62);
            double dz = this.z - p.z;
            double yaw = Math.toRadians(p.yaw), pitch = Math.toRadians(p.pitch);
            double lx = -Math.sin(yaw) * Math.cos(pitch);
            double ly = -Math.sin(pitch);
            double lz = Math.cos(yaw) * Math.cos(pitch);
            double t = dx * lx + dy * ly + dz * lz;   // 沿视线投影长度
            if (t <= 0.0 || t > 32.0) continue;
            double px = dx - lx * t, py = dy - ly * t, pz = dz - lz * t;
            double perp = Math.sqrt(px * px + py * py + pz * pz);
            if (perp <= Math.max(0.6, this.width)) return true;
        }
        return false;
    }

    /**
     * 末影人瞬移(原版 teleportTo 语义): 8-32 格随机, 但必须落在"脚下实心 + 上方 3 格净空"的
     * 位置并做多次尝试。曾直接按角度位移 -> 经常瞬移进实心方块里卡住/被挤出。
     */
    private void endermanTeleport() {
        for (int attempt = 0; attempt < 8; attempt++) {
            double ang = aiRng.nextDouble() * Math.PI * 2;
            double dist = 8.0 + aiRng.nextDouble() * 24.0;
            double nx = x + Math.cos(ang) * dist;
            double nz = z + Math.sin(ang) * dist;
            int bx = (int) Math.floor(nx), bz = (int) Math.floor(nz);
            int by = (int) Math.floor(y);
            // 在原高度附近上下找一层可站立的空位
            for (int dyTry = 0; dyTry <= 3; dyTry++) {
                for (int sign : new int[]{-1, 1}) {
                    int ty = by + dyTry * sign;
                    if (hasStandSpace(ty, bx, bz)) {
                        this.x = bx + 0.5; this.y = ty; this.z = bz + 0.5;
                        this.vx = 0; this.vz = 0; this.vy = 0;
                        return;
                    }
                }
            }
        }
    }

    /** 脚下实心、身体两格为空气 —— 可安全站立。 */
    private boolean hasStandSpace(int feetY, int bx, int bz) {
        int below = com.CharunCore.server.world.WorldManager.getBlockStateCached(this.dim, bx, feetY - 1, bz);
        if (below == 0) return false;
        if (!com.CharunCore.server.utils.BlockStateHelper.isSolidOpaque(below)) return false;
        for (int dy = 0; dy <= 2; dy++) {
            int st = com.CharunCore.server.world.WorldManager.getBlockStateCached(this.dim, bx, feetY + dy, bz);
            if (st != 0) return false;
        }
        return true;
    }

    /**
     * 每 8~15 tick 扫描一次(按实体 id 错峰, 避免全部生物同 tick 全表扫描):
     * 找最近的互敌生物、村民的恐吓源、以及"被谁打了"的还手目标。
     */
    private void scanMobTargets() {
        mobTarget = null;
        mobTargetDistSq = Double.MAX_VALUE;
        fleeFrom = null;
        double bestFlee = Double.MAX_VALUE;

        NetworkHandler ownerPlayer =
            (tamed && owner != null) ? NetworkHandler.players.get(owner) : null;

        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity o) || o == this) continue;
            if (o.dim != this.dim || o.deathTime > 0 || o.health <= 0) continue;
            double dx = o.x - x, dy = o.y - y, dz = o.z - z;
            double dSq = dx * dx + dy * dy + dz * dz;
            if (dSq > 324.0) continue; // 18 格内才考虑

            boolean prey = hunts(entityName, o.entityName)
                || ("wolf".equals(entityName) && huntsAsWildWolf(o.entityName));
            // 驯服狼护主: 主人身边 12 格内的敌对生物即为目标(近似原版 WolfGuardGoal)
            if (!prey && "wolf".equals(entityName) && tamed && ownerPlayer != null && o.isHostile()) {
                double ox = o.x - ownerPlayer.x, oz = o.z - ownerPlayer.z;
                if (ox * ox + oz * oz < 144.0) prey = true;
            }
            if (prey && dSq < mobTargetDistSq) {
                mobTarget = o;
                mobTargetDistSq = dSq;
            }
            if (isPanicPrey() && isScaryToVillager(o.entityName)
                && dSq < 144.0 && dSq < bestFlee) {
                bestFlee = dSq;
                fleeFrom = o;
            }
        }

        if (acceptsRetaliation() && mobAggroTicks > 0 && lastAttackerMob != null
            && lastAttackerMob != this && lastAttackerMob.deathTime == 0
            && lastAttackerMob.health > 0 && lastAttackerMob.dim == this.dim) {
            double dx = lastAttackerMob.x - x, dy = lastAttackerMob.y - y;
            double dz = lastAttackerMob.z - z;
            double dSq = dx * dx + dy * dy + dz * dz;
            if (dSq <= 324.0 && dSq < mobTargetDistSq) {
                mobTarget = lastAttackerMob;
                mobTargetDistSq = dSq;
            }
        }
    }

    /** 追击速度(与玩家追击分支同一套数值 + 迟缓/冲刺状态修正)。 */
    private double chaseBaseSpeed() {
        double speed = baseMoveSpeed();
        int slowLvl = effectLevel("slowness");
        int speedLvl = effectLevel("speed");
        if (slowLvl >= 0) speed *= Math.max(0.2f, 1.0f - 0.2f * (slowLvl + 1));
        if (speedLvl >= 0) speed *= 1.0f + 0.2f * (speedLvl + 1);
        return speed;
    }

    /** 僵尸村民治疗开始(原版 ZombieVillager.startConverting): 需先有虚弱效果再喂金苹果。 */
    public void beginCure() {
        cureTimer = 3600 + aiRng.nextInt(2400); // 原版 3~5 分钟
        persistRequired = true;                  // 治疗中的村民不能被自然消失清掉
        addEffect("strength", 0, cureTimer);    // 转化期间力量 I
    }

    private void finishCure() {
        MobEntity v = new MobEntity(EntityManager.allocateId(), "villager", x, y, z);
        v.dim = this.dim;
        v.yaw = this.yaw;
        v.persistRequired = this.persistRequired;
        EntityManager.addEntity(v);
        EntityManager.broadcastSoundAt(this, "minecraft:entity.zombie_villager.cure", 1.0f, 1.0f);
        com.CharunCore.server.network.NetworkHandler curer = findNearestPlayer(24.0);
        if (curer != null) {
            com.CharunCore.server.advancement.AdvancementManager.onCuredZombieVillager(curer);
        }
        // 治疗成功不掉战利品也不掉经验(与原版一致), 因此直接 remove 而不走 onDeath
        remove();
    }

    private NetworkHandler findNearestPlayer(double maxDist) {
        NetworkHandler best = null;
        double bestSq = maxDist * maxDist;
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p == null || p.currentDim != this.dim) continue;
            double dx = p.x - this.x, dy = p.y - this.y, dz = p.z - this.z;
            double d2 = dx * dx + dy * dy + dz * dz;
            if (d2 <= bestSq) { bestSq = d2; best = p; }
        }
        return best;
    }

    /** 原版: 僵尸类击杀村民时按难度"感染"成僵尸村民(简单 0% / 普通 50% / 困难 100%),
     *  而不是直接杀死 —— 这是村民转化与治疗链条的唯一入口。 */
    private void convertVillagerIfZombieKilled() {
        if (!"villager".equals(entityName)) return;
        MobEntity killer = lastAttackerMob;
        if (killer == null || killer.deathTime > 0) return;
        if (!switch (killer.entityName) {
            case "zombie", "zombie_villager", "husk", "drowned" -> true;
            default -> false;
        }) return;
        double chance = Main.difficulty >= 3 ? 1.0 : Main.difficulty == 2 ? 0.5 : 0.0;
        if (aiRng.nextDouble() >= chance) return;
        MobEntity zv = new MobEntity(EntityManager.allocateId(), "zombie_villager", x, y, z);
        zv.dim = this.dim;
        zv.yaw = this.yaw;
        zv.baby = this.baby;
        // 原版: 感染生成的僵尸村民必须标记持久, 否则玩家走开/重启后这只村民连同治疗进度
        // 会被自然消失逻辑清掉。
        zv.persistRequired = true;
        EntityManager.addEntity(zv);
        EntityManager.broadcastSoundAt(this, "minecraft:entity.zombie.infect", 1.0f, 1.0f);
    }

    /** 近战附加效果(原版 doHurtTarget 里的 MobEffectInstance)。 */
    private String[] meleeRiderEffect() {
        return switch (entityName) {
            // 凋灵骷髅: 凋零 10 秒(下界要塞的核心威胁, 也是头颅/煤炭来源)
            case "wither_skeleton" -> new String[]{"wither", "0", "200"};
            // 洞穴蜘蛛: 简单/普通 毒I 5 秒, 困难 毒II 10 秒
            case "cave_spider" -> Main.difficulty >= 3
                ? new String[]{"poison", "1", "200"}
                : new String[]{"poison", "0", "100"};
            default -> null;
        };
    }

    /** 生物近战命中另一只生物: 走统一 damage(带仇恨), 附少量击退防止贴脸叠模型。 */
    private void meleeHurtMob(MobEntity o) {
        EntityManager.broadcastEntityAttack(this);
        o.damage(getAttackDamage(), "mob", this);
        String[] rider = meleeRiderEffect();
        if (rider != null && o.health > 0 && o.deathTime == 0) {
            o.addEffect(rider[0], Integer.parseInt(rider[1]), Integer.parseInt(rider[2]));
        }
        double dx = o.x - x, dz = o.z - z;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d > 0.001) {
            // MARK_AKB
            // 【#81】原版 `LivingEntity.doHurtTarget`：`knockback(getKnockback() * 0.5, ...)`，
            //   而 `getKnockback` 的基数就是 `ATTACK_KNOCKBACK` 属性
            //   （疣猪兽/僵尸疣猪兽 1.0、掠夺兽/监守者 1.5）。
            //   项目此前固定 0.25，所有生物击退一模一样。
            double kb = 0.25 + (LEGACY_KNOCKBACK ? 0 : attackKnockback * 0.5);
            kb *= (1.0 - o.knockbackResistance());
            o.vx += dx / d * kb;
            o.vz += dz / d * kb;
        }
        attackCooldown = 20;
    }

    /** P4-3: 朝玩家发射射弹(骷髅射箭 / 女巫扔药水)。 */
    private void shootAt(NetworkHandler target) {
        shootAt(target.x, target.y + 1.0, target.z, target);
    }

    /** 生物互敌: 朝另一只生物发射射弹(playerTarget=null, 射手记为 mobShooter)。 */
    private void shootAt(MobEntity target) {
        shootAt(target.x, target.y + target.height * 0.5, target.z, null);
    }

    private void shootAt(double tx, double ty, double tz, NetworkHandler playerTarget) {
        double dx = tx - x;
        double dy = ty - (y + 1.5);
        double dz = tz - z;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 0.001) return;

        // 恶魂 / 烈焰人: 火球(直线无重力)。曾归类成近战 -> 下界两大标志性威胁完全没有远程。
        if ("ghast".equals(entityName)) {
            double speed = 0.85;
            FireballEntity fb = new FireballEntity(EntityManager.allocateId(),
                x, y + 1.5, z, dx / len * speed, dy / len * speed, dz / len * speed, true);
            fb.dim = dim;
            fb.owner = this;
            fb.baseDamage = 4.0f * difficultyDamageMultiplier();
            EntityManager.addEntity(fb);
            return;
        }
        if ("blaze".equals(entityName)) {
            // 原版烈焰人一次齐射 3 颗小火球(带轻微散布), 命中点燃目标
            for (int i = 0; i < 3; i++) {
                double spread = (aiRng.nextDouble() - 0.5) * 0.18;
                double speed = 0.6;
                double bvx = dx / len * speed + spread;
                double bvy = dy / len * speed + (aiRng.nextDouble() - 0.5) * 0.12;
                double bvz = dz / len * speed + spread;
                FireballEntity sb = new FireballEntity(EntityManager.allocateId(),
                    x, y + 1.5, z, bvx, bvy, bvz, false);
                sb.dim = dim;
                sb.owner = this;
                sb.baseDamage = 5.0f * difficultyDamageMultiplier();
                sb.fireTicks = 100;
                EntityManager.addEntity(sb);
            }
            return;
        }

        if ("breeze".equals(entityName)) {
            double bSpeed = 0.85;
            WindChargeEntity wc = new WindChargeEntity(
                EntityManager.allocateId(), x, y + 1.1, z,
                dx / len * bSpeed, dy / len * bSpeed, dz / len * bSpeed, true);
            wc.dim = dim;
            wc.mobOwner = this;
            EntityManager.addEntity(wc);
            EntityManager.broadcastSoundAt(this, "minecraft:entity.breeze.shoot", 1.0f, 1.0f);
            return;
        }
        // 潜影贝: 发射 shulker_bullet, 命中施加漂浮而不扣血
        if ("shulker".equals(entityName)) {
            double bSpeed = 0.6;
            ShulkerBulletEntity bullet = new ShulkerBulletEntity(
                EntityManager.allocateId(), x, y + 0.9, z,
                dx / len * bSpeed, dy / len * bSpeed, dz / len * bSpeed);
            bullet.dim = dim;
            bullet.owner = this;
            EntityManager.addEntity(bullet);
            return;
        }

        double speed = "witch".equals(entityName) ? 0.5 : 0.9;
        double vx = dx / len * speed;
        double vy = dy / len * speed + 0.12; // 略上抛补偿重力
        double vz = dz / len * speed;
        if ("witch".equals(entityName)) {
            WitchPotionEntity potion = new WitchPotionEntity(
                EntityManager.allocateId(), x, y + 1.5, z, vx, vy, vz, playerTarget);
            potion.dim = dim;
            potion.thrower = this;
            EntityManager.addEntity(potion);
            return;
        }
        if ("drowned".equals(entityName) && aiRng.nextInt(3) == 0) {
            // 溺尸只有手持三叉戟时才投掷, 这里按 1/3 概率近似"持叉溺尸"比例
            TridentEntity trident = new TridentEntity(
                EntityManager.allocateId(), x, y + 1.5, z, vx, vy, vz, null);
            trident.dim = dim;
            trident.baseDamage = getAttackDamage();
            EntityManager.addEntity(trident);
            return;
        }
        ArrowEntity arrow = new ArrowEntity(
            EntityManager.allocateId(), x, y + 1.5, z, vx, vy, vz, null);
        arrow.dim = dim;
        arrow.mobShooter = this;
        arrow.baseDamage = getAttackDamage();
        if ("stray".equals(entityName)) {
            // 流髑箭自带缓慢 IV 8 秒(原版 Stray.getAdditionalEffect)
            arrow.riderEffect = "slowness";
            arrow.riderAmplifier = 3;
            arrow.riderTicks = 160;
        } else if ("bogged".equals(entityName)) {
            // 沼骸箭自带中毒 I 4 秒(原版 Bogged)
            arrow.riderEffect = "poison";
            arrow.riderAmplifier = 0;
            arrow.riderTicks = 80;
        }
        EntityManager.addEntity(arrow);
    }

    /** 监守者声波攻击（无视护甲与附魔减伤，附带高击退与音爆粒子/音效）。 */
    private void fireSonicBoom(NetworkHandler target) {
        if (target == null || target.isDead) return;
        EntityManager.broadcastSoundAt(this, "minecraft:entity.warden.sonic_boom", 3.0f, 1.0f);
        double dx = target.x - x, dy = (target.y + 1.0) - (y + 1.6), dz = target.z - z;
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        int steps = Math.max(2, (int) Math.ceil(d));
        for (int i = 1; i < steps; i++) {
            double t = (double) i / steps;
            double px = x + dx * t, py = (y + 1.6) + dy * t, pz = z + dz * t;
            for (NetworkHandler p : NetworkHandler.players.values()) {
                if (p.ctx != null && p.currentDim == dim) {
                    p.sendParticle("minecraft:sonic_boom", px, py, pz, 1, 0, 0, 0, 0);
                }
            }
        }
        target.damagePlayer(10.0f * difficultyDamageMultiplier(), "sonic_boom", x, z);
        if (d > 0.001) {
            target.knockback((dx / d) * 1.25, (dz / d) * 1.25, 0.5);
        }
    }

    /** B3: 趋利避害 —— 前瞻位置(约 4 tick 位移)有危险时先试左右 ±60° 绕行, 都危险则原地停下（已在危险内时允许逃离）。 */
    private void steerAroundHazard() {
        double speed = Math.sqrt(vx * vx + vz * vz);
        if (speed < 0.001) return;
        double nx = x + vx * 4, nz = z + vz * 4;
        if (!isHazardAt(nx, y, nz)) return;
        // 如果当前位置本身正处于危险中，不锁死移动，只在左右找更安全的方向
        boolean currentlyInDanger = Pathfinder.isFatalHazard(dim, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z), isFreezeImmune());
        double baseYaw = Math.atan2(-vx, vz);
        for (int sign : new int[]{1, -1, 2, -2}) {
            double ty = baseYaw + sign * Math.toRadians(60);
            double tx = -Math.sin(ty) * speed, tz = Math.cos(ty) * speed;
            if (!isHazardAt(x + tx * 4, y, z + tz * 4)) {
                vx = tx; vz = tz;
                this.yaw = (float) Math.toDegrees(ty);
                this.yaw = ((this.yaw % 360) + 360) % 360;
                return;
            }
        }
        if (!currentlyInDanger) { vx = 0; vz = 0; }
    }

    /** 前瞻格为岩浆/火/仙人掌/甜浆果/岩浆块, 或脚下 5 格内无地(深崖)时视为危险。飞行/水生生物不调用。 */
    private boolean isHazardAt(double wx, double wy, double wz) {
        int bx = (int) Math.floor(wx), bz = (int) Math.floor(wz);
        int by = (int) Math.floor(wy);
        if (Pathfinder.isFatalHazard(dim, bx, by, bz, isFreezeImmune())) return true;
        int below = com.CharunCore.server.world.WorldManager.getBlockStateCached(dim, bx, by - 1, bz);
        if (below != 0 && "magma_block".equals(com.CharunCore.server.utils.BlockStateHelper.getName(below))) return true;
        boolean ground = false;
        for (int dy = 0; dy >= -4 && !ground; dy--) {
            int s = com.CharunCore.server.world.WorldManager.getBlockStateCached(dim, bx, by - 1 + dy, bz);
            if (s != 0 && !"air".equals(com.CharunCore.server.utils.BlockStateHelper.getName(s))) ground = true;
        }
        return !ground;
    }

    /** 飞行/漂浮生物(不做地面避险)。 */
    private boolean isFlyingMob() {
        return entityName.equals("ghast") || entityName.equals("blaze")
                || entityName.equals("phantom") || entityName.equals("bat")
                || entityName.equals("allay") || entityName.equals("bee")
                || entityName.equals("parrot") || entityName.equals("vex")
                || entityName.equals("breeze");
    }

    /** 纯水生游泳生物。 */
    private boolean isAquaticMob() {
        return switch (entityName) {
            case "cod", "salmon", "pufferfish", "tropical_fish",
                 "squid", "glow_squid", "dolphin", "axolotl",
                 "turtle", "guardian", "elder_guardian", "tadpole" -> true;
            default -> false;
        };
    }

    private int mobClearance() {
        return Math.max(1, (int) Math.ceil(this.height));
    }

    private boolean canOpenDoors() {
        return switch (entityName) {
            case "villager", "wandering_trader", "vindicator", "pillager",
                 "evoker", "piglin", "piglin_brute" -> true;
            case "zombie", "zombie_villager", "husk" -> Main.difficulty >= 3;
            default -> false;
        };
    }

    private boolean isFreezeImmune() {
        return "stray".equals(entityName) || "polar_bear".equals(entityName) || "snow_golem".equals(entityName);
    }

    private double resolveSurfaceY(double tx, double refY, double tz) {
        int found = Pathfinder.findWalkableSurfaceY(dim, (int) Math.floor(tx), (int) Math.floor(refY),
                (int) Math.floor(tz), mobClearance(), canOpenDoors(), isFreezeImmune());
        return found != Integer.MIN_VALUE ? found : refY;
    }

    /** 前方 1 格障碍且上方有空间时起跳; 返回是否真正起跳(调用方据此决定换向)。 */
    /** 【生电 F6】是否正处于"有流向的流动水"中(用于让水流接管移动)。 */
    public boolean inFlowingWater() {
        return com.CharunCore.server.world.FluidEngine.flowVector(dim,
                (int) Math.floor(x), (int) Math.floor(y + 0.1), (int) Math.floor(z)) != null;
    }

    // ═══════════════════════════════════════════════════════════════════════
    // 【#159】A* 寻路（原版 `PathNavigation` 的最小可用实现）
    // ═══════════════════════════════════════════════════════════════════════

    /** 节点数上限：超过就放弃（原版也有 `maxVisitedNodes`）。 */
    private static final int NAV_MAX_NODES = 500;
    /** 单次寻路的最大水平半径。 */
    private static final int NAV_RANGE = 24;

    /**
     * 红测开关：{@code -Dcharun.navPackLegacy=true} 恢复"打包时按无符号解包"的旧行为。
     *
     * <p>旧 {@code navUnpackZ} 直接 {@code (int)(k & 0x3FFFFFF)}、{@code navUnpackY}
     * 直接 {@code (k>>26)&0xFFF}，都**没有符号扩展** ⇒ z 为负时解出 67108858 这种巨正值
     * （等于把 -6 读成 67108858），y 为负时把 -1 读成 4095。
     * 结果：整个 **z<0 的半边世界 A* 一个邻居都走不出去**（根节点展开 1 次、open 立刻空），
     * 生物只会原地不动/转圈；y<0 的地下同理。
     */
    private static final boolean NAV_PACK_LEGACY = Boolean.getBoolean("charun.navPackLegacy");

    /**
     * 朝目标移动一步（**带寻路**）。目标变化超过 1 格或路径走完时重算。
     *
     * @return true = 本 tick 已经给出了速度；false = 完全无法移动
     */
    public boolean navFollowTarget(double tx, double ty, double tz, double speed) {
        // 近在咫尺就不必跑 A*（原版也是"目标在移动阈值内直接走"）。
        // 这条同时是性能闸门：追击近身时每 tick 都做一次 700 节点搜索会拖慢主循环。
        double cdx = tx - x, cdz = tz - z;
        boolean navCloseEnough = cdx * cdx + cdz * cdz < 6.25 && Math.abs(ty - y) < 1.6;
        if (navCloseEnough) {
            double cd = Math.sqrt(cdx * cdx + cdz * cdz);
            if (cd < 1e-4) { vx = 0; vz = 0; return true; }
            vx = (cdx / cd) * speed;
            vz = (cdz / cd) * speed;
            this.yaw = (float) Math.toDegrees(Math.atan2(-cdx, cdz));
            this.yaw = ((this.yaw % 360) + 360) % 360;
            if (isFlyingMob()) flightVertical(ty + 0.5);
            else if (isAquaticMob() && isInFluid("water")) {
                double dyW = (ty + 0.3) - y;
                vy = Math.max(-0.10, Math.min(0.10, dyW * 0.08));
            } else tryJumpObstacle();
            return true;
        }
        // ★★★【#177】飞行生物**不跑地面 A***：它们能直接飞越障碍，
        //   而且 A* 的邻接是 4 向 + 最多下落 3 格，对空中的目标基本必然失败
        //   ⇒ 旧实现里飞行生物"目标在空中 ⇒ 无路径 ⇒ 原地悬停/转圈"。
        if (isFlyingMob() && !NO_FLY) {
            double d = Math.sqrt(cdx * cdx + cdz * cdz);
            if (d > 1e-4) {
                vx = (cdx / d) * speed;
                vz = (cdz / d) * speed;
                this.yaw = (float) Math.toDegrees(Math.atan2(-cdx, cdz));
                this.yaw = ((this.yaw % 360) + 360) % 360;
            }
            flightVertical(ty + 0.5);
            return true;
        }
        if (navFailCd > 0) navFailCd--;
        int bx = (int) Math.floor(x), by = (int) Math.floor(y + 0.01), bz = (int) Math.floor(z);
        int gx = (int) Math.floor(tx), gy = (int) Math.floor(ty), gz = (int) Math.floor(tz);

        boolean needNew = navPath == null || navIdx >= navLen
            || Math.abs(gx - navTx) > 1 || Math.abs(gz - navTz) > 1
            || Math.abs(gy - navTy) > 2;
        if (needNew && navFailCd <= 0) {
            navPath = navCompute(bx, by, bz, gx, gy, gz);
            if (navPath == null) {
                navLen = 0;
                navIdx = 0;
                navFailCd = 10;              // 失败后 0.5 秒内不再重算
            } else {
                navLen = navPath.length / 3;
                navIdx = 0;
                navTx = gx; navTy = gy; navTz = gz;
                // 起点就是脚下时跳过
                if (navLen > 0 && navPath[0] == bx && navPath[1] == by && navPath[2] == bz) navIdx = 1;
            }
        }
        if (navPath == null || navIdx >= navLen) return false;

        // 到达当前 waypoint 就推进（水平 0.55 格内且高度差 < 1.3）
        for (int guard = 0; guard < 3 && navIdx < navLen; guard++) {
            double wx = navPath[navIdx * 3] + 0.5;
            double wy = navPath[navIdx * 3 + 1];
            double wz = navPath[navIdx * 3 + 2] + 0.5;
            double ddx = wx - x, ddz = wz - z;
            if (ddx * ddx + ddz * ddz < 0.30 && Math.abs(wy - y) < 1.3) {
                navIdx++;
            } else {
                break;
            }
        }
        if (navIdx >= navLen) return false;

        double wx = navPath[navIdx * 3] + 0.5;
        double wy = navPath[navIdx * 3 + 1];
        double wz = navPath[navIdx * 3 + 2] + 0.5;
        double dx = wx - x, dz = wz - z;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d < 1e-4) { dx = 0; dz = 0; d = 1; }
        vx = (dx / d) * speed;
        vz = (dz / d) * speed;
        this.yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        this.yaw = ((this.yaw % 360) + 360) % 360;
        // 飞行生物直接朝 waypoint 高度滑过去；水生生物按水深调整竖直速度
        if (isFlyingMob()) {
            flightVertical(wy + 0.5);
        } else if (isAquaticMob() && isInFluid("water")) {
            double dyW = (wy + 0.3) - y;
            vy = Math.max(-0.10, Math.min(0.10, dyW * 0.08));
        } else {
            // 若路径下一格是可打开的关闭木门，自动推开
            if (canOpenDoors()) tryOpenDoorAt((int) Math.floor(wx), (int) Math.floor(wy), (int) Math.floor(wz));
            if (wy - y > 0.55 && onGround && jumpCooldown <= 0) {
                vy = JUMP_VELOCITY;
                onGround = false;
                jumpCooldown = 8;
            } else {
                tryJumpObstacle();
            }
        }
        // 卡住检测：给了速度但位置几乎不动 ⇒ 强制重算
        double moved = Math.abs(x - navLastX) + Math.abs(z - navLastZ);
        navLastX = x; navLastZ = z;
        if (moved < 0.004) {
            if (++navStuckTicks > 6) {
                navPath = null;
                navIdx = 0;
                navStuckTicks = 0;
                navFailCd = 2;
            }
        } else {
            navStuckTicks = 0;
        }
        return true;
    }

    /** 清空当前路径（换目标/放弃时调用）。 */
    public void navClear() {
        navPath = null;
        navLen = 0;
        navIdx = 0;
        navTx = navTy = navTz = Integer.MIN_VALUE;
    }

    private void tryOpenDoorAt(int bx, int by, int bz) {
        int st = com.CharunCore.server.world.WorldManager.getBlockStateCached(dim, bx, by, bz);
        if (st == 0) return;
        String n = com.CharunCore.server.utils.BlockStateHelper.getName(st);
        if (n != null && n.endsWith("_door") && !"iron_door".equals(n)
                && "false".equals(com.CharunCore.server.utils.BlockStateHelper.getProp(st, "open"))) {
            int openSt = com.CharunCore.server.utils.BlockStateHelper.withProp(st, "open", "true");
            com.CharunCore.server.world.WorldManager.setBlock(dim, bx, by, bz, openSt);
            com.CharunCore.server.network.NetworkHandler.broadcastBlockChange(dim, bx, by, bz, openSt);
        }
    }

    /** 站点是否可站立（委托 Pathfinder.canStandAt，支持半砖/楼梯/耕地/草径等全部地表）。 */
    private boolean navCanStand(int bx, int by, int bz) {
        return Pathfinder.canStandAt(dim, bx, by, bz, mobClearance(), canOpenDoors());
    }

    /** 危险方块（岩浆/火/仙人掌/甜浆果/岩浆块等）—— 寻路时绕开。 */
    private boolean navHazard(int bx, int by, int bz) {
        return Pathfinder.isFatalHazard(dim, bx, by, bz, isFreezeImmune());
    }

    private static long navKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (y & 0xFFF) << 26) | (z & 0x3FFFFFFL);
    }

    private static int navUnpackX(long k) { return (int) (k >> 38); }   // x 占最高 26 位，算术右移自带符号

    private static int navUnpackY(long k) {
        int v = (int) ((k >> 26) & 0xFFF);
        if (NAV_PACK_LEGACY) return v;                                  // 红测：旧的"无符号"解包
        return (v & 0x800) != 0 ? v - 0x1000 : v;                       // 12 位有符号
    }

    private static int navUnpackZ(long k) {
        int v = (int) (k & 0x3FFFFFF);
        if (NAV_PACK_LEGACY) return v;                                  // 红测
        return (v & 0x2000000) != 0 ? v - 0x4000000 : v;                // 26 位有符号
    }

    /**
     * 3D A* + 路径拉直平滑寻路：委托 {@link Pathfinder#findPath}；
     * 保留 {@code -Dcharun.navPackLegacy=true} 红测行为以验证负坐标符号扩展。
     */
    private int[] navCompute(int sx, int sy, int sz, int gx, int gy, int gz) {
        if (!NAV_PACK_LEGACY) {
            Pathfinder.NavOpts opts = isAquaticMob()
                    ? Pathfinder.NavOpts.swim(mobClearance())
                    : Pathfinder.NavOpts.walk(mobClearance(), canOpenDoors(), isFreezeImmune(), false);
            return Pathfinder.findPath(dim, sx, sy, sz, gx, gy, gz, opts);
        }
        if (Math.abs(gx - sx) > NAV_RANGE || Math.abs(gz - sz) > NAV_RANGE) return null;
        if (Math.abs(gy - sy) > 8) return null;
        java.util.HashMap<Long, Double> g = new java.util.HashMap<>();
        java.util.HashMap<Long, Long> from = new java.util.HashMap<>();
        java.util.PriorityQueue<long[]> open =
            new java.util.PriorityQueue<>((a, b) -> Double.compare(
                Double.longBitsToDouble(a[1]), Double.longBitsToDouble(b[1])));
        long start = navKey(sx, sy, sz);
        long goal = navKey(gx, gy, gz);
        g.put(start, 0.0);
        open.add(new long[]{start, Double.doubleToLongBits(navH(sx, sy, sz, gx, gy, gz))});
        int expanded = 0;
        boolean found = false;
        final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!open.isEmpty() && expanded < NAV_MAX_NODES) {
            long cur = open.poll()[0];
            if (cur == goal) { found = true; break; }
            expanded++;
            int cx = navUnpackX(cur), cy = navUnpackY(cur), cz = navUnpackZ(cur);
            double cg = g.getOrDefault(cur, Double.MAX_VALUE);
            for (int[] dir : DIRS) {
                int nx = cx + dir[0], nz = cz + dir[1];
                int[] tryYs = {cy, cy + 1, cy - 1, cy - 2, cy - 3};
                for (int ti = 0; ti < tryYs.length; ti++) {
                    int ny = tryYs[ti];
                    if (!navCanStand(nx, ny, nz)) continue;
                    if (navHazard(nx, ny, nz)) continue;
                    if (ti == 1 && isSolidAt(cx + 0.5, cy + 2.05, cz + 0.5)) continue;
                    double step = 1.0 + (ti == 1 ? 0.6 : ti >= 2 ? 0.25 * (ti - 1) : 0.0);
                    long nk = navKey(nx, ny, nz);
                    double ng = cg + step;
                    if (ng >= g.getOrDefault(nk, Double.MAX_VALUE)) continue;
                    g.put(nk, ng);
                    from.put(nk, cur);
                    double f = ng + navH(nx, ny, nz, gx, gy, gz);
                    open.add(new long[]{nk, Double.doubleToLongBits(f)});
                    if (nk == goal) { found = true; }
                    break;
                }
            }
            if (found) break;
        }
        if (!g.containsKey(goal)) return null;
        java.util.ArrayList<Integer> rev = new java.util.ArrayList<>();
        long cur = goal;
        int guard = 0;
        while (cur != start && guard++ < 4096) {
            rev.add(navUnpackX(cur)); rev.add(navUnpackY(cur)); rev.add(navUnpackZ(cur));
            Long p = from.get(cur);
            if (p == null) break;
            cur = p;
        }
        rev.add(sx); rev.add(sy); rev.add(sz);
        int n = rev.size() / 3;
        int[] out = new int[rev.size()];
        for (int i = 0; i < n; i++) {
            int src = (n - 1 - i) * 3;
            out[i * 3] = rev.get(src);
            out[i * 3 + 1] = rev.get(src + 1);
            out[i * 3 + 2] = rev.get(src + 2);
        }
        return out;
    }

    private static double navH(int x, int y, int z, int gx, int gy, int gz) {
        int dx = Math.abs(x - gx), dy = Math.abs(y - gy), dz = Math.abs(z - gz);
        return dx + dz + dy * 1.2;
    }

    private boolean tryJumpObstacle() {
        if (!onGround || jumpCooldown > 0) return false;
        double nx = x + Math.signum(vx) * (width / 2.0 + 0.15);
        double nz = z + Math.signum(vz) * (width / 2.0 + 0.15);
        boolean blocked = (vx != 0 && isSolidAt(nx, y + 0.2, z))
                       || (vz != 0 && isSolidAt(x, y + 0.2, nz));
        if (blocked && !isSolidAt(x, y + 1.2, z) && !isSolidAt(x, y + 2.2, z)) {
            vy = JUMP_VELOCITY;
            onGround = false;
            jumpCooldown = 10;
            return true;
        }
        return false;
    }

    private void explode(NetworkHandler target) {
        health = 0;
        deathTime = 1;
        ExplosionEngine.explode(dim, x, y, z, 3.0f, true);
        onDeath();
    }

    @Override
    protected void onDeath() {
        dropLoot();
        splitSlime();
        convertVillagerIfZombieKilled();
        com.CharunCore.server.world.TrialAndSculkSystem.onMobDeathNearCatalyst(this, lastAttacker);
        // P4-2/P4-4: 由 lastAttacker 决定经验来源, 改为生成可拾取经验球(不再是死代码, 也不会双重发放)。
        // lastAttacker 在 NetworkHandler.attackMob / ArrowEntity 命中时写入。
        NetworkHandler killer = lastAttacker;
        if (killer != null && !killer.isDead) {
            // 记分板 totalKillCount(原版按实体类型分判据, 本核心统一计总数)
            com.CharunCore.server.world.ScoreBoard.onMobKill(killer);
            int xp = getXpDrop();
            if (xp > 0) EntityManager.spawnExperienceOrbs(x, y + 0.5, z, xp, dim.id);
        }
    }

    private void dropLoot() {
        java.util.List<String[]> drops = new java.util.ArrayList<>();
        boolean burned = fireTicks > 0;
        int looting = lootingLevel(); // P4-6: 读取击杀者抢夺等级

        // MARK_MOB_COMP
        // ★★★【#67】优先走原版实体战利品表（`entities/<name>`，共 93 张）。
        //   旧实现是一张 30 多分支的手写 switch，三个硬伤：
        //   ① 没有 `killed_by_player` 概念 —— 非玩家击杀（摔死/烧死/其它生物）照样掉全套；
        //   ② 抢夺只有"数量 + nextInt(looting+1)"一种加成，而原版 `enchanted_count_increase`
        //      是 `uniform(min..max) * 等级`（每种生物的上限不同）；
        //   ③ 着火变熟肉靠 `burned ? cooked_xxx : xxx` 逐条硬编码，且**不吃 `furnace_smelt`**。
        if (!Boolean.getBoolean("charun.legacyMobDrops")) {
            String table = "entities/" + entityName;
            if (com.CharunCore.server.worldgen.structure2.LootTableLoader.get(table) != null) {
                com.CharunCore.server.worldgen.structure2.LootTableLoader.Ctx c =
                        new com.CharunCore.server.worldgen.structure2.LootTableLoader.Ctx();
                c.killedByPlayer = lastAttacker != null;
                c.looting = looting;
                c.onFire = burned;
                c.baby = baby;
                java.util.List<com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry> rolled =
                        com.CharunCore.server.worldgen.structure2.LootTableLoader.generateLoot(
                                table, aiRng.nextLong(), c);
                for (com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry e : rolled) {
                    if (e.count <= 0) continue;
                    int itemId = BlockManager.getItemIdByName(e.itemName);
                    if (itemId <= 0) continue;
                    ItemEntity drop = new ItemEntity(EntityManager.allocateId(), x, y + 0.3, z,
                            itemId, e.count);
                    drop.dim = this.dim;
                    // 【#69】组件（僵尸手里的附魔剑/穿着的盔甲不会变白板）
                    ItemEntity.applyLootComponents(drop, e);
                    EntityManager.addEntity(drop);
                }
                // 末影人搬着的方块在死亡时掉出来（表里表达不了，保留副作用）
                if ("enderman".equals(entityName) && carriedBlock != null) {
                    int cid = BlockManager.getItemIdByName(carriedBlock);
                    if (cid > 0) {
                        ItemEntity drop = new ItemEntity(EntityManager.allocateId(), x, y + 0.3, z, cid, 1);
                        drop.dim = this.dim;
                        EntityManager.addEntity(drop);
                    }
                }
                return;
            }
        }

        switch (entityName) {
            case "zombie", "husk", "drowned", "zombie_villager" -> drops.add(new String[]{"rotten_flesh", "0", "2"});
            case "skeleton", "stray" -> { drops.add(new String[]{"bone", "0", "2"}); drops.add(new String[]{"arrow", "0", "2"}); }
            case "wither_skeleton" -> { drops.add(new String[]{"coal", "0", "1"}); drops.add(new String[]{"bone", "0", "2"}); }
            case "creeper" -> drops.add(new String[]{"gunpowder", "0", "2"});
            case "spider", "cave_spider" -> { drops.add(new String[]{"string", "0", "2"}); if (aiRng.nextInt(3) == 0) drops.add(new String[]{"spider_eye", "1", "1"}); }
            case "enderman" -> {
                drops.add(new String[]{"ender_pearl", "0", "1"});
                // 原版: 末影人搬着的方块在死亡时掉出来
                if (carriedBlock != null) drops.add(new String[]{carriedBlock, "1", "1"});
            }
            // 原版 IronGolem: 铁锭 3~5(+每级抢夺 +1) + 虞美人 0~2(+每级抢夺 +1)
            // 曾完全缺失 -> 刷铁塔杀了铁傀儡一个铁锭都不掉, 整个生电支柱玩法不成立。
            case "iron_golem" -> {
                drops.add(new String[]{"iron_ingot", "3", "5"});
                drops.add(new String[]{"poppy", "0", "2"});
            }
            case "witch" -> {
                // 原版: pool1 = 1-3 次 rolls 从 6 种材料随机 0-2 个; pool2 = redstone 0-3
                int rolls = 1 + aiRng.nextInt(3);
                String[] mats = {"glowstone_dust", "sugar", "spider_eye", "glass_bottle", "gunpowder", "stick"};
                for (int r = 0; r < rolls; r++) {
                    drops.add(new String[]{mats[aiRng.nextInt(mats.length)], "0", "2"});
                }
                drops.add(new String[]{"redstone", "0", "3"});
            }
            case "slime" -> drops.add(new String[]{"slime_ball", "0", "2"});
            case "blaze" -> drops.add(new String[]{"blaze_rod", "0", "1"});
            case "ghast" -> { drops.add(new String[]{"ghast_tear", "0", "1"}); drops.add(new String[]{"gunpowder", "0", "2"}); drops.add(new String[]{"music_disc_tears", "1", "1"}); }
            case "magma_cube" -> drops.add(new String[]{"magma_cream", "0", "1"});
            case "hoglin" -> { drops.add(new String[]{"rotten_flesh", "2", "4"}); drops.add(new String[]{"leather", "0", "1"}); }
            case "zoglin" -> drops.add(new String[]{"rotten_flesh", "2", "5"});
            case "strider" -> drops.add(new String[]{"string", "2", "5"});
            case "piglin_brute" -> drops.add(new String[]{"raw_gold", "0", "1"});
            // 潜影贝壳: 原版必掉 1 个, 抢夺每级再加 1 个上限 —— 潜影箱唯一来源
            case "shulker" -> {
                drops.add(new String[]{"shulker_shell", "1", "1"});
                if (looting > 0) drops.add(new String[]{"shulker_shell", "0", String.valueOf(looting)});
            }
            case "phantom" -> drops.add(new String[]{"phantom_membrane", "0", "1"});
            case "pillager", "vindicator" -> drops.add(new String[]{"emerald", "0", "1"});
            case "zombified_piglin" -> { drops.add(new String[]{"rotten_flesh", "0", "1"}); drops.add(new String[]{"gold_nugget", "0", "1"}); }
            case "cow", "mooshroom" -> { drops.add(new String[]{burned ? "cooked_beef" : "beef", "1", "3"}); drops.add(new String[]{"leather", "0", "2"}); }
            case "pig" -> drops.add(new String[]{burned ? "cooked_porkchop" : "porkchop", "1", "3"});
            case "sheep" -> { drops.add(new String[]{burned ? "cooked_mutton" : "mutton", "1", "2"});
                              if (!sheared) drops.add(new String[]{"white_wool", "1", "1"}); }
            case "chicken" -> { drops.add(new String[]{burned ? "cooked_chicken" : "chicken", "1", "1"}); drops.add(new String[]{"feather", "0", "2"}); }
            case "rabbit" -> { drops.add(new String[]{burned ? "cooked_rabbit" : "rabbit", "0", "1"}); drops.add(new String[]{"rabbit_hide", "0", "1"}); }
            case "squid" -> drops.add(new String[]{"ink_sac", "1", "3"});
            case "wolf" -> { }
            default -> { }
        }

        // P4-6: 僵尸稀有掉落(铁/胡萝卜/土豆), 概率随抢夺提升
        if (entityName.equals("zombie")) {
            double chance = 0.025 + 0.01 * looting;
            if (aiRng.nextDouble() < chance) {
                String[] opt = {"iron_ingot", "carrot", "potato"};
                drops.add(new String[]{opt[aiRng.nextInt(opt.length)], "1", "1"});
            }
        }

        // 凋灵骷髅头: 原版 2.5% 基础掉落, 每级抢夺 +2.5%(召唤凋灵/与凋灵对抗的必要来源)
        if (entityName.equals("wither_skeleton")) {
            double skullChance = 0.025 + 0.025 * looting;
            if (aiRng.nextDouble() < skullChance) drops.add(new String[]{"wither_skeleton_skull", "1", "1"});
        }

        for (String[] d : drops) {
            int min = Integer.parseInt(d[1]);
            int max = Integer.parseInt(d[2]);
            int count = min + (max > min ? aiRng.nextInt(max - min + 1) : 0);
            if (looting > 0 && max > min) count += aiRng.nextInt(looting + 1); // 抢夺增加掉落数量
            if (count <= 0) continue;
            int itemId = BlockManager.getItemIdByName(d[0]);
            if (itemId <= 0) continue;
            ItemEntity drop = new ItemEntity(EntityManager.allocateId(), x, y + 0.3, z, itemId, count);
            drop.dim = this.dim;
            EntityManager.addEntity(drop);
        }
    }

    /** P4-6: 读取击杀者(玩家)的抢夺附魔等级。 */
    private int lootingLevel() {
        if (lastAttacker == null) return 0;
        return lastAttacker.getLootingLevel();
    }

    // ── 村民交易逻辑 ─────────────────────────────────────────────────────────

    /** 单条村民报价（携带运行时状态：已用次数/需求等）。 */
    public static final class VillagerTrade {
        public final int costAId, costACount;
        public final int costBId, costBCount; // 0 表示无第二成本
        public final int resultId, resultCount;
        public final int maxUses, xp;
        public final float priceMult;
        public final int level;               // 解锁该交易所需村民等级
        public int uses = 0;
        public int specialPrice = 0;          // 本实现无声誉折扣，恒 0
        public int demand = 0;                // 需求波动（成交 +1，补货回落）
        public VillagerTrade(int costAId, int costACount, int costBId, int costBCount,
                             int resultId, int resultCount, int maxUses, int xp,
                             float priceMult, int level) {
            this.costAId = costAId; this.costACount = costACount;
            this.costBId = costBId; this.costBCount = costBCount;
            this.resultId = resultId; this.resultCount = resultCount;
            this.maxUses = maxUses; this.xp = xp; this.priceMult = priceMult; this.level = level;
        }
        public boolean available() { return uses < maxUses; }
    }

    /** 懒初始化村民（构造时若注册表未就绪，可在打开交易时补调）。 */
    /** 【#164】工作站点方块 → 职业（原版 `PoiTypes` 的 `acquirable_job_site`）。 */
    private static final java.util.Map<String, String> JOB_SITE = java.util.Map.ofEntries(
        java.util.Map.entry("barrel", "fisherman"),
        java.util.Map.entry("blast_furnace", "armorer"),
        java.util.Map.entry("smoker", "butcher"),
        java.util.Map.entry("cartography_table", "cartographer"),
        java.util.Map.entry("brewing_stand", "cleric"),
        java.util.Map.entry("composter", "farmer"),
        java.util.Map.entry("fletching_table", "fletcher"),
        java.util.Map.entry("cauldron", "leatherworker"),
        java.util.Map.entry("lectern", "librarian"),
        java.util.Map.entry("stonecutter", "mason"),
        java.util.Map.entry("loom", "shepherd"),
        java.util.Map.entry("smithing_table", "toolsmith"),
        java.util.Map.entry("grindstone", "weaponsmith"));

    /** 找工作站的冷却（tick）。 */
    private int jobScanCd = 40;

    /**
     * 【#164】无业村民找工作站（原版 `Villager.acquirePoi` 的简化版）。
     *
     * <p>范围取 8 格水平 × 3 格垂直（村庄房子里的工作台基本都在这范围内），
     * 每 40 tick 扫一次 —— 全范围 33³ 每 2 秒扫一次太贵。
     */
    public void tickVillagerJob() {
        if (!"villager".equals(entityName) || deathTime != 0) return;
        if (profession != null) return;
        if (--jobScanCd > 0) return;
        jobScanCd = 40;
        scanForJob();
    }

    /** 【#164】立即找工作站（玩家右键时用，忽略冷却）。@return 是否找到 */
    public boolean tryClaimJob() {
        if (profession != null) return true;
        scanForJob();
        return profession != null;
    }

    private void scanForJob() {
        int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                for (int dy = -3; dy <= 3; dy++) {
                    int st = com.CharunCore.server.world.WorldManager.getBlockState(
                        dim, bx + dx, by + dy, bz + dz);
                    String n = com.CharunCore.server.utils.BlockStateHelper.getName(st);
                    if (n == null) continue;
                    if (n.startsWith("minecraft:")) n = n.substring(10);
                    String prof = JOB_SITE.get(n);
                    if (prof == null) continue;
                    this.profession = prof;
                    this.villagerLevel = 1;
                    this.villagerXp = 0;
                    buildTrades();
                    // 让客户端立刻看到职业（村民元数据索引 17）
                    EntityManager.broadcastMetadata(this);
                    return;
                }
            }
        }
    }

    public void initVillager() {
        if (!entityName.equals("villager") || villagerTrades != null) return;
        // ★★★【#164】原版村民**出生时是无业的**（`VillagerProfession.NONE`），
        //   只有认领了**工作站点方块**才会获得职业；无业村民**不能交易**。
        //   旧实现随机分配一个职业 ⇒ 实机"村民全部有职业却显示无业""无业也能交易"两头都不对。
        //   现在：出生无业，`tickVillagerJob()` 每 2 秒在 8 格内找工作站。
        this.profession = null;
        // 【#164】村民类型由**出生群系**决定（原版 `VillagerType.byBiome`）
        try {
            int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
            com.CharunCore.server.world.chunk.Chunk bc =
                com.CharunCore.server.world.WorldManager.getChunk(dim, bx >> 4, bz >> 4);
            String biome = bc == null ? null
                : com.CharunCore.server.utils.RegistryHelper.biomeIdToName(
                    bc.getBiome(bx & 15, by, bz & 15));
            if (biome != null) {
                if (biome.contains("desert")) villagerType = "desert";
                else if (biome.contains("jungle")) villagerType = "jungle";
                else if (biome.contains("savanna")) villagerType = "savanna";
                else if (biome.contains("snow")) villagerType = "snow";
                else if (biome.contains("swamp") || biome.contains("mangrove")) villagerType = "swamp";
                else if (biome.contains("taiga")) villagerType = "taiga";
            }
        } catch (Throwable ignored) { }
        this.villagerLevel = 1;
        this.villagerXp = 0;
        buildTrades();
    }

    private void buildTrades() {
        villagerTrades = new java.util.ArrayList<>();
        if (profession == null || !VillagerTrades.isTradeProfession(profession)) return;
        for (int lvl = 1; lvl <= 5; lvl++) {
            for (VillagerTrades.Def d : VillagerTrades.offersFor(profession, lvl)) {
                int aId = BlockManager.getItemIdByName(d.aItem);
                int rId = BlockManager.getItemIdByName(d.resultItem);
                if (aId <= 0 || rId <= 0) continue;
                int bId = 0, bCount = 0;
                if (d.bItem != null) {
                    bId = BlockManager.getItemIdByName(d.bItem);
                    bCount = d.bCount;
                    if (bId <= 0) continue;
                }
                villagerTrades.add(new VillagerTrade(aId, d.aCount, bId, bCount,
                        rId, d.resultCount, d.maxUses, d.xp, d.priceMult, lvl));
            }
        }
    }

    /** 成交后增加村民经验并处理升级。 */
    public void addVillagerXp(int amount) {
        if (villagerLevel >= 5) return; // 满级不再升级
        villagerXp += amount;
        while (villagerLevel < 5 && villagerXp >= XP_TO_NEXT[villagerLevel - 1]) {
            villagerXp -= XP_TO_NEXT[villagerLevel - 1];
            villagerLevel++;
            restockCount = 0; // 升级重置当日补货次数（原版行为）
        }
        if (villagerLevel >= 5) villagerXp = 0;
    }

    /**
     * 客户端可见的报价（= 已解锁 **且** 数据完整）。
     *
     * <p>★★★ 发送列表与成交索引**必须共用这一份**：`sendTradeList` 只把完整的报价发给客户端，
     * 客户端回传的 `select_trade` 是**该列表里的下标**。若成交时改用未过滤的
     * `unlockedTrades()`，只要过滤掉一条，客户端选的第 N 条就会落到服务端另一条上
     * —— 显示的是 A 交易、扣的是 B 的料。
     */
    public java.util.List<VillagerTrade> visibleTrades() {
        java.util.List<VillagerTrade> out = new java.util.ArrayList<>();
        for (VillagerTrade t : unlockedTrades()) {
            if (t.costAId > 0 && t.resultId > 0 && t.resultCount > 0) out.add(t);
        }
        return out;
    }

    /** 返回当前已解锁（等级达标）的报价列表。 */
    public java.util.List<VillagerTrade> unlockedTrades() {
        if (villagerTrades == null) initVillager();
        if (villagerTrades == null) return java.util.Collections.emptyList();
        java.util.List<VillagerTrade> out = new java.util.ArrayList<>();
        for (VillagerTrade t : villagerTrades) if (t.level <= villagerLevel) out.add(t);
        return out;
    }

    /** 每游戏日补货（重置 uses），并让需求缓慢回落。 */
    public void villagerRestockIfDue() {
        if (!entityName.equals("villager") || villagerTrades == null) return;
        long day = Main.dayTime / 24000L;
        if (lastRestockDay == day) return;
        lastRestockDay = day;
        restockCount = 0;
        for (VillagerTrade tr : villagerTrades) {
            tr.uses = 0;
            if (tr.demand > 0) tr.demand = Math.max(0, tr.demand - 1);
        }
    }

    /**
     * 猪灵以物易物战利品表(原版 1.21.11 barter loot, 简化概率)。
     *
     * <p>【修复】曾含 6 个**不存在**的物品名（{@code nether_quartz} ×4 —— 正确名是
     * {@code quartz}；{@code water_breathing_potion}/{@code fire_resistance_potion} ——
     * 原版是带药水组件的 {@code potion}/{@code splash_potion}，本项目无该组件模型）。
     * 这些条目经 {@code getItemIdByName} 解析为 0 → **静默不掉任何东西**，
     * 导致约 1/6 的以物易物"吞掉金锭却不吐战利品"。现改为合法物品名。
     */
    private static final String[] BARTER_LOOT = {
        "ender_pearl", "ender_pearl", "ender_pearl",       // 8.4%
        "string", "string",                                  // 6.8% x2
        "leather", "leather",
        "quartz", "quartz", "quartz", "quartz",              // 原版 nether_quartz 的正确物品名
        "obsidian", "obsidian",
        "crying_obsidian", "crying_obsidian",
        "fire_charge", "fire_charge",
        "soul_sand", "soul_sand",
        "nether_brick", "nether_brick",
        "spectral_arrow",
        "glowstone_dust", "glowstone_dust", "glowstone_dust",
        "iron_nugget", "iron_nugget",
        "gold_nugget", "gold_nugget", "gold_nugget", "gold_nugget",
        "blackstone",
        "gravel",
        "potion",                                            // 原版: 水肺/抗火药水(带组件)
        "splash_potion",
        "netherite_hoe",                                      // 罕见
    };
    private static String rollBarterLoot() {
        java.util.Random r = new java.util.Random();
        return BARTER_LOOT[r.nextInt(BARTER_LOOT.length)];
    }

    /** 已告警过的未知战利品名（避免刷屏）。 */
    private static final java.util.Set<String> WARNED_BARTER_LOOT =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void warnUnknownBarterLoot(String name) {
        if (WARNED_BARTER_LOOT.add(name)) {
            System.err.println("[生物] 以物易物战利品表含未知物品: " + name + " (本次不掉落)");
        }
    }
}

