package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.PlacementModifiers;

import java.util.HashMap;
import java.util.Map;

/**
 * #110：`fern` 只有真值 29%（taiga）、`short_grass` 49%。
 *
 * <h2>根因（已定位并修复）</h2>
 * 两者都只来自 `patch_grass_taiga_2` → `patch_taiga_grass`（`random_patch`，tries=32，
 * `weighted_state_provider` 1:4 = short_grass:fern），其 placement 链是
 * {@code in_square → heightmap(WORLD_SURFACE_WG) → biome}。
 *
 * <p>★★★ **`WORLD_SURFACE_WG` 是世界生成期的高度图**：它在噪声地形生成完就被 prime，
 * **不包含之后由特征放上去的方块**（树叶/原木/草/花）。我们原来按"整列最高的非空气方块"
 * 现算 ⇒ 树冠会把高度图抬到 10 格以上，`random_patch` 的 ±3 抖动全部落在半空 ⇒
 * 每次调用只剩 ~6% 成功率（理论上限 25%）。
 *
 * <p>修法：`colHeight(HM_WORLD_SURFACE)` 跳过"特征方块"（`PlacementModifiers.HM_WG_NO_FEATURES`，
 * 默认开）。实测 144 区块：`fern` 110(29.3%) → **324(86.2%)**、`short_grass` 49 → **92(92.0%)**。
 *
 * <h2>本用例断言什么</h2>
 * <ol>
 *   <li>平整草地上 `patch_grass_taiga_2` 每次约落 8 块（= 32 tries × P(yoff=0)=1/4）</li>
 *   <li>`weighted_state_provider` 1:4 ⇒ fern 占约 80%</li>
 *   <li>`count: 7` 修饰器真的跑 7 次（用 old_growth 群系，因为 `patch_grass_taiga` 只登记在那里）</li>
 *   <li>★★★ **`WORLD_SURFACE` 高度图必须忽略树叶/植物** —— 直接锁死上面的根因</li>
 * </ol>
 */
public final class TestVegFern {

    private static final int FLOOR_Y = 63;      // 地表方块所在层
    private static final int SURFACE_Y = 64;    // heightmap 返回值（地表上方第一格空气）
    private static final int SEEDS = 5;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#110 植被：fern / short_grass 只到真值 29%");

        flatWorldBaseline(h);
        weightedRatio(h);
        patchCountPlacement(h);
        heightmapIgnoresFeatures(h);

