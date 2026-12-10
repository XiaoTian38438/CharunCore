package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 6：暴力反解真值晶洞的 (区块, idx, 语义)。
 *
 * <p>真值：种子 1234567、6×6 区块内唯一晶洞，中心 {@code (19,10,13)}、
 * Y 中心约 10、跨度 11×14×12。
 *
 * <p>placed_feature = {@code rarity_filter(24) → in_square → height_range(6..30) → biome}，
 * 因此「候选点」{@code (cx*16+dx, y, cz*16+dz)} 就是晶洞的 origin，而晶洞几何以
 * origin 为中心在 ±16 的立方体内展开，分布点再偏 {@code +4..+6}。
 *
 * <p>本探针穷举 {@code cx,cz ∈ 0..3}、{@code idx ∈ 0..127}，对三种候选语义
 * 各筛一遍，把所有「in_square 候选点落在中心 ±7 内」的组合打出来：
 * <pre>
 *   A: nextFloat() &lt; 1/24 ; 再 nextInt(16), nextInt(16)
 *   B: nextInt(24)==0     ; 再 nextInt(16), nextInt(16)
 *   C: nextFloat()&lt;1/24   ; 再 nextInt(16) x2 但顺序为 dz,dx
 * </pre>
 * 哪种语义 + 哪个 idx 能让候选点落到中心附近，就是真值的配置。
 */
public final class ProbeGeodeIndexBrute {

    static final long SEED = 1234567L;
    /** 真值「可见方块质心」（ProbeGeodeShape 实测）。 */
    static final int TRUTH_X = 19, TRUTH_Z = 13;
    /**
     * 质心 ≈ origin + (4..6)（分布点每轴采样 outer_wall_distance 各一次）。
     * 因此 origin 应落在 质心 - 6 .. 质心 - 4，即 (13..15, 7..9)。
     */
    static final int ORIGIN_X_LO = TRUTH_X - 6, ORIGIN_X_HI = TRUTH_X - 4;
    static final int ORIGIN_Z_LO = TRUTH_Z - 6, ORIGIN_Z_HI = TRUTH_Z - 4;

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();

        System.out.println("=== 暴力反解真值晶洞 (区块, idx, 语义) ===");
        System.out.println("目标候选点应在 (" + TRUTH_X + "," + TRUTH_Z + ") 的 ±7 内");
        System.out.println();

        for (int cz = 0; cz <= 3; cz++) {
            for (int cx = 0; cx <= 3; cx++) {
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, cx * 16, cz * 16);

                for (int idx = 0; idx < 128; idx++) {
                    // 语义 A
                    check("A", cx, cz, deco, idx);
                    // 语义 B
                    check("B", cx, cz, deco, idx);
                    // 语义 C（交换 dx/dz 顺序）
                    check("C", cx, cz, deco, idx);
                }
            }
        }

        System.out.flush();
        System.exit(0);
    }

    private static void check(String mode, int cx, int cz, long deco, int idx) {
        WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
        r.setFeatureSeed(deco, idx, 2);
        boolean pass;
        int dx, dz;
        switch (mode) {
            case "A" -> {
                pass = r.nextFloat() < 1.0F / 24.0F;
                dx = r.nextInt(16); dz = r.nextInt(16);
            }
            case "B" -> {
                pass = r.nextInt(24) == 0;
                dx = r.nextInt(16); dz = r.nextInt(16);
            }
            default -> {
                pass = r.nextFloat() < 1.0F / 24.0F;
                dz = r.nextInt(16); dx = r.nextInt(16);
            }
        }
        if (!pass) return;
        int bx = cx * 16 + dx, bz = cz * 16 + dz;
        // origin 应落在质心 -6 .. 质心 -4（分布点 +4..+6）
        if (bx >= ORIGIN_X_LO && bx <= ORIGIN_X_HI && bz >= ORIGIN_Z_LO && bz <= ORIGIN_Z_HI) {
            System.out.printf("★ 语义%s 区块(%d,%d) idx=%-3d origin=(%d,%d) 预测质心≈(%d,%d)%n",
                mode, cx, cz, idx, bx, bz, bx + 5, bz + 5);
        }
    }

    private ProbeGeodeIndexBrute() {}
}
