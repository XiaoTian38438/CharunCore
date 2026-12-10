package com.CharunCore.server.worldgen.feature.vanilla;

import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 特征管线胶水层：placed_feature 入口、上下文、configured_feature 引用执行。
 * 与同包 PlacementModifiers / FeatureTypes / StateProviders / BlockPredicates 配套。
 */
public final class FeaturePipeline {

    /** 三元 int 函数（{@code (x,y,z) -> int}）；JDK 的 {@code java.util.function} 没有三元版本。 */
    @FunctionalInterface
    public interface IntTernaryOp {
        int applyAsInt(int x, int y, int z);
    }


    public static final Set<String> UNSUPPORTED = ConcurrentHashMap.newKeySet();

    private FeaturePipeline() {}

    public static void unsupported(String what) {
        UNSUPPORTED.add(what);
    }

    public static java.util.Set<String> unsupportedTypes() {
        return UNSUPPORTED;
    }

    /** 放置执行上下文（public final 字段，便于同包/跨类直接访问）。 */
    public static final class Ctx {
        public final WorldGenLevel level;
        public final RandomSource rng;
        public final int chunkOriginX, chunkOriginZ;
        /** 起点位置（原版 {@code ChunkGenerator} 传给放置链的 section origin）。 */
        public int initialX, initialY, initialZ;
        public final java.util.function.IntBinaryOperator biomeAt;
        /**
         * ★★【#46 续 16】y 感知的群系查询 {@code (x,y,z) -> biomeId}，可为 null。
         *
         * <p>原版 {@code BiomeFilter}（`feg`）走的是
         * {@code PlacementContext.d().z(pos)} → {@code WorldGenLevel.getBiome(BlockPos)}
         * → {@code BiomeManager.getBiome(x,y,z)} —— **含 y**，且 `BiomeFilter` 在
         * `heightmap` 修饰器**之后**求值，所以 y = 该列地表高度。
         *
         * <p>而本项目原来的 `biomeAt` 只有 `(x,z)`（用 `max(topSolidY, SEA_LEVEL)` 预算一次），
         * **丢了 y 维度**。`BiomeManager` 的 fuzzy 抖动 + `MultiNoise` 的 3D 采样都依赖 y，
         * 实测同口径（直接 `getNoiseBiome(quart)`）一致率 **99.83%**，而经 `colBiome` 的
         * fuzzy 口径只有 **95.99%** —— 这 4% 的缺口**全部**来自「y 用错」。
         *
         * <p>非 null 时 `Biome` 修饰器优先用它（见 {@link #biomeIdAt(int, int, int)}）。
         */
        public FeaturePipeline.IntTernaryOp biomeAtXyz;
        /** 最外层被调用的 placed 特征名(无命名空间), 供原版 BiomeFilter 判定; 嵌套引用沿用。 */
        public String topPlaced;
        /** 【诊断】最近一次 `random_patch` 的 origin y（用来量"成功点的 dy 分布"）。 */
        public int patchOriginY;

        public Ctx(WorldGenLevel level, RandomSource rng, int chunkOriginX, int chunkOriginZ,
                   java.util.function.IntBinaryOperator biomeAt) {
            this.level = level;
            this.rng = rng;
            this.chunkOriginX = chunkOriginX;
            this.chunkOriginZ = chunkOriginZ;
            this.biomeAt = biomeAt;
        }

        public int biomeIdAt(int blockX, int blockZ) { return biomeAt.applyAsInt(blockX, blockZ); }

        /** 优先按 (x,y,z) 查（原版语义）；无 y 感知实现时退回 (x,z)。 */
        public int biomeIdAt(int blockX, int blockY, int blockZ) {
            if (biomeAtXyz != null) return biomeAtXyz.applyAsInt(blockX, blockY, blockZ);
            return biomeAt.applyAsInt(blockX, blockZ);
        }

        public int minY() { return level.getMinY(); }
        public int maxY() { return level.getMinY() + level.getHeight() - 1; }
        public int genHeight() { return level.getHeight(); }
        public final java.util.Map<Long, Integer> columnMemo = new java.util.HashMap<>();
        /** 诊断用：记录放置阶段消耗的 RNG draw 数（对齐原版 evp 的 counter）。 */
        public int rngDraws = 0;
        public int rngCounter() { return rngDraws; }
    }

