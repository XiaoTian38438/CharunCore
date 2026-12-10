package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.BlockPredicates;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 植被 patch 的**内联 placement 过滤器** + 甘蔗 {@code canSurvive} + 严格水判定。
 *
 * <h2>① 根因 A：内联 placed 的 {@code placement} 数组被整个丢掉</h2>
 * 原版 {@code random_patch} / {@code random_selector} 的 {@code feature} 字段类型是
 * <b>PlacedFeature</b>（{@code fes.b}），即
 * {@code { "feature": <configured>, "placement": [...] }}。
 * 项目 {@code FeaturePipeline.executePlacedRef} 旧实现看到 {@code has("feature")} 就
 * 直接 {@code executeConfigured}，**把内层 placement 整个跳过**。
 * 后果：原版 33 个 configured_feature 的内联 placement <b>全是</b>
 * {@code block_predicate_filter}（{@code flower_*} / {@code patch_grass} /
 * {@code patch_cactus} / {@code patch_sugar_cane} / {@code patch_berry_bush} …）。
 * 实测：{@code #21} 扫描 jsonVeg=true 时 **20 株甘蔗悬空**（浮空 35 &gt; 阈值 30 ⇒ FAIL），
 * 花草落进不能存活的群系（真值 0 的群系冒出 {@code dandelion}/{@code poppy}）。
 *
 * <h2>② 根因 B：{@code sugar_cane} 被套用了树苗的土壤规则</h2>
 * 原版 {@code SugarCaneBlock.canSurvive}（混淆 {@code eif}，CFR 逐行确认）：
 * <pre>
 *   BlockState below = level.getBlockState(pos.below());
 *   if (below.is(this)) return true;                        // 叠在甘蔗上
 *   if (below.is(BlockTags.DIRT) || below.is(BlockTags.SAND)) {   // bdp.ae / bdp.F
 *       for (Direction d : Direction.Plane.HORIZONTAL) {          // 4 个水平方向
 *           if (level.getFluidState(bp.relative(d)).is(Fluids.WATER)
 *               || nb.is(Blocks.FROSTED_ICE)) return true;         // dzs.lE
 *       }
 *   }
 *   return false;
 * </pre>
 * 即：长在 <b>#dirt / #sand（或另一株甘蔗）</b> 上，且<b>正下方那一层的水平邻格</b>要有水或霜冰。
 *
 * <h2>③ 根因 C：{@code waterAt} 把 {@code tall_seagrass} 也当成"水"</h2>
 * {@code BlockPredicates.isWaterName} 是宽松语义（含 {@code kelp}/{@code seagrass}/
 * {@code tall_seagrass}/{@code bubble_column}），而原版 {@code SeagrassFeature}（{@code ezd}）
 * 与 {@code KelpFeature}（{@code eyl}）用严格的 {@code is(Blocks.WATER)}（{@code dzs.J}）。
 * 后果：高海草的 {@code lower} 半段占着的格子仍被判为水，同列后续一次矮海草尝试就在
 * 同一格再放一个矮海草，**把 lower 覆盖掉** ⇒ 端到端 {@code tall_seagrass} 变奇数、
 * 出现孤立 {@code upper}（实测 6 个，列形态 {@code y-1=seagrass, y=tall_seagrass}）。
 */
public final class TestPatchFilter {

    private static final int GX = 8, GZ = 8, GY = 64;

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("植被 patch 内联过滤器 / 甘蔗 canSurvive / 严格水");

        int stone = BlockStateHelper.getDefault("stone");
        int grass = BlockStateHelper.getDefault("grass_block");
        int sand = BlockStateHelper.getDefault("sand");
        int water = BlockStateHelper.getDefault("water");
        int frosted = BlockStateHelper.getDefault("frosted_ice");
        int cane = BlockStateHelper.getDefault("sugar_cane");
        h.expect("自检: stone/grass/sand/water/frosted_ice/sugar_cane 均已注册",
            stone > 0 && grass > 0 && sand > 0 && water > 0 && frosted > 0 && cane > 0);

        // ── §A 内联 placement 的 block_predicate_filter 必须真的生效 ────────
        JsonObject patchCfg = new JsonObject();
        patchCfg.addProperty("tries", 20);
        patchCfg.addProperty("xz_spread", 0);
        patchCfg.addProperty("y_spread", 0);
        JsonObject innerFeat = new JsonObject();
        innerFeat.addProperty("type", "simple_block");
        // ★ `simple_block` 的 config 形如 `{"to_place": <state_provider>}` ——
        //   第一版直接把 provider 对象当 config，缺了 `to_place` 这一层 ⇒ provider 取不到 ⇒
        //   `simpleBlock` 返回 false。生产代码没问题，是测试数据写错了。
        JsonObject toPlace = new JsonObject();
        toPlace.addProperty("type", "simple_state_provider");
        JsonObject st = new JsonObject();
        st.addProperty("Name", "minecraft:sand");
        toPlace.add("state", st);
        JsonObject sbConfig = new JsonObject();
        sbConfig.add("to_place", toPlace);
        innerFeat.add("config", sbConfig);
        JsonObject inner = new JsonObject();
        inner.add("feature", innerFeat);
        JsonArray innerPlacement = new JsonArray();
        JsonObject bpf = new JsonObject();
        bpf.addProperty("type", "minecraft:block_predicate_filter");
        JsonObject pred = new JsonObject();
        pred.addProperty("type", "minecraft:matching_blocks");
        pred.addProperty("blocks", "minecraft:stone");
        // ★ 检查**目标格下方一格**（offset [0,-1,0]）：目标格本身保持空气，
        //   这样 `simpleBlock` 的 `canEnter` 守卫就不会和"过滤器是否生效"混在一起。
        JsonArray off = new JsonArray();
        off.add(0); off.add(-1); off.add(0);
        pred.add("offset", off);
        bpf.add("predicate", pred);
        innerPlacement.add(bpf);
        inner.add("placement", innerPlacement);
        patchCfg.add("feature", inner);

        // A1: 下方是 stone ⇒ 过滤器通过 ⇒ 目标格（空气）应当被放下
        WorldGenLevel lv = flat(stone, stone, stone);
        FeaturePipeline.Ctx ctx = newCtx(lv);
        FeatureTypes.place("random_patch", patchCfg, ctx, GX, GY + 1, GZ);
        h.note("石头平台 (8,65,8) = " + BlockStateHelper.getName(lv.getBlock(GX, GY + 1, GZ))
            + " ; (8,64,8) = " + BlockStateHelper.getName(lv.getBlock(GX, GY, GZ)));
        h.expect("★ 内联过滤器: 下方是 stone 时过滤器放行，方块被放下",
            lv.getBlock(GX, GY + 1, GZ) == sand);

        // A2: 下方是 grass ⇒ 过滤器拒绝 ⇒ 什么都不能放
        WorldGenLevel lv2 = flat(grass, stone, stone);
        FeaturePipeline.Ctx ctx2 = newCtx(lv2);
        FeatureTypes.place("random_patch", patchCfg, ctx2, GX, GY + 1, GZ);
        int placed = 0;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int y = GY + 1; y <= GY + 4; y++) {
                    if (lv2.getBlock(GX + dx, y, GZ + dz) == sand) placed++;
                }
            }
        }
        h.note("草地平台: 被放下的 sand = " + placed);
        h.expect("★ 内联过滤器: 下方不是 stone 时过滤器必须拒绝（旧实现直接跳过 ⇒ 恒放）",
            placed == 0);

        // ── §B sugar_cane 的 would_survive = 真实 SugarCaneBlock.canSurvive ──
        Set<String> unsupported = new HashSet<>();
        JsonObject wsJson = JsonParser.parseString("{"
            + "\"type\":\"minecraft:would_survive\","
            + "\"state\":{\"Name\":\"minecraft:sugar_cane\",\"Properties\":{\"age\":\"0\"}}}"
        ).getAsJsonObject();
        BlockPredicates.BlockPredicate ws = BlockPredicates.parse(wsJson, unsupported);

        // B1: 下方 sand + 水平邻格水 ⇒ true
        WorldGenLevel a = flat(sand, sand, stone);
        a.setBlock(GX + 1, GY, GZ, water);
        h.expect("★ 甘蔗: 下方 sand 且水平邻格是水 ⇒ 可存活", ws.test(a, GX, GY + 1, GZ));

        // B2: 下方 sand + 水平邻格 frosted_ice ⇒ true
        WorldGenLevel b = flat(sand, sand, stone);
        b.setBlock(GX + 1, GY, GZ, frosted);
        h.expect("★ 甘蔗: 下方 sand 且水平邻格是 frosted_ice ⇒ 可存活", ws.test(b, GX, GY + 1, GZ));

        // B3: 下方 grass_block（#dirt）+ 邻格水 ⇒ **false**（原版只认 #dirt/#sand/自身，
        //     但 #dirt 分支仍然要求邻格是水 ⇒ 这里其实应为 true！）—— 见下方修正
        WorldGenLevel c = flat(grass, stone, stone);
        c.setBlock(GX + 1, GY, GZ, water);
        h.expect("★ 甘蔗: 下方 grass_block(#dirt) 且邻格是水 ⇒ 可存活", ws.test(c, GX, GY + 1, GZ));

        // B4: 下方 sand 但邻格全是石头 ⇒ false
        WorldGenLevel d = flat(sand, sand, stone);
        h.expect("★ 甘蔗: 下方 sand 但邻格没有水/霜冰 ⇒ 不可存活", !ws.test(d, GX, GY + 1, GZ));

        // B5: 下方是另一株甘蔗 ⇒ true（不需要水）
        WorldGenLevel e = flat(cane, sand, stone);
        h.expect("★ 甘蔗: 下方是另一株 sugar_cane ⇒ 可存活（不需邻格水）", ws.test(e, GX, GY + 1, GZ));

        // B6: 下方是空气 ⇒ false（旧实现这里放行 ⇒ 雪路上长甘蔗）
        WorldGenLevel f = flat(stone, stone, stone);
        for (int y = GY + 1; y <= GY + 6; y++) f.setBlock(GX, y, GZ, 0);
        f.setBlock(GX + 1, GY, GZ, water);
        h.expect("★ 甘蔗: 下方是空气 ⇒ 不可存活（旧实现默认 true ⇒ 悬空甘蔗）",
            !ws.test(f, GX, GY + 1, GZ));

        // ── §C 严格水：tall_seagrass 占着的格子不是"水" ────────────────────
        //   全窗口铺成同一列形态：stone@60 / tall_lower@61 / tall_upper@62 / water@63..64。
        //   之后以 probability=0 触发一次矮海草：旧实现会把 lower 覆盖成矮海草。
        int tall = BlockStateHelper.getDefault("tall_seagrass");
        int tl = BlockStateHelper.withProp(tall, "half", "lower");
        int tu = BlockStateHelper.withProp(tall, "half", "upper");
        int seagrass = BlockStateHelper.getDefault("seagrass");
        WorldGenLevel w = newLevel();
        for (int x = -16; x < 32; x++) {
            for (int z = -16; z < 32; z++) {
                w.setBlock(x, 60, z, stone);
                w.setBlock(x, 61, z, tl);
                w.setBlock(x, 62, z, tu);
                w.setBlock(x, 63, z, water);
                w.setBlock(x, 64, z, water);
            }
        }
        JsonObject seaCfg = new JsonObject();
        seaCfg.addProperty("probability", 0.0);
        FeaturePipeline.Ctx ctx3 = new FeaturePipeline.Ctx(
            w, new XoroshiroRandomSource(20261024L), 0, 0, (bx, bz) -> 1);
        ctx3.topPlaced = "seagrass_normal";
        FeatureTypes.place("seagrass", seaCfg, ctx3, GX, 61, GZ);
        int survivors = 0, shorts = 0;
        for (int x = -16; x < 32; x++) {
            for (int z = -16; z < 32; z++) {
                if (w.getBlock(x, 61, z) == tl) survivors++;
                if (w.getBlock(x, 61, z) == seagrass) shorts++;
            }
        }
        h.note("严格水: 仍是 tall_lower 的格数 = " + survivors + "（应 = 全平台）"
            + " ，被矮海草覆盖 = " + shorts);
        h.expect("★ 严格水: tall_seagrass 占着的格子不得再被矮海草覆盖（旧实现全覆盖）",
            shorts == 0);
        h.expect("★ 严格水: 全平台 tall_lower 原样保留", survivors == 48 * 48);

        h.report("植被过滤器 PatchFilter");
        h.removePlayers();
    }

    /** 单块平台：顶面 top，下面 mid，再下面 base；上方 20 格空气。 */
    private static WorldGenLevel flat(int top, int mid, int base) {
        WorldGenLevel lv = newLevel();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                lv.setBlock(GX + dx, GY, GZ + dz, top);
                lv.setBlock(GX + dx, GY - 1, GZ + dz, mid);
                lv.setBlock(GX + dx, GY - 2, GZ + dz, base);
                for (int y = GY + 1; y <= GY + 20; y++) lv.setBlock(GX + dx, y, GZ + dz, 0);
            }
        }
        return lv;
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

    private static FeaturePipeline.Ctx newCtx(WorldGenLevel lv) {
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(20261024L), 0, 0, (bx, bz) -> 1);
        ctx.topPlaced = "test_patch";
        return ctx;
    }

    private TestPatchFilter() {}
}
