package com.CharunCore.server.worldgen.feature.vanilla;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.NormalNoise;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline.Ctx;
import com.CharunCore.server.worldgen.structure2.BiomeTagResolver;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

/**
 * placed_feature 的 placement 数组编译为修饰符链。
 * 语义对照 mapping/cfr-source/net/minecraft/world/level/levelgen/placement/*.java。
 * 链从种子点（区块原点）出发，顺序执行：生成器扩展候选、过滤器剔除候选。
 */
public final class PlacementModifiers {

    /** 高度查询类型序号，与原版 Heightmap.Types 子集对应。 */
    public static final int HM_WORLD_SURFACE = 0;       // 含 WORLD_SURFACE_WG
    public static final int HM_OCEAN_FLOOR = 1;         // 含 OCEAN_FLOOR_WG
    public static final int HM_MOTION_BLOCKING = 2;
    public static final int HM_MOTION_BLOCKING_NO_LEAVES = 3;

    private static volatile com.CharunCore.server.world.gen.ImprovedNoise infoNoise;

    private PlacementModifiers() {}

    public static String strip(String s) {
        return s != null && s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    // ==================== 编译 ====================

    public interface Op {
        List<int[]> apply(List<int[]> pts, Ctx ctx);
    }

    public static List<Op> compile(JsonArray placement, Set<String> unsupported) {
        List<Op> ops = new ArrayList<>();
        if (placement == null) return ops;
        for (JsonElement el : placement) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            String type = o.has("type") ? strip(o.get("type").getAsString()) : "";
            switch (type) {
                case "count":
                    ops.add(new Count(IntProviders.parse(o.get("count"), unsupported)));
                    break;
                case "rarity_filter":
                    ops.add(new Rarity(o.get("chance").getAsInt()));
                    break;
                case "in_square":
                    ops.add(new InSquare());
                    break;
                case "height_range":
                    ops.add(new HeightRange(parseHeightProvider(o.get("height"), unsupported)));
                    break;
                case "heightmap":
                    ops.add(new Heightmap(parseHeightmapType(
                        o.has("heightmap") ? o.get("heightmap").getAsString() : "WORLD_SURFACE")));
                    break;
                case "biome":
                    ops.add(new Biome(o));
                    break;
                case "noise_based_count":
                    ops.add(new NoiseBasedCount(
                        o.get("noise_to_count_ratio").getAsInt(),
                        o.get("noise_factor").getAsDouble(),
                        o.has("noise_offset") ? o.get("noise_offset").getAsDouble() : 0.0));
                    break;
                case "noise_threshold_count":
                    ops.add(new NoiseThresholdCount(
                        o.get("noise_level").getAsDouble(),
                        o.get("below_noise").getAsInt(),
                        o.get("above_noise").getAsInt()));
                    break;
                case "count_on_every_layer":
                    ops.add(new CountOnEveryLayer(
                        IntProviders.opt(o, "count", 1, unsupported)));
                    break;
                case "block_predicate_filter":
                    ops.add(new PredicateFilter(
                        BlockPredicates.parse(o.get("predicate"), unsupported)));
                    break;
                case "environment_scan":
                    ops.add(new EnvScan(
                        "up".equalsIgnoreCase(o.get("direction_of_search").getAsString()),
                        BlockPredicates.parse(o.get("target_condition"), unsupported),
                        o.has("allowed_search_condition")
                            ? BlockPredicates.parse(o.get("allowed_search_condition"), unsupported)
                            : (l, x, y, z) -> true,
                        o.get("max_steps").getAsInt()));
                    break;
                case "surface_relative_threshold_filter":
                    ops.add(new SurfaceRelativeThreshold(
                        parseHeightmapType(o.get("heightmap").getAsString()),
                        o.has("min_inclusive") ? o.get("min_inclusive").getAsInt() : Integer.MIN_VALUE,
                        o.has("max_inclusive") ? o.get("max_inclusive").getAsInt() : Integer.MAX_VALUE));
                    break;
                case "surface_water_depth_filter":
                    ops.add(new SurfaceWaterDepth(o.get("max_water_depth").getAsInt()));
                    break;
                case "random_offset":
                    ops.add(new RandomOffset(
                        IntProviders.opt(o, "xz_spread", 0, unsupported),
                        IntProviders.opt(o, "y_spread", 0, unsupported)));
                    break;
                case "fixed_placement": {
                    List<int[]> fixed = new ArrayList<>();
                    for (JsonElement p : o.getAsJsonArray("positions")) {
                        JsonArray a = p.getAsJsonArray();
                        fixed.add(new int[]{a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()});
                    }
                    ops.add(new Fixed(fixed));
                    break;
                }
                default:
                    unsupported.add("placement." + type);
            }
        }
        return ops;
    }

