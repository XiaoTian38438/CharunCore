package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;
import java.util.TreeMap;

/**
 * 树干统计：把「树少了」与「树干短了」分开量。
 *
 * <p>做法：按列扫 `axis=y` 的原木，取**极大连续段**，段长 ≥3 视为一根树干，
 * 输出「树干根数」与「段长分布」。真值/我方同口径对比。
 *
 * <p>动机（#121 之后的新基线）：`oak_log` 79.1% 但 `oak_leaves` 97.3% ——
 * 若"少了 33 棵树"，叶子会一起少约 2000 片，实际只少 198 片
 * ⇒ 更可能是**每棵树的原木数少了**（树干短 / 分支少），而不是树少。
 * 这个探针直接给答案。
 *
 * <p>用法：{@code ProbeTrunkStats [chunks=6] [seed=1234567] [startX]}
 */
public final class ProbeTrunkStats {

    private static final String[] WATCH = {"oak_log", "birch_log", "spruce_log"};

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = args.length > 2 ? Integer.parseInt(args[2]) : -n;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        // [方块] -> [根数(真/我), 总长(真/我), 段长直方图]
        Map<String, long[]> cnt = new TreeMap<>();
        Map<String, TreeMap<Integer, long[]>> hist = new TreeMap<>();
        for (String w : WATCH) {
            cnt.put(w, new long[6]);        // 0=真值根数 1=我方根数 2=真值总长 3=我方总长
                                            // 4=真值非竖原木(分枝/倒木) 5=我方非竖原木
            hist.put(w, new TreeMap<>());
        }

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        java.util.List<Object[]> pairs = new java.util.ArrayList<>();
        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth;
                try { truth = decode(tn); } catch (Throwable t) { continue; }
                pairs.add(new Object[]{truth, gen.generate(cx, cz)});
            }
        }
        // ★ #121：必须整片区域生成完之后再统计（特征会写到区块外）。
        for (Object[] pr : pairs) {
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> truth = (Map<Integer, int[]>) pr[0];
            Chunk ours = (Chunk) pr[1];
            for (String w : WATCH) {
                tally(hist.get(w), cnt.get(w), 0, truth, null, w);
                tally(hist.get(w), cnt.get(w), 1, null, ours, w);
            }
        }

        System.out.println("=== 树干统计（竖原木极大连续段，段长>=3）区块 " + n + "x" + n
            + " 种子 " + seed + " ===");
        System.out.printf("%-12s %8s %8s %9s %8s %8s %9s%n",
            "方块", "真值根", "我方根", "根数比", "真值均长", "我方均长", "总长比");
        for (String w : WATCH) {
            long[] c = cnt.get(w);
            double r1 = c[0] == 0 ? 0 : 100.0 * c[1] / c[0];
            double r2 = c[2] == 0 ? 0 : 100.0 * c[3] / c[2];
            System.out.printf("%-12s %8d %8d %8.1f%% %8.2f %8.2f %8.1f%%%n",
                w, c[0], c[1], r1,
                c[0] == 0 ? 0.0 : (double) c[2] / c[0],
                c[1] == 0 ? 0.0 : (double) c[3] / c[1], r2);
        }
        long[] fs = com.CharunCore.server.worldgen.feature.vanilla.TreeFeatureVanilla.FANCY_STATS;
        if (fs[0] > 0) {
            System.out.printf("--- fancy_oak 分阶段：调用=%d 均高=%.2f 层数=%d(%.1f/棵) 分枝尝试=%d "
                + "竖段成功=%d 斜线成功=%d attachment=%.1f/棵%n",
                fs[0], (double) fs[6] / fs[0], fs[1], (double) fs[1] / fs[0], fs[2], fs[3], fs[4],
                (double) fs[5] / fs[0]);
        } else {
            System.out.println("--- fancy_oak 未调用（需要 -Dcharun.featureTrace=true）---");
        }
        System.out.println("--- 树种调用计数（trunk/foliage）---");
        com.CharunCore.server.worldgen.feature.vanilla.TreeFeatureVanilla.TREE_SPECIES.entrySet()
            .stream().sorted((p1, p2) -> Long.compare(p2.getValue(), p1.getValue()))
            .forEach(e -> System.out.printf("  %-44s %6d%n", e.getKey(), e.getValue()));
        System.out.println("--- 树种调用计数（trunk/foliage）---");
        com.CharunCore.server.worldgen.feature.vanilla.TreeFeatureVanilla.TREE_SPECIES.entrySet()
            .stream().sorted((p1, p2) -> Long.compare(p2.getValue(), p1.getValue()))
            .forEach(e -> System.out.printf("  %-44s %6d%n", e.getKey(), e.getValue()));
        System.out.println("--- 非竖原木（分枝/倒木）---");
        for (String w : WATCH) {
            long[] c = cnt.get(w);
            System.out.printf("  %-12s 真值=%5d 我方=%5d %6.1f%%%n", w, c[4], c[5],
                c[4] == 0 ? 0.0 : 100.0 * c[5] / c[4]);
        }
        for (String w : WATCH) {
            TreeMap<Integer, long[]> h = hist.get(w);
            if (h.isEmpty()) continue;
            System.out.println("--- " + w + " 段长分布（段长: 真值 / 我方）---");
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<Integer, long[]> e : h.entrySet()) {
                sb.append(e.getKey()).append(":").append(e.getValue()[0])
                  .append("/").append(e.getValue()[1]).append("  ");
            }
            System.out.println("  " + sb);
        }
        System.out.flush();
        System.exit(0);
    }

    /**
     * @param side 0 = 真值，1 = 我方
     */
    private static void tally(TreeMap<Integer, long[]> hist, long[] cnt, int side,
                              Map<Integer, int[]> truth, Chunk ours, String name) {
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int run = 0;
                for (int y = -64; y < 200; y++) {
                    int stHere = blockAt(truth, ours, lx, y, lz);
                    boolean isTrunk = isTrunk(name, stHere);
                    if (!isTrunk && isSameBlockOtherAxis(name, stHere)) cnt[side + 4]++;
                    if (isTrunk) { run++; continue; }
                    if (run >= 3) { cnt[side]++; cnt[side + 2] += run;
                        hist.computeIfAbsent(run, k -> new long[2])[side]++; }
                    run = 0;
                }
                if (run >= 3) { cnt[side]++; cnt[side + 2] += run;
                    hist.computeIfAbsent(run, k -> new long[2])[side]++; }
            }
        }
    }

    private static int blockAt(Map<Integer, int[]> truth, Chunk ours, int lx, int y, int lz) {
        if (ours != null) return ours.getBlock(lx, y, lz);
        int[] sec = truth.get(y >> 4);
        if (sec == null) return 0;
        return sec[((y & 15) << 8) | (lz << 4) | lx];
    }

    /** 同名方块但 `axis != y` ⇒ 分枝 / 倒木原木。 */
    private static boolean isSameBlockOtherAxis(String name, int st) {
        if (st == 0) return false;
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return false;
        if (nm.contains("[")) nm = nm.substring(0, nm.indexOf('['));
        if (nm.startsWith("minecraft:")) nm = nm.substring(10);
        if (!nm.equals(name)) return false;
        String axis = BlockStateHelper.getProp(st, "axis");
        return axis != null && !"y".equals(axis);
    }

    /** 方块名匹配且 `axis=y`（原版树干原木都带 axis）。 */
    private static boolean isTrunk(String name, int st) {
        if (st == 0) return false;
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return false;
        if (nm.contains("[")) nm = nm.substring(0, nm.indexOf('['));
        if (nm.startsWith("minecraft:")) nm = nm.substring(10);
        if (!nm.equals(name)) return false;
        String axis = BlockStateHelper.getProp(st, "axis");
        return axis == null || "y".equals(axis);
    }

    private static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod(
                "decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private ProbeTrunkStats() {}
}
