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
import java.util.Map;
import java.util.TreeMap;

/**
 * #114 诊断：**地下三维群系**是否与原版一致。
 *
 * <p>动机：324 区块对拍里有一组同时指向"地下群系"的偏差 ——
 * `moss_block` **184.1%**、`big_dripleaf` **325%**、`pointed_dripstone` 真值 **0** / 我方 **84**。
 * 这三样分别来自繁茂洞穴（`lush_caves`）与滴水石洞穴（`dripstone_caves`）。
 * 若我方 3D 群系在这些深度上与原版不同，就会整片多放/少放，且**与特征实现无关**。
 *
 * <p>做法：直接解真值区块 NBT 里 `sections[Y].biomes`（palette 是**字符串**数组 +
 * 位压缩 data），取若干深度层逐列比对。
 *
 * <p>用法：{@code ProbeBiome3D [chunks=6] [seed=1234567]}
 */
public final class ProbeBiome3D {

    /** 采样深度层（世界坐标 y）。 */
    private static final int[] LEVELS = {60, 20, 0, -20, -40, -60};

    /**
     * 【红测开关】复现修 bug 前的两个解码错误，用来证明本用例有判别力：
     * ① `sections[].Y` 当"从 minY 起的序号"（正确是**绝对截面坐标**）；
     * ② `biomes` 容器当 16x16x16 方块索引（正确是 **4x4x4 = 64 项**）。
     */
    private static final boolean LEGACY = Boolean.getBoolean("charun.legacyBiomeProbe");

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = args.length > 2 ? Integer.parseInt(args[2]) : -n;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);

        long[] total = new long[LEVELS.length];
        long[] same = new long[LEVELS.length];
        Map<String, Integer> pairs = new TreeMap<>();
        Map<String, Integer> oursDist = new TreeMap<>();
        Map<String, Integer> truthDist = new TreeMap<>();
        int chunks = 0;

        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Chunk ours = gen.generate(cx, cz);
                chunks++;
                for (int li = 0; li < LEVELS.length; li++) {
                    int y = LEVELS[li];
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            String t = truthBiome(tn, lx, y, lz);
                            String o = shortName(ours.getBiome(lx, y, lz));
                            if (t == null) continue;
                            total[li]++;
                            oursDist.merge(o, 1, Integer::sum);
                            truthDist.merge(t, 1, Integer::sum);
                            if (t.equals(o)) same[li]++;
                            else pairs.merge("y=" + y + "  " + t + " -> " + o, 1, Integer::sum);
                        }
                    }
                }
            }
        }

        System.out.println("=== 地下三维群系对拍（区块 " + chunks + ", seed=" + seed + "）===");
        System.out.printf("  %-6s %10s %10s %8s%n", "y", "采样列", "一致", "一致率");
        for (int li = 0; li < LEVELS.length; li++) {
            System.out.printf("  %-6d %10d %10d %7s%%%n", LEVELS[li], total[li], same[li],
                total[li] == 0 ? "n/a" : String.format("%.2f", 100.0 * same[li] / total[li]));
        }
        System.out.println("--- 我方群系分布 ---");
        for (var e : oursDist.entrySet()) System.out.printf("  %-28s %8d%n", e.getKey(), e.getValue());
        System.out.println("--- 真值群系分布 ---");
        for (var e : truthDist.entrySet()) System.out.printf("  %-28s %8d%n", e.getKey(), e.getValue());
        System.out.println("--- 不一致组合（真值 -> 我方，前 25 条）---");
        int shown = 0;
        for (var e : pairs.entrySet()) {
            if (shown++ >= 25) { System.out.println("  ..."); break; }
            System.out.printf("  %-56s %8d%n", e.getKey(), e.getValue());
        }
        // ── 判定：每个有效深度层都必须 100% 一致（本区真值档覆盖 6 层 × 9216 列）
        boolean pass = true;
        for (int li = 0; li < LEVELS.length; li++) {
            if (total[li] == 0) { pass = false; continue; }
            if (same[li] != total[li]) pass = false;
        }
        if (chunks == 0) pass = false;
        System.out.println("结果: " + (pass ? "PASS" : "FAIL")
            + "（逐层 100% 一致才 PASS；LEGACY=" + LEGACY + "）");
        System.out.flush();
        System.exit(pass ? 0 : 1);
    }

    /**
     * 真值区块在 (lx,y,lz) 的群系名。
     *
     * <p>★★★ 坑：`biomes.palette` 的元素是**字符串**（`"minecraft:taiga"`），不是数字 id
     * （`block_states.palette` 才是数字）。data 是位压缩 long 数组，
     * 每 long 存 `64/bits` 个值，`bits = max(1, ceil(log2(paletteSize)))`。
     */
    static String truthBiome(NbtMap chunk, int lx, int y, int lz) {
        Object secs = chunk.get("sections");
        if (!(secs instanceof java.util.List<?> list)) return null;
        // ★★★ sections[].Y 是**绝对截面坐标**（本世界 -4..19），不是从 minY 起的序号。
        //   旧写法 (y+64)>>4 会把 y=0 读成 Y=4（= 方块 y 64..79），整轮对比全部错层。
        int wantY = LEGACY ? ((y + 64) >> 4) : (y >> 4);
        for (Object o : list) {
            if (!(o instanceof NbtMap sec)) continue;
            Object yy = sec.get("Y");
            if (!(yy instanceof Number yn) || yn.intValue() != wantY) continue;
            Object bio = sec.get("biomes");
            if (!(bio instanceof NbtMap bm)) return null;
            if (!(bm.get("palette") instanceof java.util.List<?> pal) || pal.isEmpty()) return null;
            if (pal.size() == 1) return shortNameOf(pal.get(0));
            Object dataObj = bm.get("data");
            if (!(dataObj instanceof long[] data) || data.length == 0) return shortNameOf(pal.get(0));
            int bits = Math.max(1, 32 - Integer.numberOfLeadingZeros(pal.size() - 1));
            int perLong = 64 / bits;
            // ★★★ 坑 2：biomes 容器是 **4x4x4 = 64 项**（quart 粒度），索引是
            //   (qy<<4)|(qz<<2)|qx。旧写法用 16x16x16 的方块索引 (y&15)<<8|(lz<<4)|lx，
            //   绝大多数列越界后落到 pal.get(0)，于是"真值分布"退化成"pal[0] 的占比"。
            int idx = LEGACY
                ? (((y & 15) << 8) | (lz << 4) | lx)
                : ((((y & 15) >> 2) << 4) | (((lz & 15) >> 2) << 2) | ((lx & 15) >> 2));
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

    static String shortName(int id) {
        String n = RegistryHelper.biomeIdToName(id);
        if (n == null) return "#" + id;
        return n.startsWith("minecraft:") ? n.substring(10) : n;
    }

    static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private ProbeBiome3D() {}
}
