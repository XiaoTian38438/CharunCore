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
 * 主世界植被（step 9 VEGETAL_DECORATION）对拍：手写 placeTrees/placeGroundCover
 * vs JSON 特征管线（`-Dcharun.jsonVeg`）。
 *
 * <p>同时输出区块生成耗时，用于判断"忠实度提升"是否值得"性能代价"。
 *
 * <p>用法：{@code ProbeVegParity [chunks=6] [seed=1234567]}
 */
public final class ProbeVegParity {

    /**
     * 【红测开关】`-Dcharun.vegOnePass=true`：恢复 #121 修复前的"逐区块即时计数"。
     *
     * <p>用来证明本用例有判别力：同一片区域、同一份代码，只改计数口径，
     * `large_fern` 会从 1100 掉到 937（-17.5%）、`fern` 从 854 掉到 743。
     */
    private static final boolean VEG_ONE_PASS =
        Boolean.parseBoolean(System.getProperty("charun.vegOnePass", "false"));

    /**
     * 【诊断】`-Dcharun.vegBelow=<方块名>`：统计该方块**下方那块**的分布（真值 vs 我方）。
     *
     * <p>用途：验证"支撑判定过宽"这类假设。原版 `SimpleBlockFeature` 落块前会调
     * `state.canSurvive(level, pos)`，而 `BushBlock`（`short_grass`）的 `canSurvive` =
     * `下方 ∈ #dirt ∪ {farmland}`（字节码 `ejg.b` → `bdp.ae` / `dzs.cZ`）。
     * 若我方在 `stone`/`sand`/`gravel`/`snow` 上落了大量草而真值几乎没有，
     * 就说明 `BlockPredicates.hasSolidTop`（任意固体）这个近似是过量来源。
     */
    private static final String VEG_BELOW = System.getProperty("charun.vegBelow");

    /**
     * 【诊断】`-Dcharun.vegBiome=<方块名>`：按**群系**聚合该方块的 (真值, 我方) 计数。
     *
     * <p>用途：区分"所有群系一起多 45%"（= 特征本体/放置修饰符问题）与
     * "某一个群系多 3 倍"（= 该群系的 placed_feature 清单或参数问题）。
     * 群系标签取自我方 `featureBiomeAt`（#115 已证群系指派对齐，标签可比）。
     */
    private static final String VEG_BIOME = System.getProperty("charun.vegBiome");

    /** 【诊断】`-Dcharun.vegPerChunk=<方块名>`：按区块统计（区分"片数少"与"每片产量高"）。 */
    private static final String VEG_CHUNK = System.getProperty("charun.vegPerChunk");

    /** 【诊断】`-Dcharun.vegYBand=<方块名>`：按 16 格 y 带统计（区分"树"与"地下结构"）。 */
    private static final String VEG_YBAND = System.getProperty("charun.vegYBand");

    /** 【诊断】`-Dcharun.vegRate=true`：打印各群系区块数 + `patch` 类特征的「成功/尝试」率。 */
    private static final boolean VEG_RATE = Boolean.parseBoolean(System.getProperty("charun.vegRate", "false"));

