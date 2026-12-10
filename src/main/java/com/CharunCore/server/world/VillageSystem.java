package com.CharunCore.server.world;

import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.ItemEntity;
import com.CharunCore.server.world.entity.MobEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 村庄/村民系统 —— 严格对照 1.21 原版实现重写
 * (net.minecraft.world.entity.npc.villager.Villager + VillagerMakeLove +
 *  VillagerPanicTrigger + GolemSensor + util.SpawnUtil)。
 *
 * <p><b>原版铁傀儡生成链路（刷铁塔的全部依据）</b>
 * <ol>
 *   <li>触发 A（恐慌 VillagerPanicTrigger.tick）：村民处于恐慌(看到敌对生物或受伤)时，
 *       <b>每 100 刻</b> 调 {@code spawnGolemIfNeeded(level, time, 3)} —— 只要 3 只村民。</li>
 *   <li>触发 B（闲聊 Villager.gossip）：两只村民间隔 &ge;1200 刻闲聊一次，
 *       调 {@code spawnGolemIfNeeded(level, time, 5)} —— 需要 5 只村民。</li>
 *   <li>{@code wantsToSpawnGolem}: 24000 刻(20 分钟)内睡过觉(LAST_SLEPT)，且最近 599 刻
 *       内没侦测到铁傀儡(GOLEM_DETECTED_RECENTLY)。</li>
 *   <li>{@code spawnGolemIfNeeded}: 自身 10 格膨胀盒内统计"同样想召唤"的村民，取前 5 只，
 *       少于门槛(3 或 5)则放弃。</li>
 *   <li>{@code SpawnUtil.trySpawnMob(IRON_GOLEM, 10 次尝试, ±8 水平, +6 竖直,
 *       LEGACY_IRON_GOLEM)}: 从村民头顶 +6 格起向下扫 13 层找落脚点；落脚方块须实心且不在
 *       (玻璃/玻璃板/染色玻璃/树叶/冰/蜘蛛网/仙人掌/TNT/荧石/信标/海晶灯/霜冰/遮光玻璃)
 *       黑名单上，其正上方须为空气或流体。</li>
 *   <li>生成成功后 10 格内所有村民记 GOLEM_DETECTED_RECENTLY(599 刻) —— 这正是
 *       "一个村庄单元约 30 秒一只铁傀儡"的节拍来源。</li>
 * </ol>
 *
 * <p><b>原版村民繁殖链路</b>
 * <ul>
 *   <li>捡食: 面包 4 点 / 胡萝卜·马铃薯·甜菜根 1 点，攒够 12 点才有意愿。</li>
 *   <li>双方成年、都不在繁殖冷却(原版 setAge(6000) = 5 分钟)，且 <b>48 格内有一张空床</b>
 *       才产崽；幼体 age = -24000(20 分钟成年)。</li>
 * </ul>
 *
 * <p>旧实现要求"≥10 村民 + ≥20 床 + 玩家 100 格内 + 1/40 概率"，与原版完全不符 ——
 * 刷铁塔搭好不产铁、村民繁殖机推不动。这里按上述原版链路重建。
 */
public final class VillageSystem {
    private VillageSystem() {}

    // ── 原版常量 ──────────────────────────────────────────────────────────
    private static final int FOOD_NEEDED = 12;              // getFoodRequiredToBreed
    private static final int GOLEM_MEMORY_TICKS = 599;      // GolemSensor.MEMORY_TIME_TO_LIVE
    private static final int SLEEP_MEMORY_TICKS = 24000;    // golemSpawnConditionsMet
    private static final int GOSSIP_INTERVAL = 1200;        // Villager.gossip 最小间隔
    private static final int GOLEM_ATTEMPTS = 10;           // SpawnUtil.trySpawnMob
    private static final int GOLEM_RADIUS_XZ = 8;
    private static final int GOLEM_RADIUS_Y = 6;
    private static final int GOLEM_REQ_PANIC = 3;           // VillagerPanicTrigger
    private static final int GOLEM_REQ_GOSSIP = 5;          // Villager.gossip
    private static final int GOLEM_NEIGHBOUR_INFLATE = 10;  // getBoundingBox().inflate(10)
    private static final int BED_POI_RANGE = 48;            // PoiManager.take 半径
    private static final int BREED_COOLDOWN = 6000;         // 5 分钟
    /** 同刻最多处理多少次铁傀儡生成尝试(防一大片村庄把主线程打满)。 */
    private static final int MAX_GOLEM_ATTEMPTS_PER_TICK = 8;

