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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * #117：`fallen_tree` 从未实现（旧代码把它丢给 `TreeFeatureVanilla` ⇒ 读 `trunk_placer` 得 null 抛 NPE）。
 *
 * <h2>字节码依据（`javap -p -c exw` = `FallenTreeFeature`）</h2>
 * <pre>
 * place() → placeFallenTree(...); return true;          // ★ 恒 true（iconst_1）
 * placeFallenTree: placeStump → dir=Plane.HORIZONTAL.getRandomDirection(rng)   // N,E,S,W
 *                  len = log_length.sample(rng) - 2
 *                  start = pos.relative(dir, 2 + rng.nextInt(2))
 *                  setGroundHeightForFallenLogStartPos → canPlaceEntireFallenLog → placeFallenLog
 * </pre>
 *
 * <h2>断言（平坦草地构造，真实 `fallen_birch_tree.json`）</h2>
 * <ul>
 *   <li>A1 返回 true（原版 `place()` 恒 true）</li>
 *   <li>A2 原点留下一根**竖直**（axis=y）`birch_log` 树桩</li>
 *   <li>A3 倒木段数 = `log_length - 2` ∈ [3,6]</li>
 *   <li>A4 倒木**同一 y、同一轴向（x 或 z）、连续成一条线**</li>
 *   <li>A5 红测：`LEGACY_FALLEN_TREE=true` ⇒ 旧路径 NPE/不落块（探针承接，不打断整轮）</li>
 * </ul>
 */
public final class TestFallenTree {

    private static final int Y = 60;          // 草地顶面 y，原点 = Y+1
    private static final int X = 0, Z = 0;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#117 fallen_tree：类型未实现（NPE 被吞）");

        JsonObject cfg = readConfig("fallen_birch_tree");
        h.expect("A0 ★ 能读到 fallen_birch_tree.json（实测 " + (cfg != null) + "）", cfg != null);
        if (cfg == null) return;

        String log = "birch_log";

        // ── 红测：旧路径（走树管线）──
        WorldGenLevel bad = flat();
        FeatureTypes.LEGACY_FALLEN_TREE = true;
        String legacyOutcome;
        try {
            FeatureTypes.fallenTree(cfg, ctx(bad), X, Y + 1, Z);
            legacyOutcome = "未抛异常";
        } catch (Throwable t) {
            legacyOutcome = "抛 " + t.getClass().getSimpleName();
        }
        int legacyLogs = collect(bad, log).size();

        // ── 修复后 ──
        WorldGenLevel lv = flat();
        FeatureTypes.LEGACY_FALLEN_TREE = false;
        boolean ok = FeatureTypes.fallenTree(cfg, ctx(lv), X, Y + 1, Z);
        List<int[]> logs = collect(lv, log);

        h.expect("A5 ★★★ 旧实现走树管线直接失败（" + legacyOutcome + "，落块 " + legacyLogs + "）",
            legacyLogs == 0);
        h.expect("A1 ★★ 修复后返回 true（原版 `place()` 恒 true，实测 " + ok + "）", ok);

        String stumpAxisY = axisAt(lv, X, Y + 1, Z);
        h.expect("A2 ★★ 原点树桩 = birch_log 且 axis=y（实测 " + stumpAxisY + "）", "y".equals(stumpAxisY));

        int fallen = logs.size() - 1;
        h.expect("A3 ★★ 倒木段数 = log_length-2 ∈ [3,6]（实测 " + fallen + "）", fallen >= 3 && fallen <= 6);

