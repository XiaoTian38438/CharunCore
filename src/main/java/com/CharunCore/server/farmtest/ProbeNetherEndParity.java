package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 下界 / 末地逐方块对拍 —— #46 未完项 6（两条维度装饰管线未接线）的度量基础。
 *
 * <p>输出：
 * <ol>
 *   <li>空气 IoU（整体形状对齐）；</li>
 *   <li>逐方块类型直方图（真值 vs 我方，按我方/真值比值排序）—— 用于判断
 *       "我方根本不生成某类特征方块"还是"数量对但位置错"。</li>
 * </ol>
 *
 * <p>用法：{@code ProbeNetherEndParity [chunks=6] [dim=nether|end|both]}
 */
public final class ProbeNetherEndParity {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        String which = args.length > 1 ? args[1] : "both";
        int start = args.length > 2 ? Integer.parseInt(args[2]) : 0;
        if (!"end".equals(which)) run(DimensionType.THE_NETHER, n, start);
        if (!"nether".equals(which)) run(DimensionType.THE_END, n, start);
        System.out.flush();
        System.exit(0);
    }

    private static void run(DimensionType dim, int n, int start) {
        File region = resolveTruthRegion(dim);
        System.out.println("=== " + dim + " 对拍 (区块 " + n + "x" + n + " 从 " + start + " 起, seed=1234567) ===");
        if (region == null) { System.out.println("真值 region 缺失: " + dim.getFolderName()); return; }

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(1234567L, dim);
        long both = 0, onlyT = 0, onlyO = 0;
        int missing = 0, notFull = 0, ok = 0;
        Map<String, long[]> hist = new TreeMap<>();   // name -> [truth, ours]
        long genNanos = 0;

        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) { missing++; continue; }
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) { notFull++; continue; }
                Map<Integer, int[]> truth;
                try { truth = decode(tn); } catch (Throwable t) { missing++; continue; }
                Chunk ours;
                long t0 = System.nanoTime();
                try { ours = gen.generate(cx, cz); } catch (Throwable t) {
                    System.out.println("  生成异常 (" + cx + "," + cz + "): " + t);
                    continue;
                }
                ok++;
                genNanos += System.nanoTime() - t0;
                // ★ 逐区块诊断：统计几个关键方块, 用于区分"单区块就超量" vs "重复调用"
                int cRed = 0, cFire = 0, cSoulFire = 0, cQuartz = 0;
                int y0 = dim.minY, y1 = dim.minY + dim.height;
                for (int yy = y0; yy < y1; yy++) {
                    for (int lz2 = 0; lz2 < 16; lz2++) {
                        for (int lx2 = 0; lx2 < 16; lx2++) {
                            String nn = name(ours.getBlock(lx2, yy, lz2));
                            if ("red_mushroom".equals(nn)) cRed++;
                            else if ("fire".equals(nn)) cFire++;
                            else if ("soul_fire".equals(nn)) cSoulFire++;
                            else if ("nether_quartz_ore".equals(nn)) cQuartz++;
                        }
                    }
                }
                System.out.println("  [chunk " + cx + "," + cz + "] ms="
                    + String.format("%.1f", (System.nanoTime() - t0) / 1e6) + " red_mushroom=" + cRed
                    + " fire=" + cFire + " soul_fire=" + cSoulFire + " quartz=" + cQuartz);
                for (int y = y0; y < y1; y++) {
                    int[] sec = truth.get(y >> 4);
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int t = sec == null ? 0 : sec[((y & 15) << 8) | (lz << 4) | lx];
                            int o = ours.getBlock(lx, y, lz);
                            boolean ta = isAir(t), oa = isAir(o);
                            if (ta && oa) both++;
                            else if (ta) onlyT++;
                            else if (oa) onlyO++;
                            String tnm = name(t), onm = name(o);
                            if (!isAirName(tnm)) hist.computeIfAbsent(tnm, k -> new long[2])[0]++;
                            if (!isAirName(onm)) hist.computeIfAbsent(onm, k -> new long[2])[1]++;
                        }
                    }
                }
            }
        }

        System.out.println("可比区块=" + ok + " 非full=" + notFull + " 缺失/解析失败=" + missing
            + "  生成耗时=" + String.format("%.1f ms/区块", ok == 0 ? 0.0 : genNanos / 1e6 / ok));
        System.out.printf("空气 IoU = %.2f%%   both=%d onlyTruth=%d onlyOurs=%d%n",
            100.0 * both / Math.max(1, both + onlyT + onlyO), both, onlyT, onlyO);

        // 按真值数量降序输出前 20 类
        System.out.println("--- 方块类型直方图 (按真值数量降序, 前 20) ---");
        System.out.printf("%-28s %10s %10s %8s%n", "方块", "真值", "我方", "我方/真值");
        hist.entrySet().stream()
            .sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]))
            .limit(20)
            .forEach(e -> {
                long t = e.getValue()[0], o = e.getValue()[1];
                System.out.printf("%-28s %10d %10d %8s%n", e.getKey(), t, o,
                    t == 0 ? "n/a" : String.format("%.1f%%", 100.0 * o / t));
            });

        // 我方完全缺失的类型（真值有、我方 0）
        System.out.println("--- ★ 我方完全缺失的类型 (真值>0, 我方=0) ---");
        int missCnt = 0;
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, long[]> e : hist.entrySet()) {
            if (e.getValue()[0] > 0 && e.getValue()[1] == 0) {
                missCnt++;
                if (missCnt <= 20) sb.append(e.getKey()).append('(').append(e.getValue()[0]).append(") ");
            }
        }
        System.out.println("共 " + missCnt + " 类: " + (sb.length() == 0 ? "(无)" : sb.toString()));
        System.out.println();
    }

    private static String name(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return st == 0 ? "air" : ("state#" + st);
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private static boolean isAirName(String nm) {
        return nm == null || "air".equals(nm) || "cave_air".equals(nm) || "void_air".equals(nm);
    }

    private static boolean isAir(int st) {
        String nm = BlockStateHelper.getName(st);
        return st == 0 || isAirName(nm);
    }

    private static File resolveTruthRegion(DimensionType dim) {
        String[] cands = {
            "tmp-truth/world/" + dim.getFolderName() + "/region",
            "../tmp-truth/world/" + dim.getFolderName() + "/region",
            "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/" + dim.getFolderName() + "/region"
        };
        for (String c : cands) {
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

    private ProbeNetherEndParity() {}
}
