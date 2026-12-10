package com.CharunCore.server.worldgen;

import java.util.Arrays;
import java.util.Set;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.NoiseParameters;
import com.CharunCore.server.world.gen.NormalNoise;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.biome.BiomeManager;
import com.CharunCore.server.worldgen.biome.Climate;
import com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource;
import com.CharunCore.server.worldgen.biome.NetherBiomeSource;
import com.CharunCore.server.worldgen.density.DensityFunction;
import com.CharunCore.server.worldgen.density.DensityFunction.NoiseHolder;
import com.CharunCore.server.worldgen.density.NoiseRouter;
import com.CharunCore.server.worldgen.density.NoiseRouterData;
import com.CharunCore.server.worldgen.feature.AmethystGeodeGenerator;
import com.CharunCore.server.worldgen.feature.AquaticGenerator;
import com.CharunCore.server.worldgen.feature.BiomeDecorator;
import com.CharunCore.server.worldgen.feature.ChorusTreeFeature;
import com.CharunCore.server.worldgen.feature.DripstoneGenerator;
import com.CharunCore.server.worldgen.feature.GlowLichenGenerator;
import com.CharunCore.server.worldgen.feature.MonsterRoomGenerator;
import com.CharunCore.server.worldgen.feature.NetherFeatures;
import com.CharunCore.server.worldgen.feature.OreGenerator;
import com.CharunCore.server.worldgen.feature.SimpleTreeFeature;
import com.CharunCore.server.worldgen.feature.SimpleTreeFeature.TreeType;
import com.CharunCore.server.worldgen.feature.SpringGenerator;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.SurfaceDecorator;
import com.CharunCore.server.worldgen.noisechunk.NoiseChunk;
import com.CharunCore.server.worldgen.noisechunk.NoiseSettings;
import com.CharunCore.server.worldgen.noisechunk.QuartPos;
import com.CharunCore.server.worldgen.structure2.BiomeTagResolver;
import com.CharunCore.server.worldgen.structure2.ConcentricRingsStructurePlacement;
import com.CharunCore.server.worldgen.structure2.JigsawPlacement;
import com.CharunCore.server.worldgen.structure2.NonJigsawPlacer;
import com.CharunCore.server.worldgen.structure2.PoolElementStructurePiece;
import com.CharunCore.server.worldgen.structure2.ProceduralStructureStart;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureMarkerProcessor;
import com.CharunCore.server.worldgen.structure2.StructurePlacementMath;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureSelectionEntry;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import com.CharunCore.server.worldgen.structure2.StructureStart;
import com.CharunCore.server.worldgen.surfacerule.NetherSurfaceRules;
import com.CharunCore.server.worldgen.surfacerule.OverworldSurfaceRules;
import com.CharunCore.server.worldgen.surfacerule.SurfaceRules;
import com.CharunCore.server.worldgen.surfacerule.SurfaceSystem;


/**
 * 基于密度链的原版地形生成器 Stage 0G+。
 * 使用 NoiseChunk 插值层 + Aquifer（含水层）进行 4×4×8 单元格插值。
 * - 缺少 SurfaceRules（SurfaceSystem）：硬编码草地/沙/雪
 */
public final class DensityRouterChunkGenerator {
    final int MIN_Y;
    final int MAX_Y;
    final int SEA_LEVEL;
    final int LAVA_LEVEL;
    final DimensionType dimensionType;
    /** 维度序号（要塞 resolver / 位置缓存按此隔离，避免跨维度互相顶替）。 */
    final int dimOrdinal;

    private final long seedLo, seedHi;
    final NoiseRouter router;
    private final java.util.Map<String, DensityFunction> densityMap;
    private final MultiNoiseBiomeSource biomeSource;
    private final NetherBiomeSource netherBiomeSource;
    /** 下界表面规则树（每生成器构建一次，携带本世界种子的噪声实例）。 */
    private SurfaceRules.RuleSource netherSurfaceRule;
    private final OreGenerator oreGen;
    /**
     * ★★【#46 续 10】step 6（UNDERGROUND_ORES）走 JSON 特征管线（默认开）。
     *
     * <p>矿脉/石变体/散矿在原版里全部是 {@code configured_feature/ore_*.json}
     * （{@code type: minecraft:ore} / {@code minecraft:scattered_ore}），由特征管线
     * 在 step 6 放置。手写 `OreGenerator` 的随机流与原版无关 → 逐方块 IoU
     * andesite 2.4% / copper_ore 0.5% / deepslate_diamond_ore 0.0%。
     * 接到 JSON 管线后：andesite **79.8%** / copper_ore **63.6%** /
     * stone 60.5%→**91.3%** / deepslate 77.7%→**93.8%**。
     */
    private static final boolean JSON_ORE =
        Boolean.parseBoolean(System.getProperty("charun.jsonOre", "true"));
    /**
     * ★ 下界装饰走 JSON 特征管线（#46 未完项 6）。
     *
     * <p>背景：下界原来只跑手写 {@code NetherFeatures}，实测（6×6 区块对拍真值）
     * 有 <b>6 类方块完全缺失</b>：`nether_quartz_ore`(428) / `blackstone`(690) /
     * `gravel`(682) / `basalt`(365) / `nether_gold_ore`(144) / `ancient_debris`(7)
     * —— 全部是 `ore_*` 与 `netherrack_replace_blobs` / `basalt_columns` 特征，
     * 手写版根本没实现。另 `magma_block` 只有真值 17%、`glowstone` 25%。
     *
     * <p>下界的特征分布与主世界不同：矿脉/荧石在 <b>step 7</b>（UNDERGROUND_DECORATION）、
     * delta/玄武岩柱在 step 4、basalt_pillar 在 step 2、泉与菌类在 step 9 ——
     * 一律按 `BiomeFeatureLists` 里转录自原版 biome JSON 的登记走。
     */
    public static volatile boolean JSON_NETHER =
        Boolean.parseBoolean(System.getProperty("charun.jsonNether", "true"));
    /** ★ 诊断：step 9（VEGETAL_DECORATION）走 JSON 特征管线，并跳过手写树/地被。 */
    /**
     * step 9 VEGETAL_DECORATION 走 JSON 特征管线（树 / 地被 / 花草）。
     *
     * <p>★★★【#97】默认**改为 true**。100 区块对拍真值（`ProbeVegParity 10`，seed 1234567）：
     * <table border="1">
     *   <tr><th>方块</th><th>真值</th><th>手写路径</th><th>JSON 路径</th></tr>
     *   <tr><td>spruce_log</td><td>2919</td><td>4555 (156%)</td><td><b>2699 (93%)</b></td></tr>
     *   <tr><td>spruce_leaves</td><td>22898</td><td>20919 (91%)</td><td><b>25689 (112%)</b></td></tr>
     *   <tr><td>short_grass</td><td>75</td><td>1036 (1381%)</td><td><b>44 (59%)</b></td></tr>
     *   <tr><td>fern</td><td>246</td><td>261 (106%)</td><td><b>85 (35%)</b></td></tr>
     *   <tr><td>large_fern</td><td>602</td><td>130 (22%)</td><td>1072 (178%)</td></tr>
     *   <tr><td>glow_lichen</td><td>211</td><td>42 (20%)</td><td>446 (211%)</td></tr>
     * </table>
     * 绝对误差合计 **5232 → 3908（-25%）**，空气 IoU 都是 97.88%，代价 +2.6 ms/区块（39.4→42.0）。
     * <p>★ 仍存缺口：`large_fern` 178%、`glow_lichen` 211%、`fern` 35%（见 bug.md #97 备注）。
     * <p>旧默认 false 的理由（"手写路径缺 `freeHeightScan`，套原版叶几何会超量"）已失效 ——
     * `TreeFeatureVanilla.freeHeightScan` 早已实现，且实测手写路径恰恰是**超量**的一侧。
     */
    public static volatile boolean JSON_VEG =
        Boolean.parseBoolean(System.getProperty("charun.jsonVeg", "true"));
    /** 旧手写散矿生成器（默认关；`-Dcharun.legacyOre=true` 复开做 A/B）。 */
    /** 【#140 对照】`-Dcharun.structFirst=true`：切到"结构先、特征后"（实测更差，仅作对照）。 */
    private static final boolean STRUCT_FIRST =
        Boolean.parseBoolean(System.getProperty("charun.structFirst", "false"));

    private static final boolean LEGACY_ORE =
        Boolean.parseBoolean(System.getProperty("charun.legacyOre", "false"));

    /** 测试用：最近一次主世界生成实际走的矿石路径（"json" / "legacy" / "none"）。 */
    public static volatile String LAST_ORE_PATH = "none";
    private final AquaticGenerator aquaticGen;
    private final SurfaceDecorator surfaceDecor;
    private final SpringGenerator springGen;
    private final GlowLichenGenerator glowLichenGen;
    private final MonsterRoomGenerator monsterRoomGen;
    private final AmethystGeodeGenerator geodeGen;
    private final DripstoneGenerator dripstoneGen;
    private final BiomeDecorator biomeDecor;

    private final int stoneId, deepslateId, waterId, lavaId, bedrockId, grassId, dirtId, sandId, snowId;
    private final int gravelId, sandstoneId, packedIceId, coarseDirtId, podzolId, mudId, clayId;
    private final int netherrackId, basaltId, blackstoneId, endStoneId;

    private long caveA, caveB, caveExtraA, caveExtraB, canyonA, canyonB;
    private boolean carverSeedsComputed = false;

    private void computeCarverSeeds() {
        if (carverSeedsComputed) return;
        LegacyRandomSource rng;
        rng = new LegacyRandomSource(seedLo);
        rng.setSeed(seedLo);
        caveA = rng.nextLong(); caveB = rng.nextLong();
        rng = new LegacyRandomSource(seedLo + 1);
        rng.setSeed(seedLo + 1);
        caveExtraA = rng.nextLong(); caveExtraB = rng.nextLong();
        rng = new LegacyRandomSource(seedLo + 2);
        rng.setSeed(seedLo + 2);
        canyonA = rng.nextLong(); canyonB = rng.nextLong();
        carverSeedsComputed = true;
    }

    private final java.util.Map<Long, Chunk> chunkCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<Long> featuresDone = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.Map<Long, java.util.concurrent.locks.ReentrantLock> featureLocks = new java.util.concurrent.ConcurrentHashMap<>();

    public DensityRouterChunkGenerator(long seed) {
        this(seed, DimensionType.OVERWORLD);
    }

    public DensityRouterChunkGenerator(long seed, DimensionType dimType) {
        this.seedLo = seed;
        this.seedHi = 0L;
        this.dimensionType = dimType;
        this.dimOrdinal = (dimType == DimensionType.THE_NETHER) ? ConcentricRingsStructurePlacement.DIM_NETHER
                       : (dimType == DimensionType.THE_END) ? ConcentricRingsStructurePlacement.DIM_END
                       : ConcentricRingsStructurePlacement.DIM_OVERWORLD;
        this.MIN_Y = dimType.minY;
        this.MAX_Y = dimType.minY + dimType.height - 1;
        this.SEA_LEVEL = dimType.seaLevel;
        this.LAVA_LEVEL = dimType == DimensionType.THE_NETHER ? 31 : -54;

        NoiseHolder.setWorldSeed(seedLo, seedHi);
        NoiseHolder.setUseLegacyRandomSource(dimType == DimensionType.THE_NETHER || dimType == DimensionType.THE_END);
        this.densityMap = NoiseRouterData.bootstrap();

        if (dimType == DimensionType.THE_NETHER) {
            this.router = NoiseRouterData.nether(this.densityMap);
        } else if (dimType == DimensionType.THE_END) {
            NoiseRouter endRouter = NoiseRouterData.end(this.densityMap);
            if (!Boolean.getBoolean("charun.legacyEndIslandSeedZero")) {
                final long ws = this.seedLo;
                endRouter = endRouter.mapAll(df ->
                    (df instanceof com.CharunCore.server.worldgen.density.functions.EndIslandDensityFunction)
                        ? new com.CharunCore.server.worldgen.density.functions.EndIslandDensityFunction(ws)
                        : df);
            }
            this.router = endRouter;
        } else {
            this.router = NoiseRouterData.overworld(this.densityMap, false, false);
        }

        this.stoneId = BlockStateHelper.getDefault("stone");
        this.deepslateId = BlockStateHelper.getDefault("deepslate");
        this.waterId = BlockStateHelper.getDefault("water");
        this.lavaId = BlockStateHelper.getDefault("lava");
        this.bedrockId = BlockStateHelper.getDefault("bedrock");
        this.grassId = BlockStateHelper.getDefault("grass_block");
        this.dirtId = BlockStateHelper.getDefault("dirt");
        this.sandId = BlockStateHelper.getDefault("sand");
        this.snowId = BlockStateHelper.getDefault("snow_block");
        this.gravelId = BlockStateHelper.getDefault("gravel");
        this.sandstoneId = BlockStateHelper.getDefault("sandstone");
        this.packedIceId = BlockStateHelper.getDefault("packed_ice");
        this.coarseDirtId = BlockStateHelper.getDefault("coarse_dirt");
        this.podzolId = BlockStateHelper.getDefault("podzol");
        this.mudId = BlockStateHelper.getDefault("mud");
        this.clayId = BlockStateHelper.getDefault("clay");
        this.netherrackId = BlockStateHelper.getDefault("netherrack");
        this.basaltId = BlockStateHelper.getDefault("basalt");
        this.blackstoneId = BlockStateHelper.getDefault("blackstone");
        this.endStoneId = BlockStateHelper.getDefault("end_stone");

        this.biomeSource = new MultiNoiseBiomeSource();
        this.netherBiomeSource = new NetherBiomeSource();
        // 要塞环带的群系解析（原版 ChunkGeneratorStructureState 用 climate sampler 搜索偏好群系）。
        // 【修复 #2/#3】按维度序号登记 resolver —— 原实现是无差别静态覆盖，
        // 末地生成器构造后会把主世界的 resolver 顶掉，导致主世界要塞搜索走末地噪声
        // （erosion=endIslands）→ EndIslandDensityFunction 每区块被调用 ~7,886 次的真实泄漏。
        Climate.Sampler ringSampler = biomeSource.createSampler(this.router);
        ConcentricRingsStructurePlacement.setBiomeResolver(this.dimOrdinal, (qx, qy, qz) ->
            biomeSource.getBiome(qx, qy, qz, ringSampler));
        // Bug44: 要塞环带位置计算(128 环点 × 225x225 群系搜索)首次调用 ~20s,
        // 曾发生在第一个玩家进服的第一个区块生成里 = 进服巨卡。挪到生成器构造时后台预热。
        if (dimensionType == DimensionType.OVERWORLD && seedLo != 0L) {
            final long fSeed = seedLo;
            com.CharunCore.server.world.WorldManager.getIoExecutor().execute(() -> {
                try {
                    isStrongholdRingChunk(0, 0); // 触发环带位置缓存计算
                } catch (Throwable t) {
                    System.err.println("[要塞] 环带预热失败: " + t);
                }
            });
        }
        this.oreGen = new OreGenerator();
        this.aquaticGen = new AquaticGenerator();
        this.surfaceDecor = new SurfaceDecorator();
        this.springGen = new SpringGenerator();
        this.glowLichenGen = new GlowLichenGenerator();
        this.monsterRoomGen = new MonsterRoomGenerator();
        this.geodeGen = new AmethystGeodeGenerator();
        this.dripstoneGen = new DripstoneGenerator();
        this.biomeDecor = new BiomeDecorator();
    }

    public int getDefaultBlockId() {
        return switch (dimensionType) {
            case THE_NETHER -> netherrackId;
            case THE_END -> endStoneId;
            default -> stoneId;
        };
    }

    /** 下界表面系统：原版 nether 表面规则 + nether preset 群系管理器 + netherrack 为目标方块。 */
    private SurfaceSystem buildNetherSurfaceSystem(Chunk chunk, int chunkX, int chunkZ,
                                                   int height, int[] topSolidY) {
        var surfFactory = DensityFunction.NoiseHolder.sharedFactory();
        NormalNoise surfDepthNoise = new NormalNoise(surfFactory.fromHashOf("minecraft:surface"), NoiseParameters.get("minecraft:surface"));
        NormalNoise surfSecondaryNoise = new NormalNoise(surfFactory.fromHashOf("minecraft:surface_secondary"), NoiseParameters.get("minecraft:surface_secondary"));
        NormalNoise clayBandsNoise = new NormalNoise(surfFactory.fromHashOf("minecraft:clay_bands_offset"), NoiseParameters.get("minecraft:clay_bands_offset"));
        Climate.Sampler sampler = netherBiomeSource.createSampler(router);
        BiomeManager netherBiomeMgr = new BiomeManager(
            (qx, qy, qz) -> netherBiomeSource.getBiome(qx, qy, qz, sampler),
            BiomeManager.obfuscateSeed(seedLo));
        if (netherSurfaceRule == null) netherSurfaceRule = NetherSurfaceRules.nether();
        return new SurfaceSystem(netherSurfaceRule,
            SEA_LEVEL, MIN_Y, height,
            surfDepthNoise, surfSecondaryNoise, clayBandsNoise,
            chunk, chunkX, chunkZ, netherBiomeMgr,
            (x, z) -> SEA_LEVEL,
            (x, z) -> {
                int solid = topSolidY[(z & 15) * 16 + (x & 15)];
                return solid > MIN_Y ? solid : SEA_LEVEL;
            },
            netherrackId);
    }

