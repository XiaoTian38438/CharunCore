package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import org.cloudburstmc.nbt.NbtMap;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.WorldgenParityAudit;

import java.io.File;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 【#138 块级对拍】地下 `oak_log` 的**列形态**：真值 vs 我方。
 *
 * <p>动机：结构层已证明 10/10 锚点件数与原版逐个一致，但地下 `oak_log` 我方 **796** / 真值 **276**（2.9×）。
 * 既然分件树一样，差异只能出在"每件写了多少方块"或"有多少件真正落进这些区块"。
 * 用列形态可以直接区分两种可能：
 * <ul>
 *   <li>真值是**整列**（高度 5~7）⇒ 原版确实立了整列支撑柱，我们只是立得太多（覆盖面问题）；</li>
 *   <li>真值是**零散 1~2 格** ⇒ 原版的四角柱**根本没立**（`getBlock(x, maxY+1, z, box)` 越界 ⇒
 *       返回 `CAVE_AIR` ⇒ `!isAir()` 为假 ⇒ 提前 return），我方"补柱子"这个修法本身就错了。</li>
 * </ul>
 *
 * <p>用法：{@code ProbeOakColumns [n] [seed] [start]}，默认 18 / 1234567 / -18。
 */
public final class ProbeOakColumns {

    /** 只看 y &lt; 40 的"地下"（地表树在 60+）。 */
    private static final int Y_TOP = 40;
    private static final int Y_BOTTOM = -64;

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 18;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = args.length > 2 ? Integer.parseInt(args[2]) : -n;
        File region = ProbeBiome3D.resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        String sliceArg = System.getProperty("charun.sliceAt");
        if (sliceArg != null && !sliceArg.isEmpty()) {
            String[] sp = sliceArg.split(",");
            printSlice(region, Integer.parseInt(sp[0].trim()), Integer.parseInt(sp[1].trim()),
                Integer.parseInt(sp[2].trim()));
            System.exit(0);
        }
        String anchorArg = System.getProperty("charun.oakAnchor");
        if ("ALL".equals(anchorArg)) {
            allAnchors(region, seed, start, n);
            System.exit(0);
        }
        if (anchorArg != null && !anchorArg.isEmpty()) {
            String[] ab = anchorArg.split(",");
            diffOneAnchor(region, seed, Integer.parseInt(ab[0].trim()), Integer.parseInt(ab[1].trim()));
            System.exit(0);
        }

        int log = BlockStateHelper.getDefault("oak_log");
        int planks = BlockStateHelper.getDefault("oak_planks");
        int fence = BlockStateHelper.getDefault("oak_fence");
        int chain = BlockStateHelper.getDefault("iron_chain");
        int rail = BlockStateHelper.getDefault("rail");

        // 列高直方图：key = 连续段长度，value = [真值段数, 我方段数]
        Map<Integer, long[]> histT = new LinkedHashMap<>(), histO = new LinkedHashMap<>();
        long runsT = 0, runsO = 0, blocksT = 0, blocksO = 0;
        long planksT = 0, planksO = 0, fenceT = 0, fenceO = 0;
        long chainT = 0, chainO = 0;
        long railT = 0, railO = 0;
        // (段长, 起点y) 组合直方图 —— 用来判断"多出来的柱子是谁写的"
        Map<String, long[]> shapeT = new LinkedHashMap<>(), shapeO = new LinkedHashMap<>();
        Map<String, Integer> fenceCtx = new LinkedHashMap<>();
        Map<String, Integer> chunkMs = new LinkedHashMap<>();
        java.util.List<String> msOnlyO = new java.util.ArrayList<>(), msOnlyT = new java.util.ArrayList<>();
        int chunks = 0;

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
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