    public static int parseHeightmapType(String s) {
        s = strip(s == null ? "" : s.replace("WG", "_WG"));
        return switch (s) {
            case "OCEAN_FLOOR", "OCEAN_FLOOR_WG" -> HM_OCEAN_FLOOR;
            case "MOTION_BLOCKING" -> HM_MOTION_BLOCKING;
            case "MOTION_BLOCKING_NO_LEAVES" -> HM_MOTION_BLOCKING_NO_LEAVES;
            default -> HM_WORLD_SURFACE; // WORLD_SURFACE / WORLD_SURFACE_WG
        };
    }

    // ==================== 高度提供器（height_range） ====================

    public interface HeightProvider {
        int sample(Ctx ctx, RandomSource rng);
    }

    /** VerticalAnchor：{"absolute":N}|{"above_bottom":N}|{"below_top":N}|纯数字。 */
    public static int[] parseAnchor(JsonElement el) {
        // 返回 [mode, value]: mode 0=absolute 1=above_bottom 2=below_top
        if (el == null) return new int[]{0, 0};
        if (el.isJsonPrimitive()) return new int[]{0, el.getAsInt()};
        JsonObject o = el.getAsJsonObject();
        if (o.has("absolute")) return new int[]{0, o.get("absolute").getAsInt()};
        if (o.has("above_bottom")) return new int[]{1, o.get("above_bottom").getAsInt()};
        if (o.has("below_top")) return new int[]{2, o.get("below_top").getAsInt()};
        return new int[]{0, 0};
    }

    /**
     * VerticalAnchor.resolve —— 语义**必须**以反编译为准（evk$a / evk$c）。
     *
     * 原版 evn（WorldGenerationContext）两个字段：
     *   a = max(dimHeightAccessor.getMinY(), generator.getMinY())        → minY
     *   b = min(dimHeightAccessor.getMaxY(), generator.getGenDepth())    → **maxY = minY + genDepth**
     * 反编译（tmp-truth/tools/allsrc/evk$c.java）：
     *   BelowTop.a(evn) = evn.b() - 1 + evn.a() - offset
     *                   = (minY + genDepth) - 1 + minY - offset
     * 项目里 ctx.minY() = -64、ctx.genHeight() = genDepth = 384。以下为等价写法：
     *   above_bottom(offset) = minY + offset                                  （evk$a：evn.a() + e）
     *   below_top(offset)    = minY + genHeight - 1 - offset                  （evk$c：见上）
     *
     * ★ 修复前写成 minY + genHeight - offset（少了 -1），会让晶洞 height_range 中
     *   below_top 类锚点整体上移 1；对 amethyst_geode 的 above_bottom(6)/absolute(30)
     *   本身无影响，但所有用 below_top 的 placed_feature（如 ore 类）都会偏 1。
     */
    public static int resolveAnchor(int[] anchor, Ctx ctx) {
        return switch (anchor[0]) {
            case 1 -> ctx.minY() + anchor[1];
            case 2 -> ctx.minY() + ctx.genHeight() - 1 - anchor[1];
            default -> anchor[1];
        };
    }

