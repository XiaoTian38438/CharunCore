package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.BlockPredicates;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;

import java.util.HashMap;
import java.util.Map;

/**
 * 【#134】`simple_block` 的支撑判定必须用原版 `canSurvive`，而不是"任意固体顶面"。
 *
 * <h2>根因（字节码取证）</h2>
 * 原版 `SimpleBlockFeature.place` 落块前调用 `state.canSurvive(level, pos)`。
 * `short_grass`/`fern`/`dandelion`/`tall_grass`… 全是 `VegetationBlock`（`ejg`）家族，
 * 其 `mayPlaceOn`（`ejg.b`）字节码为：
 * <pre>
 *   return soil.a(bdp.ae [BlockTags.DIRT]) || soil.a(dzs.cZ [Blocks.FARMLAND]);
 * </pre>
 * ⇒ **判据 = 下方 ∈ `#dirt` ∪ {farmland}**，而不是"任意固体"。
 *
 * <h2>后果</h2>
 * 项目原来用 {@code hasSolidTop}（任意 solid-opaque）⇒ 沙滩（sand）、石头上也能长草。
 * 实测 324 区块（seed 1234567）：`beach` 群系真值 **0** 株 `short_grass`、我方 **26** 株。
 *
 * <h2>红测</h2>
 * `-Dcharun.legacySoilSupport=true` 恢复旧的"任意固体"近似 ⇒ 本用例的沙滩断言必须 FAIL。
 */
public final class TestVegSoil {

    private static final int X = 8, Z = 8, SURFACE_Y = 63, Y = 64;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#134 simple_block 支撑判定 = 原版 canSurvive(#dirt ∪ farmland)");

        // ── A. `#dirt` 标签解析（必须真的读到 10 项，否则"恒 false"会伪装成修复）──
        java.util.Set<String> dirt = BlockPredicates.blockTag("dirt");
        h.expect("A1 自检: `#dirt` 标签解析出 10 项（实测 " + dirt.size() + "）", dirt.size() == 10);
        h.expect("A2 `#dirt` 含 grass_block / moss_block / podzol",
            dirt.contains("grass_block") && dirt.contains("moss_block") && dirt.contains("podzol"));

        // ── B. 谓词本身 ────────────────────────────────────────────────
        h.expect("B1 needsDirtSoil(short_grass/fern/tall_grass/dandelion) 均为真",
            BlockPredicates.needsDirtSoil("short_grass")
                && BlockPredicates.needsDirtSoil("fern")
                && BlockPredicates.needsDirtSoil("tall_grass")
                && BlockPredicates.needsDirtSoil("dandelion"));
        h.expect("B2 蘑菇/仙人掌/枯木/甘蔗 **不得**走 #dirt 规则（它们各有自己的 canSurvive）",
            !BlockPredicates.needsDirtSoil("brown_mushroom")
                && !BlockPredicates.needsDirtSoil("red_mushroom")
                && !BlockPredicates.needsDirtSoil("cactus")
                && !BlockPredicates.needsDirtSoil("dead_bush")
                && !BlockPredicates.needsDirtSoil("sugar_cane"));

        // ── C. 土壤矩阵：`#dirt` 系必须成功，非 `#dirt` 必须失败 ─────────
        String[] pass = {"grass_block", "dirt", "coarse_dirt", "podzol", "moss_block", "farmland"};
        for (String soil : pass) {
            WorldGenLevel lv = flat(soil);
            boolean ok = place(lv, X, Y, Z, "short_grass");
            h.expect("C ★ 土壤 " + soil + " 上 `short_grass` 必须落成", ok
                && "short_grass".equals(BlockPredicates.name(lv.getBlock(X, Y, Z))));
        }
        // ★ 只放**真能被旧近似放行**的方块：`snow_block` 在本项目的 `isSolidOpaque` 里不是
        //   opaque，两种模式都会拒绝 ⇒ 零判别力（A6）。`cobblestone` 是干净的判别项。
        String[] fail = {"sand", "red_sand", "stone", "gravel", "cobblestone"};
        for (String soil : fail) {
            WorldGenLevel lv = flat(soil);
            boolean ok = place(lv, X, Y, Z, "short_grass");
            h.expect("C ★★ 土壤 " + soil + " 上 `short_grass` **不得**落成（红测判别项）",
                !ok && BlockPredicates.name(lv.getBlock(X, Y, Z)).equals("air"));
        }

        // ── D. 其它 VegetationBlock 家族同样受约束 ─────────────────────
        for (String block : new String[]{"fern", "dandelion", "poppy", "oak_sapling"}) {
            WorldGenLevel lv = flat("sand");
            boolean ok = place(lv, X, Y, Z, block);
            h.expect("D ★ " + block + " 在沙上不得落成（红测判别项）",
                !ok && BlockPredicates.name(lv.getBlock(X, Y, Z)).equals("air"));
        }

        // ── E. 双高植物：草地上两段都要落 ─────────────────────────────
        {
            WorldGenLevel lv = flat("grass_block");
            boolean ok = place(lv, X, Y, Z, "tall_grass");
            h.expect("E1 草地 `tall_grass` 上下两段都落成",
                ok && "tall_grass".equals(BlockPredicates.name(lv.getBlock(X, Y, Z)))
                    && "tall_grass".equals(BlockPredicates.name(lv.getBlock(X, Y + 1, Z))));
            String lowerHalf = BlockStateHelper.getProp(lv.getBlock(X, Y, Z), "half");
            String upperHalf = BlockStateHelper.getProp(lv.getBlock(X, Y + 1, Z), "half");
            h.expect("E2 下半段 half=lower、上半段 half=upper（实测 " + lowerHalf + "/" + upperHalf + "）",
                "lower".equals(lowerHalf) && "upper".equals(upperHalf));
        }

        // ── F. 回归护栏：不走 `#dirt` 规则的方块仍用旧近似（沙上能活）────
        {
            WorldGenLevel lv = flat("sand");
            boolean ok = place(lv, X, Y, Z, "dead_bush");
            h.expect("F ★ 沙上 `dead_bush` 仍应落成（不得被 #dirt 规则误杀）",
                ok && "dead_bush".equals(BlockPredicates.name(lv.getBlock(X, Y, Z))));
        }

        h.report("#134 植被土壤判定");
    }

    // ── 工具 ────────────────────────────────────────────────────────────
    private static boolean place(WorldGenLevel lv, int x, int y, int z, String block) {
        com.google.gson.JsonObject cfg = com.google.gson.JsonParser.parseString(
            "{\"to_place\":{\"type\":\"minecraft:simple_state_provider\","
            + "\"state\":{\"Name\":\"minecraft:" + block + "\"}}}").getAsJsonObject();
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(1L), 0, 0, (bx, bz) -> 0);
        return FeatureTypes.place("simple_block", cfg, ctx, x, y, z);
    }

    /** 地面 y=63 为指定土壤，其上全空气。 */
    private static WorldGenLevel flat(String soil) {
        Map<Long, Chunk> w = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                w.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
        WorldGenLevel lv = new WorldGenLevel(0, 0, w, 1L, SURFACE_Y, -64, 384);
        int stone = BlockStateHelper.getDefault("stone");
        int id = BlockStateHelper.getDefault(soil);
        for (int x = -16; x < 32; x++) {
            for (int z = -16; z < 32; z++) {
                for (int y = -64; y < SURFACE_Y; y++) lv.setBlock(x, y, z, stone);
                lv.setBlock(x, SURFACE_Y, z, id);
            }
        }
        return lv;
    }
}
