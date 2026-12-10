package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 5 反解：真值晶洞用的 `setFeatureSeed` 索引到底是几？
 *
 * <p>已知（`ProbeGeodeShape`）：真值 6×6 内唯一的晶洞中心 `(19,10,13)`，
 * 即区块 `(1,0)` 块内 `(3,13)`。晶洞的 placed_feature 是
 * <pre>rarity_filter(24) → in_square → height_range(above_bottom 6 .. absolute 30) → biome</pre>
 * 全部 RNG 都由 `RandomSource` 在 `setFeatureSeed(decoSeed, idx, 2)` 之后驱动，
 * 且 `setFeatureSeed` 会**重置种子** → 流只取决于 `(decoSeed, idx, step)`。
 *
 * <p>本探针枚举 `idx = 0..15`，打印每个 idx 下：
 * <pre>rarity 通过?  in_square 的 (dx,dz)  height_range 采样 y</pre>
 * 哪个 idx 给出 `dx=3, dz=13` 就说明真值用的是那个 idx
 * （也顺带验证 `decoSeed` 算法本身对不对）。
 */
public final class ProbeGeodeIndex {

    static final long SEED = 1234567L;
    static final int TARGET_CHUNK_X = 1, TARGET_CHUNK_Z = 0;
    static final int TARGET_DX = 3, TARGET_DZ = 13;

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();

        System.out.println("=== 反解真值晶洞的 setFeatureSeed 索引 ===");
        System.out.println("真值唯一晶洞中心 (19,10,13)，跨度 11x14x12 —— 可能来自邻近 4 个区块");
        System.out.println();

        // in_square 给出块内 (0..15)，随后中心被 outer_wall_distance(4..6) 偏移，
        // 因此产生该晶洞的区块是中心所在区块及其 -1 邻居。
        int[][] cand = {{1, 0}, {1, 1}, {0, 0}, {0, 1}};
        for (int[] ch : cand) {
            WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
            long decoSeed = w.setDecorationSeed(SEED, ch[0] * 16, ch[1] * 16);
            System.out.println("── 区块 (" + ch[0] + "," + ch[1] + ")  decoSeed=" + decoSeed + " ──");
            System.out.printf("%-5s %-9s %-8s %-8s %-8s %s%n", "idx", "rarity", "dx", "dz", "y", "备注");
            for (int idx = 0; idx < 40; idx++) {
                WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                r.setFeatureSeed(decoSeed, idx, 2);
                // 语义 A：nextFloat() < 1/24（当前实现）
                boolean rarityA = r.nextFloat() < 1.0F / 24.0F;
                int dxA = r.nextInt(16);
                int dzA = r.nextInt(16);
                // 语义 B：nextInt(24) == 0（旧实现）
                WorldgenRandom r2 = new WorldgenRandom(new XoroshiroRandomSource(0L));
                r2.setFeatureSeed(decoSeed, idx, 2);
                boolean rarityB = r2.nextInt(24) == 0;
                int dxB = r2.nextInt(16);
                int dzB = r2.nextInt(16);
                int bxB = ch[0] * 16 + dxB, bzB = ch[1] * 16 + dzB;
                // 真值中心 (19,10,13)，in_square 后应 ≈ (3,13) in chunk(1,0)
                boolean hitB = bxB == 19 && bzB == 13;
                if (hitB && rarityB) {
                    System.out.printf("  ★★ idx=%d  语义B nextInt(24)==0 通过，in_square=(%d,%d) abs=(%d,%d) —— 与真值完全一致%n",
                        idx, dxB, dzB, bxB, bzB);
                }
                if (Math.abs(bxB - 19) <= 3 && Math.abs(bzB - 13) <= 3) {
                    System.out.printf("  ~ idx=%d  语义B dx=%d dz=%d abs=(%d,%d) rarityB=%s%n",
                        idx, dxB, dzB, bxB, bzB, rarityB);
                }
            }
            System.out.println();
        }
        System.out.flush();
        System.exit(0);
    }

    private ProbeGeodeIndex() {}
}
