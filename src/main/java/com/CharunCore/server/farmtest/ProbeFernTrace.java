package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.world.AnvilManager;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import com.CharunCore.server.world.AnvilManager;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * #110 诊断：`fern` 只到真值 32% 的原因定位。
 *
 * <p>思路：把「特征跑了几次」与「每次成功落了几块」分开量。
 * <ul>
 *   <li>{@code TRACE_EXEC}：该 placed 特征被 `place()` 调用了几次（原版每区块应为 1）</li>
 *   <li>{@code TRACE_BLOCKS}：`patch` 类只统计**最内层成功次数** ⇒ 等于"这株植物真被放下的次数"</li>
 * </ul>
 * 再与"区块里实际的 fern 方块数"对比：若两者差很多，说明放下后被覆盖/清掉；
 * 若两者接近但都远小于真值，说明**尝试次数或命中率**不够。
 *
 * <p>用法：{@code -Dcharun.featureTrace=true ProbeFernTrace [chunks=6] [seed=1234567]}
 */
public final class ProbeFernTrace {

    public static void main(String[] args) {
        BlockStateHelper.init();
        // 不再强制要求 featureTrace：分阶段计数只在开启时才有值，但总量/快照/按群系对比不需要。
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = args.length > 2 ? Integer.parseInt(args[2]) : -n;

        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        File region = resolveTruthRegion();

        int fernBlocks = 0, shortGrassBlocks = 0, largeFernBlocks = 0, chunks = 0;
        // ★ 「特征刚跑完那一刻」vs「最终」：区分"放置不足"与"被后续覆盖"。
        int snapSum = 0, snapChunks = 0, snapFinal = 0;
        // ★★★ 跨区块偏差：`patch_large_fern` 的 `xz_spread=7` 会让植物落到**邻区块**。
        //   逐区块"生成完立刻数中心区块"时，落到已统计过的邻区块的那些**永远不会被计入**
        //   （落到尚未统计的邻区块才会计入）⇒ 系统性低估约一半外溢量。
        //   这里额外按"只统计内部区块"（四周都有邻居的那一圈）汇总，两种口径并列输出。
        int[][] tArr = new int[n][n];
        int[][] oArr = new int[n][n];
        int lfLower = 0, lfUpper = 0, lfOther = 0;
        java.util.Map<String, Integer> biomeCount = new java.util.TreeMap<>();
        java.util.Map<String, Integer> biomeFern = new java.util.TreeMap<>();
        java.util.Map<String, Integer> biomeGrass = new java.util.TreeMap<>();
        // ★ large_fern 必须**真值/我方分开按群系聚合**：只比总数会把"某个群系整条特征没跑"
        //   摊薄到全局比例里（#120 的教训：先看分布形态，再看总量）。
        java.util.Map<String, Integer> biomeLargeT = new java.util.TreeMap<>();
        java.util.Map<String, Integer> biomeLargeO = new java.util.TreeMap<>();
        java.util.Map<String, Integer> exec = new java.util.TreeMap<>();
        java.util.Map<String, Integer> blocks = new java.util.TreeMap<>();
        java.util.Map<String, Integer> triesMap = new java.util.TreeMap<>();
        java.util.Map<String, Integer> callsMap = new java.util.TreeMap<>();
        java.util.List<String> perChunk = new java.util.ArrayList<>();
        long[] sbTotal = new long[8];
        java.util.Map<Integer, Integer> hmDiff = new java.util.TreeMap<>();

        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                com.CharunCore.server.worldgen.FeatureDecoration.SNAP_LAST = -1;
                com.CharunCore.server.worldgen.FeatureDecoration.SNAP_LAST = -1;
                FeaturePipeline.TRACE_EXEC.clear();
                FeaturePipeline.TRACE_BLOCKS.clear();
                Chunk c = gen.generate(cx, cz);
                chunks++;
                // ★ `getBiome(8,8)`（2 参）读到的是固定 y 的群系，实测恒为 plains（度量错）；
                //   用 y 感知版本在**地表高度附近**取，才和特征管线的 `biomeAtXyz` 一致。
                int surfY = 63;
                for (int yy = 200; yy > -64; yy--) {
                    if (c.getBlock(8, yy, 8) != 0) { surfY = yy; break; }
                }
                String bn = com.CharunCore.server.utils.RegistryHelper.biomeIdToName(
                    c.getBiome(8, surfY, 8));
                if (bn == null) bn = "?";
                if (bn.startsWith("minecraft:")) bn = bn.substring(10);
                biomeCount.merge(bn, 1, Integer::sum);
                int fThis = 0, gThis = 0, lfThis = 0;
                for (int y = -64; y < 200; y++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            String nm = base(c.getBlock(lx, y, lz));
                            if (nm == null) continue;
                            switch (nm) {
                                case "fern" -> { fernBlocks++; fThis++; }
                                case "short_grass" -> { shortGrassBlocks++; gThis++; }
                                case "large_fern" -> {
                                    largeFernBlocks++; lfThis++;
                                    int stt = c.getBlock(lx, y, lz);
                                    String h = BlockStateHelper.getProp(stt, "half");
                                    if ("lower".equals(h)) lfLower++;
                                    else if ("upper".equals(h)) lfUpper++;
                                    else lfOther++;
                                }
                                default -> { }
                            }
                        }
                    }
                }
                for (int q = 0; q < 8; q++) sbTotal[q] += FeaturePipeline.SB_STATS[q];
                // ★ 高度图对拍：我方 topNonAir 与真值 topNonAir 的差值分布。
                //   若多数为 0 ⇒ 地形不是 fern 偏少的原因；若系统性 +1/-1 ⇒ heightmap 语义错。
                if (region != null) {
                    NbtMap tn2 = AnvilManager.loadChunkNbt(region, cx, cz);
                    if (tn2 != null) {
                        Map<Integer, int[]> truth2 = decode(tn2);
                        for (int lz = 0; lz < 16; lz++) {
                            for (int lx = 0; lx < 16; lx++) {
                                int oursTop = Integer.MIN_VALUE, truthTop = Integer.MIN_VALUE;
                                for (int y = 200; y >= -64; y--) {
                                    if (oursTop == Integer.MIN_VALUE && c.getBlock(lx, y, lz) != 0) {
                                        oursTop = y;
                                    }
                                    int[] sec = truth2.get(y >> 4);
                                    int t = sec == null ? 0 : sec[((y & 15) << 8) | (lz << 4) | lx];
                                    if (truthTop == Integer.MIN_VALUE && t != 0) truthTop = y;
                                    if (oursTop != Integer.MIN_VALUE && truthTop != Integer.MIN_VALUE) break;
                                }
                                if (oursTop == Integer.MIN_VALUE || truthTop == Integer.MIN_VALUE) continue;
                                int d = oursTop - truthTop;
                                if (d < -2) d = -2;
                                if (d > 2) d = 2;
                                hmDiff.merge(d, 1, Integer::sum);
                            }
                        }
                    }
                }
                if (com.CharunCore.server.worldgen.FeatureDecoration.SNAP_LAST >= 0) {
                    snapSum += com.CharunCore.server.worldgen.FeatureDecoration.SNAP_LAST;
                    snapChunks++;
                    snapFinal += lfThis;
                }
                int tFern = -1, tGrass = -1, tLarge = -1;
                if (region != null) {
                    NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                    if (tn != null) {
                        Map<Integer, int[]> truth = decode(tn);
                        tFern = 0; tGrass = 0; tLarge = 0;
                        for (int y = -64; y < 200; y++) {
                            int[] sec = truth.get(y >> 4);
                            if (sec == null) continue;
                            for (int lz = 0; lz < 16; lz++) {
                                for (int lx = 0; lx < 16; lx++) {
                                    String nm = base(sec[((y & 15) << 8) | (lz << 4) | lx]);
                                    if (nm == null) continue;
                                    if (nm.equals("fern")) tFern++;
                                    else if (nm.equals("short_grass")) tGrass++;
                                    else if (nm.equals("large_fern")) tLarge++;
                                }
                            }
                        }
                    }
                }
                perChunk.add(String.format("  (%3d,%3d)  %-10s fern %4d/%-4d grass %4d/%-4d largeF %4d/%-4d",
                    cx, cz, bn, tFern, fThis, tGrass, gThis, tLarge, lfThis));
                biomeFern.merge(bn, fThis, Integer::sum);
                biomeGrass.merge(bn, gThis, Integer::sum);
                if (tLarge >= 0) tArr[cx - start][cz - start] = tLarge;
                oArr[cx - start][cz - start] = lfThis;
                biomeLargeO.merge(bn, lfThis, Integer::sum);
                if (tLarge >= 0) biomeLargeT.merge(bn, tLarge, Integer::sum);
                for (var e : FeaturePipeline.TRACE_EXEC.entrySet()) {
                    exec.merge(e.getKey(), e.getValue(), Integer::sum);
                }
                for (var e : FeaturePipeline.TRACE_BLOCKS.entrySet()) {
                    blocks.merge(e.getKey(), e.getValue(), Integer::sum);
                }
                for (var e : FeaturePipeline.TRACE_TRIES.entrySet()) {
                    triesMap.merge(e.getKey(), e.getValue(), Integer::sum);
                }
                for (var e : FeaturePipeline.TRACE_PATCH_CALLS.entrySet()) {
                    callsMap.merge(e.getKey(), e.getValue(), Integer::sum);
                }
            }
        }

        System.out.println("=== fern 追踪 (区块 " + chunks + ", seed=" + seed
            + ", jsonVeg=" + DensityRouterChunkGenerator.JSON_VEG + ") ===");
        System.out.printf("large_fern 拆分: lower=%d upper=%d other=%d%n", lfLower, lfUpper, lfOther);
        long[] lf = com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.LF_STATS;
        System.out.printf("--- large_fern 分阶段：进入=%d 目标非空气=%d 无支撑=%d 上方被占=%d 成功=%d%n",
            lf[0], lf[1], lf[2], lf[3], lf[4]);
        long[] lp = com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.LF_POS;
        System.out.printf("    large_fern 落点：区块内=%d 区块外=%d 写后读回不一致=%d%n", lp[0], lp[1], lp[2]);
        com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.LF_NOSUP.entrySet().stream()
            .sorted((a, b) -> b.getValue() - a.getValue()).limit(8)
            .forEach(e -> System.out.println("    large_fern 无支撑时下方 = " + e.getKey() + " x" + e.getValue()));
        long[] yoff = com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.LF_YOFF;
        long ytot = 0;
        for (long v : yoff) ytot += v;
        StringBuilder ys = new StringBuilder("    y 偏移分布: ");
        for (int i = 0; i < yoff.length; i++) {
            ys.append(i - 3).append("=").append(yoff[i]);
            if (i < yoff.length - 1) ys.append("  ");
        }
        System.out.println(ys + "   (合计 " + ytot + ")");
        if (snapChunks > 0) {
            System.out.printf("★ 快照(%s 执行完)=%d  同批区块最终=%d  损失=%d (%.1f%%)  涉及区块=%d%n",
                com.CharunCore.server.worldgen.FeatureDecoration.SNAP_NAME, snapSum, snapFinal,
                snapSum - snapFinal,
                snapSum == 0 ? 0.0 : 100.0 * (snapSum - snapFinal) / snapSum, snapChunks);
        } else {
            System.out.println("★ 快照未启用（-Dcharun.snapFeature=patch_large_fern）");
        }
        System.out.printf("fern=%d (%.2f/区块)  short_grass=%d  large_fern=%d%n",
            fernBlocks, chunks == 0 ? 0.0 : (double) fernBlocks / chunks,
            shortGrassBlocks, largeFernBlocks);

        System.out.println("--- TRACE_EXEC（place() 调用次数）---");
        for (var e : exec.entrySet()) {
            if (!interesting(e.getKey())) continue;
            System.out.printf("  %-32s %5d  (%.2f/区块)%n",
                e.getKey(), e.getValue(), (double) e.getValue() / chunks);
        }
        System.out.println("--- TRACE_TRIES / TRACE_BLOCKS（尝试数 / 成功数）---");
        for (var e : blocks.entrySet()) {
            int tries = triesMap.getOrDefault(e.getKey(), 0);
            int calls = callsMap.getOrDefault(e.getKey(), 0);
            System.out.printf("  %-32s calls=%-4d tries=%-6d (%.1f/次) blocks=%-5d 成功/尝试=%.2f%%%n",
                e.getKey(), calls, tries,
                calls == 0 ? 0.0 : (double) tries / calls, e.getValue(),
                tries == 0 ? 0.0 : 100.0 * e.getValue() / tries);
        }
        System.out.println("--- simple_block 分阶段（36 次 step9 累加）---");
        System.out.printf("  进入=%d  state0=%d  canEnter失败=%d  无支撑=%d  双高上方被占=%d  成功=%d%n",
            sbTotal[0], sbTotal[1], sbTotal[2], sbTotal[3], sbTotal[4], sbTotal[5]);
        System.out.printf("  无支撑细分: 下方是非固体方块(植物/雪等)=%d  下方是空气(地形斜坡)=%d%n",
            sbTotal[6], sbTotal[7]);
        System.out.println("--- 逐区块 真值 vs 我方（fern / short_grass）---");
        System.out.printf("  %-10s %-22s %-14s %-14s%n", "chunk", "biome", "fern T/O", "grass T/O");
        for (String row : perChunk) System.out.println(row);
        System.out.println("--- 高度图差值（我方 topNonAir - 真值，已截断到 [-2,2]）---");
        int hmTotal = 0;
        for (int v : hmDiff.values()) hmTotal += v;
        for (var e : hmDiff.entrySet()) {
            System.out.printf("  d=%+d : %6d 列 (%.1f%%)%n", e.getKey(), e.getValue(),
                hmTotal == 0 ? 0.0 : 100.0 * e.getValue() / hmTotal);
        }
        System.out.println("--- decorateStep 调用统计 ---");
        System.out.println("  重复装饰="
            + com.CharunCore.server.worldgen.FeatureDecoration.DECORATE_DUP.get());
        System.out.println("  总调用=" + com.CharunCore.server.worldgen.FeatureDecoration.DECORATE_CALLS.get()
            + "  不同(chunk,step)="
            + com.CharunCore.server.worldgen.FeatureDecoration.DECORATE_KEYS.size()
            + "  已生成区块=" + chunks);
        System.out.println("--- 群系分布（按区块中心）---");
        for (var e : biomeCount.entrySet()) {
            System.out.printf("  %-32s %5d 区块  fern=%d short_grass=%d%n",
                e.getKey(), e.getValue(),
                biomeFern.getOrDefault(e.getKey(), 0),
                biomeGrass.getOrDefault(e.getKey(), 0));
        }
        // ★★★【关键实验】整片区域生成完之后**再读一遍**（`featuresDone` 命中 ⇒ 直接返回缓存，
        //   不会重生成）。若某些区块的 large_fern 变少，说明它们被**后续区块的生成**吃掉了
        //   —— 即"特征外溢到邻区块的方块被邻居的装饰/结构覆盖"。
        {
            int[] before = new int[n * n];
            int[] after = new int[n * n];
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    before[i * n + j] = oArr[i][j];
                }
            }
            for (int cx = start; cx < start + n; cx++) {
                for (int cz = start; cz < start + n; cz++) {
                    Chunk c2 = gen.generate(cx, cz);
                    int cnt = 0;
                    for (int y = -64; y < 200; y++) {
                        for (int lz = 0; lz < 16; lz++) {
                            for (int lx = 0; lx < 16; lx++) {
                                String nm2 = base(c2.getBlock(lx, y, lz));
                                if ("large_fern".equals(nm2)) cnt++;
                            }
                        }
                    }
                    after[(cx - start) * n + (cz - start)] = cnt;
                }
            }
            int sumB = 0, sumA = 0, dropped = 0, droppedChunks = 0;
            for (int i = 0; i < n * n; i++) {
                sumB += before[i];
                sumA += after[i];
                if (after[i] < before[i]) {
                    dropped += before[i] - after[i];
                    droppedChunks++;
                }
            }
            System.out.printf("★ 二次读取：生成完立刻=%d  全区域生成后再读=%d  被后续吃掉=%d"
                + "（%d 个区块变少）%n", sumB, sumA, dropped, droppedChunks);
        }
        {
            int it = 0, io2 = 0, ic = 0;
            for (int i = 1; i < n - 1; i++) {
                for (int j = 1; j < n - 1; j++) {
                    if (tArr[i][j] == 0 && oArr[i][j] == 0) continue;
                    it += tArr[i][j];
                    io2 += oArr[i][j];
                    ic++;
                }
            }
            System.out.printf("--- [内部区块口径] 去掉最外一圈，剩 %d 个：真值=%d 我方=%d %.1f%%%n",
                ic, it, io2, it == 0 ? 0.0 : 100.0 * io2 / it);
        }
        System.out.println("--- large_fern 按群系：真值 / 我方 / 比例 ---");
        java.util.TreeSet<String> keys = new java.util.TreeSet<>(biomeLargeT.keySet());
        keys.addAll(biomeLargeO.keySet());
        int sumT = 0, sumO = 0;
        for (String k : keys) {
            int t = biomeLargeT.getOrDefault(k, 0);
            int o = biomeLargeO.getOrDefault(k, 0);
            sumT += t; sumO += o;
            System.out.printf("  %-32s 真值=%5d 我方=%5d %6.1f%%%n",
                k, t, o, t == 0 ? 0.0 : 100.0 * o / t);
        }
        System.out.printf("  %-32s 真值=%5d 我方=%5d %6.1f%%%n", "合计", sumT, sumO,
            sumT == 0 ? 0.0 : 100.0 * sumO / sumT);
        System.out.flush();
        System.exit(0);
    }

    private static boolean interesting(String n) {
        return n.contains("grass") || n.contains("fern") || n.contains("lichen")
            || n.contains("tree") || n.contains("flower");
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

    private ProbeFernTrace() {}
}
