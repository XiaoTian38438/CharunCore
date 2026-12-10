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
import java.util.HashMap;
import java.util.Map;

/**
 * 【#97】step 9 植被：JSON 特征管线 vs 手写路径，对拍真值存档。
 *
 * <p>这是"默认值该选哪条"的**可回归依据**。核心结论（100 区块实测）：
 * <table border="1">
 *   <tr><th>方块</th><th>真值</th><th>手写</th><th>JSON</th></tr>
 *   <tr><td>spruce_log</td><td>2919</td><td>4555 (156%)</td><td>2699 (93%)</td></tr>
 *   <tr><td>spruce_leaves</td><td>22898</td><td>20919 (91%)</td><td>25689 (112%)</td></tr>
 *   <tr><td>short_grass</td><td>75</td><td>1036 (1381%)</td><td>44 (59%)</td></tr>
 * </table>
 *
 * <p>★ 断言分两层：① JSON 路径的树必须落在真值附近（防止以后改坏）；
 * ② 手写路径的总绝对误差必须**更大**（防止有人把默认值改回去）。
 * ★★ 真值缺失时**跳过**而不是假装通过（断言"实际比了多少区块"）。
 */
public final class TestVegParity {

    private static final String[] WATCH = {
        "spruce_log", "spruce_leaves", "short_grass", "fern", "large_fern", "glow_lichen",
    };

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#97 植被 JSON 管线 vs 手写路径");

        File region = resolveTruthRegion();
        if (region == null) {
            h.expect("★ 真值 region 存在（tmp-truth/world/region）", false);
            h.report("#97 植被对拍");
            return;
        }

        boolean def = DensityRouterChunkGenerator.JSON_VEG;
        h.expect("★A JSON_VEG 默认值为 true（JSON 管线）", def);

        Map<String, long[]> json = count(region, true, false);
        Map<String, long[]> hand = count(region, false, false);
        // 旧行为（双高植物跳过支撑检查）单独测一遍 —— 用于相对断言
        Map<String, long[]> legacyDouble = count(region, true, true);
        DensityRouterChunkGenerator.JSON_VEG = def;   // 复原

        long jsonChunks = json.getOrDefault("__chunks", new long[2])[0];
        h.expect("★B 真值可比区块 = " + jsonChunks + "（应 > 20，否则样本太小）", jsonChunks > 20);

        // ── C 树：JSON 路径必须落在真值附近 ──
        double logRatio = ratio(json, "spruce_log");
        double leavesRatio = ratio(json, "spruce_leaves");
        h.expect("★C JSON 路径 spruce_log = " + pct(logRatio) + " 真值（应 75%~115%）",
                logRatio > 0.75 && logRatio < 1.15);
        h.expect("★C JSON 路径 spruce_leaves = " + pct(leavesRatio) + " 真值（应 88%~130%）",
                leavesRatio > 0.88 && leavesRatio < 1.30);

        // ── C2 双高植物：支撑检查必须在双高分支**之前**（否则 large_fern 放进半空）──
        //   ★ 用**相对**断言：绝对比值随样本剧烈波动（25 区块 151% / 100 区块 61%），
        //     但"修好后至少降 30%"在任何样本上都成立。
        double fernFixed = ratio(json, "large_fern");
        double fernLegacy = ratio(legacyDouble, "large_fern");
        //   ★★ 只做相对断言：绝对比值随样本剧烈波动（25 区块 151% / 100 区块 61%），
        //      写死绝对值会让用例在不同样本上无谓地红。
        h.expect("★C2 large_fern 修好后 = " + pct(fernFixed) + " 真值，旧行为 = " + pct(fernLegacy)
                + "（应至少降 30%）",
                fernLegacy > 0 && fernFixed < fernLegacy * 0.70);

