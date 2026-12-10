package com.CharunCore.server.worldgen.density.functions;

import com.CharunCore.server.worldgen.density.DensityFunction;

/**
 * 原版 {@code DensityFunctions$Marker} —— 5 种缓存语义标记。
 *
 * <p>★★★【P1-14 性能】旧实现 {@link #compute} 是**纯透传**，5 种标记全部退化成 no-op。
 * 后果不是"少一点缓存"，而是**整条噪声子树被逐次重算**：
 * <ul>
 *   <li>{@code shift_x}/{@code shift_z} = {@code flat_cache(cache_2d(shift_a/shift_b))}
 *       ⇒ 每次气候采样都重跑 4 octave × 2 PerlinNoise；</li>
 *   <li>{@code overworld/offset} = {@code flat_cache(cache_2d(... 大陆性/侵蚀度样条 ...))}
 *       ⇒ {@code depth} 参数每次重跑整棵样条树。</li>
 * </ul>
 * JFR 实测（优化前）：{@code generateBase} 的 **38.4%** 在 {@code ShiftNoise.compute}、
 * 72.1% 在 {@code MultiNoiseBiomeSource.getBiome}。而一个区块要采 1536 次气候
 * （原版 {@code LevelChunkSection.fillBiomes} 也是 4×4×4×24 = 1536，次数没错），
 * 其中 (x,z) 只有 16 组 —— 缓存本该把重算压到 1/96。
 *
 * <p>★ 语义（逐项对齐原版 {@code NoiseChunk.wrapNew}）：
 * <table border="1">
 *   <tr><th>类型</th><th>缓存键</th></tr>
 *   <tr><td>FLAT_CACHE</td><td>(x, z) —— 沿 y 恒定</td></tr>
 *   <tr><td>CACHE2D</td><td>(x, z)</td></tr>
 *   <tr><td>CACHE_ONCE</td><td>(x, y, z)</td></tr>
 *   <tr><td>CACHE_ALL_IN_CELL</td><td>(x&gt;&gt;2, y&gt;&gt;2, z&gt;&gt;2)</td></tr>
 *   <tr><td>INTERPOLATED</td><td>不在此处缓存（由 {@code NoiseChunk} 的插值器负责）</td></tr>
 * </table>
 *
 * <p>★★ 线程安全：密度函数树是**每个维度一份、被多个线程共享**的单例
 * （{@code WorldManager} 会在非 tick 线程上生成区块）。所以缓存必须**每线程一份** ——
 * 用 {@code ThreadLocal} 的按槽位数组，绝不能用可变字段（那会出现
 * "读到别人算的值"的竞态，产出错误地形）。
 */
public final class Marker implements DensityFunction {
    public enum Type {
        INTERPOLATED, FLAT_CACHE, CACHE2D, CACHE_ONCE, CACHE_ALL_IN_CELL;
        public final String name = name().toLowerCase(java.util.Locale.ROOT);
    }

    /** 【P1-14 开关】`-Dcharun.legacyDensityCache=true` 复现旧行为（纯透传），用于 A/B 与红测。 */
    private static final boolean CACHE_ENABLED =
            !Boolean.getBoolean("charun.legacyDensityCache");

    private static final java.util.concurrent.atomic.AtomicInteger NEXT_SLOT =
            new java.util.concurrent.atomic.AtomicInteger();

    private static final ThreadLocal<SlotCache> CACHE = ThreadLocal.withInitial(SlotCache::new);
    private static final ThreadLocal<int[]> KEY = ThreadLocal.withInitial(() -> new int[3]);

    /** 每线程一份的按槽位缓存（槽位 = Marker 实例序号，构造期分配、之后不变）。 */
    private static final class SlotCache {
        int[] kx = new int[256];
        int[] ky = new int[256];
        int[] kz = new int[256];
        double[] val = new double[256];
        boolean[] ok = new boolean[256];

        void ensure(int slot) {
            int need = slot + 1;
            if (need <= ok.length) return;
            int cap = ok.length;
            while (cap < need) cap <<= 1;
            kx = java.util.Arrays.copyOf(kx, cap);
            ky = java.util.Arrays.copyOf(ky, cap);
            kz = java.util.Arrays.copyOf(kz, cap);
            val = java.util.Arrays.copyOf(val, cap);
            ok = java.util.Arrays.copyOf(ok, cap);
        }
    }

    private final Type type;
    private final DensityFunction wrapped;
    private final int slot;

    public Marker(Type type, DensityFunction wrapped) {
        this.type = type;
        this.wrapped = wrapped;
        this.slot = NEXT_SLOT.getAndIncrement();
    }

    public Type type() { return type; }
    public DensityFunction wrapped() { return wrapped; }

    @Override
    public double compute(FunctionContext ctx) {
        // INTERPOLATED 的插值由 NoiseChunk 的 NoiseInterpolator 负责，这里不能提前定值
        if (!CACHE_ENABLED || type == Type.INTERPOLATED) return wrapped.compute(ctx);
        int x = ctx.blockX(), y = ctx.blockY(), z = ctx.blockZ();
        int kx, ky, kz;
        switch (type) {
            case FLAT_CACHE, CACHE2D -> { kx = x; ky = 0; kz = z; }
            case CACHE_ALL_IN_CELL -> { kx = x >> 2; ky = y >> 2; kz = z >> 2; }
            default -> { kx = x; ky = y; kz = z; }
        }
        SlotCache c = CACHE.get();
        c.ensure(slot);
        if (c.ok[slot] && c.kx[slot] == kx && c.ky[slot] == ky && c.kz[slot] == kz) {
            return c.val[slot];
        }
        double v = wrapped.compute(ctx);
        c.kx[slot] = kx;
        c.ky[slot] = ky;
        c.kz[slot] = kz;
        c.val[slot] = v;
        c.ok[slot] = true;
        return v;
    }

    @Override public void fillArray(double[] array, ContextProvider provider) { wrapped.fillArray(array, provider); }

    @Override public DensityFunction mapAll(Visitor visitor) {
        return visitor.apply(new Marker(type, wrapped.mapAll(visitor)));
    }

    @Override public double minValue() { return wrapped.minValue(); }
    @Override public double maxValue() { return wrapped.maxValue(); }
}
