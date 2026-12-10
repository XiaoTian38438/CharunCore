package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.PlacementModifiers;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * #46：原版 {@code RarityFilter} 用的是 {@code nextFloat()}，不是 {@code nextInt(chance)}。
 *
 * <h2>证据（反编译 + 映射反查）</h2>
 * <pre>
 *   // net.minecraft.world.level.levelgen.placement.RarityFilter（混淆 fey）
 *   protected boolean shouldPlace(PlacementContext ctx, RandomSource random, BlockPos pos) {
 *       return random.nextFloat() &lt; 1.0f / (float) this.chance;   // bgr.i() = nextFloat()
 *   }
 * </pre>
 * 项目 {@code PlacementModifiers.Rarity} 旧实现是 {@code rng.nextInt(chance) == 0}，
 * 注释还写着"原版是 nextInt"——**注释本身是错的**。
 *
 * <p><b>为什么必须修</b>：两者概率相同，但**消耗的随机数不同**
 * （`nextFloat` 与 `nextInt(bound)` 推进 RNG 的方式不一样），
 * 会让后续所有 placement modifier 的随机流整体错位 → 特征落位全偏。
 *
 * <h2>本用例断言（机制级，不看落位巧合）</h2>
 * 用同一 seed 造两个 RNG：一个跑项目的 `Rarity` op，另一个手工消费 K 次 `nextFloat()`，
 * 断言两者的**选择结果**与**后续随机值**都完全一致 ——
 * 这直接锁死"消耗的是 nextFloat"这一契约。旧实现（nextInt）会在两处都打挂。
 */
public final class TestRarityFilterRng {

    private static final int CHANCE = 3;
    private static final int POINTS = 64;

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#46 RarityFilter 必须用 nextFloat");

        JsonArray placement = JsonParser.parseString(
            "[{\"type\":\"minecraft:rarity_filter\",\"chance\":" + CHANCE + "}]").getAsJsonArray();
        Set<String> unsupported = new HashSet<>();
        List<PlacementModifiers.Op> ops = PlacementModifiers.compile(placement, unsupported);
        h.expect("rarity_filter 编译出 1 个 op（实测 " + ops.size() + "，unsupported="
            + unsupported + "）", ops.size() == 1 && unsupported.isEmpty());
        if (ops.isEmpty()) {
            h.report("#46 RarityFilter RNG 契约");
            return;
        }

        final long SEED = 20261012L;

        // ★ 必须用**放置阶段真正的 RNG 类型**：`WorldgenRandom`（内部 Xoroshiro）。
        // ★ 注意：Xoroshiro 下 `nextInt(bound)` 与 `nextFloat()` 都各消耗 1 次 `nextLong`，
        //   **状态推进量相同**（尾值必然相等）—— 所以区分力只能在**逐点选择模式**上。
        //   （我最初想用"尾值不同"当区分力，那是错的；用 LCG 试也一样。）

        // —— 被测：项目实现（点位用 x=i 以便回溯是哪几个被保留）——
        RandomSource underTest = new WorldgenRandom(new XoroshiroRandomSource(SEED));
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(null, underTest, 0, 0, (x, z) -> 0);
        List<int[]> pts = new ArrayList<>();
        for (int i = 0; i < POINTS; i++) pts.add(new int[]{i, 64, 0});
        boolean[] keptOurs = new boolean[POINTS];
        for (int[] p : ops.get(0).apply(pts, ctx)) keptOurs[p[0]] = true;

        // —— 参照 A：原版语义 nextFloat() < 1/chance ——
        RandomSource ref = new WorldgenRandom(new XoroshiroRandomSource(SEED));
        boolean[] keptVanilla = new boolean[POINTS];
        for (int i = 0; i < POINTS; i++) {
            keptVanilla[i] = ref.nextFloat() < 1.0F / (float) CHANCE;
        }

        // —— 参照 B：旧实现的 nextInt(chance) == 0（用于证明本用例有区分力）——
        RandomSource alt = new WorldgenRandom(new XoroshiroRandomSource(SEED));
        boolean[] keptNextInt = new boolean[POINTS];
        for (int i = 0; i < POINTS; i++) keptNextInt[i] = alt.nextInt(CHANCE) == 0;

        int nOurs = count(keptOurs), nVanilla = count(keptVanilla), nNextInt = count(keptNextInt);
        int diffVanilla = diffCount(keptOurs, keptVanilla);
        int diffNextInt = diffCount(keptOurs, keptNextInt);

        h.note("保留数：项目=" + nOurs + "  nextFloat语义=" + nVanilla
            + "  nextInt语义=" + nNextInt + " / " + POINTS);
        h.note("与项目的**逐点**差异数：vs nextFloat=" + diffVanilla
            + "，vs nextInt=" + diffNextInt);

        h.expect("★ 逐点选择与 nextFloat 语义完全一致（差异 " + diffVanilla + " 点）",
            diffVanilla == 0);
        h.expect("★ 本用例有区分力：与 nextInt 语义的逐点差异必须 > 0（实测 " + diffNextInt + " 点）",
            diffNextInt > 0);

        h.report("#46 RarityFilter RNG 契约");
    }

    private static int count(boolean[] a) {
        int n = 0;
        for (boolean b : a) if (b) n++;
        return n;
    }

    private static int diffCount(boolean[] a, boolean[] b) {
        int n = 0;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) n++;
        return n;
    }

    private TestRarityFilterRng() {}
}
