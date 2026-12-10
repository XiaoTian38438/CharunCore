package com.CharunCore.server.worldgen;

import java.util.ArrayList;
import java.util.List;

import com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;

/**
 * 原版 ChunkGenerator.applyBiomeDecoration 装饰循环移植：
 * decorationSeed = setDecorationSeed(levelSeed, chunkOriginX, chunkOriginZ)，
 * 每 step 内以「全局特征索引」（{@code FeatureSorter.StepFeatureData.indexMapping}）调用
 * {@code setFeatureSeed(deco, idx, step)}。
 *
 * <p>★ 该索引<b>不是</b>「注册表 id」也<b>不是</b>「按群系 id 升序首次出现」：
 * 原版 {@code ChunkGenerator.&lt;init&gt;} 会用
 * {@code FeatureSorter.buildFeaturesPerStep}（混淆 {@code dxy.a}）把所有群系的
 * 「step → 特征列表」拍平后做 <b>拓扑排序</b>（约束 = 同群系同 step 内的先后顺序），
 * 再按 step 分组；组内序号即 {@code setFeatureSeed} 的 second 参数。
 *
 * <p>★★ <b>关键：这个索引是「维度相关」的。</b>原版 {@code eqg} 构造里是
 * <pre>
 *   private static List a(dxs src, Function fn):
 *       List.copyOf(src.c())      // c() = biomeSource.possibleBiomes()  ← 维度相关
 *       dxy.a(list, fn, true)     // FeatureSorter.buildFeaturesPerStep
 * </pre>
 * 主世界 54 个群系、下界 5 个、末地 5 个。把三维度混在一起会让 step 内下标漂移：
 * 实测 {@code amethyst_geode} 由正确的 <b>2</b> 变成 <b>3</b>（曾据此写死 3，晶洞整体错位）。
 *
 * <p>本项目在 {@link BiomeFeatureLists} 里逐字转录了原版 1.21.11 的
 * 「群系 → 有序 step 列表」，并用 {@link #computeVanillaOrder} 复刻同一算法。
 * 主世界 step 2 的有序列表实测为
 * <pre>iceberg_packed, iceberg_blue, amethyst_geode, forest_rock, large_dripstone</pre>
 * ⇒ {@code amethyst_geode} 的 idx = <b>2</b>。
 */
public final class FeatureDecoration {

    /** 【诊断】`decorateStep` 被调用的总次数（同一区块重复装饰 = 冗余 + RNG 流错位）。 */
    public static final java.util.concurrent.atomic.AtomicLong DECORATE_CALLS =
            new java.util.concurrent.atomic.AtomicLong();
    /** 【诊断】被装饰过的 `chunkX,chunkZ,step` 集合。 */
    public static final java.util.Set<String> DECORATE_KEYS =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 【诊断】同一 (chunk, step) 被重复装饰的次数。 */
    public static final java.util.concurrent.atomic.AtomicInteger DECORATE_DUP =
            new java.util.concurrent.atomic.AtomicInteger();

    private static final int STEPS = BiomeFeatureLists.STEP_COUNT;
    /** 每维度一份：OVERWORLD / THE_NETHER / THE_END。 */
    private static final java.util.EnumMap<com.CharunCore.server.world.DimensionType, List<String>[]>
        GLOBAL = new java.util.EnumMap<>(com.CharunCore.server.world.DimensionType.class);

    private FeatureDecoration() {}

    /**
     * 复刻原版 {@code FeatureSorter.buildFeaturesPerStep}（{@code dxy.a}），
     * <b>限定到某一个维度</b>（= 只喂 {@code biomeSource.possibleBiomes()}）。
     *
     * <p>伪码（与 {@code tmp-truth/tools/allsrc/dxy.java} 逐行对应）：
     * <pre>
     *   featureIndex = 新表；counter = 0
     *   cmp = (step, featureIndex) 字典序
     *   for biome in 该维度的群系:
     *       nodes = []
     *       for step, feat in biome.features:
     *           nodes += Node(featureIndex.computeIfAbsent(feat, -&gt; counter++), step, feat)
     *       for i in 0..nodes.size-2: edges[nodes[i]] += nodes[i+1]   // 同群系步内链
     *   // DFS 后序 + 反转 = 拓扑序
     *   order = reverse(postorder(edges))
     *   for step in 0..maxStep-1:
     *       out[step] = order.filter(n.step == step).map(n.feat)
     * </pre>
     *
     * <p>注：结果<b>不依赖</b>群系迭代顺序（只要不出现环）：DFS 反转后序是同一条
     * 拓扑序，唯一的自由度只在「同一拓扑层内」的相对顺序；实测把群系列表
     * 随机打乱 20000 次，step 列表逐项不变。真正决定结果的是<b>群系集合</b>。
     */
    @SuppressWarnings("unchecked")
    private static List<String>[] global(com.CharunCore.server.world.DimensionType dim) {
        List<String>[] g = GLOBAL.get(dim);
        if (g == null) {
            synchronized (FeatureDecoration.class) {
                g = GLOBAL.get(dim);
                if (g == null) {
                    g = computeVanillaOrder(dim);
                    GLOBAL.put(dim, g);
                }
            }
        }
        return g;
    }