    // profiling accumulators (enable for diagnostics)
    private static boolean profiling = false;
    private static boolean blockDiagnostics = false;
    public static void setBlockDiagnostics(boolean on) { blockDiagnostics = on; }
    public NoiseRouter getRouter() { return router; }

    /** 诊断用：直接按 quart 坐标采样主世界群系（不生成地形）。 */
    public int sampleOverworldBiomeQuart(int qx, int qy, int qz) {
        Climate.Sampler s = biomeSource.createSampler(router);
        return biomeSource.getBiome(qx, qy, qz, s);
    }
    public java.util.Map<String, DensityFunction> getDensityMap() { return densityMap; }

    /**
     * 【诊断-性能优化 B】base 地形生成的调用计数与耗时。
     * 用来量化"3×3 邻域 base 重复生成"的开销：若 {@code baseCalls} 明显大于
     * 实际生成的区块数, 说明邻域 base 没有被复用。
     */
    public static java.util.concurrent.atomic.AtomicLong baseCalls =
        new java.util.concurrent.atomic.AtomicLong();
    public static boolean countBase = false;
    public static void resetBaseCounters() { baseCalls.set(0); }


    public static void setProfiling(boolean on) { profiling = on; }
    /**
     * 每个区块的含水层(由 generateBase 创建 NoiseChunk 时留存)。
     *
     * <p>雕刻阶段需要它来复刻原版 {@code WorldCarver.carveBlock} 的"雕成空气/水/熔岩"语义。
     * NoiseChunk 本身是 generateBase 的局部变量, 故按区块键留存含水层引用,
     * 在该区块自己的 generate() 用完即删。
     */
    private final java.util.Map<Long, com.CharunCore.server.worldgen.noisechunk.aquifer.Aquifer>
        aquiferByChunk = new java.util.concurrent.ConcurrentHashMap<>();

    private static long profNoiseChunk = 0, profLoop = 0, profBiome = 0;
    private static long profSurface = 0, profDeepBed = 0, profCarve = 0, profOre = 0, profFeatures = 0;
    private static int profCount = 0;

    public static void printProfile() {
        if (profCount == 0) return;
        long total = profNoiseChunk + profLoop + profBiome + profSurface + profDeepBed + profCarve + profOre + profFeatures;
        System.out.printf("[Profile] %,d chunks: NoiseChunk=%dμs(%.0f%%) Loop=%dμs(%.0f%%) Biome=%dμs(%.0f%%) Surface=%dμs(%.0f%%) DeepRock=%dμs(%.0f%%) Carve=%dμs(%.0f%%) Ore=%dμs(%.0f%%) Features=%dμs(%.0f%%) Total=%dμs%n",
            profCount,
            profNoiseChunk / profCount / 1000, profNoiseChunk * 100.0 / total,
            profLoop / profCount / 1000, profLoop * 100.0 / total,
            profBiome / profCount / 1000, profBiome * 100.0 / total,
            profSurface / profCount / 1000, profSurface * 100.0 / total,
            profDeepBed / profCount / 1000, profDeepBed * 100.0 / total,
            profCarve / profCount / 1000, profCarve * 100.0 / total,
            profOre / profCount / 1000, profOre * 100.0 / total,
            profFeatures / profCount / 1000, profFeatures * 100.0 / total,
            total / profCount / 1000);
    }

    public boolean isFeaturesDone(long key) {
        return featuresDone.contains(key);
    }

    /** 磁盘加载的区块视为已完成 feature 放置 —— 否则缓存淘汰后重跑 generate() 会
     *  重放 feature(末地水晶一柱双颗/树重复等, Bug57)。 */
    public void markFeaturesDone(long key) {
        featuresDone.add(key);
    }

    /** 当区块从 WorldManager 卸载时，同步清理生成器内部的缓存数据，防止内存泄漏。 */
    public void purgeChunkCache(java.util.Collection<Long> keys) {
        for (Long key : keys) {
            chunkCache.remove(key);
            featuresDone.remove(key);
            featureLocks.remove(key);
        }
    }

    /**
     * 当前缓存的全部区块键（审查/诊断工具用来主动释放内存）。
     * 审查器每个锚点会新建一套生成器做基线/全量差分，若不回收 chunkCache
     * 会随锚点数线性增长直至 OOM。
     */
    public java.util.Set<Long> chunkCacheKeys() {
        return new java.util.HashSet<>(chunkCache.keySet());
    }

    public Chunk generateBaseOnly(int chunkX, int chunkZ) {
        long key = WorldGenLevel.key(chunkX, chunkZ);
        return chunkCache.computeIfAbsent(key, k -> generateBase(chunkX, chunkZ));
    }

    /**
     * #33: /place 命令把结构写进生成器缓存的区块后，需要让该区块的 featuresDone 标记失效，
     * 否则下一次 {@link #generate} 会因 "已完成" 直接返回旧缓存 —— 客户端重收区块时看不到
     * 手动放置的结构。仅清除标记，不清 chunkCache（地形保留，结构叠加其上）。
     */
    public void invalidateFeatures(int chunkX, int chunkZ) {
        featuresDone.remove(WorldGenLevel.key(chunkX, chunkZ));
    }


    public Chunk generate(int chunkX, int chunkZ) {
        long key = WorldGenLevel.key(chunkX, chunkZ);
        if (featuresDone.contains(key)) {
            return chunkCache.get(key);
        }

        java.util.concurrent.locks.ReentrantLock lock = featureLocks.computeIfAbsent(key, k -> new java.util.concurrent.locks.ReentrantLock());
        lock.lock();
        try {
            if (featuresDone.contains(key)) {
                return chunkCache.get(key);
            }

            Chunk chunk = chunkCache.get(key);
            if (chunk == null) {
                chunk = generateBase(chunkX, chunkZ);
                chunkCache.put(key, chunk);
            }

            java.util.Map<Long, Chunk> window = new java.util.HashMap<>();
            window.put(key, chunk);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = chunkX + dx;
                    int nz = chunkZ + dz;
                    long nkey = WorldGenLevel.key(nx, nz);
                    Chunk nc = chunkCache.get(nkey);
                    if (nc == null) {
                        nc = generateBase(nx, nz);
                        chunkCache.put(nkey, nc);
                    }
                    window.put(nkey, nc);
                }
            }

            NoiseSettings settings = (dimensionType == DimensionType.THE_NETHER)
                ? NoiseSettings.NETHER
                : (dimensionType == DimensionType.THE_END)
                ? NoiseSettings.END : NoiseSettings.OVERWORLD;
            WorldGenLevel level = new WorldGenLevel(chunkX, chunkZ, window,
                seedLo, SEA_LEVEL, MIN_Y, settings.height());

            int[] topSolidY = computeTopSolidY(chunk);
            int[] colBiome = computeColBiome(chunk, chunkX, chunkZ, topSolidY);

            // 【结构完整性】jigsaw start 在 features 阶段前提前注册：任何 chunk 生成时即注册
            // 周围潜在结构，邻居 generate 时 getStartsIntersecting 立即命中 → 消除"先完成
            // 的邻居永久缺角"时序问题（曾导致村庄/古城缺角）。
            registerStructuresForChunk(chunk, chunkX, chunkZ, topSolidY, window);
            StructureManager2.getInstance().markAnchorRegistered(dimensionType, chunkX, chunkZ);
            // Bug51: 预注册 3x3 邻居的 start(他们可能在本区块之后才轮到 generate)。
            // Beardifier 与跨区块结构放置都需要邻居 start 已就位。
            for (int wdx = -1; wdx <= 1; wdx++) {
                for (int wdz = -1; wdz <= 1; wdz++) {
                    if (wdx == 0 && wdz == 0) continue;
                    int nwx = chunkX + wdx, nwz = chunkZ + wdz;
                    Chunk nc = window.get(WorldGenLevel.key(nwx, nwz));
                    if (nc == null) continue;
                    registerStructuresForChunk(nc, nwx, nwz, computeTopSolidY(nc), window);
                    StructureManager2.getInstance().markAnchorRegistered(dimensionType, nwx, nwz);
                }
            }
            // Bug43: 纯种子 start(下界要塞/废弃矿井)远窗口提前注册
            registerFarSeedStarts(chunkX, chunkZ);
            // 通用跨区块远窗口提前注册：解决村庄/要塞/试炼密室/古城/堡垒/末地城/神殿等
            // 外围区块先于锚点生成时被永久切碎、路屋断连的顺序依赖问题
            if (!Boolean.getBoolean("charun.legacyFarStructWindow")) {
                registerFarAllStarts(chunkX, chunkZ);
            }

            if (dimensionType == DimensionType.OVERWORLD) {
                FeatureDecoration.carveOverworld(level, chunkX, chunkZ, seedLo,
                    aquiferByChunk.get(key));
            }
            aquiferByChunk.remove(key);

            // Bug51: Beardifier —— terrain_adaptation != none 的结构对地形做增密修正,
            // 消除"村庄房屋悬空/嵌地/同一高度"(原版在噪声阶段完成, 此处为等效方块后处理)。
            applyBeardifier(level, chunk, chunkX, chunkZ);

            // Bug46: 散矿在雕刻之后放置(原版顺序: ore 属于 feature 阶段)。
            // 曾在 generateBase 雕刻前放置 -> 洞穴/峡谷把矿周围挖空, 矿残留悬空。
            //
            // ★★【#46 续 10】旧的手写 `OreGenerator` **已默认关闭**：
            //   矿脉/石变体/散矿在原版里全部是 `configured_feature/ore_*.json`
            //   （`type: minecraft:ore` / `minecraft:scattered_ore`），由**特征管线**
            //   在 step 6 UNDERGROUND_ORES 放置；而 `BiomeFeatureLists` 已把这些
            //   placed_feature 完整登记（`ore_andesite_upper/lower`、`ore_copper(_large)`、
            //   `ore_diamond_*`、`ore_iron_*` …），`FeatureTypes` 也已实现 `ore`/`scattered_ore`。
            //   手写生成器与 JSON 管线**双重放置**，且它的随机流与原版无关 →
            //   实测逐方块 IoU：andesite 2.4%、granite 2.3%、diorite 2.6%、tuff 3.2%、
            //   copper_ore 0.5%、coal_ore 0.2%、deepslate_diamond_ore 0.0%
            //   （both/onlyT/onlyO 显示两侧体量相近但位置几乎完全不相关）。
            //   `-Dcharun.legacyOre=true` 可复开做 A/B 对照。
            if (dimensionType == DimensionType.OVERWORLD) {
                LAST_ORE_PATH = (LEGACY_ORE && !JSON_ORE) ? "legacy"
                    : (JSON_ORE ? "json" : "none");
            }
            if (LEGACY_ORE && !JSON_ORE) {
                RandomSource oreRng = new XoroshiroRandomSource(seedLo + chunkX * 341873128712L + chunkZ * 132897987541L);
                if (dimensionType == DimensionType.OVERWORLD) {
                    oreGen.generate(chunk, chunkX, chunkZ, oreRng.fork(), hasEmeraldBiome(colBiome));
                } else if (dimensionType == DimensionType.THE_NETHER) {
                    oreGen.generateNether(chunk, chunkX, chunkZ, oreRng.fork());
                }
                // THE_END：末地无散矿特征
            }

            // ★★★【#140 结论，2026-11-13】顺序**保持"特征先、结构后"** —— 这是对拍结论，不是遗留。
            //   原版 `ChunkGenerator.createStructures` 确实在 `FEATURES` 之前，但实测真值世界里
            //   **结构方块盖过晶洞**：把顺序改成"结构先"后，我方晶洞多出 8 块，
            //   而真值在这 8 个位置全是 `cave_air`（矿道挖出来的空气）⇒ 结构赢。
            //   反过来那 2 块（真值是晶洞、我方是 `oak_planks`/`cave_air`）在两种顺序下都存在
            //   ⇒ 是**矿道在晶洞附近的局部形状差异**，与顺序无关。
            //   红测 `-Dcharun.structFirst=true` 可切到"结构先"做对照（实测 IoU 0.997 → 0.984）。
            if (STRUCT_FIRST) {
                placeStructures2(level, chunk, chunkX, chunkZ, topSolidY);
                placeFeatures(level, chunk, chunkX, chunkZ, topSolidY, colBiome);
            } else {
                placeFeatures(level, chunk, chunkX, chunkZ, topSolidY, colBiome);
                placeStructures2(level, chunk, chunkX, chunkZ, topSolidY);
            }

            // Bug21: 桩基在结构放置之后 —— 结构模板把显式 air 写进地形会清掉地基,
            // 结构放置前填好的桩基会消失(实测雪片 y=87 下方 y=86 变 air 的根因)。
            applyBeardifierStubs(level, chunk, chunkX, chunkZ);

            // 结构自带生物(村民/铁傀儡/动物/掠夺者等): placeStructures2 过程中模板
            // entities 列表已随 piece 收集到 level, 这里统一 flush 入 EntityManager。
            flushStructureEntities(level);

            // Bug27: 要塞改走 RegisterStructuresForChunk 注册的 StrongholdPieces 分件系统,
            // 原版 moveBelowSeaLevel 由 ProceduralStructureStart 的分件引擎处理。
            // 曾直接调用 StrongholdPortalRoomGenerator(仅生成传送门房间) -> 要塞只剩一个房间。

            // Bug46 修复: 光照在初始地形生成阶段就计算了(isLightComputed=true),
            // 但火把/荧石/熔岩等光源是之后才由 placeFeatures/placeStructures2 放入的,
            // 光照数据永远不含它们 -> "自然光源完全不亮"。清除光照标记使其在
            // 区块包发送前(ChunkEncoder.writeLightData -> chunk.ensureLight)重算。
            chunk.clearLight();

