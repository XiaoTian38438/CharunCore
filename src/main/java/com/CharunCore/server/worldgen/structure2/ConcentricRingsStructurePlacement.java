package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.biome.Climate;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 原版 ConcentricRingsStructurePlacement + ChunkGeneratorStructureState.generateRingPositions 移植。
 * 环带位置由世界种子确定；每点在 225×225 方块范围（4 格步长）内按原版 findBiomeHorizontal(bl=false)
 * 的水库抽样寻找偏好群系，找不到则用原始网格点。位置缓存按世界种子全局共享。
 */
public final class ConcentricRingsStructurePlacement implements StructurePlacementLike {

    public interface RingBiomeResolver {
        int biomeAtQuart(int quartX, int quartY, int quartZ);
    }

    /**
     * 【修复 #2】resolver 不再是一个「最后写入者胜出」的静态全局。
     *
     * <p>原实现 {@code private static volatile RingBiomeResolver resolver} 是被
     * {@code WorldManager} 里依次构造的 overworld / nether / end 三个
     * {@code DensityRouterChunkGenerator} 反复覆盖的 —— 最终留下的是**末地**的 sampler。
     * 于是主世界要塞搜索会走末地噪声路由（erosion 通道 = endIslands），
     * 导致 {@code EndIslandDensityFunction} 在主世界每区块被调用 ~7,886 次（真实泄漏）。
     *
     * <p>要塞环带只存在于维度类型 {@code OVERWORLD}。这里把 resolver 按**维度序号**归档，
     * 各维度生成器只写入自己那一条，互不覆盖；搜索时按维度取用。
     */
    public static final int DIM_OVERWORLD = 0;
    public static final int DIM_NETHER = 1;
    public static final int DIM_END = 2;

    private static final Map<Integer, RingBiomeResolver> RESOLVERS = new ConcurrentHashMap<>();

    /** 兼容旧签名：默认登记到主世界（要塞唯一合法维度）。 */
    public static void setBiomeResolver(RingBiomeResolver r) {
        RESOLVERS.put(DIM_OVERWORLD, r);
    }

    public static void setBiomeResolver(int dimOrdinal, RingBiomeResolver r) {
        RESOLVERS.put(dimOrdinal, r);
    }

    static RingBiomeResolver resolverFor(int dimOrdinal) {
        return RESOLVERS.get(dimOrdinal);
    }

    private final int count;
    private final int distance;
    private final int spread;
    private final int salt;
    private final String preferredBiomesTag;
    private Set<Integer> preferredBiomeIds;

    /**
     * 本实例的维度序号。要塞环带只在主世界实例化/使用；默认取 {@link #DIM_OVERWORLD}。
     * 这样 {@code findBiomeHorizontal} 只会在主世界 resolver 上取样，配合
     * {@link #resolverFor(int)} 彻底切断末地噪声泄漏。
     */
    private int dimOrdinal = DIM_OVERWORLD;

    public void setDimOrdinal(int dimOrdinal) { this.dimOrdinal = dimOrdinal; }
    public int getDimOrdinal() { return dimOrdinal; }

    /**
     * 【修复 #3】位置缓存按 {@code (dimOrdinal, seed)} 双键隔离。
     * 原实现仅按 seed 索引；一旦同一 JVM 内先跑过末地/下界的同名 seed，
     * 主世界就会命中错误的缓存集。虽然要塞目前只在主世界调用，双键更安全。
     */
    private static final Map<Long, Set<Long>> CACHE = new ConcurrentHashMap<>();

    private static long cacheKey(int dimOrdinal, long seed) {
        return ((long) dimOrdinal << 56) ^ seed;
    }

    public ConcentricRingsStructurePlacement(int count, int distance, int spread, int salt,
                                             String preferredBiomesTag) {
        this.count = count;
        this.distance = distance;
        this.spread = spread;
        this.salt = salt;
        this.preferredBiomesTag = preferredBiomesTag;
    }

    public int getCount() { return count; }

