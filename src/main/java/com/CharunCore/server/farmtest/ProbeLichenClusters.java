package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * #119 诊断：`glow_lichen` 157.3% 是「**簇太多**」（基础放置过量）还是「**簇太大**」（扩散过量）。
 *
 * <p>324 区块实测：`glow_lichen` 真值 866 / 我方 1362（157.3%）；
 * 关掉扩散（`-Dcharun.mfNoSpread=true`）我方 **969（111.9%）** ⇒ 扩散贡献 **393 块（40%）**。
 *
 * <p>做法：按 6 邻接把同方块连成簇，统计 ① 簇数 ② 平均簇大小 ③ 簇大小分布。
 * <ul>
 *   <li>簇数接近、簇更大 ⇒ 扩散过量（`spreadAll` 单步近似之外还有别的放大）</li>
 *   <li>簇数明显偏多 ⇒ 基础放置过量（`placeGrowth` / `place` 的入口判据）</li>
 * </ul>
 *
 * <p>用法：{@code ProbeLichenClusters [chunks=18] [seed=1234567] [start=-18]}
 */
public final class ProbeLichenClusters {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 18;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = args.length > 2 ? Integer.parseInt(args[2]) : -n;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        long[] tStat = new long[4];   // blocks, clusters, maxSize, singletons
        long[] oStat = new long[4];
        int chunks = 0;
        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth;
                try { truth = decode(tn); } catch (Throwable t) { continue; }
                Chunk ours = gen.generate(cx, cz);
                chunks++;
                analyze(positions(truth, "glow_lichen"), tStat);
                analyze(oursPositions(ours, "glow_lichen"), oStat);
            }
        }
        System.out.println("=== glow_lichen 簇统计（区块 " + chunks + "）===");
        System.out.printf("  %-10s %10s %10s %10s %10s%n", "", "方块数", "簇数", "平均簇大小", "孤立块");
        row("真值", tStat);
        row("我方", oStat);
        System.out.flush();
        System.exit(0);
    }

    private static void row(String who, long[] s) {
        System.out.printf("  %-10s %10d %10d %10.2f %10d%n", who, s[0], s[1],
            s[1] == 0 ? 0.0 : (double) s[0] / s[1], s[3]);
    }

    /** 6 邻接连通分量统计。 */
    private static void analyze(Set<Long> all, long[] out) {
        Set<Long> seen = new HashSet<>();
        for (long k : all) {
            if (!seen.add(k)) continue;
            int size = 0;
            ArrayDeque<Long> q = new ArrayDeque<>();
            q.add(k);
            while (!q.isEmpty()) {
                long c = q.poll();
                size++;
                int x = unx(c), y = uny(c), z = unz(c);
                for (int[] d : new int[][]{{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}}) {
                    long nk = key(x + d[0], y + d[1], z + d[2]);
                    if (all.contains(nk) && seen.add(nk)) q.add(nk);
                }
            }
            out[1]++;
            if (size > out[2]) out[2] = size;
            if (size == 1) out[3]++;
        }
        out[0] += all.size();
    }

    private static Set<Long> positions(Map<Integer, int[]> secs, String name) {
        Set<Long> out = new HashSet<>();
        for (Map.Entry<Integer, int[]> e : secs.entrySet()) {
            int secY = e.getKey();
            int[] blocks = e.getValue();
            for (int i = 0; i < blocks.length; i++) {
                if (blocks[i] == 0) continue;
                if (!name.equals(base(blocks[i]))) continue;
                out.add(key(i & 15, (secY << 4) + ((i >> 8) & 15), (i >> 4) & 15));
            }
        }
        return out;
    }

    private static Set<Long> oursPositions(Chunk c, String name) {
        Set<Long> out = new HashSet<>();
        for (int y = -64; y < 200; y++)
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++) {
                    int st = c.getBlock(x, y, z);
                    if (st == 0) continue;
                    if (!name.equals(base(st))) continue;
                    out.add(key(x, y, z));
                }
        return out;
    }

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return null;
        if (nm.contains("[")) nm = nm.substring(0, nm.indexOf('['));
        if (nm.startsWith("minecraft:")) nm = nm.substring(10);
        return nm;
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0xFFFF) << 40) | ((long) (y & 0xFFFFF) << 16) | (z & 0xFFFF);
    }

    private static int unx(long k) { return (int) (k >> 40) & 0xFFFF; }
    private static int uny(long k) { return (int) ((k >> 16) & 0xFFFFF); }
    private static int unz(long k) { return (int) k & 0xFFFF; }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = com.CharunCore.server.worldgen.WorldgenParityAudit.class
                .getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private ProbeLichenClusters() {}
}
