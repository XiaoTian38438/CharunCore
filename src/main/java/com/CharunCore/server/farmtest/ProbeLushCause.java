package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.biome.Climate;
import com.CharunCore.server.worldgen.biome.MultiNoiseBiomeSource;
import com.CharunCore.server.worldgen.biome.OverworldBiomeBuilder;
import com.CharunCore.server.worldgen.density.NoiseRouter;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * #115 诊断：定位「y=0 多出 `lush_caves`」到底是**气候采样**错还是**搜索**错。
 *
 * <p>前置结论（已排除）：`OverworldBiomeBuilder` 的 7593 条参数表与原版 jar 导出**逐行完全一致**
 * （`ProbeBiomeParams`）。所以问题只能在 ①气候六元组取值 ②RTree 搜索 ③群系填充的 y 约定。
 *
 * <p>做法：扫真值 region，找出「真值 ≠ 我方 且 我方 == lush_caves」的列，
 * 打印该 quart 的六个气候值、我方选择、以及**全部 7593 条候选里 fitness 最小的前 5 名**
 * —— 如果 lush 是**严格**最优（fitness 明显小于第二名），说明气候值与"该位置本该是 taiga"矛盾，
 * 嫌疑指向气候采样；如果是**近平局**，则嫌疑指向 RTree 的近似搜索/插入顺序。
 *
 * <p>用法：{@code ProbeLushCause [chunks=6] [seed=1234567]}
 */
public final class ProbeLushCause {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);

        // 气候采样器：直接借用生成器内部路由
        java.lang.reflect.Field fRouter = null;
        try {
            fRouter = DensityRouterChunkGenerator.class.getDeclaredField("router");
            fRouter.setAccessible(true);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        NoiseRouter router;
        try {
            router = (NoiseRouter) fRouter.get(gen);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        MultiNoiseBiomeSource src = new MultiNoiseBiomeSource();
        Climate.Sampler sampler = src.createSampler(router);
        List<SimpleEntry<Climate.ParameterPoint, Integer>> table = OverworldBiomeBuilder.buildParameters();
        // 同一张表的两个搜索实现：RTree（原版路径）vs 暴力最近邻（数学最优解）
        Climate.ParameterList<Integer> pl = new Climate.ParameterList<>(table);

        int found = 0;
        for (int cx = -n; cx < 0; cx++) {
            for (int cz = -n; cz < 0; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Chunk ours = gen.generate(cx, cz);
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        String o = shortName(ours.getBiome(lx, 0, lz));
                        if (!"lush_caves".equals(o)) continue;
                        String t = truthBiome(tn, lx, 0, lz);
                        if (t == null || t.equals(o)) continue;
                        found++;
                        int bx = (cx << 4) + lx;
                        int bz = (cz << 4) + lz;
                        Climate.TargetPoint tp = sampler.sample(bx >> 2, 0, bz >> 2);
                        System.out.println("--- 列 (" + bx + ",0," + bz + ")  真值=" + t + "  我方=" + o
                            + "  quart=(" + (bx >> 2) + ",0," + (bz >> 2) + ")");
                        System.out.printf("    T=%.4f H=%.4f C=%.4f E=%.4f D=%.4f W=%.4f%n",
                            unq(tp.temperature()), unq(tp.humidity()), unq(tp.continentalness()),
                            unq(tp.erosion()), unq(tp.depth()), unq(tp.weirdness()));
                        List<SimpleEntry<Long, String>> ranked = new ArrayList<>();
                        for (SimpleEntry<Climate.ParameterPoint, Integer> e : table) {
                            ranked.add(new SimpleEntry<>(e.getKey().fitness(tp), shortName(e.getValue())));
                        }
                        ranked.sort(Comparator.comparingLong(SimpleEntry::getKey));
                        for (int i = 0; i < 5; i++) {
                            System.out.printf("      #%d fitness=%d  %s%n", i, ranked.get(i).getKey(), ranked.get(i).getValue());
                        }
                        // 同列纵向对比：群系源在 qy 上的取值 vs 区块里实际存的值
                        if (found <= 2) {
                            for (int qy = -16; qy <= 8; qy++) {
                                int by = qy << 2;
                                Climate.TargetPoint t2 = sampler.sample(bx >> 2, qy, bz >> 2);
                                int srcB = src.getBiome(bx >> 2, qy, bz >> 2, sampler);
                                int chunkB = ours.getBiome(lx, by, lz);
                                System.out.printf("      y=%4d  D=%.4f H=%.4f  src=%-14s chunk=%-14s idx=%-14s brute=%-14s%n",
                                    by, unq(t2.depth()), unq(t2.humidity()), shortName(srcB), shortName(chunkB),
                                    shortName(pl.findValueIndex(t2)), shortName(pl.findValueBruteForce(t2)));
                            }
                        }
                    }
                }
            }
        }
        System.out.println("命中 lush_caves 偏差列 = " + found);
        System.out.flush();
        System.exit(0);
    }

    private static float unq(long l) { return l / 10000.0f; }

    private static String shortName(int id) {
        String n = RegistryHelper.biomeIdToName(id);
        if (n == null) return "#" + id;
        return n.startsWith("minecraft:") ? n.substring(10) : n;
    }

    private static String truthBiome(NbtMap chunk, int lx, int y, int lz) {
        Object secs = chunk.get("sections");
        if (!(secs instanceof List<?> list)) return null;
        // ★★★ sections[].Y 是**绝对截面坐标**（本世界 -4..19），不是从 minY 起的序号。
        //   旧写法 (y+64)>>4 会把 y=0 读成 Y=4（= 方块 y 64..79），整轮对比全部错层。
        int wantY = y >> 4;
        for (Object o : list) {
            if (!(o instanceof NbtMap sec)) continue;
            Object yy = sec.get("Y");
            if (!(yy instanceof Number yn) || yn.intValue() != wantY) continue;
            Object bio = sec.get("biomes");
            if (!(bio instanceof NbtMap bm)) return null;
            if (!(bm.get("palette") instanceof List<?> pal) || pal.isEmpty()) return null;
            if (pal.size() == 1) return shortNameOf(pal.get(0));
            Object dataObj = bm.get("data");
            if (!(dataObj instanceof long[] data) || data.length == 0) return shortNameOf(pal.get(0));
            int bits = Math.max(1, 32 - Integer.numberOfLeadingZeros(pal.size() - 1));
            int perLong = 64 / bits;
            // ★★★ 坑 2：biomes 容器是 **4x4x4 = 64 项**（quart 粒度），索引是
            //   (qy<<4)|(qz<<2)|qx。旧写法用 16x16x16 的方块索引 (y&15)<<8|(lz<<4)|lx，
            //   绝大多数列越界后落到 pal.get(0)，于是"真值分布"退化成"pal[0] 的占比"。
            int idx = ((((y & 15) >> 2) << 4) | (((lz & 15) >> 2) << 2) | ((lx & 15) >> 2));
            int li = idx / perLong;
            if (li >= data.length) return shortNameOf(pal.get(0));
            int v = (int) ((data[li] >>> ((idx % perLong) * bits)) & ((1L << bits) - 1));
            return v < pal.size() ? shortNameOf(pal.get(v)) : shortNameOf(pal.get(0));
        }
        return null;
    }

    private static String shortNameOf(Object q) {
        String nm = String.valueOf(q);
        return nm.startsWith("minecraft:") ? nm.substring(10) : nm;
    }

    private static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private ProbeLushCause() {}
}