    private static final java.util.Random RND = new java.util.Random();
    private static int golemAttemptsThisTick = 0;
    private static long lastAttemptTick = -1;

    // ── 床索引（POI HOME 的轻量等价物）───────────────────────────────────
    /**
     * chunkKey -> 该区块内所有"床头"方块的打包坐标 {@code (y << 8) | (lx << 4) | lz}。
     * 空数组 = 已确认无床。由 WorldManager.setBlock 在床增删时失效。
     * 曾每次统计都 33×33×13 全扫 —— 一个交易大厅几十个村民足以把主线程拖垮。
     */
    private static final Map<DimensionType, Map<Long, int[]>> BED_CACHE = new ConcurrentHashMap<>();

    public static void invalidateBeds(DimensionType dim, int x, int y, int z) {
        Map<Long, int[]> m = BED_CACHE.get(dim);
        if (m != null) m.remove(chunkKey(x >> 4, z >> 4));
    }

    private static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    private static int[] bedsInChunk(DimensionType dim, int cx, int cz) {
        Map<Long, int[]> perDim = BED_CACHE.computeIfAbsent(dim, d -> new ConcurrentHashMap<>());
        long key = chunkKey(cx, cz);
        int[] cached = perDim.get(key);
        if (cached != null) return cached;
        List<Integer> found = null;
        Chunk ch = WorldManager.getChunkCached(dim, cx, cz);
        if (ch != null) {
            for (int y = dim.minY; y < dim.minY + dim.height; y++) {
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int st = ch.getBlock(lx, y, lz);
                        if (st == 0) continue;
                        String n = BlockStateHelper.getName(st);
                        if (n == null || !n.endsWith("_bed")) continue;
                        if (!"head".equals(BlockStateHelper.getProp(st, "part"))) continue;
                        if (found == null) found = new ArrayList<>();
                        found.add((y << 8) | (lx << 4) | lz);
                    }
                }
            }
        }
        int[] arr = found == null ? new int[0] : found.stream().mapToInt(Integer::intValue).toArray();
        perDim.put(key, arr);
        return arr;
    }

    private interface BedVisitor { void visit(int x, int y, int z); }

    /** 遍历以 (cx,cy,cz) 为中心、水平半径 r 内的所有床头。 */
    private static void visitBeds(DimensionType dim, int cx, int cy, int cz, int r, BedVisitor v) {
        int rr = r * r;
        for (int ccx = (cx - r) >> 4; ccx <= (cx + r) >> 4; ccx++) {
            for (int ccz = (cz - r) >> 4; ccz <= (cz + r) >> 4; ccz++) {
                for (int packed : bedsInChunk(dim, ccx, ccz)) {
                    int wy = (packed >> 8) & 0x1FF;
                    int wx = (ccx << 4) + ((packed >> 4) & 0xF);
                    int wz = (ccz << 4) + (packed & 0xF);
                    int dx = wx - cx, dz = wz - cz;
                    if (dx * dx + dz * dz > rr) continue;
                    if (Math.abs(wy - cy) > 24) continue;
                    v.visit(wx, wy, wz);
                }
            }
        }
    }

    private static boolean isBedHeadAt(DimensionType dim, int x, int y, int z) {
        int st = WorldManager.getBlockStateCached(dim, x, y, z);
        if (st == 0) return false;
        String n = BlockStateHelper.getName(st);
        if (n == null || !n.endsWith("_bed")) return false;
        return "head".equals(BlockStateHelper.getProp(st, "part"));
    }

    /** 该床是否已被别的村民认领(空床判定)。 */
    private static boolean bedClaimedByOther(MobEntity self, int x, int y, int z) {
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity m) || m == self) continue;
            if (!"villager".equals(m.entityName) || m.dim != self.dim) continue;
            if (m.hasHomeBed && m.homeBedX == x && m.homeBedY == y && m.homeBedZ == z) return true;
        }
        return false;
    }

    /** 找 48 格内一张未被认领的床(原版 PoiManager.take)。返回 {x,y,z} 或 null。 */
    private static int[] findVacantBed(MobEntity v, int range) {
        int bx = (int) Math.floor(v.x), by = (int) Math.floor(v.y), bz = (int) Math.floor(v.z);
        int[] best = new int[3];
        boolean[] found = new boolean[1];
        double[] bestD = new double[]{Double.MAX_VALUE};
        double[] acc = bestD;
        visitBeds(v.dim, bx, by, bz, range, (x, y, z) -> {
            if (bedClaimedByOther(v, x, y, z)) return;
            double d = (x - v.x) * (x - v.x) + (z - v.z) * (z - v.z);
            if (!found[0] || d < acc[0]) {
                acc[0] = d; found[0] = true; best[0] = x; best[1] = y; best[2] = z;
            }
        });
        return found[0] ? best : null;
    }


    // ── 食物 ──────────────────────────────────────────────────────────────
    private static int foodPoints(String itemName) {
        return switch (itemName) {
            case "bread" -> 4;
            case "carrot", "potato", "beetroot" -> 1;
            default -> 0;
        };
    }

    /** 村民捡食(原版 VillagerAIPickup): 水平 2 格内。 */
    private static void pickupFood(MobEntity v) {
        if (v.villagerFood >= FOOD_NEEDED) return;
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof ItemEntity it)) continue;
            if (it.dim != v.dim || it.pickupDelay > 0) continue;
            int pts = foodPoints(String.valueOf(BlockManager.itemIdToName(it.itemId)));
            if (pts <= 0) continue;
            double dx = it.x - v.x, dz = it.z - v.z;
            if (dx * dx + dz * dz > 4.0) continue;
            v.villagerFood = Math.min(FOOD_NEEDED, v.villagerFood + pts * Math.min(it.count, 12));
            it.remove();
            if (v.villagerFood >= FOOD_NEEDED) return;
        }
    }

    // ── 每刻入口 ──────────────────────────────────────────────────────────
    public static void tickVillager(MobEntity v) {
        if (v.deathTime > 0 || v.baby) return;
        long now = Main.worldAge;

        pickupFood(v);
        updateSleep(v, now);
        updateGolemDetection(v, now);
        updatePanic(v, now);

        // 恐慌触发器: 原版 VillagerPanicTrigger.tick 每 100 刻尝试一次(按 id 错峰)
        if (v.panicUntil > now && now % 100 == Math.floorMod(v.id, 100)) {
            spawnGolemIfNeeded(v, now, GOLEM_REQ_PANIC);
        }

        // 其余重活按实体 id 错峰到 20 刻一次
        if (now % 20 != Math.floorMod(v.id, 20)) return;
        tryBreed(v, now);
        tryGossip(v, now);
    }

    // ── 睡眠(LAST_SLEPT) ─────────────────────────────────────────────────
    private static boolean isNight() {
        long t = Main.dayTime % 24000L;
        return t > 12541L && t < 23458L;
    }

    private static void updateSleep(MobEntity v, long now) {
        if (isNight()) {
            if (!v.hasHomeBed) {
                int[] bed = findVacantBed(v, BED_POI_RANGE);
                if (bed != null) {
                    v.hasHomeBed = true;
                    v.homeBedX = bed[0]; v.homeBedY = bed[1]; v.homeBedZ = bed[2];
                }
            }
            if (!v.hasHomeBed) return;
            int bx = v.homeBedX, by = v.homeBedY, bz = v.homeBedZ;
            if (!isBedHeadAt(v.dim, bx, by, bz)) { v.hasHomeBed = false; return; }
            if (Math.abs(v.y - by) > 2.0) return;   // 不在同一层, 走过去也没用
            double dx = bx + 0.5 - v.x, dz = bz + 0.5 - v.z;
            double d2 = dx * dx + dz * dz;
            // 2 格内即视为"躺到床上"(村民不能站进床方块, 用床中心 2 格判定)
            if (d2 > 4.0) {
                // 走回床边(原版走 Brain 的 GoToBed; 这里交给 MobEntity 的定点移动分支寻路)
                if (d2 < 1024.0 && !v.hasMoveTarget) {
                    v.hasMoveTarget = true;
                    v.moveTargetX = bx + 0.5; v.moveTargetZ = bz + 0.5;
                }
                return;
            }
            v.hasMoveTarget = false;
            v.lastSleptTick = now;   // 入睡, 刷新 LAST_SLEPT
        } else {
            v.hasMoveTarget = false;
        }
    }

    // ── 铁傀儡侦测(GOLEM_DETECTED_RECENTLY) ──────────────────────────────
    private static void updateGolemDetection(MobEntity v, long now) {
        if (v.golemDetectedUntil > now) return;
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity m) || !"iron_golem".equals(m.entityName)) continue;
            if (m.dim != v.dim || m.deathTime > 0) continue;
            double dx = m.x - v.x, dy = m.y - v.y, dz = m.z - v.z;
            if (dx * dx + dy * dy + dz * dz > 256.0) continue;   // 16 格内
            v.golemDetectedUntil = now + GOLEM_MEMORY_TICKS;
            return;
        }
    }

    /** 恐慌(NEAREST_HOSTILE / HURT_BY): 僵尸等逼近或刚受伤。 */
    private static void updatePanic(MobEntity v, long now) {
        boolean panic = false;
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity m) || m == v) continue;
            if (m.dim != v.dim || m.deathTime > 0) continue;
            if (!isScaryToVillager(m.entityName)) continue;
            double dx = m.x - v.x, dy = m.y - v.y, dz = m.z - v.z;
            if (dx * dx + dy * dy + dz * dz > 144.0) continue;   // 12 格内
            panic = true;
            break;
        }
        if (v.hurtTime > 0) panic = true;
        if (panic) v.panicUntil = now + 40;   // 持续刷新, 脱离视野后 2 秒平息
    }

    private static boolean isScaryToVillager(String n) {
        return switch (n) {
            case "zombie", "zombie_villager", "husk", "drowned", "skeleton", "stray",
                 "zoglin", "pillager", "vindicator", "ravager", "evoker", "vex",
                 "illusioner", "wither_skeleton" -> true;
            default -> false;
        };
    }

    // ── 铁傀儡生成 ────────────────────────────────────────────────────────
    private static boolean wantsToSpawnGolem(MobEntity v, long now) {
        if (v.lastSleptTick < 0 || now - v.lastSleptTick >= SLEEP_MEMORY_TICKS) return false;
        return v.golemDetectedUntil <= now;
    }

    public static int DBG_TRIGGER, DBG_NOWANT, DBG_FEW, DBG_NOSPOT, DBG_SPAWNED;
    public static boolean DBG = false;

    private static void spawnGolemIfNeeded(MobEntity v, long now, int required) {
        if (DBG) DBG_TRIGGER++;
        if (!wantsToSpawnGolem(v, now)) { if (DBG) DBG_NOWANT++; return; }

        if (now != lastAttemptTick) { lastAttemptTick = now; golemAttemptsThisTick = 0; }
        if (golemAttemptsThisTick >= MAX_GOLEM_ATTEMPTS_PER_TICK) return;
        golemAttemptsThisTick++;

        // 原版: getBoundingBox().inflate(10) 内的村民, 过滤"也想召唤", 取前 5 只
        List<MobEntity> want = new ArrayList<>(5);
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity m) || !"villager".equals(m.entityName)) continue;
            if (m.dim != v.dim || m.deathTime > 0 || m.baby) continue;
            double dx = m.x - v.x, dy = m.y - v.y, dz = m.z - v.z;
            if (Math.abs(dx) > GOLEM_NEIGHBOUR_INFLATE || Math.abs(dy) > GOLEM_NEIGHBOUR_INFLATE
                    || Math.abs(dz) > GOLEM_NEIGHBOUR_INFLATE) continue;
            if (!wantsToSpawnGolem(m, now)) continue;
            want.add(m);
            if (want.size() >= 5) break;
        }
        if (want.size() < required) { if (DBG) DBG_FEW++; return; }

        int[] spot = findGolemSpawnSpot(v);
        if (spot == null) { if (DBG) DBG_NOSPOT++; return; }
        if (DBG) DBG_SPAWNED++;

        MobEntity g = new MobEntity(EntityManager.allocateId(), "iron_golem",
                spot[0] + 0.5, spot[1], spot[2] + 0.5);
        g.dim = v.dim;
        g.maxHealth = 100.0f;
        g.health = 100.0f;
        EntityManager.addEntity(g);
        NetworkHandler.broadcastSoundAt(v.dim, spot[0] + 0.5, spot[1], spot[2] + 0.5,
                "minecraft:entity.iron_golem.summon", 1.0f, 1.0f);

        // 原版: 生成后周边村民全部记 GOLEM_DETECTED_RECENTLY(599 刻)
        for (MobEntity m : want) m.golemDetectedUntil = now + GOLEM_MEMORY_TICKS;
    }

    /**
     * 原版 SpawnUtil.trySpawnMob + LEGACY_IRON_GOLEM:
     * 10 次尝试, 每次在村民头顶 +6 格处取 &plusmn;8 的水平随机偏移, 然后自该点向下扫 13 层,
     * 找"落脚方块实心且不在黑名单 / 上方为空气或流体"的位置。
     */
    private static int[] findGolemSpawnSpot(MobEntity v) {
        int vx = (int) Math.floor(v.x), vy = (int) Math.floor(v.y), vz = (int) Math.floor(v.z);
        for (int attempt = 0; attempt < GOLEM_ATTEMPTS; attempt++) {
            int dx = RND.nextInt(GOLEM_RADIUS_XZ * 2 + 1) - GOLEM_RADIUS_XZ;
            int dz = RND.nextInt(GOLEM_RADIUS_XZ * 2 + 1) - GOLEM_RADIUS_XZ;
            int x = vx + dx, z = vz + dz;
            int y = vy + GOLEM_RADIUS_Y;
            for (int i = 0; i <= GOLEM_RADIUS_Y * 2; i++, y--) {
                int above = WorldManager.getBlockStateCached(v.dim, x, y, z);
                int ground = WorldManager.getBlockStateCached(v.dim, x, y - 1, z);
                if (canGolemStandOn(ground, above)) {
                    // 铁傀儡 2.7 格高: 落脚点与上方两格须无碰撞
                    if (isFree(v.dim, x, y, z) && isFree(v.dim, x, y + 1, z)) {
                        return new int[]{x, y, z};
                    }
                }
            }
        }
        return null;
    }

    private static boolean isFree(DimensionType dim, int x, int y, int z) {
        int st = WorldManager.getBlockStateCached(dim, x, y, z);
        if (st == 0) return true;
        String n = BlockStateHelper.getName(st);
        if (n == null) return true;
        return n.equals("air") || n.equals("cave_air") || n.equals("void_air")
                || n.equals("water") || n.equals("lava");
    }

    /** SpawnUtil.Strategy.LEGACY_IRON_GOLEM。 */
    private static boolean canGolemStandOn(int groundState, int aboveState) {
        if (groundState == 0) return false;
        String g = BlockStateHelper.getName(groundState);
        if (g == null) return false;
        switch (g) {
            case "cobweb", "cactus", "glass_pane", "conduit", "ice", "tnt", "glowstone",
                 "beacon", "sea_lantern", "frosted_ice", "tinted_glass", "glass" -> { return false; }
            default -> { }
        }
        if (g.endsWith("_glass_pane") || g.endsWith("_glass") || g.endsWith("_leaves")) return false;
        boolean groundOk = BlockStateHelper.isSolidOpaque(groundState) || g.equals("powder_snow");
        if (!groundOk) return false;
        int a = aboveState;
        if (a == 0) return true;
        String an = BlockStateHelper.getName(a);
        if (an == null) return true;
        return an.equals("air") || an.equals("cave_air") || an.equals("void_air")
                || an.equals("water") || an.equals("lava");
    }

    // ── 繁殖 ──────────────────────────────────────────────────────────────
    private static void tryBreed(MobEntity v, long now) {
        if (v.villagerFood < FOOD_NEEDED) return;
        if (v.breedCooldown > 0) return;
        MobEntity mate = null;
        double bestD = 25.0;   // 原版找 5 格内的配偶
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity o) || o == v) continue;
            if (!"villager".equals(o.entityName) || o.dim != v.dim || o.baby) continue;
            if (o.deathTime > 0 || o.breedCooldown > 0 || o.villagerFood < FOOD_NEEDED) continue;
            double dx = o.x - v.x, dz = o.z - v.z;
            double d = dx * dx + dz * dz;
            if (d < bestD) { bestD = d; mate = o; }
        }
        if (mate == null) return;
        // 必须有空床(原版 PoiManager.take(HOME))
        if (findVacantBed(v, BED_POI_RANGE) == null) return;

        EntityManager.spawnBaby(v, mate);
        v.villagerFood = 0;
        mate.villagerFood = 0;
        v.breedCooldown = BREED_COOLDOWN;
        mate.breedCooldown = BREED_COOLDOWN;
        v.villagerWilling = false;
        mate.villagerWilling = false;
    }

    // ── 闲聊(触发 5 村民版铁傀儡) ─────────────────────────────────────────
    private static void tryGossip(MobEntity v, long now) {
        if (v.lastGossipTick >= 0 && now - v.lastGossipTick < GOSSIP_INTERVAL) return;
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity o) || o == v) continue;
            if (!"villager".equals(o.entityName) || o.dim != v.dim || o.baby) continue;
            if (o.lastGossipTick >= 0 && now - o.lastGossipTick < GOSSIP_INTERVAL) continue;
            double dx = o.x - v.x, dz = o.z - v.z;
            if (dx * dx + dz * dz > 25.0) continue;   // 5 格内
            v.lastGossipTick = now;
            o.lastGossipTick = now;
            spawnGolemIfNeeded(v, now, GOLEM_REQ_GOSSIP);
            return;
        }
    }
}
