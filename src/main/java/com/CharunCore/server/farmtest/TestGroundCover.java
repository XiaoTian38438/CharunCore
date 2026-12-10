package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

/**
 * 手写地被（{@code placeGroundCover}）的三处忠实度修复。
 *
 * <h2>① 草丛配比：taiga 系原来恒种蕨</h2>
 * 原版 configured_feature（逐字取自 1.21.11 jar）：
 * <ul>
 *   <li>{@code patch_grass} / {@code patch_grass_meadow}：simple_state_provider ⇒ <b>100% short_grass</b></li>
 *   <li>{@code patch_taiga_grass}：weighted ⇒ short_grass <b>1</b> : fern <b>4</b></li>
 *   <li>{@code patch_grass_jungle}：weighted ⇒ short_grass <b>3</b> : fern <b>1</b></li>
 * </ul>
 * 旧实现用布尔 {@code isFern}：taiga 系**恒种蕨** ⇒ 实测（6×6 区块、chunk 0..5）
 * 真值 short_grass 123 / 我方 <b>0</b>，fern 真值 51 / 我方 <b>381（747%）</b>。
 *
 * <h2>② 双高植物两格都写成同一个 state</h2>
 * {@code tall_grass} / {@code large_fern} 的**默认 state 就是 {@code half=lower}}**，
 * 旧实现上下两格都写默认值 ⇒ 两格都是 lower，客户端把上半格判成孤立方块立即破坏。
 *
 * <h2>③ 花：缺 {@code rarity_filter} + taiga 用错花种</h2>
 * 原版 {@code placed_feature/flower_default.json} 带 <b>{@code rarity_filter: chance 32}</b>
 * （只在 1/32 的区块里跑），且 taiga 的花特征是 {@code flower_default}
 * （weighted：poppy <b>2</b> : dandelion <b>1</b>），**不是铃兰**。
 * 旧实现：每个区块都放花 + taiga 放铃兰 ⇒ 实测真值 dandelion 12 / poppy 19，
 * 我方两者都是 <b>0</b>（铃兰也不在真值里）。
 */
public final class TestGroundCover {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("手写地被: 草丛配比 / 双高成对 / 花稀有度");

        int shortGrass = BlockStateHelper.getDefault("short_grass");
        int fern = BlockStateHelper.getDefault("fern");
        int tallGrassLo = BlockStateHelper.getDefault("tall_grass");
        int tallGrassUp = BlockStateHelper.withProp(tallGrassLo, "half", "upper");
        int largeFernLo = BlockStateHelper.getDefault("large_fern");
        int largeFernUp = BlockStateHelper.withProp(largeFernLo, "half", "upper");
        int dandelion = BlockStateHelper.getDefault("dandelion");
        int poppy = BlockStateHelper.getDefault("poppy");
        int lily = BlockStateHelper.getDefault("lily_of_the_valley");
        h.expect("自检: 植被方块均已注册且 upper != lower",
            shortGrass > 0 && fern > 0 && tallGrassLo > 0 && tallGrassUp > 0
                && largeFernLo > 0 && largeFernUp > 0 && dandelion > 0 && poppy > 0
                && tallGrassUp != tallGrassLo && largeFernUp != largeFernLo);

        // 端到端生成 6×6 区块。
        // ★ 必须显式钉住 `JSON_VEG=false`：本用例验的是**手写** `placeGroundCover`，
        //   而 `-Dcharun.jsonVeg=true` 时整段被跳过、改走 JSON step 9 管线
        //   （那里的草丛/花由 `patch_grass`/`flower_default` 负责，行为不同）。
        boolean savedJsonVeg = DensityRouterChunkGenerator.JSON_VEG;
        DensityRouterChunkGenerator.JSON_VEG = false;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        int sg = 0, fe = 0, tg = 0, lf = 0, dan = 0, pop = 0, lil = 0;
        int loneTall = 0, loneFern = 0, flowerChunks = 0;
        for (int cx = 0; cx < 6; cx++) {
            for (int cz = 0; cz < 6; cz++) {
                Chunk c = gen.generate(cx, cz);
                boolean hasFlower = false;
                for (int y = -64; y < 200; y++) {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            int st = c.getBlock(x, y, z);
                            if (st == shortGrass) sg++;
                            else if (st == fern) fe++;
                            else if (st == tallGrassLo) {
                                tg++;
                                if (c.getBlock(x, y + 1, z) != tallGrassUp) loneTall++;
                            } else if (st == tallGrassUp) {
                                tg++;
                                if (c.getBlock(x, y - 1, z) != tallGrassLo) loneTall++;
                            } else if (st == largeFernLo) {
                                lf++;
                                if (c.getBlock(x, y + 1, z) != largeFernUp) loneFern++;
                            } else if (st == largeFernUp) {
                                lf++;
                                if (c.getBlock(x, y - 1, z) != largeFernLo) loneFern++;
                            } else if (st == dandelion) { dan++; hasFlower = true; }
                            else if (st == poppy) { pop++; hasFlower = true; }
                            else if (st == lily) lil++;
                        }
                    }
                }
                if (hasFlower) flowerChunks++;
            }
        }
        h.note("6×6 区块: short_grass=" + sg + " fern=" + fe + " tall_grass=" + tg
            + " large_fern=" + lf + " dandelion=" + dan + " poppy=" + pop
            + " lily=" + lil + " ; 含花的区块=" + flowerChunks + "/36");

        // ── §A 草丛：草和蕨都必须存在，且蕨占比接近 1:4（20%） ──
        h.expect("★ 草丛: taiga 系必须同时有 short_grass（旧实现恒 0）", sg > 0);
        h.expect("★ 草丛: taiga 系必须同时有 fern", fe > 0);
        int grassTotal = sg + fe;
        double fernRatio = grassTotal == 0 ? 0.0 : (double) fe / grassTotal;
        h.expect("★ 草丛: 蕨占比落在 [12%,30%]（原版 1:4 ⇒ 20%，旧实现 100%）",
            fernRatio >= 0.12 && fernRatio <= 0.30);

        // ── §B 双高植物必须成对（不变量） ──
        h.expect("★ 双高: tall_grass 上下半段必须成对（旧实现两格都是 lower）",
            tg == 0 || loneTall == 0);
        h.expect("★ 双高: large_fern 上下半段必须成对（旧实现两格都是 lower）",
            lf == 0 || loneFern == 0);

        // ── §C 花：存在 + 不会每区块都开 + taiga 不放铃兰 ──
        h.expect("★ 花: 区域内必须有 dandelion/poppy（旧实现两者都是 0）", dan + pop > 0);
        h.expect("★ 花: rarity_filter(1/32) ⇒ 含花区块必须远小于总区块数（旧实现每区块都放）",
            flowerChunks > 0 && flowerChunks * 4 < 36);
        h.expect("★ 花: taiga 不放 lily_of_the_valley（原版用 flower_default）", lil == 0);

        h.report("地被 GroundCover");
        DensityRouterChunkGenerator.JSON_VEG = savedJsonVeg;
        h.removePlayers();
    }

    private TestGroundCover() {}
}
