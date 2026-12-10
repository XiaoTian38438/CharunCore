package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.Map;

/**
 * #111：`glow_lichen` 205%（144 区块实测）。
 *
 * <h2>根因：`multiface_growth` 有 6 处与原版字节码不符</h2>
 * <ol>
 *   <li>方向顺序：原版构造器是 <b>UP(ceiling) → DOWN(floor) → HORIZONTAL(NORTH,EAST,SOUTH,WEST)</b>，
 *       旧实现是 DOWN → UP → N,S,W,E</li>
 *   <li>旧实现把**所有**匹配的邻居面一次性全设上；原版只设**第一个**匹配方向的那一个面</li>
 *   <li>`getStateForPlacement` 返回 null（该面已存在）时原版**立即放弃整次调用**，旧实现继续试别的方向</li>
 *   <li>搜索时**每个方向各 shuffle 一次**（`getPlaceDirections(rng, opposite)` 消耗 RNG），旧实现只 shuffle 一次</li>
 *   <li>搜索的 break 条件原版允许**穿过已存在的 glow_lichen**，旧实现只认空气/水</li>
 *   <li>扩散：原版是 `spreadAll`（`Direction.allShuffled` + 3 种 `SpreadType`），旧实现是"沿同一方向再走一格"</li>
 * </ol>
 * 另外 ★★ `isAir()` 在 1.21 里对 **AIR / CAVE_AIR / VOID_AIR** 都为 true（旧实现只认 state id 0）。
 *
 * <h2>本用例断言什么（全部构造式世界，`chance_of_spreading=0` 关掉扩散）</h2>
 * <ul>
 *   <li>只设**一个**面（多匹配邻居时也是）</li>
 *   <li>该面已存在 ⇒ 整次调用失败、状态不变</li>
 *   <li>`can_place_on_floor=false` ⇒ 只有地板邻居时不放置</li>
 *   <li>`cave_air` 算空气（能作为放置格）</li>
 *   <li>搜索可**穿过**已存在的 glow_lichen 继续往里</li>
 * </ul>
 */
public final class TestMultiface {

    private static final int Y = 60;
    private static final int X = 0, Z = 0;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#111 glow_lichen：multiface_growth 六处语义错");

        singleFace(h);
        existingFaceAborts(h);
        floorDisabled(h);
        caveAirIsAir(h);
        searchIsSingleStep(h);