            featuresDone.add(key);
            return chunk;
        } catch (Throwable t) {
            // 临时诊断：用户报告 JsonPrimitive→JsonObject 转换异常（移动生成异常）。
            // 生成完整栈便于定位。若重启后仍出现 JsonPrimitive，按栈顶文件修复。
            System.err.print("[区块生成异常] generate(" + chunkX + "," + chunkZ + "): ");
            t.printStackTrace(System.err);
            // 【修复】base 生成后已放入 chunkCache；若 features 阶段失败, 残缺 chunk 留在
            // 缓存会让后续重试基于残缺 base, 且 saveChunkToDisk 可能在异常前保存残缺区块
            // → 重启后加载残缺区块 = "区块错乱"。异常时移除缓存, 下次从零生成。
            chunkCache.remove(key);
            throw t;
        } finally {
            lock.unlock();
            featureLocks.remove(key);
        }
    }

    /** 结构自带生物 flush: 同一 piece 会被其覆盖的每个区块各 place 一次(方块幂等, 实体不行),
     *  用 (名字+坐标) 全局去重; 相邻区块并行 generate 由 ConcurrentHashMap.newKeySet 保证唯一。 */
    private static final java.util.Set<String> spawnedStructureEntities = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private void flushStructureEntities(WorldGenLevel level) {
        java.util.List<WorldGenLevel.PendingEntity> pend = level.getPendingEntities();
        if (pend.isEmpty()) return;
        for (WorldGenLevel.PendingEntity pe : pend) {
            String key = pe.name() + ":" + pe.x() + "," + pe.y() + "," + pe.z();
            if (!spawnedStructureEntities.add(key)) continue;
            com.CharunCore.server.world.entity.MobEntity m =
                new com.CharunCore.server.world.entity.MobEntity(
                    com.CharunCore.server.world.entity.EntityManager.allocateId(),
                    pe.name(), pe.x(), pe.y(), pe.z());
            m.dim = dimensionType;
            m.persistRequired = true; // 原版模板实体带 PersistenceRequired, 不参与自然消失
            // Bug38: 还原模板里的装备(盔甲/持物), 旧实现只传名字导致装饰盔甲全丢
            if (pe.equipment() != null) {
                for (int slot = 0; slot < Math.min(
                        com.CharunCore.server.world.entity.MobEntity.EQUIP_SLOT_COUNT,
                        pe.equipment().length); slot++) {
                    m.setEquipment(slot, pe.equipment()[slot]);
                }
            }
            com.CharunCore.server.world.entity.EntityManager.addEntity(m);
        }
    }

    /** Bug51: 收集 3x3 邻域内 terrain_adaptation != none 的结构片段并应用 Beardifier。 */
    private void applyBeardifier(WorldGenLevel level, Chunk chunk, int chunkX, int chunkZ) {
        com.CharunCore.server.worldgen.structure2.Beardifier.applyDensity(
            level, chunk, chunkX, chunkZ, collectRigids(chunkX, chunkZ, 0), collectJunctions(chunkX, chunkZ));
    }

    /** Bug21 定稿: 桩基必须在结构放置之后(结构模板会把显式 air 写进地形清掉地基)。 */
    private void applyBeardifierStubs(WorldGenLevel level, Chunk chunk, int chunkX, int chunkZ) {
        // DISABLED=不放结构: 没有结构地板可支撑, 桩基会把石柱填到真实地表之上
        // (抬高 heightmap), 使"去结构地形"测量失真 —— 直接跳过。
        if (com.CharunCore.server.worldgen.structure2.StructureManager2.DISABLED) return;
        java.util.List<com.CharunCore.server.worldgen.structure2.Beardifier.Rigid> rigids =
            collectRigids(chunkX, chunkZ, 0);
        if (rigids.isEmpty()) return;
        com.CharunCore.server.worldgen.structure2.Beardifier.applyStubs(
            level, chunk, chunkX, chunkZ, rigids, java.util.List.of());
    }

    /** 收集周围 ±8 区块已注册 start 的 rigid 片段(terrain_adaptation != none)。 */
    private java.util.List<com.CharunCore.server.worldgen.structure2.Beardifier.Rigid>
            collectRigids(int chunkX, int chunkZ, int pad) {
        com.CharunCore.server.worldgen.structure2.StructureManager2 mgr =
            com.CharunCore.server.worldgen.structure2.StructureManager2.getInstance();
        java.util.List<com.CharunCore.server.worldgen.structure2.Beardifier.Rigid> rigids = new java.util.ArrayList<>();
        int cMinX = chunkX << 4, cMinZ = chunkZ << 4;
        for (int wdx = -8; wdx <= 8; wdx++) {
            for (int wdz = -8; wdz <= 8; wdz++) {
                for (var start : mgr.getStartsForChunk(dimensionType, chunkX + wdx, chunkZ + wdz)) {
                    if (!(start instanceof com.CharunCore.server.worldgen.structure2.StructureStart ss)
                            || !ss.isValid()) continue;
                    com.CharunCore.server.worldgen.structure2.StructureRegistry.ConfiguredStructure cs =
                        com.CharunCore.server.worldgen.structure2.StructureRegistry.get(ss.getStructureId());
                    if (cs == null || "none".equals(cs.terrainAdaptation)) continue;
                    for (com.CharunCore.server.worldgen.structure2.PoolElementStructurePiece p : ss.getPieces()) {
                        if (!Boolean.getBoolean("charun.legacyRigidAllPieces")
                                && (p.getElement() == null
                                    || p.getElement().getProjection() != com.CharunCore.server.worldgen.structure2.Projection.RIGID)) {
                            continue;
                        }
                        com.CharunCore.server.worldgen.structure2.BoundingBox bb = p.getBoundingBox();
                        if (bb == null) continue;
                        if (bb.maxX < cMinX - 12 || bb.minX > cMinX + 27
                                || bb.maxZ < cMinZ - 12 || bb.minZ > cMinZ + 27) continue;
                        rigids.add(new com.CharunCore.server.worldgen.structure2.Beardifier.Rigid(
                            bb, cs.terrainAdaptation, p.getGroundLevelDelta()));
                    }
                }
            }
        }
        return rigids;
    }

    /** 收集周围 ±8 区块已注册 start 的 jigsaw junction。 */
    private java.util.List<com.CharunCore.server.worldgen.structure2.Beardifier.Junction>
            collectJunctions(int chunkX, int chunkZ) {
        com.CharunCore.server.worldgen.structure2.StructureManager2 mgr =
            com.CharunCore.server.worldgen.structure2.StructureManager2.getInstance();
        java.util.List<com.CharunCore.server.worldgen.structure2.Beardifier.Junction> junctions = new java.util.ArrayList<>();
        int cMinX = chunkX << 4, cMinZ = chunkZ << 4;
        for (int wdx = -8; wdx <= 8; wdx++) {
            for (int wdz = -8; wdz <= 8; wdz++) {
                for (var start : mgr.getStartsForChunk(dimensionType, chunkX + wdx, chunkZ + wdz)) {
                    if (!(start instanceof com.CharunCore.server.worldgen.structure2.StructureStart ss)
                            || !ss.isValid()) continue;
                    com.CharunCore.server.worldgen.structure2.StructureRegistry.ConfiguredStructure cs =
                        com.CharunCore.server.worldgen.structure2.StructureRegistry.get(ss.getStructureId());
                    if (cs == null || "none".equals(cs.terrainAdaptation)) continue;
                    for (com.CharunCore.server.worldgen.structure2.PoolElementStructurePiece p : ss.getPieces()) {
                        if (!Boolean.getBoolean("charun.legacyRigidAllPieces")
                                && (p.getElement() == null
                                    || p.getElement().getProjection() != com.CharunCore.server.worldgen.structure2.Projection.RIGID)) {
                            continue;
                        }
                        com.CharunCore.server.worldgen.structure2.BoundingBox bb = p.getBoundingBox();
                        if (bb == null) continue;
                        if (bb.maxX < cMinX - 12 || bb.minX > cMinX + 27
                                || bb.maxZ < cMinZ - 12 || bb.minZ > cMinZ + 27) continue;
                        for (var j : p.getJunctions()) {
                            junctions.add(new com.CharunCore.server.worldgen.structure2.Beardifier.Junction(
                                j.sourceX(), j.sourceGroundY(), j.sourceZ()));
                        }
                    }
                }
            }
        }
        return junctions;
    }

    private int[] computeTopSolidY(Chunk chunk) {
        // ★ 缓存：本方法每列从 MAX_Y 扫到 MIN_Y（256×384 = 98k 次 getBlock），
        //   而生成期会为「本区块 + 3×3 邻居」各调一次、邻居自己生成时再算一遍
        //   ⇒ 实测每区块 **9 次**、共 ~88 万次 getBlock。缓存后每区块 1 次。
        int[] cachedTop = chunk.getCachedTopSolidY();
        if (cachedTop != null) return cachedTop;
        int[] topSolidY = new int[256];
        java.util.Arrays.fill(topSolidY, MIN_Y - 1);
        int waterId = this.waterId;
        int lavaId = this.lavaId;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                for (int y = MAX_Y; y >= MIN_Y; y--) {
                    int b = chunk.getBlock(lx, y, lz);
                    if (b == 0 || b == waterId || b == lavaId) continue;
                    // Skip non-ground blocks (leaves, logs, plants from neighbor features)
                    // so topSolidY points to actual terrain surface, not floating decorations.
                    // 【性能】用预计算标记表替代 String.contains 热循环（行为不变）。
                    if (BlockStateHelper.isDecoration(b)) continue;
                    topSolidY[lz * 16 + lx] = y;
                    break;
                }
            }
        }
        chunk.setCachedTopSolidY(topSolidY);
        return topSolidY;
    }

    private int[] computeColBiome(Chunk chunk, int chunkX, int chunkZ, int[] topSolidY) {
        // 下界：原版 nether MultiNoise preset（temperature/vegetation 五点最近邻）；
        // 末地：原版 TheEndBiomeSource（主岛 64 区块半径内 + 岛屿高度函数分档）。
        if (dimensionType == DimensionType.THE_NETHER) {
            Climate.Sampler sampler = netherBiomeSource.createSampler(router);
            int[] b = new int[256];
            for (int lx = 0; lx < 16; lx++)
                for (int lz = 0; lz < 16; lz++) {
                    // Bug20: 地表规则用的列群系按该列地表高度采样(曾固定 quart y=8,
                    // 地表群系与实际方块带错位)。
                    int surfY = Math.max(MIN_Y, Math.min(MAX_Y - 1, topSolidY[lz * 16 + lx]));
                    b[lz * 16 + lx] = netherBiomeSource.getBiome(
                        ((chunkX << 4) + lx) >> 2, surfY >> 2, ((chunkZ << 4) + lz) >> 2, sampler);
                }
            return b;
        }
        if (dimensionType == DimensionType.THE_END) {
            int[] b = new int[256];
            java.util.Arrays.fill(b, endBiomeForChunk(chunkX, chunkZ));
            return b;
        }
        int[] colBiome = new int[256];
        int chunkMinX = chunkX * 16;
        int chunkMinZ = chunkZ * 16;
        Climate.Sampler climateSampler = biomeSource.createSampler(router);
        BiomeManager biomeManager =
            new BiomeManager(
                (qx, qy, qz) -> biomeSource.getBiome(qx, qy, qz, climateSampler),
                BiomeManager.obfuscateSeed(seedLo));
        // 【已尝试并回退】按 `(qx,qy,qz)` 缓存群系：实测**无收益**（45.7→45.9 ms）。
        //   原因：`BiomeManager.getBiome` 的 fuzzy 抖动让同一 quart 内的 16 列
        //   产生不同的最终采样坐标 ⇒ 缓存几乎不命中，还白付 HashMap 开销。
        //   群系这 30% 要压，得先确认 fuzzy 的输入到底是 quart 还是原始坐标。
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int colIdx = lz * 16 + lx;
                // ★【#46 续 15】biome 采样用的 y：
                //   原版特征放置的 `BiomeFilter` 在 **heightmap 之后** 求值，
                //   即用「该列地表高度」（水上=河床），**不是** SEA_LEVEL。
                //   `-Dcharun.biomeY=surface` 可切到「不夹 SEA_LEVEL」的版本做 A/B。
                int y;
                if ("surface".equals(System.getProperty("charun.biomeY", ""))) {
                    y = Math.max(MIN_Y, Math.min(MAX_Y - 1, topSolidY[colIdx]));
                } else {
                    y = Math.max(topSolidY[colIdx], SEA_LEVEL);
                }
                colBiome[colIdx] = biomeManager.getBiome(chunkMinX + lx, y, chunkMinZ + lz);
            }
        }
        return colBiome;
    }

    private Climate.Sampler cachedSamplerForTest;
    private BiomeManager featureBiomeManager;

    /**
     * 【#112 诊断】特征管线（`Biome` 放置修饰器）看到的三维群系 id。
     *
     * <p>`decorateStep` 传给 `FeaturePipeline` 的 `biomeAtXyz` 就是这个函数 ——
     * 用它和区块里存的群系（`Chunk.getBiome`）对比，可以判断
     * "biome 过滤器是否在误杀"（这会影响**所有**特征的数量）。
     *
     * @return -1 = 尚未初始化
     */
    public int featureBiomeAt(int x, int y, int z) {
        return featureBiomeManager == null ? -1 : featureBiomeManager.getBiome(x, y, z);
    }

    /**
     * ★★【#46 续 16】供特征放置使用的 **y 感知** 群系查询。
     *
     * <p>原版 `BiomeFilter`（`feg`）走 `WorldGenLevel.getBiome(BlockPos)`
     * → `BiomeManager.getBiome(x,y,z)`，**含 y**；而它排在 `heightmap` 之后，
     * 所以 y = 该列地表高度。项目原来只用 `colBiome`（按 `max(topSolidY, SEA_LEVEL)`
     * 预算的 (x,z)→id），**丢了 y** ⇒ fuzzy 抖动与 3D 噪声都算错，
     * 实测群系一致率只有 95.99%（同口径直接查询是 99.83%）。
     */
    private BiomeManager featureBiomeManager() {
        if (featureBiomeManager == null) {
            Climate.Sampler cs = biomeSource.createSampler(router);
            featureBiomeManager = new BiomeManager(
                (qx, qy, qz) -> biomeSource.getBiome(qx, qy, qz, cs),
                BiomeManager.obfuscateSeed(seedLo));
        }
        return featureBiomeManager;
    }

    /**
     * 测试用：**直接（非 fuzzy）**按 quart 坐标查询群系 id，与
     * {@code ChunkGenerator.createBiomes} 写进区块的 biome 数组同口径
     * （后者用的是 {@code biomeSource.getNoiseBiome(quart)}，**不经过**
     * {@code BiomeManager} 的 fuzzy 抖动）。
     */
    public int directQuartBiomeForTest(int quartX, int quartY, int quartZ) {
        if (cachedSamplerForTest == null) cachedSamplerForTest = biomeSource.createSampler(router);
        return biomeSource.getBiome(quartX, quartY, quartZ, cachedSamplerForTest);
    }

    public int[] computeColBiomeForTest(Chunk chunk) {
        return computeColBiome(chunk, chunk.getX(), chunk.getZ(), computeTopSolidY(chunk));
    }

    /** 按世界坐标查询该列的覆盖层生物群系 id (供 /locate 做结构合法性校验)。 */
    public int getColumnBiome(int blockX, int blockZ) {
        if (dimensionType == DimensionType.THE_NETHER) {
            return netherBiomeSource.getBiomeAt(router, blockX, SEA_LEVEL, blockZ);
        }
        if (dimensionType == DimensionType.THE_END) {
            return endBiomeForChunk(blockX >> 4, blockZ >> 4);
        }
        Climate.Sampler climateSampler = biomeSource.createSampler(router);
        BiomeManager biomeManager =
            new BiomeManager(
                (qx, qy, qz) -> biomeSource.getBiome(qx, qy, qz, climateSampler),
                BiomeManager.obfuscateSeed(seedLo));
        return biomeManager.getBiome(blockX, SEA_LEVEL, blockZ);
    }

    /**
     * 原版 TheEndBiomeSource.getNoiseBiome 逐值移植：
     * chunk 坐标 <=64 区块半径 -> the_end；其余采样 router.erosion()（即 cache2d(endIslands(0))，
     * 与决定岛屿实体位置的函数同源）按 列中心 (chunkX*2+1)*8 分档：
     *   >0.25 highlands, >=-0.0625 midlands, <-0.21875 small_islands, else barrens。
     */
    private transient java.util.Set<Long> strongholdRingCache;

    /** 原始气候采样（无 BiomeManager 四角模糊），用于特征 biome 过滤与诊断。 */
    public int getRawBiomeAt(int blockX, int blockY, int blockZ) {
        if (dimensionType == DimensionType.THE_NETHER) {
            return netherBiomeSource.getBiomeAt(router, blockX, blockY, blockZ);
        }
        if (dimensionType == DimensionType.THE_END) {
            return endBiomeForChunk(blockX >> 4, blockZ >> 4);
        }
        Climate.Sampler sampler = biomeSource.createSampler(router);
        return biomeSource.getBiome(blockX >> 2, blockY >> 2, blockZ >> 2, sampler);
    }

    /** 本世界种子下的要塞环带区块（原版 concentric_rings 定位）。 */
    boolean isStrongholdRingChunk(int chunkX, int chunkZ) {
        if (strongholdRingCache == null) {
            StructureSet set = StructureSet.get("strongholds");
            if (set == null || set.getRings() == null) return false;
            strongholdRingCache = new java.util.HashSet<>();
            // 显式传入本生成器的维度序号（要塞只应在主世界解析）——不依赖共享实例的可变状态。
            for (int[] cp : set.getRings().ringPositions(this.dimOrdinal, seedLo)) {
                strongholdRingCache.add(((long) cp[0] << 32) | (cp[1] & 0xFFFFFFFFL));
            }
        }
        long key = ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
        return strongholdRingCache.contains(key);
    }

    private int endBiomeForChunk(int chunkX, int chunkZ) {
        if ((long) chunkX * chunkX + (long) chunkZ * chunkZ <= 4096L) return 56;
        double d = router.erosion().compute(new DensityFunction.SinglePointContext(
            (chunkX * 2 + 1) * 8, 64, (chunkZ * 2 + 1) * 8));
        if (d > 0.25) return 17;      // end_highlands
        if (d >= -0.0625) return 18;  // end_midlands
        if (d < -0.21875) return 44;  // small_end_islands
        return 16;                    // end_barrens
    }

    private Chunk generateBaseNoCarvers(int chunkX, int chunkZ) {
        NoiseSettings settings = (dimensionType == DimensionType.THE_NETHER)
            ? NoiseSettings.NETHER
            : (dimensionType == DimensionType.THE_END)
            ? NoiseSettings.END : NoiseSettings.OVERWORLD;
        Chunk chunk = new Chunk(chunkX, chunkZ, MIN_Y, dimensionType.height >> 4);
        int cellCountXZ = 16 / settings.getCellWidth();
        int cellWidth = settings.getCellWidth();
        int cellHeight = settings.getCellHeight();
        int chunkMinX = chunkX * 16;
        int chunkMinZ = chunkZ * 16;

        NoiseChunk noiseChunk = new NoiseChunk(cellCountXZ, router,
                chunkMinX, chunkMinZ, settings,
                dimensionType == DimensionType.THE_NETHER,
                waterId, lavaId,
                SEA_LEVEL, LAVA_LEVEL,
                dimensionType == DimensionType.OVERWORLD, false, false);

        int[] topSolidY = new int[256];
        java.util.Arrays.fill(topSolidY, MIN_Y - 1);

        for (int cellY = noiseChunk.cellCountY - 1; cellY >= 0; cellY--) {
            int cellBlockY = (cellY + noiseChunk.cellNoiseMinY) * cellHeight;
            noiseChunk.updateForY(cellBlockY + cellHeight - 1, 1.0);
            for (int cellX = 0; cellX < cellCountXZ; cellX++) {
                int cellBlockX = chunkMinX + cellX * cellWidth;
                noiseChunk.updateForX(cellBlockX + cellWidth - 1, 1.0);
                for (int cellZ = 0; cellZ < cellCountXZ; cellZ++) {
                    int cellBlockZ = chunkMinZ + cellZ * cellWidth;
                    noiseChunk.updateForZ(cellBlockZ + cellWidth - 1, 1.0);
                    for (int yOff = cellHeight - 1; yOff >= 0; yOff--) {
                        int blockY = cellBlockY + yOff;
                        double yDelta = (double) yOff / cellHeight;
                        noiseChunk.updateForY(blockY, yDelta);
                        for (int xOff = 0; xOff < cellWidth; xOff++) {
                            int blockX = cellBlockX + xOff;
                            double xDelta = (double) xOff / cellWidth;
                            noiseChunk.updateForX(blockX, xDelta);
                            for (int zOff = 0; zOff < cellWidth; zOff++) {
                                int blockZ = cellBlockZ + zOff;
                                double zDelta = (double) zOff / cellWidth;
                                noiseChunk.updateForZ(blockZ, zDelta);
                                int lx = blockX & 15;
                                int lz = blockZ & 15;
                                int colIdx = lz * 16 + lx;
                                Integer state = noiseChunk.getInterpolatedState();
                                if (state == null) {
                                    chunk.setBlock(lx, blockY, lz, getDefaultBlockId());
                                    if (topSolidY[colIdx] < blockY) {
                                        topSolidY[colIdx] = blockY;
                                    }
                                } else if (state != 0) {
                                    chunk.setBlock(lx, blockY, lz, state);
                                    if (topSolidY[colIdx] < blockY) {
                                        topSolidY[colIdx] = blockY;
                                    }
                                }
                            }
                        }
                    }
                }
            }
            noiseChunk.swapSlices();
        }

        if (dimensionType == DimensionType.OVERWORLD) {
            Climate.Sampler climateSampler = biomeSource.createSampler(router);
            BiomeManager biomeManager =
                new BiomeManager(
                    (qx, qy, qz) -> biomeSource.getBiome(qx, qy, qz, climateSampler),
                    BiomeManager.obfuscateSeed(seedLo));
            int qxBase = QuartPos.fromBlock(chunkMinX);
            int qzBase = QuartPos.fromBlock(chunkMinZ);
            for (int sec = 0; sec < 24; sec++) {
                int qyBase = (MIN_Y + sec * 16) >> 2;
                for (int qy = 0; qy < 4; qy++) {
                    for (int qz = 0; qz < 4; qz++) {
                        for (int qx = 0; qx < 4; qx++) {
                            int biome = biomeSource.getBiome(qxBase + qx, qyBase + qy, qzBase + qz, climateSampler);
                            int blockY = (qyBase + qy) << 2;
                            chunk.setBiome(qx * 4, blockY, qz * 4, biome);
                        }
                    }
                }
            }
            var surfFactory = DensityFunction.NoiseHolder.sharedFactory();
            NormalNoise surfDepthNoise = new NormalNoise(surfFactory.fromHashOf("minecraft:surface"), NoiseParameters.get("minecraft:surface"));
            NormalNoise surfSecondaryNoise = new NormalNoise(surfFactory.fromHashOf("minecraft:surface_secondary"), NoiseParameters.get("minecraft:surface_secondary"));
            NormalNoise clayBandsNoise = new NormalNoise(surfFactory.fromHashOf("minecraft:clay_bands_offset"), NoiseParameters.get("minecraft:clay_bands_offset"));
            SurfaceSystem surfSys = new SurfaceSystem(
                OverworldSurfaceRules.overworld(),
                SEA_LEVEL, MIN_Y, settings.height(),
                surfDepthNoise, surfSecondaryNoise, clayBandsNoise,
                chunk, chunkX, chunkZ, biomeManager,
                (x, z) -> noiseChunk.preliminarySurfaceLevel(x, z),
                (x, z) -> {
                    int solid = topSolidY[(z & 15) * 16 + (x & 15)];
                    return solid > MIN_Y ? solid : SEA_LEVEL;
                });
            surfSys.buildSurface(chunk);
        } else {
            fillFixedBiomes(chunk, chunkX, chunkZ, settings.height());
            if (dimensionType == DimensionType.THE_NETHER) {
                buildNetherSurfaceSystem(chunk, chunkX, chunkZ, settings.height(), topSolidY)
                    .buildSurface(chunk);
            }
        }

        return chunk;
    }

    /**
     * 下界/末地群系填充：
     * - 下界：原版 nether preset MultiNoise，逐 quart 列采样（噪声为 2D，纵向不变）。
     * - 末地：原版 TheEndBiomeSource 阈值（见 endBiomeForChunk），原版粒度即按 16×16 列。
     * biome id 取自 dumped_registries/reg_1.bin：
     *   2 basalt_deltas, 7 crimson_forest, 16 end_barrens, 17 end_highlands,
     *   18 end_midlands, 34 nether_wastes, 44 small_end_islands, 49 soul_sand_valley,
     *   56 the_end, 59 warped_forest
     */
    private void fillFixedBiomes(Chunk chunk, int chunkX, int chunkZ, int height) {
        if (dimensionType == DimensionType.THE_NETHER) {
            // Bug20: 原版下界群系是 3D 的(nether preset temperature 带 y 偏移 -7, 群系随高度变化:
            // 玄武岩三角洲成片悬空/诡异森林贴顶)。曾固定在 quart y=8 采样 -> 整列同群系,
            // 下界观感与原版差异明显。改为逐 quart 全高度采样。
            Climate.Sampler sampler = netherBiomeSource.createSampler(router);
            int qxBase = (chunkX << 4) >> 2, qzBase = (chunkZ << 4) >> 2;
            int sections = height >> 4;
            for (int sec = 0; sec < sections; sec++) {
                for (int qy = 0; qy < 4; qy++) {
                    int blockY = MIN_Y + sec * 16 + qy * 4;
                    int qyQ = blockY >> 2;
                    for (int qz = 0; qz < 4; qz++)
                        for (int qx = 0; qx < 4; qx++)
                            chunk.setBiome(qx * 4, blockY, qz * 4,
                                netherBiomeSource.getBiome(qxBase + qx, qyQ, qzBase + qz, sampler));
                }
            }
            return;
        }
        if (dimensionType != DimensionType.THE_END) return;

        int biome = endBiomeForChunk(chunkX, chunkZ);
        int sections = height >> 4;
        for (int sec = 0; sec < sections; sec++) {
            for (int qy = 0; qy < 4; qy++) {
                int blockY = MIN_Y + sec * 16 + qy * 4;
                for (int qz = 0; qz < 4; qz++) {
                    for (int qx = 0; qx < 4; qx++) {
                        chunk.setBiome(qx * 4, blockY, qz * 4, biome);
                    }
                }
            }
        }
    }

    /**
     * 【性能诊断包装】只用于把群系采样的未命中**归属**到 base 生成
     * （`MultiNoiseBiomeSource.BASE_MISSES`），不影响生成结果。
     */
    private Chunk generateBase(int chunkX, int chunkZ) {
        boolean[] inBase = com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource.IN_BASE.get();
        inBase[0] = true;
        try {
            return generateBase0(chunkX, chunkZ);
        } finally {
            inBase[0] = false;
        }
    }

    private Chunk generateBase0(int chunkX, int chunkZ) {
        if (countBase) baseCalls.incrementAndGet();
        NoiseSettings settings = (dimensionType == DimensionType.THE_NETHER)
            ? NoiseSettings.NETHER
            : (dimensionType == DimensionType.THE_END)
            ? NoiseSettings.END : NoiseSettings.OVERWORLD;
        Chunk chunk = new Chunk(chunkX, chunkZ, MIN_Y, dimensionType.height >> 4);
        // Bug57/58: 生成期必须立刻设置维度 —— 曾等 generate() 返回后才由 WorldManager 赋值,
        // 生成期创建的末地水晶等实体 dim 全为默认 OVERWORLD -> 水晶刷进主世界。
        chunk.dim = dimensionType;
        int cellCountXZ = 16 / settings.getCellWidth();
        int cellWidth = settings.getCellWidth();
        int cellHeight = settings.getCellHeight();

        int chunkMinX = chunkX * 16;
        int chunkMinZ = chunkZ * 16;

        long t0 = profiling ? System.nanoTime() : 0;

        NoiseChunk noiseChunk = new NoiseChunk(cellCountXZ, router,
                chunkMinX, chunkMinZ, settings,
                dimensionType == DimensionType.THE_NETHER,
                waterId, lavaId,
                SEA_LEVEL, LAVA_LEVEL,
                dimensionType == DimensionType.OVERWORLD, false, false);
        // 留存含水层供后续雕刻阶段使用(见 aquiferByChunk 注释)
        if (noiseChunk.aquifer != null) {
            aquiferByChunk.put(WorldGenLevel.key(chunkX, chunkZ), noiseChunk.aquifer);
        }

        int minBlockX = chunkMinX;
        int minBlockZ = chunkMinZ;

        int[] topSolidY = new int[256];
        int[] topBlockY = new int[256];
        double[] topTemp = new double[256];
        double[] topVeg = new double[256];
        int[] colBiome = new int[256];
        Arrays.fill(topSolidY, MIN_Y - 1);
        Arrays.fill(topBlockY, MIN_Y - 1);

        noiseChunk.initializeForFirstCellX();

        long t1 = profiling ? System.nanoTime() : 0;

        for (int cellX = 0; cellX < cellCountXZ; cellX++) {
            noiseChunk.advanceCellX(cellX);

            for (int cellZ = 0; cellZ < cellCountXZ; cellZ++) {
                for (int cellY = noiseChunk.cellCountY - 1; cellY >= 0; cellY--) {
                    noiseChunk.selectCellYZ(cellY, cellZ);

                    int cellBlockY = (cellY + noiseChunk.cellNoiseMinY) * cellHeight;

                    for (int yOff = cellHeight - 1; yOff >= 0; yOff--) {
                        int blockY = cellBlockY + yOff;
                        double yDelta = (double) yOff / cellHeight;
                        noiseChunk.updateForY(blockY, yDelta);

                        for (int xOff = 0; xOff < cellWidth; xOff++) {
                            int blockX = minBlockX + cellX * cellWidth + xOff;
                            double xDelta = (double) xOff / cellWidth;
                            noiseChunk.updateForX(blockX, xDelta);

                            for (int zOff = 0; zOff < cellWidth; zOff++) {
                                int blockZ = minBlockZ + cellZ * cellWidth + zOff;
                                double zDelta = (double) zOff / cellWidth;
                                noiseChunk.updateForZ(blockZ, zDelta);

                                int lx = blockX & 15;
                                int lz = blockZ & 15;
                                int colIdx = lz * 16 + lx;

                                Integer state = noiseChunk.getInterpolatedState();
                                if (state == null) {
                                    chunk.setBlock(lx, blockY, lz, getDefaultBlockId());
                                    if (topSolidY[colIdx] < blockY) {
                                        topSolidY[colIdx] = blockY;
                                        topTemp[colIdx] = router.temperature().compute(noiseChunk);
                                        topVeg[colIdx] = router.vegetation().compute(noiseChunk);
                                    }
                                    if (topBlockY[colIdx] < blockY) topBlockY[colIdx] = blockY;
                                } else if (state != 0) {
                                    chunk.setBlock(lx, blockY, lz, state);
                                    if (topBlockY[colIdx] < blockY) topBlockY[colIdx] = blockY;
                                }
                            }
                        }
                    }
                }
            }

            noiseChunk.swapSlices();
        }

        noiseChunk.stopInterpolation();

        long t2 = profiling ? System.nanoTime() : 0;

        Climate.Sampler climateSampler = biomeSource.createSampler(router);
        BiomeManager biomeManager =
            new BiomeManager(
                (qx, qy, qz) -> biomeSource.getBiome(qx, qy, qz, climateSampler),
                BiomeManager.obfuscateSeed(seedLo));

        int qxBase = QuartPos.fromBlock(chunkMinX);
        int qzBase = QuartPos.fromBlock(chunkMinZ);
        if (dimensionType == DimensionType.OVERWORLD) {
            for (int sec = 0; sec < 24; sec++) {
                int qyBase = (MIN_Y + sec * 16) >> 2;
                for (int qy = 0; qy < 4; qy++) {
                    for (int qz = 0; qz < 4; qz++) {
                        for (int qx = 0; qx < 4; qx++) {
                            int biome = biomeSource.getBiome(qxBase + qx, qyBase + qy, qzBase + qz, climateSampler);
                            int blockY = (qyBase + qy) << 2;
                            chunk.setBiome(qx * 4, blockY, qz * 4, biome);
                        }
                    }
                }
            }
        } else {
            fillFixedBiomes(chunk, chunkX, chunkZ, settings.height());
        }

        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int colIdx = lz * 16 + lx;
                // ★【#46 续 15】biome 采样用的 y：
                //   原版特征放置的 `BiomeFilter` 在 **heightmap 之后** 求值，
                //   即用「该列地表高度」（水上=河床），**不是** SEA_LEVEL。
                //   `-Dcharun.biomeY=surface` 可切到「不夹 SEA_LEVEL」的版本做 A/B。
                int y;
                if ("surface".equals(System.getProperty("charun.biomeY", ""))) {
                    y = Math.max(MIN_Y, Math.min(MAX_Y - 1, topSolidY[colIdx]));
                } else {
                    y = Math.max(topSolidY[colIdx], SEA_LEVEL);
                }
                colBiome[colIdx] = biomeManager.getBiome(chunkMinX + lx, y, chunkMinZ + lz);
            }
        }

        long t3 = profiling ? System.nanoTime() : 0;

        // SurfaceRules DSL 表面系统
        var surfFactory = DensityFunction.NoiseHolder.sharedFactory();
        NormalNoise surfDepthNoise = new NormalNoise(surfFactory.fromHashOf("minecraft:surface"), NoiseParameters.get("minecraft:surface"));
        NormalNoise surfSecondaryNoise = new NormalNoise(surfFactory.fromHashOf("minecraft:surface_secondary"), NoiseParameters.get("minecraft:surface_secondary"));
        NormalNoise clayBandsNoise = new NormalNoise(surfFactory.fromHashOf("minecraft:clay_bands_offset"), NoiseParameters.get("minecraft:clay_bands_offset"));
        SurfaceSystem surfSys = new SurfaceSystem(
            OverworldSurfaceRules.overworld(),
            SEA_LEVEL, MIN_Y, settings.height(),
            surfDepthNoise, surfSecondaryNoise, clayBandsNoise,
            chunk, chunkX, chunkZ, biomeManager,
            (x, z) -> noiseChunk.preliminarySurfaceLevel(x, z),
            (x, z) -> {
                int solid = topSolidY[(z & 15) * 16 + (x & 15)];
                return solid > MIN_Y ? solid : SEA_LEVEL;
            });
        if (dimensionType == DimensionType.OVERWORLD) {
        surfSys.buildSurface(chunk);
        } else if (dimensionType == DimensionType.THE_NETHER) {
            // 原版 noise_settings/nether.json surface_rule 全量移植（基岩顶底梯度/玄武岩三角洲/
            // 灵魂沙峡谷/绯红诡异森林 nylium/下界荒地砾石与灵魂沙带/y<32 熔岩坑）。
            buildNetherSurfaceSystem(chunk, chunkX, chunkZ, settings.height(), topSolidY)
                .buildSurface(chunk);
        }

        long t4 = profiling ? System.nanoTime() : 0;

        long t4b = profiling ? System.nanoTime() : 0;

        // 洞穴/峡谷雕刻 — 原版遍历 17×17 邻居区块，用 LegacyRandomSource + setLargeFeatureSeed
        // [原版化迁移] 雕刻移至 generate() 特征阶段（FeatureDecoration.carveOverworld）
        // Bug46: 散矿同样移至 generate() 雕刻之后(原版 ore 是 feature 阶段放置,
        // 曾在雕刻前放置 -> 挖洞后煤/金/钻石等矿残留悬空在洞穴里)。

        if (profiling) {
            profNoiseChunk += t1 - t0;
            profLoop += t2 - t1;
            profBiome += t3 - t2;
            profSurface += t4 - t3;
            profDeepBed += t4b - t4;
            profCarve += (profiling ? System.nanoTime() : 0) - t4b;
            profOre += 0;
        }

        return chunk;
    }



    // biome ID constants matching json/1.21.11/biomes.json
    private static final int B_BADLANDS = 0;
    private static final int B_BAMBOO_JUNGLE = 1;
    private static final int B_BEACH = 3;
    private static final int B_BIRCH_FOREST = 4;
    private static final int B_COLD_OCEAN = 6;
    private static final int B_DARK_FOREST = 8;
    private static final int B_DEEP_COLD_OCEAN = 9;
    private static final int B_DEEP_FROZEN_OCEAN = 11;
    private static final int B_DEEP_LUKEWARM_OCEAN = 12;
    private static final int B_DESERT = 14;
    private static final int B_ERODED_BADLANDS = 19;
    private static final int B_FLOWER_FOREST = 20;
    private static final int B_FOREST = 21;
    private static final int B_FROZEN_OCEAN = 22;
    private static final int B_FROZEN_PEAKS = 23;
    private static final int B_CHERRY_GROVE = 5;

    private static final int B_FROZEN_RIVER = 24;
    private static final int B_GROVE = 25;
    private static final int B_ICE_SPIKES = 26;
    private static final int B_JAGGED_PEAKS = 27;
    private static final int B_JUNGLE = 28;
    private static final int B_LUKEWARM_OCEAN = 29;
    private static final int B_MANGROVE_SWAMP = 31;
    private static final int B_MEADOW = 32;
    private static final int B_MUSHROOM_FIELDS = 33;
    private static final int B_OLD_GROWTH_BIRCH_FOREST = 36;
    private static final int B_OLD_GROWTH_PINE_TAIGA = 37;
    private static final int B_OLD_GROWTH_SPRUCE_TAIGA = 38;
    private static final int B_PALE_GARDEN = 39;
    private static final int B_PLAINS = 40;
    private static final int B_RIVER = 41;
    private static final int B_SAVANNA = 42;
    private static final int B_SAVANNA_PLATEAU = 43;
    private static final int B_SNOWY_BEACH = 45;
    private static final int B_SNOWY_PLAINS = 46;
    private static final int B_SNOWY_SLOPES = 47;
    private static final int B_SNOWY_TAIGA = 48;
    private static final int B_SPARSE_JUNGLE = 50;
    private static final int B_STONY_PEAKS = 51;
    private static final int B_STONY_SHORE = 52;
    private static final int B_SUNFLOWER_PLAINS = 53;
    private static final int B_SWAMP = 54;
    private static final int B_TAIGA = 55;
    private static final int B_WARM_OCEAN = 58;
    private static final int B_WINDSWEPT_FOREST = 60;
    private static final int B_WINDSWEPT_GRAVELLY_HILLS = 61;
    private static final int B_WINDSWEPT_HILLS = 62;
    private static final int B_WINDSWEPT_SAVANNA = 63;
    private static final int B_WOODED_BADLANDS = 64;

    /** 原版 ore_emerald 仅登记在这 10 个群系的特征表里(json/minecraft/worldgen/biome/*.json)。 */
    private static final int[] EMERALD_BIOMES = {
        B_CHERRY_GROVE, B_FROZEN_PEAKS, B_GROVE, B_JAGGED_PEAKS, B_MEADOW,
        B_SNOWY_SLOPES, B_STONY_PEAKS, B_WINDSWEPT_FOREST,
        B_WINDSWEPT_GRAVELLY_HILLS, B_WINDSWEPT_HILLS,
    };

    static boolean hasEmeraldBiome(int[] colBiome) {
        for (int b : colBiome) {
            for (int e : EMERALD_BIOMES) if (b == e) return true;
        }
        return false;
    }


    private static java.util.Map<String, StructureSet> cachedStructureSets;

    // 维度守卫按结构 id 判断（json 文件名），不能按 type：
    // fortress.json type=minecraft:fortress、bastion_remnant.json type=minecraft:jigsaw，
    // 用 type 字面量匹配 nether_fortress/bastion_remnant 会永不命中 → 下界要塞/堡垒不生成。
    public int structureBiomeAt(StructureRegistry.ConfiguredStructure cs, int centerX, int centerZ, int surfaceBiome) {
        if (Boolean.getBoolean("charun.legacyStructureBiome")) {
            if (dimensionType == DimensionType.OVERWORLD
                    && cs.isJigsaw() && !cs.projectStartToHeightmap && cs.startHeightMax < 0) {
                return getRawBiomeAt(centerX, cs.startHeightMin, centerZ);
            }
            return surfaceBiome;
        }
        if (dimensionType != DimensionType.THE_END
                && cs.isJigsaw() && !cs.projectStartToHeightmap) {
            return getRawBiomeAt(centerX, cs.startHeightMin, centerZ);
        }
        return surfaceBiome;
    }

    /** 对齐原版 ChunkGenerator.createStructures 的结构集权重抽取：未通过维度/群系门禁时剔除并重掷，而非预先过滤再掷骰。 */
    private StructureSelectionEntry pickStructureFromSet(
            StructureSet set, int chunkX, int chunkZ, int chunkBiome, RandomSource picker) {
        java.util.List<StructureSelectionEntry> entries = set.getStructures();
        if (entries.isEmpty()) return null;
        int centerX = (chunkX << 4) + 8;
        int centerZ = (chunkZ << 4) + 8;

        if (Boolean.getBoolean("charun.legacyStructurePick")) {
            int totalWeight = 0;
            for (StructureSelectionEntry e : entries) {
                StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(e.structureId());
                if (cs == null || !isStructureAllowed(cs.id)) continue;
                Set<Integer> biomes = BiomeTagResolver.getBiomesForStructure(cs.biomesTag);
                if (!biomes.contains(structureBiomeAt(cs, centerX, centerZ, chunkBiome))) continue;
                totalWeight += e.weight();
            }
            if (totalWeight <= 0) return null;
            int roll = picker.nextInt(totalWeight);
            int acc = 0;
            for (StructureSelectionEntry e : entries) {
                StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(e.structureId());
                if (cs == null || !isStructureAllowed(cs.id)) continue;
                Set<Integer> biomes = BiomeTagResolver.getBiomesForStructure(cs.biomesTag);
                if (!biomes.contains(structureBiomeAt(cs, centerX, centerZ, chunkBiome))) continue;
                acc += e.weight();
                if (roll < acc) return e;
            }
            return null;
        }

        if (entries.size() == 1) {
            StructureSelectionEntry e = entries.get(0);
            StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(e.structureId());
            if (cs == null || !isStructureAllowed(cs.id)) return null;
            Set<Integer> biomes = BiomeTagResolver.getBiomesForStructure(cs.biomesTag);
            return biomes.contains(structureBiomeAt(cs, centerX, centerZ, chunkBiome)) ? e : null;
        }

        java.util.List<StructureSelectionEntry> pool = new java.util.ArrayList<>(entries);
        int totalWeight = 0;
        for (StructureSelectionEntry e : pool) totalWeight += e.weight();
        while (!pool.isEmpty() && totalWeight > 0) {
            int roll = picker.nextInt(totalWeight);
            int idx = 0;
            int rem = roll;
            for (; idx < pool.size(); idx++) {
                rem -= pool.get(idx).weight();
                if (rem < 0) break;
            }
            if (idx >= pool.size()) idx = pool.size() - 1;
            StructureSelectionEntry cand = pool.get(idx);
            StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(cand.structureId());
            if (cs != null && isStructureAllowed(cs.id)) {
                Set<Integer> biomes = BiomeTagResolver.getBiomesForStructure(cs.biomesTag);
                if (biomes.contains(structureBiomeAt(cs, centerX, centerZ, chunkBiome))) {
                    return cand;
                }
            }
            pool.remove(idx);
            totalWeight -= cand.weight();
        }
        return null;
    }

    public boolean isStructureAllowed(String id) {
        return switch (dimensionType) {
            case THE_END -> id.equals("end_city");
            case THE_NETHER -> id.equals("nether_fossil") || id.equals("ruined_portal_nether")
                || id.equals("fortress") || id.equals("bastion_remnant");
            default -> !id.equals("end_city") && !id.equals("nether_fossil")
                && !id.equals("ruined_portal_nether")
                && !id.equals("fortress") && !id.equals("bastion_remnant");
        };
    }

    /** 中心 4x4 列中位数表面高度（抗极端值，避免浮空/埋地）。 */
    private int medianSurface(int chunkX, int chunkZ, int[] topSolidY) {
        int[] samples = new int[16];
        int si = 0;
        for (int dx = 6; dx <= 9; dx++) {
            for (int dz = 6; dz <= 9; dz++) {
                int ci = dz * 16 + dx;
                samples[si++] = (ci < topSolidY.length) ? topSolidY[ci] + 1 : 64;
            }
        }
        java.util.Arrays.sort(samples);
        return samples[si / 2];
    }

    /** 提前注册本区块潜在 jigsaw 结构 start（在 placeFeatures 前），供所有 chunk 放置时命中。 */
    /** 【#166】结构地形高度回退到"按需生成 base"的次数（诊断用）。 */
    public static long HEIGHT_FALLBACK = 0;

    private void registerStructuresForChunk(Chunk chunk, int chunkX, int chunkZ, int[] topSolidY,
                                            java.util.Map<Long, Chunk> window) {
        StructureManager2 mgr =
            StructureManager2.getInstance();
        if (cachedStructureSets == null) {
            cachedStructureSets = StructureSet.loadAll();
        }
        int medianSurfaceY = medianSurface(chunkX, chunkZ, topSolidY);
        final int finalMedian = medianSurfaceY;
        // 【修复 #19】terrainHeightAt 此前**只认锚点那一个区块**的 topSolidY，
        // 其余一律塌缩成 finalMedian —— 而村庄横跨 ~7 个区块（size=6），于是除中心外的
        // 所有片段都拿到同一个常量 Y，必然"整村挤在同一平面"，再叠加起伏地形就表现为
        // 有的嵌地、有的浮空。
        // 然而此刻 3x3 邻域区块**已经全部 generateBase 完毕并存于 window**（见上文构造），
        // 真实地形数据就在手边。这里改为：优先从 window 里对应区块读取其上表面，
        // 读不到（超出 3x3）才退回锚点中位数。
        final int ccx = chunkX, ccz = chunkZ;
        final java.util.Map<Long, int[]> neighborCols = new java.util.HashMap<>();
        java.util.function.IntBinaryOperator terrainHeightAt = (lx, lz) -> {
            int wcx = lx >> 4, wcz = lz >> 4;
            if (wcx == ccx && wcz == ccz) {
                int ci = (lz & 15) * 16 + (lx & 15);
                return (ci >= 0 && ci < topSolidY.length) ? topSolidY[ci] + 1 : finalMedian;
            }
            long nk = WorldGenLevel.key(wcx, wcz);
            int[] cols = neighborCols.get(nk);
            if (cols == null) {
                Chunk nc = window.get(nk);
                cols = (nc != null) ? computeTopSolidY(nc) : null;
                neighborCols.put(nk, cols);
            }
            if (cols == null) {
                // ★★★【#166】**结构地形适配的关键补齐**：村庄横跨 7×7 区块，3×3 窗口只覆盖中心，
                //   外围列原来一律退回 `finalMedian`（常量）⇒ 整村被压成同一平面，在起伏地形上
                //   表现为"要么嵌进山体（挖空地皮）、要么浮空"。
                //   这里对窗口外的列**按需生成 base 地形**（`generateBaseOnly` 走 `chunkCache`，
                //   玩家后续走到那里时这份 base 会被直接复用，不是白做），取该列真实顶面。
                Chunk nc2 = null;
                try {
                    nc2 = generateBaseOnly(wcx, wcz);
                } catch (Throwable ignored) { }
                if (nc2 != null) {
                    cols = computeTopSolidY(nc2);
                    HEIGHT_FALLBACK++;
                }
                neighborCols.put(nk, cols);
                if (cols == null) return finalMedian;
            }
            int ci = (lz & 15) * 16 + (lx & 15);
            return (ci >= 0 && ci < cols.length && cols[ci] >= MIN_Y) ? cols[ci] + 1 : finalMedian;
        };
        int[] allBiomes = computeColBiome(chunk, chunkX, chunkZ, topSolidY);
        int chunkBiome = allBiomes[8 + 8 * 16];

        for (StructureSet set : cachedStructureSets.values()) {
            if (set == null || set.getPlacementLike() == null) continue;
            // 【修复 #41】原为 `if (set.getRings() != null) continue;` —— 注释说"要塞走专用
            // 环带管线"，但那个管线只预热位置缓存、**从无放置逻辑**：要塞在 register 与
            // place 两处都被跳过，`cs.id.equals("stronghold")` 的注册分支成了不可达死代码。
            // 现象即"locate 能定位(位置表正确: 128 座/环带分布精确)但世界里不生成"。
            // 现改为：要塞与普通 random_spread 一样进入通用管线 —— `getPlacementLike()`
            // 对 rings 返回同一张位置表，`isStructureChunk` 与 locate 完全同源。
            if (!set.getPlacementLike().isStructureChunk(seedLo, chunkX, chunkZ)) continue;

            RandomSource picker =
                StructurePlacementMath
                    .withLargeFeatureSeed(seedLo, chunkX, chunkZ);

            StructureSelectionEntry chosen =
                pickStructureFromSet(set, chunkX, chunkZ, chunkBiome, picker);
            if (chosen == null) continue;

            StructureRegistry.ConfiguredStructure cs =
                StructureRegistry.get(chosen.structureId());
            if (cs == null) continue;

            int centerX = (chunkX << 4) + 8;
            int centerZ = (chunkZ << 4) + 8;

            // 【#42】废弃矿井的 start **不在这里注册** —— 改由 registerFarSeedStarts 统一注册。
            //
            // 原因：矿井分件最大延伸实测达 ~7 区块（跨度 116 格），而本方法只预注册
            // 当前区块 + 3x3 邻居。若某个落在矿井包围盒内的区块**先于锚点区块**生成，
            // 此刻 start 尚未注册 → getStartsIntersecting 找不到它 → 该区块内的分件
            // 永久缺失（featuresDone 缓存），表现为"矿井碎片化、互不连接"。
            // 实测对照：同一片 14x14 区域正序 vs 逆序生成，箱子 2 vs 5、蛛网 0 vs 3。
            //
            // 单一注册路径的另一个好处：mesa 变体由**被选中的结构 id**决定
            // （原版即 mineshaft / mineshaft_mesa 两个结构），不再依赖第二条群系来源
            // （旧代码用 chunk.getBiome(8,8) 判 mesa、用 computeColBiome 判群系门，
            //  两者可能不一致 → 恶地矿井木料用错）。
            if (cs.id.equals("fortress")) {
                // 【#31 修复】种子与起点按原版：`new evp(new eur(0L)).c(levelSeed, cx, cz)`，
                // 起点 = chunkPos.getBlockX(2)/getBlockZ(2)。**不是** picker.nextLong()。
                mgr.addStart(dimensionType, chunkX, chunkZ,
                    ProceduralStructureStart.fortress(seedLo, chunkX, chunkZ,
                        cs.id, chunkX, chunkZ));
                continue;
            }
            if (cs.id.equals("end_city")) {
                long sSeed = picker.nextLong();
                if (!Boolean.getBoolean("charun.legacyStructurePick") && medianSurfaceY + 1 < 60) {
                    continue;
                }
                if (Boolean.getBoolean("charun.legacyStructurePick")) {
                    mgr.addStart(dimensionType, chunkX, chunkZ,
                        ProceduralStructureStart.endCity(sSeed, centerX, medianSurfaceY + 1,
                            centerZ, cs.id, chunkX, chunkZ));
                } else {
                    com.CharunCore.server.world.gen.WorldgenRandom ecr =
                        new com.CharunCore.server.world.gen.WorldgenRandom(new com.CharunCore.server.world.gen.LegacyRandomSource(0L));
                    ecr.setLargeFeatureSeed(seedLo, chunkX, chunkZ);
                    com.CharunCore.server.worldgen.structure2.Rotation eRot =
                        com.CharunCore.server.worldgen.structure2.Rotation.random(ecr);
                    mgr.addStart(dimensionType, chunkX, chunkZ,
                        ProceduralStructureStart.endCity(ecr, eRot, (chunkX << 4) + 7, medianSurfaceY + 1,
                            (chunkZ << 4) + 7, cs.id, chunkX, chunkZ));
                }
                continue;
            }
            if (cs.id.equals("stronghold")) {
                if (Boolean.getBoolean("charun.legacyStrongholdRng")) {
                    long sSeed = picker.nextLong();
                    int startY = medianSurfaceY - 25;
                    mgr.addStart(dimensionType, chunkX, chunkZ,
                        ProceduralStructureStart.stronghold(sSeed,
                            centerX, startY, centerZ, cs.id, chunkX, chunkZ));
                } else {
                    mgr.addStart(dimensionType, chunkX, chunkZ,
                        ProceduralStructureStart.strongholdFromLevelSeed(seedLo, cs.id, chunkX, chunkZ));
                }
                continue;
            }
            if (!cs.isJigsaw() || cs.startPool == null) {
                if (!Boolean.getBoolean("charun.legacyFarStructWindow")) {
                    RecordedWorldGenLevel recLevel = new RecordedWorldGenLevel(chunkX, chunkZ, seedLo, SEA_LEVEL, MIN_Y,
                        dimensionType == DimensionType.THE_NETHER ? NoiseSettings.NETHER.height()
                            : (dimensionType == DimensionType.THE_END ? NoiseSettings.END.height() : NoiseSettings.OVERWORLD.height()));
                    NonJigsawPlacer.place(recLevel, cs.id, cs.type, chunkX, chunkZ, centerX, centerZ, medianSurfaceY, picker);
                    int njPieces = NonJigsawPlacer.consumeLastPieceCount();
                    com.CharunCore.server.worldgen.structure2.StructureStartLike njStart =
                        recLevel.toStart(cs.id, chunkX, chunkZ, njPieces);
                    if (njStart != null) {
                        mgr.addStart(dimensionType, chunkX, chunkZ, njStart);
                    }
                }
                continue;
            }

            int surfaceY = medianSurfaceY;
            int heightY;
            if (cs.projectStartToHeightmap) {
                heightY = surfaceY + cs.startHeightMin;
            } else if ("uniform".equals(cs.startHeightType)) {
                int range = cs.startHeightMax - cs.startHeightMin + 1;
                heightY = cs.startHeightMin + (range > 0 ? picker.nextInt(range) : 0);
            } else {
                heightY = cs.startHeightMin;
            }
            long structSeed = picker.nextLong();
            boolean terrainAdaptive = Boolean.getBoolean("charun.legacyTerrainAdaptive")
                    && "beard_thin".equals(cs.terrainAdaptation);
            com.CharunCore.server.world.gen.WorldgenRandom jRng =
                new com.CharunCore.server.world.gen.WorldgenRandom(new com.CharunCore.server.world.gen.LegacyRandomSource(0L));
            jRng.setLargeFeatureSeed(seedLo, chunkX, chunkZ);
            java.util.List<PoolElementStructurePiece> pieces =
                Boolean.getBoolean("charun.legacyJigsawSeed")
                ? JigsawPlacement.addPieces(
                    mgr.getTemplateManager(), cs.startPool, cs.size, cs.maxDistance,
                    centerX, heightY, centerZ, heightY, structSeed, terrainHeightAt,
                    com.CharunCore.server.worldgen.structure2.PoolAliases.resolve(cs.poolAliases, picker),
                    terrainAdaptive)
                : JigsawPlacement.addPieces(
                    mgr.getTemplateManager(), cs.startPool, cs.size, cs.maxDistance,
                    chunkX << 4, heightY, chunkZ << 4, heightY, jRng, terrainHeightAt,
                    com.CharunCore.server.worldgen.structure2.PoolAliases.resolve(cs.poolAliases, jRng),
                    terrainAdaptive, cs.useExpansionHack);
            if (pieces == null || pieces.isEmpty()) continue;
            mgr.addStart(dimensionType, chunkX, chunkZ,
                new StructureStart(
                    chosen.structureId(), chunkX, chunkZ, pieces));
        }
    }

    /** 通用远窗口结构注册：枚举附近可能影响当前区块的锚点（按结构集合最大跨度取半径，仅对 isStructureChunk 命中的稀疏锚点建 start）。 */
    private void registerFarAllStarts(int chunkX, int chunkZ) {
        StructureManager2 mgr = StructureManager2.getInstance();
        if (cachedStructureSets == null) cachedStructureSets = StructureSet.loadAll();

        for (StructureSet set : cachedStructureSets.values()) {
            if (set == null || set.getPlacementLike() == null) continue;
            int radius = farSetRadius(set);
            if (radius <= 1) continue;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) continue;
                    int ax = chunkX + dx, az = chunkZ + dz;
                    if (!set.getPlacementLike().isStructureChunk(seedLo, ax, az)) continue;
                    if (mgr.isAnchorRegistered(dimensionType, ax, az)) continue;
                    var lock = mgr.lockForAnchor(dimensionType, ax, az);
                    lock.lock();
                    try {
                        if (mgr.isAnchorRegistered(dimensionType, ax, az)) continue;
                        Chunk nc = generateBaseOnly(ax, az);
                        registerStructuresForChunk(nc, ax, az, computeTopSolidY(nc),
                            java.util.Map.of(WorldGenLevel.key(ax, az), nc));
                        mgr.markAnchorRegistered(dimensionType, ax, az);
                    } finally {
                        lock.unlock();
                    }
                }
            }
        }
    }

    private int farSetRadius(StructureSet set) {
        int r = 0;
        for (StructureSelectionEntry e : set.getStructures()) {
            String id = e.structureId();
            if (!isStructureAllowed(id)) continue;
            if (id.equals("fortress") || id.equals("mineshaft") || id.equals("mineshaft_mesa")) continue;
            int sr = switch (id) {
                case "ancient_city", "trial_chambers", "stronghold" -> 8;
                case "end_city", "bastion_remnant" -> 6;
                case "village_plains", "village_desert", "village_savanna", "village_snowy", "village_taiga" -> 6;
                case "pillager_outpost", "trail_ruins", "woodland_mansion" -> 5;
                case "monument" -> 3;
                default -> 2;
            };
            if (sr > r) r = sr;
        }
        return r;
    }

    private static final class RecordedWorldGenLevel extends WorldGenLevel {
        private record RecBlock(int x, int y, int z, int stateId) {}
        private record RecBe(int x, int y, int z, org.cloudburstmc.nbt.NbtMap nbt) {}
        private final java.util.List<RecBlock> blocks = new java.util.ArrayList<>();
        private final java.util.List<RecBe> blockEntities = new java.util.ArrayList<>();
        private int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        private int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

        RecordedWorldGenLevel(int cx, int cz, long seed, int seaLevel, int minYWorld, int heightWorld) {
            super(cx, cz, java.util.Map.of(), seed, seaLevel, minYWorld, heightWorld);
        }

        @Override public boolean ensureCanWrite(int absBlockX, int absBlockZ) { return true; }

        @Override public boolean setBlock(int absX, int y, int absZ, int stateId) {
            blocks.add(new RecBlock(absX, y, absZ, stateId));
            if (absX < minX) minX = absX; if (absX > maxX) maxX = absX;
            if (y < minY) minY = y; if (y > maxY) maxY = y;
            if (absZ < minZ) minZ = absZ; if (absZ > maxZ) maxZ = absZ;
            return true;
        }

        @Override public void setBlockEntity(int absX, int y, int absZ, org.cloudburstmc.nbt.NbtMap nbt) {
            blockEntities.add(new RecBe(absX, y, absZ, nbt));
        }

        @Override public int getBlock(int absX, int y, int absZ) { return 0; }

        com.CharunCore.server.worldgen.structure2.StructureStartLike toStart(String structId, int cx, int cz, int pieceCount) {
            if (minX > maxX) return null;
            final com.CharunCore.server.worldgen.structure2.BoundingBox bb =
                new com.CharunCore.server.worldgen.structure2.BoundingBox(minX, minY, minZ, maxX, maxY, maxZ);
            final java.util.List<RecBlock> bSnap = java.util.List.copyOf(blocks);
            final java.util.List<RecBe> beSnap = java.util.List.copyOf(blockEntities);
            final java.util.List<com.CharunCore.server.worldgen.structure2.StructureTemplate.DataMarker> dmSnap =
                java.util.List.copyOf(getDataMarkers());
            final java.util.List<PendingEntity> peSnap = java.util.List.copyOf(getPendingEntities());
            return new com.CharunCore.server.worldgen.structure2.StructureStartLike() {
                @Override public String getStructureId() { return structId; }
                @Override public int getChunkX() { return cx; }
                @Override public int getChunkZ() { return cz; }
                @Override public boolean isValid() { return true; }
                @Override public int getPieceCount() { return pieceCount; }
                @Override public com.CharunCore.server.worldgen.structure2.BoundingBox getBoundingBox() { return bb; }
                @Override public void placeInChunk(WorldGenLevel level,
                        com.CharunCore.server.worldgen.structure2.StructureTemplateManager m,
                        int targetCx, int targetCz) {
                    int x0 = targetCx << 4, x1 = x0 + 15;
                    int z0 = targetCz << 4, z1 = z0 + 15;
                    for (RecBlock rb : bSnap) {
                        if (rb.x >= x0 && rb.x <= x1 && rb.z >= z0 && rb.z <= z1) {
                            level.setBlock(rb.x, rb.y, rb.z, rb.stateId);
                        }
                    }
                    for (RecBe rbe : beSnap) {
                        if (rbe.x >= x0 && rbe.x <= x1 && rbe.z >= z0 && rbe.z <= z1) {
                            level.setBlockEntity(rbe.x, rbe.y, rbe.z, rbe.nbt);
                        }
                    }
                    for (var dm : dmSnap) {
                        if (dm.x() >= x0 && dm.x() <= x1 && dm.z() >= z0 && dm.z() <= z1) {
                            level.addDataMarker(dm.x(), dm.y(), dm.z(), dm.metadata(), dm.rotation(), dm.mirror());
                        }
                    }
                    for (var pe : peSnap) {
                        int px = (int) Math.floor(pe.x()), pz = (int) Math.floor(pe.z());
                        if (px >= x0 && px <= x1 && pz >= z0 && pz <= z1) {
                            level.addPendingEntity(pe.x(), pe.y(), pe.z(), pe.name(), pe.equipment());
                        }
                    }
                }
            };
        }
    }

    /** Bug43: 纯种子 start(下界要塞)远窗口提前注册。
     *  要塞 start 只依赖种子/网格/权重, 不依赖锚点区块地形(无需 medianSurface/biome 查询 ——
     *  要塞 biome 标签覆盖全部下界群系), 因此可在任意区块生成期确定性重算并提前注册。
     *  与 registerStructuresForChunk 的选择流程逐行同序(随机数消费一致), 两者对同一锚点
     *  必然产出相同 start, addStart 按 (id,chunkX,chunkZ) 去重幂等。 */
    private void registerFarSeedStarts(int chunkX, int chunkZ) {
        // 窗口 = 该结构分件的最大延伸(区块)。要塞 ~10 区块、矿井实测 ~7 区块。
        final int window;
        final String[] targets;
        final boolean needBiome;
        if (dimensionType == DimensionType.THE_NETHER) {
            window = 12; targets = new String[]{"fortress"}; needBiome = false;
        } else if (dimensionType == DimensionType.OVERWORLD) {
            // 矿井实测(200 座样本)包围盒相对锚点区块最大延伸 **8 区块**、最大跨度 232 格；
            // 取 12 留 50% 余量。窗口太小 = 锚点区块之前生成的区块永久缺失分件("互不连接")。
            window = 12; targets = new String[]{"mineshaft", "mineshaft_mesa"}; needBiome = true;
        } else {
            return;
        }
        StructureManager2 mgr = StructureManager2.getInstance();
        if (cachedStructureSets == null) cachedStructureSets = StructureSet.loadAll();

        for (int dx = -window; dx <= window; dx++) {
            for (int dz = -window; dz <= window; dz++) {
                int ax = chunkX + dx, az = chunkZ + dz;
                // 锚点区块的群系（惰性计算：只有真的有候选结构时才查，避免每区块 841 次采样）。
                // 下界要塞的 biome 标签覆盖全部下界群系 → 无需查询（保持原行为不变）。
                int anchorBiome = Integer.MIN_VALUE;
                for (StructureSet set : cachedStructureSets.values()) {
                    if (set == null || set.getPlacementLike() == null) continue;
                    if (set.getRings() != null) continue;
                    if (!containsAnyStructure(set, targets)) continue;
                    if (!set.getPlacementLike().isStructureChunk(seedLo, ax, az)) continue;
                    if (needBiome && anchorBiome == Integer.MIN_VALUE) {
                        anchorBiome = getColumnBiome((ax << 4) + 8, (az << 4) + 8);
                    }
                    // 与 registerStructuresForChunk 相同的随机流: picker -> 权重选择 -> nextLong
                    RandomSource picker = StructurePlacementMath.withLargeFeatureSeed(seedLo, ax, az);
                    StructureSelectionEntry chosen = pickStructureFromSet(set, ax, az,
                        needBiome ? anchorBiome : getColumnBiome((ax << 4) + 8, (az << 4) + 8), picker);
                    if (chosen == null || !isTarget(chosen.structureId(), targets)) continue;
                    long sSeed = picker.nextLong();
                    int centerX = (ax << 4) + 8;
                    int centerZ = (az << 4) + 8;
                    if (dimensionType == DimensionType.THE_NETHER) {
                        // 【#31 修复】同 registerStructuresForChunk：种子/起点按原版重建。
                        mgr.addStart(dimensionType, ax, az,
                            ProceduralStructureStart.fortress(seedLo, ax, az,
                                "fortress", ax, az));
                    } else {
                        // 【#42】mesa 木料由**被选中的结构变体**决定（原版就是 mineshaft /
                        // mineshaft_mesa 两个结构），不再另查一次群系 —— 这样注册路径
                        // 完全由"种子 + 网格 + 权重 + 锚点群系"决定，与区块是否已生成无关。
                        //
                        // ★【#46 续 6】种子与起点都必须按原版：
                        //   起点 = `chunkPos.getBlockX(2)` = `ax*16 + 2`（不是 +4）；
                        //   种子 = `new evp(new eur(0L)).c(levelSeed, ax, az)`，
                        //          **不是**结构选择随机流的 `picker.nextLong()`。
                        //   见 ProceduralStructureStart.mineshaft 的字节码注释。
                        boolean mesa = "mineshaft_mesa".equals(chosen.structureId());
                        mgr.addStart(dimensionType, ax, az,
                            ProceduralStructureStart.mineshaft(seedLo, ax, az,
                                mesa, chosen.structureId(), ax, az));
                    }
                }
            }
        }
    }

    private static boolean containsAnyStructure(StructureSet set, String[] ids) {
        for (StructureSelectionEntry e : set.getStructures()) {
            if (isTarget(e.structureId(), ids)) return true;
        }
        return false;
    }

    private static boolean isTarget(String id, String[] ids) {
        for (String t : ids) if (t.equals(id)) return true;
        return false;
    }

    private void placeStructures2(WorldGenLevel level, Chunk chunk, int chunkX, int chunkZ,
                                    int[] topSolidY) {
        StructureManager2 mgr =
            StructureManager2.getInstance();

        if (cachedStructureSets == null) {
            cachedStructureSets = StructureSet.loadAll();
        }

        int medianSurfaceY = medianSurface(chunkX, chunkZ, topSolidY);
        int[] allBiomes = computeColBiome(chunk, chunkX, chunkZ, topSolidY);
        int chunkBiome = allBiomes[8 + 8 * 16];

        for (StructureSet set : cachedStructureSets.values()) {
            if (set == null || set.getPlacementLike() == null) continue;
            // 【修复 #41】原为 `if (set.getRings() != null) continue;` —— 注释说"要塞走专用
            // 环带管线"，但那个管线只预热位置缓存、**从无放置逻辑**：要塞在 register 与
            // place 两处都被跳过，`cs.id.equals("stronghold")` 的注册分支成了不可达死代码。
            // 现象即"locate 能定位(位置表正确: 128 座/环带分布精确)但世界里不生成"。
            // 现改为：要塞与普通 random_spread 一样进入通用管线 —— `getPlacementLike()`
            // 对 rings 返回同一张位置表，`isStructureChunk` 与 locate 完全同源。
            if (!set.getPlacementLike().isStructureChunk(seedLo, chunkX, chunkZ)) continue;

            RandomSource picker =
                StructurePlacementMath
                    .withLargeFeatureSeed(seedLo, chunkX, chunkZ);

            StructureSelectionEntry chosen =
                pickStructureFromSet(set, chunkX, chunkZ, chunkBiome, picker);
            if (chosen == null) continue;

            StructureRegistry.ConfiguredStructure cs =
                StructureRegistry.get(chosen.structureId());
            if (cs == null) continue;

            int centerX = (chunkX << 4) + 8;
            int centerZ = (chunkZ << 4) + 8;
            int surfaceY = medianSurfaceY;

            if (cs.isJigsaw() && cs.startPool != null) {
                // jigsaw start 已在 registerStructuresForChunk 提前注册（addStart 幂等去重）
                continue;
            } else if (!Boolean.getBoolean("charun.legacyFarStructWindow")) {
                // 非拼图结构已统一在 registerStructuresForChunk 注册为可按区块裁剪放置的 RecordedStructureStart
                continue;
            } else {
                level.resetWriteBounds();
                NonJigsawPlacer.place(
                    level, cs.id, cs.type, chunkX, chunkZ, centerX, centerZ, surfaceY, picker);
                final int njPieces = NonJigsawPlacer.consumeLastPieceCount();
                int[] wb = level.consumeWriteBounds();
                if (wb != null) {
                    com.CharunCore.server.worldgen.structure2.BoundingBox njBox =
                        new com.CharunCore.server.worldgen.structure2.BoundingBox(wb[0], wb[1], wb[2], wb[3], wb[4], wb[5]);
                    com.CharunCore.server.worldgen.structure2.StructureStartLike njStart =
                        new com.CharunCore.server.worldgen.structure2.StructureStartLike() {
                            @Override public String getStructureId() { return cs.id; }
                            @Override public int getChunkX() { return chunkX; }
                            @Override public int getChunkZ() { return chunkZ; }
                            @Override public boolean isValid() { return true; }
                            @Override public int getPieceCount() { return njPieces; }
                            @Override public com.CharunCore.server.worldgen.structure2.BoundingBox getBoundingBox() { return njBox; }
                            @Override public void placeInChunk(WorldGenLevel l,
                                    com.CharunCore.server.worldgen.structure2.StructureTemplateManager m,
                                    int cx2, int cz2) {}
                        };
                    mgr.addStart(dimensionType, chunkX, chunkZ, njStart);
                    for (int bx = wb[0] >> 4; bx <= wb[3] >> 4; bx++) {
                        for (int bz = wb[2] >> 4; bz <= wb[5] >> 4; bz++) {
                            Chunk wChunk = level.getWindow().get(WorldGenLevel.key(bx, bz));
                            if (wChunk != null) {
                                StructureManager2.recordStartToChunk(wChunk, njStart);
                            }
                        }
                    }
                }
            }
        }

        mgr.placeStructuresForChunk(level, dimensionType, chunkX, chunkZ);

        // 【原版结构语义】处理 structure_block 数据标记:
        // Chest→下方箱子战利品 / Sentry→潜影贝 / Elytra→鞘翅展示框
        StructureMarkerProcessor.process(level, dimensionType);
    }

    private void placeFeatures(WorldGenLevel level, Chunk chunk, int chunkX, int chunkZ,
                                int[] topSolidY, int[] colBiome) {
        // 末地: 黑曜石柱(主岛) + 紫颂树(外岛), 无主世界植被/矿石
        if (dimensionType == DimensionType.THE_END) {
            com.CharunCore.server.worldgen.feature.EndSpikeFeature.generate(
                level, chunkX, chunkZ, seedLo);
            ChorusTreeFeature.generate(
                level, chunkX, chunkZ,
                new XoroshiroRandomSource(seedLo + chunkX * 341873128712L + chunkZ * 132897987541L + 98765L));
            return;
        }

        // 下界: 原版式特征（萤石簇/岩浆块/蘑菇/火焰/巨型菌/玄武岩柱）
        if (dimensionType == DimensionType.THE_NETHER) {
            if (JSON_NETHER) {
                // ★ 走 JSON 管线（步骤顺序与原版 applyBiomeDecoration 一致）：
                //   手写版缺 ore_quartz_nether / ore_blackstone / ore_gravel_nether /
                //   ore_gold_nether / ore_ancient_debris 与 basalt_columns / delta，
                //   实测这 6 类方块完全为 0。JSON 管线按 BiomeFeatureLists 的
                //   原版 biome JSON 登记（矿脉在 step 7）逐个放置。
                java.util.function.IntBinaryOperator nBiomeAt = (bx, bz) -> {
                    int lx = bx - (chunkX << 4);
                    int lz = bz - (chunkZ << 4);
                    if (lx < 0 || lx > 15 || lz < 0 || lz > 15) return colBiome[8 * 16 + 8];
                    return colBiome[lz * 16 + lx];
                };
                FeatureDecoration.decorate(level, chunkX, chunkZ, seedLo, nBiomeAt,
                    DimensionType.THE_NETHER);
            } else {
                NetherFeatures.generate(level, chunk, chunkX, chunkZ, colBiome,
                    new XoroshiroRandomSource(
                        seedLo + chunkX * 341873128712L + chunkZ * 132897987541L + 424242L));
            }
            return;
        }

        // 主世界: 采用快速稳定的旧版装饰管线（~50ms/区块，避免 JSON 管线从网络线程
        // 同步生成导致客户端超时/区块永不完成 = "无法放置/挖掘"）。
        // JSON 版 applyBiomeDecoration 管线保留在 feature/vanilla，待性能与
        // RNG 顺序核对后再重新接线。
        if (dimensionType != DimensionType.OVERWORLD) return;

        WorldgenRandom worldgenRandom = new WorldgenRandom(new XoroshiroRandomSource(0L));
        long decorationSeed = worldgenRandom.setDecorationSeed(seedLo, chunkX << 4, chunkZ << 4);

        // ==================== ★ 晶洞必须先跑（step 2） ====================
        // 原版 GenerationStep.Decoration 顺序：0=RAW_GENERATION 1=LAKES
        //   **2=LOCAL_MODIFICATIONS（晶洞）** 3=UNDERGROUND_STRUCTURES（monster_room/fossil）
        //   4=SURFACE_STRUCTURES 5=STRONGHOLDS 6=UNDERGROUND_ORES（矿脉）
        //   7=UNDERGROUND_DECORATION 8=FLUID_SPRINGS（泉） 9=VEGETAL_DECORATION（树/草/荧石）
        //   10=TOP_LAYER_MODIFICATION
        // ⇒ 晶洞（step 2）**早于** monster_room(3) / 矿脉(6) / 泉(8) / 树(9)。
        //   若把晶洞放在最后跑，它会**覆盖** monster_room 写下的 cave_air，
        //   而原版是 monster_room 覆盖晶洞 —— 实测差 46 个方块
        //   （真值那 46 格全是 cave_air，我方写成了 smooth_basalt/calcite/amethyst_block）。
        //
        //   晶洞走 JSON 管线（FeatureTypes.geode，对照原版 eyd），种子用真实
        //   decorationSeed + **原版 FeatureSorter 全局索引**（step 2，主世界实测 = 2）。
        //
        // ★ 装饰位置 = `SectionPos.of(chunkPos, minY).origin()` —— 即**区块最小角**
        //   `(chunkX*16, minY, chunkZ*16)`，**不是** +8 的中块坐标。
        //
        //   证据链（原版 eqg.a 反编译 + javap 双重确认）：
        //     `jw $$4 = jw.a(chunkPos, level.ay());`     // ay() = minY
        //     `is $$52 = $$4.j();`                        // j() = SectionPos.origin()
        //     `$$9.a(seed, $$52.u(), $$52.w())`           // setDecorationSeed(seed, x, z)
        //     `$$32.b(level, this, $$9, $$52)`            // placed feature 用同一个 $$52
        //   `jw` = SectionPos，`jw.a(dvu,int)` 的字节码 =
        //     `new jw(chunkPos.h, y, chunkPos.i)`（h/i = chunkX/chunkZ）；
        //   `SectionPos.c(int)` 字节码 = `iload_0; iconst_4; ishl` → `<<4`。
        //   ⇒ origin = (chunkX<<4, minY, chunkZ<<4)。
        //   ★ 曾误以为是 `ChunkPos.getMiddleBlockPosition`（+8）——那是**结构**用的
        //     （`ChunkPos.getMiddleBlockPosition` 在 `Structure`/`StructurePiece` 侧），
        //     不是 features 的装饰点。此错会让整条特征 RNG 流错位。
        if (System.getProperty("charun.noGeodePipeline") == null) {
            int decoX = chunkX << 4;
            int decoZ = chunkZ << 4;
            java.util.function.IntBinaryOperator gBiomeAt = (bx, bz) -> {
                int lx = bx - (chunkX << 4);
                int lz = bz - (chunkZ << 4);
                if (lx < 0 || lx > 15 || lz < 0 || lz > 15) return colBiome[8 * 16 + 8];
                return colBiome[lz * 16 + lx];
            };
            int geodeStep = com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists.GEODE_STEP;
            int geodeIdx = FeatureDecoration.globalIndex("amethyst_geode", geodeStep);
            // 诊断开关 -Dcharun.geodeIdx=N：强制指定索引，做 A/B 对照实验。
            String forcedIdx = System.getProperty("charun.geodeIdx");
            if (forcedIdx != null) geodeIdx = Integer.parseInt(forcedIdx);
            if (geodeIdx >= 0) {
                WorldgenRandom gr = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco2 = gr.setDecorationSeed(seedLo, decoX, decoZ);   // 区块最小角
                gr.setFeatureSeed(deco2, geodeIdx, geodeStep);
                FeaturePipeline.place("amethyst_geode", level, decoX, decoZ, gr, gBiomeAt);
            }
        }

        // ★【#46 续 10 诊断】把 step 6（UNDERGROUND_ORES）接到 JSON 特征管线。
        //   矿脉/石变体/散矿在原版里全部是 `configured_feature/ore_*.json`，
        //   由特征管线在 step 6 放置；`BiomeFeatureLists` 已登记全部 ore_* placed_feature。
        //   开关 -Dcharun.jsonOre=true 同时会关掉手写 `OreGenerator`（见上方）。
        if (JSON_ORE) {
            java.util.function.IntBinaryOperator gBiomeAt2 = (bx, bz) -> {
                int lx = bx - (chunkX << 4);
                int lz = bz - (chunkZ << 4);
                if (lx < 0 || lx > 15 || lz < 0 || lz > 15) return colBiome[8 * 16 + 8];
                return colBiome[lz * 16 + lx];
            };
            FeatureDecoration.decorateStep(level, chunkX, chunkZ, seedLo, gBiomeAt2,
                (bx, by, bz) -> featureBiomeManager().getBiome(bx, by, bz),
                DimensionType.OVERWORLD,
                com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists.ORE_STEP);
        }

        // ★★【2026-10-24】第 8 参 = 是否放海带/海草/珊瑚。JSON 植被管线（step 9）已覆盖它们，
        //   打开时传 false 避免双放（实测双放让 kelp_plant 5684→6186、水 IoU 85.1%→83.9%）。
        //   沙/黏土/砂砾圆盘（placeDisks）不受影响，两条路径都要。
        aquaticGen.generate(level, chunk, chunkX, chunkZ, featureRandom(decorationSeed, 0, 0),
            colBiome, topSolidY, !JSON_VEG);
        springGen.generate(chunk, chunkX, chunkZ, featureRandom(decorationSeed, 1, 0));

        // ★【#46 续 11 诊断】step 9（VEGETAL_DECORATION：树/地被/花草）走 JSON 特征管线。
        //   实测手写版与真值逐方块 IoU：spruce_leaves **5.2%**、spruce_log 1.1%、
        //   fern 1.0%、short_grass / poppy / dandelion **0.0%**（我方根本不生成）。
        //   开关 -Dcharun.jsonVeg=true 时同时跳过手写 placeTrees/placeGroundCover。
        if (JSON_VEG) {
            java.util.function.IntBinaryOperator gBiomeAt3 = (bx, bz) -> {
                int lx = bx - (chunkX << 4);
                int lz = bz - (chunkZ << 4);
                if (lx < 0 || lx > 15 || lz < 0 || lz > 15) return colBiome[8 * 16 + 8];
                return colBiome[lz * 16 + lx];
            };
            FeatureDecoration.decorateStep(level, chunkX, chunkZ, seedLo, gBiomeAt3,
                (bx, by, bz) -> featureBiomeManager().getBiome(bx, by, bz),
                DimensionType.OVERWORLD,
                com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists.VEGETAL_STEP);
        }

        if (!JSON_VEG) {
            placeTrees(level, chunk, chunkX, chunkZ, topSolidY, colBiome, featureRandom(decorationSeed, 2, 0));
            placeGroundCover(chunk, chunkX, chunkZ, topSolidY, colBiome, featureRandom(decorationSeed, 3, 0));
        }

        surfaceDecor.decorate(chunk, chunkX, chunkZ, topSolidY, colBiome, featureRandom(decorationSeed, 4, 0));
        biomeDecor.decorate(chunk, chunkX, chunkZ, topSolidY, colBiome, featureRandom(decorationSeed, 5, 0));

        // 【#97】`glow_lichen` 已由 JSON 管线（`GLOBAL_OVERWORLD` 的 `part(9,"glow_lichen")`，
        //   每个主世界群系都合并）放置；手写生成器再跑一遍就是**双放**
        //   （实测 446 vs 真值 211 ≈ 2.1×）。与上面 `aquaticGen` 的 `!JSON_VEG` 同一处理。
        if (!JSON_VEG) {
            // 【#97】`glow_lichen` 已由 JSON 管线（`GLOBAL_OVERWORLD` 的 `part(9,"glow_lichen")`，
        //   每个主世界群系都合并）放置；手写生成器再跑一遍就是**双放**
        //   （实测 446 vs 真值 211 ≈ 2.1×）。与上面 `aquaticGen` 的 `!JSON_VEG` 同一处理。
        if (!JSON_VEG) {
            glowLichenGen.generate(chunk, chunkX, chunkZ, featureRandom(decorationSeed, 6, 0));
        }
        }
        monsterRoomGen.generate(chunk, chunkX, chunkZ, featureRandom(decorationSeed, 7, 0));
        // 【#114】滴水石只在 `dripstone_caves` 群系（原版靠 `biome` 修饰器把关）
        dripstoneGen.generate(chunk, chunkX, chunkZ, featureRandom(decorationSeed, 8, 0),
            (bx, by, bz) -> featureBiomeManager().getBiome(bx, by, bz));

        // ★ 晶洞已在上面（step 2）提前放置 —— 原版 step 顺序要求它早于 monster_room(3)。
        // 旧硬编码晶洞实现：默认关闭（新管线已接管）。
        // -Dcharun.legacyGeode=1 可复开，用于 A/B 对照实验。
        if (System.getProperty("charun.legacyGeode") != null) {
            geodeGen.generate(chunk, chunkX, chunkZ, featureRandom(decorationSeed, 9, 0));
        }
    }

    private static RandomSource featureRandom(long decorationSeed, int index, int step) {
        WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
        r.setFeatureSeed(decorationSeed, index, step);
        return r;
    }

    private void placeTrees(WorldGenLevel level, Chunk chunk, int chunkX, int chunkZ,
                            int[] topSolidY, int[] colBiome, RandomSource rng) {
        // 已放置树的记录: 同 chunk 内新树与已放树树干水平距离 < MIN_TREE_DIST 则跳过,
        // 避免树冠重叠挤一起(原版树生成有隐式间距)。树冠半径 ~2 -> 间距 3 足够。
        // ★★★【2026-10-25 忠实移植】原版树特征之间**没有最小间距**：
        //   `count` 修饰器每次尝试独立选址，树冠可以相邻甚至重叠（`TreeFeature` 自己
        //   有 `canHeightDiff`/`isReplaceable` 检查，但不排斥邻近的树）。
        //   旧实现加了 `MIN_TREE_DIST=3` 的间距检查 ⇒ 密林里大量候选被跳过：
        //   实测（256 区块）去掉后 old_growth_pine_taiga 59%→**80%**、
        //   old_growth_spruce_taiga 69%→**104%**、taiga 119%→167%，
        //   三种合计 7783/7891 = **98.7%**（原版同密度）。
        final int MIN_TREE_DIST = 0;
        java.util.List<int[]> placed = new java.util.ArrayList<>();
        // ★★★【2026-10-25 忠实移植】区块级 rarity_filter：原版 count < 1 的群系用
        //   `rarity_filter` 表达「每 N 个区块才有一棵树」——
        //     trees_plains  count 0.05  ⇒ 本实现按 1/20 区块
        //     trees_water   count 0.10  ⇒ 1/10（river）
        //     trees_windswept_hills count 0.10 ⇒ 1/10
        //     trees_meadow  rarity 100  ⇒ 1/100
        //   ⚠ count<1 无法用 threshold 表达（64 次尝试最多 64 棵，达不到 0.05 棵/区块）。
        //   ★ 对区块内**出现过的每种群系**各抽一次，与 seagrass 的逐列门同一套思路；
        //     且放在 attempt 循环外 ⇒ **不改变循环内的 RNG 消耗顺序**。
        java.util.Set<Integer> present = new java.util.LinkedHashSet<>();
        for (int i = 0; i < 256; i++) present.add(colBiome[i]);
        java.util.Map<Integer, Boolean> rarityPass = new java.util.HashMap<>();
        for (int bi : present) {
            int r = treeRarity(bi);
            if (r > 0) rarityPass.put(bi, rng.nextInt(r) == 0);
        }
        for (int attempt = 0; attempt < 64; attempt++) {
            // 巨冠树(黑橡木/丛林: 2x2 树干 + 半径 3 树冠)需要 3 格内缩, 其余 2 格,
            // 否则树冠被区块边界裁掉
            int lx = 2 + rng.nextInt(12);
            int lz = 2 + rng.nextInt(12);
            int probeBiome = colBiome[lz * 16 + lx];
            TreeType probeType = SimpleTreeFeature.biomeTreeType(probeBiome);
            if (probeType == TreeType.DARK_OAK || probeType == TreeType.JUNGLE) {
                lx = 3 + rng.nextInt(10);
                lz = 3 + rng.nextInt(10);
            }
            int colIdx = lz * 16 + lx;
            int tsy = topSolidY[colIdx];
            if (tsy < SEA_LEVEL || tsy >= MAX_Y - 12) continue;

            int biome = colBiome[colIdx];
            TreeType treeType = SimpleTreeFeature.biomeTreeType(biome);
            if (treeType == null) continue;

            int threshold = treeThreshold(biome);
            if (threshold <= 0) continue;
            // 区块级 rarity 门（count<1 的群系）
            Boolean rp = rarityPass.get(biome);
            if (rp != null && !rp) continue;
            if (rng.nextInt(threshold) != 0) continue;

            // 间距检查: 与本 chunk 已放树树干距离 < MIN_TREE_DIST 则跳过
            boolean tooClose = false;
            for (int[] p : placed) {
                int dx = p[0] - lx, dz = p[1] - lz;
                if (dx * dx + dz * dz < MIN_TREE_DIST * MIN_TREE_DIST) { tooClose = true; break; }
            }
            if (tooClose) continue;

            int groundBlock = chunk.getBlock(lx, tsy, lz);
            String groundName = BlockStateHelper.getName(groundBlock);
            if (groundName.equals("water") || groundName.equals("lava") || groundName.equals("air")) continue;
            // Defense-in-depth: reject non-ground surfaces (leaves/logs from neighbor features)
            if (groundName != null) {
                String gn = groundName.startsWith("minecraft:") ? groundName.substring(10) : groundName;
                if (gn.contains("leaves") || gn.contains("_log") || gn.contains("_wood")
                    || gn.equals("vine") || gn.contains("sapling")) continue;
            }
            if (chunk.getBlock(lx, tsy + 1, lz) != 0) continue;

            SimpleTreeFeature.placeTree(level, chunkX * 16 + lx, tsy + 1, chunkZ * 16 + lz, treeType, rng);
            placed.add(new int[]{lx, lz});
        }
    }

    /**
     * 每区块的树密度阈值：{@code threshold ≈ 64 / 原版count}。
     *
     * <p>原版各群系的树 placed 特征 count（逐字取自 1.21.11 jar 的
     * {@code placed_feature/trees_*.json}，全是 weighted_list，下表是**每区块期望尝试次数**）：
     * <table border="1">
     *   <tr><th>群系</th><th>placed</th><th>count 分布</th><th>期望/区块</th><th>⇒ threshold</th></tr>
     *   <tr><td>taiga / snowy_taiga</td><td>trees_taiga</td><td>[(10,9),(11,1)]</td><td>10.10</td><td>6</td></tr>
     *   <tr><td>old_growth_spruce_taiga</td><td>trees_old_growth_spruce_taiga</td><td>[(10,9),(11,1)]</td><td>10.10</td><td>6</td></tr>
     *   <tr><td>old_growth_pine_taiga</td><td>trees_old_growth_pine_taiga</td><td>[(10,9),(11,1)]</td><td>10.10</td><td>6</td></tr>
     *   <tr><td>grove</td><td>trees_grove</td><td>[(10,9),(11,1)]</td><td>10.10</td><td>6</td></tr>
     *   <tr><td>forest</td><td>trees_birch_and_oak_leaf_litter</td><td>[(10,9),(11,1)]</td><td>10.10</td><td>6</td></tr>
     *   <tr><td>birch_forest</td><td>trees_birch</td><td>[(10,9),(11,1)]</td><td>10.10</td><td>6</td></tr>
     *   <tr><td>flower_forest</td><td>trees_flower_forest</td><td>[(6,9),(7,1)]</td><td>6.10</td><td>10</td></tr>
     *   <tr><td>windswept_forest</td><td>trees_windswept_forest</td><td>[(3,9),(4,1)]</td><td>3.10</td><td>21</td></tr>
     *   <tr><td>jungle</td><td>trees_jungle</td><td>[(50,9),(51,1)]</td><td>50.10</td><td>1</td></tr>
     *   <tr><td>sparse_jungle</td><td>trees_sparse_jungle</td><td>[(2,9),(3,1)]</td><td>2.10</td><td>30</td></tr>
     *   <tr><td>swamp</td><td>trees_swamp</td><td>[(2,9),(3,1)]</td><td>2.10</td><td>30</td></tr>
     *   <tr><td>mangrove_swamp</td><td>trees_mangrove</td><td>count 25</td><td>25.00</td><td>3</td></tr>
     *   <tr><td>savanna / savanna_plateau</td><td>trees_savanna</td><td>[(1,9),(2,1)]</td><td>1.10</td><td>58</td></tr>
     *   <tr><td>windswept_savanna</td><td>trees_windswept_savanna</td><td>[(2,9),(3,1)]</td><td>2.10</td><td>30</td></tr>
     *   <tr><td>plains / sunflower_plains</td><td>trees_plains</td><td>[(0,19),(1,1)]</td><td>0.05</td><td>见 {@link #treeRarity}</td></tr>
     *   <tr><td>river</td><td>trees_water</td><td>[(0,9),(1,1)]</td><td>0.10</td><td>见 {@link #treeRarity}</td></tr>
     *   <tr><td>windswept_hills / _gravelly_hills</td><td>trees_windswept_hills</td><td>[(0,9),(1,1)]</td><td>0.10</td><td>见 {@link #treeRarity}</td></tr>
     *   <tr><td>meadow</td><td>trees_meadow</td><td>rarity 100</td><td>—</td><td>见 {@link #treeRarity}</td></tr>
     *   <tr><td>dark_forest</td><td colspan="4"><b>无 trees_*</b>（只有 {@code dark_forest_vegetation}
     *       这个 random_selector，全是 leaf_litter/巨菇）⇒ 不种高大树</td></tr>
     *   <tr><td>old_growth_birch_forest</td><td colspan="4"><b>无 trees_*</b>（{@code birch_tall}
     *       也是 leaf_litter）⇒ 不种高大树</td></tr>
     *   <tr><td>bamboo_jungle</td><td colspan="4"><b>无 trees_*</b>（只有 bamboo）⇒ 不种高大树</td></tr>
     * </table>
     *
     * <p>旧实现三种 taiga 与 forest/birch 共用 threshold=5 ⇒ 64/5 ≈ 12.8 次候选，
     * 是原版 10.10 的 <b>1.27 倍</b>（实测 taiga 密度 <b>129%</b>）。
     */
    private int treeThreshold(int biome) {
        return switch (biome) {
            // count 10.10 ⇒ 64/10.10 ≈ 6.3
            case B_TAIGA, B_SNOWY_TAIGA, B_OLD_GROWTH_SPRUCE_TAIGA, B_OLD_GROWTH_PINE_TAIGA,
                 B_GROVE, B_FOREST, B_BIRCH_FOREST -> 6;
            case B_FLOWER_FOREST -> 10;          // 6.10 ⇒ 64/6.10 ≈ 10.5
            case B_WINDSWEPT_FOREST -> 21;       // 3.10 ⇒ 64/3.10 ≈ 20.6
            case B_JUNGLE -> 1;                  // 50.10 ⇒ 64/50.10 ≈ 1.28
            case B_SPARSE_JUNGLE, B_SWAMP, B_WINDSWEPT_SAVANNA -> 30;   // 2.10 ⇒ ≈30.5
            case B_MANGROVE_SWAMP -> 3;          // count 25 ⇒ 64/25 ≈ 2.6
            case B_SAVANNA, B_SAVANNA_PLATEAU -> 58;                    // 1.10 ⇒ ≈58
            // count < 1 的群系走 {@link #treeRarity}（区块级 rarity_filter）
            default -> 0;
        };
    }

    /**
     * 区块级 rarity（原版 {@code rarity_filter} 的 chance）：每 N 个区块才允许该群系种树。
     *
     * <p>对应 count &lt; 1 的群系 —— 这类密度无法用「64 次尝试 + threshold」表达
     * （64 次尝试最少也得 1/64 棵/区块，而原版要 1/20、1/100）。
     *
     * @return 0 = 不需要 rarity（用 threshold）；&gt;0 = 每 N 个区块一次
     */
    private int treeRarity(int biome) {
        return switch (biome) {
            case B_PLAINS, B_SUNFLOWER_PLAINS -> 20;        // trees_plains  count 0.05
            case B_RIVER, B_FROZEN_RIVER -> 10;             // trees_water   count 0.10
            case B_WINDSWEPT_HILLS, B_WINDSWEPT_GRAVELLY_HILLS -> 10;  // 0.10
            case B_MEADOW -> 100;                           // trees_meadow  rarity 100
            default -> 0;
        };
    }

    private void placeGroundCover(Chunk chunk, int chunkX, int chunkZ,
                                  int[] topSolidY, int[] colBiome, RandomSource rng) {
        // ★【2026-10-24 忠实移植】原版 `placed_feature/flower_default.json` 的
        //   `rarity_filter: chance 32` —— 花特征**只在 1/32 的区块**里跑
        //   （configured 侧还有 tries=64 / xz_spread=7 / y_spread=3）。
        //   少了这个 rarity，花会每个区块都放 ⇒ 实测（6×6 区块）真值
        //   dandelion 12 / poppy 19，我方 161 / **282（14 倍）**。
        //   ★ 只消耗 1 次随机数，且放在循环外，不影响草丛分支的候选数。
        boolean flowerChunk = rng.nextInt(32) == 0;
        for (int attempt = 0; attempt < 128; attempt++) {
            int lx = rng.nextInt(16);
            int lz = rng.nextInt(16);
            int colIdx = lz * 16 + lx;
            int tsy = topSolidY[colIdx];
            if (tsy < SEA_LEVEL || tsy >= MAX_Y - 1) continue;
            if (tsy + 1 > MAX_Y) continue;

            int biome = colBiome[colIdx];
            int surfaceBlock = chunk.getBlock(lx, tsy, lz);
            int aboveBlock = chunk.getBlock(lx, tsy + 1, lz);

            if (aboveBlock != 0) continue;

            boolean canGrass = surfaceBlock == grassId || surfaceBlock == dirtId
                || surfaceBlock == podzolId || surfaceBlock == coarseDirtId;
            if (!canGrass) continue;

            // ★★★【2026-10-24 忠实移植】草丛的草/蕨配比必须按原版 configured_feature 的
            //   `weighted_state_provider`（逐字取自 1.21.11 jar 的 data/…/configured_feature/）：
            //     patch_grass            -> simple_state_provider: **100% short_grass**
            //     patch_taiga_grass      -> weighted: short_grass **1** : fern **4**
            //     patch_grass_jungle     -> weighted: short_grass **3** : fern **1**
            //     patch_grass_meadow     -> simple_state_provider: **100% short_grass**
            //   旧实现用布尔 `isFern`：taiga 系**恒种蕨** ⇒ 实测（6×6 区块）真值
            //   short_grass 123 / 我方 **0**，fern 真值 51 / 我方 **381（747%）**。
            //   另：`tall_grass` / `large_fern` 在原版是**独立的 placed_feature**
            //   （`patch_tall_grass` / `patch_large_fern`，rarity_filter 5、tries 96、
            //   xz_spread 7），不是"种草时顺手升级"；且它们是**双高植物**，
            //   必须写 half=lower + half=upper 两格（旧实现两格写同一个 state，
            //   客户端会把上半格判成孤立方块）。
            int fernWeight;   // 0 = 不长蕨；>0 = 每 (fernWeight+1) 株里 1 株是蕨
            if (biome == B_JUNGLE || biome == B_BAMBOO_JUNGLE || biome == B_SPARSE_JUNGLE) {
                fernWeight = 3;          // short_grass 3 : fern 1
            } else if (biome == B_TAIGA || biome == B_OLD_GROWTH_SPRUCE_TAIGA
                || biome == B_OLD_GROWTH_PINE_TAIGA || biome == B_SNOWY_TAIGA
                || biome == B_GROVE) {
                fernWeight = 4;          // short_grass 1 : fern 4
            } else {
                fernWeight = 0;          // 100% short_grass
            }
            boolean isFern = fernWeight > 0 && rng.nextInt(fernWeight + 1) == 0;

            int plantY = tsy + 1;

            // ★ 草丛分支占 25%（128 次尝试 ≈ 32 次候选），对齐原版
            //   `patch_grass` / `patch_grass_taiga` 的 `tries=32`。
            int r = rng.nextInt(10);
            if (r < 2) {
                int plant = isFern ? FERN_ID : SHORT_GRASS_ID;
                chunk.setBlock(lx, plantY, lz, plant);
                // 双高植物：下半 half=lower、上半 half=upper（默认 state 即 lower，
                // 所以必须显式取 upper，否则两格都是 lower ⇒ 客户端立即破坏上半格）。
                if (!isFern && rng.nextInt(8) == 0 && plantY + 1 <= MAX_Y) {
                    int lo = TALL_GRASS_LOWER_ID, up = TALL_GRASS_UPPER_ID;
                    chunk.setBlock(lx, plantY, lz, lo);
                    chunk.setBlock(lx, plantY + 1, lz, up);
                }
                if (isFern && rng.nextInt(6) == 0 && plantY + 1 <= MAX_Y) {
                    int lo = LARGE_FERN_LOWER_ID, up = LARGE_FERN_UPPER_ID;
                    chunk.setBlock(lx, plantY, lz, lo);
                    chunk.setBlock(lx, plantY + 1, lz, up);
                }
            } else if (r < 5 && flowerChunk) {
                int flower = flowerForBiome(biome, rng);
                chunk.setBlock(lx, plantY, lz, flower);
            } else if (r < 6) {
                if (biome == B_DESERT && surfaceBlock == SAND_ID) {
                    chunk.setBlock(lx, plantY, lz, DEAD_BUSH_ID);
                } else if (biome == B_SWAMP) {
                    chunk.setBlock(lx, plantY, lz, rng.nextBoolean() ? RED_MUSHROOM_ID : BROWN_MUSHROOM_ID);
                } else if (biome == B_DARK_FOREST) {
                    chunk.setBlock(lx, plantY, lz, rng.nextBoolean() ? RED_MUSHROOM_ID : BROWN_MUSHROOM_ID);
                } else if (isTaigaBiome(biome) && surfaceBlock == grassId) {
                    if (rng.nextInt(20) == 0) {
                        chunk.setBlock(lx, plantY, lz, SWEET_BERRY_BUSH_ID);
                    }
                }
            }
        }

        if (rng.nextInt(20) == 0) {
            for (int i = 0; i < 3; i++) {
                int lx = rng.nextInt(16);
                int lz = rng.nextInt(16);
                int colIdx = lz * 16 + lx;
                int tsy = topSolidY[colIdx];
                if (tsy < SEA_LEVEL || tsy >= MAX_Y - 1) continue;
                int ground = chunk.getBlock(lx, tsy, lz);
                if ((ground == grassId || ground == SAND_ID) && chunk.getBlock(lx, tsy + 1, lz) == 0) {
                    boolean nearWater = false;
                    if (lx > 0 && chunk.getBlock(lx - 1, tsy, lz) == WATER_ID) nearWater = true;
                    if (lx < 15 && chunk.getBlock(lx + 1, tsy, lz) == WATER_ID) nearWater = true;
                    if (lz > 0 && chunk.getBlock(lx, tsy, lz - 1) == WATER_ID) nearWater = true;
                    if (lz < 15 && chunk.getBlock(lx, tsy, lz + 1) == WATER_ID) nearWater = true;
                    if (nearWater) {
                        int caneH = 1 + rng.nextInt(3);
                        for (int h = 0; h < caneH && tsy + 1 + h <= MAX_Y; h++) {
                            if (chunk.getBlock(lx, tsy + 1 + h, lz) == 0) {
                                chunk.setBlock(lx, tsy + 1 + h, lz, SUGAR_CANE_ID);
                            }
                        }
                    }
                }
            }
        }
    }

    private static int flowerForBiome(int biome, RandomSource rng) {
        return switch (biome) {
            case B_FLOWER_FOREST -> {
                int r = rng.nextInt(10);
                yield switch (r) {
                    case 0 -> DANDELION_ID;
                    case 1, 2 -> POPPY_ID;
                    case 3 -> ALLIUM_ID;
                    case 4 -> CORNFLOWER_ID;
                    case 5 -> OXEYE_DAISY_ID;
                    case 6 -> AZURE_BLUET_ID;
                    case 7 -> RED_TULIP_ID;
                    case 8 -> ORANGE_TULIP_ID;
                    default -> WHITE_TULIP_ID;
                };
            }
            case B_PLAINS, B_SUNFLOWER_PLAINS -> {
                int r = rng.nextInt(6);
                yield r < 2 ? DANDELION_ID : r < 4 ? POPPY_ID : r == 4 ? OXEYE_DAISY_ID : CORNFLOWER_ID;
            }
            case B_MEADOW -> {
                int r = rng.nextInt(5);
                yield r < 2 ? DANDELION_ID : r == 2 ? POPPY_ID : r == 3 ? CORNFLOWER_ID : OXEYE_DAISY_ID;
            }
            case B_SWAMP -> BLUE_ORCHID_ID;
            // ★【2026-10-24 忠实移植】原版 `old_growth_spruce_taiga` / `taiga` 的
            //   step-9 花特征是 **`flower_default`**（不是铃兰！）：
            //   weighted_state_provider: poppy **2** : dandelion **1**，tries=64。
            //   旧实现返回 LILY_OF_THE_VALLEY ⇒ 实测真值 poppy 19 / dandelion 12，
            //   我方两者都是 **0**（铃兰也不在真值里）。
            case B_TAIGA, B_OLD_GROWTH_SPRUCE_TAIGA, B_SNOWY_TAIGA -> {
                int r = rng.nextInt(3);
                yield r == 0 ? DANDELION_ID : POPPY_ID;   // poppy 2 : dandelion 1
            }
            case B_FOREST, B_DARK_FOREST -> {
                int r = rng.nextInt(4);
                yield r == 0 ? DANDELION_ID : r == 1 ? POPPY_ID : r == 2 ? OXEYE_DAISY_ID : CORNFLOWER_ID;
            }
            case B_JUNGLE, B_SPARSE_JUNGLE, B_BAMBOO_JUNGLE -> {
                int r = rng.nextInt(3);
                yield r == 0 ? DANDELION_ID : r == 1 ? POPPY_ID : ALLIUM_ID;
            }
            case B_SAVANNA, B_SAVANNA_PLATEAU, B_WINDSWEPT_SAVANNA -> {
                int r = rng.nextInt(4);
                yield r == 0 ? DANDELION_ID : r == 1 ? POPPY_ID : r == 2 ? ALLIUM_ID : CORNFLOWER_ID;
            }
            default -> DANDELION_ID;
        };
    }

    private static boolean isTaigaBiome(int biome) {
        return biome == B_TAIGA || biome == B_OLD_GROWTH_SPRUCE_TAIGA || biome == B_OLD_GROWTH_PINE_TAIGA || biome == B_SNOWY_TAIGA;
    }

    private static final int FERN_ID = BlockStateHelper.getDefault("fern");
    private static final int SHORT_GRASS_ID = BlockStateHelper.getDefault("short_grass");
    private static final int TALL_GRASS_ID = BlockStateHelper.getDefault("tall_grass");
    private static final int LARGE_FERN_ID = BlockStateHelper.getDefault("large_fern");
    /** 双高植物的上下半段（默认 state 即 half=lower，upper 必须显式取）。 */
    private static final int TALL_GRASS_LOWER_ID = TALL_GRASS_ID;
    private static final int TALL_GRASS_UPPER_ID =
        BlockStateHelper.withProp(TALL_GRASS_ID, "half", "upper");
    private static final int LARGE_FERN_LOWER_ID = LARGE_FERN_ID;
    private static final int LARGE_FERN_UPPER_ID =
        BlockStateHelper.withProp(LARGE_FERN_ID, "half", "upper");
    private static final int DEAD_BUSH_ID = BlockStateHelper.getDefault("dead_bush");
    private static final int RED_MUSHROOM_ID = BlockStateHelper.getDefault("red_mushroom");
    private static final int BROWN_MUSHROOM_ID = BlockStateHelper.getDefault("brown_mushroom");
    private static final int SWEET_BERRY_BUSH_ID = BlockStateHelper.getDefault("sweet_berry_bush");
    private static final int SUGAR_CANE_ID = BlockStateHelper.getDefault("sugar_cane");
    private static final int SAND_ID = BlockStateHelper.getDefault("sand");
    private static final int WATER_ID = BlockStateHelper.getDefault("water");
    private static final int DANDELION_ID = BlockStateHelper.getDefault("dandelion");
    private static final int POPPY_ID = BlockStateHelper.getDefault("poppy");
    private static final int ALLIUM_ID = BlockStateHelper.getDefault("allium");
    private static final int CORNFLOWER_ID = BlockStateHelper.getDefault("cornflower");
    private static final int OXEYE_DAISY_ID = BlockStateHelper.getDefault("oxeye_daisy");
    private static final int AZURE_BLUET_ID = BlockStateHelper.getDefault("azure_bluet");
    private static final int RED_TULIP_ID = BlockStateHelper.getDefault("red_tulip");
    private static final int ORANGE_TULIP_ID = BlockStateHelper.getDefault("orange_tulip");
    private static final int WHITE_TULIP_ID = BlockStateHelper.getDefault("white_tulip");
    private static final int BLUE_ORCHID_ID = BlockStateHelper.getDefault("blue_orchid");
    private static final int LILY_OF_THE_VALLEY_ID = BlockStateHelper.getDefault("lily_of_the_valley");
}
