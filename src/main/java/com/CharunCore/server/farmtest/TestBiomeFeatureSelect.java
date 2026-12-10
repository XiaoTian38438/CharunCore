package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.FeatureDecoration;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;

import java.util.HashMap;
import java.util.Map;

/**
 * 【#136】每个区块只跑「本区块 3×3 邻域出现过的群系」登记过的 placed 特征。
 *
 * <h2>根因（字节码 `eqg.a(dxn, eqf, dxk)` = ChunkGenerator.applyBiomeDecoration）</h2>
 * 正常路径（Branch B）：
 * <ol>
 *   <li>`ChunkPos.rangeClosed(chunkPos, 1)` → 9 个邻区块，对每个区块
 *       `for (LevelChunkSection sec : chunk.getSections()) sec.getBiomes().getAll(set::add)`
 *       ⇒ 收集**所有 section 调色板里出现过的每个群系**（不是点采样！）；</li>
 *   <li>每个群系取 `BiomeGenerationSettings.features[step]`，经
 *       `FeatureSorter.StepFeatureData.indexMapping` 映射成**全局下标**，放进 `IntArraySet`；</li>
 *   <li>`Arrays.sort` 后按下标升序逐个 `setFeatureSeed(seed, index, step)` + place。</li>
 * </ol>
 * 项目旧实现直接跑「全部群系的所有特征」，靠末尾 `biome` 修饰器逐个拒绝
 * ⇒ 对 3D 群系（`lush_caves` / `dripstone_caves` / `deep_dark`）会多做无用的候选点，
 * 也浪费大量生成时间。
 *
 * <h2>断言</h2>
 * 合成一个「所有 section 都是 taiga」的 3×3 区块窗口，跑 step 9：
 * <ul>
 *   <li>taiga 登记的特征（`patch_grass_taiga_2`）**必须执行**；</li>
 *   <li>`lush_caves` 独有的特征（`lush_caves_vegetation` / `lush_caves_ceiling_vegetation`）
 *       与 `forest` 独有的 `patch_grass_forest` **不得执行**。</li>
 * </ul>
 * 红测 `-Dcharun.globalFeatures=true`（跑全部）⇒ 后两条必须 FAIL。
 */
public final class TestBiomeFeatureSelect {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#136 只跑邻域群系登记过的 placed 特征");

        int taiga = RegistryHelper.biomeNameToId("minecraft:taiga");
        h.expect("A1 自检: taiga 群系 id 有效（" + taiga + "）", taiga >= 0);
        if (taiga < 0) { h.report("#136 群系特征选择"); return; }

        WorldGenLevel lv = allTaiga(taiga);
        FeaturePipeline.EXEC_SEEN.clear();
        FeatureDecoration.decorateStep(lv, 0, 0, 1234567L,
            (bx, bz) -> taiga, (bx, by, bz) -> taiga, DimensionType.OVERWORLD, 9);

        java.util.Set<String> seen = FeaturePipeline.EXEC_SEEN;
        h.expect("B1 自检: 至少执行了 1 个 placed 特征（实测 " + seen.size() + " 个）",
            !seen.isEmpty());
        h.expect("B2 ★ taiga 登记的 `patch_grass_taiga_2` 必须执行", seen.contains("patch_grass_taiga_2"));
        h.expect("B3 ★★ `lush_caves` 独有的 `lush_caves_vegetation` **不得**执行（红测判别项）",
            !seen.contains("lush_caves_vegetation"));
        h.expect("B4 ★★ `lush_caves` 独有的 `lush_caves_ceiling_vegetation` **不得**执行（红测判别项）",
            !seen.contains("lush_caves_ceiling_vegetation"));
        h.expect("B5 ★★ `forest` 独有的 `patch_grass_forest` **不得**执行（红测判别项）",
            !seen.contains("patch_grass_forest"));
        h.note("实际执行的特征数=" + seen.size()
            + (FeatureDecoration.GLOBAL_FEATURES ? "（红测模式：跑全部）" : ""));

        h.report("#136 群系特征选择");
    }

    /** 3×3 区块窗口，每个 section 的 64 个 biome 槽位都填 taiga。 */
    private static WorldGenLevel allTaiga(int taigaId) {
        Map<Long, Chunk> w = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Chunk c = new Chunk(dx, dz);
                for (Chunk.Section s : c.getSections()) {
                    if (s == null) continue;
                    int[] b = s.getBiomes();
                    java.util.Arrays.fill(b, taigaId);
                }
                w.put(WorldGenLevel.key(dx, dz), c);
            }
        }
        return new WorldGenLevel(0, 0, w, 1234567L, 63, -64, 384);
    }
}