        FeatureTypes.LEGACY_MULTIFACE = false;
        h.report("#111 glow_lichen multiface_growth");
    }

    // ── A. 只设一个面 ────────────────────────────────────────────────────
    private static void singleFace(FarmHarness h) {
        int stone = BlockStateHelper.getDefault("stone");

        // A1: 只留天花板（UP）可挂
        WorldGenLevel a = box(stone);
        a.setBlock(X, Y + 1, Z, stone);
        boolean ok = run(a, X, Y, Z);
        int st = a.getBlock(X, Y, Z);
        h.expect("A1 ★ 天花板匹配 ⇒ 放置成功且只有 up 面（实测 " + faces(st) + "）",
            ok && faces(st).equals("up"));

        // A2: 天花板 + 北面都匹配 ⇒ 仍然只设**一个**面（旧实现会设两个）
        WorldGenLevel b = box(stone);
        b.setBlock(X, Y + 1, Z, stone);
        b.setBlock(X, Y, Z - 1, stone);
        run(b, X, Y, Z);
        String f2 = faces(b.getBlock(X, Y, Z));
        h.expect("A2 ★★★ 两个方向都匹配时也只设一个面（实测 " + f2 + "，旧实现会给 up,north）",
            f2.equals("up") || f2.equals("north"));

        // A3: 天花板 + 四面墙全匹配 ⇒ 仍只有一个面
        WorldGenLevel c = box(stone);
        c.setBlock(X, Y + 1, Z, stone);
        c.setBlock(X, Y, Z - 1, stone);
        c.setBlock(X, Y, Z + 1, stone);
        c.setBlock(X - 1, Y, Z, stone);
        c.setBlock(X + 1, Y, Z, stone);
        run(c, X, Y, Z);
        String f3 = faces(c.getBlock(X, Y, Z));
        h.expect("A3 ★★★ 五面全匹配仍只设一个面（实测 " + f3 + "）",
            !f3.equals("(none)") && f3.indexOf(',') < 0);
    }

    // ── B. 该面已存在 ⇒ 整次调用失败 ─────────────────────────────────────
    private static void existingFaceAborts(FarmHarness h) {
        int stone = BlockStateHelper.getDefault("stone");
        int lichen = BlockStateHelper.getDefault("glow_lichen");
        int up = BlockStateHelper.withProp(lichen, "up", "true");

        WorldGenLevel a = box(stone);
        a.setBlock(X, Y + 1, Z, stone);            // UP 可挂
        a.setBlock(X, Y, Z - 1, stone);            // NORTH 也可挂
        a.setBlock(X, Y, Z, up);                   // 但 up 面**已存在**
        int before = a.getBlock(X, Y, Z);
        boolean ok = run(a, X, Y, Z);
        int after = a.getBlock(X, Y, Z);
        // ★ 方向被 shuffle 过，所以不断言"具体放弃哪个方向"，而是断言
        //   **状态一个字节都不能变**（旧实现会再加一个面）。
        h.expect("B ★★★ 已有 up 面时状态不得改变（返回 " + ok + "，实测 " + faces(after) + "）",
            after == before && !ok);
    }

    // ── C. can_place_on_floor=false ⇒ 地板不算 ───────────────────────────
    private static void floorDisabled(FarmHarness h) {
        int stone = BlockStateHelper.getDefault("stone");
        int glass = BlockStateHelper.getDefault("glass");
        WorldGenLevel a = box(stone);
        // ★ 上方与四周全换成**玻璃**（不是空气、也不是 can_be_placed_on）：
        //   否则搜索会跑到 2 格外找到石头并在那里放置，`run` 返回 true 就测不到"地板不算"。
        a.setBlock(X, Y + 1, Z, glass);
        a.setBlock(X, Y, Z - 1, glass);
        a.setBlock(X, Y, Z + 1, glass);
        a.setBlock(X - 1, Y, Z, glass);
        a.setBlock(X + 1, Y, Z, glass);
        a.setBlock(X, Y - 1, Z, stone);            // 只留**地板**是石头
        boolean ok = run(a, X, Y, Z);
        h.expect("C ★★ `can_place_on_floor=false` ⇒ 只有地板邻居时不放置（实测返回 " + ok + "）", !ok);
        h.expect("C ★ 该格仍是空气（实测 " + base(a.getBlock(X, Y, Z)) + "）",
            a.getBlock(X, Y, Z) == 0);
    }

    // ── D. cave_air 算空气 ──────────────────────────────────────────────
    private static void caveAirIsAir(FarmHarness h) {
        int stone = BlockStateHelper.getDefault("stone");
        int caveAir = BlockStateHelper.getDefault("cave_air");
        WorldGenLevel a = box(stone);
        a.setBlock(X, Y, Z, caveAir);              // 放置格是 cave_air
        a.setBlock(X, Y + 1, Z, stone);            // 天花板（box() 把 ±1 挖空了，必须补回来）
        boolean ok = run(a, X, Y, Z);
        String f = faces(a.getBlock(X, Y, Z));
        h.expect("D ★★★ `cave_air` 必须算空气（原版 `isAir()` 含 CAVE_AIR），实测 "
                + (ok ? "放置成功" : "失败") + " faces=" + f,
            ok && !f.equals("(none)") && f.indexOf(',') < 0);
    }

    // ── E. 搜索**只探 pos+d 一格**（#119 纠正 #111 的"沿方向走 search_range 格"）────
    /**
     * ★★★ `eyp.a(...)` 的搜索阶段是 `mutable.setWithOffset(pos, d)`（**2 参**，
     * `is$a.a(Ljy;Liz;)`），外层 `for (i < search_range)` 每轮都把位置重设成同一个 `pos+d`
     * ⇒ 等价于**每个方向只探一格**，`search_range` 在 1.21.11 的 `place()` 里是**死参数**。
     *
     * <p>构造：原点上方 3 格才是石头天花板，中间两格是空气、四周全玻璃。
     * 只探一格 ⇒ 探到 (0,Y+1,0) 时它的上方还是空气 ⇒ **一个都不该放**。
     * 旧实现沿方向走 20 格 ⇒ 会走到 (0,Y+2,0) 并放上去。
     */
    private static void searchIsSingleStep(FarmHarness h) {
        int stone = BlockStateHelper.getDefault("stone");
        int glass = BlockStateHelper.getDefault("glass");
        WorldGenLevel a = box(stone);
        for (int dy = 0; dy <= 2; dy++) {
            a.setBlock(X, Y + dy, Z, 0);
            a.setBlock(X, Y + dy, Z - 1, glass);
            a.setBlock(X, Y + dy, Z + 1, glass);
            a.setBlock(X - 1, Y + dy, Z, glass);
            a.setBlock(X + 1, Y + dy, Z, glass);
        }
        a.setBlock(X, Y + 3, Z, stone);      // 天花板在 3 格外
        a.setBlock(X, Y - 1, Z, glass);

        boolean ok = run(a, X, Y, Z);
        int placed = 0;
        for (int dy = 0; dy <= 3; dy++) {
            if ("glow_lichen".equals(base(a.getBlock(X, Y + dy, Z)))) placed++;
        }
        h.expect("E ★★★ 搜索只探 `pos+d` 一格（天花板在 3 格外 ⇒ 不应放置，返回 " + ok
                + "，竖井里 lichen 数=" + placed + "）", !ok && placed == 0);
    }

    // ── 工具 ────────────────────────────────────────────────────────────
    private static boolean run(WorldGenLevel lv, int x, int y, int z) {
        return FeatureTypes.multifaceGrowth(cfg(), ctx(lv), x, y, z);
    }

    /** 与 `configured_feature/glow_lichen.json` 一致的配置（`chance_of_spreading=0` 关掉扩散）。 */
    private static JsonObject cfg() {
        JsonObject cfg = new JsonObject();
        cfg.addProperty("block", "minecraft:glow_lichen");
        JsonArray on = new JsonArray();
        for (String b : new String[]{"stone", "andesite", "diorite", "granite",
                "dripstone_block", "calcite", "tuff", "deepslate"}) {
            on.add("minecraft:" + b);
        }
        cfg.add("can_be_placed_on", on);
        cfg.addProperty("can_place_on_ceiling", true);
        cfg.addProperty("can_place_on_floor", false);
        cfg.addProperty("can_place_on_wall", true);
        cfg.addProperty("chance_of_spreading", 0.0f);
        cfg.addProperty("search_range", 20);
        return cfg;
    }

    private static FeaturePipeline.Ctx ctx(WorldGenLevel lv) {
        return new FeaturePipeline.Ctx(lv, new XoroshiroRandomSource(4242L), 0, 0, (bx, bz) -> 0);
    }

    /** 全石头世界，但把原点周围 3x3x3 挖成空气（= 只保留**受控**的石头邻居）。 */
    private static WorldGenLevel box(int stone) {
        WorldGenLevel lv = world(stone);
        for (int dx = -1; dx <= 1; dx++)
            for (int dy = -1; dy <= 1; dy++)
                for (int dz = -1; dz <= 1; dz++)
                    lv.setBlock(X + dx, Y + dy, Z + dz, 0);
        return lv;
    }

    /** 3x3 区块、全石头（y -64..199），用于定点挖空。 */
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

    /** 返回该 state 上为 true 的面名（逗号分隔、按固定序）。 */
    private static String faces(int st) {
        StringBuilder sb = new StringBuilder();
        for (String f : new String[]{"up", "down", "north", "south", "west", "east"}) {
            if ("true".equals(BlockStateHelper.getProp(st, f))) {
                if (sb.length() > 0) sb.append(',');
                sb.append(f);
            }
        }
        return sb.length() == 0 ? "(none)" : sb.toString();
    }

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return st == 0 ? "air" : "?";
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private TestMultiface() {}
}