    private static long chunkKey(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    @Override
    public boolean isStructureChunk(long levelSeed, int chunkX, int chunkZ) {
        return positionsFor(dimOrdinal, levelSeed).contains(chunkKey(chunkX, chunkZ));
    }

    /** 返回该维度全部要塞所在区块坐标（供 /locate 等使用）。 */
    public List<int[]> ringPositions(long levelSeed) {
        return ringPositions(dimOrdinal, levelSeed);
    }

    /** 指定维度序号的位置查询（推荐；不依赖实例可变状态，线程安全）。 */
    public List<int[]> ringPositions(int dimOrdinal, long levelSeed) {
        Set<Long> keys = positionsFor(dimOrdinal, levelSeed);
        List<int[]> out = new ArrayList<>(keys.size());
        for (long k : keys) out.add(new int[]{(int) (k >> 32), (int) (long) (k & 0xFFFFFFFFL)});
        return out;
    }

    private synchronized Set<Long> positionsFor(int dimOrdinal, long seed) {
        return CACHE.computeIfAbsent(cacheKey(dimOrdinal, seed), s -> generate(dimOrdinal, seed));
    }

    /**
     * 原版 {@code ChunkGeneratorStructureState.generateRingPositions} +
     * {@code StrongholdIter} 的逐点推进（对照 Cubiomes finders.c 的
     * {@code initFirstStronghold} / {@code nextStronghold}）。
     *
     * <p>RNG 消耗次序（1.20+，本实现对齐的版本）：
     * <ol>
     *   <li>首个点: {@code nextDouble()*2π} 取角, {@code nextDouble()} 取半径抖动</li>
     *   <li>每点: 先做群系搜索 —— 消耗**恰好一次** {@code nextLong()} 作为搜索 RNG 种子</li>
     *   <li>再推进: {@code angle += 2π/ringmax}</li>
     *   <li>若满一圈: {@code ringmax} 增长 + 一次 {@code nextDouble()*2π} 角度扰动</li>
     *   <li>最后: 一次 {@code nextDouble()} 半径抖动</li>
     * </ol>
     *
     * <p>【修复】原实现用了 {@code rnd.fork()}（内部消耗 **两次** nextLong），
     * 而原版只消耗**一次** —— 导致此后所有点的 RNG 序列整体错位。
     * 同时原实现把"取半径抖动"放在推进**之前**，与原版（放在最后）次序相反。
     */
    private Set<Long> generate(int dimOrdinal, long seed) {
        Set<Long> out = new HashSet<>();
        if (count == 0) return out;
        RandomSource rnd = Boolean.getBoolean("charun.legacyStrongholdRng")
                ? new com.CharunCore.server.world.gen.XoroshiroRandomSource(seed)
                : new LegacyRandomSource(seed);

        // 初始点：角度 + 半径抖动
        double angle = rnd.nextDouble() * Math.PI * 2.0;
        double dist = (4.0 * distance) + (rnd.nextDouble() - 0.5) * (distance * 2.5);

        int ringIdx = 0;          // 本环已放个数
        int ringNum = 0;          // 当前环号
        int ringMax = spread;     // 本环点数上限（原版 spread=3）

        for (int index = 0; index < count; index++) {
            int nx = (int) Math.round(Math.cos(angle) * dist);
            int nz = (int) Math.round(Math.sin(angle) * dist);

            // 群系搜索：消耗一次 nextLong 作为独立搜索 RNG 的种子（1.20+ 行为）
            RandomSource searchRnd = Boolean.getBoolean("charun.legacyStrongholdRng")
                    ? new com.CharunCore.server.world.gen.XoroshiroRandomSource(rnd.nextLong())
                    : new LegacyRandomSource(rnd.nextLong());
            int[] snapped = findBiomeHorizontal(dimOrdinal, nx * 16 + 8, nz * 16 + 8, 112, searchRnd);
            if (snapped != null) {
                out.add(chunkKey(snapped[0] >> 4, snapped[1] >> 4));
            } else {
                out.add(chunkKey(nx, nz));
            }

            // 推进到下一个点
            ringIdx++;
            angle += Math.PI * 2.0 / (double) ringMax;
            if (ringIdx == ringMax) {
                ringNum++;
                ringIdx = 0;
                ringMax += 2 * ringMax / (ringNum + 1);
                if (ringMax > count - index) ringMax = count - index;
                angle += rnd.nextDouble() * Math.PI * 2.0;
            }
            dist = (4.0 * distance) + (6.0 * ringNum * distance)
                 + (rnd.nextDouble() - 0.5) * (distance * 2.5);
        }
        return out;
    }

    /**
     * 原版 {@code BiomeSource.findBiomeHorizontal}（1.18+ 分支）：
     * **完整方形区域**扫描 {@code j,i ∈ [-radius, +radius]}（每步 1 quart = 4 方块），
     * 命中偏好群系时用**水库抽样**等概率保留一个。
     *
     * <p>【修复】原实现写成 {@code for (int i = q9; i <= q9; i += 1)}，只扫最外圈一层，
     * 中间区域全部跳过 —— 与 vanilla 语义不符。Cubiomes 逆向（finders.c `locateBiome`
     * 的 MC_1_18+ 分支）确认原版是**完整方形**遍历：
     * <pre>
     *   for (j = -radius; j &lt;= radius; j++)
     *     for (i = -radius; i &lt;= radius; i++) { ...sampleBiomeNoise... }
     * </pre>
     * 且注意遍历顺序是 (i 内层、从负到正)，水库抽样用 {@code found+1}。
     *
     * <p>radius 的方块→quart 换算：{@code q9 = 112 >> 2 = 28}，故方形边长 57×57 quart。
     */
    private int[] findBiomeHorizontal(int dimOrdinal, int blockX, int blockZ, int rangeBlocks, RandomSource rnd) {
        RingBiomeResolver r = resolverFor(dimOrdinal);
        if (r == null) return null;
        Set<Integer> biased = preferredBiomes();
        if (biased.isEmpty()) return null;
        int q7 = blockX >> 2;
        int q8 = blockZ >> 2;
        int q9 = rangeBlocks >> 2;
        int[] pair = null;
        int found = 0;
        // 原版: 外层 j(quart z), 内层 i(quart x), 完整方形, 步长 1 quart
        for (int j = -q9; j <= q9; j++) {
            for (int i = -q9; i <= q9; i++) {
                int qx = q7 + i;
                int qz = q8 + j;
                if (!biased.contains(r.biomeAtQuart(qx, 0, qz))) continue;
                if (found == 0 || rnd.nextInt(found + 1) == 0) {
                    pair = new int[]{qx << 2, qz << 2};
                }
                found++;
            }
        }
        return pair;
    }

    private synchronized Set<Integer> preferredBiomes() {
        if (preferredBiomeIds != null) return preferredBiomeIds;
        Set<Integer> ids = new HashSet<>();
        try (FileInputStream fis = new FileInputStream(
                "json/minecraft/tags/worldgen/biome/" + strip(preferredBiomesTag) + ".json");
             InputStreamReader reader = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
            JsonArray values = json.getAsJsonArray("values");
            for (JsonElement e : values) {
                String name = e.getAsString();
                if (name.startsWith("#")) continue;
                name = strip(name);
                int id = RegistryHelper.biomeNameToId(name);
                if (id >= 0) ids.add(id);
            }
        } catch (Exception ignored) {
        }
        preferredBiomeIds = ids;
        return ids;
    }

    private static String strip(String s) {
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }
}
