package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * #116：`vegetation_patch`（繁茂洞穴 `moss_patch` / `moss_patch_ceiling`）按原版字节码校正。
 *
 * <h2>字节码依据（`javap -p -c ezm` = `VegetationPatchFeature`）</h2>
 * <ol>
 *   <li>★★★ `depth` 是 <b>IntProvider</b>：`fbb.f.a(random)`（`cch.a(Lbgr;)I`）。
 *       `moss_patch_ceiling.json` 的 `depth` 是 `uniform(1,2)` —— 旧代码
 *       `cfg.get("depth").getAsInt()` 对 JsonObject 会抛 `UnsupportedOperationException`，
 *       被 `FeatureTypes.place` 的 catch 吞掉 ⇒ <b>天花板苔藓 patch 从未生效</b>；
 *       而且非恒定 provider <b>每列消耗 1 次 RNG</b>，是随机流偏差。</li>
 *   <li>地基判据是 `state.isFaceSturdy(level, mutable2, surface.getDirection().getOpposite())`
 *       —— 地板 patch 查 <b>UP</b>、天花板 patch 查 <b>DOWN</b>；旧代码用 `isSolidOpaque`（按方块名猜）。</li>
 *   <li>缺 `if (!level.isEmptyBlock(mutable)) continue;`（mutable = 地面上方那一格）。</li>
 *   <li>★★ `placeGround` 比的是 <b>Block</b>（`state.is(cur.getBlock())`）而不是 state，
 *       且命中时 <b>continue（本层不写、也不下移）</b>；旧代码总是 `gy += dir` ⇒
 *       depth&gt;1 时会把更深的方块也换成苔藓。</li>
 * </ol>
 *
 * <h2>判别力</h2>
 * <ul>
 *   <li><b>A</b>：真实 `moss_patch_ceiling.json` + 天花板构造 ⇒ 修复后必须在天花板放上苔藓；
 *       红测（`LEGACY_MOSS_PATCH=true`）会抛异常 ⇒ 放不上（探针承接，不打断整轮）。</li>
 *   <li><b>C</b>：地面已经是 `moss_block`、`depth=2` ⇒ 修复后**下层石头不得被替换**；
 *       旧实现会一路下移把石头也换成苔藓。</li>
 * </ul>
 */
public final class TestMossPatch {

    private static final int Y = 60;
    private static final int X = 0, Z = 0;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#116 vegetation_patch：depth/IntProvider + placeGround 语义");

        ceilingRealConfig(h);
        alreadyTargetBlockNoDig(h);
        plainFloorStillWorks(h);

