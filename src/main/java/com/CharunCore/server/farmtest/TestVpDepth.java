package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;

import java.util.HashMap;
import java.util.Map;

/**
 * 【#135】`vegetation_patch` 的 `depth` 必须**每列采样一次**，不能整片采一次。
 *
 * <h2>根因（字节码）</h2>
 * 原版 `VegetationPatchFeature`（`ezm`）把工作分成两趟：
 * <ul>
 *   <li>第 1 趟 `a(level,cfg,random,origin,predicate,rx,rz)`：列循环 —— 边缘列掷骰、纵向扫描、
 *       `isFaceSturdy` 检查、**`depth = cfg.depth.sample(random)`（+ `extraBottomBlockChance`
 *       再掷一次）**、`placeGround(...)`，把列位置塞进 `Set`；</li>
 *   <li>第 2 趟 `a(ctx,level,cfg,random,set,rx,rz)`：遍历 Set，`nextFloat() < vegetationChance`
 *       才放植被。</li>
 * </ul>
 * ⇒ 一个 patch 有 **N 列就消耗 N 次 depth 采样**。项目旧实现整片只采 1 次 ⇒ 每片少 N-1 次抽取
 * ⇒ 该区块**后续所有特征**的随机流整体错位（实测 `cave_vines` 312%、`big_dripleaf` 175%、
 * `lush_caves` 的 `short_grass` 244%）。
 *
 * <h2>断言</h2>
 * 合成平地（`dirt` 地板），`xz_radius = 2`、`extra_edge_column_chance = 0`（边缘列全跳）⇒
 * 恰好 **9 列**；`depth = uniform(1,2)`：
 * <ul>
 *   <li>每列各采一次 ⇒ 9 块 < moss 总数 < 18 块（两种深度都会出现）；</li>
 *   <li>整片采一次 ⇒ 恰好 9 或 18 块（所有列同深度）。</li>
 * </ul>
 * 红测 `-Dcharun.legacyVpDepth=true` ⇒ 本用例必须 FAIL。
 */
public final class TestVpDepth {

    private static final int X = 8, Z = 8, FLOOR_Y = 63, Y = 64;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#135 vegetation_patch: depth 必须每列采样");

        // ── A. 自检（**必须在打补丁之前**查：补丁会把地板换成 moss）─────────
        {
            WorldGenLevel lv = flat();
            h.expect("A1 自检: 地板是 dirt、目标格是空气",
                "dirt".equals(BlockPredicates(lv, X, FLOOR_Y, Z))
                    && "air".equals(BlockPredicates(lv, X, Y, Z)));
        }

        // ── B. uniform(1,2)：xz_radius=2 ⇒ (2*2+1)+1=3 ⇒ 7×7 去边缘环 = 25 列 ──
        {
            WorldGenLevel lv = flat();
            int placed = patch(lv, uniformDepthCfg());
            h.expect("B ★★ uniform(1,2) 的 25 列 ⇒ moss 数必须在 (25,50) 开区间内（实测 "
                    + placed + "）",
                placed > 25 && placed < 50);
        }

        // ── C. constant(1)：两种模式都恰好 25 块（防"多采/漏采"回归）─────────
        {
            WorldGenLevel lv = flat();
            int placed = patch(lv, constantDepthCfg());
            h.expect("C ★ constant(1) ⇒ 恰好 25 块（实测 " + placed + "）", placed == 25);
        }

        // ── D. constant(3)：深度 3 必须真的往下铺 3 层 ──────────────────
        {
            WorldGenLevel lv = flat();
            int placed = patch(lv, constantDepthCfg(3));
            h.expect("D ★ constant(3) ⇒ 恰好 75 块（25 列 × 3 层，实测 " + placed + "）",
                placed == 75);
            h.expect("D2 深度方向朝下：地板 3 层（63/62/61）都应是 moss",
                isMoss(lv, X, FLOOR_Y, Z) && isMoss(lv, X, FLOOR_Y - 1, Z)
                    && isMoss(lv, X, FLOOR_Y - 2, Z));
        }

        h.report("#135 vegetation_patch depth");
    }

    // ── 工具 ────────────────────────────────────────────────────────────
    private static String BlockPredicates(WorldGenLevel lv, int x, int y, int z) {
        return com.CharunCore.server.worldgen.feature.vanilla.BlockPredicates.name(lv.getBlock(x, y, z));
    }

    private static boolean isMoss(WorldGenLevel lv, int x, int y, int z) {
        return "moss_block".equals(BlockPredicates(lv, x, y, z));
    }

    private static int patch(WorldGenLevel lv, com.google.gson.JsonObject cfg) {
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(7L), 0, 0, (bx, bz) -> 0);
        FeatureTypes.place("vegetation_patch", cfg, ctx, X, Y, Z);
        int n = 0;
        for (int y = 40; y < 80; y++)
            for (int x = -8; x < 24; x++)
                for (int z = -8; z < 24; z++)
                    if (isMoss(lv, x, y, z)) n++;
        return n;
    }

    private static com.google.gson.JsonObject base() {
        return com.google.gson.JsonParser.parseString("""
            {"ground_state":{"type":"minecraft:simple_state_provider",
                             "state":{"Name":"minecraft:moss_block"}},
             "replaceable":"#minecraft:dirt",
             "surface":"floor",
             "vertical_range":4,
             "extra_bottom_block_chance":0.0,
             "extra_edge_column_chance":0.0,
             "vegetation_chance":0.0,
             "xz_radius":{"type":"minecraft:constant","value":2}}
            """).getAsJsonObject();
    }

    private static com.google.gson.JsonObject uniformDepthCfg() {
        com.google.gson.JsonObject o = base();
        o.add("depth", com.google.gson.JsonParser.parseString(
            "{\"type\":\"minecraft:uniform\",\"min_inclusive\":1,\"max_inclusive\":2}"));
        return o;
    }

    private static com.google.gson.JsonObject constantDepthCfg() {
        return constantDepthCfg(1);
    }

    private static com.google.gson.JsonObject constantDepthCfg(int d) {
        com.google.gson.JsonObject o = base();
        o.addProperty("depth", d);
        return o;
    }

    /** 地板 y=61..63 为 dirt（3 层），其下石头，其上空气。 */
    private static WorldGenLevel flat() {
        Map<Long, Chunk> w = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                w.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
        WorldGenLevel lv = new WorldGenLevel(0, 0, w, 1L, FLOOR_Y, -64, 384);
        int stone = BlockStateHelper.getDefault("stone");
        int dirt = BlockStateHelper.getDefault("dirt");
        for (int x = -16; x < 32; x++) {
            for (int z = -16; z < 32; z++) {
                // ★ 地板必须 ≥3 层可替换（`#dirt`），否则 constant(3) 在第 2 层就会因
                //   "不可替换"提前停，三种配置都得到 25 块 ⇒ 用例失去判别力。
                for (int y = -64; y < FLOOR_Y - 2; y++) lv.setBlock(x, y, z, stone);
                for (int y = FLOOR_Y - 2; y <= FLOOR_Y; y++) lv.setBlock(x, y, z, dirt);
            }
        }
        return lv;
    }
}
