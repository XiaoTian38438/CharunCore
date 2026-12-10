package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;

import java.util.HashMap;
import java.util.Map;

/**
 * 海草：`probability` 语义 + 高海草必须写**上下两半**。
 *
 * <h2>根因</h2>
 * 手写 `AquaticGenerator.placeSeagrass` 第 6 个参数原来是 **布尔 tall**：
 * 暖洋恒 `true`（= 100% 高海草，原版应为 30%）、其余群系恒 `false`（= **0%**）。
 * 实测 6×6 区块：真值 `tall_seagrass` 212 格，手写版 **0 格**；`seagrass` 256%。
 *
 * <p>原版是 configured_feature 里的 `probability`（逐字取自 1.21.11 jar）：
 * `seagrass_short` 0.3 / `seagrass_tall` 0.8 / `seagrass_slightly_less_short` 0.4 /
 * `seagrass_mid` 0.6；判定发生在 `is(WATER)` 通过**之后**（`rng.nextDouble() < probability`）。
 *
 * <p>另外 `tall_seagrass` 是双高植物：必须 `half=lower` + `half=upper` 两格一起写，
 * 只写下半段会被客户端当成孤立方块立即破坏。
 *
 * <h2>断言</h2>
 * 同一片水面，`probability=1.0` 时必须出现一对上下半段；`probability=0.0` 时
 * 只允许矮海草、不得出现任何 `tall_seagrass`。
 */
public final class TestSeagrass {

    /** 水面平台：stone 在 60，水 61..64，空气 65+。 */
    private static final int FLOOR = 60, WATER_TOP = 64;

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("海草: probability 语义 + 高海草双高两半");

        int seagrass = BlockStateHelper.getDefault("seagrass");
        int tall = BlockStateHelper.getDefault("tall_seagrass");
        h.expect("自检: seagrass / tall_seagrass 已注册", seagrass > 0 && tall > 0);
        // ★ 自检：双高植物的上下半段必须能取到 state（取不到 = withProp 属性名/值写错）
        int tl = BlockStateHelper.withProp(tall, "half", "lower");
        int tu = BlockStateHelper.withProp(tall, "half", "upper");
        h.note("withProp(tall_seagrass): lower=" + tl + " upper=" + tu
            + " default=" + tall + " name=" + BlockStateHelper.getName(tall));
        h.expect("★ 自检: tall_seagrass 能取到 half=lower / half=upper",
            tl > 0 && tu > 0 && tl != tu);
        if (seagrass <= 0 || tall <= 0) { h.report("海草 Seagrass"); h.removePlayers(); return; }

        // ── §A probability = 1.0 → 必须是一对上下半段 ──
        WorldGenLevel lv = waterLevel();
        h.note("平台自检 (8,60)=" + BlockStateHelper.getName(lv.getBlock(8, FLOOR, 8))
            + " (8,61)=" + BlockStateHelper.getName(lv.getBlock(8, FLOOR + 1, 8))
            + " (8,64)=" + BlockStateHelper.getName(lv.getBlock(8, WATER_TOP, 8))
            + " (8,65)=" + BlockStateHelper.getName(lv.getBlock(8, WATER_TOP + 1, 8)));
        place(lv, 1.0);
        int lower = 0, upper = 0, shortCount = 0;
        int lowerY = Integer.MIN_VALUE, upperY = Integer.MIN_VALUE, atX = 0, atZ = 0;
        for (int y = FLOOR; y <= WATER_TOP; y++) {
            for (int x = -16; x < 32; x++) {
                for (int z = -16; z < 32; z++) {
                    // ★ `BlockStateHelper.getName` **不含属性**（只回 "tall_seagrass"），
                    //   所以上下半段必须用 state id 与 withProp 的结果比较。
                    int st = lv.getBlock(x, y, z);
                    if (st == tl) { lower++; lowerY = y; atX = x; atZ = z; }
                    else if (st == tu) { upper++; upperY = y; }
                    else if (st == seagrass) shortCount++;
                }
            }
        }
        h.note("probability=1.0: tall lower=" + lower + " upper=" + upper
            + " 矮海草=" + shortCount);
        h.expect("★ probability=1.0: 恰好 1 个 half=lower", lower == 1);
        h.expect("★ probability=1.0: 恰好 1 个 half=upper", upper == 1);
        h.expect("★ 上半段必须在下半段正上方一格（y=" + (lowerY + 1) + "，实测 " + upperY + "）",
            upper == 1 && upperY == lowerY + 1);
        h.expect("★ 高海草落在水底第一格（y=" + (FLOOR + 1) + "）", lowerY == FLOOR + 1);
        h.expect("★ probability=1.0 时不应有矮海草", shortCount == 0);

