package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 手写树的**每区块密度**是否对齐原版（按群系分）。
 *
 * <h2>根因（2026-10-25）</h2>
 * 旧实现两个问题叠加：
 * <ol>
 *   <li><b>密度模型</b>：每区块固定 64 次尝试 + {@code treeThreshold}（三种 taiga 与
 *       forest/birch 共用 5）⇒ 期望 64/5 ≈ 12.8 次候选，是原版 count（10.10）的
 *       <b>1.27 倍</b>。原版 count 逐字取自 jar 的 {@code placed_feature/trees_*.json}
 *       （全是 weighted_list）：taiga/old_growth_spruce/old_growth_pine/grove/forest/
 *       birch_forest = <b>10.10</b>、flower_forest 6.10、windswept_forest 3.10、
 *       jungle 50.10、sparse_jungle/swamp/windswept_savanna 2.10、mangrove_swamp 25、
 *       savanna 1.10、river(trees_water) 0.10、plains 0.05、meadow rarity 100。</li>
 *   <li><b>多余的间距检查</b>：{@code MIN_TREE_DIST=3} 让密林里大量候选被跳过，
 *       而原版树特征之间<b>没有最小间距</b>（{@code count} 每次尝试独立选址）。</li>
 * </ol>
 *
 * <h2>修法</h2>
 * {@code threshold ≈ 64 / 原版count}；count &lt; 1 的群系（plains 0.05 / river 0.10 /
 * windswept_hills 0.10 / meadow）改用**区块级 rarity_filter**（threshold 表达不了
 * 0.05 棵/区块）；去掉间距检查。
 *
 * <h2>效果（256 区块、chunk 0..15，按 log 段计）</h2>
 * 三种 taiga 合计 7783/7891 = <b>98.7%</b>（修前 pine 65% / spruce 83% / taiga 129%）。
 */
public final class TestTreeDensity {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("手写树密度: 按群系对齐原版 count");

        int oak = BlockStateHelper.getDefault("oak_log");
        int spruce = BlockStateHelper.getDefault("spruce_log");
        int birch = BlockStateHelper.getDefault("birch_log");
        int spruceLeaves = BlockStateHelper.getDefault("spruce_leaves");
        h.expect("自检: oak/spruce/birch log 与 spruce_leaves 均已注册",
            oak > 0 && spruce > 0 && birch > 0 && spruceLeaves > 0);

        File region = resolveTruthRegion();
        h.expect("自检: 真值 region 可读", region != null);
        if (region == null) {
            h.note("真值 region 缺失，跳过密度断言（不误报）");
            h.report("树密度 TreeDensity");
            h.removePlayers();
            return;
        }

