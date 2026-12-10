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
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 【#146】把 `moss_block` 按**六连通**聚成"片"，数**片数 / 每片体积**，真值 vs 我方。
 *
 * <p>动机：`moss_block` 182%（549 vs 301）已经定位到"`vegetation_patch` 片数/体积偏大"
 * （见 #145 的分阶段数据：17 次调用、约 2291 块实际铺设）。但"片数偏多"一直是**反推**出来的
 * （用总量 ÷ 单片体积估算），没有直接测过。本探针直接数连通块：
 * <ul>
 *   <li>若真值片数 ≈ 我方片数、但每片体积我方更大 ⇒ 问题在 `depth` / `xz_radius`；</li>
 *   <li>若片数我方明显更多 ⇒ 问题在"有多少次 patch 被接受"（`count`/`environment_scan`/`biome`）。</li>
 * </ul>
 *
 * <p>用法：{@code ProbeMossClusters [n] [seed] [start]}，默认 18 / 1234567 / -18。
 */
public final class ProbeMossClusters {

    private static final int Y_MIN = -64, Y_MAX = 64;

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 18;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = args.length > 2 ? Integer.parseInt(args[2]) : -n;
        File region = ProbeBiome3D.resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        int moss = BlockStateHelper.getDefault("moss_block");
        Set<Long> truth = new HashSet<>();
        Set<Long> ours = new HashSet<>();
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        int chunks = 0;
        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> t;
                try { t = decode(tn); } catch (Throwable e) { continue; }
                Chunk o = gen.generate(cx, cz);
                chunks++;
                for (int y = Y_MIN; y < Y_MAX; y++) {
                    int[] sec = t.get(y >> 4);
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int wx = (cx << 4) + lx, wz = (cz << 4) + lz;
                            if (sec != null && sec[((y & 15) << 8) | (lz << 4) | lx] == moss) {
                                truth.add(key(wx, y, wz));
                            }
                            if (o.getBlock(lx, y, lz) == moss) ours.add(key(wx, y, wz));
                        }
                    }
                }
            }
        }

        System.out.println("=== moss_block 连通簇（" + chunks + " 区块，y∈[" + Y_MIN + "," + Y_MAX + ")）===");
        report("真值", truth);
        report("我方", ours);
        System.out.println("  ★ 判据：片数差 ⇒ 接受率问题；每片体积差 ⇒ depth/xz_radius 问题。");
        System.exit(0);
    }

    private static void report(String who, Set<Long> set) {
        Set<Long> seen = new HashSet<>();
        java.util.List<Integer> sizes = new java.util.ArrayList<>();
        for (long k : set) {
            if (seen.contains(k)) continue;
            int size = 0;
            ArrayDeque<Long> q = new ArrayDeque<>();
            q.add(k);
            seen.add(k);
            while (!q.isEmpty()) {
                long c = q.poll();
                size++;
                int x = xOf(c), y = yOf(c), z = zOf(c);
                for (int d = 0; d < 6; d++) {
                    int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
                    long nk = key(nx, ny, nz);
                    if (set.contains(nk) && seen.add(nk)) q.add(nk);
                }
            }
            sizes.add(size);
        }
        sizes.sort((a, b) -> Integer.compare(b, a));
        double sum = 0;
        for (int s : sizes) sum += s;
        System.out.printf("%s: 块数=%d 片数=%d 平均片体积=%.1f%n",
            who, set.size(), sizes.size(), sizes.isEmpty() ? 0.0 : sum / sizes.size());
        StringBuilder sb = new StringBuilder("  最大的 12 片: ");
        for (int i = 0; i < Math.min(12, sizes.size()); i++) sb.append(sizes.get(i)).append(' ');
        System.out.println(sb);
        Map<Integer, Integer> hist = new HashMap<>();
        for (int s : sizes) hist.merge(s, 1, Integer::sum);
        StringBuilder h = new StringBuilder("  体积直方图(体积=片数): ");
        hist.entrySet().stream().sorted(Map.Entry.comparingByKey())
            .forEach(e -> h.append(e.getKey()).append('=').append(e.getValue()).append(' '));
        System.out.println(h);
    }

    private static final int[] DX = {1, -1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, 1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, 1, -1};

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (y & 0xFFF) << 26) | (z & 0x3FFFFFF);
    }

    private static int xOf(long k) {
        int v = (int) ((k >>> 38) & 0x3FFFFFF);
        return v >= 0x2000000 ? v - 0x4000000 : v;
    }

    private static int yOf(long k) {
        int v = (int) ((k >>> 26) & 0xFFF);
        return v >= 0x800 ? v - 0x1000 : v;
    }

    private static int zOf(long k) {
        int v = (int) (k & 0x3FFFFFF);
        return v >= 0x2000000 ? v - 0x4000000 : v;
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            Method m = WorldgenParityAudit.class.getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private ProbeMossClusters() {}
}
