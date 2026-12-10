package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/**
 * #46 群系图（colBiome）与真值的逐列一致性守卫。
 *
 * <p>为什么重要：`BiomeFilter` 放置修饰器用它决定「该群系是否登记了这个 placed feature」。
 * 群系图错一列，就可能在该列多放/少放一整套特征（实测：真值 chunk(2,3) 是 `beach`，
 * 一棵云杉都没有，我方却砍了 12 根云杉木）。
 *
 * <p>本用例同时充当「biome 采样口径」的 A/B 记录点：
 * `-Dcharun.biomeY=surface`（不夹 SEA_LEVEL）实测 96.46% vs 默认 96.33%。
 */
public final class TestBiomeParity {

    private static final int CHUNKS = 6;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#46 群系图逐列一致性（colBiome vs 真值）");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 360, 0);

        ProbeBiomeParity.Result r = ProbeBiomeParity.measure(CHUNKS, false);

        // ★ 自检：若真值 biome 一个都没解出来（例如运行目录不对 / 解码格式变了），
        //   下面的比例断言会「0/0 → 通过」而假绿灯。必须先挡住。
        h.expect("★ 自检：实际比对到的列数 ≥ 8000（防 0 比对假绿灯）", r.cols >= 8000);

        h.note(String.format("可比对列 = %d  一致 = %d  不一致 = %d  一致率 = %.2f%%",
            r.cols, r.same, r.cols - r.same, 100.0 * r.rate()));

        StringBuilder top = new StringBuilder();
        r.pairs.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(6)
            .forEach(e -> top.append(e.getValue()).append("×").append(e.getKey()).append("  "));
        h.note("不一致 top（我方 -> 真值）：" + top);

        // 注：本口径是「我方 fuzzy `BiomeManager` @ max(topSolidY,SEA_LEVEL)」
        //  vs 「真值**存储**数组（非 fuzzy）」—— 两者本就不同口径，因此上限 <100%。
        // 同口径（直接 quart 查询）是 99.83%，见下方。阈值取 95%。
        h.expect("★ 群系图逐列一致率 ≥ 95%（实测 "
            + String.format("%.2f%%", 100.0 * r.rate()) + "）", r.rate() >= 0.95);

        // 机制级：不一致必须集中在「海岸/河流」这类近水群系，而不是到处乱错。
        // （若出现大量非近水群系互错，说明群系采样本身崩了。）
        int coastal = 0;
        for (var e : r.pairs.entrySet()) {
            String k = e.getKey();
            if (k.contains("beach") || k.contains("river") || k.contains("ocean")
                || k.contains("stony_shore") || k.contains("swamp")) {
                coastal += e.getValue();
            }
        }
        h.note("不一致中「近水群系」占比 = " + coastal + "/" + (r.cols - r.same)
            + String.format(" (%.1f%%)", 100.0 * coastal / Math.max(1, r.cols - r.same)));
        h.expect("★ 不一致的 70% 以上集中在近水群系（beach/river/ocean/stony_shore）",
            coastal * 100 >= (r.cols - r.same) * 70);

        // ── 机制级：obfuscateSeed 必须与 jar 内 dxq.a 逐位一致 ──
        //   原版 = `Hashing.sha256().hashLong(seed).asLong()`；Guava 的
        //   `Longs.toByteArray` / `Longs.fromByteArray` **都是小端**
        //   ⇒ 正确实现 = 「写小端 + 读小端」。项目旧实现是「写小端 + 读大端」。
        //   金标准来自 `tmp-truth/harness/VanillaBiomeSeed`（真实 `dxq` 反射调用）。
        long got = com.CharunCore.server.worldgen.biome.BiomeManager.obfuscateSeed(1234567L);
        h.note("obfuscateSeed(1234567) = " + got + "（jar 金标准 1076474911587216280）");
        h.expect("★ obfuscateSeed 与 jar 内 dxq.a 逐位一致", got == 1076474911587216280L);

        // ── 同口径对照：我方「直接 getNoiseBiome(quart)」vs 真值**存储**数组 ──
        //   这一口径**不经过** BiomeManager 的 fuzzy 抖动，用来把「群系源本身是否对」
        //   与「fuzzy 的 y 选择」分开。实测 99.83%。
        ProbeBiomeParity.Result d = ProbeBiomeParity.measureDirect(CHUNKS, false);
        h.note(String.format("同口径（直接 quart 查询）一致率 = %.2f%%（%d/%d）",
            100.0 * d.rate(), d.same, d.cols));
        h.expect("★ 同口径自检：比对列数 ≥ 8000", d.cols >= 8000);
        h.expect("★ 群系源本身正确：同口径一致率 ≥ 99.5%（实测 "
            + String.format("%.2f%%", 100.0 * d.rate()) + "）", d.rate() >= 0.995);
        h.expect("★ fuzzy 口径明显低于同口径 ⇒ 缺口来自 y 选择而非群系源",
            r.rate() < d.rate());

        h.report("#46 群系图一致性");
    }

    private TestBiomeParity() {}
}
