package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * #115 诊断：地表群系 84% 一致率的那 16% 到底是「**空间平移**」还是「**边界判据不同**」。
 *
 * <p>线索：不一致组合的计数**严格对称**（`taiga→beach` 464 / `beach→taiga` 464，
 * `river→taiga` 320 / `taiga→river` 320，`river→beach` 144 / `beach→river` 144），
 * 且各群系**总列数完全相同**。对称交换 + 总量相等，最像"整张群系图被平移了"，
 * 而不是"边界条件写错"（后者会破坏对称性）。
 *
 * <p>做法：对每个平移量 (dx,dz) 统计 `truth(lx,lz) == ours(lx+dx, lz+dz)` 的命中率，
 * 找出最优平移。若 (0,0) 就是最优，则排除平移假设，问题在判据/采样值。
 *
 * <p>用法：{@code ProbeBiomeShift [chunks=6] [seed=1234567] [y=0]}
 */
public final class ProbeBiomeShift {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int y = args.length > 2 ? Integer.parseInt(args[2]) : 0;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);

        // 载入一个 (n*16 + 32) 宽的缓冲区：ours 需要能访问到平移后的列
        int W = n * 16;
        int PAD = 8;
        String[][] truth = new String[W][W];
        String[][] ours = new String[W + 2 * PAD][W + 2 * PAD];
        int chunks = 0;

        for (int cx = -n; cx < 0; cx++) {
            for (int cz = -n; cz < 0; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                chunks++;
                Chunk oc = gen.generate(cx, cz);
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int gx = (cx + n) * 16 + lx;
                        int gz = (cz + n) * 16 + lz;
                        truth[gx][gz] = truthBiome(tn, lx, y, lz);
                        ours[gx + PAD][gz + PAD] = shortName(oc.getBiome(lx, y, lz));
                    }
                }
            }
        }

        System.out.println("=== 群系图平移扫描（区块 " + chunks + ", y=" + y + ", 格 " + W + "x" + W + "）===");
        System.out.printf("  %-10s %10s %10s%n", "shift(dx,dz)", "采样列", "一致率");
        Map<String, Integer> rank = new LinkedHashMap<>();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                long tot = 0, same = 0;
                for (int gx = PAD; gx < W + PAD; gx++) {
                    for (int gz = PAD; gz < W + PAD; gz++) {
                        String t = truth[gx - PAD][gz - PAD];
                        String o = ours[gx + dx][gz + dz];
                        if (t == null || o == null) continue;
                        tot++;
                        if (t.equals(o)) same++;
                    }
                }
                if (tot == 0) continue;
                rank.put(String.format("(%+d,%+d)", dx, dz), (int) (10000L * same / tot));
            }
        }
        rank.entrySet().stream()
            .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
            .limit(10)
            .forEach(e -> System.out.printf("  %-10s %10s %9.2f%%%n", e.getKey(), "", e.getValue() / 100.0));

        // 原始（0,0）的混淆矩阵
        Map<String, Integer> pairs = new TreeMap<>();
        for (int gx = 0; gx < W; gx++) {
            for (int gz = 0; gz < W; gz++) {
                String t = truth[gx][gz];
                String o = ours[gx + PAD][gz + PAD];
                if (t == null || o == null) continue;
                if (!t.equals(o)) pairs.merge(t + " -> " + o, 1, Integer::sum);
            }
        }
        System.out.println("--- (0,0) 不一致组合 ---");
        pairs.forEach((k, v) -> System.out.printf("  %-40s %6d%n", k, v));

        System.out.flush();
        System.exit(0);
    }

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

    private ProbeBiomeShift() {}
}