        // A4：除树桩外，其余必须同一 y、同一轴向、连续
        String axis = null;
        int commonY = Integer.MIN_VALUE;
        boolean uniform = true;
        for (int[] p : logs) {
            if (p[0] == X && p[1] == Y + 1 && p[2] == Z) continue;   // 树桩
            if (commonY == Integer.MIN_VALUE) commonY = p[1];
            if (p[1] != commonY) uniform = false;
            String a = axisAt(lv, p[0], p[1], p[2]);
            if (axis == null) axis = a;
            else if (!a.equals(axis)) uniform = false;
        }
        boolean horizontal = "x".equals(axis) || "z".equals(axis);
        // 连续性：沿轴向步长恒为 1 且共线
        boolean contiguous = horizontal && commonY != Integer.MIN_VALUE;
        if (contiguous) {
            List<int[]> seg = new ArrayList<>();
            for (int[] p : logs) {
                if (p[0] == X && p[1] == Y + 1 && p[2] == Z) continue;
                seg.add(p);
            }
            if ("x".equals(axis)) {
                int z0 = seg.get(0)[2];
                seg.sort((a, b) -> Integer.compare(a[0], b[0]));
                for (int i = 0; i < seg.size(); i++) {
                    if (seg.get(i)[2] != z0) { contiguous = false; break; }
                    if (i > 0 && seg.get(i)[0] != seg.get(i - 1)[0] + 1) { contiguous = false; break; }
                }
            } else {
                int x0 = seg.get(0)[0];
                seg.sort((a, b) -> Integer.compare(a[2], b[2]));
                for (int i = 0; i < seg.size(); i++) {
                    if (seg.get(i)[0] != x0) { contiguous = false; break; }
                    if (i > 0 && seg.get(i)[2] != seg.get(i - 1)[2] + 1) { contiguous = false; break; }
                }
            }
        }
        h.expect("A4 ★★★ 倒木同一 y、同一水平轴向、连续成线（y=" + commonY + " axis=" + axis
                + " uniform=" + uniform + " contiguous=" + contiguous + "）",
            uniform && horizontal && contiguous);

        FeatureTypes.LEGACY_FALLEN_TREE = false;
        h.report("#117 fallen_tree");
    }

    // ── 工具 ────────────────────────────────────────────────────────────
    /** ★ 必须按**方块名**收集：倒木的 `axis` 是 x/z，与 `getDefault("birch_log")`(axis=y) 的
     *  stateId **不同** —— 按 stateId 比只会数到树桩（第一版就踩了这个坑）。 */
    private static List<int[]> collect(WorldGenLevel lv, String blockName) {
        List<int[]> out = new ArrayList<>();
        for (int x = -16; x < 32; x++)
            for (int z = -16; z < 32; z++)
                for (int y = -64; y <= 199; y++) {
                    int st = lv.getBlock(x, y, z);
                    if (st == 0) continue;
                    String n = BlockStateHelper.getName(st);
                    // ★ `blocks.json` 里的 name **不带** `minecraft:` 前缀（`getName` 原样返回）
                    if (n != null && n.startsWith("minecraft:")) n = n.substring(10);
                    if (n != null && n.equals(blockName)) out.add(new int[]{x, y, z});
                }
        return out;
    }

    private static String axisAt(WorldGenLevel lv, int x, int y, int z) {
        String a = BlockStateHelper.getProp(lv.getBlock(x, y, z), "axis");
        return a == null ? "(无)" : a;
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

    /** 平坦草地：y<=Y 是 grass_block（下面是 dirt/stone），y>Y 是空气。 */
    private static WorldGenLevel flat() {
        int grass = BlockStateHelper.getDefault("grass_block");
        int dirt = BlockStateHelper.getDefault("dirt");
        int stone = BlockStateHelper.getDefault("stone");
        Map<Long, Chunk> w = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                w.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
        WorldGenLevel lv = new WorldGenLevel(0, 0, w, 1L, 63, -64, 384);
        for (int x = -16; x < 32; x++) {
            for (int z = -16; z < 32; z++) {
                for (int y = -64; y <= 199; y++) {
                    int st = y == Y ? grass : (y < Y && y > Y - 4 ? dirt : (y <= Y - 4 ? stone : 0));
                    lv.setBlock(x, y, z, st);
                }
            }
        }
        return lv;
    }

    private TestFallenTree() {}
}
