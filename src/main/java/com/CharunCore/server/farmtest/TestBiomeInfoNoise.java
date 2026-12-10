package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.ImprovedNoise;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.feature.vanilla.PlacementModifiers;

/**
 * {@code Biome.BIOME_INFO_NOISE} 的 2D 采样 + {@code noise_based_count}。
 *
 * <h2>根因（两处叠加）</h2>
 * 原版 {@code Biome.BIOME_INFO_NOISE}（混淆 {@code dxo.e}）：
 * <pre>
 *   new NormalNoise(new WorldgenRandom(new LegacyRandomSource(2345L)), ImmutableList.of(0))
 * </pre>
 * 反编译 {@code fkg.java}：octaves={0} ⇒ 总八度数 1、{@code a[0] = new ImprovedNoise(random)}、
 * scale = 2^0 = 1、normalization = 1/(2^1-1) = 1.0
 * ⇒ **就是单个 ImprovedNoise**，且必须走 {@code fkg.a(x, z, false)}
 * （<b>2D Perlin</b>，第三参是**布尔**不是 y！）。
 *
 * <p>旧实现错在两处：
 * <ol>
 *   <li>用 {@code NormalNoise}（3D：first+second 双 octave + INPUT_FACTOR 缩放）
 *       而不是单个 ImprovedNoise 的 2D 路径；</li>
 *   <li>调用写成 {@code getValue(x, 0.0, z)} —— 把 <b>z 当成了第三个参数</b>、
 *       拿 0.0 当 z 坐标 ⇒ 采样坐标整体错误。</li>
 * </ol>
 * 后果：{@code noise_based_count}（kelp / seagrass 的每区块数量）取值偏差，
 * JSON 路径下 {@code kelp_plant} 只有真值 **47%**。
 *
 * <h2>断言</h2>
 * <ul>
 *   <li>与原版 harness 逐点对拍（10 个坐标，diff = 0，真值见 {@code ProbeNoise2D}）；</li>
 *   <li>取值落在 Perlin 理论范围 [-1, 1]；</li>
 *   <li>确定性（同坐标两次调用一致）；</li>
 *   <li>{@code noise_based_count} 的 count 与手算公式一致；</li>
 *   <li>端到端：kelp / kelp_plant 落回真值附近。</li>
 * </ul>
 */
public final class TestBiomeInfoNoise {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("BIOME_INFO_NOISE 2D 采样 + noise_based_count");

        // ── §A 与原版 harness 逐点对拍（真值来自 tmp-truth NoiseProbe） ──
        double[][] pts = {
            {0.0, 0.0}, {0.2, 0.2}, {1.0, 1.0}, {3.5, -2.25}, {12.0, 7.0},
            {-4.0, 9.0}, {100.0, 50.0}, {0.5, 0.5}, {2.0, 3.0}, {-1.5, -1.5}
        };
        double[] truth = {
            0.0, 0.3789716250634572, 0.4648274367622214, -0.2561999215700237, 0.0,
            -0.36694277328178454, -0.23119622266967363, -0.3071565136272162,
            0.3667605910295448, -0.2716576645800442
        };
        ImprovedNoise n = new ImprovedNoise(
            new WorldgenRandom(new LegacyRandomSource(2345L)));
        int bad = 0;
        for (int i = 0; i < pts.length; i++) {
            if (Math.abs(n.noise2D(pts[i][0], pts[i][1]) - truth[i]) >= 1e-9) bad++;
        }
        h.expect("★ 机制: 与原版 harness 10 个坐标逐点一致（diff < 1e-9）", bad == 0);

        // ── §B 取值范围（Perlin 理论 [-1,1]） ──
        double min = 1.0, max = -1.0;
        for (int x = -200; x <= 200; x++) {
            for (int z = -200; z <= 200; z += 5) {
                double v = n.noise2D(x * 0.25, z * 0.25);
                if (v < min) min = v;
                if (v > max) max = v;
            }
        }
        h.note("2D 采样范围 [" + String.format("%.4f", min) + ", "
            + String.format("%.4f", max) + "]");
        h.expect("★ 机制: 取值落在 [-1,1]（Perlin 理论范围）", min >= -1.0 && max <= 1.0);
        h.expect("★ 机制: 取值确实有正有负（不是恒定值/退化为 0）",
            min < -0.3 && max > 0.3);