    private record Node(int fi, int step, String feat) {}

    static List<String>[] computeVanillaOrder(com.CharunCore.server.world.DimensionType dim) {
        java.util.LinkedHashMap<String, Integer> featureIndex = new java.util.LinkedHashMap<>();
        int[] counter = {0};
        java.util.TreeMap<Node, java.util.TreeSet<Node>> edges = new java.util.TreeMap<>(
            java.util.Comparator.comparingInt(Node::step).thenComparingInt(Node::fi));
        int maxStep = 0;

        // ★ 群系迭代集 = 该维度的 possibleBiomes()（不是全部已登记群系！）。
        for (int b : BiomeFeatureLists.registeredBiomeIds(dim)) {
            if (!BiomeFeatureLists.listsAnyFeature(b)) continue;
            java.util.List<Node> nodes = new java.util.ArrayList<>();
            for (int s = 0; s < STEPS; s++) {
                java.util.List<String> feats = BiomeFeatureLists.featuresForStep(b, s);
                maxStep = Math.max(maxStep, s + 1);
                for (String f : feats) {
                    Integer fi = featureIndex.get(f);
                    if (fi == null) { fi = counter[0]++; featureIndex.put(f, fi); }
                    nodes.add(new Node(fi, s, f));
                }
            }
            for (int i = 0; i < nodes.size(); i++) {
                java.util.TreeSet<Node> set = edges.computeIfAbsent(nodes.get(i),
                    k -> new java.util.TreeSet<>(
                        java.util.Comparator.comparingInt(Node::step).thenComparingInt(Node::fi)));
                if (i < nodes.size() - 1) set.add(nodes.get(i + 1));
            }
        }

        // DFS 后序 + 反转
        java.util.Set<Node> visited = new java.util.HashSet<>();
        java.util.Set<Node> inProgress = new java.util.HashSet<>();
        java.util.List<Node> post = new java.util.ArrayList<>();
        for (Node v : edges.keySet()) {
            if (!visited.contains(v)) dfs(v, edges, visited, inProgress, post);
        }
        java.util.Collections.reverse(post);

        List<String>[] arr = new List[maxStep];
        for (int s = 0; s < maxStep; s++) {
            java.util.List<String> lst = new ArrayList<>();
            for (Node n : post) if (n.step == s) lst.add(n.feat);
            arr[s] = lst;
        }
        return arr;
    }

    private static void dfs(Node v, java.util.TreeMap<Node, java.util.TreeSet<Node>> edges,
                            java.util.Set<Node> visited, java.util.Set<Node> inProgress,
                            java.util.List<Node> post) {
        visited.add(v);
        inProgress.add(v);
        java.util.TreeSet<Node> out = edges.get(v);
        if (out != null) {
            for (Node w : out) {
                if (inProgress.contains(w)) continue; // 环：原版抛异常，这里保守跳过
                if (!visited.contains(w)) dfs(w, edges, visited, inProgress, post);
            }
        }
        inProgress.remove(v);
        post.add(v);
    }

    /** 主世界装饰入口（默认维度 = OVERWORLD）。 */
    public static void decorate(WorldGenLevel level, int chunkX, int chunkZ, long levelSeed,
                                java.util.function.IntBinaryOperator biomeAt) {
        decorate(level, chunkX, chunkZ, levelSeed, biomeAt,
            com.CharunCore.server.world.DimensionType.OVERWORLD);
    }

