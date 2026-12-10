package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.structure2.MineshaftPieces;
import com.CharunCore.server.worldgen.structure2.StructureManager2;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * #48：废弃矿井支撑柱「原木柱数量偏多（我方 189%，柱数 1.78x）」。
 *
 * <h2>根因（逐条对 `javap -c` 定案，原版 {@code fhs$a.c} = {@code fillPillarDownOrChainUp}）</h2>
 * <ol>
 *   <li><b>填充区间右端该是开区间</b>：原版 `fillColumn`（静态 `a(dxn,eoh,is$a,II)`）的字节码是
 *       {@code if_icmpge} ⇒ {@code for (k = min; k < max; k++)}。向下分支传
 *       `(y0-d+1, y0)`，所以**不含 y0**（y0 是走廊地板木板）。旧实现填 `[y0-d+1, y0]`
 *       ⇒ 每根柱把一块**木板换成原木**。</li>
 *   <li><b>向下继续条件只认空气</b>：原版 `bl3 = isAir(state) && !state.is(Blocks.LAVA)`
 *       —— `dzs.K` 经 mapping 核实就是 **LAVA**，而空气块永远不是岩浆 ⇒ 等价于 `isAir()`。
 *       旧实现用 `isReplaceable`（含 water/lava/花草）⇒ **穿过水层**继续找地基，
 *       凭空多出整根原木柱。</li>
 *   <li><b>地基判据是 `isFaceSturdy(UP)`**：原版 `state.isFaceSturdy(level,pos,Direction.UP)`
 *       （`eog$a.c(Ldvt;Lis;Liz;)Z`）。旧实现是"非可替换即可" ⇒ 蛛网/铁轨/栏栅/铁链/树叶/
 *       玻璃顶面都不坚固，原版在那里**不立柱**，我们照样立。</li>
 *   <li><b>缺整条向上分支</b>：原版循环里 `up` 与 `down` 同轮推进，向上探到天花板就
 *       在 `y0+1` 放**栏栅**、`[y0+2, y0+d)` 填**铁链**（`dzs.fE` 经 mapping 核实 = IRON_CHAIN）。
 *       项目 `chain()` 访问器写了却**从未被调用** —— 这条分支完全没实现，也正是
 *       `oak_fence` 只有 77.6% 的来源之一。</li>
 * </ol>
 *
 * <h2>真值表</h2>
 * `block/vanilla_sturdy.txt`（29671 个 state，`BlockSturdyDump` 从原版 jar 导出）：
 * {@code S <stateId> <isFaceSturdy(UP)> <canSupportCenter(DOWN)> <instanceof FallingBlock>}。
 * ★ 同一方块不同方向可以完全不同（`oak_fence`：UP=false / DOWN=true；
 * `oak_slab` 底=UP false、顶=UP true），**禁止按方块名猜**。
 *
 * <h2>断言策略</h2>
 * 全部用**构造式世界**（3x3 窗口预填石头再定点挖空），对单个柱子直接判定；
 * 每个场景都同时跑**新实现**与**旧实现**（`-Dcharun.legacyMinePillar` 等价开关），
 * 断言"两者结果不同" —— 这就是判别力证据（A6：反向对照必须真的会 FAIL）。
 * 末尾再加一段**区域级 A/B**：同一片区块分别用新旧逻辑生成，比较原木/木板/栏栅/铁链总量。
 */
public final class TestMineshaftPillar {

    private static final int Y0 = 60;
    private static final int X = 0, Z = 0;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#48 矿井支撑柱：向下原木 / 向上栏栅+铁链");

        semantics(h);
        regionAb(h);

