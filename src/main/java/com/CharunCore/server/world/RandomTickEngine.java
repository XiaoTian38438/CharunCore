package com.CharunCore.server.world;

import com.CharunCore.server.Main;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.ItemEntity;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.SimpleTreeFeature;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.feature.ChorusTreeFeature;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/**
 * 随机刻引擎：作物生长 / 甘蔗仙人掌长高 / 耕地 moisture / 树叶自然凋零 / 藤蔓蔓延 / 树苗长树。
 * 仅对在线玩家附近已加载区块生效；随机刻范围对齐原版（玩家周围 ±8 区块 / 128 格半径）。
 */
public final class RandomTickEngine {

    private static final Random RND = new Random();

    // 作物 → 最大 age（与原版一致）
    private static final Map<String, Integer> CROP_MAX_AGE = Map.of(
        "wheat", 7, "carrots", 7, "potatoes", 7, "beetroots", 3,
        "nether_wart", 3, "cocoa", 2, "melon_stem", 7, "pumpkin_stem", 7
    );

    private RandomTickEngine() {}

    public static void tick() {
        for (NetworkHandler player : NetworkHandler.players.values()) {
            if (player.ctx == null || !player.ctx.channel().isActive()) continue;
            if (player.isDead) continue;
            int px = (int) Math.floor(player.x);
            int py = (int) Math.floor(player.y);
            int pz = (int) Math.floor(player.z);
            int pcx = px >> 4;
            int pcz = pz >> 4;
            DimensionType dim = player.currentDim;

            // 玩家周围 17x17 区块（±8 ≈ 128 格半径，对齐原版随机刻范围）。
            // 【生电 F8】密度必须按原版: 每个 16³ 子区块 3 次, 而不是每个区块列 3 次。
            // 曾按整列取随机 Y -> 密度只有原版的 1/24, 作物/树苗/火蔓延/冰雪融化/地狱门刷
            // 猪灵全部慢 24 倍(农场主最直观的感受就是"作物不长")。
            // 空子区块直接跳过(等价原版的 isRandomlyTicking 快速路径)。
            for (int dx = -8; dx <= 8; dx++) {
                for (int dz = -8; dz <= 8; dz++) {
                    int cx = pcx + dx;
                    int cz = pcz + dz;
                    long ckey = ((long) cx << 32) | (cz & 0xFFFFFFFFL);
                    if (!WorldManager.isChunkCached(dim, ckey)) continue;
                    randomTickChunk(dim, cx, cz, 3);
                }
            }
        }
        tickForceLoadedChunks();
    }

    /**
     * /forceload 常驻区块的随机刻(不依赖玩家在不在附近)。
     * 没有这一步, 强制加载只让区块留在内存而不推进生长, 作物农场/腐化类机器离开后照样停。
     * Y 取整列随机(原版即为区块内随机方块), 而不是围绕某个玩家高度。
     */
    private static void tickForceLoadedChunks() {
        for (DimensionType dim : DimensionType.values()) {
            for (long[] c : WorldManager.forceLoadedList(dim)) {
                int cx = (int) c[0], cz = (int) c[1];
                long ckey = ((long) cx << 32) | (cz & 0xFFFFFFFFL);
                if (!WorldManager.isChunkCached(dim, ckey)) continue;
                randomTickChunk(dim, cx, cz, 3);
            }
        }
    }

    private static volatile boolean[] INTEREST_STATES = null;
    private static final boolean LEGACY_RANDOM_TICK_SCAN =
        Boolean.getBoolean("charun.legacyRandomTickScan");

    private static boolean[] interestTable() {
        boolean[] t = INTEREST_STATES;
        if (t != null) return t;
        // Wait until BlockStateHelper tables are initialized (non-null state 1)
        if (BlockStateHelper.getByState(1) == null) return null;
        boolean[] tbl = new boolean[32768];
        for (int id = 1; id < tbl.length; id++) {
            BlockStateHelper.BlockData bd = BlockStateHelper.getByState(id);
            if (bd == null) continue;
            String name = bd.name;
            boolean interested = BlockStateHelper.isFallingBlock(id)
                || "nether_portal".equals(name)
                || "cauldron".equals(name) || "water_cauldron".equals(name) || "powder_snow_cauldron".equals(name)
                || "pointed_dripstone".equals(name)
                || "farmland".equals(name)
                || name.endsWith("_sapling")
                || "vine".equals(name)
                || CROP_MAX_AGE.containsKey(name)
                || "cactus".equals(name) || "sugar_cane".equals(name) || "bamboo".equals(name)
                || "chorus_flower".equals(name)
                || name.endsWith("_leaves");
            tbl[id] = interested;
        }
        INTEREST_STATES = tbl;
        return tbl;
    }

    /**
     * 按原版 ServerLevel.tickChunk 的密度做随机刻: 每个非空 16³ 子区块 randomTickSpeed(3) 次。
     * 空子区块(nonAirCount==0)直接跳过。
     */
    private static void randomTickChunk(DimensionType dim, int cx, int cz, int speed) {
        com.CharunCore.server.world.chunk.Chunk ch = WorldManager.getChunkCached(dim, cx, cz);
        if (ch == null) return;
        var secs = ch.getSections();
        int n = Math.min(secs.length, ch.getSectionCount());
        int baseX = cx << 4, baseZ = cz << 4;
        boolean[] interest = LEGACY_RANDOM_TICK_SCAN ? null : interestTable();
        for (int si = 0; si < n; si++) {
            var sec = secs[si];
            if (sec == null || sec.getNonAirCount() == 0) continue;
            int[] blocks = sec.getBlocks();
            int baseY = dim.minY + (si << 4);
            for (int k = 0; k < speed; k++) {
                int lx = RND.nextInt(16), ly = RND.nextInt(16), lz = RND.nextInt(16);
                if (!LEGACY_RANDOM_TICK_SCAN) {
                    int st = blocks[(ly << 8) | (lz << 4) | lx];
                    if (st == 0) continue;
                    if (interest != null && st < interest.length && !interest[st]) continue;
                }
                randomTick(dim, baseX + lx, baseY + ly, baseZ + lz);
            }
        }
    }

