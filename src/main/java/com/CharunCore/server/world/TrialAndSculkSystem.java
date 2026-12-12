package com.CharunCore.server.world;

import com.CharunCore.server.advancement.AdvancementManager;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.ItemEntity;
import com.CharunCore.server.world.entity.MobEntity;
import com.CharunCore.server.world.entity.Pathfinder;
import com.CharunCore.server.worldgen.structure2.LootTableLoader;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.nbt.NbtType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 试炼密室（{@code trial_spawner} / {@code vault}）与深暗之域/古城
 * （{@code sculk_sensor} / {@code calibrated_sculk_sensor} / {@code sculk_shrieker} / {@code sculk_catalyst}）玩法子系统 (#9)。
 */
public final class TrialAndSculkSystem {

    /** 试炼刷怪笼冷却时长（原版 36000 tick = 30 分钟；测试可临时改小）。 */
    public static volatile int TRIAL_SPAWNER_COOLDOWN_TICKS = 36000;

    private static final String[] DEFAULT_TRIAL_POOL = {
        "breeze", "bogged", "zombie", "skeleton", "stray", "spider", "slime"
    };

    private static final class TrialSpawnerState {
        String state = "waiting_for_players";
        boolean ominous = false;
        String[] types = DEFAULT_TRIAL_POOL;
        int totalToSpawn = 0;
        int spawnedCount = 0;
        int spawnDelay = 0;
        int stateTimer = 0;
        final List<Integer> liveMobs = new ArrayList<>();
    }

    private static final class SensorState {
        int timer = 0;
        boolean coolingDown = false;
    }

    private static final Map<String, TrialSpawnerState> TRIAL_SPAWNERS = new ConcurrentHashMap<>();
    private static final Map<String, SensorState> SCULK_SENSORS = new ConcurrentHashMap<>();
    private static final Map<String, Integer> SCULK_SHRIEKERS = new ConcurrentHashMap<>();
    private static final Map<String, Integer> SCULK_CATALYSTS = new ConcurrentHashMap<>();
    /** 在线/最近玩家惊扰计数（0..4；第 4 次可触发监守者生成）。 */
    private static final Map<UUID, Integer> SHRIEKER_WARNINGS = new ConcurrentHashMap<>();
    /** 每坐标宝库已领取玩家缓存（并同步落盘到 BE server_data.rewarded_players）。 */
    private static final Map<String, Set<String>> VAULT_REWARDED = new ConcurrentHashMap<>();

    private TrialAndSculkSystem() {}

    private static String posKey(DimensionType dim, int x, int y, int z) {
        return dim.name() + ":" + x + "," + y + "," + z;
    }

    public static void clearAll() {
        TRIAL_SPAWNERS.clear();
        SCULK_SENSORS.clear();
        SCULK_SHRIEKERS.clear();
        SCULK_CATALYSTS.clear();
        SHRIEKER_WARNINGS.clear();
        VAULT_REWARDED.clear();
    }

    public static int getWarningLevel(UUID uuid) {
        return uuid == null ? 0 : SHRIEKER_WARNINGS.getOrDefault(uuid, 0);
    }

    /** 区块加载/生成时扫描方块实体表，登记试炼刷怪笼与深暗幽匿系方块。 */
    public static void registerChunk(DimensionType dim, Chunk chunk, int chunkX, int chunkZ) {
        if (dim == null || chunk == null) return;
        for (Map.Entry<Long, NbtMap> e : chunk.getBlockEntityMap().entrySet()) {
            long k = e.getKey();
            int rx = (int) (k & 15);
            int rz = (int) ((k >> 4) & 15);
            int y = (int) ((k >> 16) - 64);
            int st = chunk.getBlock(rx, y, rz);
            String name = BlockStateHelper.getName(st);
            if (name == null) continue;
            registerBlock(dim, chunkX * 16 + rx, y, chunkZ * 16 + rz, name, st, e.getValue());
        }
    }

    /** 运行时放置/更新对应方块时登记。 */
    public static void onBlockPlaced(DimensionType dim, int x, int y, int z, String name) {
        if (dim == null || name == null) return;
        int st = WorldManager.getBlockStateCached(dim, x, y, z);
        Chunk c = WorldManager.getChunkCached(dim, x >> 4, z >> 4);
        NbtMap be = c != null ? c.getBlockEntity(x & 15, y, z & 15) : null;
        registerBlock(dim, x, y, z, name, st, be);
    }

    private static void registerBlock(DimensionType dim, int x, int y, int z, String name, int stateId, NbtMap be) {
        String key = posKey(dim, x, y, z);
        switch (name) {
            case "trial_spawner" -> TRIAL_SPAWNERS.computeIfAbsent(key, k -> loadTrialSpawner(stateId, be));
            case "sculk_sensor", "calibrated_sculk_sensor" ->
                SCULK_SENSORS.computeIfAbsent(key, k -> new SensorState());
            case "sculk_shrieker" -> SCULK_SHRIEKERS.putIfAbsent(key, 0);
            case "sculk_catalyst" -> SCULK_CATALYSTS.putIfAbsent(key, 0);
            default -> {}
        }
    }

    private static TrialSpawnerState loadTrialSpawner(int stateId, NbtMap be) {
        TrialSpawnerState ts = new TrialSpawnerState();
        String spState = BlockStateHelper.getProp(stateId, "trial_spawner_state");
        if (spState != null) ts.state = spState;
        ts.ominous = "true".equals(BlockStateHelper.getProp(stateId, "ominous"));
        if (be != null) {
            String cfgKey = ts.ominous ? "ominous_config" : "normal_config";
            NbtMap cfg = be.containsKey(cfgKey) ? be.getCompound(cfgKey) : null;
            List<String> parsed = new ArrayList<>();
            if (cfg != null && cfg.containsKey("spawn_potentials")) {
                parsePotentials(cfg.getList("spawn_potentials", NbtType.COMPOUND), parsed);
            } else if (be.containsKey("spawn_data")) {
                NbtMap sd = be.getCompound("spawn_data");
                if (sd.containsKey("entity")) {
                    String id = stripNs(sd.getCompound("entity").getString("id", ""));
                    if (!id.isEmpty()) parsed.add(id);
                }
            }
            if (!parsed.isEmpty()) ts.types = parsed.toArray(new String[0]);
        }
        return ts;
    }

    private static void parsePotentials(List<NbtMap> pots, List<String> out) {
        for (NbtMap m : pots) {
            NbtMap data = m.getCompound("data");
            String id = data.containsKey("entity")
                ? stripNs(data.getCompound("entity").getString("id", ""))
                : stripNs(data.getString("id", ""));
            if (id.isEmpty()) continue;
            int w = Math.max(1, m.getInt("weight", 1));
            for (int i = 0; i < w; i++) out.add(id);
        }
    }

    // ================= 世界 Tick 驱动 =================

    public static void tick() {
        tickTrialSpawners();
        tickSensors();
        tickShriekers();
        tickCatalysts();
        // 警告计数每 10 分钟自然衰减 1 级
        long age = com.CharunCore.server.Main.worldAge;
        if (age > 0 && age % 12000 == 0) {
            for (Map.Entry<UUID, Integer> e : SHRIEKER_WARNINGS.entrySet()) {
                int v = e.getValue() - 1;
                if (v <= 0) SHRIEKER_WARNINGS.remove(e.getKey());
                else e.setValue(v);
            }
        }
    }

    private static void tickTrialSpawners() {
        for (Map.Entry<String, TrialSpawnerState> e : TRIAL_SPAWNERS.entrySet()) {
            String[] parts = e.getKey().split(":");
            DimensionType dim = DimensionType.valueOf(parts[0]);
            String[] xyz = parts[1].split(",");
            int sx = Integer.parseInt(xyz[0]), sy = Integer.parseInt(xyz[1]), sz = Integer.parseInt(xyz[2]);

            int st = WorldManager.getBlockStateCached(dim, sx, sy, sz);
            if (!"trial_spawner".equals(BlockStateHelper.getName(st))) {
                TRIAL_SPAWNERS.remove(e.getKey());
                continue;
            }
            TrialSpawnerState ts = e.getValue();

            // 寻找 14 格内的存活玩家
            List<NetworkHandler> nearbyPlayers = new ArrayList<>();
            boolean triggerOminous = false;
            for (NetworkHandler p : NetworkHandler.players.values()) {
                if (p == null || p.isDead || p.gameMode == 3 || p.currentDim != dim) continue;
                double dx = p.x - (sx + 0.5), dy = p.y - sy, dz = p.z - (sz + 0.5);
                if (dx * dx + dz * dz <= 14.0 * 14.0 && Math.abs(dy) <= 6.0) {
                    nearbyPlayers.add(p);
                    if (p.hasEffect("trial_omen") || p.hasEffect("bad_omen")) {
                        triggerOminous = true;
                    }
                }
            }

            switch (ts.state) {
                case "inactive", "waiting_for_players" -> {
                    if (!nearbyPlayers.isEmpty()) {
                        if (triggerOminous && !ts.ominous) {
                            ts.ominous = true;
                            for (NetworkHandler p : nearbyPlayers) {
                                if (p.hasEffect("bad_omen") && !p.hasEffect("trial_omen")) {
                                    p.removeEffect("bad_omen");
                                    p.addEffect("trial_omen", 0, 18000);
                                }
                            }
                        }
                        ts.totalToSpawn = (ts.ominous ? 5 : 4) + (nearbyPlayers.size() - 1) * 2;
                        ts.spawnedCount = 0;
                        ts.spawnDelay = 5;
                        ts.liveMobs.clear();
                        ts.state = "active";
                        updateTrialSpawnerBlock(dim, sx, sy, sz, ts.state, ts.ominous);
                        NetworkHandler.broadcastSoundAt(dim, sx + 0.5, sy + 0.5, sz + 0.5,
                                "minecraft:block.trial_spawner.ambient", 1.0f, 1.0f);
                    } else if ("inactive".equals(ts.state)) {
                        ts.state = "waiting_for_players";
                        updateTrialSpawnerBlock(dim, sx, sy, sz, ts.state, ts.ominous);
                    }
                }
                case "active" -> {
                    // 清理已死亡或脱离的生成怪物
                    Iterator<Integer> it = ts.liveMobs.iterator();
                    while (it.hasNext()) {
                        Entity mob = EntityManager.getEntity(it.next());
                        if (!(mob instanceof MobEntity m) || m.deathTime > 0 || m.health <= 0) {
                            it.remove();
                        }
                    }
                    if (ts.spawnedCount < ts.totalToSpawn) {
                        if (ts.spawnDelay > 0) {
                            ts.spawnDelay--;
                        } else if (ts.liveMobs.size() < 4) {
                            spawnTrialMob(dim, sx, sy, sz, ts);
                            ts.spawnDelay = 30;
                        }
                    } else if (ts.liveMobs.isEmpty()) {
                        ts.state = "waiting_for_reward_ejection";
                        ts.stateTimer = 20;
                        updateTrialSpawnerBlock(dim, sx, sy, sz, ts.state, ts.ominous);
                    }
                }
                case "waiting_for_reward_ejection" -> {
                    if (--ts.stateTimer <= 0) {
                        ts.state = "ejecting_reward";
                        updateTrialSpawnerBlock(dim, sx, sy, sz, ts.state, ts.ominous);
                        ejectTrialSpawnerReward(dim, sx, sy, sz, ts.ominous);
                        ts.state = "cooldown";
                        ts.stateTimer = TRIAL_SPAWNER_COOLDOWN_TICKS;
                        updateTrialSpawnerBlock(dim, sx, sy, sz, ts.state, ts.ominous);
                    }
                }
                case "ejecting_reward" -> {
                    ts.state = "cooldown";
                    ts.stateTimer = TRIAL_SPAWNER_COOLDOWN_TICKS;
                    updateTrialSpawnerBlock(dim, sx, sy, sz, ts.state, ts.ominous);
                }
                case "cooldown" -> {
                    if (--ts.stateTimer <= 0) {
                        ts.ominous = false;
                        ts.state = "waiting_for_players";
                        updateTrialSpawnerBlock(dim, sx, sy, sz, ts.state, false);
                    }
                }
                default -> ts.state = "waiting_for_players";
            }
        }
    }

    private static void spawnTrialMob(DimensionType dim, int sx, int sy, int sz, TrialSpawnerState ts) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int attempt = 0; attempt < 10; attempt++) {
            int tx = sx + rng.nextInt(9) - 4;
            int ty = sy + rng.nextInt(3) - 1;
            int tz = sz + rng.nextInt(9) - 4;
            int here = WorldManager.getBlockStateCached(dim, tx, ty, tz);
            int head = WorldManager.getBlockStateCached(dim, tx, ty + 1, tz);
            int below = WorldManager.getBlockStateCached(dim, tx, ty - 1, tz);
            if (!Pathfinder.isPassable(here, false) || !Pathfinder.isPassable(head, false)) continue;
            if (!Pathfinder.canStandOn(below)) continue;

            String type = ts.types[rng.nextInt(ts.types.length)];
            MobEntity mob = new MobEntity(EntityManager.allocateId(), type, tx + 0.5, ty, tz + 0.5);
            mob.dim = dim;
            mob.persistRequired = true;
            EntityManager.addEntity(mob);
            ts.liveMobs.add(mob.id);
            ts.spawnedCount++;
            NetworkHandler.broadcastSoundAt(dim, tx + 0.5, ty + 0.5, tz + 0.5,
                    "minecraft:block.trial_spawner.spawn_mob", 1.0f, 1.0f);
            return;
        }
        // 实在找不到理想落点时直接生在刷怪笼正上方或邻近
        String type = ts.types[rng.nextInt(ts.types.length)];
        MobEntity mob = new MobEntity(EntityManager.allocateId(), type, sx + 0.5, sy + 1.0, sz + 0.5);
        mob.dim = dim;
        mob.persistRequired = true;
        EntityManager.addEntity(mob);
        ts.liveMobs.add(mob.id);
        ts.spawnedCount++;
    }

    private static void ejectTrialSpawnerReward(DimensionType dim, int sx, int sy, int sz, boolean ominous) {
        long seed = ThreadLocalRandom.current().nextLong();
        String keyTable = ominous ? "spawners/ominous/trial_chamber/key" : "spawners/trial_chamber/key";
        String consTable = ominous ? "spawners/ominous/trial_chamber/consumables" : "spawners/trial_chamber/consumables";
        List<LootTableLoader.LootEntry> items = new ArrayList<>();
        items.addAll(LootTableLoader.generateLoot(keyTable, seed, new LootTableLoader.Ctx()));
        items.addAll(LootTableLoader.generateLoot(consTable, seed ^ 0x9E3779B97F4A7C15L, new LootTableLoader.Ctx()));
        if (items.isEmpty()) {
            items.add(new LootTableLoader.LootEntry(ominous ? "ominous_trial_key" : "trial_key", 1));
            items.add(new LootTableLoader.LootEntry("emerald", 2));
        }
        for (LootTableLoader.LootEntry e : items) {
            spawnEjectedLootItem(dim, sx + 0.5, sy + 1.15, sz + 0.5, e);
        }
        NetworkHandler.broadcastSoundAt(dim, sx + 0.5, sy + 1.0, sz + 0.5,
                "minecraft:block.trial_spawner.eject_reward", 1.0f, 1.0f);
    }

    private static void updateTrialSpawnerBlock(DimensionType dim, int x, int y, int z, String stateName, boolean ominous) {
        int cur = WorldManager.getBlockStateCached(dim, x, y, z);
        if (!"trial_spawner".equals(BlockStateHelper.getName(cur))) return;
        int next = BlockStateHelper.withProp(cur, "trial_spawner_state", stateName);
        next = BlockStateHelper.withProp(next, "ominous", ominous ? "true" : "false");
        if (next != 0 && next != cur) {
            WorldManager.setBlock(dim, x, y, z, next);
            NetworkHandler.broadcastBlockChange(dim, x, y, z, next);
        }
    }

    // ================= 宝库 Vault 交互 =================

    /**
     * 玩家右键开启试炼宝库（普通 / 不祥）。
     *
     * @return true = 该方块确实是宝库且已处理本次交互
     */
    public static boolean interactVault(NetworkHandler player, int x, int y, int z, String heldItemName) {
        if (player == null || player.data == null) return false;
        DimensionType dim = player.currentDim;
        int cur = WorldManager.getBlockStateCached(dim, x, y, z);
        if (!"vault".equals(BlockStateHelper.getName(cur))) return false;

        boolean ominous = "true".equals(BlockStateHelper.getProp(cur, "ominous"));
        String needKey = ominous ? "ominous_trial_key" : "trial_key";
        String key = posKey(dim, x, y, z);
        Set<String> rewarded = getOrLoadVaultRewarded(dim, x, y, z, key);
        String uidStr = player.uuid != null ? player.uuid.toString() : player.username;

        if (rewarded.contains(uidStr)) {
            player.sendActionBar("§7你已经开启过这个宝库了");
            NetworkHandler.broadcastSoundAt(dim, x + 0.5, y + 0.5, z + 0.5,
                    "minecraft:block.vault.reject_rewarded_player", 1.0f, 1.0f);
            return true;
        }
        if (!needKey.equals(heldItemName)) {
            player.sendActionBar("§e需要使用 " + (ominous ? "不祥试炼钥匙" : "试炼钥匙") + " 开启宝库");
            NetworkHandler.broadcastSoundAt(dim, x + 0.5, y + 0.5, z + 0.5,
                    "minecraft:block.vault.insert_item_fail", 1.0f, 1.0f);
            return true;
        }

        // 消耗一把钥匙（创造模式不扣）
        if (player.gameMode == 0) {
            int slot = 36 + player.heldItemSlot;
            player.data.inventoryCounts[slot]--;
            if (player.data.inventoryCounts[slot] <= 0) {
                player.data.inventoryCounts[slot] = 0;
                player.data.inventoryIds[slot] = 0;
            }
            player.sendSlotUpdate(0, slot);
        }

        rewarded.add(uidStr);
        persistVaultRewarded(dim, x, y, z, rewarded);

        int ejectSt = BlockStateHelper.withProp(cur, "vault_state", "ejecting");
        WorldManager.setBlock(dim, x, y, z, ejectSt);
        NetworkHandler.broadcastBlockChange(dim, x, y, z, ejectSt);
        NetworkHandler.broadcastSoundAt(dim, x + 0.5, y + 0.5, z + 0.5,
                "minecraft:block.vault.open_shutter", 1.0f, 1.0f);

        String table = ominous ? "chests/trial_chambers/reward_ominous" : "chests/trial_chambers/reward";
        List<LootTableLoader.LootEntry> rolled = LootTableLoader.generateLoot(
                table, ThreadLocalRandom.current().nextLong(), new LootTableLoader.Ctx());
        if (rolled.isEmpty()) {
            rolled = new ArrayList<>();
            rolled.add(new LootTableLoader.LootEntry(ominous ? "heavy_core" : "emerald", ominous ? 1 : 4));
            rolled.add(new LootTableLoader.LootEntry("diamond", 2));
        }
        for (LootTableLoader.LootEntry entry : rolled) {
            spawnEjectedLootItem(dim, x + 0.5, y + 1.15, z + 0.5, entry);
        }
        NetworkHandler.broadcastSoundAt(dim, x + 0.5, y + 0.5, z + 0.5,
                "minecraft:block.vault.eject_item", 1.0f, 1.0f);

        int inactiveSt = BlockStateHelper.withProp(cur, "vault_state", "inactive");
        WorldManager.setBlock(dim, x, y, z, inactiveSt);
        NetworkHandler.broadcastBlockChange(dim, x, y, z, inactiveSt);
        return true;
    }

    private static Set<String> getOrLoadVaultRewarded(DimensionType dim, int x, int y, int z, String key) {
        return VAULT_REWARDED.computeIfAbsent(key, k -> {
            Set<String> set = ConcurrentHashMap.newKeySet();
            Chunk ch = WorldManager.getChunkCached(dim, x >> 4, z >> 4);
            if (ch != null) {
                NbtMap be = ch.getBlockEntity(x & 15, y, z & 15);
                if (be != null && be.containsKey("server_data")) {
                    NbtMap sd = be.getCompound("server_data");
                    if (sd.containsKey("rewarded_players")) {
                        for (Object o : sd.getList("rewarded_players", NbtType.STRING)) {
                            if (o != null) set.add(o.toString());
                        }
                    }
                }
            }
            return set;
        });
    }

    private static void persistVaultRewarded(DimensionType dim, int x, int y, int z, Set<String> rewarded) {
        Chunk ch = WorldManager.getChunkCached(dim, x >> 4, z >> 4);
        if (ch == null) return;
        NbtMap old = ch.getBlockEntity(x & 15, y, z & 15);
        NbtMapBuilder b = NbtMap.builder();
        if (old != null) for (String k : old.keySet()) b.put(k, old.get(k));
        b.putString("id", "minecraft:vault");
        b.putInt("x", x); b.putInt("y", y); b.putInt("z", z);
        b.putCompound("server_data", NbtMap.builder()
                .putList("rewarded_players", NbtType.STRING, new ArrayList<>(rewarded))
                .build());
        ch.setBlockEntity(x & 15, y, z & 15, b.build());
    }

    private static void spawnEjectedLootItem(DimensionType dim, double x, double y, double z,
                                             LootTableLoader.LootEntry e) {
        if (e == null || e.count <= 0) return;
        int id = BlockManager.getItemIdByName(e.itemName);
        if (id <= 0) return;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        ItemEntity item = new ItemEntity(EntityManager.allocateId(), x, y, z, id, e.count);
        item.dim = dim;
        item.vx = (rng.nextDouble() - 0.5) * 0.14;
        item.vy = 0.24;
        item.vz = (rng.nextDouble() - 0.5) * 0.14;
        item.pickupDelay = 10;
        Map<Integer, Integer> ench = null;
        if (e.enchants != null && !e.enchants.isEmpty()) {
            ench = new HashMap<>();
            for (Map.Entry<String, Integer> en : e.enchants.entrySet()) {
                int eid = BlockManager.getEnchantId(en.getKey());
                if (eid >= 0) ench.put(eid, en.getValue());
            }
        }
        item.applyItemMeta(NetworkHandler.ItemMeta.of(ench, e.potion, e.customName, e.damage, -1, -1));
        EntityManager.addEntity(item);
    }

    // ================= 远古城市 / 深暗幽匿振动与监守者召唤 =================

    /** 发出一次声音振动（潜行行走、羊毛遮挡会被静默屏蔽）。 */
    public static void emitVibration(DimensionType dim, double vx, double vy, double vz,
                                     int frequency, NetworkHandler sourcePlayer) {
        if (dim == null) return;
        boolean activatedShrieker = false;

        for (Map.Entry<String, SensorState> e : SCULK_SENSORS.entrySet()) {
            String[] parts = e.getKey().split(":");
            DimensionType sdim = DimensionType.valueOf(parts[0]);
            if (sdim != dim) continue;
            String[] xyz = parts[1].split(",");
            int sx = Integer.parseInt(xyz[0]), sy = Integer.parseInt(xyz[1]), sz = Integer.parseInt(xyz[2]);
            int st = WorldManager.getBlockStateCached(dim, sx, sy, sz);
            String sName = BlockStateHelper.getName(st);
            if (!"sculk_sensor".equals(sName) && !"calibrated_sculk_sensor".equals(sName)) {
                SCULK_SENSORS.remove(e.getKey());
                continue;
            }
            SensorState ss = e.getValue();
            if (ss.timer > 0) continue; // 激活/冷却中

            int range = "calibrated_sculk_sensor".equals(sName) ? 16 : 8;
            double distSq = (vx - (sx + 0.5)) * (vx - (sx + 0.5))
                    + (vy - (sy + 0.5)) * (vy - (sy + 0.5))
                    + (vz - (sz + 0.5)) * (vz - (sz + 0.5));
            if (distSq > range * range) continue;
            if (isWoolOccluded(dim, vx, vy + 0.5, vz, sx + 0.5, sy + 0.5, sz + 0.5)) continue;

            int power = Math.max(1, Math.min(15, frequency));
            int activeSt = BlockStateHelper.withProp(st, "sculk_sensor_phase", "active");
            activeSt = BlockStateHelper.withProp(activeSt, "power", String.valueOf(power));
            WorldManager.setBlock(dim, sx, sy, sz, activeSt);
            NetworkHandler.broadcastBlockChange(dim, sx, sy, sz, activeSt);
            RedstoneEngine.onBlockChanged(dim, sx, sy, sz);
            ss.timer = 30;
            ss.coolingDown = false;
            NetworkHandler.broadcastSoundAt(dim, sx + 0.5, sy + 0.5, sz + 0.5,
                    "minecraft:block.sculk_sensor.clicking", 1.0f, 1.0f);

            if (!activatedShrieker && sourcePlayer != null) {
                activatedShrieker = triggerNearbyShrieker(dim, sx, sy, sz, sourcePlayer);
            }
        }
        // 直接踩在尖啸体上方同样可直接触发
        if (!activatedShrieker && sourcePlayer != null) {
            triggerNearbyShrieker(dim, (int) Math.floor(vx), (int) Math.floor(vy), (int) Math.floor(vz), sourcePlayer);
        }
    }

    private static boolean triggerNearbyShrieker(DimensionType dim, int x, int y, int z, NetworkHandler player) {
        if (player == null || player.isDead || player.gameMode == 3) return false;
        for (Map.Entry<String, Integer> e : SCULK_SHRIEKERS.entrySet()) {
            if (e.getValue() > 0) continue;
            String[] parts = e.getKey().split(":");
            if (DimensionType.valueOf(parts[0]) != dim) continue;
            String[] xyz = parts[1].split(",");
            int sx = Integer.parseInt(xyz[0]), sy = Integer.parseInt(xyz[1]), sz = Integer.parseInt(xyz[2]);
            double d2 = (x - sx) * (x - sx) + (y - sy) * (y - sy) + (z - sz) * (z - sz);
            if (d2 > 8 * 8) continue;
            int st = WorldManager.getBlockStateCached(dim, sx, sy, sz);
            if (!"sculk_shrieker".equals(BlockStateHelper.getName(st))) {
                SCULK_SHRIEKERS.remove(e.getKey());
                continue;
            }

            SCULK_SHRIEKERS.put(e.getKey(), 90);
            int shriekSt = BlockStateHelper.withProp(st, "shrieking", "true");
            WorldManager.setBlock(dim, sx, sy, sz, shriekSt);
            NetworkHandler.broadcastBlockChange(dim, sx, sy, sz, shriekSt);
            NetworkHandler.broadcastSoundAt(dim, sx + 0.5, sy + 0.5, sz + 0.5,
                    "minecraft:block.sculk_shrieker.shriek", 2.0f, 1.0f);

            // 黑暗效果施加给周围 40 格玩家
            for (NetworkHandler p : NetworkHandler.players.values()) {
                if (p == null || p.isDead || p.gameMode == 3 || p.currentDim != dim) continue;
                double pd2 = (p.x - sx) * (p.x - sx) + (p.z - sz) * (p.z - sz);
                if (pd2 <= 40.0 * 40.0) p.addEffect("darkness", 0, 260);
            }

            boolean canSummon = "true".equals(BlockStateHelper.getProp(st, "can_summon"));
            int warn = SHRIEKER_WARNINGS.merge(player.uuid, 1, Integer::sum);
            if (warn > 4) SHRIEKER_WARNINGS.put(player.uuid, 4);
            if (canSummon && warn >= 4 && !hasNearbyWarden(dim, sx, sy, sz)) {
                spawnWardenNear(dim, sx, sy, sz);
            }
            return true;
        }
        return false;
    }

    private static boolean hasNearbyWarden(DimensionType dim, int x, int y, int z) {
        for (Entity ent : EntityManager.getAllEntities()) {
            if (!(ent instanceof MobEntity m) || m.dim != dim || m.deathTime > 0) continue;
            if (!"warden".equals(m.entityName)) continue;
            double dx = m.x - x, dy = m.y - y, dz = m.z - z;
            if (dx * dx + dy * dy + dz * dz <= 48.0 * 48.0) return true;
        }
        return false;
    }

    private static void spawnWardenNear(DimensionType dim, int sx, int sy, int sz) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int attempt = 0; attempt < 16; attempt++) {
            int tx = sx + rng.nextInt(11) - 5;
            int tz = sz + rng.nextInt(11) - 5;
            int ty = Pathfinder.findWalkableSurfaceY(dim, tx, sy, tz, 3, false, true);
            if (ty == Integer.MIN_VALUE) continue;
            MobEntity warden = new MobEntity(EntityManager.allocateId(), "warden", tx + 0.5, ty, tz + 0.5);
            warden.dim = dim;
            warden.persistRequired = true;
            EntityManager.addEntity(warden);
            NetworkHandler.broadcastSoundAt(dim, tx + 0.5, ty, tz + 0.5,
                    "minecraft:entity.warden.emerge", 2.0f, 1.0f);
            return;
        }
        MobEntity warden = new MobEntity(EntityManager.allocateId(), "warden", sx + 0.5, sy + 1.0, sz + 0.5);
        warden.dim = dim;
        warden.persistRequired = true;
        EntityManager.addEntity(warden);
        NetworkHandler.broadcastSoundAt(dim, sx + 0.5, sy + 1.0, sz + 0.5,
                "minecraft:entity.warden.emerge", 2.0f, 1.0f);
    }

    /** 生物死亡时检查附近 8 格是否有幽匿催发体：绽放、蔓延幽匿块/脉络，并授予玩家进度。 */
    public static void onMobDeathNearCatalyst(MobEntity mob, NetworkHandler killer) {
        if (mob == null) return;
        DimensionType dim = mob.dim;
        int mx = (int) Math.floor(mob.x), my = (int) Math.floor(mob.y), mz = (int) Math.floor(mob.z);
        for (Map.Entry<String, Integer> e : SCULK_CATALYSTS.entrySet()) {
            String[] parts = e.getKey().split(":");
            if (DimensionType.valueOf(parts[0]) != dim) continue;
            String[] xyz = parts[1].split(",");
            int cx = Integer.parseInt(xyz[0]), cy = Integer.parseInt(xyz[1]), cz = Integer.parseInt(xyz[2]);
            double d2 = (mx - cx) * (mx - cx) + (my - cy) * (my - cy) + (mz - cz) * (mz - cz);
            if (d2 > 8 * 8) continue;
            int st = WorldManager.getBlockStateCached(dim, cx, cy, cz);
            if (!"sculk_catalyst".equals(BlockStateHelper.getName(st))) {
                SCULK_CATALYSTS.remove(e.getKey());
                continue;
            }
            SCULK_CATALYSTS.put(e.getKey(), 40);
            int bloom = BlockStateHelper.withProp(st, "bloom", "true");
            WorldManager.setBlock(dim, cx, cy, cz, bloom);
            NetworkHandler.broadcastBlockChange(dim, cx, cy, cz, bloom);
            NetworkHandler.broadcastSoundAt(dim, cx + 0.5, cy + 0.5, cz + 0.5,
                    "minecraft:block.sculk_catalyst.bloom", 1.0f, 1.0f);
            spreadSculkAt(dim, mx, my, mz);
            if (killer != null) AdvancementManager.onKilledNearSculkCatalyst(killer);
            return;
        }
    }

    private static void spreadSculkAt(DimensionType dim, int mx, int my, int mz) {
        int sculk = BlockStateHelper.getDefault("sculk");
        int vein = BlockStateHelper.getDefault("sculk_vein");
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx * dx + dz * dz > 5) continue;
                for (int dy = -2; dy <= 1; dy++) {
                    int px = mx + dx, py = my + dy, pz = mz + dz;
                    int bs = WorldManager.getBlockStateCached(dim, px, py, pz);
                    String n = BlockStateHelper.getName(bs);
                    if (n == null) continue;
                    if (("stone".equals(n) || "deepslate".equals(n) || "cobbled_deepslate".equals(n)
                            || "dirt".equals(n) || "tuff".equals(n) || "gravel".equals(n)
                            || "grass_block".equals(n) || "andesite".equals(n) || "diorite".equals(n)
                            || "granite".equals(n) || "calcite".equals(n) || "sand".equals(n)
                            || "dripstone_block".equals(n))
                            && ((dx == 0 && dz == 0) || rng.nextInt(2) == 0) && sculk != 0) {
                        WorldManager.setBlock(dim, px, py, pz, sculk);
                        NetworkHandler.broadcastBlockChange(dim, px, py, pz, sculk);
                        int above = WorldManager.getBlockStateCached(dim, px, py + 1, pz);
                        if (above == 0 && vein != 0 && rng.nextInt(3) == 0) {
                            int placedVein = BlockStateHelper.withProp(vein, "down", "true");
                            if (placedVein == 0) placedVein = vein;
                            WorldManager.setBlock(dim, px, py + 1, pz, placedVein);
                            NetworkHandler.broadcastBlockChange(dim, px, py + 1, pz, placedVein);
                        }
                        break;
                    }
                }
            }
        }
    }

    private static void tickSensors() {
        for (Map.Entry<String, SensorState> e : SCULK_SENSORS.entrySet()) {
            SensorState ss = e.getValue();
            if (ss.timer <= 0) continue;
            ss.timer--;
            if (ss.timer > 0) continue;
            String[] parts = e.getKey().split(":");
            DimensionType dim = DimensionType.valueOf(parts[0]);
            String[] xyz = parts[1].split(",");
            int x = Integer.parseInt(xyz[0]), y = Integer.parseInt(xyz[1]), z = Integer.parseInt(xyz[2]);
            int st = WorldManager.getBlockStateCached(dim, x, y, z);
            String n = BlockStateHelper.getName(st);
            if (!"sculk_sensor".equals(n) && !"calibrated_sculk_sensor".equals(n)) {
                SCULK_SENSORS.remove(e.getKey());
                continue;
            }
            if (!ss.coolingDown) {
                ss.coolingDown = true;
                ss.timer = 10;
                int ns = BlockStateHelper.withProp(st, "sculk_sensor_phase", "cooldown");
                ns = BlockStateHelper.withProp(ns, "power", "0");
                WorldManager.setBlock(dim, x, y, z, ns);
                NetworkHandler.broadcastBlockChange(dim, x, y, z, ns);
                RedstoneEngine.onBlockChanged(dim, x, y, z);
            } else {
                ss.coolingDown = false;
                int ns = BlockStateHelper.withProp(st, "sculk_sensor_phase", "inactive");
                ns = BlockStateHelper.withProp(ns, "power", "0");
                WorldManager.setBlock(dim, x, y, z, ns);
                NetworkHandler.broadcastBlockChange(dim, x, y, z, ns);
                RedstoneEngine.onBlockChanged(dim, x, y, z);
            }
        }
    }

    private static void tickShriekers() {
        for (Map.Entry<String, Integer> e : SCULK_SHRIEKERS.entrySet()) {
            int v = e.getValue();
            if (v <= 0) continue;
            v--;
            e.setValue(v);
            if (v == 0) {
                String[] parts = e.getKey().split(":");
                DimensionType dim = DimensionType.valueOf(parts[0]);
                String[] xyz = parts[1].split(",");
                int x = Integer.parseInt(xyz[0]), y = Integer.parseInt(xyz[1]), z = Integer.parseInt(xyz[2]);
                int st = WorldManager.getBlockStateCached(dim, x, y, z);
                if ("sculk_shrieker".equals(BlockStateHelper.getName(st))) {
                    int ns = BlockStateHelper.withProp(st, "shrieking", "false");
                    WorldManager.setBlock(dim, x, y, z, ns);
                    NetworkHandler.broadcastBlockChange(dim, x, y, z, ns);
                } else {
                    SCULK_SHRIEKERS.remove(e.getKey());
                }
            }
        }
    }

    private static void tickCatalysts() {
        for (Map.Entry<String, Integer> e : SCULK_CATALYSTS.entrySet()) {
            int v = e.getValue();
            if (v <= 0) continue;
            v--;
            e.setValue(v);
            if (v == 0) {
                String[] parts = e.getKey().split(":");
                DimensionType dim = DimensionType.valueOf(parts[0]);
                String[] xyz = parts[1].split(",");
                int x = Integer.parseInt(xyz[0]), y = Integer.parseInt(xyz[1]), z = Integer.parseInt(xyz[2]);
                int st = WorldManager.getBlockStateCached(dim, x, y, z);
                if ("sculk_catalyst".equals(BlockStateHelper.getName(st))) {
                    int ns = BlockStateHelper.withProp(st, "bloom", "false");
                    WorldManager.setBlock(dim, x, y, z, ns);
                    NetworkHandler.broadcastBlockChange(dim, x, y, z, ns);
                } else {
                    SCULK_CATALYSTS.remove(e.getKey());
                }
            }
        }
    }

    private static boolean isWoolOccluded(DimensionType dim, double x0, double y0, double z0,
                                          double x1, double y1, double z1) {
        int steps = 12;
        for (int i = 1; i < steps; i++) {
            double t = (double) i / steps;
            int bx = (int) Math.floor(x0 + (x1 - x0) * t);
            int by = (int) Math.floor(y0 + (y1 - y0) * t);
            int bz = (int) Math.floor(z0 + (z1 - z0) * t);
            int st = WorldManager.getBlockStateCached(dim, bx, by, bz);
            if (st == 0) continue;
            String n = BlockStateHelper.getName(st);
            if (n != null && (n.endsWith("_wool") || n.endsWith("_carpet"))) return true;
        }
        return false;
    }

    private static String stripNs(String s) {
        return s != null && s.startsWith("minecraft:") ? s.substring(10) : (s == null ? "" : s);
    }
}