    /**
     * 装饰入口（指定维度）。维度决定喂给 FeatureSorter 的群系集合，
     * 进而决定每个 step 内特征的下标 —— 见类注释。
     */
    public static void decorate(WorldGenLevel level, int chunkX, int chunkZ, long levelSeed,
                                java.util.function.IntBinaryOperator biomeAt,
                                com.CharunCore.server.world.DimensionType dim) {
        com.CharunCore.server.world.gen.WorldgenRandom wr =
            new com.CharunCore.server.world.gen.WorldgenRandom(
                new com.CharunCore.server.world.gen.XoroshiroRandomSource(0L));
        long decoSeed = wr.setDecorationSeed(levelSeed, chunkX * 16, chunkZ * 16);
        List<String>[] g = global(dim);
        int n2 = Math.max(11, g.length);
        for (int step = 0; step < n2; step++) {
            if (step >= g.length) continue;
            List<String> stepList = g[step];
            for (int idx = 0; idx < stepList.size(); idx++) {
                String placedName = stepList.get(idx);
                wr.setFeatureSeed(decoSeed, idx, step);
                try {
                    FeaturePipeline.place(placedName, level, chunkX << 4, chunkZ << 4, wr, biomeAt);
                } catch (Throwable t) {
                    FeaturePipeline.unsupported("crash." + placedName + ":" + t.getClass().getSimpleName());
                }
            }
        }
    }

    /**
     * 某个 placed 特征在**全局 FeatureSorter 序**下的、指定 step 的索引
     * （= 原版 {@code setFeatureSeed} 的 second 参数）。
     *
     * <p>★ 该值与「哪个区块、哪个群系」<b>无关</b>：原版
     * {@code FeatureSorter.StepFeatureData.indexMapping} 是由**全部群系**的
     * “step → 特征列表”拍平后做拓扑排序得到的，区块运行时只是用
     * {@code IntArraySet} 把「该区块涉及群系」拥有的特征筛出来，
     * 再按这个<b>全局下标</b>调用 {@code setFeatureSeed}。
     *
     * <p>因此 {@link #inChunkIndex} 这种「按区块群系集重排」是<b>错的</b>，
     * 已弃用（保留仅供 A/B 对照）。
     *
     * @param biomeAt 忽略（保留签名兼容）
     * @return 全局索引；未登记返回 -1
     */
    public static int inChunkIndex(String placedName, int step,
                                   int chunkOriginX, int chunkOriginZ,
                                   java.util.function.IntBinaryOperator biomeAt) {
        return globalIndex(placedName, step);
    }

    /** 某 placed 特征在指定 step 的「全局特征索引」（= setFeatureSeed 的 second 参数）。
     *  找不到返回 -1。供旧快管线单独驱动某个 placed 特征时对齐 RNG 用。
     *  <p>★ 该索引<b>维度相关</b>，默认按主世界（OVERWORLD）算。 */
    public static int globalIndex(String placedName, int step) {
        return globalIndex(placedName, step, com.CharunCore.server.world.DimensionType.OVERWORLD);
    }

    /** 维度相关的「全局特征索引」。 */
    public static int globalIndex(String placedName, int step,
                                  com.CharunCore.server.world.DimensionType dim) {
        List<String>[] g = global(dim);
        if (step < 0 || step >= g.length || g[step] == null) return -1;
        return g[step].indexOf(placedName);
    }

    /** 测试用：返回某维度的「step → 有序特征名」快照（与 computeVanillaOrder 同源）。 */
    public static List<String>[] dumpOrderCopy(com.CharunCore.server.world.DimensionType dim) {
        return global(dim);
    }

    /** 诊断：打印某维度每个 step 的有序特征列表。 */
    public static void dumpOrder(com.CharunCore.server.world.DimensionType dim,
                                 java.io.PrintStream out) {
        List<String>[] g = global(dim);
        out.println("[FeatureDecoration] dim=" + dim + " steps=" + g.length);
        for (int s = 0; s < g.length; s++) {
            out.println("  step " + s + " (" + g[s].size() + "): " + g[s]);
        }
    }

