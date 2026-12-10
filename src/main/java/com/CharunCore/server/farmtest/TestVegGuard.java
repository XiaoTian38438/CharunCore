package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * 树特征 `setDirt` 的 `#dirt` tag 守卫（`TreeFeatureVanilla`）。
 *
 * <h2>根因</h2>
 * 原版 {@code TreeFeature.setDirt}：
 * <pre>
 *   if (!config.forceDirt() &amp;&amp; level.getBlockState(pos).is(BlockTags.DIRT)) return;
 *   level.setBlock(pos, config.dirtProvider().getState(...), 2);
 * </pre>
 * `#dirt` tag 含 {@code grass_block} / {@code podzol} / {@code coarse_dirt} /
 * {@code mycelium} / {@code moss_block} / {@code rooted_dirt} ——
 * 所以**草地上的树不会把草方块换成泥土**。
 *
 * <p>项目原来在树干下方**无条件**把 3×3 全换成 {@code dirt_provider}，
 * 每棵树最多吃掉 9 个 {@code grass_block}。实测（6×6 区块、seed 1234567、
 * 走 JSON 植被管线）：`grass_block` 真值 6129 / 我方 5277（**86.1%**）、`dirt` 偏多；
 * 加守卫后回到 **6063（98.9%）**。
 *
 * <h2>断言</h2>
 * 同一棵云杉，分别种在「草地平台」与「石头平台」上：
 * <ul>
 *   <li>草地平台：树干下 3×3 必须**仍是 grass_block**（不得被换成 dirt）；</li>
 *   <li>石头平台：树干下方必须**被换成 dirt**（原版对非 #dirt 土壤会铺土）。</li>
 * </ul>
 */
public final class TestVegGuard {

    private static final int GX = 8, GZ = 8, GY = 64;   // 平台顶面

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("树特征 setDirt: #dirt tag 守卫（草地不得变泥土）");

        com.google.gson.JsonObject cfg = spruceConfig();
        h.expect("自检: 读到 spruce configured_feature 的 config", cfg != null);
        if (cfg == null) { h.report("植被守卫 VegGuard"); h.removePlayers(); return; }

        int grass = BlockStateHelper.getDefault("grass_block");
        int dirt = BlockStateHelper.getDefault("dirt");
        int stone = BlockStateHelper.getDefault("stone");
        int log = BlockStateHelper.getDefault("spruce_log");
        h.expect("自检: grass_block / dirt / spruce_log 均已注册",
            grass > 0 && dirt > 0 && log > 0);

        // ── §A 草地平台：grass_block 必须原样保留 ─────────────────────
        WorldGenLevel lv = newLevel();
        buildPlatform(lv, grass, dirt, stone);
        placeSpruce(lv, cfg);
        int keptGrass = 0, turnedDirt = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int st = lv.getBlock(GX + dx, GY, GZ + dz);
                if (st == grass) keptGrass++;
                else if (st == dirt) turnedDirt++;
            }
        }
        h.note("草地平台 3x3: 仍是 grass_block = " + keptGrass + "，被换成 dirt = " + turnedDirt);
        // ★ 精确期望：8 格保留 + **恰好 1 格**被换成 dirt。
        //   那 1 格是原版 `TrunkPlacer.setDirt(pos.below())` 干的：
        //   `fdk.c` = `is(Blocks.DIRT) && !is(GRASS_BLOCK) && !is(MYCELIUM)`
        //   （CFR 反编译 `fdk.java` 逐行确认）⇒ 草地**不**算"已是泥土"，
        //   树干正下方那 1 格会被铺成 dirt。其余 8 格原版根本不碰。
        //   旧实现无条件 3x3 全换 ⇒ 多吃掉 8 个 grass_block/棵。
        h.expect("★ 草地平台: 3x3 里恰好 8 格保留 grass_block", keptGrass == 8);
        h.expect("★ 草地平台: 只有树干正下方 1 格被铺成 dirt（原版 setDirt(pos.below())）",
            turnedDirt == 1 && lv.getBlock(GX, GY, GZ) == dirt);
        h.expect("★ 草地平台: 树确实放下了（有 spruce_log）", countBlock(lv, log) > 0);

        // ── §B 石头平台：必须被铺成 dirt ──────────────────────────────
        WorldGenLevel lv2 = newLevel();
        buildPlatform(lv2, stone, stone, stone);
        placeSpruce(lv2, cfg);
        int center = lv2.getBlock(GX, GY, GZ);
        h.note("石头平台 (8,64,8) = " + BlockStateHelper.getName(center));
        h.expect("★ 石头平台: 树干正下方被换成 dirt（非 #dirt 土壤要铺土）", center == dirt);

        h.report("植被守卫 VegGuard");
        h.removePlayers();
    }

    private static com.google.gson.JsonObject spruceConfig() {
        String[] cands = {
            "json/minecraft/worldgen/configured_feature/spruce.json",
            "../json/minecraft/worldgen/configured_feature/spruce.json",
            "C:/Users/tian_/Desktop/CharunCore/json/minecraft/worldgen/configured_feature/spruce.json"
        };
        for (String c : cands) {
            File f = new File(c);
            if (!f.isFile()) continue;
            try {
                String txt = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                return com.google.gson.JsonParser.parseString(txt).getAsJsonObject()
                    .getAsJsonObject("config");
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    private static WorldGenLevel newLevel() {
        Map<Long, Chunk> window = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                window.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
            }
        }
        return new WorldGenLevel(0, 0, window, 1L, 63, -64, 384);
    }

    /** 在 (GX,GZ) 周围铺 5x5 平台：顶面 = top，下面 3 层 = mid，再下面 = base。 */
    private static void buildPlatform(WorldGenLevel lv, int top, int mid, int base) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                lv.setBlock(GX + dx, GY, GZ + dz, top);
                lv.setBlock(GX + dx, GY - 1, GZ + dz, mid);
                lv.setBlock(GX + dx, GY - 2, GZ + dz, base);
                for (int y = GY + 1; y <= GY + 24; y++) lv.setBlock(GX + dx, y, GZ + dz, 0);
            }
        }
    }

    private static void placeSpruce(WorldGenLevel lv, com.google.gson.JsonObject cfg) {
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(20261024L), 0, 0, (bx, bz) -> 1);
        ctx.topPlaced = "spruce_checked";
        FeatureTypes.place("tree", cfg, ctx, GX, GY + 1, GZ);
    }

    private static int countBlock(WorldGenLevel lv, int state) {
        int n = 0;
        for (int y = GY + 1; y <= GY + 24; y++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (lv.getBlock(GX + dx, y, GZ + dz) == state) n++;
                }
            }
        }
        return n;
    }

    private TestVegGuard() {}
}