    /** 真值区块里 (lx, y, lz) 的 stateId；越界/缺层返回 0（air）。 */
    private static int truthAt(Map<Integer, int[]> truth, int lx, int y, int lz) {
        int[] sec = truth.get(y >> 4);
        if (sec == null) return 0;
        return sec[((y & 15) << 8) | (lz << 4) | lx];
    }

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = args.length > 2 ? Integer.parseInt(args[2]) : -n;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        String[] watch = {
            "short_grass", "tall_grass", "fern", "large_fern", "dead_bush",
            "dandelion", "poppy", "oxeye_daisy", "cornflower", "azure_bluet", "allium",
            "oak_log", "oak_leaves", "spruce_log", "spruce_leaves",
            "birch_log", "birch_leaves", "grass_block", "dirt", "stone", "water",
            "seagrass", "tall_seagrass", "kelp", "kelp_plant", "snow", "ice", "frosted_ice",
            "moss_block", "big_dripleaf", "small_dripleaf", "pointed_dripstone",
            "glow_lichen", "cave_vines", "cave_vines_plant", "spore_blossom"
        };
        Map<String, long[]> hist = new LinkedHashMap<>();
        for (String w : watch) hist.put(w, new long[2]);

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        long both = 0, onlyT = 0, onlyO = 0, genNanos = 0;
        java.util.List<Object[]> pairs = new java.util.ArrayList<>();
        Map<String, Integer> chunkBiome = new LinkedHashMap<>();
        int ok = 0;
        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth;
                try { truth = decode(tn); } catch (Throwable t) { continue; }
                long t0 = System.nanoTime();
                Chunk ours = gen.generate(cx, cz);
                genNanos += System.nanoTime() - t0;
                ok++;
                // ★★★【#121】不能在这里立刻计数！`patch_*` 的 `xz_spread=7` 会把方块放到
                //   **邻区块**；逐区块"生成完立刻数中心区块"时，落进**已统计过**的邻区块
                //   的那些永远数不到（落进尚未统计的邻区块才会计入）⇒ 系统性低估。
                //   实测 `large_fern`：即时计数 937，全区域生成后重读 **1100**（+17.5%）。
                //   修法：先把 (真值, 区块) 收集起来，**整片区域生成完之后**再统一计数。
                pairs.add(new Object[]{truth, ours, cx, cz});
                if (VEG_RATE) {
                    int bid = gen.featureBiomeAt((cx << 4) + 8, 70, (cz << 4) + 8);
                    String bn = bid < 0 ? "<unknown>"
                        : com.CharunCore.server.utils.RegistryHelper.biomeIdToName(bid);
                    if (bn != null && bn.startsWith("minecraft:")) bn = bn.substring(10);
                    chunkBiome.merge(bn == null ? "<null>" : bn, 1, Integer::sum);
                }
                if (VEG_ONE_PASS) for (int y = -64; y < 200; y++) {
                    int[] sec = truth.get(y >> 4);
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int t = sec == null ? 0 : sec[((y & 15) << 8) | (lz << 4) | lx];
                            int o = ours.getBlock(lx, y, lz);
                            boolean ta = isAir(t), oa = isAir(o);
                            if (ta && oa) both++;
                            else if (ta) onlyT++;
                            else if (oa) onlyO++;
                            String tnm = base(t), onm = base(o);
                            long[] ht = hist.get(tnm);
                            if (ht != null) ht[0]++;
                            long[] ho = hist.get(onm);
                            if (ho != null) ho[1]++;
                        }
                    }
                }
            }
        }
        // ── 第二遍：全区域生成完之后统一计数（见上方 #121 注释）──
        if (VEG_ONE_PASS) pairs.clear();
        Map<String, Long> belowT = new LinkedHashMap<>(), belowO = new LinkedHashMap<>();
        Map<String, long[]> byBiome = new LinkedHashMap<>();
        Map<String, long[]> byChunk = new java.util.TreeMap<>();
        Map<Integer, long[]> byY = new java.util.TreeMap<>();
        for (Object[] pr : pairs) {
            int pcx = (Integer) pr[2], pcz = (Integer) pr[3];
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> truth = (Map<Integer, int[]>) pr[0];
            Chunk ours = (Chunk) pr[1];
            for (int y = -64; y < 200; y++) {
                int[] sec = truth.get(y >> 4);
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int t = sec == null ? 0 : sec[((y & 15) << 8) | (lz << 4) | lx];
                        int o = ours.getBlock(lx, y, lz);
                        boolean ta = isAir(t), oa = isAir(o);
                        if (ta && oa) both++;
                        else if (ta) onlyT++;
                        else if (oa) onlyO++;
                        String tnm = base(t), onm = base(o);
                        long[] ht = hist.get(tnm);
                        if (ht != null) ht[0]++;
                        long[] ho = hist.get(onm);
                        if (ho != null) ho[1]++;
                        if (VEG_BELOW != null) {
                            if (VEG_BELOW.equals(tnm)) {
                                belowT.merge(belowName(truth, lx, y - 1, lz), 1L, Long::sum);
                            }
                            if (VEG_BELOW.equals(onm)) {
                                belowO.merge(belowName(ours, lx, y - 1, lz), 1L, Long::sum);
                            }
                        }
                        if (VEG_CHUNK != null && (VEG_CHUNK.equals(tnm) || VEG_CHUNK.equals(onm))) {
                            long[] acc = byChunk.computeIfAbsent(
                                String.format("%4d,%4d", pcx, pcz), k -> new long[2]);
                            if (VEG_CHUNK.equals(tnm)) acc[0]++;
                            if (VEG_CHUNK.equals(onm)) acc[1]++;
                        }
                        if (VEG_YBAND != null && (VEG_YBAND.equals(tnm) || VEG_YBAND.equals(onm))) {
                            long[] acc = byY.computeIfAbsent(y >> 4, k -> new long[2]);
                            if (VEG_YBAND.equals(tnm)) acc[0]++;
                            if (VEG_YBAND.equals(onm)) acc[1]++;
                        }
                        if (VEG_BIOME != null && (VEG_BIOME.equals(tnm) || VEG_BIOME.equals(onm))) {
                            int wx = (ours.getX() << 4) + lx, wz = (ours.getZ() << 4) + lz;
                            int bid = gen.featureBiomeAt(wx, y, wz);
                            String bn = bid < 0 ? "<unknown>"
                                : com.CharunCore.server.utils.RegistryHelper.biomeIdToName(bid);
                            if (bn != null && bn.startsWith("minecraft:")) bn = bn.substring(10);
                            long[] acc = byBiome.computeIfAbsent(bn == null ? "<null>" : bn,
                                k -> new long[2]);
                            if (VEG_BIOME.equals(tnm)) acc[0]++;
                            if (VEG_BIOME.equals(onm)) acc[1]++;
                        }
                    }
                }
            }
        }
        System.out.println("=== 主世界植被对拍 (区块 " + n + "x" + n + " X/Z[-" + n + "..-1], seed=" + seed
            + ", jsonVeg=" + DensityRouterChunkGenerator.JSON_VEG + ") ===");
        System.out.println("可比区块=" + ok + "  生成耗时="
            + String.format("%.1f ms/区块", ok == 0 ? 0.0 : genNanos / 1e6 / ok));
        if (VEG_RATE) {
            System.out.println("--- 逐修饰器漏斗（进入该步的位置数）---");
            for (String feat : new String[]{"lush_caves_vegetation", "lush_caves_ceiling_vegetation",
                                            "patch_grass_forest", "patch_grass_taiga_2",
                                            "trees_birch_and_oak_leaf_litter", "trees_taiga",
                                            "patch_large_fern"}) {
                System.out.println("  [" + feat + "]");
                com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline.OP_CALLS.entrySet()
                    .stream().filter(e -> e.getKey().startsWith(feat + "#"))
                    .sorted(java.util.Comparator.comparingInt(e -> {
                        String k = e.getKey();
                        int a = k.indexOf('#') + 1, b = k.indexOf(':');
                        return Integer.parseInt(k.substring(a, b));
                    }))
                    .forEach(e -> System.out.printf("    %-52s %8d%n", e.getKey(), e.getValue()));
            }
        }
        if (VEG_RATE) {
            System.out.println("--- 树种调用计数 ---");
            com.CharunCore.server.worldgen.feature.vanilla.TreeFeatureVanilla.TREE_SPECIES.entrySet()
                .stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .forEach(e -> System.out.printf("  %-44s %6d%n", e.getKey(), e.getValue()));
        }
        if (VEG_RATE) {
            long[] rs = com.CharunCore.server.worldgen.structure2.RandomSpreadStructurePlacement.RS_STATS;
            System.out.println("--- random_spread 结构锚点判定 ---");
            System.out.printf("  调用=%d 候选命中=%d frequency通过=%d exclusion否决=%d%n",
                rs[0], rs[1], rs[2], rs[3]);
            System.out.println("  ★ frequency通过/调用 = "
                + (rs[0] == 0 ? "n/a" : String.format("%.4f", (double) rs[2] / rs[0])));
        }
        if (VEG_RATE) {
            long[] ps = com.CharunCore.server.worldgen.structure2.MineshaftPieces.PILLAR_STATS;
            System.out.println("--- 矿道支撑柱结局 ---");
            System.out.printf("  调用=%d 向下立柱=%d(原木 %d) 向上挂栏栅=%d(铁链 %d) 都没成=%d%n",
                ps[0], ps[1], ps[2], ps[3], ps[4], ps[5]);
        }
        if (VEG_RATE) {
            java.util.List<long[]> ms =
                com.CharunCore.server.worldgen.structure2.MineshaftPieces.MINE_STATS;
            System.out.println("--- 矿道（mineshaft）逐座统计：共 " + ms.size() + " 条记录 ---");
            java.util.Set<String> uniq = new java.util.LinkedHashSet<>();
            for (long[] m : ms) {
                uniq.add(m[0] + "件 span=" + m[3] + " 原始y=" + m[1] + ".." + m[2]
                    + " target=" + m[4] + " dy=" + m[5] + " 移动后=" + m[6] + ".." + m[7]);
            }
            uniq.forEach(u -> System.out.println("  " + u));
            // ★ 有多少座矿道的包围盒真正与"这 n×n 个生成区块"相交（真值隐含约 4.6 座）
            int rx0 = start << 4, rx1 = (start + n) * 16 - 1;
            java.util.Set<String> hit = new java.util.LinkedHashSet<>();
            for (long[] m : ms) {
                if (m.length < 12) continue;
                if (m[9] < rx0 || m[8] > rx1 || m[11] < rx0 || m[10] > rx1) continue;
                hit.add(m[0] + "/" + m[3] + "/" + m[4] + "/" + m[8] + "/" + m[10]);
            }
            System.out.println("  ★★★ 与 " + n + "x" + n + " 生成区块相交的矿道数 = " + hit.size()
                + "（按 frequency 0.004 反推约 4~5 座）");
            System.out.println("  锚点列表: "
                + com.CharunCore.server.worldgen.structure2.MineshaftPieces.MINE_ANCHORS);
            System.out.println("  ★ 不同结果数=" + uniq.size() + "（记录数远大于它 ⇒ 同一结构被反复重建）");
            System.out.println("  ★★ 不同锚点区块数="
                + com.CharunCore.server.worldgen.structure2.MineshaftPieces.MINE_ANCHORS.size()
                + "  ⇒ 每 " + String.format("%.1f", 324.0 / Math.max(1,
                    com.CharunCore.server.worldgen.structure2.MineshaftPieces.MINE_ANCHORS.size()))
                + " 区块一座（原版 frequency=0.004 ⇒ 约每 250 区块一座）");
            System.out.println("  ★★ 不同锚点区块数="
                + com.CharunCore.server.worldgen.structure2.MineshaftPieces.MINE_ANCHORS.size()
                + "  ⇒ 每 " + String.format("%.1f", 324.0 / Math.max(1,
                    com.CharunCore.server.worldgen.structure2.MineshaftPieces.MINE_ANCHORS.size()))
                + " 区块一座（原版 frequency=0.004 ⇒ 约每 250 区块一座）");
        }
        if (VEG_RATE) {
            System.out.println("--- would_survive 失败时的下方方块 ---");
            com.CharunCore.server.worldgen.feature.vanilla.BlockPredicates.WS_FAIL.entrySet()
                .stream().sorted((x, y) -> Long.compare(y.getValue(), x.getValue())).limit(12)
                .forEach(e -> System.out.printf("  %-30s %6d%n", e.getKey(), e.getValue()));
        }
        if (VEG_RATE) {
            long[] vp = com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.VP_STATS;
            System.out.println("--- vegetation_patch 分阶段 ---");
            System.out.printf("  调用=%d (ceiling=%d) 候选列=%d 扫描通过=%d 铺地成功=%d 植被尝试=%d%n",
                vp[0], vp[1], vp[2], vp[3], vp[4], vp[5]);
            System.out.println("  depth 直方图: "
                + com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.VP_DEPTH);
        }
        if (VEG_RATE) {
            System.out.println("--- patch 成功点的 dy / 下方分布 ---");
            com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.PATCH_DY.entrySet()
                .stream().filter(e -> e.getKey().startsWith("patch_grass_forest")
                    || e.getKey().startsWith("patch_grass_taiga_2")
                    || e.getKey().startsWith("patch_large_fern"))
                .sorted(java.util.Comparator.comparing(e -> e.getKey()))
                .forEach(e -> System.out.printf("  %-46s %6d%n", e.getKey(), e.getValue()));
        }
        // ── 【诊断】按群系的区块数（用于把"每区块期望产量"换算成绝对量）──
        if (VEG_RATE) {
            System.out.println("--- 区块数按群系 ---");
            chunkBiome.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .forEach(e -> System.out.printf("  %-30s %4d 区块%n", e.getKey(), e.getValue()));
            System.out.println("--- patch 成功率（累计，含 calls/tries/successes）---");
            com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.PATCH_STAT.entrySet()
                .stream().filter(e -> e.getKey().contains("grass") || e.getKey().contains("moss")
                    || e.getKey().contains("flower") || e.getKey().contains("fern")
                    || e.getKey().contains("dripleaf") || e.getKey().contains("cave_vines"))
                .sorted((a, b) -> Long.compare(b.getValue()[1], a.getValue()[1]))
                .forEach(e -> {
                    long[] v = e.getValue();
                    System.out.printf("  %-32s calls=%-5d tries=%-7d blocks=%-6d 成功/尝试=%5.2f%%%n",
                        e.getKey(), v[0], v[1], v[2],
                        v[1] == 0 ? 0.0 : 100.0 * v[2] / v[1]);
                });
        }
        System.out.printf("空气 IoU = %.2f%%  both=%d onlyTruth=%d onlyOurs=%d%n",
            100.0 * both / Math.max(1, both + onlyT + onlyO), both, onlyT, onlyO);
        System.out.printf("%-16s %10s %10s %9s%n", "方块", "真值", "我方", "我方/真值");
        for (Map.Entry<String, long[]> e : hist.entrySet()) {
            long t = e.getValue()[0], o = e.getValue()[1];
            if (t == 0 && o == 0) continue;
            System.out.printf("%-16s %10d %10d %9s%n", e.getKey(), t, o,
                t == 0 ? "n/a" : String.format("%.1f%%", 100.0 * o / t));
        }
        String chunkAt = System.getProperty("charun.vegChunkAt");
        if (chunkAt != null && !chunkAt.isEmpty()) {
            String[] ca = chunkAt.split(",");
            String key = String.format("%4d,%4d", Integer.parseInt(ca[0].trim()),
                Integer.parseInt(ca[1].trim()));
            long[] v = byChunk.get(key);
            System.out.println("--- 区块 " + key + " 的 " + VEG_CHUNK + "：真值 "
                + (v == null ? 0 : v[0]) + " / 我方 " + (v == null ? 0 : v[1]) + " ---");
        }
        if (VEG_CHUNK != null) {
            System.out.println("--- " + VEG_CHUNK + " 逐区块（只列有差异的前 20）---");
            long sumT = 0, sumO = 0;
            java.util.List<Map.Entry<String, long[]>> es = new java.util.ArrayList<>(byChunk.entrySet());
            for (Map.Entry<String, long[]> e : es) { sumT += e.getValue()[0]; sumO += e.getValue()[1]; }
            es.sort((a, b) -> Long.compare(
                Math.abs(b.getValue()[1] - b.getValue()[0]), Math.abs(a.getValue()[1] - a.getValue()[0])));
            System.out.printf("  %-12s %8s %8s %8s%n", "chunk", "真值", "我方", "差");
            for (int i = 0; i < Math.min(20, es.size()); i++) {
                long[] v = es.get(i).getValue();
                if (v[0] == v[1]) continue;
                System.out.printf("  %-12s %8d %8d %+8d%n", es.get(i).getKey(), v[0], v[1], v[1] - v[0]);
            }
            int nz = 0, bothNz = 0, cOnlyO = 0, cOnlyT = 0;
            for (Map.Entry<String, long[]> e : byChunk.entrySet()) {
                long t = e.getValue()[0], o = e.getValue()[1];
                if (t > 0 || o > 0) nz++;
                if (t > 0 && o > 0) bothNz++;
                if (t == 0 && o > 0) cOnlyO++;
                if (o == 0 && t > 0) cOnlyT++;
            }
            System.out.printf("  合计 真值=%d 我方=%d；有该方块的区块 %d（双方都有 %d，只我方 %d，只真值 %d）%n",
                sumT, sumO, nz, bothNz, cOnlyO, cOnlyT);
            System.out.printf("  双方都有的区块上：真值 %d / 我方 %d = %.1f%%（同一批区块内的产量比）%n",
                sumT - 0, sumO, sumT == 0 ? 0.0 : 100.0 * sumO / sumT);
        }
        if (VEG_YBAND != null) {
            System.out.println("--- " + VEG_YBAND + " 按 y 带（section）统计 ---");
            System.out.printf("%-10s %10s %10s%n", "section(y)", "真值", "我方");
            byY.forEach((k, v) -> System.out.printf("%-10s %10d %10d%n",
                (k * 16) + ".." + (k * 16 + 15), v[0], v[1]));
        }
        if (VEG_BIOME != null) {
            System.out.println("--- " + VEG_BIOME + " 按群系聚合 ---");
            System.out.printf("%-34s %8s %8s %9s%n", "群系", "真值", "我方", "我方/真值");
            byBiome.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue()[1] - b.getValue()[0],
                                               a.getValue()[1] - a.getValue()[0]))
                .forEach(e -> {
                    long t = e.getValue()[0], o = e.getValue()[1];
                    System.out.printf("%-34s %8d %8d %9s%n", e.getKey(), t, o,
                        t == 0 ? "n/a" : String.format("%.1f%%", 100.0 * o / t));
                });
        }
        if (VEG_BELOW != null) {
            long tSum = belowT.values().stream().mapToLong(Long::longValue).sum();
            long oSum = belowO.values().stream().mapToLong(Long::longValue).sum();
            System.out.println("--- " + VEG_BELOW + " 下方方块分布 (真值 " + tSum + " / 我方 " + oSum + ") ---");
            java.util.Set<String> keys = new java.util.TreeSet<>();
            keys.addAll(belowT.keySet());
            keys.addAll(belowO.keySet());
            System.out.printf("%-22s %8s %8s %10s %10s%n", "下方方块", "真值", "占比", "我方", "占比");
            for (String k : keys) {
                long tv = belowT.getOrDefault(k, 0L), ov = belowO.getOrDefault(k, 0L);
                System.out.printf("%-22s %8d %7.1f%% %10d %9.1f%%%n", k, tv,
                    tSum == 0 ? 0.0 : 100.0 * tv / tSum, ov,
                    oSum == 0 ? 0.0 : 100.0 * ov / oSum);
            }
        }
        long[] sg = com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.SG_STATS;
        System.out.println("--- seagrass 分阶段 ---");
        System.out.printf("  调用=%d 地板非水=%d 高草上方非水=%d 成功=%d%n", sg[0], sg[1], sg[2], sg[3]);
        com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.SG_REJECT.entrySet().stream()
            .sorted((a, b) -> b.getValue() - a.getValue()).limit(8)
            .forEach(e -> System.out.println("    被拒方块 " + e.getKey() + " x" + e.getValue()));
        com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.SG_REJECT.entrySet().stream()
            .sorted((a, b) -> b.getValue() - a.getValue()).limit(8)
            .forEach(e -> System.out.println("    被拒方块 " + e.getKey() + " x" + e.getValue()));
        long[] mf = com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline.MF_STATS;
        System.out.println("--- glow_lichen 分阶段 ---");
        System.out.printf("  调用=%d  origin 命中=%d  搜索命中=%d  额外扩散=%d%n",
            mf[3], mf[0], mf[1], mf[2]);
        System.out.flush();
        System.exit(0);
    }

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return st == 0 ? "air" : null;
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    /** 真值区块里某位置下方的方块名（用于 `-Dcharun.vegBelow` 诊断）。 */
    private static String belowName(Map<Integer, int[]> truth, int lx, int y, int lz) {
        String n = base(truthAt(truth, lx, y, lz));
        return n == null ? "<unknown>" : n;
    }

    /** 我方区块里某位置下方的方块名。 */
    private static String belowName(Chunk ours, int lx, int y, int lz) {
        if (y < ours.getMinY() || y >= ours.getMinY() + ours.getSectionCount() * 16) return "<out-of-range>";
        String n = base(ours.getBlock(lx, y, lz));
        return n == null ? "<unknown>" : n;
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

    private ProbeVegParity() {}
}