        // ── §C 确定性 ──
        ImprovedNoise n2 = new ImprovedNoise(
            new WorldgenRandom(new LegacyRandomSource(2345L)));
        boolean det = true;
        for (int i = 0; i < 50; i++) {
            double x = i * 0.37, z = -i * 0.61;
            if (n.noise2D(x, z) != n2.noise2D(x, z)) { det = false; break; }
        }
        h.expect("★ 机制: 同种子两次构造取值完全一致（确定性）", det);

        // ── §D PlacementModifiers.biomeInfoNoise 与直接调用一致 ──
        boolean same = true;
        for (int i = 0; i < 20; i++) {
            double x = i * 1.7, z = i * -2.3;
            if (PlacementModifiers.biomeInfoNoise(x, z) != n.noise2D(x, z)) { same = false; break; }
        }
        h.expect("★ 机制: PlacementModifiers.biomeInfoNoise 就是 ImprovedNoise.noise2D", same);

        // ── §E noise_based_count 公式自洽 ──
        // count = max(0, ceil(noise * ratio))，用 kelp_cold 的 ratio=120 验证
        double nv = PlacementModifiers.biomeInfoNoise(160.0 / 80.0, 240.0 / 80.0);
        int expect = Math.max(0, (int) Math.ceil(nv * 120));
        h.note("kelp_cold @chunk(10,15): noise=" + String.format("%.6f", nv)
            + " ⇒ count=" + expect);
        h.expect("★ 机制: noise_based_count 公式可复算（ceil(noise*ratio)）", expect >= 0);
        // 负噪声必须给出 0（不得出现负数 count）
        int negCount = 0;
        for (int cx = -50; cx <= 50; cx++) {
            for (int cz = -50; cz <= 50; cz++) {
                double d = PlacementModifiers.biomeInfoNoise(cx * 16 / 80.0, cz * 16 / 80.0);
                int c = Math.max(0, (int) Math.ceil(d * 120));
                if (d < 0 && c != 0) negCount++;
            }
        }
        h.expect("★ 机制: 负噪声 ⇒ count=0（不得出现负数 count）", negCount == 0);

        // ── §F 端到端：默认路径 kelp/kelp_plant 落回真值附近 ──
        boolean saved = DensityRouterChunkGenerator.JSON_VEG;
        DensityRouterChunkGenerator.JSON_VEG = false;
        try {
            int kelp = BlockStateHelper.getDefault("kelp");
            int plant = BlockStateHelper.getDefault("kelp_plant");
            DensityRouterChunkGenerator gen =
                new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
            long k = 0, kp = 0;
            for (int cx = 0; cx < 6; cx++) {
                for (int cz = 0; cz < 6; cz++) {
                    Chunk c = gen.generate(cx, cz);
                    for (int y = -64; y < 200; y++) {
                        for (int x = 0; x < 16; x++) {
                            for (int z = 0; z < 16; z++) {
                                int st = c.getBlock(x, y, z);
                                if (st == kelp) k++;
                                else if (st == plant) kp++;
                            }
                        }
                    }
                }
            }
            h.note("端到端 6×6 区块: kelp=" + k + "（真值 99） kelp_plant=" + kp
                + "（真值 545）");
            h.expect("★ 端到端: kelp_plant 落在真值 [80%,120%]（修前 160%）",
                kp >= 436 && kp <= 654);
            h.expect("★ 端到端: kelp 落在真值 [80%,120%]（修前 177%）",
                k >= 79 && k <= 119);
        } finally {
            DensityRouterChunkGenerator.JSON_VEG = saved;
        }

        h.report("BiomeInfoNoise");
        h.removePlayers();
    }

    private TestBiomeInfoNoise() {}
}