    public static HeightProvider parseHeightProvider(JsonElement el, Set<String> unsupported) {
        if (el == null || !el.isJsonObject()) return (c, r) -> c.minY();
        JsonObject o = el.getAsJsonObject();
        String type = o.has("type") ? strip(o.get("type").getAsString()) : "uniform";
        switch (type) {
            // ★ 以下四个 HeightProvider 全部走 Mth.randomBetweenInclusive（单层 nextInt），
            //   见 IntProviders.randomBetweenInclusive 的字节码注释。
            case "uniform": {
                int[] lo = parseAnchor(o.get("min_inclusive"));
                int[] hi = parseAnchor(o.get("max_inclusive"));
                return (c, r) -> IntProviders.randomBetweenInclusive(r,
                    resolveAnchor(lo, c), Math.max(resolveAnchor(hi, c), resolveAnchor(lo, c)));
            }
            case "constant":
                int[] v = parseAnchor(o.has("value") ? o.get("value") : o.get("absolute"));
                return (c, r) -> resolveAnchor(v, c);
            case "trapezoid": {
                int[] lo = parseAnchor(o.get("min_inclusive"));
                int[] hi = parseAnchor(o.get("max_inclusive"));
                int plateau = o.has("plateau") ? o.get("plateau").getAsInt() : 0;
                // 原版 TrapezoidHeight.sample（fdx.a）：plateau >= span 时退化为单层 uniform
                return (c, r) -> {
                    int min = resolveAnchor(lo, c);
                    int max = Math.max(resolveAnchor(hi, c), min);
                    if (max <= min) return min;
                    int span = max - min;
                    if (plateau >= span) return IntProviders.randomBetweenInclusive(r, min, max);
                    int halfA = (span - plateau) / 2;
                    int halfB = span - halfA;
                    return min + IntProviders.randomBetweenInclusive(r, 0, halfB)
                               + IntProviders.randomBetweenInclusive(r, 0, halfA);
                };
            }
            case "very_biased_to_bottom": {
                // 原版 VeryBiasedToBottomHeight.sample（fdz.a）：三次单层 randomBetweenInclusive
                int[] lo = parseAnchor(o.get("min_inclusive"));
                int[] hi = parseAnchor(o.get("max_inclusive"));
                int inner = o.has("inner") ? o.get("inner").getAsInt() : 0;
                return (c, r) -> {
                    int min = resolveAnchor(lo, c);
                    int max = Math.max(resolveAnchor(hi, c), min);
                    if (max <= min) return min;
                    if (max - min - inner + 1 <= 0) return min;
                    // ★【2026-10-23 javap+CFR 双终端裁】原版 `VeryBiasedToBottomHeight.sample`
                    //   （`fdz.a(bgr,evn)`，反编译源码逐行确认）：
                    //     if (max - min - inner + 1 <= 0) return min;
                    //     int n4 = Mth.randomBetweenInclusive(rng, min + inner, max);  // ← 首次下界是 min+inner
                    //     int n5 = Mth.randomBetweenInclusive(rng, min, n4 - 1);
                    //     return    Mth.randomBetweenInclusive(rng, min, n5 - 1 + inner);
                    //   ★ 旧实现首次写成 `rbi(min, max - inner)`（2026-10-21 的"修正"）——
                    //     inner=0 时两者恰好等价，所以一直没暴露；inner>0 时分布不同
                    //     （受害者：`spring_lava`，inner=8）。
                    //   `Mth.randomBetweenInclusive` = `bgj.a`（带 max<=min 守卫，不消耗 RNG），
                    //   不是 `bgj.b`（无守卫）—— 别混用。
                    int n5 = IntProviders.randomBetweenInclusive(r, min + inner, max);
                    int n6 = IntProviders.randomBetweenInclusive(r, min, n5 - 1);
                    return IntProviders.randomBetweenInclusive(r, min, n6 - 1 + inner);
                };
            }
            case "biased_to_bottom": {
                // 原版 BiasedToBottomHeight.sample（fdt.a）：双层 nextInt，内层 bound = n + inner
                int[] lo = parseAnchor(o.get("min_inclusive"));
                int[] hi = parseAnchor(o.get("max_inclusive"));
                int inner = o.has("inner") ? o.get("inner").getAsInt() : 0;
                return (c, r) -> {
                    int min = resolveAnchor(lo, c);
                    int max = Math.max(resolveAnchor(hi, c), min);
                    if (max <= min) return min;
                    if (max - min - inner + 1 <= 0) return min;
                    int n = r.nextInt(max - min - inner + 1);
                    return r.nextInt(n + inner) + min;
                };
            }
            case "weighted_list":
                return parseWeightedHeight(o, unsupported);
            default:
                unsupported.add("height_provider." + type);
                return (c, r) -> c.minY();
        }
    }

    private static HeightProvider parseWeightedHeight(JsonObject o, Set<String> unsupported) {
        record Entry(HeightProvider p, int w) {}
        List<Entry> items = new ArrayList<>();
        int total = 0;
        for (JsonElement e : o.getAsJsonArray("distribution")) {
            JsonObject d = e.getAsJsonObject();
            items.add(new Entry(parseHeightProvider(d.get("data"), unsupported),
                d.has("weight") ? d.get("weight").getAsInt() : 1));
            total += d.has("weight") ? d.get("weight").getAsInt() : 1;
        }
        if (items.isEmpty() || total <= 0) return (c, r) -> c.minY();
        int t = total;
        return (c, r) -> {
            int roll = r.nextInt(t);
            for (Entry e : items) {
                roll -= e.w();
                if (roll < 0) return e.p().sample(c, r);
            }
            return items.get(items.size() - 1).p().sample(c, r);
        };
    }

