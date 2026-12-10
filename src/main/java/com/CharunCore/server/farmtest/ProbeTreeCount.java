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

/**
 * #113 诊断：树叶 / 树干比偏高（324 区块：`spruce_leaves` 118.5%、`oak_leaves` 140.3%、
 * `birch_leaves` 134.6%，而三种树干 93~98%）。
 *
 * <p>树干总数接近、叶子偏多，只有两种可能：
 * <ol>
 *   <li><b>每棵树的叶子多了</b>（树冠形状错）；</li>
 *   <li><b>树变矮了</b>：叶子数每棵基本固定（`blob_foliage_placer` 的 `height` 是常量），
 *       树干短 ⇒ 同样的叶子摊到更少的树干上，且更矮的树更容易通过 `freeHeightScan`
 *       ⇒ 树的数量变多、树干总数反而持平。</li>
 * </ol>
 * 判别方法：数「树干底块」= 该 log 下方**不是**同种 log 的格子数 ⇒ 树的数量；
 * 再算「树干数 / 树数」= 平均树高。两者一比即可定位。
 *
 * <p>用法：{@code ProbeTreeCount [chunks=12] [seed=1234567]}
 */
public final class ProbeTreeCount {

    private static final String[] LOGS = {"oak_log", "spruce_log", "birch_log"};

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 12;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = -n;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        Map<String, long[]> acc = new LinkedHashMap<>();
        for (String l : LOGS) acc.put(l, new long[4]);   // [tLogs, tBases, oLogs, oBases]

        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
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

                for (String log : LOGS) {
                    long[] a = acc.get(log);
                    for (int y = -64; y < 200; y++) {
                        int[] sec = truth.get(y >> 4);
                        if (sec == null) continue;
                        for (int lz = 0; lz < 16; lz++) {
                            for (int lx = 0; lx < 16; lx++) {
                                if (!log.equals(base(sec[((y & 15) << 8) | (lz << 4) | lx]))) continue;
                                a[0]++;
                                int[] prev = truth.get((y - 1) >> 4);
                                int below = prev == null ? 0
                                    : prev[(((y - 1) & 15) << 8) | (lz << 4) | lx];
                                if (!log.equals(base(below))) a[1]++;
                            }
                        }
                    }
                    for (int y = -64; y < 200; y++) {
                        for (int lz = 0; lz < 16; lz++) {
                            for (int lx = 0; lx < 16; lx++) {
                                if (!log.equals(base(ours.getBlock(lx, y, lz)))) continue;
                                a[2]++;
                                if (!log.equals(base(ours.getBlock(lx, y - 1, lz)))) a[3]++;
                            }
                        }
                    }
                }
            }
        }

        System.out.println("=== 树干形状对拍（区块 " + chunks + ", seed=" + seed + "）===");
        System.out.printf("  %-14s %8s %8s %8s %8s %9s %9s%n",
            "log", "真树干", "真树数", "我树干", "我树数", "真干/树", "我干/树");
        for (String log : LOGS) {
            long[] a = acc.get(log);
            if (a[0] == 0 && a[2] == 0) continue;
            System.out.printf("  %-14s %8d %8d %8d %8d %9s %9s%n",
                log, a[0], a[1], a[2], a[3],
                a[1] == 0 ? "n/a" : String.format("%.2f", (double) a[0] / a[1]),
                a[3] == 0 ? "n/a" : String.format("%.2f", (double) a[2] / a[3]));
        }
        System.out.flush();
        System.exit(0);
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

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return null;
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private ProbeTreeCount() {}
}
