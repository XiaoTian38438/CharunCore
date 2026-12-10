package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.FeatureDecoration;
import com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists;

/**
 * #46 续 6：打印「我方 + 真值」两侧的装饰种子与晶洞索引，定位位置不符的根因。
 *
 * <p>已知：真值 6×6 内唯一晶洞中心 {@code (19,10,13)}；我方 3 个团在
 * {@code (11,13,81)} / {@code (11,-3,90)} / {@code (18,-6,93)} —— z 完全不对。
 * 两侧都用 {@code setDecorationSeed(seed, cx*16, cz*16)} + {@code setFeatureSeed(deco, idx, 2)}，
 * 因此差异只可能来自：① 哪些区块真的跑了晶洞；② {@code idx}；③ decoSeed 公式。
 *
 * <p>本探针逐个区块打印 decoSeed 与 idx，并「反推」哪个 (区块, idx) 会在
 * {@code in_square} 后把候选点放到真值中心附近。
 */
public final class ProbeGeodePlacement {

    static final long SEED = 1234567L;
    static final int GRID = 8;

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();

        int step = BiomeFeatureLists.GEODE_STEP;
        System.out.println("=== 晶洞装饰种子 / 索引对照（种子 " + SEED + ", step=" + step + "） ===");
        System.out.println("真值晶洞中心应为 (19,10,13)");
        System.out.println();

        for (int cz = 0; cz < GRID; cz++) {
            for (int cx = 0; cx < GRID; cx++) {
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, cx * 16, cz * 16);
                int g = FeatureDecoration.globalIndex("amethyst_geode", step);
                System.out.printf("区块(%d,%d) deco=%d  globalIdx=%d%n", cx, cz, deco, g);
            }
        }

        System.out.println();
        System.out.println("=== 反推：哪个 (区块, idx) 的 in_square 落在真值中心所在区块内？ ===");
        // placed: rarity_filter(24) -> in_square -> height_range -> biome
        // 候选点 = (cx*16 + dx, y, cz*16 + dz)，dx/dz ∈ 0..15
        for (int cz = 0; cz <= 1; cz++) {
            for (int cx = 0; cx <= 1; cx++) {
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, cx * 16, cz * 16);
                for (int idx = 0; idx < 64; idx++) {
                    WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                    r.setFeatureSeed(deco, idx, step);
                    float rf = r.nextFloat();
                    int dx = r.nextInt(16);
                    int dz = r.nextInt(16);
                    int bx = cx * 16 + dx, bz = cz * 16 + dz;
                    // 晶洞中心 = 候选点 + outer_wall_distance(4..6) 的某方向偏移；
                    // 因此候选点应落在中心 -6 .. 中心 的范围内。
                    boolean nearTruth = Math.abs(bx - 19) <= 8 && Math.abs(bz - 13) <= 8;
                    if (nearTruth) {
                        System.out.printf("  区块(%d,%d) idx=%-3d rarity=%.6f(%s) in_square=(%d,%d) abs=(%d,%d)%n",
                            cx, cz, idx, rf, (rf < 1.0f / 24.0f ? "过" : "-"), dx, dz, bx, bz);
                    }
                }
            }
        }

        System.out.flush();
        System.exit(0);
    }

    private ProbeGeodePlacement() {}
}