        // ── §B probability = 0.0 → 只允许矮海草 ──
        WorldGenLevel lv2 = waterLevel();
        place(lv2, 0.0);
        int tall2 = 0, short2 = 0;
        for (int y = FLOOR; y <= WATER_TOP; y++) {
            for (int x = -16; x < 32; x++) {
                for (int z = -16; z < 32; z++) {
                    int st = lv2.getBlock(x, y, z);
                    if (st == tl || st == tu) tall2++;
                    else if (st == seagrass) short2++;
                }
            }
        }
        h.note("probability=0.0: tall=" + tall2 + " 矮海草=" + short2);
        h.expect("★ probability=0.0: 不得出现任何 tall_seagrass", tall2 == 0);
        h.expect("★ probability=0.0: 恰好 1 个矮海草", short2 == 1);

        // ── §B2 高草但**上方不是水** ⇒ 什么都不放，但原版 `place()` 仍返回 **true** ──
        //   ★★★ 字节码 `ezd`：`bl = true` 在 `if (canSurvive)` 块里**无条件**置位，
        //   即使 tall 分支因为上方不是水而没放成。旧实现这里 `return false`。
        WorldGenLevel lvShallow = shallowWaterLevel();
        boolean shallowOk = placeShallow(lvShallow);
        int shallowTall = 0, shallowShort = 0;
        for (int y = FLOOR; y <= WATER_TOP; y++) {
            for (int x = -16; x < 32; x++) {
                for (int z = -16; z < 32; z++) {
                    int st = lvShallow.getBlock(x, y, z);
                    if (st == tl || st == tu) shallowTall++;
                    else if (st == seagrass) shallowShort++;
                }
            }
        }
        h.note("浅水(1 格)+probability=1.0: tall=" + shallowTall + " 矮海草=" + shallowShort
            + " 返回=" + shallowOk);
        h.expect("★★★ 高草但上方不是水 ⇒ 0 块，且 `place()` 仍返回 true（实测返回 " + shallowOk + "）",
            shallowOk && shallowTall == 0 && shallowShort == 0);