    /**
     * 地狱门刷僵尸猪灵(原版 {@code NetherPortalBlock.randomTick})。
     * 只在下界维度生效(原版 EnvironmentAttributes.NETHER_PORTAL_SPAWNS_PIGLINS 仅下界为 true)。
     */
    public static void tickNetherPortal(DimensionType dim, int x, int y, int z) {
        if (dim != DimensionType.THE_NETHER) return;
        if (com.CharunCore.server.Main.difficulty <= 0) return;          // 和平不刷
        if (RND.nextInt(2000) >= com.CharunCore.server.Main.difficulty) return;
        if (!playerWithin(dim, x, z, 128.0)) return;

        // 从当前传送门方块向下走到第一个非传送门方块
        int gy = y;
        int guard = 0;
        while (gy > dim.minY && guard++ < 64) {
            int s = WorldManager.getBlockStateCached(dim, x, gy, z);
            if (!"nether_portal".equals(BlockStateHelper.getName(s))) break;
            gy--;
        }
        // gy = 第一个非传送门方块; 原版在此处 isSolidSpawn(下方为实心) 则刷在 gy+1
        int below = WorldManager.getBlockStateCached(dim, x, gy - 1, z);
        if (!BlockStateHelper.isSolidOpaque(below)) return;
        int spawnState = WorldManager.getBlockStateCached(dim, x, gy + 1, z);
        String sn = BlockStateHelper.getName(spawnState);
        if (spawnState != 0 && !"air".equals(sn) && !"cave_air".equals(sn)
                && !"nether_portal".equals(sn)) return;

        com.CharunCore.server.world.entity.MobEntity pig =
            new com.CharunCore.server.world.entity.MobEntity(
                com.CharunCore.server.world.entity.EntityManager.allocateId(),
                "zombified_piglin", x + 0.5, gy + 1, z + 0.5);
        pig.dim = dim;
        pig.countsHostile = true;
        com.CharunCore.server.world.entity.EntityManager.addEntity(pig);
    }

