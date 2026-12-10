package com.CharunCore.server.worldgen.feature.vanilla;

import com.CharunCore.server.world.gen.RandomSource;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * FloatProvider JSON 解析（minecraft:constant / uniform / clamped_normal / trapezoid）。
 * 纯解析，无世界依赖。对应原版 {@code ccf}（基类）/ {@code ccg}（FloatProviderType）。
 *
 * <p>★ 四种 type 的 sample 语义（均按 1.21.11 字节码/反编译确认）：
 * <ul>
 *   <li>{@code constant}（{@code ccd}）：固定 {@code value}，<b>0 消耗</b>。</li>
 *   <li>{@code uniform}（{@code ccm}）：{@code bgj.b} = {@code min + nextFloat()*(max-min)}
 *       —— <b>1 次 nextFloat</b>。字段 {@code min_inclusive} / {@code max_exclusive}。</li>
 *   <li>{@code clamped_normal}（{@code ccb}）：{@code clamp(sampleNormal(rng,mean,dev),min,max)}，
 *       其中 {@code sampleNormal = mean + (float)nextGaussian()*dev} —— Box-Muller。</li>
 *   <li>{@code trapezoid}（{@code ccl}）：{@code min + nextFloat()*part1 + nextFloat()*part2}
 *       —— <b>2 次 nextFloat</b>。字段 {@code min} / {@code max} / {@code plateau}。</li>
 * </ul>
 *
 * <p>★ 注意与 IntProvider 的 key 差异：float 的 uniform 用 {@code max_exclusive}，
 * int 的 uniform 用 {@code max_inclusive}；字段名不同会静默取错值。
 */
public final class FloatProviders {

    public interface FloatProvider {
        float sample(RandomSource rng);
    }

    private FloatProviders() {}

    public static final FloatProvider ZERO = (rng) -> 0.0f;

    /** 支持纯数字或带 "type" 的对象；未知类型记入 unsupported 并返回 0 常量。 */
    public static FloatProvider parse(JsonElement el, java.util.Set<String> unsupported) {
        if (el == null || el.isJsonNull()) return ZERO;
        if (el.isJsonPrimitive()) {
            try { return of(el.getAsFloat()); } catch (Exception e) { return ZERO; }
        }
        if (!el.isJsonObject()) return ZERO;
        JsonObject o = el.getAsJsonObject();
        String type = o.has("type") ? o.get("type").getAsString() : "minecraft:constant";
        type = IntProviders.strip(type);
        switch (type) {
            case "constant": return of(o.get("value").getAsFloat());
            case "uniform": {
                float min = o.get("min_inclusive").getAsFloat();
                float max = o.get("max_exclusive").getAsFloat();
                return uniform(min, max);
            }
            case "clamped_normal": {
                float mean = o.get("mean").getAsFloat();
                float dev = o.get("deviation").getAsFloat();
                float min = o.get("min").getAsFloat();
                float max = o.get("max").getAsFloat();
                return clampedNormal(mean, dev, min, max);
            }
            case "trapezoid": {
                float min = o.get("min").getAsFloat();
                float max = o.get("max").getAsFloat();
                float plateau = o.has("plateau") ? o.get("plateau").getAsFloat() : 0.0f;
                return trapezoid(min, max, plateau);
            }
            default:
                unsupported.add("float_provider." + type);
                return ZERO;
        }
    }

    public static FloatProvider of(final float v) { return (rng) -> v; }

    /** 原版 {@code UniformFloat.sample}（混淆 {@code ccm.a}）→ {@code bgj.b}：
     *  {@code nextFloat() * (max - min) + min}，单层。 */
    public static FloatProvider uniform(final float min, final float max) {
        if (max <= min) return of(min);
        return (rng) -> rng.nextFloat() * (max - min) + min;
    }

    /** 原版 {@code ClampedNormalFloat.sample}（混淆 {@code ccb.a}）：
     *  {@code clamp(mean + nextGaussian()*dev, min, max)}。 */
    public static FloatProvider clampedNormal(final float mean, final float dev, final float min, final float max) {
        return (rng) -> {
            float v = mean + (float) rng.nextGaussian() * dev;
            return v < min ? min : Math.min(v, max);
        };
    }

    /** 原版 {@code TrapezoidFloat.sample}（混淆 {@code ccl.a}）：
     *  {@code min + nextFloat()*(span-p2) + nextFloat()*p2}，其中 {@code p2=(span-plateau)/2}。 */
    public static FloatProvider trapezoid(final float min, final float max, final float plateau) {
        return (rng) -> {
            float span = max - min;
            float p2 = (span - plateau) / 2.0f;
            float p1 = span - p2;
            return min + rng.nextFloat() * p1 + rng.nextFloat() * p2;
        };
    }
}