        // ── §C 端到端：默认（手写 AquaticGenerator）路径必须真的产出高海草 ──
        //   这是本轮的**判别性断言**：旧实现第 6 参数是布尔 tall，非暖洋群系恒 false
        //   ⇒ 生产环境 `tall_seagrass` **恒为 0**（实测 6×6 区块真值 212 格、我方 0 格）。
        com.CharunCore.server.worldgen.DensityRouterChunkGenerator gen =
            new com.CharunCore.server.worldgen.DensityRouterChunkGenerator(
                1234567L, com.CharunCore.server.world.DimensionType.OVERWORLD);
        int tallBlocks = 0, shortBlocks = 0, waterBlocks = 0;
        int waterId = BlockStateHelper.getDefault("water");
        for (int cx = -6; cx < 0; cx++) {
            for (int cz = -6; cz < 0; cz++) {
                Chunk c = gen.generate(cx, cz);
                for (int y = -64; y < 200; y++) {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            int st = c.getBlock(x, y, z);
                            if (st == tl || st == tu) tallBlocks++;
                            else if (st == seagrass) shortBlocks++;
                            else if (st == waterId) waterBlocks++;
                        }
                    }
                }
            }
        }
        h.note("端到端 6x6 区块: tall_seagrass=" + tallBlocks + " seagrass=" + shortBlocks
            + " water=" + waterBlocks);
        h.expect("★ 端到端: 默认路径生成了 tall_seagrass（旧实现恒 0）", tallBlocks > 0);
        h.expect("★ 端到端: 高海草必须是成对的（tall 方块数应为偶数）", tallBlocks % 2 == 0);

        // ── §D 端到端密度：按群系精确匹配后的海草数量必须落在真值附近 ──
        //   ★ 根因（2026-10-25）：原版每个海洋群系在 step 9 里**只登记一个** seagrass
        //     placed 特征（逐字取自 jar 的 worldgen/biome/*.json）：
        //       ocean -> seagrass_normal(48, prob 0.3)
        //       deep_ocean -> seagrass_deep(48, 0.8)
        //       cold_ocean -> seagrass_cold(32, 0.3)
        //       deep_cold_ocean -> seagrass_deep_cold(40, 0.8)
        //       lukewarm/warm_ocean -> seagrass_warm(80, 0.3)
        //       deep_lukewarm_ocean -> seagrass_deep_warm(80, 0.8)
        //       frozen_ocean / deep_frozen_ocean -> **不登记（原版海里没有海草）**
        //     旧实现用区块级 + **不互斥** 的 if（`hasOcean` 含暖洋与冷洋）⇒
        //       冷洋 32+48=80 次（原版 32）、暖洋 128 次（原版 80）、冻洋也跑。
        //     实测（chunk -6..-1，即本用例 §C 的采样区）：
        //       seagrass      真值 172 / 旧实现 **343% 量级** / 修后 164（**95.3%**）
        //       tall_seagrass 真值 212 / 旧实现 **302% 量级** / 修后 190（**89.6%**）
        //     （chunk 0..5 区域：真值 253/258，修后 277/260 = 109.5%/100.8%）
        //   ⚠ count 是「这个 placed 的总尝试数」而不是每列（按每列累加会得 12288 次）。
        h.expect("★ 端到端: seagrass 落在真值 [80%,130%]（旧 343%）",
            shortBlocks >= 138 && shortBlocks <= 224);
        h.expect("★ 端到端: tall_seagrass 落在真值 [80%,130%]（旧 302%）",
            tallBlocks >= 170 && tallBlocks <= 276);

        h.report("海草 Seagrass");
        h.removePlayers();
    }

    private static void place(WorldGenLevel lv, double probability) {
        com.google.gson.JsonObject cfg = new com.google.gson.JsonObject();
        cfg.addProperty("probability", probability);
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(20261024L), 0, 0, (bx, bz) -> 1);
        ctx.topPlaced = "seagrass_normal";
        // 起点取 (8,*) 让内部 ±8 偏移落在 0..15 内
        FeatureTypes.place("seagrass", cfg, ctx, 8, FLOOR + 1, 8);
    }

    /** 浅水：只有 FLOOR+1 一格水，FLOOR+2 及以上是空气 ⇒ 高草放不下。 */
    private static WorldGenLevel shallowWaterLevel() {
        Map<Long, Chunk> window = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                window.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
        WorldGenLevel lv = new WorldGenLevel(0, 0, window, 1L, 63, -64, 384);
        int stone = BlockStateHelper.getDefault("stone");
        int water = BlockStateHelper.getDefault("water");
        for (int x = -16; x < 32; x++)
            for (int z = -16; z < 32; z++) {
                lv.setBlock(x, FLOOR, z, stone);
                lv.setBlock(x, FLOOR + 1, z, water);
            }
        return lv;
    }

    private static boolean placeShallow(WorldGenLevel lv) {
        com.google.gson.JsonObject cfg = new com.google.gson.JsonObject();
        cfg.addProperty("probability", 1.0);
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(20261024L), 0, 0, (bx, bz) -> 1);
        ctx.topPlaced = "seagrass_normal";
        return FeatureTypes.place("seagrass", cfg, ctx, 8, FLOOR + 1, 8);
    }

    private static WorldGenLevel waterLevel() {
        Map<Long, Chunk> window = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                window.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
            }
        }
        WorldGenLevel lv = new WorldGenLevel(0, 0, window, 1L, 63, -64, 384);
        int stone = BlockStateHelper.getDefault("stone");
        int water = BlockStateHelper.getDefault("water");
        // ★ 铺满 3×3 区块（-16..31）：特征内部会做 ±8 偏移，只铺 chunk 0 会让
        //   单次尝试有概率落到邻块的空气列上（实测就让 probability=1.0 那条挂掉）。
        for (int x = -16; x < 32; x++) {
            for (int z = -16; z < 32; z++) {
                lv.setBlock(x, FLOOR, z, stone);
                for (int y = FLOOR + 1; y <= WATER_TOP; y++) lv.setBlock(x, y, z, water);
            }
        }
        return lv;
    }

    private TestSeagrass() {}
}
