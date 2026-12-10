package com.CharunCore.server.worldgen.feature.vanilla;

import com.CharunCore.server.world.gen.RandomSource;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * IntProvider JSON 解析（minecraft:uniform / constant / biased_to_bottom / trapezoid /
 * clamped / weighted_list / 纯 int）。纯解析，无世界依赖。
 */
public final class IntProviders {

    public interface IntProvider {
        int sample(RandomSource rng);
    }

    private IntProviders() {}

    public static final IntProvider ZERO = (rng) -> 0;

    /** 支持纯整数或带 "type" 的对象；未知类型记入 unsupported 并返回常数 fallback。 */
    public static IntProvider parse(JsonElement el, Set<String> unsupported) {
        if (el == null || el.isJsonNull()) return ZERO;
        if (el.isJsonPrimitive()) {
            try { return of(el.getAsInt()); } catch (Exception e) { return ZERO; }
        }
        if (!el.isJsonObject()) return ZERO;
        JsonObject o = el.getAsJsonObject();
        String type = o.has("type") ? o.get("type").getAsString() : "minecraft:constant";
        type = strip(type);
        switch (type) {
            case "constant": return of(o.get("value").getAsInt());
            case "uniform": {
                int min = o.get("min_inclusive").getAsInt();
                int max = o.get("max_inclusive").getAsInt();
                return uniform(min, max);
            }
            case "biased_to_bottom": {
                int min = o.get("min_inclusive").getAsInt();
                int max = o.get("max_inclusive").getAsInt();
                return biasedToBottom(min, max);
            }
            case "very_biased_to_bottom": {
                int min = o.get("min_inclusive").getAsInt();
                int max = o.get("max_inclusive").getAsInt();
                return veryBiasedToBottom(min, max);
            }
            case "trapezoid": {
                int min = o.get("min_inclusive").getAsInt();
                int max = o.get("max_inclusive").getAsInt();
                int plateau = o.has("plateau") ? o.get("plateau").getAsInt() : 0;
                return trapezoid(min, max, plateau);
            }
            case "clamped": {
                IntProvider src = parse(o.get("source"), unsupported);
                int min = o.has("min") ? o.get("min").getAsInt() : o.get("min_inclusive").getAsInt();
                int max = o.has("max") ? o.get("max").getAsInt() : o.get("max_inclusive").getAsInt();
                return (rng) -> Math.max(min, Math.min(max, src.sample(rng)));
            }
            case "clamped_normal": {
                // 原版 ccc.a：字段 mean/deviation(float) + min_inclusive/max_inclusive(int)
                //   = (int) clamp(mean + nextGaussian()*deviation, min, max)
                // ★ 历史 bug：WorldgenRandom 未实现 nextGaussian 时曾退化为 uniform，
                //   现在 evp.k() 已补齐，恢复真实语义。
                float mean = o.get("mean").getAsFloat();
                float dev = o.get("deviation").getAsFloat();
                int min = o.get("min_inclusive").getAsInt();
                int max = o.get("max_inclusive").getAsInt();
                return (rng) -> {
                    float v = mean + (float) rng.nextGaussian() * dev;
                    return (int) (v < min ? min : Math.min(v, max));
                };
            }
            case "weighted_list": {
                JsonArray dist = o.getAsJsonArray("distribution");
                List<IntProvider> items = new ArrayList<>();
                List<Integer> weights = new ArrayList<>();
                int total = 0;
                for (JsonElement e2 : dist) {
                    JsonObject d = e2.getAsJsonObject();
                    items.add(parse(d.get("data"), unsupported));
                    int w = d.get("weight").getAsInt();
                    weights.add(w);
                    total += w;
                }
                if (items.isEmpty() || total <= 0) return ZERO;
                int t = total;
                return (rng) -> {
                    int r = rng.nextInt(t);
                    for (int i = 0; i < items.size(); i++) {
                        r -= weights.get(i);
                        if (r < 0) return items.get(i).sample(rng);
                    }
                    return items.get(items.size() - 1).sample(rng);
                };
            }
            default:
                unsupported.add("int_provider." + type);
                return ZERO;
        }
    }

