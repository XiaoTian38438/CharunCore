package com.CharunCore.server.world.entity;

import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.gen.RandomSource;

import java.io.File;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class EndDragonFight {

    private static final DimensionType END = DimensionType.THE_END;
    private static final UUID BOSS_BAR_ID = new UUID(0x59414E524F4E4744L, 0x5241474F4E000001L);

    private static final int PKT_BOSS_EVENT = 0x09;
    private static final int PKT_BLOCK_UPDATE = 0x08;
    private static final int PKT_SYSTEM_CHAT = 0x77;
    private static final int PKT_SET_TITLE = 0x70;
    private static final int PKT_SET_SUBTITLE = 0x6E;
    private static final int PKT_TITLE_ANIM = 0x71;

    private static final Object LOCK = new Object();

    private static volatile boolean islandBuilt = false;
    /** 服务器重启后待恢复的水晶实体标志 (仅重启场景, 玩家战斗中破坏的水晶不重建)。 */
    private static volatile boolean pendingCrystalRestore = false;
    private static volatile boolean dragonKilled = false;
    private static volatile boolean portalOpen = false;
    private static volatile int podiumY = 64;
    private static volatile EnderDragonEntity dragon = null;

    private static final Set<Integer> crystalIds = ConcurrentHashMap.newKeySet();
    private static final Set<NetworkHandler> barViewers = ConcurrentHashMap.newKeySet();
    private static volatile float lastProgress = -1.0f;

    /** 四水晶重生：记录玩家放在祭坛四边立柱顶端的末地水晶坐标。 */
    private static final Set<Long> placedRespawnCrystals = ConcurrentHashMap.newKeySet();
    /** 四水晶重生的四根立柱顶端位置（相对 podiumY 偏移）。 */
    private static final int[][] RESPAWN_PILLARS = {{3, 0}, {-3, 0}, {0, 3}, {0, -3}};
    private static int respawnCheckTimer = 0;

    /** 主岛返程 gateway 的 XZ（被击败后生成于此，出口指向外岛）。 */
    private static final int RETURN_GATEWAY_X = 96;
    private static final int RETURN_GATEWAY_Z = 0;
    /** 返程 gateway 的实际高度，建门时按主岛地表解析(原版门户贴地, 不悬空)。 */
    private static volatile int returnGatewayY = 75;

    /** 外岛散布 gateway 数量（原版 20 个）。 */
    private static final int SCATTER_GATEWAY_COUNT = 20;

    private static final File STATE_FILE = new File("world/end_dragon_state.dat");

    private EndDragonFight() {
    }

    static {
        loadState();
    }

    public static int getPodiumY() {
        return podiumY;
    }

    public static boolean isDragonKilled() {
        return dragonKilled;
    }

    public static EnderDragonEntity getDragon() {
        return dragon;
    }

    public static boolean hasLivingCrystals() {
        for (Integer id : crystalIds) {
            Entity e = EntityManager.getEntity(id);
            if (e != null && e.deathTime == 0) return true;
        }
        return false;
    }


    // =====================================================================
    // PERSISTENCE (B5): 持久化 dragonKilled / islandBuilt, 重启不再重置
    // =====================================================================

    private static void saveState() {
        try {
            File parent = STATE_FILE.getParentFile();
            if (parent != null) parent.mkdirs();
            try (PrintWriter w = new PrintWriter(STATE_FILE)) {
                w.println("islandBuilt=" + islandBuilt);
                w.println("dragonKilled=" + dragonKilled);
                if (!Boolean.getBoolean("charun.legacyPodiumY")) {
                    w.println("podiumY=" + podiumY);
                    if (!usedGateways.isEmpty()) {
                        StringBuilder sb = new StringBuilder();
                        for (int idx : usedGateways) {
                            if (sb.length() > 0) sb.append(',');
                            sb.append(idx);
                        }
                        w.println("usedGateways=" + sb);
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[末地] 状态保存失败: " + e);
        }
    }

    private static void loadState() {
        try {
            if (!STATE_FILE.exists()) return;
            for (String line : Files.readAllLines(STATE_FILE.toPath())) {
                if (line.startsWith("islandBuilt=")) {
                    islandBuilt = Boolean.parseBoolean(line.substring("islandBuilt=".length()));
                } else if (line.startsWith("dragonKilled=")) {
                    dragonKilled = Boolean.parseBoolean(line.substring("dragonKilled=".length()));
                } else if (!Boolean.getBoolean("charun.legacyPodiumY") && line.startsWith("podiumY=")) {
                    podiumY = Integer.parseInt(line.substring("podiumY=".length()).trim());
                } else if (!Boolean.getBoolean("charun.legacyPodiumY") && line.startsWith("usedGateways=")) {
                    String list = line.substring("usedGateways=".length()).trim();
                    if (!list.isEmpty()) {
                        for (String part : list.split(",")) {
                            if (!part.isEmpty()) usedGateways.add(Integer.parseInt(part.trim()));
                        }
                    }
                }
            }
            // 服务器重启后: 若岛已建且龙未击败, 水晶实体已随重启丢失 → 标记待恢复
            // (由首次进入末地的玩家触发重建; 玩家战斗中主动破坏的水晶不在此列)。
            if (islandBuilt && !dragonKilled) {
                pendingCrystalRestore = true;
            }
            System.out.println("[末地] 已加载状态 islandBuilt=" + islandBuilt + " dragonKilled=" + dragonKilled
                + " pendingRestore=" + pendingCrystalRestore);
        } catch (Exception e) {
            System.err.println("[末地] 状态加载失败: " + e);
        }
    }

    /**
     * 【运维/测试】重置末地龙战状态：清空"已建岛 / 已击杀 / 传送门已开"标记与水晶记录，
     * 并删除持久化文件。下一次有玩家进入末地时会**重新建岛、生成末影龙与水晶**。
     *
     * <p>用途：① 管理员想让玩家重新挑战末影龙；② 无头测试需要可复现的"未通关"初始状态
     * （否则上一次跑测击杀的标记会持久化，导致下次跑测进末地时没有龙）。
     */
    public static void resetFightState() {
        usedGateways.clear();   // 【#180】环位使用情况随战斗状态一起复位
        synchronized (LOCK) {
            islandBuilt = false;
            pendingCrystalRestore = false;
            dragonKilled = false;
            portalOpen = false;
            dragon = null;
            lastProgress = -1.0f;
            crystalIds.clear();
            barViewers.clear();
            placedRespawnCrystals.clear();
            try { STATE_FILE.delete(); } catch (Exception ignored) {}
        }
    }

    // =====================================================================
    // ENTRY POINT
    // =====================================================================

    public static void onPlayerEnterEnd(NetworkHandler player) {
        synchronized (LOCK) {
            if (!islandBuilt) {
                try {
                    podiumY = computePodiumY();
                    buildPodium(false);
                    buildSpikes();
                    islandBuilt = true;
                    saveState();
                    System.out.println("[末地] 主岛已构建, 平台 Y=" + podiumY);
                } catch (Exception e) {
                    System.err.println("[末地] 主岛构建失败: " + e);
                }
            } else if (pendingCrystalRestore && !hasLivingCrystals()) {
                // 【修复】只恢复"服务器重启导致的水晶实体丢失"(待恢复标志):
                // 玩家在战斗中主动破坏的水晶原版不会重生 —— 若无条件重建,
                // 玩家破坏全部水晶后重新进末地会刷出 10 颗新水晶, 龙永远被保护。
                try {
                    buildSpikes();
                    System.out.println("[末地] 水晶实体缺失(重启恢复), 已重建");
                } catch (Exception e) {
                    System.err.println("[末地] 水晶重建失败: " + e);
                }
                pendingCrystalRestore = false;
            }
            if (!dragonKilled && (dragon == null || dragon.deathTime > 0)) {
                spawnDragon();
            }
        }
    }

    /**
     * 原版 ServerLevel.makeObsidianPlatform: 玩家从主世界进入末地时的落点平台。
     * 原版是 5x5 黑曜石平台(中心 (100, 50, 0)), 上方 3 格清空。
     * #38 修复: 曾误生成 33x33 巨大平台 -> 改为原版 5x5。
     */
    public static int createObsidianPlatform() {
        int obsidian = BlockStateHelper.getDefault("obsidian");
        int cx = 100, cy = 49, cz = 0;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                WorldManager.setBlock(END, cx + dx, cy, cz + dz, obsidian);
                for (int dy = 1; dy <= 3; dy++) {
                    if (WorldManager.getBlockState(END, cx + dx, cy + dy, cz + dz) != 0) {
                        WorldManager.setBlock(END, cx + dx, cy + dy, cz + dz, 0);
                    }
                }
            }
        }
        return cy + 1;
    }

    private static void spawnDragon() {
        int base = EntityManager.allocateIdBlock(1 + EntityManager.DRAGON_PART_COUNT);
        EnderDragonEntity d = new EnderDragonEntity(base, podiumY);
        d.dim = END;
        EntityManager.addEntity(d);
        dragon = d;
        lastProgress = -1.0f;
        System.out.println("[末地] 末影龙已生成 id=" + d.id);
    }

    // =====================================================================
    // TERRAIN
    // =====================================================================

    private static int computePodiumY() {
        for (int y = 200; y > 1; y--) {
            int state = WorldManager.getBlockState(END, 0, y, 0);
            if (state == 0) continue;
            String n = BlockStateHelper.getName(state);
            if ("air".equals(n) || "cave_air".equals(n) || "void_air".equals(n)) continue;
            return Math.max(50, Math.min(120, y + 1));
        }
        return 64;
    }

    /**
     * #38 重做: 完全对齐原版 EndPodiumFeature。
     * 结构(origin = 祭坛中心 blockPos):
     *  - y-1 层: 中心 3x3(≤2.5) bedrock, 四角(≤3.5) end_stone;
     *  - y   层: 中心 3x3 end_portal(active) 或 air, 四角 bedrock;
     *  - 中心柱 y..y+3 共 4 块 bedrock(爬上祭坛);
     *  - y+2 处四方向墙火把。
     */
    private static void buildPodium(boolean active) {
        int bedrock = BlockStateHelper.getDefault("bedrock");
        int endStone = BlockStateHelper.getDefault("end_stone");
        int portal = BlockStateHelper.getDefault("end_portal");

        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist > 3.5) continue; // 原版 closerThan(3.5) 才处理
                boolean inner = dist <= 2.5; // 原版 closerThan(2.5)

                // y-1 层: 中心 bedrock, 四角 end_stone
                WorldManager.setBlock(END, dx, podiumY - 1, dz, inner ? bedrock : endStone);
                // y 层: 中心 end_portal/air, 四角 bedrock
                WorldManager.setBlock(END, dx, podiumY, dz, inner ? (active ? portal : 0) : bedrock);
                // y+1.. 清空
                for (int dy = 1; dy <= 8; dy++) {
                    WorldManager.setBlock(END, dx, podiumY + dy, dz, 0);
                }
            }
        }
        // 中心柱 4 块 bedrock (y..y+3)
        for (int i = 0; i < 4; i++) {
            WorldManager.setBlock(END, 0, podiumY + i, 0, bedrock);
        }
        // 四方向墙火把 (y+2): 火把贴中心柱外壁, 朝向向外(远离中心)。
        // Bug35 修复: 原 facing 全部反向(东位火把朝西贴柱内) -> 火把朝向错误且视觉贴反。
        // 正确: 火把在世界坐标 (tx,tz) 处, 其 facing 应指向远离中心(向外):
        //   (1,0)=东 -> east; (0,1)=南 -> south; (-1,0)=西 -> west; (0,-1)=北 -> north。
        for (int i = 0; i < 4; i++) {
            int tx = i == 0 ? 1 : i == 1 ? 0 : i == 2 ? -1 : 0;
            int tz = i == 0 ? 0 : i == 1 ? 1 : i == 2 ? 0 : -1;
            String f2 = i == 0 ? "east" : i == 1 ? "south" : i == 2 ? "west" : "north";
            int wt = BlockStateHelper.withProp(BlockStateHelper.getDefault("wall_torch"), "facing", f2);
            WorldManager.setBlock(END, tx, podiumY + 2, tz, wt);
        }
    }

    private static void buildSpikes() {
        // Bug57: 柱子与水晶全部由区块生成的 EndSpikeFeature 负责(与原版同款坐标/高度)。
        // 曾在此独立重建柱子(洗牌种子不同)+生成水晶 -> 与地形柱子错位(水晶"刷在柱子中间")、
        // 同一柱顶两颗水晶。现在只按 EndSpikeFeature 的位置补缺失的水晶实体(重启恢复用)。
        crystalIds.clear();
        for (com.CharunCore.server.worldgen.feature.EndSpikeFeature.Spike spike
                : com.CharunCore.server.worldgen.feature.EndSpikeFeature.createSpikes(WorldManager.getSeed())) {
            double cx = spike.centerX + 0.5, cy = spike.height + 1.0, cz = spike.centerZ + 0.5;
            boolean exists = false;
            for (com.CharunCore.server.world.entity.Entity e : com.CharunCore.server.world.entity.EntityManager.getEntities().values()) {
                if (e instanceof EndCrystalEntity c && c.deathTime == 0 && c.dim == END
                        && Math.abs(c.x - cx) < 2 && Math.abs(c.y - cy) < 3 && Math.abs(c.z - cz) < 2) {
                    exists = true;
                    crystalIds.add(c.id);
                    break;
                }
            }
            if (!exists) {
                EndCrystalEntity crystal = new EndCrystalEntity(
                        com.CharunCore.server.world.entity.EntityManager.allocateId(), cx, cy, cz);
                crystal.dim = END;
                com.CharunCore.server.world.entity.EntityManager.addEntity(crystal);
                crystalIds.add(crystal.id);
            }
        }
    }

    // =====================================================================
    // CALLBACKS
    // =====================================================================

    public static void onCrystalDestroyed(EndCrystalEntity crystal) {
        crystalIds.remove(crystal.id);
        EnderDragonEntity d = dragon;
        if (d != null && d.deathTime == 0) {
            d.damage(10.0f, "crystal");
        }
    }

    public static void onDragonDeath(EnderDragonEntity d) {
        synchronized (LOCK) {
            if (dragonKilled) return;
            dragonKilled = true;
            dragon = d;
            saveState();
        }

        removeBossBarForAll();

        if (!portalOpen) {
            portalOpen = true;
            openExitPortal();
            if (Boolean.getBoolean("charun.legacyEndPillarRespawn")) {
                buildRespawnPillars();
            }
        }

        // 【#14 修复】原版 12000 经验**只掉落一次**（`ExperienceOrb` 一枚），
        // 旧实现把它写在"遍历末地玩家"的循环里 ⇒ 多玩家时经验成倍增加。
        EntityManager.spawnExperienceOrbs(d.x, d.y + 0.5, d.z, 12000, END.id);

        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.currentDim != END) continue;
            p.sendSoundAt("minecraft:entity.ender_dragon.death", 0.5, podiumY + 10, 0.5, 8.0f, 1.0f);
            sendEndPoem(p);
            com.CharunCore.server.advancement.AdvancementManager.onMobKill(p, "ender_dragon");
        }
        broadcastSystem("末影龙已被击败! 末地传送门已开启。", "light_purple");
        System.out.println("[末地] 末影龙已被击败, 出口传送门开启");
    }

    /**
     * ★★★【#180】出口传送门按原版 `EndPortalFeature`（`exv.a(exz)`）逐格重建。
     *
     * <p>旧实现只在 `podiumY` 铺了一个半径 2.6 的 end_portal 圆盘 + 一颗龙蛋，
     * 而原版的"末地祭坛"是**一个碗**：
     * <pre>
     *   对 (dx,dy,dz) ∈ [-4,4]×[-1,32]×[-4,4]，取**三维**距离 d：
     *     d > 3.5                       → 跳过
     *     dy &lt; 0, d ≤ 2.5              → BEDROCK（下方的实心碗）
     *     dy &lt; 0, 2.5 &lt; d ≤ 3.5       → END_STONE（外围的碎石圈）
     *     dy &gt; 0                       → AIR（上方清空）
     *     dy = 0, d ≤ 2.5              → END_PORTAL（紫色门面，21 格圆盘）
     *     dy = 0, 2.5 &lt; d ≤ 3.5       → BEDROCK（地面上的基岩环）
     *   然后：中心 above(0..3) 四格基岩柱；柱顶 above(2) 的四个水平邻居各放一支
     *         `wall_torch`（facing = 该方向）；龙蛋放在柱顶 above(4)。
     * </pre>
     *
     * <p>所以实机看到的"祭坛样式不对"= 缺了基岩碗/环、中央基岩柱和四支火把。
     */
    private static void openExitPortal() {
        buildExitPortal();
        buildGateway();
    }

    /** 【#197 用例】在指定坐标按原版 `EndGatewayFeature` 布局建一座折跃门。 */
    public static void placeGatewayForTest(int x, int y, int z) {
        placeGateway(x, y, z, BlockStateHelper.getDefault("bedrock"),
            BlockStateHelper.getDefault("end_gateway"));
    }

    /** 【#197 用例】环位坐标（原版公式）供断言。 */
    public static int[] scatterPositionForTest(int idx) {
        return gatewayScatterPosition(idx);
    }

    /** 【#180 用例】只建出口祭坛（不碰折跃门），供 `endportal` 用例断言形状。 */
    public static void buildExitPortalForTest() {
        buildExitPortal();
        if (Boolean.getBoolean("charun.legacyEndPillarRespawn")) {
            buildRespawnPillars();
        }
    }

    /** 原版 `EndPortalFeature` 的方块布局（见 {@link #openExitPortal()} 的注释）。 */
    private static void buildExitPortal() {
        int bedrock = BlockStateHelper.getDefault("bedrock");
        int endStone = BlockStateHelper.getDefault("end_stone");
        int portal = BlockStateHelper.getDefault("end_portal");
        int air = 0;
        int cy = podiumY;

        for (int dy = -1; dy <= 32; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    double d = Math.sqrt((double) (dx * dx + dy * dy + dz * dz));
                    boolean r25 = d <= 2.5;
                    boolean r35 = d <= 3.5;
                    if (!r25 && !r35) continue;
                    int want;
                    if (dy < 0) want = r25 ? bedrock : endStone;
                    else if (dy > 0) want = air;
                    else want = r25 ? portal : bedrock;
                    setAndSync(dx, cy + dy, dz, want);
                }
            }
        }

        // 中央四格基岩柱
        for (int i = 0; i < 4; i++) setAndSync(0, cy + i, 0, bedrock);

        // 柱顶 above(2) 的四个水平邻居：wall_torch，facing = 该水平方向
        int base = BlockStateHelper.getDefault("wall_torch");
        int torchY = cy + 2;
        String[][] sides = {{"north", "0", "-1"}, {"south", "0", "1"},
                            {"west", "-1", "0"}, {"east", "1", "0"}};
        for (String[] sd : sides) {
            int tx = Integer.parseInt(sd[1]), tz = Integer.parseInt(sd[2]);
            int st = base > 0 ? BlockStateHelper.withProp(base, "facing", sd[0]) : 0;
            if (st > 0) setAndSync(tx, torchY, tz, st);
        }

        // 龙蛋：柱顶
        setAndSync(0, cy + 4, 0, BlockStateHelper.getDefault("dragon_egg"));
    }

    // =====================================================================
    // B7: GATEWAY 生成 / 散布 + 随机出口坐标
    // =====================================================================

    /** 【#180】已经开过的环位（原版把这条列表写进 `Gateways` 存档字段）。 */
    private static final java.util.Set<Integer> usedGateways = new java.util.HashSet<>();

    /** 【#180】在 20 个环位里挑一个还没用过的；全用过了返回 -1。 */
    private static int pickUnusedGateway() {
        java.util.List<Integer> free = new java.util.ArrayList<>();
        for (int i = 0; i < SCATTER_GATEWAY_COUNT; i++) {
            if (!usedGateways.contains(i)) free.add(i);
        }
        if (free.isEmpty()) return -1;
        return free.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(free.size()));
    }

    /** 【#180 供用例/诊断】已开环位数量。 */
    public static int usedGatewayCount() {
        return usedGateways.size();
    }

    private static void buildGateway() {
        // 返程门必须落在主岛实际地表上。曾用固定 y=75, 而玩家落地平台在 y=50、
        // 实测外岛地表 y≈61-63 —— 门悬空 20 多格, 生存状态下根本走不进去。
        int surf = surfaceY(END, RETURN_GATEWAY_X, RETURN_GATEWAY_Z);
        returnGatewayY = surf > 0 ? surf + 1 : getPodiumY() + 1;
        int bedrock = BlockStateHelper.getDefault("bedrock");
        int gateway = BlockStateHelper.getDefault("end_gateway");
        if (gateway <= 0) return;

        // 主岛返程 gateway：出口指向随机外岛（由 NH 通过 randomOuterExit 取得）
        placeGateway(RETURN_GATEWAY_X, returnGatewayY, RETURN_GATEWAY_Z, bedrock, gateway);

        // ★★★【#180/#197】**每次击杀只开 1 个外岛折跃门**（原版 `spawnNewGateway`：
        //   20 个环位里挑一个没用过的，y 恒为 75）。旧实现在一次击杀里把 20 座全建出来
        //   ⇒ 实机"数量过多"；后来又改成"取地表"，与原版悬空的门不符。
        //   环位在 (96cos, 75, 96sin)，那一列区块通常**没加载**，而 tick 线程里 setBlock
        //   对未加载区块是空操作 ⇒ 这里只登记"待建"，由 tick() 每刻重试，并异步预载区块。
        pendingGatewayIdx = pickUnusedGateway();
        tryPlacePendingGateway();
    }

    /** 待建的环位下标（-1 = 无）。区块没加载时留到下一 tick 重试。 */
    private static volatile int pendingGatewayIdx = -1;

    /**
     * 【#197】尝试建待建环位：先确认该区块已在缓存（tick 线程唯一能写的前提），
     * 不在就丢给 IO 线程预载，下一 tick 再来。建成功才记入 `usedGateways`。
     */
    private static void tryPlacePendingGateway() {
        int idx = pendingGatewayIdx;
        if (idx < 0) return;
        int gateway = BlockStateHelper.getDefault("end_gateway");
        if (gateway <= 0) { pendingGatewayIdx = -1; return; }
        int[] p = gatewayScatterPosition(idx);
        int cx = p[0] >> 4, cz = p[2] >> 4;
        if (!WorldManager.isChunkCached(END, keyOf(cx, cz))) {
            // 预载一次即可：重复提交由 getChunk 的按 key 加锁去重
            final int fx = cx, fz = cz;
            WorldManager.getIoExecutor().execute(() -> WorldManager.getChunk(END, fx, fz));
            return;
        }
        pendingGatewayIdx = -1;
        placeGateway(p[0], p[1], p[2], BlockStateHelper.getDefault("bedrock"), gateway);
        usedGateways.add(idx);
    }

    private static long keyOf(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    /**
     * 生成一个"玩家可以走进去"的末地折跃门。
     * 曾把中心 1 格门方块用 26 个基岩邻居整个封死 —— end_gateway 不是可破坏方块,
     * 玩家 AABB 扫描永远碰不到门方块, 外岛主线在屠龙之后直接断掉。
     * 现在: 门为 2x2x2 体积(原版尺寸), 下方 5x5 基岩地板, 只有四角立柱装饰,
     * 顶部与四边全部敞开, 玩家走上门方块即可触发。
     */
    public static void placeEnterableGateway(DimensionType dim, int px, int py, int pz) {
        int bedrock = BlockStateHelper.getDefault("bedrock");
        int gateway = BlockStateHelper.getDefault("end_gateway");
        if (gateway <= 0) return;
        // 门方块占用 (px..px+1, py..py+1, pz..pz+1)
        for (int dx = 0; dx <= 1; dx++) {
            for (int dy = 0; dy <= 1; dy++) {
                for (int dz = 0; dz <= 1; dz++) {
                    setBlockSync(dim, px + dx, py + dy, pz + dz, gateway);
                }
            }
        }
        // 地板: 5x5 基岩(玩家能站上来), 并把门下方与门重叠的部分也铺实
        for (int dx = -1; dx <= 2; dx++) {
            for (int dz = -1; dz <= 2; dz++) {
                setBlockSync(dim, px + dx, py - 1, pz + dz, bedrock);
            }
        }
        // 四角立柱(不阻挡进入), 并清空门区域内的其它方块
        for (int dx = -1; dx <= 2; dx++) {
            for (int dz = -1; dz <= 2; dz++) {
                boolean corner = (dx == -1 || dx == 2) && (dz == -1 || dz == 2);
                for (int dy = 0; dy <= 2; dy++) {
                    int ix = px + dx, iy = py + dy, iz = pz + dz;
                    boolean isPortal = dx >= 0 && dx <= 1 && dy <= 1 && dz >= 0 && dz <= 1;
                    if (isPortal) continue;
                    setBlockSync(dim, ix, iy, iz, corner ? bedrock : 0);
                }
            }
        }
    }

    private static void setBlockSync(DimensionType dim, int x, int y, int z, int state) {
        WorldManager.setBlock(dim, x, y, z, state);
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.currentDim != dim) continue;
            p.sendPacket(p.ctx, PKT_BLOCK_UPDATE, pb -> {
                pb.writePosition(x, y, z);
                pb.writeVarInt(state);
            });
        }
    }

    /** 取某列地表高度(自上而下找第一个非空方块); 找不到返回 -1。 */
    public static int surfaceY(DimensionType dim, int x, int z) {
        for (int y = dim.minY + dim.height - 2; y > dim.minY; y--) {
            if (WorldManager.getBlockStateCached(dim, x, y, z) != 0) return y;
        }
        return -1;
    }

    /**
     * 【#197】按原版 {@code EndGatewayFeature}（`exs.a`）逐格重写折跃门外观。
     *
     * <p>原版在一个 3×5×3（dx,dz ∈ [-1,1]；dy ∈ [-2,2]）的盒子里按三条规则落块：
     * <pre>
     *   中心 (0,0,0)                 -> end_gateway（带 BE，ExitPortal 指向外岛）
     *   dy == 0 的其余 8 格           -> AIR（把门平面清空）
     *   dy == ±2 且 dx==dz==0         -> BEDROCK（上下各一根柱子）
     *   其余 (恰好 x/z 之一为 0)      -> BEDROCK（上下各一个"十字"帽）
     *   两个坐标都非 0（四角）        -> AIR
     * </pre>
     * 也就是"一个紫色门方块 + 上下两顶基岩十字帽"，**没有**地板、没有四角立柱。
     * 旧实现是 2×2×2 门 + 5×5 基岩地板 + 四角立柱 —— 那是自定义形状，实机"样式不对"。
     */
    private static void placeGateway(int x, int y, int z, int bedrock, int gateway) {
        placeGateway(x, y, z, bedrock, gateway,
            randomOuterExit(java.util.concurrent.ThreadLocalRandom.current()), false);
    }

    /**
     * 【#199】外岛返程门：同一套原版 `EndGatewayFeature` 几何，但 BE 的 `ExitPortal`
     * 指向**主岛祭坛台面**且 `ExactTeleport=1`（原版外岛返程门就是这么配的）。
     *
     * <p>旧实现用的是自定义"2×2×2 门 + 5×5 地板 + 四角立柱"（{@code placeEnterableGateway}），
     * 实机上外岛那扇门看起来和主岛环位门完全不是一个东西。
     */
    public static void placeReturnGateway(DimensionType dim, int x, int y, int z) {
        placeGateway(x, y, z, BlockStateHelper.getDefault("bedrock"),
            BlockStateHelper.getDefault("end_gateway"),
            new int[]{0, podiumY + 2, 0}, true);
    }

    private static void placeGateway(int x, int y, int z, int bedrock, int gateway,
                                     int[] exit, boolean exact) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    boolean sameX = dx == 0, sameY = dy == 0, sameZ = dz == 0;
                    boolean dy2 = Math.abs(dy) == 2;
                    int st;
                    if (sameX && sameY && sameZ) {
                        st = gateway;
                    } else if (sameY) {
                        st = 0;                                   // 门平面清空
                    } else if (dy2 && sameX && sameZ) {
                        st = bedrock;                             // 上下中柱
                    } else if ((!sameX && !sameZ) || dy2) {
                        st = 0;                                   // 四角 / 其余
                    } else {
                        st = bedrock;                             // 十字帽
                    }
                    WorldManager.setBlock(END, x + dx, y + dy, z + dz, st);
                    NetworkHandler.broadcastBlockChange(END, x + dx, y + dy, z + dz, st);
                }
            }
        }
        // 门方块的 BE：ExitPortal = 落点（环位门指向随机外岛，返程门指向主岛台面）
        writeGatewayBlockEntity(x, y, z, exit, exact);
    }

    /** 写 end_gateway 方块实体：`ExitPortal` 是落点（原版 `TheEndGatewayBlockEntity`）。 */
    private static void writeGatewayBlockEntity(int x, int y, int z, int[] exit, boolean exact) {
        if (exit == null) return;
        com.CharunCore.server.world.chunk.Chunk c =
            WorldManager.getChunkCached(END, x >> 4, z >> 4);
        if (c == null) return;
        c.putBlockEntityRaw(x & 15, y, z & 15, org.cloudburstmc.nbt.NbtMap.builder()
            .putString("id", "minecraft:end_gateway")
            .putInt("x", x).putInt("y", y).putInt("z", z)
            .putIntArray("ExitPortal", new int[]{exit[0], exit[1], exit[2]})
            .putByte("ExactTeleport", (byte) (exact ? 1 : 0))
            .build());
    }

    /**
     * 第 i 个散布 gateway 的世界坐标（环绕主岛的均匀环，半径 96）。
     * 供 EndDragonFight 生成与 NetworkHandler 定位使用。
     */
    public static int[] gatewayScatterPosition(int index) {
        // ★【#197】原版 `EndDragonFight.spawnNewGateway` 的坐标公式（逐字）：
        //   angle = 2 * (-π + (π/20) * idx)；x = floor(96cos) ; z = floor(96sin) ; y = **75**
        //   旧实现用 `idx*2π/20 + 0.35` 再 `round`，位置整体偏了，且 y 取地表（原版恒 75、悬空，
        //   靠末影珍珠/搭方块进入 —— 这就是"折跃门样子不对"的一半）。
        double ang = 2.0 * (-Math.PI + (Math.PI / SCATTER_GATEWAY_COUNT) * index);
        return new int[]{
                (int) Math.floor(Math.cos(ang) * 96.0),
                75,
                (int) Math.floor(Math.sin(ang) * 96.0)
        };
    }

    /** 主岛返程 gateway 的坐标。 */
    public static int[] gatewayReturnPosition() {
        return new int[]{RETURN_GATEWAY_X, returnGatewayY, RETURN_GATEWAY_Z};
    }

    // -- 随机出口坐标（供 NetworkHandler.teleportViaEndGateway 调用，取代硬编码） --

    private static int[] pickMainExit(Random r) {
        double ang = r.nextDouble() * Math.PI * 2.0;
        double rad = 24.0 + r.nextDouble() * 40.0; // 主岛内、避开祭坛中心的随机环
        int x = (int) Math.round(Math.cos(ang) * rad);
        int z = (int) Math.round(Math.sin(ang) * rad);
        return new int[]{x, getPodiumY() + 1, z};
    }

    private static int[] pickOuterExit(Random r) {
        // ★【#199】原版 `TheEndGatewayBlockEntity.findExitPosition`：以固定方向走到
        //   **1024 格**外，再回退/前进若干 chunk 找"虚空↔陆地"的交界，落在外岛边缘。
        //   旧实现取 96..1000 的随机半径 —— 那一圈在主岛与外岛之间的**空海**里，
        //   绝大多数落点根本没有陆地（实机「折跃门把我干进虚空」的直接原因）。
        double ang = r.nextDouble() * Math.PI * 2.0;
        double rad = 1024.0 + r.nextDouble() * 64.0;
        int x = (int) Math.floor(Math.cos(ang) * rad);
        int z = (int) Math.floor(Math.sin(ang) * rad);
        return new int[]{x, 75, z};
    }

    /** 外岛 gateway → 主岛的随机出口坐标 {x,y,z}。 */
    public static int[] randomGatewayExit(RandomSource random) {
        return pickMainExit(new Random(random.nextLong()));
    }

    /** 外岛 gateway → 主岛的随机出口坐标 {x,y,z}（java.util.Random 重载）。 */
    public static int[] randomGatewayExit(Random random) {
        return pickMainExit(random);
    }

    /** 主岛返程 gateway → 外岛的随机出口坐标 {x,y,z}。 */
    public static int[] randomOuterExit(RandomSource random) {
        return pickOuterExit(new Random(random.nextLong()));
    }

    /** 主岛返程 gateway → 外岛的随机出口坐标 {x,y,z}（java.util.Random 重载）。 */
    public static int[] randomOuterExit(Random random) {
        return pickOuterExit(random);
    }

    private static void setAndSync(int x, int y, int z, int state) {
        WorldManager.setBlock(END, x, y, z, state);
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.currentDim != END) continue;
            p.sendPacket(p.ctx, PKT_BLOCK_UPDATE, pb -> {
                pb.writePosition(x, y, z);
                pb.writeVarInt(state);
            });
        }
    }

    // =====================================================================
    // B5: 四水晶重生
    // =====================================================================

    /**
     * 玩家在祭坛四边立柱顶端放置末地水晶时由 NetworkHandler 调用。
     * 当 dragon 已被击败且四根立柱顶端都放有水晶时触发重生。
     */
    public static void onEndCrystalPlaced(int blockX, int blockY, int blockZ) {
        if (!dragonKilled) return;
        int py = getPodiumY() + (Boolean.getBoolean("charun.legacyEndPillarRespawn") ? 4 : 1);
        boolean isPillar = (blockY == py) && (
                (blockX == 3 && blockZ == 0) || (blockX == -3 && blockZ == 0) ||
                (blockX == 0 && blockZ == 3) || (blockX == 0 && blockZ == -3));
        if (!isPillar) return;
        placedRespawnCrystals.add(packXZ(blockX, blockZ));
        if (placedRespawnCrystals.size() >= 4) {
            respawnDragon();
        }
    }

    /** 水晶被移除时清理追踪（防止误判）。 */
    public static void onEndCrystalRemoved(int blockX, int blockZ) {
        placedRespawnCrystals.remove(packXZ(blockX, blockZ));
    }

    /**
     * 不依赖 NetworkHandler 的自检：扫描四根立柱顶端附近是否存在 EndCrystalEntity，
     * 集齐四个即重生（可被 NH 的 onEndCrystalPlaced 加速触发）。
     */
    private static void checkRespawn() {
        if (!dragonKilled) return;
        if (++respawnCheckTimer < 20) return;
        respawnCheckTimer = 0;

        int py = getPodiumY() + (Boolean.getBoolean("charun.legacyEndPillarRespawn") ? 4 : 1);
        int found = 0;
        Collection<Entity> all = EntityManager.getAllEntities();
        for (int[] p : RESPAWN_PILLARS) {
            double cx = p[0] + 0.5, cz = p[1] + 0.5;
            for (Entity e : all) {
                if (!(e instanceof EndCrystalEntity) || e.deathTime > 0) continue;
                if (Math.abs(e.x - cx) < 1.5 && Math.abs(e.z - cz) < 1.5 && Math.abs(e.y - py) < 2.0) {
                    found++;
                    break;
                }
            }
        }
        if (found >= 4) respawnDragon();
    }

    private static void respawnDragon() {
        synchronized (LOCK) {
            if (!dragonKilled) return;
            removeExitPortal();
            placedRespawnCrystals.clear();
            crystalIds.clear();
            dragonKilled = false;
            portalOpen = false;
            buildSpikes();   // 重新生成尖刺水晶，使战斗可重复
            spawnDragon();
            saveState();
            System.out.println("[末地] 四水晶重生末影龙!");
        }
        broadcastSystem("末影龙被四水晶重新召唤!", "light_purple");
    }

    /**
     * 原版 DragonRespawn.generateRespawnStructure: 龙被击败后在出口祭坛四边立 4 根柱子,
     * 柱顶可放末地水晶, 集齐 4 颗即重生龙。
     * 曾完全没有建柱 -> checkRespawn / onEndCrystalPlaced 要求的 (±3,0)/(0,±3) @podiumY+4
     * 处根本没有可站/可放的方块, "四水晶重生末影龙"在任何情况下都无法触发。
     */
    private static void buildRespawnPillars() {
        int bedrock = BlockStateHelper.getDefault("bedrock");
        int obsidian = BlockStateHelper.getDefault("obsidian");
        if (obsidian <= 0) return;
        java.util.Random r = new java.util.Random(Main.worldAge * 31L ^ podiumY);
        int topY = podiumY + 3;  // 玩家把水晶放在 topY+1 == podiumY+4, 与检测条件一致
        for (int[] p : RESPAWN_PILLARS) {
            int height = 4 + r.nextInt(4);   // 原版柱高随机 4..7
            setAndSync(p[0], topY, p[1], obsidian);
            for (int i = 1; i < height; i++) {
                setAndSync(p[0], topY - i, p[1], bedrock);
            }
            setAndSync(p[0], topY + 1, p[1], 0);  // 柱顶留空, 否则放不进水晶
        }
    }

    private static void removeRespawnPillars() {
        for (int[] p : RESPAWN_PILLARS) {
            for (int dy = -8; dy <= 1; dy++) {
                setAndSync(p[0], podiumY + 3 + dy, p[1], 0);
            }
        }
    }

    private static void removeExitPortal() {
        int egg = BlockStateHelper.getDefault("dragon_egg");
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist <= 2.6) setAndSync(dx, podiumY, dz, 0);
            }
        }
        setAndSync(0, podiumY + 1, 0, 0); // 龙蛋
        removeRespawnPillars();
        // 移除返程 gateway 及其地板/角柱外壳(新几何为 2x2x2 门 + 5x5 地板 + 四角柱)
        for (int dx = -1; dx <= 2; dx++) {
            for (int dz = -1; dz <= 2; dz++) {
                for (int dy = -1; dy <= 2; dy++) {
                    setAndSync(RETURN_GATEWAY_X + dx, returnGatewayY + dy,
                        RETURN_GATEWAY_Z + dz, 0);
                }
            }
        }
    }

    private static long packXZ(int x, int z) {
        return ((long) x & 0xFFFFFFFFL) | (((long) z & 0xFFFFFFFFL) << 32);
    }

    // =====================================================================
    // BOSS BAR
    // =====================================================================

    public static void tick() {
        EnderDragonEntity d = dragon;
        if (d != null && (d.deathTime > 0 || EntityManager.getEntity(d.id) == null)) {
            if (!dragonKilled) {
                dragon = null;
            }
        }

        checkRespawn();
        // 【#197】待建的折跃门环位：区块一就绪就落块（每刻一次，直到成功）
        tryPlacePendingGateway();

        d = dragon;
        boolean alive = d != null && !dragonKilled && d.deathTime == 0;

        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null) continue;
            boolean shouldSee = alive && p.currentDim == END;
            boolean seeing = barViewers.contains(p);
            if (shouldSee && !seeing) {
                barViewers.add(p);
                sendBossAdd(p, d);
            } else if (!shouldSee && seeing) {
                barViewers.remove(p);
                sendBossRemove(p);
            }
        }

        if (!alive) return;

        float progress = Math.max(0.0f, Math.min(1.0f, d.health / d.maxHealth));
        if (Math.abs(progress - lastProgress) < 0.001f) return;
        lastProgress = progress;
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || !barViewers.contains(p)) continue;
            p.sendPacket(p.ctx, PKT_BOSS_EVENT, pb -> {
                pb.writeUUID(BOSS_BAR_ID);
                pb.writeVarInt(2);
                pb.writeFloat(progress);
            });
        }
    }

    private static void sendBossAdd(NetworkHandler p, EnderDragonEntity d) {
        float progress = Math.max(0.0f, Math.min(1.0f, d.health / d.maxHealth));
        // ★【#10 修复】Boss 名称走 `translate`（原版 `entity.minecraft.ender_dragon`），
        //   由客户端按语言渲染（中文"末影龙" / 英文"Ender Dragon"），而不是硬编码中文。
        org.cloudburstmc.nbt.NbtMap name = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("translate", "entity.minecraft.ender_dragon")
                .putString("color", "light_purple")
                .build();
        p.sendPacket(p.ctx, PKT_BOSS_EVENT, pb -> {
            pb.writeUUID(BOSS_BAR_ID);
            pb.writeVarInt(0);
            pb.writeAnonymousNbt(name);
            pb.writeFloat(progress);
            pb.writeVarInt(5);    // BarColor: 0粉1蓝2红3绿4黄5紫 —— 原版龙条为紫色(曾写 0=粉色)
            pb.writeVarInt(2);    // BarStyle: 0进度 1六段 2十段 3十二段 4二十段 —— 原版 NOTCHED_10(曾写 0=无刻度)
            pb.writeByte(0x03);   // flags: 0x01 压暗天空 + 0x02 播放 Boss 音乐(曾写 0x04=造雾)
        });
    }

    private static void sendBossRemove(NetworkHandler p) {
        p.sendPacket(p.ctx, PKT_BOSS_EVENT, pb -> {
            pb.writeUUID(BOSS_BAR_ID);
            pb.writeVarInt(1);
        });
    }

    private static void removeBossBarForAll() {
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null) continue;
            if (!barViewers.remove(p)) continue;
            sendBossRemove(p);
        }
        barViewers.clear();
    }

    public static void onPlayerDisconnect(NetworkHandler p) {
        barViewers.remove(p);
    }

    // =====================================================================
    // END POEM / CREDITS (B12, best-effort)
    // =====================================================================

    private static void sendEndPoem(NetworkHandler p) {
        org.cloudburstmc.nbt.NbtMap title = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("text", "自由的末路")
                .putString("color", "light_purple")
                .build();
        org.cloudburstmc.nbt.NbtMap sub = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("text", "末影龙已被击败")
                .putString("color", "gray")
                .build();

        p.sendPacket(p.ctx, PKT_TITLE_ANIM, pb -> {
            pb.writeInt(10);
            pb.writeInt(80);
            pb.writeInt(20);
        });
        p.sendPacket(p.ctx, PKT_SET_TITLE, pb -> pb.writeAnonymousNbt(title));
        p.sendPacket(p.ctx, PKT_SET_SUBTITLE, pb -> pb.writeAnonymousNbt(sub));

        String[] poem = {
                "我看到了那个玩家。",
                "它在读我们的思想, 就像在读文字一样。",
                "那正是我们所构筑的, 一个可以被阅读的世界。",
                "它已经赢了。踏入传送门, 回到属于它的世界吧。"
        };
        for (String line : poem) {
            sendSystem(p, line, "gray");
        }
    }

    /**
     * B12 (best-effort): 触发末地结局。原版在玩家走入出口传送门后展示 credits 画面并授予
     * minecraft:the_end。本服无 advancement 下发系统，故以"传送回主世界"近似 credits 结果，
     * 并提示 the_end 成就。由 NetworkHandler 在玩家踏入出口传送门且 dragonKilled 时调用。
     */
    /** 原版: 走进末地出口传送门会重播终末 Credits(诗), 然后把玩家送回主世界。 */
    public static void triggerEndCredits(NetworkHandler p) {
        if (p == null || p.ctx == null) return;
        sendEndPoem(p);
        p.teleportToDimension(p.ctx, DimensionType.OVERWORLD);
    }

    private static void sendSystem(NetworkHandler p, String text, String color) {
        org.cloudburstmc.nbt.NbtMap comp = org.cloudburstmc.nbt.NbtMap.builder()
                .putString("text", text)
                .putString("color", color)
                .build();
        p.sendPacket(p.ctx, PKT_SYSTEM_CHAT, pb -> {
            pb.writeAnonymousNbt(comp);
            pb.writeBoolean(false);
        });
    }

    private static void broadcastSystem(String text, String color) {
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null) continue;
            sendSystem(p, text, color);
        }
    }
}