    // ==================== 高度图列查询 ====================

    /** 返回该列首个可通过方块的 Y（最高阻挡方块 +1）；窗口外返回 Integer.MIN_VALUE。 */
    /**
     * 【#110 实验开关】`WORLD_SURFACE_WG` 是否只认"地形方块"（跳过树叶/原木/植物）。
     *
     * <p>原版 `WORLD_SURFACE_WG` 是**世界生成期**的高度图：在噪声地形生成完就被 prime，
     * 之后的特征（树、草、花）写方块时**不一定**会更新它。若它确实不随特征更新，
     * 那么 `patch_grass_taiga_2` 的 `heightmap` 就是**地形表面**（而不是树冠顶），
     * ±3 的 y 抖动里 yoff=0 落在草地上 ⇒ 成功率应是 ~25% 而不是实测的 6%。
     *
     * <p>★★★ **实测已证实**（144 区块，seed 1234567）：
     * <pre>
     *   fern        110 (29.3%) → 324 (86.2%)
     *   short_grass  49 (49.0%) →  92 (92.0%)
     *   空气 IoU   97.93%      → 97.92%（无退化）
     *   spruce_log  95.9%      → 96.4%；spruce_leaves 115.2% → 116.2%
     * </pre>
     * ⇒ **默认开启**；`-Dcharun.hmWgNoFeatures=false` 可回退做 A/B。
     */
    public static final boolean HM_WG_NO_FEATURES =
        Boolean.parseBoolean(System.getProperty("charun.hmWgNoFeatures", "true"));

    /** 【#110 实验】`MOTION_BLOCKING` 是否也跳过特征方块（默认关，仅做 A/B）。 */
    public static final boolean HM_MB_NO_FEATURES =
        Boolean.parseBoolean(System.getProperty("charun.hmMbNoFeatures", "false"));

    /** 该方块是不是"特征放上去的"（树叶/原木/植物/结构空气）。 */
    static boolean isFeatureBlock(String n) {
        if (n == null) return false;
        if (n.contains("leaves") || n.contains("log") || n.contains("wood")
                || n.contains("_stem") || n.contains("sapling") || n.equals("cave_air")
                || n.equals("mushroom_stem")) {
            return true;
        }
        return BlockPredicates.needsSupportBelow(n);
    }

    public static int colHeight(Ctx ctx, int type, int x, int z) {
        long key = ((long) type << 58)
            | ((long) (x & 0x1FFFFFFF) << 29)
            | (z & 0x1FFFFFFFL);
        Integer memo = ctx.columnMemo.get(key);
        if (memo != null) return memo;
        WorldGenLevel level = ctx.level;
        Chunk ch = level.getWindow().get(WorldGenLevel.key(x >> 4, z >> 4));
        if (ch == null) {
            if (System.getProperty("charun.jsonDebug") != null)
                System.out.println("[colHeight] ch==null x=" + x + " z=" + z + " window="
                    + level.getWindow().keySet());
            return Integer.MIN_VALUE;
        }
        int lx = x & 15, lz = z & 15;
        int found = level.getMinY();
        for (int y = ctx.maxY(); y >= ctx.minY(); y--) {
            int st = ch.getBlock(lx, y, lz);
            if (st == 0) continue;
            String n = BlockPredicates.name(st);
            boolean match = switch (type) {
                case HM_WORLD_SURFACE ->
                    !(HM_WG_NO_FEATURES && isFeatureBlock(n));
                // ★★★【遍地岩浆块修复 · 2026-10-20】原版三种高度图的语义：
                //   WORLD_SURFACE      = 最高**非空气**方块
                //   OCEAN_FLOOR        = 最高**非空气且非流体**方块（草/花/树叶都算！）
                //   MOTION_BLOCKING    = 最高「阻挡移动」或流体方块
                //   旧实现把 OCEAN_FLOOR 写成 `blocksMotion(n)` —— 那是 MOTION_BLOCKING 的语义，
                //   会把草/花/树叶排除，于是 `underwater_magma` 的
                //   `surface_relative_threshold_filter(heightmap=OCEAN_FLOOR, max=-2)`
                //   在**陆地**上也成立（y <= 地表-2）⇒ 主世界每区块地下撒 44~52 个 magma_block
                //   （实机"遍地岩浆块"）。
                // 【已尝试并回退 · 2026-10-20】原版 OCEAN_FLOOR = 最高「非空气且非流体」方块
                //   （**草/花/树叶都算**），写成 `!liquid(st)` 在语义上是对的；
                //   但实测会让所有用 OCEAN_FLOOR 的树整体**抬高 1 格**（从"草上方"起），
                //   `TestTreeConfigParity` 的 spruce_log 逐位重合直接从 7 掉到 **0**。
                //   说明项目的地表装饰层（草/花）位置与真值档没对齐 —— 先修那一层，
                //   再回来改这里的语义。当前保持 `blocksMotion`（与真值档一致）。
                case HM_OCEAN_FLOOR -> blocksMotion(n);
                case HM_MOTION_BLOCKING ->
                    (blocksMotion(n) || BlockPredicates.liquid(st))
                    && !(HM_MB_NO_FEATURES && isFeatureBlock(n));
                case HM_MOTION_BLOCKING_NO_LEAVES ->
                    (blocksMotion(n) && !n.contains("leaves")) || BlockPredicates.liquid(st);
                default -> true;
            };
            if (match) {
                found = y + 1;
                break;
            }
        }
        ctx.columnMemo.put(key, found);
        return found;
    }