    /** 同维度 128 格内是否有玩家(原版 anyPlayerCloseEnoughForSpawning)。 */
    private static boolean playerWithin(DimensionType dim, int x, int z, double r) {
        double r2 = r * r;
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.currentDim != dim || p.isDead) continue;
            double dx = p.x - x, dz = p.z - z;
            if (dx * dx + dz * dz <= r2) return true;
        }
        return false;
    }

    private static void randomTick(DimensionType dim, int x, int y, int z) {
        int state = WorldManager.getBlockState(dim, x, y, z);
        if (state == 0) return;
        String name = BlockStateHelper.getName(state);

        // 【生电 F9】地狱门刷僵尸猪灵 —— 刷金塔的全部依据。
        // 原版 NetherPortalBlock.randomTick:
        //   isSpawningMonsters && NETHER_PORTAL_SPAWNS_PIGLINS(仅下界维度)
        //   && nextInt(2000) < 难度等级 && 128 格内有玩家
        //   -> 从该传送门方块向下走到第一个非传送门方块, 该处为合法生成地面时在其上方刷一只。
        // 此前完全没有这条路径 -> 刷金塔刷不出任何东西, 金锭/金粒/经验来源全断。
        if (name.equals("nether_portal")) {
            tickNetherPortal(dim, x, y, z);
            return;
        }
        // 炼药锅: 露天接雨水/粉雪
        if (name.equals("cauldron") || name.equals("water_cauldron")
                || name.equals("powder_snow_cauldron")) {
            tickCauldronRain(dim, x, y, z, state, name);
            return;
        }
        // 滴水石: 上方水源/岩浆源 + 正下方炼药锅 → 滴满(无限岩浆/水收集机)
        if (name.equals("pointed_dripstone")) {
            tickDripstone(dim, x, y, z, state);
            return;
        }
        // 耕地：moisture 灌溉 / 干涸退化
        if (name.equals("farmland")) {
            tickFarmland(dim, x, y, z, state);
            return;
        }
        // 树苗：随机刻长成树
        if (name.endsWith("_sapling")) {
            tickSapling(dim, x, y, z, name);
            return;
        }
        // 藤蔓：随机刻蔓延
        if (name.equals("vine")) {
            tickVine(dim, x, y, z, state);
            return;
        }

        Integer maxAge = CROP_MAX_AGE.get(name);
        if (maxAge != null) {
            if (name.equals("melon_stem") || name.equals("pumpkin_stem")) {
                tickStem(dim, x, y, z, state, name, maxAge);
            } else {
                tickCrop(dim, x, y, z, state, name, maxAge);
            }
            return;
        }
        if (name.equals("cactus") || name.equals("sugar_cane") || name.equals("bamboo")) {
            tickUpwardPlant(dim, x, y, z, name);
            return;
        }
        // 紫颂花：随机刻长成紫颂树（chorus 可再生的唯一途径）
        if (name.equals("chorus_flower")) {
            tickChorusFlower(dim, x, y, z, state);
            return;
        }
        if (name.endsWith("_leaves")) {
            tickLeavesDecay(dim, x, y, z, name);
        }
        // 沙子 / 砂砾 / 混凝土粉末 重力：下方为空气/可替换方块时坠落
        if (isFallingBlock(name)) {
            tickGravityBlock(dim, x, y, z, state, name);
        }
        // 注: 火的 age/蔓延/熄灭已由 FluidEngine 的计划刻驱动(原版每 ~30 刻一次),
        // 不再走随机刻(随机刻约每 68 秒才选中一次 → 老化极慢/几乎不蔓延, 见 #43/#47)。
    }

    // ===== 光照（近似原版 getRawBrightness = max(天空光 - 昼夜暗化, 方块光)）=====
    // 天空部分仍是按昼夜时间的近似(正午≈15, 午夜≈0, 头顶 64 格内有实心遮挡则 0);
    // 但必须再与 LightEngine 的方块光取 max —— 曾完全忽略方块光,
    // 导致火把照明的室内/地下农场永远不生长。
    private static int getRawBrightness(DimensionType dim, int x, int y, int z) {
        int block = com.CharunCore.server.world.light.LightEngine.blockLight(dim, x, y, z);
        int top = dim.minY + dim.height - 1;
        int sy = y + 1;
        int scanned = 0;
        while (sy <= top) {
            int b = WorldManager.getBlockState(dim, x, sy, z);
            if (b != 0 && BlockStateHelper.isSolidOpaque(b)) {
                return block; // 被遮挡，无天空光，只看方块光
            }
            sy++;
            if (++scanned > 64) break; // 64 格内无遮挡即视为露天（农田不会在 64 格顶盖下）
        }
        long t = Main.dayTime % 24000L;
        double angle = (t / 24000.0) * 2.0 * Math.PI;
        double elevation = Math.sin(angle); // 正午 +1，午夜 ~0，傍晚 -1
        int sky = (int) Math.round((elevation + 1.0) / 2.0 * 15.0);
        if (sky < 0) sky = 0;
        if (sky > 15) sky = 15;
        return Math.max(sky, block);
    }

    private static void setBlockAndBroadcast(DimensionType dim, int x, int y, int z, int state) {
        WorldManager.setBlock(dim, x, y, z, state);
        NetworkHandler.broadcastBlockChange(dim, x, y, z, state);
    }

    private static void growAge(DimensionType dim, int x, int y, int z, int state, int newAge) {
        int ns = BlockStateHelper.withProp(state, "age", Integer.toString(newAge));
        if (ns == state) return;
        var growEvt = com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                new com.CharunCore.server.plugin.event.events.BlockGrowEvent(x, y, z, ns));
        if (growEvt.isCancelled()) return;
        setBlockAndBroadcast(dim, x, y, z, growEvt.getNewStateId());
    }

    // ===== B1：作物生长（光照 / 耕地 / moisture 概率）=====
    private static void tickCrop(DimensionType dim, int x, int y, int z,
                                 int state, String name, int maxAge) {
        String ageStr = BlockStateHelper.getProp(state, "age");
        if (ageStr == null) return;
        int age = Integer.parseInt(ageStr);
        if (age >= maxAge) return;

        // 地狱疣：长在灵魂沙上，无需光照/耕地。原版每随机刻 1/3 概率生长
        if (name.equals("nether_wart")) {
            if (!BlockStateHelper.getName(WorldManager.getBlockState(dim, x, y - 1, z)).equals("soul_sand")) return;
            if (RND.nextInt(3) != 0) return;
            growAge(dim, x, y, z, state, age + 1);
            return;
        }
        // 可可果：贴在原木侧面（同一高度水平相邻），无需光照/耕地。原版每随机刻 1/5 概率生长
        if (name.equals("cocoa")) {
            boolean supported = false;
            int[][] sdirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] sd : sdirs) {
                if (BlockStateHelper.getName(WorldManager.getBlockState(dim, x + sd[0], y, z + sd[1])).contains("_log")) {
                    supported = true;
                    break;
                }
            }
            if (!supported) return;
            if (RND.nextInt(5) != 0) return;
            growAge(dim, x, y, z, state, age + 1);
            return;
        }

        // 普通作物：必须种在耕地 + 需要光照，按耕地 moisture 调生长概率
        int below = WorldManager.getBlockState(dim, x, y - 1, z);
        String belowName = BlockStateHelper.getName(below);
        if (!belowName.equals("farmland")) {
            // 不在耕地上：原版会弹落作物
            popOffCrop(dim, x, y, z, state, name);
            return;
        }
        if (getRawBrightness(dim, x, y, z) < 9) return; // 夜间/室内不生长

        // 生长速度系数 f（对齐原版 CropBlock.getGrowthSpeed：干地 1.0，湿润 3.0，邻格再加成）
        int moisture = 0;
        String mStr = BlockStateHelper.getProp(below, "moisture");
        if (mStr != null) moisture = Integer.parseInt(mStr);
        float f = (moisture > 0) ? 3.0f : 1.0f;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : dirs) {
            String nn = BlockStateHelper.getName(WorldManager.getBlockState(dim, x + d[0], y, z + d[1]));
            if ("farmland".equals(nn)) f += 0.75f;
            else if (CROP_MAX_AGE.containsKey(nn) || nn.endsWith("_stem")) f += 1.0f;
        }
        int chance = (int) (25.0f / f) + 1; // 干地≈1/26，湿润≈1/9
        if (RND.nextInt(chance) != 0) return;
        growAge(dim, x, y, z, state, age + 1);
    }

    // 作物不在耕地上：弹落（置空气并掉落对应种子/物品，best-effort）
    private static void popOffCrop(DimensionType dim, int x, int y, int z, int state, String name) {
        setBlockAndBroadcast(dim, x, y, z, 0);
        dropItem(dim, x, y, z, cropDropItem(name), 1);
    }

    private static String cropDropItem(String name) {
        return switch (name) {
            case "wheat" -> "wheat_seeds";
            case "beetroots" -> "beetroot_seeds";
            case "carrots" -> "carrot";
            case "potatoes" -> "potato";
            case "nether_wart" -> "nether_wart";
            case "cocoa" -> "cocoa_beans";
            default -> name;
        };
    }

    // ===== B4：瓜类藤（西瓜/南瓜）成熟后生成果实 =====
    private static void tickStem(DimensionType dim, int x, int y, int z,
                                 int state, String name, int maxAge) {
        int below = WorldManager.getBlockState(dim, x, y - 1, z);
        if (!BlockStateHelper.getName(below).equals("farmland")) return; // 藤必须长在耕地
        if (getRawBrightness(dim, x, y, z) < 9) return;

        String ageStr = BlockStateHelper.getProp(state, "age");
        if (ageStr == null) return;
        int age = Integer.parseInt(ageStr);
        if (age < maxAge) {
            int moisture = 0;
            String mStr = BlockStateHelper.getProp(below, "moisture");
            if (mStr != null) moisture = Integer.parseInt(mStr);
            float f = (moisture > 0) ? 3.0f : 1.0f;
            int chance = (int) (25.0f / f) + 1;
            if (RND.nextInt(chance) != 0) return;
            growAge(dim, x, y, z, state, age + 1);
            return;
        }

        // 已成熟：尝试在相邻空格生成果实（对齐原版 StemBlock）
        boolean isMelon = name.startsWith("melon");
        String fruitName = isMelon ? "melon" : "pumpkin";
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        // 随机排列方向，寻找首个合法位置
        int start = RND.nextInt(4);
        if (RND.nextInt(3) != 0) return; // 控制结果频率
        for (int i = 0; i < 4; i++) {
            int[] d = dirs[(start + i) & 3];
            int tx = x + d[0], tz = z + d[1], ty = y;
            if (WorldManager.getBlockState(dim, tx, ty, tz) != 0) continue;
            String ground = BlockStateHelper.getName(WorldManager.getBlockState(dim, tx, ty - 1, tz));
            if (!ground.equals("dirt") && !ground.equals("grass_block") && !ground.equals("farmland")
                    && !ground.equals("mud")) continue;
            // 相邻已有同类型果实则跳过（避免堆叠）
            boolean occupied = false;
            for (int[] d2 : dirs) {
                String an = BlockStateHelper.getName(WorldManager.getBlockState(dim, x + d2[0], y, z + d2[1]));
                if (an.equals(fruitName)) { occupied = true; break; }
            }
            if (occupied) continue;
            int fruit = BlockStateHelper.getDefault(fruitName);
            if (fruit != 0) {
                setBlockAndBroadcast(dim, tx, ty, tz, fruit);
                return;
            }
        }
    }

    // ===== B3：甘蔗 / 仙人掌 / 竹子（邻接约束 + AGE 0..15 累加）=====
    private static void tickUpwardPlant(DimensionType dim, int x, int y, int z, String name) {
        int above = WorldManager.getBlockState(dim, x, y + 1, z);
        if (above != 0) return; // 顶部非空气，停止生长

        // 找到当前植株顶端
        int topY = y;
        while (name.equals(BlockStateHelper.getName(WorldManager.getBlockState(dim, x, topY + 1, z)))) topY++;
        if (topY != y) return; // 只对顶端施加生长

        // 统计高度与基底
        int height = 1;
        int by = y - 1;
        while (name.equals(BlockStateHelper.getName(WorldManager.getBlockState(dim, x, by, z)))) { height++; by--; }
        int baseY = by + 1;

        String baseGround = BlockStateHelper.getName(WorldManager.getBlockState(dim, x, baseY - 1, z));

        if (name.equals("sugar_cane")) {
            // 基底须为泥土/草/沙，且基底水平邻居含水
            if (!(baseGround.equals("dirt") || baseGround.equals("grass_block") || baseGround.equals("sand")
                    || baseGround.equals("red_sand") || baseGround.equals("mud") || baseGround.equals("moss_block"))) return;
            if (!isWaterAdjacent(dim, x, baseY, z)) return;
        } else if (name.equals("cactus")) {
            // 基底为仙人掌或沙；4 个水平邻居均不可实心/不可为岩浆
            if (!(baseGround.equals("cactus") || baseGround.equals("sand") || baseGround.equals("red_sand"))) return;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] d : dirs) {
                int nb = WorldManager.getBlockState(dim, x + d[0], y, z + d[1]);
                String nn = BlockStateHelper.getName(nb);
                if (nn.contains("lava")) return;
                if (BlockStateHelper.isSolidOpaque(nb) && !nn.equals("cactus")) return;
            }
        } else { // bamboo
            if (!(baseGround.equals("bamboo") || baseGround.equals("dirt") || baseGround.equals("grass_block")
                    || baseGround.equals("sand") || baseGround.equals("red_sand") || baseGround.equals("mud")
                    || baseGround.equals("podzol") || baseGround.equals("mycelium") || baseGround.equals("moss_block"))) return;
        }

        // 高度上限: 甘蔗 3 格、仙人掌 3 格、竹子 12-16 格(原版); 竹子取 12
        int maxHeight = name.equals("bamboo") ? 12 : 3;
        if (height >= maxHeight) return;

        // AGE 0..15 累加：满 15 才真正长出一节（对齐原版速率）。age 保存在顶端方块上。
        int topState = WorldManager.getBlockState(dim, x, topY, z);
        String ageStr = BlockStateHelper.getProp(topState, "age");
        if (ageStr == null) {
            // 无 age 属性（如竹子的某些状态）：回退为旧的直接生长行为
            if (RND.nextInt(3) != 0) return;
            int ns = BlockStateHelper.getDefault(name);
            var growEvt = com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                    new com.CharunCore.server.plugin.event.events.BlockGrowEvent(x, topY + 1, z, ns));
            if (!growEvt.isCancelled()) setBlockAndBroadcast(dim, x, topY + 1, z, growEvt.getNewStateId());
            return;
        }
        int age = Integer.parseInt(ageStr);
        if (age >= 15) {
            int ns = BlockStateHelper.getDefault(name); // 新一节，age 归 0
            var growEvt = com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                    new com.CharunCore.server.plugin.event.events.BlockGrowEvent(x, topY + 1, z, ns));
            if (!growEvt.isCancelled()) setBlockAndBroadcast(dim, x, topY + 1, z, growEvt.getNewStateId());
        } else {
            int ns = BlockStateHelper.withProp(topState, "age", Integer.toString(age + 1));
            var growEvt = com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                    new com.CharunCore.server.plugin.event.events.BlockGrowEvent(x, topY, z, ns));
            if (!growEvt.isCancelled()) setBlockAndBroadcast(dim, x, topY, z, growEvt.getNewStateId());
        }
    }

    // ===== B2：耕地 moisture 灌溉 / 干涸退化（best-effort，在耕地方块随机刻实现）=====
    private static void tickFarmland(DimensionType dim, int x, int y, int z, int state) {
        int moisture = 0;
        String mStr = BlockStateHelper.getProp(state, "moisture");
        if (mStr != null) moisture = Integer.parseInt(mStr);

        boolean nearWater = isNearWater(dim, x, y, z);
        boolean raining = isRaining(dim);
        int m = moisture;
        if (nearWater || raining) {
            m = 7;
        } else if (m > 0) {
            m -= 1;
        }

        if (m != moisture) {
            int ns = BlockStateHelper.withProp(state, "moisture", Integer.toString(m));
            setBlockAndBroadcast(dim, x, y, z, ns);
        }

        // moisture==0 且上方无作物维持 → 退化回泥土
        if (m == 0) {
            String an = BlockStateHelper.getName(WorldManager.getBlockState(dim, x, y + 1, z));
            boolean hasCrop = an != null && (CROP_MAX_AGE.containsKey(an) || an.endsWith("_stem")
                    || an.endsWith("_sapling") || an.equals("bamboo") || an.equals("sugar_cane")
                    || an.equals("cactus") || an.equals("nether_wart") || an.equals("cocoa")
                    || an.equals("melon") || an.equals("pumpkin"));
            if (!hasCrop) {
                int dirt = BlockStateHelper.getDefault("dirt");
                if (dirt != 0) setBlockAndBroadcast(dim, x, y, z, dirt);
            }
        }
    }

    // ===== B5：树苗长成树（复用 SimpleTreeFeature，best-effort）=====
    private static void tickSapling(DimensionType dim, int x, int y, int z, String name) {
        if (getRawBrightness(dim, x, y, z) < 9) return; // 需要光照
        String gn = BlockStateHelper.getName(WorldManager.getBlockState(dim, x, y - 1, z));
        if (!(gn.equals("dirt") || gn.equals("grass_block") || gn.equals("farmland") || gn.equals("podzol")
                || gn.equals("mycelium") || gn.equals("mud") || gn.equals("moss_block") || gn.equals("coarse_dirt"))) return;

        // 树干通道需畅通（避免树苗被遮挡时长树失败）
        for (int dy = 1; dy <= 12; dy++) {
            int b = WorldManager.getBlockState(dim, x, y + dy, z);
            if (b != 0 && BlockStateHelper.isSolidOpaque(b)) return;
        }

        if (RND.nextInt(7) != 0) return; // 控制自然生长频率

        growSaplingNow(dim, x, y, z, name);
    }

    /** 树苗立即长成树(自然随机刻与骨粉共用)。空间不足则还原树苗并返回 false。 */
    private static boolean growSaplingNow(DimensionType dim, int x, int y, int z, String name) {
        SimpleTreeFeature.TreeType type = saplingToTree(name);
        RandomSource rnd = new XoroshiroRandomSource(
                (long) (x * 73856093L) ^ (long) (y * 19349663L) ^ (long) (z * 83492791L) ^ Main.dayTime);

        int oldState = WorldManager.getBlockState(dim, x, y, z);
        setBlockAndBroadcast(dim, x, y, z, 0); // 先移除树苗
        WmLevel lvl = new WmLevel(dim);
        boolean ok = SimpleTreeFeature.placeTree(lvl, x, y, z, type, rnd);
        if (!ok) {
            setBlockAndBroadcast(dim, x, y, z, oldState); // 空间不足则还原
        }
        return ok;
    }

    /**
     * 紫颂花随机刻: 必须种在末地石上, age<5 时按概率尝试长成紫颂树(原版 ChorusFlowerBlock)。
     * age=5 为成熟态, 原版不再生长(需玩家采摘后重种)。
     */
    private static void tickChorusFlower(DimensionType dim, int x, int y, int z, int state) {
        int age = 0;
        String a = BlockStateHelper.getProp(state, "age");
        if (a != null) { try { age = Integer.parseInt(a); } catch (NumberFormatException ignored) {} }
        if (age >= 5) return;
        if (!"end_stone".equals(BlockStateHelper.getName(WorldManager.getBlockState(dim, x, y - 1, z)))) return;
        if (RND.nextInt(2) != 0) return;
        growChorus(dim, x, y, z);
    }

    /** 让一格紫颂花立刻长成树(随机刻与骨粉共用)。 */
    private static boolean growChorus(DimensionType dim, int x, int y, int z) {
        RandomSource rnd = new XoroshiroRandomSource(
            (long) x * 73856093L ^ (long) y * 19349663L ^ (long) z * 83492791L ^ Main.worldAge);
        return ChorusTreeFeature.growAt(new WmLevel(dim), x, y, z, rnd);
    }

    /**
     * 骨粉催熟(原版 BONEMEALABLE 语义)。返回 true 表示真正生效, 调用方据此消耗骨粉并播粒子。
     * 此前服务端完全没有 bone_meal 的使用路径 -> 骨粉只能从堆肥桶产出, 农场无法催熟。
     */
    public static boolean applyBoneMeal(DimensionType dim, int x, int y, int z) {
        int state = WorldManager.getBlockState(dim, x, y, z);
        if (state == 0) return false;
        String name = BlockStateHelper.getName(state);

        Integer maxAge = CROP_MAX_AGE.get(name);
        if (maxAge != null && !name.equals("melon_stem") && !name.equals("pumpkin_stem")) {
            String a = BlockStateHelper.getProp(state, "age");
            if (a == null) return false;
            int age = Integer.parseInt(a);
            if (age >= maxAge) return false;
            // 作物: 原版一次推进 2..5 阶段; 地狱疣/可可固定 +2/+1
            int step = name.equals("nether_wart") ? 2 : 2 + RND.nextInt(3);
            growAge(dim, x, y, z, state, Math.min(maxAge, age + step));
            return true;
        }
        if (name.equals("melon_stem") || name.equals("pumpkin_stem")) {
            String a = BlockStateHelper.getProp(state, "age");
            if (a == null) return false;
            int age = Integer.parseInt(a);
            if (age >= 7) return false;
            growAge(dim, x, y, z, state, Math.min(7, age + 2 + RND.nextInt(3)));
            return true;
        }
        if (name.equals("sweet_berry_bush")) {
            String a = BlockStateHelper.getProp(state, "age");
            if (a == null) return false;
            int age = Integer.parseInt(a);
            if (age >= 3) return false;
            growAge(dim, x, y, z, state, age + 1);
            return true;
        }
        if (name.endsWith("_sapling")) {
            return growSaplingNow(dim, x, y, z, name);
        }
        if (name.equals("chorus_flower")) {
            return growChorus(dim, x, y, z);
        }
        // 草方块/ dirt 上撒骨粉: 原版向头顶空位传播草与花草
        if (name.equals("grass_block") || name.equals("dirt") || name.equals("coarse_dirt")) {
            return bonemealGrassSpread(dim, x, y, z);
        }
        return false;
    }

    /** 骨粉对草方块的作用: 在上方 3x3 空位里生成花草/蘑菇(原版 spreadGrassLike)。 */
    private static boolean bonemealGrassSpread(DimensionType dim, int x, int y, int z) {
        String[] candidates = {"short_grass", "poppy", "dandelion", "cornflower",
            "oxeye_daisy", "azure_bluet", "red_tulip", "white_tulip", "allium",
            "brown_mushroom", "red_mushroom"};
        boolean placed = false;
        for (int i = 0; i < 8; i++) {
            int ox = x + RND.nextInt(3) - 1;
            int oy = y + 1;
            int oz = z + RND.nextInt(3) - 1;
            if (WorldManager.getBlockState(dim, ox, oy, oz) != 0) continue;
            int st = BlockStateHelper.getDefault(candidates[RND.nextInt(candidates.length)]);
            if (st == 0) continue;
            setBlockAndBroadcast(dim, ox, oy, oz, st);
            placed = true;
        }
        return placed;
    }

    private static SimpleTreeFeature.TreeType saplingToTree(String name) {
        return switch (name) {
            case "oak_sapling" -> SimpleTreeFeature.TreeType.OAK;
            case "birch_sapling" -> SimpleTreeFeature.TreeType.BIRCH;
            case "spruce_sapling" -> SimpleTreeFeature.TreeType.SPRUCE;
            case "dark_oak_sapling" -> SimpleTreeFeature.TreeType.DARK_OAK;
            case "jungle_sapling" -> SimpleTreeFeature.TreeType.JUNGLE;
            case "acacia_sapling" -> SimpleTreeFeature.TreeType.ACACIA;
            case "cherry_sapling" -> SimpleTreeFeature.TreeType.CHERRY;
            default -> SimpleTreeFeature.TreeType.OAK;
        };
    }

    // 基于 WorldManager 的 WorldGenLevel 适配器，供 SimpleTreeFeature 读写真实世界
    private static final class WmLevel extends WorldGenLevel {
        private final DimensionType dim;
        WmLevel(DimensionType dim) {
            super(0, 0, new java.util.HashMap<Long, Chunk>(), 0, 0, dim.minY, dim.height);
            this.dim = dim;
        }
        @Override
        public int getBlock(int absX, int y, int absZ) {
            return WorldManager.getBlockState(dim, absX, y, absZ);
        }
        @Override
        public boolean setBlock(int absX, int y, int absZ, int stateId) {
            setBlockAndBroadcast(dim, absX, y, absZ, stateId);
            return true;
        }
    }

    // ===== B8：藤蔓随机刻蔓延（best-effort）=====
    private static void tickVine(DimensionType dim, int x, int y, int z, int state) {
        if (RND.nextInt(4) != 0) return;
        int[][] dirs = {{0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
        int[] dir = dirs[RND.nextInt(dirs.length)];
        int nx = x + dir[0], ny = y + dir[1], nz = z + dir[2];
        if (WorldManager.getBlockState(dim, nx, ny, nz) != 0) return;

        Map<String, String> props = new LinkedHashMap<>();
        int support = 0;
        int u = WorldManager.getBlockState(dim, nx, ny + 1, nz);
        if (isVineSupport(u)) { props.put("up", "true"); support++; }
        int n = WorldManager.getBlockState(dim, nx, ny, nz - 1);
        if (isVineSupport(n)) { props.put("north", "true"); support++; }
        int s = WorldManager.getBlockState(dim, nx, ny, nz + 1);
        if (isVineSupport(s)) { props.put("south", "true"); support++; }
        int e = WorldManager.getBlockState(dim, nx + 1, ny, nz);
        if (isVineSupport(e)) { props.put("east", "true"); support++; }
        int w = WorldManager.getBlockState(dim, nx - 1, ny, nz);
        if (isVineSupport(w)) { props.put("west", "true"); support++; }
        if (support == 0) return; // 无处附着

        int ns = BlockStateHelper.getState("vine", props);
        if (ns == 0) ns = BlockStateHelper.getDefault("vine");
        if (ns != 0) {
            var spreadEvt = com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                    new com.CharunCore.server.plugin.event.events.BlockSpreadEvent(nx, ny, nz, ns));
            if (!spreadEvt.isCancelled()) setBlockAndBroadcast(dim, nx, ny, nz, spreadEvt.getNewStateId());
        }
    }

    private static boolean isVineSupport(int state) {
        if (state == 0) return false;
        String n = BlockStateHelper.getName(state);
        return BlockStateHelper.isSolidOpaque(state) || n.equals("vine");
    }

    // ===== B7：树叶凋零（距离判定 BFS + 概率掉落，best-effort）=====
    private static void tickLeavesDecay(DimensionType dim, int x, int y, int z, String name) {
        if (RND.nextInt(8) != 0) return;
        if (leavesConnectedToLog(dim, x, y, z)) return; // 仍连接原木，保留
        var decayEvt = com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                new com.CharunCore.server.plugin.event.events.LeavesDecayEvent(x, y, z));
        if (decayEvt.isCancelled()) return;
        setBlockAndBroadcast(dim, x, y, z, 0);
        // 掉落（best-effort）：橡类有概率掉树苗，其余小概率掉木棍
        if (name.endsWith("_leaves") && (name.equals("oak_leaves") || name.equals("dark_oak_leaves")
                || name.equals("birch_leaves") || name.equals("spruce_leaves") || name.equals("jungle_leaves")
                || name.equals("acacia_leaves") || name.equals("cherry_leaves"))) {
            if (RND.nextInt(20) == 0) dropItem(dim, x, y, z, name.replace("_leaves", "_sapling"), 1);
        } else if (RND.nextInt(50) == 0) {
            dropItem(dim, x, y, z, "stick", 1);
        }
    }

    // 从树叶出发，沿树叶 BFS（深度 ≤6）寻找原木；找不到即应凋零
    private static boolean leavesConnectedToLog(DimensionType dim, int x, int y, int z) {
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        java.util.Set<String> visited = new java.util.HashSet<>();
        q.add(new int[]{x, y, z, 0});
        visited.add(key(x, y, z));
        int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!q.isEmpty()) {
            int[] c = q.poll();
            if (c[3] > 6) continue;
            for (int[] st : steps) {
                int nx = c[0] + st[0], ny = c[1] + st[1], nz = c[2] + st[2];
                int nb = WorldManager.getBlockState(dim, nx, ny, nz);
                if (nb == 0) continue;
                String nn = BlockStateHelper.getName(nb);
                if (nn.endsWith("_log")) return true;
                if (nn.endsWith("_leaves")) {
                    String k = key(nx, ny, nz);
                    if (visited.add(k)) q.add(new int[]{nx, ny, nz, c[3] + 1});
                }
            }
        }
        return false;
    }

    private static String key(int x, int y, int z) {
        return x + "," + y + "," + z;
    }

    // ===== 工具 =====
    private static boolean isWaterAdjacent(DimensionType dim, int x, int y, int z) {
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : dirs) {
            String nn = BlockStateHelper.getName(WorldManager.getBlockState(dim, x + d[0], y, z + d[1]));
            if (nn != null && nn.contains("water")) return true;
        }
        return false;
    }

    // 半径 4 内、y∈[y-1,y+1] 见水（对齐原版 FarmBlock.isNearWater）
    private static boolean isNearWater(DimensionType dim, int x, int y, int z) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    String nn = BlockStateHelper.getName(WorldManager.getBlockState(dim, x + dx, y + dy, z + dz));
                    if (nn != null && nn.contains("water")) return true;
                }
            }
        }
        return false;
    }

    private static boolean isRaining(DimensionType dim) {
        // 天气系统在 Main 里早已实现(降雨/雷暴 + rainLevel 渐变), 这里曾是硬编码 return false
        // 并写着"本核心暂无天气系统" -> 雨天永远不补水, 耕地干涸、炼药锅接不到雨水。
        // 下界/末地无降雨(原版 weather 只作用于主世界)。
        return dim == DimensionType.OVERWORLD && com.CharunCore.server.Main.isRaining;
    }

    private static String blockNameAt(DimensionType dim, int x, int y, int z) {
        int st = WorldManager.getBlockStateCached(dim, x, y, z);
        if (st == 0) return "";
        String n = BlockStateHelper.getName(st);
        return n == null ? "" : n;
    }

    /** 露天炼药锅在雨中积水(原版随机刻 1/5 升一格); 空锅→level1。 */
    private static void tickCauldronRain(DimensionType dim, int x, int y, int z,
                                        int state, String name) {
        if (!isRaining(dim)) return;
        if (!skyExposed(dim, x, y, z)) return;
        if (RND.nextInt(5) != 0) return;
        if (name.equals("cauldron")) {
            int ns = BlockStateHelper.getState("water_cauldron", java.util.Map.of("level", "1"));
            if (ns != 0) setBlockAndBroadcast(dim, x, y, z, ns);
            return;
        }
        if (name.equals("water_cauldron")) {
            String lv = BlockStateHelper.getProp(state, "level");
            int cur = 1;
            try { if (lv != null) cur = Integer.parseInt(lv); } catch (NumberFormatException ignored) { }
            if (cur >= 3) return;
            int ns = BlockStateHelper.getState("water_cauldron",
                java.util.Map.of("level", String.valueOf(cur + 1)));
            if (ns != 0) setBlockAndBroadcast(dim, x, y, z, ns);
        }
    }

    /**
     * 滴水石滴落(原版 PointedDripstoneBlock 语义):
     *   向下的尖端 + 正下方 1..7 格内的炼药锅 + 上方有水源/岩浆源 → 滴入锅中。
     * 岩浆那条就是生存服著名的"无限岩浆"机器, 此前完全没有实现。
     */
    private static void tickDripstone(DimensionType dim, int x, int y, int z, int state) {
        if (!"down".equals(BlockStateHelper.getProp(state, "vertical_direction"))) return;
        // 只有真正的尖端会滴(下方还是滴水石则不是尖端)
        if (blockNameAt(dim, x, y - 1, z).equals("pointed_dripstone")) return;

        int cauldronY = -1;
        for (int d = 1; d <= 7; d++) {
            String n = blockNameAt(dim, x, y - d, z);
            if (n.equals("cauldron") || n.equals("water_cauldron")) { cauldronY = y - d; break; }
            if (!n.isEmpty() && !n.equals("pointed_dripstone")) break;   // 中途被堵住
        }
        if (cauldronY < 0) return;

        // 沿柱向上找到第一段非滴水石方块, 判断其上是否有流体源
        String above = "";
        String aboveLevel = null;
        for (int d = 1; d <= 7; d++) {
            String n = blockNameAt(dim, x, y + d, z);
            if (n.equals("pointed_dripstone")) continue;
            above = n;
            int st = WorldManager.getBlockStateCached(dim, x, y + d, z);
            aboveLevel = st == 0 ? null : BlockStateHelper.getProp(st, "level");
            break;
        }
        boolean isSource = aboveLevel == null || "0".equals(aboveLevel);

        if (above.equals("lava")) {
            // 岩浆只能在空锅里生成岩浆锅(原版不允许往水锅里滴岩浆)
            if (!blockNameAt(dim, x, cauldronY, z).equals("cauldron")) return;
            if (RND.nextInt(8) != 0) return;
            int lavaCauldron = BlockStateHelper.getDefault("lava_cauldron");
            if (lavaCauldron != 0) {
                setBlockAndBroadcast(dim, x, cauldronY, z, lavaCauldron);
                NetworkHandler.broadcastSoundAt(dim, x + 0.5, cauldronY + 0.5, z + 0.5,
                    "minecraft:block.pointed_dripstone.drip_lava_into_cauldron", 1.0f, 1.0f);
            }
            return;
        }
        if (above.equals("water") && isSource) {
            String cur = blockNameAt(dim, x, cauldronY, z);
            int cState = WorldManager.getBlockStateCached(dim, x, cauldronY, z);
            if (RND.nextInt(5) != 0) return;
            if (cur.equals("cauldron")) {
                int ns = BlockStateHelper.getState("water_cauldron", java.util.Map.of("level", "1"));
                if (ns != 0) setBlockAndBroadcast(dim, x, cauldronY, z, ns);
            } else if (cur.equals("water_cauldron")) {
                String lv = BlockStateHelper.getProp(cState, "level");
                int l = 1;
                try { if (lv != null) l = Integer.parseInt(lv); } catch (NumberFormatException ignored) { }
                if (l >= 3) return;
                int ns = BlockStateHelper.getState("water_cauldron",
                    java.util.Map.of("level", String.valueOf(l + 1)));
                if (ns != 0) setBlockAndBroadcast(dim, x, cauldronY, z, ns);
            } else return;
            NetworkHandler.broadcastSoundAt(dim, x + 0.5, cauldronY + 0.5, z + 0.5,
                "minecraft:block.pointed_dripstone.drip_water_into_cauldron", 1.0f, 1.0f);
        }
    }

    /** 该位置正上方直到世界顶是否无遮挡(能接到雨水/雪)。 */
    private static boolean skyExposed(DimensionType dim, int x, int y, int z) {
        int top = dim.minY + dim.height - 1;
        for (int sy = y + 1; sy <= top; sy++) {
            int b = WorldManager.getBlockStateCached(dim, x, sy, z);
            if (b != 0 && BlockStateHelper.isSolidOpaque(b)) return false;
        }
        return true;
    }

    private static void dropItem(DimensionType dim, int x, int y, int z, String itemName, int count) {
        try {
            int itemId = BlockManager.getItemIdByName(itemName);
            if (itemId <= 0) return;
            ItemEntity ie = new ItemEntity(
                    EntityManager.allocateId(), x + 0.5, y + 0.5, z + 0.5, itemId, count);
            ie.dim = dim;
            EntityManager.addEntity(ie);
        } catch (Throwable t) {
            // best-effort 掉落，失败静默
        }
    }

    // ===== 沙子/砂砾/混凝土粉末 重力 =====
    // 原版：受重力方块在随机刻检测下方支撑，无支撑则逐格下坠直到落地。
    // 为避免单 tick 坠落多格造成性能问题，每随机刻只下坠 1 格并调度下一格。
    /**
     * 重力方块判定。曾写死 name.equals("concrete_powder"), 但注册表里根本没有这个 id
     * (实际是 white_concrete_powder … black_concrete_powder) -> 混凝土粉末既不下落也不会硬化。
     */
    private static boolean isFallingBlock(String name) {
        // ★【#198】原版 `DragonEggBlock extends FallingBlock`（反编译 `ecc`：碰撞箱 14/16 高、
        //   带 Fallable 的落地逻辑）⇒ 龙蛋**有重力**。之前漏了它，拆掉底座龙蛋悬空。
        return (name.equals("dragon_egg") && !Boolean.getBoolean("charun.legacyDragonEgg"))
            || name.equals("sand") || name.equals("red_sand") || name.equals("gravel")
            || name.equals("suspicious_sand") || name.equals("suspicious_gravel")
            || name.endsWith("_concrete_powder");
    }

    /**
     * 方块被破坏/变更后立即检查其上方柱体, 让悬空的重力方块一次落到位。
     * 原版是 onRemove -> scheduleFall; 曾只靠随机刻(平均约 68 秒才选中一次)
     * -> 抽掉脚下的砂砾后它会悬在半空很久。
     */
    private static final ThreadLocal<Boolean> GRAVITY_DEPTH = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public static void notifyGravityAbove(DimensionType dim, int x, int y, int z) {
        if (GRAVITY_DEPTH.get()) return;
        GRAVITY_DEPTH.set(Boolean.TRUE);
        try {
            notifyGravityAboveInner(dim, x, y, z);
        } finally {
            GRAVITY_DEPTH.set(Boolean.FALSE);
        }
    }

    private static void notifyGravityAboveInner(DimensionType dim, int x, int y, int z) {
        // ★【#200】必须从 dy = 0（**自身**）开始：原版 `FallingBlock.onPlace` 会给
        //   刚放下的这一格自己 scheduleTick。旧实现从 dy=1 起，只检查"上方柱体"，
        //   于是"把沙子/龙蛋放在半空"这一格永远不会掉（只有它下面那一格被改动才掉）。
        //   注意 dy==0 且本身是空气时要继续往上看（刚被挖空的格子，其上方柱体仍需处理）。
        for (int dy = 0; dy <= 64; dy++) {
            int cy = y + dy;
            int st = WorldManager.getBlockStateCached(dim, x, cy, z);
            if (st == 0) {
                if (dy == 0) continue;
                return;
            }
            String n = BlockStateHelper.getName(st);
            if (!isFallingBlock(n)) return;
            fallToRest(dim, x, cy, z, st, n);
        }
    }

    private static void fallToRest(DimensionType dim, int x, int y, int z, int state, String name) {
        int curY = y;
        while (curY > dim.minY + 1) {
            int below = WorldManager.getBlockStateCached(dim, x, curY - 1, z);
            if (below != 0) {
                String bn = BlockStateHelper.getName(below);
                if (BlockStateHelper.isSolidOpaque(below) || isFallingBlock(bn)) break;
            }
            setBlockAndBroadcast(dim, x, curY, z, 0);
            curY--;
            setBlockAndBroadcast(dim, x, curY, z, state);
        }
    }

    /** 六邻面是否有水(混凝土粉末硬化判定)。 */
    private static boolean touchesWater(DimensionType dim, int x, int y, int z) {
        int[][] dirs = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        for (int[] d : dirs) {
            String n = BlockStateHelper.getName(WorldManager.getBlockState(dim, x+d[0], y+d[1], z+d[2]));
            if (n != null && n.contains("water")) return true;
        }
        return false;
    }

    private static void tickGravityBlock(DimensionType dim, int x, int y, int z,
                                         int state, String name) {
        if (y <= dim.minY) return;  // 到世界底部不再下
        int below = WorldManager.getBlockState(dim, x, y - 1, z);
        String belowName = BlockStateHelper.getName(below);
        // 下方为空气/液体/可替换非实心 → 下坠
        boolean canFall = (below == 0)
                || belowName.contains("water") || belowName.contains("lava")
                || (below != 0 && !BlockStateHelper.isSolidOpaque(below)
                    && !"sand".equals(belowName) && !"gravel".equals(belowName)
                    && !"red_sand".equals(belowName));
        if (!canFall) return;

        // 特殊：混凝土粉末遇水变为混凝土(下方/四侧/上方任一为水)
        if (name.endsWith("_concrete_powder")
                && (belowName.contains("water") || touchesWater(dim, x, y, z))) {
            String color = name.substring(0, name.length() - "_concrete_powder".length());
            int concreteId = BlockStateHelper.getDefault(color + "_concrete");
            if (concreteId > 0) {
                setBlockAndBroadcast(dim, x, y, z, concreteId);
            }
            return;
        }

        // 清除原位置，在下方放置（如果下方也是重力方块则连锁触发由后续随机刻处理）
        setBlockAndBroadcast(dim, x, y, z, 0);
        setBlockAndBroadcast(dim, x, y - 1, z, state);

        // 如果新位置下方仍可坠落，调度下一格（延迟 2 tick 避免同帧级联）
        if (y - 1 > dim.minY) {
            int nextBelow = WorldManager.getBlockState(dim, x, y - 2, z);
            String nextBelowName = BlockStateHelper.getName(nextBelow);
            boolean nextCanFall = (nextBelow == 0)
                    || (nextBelow != 0 && !BlockStateHelper.isSolidOpaque(nextBelow));
            if (nextCanFall) {
                FluidEngine.scheduleFluidTick(dim, x, y - 1, z, state, 2);
            }
        }
    }
}