    /**
     * 【#136】收集本区块 **3×3 邻域所有 section 里出现过的群系**。
     *
     * <p>原版 `eqg` 的 lambda `a(dxn level, Set set, dvu chunkPos)`：
     * <pre>
     *   ChunkAccess chunk = level.a(cp.h, cp.i);            // getChunk(cp.x, cp.z)
     *   for (LevelChunkSection sec : chunk.d()) {           // getSections()
     *       sec.i().a(set::add);                            // getBiomes().getAll(set::add)
     *   }
     * </pre>
     * ⇒ **不是点采样**，而是把 9 个邻区块**所有 section 的调色板里出现过的每个群系**都收进来。
     * ★ 曾误用"minY 角落点采样"：地表群系（taiga/forest）在 y=-64 根本不存在
     *   ⇒ `spruce_log` 102.7%→81.4%、`tall_grass` 归 0。**必须枚举 section 调色板**。
     */
    private static java.util.Set<Integer> collectNearBiomes(
            com.CharunCore.server.worldgen.WorldGenLevel level, int chunkX, int chunkZ) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                com.CharunCore.server.world.chunk.Chunk c;
                try {
                    c = level.getChunkByCoord(chunkX + dx, chunkZ + dz);
                } catch (RuntimeException e) {
                    continue;   // 窗口外（边界区块）⇒ 原版此时也读不到，跳过
                }
                com.CharunCore.server.world.chunk.Chunk.Section[] secs = c.getSections();
                int n = Math.min(c.getSectionCount(), secs.length);
                for (int i = 0; i < n; i++) {
                    com.CharunCore.server.world.chunk.Chunk.Section sec = secs[i];
                    if (sec == null) continue;
                    int[] b = sec.getBiomes();
                    boolean any = false;
                    for (int v : b) if (v != 0) { any = true; break; }
                    if (!any) continue;             // 未写入的 section（全 0）⇒ 跳过，避免误收 id 0
                    for (int v : b) out.add(v);
                }
            }
        }
        return out;
    }

    /** 【#136 红测】`-Dcharun.globalFeatures=true`：恢复"每个区块都跑全部群系的所有特征"。 */
    public static final boolean GLOBAL_FEATURES =
        Boolean.parseBoolean(System.getProperty("charun.globalFeatures", "false"));

    /**
     * 只跑指定 step 的 JSON 特征（把某一层单独接到 JSON 管线做 A/B 对照）。
     *
     * <p>decoSeed 与 {@code setFeatureSeed(decoSeed, idx, step)} 与
     * {@link #decorate} 完全一致 ⇒ 该 step 的 RNG 与「整条管线一起跑」时相同，
     * 只取决于「该 step 的有序特征列表」是否与原版一致。
     */
    public static void decorateStep(com.CharunCore.server.worldgen.WorldGenLevel level,
                                    int chunkX, int chunkZ, long levelSeed,
                                    java.util.function.IntBinaryOperator biomeAt,
                                    com.CharunCore.server.world.DimensionType dim, int step) {
        decorateStep(level, chunkX, chunkZ, levelSeed, biomeAt, null, dim, step);
    }

    /**
     * 带 **y 感知群系查询** 的重载 —— 原版 `BiomeFilter`（`feg`）用的是
     * `WorldGenLevel.getBiome(BlockPos)`（**含 y**），而 `BiomeFilter` 又排在
     * `heightmap` 之后 ⇒ y = 该列地表高度。见 `FeaturePipeline.Ctx#biomeAtXyz`。
     */
    public static void decorateStep(com.CharunCore.server.worldgen.WorldGenLevel level,
                                    int chunkX, int chunkZ, long levelSeed,
                                    java.util.function.IntBinaryOperator biomeAt,
                                    FeaturePipeline.IntTernaryOp biomeAtXyz,
                                    com.CharunCore.server.world.DimensionType dim, int step) {
        DECORATE_CALLS.incrementAndGet();
        // ★ 重复装饰检测：同一 (chunk, step) 被装饰两次 ⇒ `DECORATE_KEYS.add` 返回 false。
        //   这会让特征跑两遍（第一遍落块、第二遍全被占用谓词拒掉），并让任何"累计型"计数器翻倍。
        if (!DECORATE_KEYS.add(chunkX + "," + chunkZ + "," + step)) DECORATE_DUP.incrementAndGet();
        com.CharunCore.server.world.gen.WorldgenRandom wr =
            new com.CharunCore.server.world.gen.WorldgenRandom(
                new com.CharunCore.server.world.gen.XoroshiroRandomSource(0L));
        long decoSeed = wr.setDecorationSeed(levelSeed, chunkX * 16, chunkZ * 16);
        List<String>[] g = global(dim);
        if (step < 0 || step >= g.length || g[step] == null) return;
        List<String> stepList = g[step];
        boolean dbg = System.getProperty("charun.jsonDebug") != null;
        if (FeaturePipeline.FEATURE_TRACE) {
            FeaturePipeline.TRACE_EXEC.clear();
            FeaturePipeline.TRACE_BLOCKS.clear();
            // ★★★ 这两个也必须清 —— 否则探针每区块读到的都是"累计值"，
            //   累加 36 次等于把总量三角放大（`tries` 实测被放大到 12.8 倍）。
            FeaturePipeline.TRACE_TRIES.clear();
            FeaturePipeline.TRACE_PATCH_CALLS.clear();
            java.util.Arrays.fill(FeaturePipeline.SB_STATS, 0L);
        }
        // ★★★【#136】原版只跑「本区块 3×3 邻域涉及群系」登记过的 placed 特征。
        //   取证：`eqg.a(dxn, eqf, dxk)`（ChunkGenerator.applyBiomeDecoration）两条分支 ——
        //     Branch A（`structureManager.a()` 为真）：跑该 step 的**全部**特征；
        //     Branch B（正常路径，字节码 399~713）：
        //       ① `ChunkPos.rangeClosed(chunkPos, 1)` 收集 3×3 邻域的 **Biome 集合**；
        //       ② 每个 biome 取 `BiomeGenerationSettings.features[step]`，经
        //          `FeatureSorter.StepFeatureData.indexMapping` 映射成**全局下标**塞进 `IntArraySet`；
        //       ③ `Arrays.sort` 后**按下标升序**逐个 `setFeatureSeed(seed, index, step)` + place。
        //   ⇒ 没被邻域群系登记的特征**根本不跑**（连 RNG 都不抽）。
        //   旧实现跑「全部群系的所有特征」，靠末尾 `biome` 修饰器逐个拒绝 ⇒ 3D 群系
        //   （lush_caves / dripstone_caves / deep_dark）的特征在「本区块邻域根本没有该群系」时也跑，
        //   只要某个候选位置的 3D 群系恰好命中就被接受 ⇒ 片数偏多
        //   （实测 `vegetation_patch` 17 次 vs 真值约 4~5、`moss_block` 182%）。
        //   红测 `-Dcharun.globalFeatures=true` 恢复"跑全部"。
        java.util.Set<String> wanted = null;
        if (!GLOBAL_FEATURES && biomeAtXyz != null) {
            java.util.Set<Integer> nearBiomes = collectNearBiomes(level, chunkX, chunkZ);
            wanted = new java.util.HashSet<>();
            for (int bid : nearBiomes) {
                java.util.List<String> fl =
                    com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists
                        .featuresForStep(bid, step);
                if (fl != null) wanted.addAll(fl);
            }
        }
        for (int idx = 0; idx < stepList.size(); idx++) {
            String placedName = stepList.get(idx);
            if (wanted != null && !wanted.contains(placedName)) continue;
            wr.setFeatureSeed(decoSeed, idx, step);
            if (!SKIP_FEATURE.isEmpty() && SKIP_FEATURE.equals(placedName)) continue;
            try {
                boolean ok = FeaturePipeline.place(placedName, level, chunkX << 4, chunkZ << 4, wr,
                    biomeAt, biomeAtXyz);
                if (!SNAP_NAME.isEmpty() && SNAP_NAME.equals(placedName)) {
                    SNAP_LAST = countNamed(level, chunkX, chunkZ, SNAP_BLOCK);
                }
                if (dbg) System.out.println("[decorateStep " + step + "] idx=" + idx + " " + placedName
                    + " -> " + ok);
            } catch (Throwable t) {
                FeaturePipeline.unsupported("crash." + placedName + ":" + t.getClass().getSimpleName());
                if (dbg) System.out.println("[decorateStep " + step + "] idx=" + idx + " " + placedName
                    + " -> CRASH " + t);
            }
        }
        if (FeaturePipeline.FEATURE_TRACE) {
            StringBuilder sb = new StringBuilder("[特征追踪] chunk(" + chunkX + "," + chunkZ + ") step=" + step);
            for (String k : new java.util.TreeSet<>(FeaturePipeline.TRACE_EXEC.keySet())) {
                sb.append(" | ").append(k).append(" exec=").append(FeaturePipeline.TRACE_EXEC.get(k))
                  .append(" blocks=").append(FeaturePipeline.TRACE_BLOCKS.getOrDefault(k, 0));
            }
            System.out.println(sb);
        }
    }

    // ── 【诊断】"某特征执行完那一刻"的方块快照 ─────────────────────────────
    // 用途：把「放置了多少」与「最后剩多少」分开量。若快照 ≈ 真值而最终值偏低，
    // 说明是**后续特征把它覆盖掉了**（顺序/覆盖问题）；若快照本身就低，才是放置逻辑问题。
    /**
     * 【诊断】`-Dcharun.skipFeature=<placed 名>`：**保留 idx 不变**，只跳过该特征的执行。
     *
     * <p>用途：A/B 判断"某方块被后续特征吃掉了"。★ 不能直接从列表里删 ——
     * `setFeatureSeed(decoSeed, idx, step)` 用的是 **列表下标**，删一项会把后面所有特征的
     * 随机流整体错位，A/B 就失去意义了。
     */
    public static final String SKIP_FEATURE = System.getProperty("charun.skipFeature", "");

    public static final String SNAP_NAME = System.getProperty("charun.snapFeature", "");
    public static final String SNAP_BLOCK = System.getProperty("charun.snapBlock", "large_fern");
    /** 上一次快照值（-1 = 该区块没跑到目标特征）。 */
    public static volatile int SNAP_LAST = -1;

    private static int countNamed(com.CharunCore.server.worldgen.WorldGenLevel level,
                                  int chunkX, int chunkZ, String name) {
        int n = 0;
        int minY = level.getMinY();
        int maxY = minY + level.getHeight();
        for (int x = chunkX << 4; x < (chunkX << 4) + 16; x++) {
            for (int z = chunkZ << 4; z < (chunkZ << 4) + 16; z++) {
                for (int y = minY; y < maxY; y++) {
                    int st = level.getBlock(x, y, z);
                    if (st == 0) continue;
                    String nm = com.CharunCore.server.utils.BlockStateHelper.getName(st);
                    if (nm == null) continue;
                    if (nm.contains("[")) nm = nm.substring(0, nm.indexOf('['));
                    if (nm.startsWith("minecraft:")) nm = nm.substring(10);
                    if (nm.equals(name)) n++;
                }
            }
        }
        return n;
    }

    /** 原版 applyCarvers（17×17 邻域与 seed+index 由 VanillaCarvers 内部处理）。
     *  诊断开关 -Dcharun.carvers=false 可关闭旧式雕刻器(分离噪声洞穴对照实验用)。 */
    public static final boolean CARVERS_ENABLED =
        Boolean.parseBoolean(System.getProperty("charun.carvers", "true"));

    /** 雕刻时是否咨询含水层（对齐原版 carveBlock 的空气/水/熔岩语义）。
     *  诊断开关 -Dcharun.carver.aquifer=false 可关闭, 用于对照实验。 */
    public static final boolean CARVER_AQUIFER =
        Boolean.parseBoolean(System.getProperty("charun.carver.aquifer", "true"));

    /** 诊断: 只跑指定雕刻器（cave / cave_extra_underground / canyon），空=全部。 */
    private static final String CARVER_ONLY = System.getProperty("charun.carver.only", "");

    public static void carveOverworld(com.CharunCore.server.worldgen.WorldGenLevel level,
                                      int chunkX, int chunkZ, long levelSeed,
                                      com.CharunCore.server.worldgen.noisechunk.aquifer.Aquifer aquifer) {
        if (!CARVERS_ENABLED) return;
        for (String id : new String[]{"cave", "cave_extra_underground", "canyon"}) {
            if (!CARVER_ONLY.isEmpty() && !CARVER_ONLY.equals(id)) continue;
            try {
                com.CharunCore.server.worldgen.feature.vanilla.VanillaCarvers
                    .carveChunk(id, levelSeed, chunkX, chunkZ, level,
                        CARVER_AQUIFER ? aquifer : null);
            } catch (Throwable t) {
                FeaturePipeline.unsupported("carver_crash." + id + ":" + t.getClass().getSimpleName());
            }
        }
    }
}