    public static String strip(String s) {
        return s != null && s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    public static IntProvider of(final int v) { return (rng) -> v; }

    /**
     * 原版 {@code UniformInt.sample}（混淆 {@code ccn.a}）—— <b>单层</b> nextInt：
     * <pre>min + rng.nextInt(max - min + 1)</pre>
     *
     * <p>★ 字节码证据（1.21.11 {@code ccn}）：
     * <pre>
     *   ccn.a(bgr):   aload_1; getfield ccn.b:I; aload_0; getfield ccn.f:I;
     *                 invokestatic bgj.b:(Lbgr;II)I
     *   bgj.b(rng,min,max): rng.nextInt(max - min + 1) + min
     * </pre>
     *
     * <p>★ <b>历史 bug</b>：这里曾实现成双层 {@code nextInt(nextInt(span)+1)}，
     * 注释还写着"原版是双层" —— 注释与实现一起错。后果是每采一个
     * {@code distribution_points} / {@code outer_wall_distance} / {@code point_offset}
     * 都多消耗 1 次 RNG，晶洞整条随机流错位。
     *
     * <p>注意：carver 的 {@code caveCount} 确实原版就是<b>三层</b>
     * （见 {@code ewt} 字节码 {@code nextInt(nextInt(nextInt(bound)+1)+1)}），
     * 那是另一回事，别用这里的 {@link #uniform} 去套。
     * <p>height provider 也<b>不要</b>用 {@link #uniform}，用
     * {@link #randomBetweenInclusive}（同一个单层语义，语义上更贴切）。
     */
    public static IntProvider uniform(final int min, final int max) {
        if (max <= min) return of(Math.min(min, max));
        return (rng) -> min + rng.nextInt(max - min + 1);
    }

    /**
     * 原版 {@code Mth.randomBetweenInclusive(rng, min, max)}（混淆 {@code bgj.b} /
     * {@code bgj.a}，两者字节码一致）：{@code nextInt(max - min + 1) + min} —— <b>单层</b>。
     * <p>height provider 一律走这里，{@code trapezoid} 的三个分量也走这里。
     */
    public static int randomBetweenInclusive(RandomSource rng, int min, int max) {
        if (max <= min) return min;
        return rng.nextInt(max - min + 1) + min;
    }

    /**
     * 原版 {@code BiasedToBottomInt.sample}（混淆 {@code cbz.a}，<b>valueprovider</b> 语境：
     * block_column 层高、disk radius 等）：
     * <pre>
     *   int n = rng.nextInt(max - min + 1);   // 内层: [0, span]
     *   return min + rng.nextInt(n + 1);      // 外层: [0, n] ⇒ <b>能取到 max</b>
     * </pre>
     * 双层 nextInt，内层 bound 是 {@code n + 1}（<b>不是 n</b>）。
     *
     * <p>★ 字节码证据（1.21.11 {@code cbz.a(bgr)}）：
     * <pre>
     *   aload_0; getfield cbz.b:I              // min（先入栈，最后 iadd）
     *   aload_1; aload_1
     *   aload_0; getfield cbz.f:I              // max
     *   aload_0; getfield cbz.b:I              // min
     *   isub; iconst_1; iadd                   // span+1
     *   invokeinterface bgr.a:(I)I             // 内层 nextInt(span+1)
     *   iconst_1; iadd                         // <b>+1</b>
     *   invokeinterface bgr.a:(I)I             // 外层 nextInt(n+1)
     *   iadd                                   // min + ...
     * </pre>
     *
     * <p>★ <b>历史 bug（2026-10-23 修）</b>：这里曾写成
     * {@code nextInt(nextInt(span+1)) + min}（内层没有 +1），注释还援引 height provider
     * 的 {@code fdt} 语义自证 —— 两个后果：
     * <ol>
     *   <li><b>永远取不到 max</b>：外层 bound 最大只有 span，结果上限是 {@code min+span-1}；</li>
     *   <li>分布整体偏 min（P(min) 被放大）。</li>
     * </ol>
     * 受害者是 {@code block_column} 的层高 —— 仙人掌/甘蔗（min=1, max=3）永远长不到 3 格。
     *
     * <p>注意与 <b>height provider</b> 的 {@code BiasedToBottomHeight}（{@code fdt.a}，
     * 带 inner 参数，见 {@code PlacementModifiers}）区分：那个是
     * {@code n = nextInt(max-min-inner+1); return nextInt(n+inner)+min}，两者不是一回事，
     * 别互相"对齐"。
     */
    public static IntProvider biasedToBottom(final int min, final int max) {
        if (max <= min) return of(Math.min(min, max));
        final int span = max - min;
        return (rng) -> min + rng.nextInt(rng.nextInt(span + 1) + 1);
    }

    /** 原版 {@code clamped}（混淆 cca.a）：{@code Mth.clamp(source.sample(rng), min, max)}。
     *  只消耗被包裹 provider 的随机数。 */
    public static IntProvider clamped(final IntProvider inner, final int min, final int max) {
        return (rng) -> Math.max(min, Math.min(max, inner.sample(rng)));
    }

    /**
     * 原版 {@code VeryBiasedToBottomHeight.sample}（混淆 {@code fdz.a}；valueprovider 语境）：
     * <pre>
     *   if (max - min - inner + 1 &lt;= 0) return min;
     *   int n4 = Mth.randomBetweenInclusive(rng, min + inner, max);      // ← 首次下界 min+inner
     *   int n5 = Mth.randomBetweenInclusive(rng, min, n4 - 1);
     *   return    Mth.randomBetweenInclusive(rng, min, n5 - 1 + inner);
     * </pre>
     * 三层都是 {@code Mth.randomBetweenInclusive}（{@code bgj.a}，带 max&lt;=min 守卫）。
     *
     * <p>★ 2026-10-23 javap + CFR 双终端裁：首次采样的下界是 {@code min + inner}（上界 max），
     * <b>不是</b> {@code rbi(min, max - inner)} —— 后者在 inner=0 时恰好等价，掩盖了多年；
     * inner&gt;0（如 {@code spring_lava} 的 inner=8）分布不同。
     */
    public static IntProvider veryBiasedToBottom(final int min, final int max, final int inner) {
        if (max <= min) return of(Math.min(min, max));
        return (rng) -> {
            if (max - min - inner + 1 <= 0) return min;
            int n4 = randomBetweenInclusive(rng, min + inner, max);
            int n5 = randomBetweenInclusive(rng, min, n4 - 1);
            return randomBetweenInclusive(rng, min, n5 - 1 + inner);
        };
    }

    public static IntProvider veryBiasedToBottom(final int min, final int max) {
        return veryBiasedToBottom(min, max, 0);
    }

    /**
     * 原版 {@code trapezoid}（{@code TrapezoidHeight.sample}，混淆 {@code fdx.a}）：
     * <pre>
     *   span = max - min;
     *   if (plateau >= span) return Mth.randomBetweenInclusive(rng, min, max);
     *   halfA = (span - plateau) / 2;
     *   halfB = span - halfA;
     *   return min + Mth.randomBetweenInclusive(rng, 0, halfB)
     *              + Mth.randomBetweenInclusive(rng, 0, halfA);
     * </pre>
     * 三次都是 {@code Mth.randomBetweenInclusive}（<b>单层</b>）。
     */
    public static IntProvider trapezoid(final int min, final int max, final int plateau) {
        if (max <= min) return of(Math.min(min, max));
        return (rng) -> {
            int span = max - min;
            if (plateau >= span) return randomBetweenInclusive(rng, min, max);
            int halfA = (span - plateau) / 2;
            int halfB = span - halfA;
            return min + randomBetweenInclusive(rng, 0, halfB)
                       + randomBetweenInclusive(rng, 0, halfA);
        };
    }

    /**
     * <b>不是</b>原版的 {@code UniformInt.sample} —— 这里刻意保留「单层 nextInt」语义，
     * 仅供那些原本就按单层实现的调用点使用（BiasToBottom 家族的中间量、结构/战利品表等）。
     *
     * <p>★ 需要原版 {@code UniformInt.sample} 语义的地方请用
     * {@link #uniform(int, int)}：它是<b>双层</b>
     * {@code min + nextInt(nextInt(max-min+1)+1)}。
     */
    static int between(RandomSource rng, int min, int max) {
        if (max <= min) return min;
        return min + rng.nextInt(max - min + 1);
    }

    /** 从对象读取可选 IntProvider 字段，缺省返回 def。 */
    public static IntProvider opt(JsonObject o, String key, int def, Set<String> unsupported) {
        if (!o.has(key)) return of(def);
        return parse(o.get(key), unsupported);
    }
}
