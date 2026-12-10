package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 6：#46 晶洞 RNG 流对齐探针。
 *
 * <p>{@code ProbeGeodeShape} 给出真值唯一晶洞中心 {@code (19,10,13)}，即区块 (1,0)
 * 块内 {@code (3,13)}；而 placed_feature 是
 * <pre>rarity_filter(24) → in_square → height_range(above_bottom 6 .. absolute 30) → biome</pre>
 * 全部 RNG 由 {@code setFeatureSeed(decoSeed, idx, 2)} 之后驱动。
 *
 * <p>本探针 <b>逐步打印 RNG 消耗序列</b>（rarity 的 nextFloat、in_square 的两个 nextInt(16)），
 * 逐个 idx 比对「哪个 idx 产出 (3,13)」。与 {@code ProbeGeodeIndex} 的区别是：
 * 这里不预设任何 rarity 语义，纯粹把流打出来供人工核对，
 * 避免探针自己写错语义而误导结论。
 *
 * <p>判定优先级顺带自检：如果「语义 A（nextFloat&lt;1/24）+ dx=3,dz=13」同时成立，
 * 说明当前实现方向正确、只是 idx 对不上（需修 idx）。
 */
public final class ProbeGeodeRng {

    static final long SEED = 1234567L;

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();

        System.out.println("=== 晶洞 RNG 流逐步对照（种子 " + SEED + "） ===");
        System.out.println("placed: rarity_filter(24) -> in_square -> height_range(above_bottom 6 .. absolute 30)");
        System.out.println();

        // 真值中心来自这 4 个候选区块之一
        int[][] cand = {{1, 0}, {0, 0}, {1, 1}, {0, 1}};
        int absCx = 19, absCz = 13;   // 真值晶洞中心（水平）

        for (int[] ch : cand) {
            // 原版 setDecorationSeed(seed, chunkX*16, chunkZ*16)；注意 in_square 是在
            // chunkOrigin 基础上加 (0..15)，所以块内 dx 应为 absC - chunkX*16。
            WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
            long decoSeed = w.setDecorationSeed(SEED, ch[0] * 16, ch[1] * 16);
            int wantDx = absCx - ch[0] * 16;
            int wantDz = absCz - ch[1] * 16;
            System.out.println("── 区块 (" + ch[0] + "," + ch[1] + ")  decoSeed=" + decoSeed
                + "  期望块内 (" + wantDx + "," + wantDz + ") ──");
            System.out.printf("%-4s %-14s %-10s %-10s %-22s %s%n",
                "idx", "rarity(nextFloat)", "dx", "dz", "height_range y", "命中?");

            for (int idx = 0; idx < 64; idx++) {
                WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                r.setFeatureSeed(decoSeed, idx, 2);
                float rf = r.nextFloat();
                boolean rarityPass = rf < 1.0F / 24.0F;
                int dx = r.nextInt(16);
                int dz = r.nextInt(16);
                int y = r.nextInt(30 - 6 + 1) + 6;   // height_range: uniform(6..30)
                boolean hit = dx == wantDx && dz == wantDz;

                if (hit || rarityPass) {
                    System.out.printf("%-4d %-14.8f %-10d %-10d %-22d %s%n",
                        idx, rf, dx, dz, y,
                        (hit ? "★位置命中 " : "") + (rarityPass ? "rarity通过" : ""));
                }
            }
            System.out.println();
        }

        System.out.println("── 参照：若 idx=0，第 1..4 个 RNG 值各是多少（验证种子/流基本正确） ──");
        for (int[] ch : cand) {
            WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
            long decoSeed = w.setDecorationSeed(SEED, ch[0] * 16, ch[1] * 16);
            WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
            r.setFeatureSeed(decoSeed, 0, 2);
            System.out.printf("区块(%d,%d) decoSeed=%d  nextFloat=%.8f nextInt(16)=%d,%d%n",
                ch[0], ch[1], decoSeed, r.nextFloat(), r.nextInt(16), r.nextInt(16));
        }

        System.out.flush();
        System.exit(0);
    }

    private ProbeGeodeRng() {}
}