    private static final Map<String, JsonObject> PLACED_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, JsonObject> CONFIGURED_CACHE = new ConcurrentHashMap<>();

    /**
     * 执行一个 placed feature（懒加载 json/minecraft/worldgen/placed_feature/<name>.json）。
     */
    public static boolean place(String placedName, WorldGenLevel level,
                                int chunkOriginX, int chunkOriginZ,
                                RandomSource rng,
                                java.util.function.IntBinaryOperator biomeAt) {
        return place(placedName, level, chunkOriginX, chunkOriginZ, rng, biomeAt, null);
    }

    /**
     * 带 **y 感知群系查询** 的重载（原版 `BiomeFilter` 语义，见
     * {@link Ctx#biomeAtXyz}）。`biomeAtXyz` 为 null 时等价于上一个重载。
     */
    /** 【诊断】`-Dcharun.featureTrace=true` 时统计每个 placed 特征的执行次数与落块数。 */
    public static final boolean FEATURE_TRACE =
            Boolean.parseBoolean(System.getProperty("charun.featureTrace", "false"));
    /** placed 特征名 → 本区块内被 `place()` 调用了几次（原版应为 1）。 */
    public static final java.util.Map<String, Integer> TRACE_EXEC =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** placed 特征名 → 本区块内实际落下的方块数（patch 类只统计最内层成功次数）。 */
    public static final java.util.Map<String, Integer> TRACE_BLOCKS =
            new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * 【诊断】placed 特征名 → `random_patch` 的**尝试次数**（`tries`）。
     *
     * <p>与 {@link #TRACE_BLOCKS} 一起才能算出「每次尝试的成功率」：
     * 只看落块数无法区分"tries 读错了"和"候选点被拒得太多"。
     */
    public static final java.util.Map<String, Integer> TRACE_TRIES =
            new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * 【诊断】`simple_block` 的分阶段计数（只在 `-Dcharun.featureTrace=true` 时累加）：
     * {@code [0]=进入, [1]=state 为 0, [2]=canEnter 失败, [3]=无支撑, [4]=双高上方被占, [5]=成功}。
     */
    public static final long[] SB_STATS = new long[8];

    /**
     * 【诊断】逐修饰器漏斗：`placedName#opIndex:OpClass` → **进入该修饰器的位置数**。
     *
     * <p>`placeStep` 是"一个位置 → 一个修饰器"的深度优先递归，所以相邻两个下标的值之比
     * 就是该修饰器的通过率。用来回答"`count:125` 的 250 次尝试在哪一步被放行"。
     * 只在 `-Dcharun.featureTrace=true` 时累计，且**不清空**（跨区块累加）。
     */
    public static final java.util.Map<String, Long> OP_CALLS =
        new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * ★★★【#145】嵌套深度。`OP_CALLS` 用 `ctx.topPlaced` 作键，而**嵌套特征会改写它** ——
     * `vegetation_patch` / `random_patch` / `random_selector` 调 `executePlacedRef` 时
     * 会把 `topPlaced` 换成内层特征名，`i` 又从 0 开始 ⇒ 同名条目里混进了**不同层**的数据，
     * 漏斗看起来自相矛盾（实测 `patch_grass_forest` 同时出现 `#1:InSquare 122` 和
     * `#1:<feature> 917`，后者其实是嵌套的 `simple_block`）。
     * 修法：只在**顶层**（深度 0）记账。
     */
    private static final ThreadLocal<int[]> NEST_DEPTH =
        ThreadLocal.withInitial(() -> new int[1]);

    /**
     * 【诊断/用例】被**真正执行**过的 placed 特征名集合（无开关，恒开；名字数量有界）。
     *
     * <p>用途：验证"没被邻域群系登记的特征根本不跑"（#136）。`TRACE_EXEC` 依赖
     * `-Dcharun.featureTrace`，而它是 `static final`、在类初始化时就定了，用例里改不了。
     */
    public static final java.util.Set<String> EXEC_SEEN =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 【诊断】`multiface_growth` 按阶段计数：
     * {@code [0]=origin 命中, [1]=搜索命中, [2]=成功后的额外扩散, [3]=总调用}.
     */
    public static final long[] MF_STATS = new long[4];

    /** 【诊断】placed 特征名 → `patch()` 被调用的次数（`TRACE_TRIES / TRACE_PATCH_CALLS` = 平均 tries）。 */
    public static final java.util.Map<String, Integer> TRACE_PATCH_CALLS =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static boolean place(String placedName, WorldGenLevel level,
                                int chunkOriginX, int chunkOriginZ,
                                RandomSource rng,
                                java.util.function.IntBinaryOperator biomeAt,
                                FeaturePipeline.IntTernaryOp biomeAtXyz) {
        String n = placedName.startsWith("minecraft:") ? placedName.substring(10) : placedName;
        Ctx ctx = new Ctx(level, rng, chunkOriginX, chunkOriginZ, biomeAt);
        ctx.biomeAtXyz = biomeAtXyz;
        // 原版 PlacementContext.topFeature 只在最外层 placeInChunk 设置, 嵌套引用沿用同一个
        // topFeature(BiomeFilter 判断的是「该群系是否登记了这个被顶层调用的 placed 特征」)。
        ctx.topPlaced = n;
        EXEC_SEEN.add(n);
        if (FEATURE_TRACE) TRACE_EXEC.merge(n, 1, Integer::sum);
        ctx.initialX = chunkOriginX;
        ctx.initialY = level.getMinY();
        ctx.initialZ = chunkOriginZ;
        return placePlaced(n, ctx);
    }

    /**
     * G8 ({@code FeaturePoolElement})：在指定方块坐标 {@code (x, y, z)} 直接执行 {@code placed_feature}。
     */
    public static boolean placeAt(String placedName, WorldGenLevel level,
                                  int x, int y, int z, RandomSource rng) {
        String n = placedName.startsWith("minecraft:") ? placedName.substring(10) : placedName;
        int chunkOriginX = (x >> 4) << 4;
        int chunkOriginZ = (z >> 4) << 4;
        Ctx ctx = new Ctx(level, rng, chunkOriginX, chunkOriginZ, (bx, bz) -> 0);
        ctx.topPlaced = n;
        EXEC_SEEN.add(n);
        if (FEATURE_TRACE) TRACE_EXEC.merge(n, 1, Integer::sum);
        ctx.initialX = x;
        ctx.initialY = y;
        ctx.initialZ = z;
        return placePlaced(n, ctx, x, y, z);
    }

    static boolean placePlaced(String name, Ctx ctx) {
        return placePlaced(name, ctx, ctx.chunkOriginX, ctx.level.getMinY(), ctx.chunkOriginZ);
    }

    /**
     * ★★★【忠实移植】原版 {@code PlacedFeature.place(level, gen, rng, pos)}（{@code fes.a}）：
     * <pre>
     * Stream&lt;BlockPos&gt; s = Stream.of(pos);              // ★ 从**传入的 pos** 开始
     * for (PlacementModifier m : this.placement) s = s.flatMap(p -&gt; m.getPositions(...p));
     * </pre>
     * ⇒ 被 {@code random_selector} / {@code random_patch} 内部引用时，起始点就是**触发位置**，
     * 而**不是**区块原点。旧实现固定用 {@code chunkOrigin}，等于把 `*_checked` 的
     * `block_predicate_filter` 检查点搬到了区块角落（见下方 {@code executePlacedRef} 的说明）。
     */
    static boolean placePlaced(String name, Ctx ctx, int x, int y, int z) {
        JsonObject root = placedJson(name);
        if (root == null) {
            unsupported("missing_placed." + name);
            return false;
        }
        JsonElement featureEl = root.get("feature");
        JsonArray placement = root.has("placement") ? root.getAsJsonArray("placement") : new com.google.gson.JsonArray();
        List<PlacementModifiers.Op> ops = PlacementModifiers.compile(placement, UNSUPPORTED);
        if (name.equals(System.getProperty("charun.opTrace", ""))) {
            StringBuilder sb = new StringBuilder("[opTrace] " + name + " ops=" + ops.size() + " :");
            for (PlacementModifiers.Op o : ops) sb.append(' ').append(o.getClass().getSimpleName());
            System.out.println(sb);
        }
        return placeStep(ops, 0, new int[]{x, y, z}, ctx, featureEl);
    }
    /**
     * 原版 PlacedFeature 用 flatMap 串起放置修饰器, 是「深度优先、逐个位置」的惰性流:
     * 一个候选位置的全部修饰器 RNG 立刻接上该位置的特征 RNG, 然后才取下个候选。
     * 先把所有位置整体展开再放置会让 count=20 之类的特征 RNG 流完全错位(特征位置全不同)。
     */
    private static boolean placeStep(List<PlacementModifiers.Op> ops, int i, int[] pos,
                                     Ctx ctx, JsonElement featureEl) {
        if (i == ops.size()) {
            if (FEATURE_TRACE && ctx.topPlaced != null && NEST_DEPTH.get()[0] == 0) {
                OP_CALLS.merge(ctx.topPlaced + "#" + i + ":<feature>", 1L, Long::sum);
            }
            return executeConfigured(featureEl, ctx, pos[0], pos[1], pos[2]);
        }
        if (FEATURE_TRACE && ctx.topPlaced != null && NEST_DEPTH.get()[0] == 0) {
            OP_CALLS.merge(ctx.topPlaced + "#" + i + ":"
                + ops.get(i).getClass().getSimpleName(), 1L, Long::sum);
        }
        List<int[]> out = ops.get(i).apply(java.util.Collections.singletonList(pos), ctx);
        if (System.getProperty("charun.jsonDebug") != null
                && (ctx.topPlaced.startsWith("trees_")
                    || ctx.topPlaced.equals(System.getProperty("charun.opTrace", "")))) {
            System.out.println("[op " + i + "] " + ops.get(i).getClass().getSimpleName()
                + " in0=" + ctx.initialX + "," + ctx.initialY + "," + ctx.initialZ
                + (out.isEmpty() ? "" : " first=" + out.get(0)[0] + "," + out.get(0)[1] + "," + out.get(0)[2]));
        }
        boolean any = false;
        for (int[] p : out) {
            if (placeStep(ops, i + 1, p, ctx, featureEl)) any = true;
        }
        return any;
    }

    /** 执行 configured 引用（内联对象或字符串名）。返回是否放置了方块。 */
    @SuppressWarnings("unused")
    static boolean executeConfigured(JsonElement featureEl, Ctx ctx, int x, int y, int z) {
        if (featureEl == null || featureEl.isJsonNull()) return false;
        if (featureEl.isJsonPrimitive()) {
            String name = strip(featureEl.getAsString());
            JsonObject cfgFile = configuredJson(name);
            if (cfgFile == null) {
                unsupported("missing_configured." + name);
                return false;
            }
            return execConfiguredObj(cfgFile, ctx, x, y, z);
        }
        return execConfiguredObj(featureEl.getAsJsonObject(), ctx, x, y, z);
    }

    static boolean execConfiguredObj(JsonObject obj, Ctx ctx, int x, int y, int z) {
        String type = strip(obj.has("type") ? obj.get("type").getAsString() : "");
        JsonObject cfg = obj.has("config") ? obj.getAsJsonObject("config") : new JsonObject();
        return FeatureTypes.place(type, cfg, ctx, x, y, z);
    }

    /** FeatureTypes 回调：执行 placed 引用（random_patch 等内部也可能引用 placed）。 */
    public static boolean executePlacedRef(JsonElement el, Ctx ctx, int x, int y, int z) {
        if (el == null || el.isJsonNull()) return false;
        int[] depth = NEST_DEPTH.get();
        depth[0]++;
        try {
            return executePlacedRef0(el, ctx, x, y, z);
        } finally {
            depth[0]--;
        }
    }

    private static boolean executePlacedRef0(JsonElement el, Ctx ctx, int x, int y, int z) {
        // 内联 configured 对象（random_patch 的 feature 字段）
        if (el.isJsonObject() && el.getAsJsonObject().has("type")) {
            return execConfiguredObj(el.getAsJsonObject(), ctx, x, y, z);
        }
        if (el.isJsonObject() && el.getAsJsonObject().has("feature")) {
            JsonObject pf = el.getAsJsonObject();
            JsonElement feat = pf.get("feature");
            // ★★★【2026-10-24 修复】`random_patch` / `random_selector` / `random_boolean_selector`
            //   的 `feature` 字段类型是 **PlacedFeature**（`fes.b`），即
            //   `{ "feature": <configured>, "placement": [ ... ] }`。
            //   旧实现直接跳到 `executeConfigured`，把内层 `placement` **整个丢掉**。
            //   后果（实测）：原版 33 个 configured_feature 的内联 placement 全是
            //   `block_predicate_filter`（flower_* / patch_grass / patch_cactus /
            //   patch_sugar_cane / patch_berry_bush …），跳过它 ⇒
            //     · 甘蔗被放到雪路/空气上 —— `#21` 扫描 jsonVeg=true 时 **20 株悬空**，
            //       默认路径 0 株（阈值 <30 ⇒ 39 FAIL）；
            //     · 花草落进不能存活的群系（`dandelion`/`poppy` 出现在真值 0 的群系）；
            //     · `large_fern` 201.5% 等植被过量。
            //   注意：这 33 个全是**纯过滤器**（不消耗 RNG、不改位置），
            //   所以修好不会扰动随机流，只会滤掉不合格的候选点。
            if (pf.has("placement")) {
                JsonArray placement = pf.getAsJsonArray("placement");
                if (placement != null && placement.size() > 0) {
                    List<PlacementModifiers.Op> ops = PlacementModifiers.compile(placement, UNSUPPORTED);
                    return placeStep(ops, 0, new int[]{x, y, z}, ctx, feat);
                }
            }
            return executeConfigured(feat, ctx, x, y, z);
        }
        if (el.isJsonPrimitive()) {
            String name = strip(el.getAsString());
            // ★★★【忠实移植·顺序修正】原版 `random_selector`（`eyw`）的 `features[].feature` /
            //   `default` 字段类型是 **`fes.b` = PlacedFeature 的 Codec**（`ezr.b` 是
            //   `Holder<PlacedFeature>`）—— 引用的是 **placed_feature**，不是 configured_feature。
            //   `random_patch` 等同理（其 feature 字段也是 placed 或 configured，见调用方）。
            //   ★ 项目 `*_checked` 系列在 `configured_feature/` 与 `placed_feature/` **同名共存**
            //     （`{spruce,pine,...}_checked.json`），旧实现**先查 configured** ⇒ 命中第一个分支、
            //     **`block_predicate_filter`(would_survive) 被完全跳过** —— 这正是「树被接受过多」
            //     的直接根因。必须先查 **placed**。
            JsonObject placedFile = placedJson(name);
            if (placedFile != null) return placePlaced(name, ctx, x, y, z);
            JsonObject cfgFile = configuredJson(name);
            if (cfgFile != null) return execConfiguredObj(cfgFile, ctx, x, y, z);
            unsupported("missing_feature." + name);
            return false;
        }
        return false;
    }

    /** 树分发（FeatureTypes 调用）；cfg 为 tree 的 config 对象。 */
    public static boolean dispatchTree(String type, JsonObject cfg, Ctx ctx, int x, int y, int z) {
        return TreeFeatureVanilla.place(cfg, ctx.level, x, y, z, ctx.rng);
    }

    static JsonObject placedJson(String name) {
        return PLACED_CACHE.computeIfAbsent(name, n -> read("json/minecraft/worldgen/placed_feature/" + n + ".json"));
    }

    static JsonObject configuredJson(String name) {
        return CONFIGURED_CACHE.computeIfAbsent(name, n -> read("json/minecraft/worldgen/configured_feature/" + n + ".json"));
    }

    private static JsonObject read(String path) {
        try (FileInputStream fis = new FileInputStream(path);
             InputStreamReader r = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(r).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    static String strip(String s) {
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }
}
