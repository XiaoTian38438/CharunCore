package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.Map;

/**
 * #112：`large_fern` 只有真值 **70.3%**（324 区块大样本：真值 1314 / 我方 924）。
 *
 * <h2>定位结论（三条，都已用探针量过）</h2>
 * <ol>
 *   <li>**每株落 2 块是对的**：平整草地上 40 次调用共 134 株、268 块 ⇒ **每株恰好 2.00 块**
 *       （`half=lower` + `half=upper`）。真实世界 222 株 / 427 块 = 1.92，差的 17 个上半段
 *       是被后续特征挤掉的，不是放置逻辑错。</li>
 *   <li>**每次调用的株数也是对的**：真实世界 12.3 株/次，按真值反推 12.1 株/次。</li>
 *   <li>差的是**调用次数**：`rarity_filter(5)` 把特征限制成 1/5 区块，
 *       144 区块只该有 ~29 次调用，而 1/5 门控的样本标准差极大
 *       ⇒ **144 区块量出来的 61% 有 ±15% 的噪声**，324 区块收敛到 70.3%。
 *       另外 `setFeatureSeed` 的 `idx` 与原版不同（我们用全群系并集下标，原版用群系内下标），
 *       所以**逐区块分布完全不可比**（真值 28/0 我方 0/34 这种成对出现很常见）。</li>
 * </ol>
 *
 * <p>★ 本用例锁的是**结构性不变量**（每株 2 块、上半段必须在正上方、上方被占则一株都不落），
 * 不是"总量达到真值 X%"——后者在 1/5 门控下用 100 多个区块根本测不准（A5）。
 */
public final class TestLargeFern {

    private static final int FLOOR_Y = 63;
    private static final int SURFACE_Y = 64;
    private static final int X = 0, Z = 0;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#112 large_fern：每株必须落上下两段");

        doublePlantSemantics(h);
        upperBlocked(h);
        patchParity(h);

        FeatureTypes.LEGACY_DOUBLE_PLANT = false;
        h.report("#112 large_fern");
    }

    // ── A. 单株语义：恰好 2 块、上下半段对齐 ─────────────────────────────
    private static void doublePlantSemantics(FarmHarness h) {
        WorldGenLevel lv = flat();
        boolean ok = simple(lv, X, SURFACE_Y, Z);
        int lo = lv.getBlock(X, SURFACE_Y, Z);
        int up = lv.getBlock(X, SURFACE_Y + 1, Z);
        h.expect("A1 ★★ 放置成功（实测 " + ok + "）", ok);
        h.expect("A2 ★★★ 下方是 `large_fern[half=lower]`（实测 " + base(lo)
            + "[" + BlockStateHelper.getProp(lo, "half") + "]）",
            "large_fern".equals(base(lo)) && "lower".equals(BlockStateHelper.getProp(lo, "half")));
        h.expect("A3 ★★★ 正上方是 `large_fern[half=upper]`（实测 " + base(up)
            + "[" + BlockStateHelper.getProp(up, "half") + "]）",
            "large_fern".equals(base(up)) && "upper".equals(BlockStateHelper.getProp(up, "half")));
        h.expect("A4 ★★ 再上一格必须是空气（不能多落第三块，实测 "
            + base(lv.getBlock(X, SURFACE_Y + 2, Z)) + "）",
            lv.getBlock(X, SURFACE_Y + 2, Z) == 0);
    }

    // ── B. 上方被占 ⇒ 一株都不落 ─────────────────────────────────────────
    private static void upperBlocked(FarmHarness h) {
        WorldGenLevel lv = flat();
        int stone = BlockStateHelper.getDefault("stone");
        lv.setBlock(X, SURFACE_Y + 1, Z, stone);
        boolean ok = simple(lv, X, SURFACE_Y, Z);
        h.expect("B ★★ 上方被占 ⇒ 放置失败（实测 " + ok + "）", !ok);
        h.expect("B ★ 目标格仍是空气（实测 " + base(lv.getBlock(X, SURFACE_Y, Z)) + "）",
            lv.getBlock(X, SURFACE_Y, Z) == 0);
    }

    // ── C. `patch_large_fern`：每株 2 块 + 无悬空上半段 ──────────────────
    private static void patchParity(FarmHarness h) {
        int taiga = RegistryHelper.biomeNameToId("taiga");
        int plants = 0, blocks = 0, orphanUpper = 0;
        for (int i = 0; i < 40; i++) {
            WorldGenLevel lv = flat();
            FeaturePipeline.place("patch_large_fern", lv, 0, 0,
                new XoroshiroRandomSource(1234567L + i * 7919L), (bx, bz) -> taiga);
            for (int x = -16; x < 32; x++) {
                for (int z = -16; z < 32; z++) {
                    for (int y = SURFACE_Y - 8; y <= SURFACE_Y + 10; y++) {
                        int st = lv.getBlock(x, y, z);
                        if (!"large_fern".equals(base(st))) continue;
                        blocks++;
                        String half = BlockStateHelper.getProp(st, "half");
                        if ("lower".equals(half)) plants++;
                        else if ("upper".equals(half)
                                && !"lower".equals(BlockStateHelper.getProp(
                                    lv.getBlock(x, y - 1, z), "half"))) {
                            orphanUpper++;
                        }
                    }
                }
            }
        }
        h.expect("C1 ★★ 40 次 `patch_large_fern` 至少长出 48 株（rarity 1/5，实测 " + plants + " 株）",
            plants >= 48);
        h.expect("C2 ★★★ 每株恰好 2 块：blocks == 2 × plants（实测 " + blocks + " vs " + (2 * plants) + "）",
            blocks == 2 * plants);
        h.expect("C3 ★★★ 不能有悬空的上半段（实测 " + orphanUpper + " 个）", orphanUpper == 0);
        h.note("C 明细: plants=" + plants + " blocks=" + blocks
            + " 每株=" + (plants == 0 ? 0 : (double) blocks / plants));
    }

    // ── 工具 ────────────────────────────────────────────────────────────
    /** 直接调 `simple_block`（绕开 `random_patch`，可确定性断言）。 */
    private static boolean simple(WorldGenLevel lv, int x, int y, int z) {
        JsonObject cfg = JsonParser.parseString("""
            {"to_place":{"type":"minecraft:simple_state_provider",
             "state":{"Name":"minecraft:large_fern"}}}""").getAsJsonObject();
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(1L), 0, 0, (bx, bz) -> 0);
        return FeatureTypes.place("simple_block", cfg, ctx, x, y, z);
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
        if (nm == null) return st == 0 ? "air" : "?";
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private TestLargeFern() {}
}
