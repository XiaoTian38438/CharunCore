package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 「群系 → 各 step 特征表」必须与原版 biome JSON 对齐的守卫。
 *
 * <h2>为什么需要它</h2>
 * {@link BiomeFeatureLists} 是**手写**的 521 条登记表，而
 * {@code json/minecraft/worldgen/biome/*.json}（原版数据）才是权威。
 * 手写表与权威数据一旦漂移，{@code FeatureDecoration.computeVanillaOrder} 的
 * 拓扑排序结果就会变 → step 内下标漂移 → {@code setFeatureSeed} 用错种子
 * → 该 step 的特征全部落到错误位置。
 *
 * <p>实测：step 9 的 61 个群系里，{@code bamboo_jungle} 漏登记了
 * {@code patch_melon}（521 条 → 520 条），已修。
 *
 * <h2>判据</h2>
 * 对每个「项目已登记」的群系、每个 step：JSON 里的 placed_feature 名列表
 * 必须与 {@code featuresForStep(id, step)} <b>集合与顺序都一致</b>
 * （顺序参与拓扑排序，所以也要一致）。
 */
public final class TestBiomeFeatureRegistration {

    private static final java.util.Set<String> SKIP_BIOMES = new java.util.HashSet<>(java.util.Arrays.asList(
        // 末地/下界专属变体：项目按维度另行处理，不在 overworld 手写表里
        "the_void", "nether_wastes", "soul_sand_valley", "crimson_forest",
        "warped_forest", "basalt_deltas", "end_barrens", "end_highlands",
        "end_midlands", "small_end_islands"));

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#46 群系特征表必须与原版 biome JSON 对齐");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 300, 0);

        int biomesChecked = 0, stepsChecked = 0, mismatch = 0;
        List<String> details = new ArrayList<>();

        for (int id = 0; id < 256; id++) {
            String full = RegistryHelper.biomeIdToName(id);
            if (full == null) continue;
            String name = full.startsWith("minecraft:") ? full.substring(10) : full;
            if (SKIP_BIOMES.contains(name)) continue;

            List<List<String>> jsonAll = readBiomeJson(name);
            if (jsonAll == null) continue;                    // 项目没有的群系 JSON
            List<List<String>> projAll = BiomeFeatureLists.allFeatures(id);
            if (projAll == null || projAll.isEmpty()) continue;  // 项目未登记该群系

            biomesChecked++;
            int steps = Math.min(jsonAll.size(), projAll.size());
            for (int s = 0; s < steps; s++) {
                List<String> j = jsonAll.get(s);
                List<String> p = projAll.get(s);
                if (j == null || p == null) continue;
                stepsChecked++;
                if (!j.equals(p)) {
                    mismatch++;
                    if (details.size() < 8) {
                        Set<String> onlyJson = new LinkedHashSet<>(j);
                        onlyJson.removeAll(p);
                        Set<String> onlyProj = new LinkedHashSet<>(p);
                        onlyProj.removeAll(j);
                        details.add(name + " step" + s
                            + (onlyJson.isEmpty() ? "" : " JSON多:" + onlyJson)
                            + (onlyProj.isEmpty() ? "" : " 项目多:" + onlyProj));
                    }
                }
            }
        }

        h.note("已比对 群系=" + biomesChecked + "  step 条目=" + stepsChecked
            + "  不一致=" + mismatch);
        // ★ 自检：若 biome JSON 一个都没读到（例如运行目录不对），本用例会
        //   "0 比对 0 不一致" 而绿灯 —— 必须显式挡掉。
        h.expect("★ 自检：实际读到的群系数 ≥ 40（防 '0 比对' 假绿灯）", biomesChecked >= 40);
        for (String d : details) h.note("  " + d);
        h.expect("★ 群系→step 特征表与原版 biome JSON 逐项一致（0 处漂移）", mismatch == 0);

        // 单独盯住历史漂移点：patch_melon 曾从 bamboo_jungle 漏掉
        List<List<String>> bj = readBiomeJson("bamboo_jungle");
        h.expect("★ bamboo_jungle 登记 patch_melon（历史漂移点）",
            bj != null && bj.size() > 9 && bj.get(9).contains("patch_melon"));

        h.report("#46 群系特征表");
    }

    /** 读 biome JSON 的 features 列表（索引 = step，元素去掉 minecraft: 前缀）。 */
    /** biome JSON 目录：兼容从项目根或 .farmtest-wd 启动（rt.sh 会 cd 到 .farmtest-wd）。 */
    private static File biomeDir() {
        String[] cands = {"json/minecraft/worldgen/biome", "../json/minecraft/worldgen/biome",
                          "C:/Users/tian_/Desktop/CharunCore/json/minecraft/worldgen/biome"};
        for (String c : cands) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private static List<List<String>> readBiomeJson(String biomeName) {
        File dir = biomeDir();
        if (dir == null) return null;
        File f = new File(dir, biomeName + ".json");
        if (!f.isFile()) return null;
        try (InputStreamReader r = new InputStreamReader(
                new java.io.FileInputStream(f), StandardCharsets.UTF_8)) {
            JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
            if (!o.has("features") || !o.get("features").isJsonArray()) return null;
            List<List<String>> out = new ArrayList<>();
            for (JsonElement stepEl : o.getAsJsonArray("features")) {
                List<String> names = new ArrayList<>();
                if (stepEl.isJsonArray()) {
                    for (JsonElement e : stepEl.getAsJsonArray()) {
                        String s = e.getAsString();
                        names.add(s.startsWith("minecraft:") ? s.substring(10) : s);
                    }
                }
                out.add(names);
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private TestBiomeFeatureRegistration() {}
}
