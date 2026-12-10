package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import com.CharunCore.server.worldgen.structure2.BiomeTagResolver;
import com.CharunCore.server.worldgen.structure2.RandomSpreadStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;

/**
 * 末地维度一致性（#46 末地项）。
 *
 * <h2>背景：这里原本被记为"装饰管线未接线"，实测是**未验证**而不是缺口</h2>
 * <ul>
 *   <li>主岛（区块 -8..7，256 个 full 区块）与真值 DIM1 对拍：`end_stone` <b>100.0%</b>、
 *       `obsidian` <b>99.9%</b>（黑曜石柱）、`bedrock`/`fire` 100%、空气 IoU <b>99.88%</b>；</li>
 *   <li>外岛存在（chunk 96+ 有 `end_stone` 与 `chorus_plant`）；</li>
 *   <li>末地城**真的会生成** —— 早先"没有末地城"是探针只沿 z=0..2 采样、正好错过锚点；
 *       大范围扫描 chunk[-400,400]² 有 1602 个 `end_cities` 锚点，其中 673 个通过群系门，
 *       生成后区块含 `purpur`/`end_stone_bricks`。</li>
 * </ul>
 *
 * <h2>本用例钉死的东西</h2>
 * <ol>
 *   <li>★ {@code the_end} 群系的半径边界：原版 `TheEndBiomeSource.getNoiseBiome`（混淆 {@code dyf}）
 *       是 {@code chunkX²+chunkZ² <= 4096}（= chunk 64 / 1024 格）。写成 block 坐标或别的半径，
 *       会让所有末地城锚点落进 `the_end` 而被群系门拒掉 —— 表现就是"末地城永不生成"；</li>
 *   <li>主岛与真值逐方块对拍（真值缺失时跳过并 note，不误报）；</li>
 *   <li>外岛 + 紫颂树存在；</li>
 *   <li>末地城在通过群系门的锚点上真的盖出 purpur / end_stone_bricks。</li>
 * </ol>
 */
public final class TestEndParity {

    private static final long SEED = 1234567L;

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("末地: 群系半径 / 主岛对拍 / 外岛 / 末地城");

        Method endBiome;
        try {
            endBiome = DensityRouterChunkGenerator.class.getDeclaredMethod(
                "endBiomeForChunk", int.class, int.class);
            endBiome.setAccessible(true);
        } catch (Exception e) {
            h.expect("自检: 能反射到 endBiomeForChunk", false);
            h.report("末地 EndParity");
            h.removePlayers();
            return;
        }

