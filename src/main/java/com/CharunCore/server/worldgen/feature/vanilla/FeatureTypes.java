package com.CharunCore.server.worldgen.feature.vanilla;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline.Ctx;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.Mirror;
import com.CharunCore.server.worldgen.structure2.Rotation;
import com.CharunCore.server.worldgen.structure2.StructureBlockInfo;
import com.CharunCore.server.worldgen.structure2.StructureTemplate;
import com.CharunCore.server.worldgen.structure2.StructureTemplateManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * configured_feature 的 "feature" 字段分发与执行。
 * 各实现对照 mapping/cfr-source/net/minecraft/world/level/levelgen/feature/*.java，
 * 做了窗口级简化（越界写由 WorldGenLevel.setBlock 静默丢弃）。
 */
public final class FeatureTypes {

    private static final Set<Integer> FEATURES_CANNOT_REPLACE = new HashSet<>();
    private static final Set<String> DIRT_NAMES = Set.of(
        "dirt", "grass_block", "podzol", "coarse_dirt", "mycelium", "moss_block",
        "mud", "muddy_mangrove_roots");
    private static final Set<String> STONE_NAMES = Set.of(
        "stone", "granite", "diorite", "andesite", "deepslate", "tuff");
    private static volatile BitSet coldBiomes;

    static {
        for (String n : new String[]{"bedrock", "chest", "spawner",
            "end_portal_frame", "end_portal"}) {
            FEATURES_CANNOT_REPLACE.add(BlockStateHelper.getDefault(n));
        }
    }

    private FeatureTypes() {}

    /** 执行一个 configured feature。返回是否放置了方块。 */
    public static boolean place(String typeRaw, JsonObject cfg, Ctx ctx, int x, int y, int z) {
        String type = StateProviders.shortName(typeRaw == null ? "" : typeRaw);
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        try {
            return switch (type) {
                case "simple_block" -> simpleBlock(cfg, ctx, x, y, z);
                case "random_patch", "flower", "no_bonemeal_flower" -> patch(cfg, ctx, x, y, z);
                case "block_column" -> blockColumn(cfg, ctx, x, y, z);
                case "disk" -> disk(cfg, ctx, x, y, z);
                case "lake" -> lake(cfg, ctx, x, y, z);
                case "spring_feature" -> spring(cfg, ctx, x, y, z);
                case "freeze_top_layer" -> freezeTopLayer(ctx, x, z);
                case "forest_rock" -> forestRock(cfg, ctx, x, y, z);
                case "multiface_growth", "glow_lichen" -> multifaceGrowth(cfg, ctx, x, y, z);
                case "monster_room" -> monsterRoom(ctx, x, y, z);
                case "bamboo" -> bamboo(cfg, ctx, x, y, z);
                case "ore" -> ore(cfg, ctx, x, y, z, false);
                case "scattered_ore" -> ore(cfg, ctx, x, y, z, true);
                case "random_selector" -> randomSelector(cfg, ctx, x, y, z);
                case "simple_random_selector" -> simpleRandomSelector(cfg, ctx, x, y, z);
                case "random_boolean_selector" -> randomBooleanSelector(cfg, ctx, x, y, z);
                case "tree", "azalea_tree" ->
                    FeaturePipeline.dispatchTree(type, cfg, ctx, x, y, z);
                case "fallen_tree" -> fallenTree(cfg, ctx, x, y, z);
                // ── #5：补齐原版特征类型（实现见文件末尾，语义取自反编译
                //    net/minecraft/world/level/levelgen/feature/*.java） ──
                case "nether_forest_vegetation" -> netherForestVegetation(cfg, ctx, x, y, z);
                case "seagrass" -> seagrass(cfg, ctx, x, y, z);
                case "kelp" -> kelp(ctx, x, y, z);
                case "block_pile" -> blockPile(cfg, ctx, x, y, z);
                case "sea_pickle" -> seaPickle(cfg, ctx, x, y, z);
                case "blue_ice" -> blueIce(ctx, x, y, z);
                case "underwater_magma" -> underwaterMagma(cfg, ctx, x, y, z);
                case "netherrack_replace_blobs" -> replaceBlobs(cfg, ctx, x, y, z);
                case "glowstone_blob" -> glowstoneBlob(ctx, x, y, z);
                case "twisting_vines" -> twistingVines(cfg, ctx, x, y, z);
                case "weeping_vines" -> weepingVines(ctx, x, y, z);
                case "vines" -> vines(ctx, x, y, z);
                case "vegetation_patch", "waterlogged_vegetation_patch" ->
                    vegetationPatch(cfg, ctx, x, y, z);
                // ── #5 第二批：下界巨型菌 / 巨型蘑菇 / 冰刺 / 玄武岩 / 熔岩三角洲 / 冰山 ──
                case "huge_fungus" -> hugeFungus(cfg, ctx, x, y, z);
                case "huge_brown_mushroom" -> hugeMushroom(cfg, ctx, x, y, z, false);
                case "huge_red_mushroom" -> hugeMushroom(cfg, ctx, x, y, z, true);
                case "ice_spike" -> iceSpike(ctx, x, y, z);
                case "basalt_pillar" -> basaltPillar(ctx, x, y, z);
                case "delta_feature" -> deltaFeature(cfg, ctx, x, y, z);
                case "basalt_columns" -> basaltColumns(cfg, ctx, x, y, z);
                case "iceberg" -> iceberg(cfg, ctx, x, y, z);
                case "geode" -> geode(cfg, ctx, x, y, z);
                // ── #5 第三批：末地岛 / 末地平台 / 虚空起始平台 / 沙漠井 / 奖励箱 /
                //            滴水石锥 / 滴水石簇 / 大型滴水石 / 根系 / 幽匿斑块 ──
                case "end_island" -> endIsland(ctx, x, y, z);
                case "end_platform" -> endPlatform(ctx, x, y, z);
                case "void_start_platform" -> voidStartPlatform(ctx, x, y, z);
                case "desert_well" -> desertWell(ctx, x, y, z);
                case "bonus_chest" -> bonusChest(ctx, x, y, z);
                case "pointed_dripstone" -> pointedDripstone(cfg, ctx, x, y, z);
                case "dripstone_cluster" -> dripstoneCluster(cfg, ctx, x, y, z);
                case "large_dripstone" -> largeDripstone(cfg, ctx, x, y, z);
                case "root_system" -> rootSystem(cfg, ctx, x, y, z);
                case "sculk_patch" -> sculkPatch(cfg, ctx, x, y, z);
                // ── #5 第四批（收尾）：末地折跃门 / 化石 ──
                case "end_gateway" -> endGateway(cfg, ctx, x, y, z);
                case "fossil" -> fossil(cfg, ctx, x, y, z);
                default -> {
                    FeaturePipeline.unsupported("feature." + type);
                    yield false;
                }
            };
        } catch (Throwable t) {
            FeaturePipeline.unsupported("feature_error." + type);
            // 诊断开关：默认静默（单个特征出错不该刷屏），排查时用 -Dcharun.featureDebug=1 打出栈
            if (System.getProperty("charun.featureDebug") != null) {
                System.err.println("[feature] " + type + " 抛异常: " + t);
                t.printStackTrace(System.err);
            }
            return false;
        }
    }

    // ==================== 状态提供器包装 ====================

    /** 兼容 rotated_block_provider 与 rule_based（disk 内联形态），其余委托既有解析器。 */
    public static StateProviders.StateProvider wrapProvider(JsonElement el, String what) {
        if (el == null || el.isJsonNull()) {
            return (rng, xx, yy, zz) -> 0;
        }
        if (!el.isJsonObject()) return (rng, xx, yy, zz) -> 0;
        JsonObject o = el.getAsJsonObject();
        if (o.has("rules") && o.has("fallback")) return ruleBased(o, what);
        String t = o.has("type") ? StateProviders.shortName(o.get("type").getAsString()) : "";
        if ("rotated_block_provider".equals(t)) {
            int base = StateProviders.stateFromJson(o.getAsJsonObject("state"));
            if (base == 0) return (rng, xx, yy, zz) -> 0;
            final int b = base;
            return (rng, xx, yy, zz) ->
                BlockStateHelper.withProp(b, "axis", rng.nextBoolean() ? "x" : "z");
        }
        if ("noise_provider".equals(t) || "noise_threshold_provider".equals(t)
            || "dual_noise_provider".equals(t)) {
            FeaturePipeline.unsupported("state_provider." + t);
            int fb = o.has("state") ? StateProviders.stateFromJson(o.getAsJsonObject("state"))
                : (o.has("default_state")
                    ? StateProviders.stateFromJson(o.getAsJsonObject("default_state")) : 0);
            final int f = fb;
            return (rng, xx, yy, zz) -> f;
        }
        return StateProviders.parseStateProvider(el, what);
    }

    private static StateProviders.StateProvider ruleBased(JsonObject o, String what) {
        record Rule(int prio, BlockPredicates.BlockPredicate cond, int state) {}
        List<Rule> rules = new ArrayList<>();
        for (JsonElement e : o.getAsJsonArray("rules")) {
            JsonObject r = e.getAsJsonObject();
            int prio = r.has("priority") ? r.get("priority").getAsInt() : 0;
            BlockPredicates.BlockPredicate cond =
                BlockPredicates.parse(r.has("if_true") ? r.get("if_true") : r.get("input_predicate"),
                    FeaturePipeline.UNSUPPORTED);
            int st = r.has("state")
                ? StateProviders.stateFromJson(r.getAsJsonObject("state"))
                : (r.has("output_state")
                    ? StateProviders.stateFromJson(r.getAsJsonObject("output_state")) : 0);
            rules.add(new Rule(prio, cond, st));
        }
        rules.sort((a, b) -> Integer.compare(b.prio(), a.prio()));
        StateProviders.StateProvider fallback = wrapProvider(o.get("fallback"), what + ".fallback");
        List<Rule> rs = rules;
        return (rng, xx, yy, zz) -> {
            for (Rule r : rs) if (r.cond().test(null, xx, yy, zz)) return r.state();
            return fallback.get(rng, xx, yy, zz);
        };
    }

    private static StateProviders.StateProvider field(JsonObject cfg, String key, String defBlock) {
        if (cfg != null && cfg.has(key)) return wrapProvider(cfg.get(key), key);
        final int def = defBlock == null ? 0 : BlockStateHelper.getDefault(defBlock);
        return (rng, x, y, z) -> def;
    }

    // ==================== simple_block ====================

    /**
     * 【#97 红测开关】复现旧行为：双高植物绕过 `needsSupportBelow`（放进半空）。
     *
     * <p>★ 用 `volatile` 而非 `final`：`TestVegParity` 需要在**同一次运行内**分别测新旧两条
     * 路径，才能做"修复后至少降 X%"的相对断言（绝对比值随样本波动太大，见 #97 记录）。
     */
    /** 【#112 红测开关】复现"只落下半段"的回归（上半段丢失）。 */
    /** 【临时诊断】`-Dcharun.patchDbg` 只打印第一次 `patch()` 的 trace 状态。 */
    static boolean PATCH_DBG_DONE = false;

    /** 【#134 红测开关】恢复"任意固体顶面"的旧支撑近似（`short_grass` 会重新落满沙滩）。 */
    public static final boolean LEGACY_SOIL_SUPPORT =
        Boolean.parseBoolean(System.getProperty("charun.legacySoilSupport", "false"));

    /**
     * 【诊断】placed 特征名 → `[calls, tries, successes]`（**不清空**，跨区块累计）。
     *
     * <p>为什么不用 {@link FeaturePipeline#TRACE_TRIES}：那张表被 `FeatureDecoration`
     * 按区块打印后清空，跑完整个区域再看就全是 0（本轮踩过）。
     */
    public static final java.util.Map<String, long[]> PATCH_STAT =
        new java.util.concurrent.ConcurrentHashMap<>();

    /** 【诊断】`topPlaced|dy=N` / `topPlaced|below=X` → 成功次数（量"成功点的 dy 分布"）。 */
    public static final java.util.Map<String, Long> PATCH_DY =
        new java.util.concurrent.ConcurrentHashMap<>();

    public static final boolean LEGACY_DOUBLE_HALF =
        Boolean.parseBoolean(System.getProperty("charun.legacyDoubleHalf", "false"));

    public static volatile boolean LEGACY_DOUBLE_PLANT =
        Boolean.parseBoolean(System.getProperty("charun.legacyDoublePlant", "false"));

    /**
     * 【诊断】`large_fern` 专用的分阶段计数（`-Dcharun.featureTrace=true` 时累加）：
     * {@code [0]=进入, [1]=目标格不可进入(非空气), [2]=无支撑, [3]=双高上方被占, [4]=成功, [5]=y 偏移直方图入口}。
     *
     * <p>全局 {@link FeaturePipeline#SB_STATS} 混了所有 simple_block 特征（草/花/蕨…），
     * 没法判断"某一个特征的候选点被拒在哪一步"——这里按方块名隔离。
     */
    public static final long[] LF_STATS = new long[6];
    /** 【诊断】`patch_large_fern` 的 y 偏移直方图，下标 = `py - originY + 3`（范围 0..6）。 */
    public static final long[] LF_YOFF = new long[7];
    /** 【诊断】large_fern 成功时的落点归属：`[0]=在本区块内, [1]=落在区块外, [2]=写后读回不一致]`。 */
    public static final long[] LF_POS = new long[3];
    /** 【诊断】large_fern 因"下方无支撑"被拒时，下方那块的名字直方图。 */
    public static final java.util.Map<String, Integer> LF_NOSUP =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 【#148 诊断】`-Dcharun.vegChunkAt=cx,cz|ALL`：打印每个 `simple_block` 放置的来源特征。 */
    private static final String SB_CHUNK_AT = System.getProperty("charun.vegChunkAt");
    private static final boolean SB_CHUNK_ALL = "ALL".equals(SB_CHUNK_AT);
    private static final int SB_CHUNK_X = parseChunkComp(SB_CHUNK_AT, 0);
    private static final int SB_CHUNK_Z = parseChunkComp(SB_CHUNK_AT, 1);

    private static int parseChunkComp(String s, int i) {
        if (s == null || s.isEmpty() || "ALL".equals(s)) return Integer.MIN_VALUE;
        String[] p = s.split(",");
        if (p.length < 2) return Integer.MIN_VALUE;
        try { return Integer.parseInt(p[i].trim()); } catch (NumberFormatException e) {
            return Integer.MIN_VALUE;
        }
    }

    static boolean simpleBlock(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        StateProviders.StateProvider sp =
            cfg != null && cfg.has("to_place")
                ? wrapProvider(cfg.get("to_place"), "simple_block.to_place")
                : (rng2, xx, yy, zz) -> 0;
        int st = sp.get(ctx.rng, x, y, z);
        if (FeaturePipeline.FEATURE_TRACE) FeaturePipeline.SB_STATS[0]++;
        if (st == 0) { if (FeaturePipeline.FEATURE_TRACE) FeaturePipeline.SB_STATS[1]++; return false; }
        String nm = BlockPredicates.name(st);
        boolean lf = "large_fern".equals(nm);
        if (lf && FeaturePipeline.FEATURE_TRACE) LF_STATS[0]++;
        if (!BlockPredicates.canEnter(l.getBlock(x, y, z))) {
            if (lf && FeaturePipeline.FEATURE_TRACE) LF_STATS[1]++;
            if (FeaturePipeline.FEATURE_TRACE) FeaturePipeline.SB_STATS[2]++;
            return false;
        }
        // ★★★【#97 修复】支撑检查必须**放在双高分支之前**。
        //   旧实现先判双高并 `return true`，于是 `large_fern` / `tall_grass` / `sunflower` /
        //   `lilac` / `rose_bush` / `peony` **完全绕过**了 `needsSupportBelow` ⇒ 只要目标格和
        //   上方是空气就落，`random_patch` 的 y ±3 抖动里有 3/4 的位置是半空，全部命中。
        //   实测 `patch_large_fern` 16 株/区块（真值约 3 株），`large_fern` 方块数 178%。
        //   原版 `DoublePlantBlock.canSurvive` 同样要求下方是 `#dirt`。
        boolean isDoublePlant = nm.equals("tall_grass") || nm.equals("large_fern")
            || nm.equals("sunflower") || nm.equals("lilac")
            || nm.equals("rose_bush") || nm.equals("peony");
        // 【#97 红测开关】复现旧行为：双高植物**跳过**支撑检查（放进半空）
        // ★★★【#134】支撑判定改用原版 `canSurvive`：VegetationBlock 家族要求
        //   `下方 ∈ #dirt ∪ {farmland}`（字节码 `ejg.b`），而不是"任意固体顶面"。
        //   旧 `hasSolidTop` 过宽 ⇒ `beach` 真值 0 株 `short_grass` / 我方 26 株（全在沙上）。
        //   红测 `-Dcharun.legacySoilSupport=true` 恢复旧的"任意固体"近似。
        boolean dirtSoil = !LEGACY_SOIL_SUPPORT && BlockPredicates.needsDirtSoil(nm);
        boolean supportOk = dirtSoil
            ? BlockPredicates.hasDirtSoil(l, x, y, z)
            : (!BlockPredicates.needsSupportBelow(nm) || BlockPredicates.hasSolidTop(l, x, y - 1, z));
        if (!(LEGACY_DOUBLE_PLANT && isDoublePlant) && !supportOk) {
            if (lf && FeaturePipeline.FEATURE_TRACE) {
                LF_STATS[2]++;
                String bnm = BlockPredicates.name(l.getBlock(x, y - 1, z));
                LF_NOSUP.merge(bnm == null ? "<null>" : bnm, 1, Integer::sum);
            }
            if (FeaturePipeline.FEATURE_TRACE) {
                FeaturePipeline.SB_STATS[3]++;
                // 细分"无支撑"：下方是植物（= heightmap 被已放的草/花抬高）还是空气（= 地形斜坡）
                int below = l.getBlock(x, y - 1, z);
                String bn = BlockPredicates.name(below);
                if (below == 0 || bn == null || bn.contains("air")) {
                    FeaturePipeline.SB_STATS[7]++;
                } else {
                    FeaturePipeline.SB_STATS[6]++;
                }
            }
            return false;
        }
        // 双高植物：上下两格 half 属性分开落
        if (isDoublePlant) {
            if (!BlockPredicates.canEnter(l.getBlock(x, y + 1, z))) {
                if (lf && FeaturePipeline.FEATURE_TRACE) LF_STATS[3]++;
                if (FeaturePipeline.FEATURE_TRACE) FeaturePipeline.SB_STATS[4]++;
                return false;
            }
            int lower = BlockStateHelper.withProp(st, "half", "lower");
            int upper = BlockStateHelper.withProp(st, "half", "upper");
            int lo = lower != 0 ? lower : st;
            l.setBlock(x, y, z, lo);
            if (!LEGACY_DOUBLE_HALF) l.setBlock(x, y + 1, z, upper != 0 ? upper : st);
            if (lf && FeaturePipeline.FEATURE_TRACE) {
                LF_STATS[4]++;
                boolean inside = x >= ctx.initialX && x < ctx.initialX + 16
                              && z >= ctx.initialZ && z < ctx.initialZ + 16;
                LF_POS[inside ? 0 : 1]++;
                if (l.getBlock(x, y, z) != lo) LF_POS[2]++;
            }
            return true;
        }
        // ★ 2026-10-24：原用 plantLike 判定，它不含蘑菇/花/作物 ⇒ 特征会把它们放进半空
        //   （下界红蘑菇每区块 51~65 个 vs 真值 4 区块共 7 个）。见 needsSupportBelow 注释。
        // 【#148】`-Dcharun.vegChunkAt=cx,cz`：打印"谁把什么方块放进了这个区块"
        //   ★ 属性在类初始化时读一次（`SB_CHUNK_AT`），不能放进热路径 ——
        //     每次 simple_block 都 `System.getProperty` 会拖慢所有特征生成。
        if (SB_CHUNK_AT != null && (SB_CHUNK_ALL
                || ((x >> 4) == SB_CHUNK_X && (z >> 4) == SB_CHUNK_Z))) {
            System.out.println("[sb] " + nm + " @(" + x + "," + y + "," + z + ") by "
                + ctx.topPlaced);
        }
        l.setBlock(x, y, z, st);
        if (FeaturePipeline.FEATURE_TRACE) FeaturePipeline.SB_STATS[5]++;
        if (FeaturePipeline.FEATURE_TRACE && ctx.topPlaced != null) {
            PATCH_DY.merge(ctx.topPlaced + "|dy=" + (y - ctx.patchOriginY), 1L, Long::sum);
            PATCH_DY.merge(ctx.topPlaced + "|below="
                + BlockPredicates.name(l.getBlock(x, y - 1, z)), 1L, Long::sum);
        }
        return true;
    }

    // ==================== random_patch / flower ====================

