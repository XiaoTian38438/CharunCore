package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.PositionalRandomFactory;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.feature.vanilla.IntProviders;
import com.CharunCore.server.worldgen.feature.vanilla.IntProviders.IntProvider;
import com.google.gson.JsonObject;

import java.util.HashSet;
import java.util.Set;

/**
 * IntProvider（valueprovider 语境）RNG 语义钉死 —— 2026-10-23。
 *
 * <h2>背景</h2>
 * 排查 #46 时对两个混淆类做了 javap 终裁，纠正了一条错误记录：
 * <ul>
 *   <li>{@code ccn} = {@code UniformInt}：<b>单层</b> {@code min + nextInt(span+1)}
 *       （{@code ccn.a} → {@code bgj.b}）；</li>
 *   <li>{@code cbz} = {@code BiasedToBottomInt}：<b>双层</b>
 *       {@code min + nextInt(nextInt(span+1) + 1)}。</li>
 * </ul>
 * 两者都继承 {@code cch}(IntProvider) 且字段布局相同（b=min, f=max），本项目曾把
 * {@code uniformSample} 错改成双层（误认类名），也把 valueprovider 的
 * {@code biased_to_bottom} 实现成 {@code nextInt(nextInt(span+1))+min}
 * （内层少 +1 ⇒ 永远取不到 max，分布偏 min；仙人掌/甘蔗层高永远长不到 3 格）。
 *
 * <p>本用例用「同种子 oracle 逐点对比 + nextInt 消耗计数」把两类语义钉死：
 * oracle 就是上面的字节码公式，写在测试侧，不依赖生产代码。
 */
public final class TestIntProviders {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("IntProvider RNG 语义: uniform 单层 / biased_to_bottom 双层");

        sectionUniform(h);
        sectionBiasedToBottom(h);
        sectionOtherProviders(h);