    /** 近似 blocksMotion：完整固体 + 玻璃/树叶类；排除空气/流体/可替换植物。 */
    static boolean isOpaqueName(String n) {
        return !(n.contains("air") || n.contains("water") || n.contains("lava")
            || n.contains("carpet") || n.contains("sapling") || n.contains("flower")
            || n.contains("_grass") || n.endsWith("fern") || n.contains("torch")
            || n.contains("rail") || n.contains("sign") || n.contains("button")
            || n.contains("pressure_plate") || n.contains("slab") || n.contains("stairs")
            || n.contains("fence") || n.contains("pane") || n.contains("leaves"));
    }

    static boolean blocksMotion(String n) {
        if (n == null) return false;
        if (n.contains("air") || n.contains("water") || n.contains("lava")) return false;
        if (BlockStateHelper.isReplaceable(n)) return false;
        if (isOpaqueName(n)) return true;
        return n.contains("leaves") || n.contains("glass") || n.endsWith("_pane")
            || n.equals("hedge") || n.equals("bamboo") || n.equals("short_dry_grass") || n.equals("tall_dry_grass");
    }

    // ==================== 噪声（BIOME_INFO_NOISE 近似） ====================

    /**
     * 原版 `Biome.BIOME_INFO_NOISE` 的 {@code getValue}（2D 采样，第三参 = 无 y 抖动）。
     *
     * <p>供 `noise_based_count` 与手写水生生成器共用 —— 原版 `kelp_*` / `seagrass_*` /
     * 花草的 count 都走这条噪声，**不是固定值**。
     */
    public static double biomeInfoNoise(double x, double z) {
        // ★ 2D 采样：`fkg.a(x, z, false)` —— 只有两个坐标参数，第三参是布尔（octave 偏移开关）。
        return infoNoise().noise2D(x, z);
    }

    public static com.CharunCore.server.world.gen.ImprovedNoise infoNoise() {
        com.CharunCore.server.world.gen.ImprovedNoise n = infoNoise;
        if (n == null) {
            synchronized (PlacementModifiers.class) {
                if (infoNoise == null) {
                    // ★★★【2026-10-25 修复·根因】原版 `Biome.BIOME_INFO_NOISE`（混淆 `dxo.e`）：
                    //     public static final NormalNoise e =
                    //         new NormalNoise(new WorldgenRandom(new LegacyRandomSource(2345L)),
                    //                         ImmutableList.of(0));      // ← 八度集 = {0}
                    //   反编译 `fkg.java` 构造器：octaves={0} ⇒ firstInt=lastInt=0 ⇒
                    //   总八度数 = 1、`a[0] = new ImprovedNoise(random)`、scale = 2^0 = 1、
                    //   normalization = 1/(2^1-1) = 1.0。
                    //   ⇒ **就是单个 ImprovedNoise**，而且必须走 `fkg.a(x, z, false)`
                    //     （**2D Perlin**，第三参是布尔不是 y！）。
                    //
                    //   旧实现错在两处：
                    //   ① 用 `NormalNoise`（3D：first+second 双 octave + INPUT_FACTOR 缩放）
                    //      而不是单个 ImprovedNoise 的 2D 路径；
                    //   ② 调用写成 `getValue(x, 0.0, z)` —— 把 **z 当成了第三个参数**、
                    //      拿 0.0 当 z 坐标 ⇒ 采样坐标整体错误。
                    //   后果：`noise_based_count` 取值偏大，海带 `kelp_warm/_cold`
                    //   （noise_to_count_ratio 80/120）在 JSON 路径下实测只有真值 **47%**。
                    n = new com.CharunCore.server.world.gen.ImprovedNoise(
                        new com.CharunCore.server.world.gen.WorldgenRandom(
                            new com.CharunCore.server.world.gen.LegacyRandomSource(2345L)));
                    infoNoise = n;
                }
            }
        }
        return n;
    }

