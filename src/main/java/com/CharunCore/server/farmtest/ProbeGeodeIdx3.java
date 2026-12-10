package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 7：用「原版 FeatureSorter 排序后的 idx」重放晶洞 origin 候选。
 *
 * <p>已由 {@code tmp-truth/tools/featuresort.py} 精确复刻原版
 * {@code FeatureSorter.buildFeaturesPerStep}（混淆 {@code dxy.a}），得到
 * step 2 的有序列表：
 * <pre>
 *   [0] basalt_pillar   [1] iceberg_packed   [2] iceberg_blue
 *   [3] amethyst_geode  [4] forest_rock      [5] large_dripstone
 * </pre>
 * 即 <b>amethyst_geode 的 idx = 3</b>。
 *
 * <p>本探针把 6×6 区块、idx∈{0..7} 的 origin 候选点全部列出，
 * 并标出哪个最接近真值质心 {@code (19,10,13)}（⇒ origin 应在 (13..15, 7..9)）。
 */
public final class ProbeGeodeIdx3 {

    static final long SEED = 1234567L;
    static final int TRUTH_X = 19, TRUTH_Z = 13;

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();

        System.out.println("=== 原版 idx 候选表（FeatureSorter 排序后）===");
        int[] idxs = {0, 1, 2, 3, 4, 5};
        for (int cz = 0; cz <= 5; cz++) {
            for (int cx = 0; cx <= 5; cx++) {
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, cx * 16, cz * 16);
                StringBuilder sb = new StringBuilder();
                sb.append(String.format("区块(%d,%d) deco=%-20d", cx, cz, deco));
                for (int idx : idxs) {
                    WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                    r.setFeatureSeed(deco, idx, 2);
                    boolean pass = r.nextFloat() < 1.0F / 24.0F;
                    int dx = r.nextInt(16), dz = r.nextInt(16);
                    if (idx == 3 || pass) {
                        sb.append(String.format("  [idx=%d pass=%-5s ->(%2d,%2d)]",
                            idx, pass, cx * 16 + dx, cz * 16 + dz));
                    } else {
                        sb.append(String.format("  [idx=%d no]", idx));
                    }
                }
                System.out.println(sb);
            }
        }
        System.out.println();
        System.out.println("★ 真值质心 (" + TRUTH_X + "," + TRUTH_Z + ")，origin 应≈(13..15, 7..9)");
        System.out.println("★ 原版语义 = rarity_filter(24) 用 nextFloat()<1/24（fey 字节码确认）");
        System.out.flush();
        System.exit(0);
    }

    private ProbeGeodeIdx3() {}
}