        MineshaftPieces.setLegacyPillar(false);
        h.report("#48 矿井支撑柱");
    }

    // ── 1. 语义级（构造式世界，逐场景 A/B） ───────────────────────────────
    private static void semantics(FarmHarness h) {
        final int stone = BlockStateHelper.getDefault("stone");
        final int planks = BlockStateHelper.getDefault("oak_planks");
        final int wood = BlockStateHelper.getDefault("oak_log");
        final int fence = BlockStateHelper.getDefault("oak_fence");
        final int chain = BlockStateHelper.getDefault("iron_chain");
        final int water = BlockStateHelper.getDefault("water");
        final int cobweb = BlockStateHelper.getDefault("cobweb");
        final int sand = BlockStateHelper.getDefault("sand");

        // A. 地基紧贴脚下（d=1）⇒ 区间 [y0, y0) 为空 ⇒ **一格都不写**，y0 仍是木板
        WorldGenLevel a = world(stone);
        a.setBlock(X, Y0, Z, planks);
        run(a, false, wood, fence, chain);
        h.expect("A 地基紧贴脚下：y0 仍是木板（原版区间 [y0,y0) 为空）", a.getBlock(X, Y0, Z) == planks);
        h.expect("A 地基紧贴脚下：没有写出任何原木", count(a, wood) == 0);
        int aLegacy = woodCount(stone, planks, wood, fence, chain, (lv) -> { });
        h.expect("A ★判别力：旧实现会在 y0 写原木（实测 " + aLegacy + " 个）", aLegacy == 1);

        // B. y0-1 空、y0-2 石头 ⇒ 只填 y0-1 一格；y0 仍是木板
        WorldGenLevel b = world(stone);
        b.setBlock(X, Y0, Z, planks);
        b.setBlock(X, Y0 - 1, Z, 0);
        // ★ 必须把走廊内部（y0+1 以上）清成空气：原版 `up` 与 `down` **同一轮同时推进**，
        //   若 y0+1 直接是石头，向上分支会在 d=1 先命中并 return，向下分支根本没机会走到 d=2。
        for (int y = Y0 + 1; y <= Y0 + 10; y++) b.setBlock(X, y, Z, 0);
        run(b, false, wood, fence, chain);
        h.expect("B 向下 1 格：y0-1 是原木", b.getBlock(X, Y0 - 1, Z) == wood);
        h.expect("B 向下 1 格：y0 仍是木板（旧实现会被原木覆盖）", b.getBlock(X, Y0, Z) == planks);
        h.expect("B 向下 1 格：恰好 1 根原木（实测 " + count(b, wood) + "）", count(b, wood) == 1);
        int bLegacy = woodCount(stone, planks, wood, fence, chain, (lv) -> {
            lv.setBlock(X, Y0 - 1, Z, 0);
            for (int y = Y0 + 1; y <= Y0 + 10; y++) lv.setBlock(X, y, Z, 0);
        });
        h.expect("B ★判别力：旧实现写 2 根原木（实测 " + bLegacy + "）", bLegacy == 2);

        // C. y0-1 空、y0-2 水、y0-3 石头 ⇒ 原版遇水即停，**不立柱**（走向上分支）
        WorldGenLevel c = world(stone);
        c.setBlock(X, Y0, Z, planks);
        c.setBlock(X, Y0 - 1, Z, 0);
        c.setBlock(X, Y0 - 2, Z, water);
        for (int y = Y0 + 1; y <= Y0 + 9; y++) c.setBlock(X, y, Z, 0);
        run(c, false, wood, fence, chain);
        h.expect("C 遇水即停：没有原木柱（实测 " + count(c, wood) + "）", count(c, wood) == 0);
        h.expect("C 遇水即停：y0 仍是木板", c.getBlock(X, Y0, Z) == planks);
        int cLegacy = woodCount(stone, planks, wood, fence, chain, (lv) -> {
            lv.setBlock(X, Y0 - 1, Z, 0);
            lv.setBlock(X, Y0 - 2, Z, water);
            for (int y = Y0 + 1; y <= Y0 + 9; y++) lv.setBlock(X, y, Z, 0);
        });
        h.expect("C ★判别力：旧实现穿过水层写出 3 根原木（实测 " + cLegacy + "）", cLegacy == 3);

        // D. y0-1 空、y0-2 蛛网、y0-3 石头 ⇒ 蛛网顶面不坚固，**不立柱**
        WorldGenLevel d = world(stone);
        d.setBlock(X, Y0, Z, planks);
        d.setBlock(X, Y0 - 1, Z, 0);
        d.setBlock(X, Y0 - 2, Z, cobweb);
        for (int y = Y0 + 1; y <= Y0 + 9; y++) d.setBlock(X, y, Z, 0);
        run(d, false, wood, fence, chain);
        h.expect("D 蛛网不是地基：没有原木柱（实测 " + count(d, wood) + "）", count(d, wood) == 0);
        int dLegacy = woodCount(stone, planks, wood, fence, chain, (lv) -> {
            lv.setBlock(X, Y0 - 1, Z, 0);
            lv.setBlock(X, Y0 - 2, Z, cobweb);
            for (int y = Y0 + 1; y <= Y0 + 9; y++) lv.setBlock(X, y, Z, 0);
        });
        h.expect("D ★判别力：旧实现把蛛网当「非可替换」直接立柱，写出 2 根原木（实测 " + dLegacy + "）",
            dLegacy == 2);

        // E. 向下 20+ 格全空、上方 5 格处有天花板 ⇒ 向上分支：y0+1 栏栅、[y0+2, y0+5) 铁链
        WorldGenLevel e = world(stone);
        e.setBlock(X, Y0, Z, planks);
        for (int y = Y0 - 30; y < Y0; y++) e.setBlock(X, y, Z, 0);
        for (int y = Y0 + 1; y <= Y0 + 4; y++) e.setBlock(X, y, Z, 0);
        run(e, false, wood, fence, chain);
        h.expect("E 向上分支：y0+1 是栏栅（实测 " + name(e.getBlock(X, Y0 + 1, Z)) + "）",
            e.getBlock(X, Y0 + 1, Z) == fence);
        h.expect("E 向上分支：y0+2..y0+4 是 3 段铁链（实测 " + count(e, chain) + "）",
            count(e, chain) == 3);
        h.expect("E 向上分支：y0+5 的天花板不被改写", e.getBlock(X, Y0 + 5, Z) == stone);
        h.expect("E 向上分支：y0 仍是木板、没有原木（实测 " + count(e, wood) + "）",
            e.getBlock(X, Y0, Z) == planks && count(e, wood) == 0);
        int eLegacy = fenceCount(stone, planks, wood, fence, chain, (lv) -> {
            for (int y = Y0 - 30; y < Y0; y++) lv.setBlock(X, y, Z, 0);
            for (int y = Y0 + 1; y <= Y0 + 4; y++) lv.setBlock(X, y, Z, 0);
        });
        h.expect("E ★判别力：旧实现没有向上分支，栏栅 0 个（实测 " + eLegacy + "）", eLegacy == 0);

        // F. 向下 21 格才有地基 ⇒ 循环在 d=21 才命中，填 [y0-20, y0) 共 20 根
        WorldGenLevel f = world(stone);
        f.setBlock(X, Y0, Z, planks);
        for (int y = Y0 - 20; y < Y0; y++) f.setBlock(X, y, Z, 0);
        for (int y = Y0 + 1; y <= Y0 + 20; y++) f.setBlock(X, y, Z, 0);   // 同上：向上分支不得抢先
        run(f, false, wood, fence, chain);
        h.expect("F 21 格命中：原木恰好 20 根（实测 " + count(f, wood) + "）", count(f, wood) == 20);
        h.expect("F 21 格命中：y0 仍是木板", f.getBlock(X, Y0, Z) == planks);

        // G. 天花板是 FallingBlock（沙）⇒ 不得挂栏栅/铁链
        WorldGenLevel g = world(stone);
        g.setBlock(X, Y0, Z, planks);
        for (int y = Y0 - 30; y < Y0; y++) g.setBlock(X, y, Z, 0);
        for (int y = Y0 + 1; y <= Y0 + 4; y++) g.setBlock(X, y, Z, 0);
        g.setBlock(X, Y0 + 5, Z, sand);
        run(g, false, wood, fence, chain);
        h.expect("G 落沙不能当天花板锚点：没有栏栅（实测 " + count(g, fence) + "）", count(g, fence) == 0);
        h.expect("G 落沙不能当天花板锚点：没有铁链（实测 " + count(g, chain) + "）", count(g, chain) == 0);

        // H. 天花板是铁链（canSupportCenter(DOWN)=true 但 isFaceSturdy(UP)=false）
        //    ⇒ 这正是「必须逐 state 查表、不能按名字猜」的证据
        h.expect("H 真值表：iron_chain 顶面不坚固、底面可挂",
            !BlockStateHelper.faceSturdyUp(chain) && BlockStateHelper.canSupportCenterDown(chain));
        h.expect("H 真值表：oak_fence 顶面不坚固、底面可挂",
            !BlockStateHelper.faceSturdyUp(fence) && BlockStateHelper.canSupportCenterDown(fence));
        h.expect("H 真值表：stone 两面都坚固",
            BlockStateHelper.faceSturdyUp(stone) && BlockStateHelper.canSupportCenterDown(stone));
        h.expect("H 真值表：cobweb/water/air 两面都不坚固",
            !BlockStateHelper.faceSturdyUp(cobweb) && !BlockStateHelper.faceSturdyUp(water)
                && !BlockStateHelper.faceSturdyUp(0));
        h.expect("H 真值表：sand 是 FallingBlock", BlockStateHelper.isFallingBlock(sand));
        h.expect("H 真值表：stone 不是 FallingBlock", !BlockStateHelper.isFallingBlock(stone));
    }

    // ── 2. 区域级 A/B：同一片区块，新旧支撑柱逻辑各生成一遍 ───────────────
    private static void regionAb(FarmHarness h) {
        FarmHarness.section("#48-B 区域级 A/B（10x10 区块，种子 1234567）");
        // ★ neu 走**生产默认路径**（不显式置位），这样一旦有人把 LEGACY_PILLAR 的默认值
        //   改成 true（= 实现被改回旧行为），neu 会与 old 相同、下面的「新 < 旧」直接 FAIL。
        Map<String, Integer> neu = scan(null);
        Map<String, Integer> old = scan(Boolean.TRUE);
        MineshaftPieces.setLegacyPillar(false);
        h.note("新实现 = " + neu);
        h.note("旧实现 = " + old);

        int logN = neu.getOrDefault("oak_log", 0), logO = old.getOrDefault("oak_log", 0);
        int plN = neu.getOrDefault("oak_planks", 0), plO = old.getOrDefault("oak_planks", 0);
        int fenN = neu.getOrDefault("oak_fence", 0), fenO = old.getOrDefault("oak_fence", 0);
        int chN = neu.getOrDefault("iron_chain", 0);

        double rN = plN == 0 ? 0 : logN / (double) plN;
        double rO = plO == 0 ? 0 : logO / (double) plO;
        h.note(String.format("原木/木板 比值：新 %.4f vs 旧 %.4f", rN, rO));

        h.expect("★ 新实现的原木/木板比值显著低于旧实现（" + String.format("%.4f < %.4f", rN, rO) + "）",
            rN < rO);
        h.expect("★ 原木总量下降（新 " + logN + " vs 旧 " + logO + "）", logN < logO);
        h.expect("★ 向上分支真的产生了铁链（新 " + chN + " 个）", chN > 0);
        h.expect("★ 栏栅总量不低于旧实现（新 " + fenN + " vs 旧 " + fenO + "）", fenN >= fenO);
        h.expect("矿井仍成规模（木板 > 200，实测 " + plN + "）", plN > 200);
    }

    // ── 工具 ─────────────────────────────────────────────────────────────
    /** 3x3 真实窗口，整体预填 stone。 */
    private static WorldGenLevel world(int stone) {
        Map<Long, Chunk> w = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                w.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
        WorldGenLevel lv = new WorldGenLevel(0, 0, w, 1L, 63, -64, 384);
        for (int x = -16; x < 32; x++)
            for (int z = -16; z < 32; z++)
                for (int y = -64; y <= 200; y++) lv.setBlock(x, y, z, stone);
        return lv;
    }

    /** ★ 只走**显式参数**，不碰全局开关 —— 否则会掩盖「生产默认路径被改回旧行为」。 */
    private static void run(WorldGenLevel lv, boolean legacy, int wood, int fence, int chain) {
        MineshaftPieces.fillPillarDownOrChainUp(lv, X, Y0, Z, wood, fence, chain, legacy);
    }

    /** 同 A/B/C/D/E 的构造，跑**旧实现**，返回原木数（判别力证据）。 */
    private static int woodCount(int stone, int planks, int wood, int fence, int chain,
                                 java.util.function.Consumer<WorldGenLevel> setup) {
        WorldGenLevel lv = world(stone);
        lv.setBlock(X, Y0, Z, planks);
        setup.accept(lv);
        MineshaftPieces.fillPillarDownOrChainUp(lv, X, Y0, Z, wood, fence, chain, true);
        return count(lv, wood);
    }

    private static int fenceCount(int stone, int planks, int wood, int fence, int chain,
                                  java.util.function.Consumer<WorldGenLevel> setup) {
        WorldGenLevel lv = world(stone);
        lv.setBlock(X, Y0, Z, planks);
        setup.accept(lv);
        MineshaftPieces.fillPillarDownOrChainUp(lv, X, Y0, Z, wood, fence, chain, true);
        return count(lv, fence);
    }

    private static int count(WorldGenLevel lv, int state) {
        int n = 0;
        for (int x = -16; x < 32; x++)
            for (int z = -16; z < 32; z++)
                for (int y = -64; y <= 200; y++) if (lv.getBlock(x, y, z) == state) n++;
        return n;
    }

    private static String name(int state) {
        String n = BlockStateHelper.getName(state);
        return n == null ? String.valueOf(state) : n;
    }

    /** 生成 10x10 区块（含锚点 (6,9) 的矿井），统计矿井方块；legacy=true 走旧支撑柱逻辑。 */
    private static Map<String, Integer> scan(Boolean legacy) {
        final int log = BlockStateHelper.getDefault("oak_log");
        final int planks = BlockStateHelper.getDefault("oak_planks");
        final int fence = BlockStateHelper.getDefault("oak_fence");
        final int chain = BlockStateHelper.getDefault("iron_chain");
        final int cobweb = BlockStateHelper.getDefault("cobweb");

        if (legacy != null) MineshaftPieces.setLegacyPillar(legacy);
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        StructureManager2 mgr = StructureManager2.getInstance();
        mgr.clear();

        Map<Long, Chunk> chunks = new HashMap<>();
        for (int cx = 0; cx < 10; cx++)
            for (int cz = 0; cz < 10; cz++)
                chunks.put(WorldGenLevel.key(cx, cz), gen.generate(cx, cz));

        Map<String, Integer> cnt = new TreeMap<>();
        for (Chunk c : chunks.values())
            for (int rx = 0; rx < 16; rx++)
                for (int rz = 0; rz < 16; rz++)
                    for (int y = -64; y <= 319; y++) {
                        int st = c.getBlock(rx, y, rz);
                        if (st == log) cnt.merge("oak_log", 1, Integer::sum);
                        else if (st == planks) cnt.merge("oak_planks", 1, Integer::sum);
                        else if (st == fence) cnt.merge("oak_fence", 1, Integer::sum);
                        else if (st == chain) cnt.merge("iron_chain", 1, Integer::sum);
                        else if (st == cobweb) cnt.merge("cobweb", 1, Integer::sum);
                    }
        return cnt;
    }

    private TestMineshaftPillar() {}
}