        // ── §A 机制级: the_end 半径边界（chunk 64） ──────────────────
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.THE_END);
        try {
            int b0 = (int) endBiome.invoke(gen, 0, 0);
            int b64 = (int) endBiome.invoke(gen, 64, 0);
            int b65 = (int) endBiome.invoke(gen, 65, 0);
            h.note("endBiome: (0,0)=" + b0 + " (64,0)=" + b64 + " (65,0)=" + b65);
            h.expect("★ 机制: (0,0) 是 the_end(56)", b0 == 56);
            // 原版判据 chunkX²+chunkZ² <= 4096 —— 64² 恰好 = 4096 仍算 the_end
            h.expect("★ 机制: (64,0) 仍为 the_end（64²=4096 边界含）", b64 == 56);
            h.expect("★ 机制: (65,0) 已不是 the_end（65²=4225>4096）", b65 != 56);
        } catch (Exception e) {
            h.expect("自检: endBiomeForChunk 调用成功", false);
        }

        // 末地城登记 + 群系标签（原版 has_structure/end_city 只有 highlands + midlands）
        StructureRegistry.ConfiguredStructure cs = StructureRegistry.get("end_city");
        h.expect("★ 机制: end_city 已注册且 biomesTag=end_city",
            cs != null && "end_city".equals(cs.biomesTag));
        Set<Integer> tag = BiomeTagResolver.getBiomesForStructure("end_city");
        h.expect("★ 机制: has_structure/end_city 解析出 end_highlands(17) + end_midlands(18)",
            tag.contains(17) && tag.contains(18) && tag.size() == 2);

        // ── §B 主岛对拍真值（真值缺失则跳过） ────────────────────────
        File region = resolveTruthRegion();
        if (region == null) {
            h.note("真值 DIM1 缺失，跳过主岛对拍断言");
        } else {
            long[] r = compareMainIsland(h);
            if (r != null) {
                long both = r[0], onlyT = r[1], onlyO = r[2], tStone = r[3], oStone = r[4];
                long tObs = r[5], oObs = r[6];
                h.note("主岛对拍: end_stone 真值=" + tStone + " 我方=" + oStone
                    + " ; obsidian 真值=" + tObs + " 我方=" + oObs
                    + " ; air both=" + both + " onlyT=" + onlyT + " onlyO=" + onlyO);
                double iou = 100.0 * both / Math.max(1, both + onlyT + onlyO);
                h.expect("★ 主岛: end_stone 数量在真值 [99%,101%]",
                    tStone > 0 && oStone * 100 >= tStone * 99 && oStone * 100 <= tStone * 101);
                h.expect("★ 主岛: obsidian(黑曜石柱) 数量在真值 [95%,105%]",
                    tObs > 0 && oObs * 100 >= tObs * 95 && oObs * 100 <= tObs * 105);
                h.expect("★ 主岛: 空气 IoU >= 99%", iou >= 99.0);
            }
        }

        // ── §C 外岛 + 紫颂树存在（真实 worldSeed 下找首个 end_highlands 外岛，避免旧 seed=0 硬编码坐标） ──
        int islandCx = 96, islandCz = 0;
        long[] far = new long[4];
        outerScan:
        for (int cx = 65; cx <= 130; cx++) {
            for (int cz = -40; cz <= 40; cz++) {
                try {
                    if ((int) endBiome.invoke(gen, cx, cz) == 17) {
                        long[] c = countBlocks(gen, cx, cz, 2);
                        if (c[0] > 0 && c[1] > 0) {
                            islandCx = cx; islandCz = cz; far = c;
                            break outerScan;
                        }
                    }
                } catch (Exception ignored) {}
            }
        }
        h.note("外岛 chunk(" + islandCx + "," + islandCz + " 2x2): end_stone=" + far[0] + " chorus=" + far[1]);
        h.expect("★ 外岛: 外岛区(cx>=65) 有 end_stone（外岛地形存在）", far[0] > 0);
        h.expect("★ 外岛: 有 chorus（紫颂树生成）", far[1] > 0);

        // ── §D 末地城真的会盖出来 ────────────────────────────────────
        StructureSet set = StructureSet.get("end_cities");
        h.expect("★ 机制: structure_set end_cities 已加载", set != null && set.getPlacement() != null);
        if (set != null && set.getPlacement() != null) {
            RandomSpreadStructurePlacement pl = set.getPlacement();
            int checked = 0;
            boolean built = false;
            long[] hit = null;
            int[] hitAt = null;
            for (int cx = 60; cx <= 260 && checked < 6; cx++) {
                for (int cz = -120; cz <= 120 && checked < 6; cz++) {
                    if (!pl.isStructureChunk(SEED, cx, cz)) continue;
                    int b;
                    try { b = (int) endBiome.invoke(gen, cx, cz); }
                    catch (Exception e) { continue; }
                    if (!tag.contains(b)) continue;      // 群系门不过：原版也不会生成
                    checked++;
                    long[] c = countBlocks(gen, cx, cz, 1);
                    if (c[2] > 0 && c[3] > 0) {          // purpur + end_stone_bricks
                        built = true;
                        hit = c;
                        hitAt = new int[]{cx, cz};
                        break;
                    }
                }
            }
            h.note("检查了 " + checked + " 个通过群系门的锚点；命中="
                + (hit == null ? "(无)" : ("(" + hitAt[0] + "," + hitAt[1] + ") purpur=" + hit[2]
                    + " end_stone_bricks=" + hit[3])));
            h.expect("★ 末地城: 至少一个通过群系门的锚点盖出 purpur + end_stone_bricks", built);
        }

        h.report("末地 EndParity");
        h.removePlayers();
    }

    /** 主岛 16x16 区块对拍真值；返回 [both, onlyT, onlyO, truthStone, oursStone, truthObs, oursObs]。 */
    private static long[] compareMainIsland(FarmHarness h) {
        File region = resolveTruthRegion();
        if (region == null) { h.note("真值 DIM1 缺失，跳过"); return null; }
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.THE_END);
        int stone = BlockStateHelper.getDefault("end_stone");
        int obs = BlockStateHelper.getDefault("obsidian");
        long both = 0, onlyT = 0, onlyO = 0, tStone = 0, oStone = 0, tObs = 0, oObs = 0;
        int ok = 0;
        for (int cx = -8; cx < 8; cx++) {
            for (int cz = -8; cz < 8; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth;
                try { truth = decode(tn); } catch (Throwable t) { continue; }
                Chunk ours = gen.generate(cx, cz);
                ok++;
                for (int y = 0; y < 256; y++) {
                    int[] sec = truth.get(y >> 4);
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int t = sec == null ? 0 : sec[((y & 15) << 8) | (lz << 4) | lx];
                            int o = ours.getBlock(lx, y, lz);
                            boolean ta = isAir(t), oa = isAir(o);
                            if (ta && oa) both++;
                            else if (ta) onlyT++;
                            else if (oa) onlyO++;
                            if (t == stone) tStone++;
                            if (o == stone) oStone++;
                            if (t == obs) tObs++;
                            if (o == obs) oObs++;
                        }
                    }
                }
            }
        }
        if (ok == 0) { h.note("真值 DIM1 无 full 区块，跳过"); return null; }
        return new long[]{both, onlyT, onlyO, tStone, oStone, tObs, oObs};
    }

    /** 统计 [cx0, cx0+dx) × [cz0, cz0+dz) 区块里 end_stone / chorus / purpur / end_stone_bricks。 */
    private static long[] countBlocks(DensityRouterChunkGenerator gen, int cx0, int cz0, int n) {
        long es = 0, ch = 0, pur = 0, br = 0;
        for (int dx = 0; dx < n; dx++) {
            for (int dz = 0; dz < n; dz++) {
                Chunk c = gen.generate(cx0 + dx, cz0 + dz);
                for (int y = 0; y < 256; y++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            String nm = BlockStateHelper.getName(c.getBlock(lx, y, lz));
                            if (nm == null) continue;
                            if (nm.contains("[")) nm = nm.substring(0, nm.indexOf('['));
                            if (nm.equals("end_stone")) es++;
                            else if (nm.startsWith("chorus")) ch++;
                            else if (nm.startsWith("purpur")) pur++;
                            else if (nm.equals("end_stone_bricks")) br++;
                        }
                    }
                }
            }
        }
        return new long[]{es, ch, pur, br};
    }

    /** 真值 DIM1 region 目录：★ rt.sh 的 cwd 是 .farmtest-wd（不是项目根），必须带回退。 */
    private static File resolveTruthRegion() {
        String[] cands = {
            "../tmp-truth/world/DIM1/region",
            "tmp-truth/world/DIM1/region",
            "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/DIM1/region"
        };
        for (String c : cands) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private static boolean isAir(int st) {
        String nm = BlockStateHelper.getName(st);
        return st == 0 || nm == null || "air".equals(nm) || "cave_air".equals(nm);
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

    private TestEndParity() {}
}