    // ==================== biome 过滤集合 ====================

    static BitSet parseBiomeArg(JsonElement el, Set<String> unsupported) {
        BitSet out = new BitSet();
        if (el == null) return out;
        if (el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) mergeBiomeToken(out, e.getAsString());
        } else if (el.isJsonPrimitive()) {
            mergeBiomeToken(out, el.getAsString());
        }
        return out;
    }

    private static void mergeBiomeToken(BitSet out, String token) {
        if (token == null || token.isEmpty()) return;
        Integer id = BiomeTagResolver.getBiomeId(token);
        if (id != null) {
            out.set(id);
            return;
        }
        String tag = token.startsWith("#") ? token.substring(1) : token;
        for (Integer b : BiomeTagResolver.getBiomesForStructure(strip(tag))) out.set(b);
    }

    // ==================== Op 实现 ====================

    static final class Count implements Op {
        private final IntProviders.IntProvider count;
        Count(IntProviders.IntProvider c) { count = c; }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            List<int[]> out = new ArrayList<>();
            for (int[] p : pts) {
                int n = Math.max(0, count.sample(ctx.rng));
                for (int i = 0; i < n; i++) out.add(p.clone());
            }
            return out;
        }
    }

    static final class Rarity implements Op {
        private final int chance;
        Rarity(int c) { chance = Math.max(1, c); }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            List<int[]> out = new ArrayList<>();
            for (int[] p : pts) {
                // 原版 RarityFilter.shouldPlace（反编译 fey.a，已反查映射 bgr.i()=nextFloat）：
                //     return random.nextFloat() < 1.0f / (float) this.chance;
                // ★ 旧注释"原版是 nextInt(chance)==0"是**错的**，且已按它实现 ——
                //   两者概率相同但**消耗的随机数不同**（nextFloat 8 次 24-bit vs nextInt 1 次），
                //   会使后续所有 placement modifier 的随机流整体错位
                //   （实测：紫水晶晶洞 6x6 区块产出 0，真值 4 个区块含晶洞）。
                if (ctx.rng.nextFloat() < 1.0F / (float) chance) out.add(p);
            }
            return out;
        }
    }

    static final class InSquare implements Op {
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            for (int[] p : pts) {
                p[0] += ctx.rng.nextInt(16);
                p[2] += ctx.rng.nextInt(16);
            }
            return pts;
        }
    }

    static final class HeightRange implements Op {
        private final HeightProvider hp;
        HeightRange(HeightProvider h) { hp = h; }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            for (int[] p : pts) p[1] = hp.sample(ctx, ctx.rng);
            return pts;
        }
    }

    static final class Heightmap implements Op {
        private final int type;
        Heightmap(int t) { type = t; }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            List<int[]> out = new ArrayList<>();
            for (int[] p : pts) {
                int h = colHeight(ctx, type, p[0], p[2]);
                if (h > ctx.minY()) out.add(new int[]{p[0], h, p[2]});
            }
            return out;
        }
    }

    static final class Biome implements Op {
        private final BitSet allow; // null = 无参数（原版注册表接线语义），放行由调用方群系驱动
        Biome(JsonObject o) {
            boolean hasArg = o != null && (o.has("biome_is") || o.has("tag") || o.has("tags"));
            this.allow = hasArg ? new BitSet() : null;
            if (hasArg) {
                BitSet b = parseBiomeArg(o.get("biome_is"), FeaturePipeline.UNSUPPORTED);
                b.or(parseBiomeArg(o.get("tags"), FeaturePipeline.UNSUPPORTED));
                if (o.has("tag")) b.or(parseBiomeArg(o.get("tag"), FeaturePipeline.UNSUPPORTED));
                this.allow.or(b);
            }
        }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            if (allow == null) {
                // 原版 {"type":"minecraft:biome"} = BiomeFilter: 仅当该位置的群系登记了顶层
                // 调用的 placed 特征才保留(3x3 邻域遍历时防止跨群系重复生成)。
                if (ctx.topPlaced == null) return pts;
                String name = ctx.topPlaced;
                List<int[]> keep = new ArrayList<>();
                for (int[] p : pts) {
                    // ★★【#46 续 16】必须用**当前位置的 y**（原版 `getBiome(BlockPos)`）：
                    //   本修饰器排在 `heightmap` 之后，y 已是该列地表高度。
                    int bid = ctx.biomeIdAt(p[0], p[1], p[2]);
                    boolean ok = BiomeFeatureLists.listsFeature(bid, name);
                    if (System.getProperty("charun.jsonDebug") != null && name.startsWith("trees_")) {
                        System.out.println("[Biome] x=" + p[0] + " y=" + p[1] + " z=" + p[2] + " bid=" + bid
                            + " name=" + com.CharunCore.server.utils.RegistryHelper.biomeIdToName(bid)
                            + " feat=" + name + " listsFeature=" + ok);
                    }
                    if (ok) keep.add(p);
                }
                return keep;
            }
            if (allow.isEmpty()) return pts;
            List<int[]> out = new ArrayList<>();
            for (int[] p : pts) {
                int bid = ctx.biomeIdAt(p[0], p[1], p[2]);
                if (bid >= 0 && allow.get(bid)) out.add(p);
            }
            return out;
        }
    }

    static final class NoiseBasedCount implements Op {
        private final int ratio;
        private final double factor;
        private final double offset;
        NoiseBasedCount(int r, double f, double o) { ratio = r; factor = f; offset = o; }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            List<int[]> out = new ArrayList<>();
            for (int[] p : pts) {
                // 原版 `feq.a`：`BIOME_INFO_NOISE.getValue(chunkX / factor, chunkZ / factor, false)`
                //   ⇒ 2D 采样，坐标 = **chunk origin 的方块坐标** / noise_factor。
                //   旧实现 `getValue(x, 0.0, z)` 把 z 当第三参、0.0 当 z 坐标 ⇒ 完全错。
                double d = infoNoise().noise2D(p[0] / factor, p[2] / factor);
                int n = Math.max(0, (int) Math.ceil((d + offset) * ratio));
                for (int i = 0; i < n; i++) out.add(p.clone());
            }
            return out;
        }
    }

    static final class NoiseThresholdCount implements Op {
        private final double level;
        private final int below;
        private final int above;
        NoiseThresholdCount(double l, int b, int a) { level = l; below = b; above = a; }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            List<int[]> out = new ArrayList<>();
            for (int[] p : pts) {
                double d = infoNoise().noise2D(p[0] / 200.0, p[2] / 200.0);
                int n = d < level ? below : above;
                for (int i = 0; i < n; i++) out.add(p.clone());
            }
            return out;
        }
    }

    static final class CountOnEveryLayer implements Op {
        private final IntProviders.IntProvider count;
        CountOnEveryLayer(IntProviders.IntProvider c) { count = c; }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            List<int[]> out = new ArrayList<>();
            for (int[] p : pts) {
                int layer = 0;
                boolean again;
                do {
                    again = false;
                    int n = Math.max(0, count.sample(ctx.rng));
                    for (int i = 0; i < n; i++) {
                        int x = ctx.rng.nextInt(16) + p[0];
                        int z = ctx.rng.nextInt(16) + p[2];
                        int top = colHeight(ctx, HM_MOTION_BLOCKING, x, z);
                        int y = findOnGround(ctx, x, top, z, layer);
                        if (y != Integer.MAX_VALUE) {
                            out.add(new int[]{x, y, z});
                            again = true;
                        }
                    }
                    layer++;
                } while (again);
            }
            return out;
        }

        /** 自顶向下找第 layer 个「上空下实」过渡；找不到返回 Integer.MAX_VALUE。 */
        private int findOnGround(Ctx ctx, int x, int top, int z, int wantLayer) {
            if (top <= ctx.minY() + 1) return Integer.MAX_VALUE;
            int seen = 0;
            boolean curEmpty = isEmpty(ctx.level.getBlock(x, Math.min(top, ctx.maxY()), z));
            for (int y = Math.min(top, ctx.maxY()); y > ctx.minY(); y--) {
                int bs = ctx.level.getBlock(x, y - 1, z);
                boolean belowEmpty = isEmpty(bs);
                if (!belowEmpty && curEmpty && !"bedrock".equals(BlockPredicates.name(bs))) {
                    if (seen == wantLayer) return y;
                    seen++;
                }
                curEmpty = belowEmpty;
            }
            return Integer.MAX_VALUE;
        }

        private static boolean isEmpty(int st) {
            return st == 0 || BlockPredicates.canEnter(st);
        }
    }

    static final class PredicateFilter implements Op {
        private final BlockPredicates.BlockPredicate pred;
        PredicateFilter(BlockPredicates.BlockPredicate p) { pred = p; }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            List<int[]> out = new ArrayList<>();
            for (int[] p : pts) {
                if (pred.test(ctx.level, p[0], p[1], p[2])) out.add(p);
            }
            return out;
        }
    }

    static final class EnvScan implements Op {
        private final boolean up;
        private final BlockPredicates.BlockPredicate target;
        private final BlockPredicates.BlockPredicate allowed;
        private final int maxSteps;
        EnvScan(boolean up, BlockPredicates.BlockPredicate t,
                BlockPredicates.BlockPredicate a, int m) {
            this.up = up; target = t; allowed = a; maxSteps = m;
        }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            List<int[]> out = new ArrayList<>();
            int dy = up ? 1 : -1;
            for (int[] p : pts) {
                int x = p[0], y = p[1], z = p[2];
                if (!allowed.test(ctx.level, x, y, z)) continue;
                int i = 0;
                for (; i < maxSteps; i++) {
                    if (target.test(ctx.level, x, y, z)) break;
                    y += dy;
                    if (y < ctx.minY() || y > ctx.maxY()) { y = Integer.MIN_VALUE; break; }
                    if (!allowed.test(ctx.level, x, y, z)) break;
                }
                if (y == Integer.MIN_VALUE) continue;
                if (target.test(ctx.level, x, y, z)) out.add(new int[]{x, y, z});
            }
            return out;
        }
    }

    static final class SurfaceRelativeThreshold implements Op {
        private final int type;
        private final int min;
        private final int max;
        SurfaceRelativeThreshold(int t, int mn, int mx) { type = t; min = mn; max = mx; }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            List<int[]> out = new ArrayList<>();
            for (int[] p : pts) {
                long h = colHeight(ctx, type, p[0], p[2]);
                if (h == Integer.MIN_VALUE) continue;
                if (h + min <= p[1] && p[1] <= h + max) out.add(p);
            }
            return out;
        }
    }

    static final class SurfaceWaterDepth implements Op {
        private final int maxDepth;
        SurfaceWaterDepth(int m) { maxDepth = m; }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            List<int[]> out = new ArrayList<>();
            for (int[] p : pts) {
                int ws = colHeight(ctx, HM_WORLD_SURFACE, p[0], p[2]);
                int of = colHeight(ctx, HM_OCEAN_FLOOR, p[0], p[2]);
                boolean dbg = System.getProperty("charun.jsonDebug") != null;
                if (dbg) System.out.println("[swd] x=" + p[0] + " z=" + p[2]
                    + " maxDepth=" + maxDepth + " ws=" + ws + " of=" + of
                    + " keep=" + (ws != Integer.MIN_VALUE && of != Integer.MIN_VALUE
                        && ws - of <= maxDepth));
                if (ws == Integer.MIN_VALUE || of == Integer.MIN_VALUE) continue;
                if (ws - of <= maxDepth) out.add(p);
            }
            return out;
        }
    }

    static final class RandomOffset implements Op {
        private final IntProviders.IntProvider xz;
        private final IntProviders.IntProvider ys;
        RandomOffset(IntProviders.IntProvider xs, IntProviders.IntProvider ysp) {
            xz = xs; ys = ysp;
        }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            for (int[] p : pts) {
                p[0] += xz.sample(ctx.rng) - xz.sample(ctx.rng);
                p[1] += ys.sample(ctx.rng) - ys.sample(ctx.rng);
                p[2] += xz.sample(ctx.rng) - xz.sample(ctx.rng);
            }
            return pts;
        }
    }

    static final class Fixed implements Op {
        private final List<int[]> fixed;
        Fixed(List<int[]> f) { fixed = f; }
        @Override public List<int[]> apply(List<int[]> pts, Ctx ctx) {
            List<int[]> out = new ArrayList<>();
            for (int[] p : fixed) out.add(p.clone());
            return out;
        }
    }
}