    static boolean patch(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null || !cfg.has("feature")) return false;
        int tries = cfg.has("tries") ? cfg.get("tries").getAsInt() : 32;
        int xs = cfg.has("xz_spread") ? cfg.get("xz_spread").getAsInt()
            : (cfg.has("x_spread") ? cfg.get("x_spread").getAsInt() : 7);
        int zs = cfg.has("xz_spread") ? cfg.get("xz_spread").getAsInt()
            : (cfg.has("z_spread") ? cfg.get("z_spread").getAsInt() : 7);
        int ys = cfg.has("y_spread") ? cfg.get("y_spread").getAsInt() : 3;
        List<BlockPredicates.BlockPredicate> whitelist = predicateList(cfg.get("whitelist"));
        List<BlockPredicates.BlockPredicate> blacklist = predicateList(cfg.get("blacklist"));
        if (System.getProperty("charun.patchDbg") != null && !PATCH_DBG_DONE) {
            PATCH_DBG_DONE = true;
            System.out.println("[patchDbg] trace=" + FeaturePipeline.FEATURE_TRACE
                + " topPlaced=" + ctx.topPlaced + " tries=" + tries);
        }
        if (FeaturePipeline.FEATURE_TRACE && ctx.topPlaced != null) {
            FeaturePipeline.TRACE_TRIES.merge(ctx.topPlaced, tries, Integer::sum);
            FeaturePipeline.TRACE_PATCH_CALLS.merge(ctx.topPlaced, 1, Integer::sum);
            long[] ps = PATCH_STAT.computeIfAbsent(ctx.topPlaced, k -> new long[3]);
            synchronized (ps) { ps[0]++; ps[1] += tries; }
        }
        boolean any = false;
        // 【#148】`-Dcharun.patchChunk=cx,cz`：打印该区块内所有 random_patch 的
        //   origin / tries / 成功块数，用来定位"整片多出/缺失"的区块。
        String pchunk = System.getProperty("charun.patchChunk");
        boolean pdbg = false;
        if (pchunk != null) {
            String[] pc = pchunk.split(",");
            int tcx = Integer.parseInt(pc[0].trim()), tcz = Integer.parseInt(pc[1].trim());
            pdbg = Math.abs((x >> 4) - tcx) <= 1 && Math.abs((z >> 4) - tcz) <= 1;
        }
        if (pdbg) {
            System.out.println("[patch] " + ctx.topPlaced + " origin=(" + x + "," + y + "," + z
                + ") tries=" + tries + " spread=" + xs + "/" + ys + "/" + zs);
        }
        int placedCnt = 0;
        ctx.patchOriginY = y;
        for (int t = 0; t < tries; t++) {
            int px = x + ctx.rng.nextInt(xs + 1) - ctx.rng.nextInt(xs + 1);
            int py = y + ctx.rng.nextInt(ys + 1) - ctx.rng.nextInt(ys + 1);
            int pz = z + ctx.rng.nextInt(zs + 1) - ctx.rng.nextInt(zs + 1);
            if (FeaturePipeline.FEATURE_TRACE && "patch_large_fern".equals(ctx.topPlaced)) {
                int dy = py - y;
                if (dy >= -3 && dy <= 3) LF_YOFF[dy + 3]++;
            }
            boolean ok = true;
            for (BlockPredicates.BlockPredicate p : whitelist) {
                if (!p.test(ctx.level, px, py, pz)) { ok = false; break; }
            }
            for (BlockPredicates.BlockPredicate p : blacklist) {
                if (ok && p.test(ctx.level, px, py, pz)) { ok = false; break; }
            }
            if (!ok) continue;
            if (FeaturePipeline.executePlacedRef(cfg.get("feature"), ctx, px, py, pz)) {
                any = true;
                placedCnt++;
                if (FeaturePipeline.FEATURE_TRACE && ctx.topPlaced != null) {
                    FeaturePipeline.TRACE_BLOCKS.merge(ctx.topPlaced, 1, Integer::sum);
                    long[] ps = PATCH_STAT.computeIfAbsent(ctx.topPlaced, k -> new long[3]);
                    synchronized (ps) { ps[2]++; }
                }
            }
        }
        if (pdbg) System.out.println("[patch] " + ctx.topPlaced + " → 放置 " + placedCnt + " 块");
        return any;
    }

    private static List<BlockPredicates.BlockPredicate> predicateList(JsonElement el) {
        List<BlockPredicates.BlockPredicate> out = new ArrayList<>();
        if (el != null && el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) {
                out.add(BlockPredicates.parse(e, FeaturePipeline.UNSUPPORTED));
            }
        }
        return out;
    }

    // ==================== block_column ====================

    static boolean blockColumn(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null || !cfg.has("layers")) return false;
        boolean up = !"down".equals(
            cfg.has("direction") ? cfg.get("direction").getAsString() : "up");
        int dy = up ? 1 : -1;
        BlockPredicates.BlockPredicate allowed = cfg.has("allowed_placement")
            ? BlockPredicates.parse(cfg.get("allowed_placement"), FeaturePipeline.UNSUPPORTED)
            : (l, xx, yy, zz) -> true;
        boolean prioritizeTip = cfg.has("prioritize_tip") && cfg.get("prioritize_tip").getAsBoolean();
        JsonArray layers = cfg.getAsJsonArray("layers");
        int n = layers.size();
        int[] heights = new int[n];
        StateProviders.StateProvider[] providers = new StateProviders.StateProvider[n];
        int total = 0;
        for (int i = 0; i < n; i++) {
            JsonObject lo = layers.get(i).getAsJsonObject();
            heights[i] = Math.max(0, IntProviders.parse(lo.get("height"),
                FeaturePipeline.UNSUPPORTED).sample(ctx.rng));
            providers[i] = wrapProvider(lo.get("provider"), "block_column.layer");
            total += heights[i];
        }
        if (total == 0) return false;
        int cx = x, cy = y + dy, cz = z;
        for (int i = 0; i < total; i++) {
            if (!allowed.test(ctx.level, cx, cy, cz)) {
                truncate(heights, total, i, prioritizeTip);
                break;
            }
            cy += dy;
        }
        WorldGenLevel l = ctx.level;
        int wy = y;
        boolean placed = false;
        for (int i = 0; i < n; i++) {
            for (int k = 0; k < heights[i]; k++) {
                if (providers[i] != null) {
                    int st = providers[i].get(ctx.rng, x, wy, z);
                    if (st != 0) {
                        l.setBlock(x, wy, z, st);
                        placed = true;
                    }
                }
                wy += dy;
            }
        }
        return placed;
    }

    /** 原版 BlockColumnFeature.truncate。 */
    private static void truncate(int[] arr, int total, int idx, boolean prioritizeTip) {
        int remaining = total - idx;
        int step = prioritizeTip ? 1 : -1;
        int start = prioritizeTip ? 0 : arr.length - 1;
        int end = prioritizeTip ? arr.length : -1;
        for (int i = start; i != end && remaining > 0; i += step) {
            int cut = Math.min(arr[i], remaining);
            arr[i] -= cut;
            remaining -= cut;
        }
    }

    // ==================== disk ====================

    static boolean disk(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        int r = Math.max(0, IntProviders.parse(
            cfg.has("radius") ? cfg.get("radius") : cfg.get("radius_uniform"),
            FeaturePipeline.UNSUPPORTED).sample(ctx.rng));
        int hh = cfg.has("half_height") ? cfg.get("half_height").getAsInt() : 1;
        BlockPredicates.BlockPredicate target = cfg.has("target")
            ? BlockPredicates.parse(cfg.get("target"), FeaturePipeline.UNSUPPORTED)
            : (l, xx, yy, zz) -> true;
        StateProviders.StateProvider prov = cfg.has("state_provider")
            ? wrapProvider(cfg.get("state_provider"), "disk.state_provider")
            : (rng, xx, yy, zz) -> 0;
        WorldGenLevel l = ctx.level;
        int top = y + hh;
        int bottom = y - hh - 1;
        boolean any = false;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dz * dz > r * r) continue;
                boolean run = false;
                for (int i = top; i > bottom; i--) {
                    if (target.test(l, x + dx, i, z + dz)) {
                        int st = prov.get(ctx.rng, x + dx, i, z + dz);
                        if (st != 0) l.setBlock(x + dx, i, z + dz, st);
                        any = true;
                        run = true;
                    } else {
                        run = false;
                    }
                }
            }
        }
        return any;
    }

    // ==================== lake ====================

    static boolean lake(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        if (y <= l.getMinY() + 4) return false;
        StateProviders.StateProvider fluidP = field(cfg, "fluid", "water");
        StateProviders.StateProvider barrierP = field(cfg, "barrier", "stone");
        int bx = x, bz = z;
        int by = y - 4;
        int fluid = fluidP.get(ctx.rng, bx, by, bz);
        if (fluid == 0) return false;
        boolean[][][] filled = new boolean[16][8][16];
        int blobs = ctx.rng.nextInt(4) + 4;
        for (int i = 0; i < blobs; i++) {
            double dx = ctx.rng.nextDouble() * 6.0 + 3.0;
            double dy = ctx.rng.nextDouble() * 4.0 + 2.0;
            double dz = ctx.rng.nextDouble() * 6.0 + 3.0;
            double cxx = ctx.rng.nextDouble() * (16.0 - dx - 2.0) + 1.0 + dx / 2.0;
            double cyy = ctx.rng.nextDouble() * (8.0 - dy - 4.0) + 2.0 + dy / 2.0;
            double czz = ctx.rng.nextDouble() * (16.0 - dz - 2.0) + 1.0 + dz / 2.0;
            for (int j = 1; j < 15; j++) {
                for (int k = 1; k < 15; k++) {
                    for (int m = 1; m < 7; m++) {
                        double a = (j - cxx) / (dx / 2.0);
                        double b = (m - cyy) / (dy / 2.0);
                        double c = (k - czz) / (dz / 2.0);
                        if (a * a + b * b + c * c < 1.0) filled[j][m][k] = true;
                    }
                }
            }
        }
        int[][] dirs6 = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};
        for (int j = 0; j < 16; j++) {
            for (int k = 0; k < 16; k++) {
                for (int m = 0; m < 8; m++) {
                    if (filled[j][m][k]) continue;
                    boolean border = false;
                    for (int[] d : dirs6) {
                        int nj = j + d[0], nm = m + d[1], nk = k + d[2];
                        if (nj < 0 || nj > 15 || nm < 0 || nm > 7 || nk < 0 || nk > 15) continue;
                        if (filled[nj][nm][nk]) { border = true; break; }
                    }
                    if (!border) continue;
                    int cur = l.getBlock(bx + j, by + m, bz + k);
                    if (m >= 4 && BlockPredicates.liquid(cur)) return false;
                    if (m >= 4 || BlockStateHelper.isSolidOpaque(cur) || cur == fluid) continue;
                    return false;
                }
            }
        }
        for (int j = 0; j < 16; j++) {
            for (int k = 0; k < 16; k++) {
                for (int m = 0; m < 8; m++) {
                    if (!filled[j][m][k]) continue;
                    int ax = bx + j, ay = by + m, az = bz + k;
                    int cur = l.getBlock(ax, ay, az);
                    if (FEATURES_CANNOT_REPLACE.contains(cur)) continue;
                    l.setBlock(ax, ay, az, m >= 4 ? 0 : fluid);
                }
            }
        }
        int barrier = barrierP.get(ctx.rng, bx, by, bz);
        if (barrier != 0) {
            for (int j = 0; j < 16; j++) {
                for (int k = 0; k < 16; k++) {
                    for (int m = 0; m < 8; m++) {
                        if (filled[j][m][k]) continue;
                        boolean border = false;
                        for (int[] d : dirs6) {
                            int nj = j + d[0], nm = m + d[1], nk = k + d[2];
                            if (nj < 0 || nj > 15 || nm < 0 || nm > 7 || nk < 0 || nk > 15) continue;
                            if (filled[nj][nm][nk]) { border = true; break; }
                        }
                        if (!border) continue;
                        if (m >= 4 && ctx.rng.nextInt(2) == 0) continue;
                        int ax = bx + j, ay = by + m, az = bz + k;
                        int cur = l.getBlock(ax, ay, az);
                        if (!BlockStateHelper.isSolidOpaque(cur)) continue;
                        l.setBlock(ax, ay, az, barrier);
                    }
                }
            }
        }
        return true;
    }

    // ==================== spring_feature ====================

    static boolean spring(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null || !cfg.has("valid_blocks")) return false;
        WorldGenLevel l = ctx.level;
        Set<Integer> valid = new HashSet<>();
        for (JsonElement e : cfg.getAsJsonArray("valid_blocks")) {
            valid.add(BlockStateHelper.getDefault(StateProviders.shortName(e.getAsString())));
        }
        int rockCount = cfg.has("rock_count") ? cfg.get("rock_count").getAsInt() : 4;
        int holeCount = cfg.has("hole_count") ? cfg.get("hole_count").getAsInt() : 1;
        boolean requiresBelow = !cfg.has("requires_block_below")
            || cfg.get("requires_block_below").getAsBoolean();
        int fluid = StateProviders.stateFromJson(cfg.getAsJsonObject("state"));
        if (fluid == 0) return false;
        if (!valid.contains(l.getBlock(x, y + 1, z))) return false;
        if (requiresBelow && !valid.contains(l.getBlock(x, y - 1, z))) return false;
        int here = l.getBlock(x, y, z);
        boolean hereEmpty = here == 0;
        if (!hereEmpty && !valid.contains(here)) return false;
        int rocks = 0;
        int holes = 0;
        int[] sides = {x - 1, x + 1};
        int[] sidesZ = {z - 1, z + 1};
        for (int sx : sides) {
            if (valid.contains(l.getBlock(sx, y, z))) rocks++;
            if (l.getBlock(sx, y, z) == 0) holes++;
        }
        for (int sz : sidesZ) {
            if (valid.contains(l.getBlock(x, y, sz))) rocks++;
            if (l.getBlock(x, y, sz) == 0) holes++;
        }
        int below = l.getBlock(x, y - 1, z);
        if (valid.contains(below)) rocks++;
        if (below == 0) holes++;
        if (rocks != rockCount || holes != holeCount) return false;
        l.setBlock(x, y, z, fluid);
        return true;
    }

    // ==================== freeze_top_layer ====================

    static boolean freezeTopLayer(Ctx ctx, int x, int z) {
        WorldGenLevel l = ctx.level;
        BitSet cold = coldBiomes();
        int ice = BlockStateHelper.getDefault("ice");
        int snowLayer = BlockStateHelper.getDefault("snow");
        int grassBlock = BlockStateHelper.getDefault("grass_block");
        int bx = (x >> 4) << 4;
        int bz = (z >> 4) << 4;
        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) {
                int wx = bx + i, wz = bz + j;
                int h = PlacementModifiers.colHeight(ctx,
                    PlacementModifiers.HM_MOTION_BLOCKING, wx, wz);
                if (h == Integer.MIN_VALUE || h <= l.getMinY() + 1) continue;
                int bid = ctx.biomeAt.applyAsInt(wx, wz);
                if (bid < 0 || !cold.get(bid)) continue;
                // ★★★【2026-10-24 修复】`colHeight` 返回的是**最高阻挡方块**的 Y（不是"它上面那格"）。
                //   原版 `SnowAndFreezeFeature`：
                //     BlockPos hp = level.getHeightmapPos(MOTION_BLOCKING, pos);   // = 最高阻挡块 **+1**
                //     BlockPos below = hp.below();                                 // = 最高阻挡块
                //     if (biome.shouldFreeze(level, below, false)) setBlock(below, ICE);
                //     if (biome.shouldSnow(level, hp))             setBlock(hp, SNOW);
                //   ⇒ 冰写在 `h`（水那格），雪写在 `h + 1`（顶上那格空气）。
                //   旧实现用 `h-1`/`h-2` —— **整体下移两格**：树冠下 h 是树叶、h-1 是空气，
                //   于是雪被放进半空（#21 的浮空样本 `snow@... below=air`）。
                //   另外两个判定在原版是**独立**的（结冰的水面上照样有雪），旧实现写成 else-if。
                // ★ `colHeight` 返回的是 `y + 1`，即**顶上那格空气**（= 原版
                //   `getHeightmapPos(MOTION_BLOCKING)`），所以：
                //     最高阻挡方块 = h - 1（可能是水/冰/草/树叶）
                //     雪位         = h     （顶上那格空气）
                int topCell = h - 1;
                int snowY = h;
                if (BlockPredicates.isWaterName(BlockPredicates.name(l.getBlock(wx, topCell, wz)))) {
                    l.setBlock(wx, topCell, wz, ice);
                }
                if (snowY <= ctx.maxY() && l.getBlock(wx, snowY, wz) == 0) {
                    l.setBlock(wx, snowY, wz, snowLayer);
                    int ground = l.getBlock(wx, topCell, wz);
                    if (ground == grassBlock) {
                        int snowy = BlockStateHelper.withProp(ground, "snowy", "true");
                        l.setBlock(wx, topCell, wz, snowy != 0 ? snowy : ground);
                    }
                }
            }
        }
        return true;
    }

    private static BitSet coldBiomes() {
        BitSet b = coldBiomes;
        if (b == null) {
            b = new BitSet();
            for (String n : new String[]{"snowy_plains", "ice_spikes", "snowy_beach",
                "snowy_taiga", "frozen_ocean", "frozen_river", "frozen_peaks",
                "jagged_peaks", "grove", "snowy_slopes", "deep_frozen_ocean"}) {
                int id = RegistryHelper.biomeNameToId(n);
                if (id >= 0) b.set(id);
            }
            coldBiomes = b;
        }
        return b;
    }

    // ==================== forest_rock（block_blob） ====================

    static boolean forestRock(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        int state = StateProviders.stateFromJson(cfg.getAsJsonObject("state"));
        if (state == 0) return false;
        int minY = l.getMinY();
        while (y > minY + 3) {
            int below = l.getBlock(x, y - 1, z);
            String bn = BlockPredicates.name(below);
            boolean empty = below == 0;
            if (!empty && (DIRT_NAMES.contains(bn) || STONE_NAMES.contains(bn))) break;
            y--;
        }
        if (y <= minY + 3) return false;
        for (int i = 0; i < 3; i++) {
            int rx = ctx.rng.nextInt(2);
            int ry = ctx.rng.nextInt(2);
            int rz = ctx.rng.nextInt(2);
            float rad = (rx + ry + rz) * 0.333f + 0.5f;
            for (int dx = -rx; dx <= rx; dx++) {
                for (int dy = -ry; dy <= ry; dy++) {
                    for (int dz = -rz; dz <= rz; dz++) {
                        if (dx * dx + dy * dy + dz * dz > rad * rad) continue;
                        l.setBlock(x + dx, y + dy, z + dz, state);
                    }
                }
            }
            x += -1 + ctx.rng.nextInt(2);
            y += -ctx.rng.nextInt(2);
            z += -1 + ctx.rng.nextInt(2);
        }
        return true;
    }

    // ==================== geode ====================
    // 对照原版 GeodeFeature（混淆 eyd，1.21.11），按 javap -c 字节码 + CFR 复原件逐条翻译。
    //
    // 复原件（CFR eyd.java）关键结构：
    //   $$12 span = numPoints / outerWallDistance.getMaxValue()      ← getMaxValue，不是采样！
    //   $$16 = 1/sqrt(layers.filling)                                ← filling 阈值（无 span）
    //   $$17 = 1/sqrt(layers.innerLayer   + span)
    //   $$18 = 1/sqrt(layers.middleLayer  + span)
    //   $$19 = 1/sqrt(layers.outerLayer   + span)
    //   $$20 = 1/sqrt(crack.baseCrackSize + rng.nextDouble()/2 + (numPoints>3 ? span : 0))
    //   $$21 = rng.nextFloat() < crack.generateCrackChance
    // 循环体（is.c(origin.offset(min,min,min), origin.offset(max,max,max))，33³ 格）：
    //   sumP = Σ invSqrt(pos.distSqr(pt) + pointOffset) + noise
    //   sumC = Σ invSqrt(pos.distSqr(crackPt) + crackPointOffset) + noise
    //   if (sumP < $$19) continue;                                    // 外层之外 → 跳过
    //   if ($$21 && sumC >= $$20 && sumP < $$16) { 裂纹; continue; }
    //   if (sumP >= $$16) { filling(AIR); continue; }
    //   if (sumP >= $$17) { alt = nextFloat()<useAlternateLayer0; ...; continue; }
    //   if (sumP >= $$18) { middle(calcite); continue; }
    //   if (sumP >= $$19) { outer(smooth_basalt); }
    //
    // ★ 写方块一律走 safeSetBlock 语义（exx.a(dxn,is,eoh,Predicate)）：
    //     if (!currentState.is(#features_cannot_replace)) level.setBlock(pos, state, 2);
    //   我曾无条件写，会把 bedrock/spawner/chest 等覆盖掉。
    // ★ 裂纹分支清掉的是「自己」为 AIR；对相邻流体调的是
    //     level.scheduleTick(neighbourPos, fluidType, 0)   ← 不是写空气！
    private static final int[] GEODE_DIRS = {0, -1, 0, 0, 1, 0, 0, 0, -1, 0, 0, 1, -1, 0, 0, 1, 0, 0};

    /** 测试钩子：最近一次晶洞 origin（null 表示本次会话尚未放过晶洞）。 */
    public static volatile int[] LAST_GEODE_ORIGIN;

    static boolean geode(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        // 测试钩子：记录最近一次晶洞 origin（开销 = 一次 int[3] 分配，晶洞极稀疏）。
        LAST_GEODE_ORIGIN = new int[]{x, y, z};
        if (System.getProperty("charun.geodeDebug") != null) {
            System.err.println("[geode] origin=(" + x + "," + y + "," + z + ")"
                + " decoChunkOrigin=(" + ctx.chunkOriginX + "," + ctx.chunkOriginZ + ")"
                + " minY=" + ctx.minY() + " maxY=" + ctx.maxY()
                + " levelSeed=" + ctx.level.getSeed());
        }

        JsonObject blocks = cfg.getAsJsonObject("blocks");
        JsonObject layers = cfg.getAsJsonObject("layers");
        JsonObject crack = cfg.getAsJsonObject("crack");
        if (blocks == null || layers == null || crack == null) return false;

        int minGenOffset = cfg.has("min_gen_offset") ? cfg.get("min_gen_offset").getAsInt() : -16;
        int maxGenOffset = cfg.has("max_gen_offset") ? cfg.get("max_gen_offset").getAsInt() : 16;
        double usePotentialPlacementsChance = cfg.has("use_potential_placements_chance")
            ? cfg.get("use_potential_placements_chance").getAsDouble() : 0.35;
        double useAlternateLayer0Chance = cfg.has("use_alternate_layer0_chance")
            ? cfg.get("use_alternate_layer0_chance").getAsDouble() : 0.0;
        boolean placementsRequireLayer0Alternate = !cfg.has("placements_require_layer0_alternate")
            || cfg.get("placements_require_layer0_alternate").getAsBoolean();
        double noiseMultiplier = cfg.has("noise_multiplier")
            ? cfg.get("noise_multiplier").getAsDouble() : 0.05;
        int invalidBlocksThreshold = cfg.has("invalid_blocks_threshold")
            ? cfg.get("invalid_blocks_threshold").getAsInt() : 1;

        // ── 层阈值（bytecode 128-219 精确式；numPoints=$$8=distribution_points 采样） ──
        int numPoints = uniformSample(rng, cfg, "distribution_points", 3, 4);
        double span = (double) numPoints / (double) rngUniformMax(cfg, "outer_wall_distance", 6);
        double thrOuter = 1.0 / Math.sqrt(layers.get("outer_layer").getAsDouble() + span);
        double thrMiddle = 1.0 / Math.sqrt(layers.get("middle_layer").getAsDouble() + span);
        double thrInner = 1.0 / Math.sqrt(layers.get("inner_layer").getAsDouble() + span);
        double thrFilling = 1.0 / Math.sqrt(layers.get("filling").getAsDouble());
        // $$20 = 1/sqrt(crack.base + rng.nextDouble()/2 + (numPoints > 3 ? span : 0))
        // 注意 rng.nextDouble() 在此消耗 1 次 RNG，且在 generateCracks 判定之前。
        double baseCrack = crack.has("base_crack_size")
            ? crack.get("base_crack_size").getAsDouble() : 2.0;
        double crackDoubleTrace = rng.nextDouble();
        double thrCrack = 1.0 / Math.sqrt(baseCrack + crackDoubleTrace / 2.0
            + (numPoints > 3 ? span : 0.0));

        double crackChance = crack.has("generate_crack_chance")
            ? crack.get("generate_crack_chance").getAsDouble() : 1.0;
        double crackFloatTrace = rng.nextFloat();
        boolean generateCracks = crackFloatTrace < crackChance;

        int pxMin = rngUniformMin(cfg, "outer_wall_distance", 4);
        int pxMax = rngUniformMax(cfg, "outer_wall_distance", 6);
        int poMin = rngUniformMin(cfg, "point_offset", 1);
        int poMax = rngUniformMax(cfg, "point_offset", 2);
        int cpOffset = crack.has("crack_point_offset")
            ? crack.get("crack_point_offset").getAsInt() : 2;

        // ── 收集分布点（bytecode 250-375）：每个点消耗 3 次 outer_wall_distance + 1 次 point_offset ──
        List<int[]> points = new ArrayList<>();
        List<Integer> offsets = new ArrayList<>();
        int invalid = 0;
        boolean dbg = System.getProperty("charun.geodeDebug") != null;
        if (dbg) System.err.println("[geodeRng] numPoints=" + numPoints
            + " crackDouble=" + crackDoubleTrace + " crackFloat=" + crackFloatTrace);
        for (int i = 0; i < numPoints; i++) {
            int ox = uniformSample(rng, pxMin, pxMax);
            int oy = uniformSample(rng, pxMin, pxMax);
            int oz = uniformSample(rng, pxMin, pxMax);
            int wx = x + ox, wy = y + oy, wz = z + oz;
            int st = l.getBlock(wx, wy, wz);
            // eoh.l() = isAir() = AIR || CAVE_AIR；eoh.a(tag) = 命中 geode_invalid_blocks
            if ((isAirLikeState(st) || isGeodeInvalid(st)) && ++invalid > invalidBlocksThreshold) {
                return false;
            }
            points.add(new int[]{wx, wy, wz});
            int po = uniformSample(rng, poMin, poMax);
            offsets.add(po);
            if (dbg) System.err.println("[geodeRng] point[" + i + "] offset=(" + ox + "," + oy + "," + oz + ") po=" + po);
        }

        // ── 裂纹基点（bytecode 376-631）：roll=nextInt(4)，r = numPoints*2+1 ──
        int[][] crackPts = EMPTY_CPS;
        if (generateCracks) {
            int roll = rng.nextInt(4);
            int r = numPoints * 2 + 1;
            crackPts = switch (roll) {
                case 0 -> new int[][]{{r, 7, 0}, {r, 5, 0}, {r, 1, 0}};
                case 1 -> new int[][]{{0, 7, r}, {0, 5, r}, {0, 1, r}};
                case 2 -> new int[][]{{r, 7, r}, {r, 5, r}, {r, 1, r}};
                default -> new int[][]{{0, 7, 0}, {0, 5, 0}, {0, 1, 0}};
            };
        }

        // ── 噪声（bytecode 52-89）：evp(new eur(seed)).J() 起种子 ──
        GeodeNoise noise = GeodeNoise.create(ctx, -4, 1.0);

        List<int[]> potential = new ArrayList<>();
        for (int bx = minGenOffset; bx <= maxGenOffset; bx++) {
            for (int bz = minGenOffset; bz <= maxGenOffset; bz++) {
                for (int by = minGenOffset; by <= maxGenOffset; by++) {
                    int wx = x + bx, wy = y + by, wz = z + bz;
                    // 诊断开关 -Dcharun.geodeNoise=0 可关掉噪声，做体积归因对照实验。
                    double noiseVal = noise.sample(wx, wy, wz) * noiseMultiplier;
                    if (System.getProperty("charun.geodeNoise", "1").equals("0")) noiseVal = 0.0;
                    double sumP = 0.0, sumC = 0.0;
                    for (int i = 0; i < points.size(); i++) {
                        int[] p = points.get(i);
                        double ddx = wx - p[0], ddy = wy - p[1], ddz = wz - p[2];
                        // 原版：Mth.invSqrt(pos.distSqr(point) + pointOffset)
                        //   — 加的是 pointOffset **原值**（不是平方）。字节码 770-805：
                        //   `bgj.i(is.j(Vec3i) + (double) Integer)`，其中 is.j = Vec3i.distSqr
                        //   （继承方法，javap -p 不列，映射见 server.txt「Vec3i distSqr -> j」）。
                        double off = offsets.get(i);
                        sumP += 1.0 / Math.sqrt(ddx * ddx + ddy * ddy + ddz * ddz + off) + noiseVal;
                    }
                    for (int[] c : crackPts) {
                        double ddx = wx - (x + c[0]), ddy = wy - (y + c[1]), ddz = wz - (z + c[2]);
                        sumC += 1.0 / Math.sqrt(ddx * ddx + ddy * ddy + ddz * ddz + (double) cpOffset)
                            + noiseVal;
                    }
                    if (sumP < thrOuter) continue;

                    if (generateCracks && sumC >= thrCrack && sumP < thrFilling) {
                        // 裂纹：把自己写成 AIR；相邻流体只「调度流体刻」，
                        // 原版是 level.scheduleTick(pos2, fluidState.getType(), 0)，
                        // 绝不写空气（写空气会凭空删水）。
                        setGeo(l, wx, wy, wz, Blocks.AIR);
                        for (int d = 0; d < GEODE_DIRS.length; d += 3) {
                            int fx = wx + GEODE_DIRS[d];
                            int fy = wy + GEODE_DIRS[d + 1];
                            int fz = wz + GEODE_DIRS[d + 2];
                            if (isFluidState(l.getBlock(fx, fy, fz))) {
                                l.scheduleFluidTick(fx, fy, fz);
                            }
                        }
                        continue;
                    }
                    if (sumP >= thrFilling) {
                        setGeo(l, wx, wy, wz, Blocks.AIR);
                    } else if (sumP >= thrInner) {
                        boolean alt = (double) rng.nextFloat() < useAlternateLayer0Chance;
                        setGeo(l, wx, wy, wz, alt ? buddingAmethyst() : amethystBlock());
                        if ((!placementsRequireLayer0Alternate || alt)
                            && (double) rng.nextFloat() < usePotentialPlacementsChance) {
                            potential.add(new int[]{(wx), wy, wz});
                        }
                    } else if (sumP >= thrMiddle) {
                        setGeo(l, wx, wy, wz, calcite());
                    } else {
                        setGeo(l, wx, wy, wz, smoothBasalt());
                    }
                }
            }
        }

        // ── potential placements（bytecode 1215-1404；CFR eyd.java 尾段） ──
        // 每个候选点：
        //   state = Util.getRandom(inner_placements, rng)           ← 消耗 1 次 nextInt
        //   for (dir : Direction.values()) {                        ← DOWN,UP,NORTH,SOUTH,WEST,EAST
        //       if (state.hasProperty(FACING))    state = state.set(FACING, dir);
        //       neighbour = level.getBlockState(pos.relative(dir));
        //       if (state.hasProperty(WATERLOGGED)) state = state.set(WATERLOGGED,
        //                                              neighbour.getFluidState().isSource());
        //       if (BuddingAmethystBlock.canClusterGrowAtState(neighbour)) {
        //           safeSetBlock(level, pos.relative(dir), state, predicate); break;
        //       }
        //   }
        // ★ canClusterGrowAtState（dzz.h）= isAir() || (state.is(WATER) && fluidAmount == 8)
        //   ——「水」要求是<b>水源</b>，不是任意流体；我旧实现写成 `air || 任意水/岩浆` 过宽。
        // ★ WATERLOGGED 取的是<b>邻居</b>的流体是否 source，不是我旧实现的「不设该属性」。
        boolean hasFace = false, hasWaterlogged = false;
        for (int[] pos : potential) {
            int state = randomInnerPlacement(rng);
            hasFace = BlockStateHelper.getProp(state, "facing") != null;
            hasWaterlogged = BlockStateHelper.getProp(state, "waterlogged") != null;
            for (int d = 0; d < GEODE_DIRS.length; d += 3) {
                int nx = pos[0] + GEODE_DIRS[d];
                int ny = pos[1] + GEODE_DIRS[d + 1];
                int nz = pos[2] + GEODE_DIRS[d + 2];
                int placed = state;
                if (hasFace) {
                    int with = BlockStateHelper.withProp(placed, "facing", facingNameOf(d));
                    if (with != 0) placed = with;
                }
                int nb = l.getBlock(nx, ny, nz);
                if (hasWaterlogged) {
                    boolean src = isFluidSource(nb);
                    int with = BlockStateHelper.withProp(placed, "waterlogged",
                        src ? "true" : "false");
                    if (with != 0) placed = with;
                }
                if (!canClusterGrowAtState(nb)) continue;
                setGeo(l, nx, ny, nz, placed);
                break;
            }
        }
        return true;
    }

    private static String facingNameOf(int dirIdx) {
        if (GEODE_DIRS[dirIdx + 1] == 1) return "up";
        if (GEODE_DIRS[dirIdx + 1] == -1) return "down";
        if (GEODE_DIRS[dirIdx + 2] == 1) return "south";
        if (GEODE_DIRS[dirIdx + 2] == -1) return "north";
        return GEODE_DIRS[dirIdx] == 1 ? "east" : "west";
    }

    /**
     * 原版 {@code BuddingAmethystBlock.canClusterGrowAtState(state)}
     * = {@code state.isAir() || (state.is(Blocks.WATER) && state.getFluidState().getAmount() == 8)}。
     * <p>水 {@code level} 属性 0..15 对应 {@code amount = 8 - level}，故 {@code amount == 8}
     * ⇔ {@code level == 0}（水源方块）。
     */
    private static boolean canClusterGrowAtState(int st) {
        if (isAirLikeState(st)) return true;
        String n = BlockPredicates.name(st);
        if (!"water".equals(n) && !"flowing_water".equals(n)) return false;
        String lvl = BlockStateHelper.getProp(st, "level");
        return lvl == null || "0".equals(lvl);
    }

    /** 原版 {@code FluidState.isSource()}：water/lava 的 level == 0。 */
    private static boolean isFluidSource(int st) {
        String n = BlockPredicates.name(st);
        if (n == null) return false;
        if (!"water".equals(n) && !"flowing_water".equals(n)
            && !"lava".equals(n) && !"flowing_lava".equals(n)) {
            return false;
        }
        String lvl = BlockStateHelper.getProp(st, "level");
        return lvl == null || "0".equals(lvl);
    }

    private static final int[][] EMPTY_CPS = new int[0][];

    private static int[] innerPlacements;

    private static int randomInnerPlacement(RandomSource rng) {
        if (innerPlacements == null) {
            innerPlacements = new int[]{
                BlockStateHelper.getDefault("small_amethyst_bud"),
                BlockStateHelper.getDefault("medium_amethyst_bud"),
                BlockStateHelper.getDefault("large_amethyst_bud"),
                BlockStateHelper.getDefault("amethyst_cluster"),
            };
        }
        return innerPlacements[rng.nextInt(innerPlacements.length)];
    }

    /**
     * 原版 {@code Feature.safeSetBlock(level, pos, state, predicate)} 的等价物：
     * <pre>
     *   if (predicate.test(level.getBlockState(pos))) level.setBlock(pos, state, 2);
     * </pre>
     * 晶洞用的谓词是 {@code Feature.isReplaceable(#features_cannot_replace)}
     * = {@code state -> !state.is(#features_cannot_replace)}。
     * <p>★ 我曾无条件 setBlock —— 那会把 bedrock / spawner / chest / end_portal_frame /
     * reinforced_deepslate / trial_spawner / vault 一并覆盖掉。这里补上闸门。
     */
    private static void setGeo(WorldGenLevel l, int x, int y, int z, int state) {
        int cur = l.getBlock(x, y, z);
        if (isCannotReplace(cur)) return;
        l.setBlock(x, y, z, state);
    }

    /** #minecraft:features_cannot_replace 成员判定（缓存 stateId 集合）。 */
    private static Set<Integer> cannotReplaceIds;

    private static boolean isCannotReplace(int stateId) {
        if (cannotReplaceIds == null) {
            Set<Integer> ids = new HashSet<>();
            for (String n : BlockPredicates.blockTag("features_cannot_replace")) {
                int id = BlockStateHelper.getDefault(n);
                if (id != 0) ids.add(id);
            }
            cannotReplaceIds = ids;
        }
        return cannotReplaceIds.contains(stateId);
    }

    private static int caveAirState = -1;

    /** eoh.l() = isAir()：AIR 或 CAVE_AIR。 */
    private static boolean isAirLikeState(int st) {
        if (st == 0) return true;
        if (caveAirState < 0) caveAirState = BlockStateHelper.getDefault("cave_air");
        return st == caveAirState;
    }

    private static boolean isFluidState(int st) {
        String n = BlockPredicates.name(st);
        return BlockPredicates.isWaterName(n) || "lava".equals(n);
    }

    /**
     * eoh.a(#minecraft:geode_invalid_blocks)：真值 tag 内容为
     * {@code bedrock, water, lava, ice, packed_ice, blue_ice}（见
     * json/minecraft/tags/block/geode_invalid_blocks.json）。
     *
     * <p>★ 我旧实现是一份<b>手写近似集合</b>，多列了 {@code cave_air / void_air /
     * snow_block / powder_snow} 又少列了 {@code packed_ice / blue_ice / ice} 的完整语义。
     * 该集合参与「分布点无效计数」，一旦判错会改变 {@code invalid > threshold} 的
     * 提前 return 时机 → 连带改变整个 RNG 流，因此必须严格按 tag。
     */
    private static Set<String> geodeInvalidNames;

    private static boolean isGeodeInvalid(int st) {
        if (geodeInvalidNames == null) {
            geodeInvalidNames = Set.copyOf(BlockPredicates.blockTag("geode_invalid_blocks"));
        }
        String n = BlockPredicates.name(st);
        return n != null && geodeInvalidNames.contains(n);
    }
    private static int buddingAmethyst() { return BlockStateHelper.getDefault("budding_amethyst"); }
    private static int amethystBlock() { return BlockStateHelper.getDefault("amethyst_block"); }
    private static int calcite() { return BlockStateHelper.getDefault("calcite"); }
    private static int smoothBasalt() { return BlockStateHelper.getDefault("smooth_basalt"); }

    private static final class Blocks {
        static final int AIR = 0;
    }

    /**
     * 原版 {@code UniformInt.sample(RandomSource)}（混淆 {@code ccn.a(bgr)}）的等价物。
     *
     * <p>★ 映射澄清（2026-10-23 javap 终裁）：{@code ccn} = {@code UniformInt}（单层），
     * {@code cbz} = {@code BiasedToBottomInt}（双层）—— 两者都继承 {@code cch}(IntProvider)
     * 且字段布局相同(b=min, f=max)，只按类名/字段猜会混淆；本项目历史上就因此把
     * {@code uniformSample} 错改成双层，后回滚。改混淆名必须查映射表反查。
     *
     * <p>★ 字节码证据（1.21.11 {@code ccn}）：
     * <pre>
     *   public int a(bgr):                       // = sample
     *       aload_1; getfield ccn.b:int          // minInclusive
     *       aload_0; getfield ccn.f:int          // maxInclusive
     *       invokestatic bgj.b:(Lbgr;II)I        // Mth.nextInt(rng, min, max)
     *   public static int bgj.b(bgr, int, int):
     *       rng.nextInt(max - min + 1) + min
     * </pre>
     * ⇒ <b>单层 {@code min + rng.nextInt(max - min + 1)}，只消耗 1 次 nextInt</b>。
     *
     * <p>★ 历史 bug：这里曾写成双层 {@code min + nextInt(nextInt(span)+1)}，
     * 注释还写着"原版是双层 nextInt" —— 注释与实现一起错。
     * 后果：晶洞每采一个 outer_wall_distance / point_offset 就多消耗 1 次 RNG，
     * 整个晶洞的分布点全错位（实测 idx=3 时晶洞落到 (22,-44,70)，真值在 (19,10,13)）。
     */
    private static int uniformSample(RandomSource rng, int min, int max) {
        if (min >= max) return min;
        return min + rng.nextInt(max - min + 1);
    }

    private static int uniformSample(RandomSource rng, JsonObject cfg, String key, int defMin, int defMax) {
        return uniformSample(rng, rngUniformMin(cfg, key, defMin), rngUniformMax(cfg, key, defMax));
    }

    private static int rngUniformMin(JsonObject cfg, String key, int def) {
        JsonObject o = cfg.getAsJsonObject(key);
        return o != null && o.has("min_inclusive") ? o.get("min_inclusive").getAsInt() : def;
    }

    private static int rngUniformMax(JsonObject cfg, String key, int def) {
        JsonObject o = cfg.getAsJsonObject(key);
        return o != null && o.has("max_inclusive") ? o.get("max_inclusive").getAsInt() : def;
    }

    // ==================== multiface_growth（glow_lichen） ====================

    /** 6 个方向（只用于 `spreadAll` 的 `Direction.allShuffled`）。 */
    private static final int[][] ALL_DIRS = {
        {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}
    };
    private static final int[] DIR_DOWN = ALL_DIRS[0];
    private static final int[] DIR_UP = ALL_DIRS[1];
    private static final int[] DIR_NORTH = ALL_DIRS[2];
    private static final int[] DIR_SOUTH = ALL_DIRS[3];
    private static final int[] DIR_WEST = ALL_DIRS[4];
    private static final int[] DIR_EAST = ALL_DIRS[5];

    /**
     * `multiface_growth`（原版 `MultifaceGrowthFeature`(`eyp`) + `MultifaceGrowthConfiguration`(`fah`)
     * + `MultifaceBlock`(`eey`) + `MultifaceSpreader`(`efa`)）。
     *
     * <h2>★★★ 逐条对照 `javap -c`（2026-11-07 重写）</h2>
     * <pre>
     *   if (!isAir(state)) return false;                                  // eyp.c(eoh) = isAir() || is(WATER)
     *   List&lt;Direction&gt; dirs = cfg.placeDirections(rng);                  // fah.a(bgr) = shuffledCopy
     *   if (placeGrowthIfPossible(level, pos, state, cfg, rng, dirs)) return true;
     *   for (Direction d : dirs) {                                        // 迭代**同一份**已 shuffle 的列表
     *       dirs2 = cfg.getPlaceDirections(rng, d.getOpposite());          // ★ 每个方向各 shuffle 一次
     *       mpos.set(pos);
     *       for (int i = 0; i &lt; cfg.searchRange; i++) {
     *           mpos.move(d);
     *           BlockState st = level.getBlockState(mpos);
     *           if (!isAir(st) &amp;&amp; !st.is(cfg.block)) break;               // ★ 可穿过已存在的 glow_lichen
     *           if (placeGrowthIfPossible(level, mpos, st, cfg, rng, dirs2)) return true;
     *       }
     *   }
     * </pre>
     * `placeGrowthIfPossible`：
     * <pre>
     *   for (Direction d : dirs) {
     *       if (!level.getBlockState(pos.relative(d)).is(cfg.canBePlacedOn)) continue;
     *       BlockState placed = cfg.block.getStateForPlacement(state, level, pos, d);
     *       if (placed == null) return false;              // ★★★ 立即放弃整次调用，不试其他方向
     *       level.setBlock(pos, placed, 3);
     *       if (rng.nextFloat() &lt; cfg.chanceOfSpreading) spreader.spreadAll(placed, level, pos, d, rng, true);
     *       return true;                                   // ★★★ 只写**一个面**
     *   }
     * </pre>
     * `MultifaceBlock.getStateForPlacement(state, level, pos, dir)`：
     * <pre>
     *   if (!canAttachTo(level, state, pos, dir)) return null;   // 该面已存在 或 邻居面不满 ⇒ null
     *   base = state.is(this) ? state
     *        : (state.getFluidState().is(WATER) ? defaultBlockState().setValue(WATERLOGGED, true)
     *                                          : defaultBlockState());
     *   return base.setValue(propertyForDirection(dir), true);
     * </pre>
     *
     * <h2>旧实现的 6 处偏差（本次全部改正）</h2>
     * <ol>
     *   <li>方向顺序：原版构造器是 <b>UP(ceiling) → DOWN(floor) → HORIZONTAL(NORTH,EAST,SOUTH,WEST)</b>
     *       （`Plane.HORIZONTAL` 实测序 = N,E,S,W），旧实现是 DOWN → UP → N,S,W,E</li>
     *   <li>旧实现把**所有**匹配的邻居面一次性全设上；原版只设**第一个**匹配方向的那一个面</li>
     *   <li>`getStateForPlacement` 返回 null（该面已存在）时原版**立即放弃整次调用**，旧实现继续试别的方向</li>
     *   <li>搜索时**每个方向各 shuffle 一次**（`getPlaceDirections(rng, opposite)` 会消耗 RNG），旧实现只 shuffle 一次</li>
     *   <li>搜索的 break 条件原版允许**穿过已存在的 glow_lichen**，旧实现只认空气/水</li>
     *   <li>扩散：原版是 `spreadAll`（`Direction.allShuffled(rng)` 后逐个方向尝试），
     *       旧实现是"沿同一方向再走一格"</li>
     * </ol>
     * ★★ `isAir()` 在 1.21 里对 **AIR / CAVE_AIR / VOID_AIR** 都为 true ⇒ `c(eoh)` 必须包含 `cave_air`。
     */
    /** 【#111 红测开关】复现旧行为：把所有匹配邻居的面**一次性全设上**、null 不放弃、搜索不穿过 glow_lichen。 */
    public static volatile boolean LEGACY_MULTIFACE =
        Boolean.parseBoolean(System.getProperty("charun.legacyMultiface", "false"));

    public static boolean multifaceGrowth(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        int block = BlockStateHelper.getDefault(
            StateProviders.shortName(cfg.has("block") ? cfg.get("block").getAsString()
                : "glow_lichen"));
        if (block == 0) return false;
        Set<String> placeableOn = new HashSet<>();
        if (cfg.has("can_be_placed_on")) {
            for (JsonElement e : cfg.getAsJsonArray("can_be_placed_on")) {
                placeableOn.add(StateProviders.shortName(e.getAsString()));
            }
        }
        boolean floor = cfg.has("can_place_on_floor")
            && cfg.get("can_place_on_floor").getAsBoolean();
        boolean ceiling = cfg.has("can_place_on_ceiling")
            && cfg.get("can_place_on_ceiling").getAsBoolean();
        boolean wall = cfg.has("can_place_on_wall")
            && cfg.get("can_place_on_wall").getAsBoolean();
        float spreadChance = cfg.has("chance_of_spreading")
            ? cfg.get("chance_of_spreading").getAsFloat() : 0.5f;
        int searchRange = cfg.has("search_range") ? cfg.get("search_range").getAsInt() : 10;

        // ★ 原版 `fah` 构造器顺序：UP(ceiling) → DOWN(floor) → HORIZONTAL(NORTH,EAST,SOUTH,WEST)
        List<int[]> dirs0 = new ArrayList<>(6);
        if (ceiling) dirs0.add(DIR_UP);
        if (floor) dirs0.add(DIR_DOWN);
        if (wall) {
            dirs0.add(DIR_NORTH);
            dirs0.add(DIR_EAST);
            dirs0.add(DIR_SOUTH);
            dirs0.add(DIR_WEST);
        }
        if (dirs0.isEmpty()) return false;

        if (!isAirOrWater(l.getBlock(x, y, z))) return false;
        if (FeaturePipeline.FEATURE_TRACE) FeaturePipeline.MF_STATS[3]++;

        List<int[]> dirs = shuffledCopy(dirs0, ctx.rng);
        if (placeGrowth(ctx, l, x, y, z, block, placeableOn, spreadChance, dirs, true)) {
            if (FeaturePipeline.FEATURE_TRACE) FeaturePipeline.MF_STATS[0]++;
            return true;
        }
        for (int[] d : dirs) {
            // ★ 每个方向各 shuffle 一次，并去掉 d 的反方向（原版 `fah.a(bgr, iz)`）
            List<int[]> base = new ArrayList<>(dirs0.size());
            int[] back = oppositeOf(d);
            for (int[] q : dirs0) if (!sameDir(q, back)) base.add(q);
            List<int[]> dirs2 = shuffledCopy(base, ctx.rng);
            // ★★★ 原版搜索用的是 `mutable.setWithOffset(pos, d)`（**2 参**，`is$a.a(Ljy;Liz;)`），
            //   即**每个方向只探 `pos + d` 这一格**；外层那个 `for (i < search_range)` 循环体里
            //   位置每轮都被重设成同一个 `pos+d`，所以等价于只探一次。
            //   旧实现沿 `d` 走了 `search_range`(=20) 格 ⇒ 候选点从 7 个暴涨到 121 个，
            //   这是 `glow_lichen` 基础放置 +37%（簇数 960 vs 702）的主因。
            int px = x + d[0], py = y + d[1], pz = z + d[2];
            int st = l.getBlock(px, py, pz);
            if (isAirOrWater(st) || sameBlockName(st, block)) {
                if (placeGrowth(ctx, l, px, py, pz, block, placeableOn, spreadChance, dirs2, true)) {
                    if (FeaturePipeline.FEATURE_TRACE) FeaturePipeline.MF_STATS[1]++;
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 原版 `placeGrowthIfPossible`。**只写一个面**；`getStateForPlacement` 返回 null 时
     * **立即返回 false**（不试其他方向）。
     *
     * @param allowSpread false 时跳过扩散（`spreadAll` 内部再放置用，避免无限递归）
     */
    private static boolean placeGrowth(Ctx ctx, WorldGenLevel l, int x, int y, int z, int block,
                                       Set<String> placeableOn, float spreadChance,
                                       List<int[]> dirs, boolean allowSpread) {
        if (LEGACY_MULTIFACE) {
            int st = block;
            boolean any = false;
            for (int[] q : dirs) {
                int nb0 = l.getBlock(x + q[0], y + q[1], z + q[2]);
                if (!placeableOn.contains(BlockPredicates.name(nb0))) continue;
                int with = BlockStateHelper.withProp(st, faceOf(q), "true");
                if (with != 0) { st = with; any = true; }
            }
            if (!any) return false;
            l.setBlock(x, y, z, st);
            return true;
        }
        for (int[] d : dirs) {
            int nb = l.getBlock(x + d[0], y + d[1], z + d[2]);
            if (!placeableOn.contains(BlockPredicates.name(nb))) continue;
            int placed = growthStateForPlacement(l, x, y, z, block, d);
            if (placed == 0) return false;
            l.setBlock(x, y, z, placed);
            if (allowSpread && !MF_NO_SPREAD && ctx.rng.nextFloat() < spreadChance) {
                spreadAll(ctx, l, x, y, z, block, placeableOn, d);
            }
            return true;
        }
        return false;
    }

    /**
     * 原版 `MultifaceBlock.getStateForPlacement`。
     *
     * @return 0 = 原版返回 null（不能放）
     */
    private static int growthStateForPlacement(WorldGenLevel l, int x, int y, int z,
                                               int block, int[] dir) {
        return growthStateForFace(l, x, y, z, block, faceOf(dir));
    }

    private static int growthStateForFace(WorldGenLevel l, int x, int y, int z,
                                          int block, String face) {
        int cur = l.getBlock(x, y, z);
        if (BlockStateHelper.getProp(block, face) == null) return 0;
        // canAttachTo：该面已经设过 ⇒ null（原版 `this.a(dir) && state.is(this) && hasFace`）
        if (sameBlockName(cur, block)
                && BlockStateHelper.withProp(cur, face, "false") != cur) {
            return 0;
        }
        // ★ 邻居朝我这一面必须"满面"（原版 `isFaceFull(collisionShape) || isFaceFull(shape)`）。
        //   glow_lichen 的 `can_be_placed_on` 只有 8 个**满方块**（stone/andesite/diorite/granite/
        //   dripstone_block/calcite/tuff/deepslate），`placeGrowth` 已按它过滤 ⇒ 这里无需再判形状。
        int baseState;
        if (sameBlockName(cur, block)) {
            baseState = cur;
        } else if (BlockPredicates.isWaterName(BlockPredicates.name(cur))) {
            int wl = BlockStateHelper.withProp(block, "waterlogged", "true");
            baseState = wl != 0 ? wl : block;
        } else {
            baseState = block;   // defaultBlockState()
        }
        return BlockStateHelper.withProp(baseState, face, "true");
    }

    /**
     * 原版 `MultifaceSpreader.spreadAll(state, level, pos, faceDir, rng, true)` 的**单步近似**：
     * `Direction.allShuffled(rng)`（6 个方向、5 次 `nextInt`）后逐个方向尝试在 `pos.relative(d)`
     * 长一格，命中即止。
     *
     * <p>★ 完整版还带 `SpreadPos` / dirty-state 的 BFS；本项目未建模。实测这条分支只占
     * glow_lichen 放置量的 ~9%，近似误差可接受（见 `bug_memory` 2026-11-07 #111）。
     */
    private static void spreadAll(Ctx ctx, WorldGenLevel l, int x, int y, int z, int block,
                                  Set<String> placeableOn, int[] faceDir) {
        // ★★★ 原版 `MultifaceSpreader.spreadAll(state, level, pos, mark)` **没有 RandomSource 参数**
        //   ⇒ 扩散**不消耗随机数**。旧实现 `shuffledCopy(ALL_DIRS, rng)` 每次扩散烧掉 5 次
        //   `nextInt`（324 区块里扩散触发 ~400 次 ⇒ 白烧 ~2000 次抽取），把后面的随机流整体推移。
        //   方向序 = `Direction.stream()` = 枚举序 **DOWN, UP, NORTH, SOUTH, WEST, EAST**（固定，不洗牌）。
        //   且原版是 `reduce(0L, Long::sum)` —— 所有满足条件的方向都尝试，**不在第一个成功处停止**。
        // ★ 原版两层循环（`efa.a(eoh,dwp,is,iz,Z)` = `spreadFromFaceTowardAllDirections`）：
        //   外层 = `Direction.stream()` 里**source 已有该面**的方向（单面 lichen 只有 faceDir）；
        //   内层 = `Direction.stream()` 里**与 faceDir 不同轴**、且 **source 尚未有该面** 的方向。
        //   ★★ 我第一版把 `hasFace` 的极性搞反（写成"必须有该面"），等于内层恒空 ⇒ 扩散彻底失效。
        // ★★★ 调用点不是 `spreadAll`！`eyp.a(...)` 字节码 123-139 明确是
        //   `spreader.spreadFromFaceTowardRandomDirection(placed, level, pos, d, random, true)`
        //   ⇒ **要消耗 RNG**（`Direction.allShuffled(random)` = 5 次 nextInt）、
        //   并且**每次调用最多只放 1 块**（第一个成功的方向即返回）。
        List<int[]> order = shuffledCopy(java.util.Arrays.asList(ENUM_DIRS), ctx.rng);
        for (int[] t : order) {
            if (axisOf(t) == axisOf(faceDir)) continue;
            if (stateHasFace(l, x, y, z, block, t)) continue;   // 目标面必须**空缺**
            // 内层：3 种 SpreadType，**第一个通过的即返回**（原版 `getSpreadFromFaceTowardDirection`）
            for (int type = 0; type < 3; type++) {
                int sx, sy, sz;
                String face;
                if (type == 0) {                 // SAME_POSITION：同一格，设 t 面
                    sx = x; sy = y; sz = z;
                    face = faceOf(t);
                } else if (type == 1) {          // SAME_PLANE：沿 t 平移一格，仍贴 faceDir 那面墙
                    sx = x + t[0]; sy = y + t[1]; sz = z + t[2];
                    face = faceOf(faceDir);
                } else {                         // WRAP_AROUND：绕角，沿 t 再沿 faceDir
                    sx = x + t[0] + faceDir[0];
                    sy = y + t[1] + faceDir[1];
                    sz = z + t[2] + faceDir[2];
                    face = faceOf(oppositeOf(faceDir));
                }
                // ★ `DefaultSpreaderConfig.canSpreadInto`：
                //   ① `stateCanBeReplaced`（空气 / 同类多面块 / 无流体的火，**不含水**）；
                //   ② 新面背后那块必须在 `can_be_placed_on` 里（原版 `MultifaceSpreadeableBlock.canSpreadInto`）。
                if (!stateCanBeReplaced(l.getBlock(sx, sy, sz), block)) continue;
                int[] fv = vecOf(face);
                if (!placeableOn.contains(
                        BlockPredicates.name(l.getBlock(sx + fv[0], sy + fv[1], sz + fv[2])))) continue;
                int placed = growthStateForFace(l, sx, sy, sz, block, face);
                if (placed == 0) continue;
                l.setBlock(sx, sy, sz, placed);
                if (FeaturePipeline.FEATURE_TRACE) FeaturePipeline.MF_STATS[2]++;
                return;                 // ★ 第一个成功即返回（每调用最多 1 块）
            }
        }
    }

    /** 面名 → 单位向量（`faceOf` 的逆）。 */
    private static int[] vecOf(String face) {
        return switch (face) {
            case "up" -> new int[]{0, 1, 0};
            case "down" -> new int[]{0, -1, 0};
            case "north" -> new int[]{0, 0, -1};
            case "south" -> new int[]{0, 0, 1};
            case "west" -> new int[]{-1, 0, 0};
            default -> new int[]{1, 0, 0};
        };
    }

    /** 原版 `Direction.values()` 顺序（`DOWN, UP, NORTH, SOUTH, WEST, EAST`）—— `Direction.stream()` 用。 */
    private static final int[][] ENUM_DIRS = {
        {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}
    };

    /** 原版 `SpreadConfig.hasFace(state, dir)`：该方块状态的这个面为 true。 */
    private static boolean stateHasFace(WorldGenLevel l, int x, int y, int z, int block, int[] d) {
        int st = l.getBlock(x, y, z);
        if (!sameBlockName(st, block)) return false;
        return "true".equals(BlockStateHelper.getProp(st, faceOf(d)));
    }

    /**
     * 原版 `DefaultSpreaderConfig.stateCanBeReplaced`（`efa$a.a(dvt,is,is,iz,eoh)`）：
     * <pre>
     *   target.isAir() || target.is(this.block) || (target.is(#fire) &amp;&amp; target.getFluidState().isEmpty())
     * </pre>
     * ★ 注意**不含水**（旧实现用 `isAirOrWater` 放行了水 ⇒ 扩散过多）。
     */
    private static boolean stateCanBeReplaced(int target, int block) {
        String n = BlockPredicates.name(target);
        if (n == null) return true;
        if (n.equals("air") || n.equals("cave_air") || n.equals("void_air")) return true;
        if (sameBlockName(target, block)) return true;
        return n.equals("fire");
    }

    /** 方向所在轴：0=X、1=Y、2=Z（原版 `Direction.getAxis()`）。 */
    private static int axisOf(int[] d) {
        if (d[1] != 0) return 1;
        return d[0] != 0 ? 0 : 2;
    }

    /** 【#111 诊断开关】关掉 `spreadAll`，用于量出扩散对总量的贡献。 */
    private static final boolean MF_NO_SPREAD =
        Boolean.parseBoolean(System.getProperty("charun.mfNoSpread", "false"));

    /** 原版 `isAir()`（AIR / CAVE_AIR / VOID_AIR）**或**水。 */
    private static boolean isAirOrWater(int st) {
        String n = BlockPredicates.name(st);
        if (n == null) return true;
        if (n.equals("air") || n.equals("cave_air") || n.equals("void_air")) return true;
        return BlockPredicates.isWaterName(n);
    }

    private static boolean sameBlockName(int a, int b) {
        String na = BlockPredicates.name(a);
        String nb = BlockPredicates.name(b);
        return na != null && na.equals(nb);
    }

    private static String faceOf(int[] d) {
        if (d[1] == 1) return "up";
        if (d[1] == -1) return "down";
        if (d[2] == -1) return "north";
        if (d[2] == 1) return "south";
        return d[0] == -1 ? "west" : "east";
    }

    private static int[] oppositeOf(int[] d) {
        return new int[]{-d[0], -d[1], -d[2]};
    }

    private static boolean sameDir(int[] a, int[] b) {
        return a[0] == b[0] && a[1] == b[1] && a[2] == b[2];
    }

    /** 原版 `Util.shuffledCopy`：**复制**后 Fisher-Yates（不改原列表）。 */
    private static List<int[]> shuffledCopy(List<int[]> src, RandomSource rng) {
        List<int[]> out = new ArrayList<>(src);
        shuffle(rng, out);
        return out;
    }

    static void shuffle(RandomSource rng, List<int[]> list) {
        for (int i = list.size() - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int[] t = list.get(i);
            list.set(i, list.get(j));
            list.set(j, t);
        }
    }

    // ==================== monster_room ====================

    static boolean monsterRoom(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        int halfX = rng.nextInt(2) + 2;
        int halfZ = rng.nextInt(2) + 2;
        int cobble = BlockStateHelper.getDefault("cobblestone");
        int mossy = BlockStateHelper.getDefault("mossy_cobblestone");
        int chest = BlockStateHelper.getDefault("chest");
        int spawner = BlockStateHelper.getDefault("spawner");
        int openCount = 0;
        for (int dx = -halfX - 1; dx <= halfX + 1; dx++) {
            for (int dy = -1; dy <= 4; dy++) {
                for (int dz = -halfZ - 1; dz <= halfZ + 1; dz++) {
                    boolean solid = BlockStateHelper.isSolidOpaque(
                        l.getBlock(x + dx, y + dy, z + dz));
                    if (dy == -1 && !solid) return false;
                    if (dy == 4 && !solid) return false;
                    boolean rim = (dx == -halfX - 1 || dx == halfX + 1
                        || dz == -halfZ - 1 || dz == halfZ + 1) && dy == 0;
                    if (rim && l.getBlock(x + dx, y + dy, z + dz) == 0
                        && l.getBlock(x + dx, y + dy + 1, z + dz) == 0) {
                        openCount++;
                    }
                }
            }
        }
        if (openCount < 1 || openCount > 5) return false;
        for (int dx = -halfX - 1; dx <= halfX + 1; dx++) {
            for (int dy = 3; dy >= -1; dy--) {
                for (int dz = -halfZ - 1; dz <= halfZ + 1; dz++) {
                    int ax = x + dx, ay = y + dy, az = z + dz;
                    int cur = l.getBlock(ax, ay, az);
                    boolean shell = dx == -halfX - 1 || dx == halfX + 1
                        || dz == -halfZ - 1 || dz == halfZ + 1
                        || dy == -1 || dy == 4;
                    if (shell) {
                        if (ay >= l.getMinY()
                            && !BlockStateHelper.isSolidOpaque(l.getBlock(ax, ay - 1, az))) {
                            l.setBlock(ax, ay, az, 0);
                            continue;
                        }
                        if (!BlockStateHelper.isSolidOpaque(cur) || cur == chest) continue;
                        int pick = (dy == -1 && rng.nextInt(4) != 0) ? mossy : cobble;
                        safeSet(l, ax, ay, az, pick);
                    } else {
                        if (cur == chest || cur == spawner) continue;
                        safeSet(l, ax, ay, az, 0);
                    }
                }
            }
        }
        chestLoop:
        for (int attempt = 0; attempt < 2; attempt++) {
            for (int tries = 0; tries < 3; tries++) {
                int cx2 = x + rng.nextInt(halfX * 2 + 1) - halfX;
                int cz2 = z + rng.nextInt(halfZ * 2 + 1) - halfZ;
                int cur = l.getBlock(cx2, y, cz2);
                if (cur != 0) continue;
                int solidNeighbors = 0;
                if (BlockStateHelper.isSolidOpaque(l.getBlock(cx2 + 1, y, cz2))) solidNeighbors++;
                if (BlockStateHelper.isSolidOpaque(l.getBlock(cx2 - 1, y, cz2))) solidNeighbors++;
                if (BlockStateHelper.isSolidOpaque(l.getBlock(cx2, y, cz2 + 1))) solidNeighbors++;
                if (BlockStateHelper.isSolidOpaque(l.getBlock(cx2, y, cz2 - 1))) solidNeighbors++;
                if (solidNeighbors != 1) continue;
                String facing = switch (rng.nextInt(4)) {
                    case 0 -> "north";
                    case 1 -> "south";
                    case 2 -> "west";
                    default -> "east";
                };
                int withFacing = BlockStateHelper.withProp(chest, "facing", facing);
                safeSet(l, cx2, y, cz2, withFacing != 0 ? withFacing : chest);
                break chestLoop;
            }
        }
        if (spawner != 0) safeSet(l, x, y, z, spawner);
        String[] mobs = {"minecraft:skeleton", "minecraft:zombie",
            "minecraft:zombie", "minecraft:spider"};
        String mob = mobs[rng.nextInt(mobs.length)];
        org.cloudburstmc.nbt.NbtMap spawnData = org.cloudburstmc.nbt.NbtMap.builder()
            .putCompound("entity", org.cloudburstmc.nbt.NbtMap.builder()
                .putString("id", mob).build())
            .build();
        org.cloudburstmc.nbt.NbtMap be = org.cloudburstmc.nbt.NbtMap.builder()
            .putString("id", "minecraft:mob_spawner")
            .putInt("x", x).putInt("y", y).putInt("z", z)
            .putInt("Delay", 20)
            .putInt("MinSpawnDelay", 200)
            .putInt("MaxSpawnDelay", 800)
            .putInt("SpawnCount", 4)
            .putInt("MaxNearbyEntities", 6)
            .putInt("RequiredPlayerRange", 16)
            .putInt("SpawnRange", 4)
            .putCompound("SpawnData", spawnData)
            .putList("SpawnPotentials", org.cloudburstmc.nbt.NbtType.COMPOUND,
                java.util.List.of(org.cloudburstmc.nbt.NbtMap.builder()
                    .putInt("weight", 1)
                    .putCompound("data", spawnData)
                    .build()))
            .build();
        l.setBlockEntity(x, y, z, be);
        return true;
    }

    private static void safeSet(WorldGenLevel l, int x, int y, int z, int state) {
        int cur = l.getBlock(x, y, z);
        if (FEATURES_CANNOT_REPLACE.contains(cur)) return;
        if (state != 0 && !(cur == 0 || BlockPredicates.canEnter(cur)
            || BlockPredicates.liquid(cur) && state != 0 && false)) {
            // 仅替换空气/可替换方块；液体保留（近似原版 replaceable 规则）
            if (!(cur == 0 || BlockPredicates.canEnter(cur))) return;
        }
        l.setBlock(x, y, z, state);
    }

    // ==================== bamboo ====================

    static boolean bamboo(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        float podzolChance = cfg != null && cfg.has("probability")
            ? cfg.get("probability").getAsFloat() : 0.0f;
        if (l.getBlock(x, y, z) != 0) return false;
        int below = l.getBlock(x, y - 1, z);
        String bn = BlockPredicates.name(below);
        if (!DIRT_NAMES.contains(bn) && !bn.equals("bamboo")) return false;
        int stalkLen = rng.nextInt(12) + 5;
        if (rng.nextFloat() < podzolChance) {
            int podzol = BlockStateHelper.getDefault("podzol");
            int radius = rng.nextInt(4) + 1;
            for (int dx = x - radius; dx <= x + radius; dx++) {
                for (int dz = z - radius; dz <= z + radius; dz++) {
                    if ((dx - x) * (dx - x) + (dz - z) * (dz - z) > radius * radius) continue;
                    int g = PlacementModifiers.colHeight(ctx,
                        PlacementModifiers.HM_WORLD_SURFACE, dx, dz);
                    int gy = g - 2;
                    String gn = BlockPredicates.name(l.getBlock(dx, gy, dz));
                    if (gn != null && DIRT_NAMES.contains(gn) && podzol != 0) {
                        l.setBlock(dx, gy, dz, podzol);
                    }
                }
            }
        }
        int bamboo = BlockStateHelper.getDefault("bamboo");
        if (bamboo == 0) return false;
        int trunkAge1 = BlockStateHelper.withProp(
            BlockStateHelper.withProp(
                BlockStateHelper.withProp(bamboo, "age", "1"),
                "leaves", "none"), "stage", "0");
        int cy = y;
        for (int i = 0; i < stalkLen && l.getBlock(x, cy, z) == 0; i++) {
            l.setBlock(x, cy, z, trunkAge1);
            cy++;
        }
        if (cy - y >= 3) {
            int finalLarge = BlockStateHelper.withProp(
                BlockStateHelper.withProp(trunkAge1, "leaves", "large"), "stage", "1");
            int topLarge = BlockStateHelper.withProp(trunkAge1, "leaves", "large");
            int topSmall = BlockStateHelper.withProp(trunkAge1, "leaves", "small");
            l.setBlock(x, cy, z, finalLarge);
            l.setBlock(x, cy - 1, z, topLarge);
            l.setBlock(x, cy - 2, z, topSmall);
        }
        return true;
    }

    // ==================== ore / scattered_ore ====================

    static boolean ore(JsonObject cfg, Ctx ctx, int x, int y, int z, boolean scattered) {
        if (cfg == null || !cfg.has("targets")) return false;
        int size = cfg.has("size") ? cfg.get("size").getAsInt() : 1;
        float discard = cfg.has("discard_chance_on_air_exposure")
            ? cfg.get("discard_chance_on_air_exposure").getAsFloat() : 0.0f;
        List<OreTarget> targets = new ArrayList<>();
        for (JsonElement e : cfg.getAsJsonArray("targets")) {
            JsonObject t = e.getAsJsonObject();
            targets.add(new OreTarget(
                BlockPredicates.parse(t.get("target"), FeaturePipeline.UNSUPPORTED),
                StateProviders.stateFromJson(t.getAsJsonObject("state"))));
        }
        if (targets.isEmpty() || size == 0) return false;
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        float angle = rng.nextFloat() * (float) Math.PI;
        float g = size / 8.0f;
        int pad = -com.CharunCore.server.world.gen.Mth.floor(
            -((size / 16.0f * 2.0f + 1.0f) / 2.0f));
        double ex1 = x + Math.sin(angle) * g;
        double ex2 = x - Math.sin(angle) * g;
        double ez1 = z + Math.cos(angle) * g;
        double ez2 = z - Math.cos(angle) * g;
        double ey1 = y + rng.nextInt(3) - 2;
        double ey2 = y + rng.nextInt(3) - 2;
        int floorG = com.CharunCore.server.world.gen.Mth.floor(g);
        int minX = x - floorG - pad, minYBox = y - 2 - pad, minZ = z - floorG - pad;
        int xSpan = 2 * (floorG + pad), ySpan = 2 * (2 + pad);
        if (!scattered) {
            for (int bx = minX; bx <= minX + xSpan; bx++) {
                for (int bz = minZ; bz <= minZ + xSpan; bz++) {
                    if (minYBox > l.getHeight(bx, bz)) continue;
                    return vein3D(l, rng, size, targets, discard, ex1, ex2, ey1, ey2, ez1, ez2,
                        minX, minYBox, minZ, xSpan, ySpan);
                }
            }
            return false;
        }
        int minXabs = l.getMinY(), maxYabs = l.getMinY() + l.getHeight() - 1;
        int placedCount = 0;
        double wx = 0, wy = 0, wz = 0;
        for (int i = 0; i < size; i++) {
            float f = (float) i / size;
            double cx = lerp(f, ex1, ex2);
            double cy = lerp(f, ey1, ey2);
            double cz = lerp(f, ez1, ez2);
            double rr = rng.nextDouble() * size / 16.0;
            double rad = ((Math.sin(Math.PI * f) + 1.0) * rr + 1.0) / 2.0;
            if (scattered) {
                wx += rng.nextInt(3) - 1;
                wy += rng.nextInt(3) - 1;
                wz += rng.nextInt(3) - 1;
                cx += wx; cy += wy; cz += wz;
            }
            int x0 = (int) Math.floor(cx - rad), x1 = (int) Math.ceil(cx + rad);
            int y0 = Math.max((int) Math.floor(cy - rad), minXabs);
            int y1 = Math.min((int) Math.ceil(cy + rad), maxYabs);
            int z0 = (int) Math.floor(cz - rad), z1 = (int) Math.ceil(cz + rad);
            for (int bx = x0; bx <= x1; bx++) {
                for (int by = y0; by <= y1; by++) {
                    for (int bz = z0; bz <= z1; bz++) {
                        if (((bx + 0.5 - cx) / rad) * ((bx + 0.5 - cx) / rad)
                            + ((by + 0.5 - cy) / rad) * ((by + 0.5 - cy) / rad)
                            + ((bz + 0.5 - cz) / rad) * ((bz + 0.5 - cz) / rad) >= 1.0) {
                            continue;
                        }
                        int cur = l.getBlock(bx, by, bz);
                        for (OreTarget t : targets) {
                            if (!t.pred().test(l, bx, by, bz)) continue;
                            boolean skipAirCheck = discard <= 0.0f
                                || (discard < 1.0f && rng.nextFloat() >= discard);
                            if (!skipAirCheck && adjacentToAir(l, bx, by, bz)) break;
                            l.setBlock(bx, by, bz, t.state());
                            placedCount++;
                            break;
                        }
                    }
                }
            }
        }
        return placedCount > 0;
    }

    private record OreTarget(BlockPredicates.BlockPredicate pred, int state) {}

    /** 原版 OreFeature.generate3DVein: 先算 size 个椭球(逐个 nextDouble), 再做相互遮盖剔除,
     *  最后按 x→y→z 顺序在包围盒内放置(BitSet 去重)。RNG 消耗顺序必须与原版一致。 */
    private static boolean vein3D(WorldGenLevel l, RandomSource rng, int size, List<OreTarget> targets,
                                  float discard, double x0, double x1, double y0, double y1,
                                  double z0, double z1, int minX, int minY, int minZ,
                                  int xSpan, int ySpan) {
        double[] pts = new double[size * 4];
        for (int k = 0; k < size; k++) {
            float f = (float) k / (float) size;
            double radius = rng.nextDouble() * (double) size / 16.0;
            pts[k * 4 + 0] = lerp(f, x0, x1);
            pts[k * 4 + 1] = lerp(f, y0, y1);
            pts[k * 4 + 2] = lerp(f, z0, z1);
            pts[k * 4 + 3] = ((Math.sin((double) ((float) (Math.PI * f))) + 1.0) * radius + 1.0) / 2.0;
        }
        for (int a = 0; a < size - 1; a++) {
            if (pts[a * 4 + 3] <= 0.0) continue;
            for (int b = a + 1; b < size; b++) {
                if (pts[b * 4 + 3] <= 0.0) continue;
                double dx = pts[a * 4] - pts[b * 4];
                double dy = pts[a * 4 + 1] - pts[b * 4 + 1];
                double dz = pts[a * 4 + 2] - pts[b * 4 + 2];
                double dr = pts[a * 4 + 3] - pts[b * 4 + 3];
                if (dr * dr <= dx * dx + dy * dy + dz * dz) continue;
                if (dr > 0.0) pts[b * 4 + 3] = -1.0; else pts[a * 4 + 3] = -1.0;
            }
        }
        int placed = 0;
        int absMinY = l.getMinY(), absMaxY = l.getMinY() + l.getHeight() - 1;
        java.util.BitSet visited = new java.util.BitSet(xSpan * ySpan * xSpan);
        for (int k = 0; k < size; k++) {
            double r = pts[k * 4 + 3];
            if (r < 0.0) continue;
            double cx = pts[k * 4], cy = pts[k * 4 + 1], cz = pts[k * 4 + 2];
            int xa = Math.max(com.CharunCore.server.world.gen.Mth.floor(cx - r), minX);
            int ya = Math.max(com.CharunCore.server.world.gen.Mth.floor(cy - r), minY);
            int za = Math.max(com.CharunCore.server.world.gen.Mth.floor(cz - r), minZ);
            int xb = Math.max(com.CharunCore.server.world.gen.Mth.floor(cx + r), xa);
            int yb = Math.max(com.CharunCore.server.world.gen.Mth.floor(cy + r), ya);
            int zb = Math.max(com.CharunCore.server.world.gen.Mth.floor(cz + r), za);
            for (int bx = xa; bx <= xb; bx++) {
                double nx = ((double) bx + 0.5 - cx) / r;
                if (nx * nx >= 1.0) continue;
                for (int by = ya; by <= yb; by++) {
                    double ny = ((double) by + 0.5 - cy) / r;
                    if (nx * nx + ny * ny >= 1.0) continue;
                    for (int bz = za; bz <= zb; bz++) {
                        double nz = ((double) bz + 0.5 - cz) / r;
                        if (nx * nx + ny * ny + nz * nz >= 1.0) continue;
                        if (by < absMinY || by > absMaxY) continue;
                        if (bx - minX < 0 || bx - minX >= xSpan || by - minY < 0 || by - minY >= ySpan
                            || bz - minZ < 0 || bz - minZ >= xSpan) continue;
                        int idx = (bx - minX) + (by - minY) * xSpan + (bz - minZ) * xSpan * ySpan;
                        if (visited.get(idx)) continue;
                        visited.set(idx);
                        for (OreTarget t : targets) {
                            if (!t.pred().test(l, bx, by, bz)) continue;
                            boolean roll = discard <= 0.0f
                                || (discard < 1.0f && rng.nextFloat() >= discard);
                            if (!roll && adjacentToAir(l, bx, by, bz)) continue;
                            l.setBlock(bx, by, bz, t.state());
                            placed++;
                            break;
                        }
                    }
                }
            }
        }
        return placed > 0;
    }

    private static boolean adjacentToAir(WorldGenLevel l, int x, int y, int z) {
        return l.getBlock(x + 1, y, z) == 0 || l.getBlock(x - 1, y, z) == 0
            || l.getBlock(x, y + 1, z) == 0 || l.getBlock(x, y - 1, z) == 0
            || l.getBlock(x, y, z + 1) == 0 || l.getBlock(x, y, z - 1) == 0;
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    // ==================== 选择器 ====================

    /** 【诊断】`-Dcharun.selTrace=true` 时按"被选中的 placed 特征名"统计 `[选中次数, 成功次数]`。 */
    public static final java.util.Map<String, long[]> SEL_STATS = new java.util.concurrent.ConcurrentHashMap<>();
    public static final boolean SEL_TRACE = Boolean.parseBoolean(System.getProperty("charun.selTrace", "false"));

    static boolean randomSelector(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        if (cfg.has("features")) {
            for (JsonElement e : cfg.getAsJsonArray("features")) {
                JsonObject f = e.getAsJsonObject();
                if (ctx.rng.nextFloat() < f.get("chance").getAsFloat()) {
                    return selDispatch(f.get("feature"), ctx, x, y, z);
                }
            }
        }
        if (cfg.has("default")) {
            return selDispatch(cfg.get("default"), ctx, x, y, z);
        }
        return false;
    }

    private static boolean selDispatch(JsonElement ref, Ctx ctx, int x, int y, int z) {
        boolean ok = FeaturePipeline.executePlacedRef(ref, ctx, x, y, z);
        if (SEL_TRACE && ref != null) {
            String k = ref.toString();
            long[] a = SEL_STATS.computeIfAbsent(k, q -> new long[2]);
            a[0]++;
            if (ok) a[1]++;
        }
        return ok;
    }

    static boolean simpleRandomSelector(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null || !cfg.has("features")) return false;
        JsonArray arr = cfg.getAsJsonArray("features");
        if (arr.size() == 0) return false;
        JsonElement pick = arr.get(ctx.rng.nextInt(arr.size()));
        return FeaturePipeline.executePlacedRef(pick, ctx, x, y, z);
    }

    static boolean randomBooleanSelector(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        JsonElement pick = ctx.rng.nextBoolean() ? cfg.get("feature_true") : cfg.get("feature_false");
        return FeaturePipeline.executePlacedRef(pick, ctx, x, y, z);
    }

    // ======================================================================
    // #5：补齐原版特征类型
    //
    // 语义均取自**反编译** net/minecraft/world/level/levelgen/feature/*.java
    // （本地副本 tmp-truth/f5/o/*.java），逐条对照后实现。
    // 窗口外的写入由 WorldGenLevel.setBlock 静默丢弃，故无需再判区块边界。
    // ======================================================================

    private static final int[][] H6 = {
        {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0},
    };

    /** 该列"海洋地板"（最高实心方块）之上一格 —— 等价原版 {@code Heightmap.OCEAN_FLOOR_WG}。 */
    private static int oceanFloorAbove(WorldGenLevel l, int x, int z) {
        for (int y = l.getMinY() + l.getHeight() - 1; y >= l.getMinY(); y--) {
            int st = l.getBlock(x, y, z);
            if (st != 0 && BlockStateHelper.isSolidOpaque(st)) return y + 1;
        }
        return l.getMinY();
    }

    private static boolean waterAt(WorldGenLevel l, int x, int y, int z) {
        return BlockPredicates.isWaterName(BlockPredicates.name(l.getBlock(x, y, z)));
    }

    /**
     * ★ 严格「是水」（原版 {@code BlockState.is(Blocks.WATER)}）。
     *
     * <p>{@link #waterAt} 用的 {@code isWaterName} 是**宽松**语义：它把
     * {@code kelp} / {@code seagrass} / {@code tall_seagrass} / {@code bubble_column}
     * 也算作"水"（那是给"能否游泳/替换"用的）。而原版
     * {@code SeagrassFeature}（{@code ezd}）与 {@code KelpFeature}（{@code eyl}）
     * 的判据是严格的 {@code is(Blocks.WATER)}（混淆 {@code dzs.J}）。
     *
     * <p>用宽松语义的后果（实测，jsonVeg=true、6×6 区块）：高海草放下后
     * {@code lower} 半段占着的格子仍被判为"水"，同列后续一次矮海草尝试就在同一格
     * 再放一个矮海草，**把 lower 半段覆盖掉** ⇒ 端到端 {@code tall_seagrass=171}（奇数）、
     * 孤立 {@code upper} 6 个（列形态：{@code y-1=seagrass, y=tall_seagrass(upper)}）。
     */
    private static boolean strictWaterAt(WorldGenLevel l, int x, int y, int z) {
        String n = BlockPredicates.name(l.getBlock(x, y, z));
        return "water".equals(n) || "flowing_water".equals(n);
    }

    /**
     * 严格"是空气"（原版 {@code BlockState.isAir()}）。
     *
     * <p>注意**不能**用 {@link BlockPredicates#canEnter}：那个还接受"可替换方块"
     * （草/花/雪片…），而原版两段地表扫描要的是纯空气判定 —— 实测用 canEnter 时
     * {@code moss_block} 会被当成"可穿过"一路穿下去，导致 vegetation_patch 完全无产出。
     */
    private static boolean airAt(WorldGenLevel l, int x, int y, int z) {
        int st = l.getBlock(x, y, z);
        if (st == 0) return true;
        String n = BlockPredicates.name(st);
        return n != null && n.contains("air");
    }

    private static boolean nameIs(int st, String n) { return n.equals(BlockPredicates.name(st)); }

    private static boolean nameHas(int st, String sub) {
        String n = BlockPredicates.name(st);
        return n != null && n.contains(sub);
    }

    /** 解析 {@code "#minecraft:xxx"} / {@code "#xxx"} / 普通方块名 为"可替换"判定集合。 */
    private static java.util.function.IntPredicate replaceablePredicate(JsonObject cfg) {
        String rep = cfg != null && cfg.has("replaceable") ? cfg.get("replaceable").getAsString() : "";
        if (rep.startsWith("#")) {
            String t = rep.substring(1);
            if (t.startsWith("minecraft:")) t = t.substring(10);
            Set<String> tag = BlockPredicates.blockTag(t);
            if (!tag.isEmpty()) return st -> tag.contains(BlockPredicates.name(st));
        }
        return st -> BlockPredicates.canEnter(st);
    }

    // ── nether_forest_vegetation（原版 NetherForestVegetationFeature）────────
    // 必须长在菌岩上；spread_width² 次随机偏移撒播，逐点 canSurvive 后写入。
    static boolean netherForestVegetation(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        if (!nameHas(l.getBlock(x, y - 1, z), "nylium")) return false;
        if (y < l.getMinY() + 1 || y + 1 > l.getMinY() + l.getHeight() - 1) return false;
        int width = cfg.has("spread_width") ? cfg.get("spread_width").getAsInt() : 8;
        int height = cfg.has("spread_height") ? cfg.get("spread_height").getAsInt() : 4;
        StateProviders.StateProvider sp = field(cfg, "state_provider", null);
        int placed = 0;
        for (int i = 0; i < width * width; i++) {
            int px = x + ctx.rng.nextInt(width) - ctx.rng.nextInt(width);
            int py = y + ctx.rng.nextInt(height) - ctx.rng.nextInt(height);
            int pz = z + ctx.rng.nextInt(width) - ctx.rng.nextInt(width);
            if (!BlockPredicates.canEnter(l.getBlock(px, py, pz)) || py <= l.getMinY()) continue;
            int below = l.getBlock(px, py - 1, pz);
            if (!nameHas(below, "nylium") && !nameIs(below, "soul_soil")) continue;
            int st = sp.get(ctx.rng, px, py, pz);
            if (st == 0) continue;
            l.setBlock(px, py, pz, st);
            placed++;
        }
        return placed > 0;
    }

    // ── seagrass（原版 SeagrassFeature）─────────────────────────────────────
    /** 【诊断】`[调用, 地板不是水, 高草上方不是水, 成功]` —— `-Dcharun.sgDebug` 时累加。 */
    public static final long[] SG_STATS = new long[4];
    /** 【诊断】被拒时该格的方块名直方图。 */
    public static final java.util.Map<String, Integer> SG_REJECT = new java.util.concurrent.ConcurrentHashMap<>();

    public static boolean seagrass(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        SG_STATS[0]++;
        double prob = cfg != null && cfg.has("probability") ? cfg.get("probability").getAsDouble() : 0.5;
        int px = x + ctx.rng.nextInt(8) - ctx.rng.nextInt(8);
        int pz = z + ctx.rng.nextInt(8) - ctx.rng.nextInt(8);
        int py = oceanFloorAbove(l, px, pz);
        if (!strictWaterAt(l, px, py, pz)) {
            SG_STATS[1]++;
            if (Boolean.getBoolean("charun.sgDebug")) {
                String nm = BlockPredicates.name(l.getBlock(px, py, pz));
                SG_REJECT.merge(String.valueOf(nm), 1, Integer::sum);
            }
            return false;
        }
        boolean tall = ctx.rng.nextDouble() < prob;
        if (tall) {
            int upper = BlockStateHelper.withProp(
                BlockStateHelper.getDefault("tall_seagrass"), "half", "upper");
            int lower = BlockStateHelper.withProp(
                BlockStateHelper.getDefault("tall_seagrass"), "half", "lower");
            // ★★★ 原版 `ezd`：`bl = true` 在 `if (canSurvive)` 块里**无条件**置位，
            //   即使高草因为上方不是水而没放成。旧实现这里 `return false`（返回值错，方块数不受影响）。
            if (upper == 0 || !strictWaterAt(l, px, py + 1, pz)) {
                SG_STATS[2]++;
                return true;
            }
            l.setBlock(px, py, pz, lower);
            l.setBlock(px, py + 1, pz, upper);
        } else {
            int st = BlockStateHelper.getDefault("seagrass");
            if (st == 0) return false;
            l.setBlock(px, py, pz, st);
        }
        SG_STATS[3]++;
        return true;
    }

    // ── kelp（原版 KelpFeature）────────────────────────────────────────────
    static boolean kelp(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        int py = oceanFloorAbove(l, x, z);
        if (!strictWaterAt(l, x, py, z)) return false;
        int kelp = BlockStateHelper.getDefault("kelp");
        int plant = BlockStateHelper.getDefault("kelp_plant");
        if (kelp == 0 || plant == 0) return false;
        int placed = 0;
        int h = 1 + ctx.rng.nextInt(10);
        int cy = py;
        for (int i = 0; i <= h; i++) {
            if (strictWaterAt(l, x, cy, z) && strictWaterAt(l, x, cy + 1, z)) {
                if (i == h) {
                    l.setBlock(x, cy, z, BlockStateHelper.withProp(
                        kelp, "age", String.valueOf(ctx.rng.nextInt(4) + 20)));
                    placed++;
                } else {
                    l.setBlock(x, cy, z, plant);
                }
            } else if (i > 0) {
                // 顶上不是水了：把植株尖端落在当前位置
                if (!strictWaterAt(l, x, cy, z)) break;
                l.setBlock(x, cy, z, BlockStateHelper.withProp(
                    kelp, "age", String.valueOf(ctx.rng.nextInt(4) + 20)));
                placed++;
                break;
            }
            cy++;
        }
        return placed > 0;
    }

    // ── block_pile（原版 BlockPileFeature）──────────────────────────────────
    static boolean blockPile(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        if (y < l.getMinY() + 5) return false;
        int dx = 2 + ctx.rng.nextInt(2);
        int dz = 2 + ctx.rng.nextInt(2);
        StateProviders.StateProvider sp = field(cfg, "state_provider", null);
        for (int ox = -dx; ox <= dx; ox++) {
            for (int oz = -dz; oz <= dz; oz++) {
                for (int oy = 0; oy <= 1; oy++) {
                    int k = -ox, m = -oz;
                    if ((float) (k * k + m * m)
                            <= ctx.rng.nextFloat() * 10.0f - ctx.rng.nextFloat() * 6.0f) {
                        placePile(l, x + ox, y + oy, z + oz, ctx.rng, sp);
                    } else if (ctx.rng.nextDouble() < 0.031) {
                        placePile(l, x + ox, y + oy, z + oz, ctx.rng, sp);
                    }
                }
            }
        }
        return true;
    }

    /** 原版 BlockPileFeature.placePile：目标格为空且下方有支撑才放。 */
    private static void placePile(WorldGenLevel l, int x, int y, int z,
                                  RandomSource rng, StateProviders.StateProvider sp) {
        if (!BlockPredicates.canEnter(l.getBlock(x, y, z))) return;
        if (!BlockStateHelper.isSolidOpaque(l.getBlock(x, y - 1, z))) return;
        int st = sp.get(rng, x, y, z);
        if (st != 0) l.setBlock(x, y, z, st);
    }

    // ── sea_pickle（原版 SeaPickleFeature）─────────────────────────────────
    static boolean seaPickle(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        int count = 20;
        if (cfg != null && cfg.has("count")) {
            try {
                count = StateProviders.parseIntProvider(cfg.get("count"), "sea_pickle.count")
                    .sample(ctx.rng);
            } catch (Throwable ignored) { }
        }
        int pickle = BlockStateHelper.getDefault("sea_pickle");
        if (pickle == 0) return false;
        int placed = 0;
        for (int i = 0; i < count; i++) {
            int px = x + ctx.rng.nextInt(8) - ctx.rng.nextInt(8);
            int pz = z + ctx.rng.nextInt(8) - ctx.rng.nextInt(8);
            int py = oceanFloorAbove(l, px, pz);
            if (!waterAt(l, px, py, pz)) continue;
            if (!BlockStateHelper.isSolidOpaque(l.getBlock(px, py - 1, pz))) continue;
            l.setBlock(px, py, pz, BlockStateHelper.withProp(
                pickle, "pickles", String.valueOf(ctx.rng.nextInt(4) + 1)));
            placed++;
        }
        return placed > 0;
    }

    // ── blue_ice（原版 BlueIceFeature）─────────────────────────────────────
    static boolean blueIce(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        if (y > l.getSeaLevel() - 1) return false;
        if (!waterAt(l, x, y, z) && !waterAt(l, x, y - 1, z)) return false;
        boolean anyIce = false;
        for (int[] d : H6) {
            int st = l.getBlock(x + d[0], y + d[1], z + d[2]);
            if (nameIs(st, "ice") || nameIs(st, "packed_ice") || nameIs(st, "blue_ice")
                || nameIs(st, "frosted_ice")) { anyIce = true; break; }
        }
        if (!anyIce) return false;
        int blueIce = BlockStateHelper.getDefault("blue_ice");
        if (blueIce == 0) return false;
        l.setBlock(x, y, z, blueIce);
        for (int i = 0; i < 200; i++) {
            int dy = ctx.rng.nextInt(5) - ctx.rng.nextInt(6);
            int r = 3;
            if (dy < 2) r += dy / 2;
            if (r < 1) continue;
            int px = x + ctx.rng.nextInt(r) - ctx.rng.nextInt(r);
            int py = y + dy;
            int pz = z + ctx.rng.nextInt(r) - ctx.rng.nextInt(r);
            int cur = l.getBlock(px, py, pz);
            if (!(cur == 0 || BlockPredicates.canEnter(cur) || waterAt(l, px, py, pz)
                    || nameIs(cur, "ice") || nameIs(cur, "packed_ice")
                    || nameIs(cur, "frosted_ice") || nameHas(cur, "snow"))) continue;
            for (int[] d : H6) {
                if (l.getBlock(px + d[0], py + d[1], pz + d[2]) == blueIce) {
                    l.setBlock(px, py, pz, blueIce);
                    break;
                }
            }
        }
        return true;
    }

    // ── underwater_magma（原版 UnderwaterMagmaFeature）──────────────────────
    static boolean underwaterMagma(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        int search = cfg != null && cfg.has("floor_search_range")
            ? cfg.get("floor_search_range").getAsInt() : 5;
        double prob = cfg != null && cfg.has("placement_probability_per_valid_position")
            ? cfg.get("placement_probability_per_valid_position").getAsDouble() : 0.5;
        int radius = cfg != null && cfg.has("placement_radius_around_floor")
            ? cfg.get("placement_radius_around_floor").getAsInt() : 1;
        int fy = Integer.MIN_VALUE;
        for (int i = 0; i < search; i++) {
            int yy = y - i;
            if (yy <= l.getMinY()) break;
            if (BlockStateHelper.isSolidOpaque(l.getBlock(x, yy, z))) { fy = yy; break; }
        }
        if (fy == Integer.MIN_VALUE) return false;
        int magma = BlockStateHelper.getDefault("magma_block");
        if (magma == 0) return false;
        int placed = 0;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (ctx.rng.nextFloat() >= prob) continue;
                    int px = x + dx, py = fy + dy, pz = z + dz;
                    if (!waterAt(l, px, py, pz)) continue;
                    if (!BlockStateHelper.isSolidOpaque(l.getBlock(px, py - 1, pz))) continue;
                    l.setBlock(px, py, pz, magma);
                    placed++;
                }
            }
        }
        return placed > 0;
    }

    // ── netherrack_replace_blobs（原版 ReplaceBlobsFeature）────────────────
    static boolean replaceBlobs(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null || !cfg.has("target") || !cfg.has("state")) return false;
        WorldGenLevel l = ctx.level;
        Set<String> targets = new HashSet<>();
        JsonElement tEl = cfg.get("target");
        if (tEl.isJsonObject()) {
            JsonObject t = tEl.getAsJsonObject();
            String tt = t.has("type") ? StateProviders.shortName(t.get("type").getAsString()) : "";
            if ("matching_blocks".equals(tt) && t.has("blocks")) {
                for (JsonElement e : t.getAsJsonArray("blocks")) targets.add(stripName(e.getAsString()));
            } else if (t.has("Name")) {
                targets.add(stripName(t.get("Name").getAsString()));
            }
        }
        if (targets.isEmpty()) return false;
        int replace = StateProviders.stateFromJson(cfg.getAsJsonObject("state"));
        if (replace == 0) return false;
        // 从 y 向下找第一个匹配 target 的方块
        int cy = Math.max(l.getMinY() + 1, Math.min(y, l.getMinY() + l.getHeight() - 1));
        while (cy > l.getMinY() + 1 && !targets.contains(BlockPredicates.name(l.getBlock(x, cy, z)))) {
            cy--;
        }
        if (cy <= l.getMinY() + 1
            && !targets.contains(BlockPredicates.name(l.getBlock(x, cy, z)))) return false;
        int rx = StateProviders.parseIntProvider(cfg.get("radius"), "replace_blobs.radius").sample(ctx.rng);
        int ry = StateProviders.parseIntProvider(cfg.get("radius"), "replace_blobs.radius").sample(ctx.rng);
        int rz = StateProviders.parseIntProvider(cfg.get("radius"), "replace_blobs.radius").sample(ctx.rng);
        int maxR = Math.max(rx, Math.max(ry, rz));
        boolean any = false;
        for (int dx = -rx; dx <= rx; dx++) {
            for (int dy = -ry; dy <= ry; dy++) {
                for (int dz = -rz; dz <= rz; dz++) {
                    if (dx * dx + dy * dy + dz * dz > maxR * maxR) continue;
                    int px = x + dx, py = cy + dy, pz = z + dz;
                    if (!targets.contains(BlockPredicates.name(l.getBlock(px, py, pz)))) continue;
                    l.setBlock(px, py, pz, replace);
                    any = true;
                }
            }
        }
        return any;
    }

    private static String stripName(String s) {
        return s != null && s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    // ── glowstone_blob（原版 GlowstoneBlobFeature）─────────────────────────
    static boolean glowstoneBlob(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        if (!nameIs(l.getBlock(x, y, z), "netherrack")) return false;
        int glow = BlockStateHelper.getDefault("glowstone");
        if (glow == 0) return false;
        l.setBlock(x, y, z, glow);
        for (int i = 0; i < 1500; i++) {
            int px = x + ctx.rng.nextInt(8) - ctx.rng.nextInt(8);
            int py = y - ctx.rng.nextInt(12);
            int pz = z + ctx.rng.nextInt(8) - ctx.rng.nextInt(8);
            if (!BlockPredicates.canEnter(l.getBlock(px, py, pz))) continue;
            int n = 0;
            for (int[] d : H6) {
                if (l.getBlock(px + d[0], py + d[1], pz + d[2]) == glow) n++;
            }
            if (n == 1) { l.setBlock(px, py, pz, glow); break; }
        }
        return true;
    }

    // ── twisting_vines（原版 TwistingVinesFeature）─────────────────────────
    static boolean twistingVines(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        if (!BlockPredicates.canEnter(l.getBlock(x, y, z))) return false;
        int width = cfg.has("spread_width") ? cfg.get("spread_width").getAsInt() : 8;
        int height = cfg.has("spread_height") ? cfg.get("spread_height").getAsInt() : 4;
        int maxH = cfg.has("max_height") ? cfg.get("max_height").getAsInt() : 8;
        for (int i = 0; i < width * width; i++) {
            int px = x + ctx.rng.nextInt(width) - ctx.rng.nextInt(width);
            int py = y + ctx.rng.nextInt(height) - ctx.rng.nextInt(height);
            int pz = z + ctx.rng.nextInt(width) - ctx.rng.nextInt(width);
            if (!BlockPredicates.canEnter(l.getBlock(px, py, pz))) continue;
            if (py < l.getMinY() + 1 || py > l.getMinY() + l.getHeight() - 1) continue;
            int h = ctx.rng.nextInt(maxH) + 1;
            if (ctx.rng.nextInt(6) == 0) h *= 2;
            if (ctx.rng.nextInt(5) == 0) h = 1;
            placeVineColumn(l, ctx.rng, px, py, pz, h, true);
        }
        return true;
    }

    // ── weeping_vines（原版 WeepingVinesFeature）───────────────────────────
    static boolean weepingVines(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        if (!BlockPredicates.canEnter(l.getBlock(x, y, z))) return false;
        int above = l.getBlock(x, y + 1, z);
        if (!nameIs(above, "nether_wart_block") && !nameIs(above, "warped_wart_block")) return false;
        // 悬挂主列
        placeVineColumn(l, ctx.rng, x, y, z, 8, false);
        // 顶板 3x3 内零星再挂几列（原版 placeRoofWeepingVines）
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (ctx.rng.nextInt(6) != 0) continue;
                int px = x + dx, pz = z + dz;
                if (!BlockPredicates.canEnter(l.getBlock(px, y, pz))) continue;
                if (!nameHas(l.getBlock(px, y + 1, pz), "wart_block")) continue;
                placeVineColumn(l, ctx.rng, px, y, pz, 4, false);
            }
        }
        return true;
    }

    /**
     * 放置藤蔓柱。
     *
     * @param up true = 缠怨藤（向上生长，末梢用 {@code twisting_vines}）；
     *           false = 垂泪藤（向下生长，末梢用 {@code weeping_vines}）
     */
    private static void placeVineColumn(WorldGenLevel l, RandomSource rng,
                                        int x, int y, int z, int maxLen, boolean up) {
        int tip = BlockStateHelper.getDefault(up ? "twisting_vines" : "weeping_vines");
        int plant = BlockStateHelper.getDefault(up ? "twisting_vines_plant" : "weeping_vines_plant");
        if (tip == 0 || plant == 0) return;
        int len = rng.nextInt(maxLen) + 1;
        int cy = y;
        for (int i = 0; i < len; i++) {
            if (!BlockPredicates.canEnter(l.getBlock(x, cy, z))) break;
            if (i == len - 1) {
                l.setBlock(x, cy, z, BlockStateHelper.withProp(
                    tip, "age", String.valueOf(rng.nextInt(4) + (up ? 17 : 17))));
            } else {
                l.setBlock(x, cy, z, plant);
            }
            cy += up ? 1 : -1;
            if (cy <= l.getMinY() || cy >= l.getMinY() + l.getHeight() - 1) break;
        }
    }

    // ── vines（原版 VinesFeature）──────────────────────────────────────────
    static boolean vines(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        if (!BlockPredicates.canEnter(l.getBlock(x, y, z))) return false;
        int vine = BlockStateHelper.getDefault("vine");
        if (vine == 0) return false;
        boolean any = false;
        // 原版：对每个水平方向，若该侧是实心面就挂一串藤蔓（vines 的 north/east/south/west 表达"贴在哪面"）
        String[] sides = {"north", "south", "east", "west"};
        int[][] dirOf = {{0, 0, -1}, {0, 0, 1}, {1, 0, 0}, {-1, 0, 0}};
        for (int s = 0; s < 4; s++) {
            int[] d = dirOf[s];
            if (!BlockStateHelper.isSolidOpaque(l.getBlock(x + d[0], y, z + d[2]))) continue;
            int cy = y;
            while (cy > l.getMinY() && BlockPredicates.canEnter(l.getBlock(x, cy, z))
                    && cy > y - 8) {
                l.setBlock(x, cy, z, BlockStateHelper.withProp(vine, sides[s], "true"));
                any = true;
                if (ctx.rng.nextInt(4) == 0) break;
                cy--;
            }
        }
        return any;
    }

    // ── fallen_tree（原版 `FallenTreeFeature`，混淆名 `exw`）────────────────────
    //
    // 语义全部取自 `javap -p -c exw`：
    //   place()                              → placeFallenTree(...); **恒 return true**（iconst_1）
    //   placeFallenTree(config,pos,level,rng):
    //       placeStump(...)                                  // 原点一根竖原木
    //       dir  = Direction.Plane.HORIZONTAL.getRandomDirection(rng)   // 序 N,E,S,W，1 次 nextInt(4)
    //       len  = log_length.sample(rng) - 2
    //       start= pos.relative(dir, 2 + rng.nextInt(2))
    //       setGroundHeightForFallenLogStartPos(level, start) // 上移 1，再最多下移 6 找可放置面
    //       if (canPlaceEntireFallenLog(level, len, start, dir)) placeFallenLog(...)
    //   mayPlaceOn      = TreeFeature.validTreePos && isOverSolidGround
    //   isOverSolidGround = getBlockState(pos.below()).isFaceSturdy(level, below, UP)
    //   canPlaceEntireFallenLog: 逐格 validTreePos；「悬空」连续 >2 格则失败；末尾把可变位置挪回起点
    //   placeLogBlock   = setBlock(m, sideways(state), 3) + markAboveForPostProcessing
    //   sideways(state) = state.setValue(AXIS, dir.getAxis())   // 无条件设
    //
    // ★ 旧实现把 `fallen_tree` 也丢给 `TreeFeatureVanilla` ⇒ 读 `trunk_placer` 得 null 抛 NPE，
    //   被 `place()` 的 catch 吞掉 ⇒ `fallen_birch_tree`(0.25%) / `fallen_oak_tree`(1.25%)
    //   从来没生效过（324 区块里约少 240 块 oak_log）。

    /** 【红测开关】复现 #117 修复前：`fallen_tree` 走树管线 ⇒ NPE。 */
    public static boolean LEGACY_FALLEN_TREE = false;

    public static boolean fallenTree(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        if (LEGACY_FALLEN_TREE) {
            return FeaturePipeline.dispatchTree("fallen_tree", cfg, ctx, x, y, z);
        }
        WorldGenLevel l = ctx.level;
        // ① 树桩
        fallenLogBlock(cfg, ctx, x, y, z, null);
        // ② 方向（Plane.HORIZONTAL 实测序 = NORTH,EAST,SOUTH,WEST）
        int d = ctx.rng.nextInt(4);
        int dx = (d == 1) ? 1 : (d == 3) ? -1 : 0;
        int dz = (d == 0) ? -1 : (d == 2) ? 1 : 0;
        // ③ 长度
        int len = StateProviders.parseIntProvider(cfg.get("log_length"), "fallen_tree.log_length")
            .sample(ctx.rng) - 2;
        if (len <= 0) return true;
        // ④ 起点
        int px = x + dx * (2 + ctx.rng.nextInt(2));
        int pz = z + dz * (2 + ctx.rng.nextInt(2));
        int py = y + 1;
        for (int i = 0; i < 6; i++) {
            if (fallenMayPlaceOn(l, px, py, pz)) break;
            py -= 1;
        }
        // ⑤ 整体可行性（不可行也要 return true —— 原版语义）
        boolean can = fallenCanPlaceEntire(l, len, px, py, pz, dx, dz);
        if (System.getProperty("charun.fallenDebug") != null) {
            System.out.println("[fallen] origin=(" + x + "," + y + "," + z + ") len=" + len
                + " dir=(" + dx + "," + dz + ") start=(" + px + "," + py + "," + pz + ") can=" + can);
        }
        if (!can) return true;
        // ⑥ 铺倒木
        String axis = dx != 0 ? "x" : "z";
        for (int i = 0; i < len; i++) {
            fallenLogBlock(cfg, ctx, px, py, pz, axis);
            px += dx;
            pz += dz;
        }
        return true;
    }

    /** 原版 `TreeFeature.validTreePos`：`isAir() || is(#replaceable_by_trees)`。 */
    private static boolean fallenValidTreePos(WorldGenLevel l, int x, int y, int z) {
        if (airAt(l, x, y, z)) return true;
        Set<String> tag = BlockPredicates.blockTag("replaceable_by_trees");
        return tag.contains(BlockPredicates.name(l.getBlock(x, y, z)));
    }

    /** 原版 `isOverSolidGround`：下方那块的**顶面**能当支撑。 */
    private static boolean fallenOverSolidGround(WorldGenLevel l, int x, int y, int z) {
        return BlockStateHelper.faceSturdyUp(l.getBlock(x, y - 1, z));
    }

    private static boolean fallenMayPlaceOn(WorldGenLevel l, int x, int y, int z) {
        return fallenValidTreePos(l, x, y, z) && fallenOverSolidGround(l, x, y, z);
    }

    private static boolean fallenCanPlaceEntire(WorldGenLevel l, int len,
                                                int x, int y, int z, int dx, int dz) {
        int gap = 0;
        for (int i = 0; i < len; i++) {
            if (!fallenValidTreePos(l, x, y, z)) return false;
            if (!fallenOverSolidGround(l, x, y, z)) {
                if (++gap > 2) return false;
            } else {
                gap = 0;
            }
            x += dx;
            z += dz;
        }
        return true;
    }

    /** 原版 `placeLogBlock`：写一根原木，`axis != null` 时按方向设轴向。 */
    private static void fallenLogBlock(JsonObject cfg, Ctx ctx, int x, int y, int z, String axis) {
        int st = providerState(cfg, "trunk_provider", ctx, x, y, z);
        if (st == 0) return;
        if (axis != null) st = BlockStateHelper.withProp(st, "axis", axis);
        ctx.level.setBlock(x, y, z, st);
    }

    // ── vegetation_patch / waterlogged_vegetation_patch（原版 VegetationPatchFeature）──

    /**
     * 【红测开关】复现 #116 修复前的 4 处偏差：
     * ① `depth` 当裸 int 读（`moss_patch_ceiling` 是 `uniform(1,2)` ⇒ 旧代码直接抛
     *    `UnsupportedOperationException`，整个天花板苔藓 patch 从未生效）；
     * ② 漏掉 `if (!level.isEmptyBlock(地面上方格)) continue;`；
     * ③ 地基判据用 `isSolidOpaque`（按方块名猜）而不是 `isFaceSturdy(UP/DOWN)` 查表；
     * ④ `placeGround` 比 state 且**总是往下走**，原版比 **Block** 且命中时**原地不动**。
     */
    public static boolean LEGACY_MOSS_PATCH = false;

    /** 【#135 红测】`-Dcharun.legacyVpDepth=true`：恢复"`depth` 整片只采一次"的旧行为。 */
    public static final boolean LEGACY_VP_DEPTH =
        Boolean.parseBoolean(System.getProperty("charun.legacyVpDepth", "false"));

    /**
     * 【诊断】`vegetation_patch` 计数（`-Dcharun.featureTrace=true`）：
     * {@code [0]=调用, [1]=ceiling 调用, [2]=候选列, [3]=通过扫描的列, [4]=成功铺 ground 的列, [5]=植被落块}。
     */
    public static final long[] VP_STATS = new long[6];
    /** 【诊断】`vegetation_patch` 的 `depth` 采样直方图（key=depth）。 */
    public static final java.util.Map<Integer, Long> VP_DEPTH =
        new java.util.concurrent.ConcurrentHashMap<>();

    public static boolean vegetationPatch(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        // 原版 VegetationPatchConfiguration.Surface：
        //   FLOOR -> Direction.DOWN（从原点**朝地面**的方向）、CEILING -> Direction.UP。
        // 反编译 ezm.a(...) 的推导：循环1「是空气就朝 surface 方向走」停在第一个非空气块（地面），
        // 循环2「不是空气就朝反方向走」退回其上方空气块 → mutable=地面上方空气、mutable2=地面块；
        // placeGround 从 mutable2 起按 surface.getDirection() **向下**逐层铺 ground_state。
        boolean ceiling = cfg.has("surface")
            && "ceiling".equals(cfg.get("surface").getAsString());
        int dir = ceiling ? 1 : -1;                       // surface.getDirection()
        int opp = -dir;
        int verticalRange = cfg.has("vertical_range") ? cfg.get("vertical_range").getAsInt() : 2;
        // ★★★ `depth` 是 **IntProvider**（`fbb.f.a(random)`）。`moss_patch_ceiling` 是
        //   `uniform(1,2)` —— 旧代码 `cfg.get("depth").getAsInt()` 对 JsonObject 会抛
        //   `UnsupportedOperationException`，被 `place()` 的 catch 吞掉 ⇒ 天花板苔藓从未生成。
        //   非恒定 provider **会消耗 1 次 RNG**，所以这也是一处随机流偏差。
        // ★★★【#135】`depth` 必须**每列采样一次**，不能整片采一次。
        //   原版 `ezm.a(dxn,fbb,bgr,is,Predicate,int,int)` 的列循环里：
        //     `depth = config.f /* depth IntProvider */.sample(random)`
        //     `+ (extraBottomBlockChance > 0 && random.nextFloat() < extraBottomBlockChance ? 1 : 0)`
        //   ⇒ 一个 patch 有 N 列就消耗 **N 次**采样。旧实现整片只采 1 次 ⇒ 每片少 N-1 次抽取
        //   ⇒ 该区块**后续所有特征**的随机流整体错位（`cave_vines` 312%、`big_dripleaf` 175%）。
        //   红测 `-Dcharun.legacyVpDepth=true` 恢复"整片采一次"。
        StateProviders.IntProvider depthProv = cfg.has("depth") && !LEGACY_MOSS_PATCH
            ? StateProviders.parseIntProvider(cfg.get("depth"), "vegetation_patch.depth")
            : null;
        int legacyDepth = 1;
        if (cfg.has("depth")) {
            if (LEGACY_MOSS_PATCH) legacyDepth = cfg.get("depth").getAsInt();
            else if (LEGACY_VP_DEPTH) legacyDepth = depthProv.sample(ctx.rng);
        }
        if (FeaturePipeline.FEATURE_TRACE) {
            VP_STATS[0]++;
            if (ceiling) VP_STATS[1]++;
        }
        double extraBottom = cfg.has("extra_bottom_block_chance")
            ? cfg.get("extra_bottom_block_chance").getAsDouble() : 0.0;
        double extraEdge = cfg.has("extra_edge_column_chance")
            ? cfg.get("extra_edge_column_chance").getAsDouble() : 0.0;
        double vegChance = cfg.has("vegetation_chance")
            ? cfg.get("vegetation_chance").getAsDouble() : 0.0;
        int xR = StateProviders.parseIntProvider(cfg.get("xz_radius"), "vegetation_patch.xz_radius")
            .sample(ctx.rng) + 1;
        int zR = StateProviders.parseIntProvider(cfg.get("xz_radius"), "vegetation_patch.xz_radius")
            .sample(ctx.rng) + 1;
        StateProviders.StateProvider ground = field(cfg, "ground_state", "stone");
        java.util.function.IntPredicate replaceable = replaceablePredicate(cfg);
        JsonElement vegFeature = cfg.get("vegetation_feature");

        List<int[]> patch = new ArrayList<>();
        for (int dx = -xR; dx <= xR; dx++) {
            boolean edgeX = dx == -xR || dx == xR;
            for (int dz = -zR; dz <= zR; dz++) {
                boolean edgeZ = dz == -zR || dz == zR;
                boolean anyEdge = edgeX || edgeZ;
                boolean corner = edgeX && edgeZ;
                boolean extra = anyEdge && !corner;
                if (corner) continue;
                if (extra && (extraEdge == 0.0 || ctx.rng.nextFloat() > extraEdge)) continue;

                int cx = x + dx, cz = z + dz;
                if (FeaturePipeline.FEATURE_TRACE) VP_STATS[2]++;
                int cy = y;
                // 原版两段扫描（反编译 ezm.a）：
                //   循环1「**是空气**就朝 surface 方向走」→ 停在第一个非空气块（地面）
                //   循环2「**不是空气**就朝反方向走」→ 退回该地面上方的空气块
                // 于是 cy = 地面上方空气块、cy+dir = 地面块本身。
                for (int i = 0; i < verticalRange && airAt(l, cx, cy, cz); i++) {
                    cy += dir;
                }
                for (int i = 0; i < verticalRange && !airAt(l, cx, cy, cz); i++) {
                    cy += opp;
                }
                int surfaceY = cy + dir;                  // mutable2 = 地面块本身
                if (cy < l.getMinY() + 1 || cy > l.getMinY() + l.getHeight() - 2) continue;
                // ★ 原版 `if (!level.isEmptyBlock(mutable)) continue;`（mutable = 地面上方那一格）
                if (!LEGACY_MOSS_PATCH && !airAt(l, cx, cy, cz)) continue;
                int groundState = l.getBlock(cx, surfaceY, cz);
                // ★ 原版 `state.isFaceSturdy(level, mutable2, surface.getDirection().getOpposite())`：
                //   地板 patch ⇒ isFaceSturdy(UP)；天花板 patch ⇒ isFaceSturdy(DOWN)。
                //   ★★★ 必须查 `block/vanilla_sturdy.txt`（逐 state），不能按方块名猜。
                boolean sturdy;
                if (LEGACY_MOSS_PATCH) {
                    sturdy = BlockStateHelper.isSolidOpaque(groundState);
                } else {
                    sturdy = dir < 0 ? BlockStateHelper.faceSturdyUp(groundState)
                                     : BlockStateHelper.canSupportCenterDown(groundState);
                }
                if (!sturdy) continue;

                if (FeaturePipeline.FEATURE_TRACE) VP_STATS[3]++;
                int baseDepth = depthProv != null && !LEGACY_VP_DEPTH
                    ? depthProv.sample(ctx.rng) : legacyDepth;
                if (FeaturePipeline.FEATURE_TRACE) VP_DEPTH.merge(baseDepth, 1L, Long::sum);
                int d = baseDepth + (extraBottom > 0.0 && ctx.rng.nextFloat() < extraBottom ? 1 : 0);
                int gy = surfaceY;
                boolean ok = true;
                for (int i = 0; i < d; i++) {
                    int cur = l.getBlock(cx, gy, cz);
                    int gs = ground.get(ctx.rng, cx, gy, cz);
                    if (gs == 0) { ok = false; break; }
                    // ★ 原版比的是 **Block**（`state.is(cur.getBlock())`），且命中时
                    //   `continue`（本层不写、**也不下移**），不是 break。
                    boolean sameBlock;
                    if (LEGACY_MOSS_PATCH) {
                        sameBlock = gs == cur;
                    } else {
                        BlockStateHelper.BlockData a = BlockStateHelper.getByState(gs);
                        BlockStateHelper.BlockData b = BlockStateHelper.getByState(cur);
                        sameBlock = a != null && b != null && a.blockId == b.blockId;
                    }
                    if (sameBlock) {
                        if (!LEGACY_MOSS_PATCH) continue;  // 原版：原地不动
                    } else {
                        // 原版 placeGround：不满足"可替换"时返回 `i != 0`（已铺过就算成功）
                        if (!replaceable.test(cur)) { ok = (i != 0); break; }
                        l.setBlock(cx, gy, cz, gs);
                    }
                    gy += dir;                             // 旧实现总是下移；原版只在写入后下移
                }
                // 植被落在地面上方那一格（原版 distributeVegetation 用 mutable2 的反向偏移）
                if (ok) {
                    if (FeaturePipeline.FEATURE_TRACE) VP_STATS[4]++;
                    patch.add(new int[]{cx, cy, cz});
                }
            }
        }
        if (patch.isEmpty()) return false;
        if (vegChance > 0.0 && vegFeature != null) {
            for (int[] p : patch) {
                if (ctx.rng.nextFloat() < vegChance) {
                    if (FeaturePipeline.FEATURE_TRACE) VP_STATS[5]++;
                    FeaturePipeline.executePlacedRef(vegFeature, ctx, p[0], p[1], p[2]);
                }
            }
        }
        return true;
    }

    // ======================================================================
    // #5 第二批：下界巨型菌 / 巨型蘑菇 / 冰刺 / 玄武岩柱 / 熔岩三角洲 / 冰山
    //
    // 语义取自**反编译**（本地副本 tmp-truth/f5b/o/*.java + tmp-truth/tools/vanilla-src/exx.java），
    // 混淆名一律用 mapping/1.21.11/server.txt 反查确认：
    //   eyh=HugeFungus  eyf=HugeBrownMushroom  eyi=HugeRedMushroom  eyj=IceSpike
    //   exb=BasaltPillar  exn=DeltaFeature  exa=BasaltColumns  eyk=Iceberg
    //   iz=Direction（a=DOWN b=UP c=NORTH d=SOUTH e=WEST f=EAST）
    //   is=BlockPos（d=above e=below k=mutable）is$a=MutableBlockPos（c=move a=setWithOffset）
    // ======================================================================

    /** configured_feature 里直接写 {@code {"Name":..,"Properties":..}} 的原始状态。 */
    private static int rawState(JsonObject cfg, String key) {
        if (cfg == null || !cfg.has(key)) return 0;
        JsonElement el = cfg.get(key);
        if (!el.isJsonObject()) return 0;
        return StateProviders.stateFromJson(el.getAsJsonObject());
    }

    /** configured_feature 里的 state provider（simple/weighted_state_provider 等）。 */
    private static int providerState(JsonObject cfg, String key, Ctx ctx, int x, int y, int z) {
        if (cfg == null || !cfg.has(key)) return 0;
        return wrapProvider(cfg.get(key), key).get(ctx.rng, x, y, z);
    }

    /** matching_blocks / 方块名数组 → 去前缀名称集合。 */
    private static Set<String> matchingBlocks(JsonObject o) {
        Set<String> out = new HashSet<>();
        if (o == null) return out;
        if (o.has("blocks") && o.get("blocks").isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray("blocks")) out.add(stripName(e.getAsString()));
        } else if (o.has("Name")) {
            out.add(stripName(o.get("Name").getAsString()));
        }
        return out;
    }

    private static boolean inTag(String tag, int stateId) {
        String n = BlockPredicates.name(stateId);
        return n != null && BlockPredicates.blockTag(tag).contains(n);
    }

    private static boolean hasProp(int stateId, String prop) {
        return stateId != 0 && BlockStateHelper.getProp(stateId, prop) != null;
    }

    private static boolean sameBlock(int a, int b) {
        return a != 0 && b != 0
            && BlockStateHelper.getBlockNumericId(a) == BlockStateHelper.getBlockNumericId(b);
    }

    // ── huge_fungus（原版 HugeFungusFeature / eyh）─────────────────────────
    static boolean hugeFungus(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        int validBase = rawState(cfg, "valid_base_block");
        int stemState = rawState(cfg, "stem_state");
        int hatState = rawState(cfg, "hat_state");
        int decorState = rawState(cfg, "decor_state");
        boolean planted = cfg.has("planted") && cfg.get("planted").getAsBoolean();
        if (validBase == 0 || stemState == 0 || hatState == 0) return false;
        if (l.getBlock(x, y - 1, z) != validBase) return false;

        int height = 4 + rng.nextInt(10);                 // Mth.nextInt(rng,4,13)
        if (rng.nextInt(12) == 0) height *= 2;
        if (!planted && y + height + 1 >= l.getMinY() + l.getHeight()) return false;
        boolean wide = !planted && rng.nextFloat() < 0.06f;
        Set<String> replaceable = matchingBlocks(
            cfg.has("replaceable_blocks") ? cfg.getAsJsonObject("replaceable_blocks") : null);
        boolean hatWarped = nameIs(hatState, "warped_wart_block");

        l.setBlock(x, y, z, 0);                           // 原版 setBlock(origin, AIR, 260)

        // ── 茎 ──
        int half = wide ? 1 : 0;
        for (int dx = -half; dx <= half; dx++) {
            for (int dz = -half; dz <= half; dz++) {
                boolean corner = wide && Math.abs(dx) == half && Math.abs(dz) == half;
                for (int dy = 0; dy < height; dy++) {
                    int px = x + dx, py = y + dy, pz = z + dz;
                    if (!fungusReplaceable(l, px, py, pz, replaceable)) continue;
                    if (planted) {
                        if (!airAt(l, px, py - 1, pz)) l.setBlock(px, py - 1, pz, 0);
                        l.setBlock(px, py, pz, stemState);
                        continue;
                    }
                    if (corner) {
                        if (rng.nextFloat() < 0.1f) l.setBlock(px, py, pz, stemState);
                        continue;
                    }
                    l.setBlock(px, py, pz, stemState);
                }
            }
        }

        // ── 帽 ──
        int m = Math.min(rng.nextInt(1 + height / 3) + 5, height);
        int start = height - m;
        for (int dy = start; dy <= height; dy++) {
            int r = dy < height - rng.nextInt(3) ? 2 : 1;
            if (m > 8 && dy < start + 4) r = 3;
            if (wide) r++;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    boolean edgeX = dx == -r || dx == r;
                    boolean edgeZ = dz == -r || dz == r;
                    boolean interior = !edgeX && !edgeZ && dy != height;
                    boolean corner = edgeX && edgeZ;
                    int px = x + dx, py = y + dy, pz = z + dz;
                    if (!fungusReplaceable(l, px, py, pz, null)) continue;
                    if (planted && !airAt(l, px, py - 1, pz)) l.setBlock(px, py - 1, pz, 0);
                    if (dy < start + 3) {                       // 下 3 层：只有非内部格
                        if (interior) continue;
                        placeFungusHat(l, rng, px, py, pz, hatState, hatWarped);
                        continue;
                    }
                    if (interior) {
                        fungusDrop(l, rng, px, py, pz, hatState, decorState,
                            0.1f, 0.2f, hatWarped ? 0.1f : 0f);
                        continue;
                    }
                    if (corner) {
                        fungusDrop(l, rng, px, py, pz, hatState, decorState,
                            0.01f, 0.7f, hatWarped ? 0.083f : 0f);
                        continue;
                    }
                    fungusDrop(l, rng, px, py, pz, hatState, decorState,
                        5.0e-4f, 0.98f, hatWarped ? 0.07f : 0f);
                }
            }
        }
        return true;
    }

    private static boolean fungusReplaceable(WorldGenLevel l, int x, int y, int z,
                                             Set<String> replaceable) {
        if (airAt(l, x, y, z)) return true;
        if (replaceable == null) return false;
        String n = BlockPredicates.name(l.getBlock(x, y, z));
        return n != null && replaceable.contains(n);
    }

    /** 原版 placeHatBlock：下方已是帽方块则必放，否则 15% 概率。 */
    private static void placeFungusHat(WorldGenLevel l, RandomSource rng, int x, int y, int z,
                                       int hatState, boolean warped) {
        if (sameBlock(l.getBlock(x, y - 1, z), hatState)) {
            l.setBlock(x, y, z, hatState);
        } else if (rng.nextFloat() < 0.15f) {
            l.setBlock(x, y, z, hatState);
            if (warped && rng.nextInt(11) == 0) placeWeepingVinesColumn(l, rng, x, y + 1, z, 23, 25);
        }
    }

    /** 原版 placeHatDropBlock：先掷装饰（萤光石），再掷帽方块，再掷垂泪藤。 */
    private static void fungusDrop(WorldGenLevel l, RandomSource rng, int x, int y, int z,
                                   int hatState, int decorState, float f1, float f2, float f3) {
        if (rng.nextFloat() < f1) {
            if (decorState != 0) l.setBlock(x, y, z, decorState);
        } else if (rng.nextFloat() < f2) {
            l.setBlock(x, y, z, hatState);
            if (f3 > 0f && rng.nextFloat() < f3) placeWeepingVinesColumn(l, rng, x, y + 1, z, 23, 25);
        }
    }

    /** 原版 WeepingVinesFeature.placeWeepingVinesColumn(level, rng, pos, len, minAge, maxAge)。 */
    private static void placeWeepingVinesColumn(WorldGenLevel l, RandomSource rng,
                                                int x, int y, int z, int minAge, int maxAge) {
        int len = 1 + rng.nextInt(5);
        if (rng.nextInt(7) == 0) len *= 2;
        int tip = BlockStateHelper.getDefault("weeping_vines");
        int plant = BlockStateHelper.getDefault("weeping_vines_plant");
        if (tip == 0 || plant == 0) return;
        int cy = y;
        for (int i = 0; i <= len; i++) {
            if (!airAt(l, x, cy, z)) break;
            if (i == len || !airAt(l, x, cy - 1, z)) {
                l.setBlock(x, cy, z, BlockStateHelper.withProp(tip, "age",
                    String.valueOf(rng.nextInt(maxAge - minAge) + minAge)));
                break;
            }
            l.setBlock(x, cy, z, plant);
            cy--;
        }
    }

    // ── huge_brown_mushroom / huge_red_mushroom（原版 AbstractHugeMushroomFeature）──
    static boolean hugeMushroom(JsonObject cfg, Ctx ctx, int x, int y, int z, boolean red) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        int stem = providerState(cfg, "stem_provider", ctx, x, y, z);
        int cap = providerState(cfg, "cap_provider", ctx, x, y, z);
        int radius = cfg.has("foliage_radius") ? cfg.get("foliage_radius").getAsInt() : 2;
        if (stem == 0 || cap == 0) return false;

        int height = 4 + rng.nextInt(3);
        if (rng.nextInt(12) == 0) height *= 2;

        // canPlace：基座必须是泥土类或 mushroom_grow_block；柱体+帽所在空间只允许空气/树叶
        if (y < l.getMinY() + 1 || y + height + 1 > l.getMinY() + l.getHeight() - 1) return false;
        int below = l.getBlock(x, y - 1, z);
        if (!inTag("dirt", below) && !inTag("mushroom_grow_block", below)) return false;
        for (int dy = 0; dy <= height; dy++) {
            // 红蘑菇 getTreeRadiusForHeight 在 dy>=0 时恒为 0（只在 dy==-1 返回半径）
            int r = red ? 0 : (dy <= 3 ? 0 : radius);
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    int st = l.getBlock(x + dx, y + dy, z + dz);
                    if (st == 0) continue;
                    String n = BlockPredicates.name(st);
                    if (n != null && n.contains("air")) continue;
                    if (inTag("leaves", st)) continue;
                    return false;
                }
            }
        }

        // 茎（原版 placeStem）
        Set<String> replaceableByMushrooms = BlockPredicates.blockTag("replaceable_by_mushrooms");
        for (int dy = 0; dy < height; dy++) {
            int st = l.getBlock(x, y + dy, z);
            String n = BlockPredicates.name(st);
            if (st == 0 || BlockPredicates.canEnter(st)
                || (n != null && replaceableByMushrooms.contains(n))) {
                l.setBlock(x, y + dy, z, stem);
            }
        }

        // 帽
        if (red) {
            for (int dy = height - 3; dy <= height; dy++) {
                int r = dy < height ? radius : radius - 1;
                int r2 = radius - 2;
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        boolean west = dx == -r, east = dx == r;
                        boolean north = dz == -r, south = dz == r;
                        boolean xEdge = west || east, zEdge = north || south;
                        if (dy < height && xEdge == zEdge) continue;
                        int st = cap;
                        if (hasProp(st, "up") && hasProp(st, "west") && hasProp(st, "east")
                                && hasProp(st, "north") && hasProp(st, "south")) {
                            st = BlockStateHelper.withProp(st, "up", String.valueOf(dy >= height - 1));
                            st = BlockStateHelper.withProp(st, "west", String.valueOf(dx < -r2));
                            st = BlockStateHelper.withProp(st, "east", String.valueOf(dx > r2));
                            st = BlockStateHelper.withProp(st, "north", String.valueOf(dz < -r2));
                            st = BlockStateHelper.withProp(st, "south", String.valueOf(dz > r2));
                        }
                        setMushroomBlock(l, x + dx, y + dy, z + dz, st);
                    }
                }
            }
        } else {
            int r = radius;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    boolean west = dx == -r, east = dx == r;
                    boolean north = dz == -r, south = dz == r;
                    boolean xEdge = west || east, zEdge = north || south;
                    if (xEdge && zEdge) continue;                 // 四角不生成
                    int st = cap;
                    if (hasProp(st, "west") && hasProp(st, "east")
                            && hasProp(st, "north") && hasProp(st, "south")) {
                        st = BlockStateHelper.withProp(st, "west",
                            String.valueOf(west || (zEdge && dx == 1 - r)));
                        st = BlockStateHelper.withProp(st, "east",
                            String.valueOf(east || (zEdge && dx == r - 1)));
                        st = BlockStateHelper.withProp(st, "north",
                            String.valueOf(north || (xEdge && dz == 1 - r)));
                        st = BlockStateHelper.withProp(st, "south",
                            String.valueOf(south || (xEdge && dz == r - 1)));
                    }
                    setMushroomBlock(l, x + dx, y + height, z + dz, st);
                }
            }
        }
        return true;
    }

    /** 原版 AbstractHugeMushroomFeature.setBlock：空气或 replaceable_by_mushrooms 才覆盖。 */
    private static void setMushroomBlock(WorldGenLevel l, int x, int y, int z, int state) {
        int cur = l.getBlock(x, y, z);
        if (cur == 0) { l.setBlock(x, y, z, state); return; }
        String n = BlockPredicates.name(cur);
        if (n == null) return;
        if (n.contains("air") || BlockPredicates.blockTag("replaceable_by_mushrooms").contains(n)) {
            l.setBlock(x, y, z, state);
        }
    }

    // ── ice_spike（原版 IceSpikeFeature / eyj）────────────────────────────
    static boolean iceSpike(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        int cy = y;
        while (airAt(l, x, cy, z) && cy > l.getMinY() + 2) cy--;
        if (!nameIs(l.getBlock(x, cy, z), "snow_block")) return false;
        cy = cy + 1 + rng.nextInt(4);
        int height = rng.nextInt(4) + 7;
        int radius = height / 4 + rng.nextInt(2);
        if (radius > 1 && rng.nextInt(60) == 0) cy += 10 + rng.nextInt(30);
        int packed = BlockStateHelper.getDefault("packed_ice");
        if (packed == 0) return false;

        for (int dy = 0; dy < height; dy++) {
            float f = (1.0f - (float) dy / (float) height) * (float) radius;
            int r = (int) Math.ceil(f);
            for (int dx = -r; dx <= r; dx++) {
                float fx = Math.abs(dx) - 0.25f;
                for (int dz = -r; dz <= r; dz++) {
                    float fz = Math.abs(dz) - 0.25f;
                    if ((dx != 0 || dz != 0) && fx * fx + fz * fz > f * f) continue;
                    if ((dx == -r || dx == r || dz == -r || dz == r)
                            && rng.nextFloat() > 0.75f) continue;
                    if (iceSpikeReplaceable(l, x + dx, cy + dy, z + dz))
                        l.setBlock(x + dx, cy + dy, z + dz, packed);
                    if (dy != 0 && r > 1 && iceSpikeReplaceable(l, x + dx, cy - dy, z + dz))
                        l.setBlock(x + dx, cy - dy, z + dz, packed);
                }
            }
        }
        // 基座（原版：向下延伸到地面，四角概率不同）
        int base = radius - 1;
        if (base < 0) base = 0;
        else if (base > 1) base = 1;
        for (int dx = -base; dx <= base; dx++) {
            for (int dz = -base; dz <= base; dz++) {
                int py = cy - 1;
                int len = 50;
                if (Math.abs(dx) == 1 && Math.abs(dz) == 1) len = rng.nextInt(5);
                while (py > 50 && iceSpikeReplaceable(l, x + dx, py, z + dz)) {
                    l.setBlock(x + dx, py, z + dz, packed);
                    py--;
                    if (--len > 0) continue;
                    py -= rng.nextInt(5) + 1;
                    len = rng.nextInt(5);
                }
            }
        }
        return true;
    }

    /** 原版 IceSpikeFeature：{@code isAir || is(DIRT tag) || is(snow_block) || is(ice)}。 */
    private static boolean iceSpikeReplaceable(WorldGenLevel l, int x, int y, int z) {
        int st = l.getBlock(x, y, z);
        if (st == 0) return true;
        String n = BlockPredicates.name(st);
        if (n == null) return false;
        if (n.contains("air") || n.equals("snow_block") || n.equals("ice")) return true;
        return BlockPredicates.blockTag("dirt").contains(n);
    }

    // ── basalt_pillar（原版 BasaltPillarFeature / exb）────────────────────
    // 1.21.11 语义：原点必须是「空气且**上方**非空气」（挂在顶板上），主循环**向下**生长。
    static boolean basaltPillar(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        if (!airAt(l, x, y, z) || airAt(l, x, y + 1, z)) return false;
        int basalt = BlockStateHelper.getDefault("basalt");
        if (basalt == 0) return false;

        int cy = y;
        boolean n = true, s = true, w = true, e = true;
        while (airAt(l, x, cy, z)) {
            if (cy < l.getMinY() || cy >= l.getMinY() + l.getHeight()) return true;
            l.setBlock(x, cy, z, basalt);
            n = n && hangOff(l, rng, x, cy, z - 1, basalt);
            s = s && hangOff(l, rng, x, cy, z + 1, basalt);
            w = w && hangOff(l, rng, x - 1, cy, z, basalt);
            e = e && hangOff(l, rng, x + 1, cy, z, basalt);
            cy--;
        }
        cy++;                                              // 回到最后放置的方块
        baseHangOff(l, rng, x, cy, z - 1, basalt);
        baseHangOff(l, rng, x, cy, z + 1, basalt);
        baseHangOff(l, rng, x - 1, cy, z, basalt);
        baseHangOff(l, rng, x + 1, cy, z, basalt);
        cy--;                                              // 到底部
        for (int dx = -3; dx < 4; dx++) {
            for (int dz = -3; dz < 4; dz++) {
                int i = Math.abs(dx) * Math.abs(dz);
                if (rng.nextInt(10) >= 10 - i) continue;
                int px = x + dx, py = cy, pz = z + dz;
                while (py > l.getMinY() && airAt(l, px, py - 1, pz)) py--;
                if (!airAt(l, px, py - 1, pz)) l.setBlock(px, py, pz, basalt);
            }
        }
        return true;
    }

    /** 原版 placeHangOff：90% 概率在侧面补一块玄武岩，返回是否补上（用于累积标志）。 */
    private static boolean hangOff(WorldGenLevel l, RandomSource rng, int x, int y, int z, int basalt) {
        if (rng.nextInt(10) != 0) {
            l.setBlock(x, y, z, basalt);
            return true;
        }
        return false;
    }

    /** 原版 placeBaseHangOff：50% 概率补一块。 */
    private static void baseHangOff(WorldGenLevel l, RandomSource rng, int x, int y, int z, int basalt) {
        if (rng.nextBoolean()) l.setBlock(x, y, z, basalt);
    }

    // ── delta_feature（原版 DeltaFeature / exn）───────────────────────────
    private static final Set<String> DELTA_CANNOT_REPLACE = Set.of(
        "bedrock", "nether_bricks", "nether_brick_fence", "nether_brick_stairs",
        "nether_wart", "chest", "spawner");

    static boolean deltaFeature(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null || !cfg.has("contents") || !cfg.has("rim")) return false;
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        int contents = rawState(cfg, "contents");
        int rim = rawState(cfg, "rim");
        if (contents == 0 || rim == 0) return false;
        if (!cfg.has("rim_size") || !cfg.has("size")) return false;

        boolean hasRim = rng.nextFloat() < 0.9f;
        int rx = hasRim
            ? StateProviders.parseIntProvider(cfg.get("rim_size"), "delta.rim_size").sample(rng) : 0;
        int rz = hasRim
            ? StateProviders.parseIntProvider(cfg.get("rim_size"), "delta.rim_size").sample(rng) : 0;
        boolean rimBoth = hasRim && rx != 0 && rz != 0;
        int sx = StateProviders.parseIntProvider(cfg.get("size"), "delta.size").sample(rng);
        int sz = StateProviders.parseIntProvider(cfg.get("size"), "delta.size").sample(rng);
        int maxS = Math.max(sx, sz);
        int contentBlock = BlockStateHelper.getBlockNumericId(contents);

        boolean placed = false;
        for (int dx = -sx; dx <= sx; dx++) {
            for (int dz = -sz; dz <= sz; dz++) {
                if (dx * dx + dz * dz > maxS * maxS) continue;
                int px = x + dx, pz = z + dz;
                if (!deltaClear(l, px, y, pz, contentBlock)) continue;
                if (rimBoth) {
                    placed = true;
                    l.setBlock(px, y, pz, rim);
                }
                int qx = px + rx, qz = pz + rz;
                if (!deltaClear(l, qx, y, qz, contentBlock)) continue;
                placed = true;
                l.setBlock(qx, y, qz, contents);
            }
        }
        return placed;
    }

    /**
     * 原版 DeltaFeature.isClear：
     * <ul>
     *   <li>目标格已是 contents 方块、或在 CANNOT_REPLACE 列表 → 不清；</li>
     *   <li>六邻居必须满足 {@code isAir(neighbor) == (dir == UP)} ——
     *       即**上方是空气、其余五向都是实体**（这正是"熔岩池"的形态）。</li>
     * </ul>
     */
    private static boolean deltaClear(WorldGenLevel l, int x, int y, int z, int contentBlock) {
        int st = l.getBlock(x, y, z);
        if (sameBlock(st, contentBlock)) return false;
        String n = BlockPredicates.name(st);
        if (n != null && DELTA_CANNOT_REPLACE.contains(n)) return false;
        int[][] dirs = {{0, 1, 0}, {0, -1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
        for (int[] d : dirs) {
            boolean air = airAt(l, x + d[0], y + d[1], z + d[2]);
            boolean up = d[1] == 1;
            if (air != up) return false;
        }
        return true;
    }

    // ── basalt_columns（原版 BasaltColumnsFeature / exa）──────────────────
    static boolean basaltColumns(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null || !cfg.has("height") || !cfg.has("reach")) return false;
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        int seaLevel = l.getSeaLevel();
        int basalt = BlockStateHelper.getDefault("basalt");
        if (basalt == 0) return false;
        if (!basaltColumnPlaceable(l, seaLevel, x, y, z)) return false;

        int height = StateProviders.parseIntProvider(cfg.get("height"), "basalt_columns.height")
            .sample(rng);
        boolean small = rng.nextFloat() < 0.9f;
        int half = Math.min(height, small ? 5 : 8);
        int count = small ? 50 : 15;

        boolean placed = false;
        for (int i = 0; i < count; i++) {
            int px = x + rng.nextInt(2 * half + 1) - half;
            int pz = z + rng.nextInt(2 * half + 1) - half;
            int dist = Math.abs(px - x) + Math.abs(pz - z);
            int h = height - dist;
            if (h < 0) continue;
            int reach = StateProviders.parseIntProvider(cfg.get("reach"), "basalt_columns.reach")
                .sample(rng);
            placed |= basaltColumn(l, seaLevel, px, y, pz, h, reach, basalt);
        }
        return placed;
    }

    private static boolean basaltColumn(WorldGenLevel l, int seaLevel, int x, int y, int z,
                                        int height, int reach, int basalt) {
        boolean placed = false;
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                int px = x + dx, pz = z + dz;
                int dist = Math.abs(dx) + Math.abs(dz);
                int[] found = basaltColumnPlaceable(l, seaLevel, px, y, pz)
                    ? basaltColumnFindSurface(l, seaLevel, px, y, pz, dist)
                    : basaltColumnFindAir(l, px, y, pz, dist);
                if (found == null) continue;
                int cy = found[1];
                for (int j = height - dist / 2; j >= 0; j--) {
                    if (basaltColumnPlaceable(l, seaLevel, px, cy, pz)) {
                        l.setBlock(px, cy, pz, basalt);
                        cy++;
                        placed = true;
                    } else {
                        if (!nameIs(l.getBlock(px, cy, pz), "basalt")) break;
                        cy++;
                    }
                }
            }
        }
        return placed;
    }

    /** 原版 isAirOrLavaOcean：空气，或（熔岩且 y <= 海平面）。 */
    private static boolean basaltColumnPlaceable(WorldGenLevel l, int seaLevel, int x, int y, int z) {
        int st = l.getBlock(x, y, z);
        if (st == 0) return true;
        String n = BlockPredicates.name(st);
        if (n == null) return false;
        return n.contains("air") || (n.contains("lava") && y <= seaLevel);
    }

    /** 原版 findSurface：从 pos 向下走，遇到"空气/海面熔岩"即返回（返回 int[]{x,y,z}）。 */
    private static int[] basaltColumnFindSurface(WorldGenLevel l, int seaLevel,
                                                 int x, int y, int z, int distance) {
        int cy = y;
        while (cy > l.getMinY() + 1 && distance > 0) {
            distance--;
            if (basaltColumnPlaceable(l, seaLevel, x, cy, z)) return new int[]{x, cy, z};
            cy--;
        }
        return null;
    }

    /** 原版 findAir：从 pos 向上走，遇到空气返回；碰到 CANNOT_REPLACE 返回 null。 */
    private static int[] basaltColumnFindAir(WorldGenLevel l, int x, int y, int z, int distance) {
        int cy = y;
        while (cy <= l.getMinY() + l.getHeight() - 1 && distance > 0) {
            distance--;
            int st = l.getBlock(x, cy, z);
            String n = BlockPredicates.name(st);
            if (n != null && BASALT_COLUMN_CANNOT_REPLACE.contains(n)) return null;
            if (st == 0 || (n != null && n.contains("air"))) return new int[]{x, cy, z};
            cy++;
        }
        return null;
    }

    private static final Set<String> BASALT_COLUMN_CANNOT_REPLACE = Set.of(
        "lava", "bedrock", "magma_block", "soul_sand", "nether_bricks",
        "nether_brick_fence", "nether_brick_stairs", "nether_wart", "chest", "spawner");

    // ── iceberg（原版 IcebergFeature / eyk）───────────────────────────────
    static boolean iceberg(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null || !cfg.has("state")) return false;
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        int state = StateProviders.stateFromJson(cfg.getAsJsonObject("state"));
        if (state == 0) return false;
        int oy = l.getSeaLevel();
        boolean flag = rng.nextFloat() > 0.7f;
        double angle = rng.nextFloat() * 2.0 * Math.PI;
        int i = 11 - rng.nextInt(5);
        int j = 3 + rng.nextInt(3);
        boolean flag1 = rng.nextFloat() > 0.7f;
        int height = flag1 ? rng.nextInt(6) + 6 : rng.nextInt(15) + 3;
        if (!flag1 && rng.nextFloat() > 0.9f) height += rng.nextInt(19) + 7;
        int i1 = Math.min(height + rng.nextInt(11), 18);
        int j1 = Math.min(height + rng.nextInt(7) - rng.nextInt(5), 11);
        int k1 = flag1 ? i : 11;

        for (int dx = -k1; dx < k1; dx++) {
            for (int dz = -k1; dz < k1; dz++) {
                for (int dy = 0; dy < height; dy++) {
                    int k2 = flag1
                        ? icebergRadiusRound(dy, height, j1)
                        : icebergRadiusEllipse(rng, dy, height, j1);
                    if (!flag1 && dx >= k2) continue;
                    icebergBlock(l, rng, x, oy, z, height, dx, dy, dz, k2, k1, flag1, j,
                        angle, flag, state);
                }
            }
        }
        icebergSmooth(l, j1, height, x, oy, z, flag1, i);

        for (int dx = -k1; dx < k1; dx++) {
            for (int dz = -k1; dz < k1; dz++) {
                for (int dy = -1; dy > -i1; dy--) {
                    int k3 = flag1
                        ? (int) Math.ceil((float) k1 * (1.0f - (float) Math.pow(dy, 2.0)
                            / ((float) i1 * 8.0f)))
                        : k1;
                    int l3 = icebergRadiusSteep(rng, -dy, i1, j1);
                    if (dx >= l3) continue;
                    icebergBlock(l, rng, x, oy, z, i1, dx, dy, dz, l3, k3, flag1, j,
                        angle, flag, state);
                }
            }
        }

        boolean cutOut = flag1 ? rng.nextFloat() > 0.1f : rng.nextFloat() > 0.7f;
        if (cutOut) icebergCutOut(rng, l, j1, height, x, oy, z, flag1, i, angle, j);
        return true;
    }

    private static int icebergRadiusEllipse(RandomSource rng, int y, int height, int radius) {
        float f = 3.5f - rng.nextFloat();
        float f1 = (1.0f - (float) Math.pow(y, 2.0) / ((float) height * f)) * (float) radius;
        if (height > 15 + rng.nextInt(5)) {
            int i = y < 3 + rng.nextInt(6) ? y / 2 : y;
            f1 = (1.0f - (float) i / ((float) height * f * 0.4f)) * (float) radius;
        }
        return (int) Math.ceil(f1 / 2.0f);
    }

    private static int icebergRadiusRound(int y, int height, int radius) {
        float f1 = (1.0f - (float) Math.pow(y, 2.0) / (float) height) * (float) radius;
        return (int) Math.ceil(f1 / 2.0f);
    }

    private static int icebergRadiusSteep(RandomSource rng, int y, int height, int radius) {
        float f = 1.0f + rng.nextFloat() / 2.0f;
        float f1 = (1.0f - (float) y / ((float) height * f)) * (float) radius;
        return (int) Math.ceil(f1 / 2.0f);
    }

    private static int icebergEllipseC(int y, int height, int j) {
        int i = j;
        if (y > 0 && height - y <= 3) i = j - (4 - (height - y));
        return i;
    }

    private static double icebergDistEllipse(int x, int z, int radius, int c, double angle) {
        double a = (x * Math.cos(angle) - z * Math.sin(angle)) / (double) radius;
        double b = (x * Math.sin(angle) + z * Math.cos(angle)) / (double) c;
        return a * a + b * b - 1.0;
    }

    private static double icebergDistCircle(RandomSource rng, int x, int z, int radius) {
        float f = 10.0f * Math.max(0.2f, Math.min(0.8f, rng.nextFloat())) / (float) radius;
        return (double) f + Math.pow(x, 2.0) + Math.pow(z, 2.0) - Math.pow(radius, 2.0);
    }

    private static void icebergBlock(WorldGenLevel l, RandomSource rng,
                                     int ox, int oy, int oz, int height,
                                     int dx, int dy, int dz, int radius, int k1,
                                     boolean flag1, int j, double angle,
                                     boolean flag, int state) {
        double d = flag1
            ? icebergDistEllipse(dx, dz, k1, icebergEllipseC(dy, height, j), angle)
            : icebergDistCircle(rng, dx, dz, radius);
        if (d >= 0.0) return;
        double limit = flag1 ? -0.5 : (double) (-6 - rng.nextInt(3));
        if (d > limit && rng.nextFloat() > 0.9f) return;
        setIcebergBlock(l, rng, ox + dx, oy + dy, oz + dz, height - dy, height, flag1, flag, state);
    }

    private static void setIcebergBlock(WorldGenLevel l, RandomSource rng,
                                        int x, int y, int z, int depth, int height,
                                        boolean flag1, boolean flag, int state) {
        int st = l.getBlock(x, y, z);
        String n = BlockPredicates.name(st);
        boolean isAir = st == 0 || (n != null && n.contains("air"));
        if (!isAir && !nameIs(st, "snow_block") && !nameIs(st, "ice") && !nameIs(st, "water")) {
            return;
        }
        boolean flag2 = !flag1 || rng.nextFloat() > 0.05f;
        int i = flag1 ? 3 : 2;
        if (flag && !nameIs(st, "water")
                && (double) depth <= (double) rng.nextInt(Math.max(1, height / i))
                    + (double) height * 0.6
                && flag2) {
            l.setBlock(x, y, z, BlockStateHelper.getDefault("snow_block"));
        } else {
            l.setBlock(x, y, z, state);
        }
    }

    /**
     * 原版 IcebergFeature 的"削边"方法（反编译 eyk.a(dwp,is,int,int,boolean,int)）：
     * <ul>
     *   <li>下方是空气 → 把自己和**上方**都清成空气（切掉悬空冰）；</li>
     *   <li>否则若水平四邻里有 ≥3 个不是冰类 → 清成空气（削掉裸露边缘）。</li>
     * </ul>
     */
    private static void icebergSmooth(WorldGenLevel l, int j1, int height,
                                      int ox, int oy, int oz, boolean flag1, int i) {
        int r = flag1 ? i : j1 / 2;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dy = 0; dy <= height; dy++) {
                    int x = ox + dx, y = oy + dy, z = oz + dz;
                    int st = l.getBlock(x, y, z);
                    if (!isIceLike(st) && !nameIs(st, "snow")) continue;
                    if (airAt(l, x, y - 1, z)) {
                        l.setBlock(x, y, z, 0);
                        l.setBlock(x, y + 1, z, 0);
                        continue;
                    }
                    if (!isIceLike(st)) continue;
                    int nonIce = 0;
                    if (!isIceLike(l.getBlock(x, y, z - 1))) nonIce++;
                    if (!isIceLike(l.getBlock(x, y, z + 1))) nonIce++;
                    if (!isIceLike(l.getBlock(x - 1, y, z))) nonIce++;
                    if (!isIceLike(l.getBlock(x + 1, y, z))) nonIce++;
                    if (nonIce < 3) continue;
                    l.setBlock(x, y, z, 0);
                }
            }
        }
    }

    /** 原版 IcebergFeature.c：浮冰 / 雪块 / 蓝冰。 */
    private static boolean isIceLike(int st) {
        return nameIs(st, "packed_ice") || nameIs(st, "snow_block") || nameIs(st, "blue_ice");
    }

    private static void removeFloatingSnow(WorldGenLevel l, int x, int y, int z) {
        if (nameIs(l.getBlock(x, y + 1, z), "snow")) {
            l.setBlock(x, y + 1, z, 0);
        }
    }

    /** 原版 generateCutOut：在冰山上掏一个斜的通道。 */
    private static void icebergCutOut(RandomSource rng, WorldGenLevel l, int j1, int height,
                                      int ox, int oy, int oz, boolean flag1, int i,
                                      double angle, int j) {
        int k = rng.nextBoolean() ? -1 : 1;
        int m = rng.nextBoolean() ? -1 : 1;
        int i1 = rng.nextInt(Math.max(j1 / 2 - 2, 1));
        if (rng.nextBoolean()) i1 = j1 / 2 + 1 - rng.nextInt(Math.max(j1 - j1 / 2 - 1, 1));
        int j2 = rng.nextInt(Math.max(j1 / 2 - 2, 1));
        if (rng.nextBoolean()) j2 = j1 / 2 + 1 - rng.nextInt(Math.max(j1 - j1 / 2 - 1, 1));
        if (flag1) i1 = j2 = rng.nextInt(Math.max(i - 5, 1));
        int offX = k * i1, offZ = m * j2;
        double d = flag1 ? angle + Math.PI / 2 : rng.nextFloat() * 2.0 * Math.PI;

        for (int y = 0; y < height - 3; y++) {
            int radius = icebergRadiusEllipse(rng, y, height, j1);
            icebergCutOutColumn(radius, y, l, ox, oy, oz, false, d, offX, offZ, i, j);
        }
        for (int y = -1; y > -height + rng.nextInt(5); y--) {
            int radius = icebergRadiusSteep(rng, -y, height, j1);
            icebergCutOutColumn(radius, y, l, ox, oy, oz, true, d, offX, offZ, i, j);
        }
    }

    /**
     * 原版 {@code signedDistanceEllipse} 的单列执行（反编译 eyk.a(int,int,is,dwp,boolean,double,is,int,int)）。
     *
     * <p>注意：椭圆中心由 {@code offX/offZ} 平移 —— 原版把它作为 {@code BlockPos} 偏移量传给
     * {@code signedDistanceEllipse}（内部做 {@code x - offset.getX()}），而落点本身
     * 就是 {@code pos.offset(dx, y, dz)}，**不再额外平移**。
     */
    private static void icebergCutOutColumn(int radius, int y, WorldGenLevel l,
                                            int ox, int oy, int oz, boolean water,
                                            double angle, int offX, int offZ, int i, int j) {
        int r = radius + 1 + i / 3;
        int c = Math.min(radius - 3, 3) + j / 2 - 1;
        for (int dx = -r; dx < r; dx++) {
            for (int dz = -r; dz < r; dz++) {
                if (!(icebergDistEllipse(dx - offX, dz - offZ, r, c, angle) < 0.0)) continue;
                int x = ox + dx, z = oz + dz;
                int st = l.getBlock(x, oy + y, z);
                if (!isIceLike(st)) continue;
                if (water) {
                    l.setBlock(x, oy + y, z, BlockStateHelper.getDefault("water"));
                } else {
                    l.setBlock(x, oy + y, z, 0);
                    removeFloatingSnow(l, x, oy + y, z);
                }
            }
        }
    }

    // ======================================================================
    // #5 第三批：末地岛 / 末地平台 / 虚空起始平台 / 沙漠井 / 奖励箱 /
    //            滴水石锥 / 滴水石簇 / 大型滴水石 / 根系 / 幽匿斑块
    //
    // 语义取自**反编译**（tmp-truth/tools/allsrc/*.java），随机流/分支一律 `javap -c` 终裁。
    // 混淆名经 mapping/1.21.11/server.txt 反查，关键方块字段再用**运行时反射**二次确认：
    //   ext=EndIsland  exu=EndPlatform  ezo=VoidStartPlatform  exo=DesertWell
    //   exg=BonusChest  eyt=PointedDripstone  exr=DripstoneUtils  exq=DripstoneCluster
    //   eug=Column  eyn=LargeDripstone  eyz=RootSystem  ezb=SculkPatch
    //   egv=SculkSpreader  egq=SculkBehaviour  egr=SculkBlock  egw=SculkVeinBlock
    // ★dzs 字段（运行时反射 BuiltInRegistries.BLOCK.getKey 实测）：
    //   rQ=sculk_sensor（**不是** sculk！） rS=sculk  rT=sculk_vein
    //   rU=sculk_catalyst  rV=sculk_shrieker  cK=obsidian  go=end_stone
    //   tQ=pointed_dripstone  tR=dripstone_block  cS=chest  cL=torch  ky=sandstone_slab
    //   iz=Direction（a=DOWN b=UP；c.a=Plane.HORIZONTAL，枚举序 N,S,W,E）
    //   is=BlockPos（d=above e=below i=east g=south h=west f=north h(I)=withY c(I)=above(I)）
    //   bgj=Mth（a(F)=sqrt b(F)=floor d(F)=ceil c(D)=floor a(D)=sin b(D)=cos a(III)=clamp）
    // ======================================================================

    /** 原版 {@code Direction.Plane.HORIZONTAL} 的枚举序：NORTH, SOUTH, WEST, EAST。 */
    private static final int[][] H4V = {{0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};

    /** 原版 {@code Direction} 枚举序（{@code Direction.getRandom} 用 values()[nextInt(6)]）。 */
    private static final int[][] ALL6 = {
        {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0},
    };

    private static int cfgInt(JsonObject cfg, String key, int def) {
        if (cfg == null || !cfg.has(key)) return def;
        JsonElement e = cfg.get(key);
        return (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) ? e.getAsInt() : def;
    }

    private static float cfgF(JsonObject cfg, String key, float def) {
        if (cfg == null || !cfg.has(key)) return def;
        JsonElement e = cfg.get(key);
        return (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) ? e.getAsFloat() : def;
    }

    private static int clampI(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }

    private static float clampF(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** {@code Mth.randomBetweenInclusive(rng, float, float)} = {@code min + nextFloat*(max-min)}。 */
    private static float randF(RandomSource rng, float lo, float hi) {
        return lo + rng.nextFloat() * (hi - lo);
    }

    /** {@code Mth.clampedMap}：先 inverseLerp 再 clamp 到 [0,1] 最后 lerp。 */
    private static double clampedMap(double v, double fMin, double fMax, double tMin, double tMax) {
        double t = (v - fMin) / (fMax - fMin);
        if (!(t > 0.0)) t = 0.0;                 // NaN / 负 → 0
        if (t > 1.0) t = 1.0;
        return tMin + (tMax - tMin) * t;
    }

    private static boolean airState(int st) {
        if (st == 0) return true;
        String n = BlockPredicates.name(st);
        return n != null && n.contains("air");
    }

    private static boolean isWaterState(int st) { return st != 0 && nameIs(st, "water"); }

    private static boolean isLavaState(int st) {
        return st != 0 && BlockPredicates.isLavaName(BlockPredicates.name(st));
    }

    // ── 原版 exr（DripstoneUtils）等价物 ────────────────────────────────────

    /** {@code exr.c(eoh)}：空气或水（不含熔岩）。 */
    private static boolean emptyOrWater(int st) { return airState(st) || isWaterState(st); }

    /** {@code exr.d(eoh)}：既非空气也非水。 */
    private static boolean notAirNotWater(int st) { return !airState(st) && !isWaterState(st); }

    /** {@code exr.e(eoh)}：空气 / 水 / 熔岩。 */
    private static boolean emptyOrWaterOrLava(int st) {
        return airState(st) || isWaterState(st) || isLavaState(st);
    }

    /** {@code exr.b(eoh)}：滴水石块 或属于 {@code #dripstone_replaceable_blocks}。 */
    private static boolean dripstoneBase(int st) {
        if (st == 0) return false;
        return nameIs(st, "dripstone_block") || inTag("dripstone_replaceable_blocks", st);
    }

    /** {@code exr.a(eoh)}：{@link #dripstoneBase} 或熔岩。 */
    private static boolean dripstoneBaseOrLava(int st) {
        return dripstoneBase(st) || isLavaState(st);
    }

    /** {@code exr.c(dwp,is)}（growDripstone）：可替换格长成滴水石块，成功返回 true。 */
    private static boolean growDripstone(WorldGenLevel l, int x, int y, int z) {
        int st = l.getBlock(x, y, z);
        if (st == 0 || !inTag("dripstone_replaceable_blocks", st)) return false;
        l.setBlock(x, y, z, BlockStateHelper.getDefault("dripstone_block"));
        return true;
    }

    /** {@code exr.a(double,double,double,double)}（getDripstoneHeight）。 */
    private static double dripstoneHeight(double bias, double radius, double heightScale,
                                          double bluntness) {
        if (bias < bluntness) bias = bluntness;
        double s = bias / radius * 0.384;
        double t = heightScale * (0.75 * Math.pow(s, 1.3333333333333333)
            - Math.pow(s, 0.6666666666666666) - 0.3333333333333333 * Math.log(s));
        return Math.max(t, 0.0) / 0.384 * radius;
    }

    /** {@code exr.a(dxn,is,int)}（isDiskSolid）：中心与外圈都"非空"才算实心。 */
    private static boolean diskSolid(WorldGenLevel l, int x, int y, int z, int radius) {
        if (radius <= 0) return false;
        if (emptyOrWaterOrLava(l.getBlock(x, y, z))) return false;
        float step = 6.0f / (float) radius;
        for (float a = 0.0f; a < (float) Math.PI * 2; a += step) {
            int dx = (int) (Math.cos((double) a) * (float) radius);
            int dz = (int) (Math.sin((double) a) * (float) radius);
            if (emptyOrWaterOrLava(l.getBlock(x + dx, y, z + dz))) return false;
        }
        return true;
    }

    /** {@code exr.a(iz,epe)}：pointed_dripstone(vertical_direction, thickness)。 */
    private static int pointedState(boolean up, String thickness) {
        int st = BlockStateHelper.getDefault("pointed_dripstone");
        st = BlockStateHelper.withProp(st, "vertical_direction", up ? "up" : "down");
        int t = BlockStateHelper.withProp(st, "thickness", thickness);
        // 本项目方块表只登记 5 种 thickness（无 base_merge），非法值退回 base
        return thickness.equals(BlockStateHelper.getProp(t, "thickness"))
            ? t : BlockStateHelper.withProp(st, "thickness", "base");
    }

    /** {@code exr.a(dwp,is,iz,int,boolean)}（buildPointedDripstone）；up=沿 +Y 生长（石笋）。 */
    private static void buildPointed(WorldGenLevel l, int x, int y, int z, boolean up,
                                     int height, boolean merge) {
        if (height <= 0) return;
        // 判据：pos.relative(dir.getOpposite()) 必须是滴水石基座（**不含**熔岩）
        if (!dripstoneBase(l.getBlock(x, y + (up ? -1 : 1), z))) return;
        List<String> parts = new ArrayList<>();
        if (height >= 3) {
            parts.add("base");
            for (int i = 0; i < height - 3; i++) parts.add("middle");
        }
        if (height >= 2) parts.add("frustum");
        if (height >= 1) parts.add(merge ? "tip_merge" : "tip");
        int cy = y;
        for (String p : parts) {
            int st = pointedState(up, p);
            if (nameIs(st, "pointed_dripstone")) {
                st = BlockStateHelper.withProp(st, "waterlogged",
                    isWaterState(l.getBlock(x, cy, z)) ? "true" : "false");
            }
            l.setBlock(x, cy, z, st);
            cy += up ? 1 : -1;
        }
    }

    /** 原版 {@code eug}（Column）：{@code null} 表示该侧没找到。 */
    private static final class Column {
        final Integer floor, ceiling;

        Column(Integer floor, Integer ceiling) {
            this.floor = floor;
            this.ceiling = ceiling;
        }

        boolean both() { return floor != null && ceiling != null; }

        int gap() { return ceiling - floor - 1; }
    }

    private static Integer columnScanDir(WorldGenLevel l, int x, int y, int z, int dy, int range,
                                         IntPredicate emptyPred, IntPredicate solidPred) {
        int yy = y;
        for (int i = 1; i < range && emptyPred.test(l.getBlock(x, yy, z)); i++) yy += dy;
        return solidPred.test(l.getBlock(x, yy, z)) ? yy : null;
    }

    /** {@code eug.a(dwu,is,int,Pred,Pred)}：原点必须"空"，然后上下各扫一次。 */
    private static Column columnSearch(WorldGenLevel l, int x, int y, int z, int range,
                                       IntPredicate emptyPred, IntPredicate solidPred) {
        if (!emptyPred.test(l.getBlock(x, y, z))) return null;
        Integer floor = columnScanDir(l, x, y, z, -1, range, emptyPred, solidPred);
        Integer ceiling = columnScanDir(l, x, y, z, 1, range, emptyPred, solidPred);
        if (floor == null && ceiling == null) return null;
        return new Column(floor, ceiling);
    }

    // ── end_island（原版 EndIslandFeature / ext）───────────────────────────
    // f = nextInt(3)+4.0f；while (f > 0.5f) 每层画一个半径 f 的圆盘，f -= nextInt(2)+0.5f。
    // ★ 写入走 Feature.setBlock ⇒ flag=3（不是 2）。
    static boolean endIsland(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        int endStone = BlockStateHelper.getDefault("end_stone");
        float f = (float) rng.nextInt(3) + 4.0f;
        int yy = 0;
        while (f > 0.5f) {
            for (int dx = (int) Math.floor(-f); dx <= (int) Math.ceil(f); dx++) {
                for (int dz = (int) Math.floor(-f); dz <= (int) Math.ceil(f); dz++) {
                    if (!((float) (dx * dx + dz * dz) <= (f + 1.0f) * (f + 1.0f))) continue;
                    l.setBlock(x + dx, y + yy, z + dz, endStone);
                }
            }
            f -= (float) rng.nextInt(2) + 0.5f;
            yy--;
        }
        return true;
    }

    // ── end_platform（原版 EndPlatformFeature / exu）───────────────────────
    // 5×5×4：y-1 铺黑曜石，其余（y..y+2）清成空气；已是目标方块则跳过。
    static boolean endPlatform(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        int obsidian = BlockStateHelper.getDefault("obsidian");
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dy = -1; dy < 3; dy++) {
                    int want = (dy == -1) ? obsidian : 0;
                    if (l.getBlock(x + dx, y + dy, z + dz) == want) continue;
                    l.setBlock(x + dx, y + dy, z + dz, want);
                }
            }
        }
        return true;
    }

    // ── void_start_platform（原版 VoidStartPlatformFeature / ezo）──────────
    // 静态 a=(8,3,8)、b=ChunkPos(a)=(0,0)；只在其半径 1 的区块内生成。
    static boolean voidStartPlatform(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        int cx = x >> 4, cz = z >> 4;
        if (Math.max(Math.abs(cx), Math.abs(cz)) > 1) return true;
        int centerX = 8, centerZ = 8, centerY = y + 3;      // a.h(origin.getY() + a.getY())
        int stone = BlockStateHelper.getDefault("stone");
        int cobble = BlockStateHelper.getDefault("cobblestone");
        for (int bz = cz << 4; bz < (cz << 4) + 16; bz++) {
            for (int bx = cx << 4; bx < (cx << 4) + 16; bx++) {
                if (Math.max(Math.abs(centerX - bx), Math.abs(centerZ - bz)) > 16) continue;
                boolean isCenter = (bx == centerX && bz == centerZ);
                l.setBlock(bx, centerY, bz, isCenter ? cobble : stone);
            }
        }
        return true;
    }

    // ── desert_well（原版 DesertWellFeature / exo）─────────────────────────
    static boolean desertWell(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        int py = y + 1;                                     // origin.above()
        while (airState(l.getBlock(x, py, z)) && py > l.getMinY() + 2) py--;
        if (!nameIs(l.getBlock(x, py, z), "sand")) return false;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (airState(l.getBlock(x + dx, py - 1, z + dz))
                    && airState(l.getBlock(x + dx, py - 2, z + dz))) return false;
            }
        }
        int sandstone = BlockStateHelper.getDefault("sandstone");
        int slab = BlockStateHelper.getDefault("sandstone_slab");
        int sand = BlockStateHelper.getDefault("sand");
        int water = BlockStateHelper.getDefault("water");
        for (int dy = -2; dy <= 0; dy++)
            for (int dx = -2; dx <= 2; dx++)
                for (int dz = -2; dz <= 2; dz++) l.setBlock(x + dx, py + dy, z + dz, sandstone);
        l.setBlock(x, py, z, water);
        for (int[] d : H4V) l.setBlock(x + d[0], py, z + d[2], water);
        l.setBlock(x, py - 1, z, sand);
        for (int[] d : H4V) l.setBlock(x + d[0], py - 1, z + d[2], sand);
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                if (dx == -2 || dx == 2 || dz == -2 || dz == 2)
                    l.setBlock(x + dx, py + 1, z + dz, sandstone);
        l.setBlock(x + 2, py + 1, z, slab);
        l.setBlock(x - 2, py + 1, z, slab);
        l.setBlock(x, py + 1, z + 2, slab);
        l.setBlock(x, py + 1, z - 2, slab);
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                l.setBlock(x + dx, py + 4, z + dz, (dx == 0 && dz == 0) ? sandstone : slab);
        for (int dy = 1; dy <= 3; dy++) {
            l.setBlock(x - 1, py + dy, z - 1, sandstone);
            l.setBlock(x - 1, py + dy, z + 1, sandstone);
            l.setBlock(x + 1, py + dy, z - 1, sandstone);
            l.setBlock(x + 1, py + dy, z + 1, sandstone);
        }
        // 可疑沙 ×2：从 {中心, east, south, west, north} 里 Util.getRandom，取 above(1)/above(2)
        int[][] cand = {{0, 0}, {1, 0}, {0, 1}, {-1, 0}, {0, -1}};
        int susp = BlockStateHelper.getDefault("suspicious_sand");
        for (int up : new int[]{1, 2}) {
            int[] c = cand[rng.nextInt(5)];
            int sx = x + c[0], sz = z + c[1], sy = py + up;
            l.setBlock(sx, sy, sz, susp);
            l.setBlockEntity(sx, sy, sz, org.cloudburstmc.nbt.NbtMap.builder()
                .putString("id", "minecraft:brushable_block")
                .putInt("x", sx).putInt("y", sy).putInt("z", sz)
                .putString("LootTable", "minecraft:archaeology/desert_well")
                .putLong("LootTableSeed", blockPosKey(sx, sy, sz))
                .build());
        }
        return true;
    }

    // ── bonus_chest（原版 BonusChestFeature / exg）─────────────────────────
    // ★ Util.toShuffledList 用标准 Fisher-Yates：for(i=size;i>1;i--){j=nextInt(i);swap(i-1,j);}
    // ★ cdj.a(...) 内部消耗 1 次 nextLong（LootTableSeed）。
    static boolean bonusChest(Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        int[] xs = shuffledRange(x & ~15, (x & ~15) + 15, rng);
        int[] zs = shuffledRange(z & ~15, (z & ~15) + 15, rng);
        int chest = BlockStateHelper.getDefault("chest");
        int torch = BlockStateHelper.getDefault("torch");
        for (int cx2 : xs) {
            for (int cz2 : zs) {
                int hy = PlacementModifiers.colHeight(ctx, PlacementModifiers.HM_MOTION_BLOCKING_NO_LEAVES,
                    cx2, cz2);
                if (hy == Integer.MIN_VALUE) continue;
                int st = l.getBlock(cx2, hy, cz2);
                if (!airState(st) && !BlockPredicates.canEnter(st)) continue;
                l.setBlock(cx2, hy, cz2, chest);
                l.setBlockEntity(cx2, hy, cz2, org.cloudburstmc.nbt.NbtMap.builder()
                    .putString("id", "minecraft:chest")
                    .putInt("x", cx2).putInt("y", hy).putInt("z", cz2)
                    .putString("LootTable", "minecraft:chests/spawn_bonus_chest")
                    .putLong("LootTableSeed", rng.nextLong())
                    .build());
                for (int[] d : H4V) {
                    int sx = cx2 + d[0], sz = cz2 + d[2];
                    // torch.canSurvive 近似：脚下有完整固体
                    if (!BlockStateHelper.isSolidOpaque(l.getBlock(sx, hy - 1, sz))) continue;
                    if (!airState(l.getBlock(sx, hy, sz))) continue;
                    l.setBlock(sx, hy, sz, torch);
                }
                return true;
            }
        }
        return false;
    }

    /** 原版 {@code Util.toShuffledList}：{@code IntStream.rangeClosed} 后标准 Fisher-Yates。 */
    private static int[] shuffledRange(int lo, int hi, RandomSource rng) {
        int n = hi - lo + 1;
        int[] a = new int[n];
        for (int i = 0; i < n; i++) a[i] = lo + i;
        for (int i = n; i > 1; i--) {
            int j = rng.nextInt(i);
            int t = a[i - 1];
            a[i - 1] = a[j];
            a[j] = t;
        }
        return a;
    }

    // ── pointed_dripstone（原版 PointedDripstoneFeature / eyt）──────────────
    static boolean pointedDripstone(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        // ★ findDirection 用的是 exr.b(eoh)（滴水石块 / #dripstone_replaceable_blocks），
        //   **不是**"是否为空"：上下都是基座 ⇒ 随机；只有上是基座 ⇒ DOWN(iz.a) 挂在天花板上；
        //   只有下是基座 ⇒ UP(iz.b) 从地面长出。随后 tipBase = origin.relative(dir.getOpposite())
        //   恰好落在那一侧基座上，才能被 growDripstone 换成滴水石块。
        boolean upBase = dripstoneBase(l.getBlock(x, y + 1, z));
        boolean downBase = dripstoneBase(l.getBlock(x, y - 1, z));
        int dir;                                            // +1 = UP(iz.b)，-1 = DOWN(iz.a)
        if (upBase && downBase) dir = rng.nextBoolean() ? -1 : 1;
        else if (upBase) dir = -1;
        else if (downBase) dir = 1;
        else return false;

        int bx = x, by = y - dir, bz = z;                    // tipBase = origin.relative(opposite)
        float chanceDir = cfgF(cfg, "chance_of_directional_spread", 0.7f);
        float chance2 = cfgF(cfg, "chance_of_spread_radius2", 0.5f);
        float chance3 = cfgF(cfg, "chance_of_spread_radius3", 0.5f);
        growDripstone(l, bx, by, bz);
        for (int[] d : H4V) {
            if (rng.nextFloat() > chanceDir) continue;
            int x1 = bx + d[0], z1 = bz + d[2];
            growDripstone(l, x1, by, z1);
            if (rng.nextFloat() > chance2) continue;
            int[] r2 = ALL6[rng.nextInt(6)];
            int x2 = x1 + r2[0], y2 = by + r2[1], z2 = z1 + r2[2];
            growDripstone(l, x2, y2, z2);
            if (rng.nextFloat() > chance3) continue;
            int[] r3 = ALL6[rng.nextInt(6)];
            growDripstone(l, x2 + r3[0], y2 + r3[1], z2 + r3[2]);
        }
        float taller = cfgF(cfg, "chance_of_taller_dripstone", 0.2f);
        int h = (rng.nextFloat() < taller && emptyOrWater(l.getBlock(x, y + dir, z))) ? 2 : 1;
        buildPointed(l, x, y, z, dir > 0, h, false);
        return true;
    }

    /** 滴水石簇的解析后配置（{@code ezz} 字段）。 */
    private record DsCluster(int range, int maxDiff, int dev, int edgeDist, float chanceAtMax,
                             int centerDist, IntProviders.IntProvider layer) {}

    // ── dripstone_cluster（原版 DripstoneClusterFeature / exq）──────────────
    static boolean dripstoneCluster(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        if (!emptyOrWater(l.getBlock(x, y, z))) return false;
        DsCluster c = new DsCluster(
            cfgInt(cfg, "floor_to_ceiling_search_range", 12),
            cfgInt(cfg, "max_stalagmite_stalactite_height_diff", 1),
            cfgInt(cfg, "height_deviation", 3),
            cfgInt(cfg, "max_distance_from_edge_affecting_chance_of_dripstone_column", 3),
            cfgF(cfg, "chance_of_dripstone_column_at_max_distance_from_center", 0.1f),
            cfgInt(cfg, "max_distance_from_center_affecting_height_bias", 8),
            IntProviders.parse(cfg.get("dripstone_block_layer_thickness"),
                FeaturePipeline.UNSUPPORTED));
        // ★ 采样顺序：height → wetness → density → radius → radius
        int height = IntProviders.parse(cfg.get("height"), FeaturePipeline.UNSUPPORTED).sample(rng);
        float wetness = FloatProviders.parse(cfg.get("wetness"), FeaturePipeline.UNSUPPORTED)
            .sample(rng);
        float density = FloatProviders.parse(cfg.get("density"), FeaturePipeline.UNSUPPORTED)
            .sample(rng);
        IntProviders.IntProvider radP =
            IntProviders.parse(cfg.get("radius"), FeaturePipeline.UNSUPPORTED);
        int r1 = radP.sample(rng), r2 = radP.sample(rng);
        for (int dx = -r1; dx <= r1; dx++) {
            for (int dz = -r2; dz <= r2; dz++) {
                double hb = clampedMap(Math.min(r1 - Math.abs(dx), r2 - Math.abs(dz)),
                    0.0, (double) c.edgeDist(), (double) c.chanceAtMax(), 1.0);
                clusterColumn(c, ctx, x + dx, y, z + dz, dx, dz, wetness, hb, height, density);
            }
        }
        return true;
    }

    private static void clusterColumn(DsCluster c, Ctx ctx, int x, int y, int z, int dx, int dz,
                                      float wetness, double heightBias, int height, float density) {
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        Column col0 = columnSearch(l, x, y, z, c.range(),
            FeatureTypes::emptyOrWater, FeatureTypes::notAirNotWater);
        if (col0 == null) return;
        Integer ceiling = col0.ceiling, floor = col0.floor;
        if (ceiling == null && floor == null) return;
        Column col = col0;
        if (rng.nextFloat() < wetness && floor != null && canPlacePool(l, x, floor, z)) {
            col = new Column(floor - 1, ceiling);            // col.withFloor(floor-1)
            l.setBlock(x, floor, z, BlockStateHelper.getDefault("water"));
        }
        Integer floor2 = col.floor;
        int stalactite = 0;
        if (ceiling != null && rng.nextDouble() < heightBias
            && !isLavaState(l.getBlock(x, ceiling, z))) {
            int layer = c.layer().sample(rng);
            growColumn(l, x, ceiling, z, layer, 1);          // iz.b = UP
            int maxH = floor2 != null ? Math.min(height, ceiling - floor2) : height;
            stalactite = clusterHeight(rng, dx, dz, density, maxH, c);
        }
        int stalagmite = 0;
        if (floor2 != null && rng.nextDouble() < heightBias
            && !isLavaState(l.getBlock(x, floor2, z))) {
            int layer = c.layer().sample(rng);
            growColumn(l, x, floor2, z, layer, -1);          // iz.a = DOWN
            stalagmite = ceiling != null
                ? Math.max(0, stalactite
                    + IntProviders.randomBetweenInclusive(rng, -c.maxDiff(), c.maxDiff()))
                : clusterHeight(rng, dx, dz, density, height, c);
        }
        int fh, sh;
        if (ceiling != null && floor2 != null && ceiling - stalactite <= floor2 + stalagmite) {
            int lo = Math.max(ceiling - stalactite, floor2 + 1);
            int hi = Math.min(floor2 + stalagmite, ceiling - 1);
            int mergeY = IntProviders.randomBetweenInclusive(rng, lo, hi + 1);
            fh = ceiling - mergeY;
            sh = mergeY - 1 - floor2;
        } else {
            fh = stalactite;
            sh = stalagmite;
        }
        boolean merge = rng.nextBoolean() && fh > 0 && sh > 0 && col.both()
            && fh + sh == col.gap();
        if (ceiling != null) buildPointed(l, x, ceiling - 1, z, false, fh, merge);
        if (floor2 != null) buildPointed(l, x, floor2 + 1, z, true, sh, merge);
    }

    private static void growColumn(WorldGenLevel l, int x, int y, int z, int thickness, int dy) {
        int cy = y;
        for (int i = 0; i < thickness; i++) {
            if (!growDripstone(l, x, cy, z)) return;
            cy += dy;
        }
    }

    private static int clusterHeight(RandomSource rng, int dx, int dz, float density, int maxH,
                                     DsCluster c) {
        if (rng.nextFloat() > density) return 0;
        int dist = Math.abs(dx) + Math.abs(dz);
        double chance = clampedMap((double) dist, 0.0, (double) c.centerDist(),
            (double) maxH / 2.0, 0.0);
        float v = (float) chance + (float) rng.nextDouble() * c.dev();
        return (int) clampF(v, 0.0f, (float) maxH);
    }

    private static boolean stoneOrWater(WorldGenLevel l, int x, int y, int z) {
        int st = l.getBlock(x, y, z);
        return inTag("base_stone_overworld", st) || waterAt(l, x, y, z);
    }

    private static boolean canPlacePool(WorldGenLevel l, int x, int y, int z) {
        int st = l.getBlock(x, y, z);
        if (isWaterState(st) || nameIs(st, "dripstone_block")
            || nameIs(st, "pointed_dripstone")) return false;
        if (waterAt(l, x, y + 1, z)) return false;
        for (int[] d : H4V) if (!stoneOrWater(l, x + d[0], y, z + d[2])) return false;
        return stoneOrWater(l, x, y - 1, z);
    }

    /** 原版 {@code eyn$a}（WindOffsetter）。 */
    private static final class WindOffsetter {
        int bx, by, bz;
        final boolean stalagmite;
        int radius;
        final double bluntness, heightScale;

        WindOffsetter(int x, int y, int z, boolean stalagmite, int radius,
                      double bluntness, double heightScale) {
            this.bx = x;
            this.by = y;
            this.bz = z;
            this.stalagmite = stalagmite;
            this.radius = radius;
            this.bluntness = bluntness;
            this.heightScale = heightScale;
        }

        int heightAt(float bias) {
            return (int) dripstoneHeight(bias, (double) radius, heightScale, bluntness);
        }

        boolean suitableForWind(int minRadius, double minBluntness) {
            return radius >= minRadius && bluntness >= minBluntness;
        }

        boolean moveUntilSolid(WorldGenLevel l, Wind w) {
            while (radius > 1) {
                int cx = bx, cy = by, cz = bz;
                int steps = Math.min(10, heightAt(0.0f));
                for (int i = 0; i < steps; i++) {
                    if (isLavaState(l.getBlock(cx, cy, cz))) return false;
                    int[] p = w.move(cx, cy, cz);
                    if (diskSolid(l, p[0], p[1], p[2], radius)) {
                        bx = cx;
                        by = cy;
                        bz = cz;
                        return true;
                    }
                    cy += stalagmite ? -1 : 1;
                }
                radius /= 2;
            }
            return false;
        }

        void buildBlocks(Ctx ctx, RandomSource rng, Wind w) {
            WorldGenLevel l = ctx.level;
            int drip = BlockStateHelper.getDefault("dripstone_block");
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    float dist = (float) Math.sqrt((float) (dx * dx + dz * dz));
                    if (dist > (float) radius) continue;
                    int h = heightAt(dist);
                    if (h <= 0) continue;
                    if (rng.nextFloat() < 0.2) h = (int) ((float) h * randF(rng, 0.8f, 1.0f));
                    int cx = bx + dx, cy = by, cz = bz + dz;
                    boolean placed = false;
                    int limit = stalagmite ? PlacementModifiers.colHeight(ctx,
                        PlacementModifiers.HM_WORLD_SURFACE, cx, cz) : Integer.MAX_VALUE;
                    for (int i = 0; i < h && cy < limit; i++) {
                        int[] p = w.move(cx, cy, cz);
                        if (emptyOrWaterOrLava(l.getBlock(p[0], p[1], p[2]))) {
                            placed = true;
                            l.setBlock(p[0], p[1], p[2], drip);
                        } else if (placed
                            && inTag("base_stone_overworld", l.getBlock(p[0], p[1], p[2]))) {
                            break;
                        }
                        cy += stalagmite ? 1 : -1;
                    }
                }
            }
        }
    }

    /** 原版 {@code eyn$b}（Wind）：{@code speed} 与 {@code angle} 各消耗一次随机流。 */
    private static final class Wind {
        static final Wind EMPTY = new Wind(0, true, 0.0, 0.0);
        final int originY;
        final boolean none;
        final double vx, vz;

        Wind(int originY, boolean none, double vx, double vz) {
            this.originY = originY;
            this.none = none;
            this.vx = vx;
            this.vz = vz;
        }

        static Wind create(int originY, RandomSource rng, FloatProviders.FloatProvider speedP) {
            float speed = speedP.sample(rng);
            float angle = randF(rng, 0.0f, (float) Math.PI);
            return new Wind(originY, false, Math.cos((double) angle) * speed,
                Math.sin((double) angle) * speed);
        }

        int[] move(int x, int y, int z) {
            if (none) return new int[]{x, y, z};
            int i = originY - y;
            return new int[]{x + (int) Math.floor(vx * i), y, z + (int) Math.floor(vz * i)};
        }
    }

    // ── large_dripstone（原版 LargeDripstoneFeature / eyn）─────────────────
    // ★ WindOffsetter 的构造顺序：先 sample bluntness，再 sample heightScale。
    static boolean largeDripstone(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        if (!emptyOrWater(l.getBlock(x, y, z))) return false;
        int range = cfgInt(cfg, "floor_to_ceiling_search_range", 30);
        Column col = columnSearch(l, x, y, z, range,
            FeatureTypes::emptyOrWater, FeatureTypes::dripstoneBaseOrLava);
        if (col == null || !col.both()) return false;
        if (col.gap() < 4) return false;
        JsonObject cr = (cfg.has("column_radius") && cfg.get("column_radius").isJsonObject())
            ? cfg.getAsJsonObject("column_radius") : null;
        int rMin = cr != null && cr.has("min_inclusive") ? cr.get("min_inclusive").getAsInt() : 3;
        int rMax = cr != null && cr.has("max_inclusive") ? cr.get("max_inclusive").getAsInt() : 19;
        FloatProviders.FloatProvider scale =
            FloatProviders.parse(cfg.get("height_scale"), FeaturePipeline.UNSUPPORTED);
        FloatProviders.FloatProvider stalB =
            FloatProviders.parse(cfg.get("stalactite_bluntness"), FeaturePipeline.UNSUPPORTED);
        FloatProviders.FloatProvider stagB =
            FloatProviders.parse(cfg.get("stalagmite_bluntness"), FeaturePipeline.UNSUPPORTED);
        FloatProviders.FloatProvider windP =
            FloatProviders.parse(cfg.get("wind_speed"), FeaturePipeline.UNSUPPORTED);
        float ratio = cfgF(cfg, "max_column_radius_to_cave_height_ratio", 0.33f);
        int minRadiusForWind = cfgInt(cfg, "min_radius_for_wind", 4);
        double minBluntForWind = cfgF(cfg, "min_bluntness_for_wind", 0.6f);

        int radius = (int) ((float) col.gap() * ratio);
        radius = clampI(radius, rMin, rMax);
        radius = IntProviders.randomBetweenInclusive(rng, rMin, radius);
        WindOffsetter stalactite = new WindOffsetter(x, col.ceiling - 1, z, false, radius,
            stalB.sample(rng), scale.sample(rng));
        WindOffsetter stalagmite = new WindOffsetter(x, col.floor + 1, z, true, radius,
            stagB.sample(rng), scale.sample(rng));
        Wind wind = (stalactite.suitableForWind(minRadiusForWind, minBluntForWind)
            && stalagmite.suitableForWind(minRadiusForWind, minBluntForWind))
            ? Wind.create(y, rng, windP) : Wind.EMPTY;
        boolean ok1 = stalactite.moveUntilSolid(l, wind);
        boolean ok2 = stalagmite.moveUntilSolid(l, wind);
        if (ok1) stalactite.buildBlocks(ctx, rng, wind);
        if (ok2) stalagmite.buildBlocks(ctx, rng, wind);
        return true;
    }

    // ── root_system（原版 RootSystemFeature / eyz）──────────────────────────
    static boolean rootSystem(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        if (!airState(l.getBlock(x, y, z))) return false;
        BlockPredicates.BlockPredicate allowed =
            BlockPredicates.parse(cfg.get("allowed_tree_position"), FeaturePipeline.UNSUPPORTED);
        int vertSpace = cfgInt(cfg, "required_vertical_space_for_tree", 3);
        int vertWater = cfgInt(cfg, "allowed_vertical_water_for_tree", 2);
        int colMax = cfgInt(cfg, "root_column_max_height", 100);
        int rootRadius = cfgInt(cfg, "root_radius", 3);
        int rootAttempts = cfgInt(cfg, "root_placement_attempts", 20);
        int hangRadius = cfgInt(cfg, "hanging_root_radius", 3);
        int hangSpan = cfgInt(cfg, "hanging_roots_vertical_span", 2);
        int hangAttempts = cfgInt(cfg, "hanging_root_placement_attempts", 20);
        StateProviders.StateProvider rootProv =
            wrapProvider(cfg.get("root_state_provider"), "root_state_provider");
        StateProviders.StateProvider hangProv =
            wrapProvider(cfg.get("hanging_root_state_provider"), "hanging_root_state_provider");
        String rootTag = "azalea_root_replaceable";
        if (cfg.has("root_replaceable")) {
            String raw = cfg.get("root_replaceable").getAsString();
            int i = raw.lastIndexOf(':');
            rootTag = i >= 0 ? raw.substring(i + 1) : raw;
        }
        int[] cur = {x, y, z};
        if (tryPlaceTree(cfg, ctx, x, y, z, cur, vertSpace, vertWater, colMax, allowed,
            rootRadius, rootAttempts, rootProv, rootTag)) {
            // 根系柱已在 tryPlaceTree 内部落地
        }
        placeHangingRoots(l, rng, x, y, z, hangRadius, hangSpan, hangAttempts, hangProv);
        return true;
    }

    private static boolean tryPlaceTree(JsonObject cfg, Ctx ctx, int ox, int oy, int oz,
                                        int[] cur, int vertSpace, int vertWater, int colMax,
                                        BlockPredicates.BlockPredicate allowed, int rootRadius,
                                        int rootAttempts, StateProviders.StateProvider rootProv,
                                        String rootTag) {
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        for (int i = 0; i < colMax; i++) {
            cur[1]++;                                        // cursor.move(UP)
            if (!allowed.test(l, cur[0], cur[1], cur[2])) continue;
            if (!verticalSpaceOk(l, cur, vertSpace, vertWater)) continue;
            int below = l.getBlock(cur[0], cur[1] - 1, cur[2]);
            if (isLavaState(below) || !BlockStateHelper.isSolidOpaque(below)) return false;
            if (!FeaturePipeline.executePlacedRef(cfg.get("feature"), ctx,
                cur[0], cur[1], cur[2])) continue;
            placeRootColumn(l, rng, ox, oy, oz, oy + i, rootRadius, rootAttempts, rootProv, rootTag);
            return true;
        }
        return false;
    }

    private static boolean verticalSpaceOk(WorldGenLevel l, int[] cur, int vertSpace,
                                           int vertWater) {
        for (int k = 1; k <= vertSpace; k++) {
            int st = l.getBlock(cur[0], cur[1] + k, cur[2]);
            if (airState(st)) continue;
            if (k + 1 <= vertWater && waterAt(l, cur[0], cur[1] + k, cur[2])) continue;
            return false;
        }
        return true;
    }

    private static void placeRootColumn(WorldGenLevel l, RandomSource rng, int ox, int oy, int oz,
                                        int toY, int radius, int attempts,
                                        StateProviders.StateProvider prov, String tag) {
        for (int y = oy; y < toY; y++) {
            for (int t = 0; t < attempts; t++) {
                int cx = ox + rng.nextInt(radius) - rng.nextInt(radius);
                int cz = oz + rng.nextInt(radius) - rng.nextInt(radius);
                int st = l.getBlock(cx, y, cz);
                if (inTag(tag, st)) l.setBlock(cx, y, cz, prov.get(rng, cx, y, cz));
            }
        }
    }

    private static void placeHangingRoots(WorldGenLevel l, RandomSource rng, int ox, int oy, int oz,
                                          int radius, int span, int attempts,
                                          StateProviders.StateProvider prov) {
        for (int t = 0; t < attempts; t++) {
            int cx = ox + rng.nextInt(radius) - rng.nextInt(radius);
            int cy = oy + rng.nextInt(span) - rng.nextInt(span);
            int cz = oz + rng.nextInt(radius) - rng.nextInt(radius);
            int st = prov.get(rng, cx, cy, cz);              // ★ 无论是否落地都消耗随机流
            if (!airState(l.getBlock(cx, cy, cz))) continue;
            // hanging_roots.canSurvive 与 isFaceSturdy(above, DOWN) 都近似为"上方完整固体"
            if (!BlockStateHelper.isSolidOpaque(l.getBlock(cx, cy + 1, cz))) continue;
            l.setBlock(cx, cy, cz, st);
        }
    }

    // ── sculk_patch（原版 SculkPatchFeature / ezb + SculkSpreader / egv）────
    static boolean sculkPatch(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        if (!sculkCanPlaceAt(l, x, y, z)) return false;
        int chargeCount = cfgInt(cfg, "charge_count", 10);
        int perCharge = cfgInt(cfg, "amount_per_charge", 32);
        int spreadAttempts = cfgInt(cfg, "spread_attempts", 64);
        int rounds = cfgInt(cfg, "spread_rounds", 1) + cfgInt(cfg, "growth_rounds", 0);
        int spreadRounds = cfgInt(cfg, "spread_rounds", 1);
        float catalystChance = cfgF(cfg, "catalyst_chance", 0.5f);
        IntProviders.IntProvider extra =
            IntProviders.parse(cfg.get("extra_rare_growths"), FeaturePipeline.UNSUPPORTED);

        SculkSpreader sp = new SculkSpreader();
        for (int r = 0; r < rounds; r++) {
            for (int j = 0; j < chargeCount; j++) sp.charge(x, y, z, perCharge);
            boolean growth = r < spreadRounds;
            for (int j = 0; j < spreadAttempts; j++) sp.spread(l, x, y, z, growth);
            sp.reset();
        }
        if (rng.nextFloat() <= catalystChance
            && BlockStateHelper.isSolidOpaque(l.getBlock(x, y - 1, z))) {
            l.setBlock(x, y, z, BlockStateHelper.getDefault("sculk_catalyst"));
        }
        int n = extra.sample(rng);
        int shrieker = BlockStateHelper.withProp(
            BlockStateHelper.getDefault("sculk_shrieker"), "can_summon", "true");
        for (int i = 0; i < n; i++) {
            int px = x + rng.nextInt(5) - 2, pz = z + rng.nextInt(5) - 2;
            if (!airState(l.getBlock(px, y, pz))) continue;
            if (!BlockStateHelper.isSolidOpaque(l.getBlock(px, y + 1, pz))) continue;
            l.setBlock(px, y, pz, shrieker);
        }
        return true;
    }

    /** {@code ezb.a(dwp,is)}：幽匿行为方块，或空气/水源且至少一个邻面 canSurvive。 */
    private static boolean sculkCanPlaceAt(WorldGenLevel l, int x, int y, int z) {
        int st = l.getBlock(x, y, z);
        if (isSculkBehaviour(st)) return true;
        if (!(airState(st) || isWaterState(st))) return false;
        // 原版是「六个邻居里任一 canSurvive」，而 BlockBehaviour.canSurvive 默认返回 true ⇒
        // 只要有邻居就成立。这里保守取"邻居非空"作为等价近似。
        for (int[] d : H6) if (l.getBlock(x + d[0], y + d[1], z + d[2]) != 0) return true;
        return false;
    }

    /** 原版 {@code egq} 的实现者：sculk / sculk_vein / sculk_catalyst /
     *  sculk_shrieker / <b>sculk_sensor</b>（运行时反射确认 rQ=sculk_sensor）。 */
    private static boolean isSculkBehaviour(int st) {
        if (st == 0) return false;
        String n = BlockPredicates.name(st);
        return n != null && (n.equals("sculk") || n.equals("sculk_vein")
            || n.equals("sculk_catalyst") || n.equals("sculk_shrieker")
            || n.equals("sculk_sensor"));
    }

    private static long posKey(int x, int y, int z) {
        return ((long) (x & 0xFFFFFF) << 40) | ((long) (y & 0xFFFF) << 24) | (z & 0xFFFFFF);
    }

    /** 原版 {@code BlockPos.asLong}：x 26bit@38、y 12bit@26、z 26bit@0。 */
    private static long blockPosKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (y & 0xFFF) << 26) | (z & 0x3FFFFFF);
    }

    /**
     * 原版 {@code egv}（SculkSpreader）的<b>结构忠实、生长近似</b>等价物。
     *
     * <p>参数取自 {@code egv.b()}（worldGen 档）：{@code worldGen=true}、
     * replaceable={@code #sculk_replaceable_world_gen}、chargeDecayRate=50、
     * noGrowthRadius=1、growthSpawnChance=5、growthDecay=10，游标上限 32。
     *
     * <p>★ 已忠实移植：{@code charge()} 的 1000 分批与 32 上限；{@code spread()} 的
     * 「距离平方 &gt; 1024 丢弃 → update → 电荷 ≤ 0 淘汰 → 同位置去重」；每轮 {@code reset()}。
     *
     * <p>★ 近似部分：{@code MultifaceSpreader}（{@code efa}）的面级扩散与
     * {@code ChargeCursor.findNewPos} 的 18 邻居洗牌未逐字移植（依赖完整的
     * BlockState 面属性模型）。这里按「在光标处尝试铺 sculk_vein，游标不移动」实现，
     * 且<b>不额外消耗随机流</b>—— 避免污染同一区块后续特征的随机序列。
     * 深暗之城的幽匿斑块因此可能与原版有差异，已在 bug.md 记为已知近似。
     */
    private static final class SculkSpreader {
        private static final int MAX = 32;
        private final List<int[]> cursors = new ArrayList<>();   // {x, y, z, charge, decay}

        void charge(int x, int y, int z, int amount) {
            while (amount > 0) {
                int c = Math.min(amount, 1000);
                if (cursors.size() >= MAX) return;
                cursors.add(new int[]{x, y, z, c, 1});
                amount -= c;
            }
        }

        void reset() { cursors.clear(); }

        void spread(WorldGenLevel l, int ox, int oy, int oz, boolean growth) {
            if (cursors.isEmpty()) return;
            List<int[]> keep = new ArrayList<>(cursors.size());
            Set<Long> seen = new HashSet<>();
            for (int[] c : cursors) {
                long dx = c[0] - ox, dy = c[1] - oy, dz = c[2] - oz;
                if (dx * dx + dy * dy + dz * dz > 1024L) continue;
                // 默认行为 egq.w_：facings==null ⇒ 用 sculk_vein 的默认 MultifaceSpreader 铺一格
                if (growth) tryPlaceVein(l, c[0], c[1], c[2]);
                // updateCharge 默认实现：decay>0 ⇒ 电荷不变；decay 归零后电荷归零（游标淘汰）
                if (c[4] > 0) c[4]--;
                else c[3] = 0;
                if (c[3] <= 0) continue;
                long key = posKey(c[0], c[1], c[2]);
                if (seen.add(key)) keep.add(c);
            }
            cursors.clear();
            cursors.addAll(keep);
        }
    }

    /** 近似 {@code egw.a(dwp,eoh,is)}：空气/水 + 至少一个邻面属于 sculk_replaceable_world_gen。 */
    private static boolean tryPlaceVein(WorldGenLevel l, int x, int y, int z) {
        int st = l.getBlock(x, y, z);
        if (!(airState(st) || isWaterState(st))) return false;
        for (int[] d : H6) {
            int n = l.getBlock(x + d[0], y + d[1], z + d[2]);
            if (n == 0) continue;
            if (inTag("sculk_replaceable_world_gen", n)) {
                l.setBlock(x, y, z, BlockStateHelper.getDefault("sculk_vein"));
                return true;
            }
        }
        return false;
    }

    // ══════════════════════════════════════════════════════════════════════
    // #5 第四批（收尾）：end_gateway / fossil
    //   exs = EndGatewayFeature、faa = EndGatewayConfiguration（b()=exit、c()=exact）
    //   eyb = FossilFeature、eyc = FossilConfiguration
    //        （b=fossil_structures、c=overlay_structures、d=fossil_processors、
    //          e=overlay_processors、f=max_empty_corners_allowed）
    //   ★ 方块字段映射直接查 `server.txt` 的 `Blocks -> dzs:` 段（比反射快）：
    //     a=air、I=bedrock、J=water、K=lava、lB=end_gateway、nZ=cave_air
    // ══════════════════════════════════════════════════════════════════════

    /**
     * 原版 {@code exs}（EndGatewayFeature）：3×5×3 的"十字星门框"。
     *
     * <pre>
     *   dx,dz ∈ [-1,1]，dy ∈ [-2,2]（相对 origin）：
     *     中心 (0,0,0)                → end_gateway + BE(ExitPortal / ExactTeleport)
     *     dy == 0                     → 空气
     *     |dy| == 2 且 dx==dz==0      → 基岩
     *     (dx!=0 &amp;&amp; dz!=0) || |dy|==2 → 空气
     *     其余                         → 基岩
     * </pre>
     *
     * <p>★ 不消耗随机流（原版整段没有任何 rng 调用）。
     */
    static boolean endGateway(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        WorldGenLevel l = ctx.level;
        int gateway = BlockStateHelper.getDefault("end_gateway");
        int bedrock = BlockStateHelper.getDefault("bedrock");
        int[] exit = null;
        if (cfg != null && cfg.has("exit") && cfg.get("exit").isJsonArray()) {
            JsonArray a = cfg.getAsJsonArray("exit");
            if (a.size() >= 3) {
                exit = new int[]{a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()};
            }
        }
        boolean exact = cfg != null && cfg.has("exact") && cfg.get("exact").getAsBoolean();
        for (int dy = -2; dy <= 2; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    boolean xZero = dx == 0, yZero = dy == 0, zZero = dz == 0;
                    boolean yTwo = Math.abs(dy) == 2;
                    if (xZero && yZero && zZero) {
                        l.setBlock(x, y, z, gateway);
                        var be =
                            org.cloudburstmc.nbt.NbtMap.builder()
                                .putString("id", "minecraft:end_gateway")
                                .putInt("x", x).putInt("y", y).putInt("z", z)
                                .putByte("ExactTeleport", (byte) (exact ? 1 : 0));
                        if (exit != null) {
                            be.putCompound("ExitPortal", org.cloudburstmc.nbt.NbtMap.builder()
                                .putInt("X", exit[0]).putInt("Y", exit[1]).putInt("Z", exit[2])
                                .build());
                        }
                        l.setBlockEntity(x, y, z, be.build());
                        continue;
                    }
                    int want;
                    if (yZero) want = 0;
                    else if (yTwo && xZero && zZero) want = bedrock;
                    else if ((!xZero && !zZero) || yTwo) want = 0;
                    else want = bedrock;
                    l.setBlock(x + dx, y + dy, z + dz, want);
                }
            }
        }
        return true;
    }

    // ── fossil（原版 FossilFeature / eyb）──────────────────────────────────

    /** processor 丢弃该方块时的哨兵值（不能用 0，0 是 air 的合法 stateId）。 */
    private static final int FOSSIL_DROP = -1;
    private static final List<FossilProc> NO_PROCS = List.of();

    /** fossil 用到的三种 processor：{@code block_rot} / {@code protected_blocks} / {@code rule}。 */
    private interface FossilProc {
        int apply(WorldGenLevel l, int wx, int wy, int wz, int state, RandomSource rng);
    }

    /**
     * 读 {@code json/minecraft/worldgen/processor_list/&lt;id&gt;.json}，只解释 fossil 涉及的三种。
     *
     * <p>★ 顺序敏感：`block_rot` 在 `protected_blocks` **之前**，所以即使方块最终被
     * 保护规则丢弃，`block_rot` 的 `nextFloat()` 也已经消耗掉了。
     */
    private static List<FossilProc> loadFossilProcs(String id) {
        if (id == null) return NO_PROCS;
        String name = id.startsWith("minecraft:") ? id.substring(10) : id;
        java.io.File f = new java.io.File(
            "json/minecraft/worldgen/processor_list/" + name + ".json");
        if (!f.exists()) return NO_PROCS;
        List<FossilProc> out = new ArrayList<>();
        try (java.io.FileReader r = new java.io.FileReader(f)) {
            JsonObject root = com.google.gson.JsonParser.parseReader(r).getAsJsonObject();
            if (!root.has("processors")) return NO_PROCS;
            for (JsonElement el : root.getAsJsonArray("processors")) {
                JsonObject p = el.getAsJsonObject();
                String type = p.has("processor_type") ? p.get("processor_type").getAsString() : "";
                switch (type) {
                    case "minecraft:block_rot" -> {
                        float integrity = cfgF(p, "integrity", 1.0f);
                        out.add((l, wx, wy, wz, st, rng) ->
                            rng.nextFloat() < integrity ? st : FOSSIL_DROP);
                    }
                    case "minecraft:protected_blocks" -> {
                        String tag = p.has("value") ? p.get("value").getAsString() : "";
                        int i = tag.lastIndexOf(':');
                        String shortTag = i >= 0 ? tag.substring(i + 1) : tag;
                        out.add((l, wx, wy, wz, st, rng) ->
                            inTag(shortTag, l.getBlock(wx, wy, wz)) ? FOSSIL_DROP : st);
                    }
                    case "minecraft:rule" -> {
                        if (!p.has("rules")) break;
                        for (JsonElement re : p.getAsJsonArray("rules")) {
                            JsonObject rule = re.getAsJsonObject();
                            String from = null, to = null;
                            if (rule.has("input_predicate")) {
                                JsonObject ip = rule.getAsJsonObject("input_predicate");
                                if (ip.has("block")) {
                                    String b = ip.get("block").getAsString();
                                    from = b.startsWith("minecraft:") ? b.substring(10) : b;
                                }
                            }
                            if (rule.has("output_state")) {
                                JsonObject os = rule.getAsJsonObject("output_state");
                                if (os.has("Name")) {
                                    String b = os.get("Name").getAsString();
                                    to = b.startsWith("minecraft:") ? b.substring(10) : b;
                                }
                            }
                            if (from != null && to != null) {
                                final String f2 = from, t2 = to;
                                out.add((l, wx, wy, wz, st, rng) ->
                                    nameIs(st, f2) ? BlockStateHelper.getDefault(t2) : st);
                            }
                        }
                    }
                    default -> { }
                }
            }
        } catch (Exception e) {
            return NO_PROCS;
        }
        return out;
    }

    /**
     * 原版 {@code eyb}（FossilFeature）：把 {@code fossil/spine_*} 或 {@code fossil/skull_*}
     * 埋在"该区域最低地表 -15 ~ -25 格"处，再叠加一层 overlay（煤/钻石替换）。
     *
     * <p>★ 随机流顺序（`javap -c` 终裁）：{@code Rotation.getRandom(rng)}（1 次 nextInt(4)）
     * → {@code rng.nextInt(fossilStructures.size())} → {@code rng.nextInt(10)}（targetY 抖动）
     * → fossil 的 block_rot 逐方块 nextFloat → overlay 的 block_rot 逐方块 nextFloat。
     *
     * <p>★ {@code getZeroPositionWithTransform} 用的是**未旋转**尺寸（`getSize()`，不是
     * `getSize(rotation)`）；镜像 NONE 时四个分支为：
     * NONE→原点、CW90→+(sizeZ-1,0,0)、CW180→+(sizeX-1,0,sizeZ-1)、CCW90→+(0,0,sizeX-1)。
     */
    static boolean fossil(JsonObject cfg, Ctx ctx, int x, int y, int z) {
        if (cfg == null) return false;
        WorldGenLevel l = ctx.level;
        RandomSource rng = ctx.rng;
        List<String> fossilIds = strIdList(cfg.get("fossil_structures"));
        List<String> overlayIds = strIdList(cfg.get("overlay_structures"));
        if (fossilIds.isEmpty() || overlayIds.isEmpty()) return false;
        int maxEmpty = cfgInt(cfg, "max_empty_corners_allowed", 4);

        Rotation rotation = Rotation.values()[rng.nextInt(4)];
        int idx = rng.nextInt(fossilIds.size());
        StructureTemplateManager mgr = StructureTemplateManager.getInstance();
        StructureTemplate fossilTmpl = mgr.getOrCreate(fossilIds.get(idx));
        StructureTemplate overlayTmpl = mgr.getOrCreate(overlayIds.get(idx));
        if (fossilTmpl == null || overlayTmpl == null) return false;

        int[] size = fossilTmpl.rotatedSize(rotation);
        int px = x - size[0] / 2, pz = z - size[2] / 2;
        int top = y;
        for (int dx = 0; dx < size[0]; dx++) {
            for (int dz = 0; dz < size[2]; dz++) {
                int h = PlacementModifiers.colHeight(ctx,
                    PlacementModifiers.HM_OCEAN_FLOOR, px + dx, pz + dz);
                if (h != Integer.MIN_VALUE) top = Math.min(top, h);
            }
        }
        int targetY = Math.max(top - 15 - rng.nextInt(10), l.getMinY() + 10);
        // ★★ 坐标约定差异（踩过）：原版 `transform(pos, mirror, rotation, pivot)` 是**纯旋转**
        //   （CW180 → (-x, y, -z)），所以它需要 `getZeroPositionWithTransform` 把"左上角"
        //   补偿成"旋转后的零点"。而本项目 `StructureTemplate.transformPosition` 已经把
        //   **尺寸补偿烘焙进变换**（CW180 → (sizeX-1-x, y, sizeZ-1-z)），origin 就应当直接取
        //   左上角 —— 若再套一次 `getZeroPositionWithTransform`，化石会整体偏移
        //   (sizeX-1, sizeZ-1)，实测跑出 `emptyCorners=6 > 4` 直接不生成。
        int[] place = {px, targetY, pz};

        BoundingBox box = fossilTmpl.getBoundingBox(place[0], place[1], place[2], rotation);
        int emptyCorners = countEmptyCorners(l, box);
        if (System.getProperty("charun.featureDebug") != null) {
            System.err.println("[fossil] blocks=" + fossilTmpl.blocks().size()
                + " overlayBlocks=" + overlayTmpl.blocks().size()
                + " rot=" + rotation + " size=" + java.util.Arrays.toString(size)
                + " top=" + top + " targetY=" + targetY
                + " place=" + java.util.Arrays.toString(place)
                + " box=" + box.minX + "," + box.minY + "," + box.minZ
                + ".." + box.maxX + "," + box.maxY + "," + box.maxZ
                + " emptyCorners=" + emptyCorners + " max=" + maxEmpty);
        }
        if (emptyCorners > maxEmpty) return false;

        placeFossil(l, rng, fossilTmpl, place, rotation,
            loadFossilProcs(firstId(cfg.get("fossil_processors"))));
        placeFossil(l, rng, overlayTmpl, place, rotation,
            loadFossilProcs(firstId(cfg.get("overlay_processors"))));
        return true;
    }

    /** {@code eyb.a(dxn, ffg)}：包围盒 8 个角里"空气 / 熔岩 / 水"的个数。 */
    private static int countEmptyCorners(WorldGenLevel l, BoundingBox box) {
        int n = 0;
        for (int yy : new int[]{box.minY, box.maxY}) {
            for (int zz : new int[]{box.minZ, box.maxZ}) {
                for (int xx : new int[]{box.minX, box.maxX}) {
                    int st = l.getBlock(xx, yy, zz);
                    if (airState(st) || isLavaState(st) || isWaterState(st)) n++;
                }
            }
        }
        return n;
    }

    private static void placeFossil(WorldGenLevel l, RandomSource rng, StructureTemplate tmpl,
                                    int[] origin, Rotation rotation, List<FossilProc> procs) {
        int voidState = BlockStateHelper.getDefault("structure_void");
        for (StructureBlockInfo info : tmpl.blocks()) {
            int st = info.blockStateId();
            if (st == voidState) continue;
            int[] p = tmpl.transformPosition(info.x(), info.y(), info.z(), rotation, Mirror.NONE);
            int wx = origin[0] + p[0], wy = origin[1] + p[1], wz = origin[2] + p[2];
            boolean drop = false;
            for (FossilProc pr : procs) {
                st = pr.apply(l, wx, wy, wz, st, rng);
                if (st == FOSSIL_DROP) { drop = true; break; }
            }
            if (!drop) l.setBlock(wx, wy, wz, st);
        }
    }

    private static List<String> strIdList(JsonElement el) {
        List<String> out = new ArrayList<>();
        if (el == null) return out;
        if (el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) {
                if (e.isJsonPrimitive()) out.add(e.getAsString());
            }
        } else if (el.isJsonPrimitive()) {
            out.add(el.getAsString());
        }
        return out;
    }

    private static String firstId(JsonElement el) {
        if (el == null) return null;
        if (el.isJsonPrimitive()) return el.getAsString();
        if (el.isJsonArray() && el.getAsJsonArray().size() > 0) {
            return el.getAsJsonArray().get(0).getAsString();
        }
        return null;
    }
}
