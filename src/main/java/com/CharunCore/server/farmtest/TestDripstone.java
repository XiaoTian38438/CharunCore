package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.feature.DripstoneGenerator;

/**
 * #114：`pointed_dripstone` 真值 **0** / 我方 **84**（324 区块）。
 *
 * <h2>根因</h2>
 * `DripstoneGenerator` 是**手写近似**（3 次/区块、y -30..19），在
 * `DensityRouterChunkGenerator.placeFeatures` 里**无条件**对每个主世界区块调用。
 * 而原版滴水石只出现在 `dripstone_caves` 群系 —— 它的 placed 列表是
 * `large_dripstone`(step 2) + `dripstone_cluster`/`pointed_dripstone`(step 7)，
 * 两者都挂 `biome` 修饰器。
 *
 * <p>修法：给 `generate(...)` 加一个 `biomeAt(x,y,z)` 群系门，只在
 * `dripstone_caves` 里放。★ `lx`/`lz`/`y` 三次 RNG 抽取都在门判定**之前**，
 * 所以这道门只改"放不放"，不动随机流。
 *
 * <p>本用例：同一份全空腔世界，分别用 `taiga` 与 `dripstone_caves` 当群系跑一次，
 * 断言前者一个滴水石方块都不产生、后者产生。
 */
public final class TestDripstone {

    private static final int AIR_LO = -30;
    private static final int AIR_HI = 19;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#114 滴水石：只在 dripstone_caves 群系");

        int taiga = RegistryHelper.biomeNameToId("taiga");
        int dripCaves = RegistryHelper.biomeNameToId("dripstone_caves");
        h.expect("A ★ 两个群系 id 都能解析（taiga=" + taiga + " dripstone_caves=" + dripCaves + "）",
            taiga > 0 && dripCaves > 0 && taiga != dripCaves);

        Chunk c1 = cave();
        new DripstoneGenerator().generate(c1, 0, 0, new XoroshiroRandomSource(1234567L),
            (bx, by, bz) -> taiga);
        int nonCave = count(c1);
        h.expect("B ★★★ 非滴水石群系里一个滴水石方块都不能有（实测 " + nonCave + "）", nonCave == 0);

        Chunk c2 = cave();
        new DripstoneGenerator().generate(c2, 0, 0, new XoroshiroRandomSource(1234567L),
            (bx, by, bz) -> dripCaves);
        int inCave = count(c2);
        h.expect("C ★★ 滴水石群系里必须产生滴水石（实测 " + inCave + " 块）", inCave > 0);
        h.expect("D ★ `biomeAt == null` 时保持旧行为（不门控），用于兼容旧调用",
            count(legacy()) > 0);

        h.report("#114 滴水石群系门");
    }

    private static Chunk legacy() {
        Chunk c = cave();
        new DripstoneGenerator().generate(c, 0, 0, new XoroshiroRandomSource(1234567L));
        return c;
    }

    /** 全空腔：y ∈ [-30,19] 空气，上下都是石头 ⇒ 任何一次尝试都能找到天花板与地板。 */
    private static Chunk cave() {
        Chunk c = new Chunk(0, 0);
        int stone = BlockStateHelper.getDefault("stone");
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = -64; y <= 200; y++) {
                    c.setBlock(x, y, z, y >= AIR_LO && y <= AIR_HI ? 0 : stone);
                }
            }
        }
        return c;
    }

    private static int count(Chunk c) {
        int n = 0;
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = -64; y <= 200; y++) {
                    String nm = BlockStateHelper.getName(c.getBlock(x, y, z));
                    if (nm == null) continue;
                    if (nm.startsWith("pointed_dripstone") || nm.startsWith("dripstone_block")) n++;
                }
            }
        }
        return n;
    }

    private TestDripstone() {}
}
