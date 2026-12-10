package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * #116 诊断：`moss_block` 184% / `big_dripleaf` 325% 的**形态**归因。
 *
 * <p>324 区块实测只有 `moss_block` 301 → 554（+253）、`big_dripleaf` 4 → 13，
 * 而一个 `moss_patch` 的半径是 `uniform(4,7)+1` ⇒ 单个 patch ≈ π·6.5² ≈ 130 列。
 * 也就是说**差的是"多了一两个 patch"，不是"patch 大了一圈"**。
 *
 * <p>本探针按区块列出真值/我方的 `moss_block` 计数，并对有差异的区块打印
 * 每个**连通块**（6 邻接）的包围盒 —— 用包围盒尺寸区分三种可能：
 * ① 多出的 patch（包围盒与真值不重叠）；② patch 变大（包围盒更大）；
 * ③ patch 位置偏移（包围盒平移）。
 *
 * <p>用法：{@code ProbeMossPatch [chunks=18] [seed=1234567] [start=-18]}
 */
public final class ProbeMossPatch {

    private static final String WATCH = "moss_block";

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 18;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = args.length > 2 ? Integer.parseInt(args[2]) : -n;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        int watchId = BlockStateHelper.getDefault(WATCH);   // ★ blocks.json 里的 name **不带** minecraft: 前缀
        System.out.println("目标方块 " + WATCH + " stateId=" + watchId);

        List<int[]> diffs = new ArrayList<>();
        long tSum = 0, oSum = 0;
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
                int tc = countOf(truth, watchId);
                int oc = countBlocks(ours, watchId);
                tSum += tc; oSum += oc;
                if (tc != oc) diffs.add(new int[]{cx, cz, tc, oc});
            }
        }
        System.out.println("=== 区块 " + chunks + "  真值 " + tSum + "  我方 " + oSum + " ===");
        System.out.println("--- 有差异的区块（共 " + diffs.size() + "，前 20）---");
        int shown = 0;
        for (int[] d : diffs) {
            if (shown++ >= 20) { System.out.println("  ..."); break; }
            System.out.printf("  chunk (%d,%d)  真值=%d 我方=%d  差=%+d%n", d[0], d[1], d[2], d[3], d[3] - d[2]);
        }

        // 对前 3 个差异区块打印连通块包围盒
        for (int k = 0; k < Math.min(3, diffs.size()); k++) {
            int[] d = diffs.get(k);
            int cx = d[0], cz = d[1];
            NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
            Map<Integer, int[]> truth = decode(tn);
            Chunk ours = gen.generate(cx, cz);
            System.out.println("=== chunk (" + cx + "," + cz + ") 真值 " + d[2] + " / 我方 " + d[3] + " ===");
            System.out.println("  [真值] " + boxesOf(positions(truth, watchId)));
            System.out.println("  [我方] " + boxesOf(collectOurs(ours, watchId).keySet()));
        }
        System.out.flush();
        System.exit(0);
    }

    /** 6 邻接连通块的包围盒摘要：`n=块数 bbox=(x0..x1,y0..y1,z0..z1)`，取前 6 大块。 */
    private static String boxes(Map<Long, Integer> m, Integer id) {
        return boxesOf(new java.util.HashSet<>(m.keySet()));
    }

    private static String boxesOf(java.util.Set<Long> all) {
        List<String> out = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        List<int[]> sizes = new ArrayList<>();
        List<String> descs = new ArrayList<>();
        for (long k : all) {
            if (seen.contains(k)) continue;
            int[] bb = {Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE,
                        Integer.MAX_VALUE, Integer.MIN_VALUE};
            int cnt = 0;
            java.util.ArrayDeque<Long> q = new java.util.ArrayDeque<>();
            q.add(k); seen.add(k);
            while (!q.isEmpty()) {
                long c = q.poll();
                int x = unx(c), y = uny(c), z = unz(c);
                cnt++;
                bb[0] = Math.min(bb[0], x); bb[1] = Math.max(bb[1], x);
                bb[2] = Math.min(bb[2], y); bb[3] = Math.max(bb[3], y);
                bb[4] = Math.min(bb[4], z); bb[5] = Math.max(bb[5], z);
                for (int[] dd : new int[][]{{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}}) {
                    long nk = key(x + dd[0], y + dd[1], z + dd[2]);
                    if (all.contains(nk) && seen.add(nk)) q.add(nk);
                }
            }
            sizes.add(bb);
            descs.add(String.format("n=%d bbox=(%d..%d, %d..%d, %d..%d)", cnt,
                bb[0], bb[1], bb[2], bb[3], bb[4], bb[5]));
        }
        // 按块数降序
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < descs.size(); i++) idx.add(i);
        idx.sort((a, b) -> descs.get(b).compareTo(descs.get(a)));
        for (int i = 0; i < Math.min(6, idx.size()); i++) out.add(descs.get(idx.get(i)));
        return out.isEmpty() ? "(无)" : String.join(" | ", out);
    }

    private static Map<Long, Integer> collectOurs(Chunk c, int id) {
        Map<Long, Integer> m = new LinkedHashMap<>();
        for (int y = -64; y < 200; y++)
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++)
                    if (c.getBlock(x, y, z) == id) m.put(key(x, y, z), id);
        return m;
    }

    private static int countOf(Map<Integer, int[]> secs, int id) {
        int n = 0;
        for (int[] blocks : secs.values()) for (int v : blocks) if (v == id) n++;
        return n;
    }

    /** 把"真值 section 数组"里等于 id 的位置收成 Set&lt;Long&gt;（与 collectOurs 同坐标系）。 */
    private static java.util.Set<Long> positions(Map<Integer, int[]> secs, int id) {
        java.util.Set<Long> out = new java.util.HashSet<>();
        for (Map.Entry<Integer, int[]> e : secs.entrySet()) {
            int secY = e.getKey();
            int[] blocks = e.getValue();
            for (int i = 0; i < blocks.length; i++) {
                if (blocks[i] != id) continue;
                out.add(key(i & 15, (secY << 4) + ((i >> 8) & 15), (i >> 4) & 15));
            }
        }
        return out;
    }

    private static int countBlocks(Chunk c, int id) {
        int n = 0;
        for (int y = -64; y < 200; y++)
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++)
                    if (c.getBlock(x, y, z) == id) n++;
        return n;
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0xFFFF) << 40) | ((long) (y & 0xFFFFF) << 16) | (z & 0xFFFF);
    }

    private static int unx(long k) { return (int) (k >> 40) & 0xFFFF; }
    private static int uny(long k) { return (int) ((k >> 16) & 0xFFFFF); }
    private static int unz(long k) { return (int) k & 0xFFFF; }

    /**
     * 解真值区块的 block_states（**复用** `WorldgenParityAudit.decode`）。
     *
     * <p>★★★ 本探针第一版自己写了个 `max(1, ceil(log2(n)))` 的位宽 —— 而方块容器的位宽是
     * **min 4 bits**（`RegistryHelper.computeBpeForRead`）。palette 2..16 项时会整段解错，
     * 于是"真值 moss 分布"是假的。**别再自己写第二份解码器。**
     */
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

    private ProbeMossPatch() {}
}
