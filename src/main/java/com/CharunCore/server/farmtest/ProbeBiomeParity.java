package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.biome.BiomeManager;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * #46 群系图（colBiome）与真值的逐列一致性度量。
 *
 * <p>两个口径：
 * <ul>
 *   <li>{@link #measure} —— 我方 fuzzy {@code BiomeManager} @ {@code max(topSolidY, SEA_LEVEL)}
 *       vs 真值**存储**数组（非 fuzzy）。两者本就不同口径，上限 &lt; 100%。</li>
 *   <li>{@link #measureDirect} —— 直接 {@code getNoiseBiome(quart)}，不经 fuzzy 抖动，
 *       用来把「群系源本身是否对」与「fuzzy 的 y 选择」分开。</li>
 * </ul>
 */
public final class ProbeBiomeParity {

    public static final class Result {
        public int cols;
        public int same;
        public final Map<String, Integer> pairs = new LinkedHashMap<>();
        public double rate() { return cols == 0 ? 0.0 : (double) same / cols; }
    }

    /** @param direct true = 同口径（直接 quart 查询）；false = fuzzy 口径 */
    public static Result measure(int chunks, boolean direct) {
        return measure(chunks, 0, direct);
    }

    /** 同口径（直接 quart 查询）重载，签名与 {@link #measure(int, boolean)} 一致。 */
    public static Result measureDirect(int chunks, boolean direct) {
        return measure(chunks, 0, true);
    }

    public static Result measure(int chunks, int start, boolean direct) {
        BlockStateHelper.init();
        Result r = new Result();
        File region = resolveTruthRegion();
        if (region == null) return r;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        // fuzzy 口径需要 `BiomeManager`（带 fiddled distance 抖动）；DRCG 的
        // `featureBiomeManager()` 是私有的，用反射取（避免为测试改生产可见性）。
        com.CharunCore.server.worldgen.biome.BiomeManager fuzzyMgr = null;
        try {
            java.lang.reflect.Method m = DensityRouterChunkGenerator.class
                .getDeclaredMethod("featureBiomeManager");
            m.setAccessible(true);
            fuzzyMgr = (com.CharunCore.server.worldgen.biome.BiomeManager) m.invoke(gen);
        } catch (Throwable ignored) {
        }
        for (int cx = start; cx < start + chunks; cx++) {
            for (int cz = start; cz < start + chunks; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                int[] truth = decodeBiomes(tn);
                if (truth == null) continue;
                Chunk ours = gen.generate(cx, cz);
                // ★ 逐**方块列**（16×16 = 256 列/区块）而非 4×4：原版口径就是逐列，
                //   且用例的自检阈值（≥8000）按 36 区块 × 256 = 9216 设计。
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int qx = lx >> 2, qz = lz >> 2;
                        // 真值存储数组：该 4×4 cell 里最高一层有记录的群系
                        int tb = -1;
                        for (int qy = 3; qy >= 0; qy--) {
                            int b = truth[(qy << 4) | (qz << 2) | qx];
                            if (b >= 0) { tb = b; break; }
                        }
                        if (tb < 0) continue;
                        // 我方：该列地表群系。
                        // ★ `Chunk.getBiome(rx, rz)`（逐列版）读的 `biomePerColumn` 从未被
                        //   DRCG 填充（它只写 4×4×4 buffer），恒回 BIOME_PLAINS ⇒ 必须走
                        //   4×4×4 buffer 版 `getBiome(rx, y, rz)`（内部 >>2 映射到 cell）。
                        //   y 用该列地表高度（对齐原版注释的 max(topSolidY, SEA_LEVEL)）。
                        int tsy = topSolidY(ours, lx, lz);
                        int y = Math.max(tsy, 63);
                        // direct = 不经 fuzzy 抖动的 quart 直查（4×4×4 buffer）；
                        // fuzzy  = `BiomeManager.getBiome`（带 fiddled distance）。
                        int ob = (direct || fuzzyMgr == null)
                            ? ours.getBiome(lx, y, lz)
                            : fuzzyMgr.getBiome(cx * 16 + lx, y, cz * 16 + lz);
                        r.cols++;
                        if (tb == ob) { r.same++; continue; }
                        String key = RegistryHelper.biomeIdToName(ob) + " -> "
                            + RegistryHelper.biomeIdToName(tb);
                        r.pairs.merge(key, 1, Integer::sum);
                    }
                }
            }
        }
        return r;
    }

    /**
     * 真值 NBT 的群系数：<b>每个 section 各有一份</b> {@code sections[i].biomes = {palette, data}}。
     *
     * <p>结构（1.21 格式，实测 dump 确认）：
     * <ul>
     *   <li>{@code sections[i].Y} = section 的 Y 索引（0 = 方块 y 0..15）；</li>
     *   <li>{@code palette} = <b>字符串名</b>列表（如 {@code "minecraft:taiga"}），不是 int；</li>
     *   <li>{@code data} = long[]，每项 {@code ceil(log2(palette.size()))} 位，
     *       索引 {@code (qyLocal << 4) | (qz << 2) | qx}（YZX，64 项）。</li>
     * </ul>
     *
     * @return {@code int[64]}（按 (qy&lt;&lt;4)|(qz&lt;&lt;2)|qx 索引，值 = 我方 biome id，-1 = 无效）；
     *         或 {@code null}（一个都没解出来）。取的是**最高**有有效 palette 的 section。
     */
    /** 该列最高非空气方块的 y（地表高度）。 */
    private static int topSolidY(Chunk c, int lx, int lz) {
        for (int y = 319; y >= -64; y--) {
            if (c.getBlock(lx, y, lz) != 0) return y;
        }
        return 63;
    }

    private static int[] decodeBiomes(NbtMap chunk) {
        Object secs = chunk.get("sections");
        if (!(secs instanceof java.util.List<?> sl)) return null;
        // sectionY -> 该 section 的 64 项 biome id
        java.util.TreeMap<Integer, int[]> bySection = new java.util.TreeMap<>();
        for (Object so : sl) {
            if (!(so instanceof NbtMap sm)) continue;
            Object yo = sm.get("Y");
            if (!(yo instanceof Number yn)) continue;
            int sy = yn.intValue();
            Object bo = sm.get("biomes");
            if (!(bo instanceof NbtMap b)) continue;
            Object palO = b.get("palette");
            if (!(palO instanceof java.util.List<?> pl) || pl.isEmpty()) continue;
            int[] pal = new int[pl.size()];
            for (int i = 0; i < pl.size(); i++) {
                Object o = pl.get(i);
                String nm = o == null ? null : String.valueOf(o);
                int id = nm == null ? -1
                    : RegistryHelper.biomeNameToId(nm.replace("minecraft:", ""));
                pal[i] = id;
            }
            int[] ids = new int[64];
            java.util.Arrays.fill(ids, -1);
            Object dataO = b.get("data");
            if (dataO instanceof long[] dl && dl.length > 0 && pal.length > 1) {
                int bits = 32 - Integer.numberOfLeadingZeros(pal.length - 1);
                if (bits < 1) bits = 1;
                int perLong = 64 / bits;
                if (perLong < 1) perLong = 1;
                long mask = (1L << bits) - 1L;
                for (int i = 0; i < 64; i++) {
                    int shift = (i % perLong) * bits;
                    int idx = (int) ((dl[i / perLong] >>> shift) & mask);
                    ids[i] = (idx >= 0 && idx < pal.length) ? pal[idx] : -1;
                }
            } else if (pal.length == 1) {
                java.util.Arrays.fill(ids, pal[0]);
            }
            bySection.put(sy, ids);
        }
        if (bySection.isEmpty()) return null;
        // 取最高 section（最接近地表）
        return bySection.lastEntry().getValue();
    }

    private static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private ProbeBiomeParity() {}
}