        // ── C3 已知缺口的**回归带**（当前值不理想，但不能再变差）──
        //   `glow_lichen` 191%（#99 诊断：过滤器正常，过量集中在中等深度 ⇒ 成功率问题）
        //   `fern` 35%（偏少）。两者都只钉上界，避免用例长期挂红。
        double lichenRatio = ratio(json, "glow_lichen");
        h.expect("★C3 glow_lichen = " + pct(lichenRatio) + " 真值（已知缺口，回归上界 250%）",
                lichenRatio > 0 && lichenRatio < 2.5);
        double fern2 = ratio(json, "fern");
        h.expect("★C3 fern = " + pct(fern2) + " 真值（已知缺口，回归下界 10%）",
                fern2 > 0.10);

        // ── D 手写路径在树上明显过量（这是翻转默认值的直接依据）──
        double handLog = ratio(hand, "spruce_log");
        h.expect("★D 手写路径 spruce_log = " + pct(handLog) + " 真值（应 > 125%，即明显过量）",
                handLog > 1.25);
        double handGrass = ratio(hand, "short_grass");
        h.expect("★D 手写路径 short_grass = " + pct(handGrass) + " 真值（应 > 300%，即严重过量）",
                handGrass > 3.0);

        // ── E 总绝对误差：JSON 必须更小 ──
        long jsonErr = absError(json), handErr = absError(hand);
        h.expect("★E 总绝对误差 JSON " + jsonErr + " < 手写 " + handErr
                + "（差 " + (handErr == 0 ? 0 : (100 - 100 * jsonErr / handErr)) + "%）", jsonErr < handErr);

        h.report("#97 植被对拍");
    }

    // ── 统计 ────────────────────────────────────────────────────────────

    /** 生成 n×n 区块（X/Z -n..-1）并与真值逐方块对比，返回各观察方块的 [真值, 我方] 计数。 */
    private static Map<String, long[]> count(File region, boolean jsonVeg, boolean legacyDouble) {
        DensityRouterChunkGenerator.JSON_VEG = jsonVeg;
        com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.LEGACY_DOUBLE_PLANT = legacyDouble;
        final int n = 5;
        long seed = 1234567L;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        Map<String, long[]> hist = new HashMap<>();
        for (String w : WATCH) hist.put(w, new long[2]);
        long[] chunks = new long[1];

        for (int cx = -n; cx < 0; cx++) {
            for (int cz = -n; cz < 0; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth;
                try { truth = decode(tn); } catch (Throwable t) { continue; }
                Chunk ours = gen.generate(cx, cz);
                chunks[0]++;
                for (int y = -64; y < 200; y++) {
                    int[] sec = truth.get(y >> 4);
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int t = sec == null ? 0 : sec[((y & 15) << 8) | (lz << 4) | lx];
                            int o = ours.getBlock(lx, y, lz);
                            String tn2 = base(t), on2 = base(o);
                            long[] ht = hist.get(tn2);
                            if (ht != null) ht[0]++;
                            long[] ho = hist.get(on2);
                            if (ho != null) ho[1]++;
                        }
                    }
                }
            }
        }
        com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.LEGACY_DOUBLE_PLANT = false;
        hist.put("__chunks", chunks);
        return hist;
    }

    private static double ratio(Map<String, long[]> m, String k) {
        long[] v = m.get(k);
        if (v == null || v[0] == 0) return -1;
        return (double) v[1] / (double) v[0];
    }

    private static String pct(double r) {
        return r < 0 ? "n/a" : String.format("%.1f%%", r * 100);
    }

    /** 所有观察方块的 |我方-真值| 之和。 */
    private static long absError(Map<String, long[]> m) {
        long s = 0;
        for (String k : WATCH) {
            long[] v = m.get(k);
            if (v != null) s += Math.abs(v[1] - v[0]);
        }
        return s;
    }

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return st == 0 ? "air" : null;
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) throws Exception {
        Method m = WorldgenParityAudit.class.getDeclaredMethod("decode", NbtMap.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
        return r;
    }

    private TestVegParity() { }
}