        h.report("#110 植被 fern/short_grass");
    }

    // ── 1. 平整草地上的成功率基准 ───────────────────────────────────────
    private static void flatWorldBaseline(FarmHarness h) {
        int total = 0;
        int totalFern = 0;
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (int s = 0; s < SEEDS; s++) {
            int[] c = run("patch_grass_taiga_2", 1234567L + s * 7919L, "taiga");
            int n = c[0] + c[1];
            total += n;
            totalFern += c[1];
            min = Math.min(min, n);
            max = Math.max(max, n);
            h.note("seed#" + s + " ⇒ fern=" + c[1] + " short_grass=" + c[0] + " 合计=" + n);
        }
        double avg = (double) total / SEEDS;

        // 32 tries × P(yoff=0)=1/4 ⇒ 期望 8；二项分布 sd≈2.45，5 个种子的极值可到 3..13。
        h.expect("A ★★ 平整草地上每次 `patch_grass_taiga_2` 应落约 8 块（实测均值 "
                + String.format("%.2f", avg) + "，区间 [" + min + "," + max + "]）",
            avg >= 5.0 && avg <= 10.0);
        h.expect("A ★ 平坦地形下 5 个种子的极值应落在 3..13（实测 [" + min + "," + max + "]）",
            min >= 3 && max <= 13);

        double fernShare = total == 0 ? 0.0 : (double) totalFern / total;
        h.expect("B ★ weighted_state_provider 1:4 ⇒ fern 占比约 80%（实测 "
                + String.format("%.1f%%", fernShare * 100) + "）",
            fernShare > 0.62 && fernShare < 0.95);
    }

    // ── 2. 权重比例（大样本，降低抽样噪声） ─────────────────────────────
    private static void weightedRatio(FarmHarness h) {
        int fern = 0, grass = 0;
        for (int s = 0; s < 40; s++) {
            int[] c = run("patch_grass_taiga_2", 900001L + s * 104729L, "taiga");
            grass += c[0];
            fern += c[1];
        }
        int n = fern + grass;
        double share = n == 0 ? 0.0 : (double) fern / n;
        h.expect("C ★★ 40 次调用（约 " + n + " 块）里 fern 占比应接近 80%（实测 "
                + String.format("%.2f%%", share * 100) + "）",
            share > 0.70 && share < 0.90);
        h.note("C 明细: fern=" + fern + " short_grass=" + grass);
    }

    // ── 3. `count` 修饰器：patch_grass_taiga 的 count=7 必须真跑 7 次 ──
    private static void patchCountPlacement(FarmHarness h) {
        // ★ `patch_grass_taiga`（count=7）只登记在 old_growth_*_taiga；
        //   用 taiga 会让 `biome` 过滤器整条拒绝（第一版就是这样，实测 0 块）。
        int[] one = run("patch_grass_taiga_2", 424242L, "taiga");
        int[] seven = run("patch_grass_taiga", 424242L, "old_growth_pine_taiga");
        int a = one[0] + one[1];
        int b = seven[0] + seven[1];
        h.expect("D ★★★ `count: 7` 必须真的跑 7 次（单次 " + a + " 块 ⇒ 7 次应约 " + (a * 7)
                + "，实测 " + b + "）", b >= a * 5 && b <= a * 9);
        h.note("D 明细: patch_grass_taiga_2(taiga)=" + a
            + " patch_grass_taiga(old_growth_pine_taiga)=" + b);

        int[] wrongBiome = run("patch_grass_taiga", 424242L, "taiga");
        h.expect("D ★ 反向对照：`patch_grass_taiga` 在 taiga 群系必须被 biome 过滤掉（实测 "
            + (wrongBiome[0] + wrongBiome[1]) + " 块）", wrongBiome[0] + wrongBiome[1] == 0);
    }

    // ── 4. ★★★ 锁死根因：WORLD_SURFACE 高度图忽略特征方块 ──────────────
    private static void heightmapIgnoresFeatures(FarmHarness h) {
        WorldGenLevel lv = flat();

        int before = hm(lv, PlacementModifiers.HM_WORLD_SURFACE, 4, 4);
        h.expect("E ★ 平整草地 WORLD_SURFACE = " + SURFACE_Y + "（实测 " + before + "）",
            before == SURFACE_Y);

        // 在地表上方 3 格放树叶 + 在原位置放草丛，模拟"特征已经跑过"的世界
        int leaves = BlockStateHelper.getDefault("spruce_leaves");
        int grass = BlockStateHelper.getDefault("short_grass");
        int log = BlockStateHelper.getDefault("spruce_log");
        lv.setBlock(4, SURFACE_Y, 4, grass);
        lv.setBlock(4, SURFACE_Y + 3, 4, leaves);
        lv.setBlock(5, SURFACE_Y, 5, log);

        int grassY = hm(lv, PlacementModifiers.HM_WORLD_SURFACE, 4, 4);
        h.expect("E ★★★ WORLD_SURFACE_WG 必须**忽略**树叶/草（世界生成期高度图），"
                + "实测 " + grassY + "（应为 " + SURFACE_Y + "；若为 "
                + (SURFACE_Y + 4) + " 说明退化成「整列最高非空气」）",
            grassY == SURFACE_Y);

        int logY = hm(lv, PlacementModifiers.HM_WORLD_SURFACE, 5, 5);
        h.expect("E ★★ 原木同样不算地表（实测 " + logY + "）", logY == SURFACE_Y);

        // 反向对照：MOTION_BLOCKING 的语义**没有**改（树叶仍然挡移动 ⇒ 仍然算高度）
        int mb = hm(lv, PlacementModifiers.HM_MOTION_BLOCKING, 4, 4);
        h.note("E 参考: MOTION_BLOCKING 在树叶列 = " + mb + "（此值不参与断言，仅记录）");
    }

    // ── 工具 ────────────────────────────────────────────────────────────

    /**
     * ★★★ **每次都必须新建 Ctx**：`colHeight` 的结果按 `(type,x,z)` 缓存在
     * `ctx.columnMemo` 里，复用同一个 Ctx 时第二次读到的是**第一次的缓存值** ——
     * 第一版本用例就是这样：先在空草地上量了一次（64），放上树叶再量仍是 64，
     * 于是"忽略树叶"的断言在**关掉开关**时也 PASS（零判别力，A5）。
     */
    private static int hm(WorldGenLevel lv, int type, int x, int z) {
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(1L), 0, 0, (bx, bz) -> 0);
        return PlacementModifiers.colHeight(ctx, type, x, z);
    }
    /** @return {short_grass, fern} 的落块数 */
    private static int[] run(String placed, long seed, String biome) {
        WorldGenLevel lv = flat();
        RandomSource rng = new XoroshiroRandomSource(seed);
        int bid = RegistryHelper.biomeNameToId(biome);
        FeaturePipeline.place(placed, lv, 0, 0, rng, (bx, bz) -> bid);

        int grass = 0, fern = 0;
        // 特征可写到 ±7 格外，窗口取 3x3 区块全覆盖
        for (int x = -16; x < 32; x++) {
            for (int z = -16; z < 32; z++) {
                for (int y = SURFACE_Y - 8; y <= SURFACE_Y + 8; y++) {
                    String nm = base(lv.getBlock(x, y, z));
                    if (nm == null) continue;
                    if (nm.equals("short_grass")) grass++;
                    else if (nm.equals("fern")) fern++;
                }
            }
        }
        return new int[]{grass, fern};
    }

    /** 3x3 区块、`y <= 63` 全草地、`y >= 64` 全空气的平整世界。 */
    private static WorldGenLevel flat() {
        Map<Long, Chunk> w = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                w.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
        WorldGenLevel lv = new WorldGenLevel(0, 0, w, 1L, 63, -64, 384);
        int grassBlock = BlockStateHelper.getDefault("grass_block");
        int dirt = BlockStateHelper.getDefault("dirt");
        int stone = BlockStateHelper.getDefault("stone");
        for (int x = -16; x < 32; x++) {
            for (int z = -16; z < 32; z++) {
                for (int y = -64; y < FLOOR_Y; y++) {
                    lv.setBlock(x, y, z, y > FLOOR_Y - 4 ? dirt : stone);
                }
                lv.setBlock(x, FLOOR_Y, z, grassBlock);
            }
        }
        return lv;
    }

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return null;
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private TestVegFern() {}
}