        h.report("IntProvider 语义 IntProviders");
        h.removePlayers();
    }

    // ── ① uniform = UniformInt(ccn): 单层 ─────────────────────────────
    private static void sectionUniform(FarmHarness h) {
        IntProvider uni = IntProviders.uniform(1, 3);

        // 同种子 oracle 逐点对比: min + nextInt(span+1)
        RandomSource a = new LegacyRandomSource(20261023L);
        RandomSource b = new LegacyRandomSource(20261023L);
        boolean seqOk = true;
        for (int i = 0; i < 200; i++) {
            int ours = uni.sample(a);
            int oracle = 1 + b.nextInt(3);          // ccn/bgj.b 语义
            if (ours != oracle) { seqOk = false; break; }
        }
        h.expect("★ uniform(1,3) 与单层 oracle 逐点一致(200 点)", seqOk);

        // 消耗计数: 每次采样恰好 1 次 nextInt
        Counting c = new Counting(new LegacyRandomSource(20261023L));
        for (int i = 0; i < 100; i++) uni.sample(c);
        h.expect("★ uniform 每次采样恰好消耗 1 次 nextInt", c.intCalls == 100);

        // 边界: 均匀分布必须能取到两端
        int[] hist = new int[5];
        RandomSource r = new LegacyRandomSource(777L);
        for (int i = 0; i < 20000; i++) hist[uni.sample(r)]++;
        h.expect("★ uniform(1,3) 能取到 min=1 与 max=3", hist[1] > 0 && hist[3] > 0);
        h.expect("★ uniform(1,3) 不越界(无 0/4)", hist[0] == 0 && hist[4] == 0);

        // 退化: min>=max → 常数, 不消耗 RNG
        Counting c2 = new Counting(new LegacyRandomSource(1L));
        h.expect("★ uniform(5,5) → 常数 5", IntProviders.uniform(5, 5).sample(c2) == 5);
        h.expect("★ 退化 uniform 不消耗 RNG", c2.intCalls == 0);
    }

    // ── ② biased_to_bottom = BiasedToBottomInt(cbz): 双层 + 内层+1 ────
    private static void sectionBiasedToBottom(FarmHarness h) {
        Set<String> unsupported = new HashSet<>();
        JsonObject o = new JsonObject();
        o.addProperty("type", "minecraft:biased_to_bottom");
        o.addProperty("min_inclusive", 1);
        o.addProperty("max_inclusive", 3);
        IntProvider btt = IntProviders.parse(o, unsupported);
        h.expect("自检: biased_to_bottom 解析受支持", unsupported.isEmpty() && btt != null);

        // 同种子 oracle 逐点对比: min + nextInt(nextInt(span+1) + 1)
        RandomSource a = new LegacyRandomSource(20261023L);
        RandomSource b = new LegacyRandomSource(20261023L);
        boolean seqOk = true;
        for (int i = 0; i < 200; i++) {
            int ours = btt.sample(a);
            int n = b.nextInt(3);                   // 内层: [0, span]
            int oracle = 1 + b.nextInt(n + 1);      // 外层: [0, n] ← cbz 的 +1
            if (ours != oracle) { seqOk = false; break; }
        }
        h.expect("★ biased_to_bottom 与 cbz 双层 oracle 逐点一致(200 点)", seqOk);

        // 消耗计数: 每次采样恰好 2 次 nextInt
        Counting c = new Counting(new LegacyRandomSource(20261023L));
        for (int i = 0; i < 100; i++) btt.sample(c);
        h.expect("★ biased_to_bottom 每次采样恰好消耗 2 次 nextInt", c.intCalls == 200);

        // ★ 本轮修复的判定性断言: 旧实现(内层无 +1)永远取不到 max
        int[] hist = new int[5];
        RandomSource r = new LegacyRandomSource(777L);
        for (int i = 0; i < 20000; i++) hist[btt.sample(r)]++;
        h.expect("★ biased_to_bottom(1,3) 能取到 max=3（旧实现永远取不到）", hist[3] > 0);
        h.expect("★ biased_to_bottom(1,3) 能取到 min=1", hist[1] > 0);
        h.expect("★ biased_to_bottom(1,3) 不越界", hist[0] == 0 && hist[4] == 0);
        h.expect("★ biased_to_bottom 分布偏向底部 P(1)>P(3)", hist[1] > hist[3]);

        // 退化: min>=max → 常数, 不消耗 RNG
        Counting c2 = new Counting(new LegacyRandomSource(1L));
        h.expect("★ biased_to_bottom(2,2) → 常数 2", IntProviders.biasedToBottom(2, 2).sample(c2) == 2);
        h.expect("★ 退化 biased_to_bottom 不消耗 RNG", c2.intCalls == 0);
    }

    // ── ③ 其余 provider 的消耗次数/范围（防回归，与 fdx/fdz 字节码对齐） ──
    private static void sectionOtherProviders(FarmHarness h) {
        Set<String> unsupported = new HashSet<>();

        // trapezoid(plateau<span): fdx 字节码 = min + rbi(0,halfB) + rbi(0,halfA) ⇒ 2 次
        JsonObject trap = new JsonObject();
        trap.addProperty("type", "minecraft:trapezoid");
        trap.addProperty("min_inclusive", 0);
        trap.addProperty("max_inclusive", 10);
        trap.addProperty("plateau", 2);
        IntProvider tp = IntProviders.parse(trap, unsupported);
        Counting ct = new Counting(new LegacyRandomSource(5L));
        boolean trapRange = true;
        for (int i = 0; i < 100; i++) {
            int v = tp.sample(ct);
            if (v < 0 || v > 10) trapRange = false;
        }
        h.expect("★ trapezoid 每次采样恰好 2 次 nextInt 且在 [0,10]",
            ct.intCalls == 200 && trapRange);

        // trapezoid(plateau>=span): fdx 走 bgj.b(rng,min,max) ⇒ 1 次
        JsonObject trap2 = new JsonObject();
        trap2.addProperty("type", "minecraft:trapezoid");
        trap2.addProperty("min_inclusive", 0);
        trap2.addProperty("max_inclusive", 4);
        trap2.addProperty("plateau", 9);
        Counting ct2 = new Counting(new LegacyRandomSource(5L));
        IntProviders.parse(trap2, unsupported).sample(ct2);
        h.expect("★ trapezoid(plateau>=span) 只消耗 1 次 nextInt", ct2.intCalls == 1);

        // very_biased_to_bottom (valueprovider 路径, inner 缺省 0):
        // fdz 公式 = 三次 bgj.a(带守卫 rbi); inner=0 时中间值可能退化 ⇒ 消耗 1~3 次
        JsonObject vb = new JsonObject();
        vb.addProperty("type", "minecraft:very_biased_to_bottom");
        vb.addProperty("min_inclusive", 0);
        vb.addProperty("max_inclusive", 10);
        IntProvider vp = IntProviders.parse(vb, unsupported);
        RandomSource va = new LegacyRandomSource(5L);
        RandomSource vbr = new LegacyRandomSource(5L);
        boolean vbSeq = true, vbRange = true;
        for (int i = 0; i < 300; i++) {
            int ours = vp.sample(va);
            if (ours < 0 || ours > 10) vbRange = false;
            int n4 = guardedRbi(vbr, 0, 10);
            int n5 = guardedRbi(vbr, 0, n4 - 1);
            int oracle = guardedRbi(vbr, 0, n5 - 1);
            if (ours != oracle) vbSeq = false;
        }
        h.expect("★ very_biased(inner=0) 与 fdz oracle 逐点一致(300 点)且在 [0,10]",
            vbSeq && vbRange);

        // ★ inner>0（spring_lava inner=8）：首次采样下界是 min+inner（fdz 字节码），
        //   旧实现 rbi(min, max-inner) 只在 inner=0 时等价 —— 这条就是本轮第二个修复的判定
        IntProvider vi = IntProviders.veryBiasedToBottom(0, 32, 8);
        RandomSource ia = new LegacyRandomSource(5L);
        RandomSource ir = new LegacyRandomSource(5L);
        boolean iSeq = true, iRange = true;
        for (int i = 0; i < 300; i++) {
            int ours = vi.sample(ia);
            if (ours < 0 || ours > 32) iRange = false;
            int n4 = guardedRbi(ir, 8, 32);          // ← min+inner, max
            int n5 = guardedRbi(ir, 0, n4 - 1);
            int oracle = guardedRbi(ir, 0, n5 - 1 + 8);
            if (ours != oracle) iSeq = false;
        }
        h.expect("★ very_biased(inner=8) 首次下界=min+inner, 与 fdz oracle 逐点一致", iSeq && iRange);

        // inner>0 且 max>min+inner 时三次采样都不退化 ⇒ 恰好 3 次 nextInt
        Counting ci = new Counting(new LegacyRandomSource(5L));
        for (int i = 0; i < 100; i++) vi.sample(ci);
        h.expect("★ very_biased(inner=8) 每次采样恰好 3 次 nextInt(无退化)", ci.intCalls == 300);

        // 分布合理性: very_biased 应显著偏向底部(均值远小于中点)
        RandomSource mr = new LegacyRandomSource(99L);
        long sum = 0;
        for (int i = 0; i < 20000; i++) sum += vi.sample(mr);
        double mean = sum / 20000.0;
        h.expect("★ very_biased(0,32,inner=8) 均值偏向底部 (<16)", mean < 16);

        // clamped: 只消耗被包裹 provider 的随机数
        JsonObject cl = new JsonObject();
        cl.addProperty("type", "minecraft:clamped");
        JsonObject src = new JsonObject();
        src.addProperty("type", "minecraft:uniform");
        src.addProperty("min_inclusive", 1);
        src.addProperty("max_inclusive", 3);
        cl.add("source", src);
        cl.addProperty("min", 0);
        cl.addProperty("max", 2);
        IntProvider cp = IntProviders.parse(cl, unsupported);
        Counting cc = new Counting(new LegacyRandomSource(5L));
        boolean clRange = true;
        for (int i = 0; i < 100; i++) {
            int v = cp.sample(cc);
            if (v < 0 || v > 2) clRange = false;
        }
        h.expect("★ clamped 只消耗内层 1 次 nextInt 且 clamp 生效",
            cc.intCalls == 100 && clRange);

        // weighted_list: 1 次挑选 + 被选中项的消耗(常数项 0 次)
        JsonObject wl = new JsonObject();
        wl.addProperty("type", "minecraft:weighted_list");
        com.google.gson.JsonArray dist = new com.google.gson.JsonArray();
        for (int i = 0; i < 3; i++) {
            JsonObject d = new JsonObject();
            d.add("data", new com.google.gson.JsonPrimitive(i));
            d.addProperty("weight", 1);
            dist.add(d);
        }
        wl.add("distribution", dist);
        IntProvider wp = IntProviders.parse(wl, unsupported);
        Counting cw = new Counting(new LegacyRandomSource(5L));
        boolean wlRange = true;
        for (int i = 0; i < 100; i++) {
            int v = wp.sample(cw);
            if (v < 0 || v > 2) wlRange = false;
        }
        h.expect("★ weighted_list 每次采样恰好 1 次 nextInt(常数项) 且在 [0,2]",
            cw.intCalls == 100 && wlRange);

        // clamped_normal: 只查范围(Marsaglia 拒绝采样消耗次数不固定)
        JsonObject cn = new JsonObject();
        cn.addProperty("type", "minecraft:clamped_normal");
        cn.addProperty("mean", 5.0f);
        cn.addProperty("deviation", 2.0f);
        cn.addProperty("min_inclusive", 0);
        cn.addProperty("max_inclusive", 10);
        IntProvider np = IntProviders.parse(cn, unsupported);
        RandomSource nr = new LegacyRandomSource(5L);
        boolean cnRange = true;
        for (int i = 0; i < 500; i++) {
            int v = np.sample(nr);
            if (v < 0 || v > 10) cnRange = false;
        }
        h.expect("★ clamped_normal 结果恒在 [0,10]", cnRange);

        // constant / 未知类型
        h.expect("★ constant 不消耗 RNG",
            IntProviders.of(7).sample(new Counting(new LegacyRandomSource(1L))) == 7);
        Set<String> unsup2 = new HashSet<>();
        JsonObject bad = new JsonObject();
        bad.addProperty("type", "minecraft:no_such_provider");
        IntProviders.parse(bad, unsup2);
        h.expect("★ 未知类型记入 unsupported", unsup2.contains("int_provider.no_such_provider"));
    }

    /** {@code bgj.a}（Mth.randomBetweenInclusive）带守卫: hi&lt;=lo 时返回 lo 且<b>不消耗</b> RNG。
     *  fdz/fdx 的中间层 bound 会退化，写 oracle 必须照抄这个守卫。 */
    static int guardedRbi(RandomSource r, int lo, int hi) {
        return hi <= lo ? lo : lo + r.nextInt(hi - lo + 1);
    }

    // ── 计数装饰器 ──────────────────────────────────────────────────────
    /** 精确数 nextInt 次数。不能数 {@code next(int)}：默认 {@code nextInt(bound)}
     *  带拒绝循环（非 2 的幂时次数不定），数 nextInt 才稳定。 */
    static final class Counting implements RandomSource {
        final RandomSource d;
        int intCalls;
        Counting(RandomSource d) { this.d = d; }
        public RandomSource fork() { return d.fork(); }
        public PositionalRandomFactory forkPositional() { return d.forkPositional(); }
        public void setSeed(long seed) { d.setSeed(seed); }
        public int next(int bits) { return d.next(bits); }
        @Override public int nextInt() { intCalls++; return d.nextInt(); }
        @Override public int nextInt(int bound) { intCalls++; return d.nextInt(bound); }
    }

    private TestIntProviders() {}
}