        DensityRouterChunkGenerator.JSON_VEG = false;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        // 只统计 taiga 族（本采样区的主体群系，且原版 count 表最完整）
        Map<String, long[]> byBiome = new LinkedHashMap<>();   // [truth, ours]
        long truthTotal = 0, oursTotal = 0, truthLeaves = 0, oursLeaves = 0;
        int loaded = 0;
        for (int cx = 0; cx < 16; cx++) {
            for (int cz = 0; cz < 16; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth = decode(tn);
                if (truth == null) continue;
                Chunk ours = gen.generate(cx, cz);
                loaded++;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int tsy = topSolidY(ours, lx, lz);
                        String bn = RegistryHelper.biomeIdToName(
                            ours.getBiome(lx, Math.max(tsy, 63), lz));
                        if (bn == null || !bn.contains("taiga")) continue;
                        long myLogs = 0, truthLogs = 0, myLv = 0, truthLv = 0;
                        for (int y = 40; y < 140; y++) {
                            int o = ours.getBlock(lx, y, lz);
                            if (o == oak || o == spruce || o == birch) myLogs++;
                            // ★ 用**名字**比较而非 state id：真值存档里的 leaves 带
                            //   `distance`/`persistent` 等属性，`getDefault` 的 id 匹配不上。
                            if (isBlock(o, "spruce_leaves")) myLv++;
                            int[] sec = truth.get(y >> 4);
                            if (sec == null) continue;
                            int t = sec[((y & 15) << 8) | (lz << 4) | lx];
                            if (t == oak || t == spruce || t == birch) truthLogs++;
                            if (isBlock(t, "spruce_leaves")) truthLv++;
                        }
                        long[] e = byBiome.computeIfAbsent(bn, k -> new long[2]);
                        e[0] += truthLogs;
                        e[1] += myLogs;
                        truthTotal += truthLogs;
                        oursTotal += myLogs;
                        truthLeaves += truthLv;
                        oursLeaves += myLv;
                    }
                }
            }
        }
        h.note("可比区块 = " + loaded);
        byBiome.forEach((k, v) -> h.note("  " + k + " : 真值 " + v[0] + " / 我方 " + v[1]
            + " = " + (v[0] == 0 ? "n/a" : String.format("%.0f%%", 100.0 * v[1] / v[0]))));
        h.note("taiga 族合计: 真值 " + truthTotal + " / 我方 " + oursTotal + " = "
            + (truthTotal == 0 ? "n/a" : String.format("%.1f%%", 100.0 * oursTotal / truthTotal)));

        // ★ 自检：必须真的比到了东西（防 0 比对假绿灯）
        h.expect("★ 自检：实际比对到的 log 段 ≥ 500", truthTotal >= 500);
        // 密度断言：修前三种 taiga 是 65%/83%/129%（合计 ~88%），修后应落在 [80%,130%]。
        // ★ 采样区必须够大：6×6 只有单群系 taiga 且样本小（619 log 段），波动到 166%；
        //   16×16（chunk 0..15）才稳定在 98.7%。
        h.expect("★ taiga 族树密度落在真值 [80%,130%]（修前 pine 65% / spruce 83% / taiga 129%）",
            truthTotal > 0 && oursTotal * 100 >= truthTotal * 80
                && oursTotal * 100 <= truthTotal * 130);

        h.note("spruce_leaves: 真值 " + truthLeaves + " / 我方 " + oursLeaves + " = "
            + (truthLeaves == 0 ? "n/a" : String.format("%.1f%%", 100.0 * oursLeaves / truthLeaves)));
        // ★【2026-10-25】叶子形状：原版 `SpruceFoliagePlacer.shouldSkipLocation`（`fbu`）
        //   = `dx == radius && dz == radius && radius > 0` ⇒ **(2r+1)² 实心方形只跳
        //   (r,r) 一个角**，不是菱形。旧实现用 `|dx|+|dz| > radius`（菱形）⇒ 半径 2 时
        //   24 格 vs 13 格（少 46%）⇒ 实测 spruce_leaves 只有真值 **60.2%**。
        //   修后 97.5%（36209/37150）。阈值取 [80%,120%]。
        h.expect("★ spruce_leaves 落在真值 [80%,120%]（修前 60.2%，菱形 vs 方形去角）",
            truthLeaves > 0 && oursLeaves * 100 >= truthLeaves * 80
                && oursLeaves * 100 <= truthLeaves * 120);

        // 机制级：count<1 的群系不能每区块都种树（区块级 rarity）
        //   该采样区有 river 列（原版 trees_water count 0.10 ⇒ 1/10 区块），
        //   若 rarity 失效，river 里会大量出树。
        int riverChunksWithTree = 0, riverChunks = 0;
        for (int cx = 0; cx < 16; cx++) {
            for (int cz = 0; cz < 16; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Chunk ours = gen.generate(cx, cz);
                boolean hasRiver = false, hasTree = false;
                for (int lz = 0; lz < 16 && !hasTree; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int tsy = topSolidY(ours, lx, lz);
                        String bn = RegistryHelper.biomeIdToName(
                            ours.getBiome(lx, Math.max(tsy, 63), lz));
                        if (bn != null && bn.contains("river")) hasRiver = true;
                        for (int y = 40; y < 140; y++) {
                            int o = ours.getBlock(lx, y, lz);
                            if (o == oak || o == spruce || o == birch) { hasTree = true; break; }
                        }
                        if (hasTree) break;
                    }
                }
                if (hasRiver) { riverChunks++; if (hasTree) riverChunksWithTree++; }
            }
        }
        h.note("含 river 列的区块 = " + riverChunks + "，其中有树 = " + riverChunksWithTree);
        // 原版 trees_water count 0.10 ⇒ 期望约 1/10 区块有 1 棵；断言远低于"每个都有"
        h.expect("★ river 区块级 rarity 生效：有树的区块必须远少于含 river 的区块",
            riverChunks == 0 || riverChunksWithTree * 3 < riverChunks);

        h.report("树密度 TreeDensity");
        h.removePlayers();
    }

    /** 按方块**名**判断（忽略属性），返回 true 表示 state 的方块名等于 name。 */
    private static boolean isBlock(int state, String name) {
        String nm = BlockStateHelper.getName(state);
        if (nm == null) return false;
        return nm.equals(name) || nm.startsWith(name + "[");
    }

    private static int topSolidY(Chunk c, int lx, int lz) {
        for (int y = 319; y >= -64; y--) if (c.getBlock(lx, y, lz) != 0) return y;
        return 63;
    }

    private static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            Method m = WorldgenParityAudit.class.getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            return (Map<Integer, int[]>) m.invoke(null, chunk);
        } catch (Exception e) {
            return null;
        }
    }

    private TestTreeDensity() {}
}