        FeatureTypes.LEGACY_MOSS_PATCH = false;
        h.report("#116 vegetation_patch");
    }

    // ── A. 真实 moss_patch_ceiling（depth = uniform(1,2)）───────────────
    private static void ceilingRealConfig(FarmHarness h) {
        int stone = BlockStateHelper.getDefault("stone");
        int moss = BlockStateHelper.getDefault("moss_block");

        JsonObject cfg = readConfig("moss_patch_ceiling");
        h.expect("A0 ★ 能读到 moss_patch_ceiling.json（实测 " + (cfg != null) + "）", cfg != null);
        if (cfg == null) return;

        // 天花板：原点上方一格是石头，原点本身是空气，四周 ±2 全挖空
        WorldGenLevel a = cleared(stone);
        a.setBlock(X, Y + 1, Z, stone);
        a.setBlock(X, Y, Z, 0);

        // 红测：旧代码读 depth 会抛 UnsupportedOperationException
        FeatureTypes.LEGACY_MOSS_PATCH = true;
        String legacyOutcome;
        try {
            FeatureTypes.vegetationPatch(cfg, ctx(a), X, Y, Z);
            legacyOutcome = "未抛异常，天花板=" + base(a.getBlock(X, Y + 1, Z));
        } catch (Throwable t) {
            legacyOutcome = "抛 " + t.getClass().getSimpleName();
        }
        int legacyMoss = a.getBlock(X, Y + 1, Z) == moss ? 1 : 0;

        // 修复后
        WorldGenLevel b = cleared(stone);
        b.setBlock(X, Y + 1, Z, stone);
        b.setBlock(X, Y, Z, 0);
        FeatureTypes.LEGACY_MOSS_PATCH = false;
        boolean ok = FeatureTypes.vegetationPatch(cfg, ctx(b), X, Y, Z);
        int fixedMoss = b.getBlock(X, Y + 1, Z) == moss ? 1 : 0;

        h.expect("A1 ★★★ depth 是 IntProvider：旧实现抛异常/放不上（实测 " + legacyOutcome
                + "，天花板苔藓=" + legacyMoss + "）", legacyMoss == 0);
        h.expect("A2 ★★★ 修复后天花板必须铺上 moss_block（返回 " + ok + "，实测 "
                + base(b.getBlock(X, Y + 1, Z)) + "）", ok && fixedMoss == 1);
    }

    // ── C. 地面已是目标方块 ⇒ 不得下移继续挖 ────────────────────────────
    private static void alreadyTargetBlockNoDig(FarmHarness h) {
        int stone = BlockStateHelper.getDefault("stone");
        int moss = BlockStateHelper.getDefault("moss_block");

        JsonObject cfg = syntheticFloorPatch(2);
        // 地面层已是 moss_block，下面一层是石头
        WorldGenLevel a = cleared(stone);
        a.setBlock(X, Y, Z, 0);
        a.setBlock(X, Y - 1, Z, moss);
        a.setBlock(X, Y - 2, Z, stone);

        FeatureTypes.LEGACY_MOSS_PATCH = true;
        boolean okLegacy = FeatureTypes.vegetationPatch(cfg, ctx(a), X, Y, Z);
        int legacyBelow = a.getBlock(X, Y - 2, Z);

        WorldGenLevel b = cleared(stone);
        b.setBlock(X, Y, Z, 0);
        b.setBlock(X, Y - 1, Z, moss);
        b.setBlock(X, Y - 2, Z, stone);
        FeatureTypes.LEGACY_MOSS_PATCH = false;
        boolean okFixed = FeatureTypes.vegetationPatch(cfg, ctx(b), X, Y, Z);
        int fixedBelow = b.getBlock(X, Y - 2, Z);

        h.expect("C1 ★★ 旧实现把下层石头也换成苔藓（实测 y-2 = " + base(legacyBelow)
                + "，返回 " + okLegacy + "）", legacyBelow == moss);
        h.expect("C2 ★★★ 修复后命中同方块必须原地不动（实测 y-2 = " + base(fixedBelow)
                + "，返回 " + okFixed + "）", fixedBelow == stone && okFixed);
    }

    // ── D. 普通石头地板仍然要能铺（防"修过头"）──────────────────────────
    private static void plainFloorStillWorks(FarmHarness h) {
        int stone = BlockStateHelper.getDefault("stone");
        int moss = BlockStateHelper.getDefault("moss_block");
        JsonObject cfg = syntheticFloorPatch(1);

        WorldGenLevel a = cleared(stone);
        a.setBlock(X, Y, Z, 0);
        a.setBlock(X, Y - 1, Z, stone);
        FeatureTypes.LEGACY_MOSS_PATCH = false;
        boolean ok = FeatureTypes.vegetationPatch(cfg, ctx(a), X, Y, Z);
        h.expect("D ★ 石头地板照常铺 moss_block（返回 " + ok + "，实测 "
                + base(a.getBlock(X, Y - 1, Z)) + "）",
            ok && a.getBlock(X, Y - 1, Z) == moss);
    }

    // ── 工具 ────────────────────────────────────────────────────────────
    /** 地板 patch，`xz_radius` 固定 1（保证只有原点列有效），可指定 depth。 */
    private static JsonObject syntheticFloorPatch(int depth) {
        JsonObject cfg = new JsonObject();
        cfg.addProperty("surface", "floor");
        cfg.addProperty("depth", depth);
        cfg.addProperty("extra_bottom_block_chance", 0.0);
        cfg.addProperty("extra_edge_column_chance", 1.0);
        cfg.addProperty("vertical_range", 5);
        cfg.addProperty("vegetation_chance", 0.0);
        JsonObject radius = new JsonObject();
        radius.addProperty("type", "minecraft:uniform");
        radius.addProperty("min_inclusive", 1);
        radius.addProperty("max_inclusive", 1);
        cfg.add("xz_radius", radius);
        JsonObject ground = new JsonObject();
        ground.addProperty("type", "minecraft:simple_state_provider");
        JsonObject st = new JsonObject();
        st.addProperty("Name", "minecraft:moss_block");
        ground.add("state", st);
        cfg.add("ground_state", ground);
        cfg.addProperty("replaceable", "#minecraft:moss_replaceable");
        return cfg;
    }

    private static JsonObject readConfig(String name) {
        String[] paths = {
            "json/minecraft/worldgen/configured_feature/" + name + ".json",
            "../json/minecraft/worldgen/configured_feature/" + name + ".json",
            "C:/Users/tian_/Desktop/CharunCore/json/minecraft/worldgen/configured_feature/" + name + ".json"
        };
        for (String p : paths) {
            try (FileInputStream fis = new FileInputStream(p);
                 InputStreamReader r = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
                JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
                return o.has("config") ? o.getAsJsonObject("config") : o;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static FeaturePipeline.Ctx ctx(WorldGenLevel lv) {
        return new FeaturePipeline.Ctx(lv, new XoroshiroRandomSource(4242L), 0, 0, (bx, bz) -> 0);
    }

    /** 3x3 区块全石头，并把原点 ±2 范围挖成空气（只保留我们显式放的那几块）。 */
    private static WorldGenLevel cleared(int stone) {
        WorldGenLevel lv = world(stone);
        for (int dx = -2; dx <= 2; dx++)
            for (int dy = -2; dy <= 2; dy++)
                for (int dz = -2; dz <= 2; dz++)
                    lv.setBlock(X + dx, Y + dy, Z + dz, 0);
        return lv;
    }

    private static WorldGenLevel world(int stone) {
        Map<Long, Chunk> w = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                w.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
        WorldGenLevel lv = new WorldGenLevel(0, 0, w, 1L, 63, -64, 384);
        for (int x = -16; x < 32; x++)
            for (int z = -16; z < 32; z++)
                for (int y = -64; y <= 199; y++) lv.setBlock(x, y, z, stone);
        return lv;
    }

    private static String base(int st) {
        if (st == 0) return "air";
        String n = BlockStateHelper.getName(st);
        if (n == null) return "#" + st;
        return n.startsWith("minecraft:") ? n.substring(10) : n;
    }

    private TestMossPatch() {}
}
