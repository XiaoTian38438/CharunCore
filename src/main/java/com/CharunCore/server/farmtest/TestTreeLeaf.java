package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.TreeFeatureVanilla;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * #113：树叶 / 树干比偏高 —— `FoliagePlacer.placeLeavesRow` 的**角落剔除规则错了**。
 *
 * <h2>根因（`javap -c` 定案）</h2>
 * 原版 `placeLeavesRow`（`fbo.a`，8 参）走的是 **`shouldSkipLocationSigned`**（`fbo.b`）：
 * <pre>
 *   if (doubleTrunk) { ax = min(|dx|, |dx-1|); az = min(|dz|, |dz-1|); }
 *   else            { ax = |dx|;              az = |dz|; }
 *   return shouldSkipLocation(rng, ax, dy, az, radius, doubleTrunk);   // ← 子类实现
 * </pre>
 * 所以子类里那句 `dx == radius &amp;&amp; dz == radius` 实际判的是
 * **`|dx| == r &amp;&amp; |dz| == r`** ⇒ **四个角全剔**。
 *
 * <p>旧实现只判 `dx == r &amp;&amp; dz == r` ⇒ **每行多放 3 个叶子**。
 * 实测（324 区块）`spruce_leaves` **118.5% → 100.4%**、`oak_leaves` 139.9% → **91.8%**，
 * 空气 IoU 97.97% → **98.07%**，总绝对误差从 4031 降到 2054。
 *
 * <p>★ `spruce`/`pine` 的谓词**不消耗随机数**，但每片叶子都会 `foliageProvider.sample(rng)`
 * ⇒ 叶子数变了 RNG 流也会跟着变（`spruce_log` 98.5% → 102.3% 就是它）。
 *
 * <p>本用例：同一批种子分别跑「修复后」与「旧行为」（`LEGACY_LEAF_CORNER`），
 * 断言修复后叶子数**显著更少**。
 */
public final class TestTreeLeaf {

    private static final int SEEDS = 12;
    private static final int FLOOR_Y = 63;
    private static final int BASE_Y = 64;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#113 树叶行：原版剔 4 个角");

        int modern = leaves(false);
        int legacy = leaves(true);
        TreeFeatureVanilla.LEGACY_LEAF_CORNER = false;

        h.note("12 棵树: 修复后叶子=" + modern + "  旧行为叶子=" + legacy);
        h.expect("A ★★★ 修复后叶子总数必须比旧行为少 ≥10%（实测 " + modern + " vs " + legacy
                + "，少 " + pct(modern, legacy) + "）",
            legacy > 0 && modern < legacy * 0.90);
        h.expect("B ★★ 修复后每棵树都有叶子（12 棵树合计 > 200，实测 " + modern + "）",
            modern > 200);
        // ★ 每行 r>0 时少 3 个角；一棵云杉约 4~7 行有 r>0 ⇒ 12 棵树少 12×(4..7)×3 ≈ 144..252
        int diff = legacy - modern;
        h.expect("C ★★ 差值应落在 100..400（= 12 棵树 × 有 r>0 的行数 × 3，实测 " + diff + "）",
            diff >= 100 && diff <= 400);

        h.report("#113 树叶行角规则");
    }

    private static String pct(int a, int b) {
        if (b == 0) return "n/a";
        return String.format("%.1f%%", 100.0 * (b - a) / b);
    }

    /** 12 棵树（固定种子）的叶子总数。 */
    private static int leaves(boolean legacyCorner) {
        TreeFeatureVanilla.LEGACY_LEAF_CORNER = legacyCorner;
        JsonObject cfg = treeConfig("spruce");
        int total = 0;
        for (int s = 0; s < SEEDS; s++) {
            WorldGenLevel lv = flat();
            TreeFeatureVanilla.place(cfg, lv, 8, BASE_Y, 8,
                new XoroshiroRandomSource(900001L + s * 7919L));
            for (int x = -8; x < 24; x++) {
                for (int z = -8; z < 24; z++) {
                    for (int y = BASE_Y; y < BASE_Y + 40; y++) {
                        if ("spruce_leaves".equals(base(lv.getBlock(x, y, z)))) total++;
                    }
                }
            }
        }
        return total;
    }

    private static JsonObject treeConfig(String name) {
        String p = "json/minecraft/worldgen/configured_feature/" + name + ".json";
        try (InputStreamReader r = new InputStreamReader(
                new FileInputStream(p), StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
            return root.getAsJsonObject("config");
        } catch (Exception e) {
            throw new RuntimeException("读取 " + p + " 失败", e);
        }
    }

    private static WorldGenLevel flat() {
        Map<Long, Chunk> w = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                w.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
        WorldGenLevel lv = new WorldGenLevel(0, 0, w, 1L, 63, -64, 384);
        int grass = BlockStateHelper.getDefault("grass_block");
        int dirt = BlockStateHelper.getDefault("dirt");
        int stone = BlockStateHelper.getDefault("stone");
        for (int x = -16; x < 32; x++) {
            for (int z = -16; z < 32; z++) {
                for (int y = -64; y < FLOOR_Y; y++) {
                    lv.setBlock(x, y, z, y > FLOOR_Y - 4 ? dirt : stone);
                }
                lv.setBlock(x, FLOOR_Y, z, grass);
            }
        }
        return lv;
    }

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return null;
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private TestTreeLeaf() {}
}
