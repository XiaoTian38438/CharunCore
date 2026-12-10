package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * #118 诊断：`birch_log` 167% / `oak_log` 78.7% 到底是「**同一批区块里数量不同**」（=每棵树的成败）
 * 还是「**落在不同区块**」（=随机流/位置）。
 *
 * <p>做法：逐区块统计真值 / 我方的 `birch_log`、`oak_log` 数量，输出
 * ① 命中区块数（有多少区块里出现过该原木）、② 两边都有/只有一边的区块数、
 * ③ 皮尔逊相关系数。相关系数高 ⇒ 同一批区块、数量差异 ⇒ 看"每棵树的成败"；
 * 相关系数低 ⇒ 位置完全不同 ⇒ 看随机流。
 *
 * <p>用法：{@code ProbeTreeChunks [chunks=18] [seed=1234567] [start=-18]}
 */
public final class ProbeTreeChunks {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 18;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = args.length > 2 ? Integer.parseInt(args[2]) : -n;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        report("birch_log", n, start, region, gen);
        report("oak_log", n, start, region, gen);
        dumpSelector();
        dumpSelector();
        System.out.flush();
        System.exit(0);
    }

    private static void report(String name, int n, int start, File region, DensityRouterChunkGenerator gen) {
        long tSum = 0, oSum = 0, both = 0, onlyT = 0, onlyO = 0, neither = 0;
        double sx = 0, sy = 0, sxx = 0, syy = 0, sxy = 0;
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
                int tc = countByBlockName(truth, name);
                int oc = countByBlockNameOurs(ours, name);
                tSum += tc; oSum += oc;
                if (tc > 0 && oc > 0) both++;
                else if (tc > 0) onlyT++;
                else if (oc > 0) onlyO++;
                else neither++;
                sx += tc; sy += oc; sxx += (double) tc * tc; syy += (double) oc * oc; sxy += (double) tc * oc;
            }
        }
        double mx = sx / chunks, my = sy / chunks;
        double cov = sxy / chunks - mx * my;
        double vx = sxx / chunks - mx * mx, vy = syy / chunks - my * my;
        double r = (vx > 0 && vy > 0) ? cov / Math.sqrt(vx * vy) : Double.NaN;
        System.out.println("=== " + name + "（区块 " + chunks + "）===");
        System.out.printf("  真值 %d / 我方 %d（%.1f%%）%n", tSum, oSum, tSum == 0 ? 0.0 : 100.0 * oSum / tSum);
        System.out.printf("  命中区块：两边都有 %d / 只有真值 %d / 只有我方 %d / 都没有 %d%n",
            both, onlyT, onlyO, neither);
        System.out.printf("  皮尔逊相关 = %.3f（>0.5 ⇒ 同一批区块、数量差异；≈0 ⇒ 位置完全不同）%n", r);
    }

    /** 打印 `random_selector` 的「选中 / 成功」统计（需 `-Dcharun.selTrace=true`）。 */
    private static void dumpSelector() {
        System.out.println("=== random_selector 选中/成功（selTrace="
            + com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.SEL_TRACE + "）===");
        java.util.List<java.util.Map.Entry<String, long[]>> list =
            new java.util.ArrayList<>(com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.SEL_STATS.entrySet());
        list.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        for (java.util.Map.Entry<String, long[]> e : list) {
            long[] v = e.getValue();
            System.out.printf("  %-52s 选中=%6d 成功=%6d 成功率=%5.1f%%%n",
                e.getKey(), v[0], v[1], v[0] == 0 ? 0.0 : 100.0 * v[1] / v[0]);
        }
    }

    /** 真值：按**方块名**计数（`base()` 去掉属性后缀，与 ProbeVegParity 同口径）。 */
    private static int countByBlockName(Map<Integer, int[]> secs, String name) {
        int c = 0;
        for (int[] blocks : secs.values()) {
            for (int st : blocks) {
                if (st == 0) continue;
                String n = BlockStateHelper.getName(st);
                if (n == null) continue;
                if (n.contains("[")) n = n.substring(0, n.indexOf('['));
                if (n.startsWith("minecraft:")) n = n.substring(10);
                if (n.equals(name)) c++;
            }
        }
        return c;
    }

    private static int countByBlockNameOurs(Chunk c, String name) {
        int cnt = 0;
        for (int y = -64; y < 200; y++)
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++) {
                    int st = c.getBlock(x, y, z);
                    if (st == 0) continue;
                    String n = BlockStateHelper.getName(st);
                    if (n == null) continue;
                    if (n.startsWith("minecraft:")) n = n.substring(10);
                    if (n.equals(name)) cnt++;
                }
        return cnt;
    }

    /**
     * 解真值区块的 block_states → 16x16x16 数组（sectionY → int[4096]）。
     *
     * <p>★★★ 必须复用 {@code WorldgenParityAudit.decode}：它按原版口径解
     * （属性用 `getState(name,props)`、位宽用 `RegistryHelper.computeBpeForRead`
     * = **min 4 bits**、`BitStorage.unpack`）。
     * 本探针第一版自己写了个 `max(1, ceil(log2(n)))` 的位宽 —— 对 palette 2..16 项会整段解错，
     * 把真值 `oak_log` 数成 1136（正确是 943）。**别再自己写第二份解码器**。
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

    private static long key(int x, int y, int z) {
        return ((long) (x & 0xFFFF) << 40) | ((long) (y & 0xFFFFF) << 16) | (z & 0xFFFF);
    }

    private static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private ProbeTreeChunks() {}
}