                // 逐区块判定"有没有矿道"（oak_planks 是矿道标志方块）
                long pT = 0, pO = 0;
                for (int y = -64; y < 64; y++) {
                    int[] sec = truth.get(y >> 4);
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int t = sec == null ? 0 : sec[((y & 15) << 8) | (lz << 4) | lx];
                            if (t == planks) pT++;
                            if (ours.getBlock(lx, y, lz) == planks) pO++;
                        }
                    }
                }
                if (pT > 0 || pO > 0) {
                    chunkMs.merge("T" + (pT > 0 ? 1 : 0) + "/O" + (pO > 0 ? 1 : 0), 1, Integer::sum);
                    if (pT == 0) msOnlyO.add(cx + "," + cz);
                    if (pO == 0) msOnlyT.add(cx + "," + cz);
                }

                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int runT = 0, runO = 0, runY0T = -1, runY0O = -1;
                        for (int y = Y_BOTTOM; y < Y_TOP; y++) {
                            int t = truthAt(truth, lx, y, lz);
                            int o = ours.getBlock(lx, y, lz);
                            if (t == log) { blocksT++; runT++; if (runY0T < 0) runY0T = y; }
                            else if (runT > 0) {
                                histT.computeIfAbsent(runT, k -> new long[2])[0]++; runsT++;
                                shapeT.computeIfAbsent(runT + "@" + runY0T, k -> new long[2])[0]++;
                                runT = 0; runY0T = -1;
                            }
                            if (o == log) { blocksO++; runO++; if (runY0O < 0) runY0O = y; }
                            else if (runO > 0) {
                                histO.computeIfAbsent(runO, k -> new long[2])[1]++; runsO++;
                                shapeO.computeIfAbsent(runO + "@" + runY0O, k -> new long[2])[1]++;
                                runO = 0; runY0O = -1;
                            }
                            if (t == planks) planksT++;
                            if (o == planks) planksO++;
                            if (t == fence) {
                                fenceT++;
                                String cb = cat(truthAt(truth, lx, y - 1, lz), planks, fence, chain);
                                String ca = cat(truthAt(truth, lx, y + 1, lz), planks, fence, chain);
                                fenceCtx.merge("下=" + cb + " 上=" + ca, 1, Integer::sum);
                            }
                            if (o == fence) fenceO++;
                            if (t == chain) chainT++;
                            if (o == chain) chainO++;
                            if (t == rail) railT++;
                            if (o == rail) railO++;
                        }
                        if (runT > 0) {
                            histT.computeIfAbsent(runT, k -> new long[2])[0]++; runsT++;
                            shapeT.computeIfAbsent(runT + "@" + runY0T, k -> new long[2])[0]++;
                        }
                        if (runO > 0) {
                            histO.computeIfAbsent(runO, k -> new long[2])[1]++; runsO++;
                            shapeO.computeIfAbsent(runO + "@" + runY0O, k -> new long[2])[1]++;
                        }
                    }
                }
            }
        }

        System.out.println("=== 地下 oak_log 列形态对拍（" + n + "x" + n + " = " + chunks
            + " 区块，y∈[" + Y_BOTTOM + "," + Y_TOP + ")）===");
        System.out.printf("%-8s %10s %10s%n", "段长", "真值段数", "我方段数");
        for (int k = 1; k <= 12; k++) {
            long[] a = histT.getOrDefault(k, new long[2]);
            long[] b = histO.getOrDefault(k, new long[2]);
            if (a[0] == 0 && b[1] == 0) continue;
            System.out.printf("%-8d %10d %10d%n", k, a[0], b[1]);
        }
        System.out.println("--- 汇总 ---");
        System.out.printf("  oak_log 方块  真值 %d / 我方 %d（%.1f%%）%n",
            blocksT, blocksO, blocksT == 0 ? 0.0 : 100.0 * blocksO / blocksT);
        System.out.printf("  连续段数      真值 %d / 我方 %d（%.1f%%）%n",
            runsT, runsO, runsT == 0 ? 0.0 : 100.0 * runsO / runsT);
        System.out.printf("  平均段长      真值 %.2f / 我方 %.2f%n",
            runsT == 0 ? 0.0 : (double) blocksT / runsT,
            runsO == 0 ? 0.0 : (double) blocksO / runsO);
        System.out.printf("  oak_planks    真值 %d / 我方 %d%n", planksT, planksO);
        System.out.printf("  oak_fence     真值 %d / 我方 %d%n", fenceT, fenceO);
        System.out.printf("  iron_chain    真值 %d / 我方 %d%n", chainT, chainO);
        System.out.printf("  rail          真值 %d / 我方 %d%n", railT, railO);
        System.out.println("--- 真值 oak_fence 的上下邻居分布 ---");
        fenceCtx.entrySet().stream().sorted((x, y) -> Integer.compare(y.getValue(), x.getValue()))
            .limit(10).forEach(e -> System.out.printf("  %-34s %5d%n", e.getKey(), e.getValue()));
        System.out.println("--- 逐区块矿道存在性（T=真值有 / O=我方有）---");
        chunkMs.forEach((k, v) -> System.out.println("  " + k + " = " + v + " 区块"));
        System.out.println("  只我方有矿道的区块 " + msOnlyO.size() + " 个: "
            + (msOnlyO.size() > 24 ? msOnlyO.subList(0, 24) + "..." : msOnlyO));
        System.out.println("  只真值有矿道的区块 " + msOnlyT.size() + " 个: "
            + (msOnlyT.size() > 24 ? msOnlyT.subList(0, 24) + "..." : msOnlyT));
        System.out.println("--- 段长@起点y（各自前 12）---");
        shapeT.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0]))
            .limit(12).forEach(e -> System.out.printf("  真值 %-10s %6d%n", e.getKey(), e.getValue()[0]));
        shapeO.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[1], x.getValue()[1]))
            .limit(12).forEach(e -> System.out.printf("  我方 %-10s %6d%n", e.getKey(), e.getValue()[1]));
        System.out.println("  ★ 判据：若真值段长集中在 1~2 ⇒ 原版四角柱**没立**（`getBlock(x,maxY+1,z,box)` 越界返回 CAVE_AIR）；");
        System.out.println("          若真值也有 5~7 的整列 ⇒ 原版确实立整列，差异在覆盖面。");
        System.exit(0);
    }

    /**
     * 【#138 逐列 diff】对**单个锚点**：先算我方分件树的并集包围盒，再在该包围盒内逐列比较
     * 真值与我们的 `oak_log` 连续段（起点 y + 长度），只打印不一致的列。
     *
     * <p>因为分件树、类型、包围盒、锚点率都已逐个锚点验证与原版一致，逐列 diff 能直接指出
     * "哪一列多/少了方块"，从而定位到是哪一处 `setBlock` 与字节码不符。
     */
    /**
     * 【#138 锚点真伪】对**我们枚举出的每一个锚点**，统计真值在该结构包围盒内的 `oak_planks`。
     * 真值为 0 ⇒ 该锚点在原版世界里**没有结构**（我们多放了）；真值 > 0 ⇒ 真锚点。
     */
    private static void allAnchors(File region, long seed, int start, int n) {
        int pl = BlockStateHelper.getDefault("oak_planks");
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        Map<Long, Map<Integer, int[]>> truth = new LinkedHashMap<>();
        Map<Long, Chunk> ours = new LinkedHashMap<>();
        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                truth.put(WorldGenLevel.key(cx, cz), decode(tn));
                ours.put(WorldGenLevel.key(cx, cz), gen.generate(cx, cz));
            }
        }
        System.out.println("--- 逐锚点：真值/我方在包围盒内的 oak_planks ---");
        int real = 0, fake = 0, missed = 0;
        for (String key : new java.util.ArrayList<>(
                com.CharunCore.server.worldgen.structure2.MineshaftPieces.MINE_ANCHORS)) {
            String[] ab = key.split(",");
            int ax = Integer.parseInt(ab[0].trim()), az = Integer.parseInt(ab[1].trim());
            com.CharunCore.server.world.gen.WorldgenRandom wr =
                new com.CharunCore.server.world.gen.WorldgenRandom(
                    new com.CharunCore.server.world.gen.LegacyRandomSource(0L));
            wr.setLargeFeatureSeed(seed, ax, az);
            java.util.List<com.CharunCore.server.worldgen.structure2.MineshaftPieces.Piece> ps =
                com.CharunCore.server.worldgen.structure2.MineshaftPieces.generate(
                    wr, (ax << 4) + 2, (az << 4) + 2, false);
            int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
            for (com.CharunCore.server.worldgen.structure2.MineshaftPieces.Piece p : ps) {
                x0 = Math.min(x0, p.box.minX); x1 = Math.max(x1, p.box.maxX);
                z0 = Math.min(z0, p.box.minZ); z1 = Math.max(z1, p.box.maxZ);
            }
            long pT = 0, pO = 0;
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    Map<Integer, int[]> t = truth.get(WorldGenLevel.key(x >> 4, z >> 4));
                    Chunk o = ours.get(WorldGenLevel.key(x >> 4, z >> 4));
                    for (int y = -64; y < 64; y++) {
                        if (t != null && truthAt(t, x & 15, y, z & 15) == pl) pT++;
                        if (o != null && o.getBlock(x & 15, y, z & 15) == pl) pO++;
                    }
                }
            }
            boolean inRegion = ax >= start && ax < start + n && az >= start && az < start + n;
            System.out.printf("  锚点(%-4s,%-4s) %s 件数=%-4d X[%d..%d] Z[%d..%d] 真值planks=%-6d 我方planks=%d%n",
                ab[0], ab[1], inRegion ? " 区内" : "区外", ps.size(), x0, x1, z0, z1, pT, pO);
            if (inRegion) { if (pT > 0) real++; else fake++; }
        }
        System.out.println("  区内真锚点=" + real + "  区内假锚点(真值无结构)=" + fake);
    }

    private static void diffOneAnchor(File region, long seed, int ax, int az) {
        com.CharunCore.server.world.gen.WorldgenRandom wr =
            new com.CharunCore.server.world.gen.WorldgenRandom(
                new com.CharunCore.server.world.gen.LegacyRandomSource(0L));
        wr.setLargeFeatureSeed(seed, ax, az);
        wr.nextDouble();        // 【#139】findGenerationPoint 开头那次被丢弃的抽取
        java.util.List<com.CharunCore.server.worldgen.structure2.MineshaftPieces.Piece> ps =
            com.CharunCore.server.worldgen.structure2.MineshaftPieces.generate(
                wr, (ax << 4) + 2, (az << 4) + 2, false);
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        for (com.CharunCore.server.worldgen.structure2.MineshaftPieces.Piece p : ps) {
            x0 = Math.min(x0, p.box.minX); x1 = Math.max(x1, p.box.maxX);
            y0 = Math.min(y0, p.box.minY); y1 = Math.max(y1, p.box.maxY);
            z0 = Math.min(z0, p.box.minZ); z1 = Math.max(z1, p.box.maxZ);
        }
        System.out.println("=== 锚点 (" + ax + "," + az + ") 件数=" + ps.size()
            + " 包围盒 X[" + x0 + ".." + x1 + "] Y[" + y0 + ".." + y1 + "] Z[" + z0 + ".." + z1 + "] ===");

        // 【#142】比对方块可配置：`-Dcharun.diffBlock=oak_planks`
        String diffBlock = System.getProperty("charun.diffBlock", "oak_log");
        int log = BlockStateHelper.getDefault(diffBlock);
        System.out.println("  比对方块 = " + diffBlock + "（stateId=" + log + "）");
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        Map<Long, Chunk> ours = new LinkedHashMap<>();
        Map<Long, Map<Integer, int[]>> truth = new LinkedHashMap<>();
        for (int cx = x0 >> 4; cx <= (x1 >> 4); cx++) {
            for (int cz = z0 >> 4; cz <= (z1 >> 4); cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                truth.put(WorldGenLevel.key(cx, cz), decode(tn));
                ours.put(WorldGenLevel.key(cx, cz), gen.generate(cx, cz));
            }
        }
        // 包围盒内方块计数（判断"结构是否存在"）
        int pl = BlockStateHelper.getDefault("oak_planks");
        int fc = BlockStateHelper.getDefault("oak_fence");
        long[] cntT = new long[4], cntO = new long[4];   // [log, planks, fence, air]
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                int cx = x >> 4, cz = z >> 4, lx = x & 15, lz = z & 15;
                Map<Integer, int[]> t = truth.get(WorldGenLevel.key(cx, cz));
                Chunk o = ours.get(WorldGenLevel.key(cx, cz));
                for (int y = y0; y <= y1; y++) {
                    if (t != null) {
                        int v = truthAt(t, lx, y, lz);
                        if (v == log) cntT[0]++; else if (v == pl) cntT[1]++;
                        else if (v == fc) cntT[2]++; else if (v == 0) cntT[3]++;
                    }
                    if (o != null) {
                        int v = o.getBlock(lx, y, lz);
                        if (v == log) cntO[0]++; else if (v == pl) cntO[1]++;
                        else if (v == fc) cntO[2]++; else if (v == 0) cntO[3]++;
                    }
                }
            }
        }
        // 真值木板/原木的 y 分布（在包围盒 X/Z 范围内，扫全 y）—— 判断结构被放到了哪一层
        System.out.println("--- 真值 oak_planks/oak_log 按 y 带（包围盒 X/Z，全 y）---");
        long[][] yh = new long[24][2];
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                Map<Integer, int[]> t = truth.get(WorldGenLevel.key(x >> 4, z >> 4));
                if (t == null) continue;
                for (int y = -64; y < 320; y++) {
                    int v = truthAt(t, x & 15, y, z & 15);
                    if (v == pl) yh[(y + 64) >> 4][0]++;
                    else if (v == log) yh[(y + 64) >> 4][1]++;
                }
            }
        }
        for (int i = 0; i < yh.length; i++) {
            if (yh[i][0] == 0 && yh[i][1] == 0) continue;
            System.out.printf("  y %5d..%-5d planks=%-6d log=%d%n", i * 16 - 64, i * 16 - 49, yh[i][0], yh[i][1]);
        }
        System.out.printf("  包围盒内 oak_log/oak_planks/oak_fence/air  真值 %d/%d/%d/%d  我方 %d/%d/%d/%d%n",
            cntT[0], cntT[1], cntT[2], cntT[3], cntO[0], cntO[1], cntO[2], cntO[3]);

        int onlyT = 0, onlyO = 0, same = 0;
        StringBuilder sb = new StringBuilder();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                String rt = columnRuns(truth, x, z, y0 - 8, y1 + 8, log, true);
                String ro = columnRuns(ours, x, z, y0 - 8, y1 + 8, log, false);
                if (rt.equals(ro)) { same++; continue; }
                boolean tEmpty = rt.isEmpty(), oEmpty = ro.isEmpty();
                if (tEmpty) onlyO++; else if (oEmpty) onlyT++;
                if (sb.length() < 3000) {
                    sb.append(String.format("  (%d,%d) 真值[%s] 我方[%s]%n", x, z, rt, ro));
                }
            }
        }
        // 【#141】真值里该结构的每根栅栏：打印 (x,y,z) 与上下方方块，判断原版立栅栏的位置形态
        int ch = BlockStateHelper.getDefault("iron_chain");
        System.out.println("--- 真值 oak_fence / iron_chain 明细（该结构包围盒内，最多 12 条）---");
        int shownF = 0;
        for (int x = x0; x <= x1 && shownF < 12; x++) {
            for (int z = z0; z <= z1 && shownF < 12; z++) {
                Map<Integer, int[]> t = truth.get(WorldGenLevel.key(x >> 4, z >> 4));
                if (t == null) continue;
                for (int y = y0; y <= y1 && shownF < 12; y++) {
                    int v = truthAt(t, x & 15, y, z & 15);
                    if (v != fc && v != ch) continue;
                    System.out.printf("  (%d,%d,%d) %-10s 下=%-14s 上=%s%n", x, y, z,
                        v == fc ? "fence" : "chain",
                        BlockStateHelper.getName(truthAt(t, x & 15, y - 1, z & 15)),
                        BlockStateHelper.getName(truthAt(t, x & 15, y + 1, z & 15)));
                    shownF++;
                }
            }
        }
        System.out.println("--- 列 diff（只列不一致，最多 60 行）---");
        System.out.print(sb);
        System.out.println("--- 汇总 ---");
        System.out.println("  一致列=" + same + "  只真值有=" + onlyT + "  只我方有=" + onlyO);
    }

    private static String columnRuns(Map<?, ?> chunks, int x, int z, int yFrom, int yTo,
                                     int log, boolean isTruth) {
        int cx = x >> 4, cz = z >> 4, lx = x & 15, lz = z & 15;
        Object c = chunks.get(WorldGenLevel.key(cx, cz));
        if (c == null) return "";
        StringBuilder sb = new StringBuilder();
        int run = 0, start = 0;
        for (int y = yFrom; y <= yTo; y++) {
            int v;
            if (isTruth) {
                @SuppressWarnings("unchecked") Map<Integer, int[]> t = (Map<Integer, int[]>) c;
                v = truthAt(t, lx, y, lz);
            } else {
                v = ((Chunk) c).getBlock(lx, y, lz);
            }
            if (v == log) { if (run == 0) start = y; run++; }
            else if (run > 0) {
                if (sb.length() > 0) sb.append(',');
                sb.append(start).append('+').append(run);
                run = 0;
            }
        }
        if (run > 0) { if (sb.length() > 0) sb.append(','); sb.append(start).append('+').append(run); }
        return sb.toString();
    }

    /** 邻居分类（栅栏上下文统计用）。 */
    private static String cat(int v, int planks, int fence, int chain) {
        if (v == planks) return "planks";
        if (v == fence) return "fence";
        if (v == chain) return "chain";
        if (v == 0) return "air";
        return "solid";
    }

    /** 【#143】打印真值世界某点周围的切片（x 横、y 纵），用来判断"这是什么结构"。 */
    private static void printSlice(File region, int px, int py, int pz) {
        int cx = px >> 4, cz = pz >> 4;
        NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
        if (tn == null) { System.out.println("该区块不在真值 region 内"); return; }
        Map<Integer, int[]> t = decode(tn);
        System.out.println("=== 真值切片 @ (" + px + "," + py + "," + pz + ") 平面 z=" + pz
            + "，横轴 x=" + (px - 3) + ".." + (px + 3) + "，纵轴 y=" + (py + 5) + ".." + (py - 3) + " ===");
        for (int y = py + 5; y >= py - 3; y--) {
            StringBuilder sb = new StringBuilder(String.format("  y=%-4d ", y));
            for (int x = px - 3; x <= px + 3; x++) {
                sb.append(shortTag(truthAt(t, x & 15, y, pz & 15)));
            }
            System.out.println(sb);
        }
    }

    /** 方块名的两字符缩写（切片打印用）。 */
    private static String shortTag(int id) {
        if (id == 0) return " . ";
        String n = BlockStateHelper.getName(id);
        if (n == null) return " ? ";
        if (n.startsWith("minecraft:")) n = n.substring(10);
        return switch (n) {
            case "oak_planks" -> " P ";
            case "oak_fence" -> " F ";
            case "oak_log" -> " L ";
            case "iron_chain" -> " C ";
            case "cave_air" -> " c ";
            case "air" -> " . ";
            default -> " # ";
        };
    }

    private static int truthAt(Map<Integer, int[]> truth, int lx, int y, int lz) {
        int[] sec = truth.get(y >> 4);
        if (sec == null) return 0;
        return sec[((y & 15) << 8) | (lz << 4) | lx];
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

    private ProbeOakColumns() {}
}
