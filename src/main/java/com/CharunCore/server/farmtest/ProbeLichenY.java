package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.lang.reflect.Method;
import java.util.Map;

/**
 * 【#99 诊断】`glow_lichen` 的落点**相对地表深度**分布（我方 vs 真值）。
 *
 * <p>`glow_lichen` 的 placed_feature 里有
 * {@code surface_relative_threshold_filter(heightmap=OCEAN_FLOOR_WG, max_inclusive=-13)}，
 * 语义是"只在**地表以下 13 格或更深**才放"。若我方该过滤器失效，落点会明显偏向浅层。
 *
 * <p>输出：按 {@code y - 该列最高非空气 y}（≤0）分桶的计数。真值应几乎全部 ≤ -13。
 */
public final class ProbeLichenY {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 5;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        int[] oursBuckets = new int[40];      // 桶 0 = 地表(-0) 到 39 = 更深
        int[] truthBuckets = new int[40];
        long oursTotal = 0, truthTotal = 0, chunks = 0;

        for (int cx = -n; cx < 0; cx++) {
            for (int cz = -n; cz < 0; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth;
                try { truth = decode(tn); } catch (Throwable t) { continue; }
                Chunk ours = gen.generate(cx, cz);
                chunks++;

                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        // 真值列：最高非空气 y
                        int tSurf = Integer.MIN_VALUE, oSurf = Integer.MIN_VALUE;
                        for (int y = 199; y >= -64; y--) {
                            int t = truthBlock(truth, y, lx, lz);
                            if (tSurf == Integer.MIN_VALUE && !isAir(t)) tSurf = y;
                            if (oSurf == Integer.MIN_VALUE && !isAir(ours.getBlock(lx, y, lz))) oSurf = y;
                        }
                        if (tSurf == Integer.MIN_VALUE) tSurf = -64;
                        if (oSurf == Integer.MIN_VALUE) oSurf = -64;
                        for (int y = -64; y < 200; y++) {
                            if ("glow_lichen".equals(base(truthBlock(truth, y, lx, lz)))) {
                                truthTotal++;
                                int d = tSurf - y;
                                truthBuckets[Math.min(39, Math.max(0, d))]++;
                            }
                            if ("glow_lichen".equals(base(ours.getBlock(lx, y, lz)))) {
                                oursTotal++;
                                int d = oSurf - y;
                                oursBuckets[Math.min(39, Math.max(0, d))]++;
                            }
                        }
                    }
                }
            }
        }

        System.out.println("=== glow_lichen 相对地表深度分布 (" + chunks + " 区块) ===");
        System.out.printf("总数: 真值=%d  我方=%d%n", truthTotal, oursTotal);
        System.out.printf("%-12s %8s %8s%n", "深度 d", "真值", "我方");
        for (int i = 0; i < 40; i++) {
            if (truthBuckets[i] == 0 && oursBuckets[i] == 0) continue;
            System.out.printf("d=%-10d %8d %8d%n", i, truthBuckets[i], oursBuckets[i]);
        }
        long oursShallow = 0, truthShallow = 0;
        for (int i = 0; i < 13; i++) { oursShallow += oursBuckets[i]; truthShallow += truthBuckets[i]; }
        System.out.printf("★ 浅层(d<13): 真值 %d (%.1f%%)  我方 %d (%.1f%%)%n",
            truthShallow, 100.0 * truthShallow / Math.max(1, truthTotal),
            oursShallow, 100.0 * oursShallow / Math.max(1, oursTotal));
        System.out.flush();
        System.exit(0);
    }

    private static int truthBlock(Map<Integer, int[]> truth, int y, int lx, int lz) {
        int[] sec = truth.get(y >> 4);
        return sec == null ? 0 : sec[((y & 15) << 8) | (lz << 4) | lx];
    }

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return st == 0 ? "air" : null;
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private static boolean isAir(int st) {
        String nm = base(st);
        return st == 0 || nm == null || "air".equals(nm) || "cave_air".equals(nm);
    }

    private static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) throws Exception {
        Method m = WorldgenParityAudit.class.getDeclaredMethod("decode", NbtMap.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
        return r;
    }

    private ProbeLichenY() { }
}
