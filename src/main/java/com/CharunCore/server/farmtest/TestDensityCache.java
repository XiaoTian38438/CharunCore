package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.density.DensityFunction;
import com.CharunCore.server.worldgen.density.functions.Marker;

/**
 * 【P1-14 性能】{@link Marker} 的 4 种缓存语义是否**真的生效**。
 *
 * <p>★★ 这条用例的判据不是"值对不对"（缓存是语义透明的，值永远一样），
 * 而是**被包裹的函数实际被调用了多少次**。旧实现是纯透传 ⇒ 每次调用都算一次，
 * 用例必 FAIL；这正是 A6 要求的"红测要有判别力"。
 *
 * <p>现实背景：`shift_x` = {@code flat_cache(cache_2d(shift_a))}，
 * 一个区块 1536 次气候采样里 (x,z) 只有 16 组 ⇒ 期望把重算压到 1/96。
 */
public final class TestDensityCache {

    /** 计数用的叶节点。 */
    private static final class Counter implements DensityFunction {
        int calls;
        @Override public double compute(FunctionContext ctx) { calls++; return 42.5; }
        @Override public void fillArray(double[] array, ContextProvider provider) {
            for (int i = 0; i < array.length; i++) array[i] = compute(provider.forIndex(i));
        }
        @Override public DensityFunction mapAll(Visitor visitor) { return this; }
        @Override public double minValue() { return -1.0; }
        @Override public double maxValue() { return 1.0; }
    }

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);

        // ── A FLAT_CACHE：同一 (x,z) 扫 96 个 y ⇒ 只算 1 次 ──
        Counter c1 = new Counter();
        Marker m1 = new Marker(Marker.Type.FLAT_CACHE, c1);
        for (int y = -64; y < 320; y++) m1.compute(new DensityFunction.SinglePointContext(100, y, 200));
        h.expect("★A FLAT_CACHE 扫 96 个 y 后叶节点被算 " + c1.calls + " 次（应 1）", c1.calls == 1);

        // ── B CACHE2D：同上，键也是 (x,z) ──
        Counter c2 = new Counter();
        Marker m2 = new Marker(Marker.Type.CACHE2D, c2);
        for (int y = -64; y < 320; y++) m2.compute(new DensityFunction.SinglePointContext(100, y, 200));
        h.expect("★B CACHE2D 扫 96 个 y 后叶节点被算 " + c2.calls + " 次（应 1）", c2.calls == 1);

        // ── C CACHE_ONCE：键含 y ⇒ 每个 y 各算一次 ──
        Counter c3 = new Counter();
        Marker m3 = new Marker(Marker.Type.CACHE_ONCE, c3);
        for (int y = -64; y < 32; y++) m3.compute(new DensityFunction.SinglePointContext(100, y, 200));
        h.expect("★C CACHE_ONCE 扫 96 个 y 后叶节点被算 " + c3.calls + " 次（应 96）", c3.calls == 96);

        // ── D CACHE_ALL_IN_CELL：同一 4³ 单元内 64 次 ⇒ 只算 1 次 ──
        Counter c4 = new Counter();
        Marker m4 = new Marker(Marker.Type.CACHE_ALL_IN_CELL, c4);
        for (int dx = 0; dx < 4; dx++)
            for (int dy = 0; dy < 4; dy++)
                for (int dz = 0; dz < 4; dz++)
                    m4.compute(new DensityFunction.SinglePointContext(8 + dx, 8 + dy, 8 + dz));
        h.expect("★D CACHE_ALL_IN_CELL 同单元 64 次后叶节点被算 " + c4.calls + " 次（应 1）", c4.calls == 1);

        // ── E INTERPOLATED 必须保持透传（插值由 NoiseChunk 负责）──
        Counter c5 = new Counter();
        Marker m5 = new Marker(Marker.Type.INTERPOLATED, c5);
        for (int y = 0; y < 8; y++) m5.compute(new DensityFunction.SinglePointContext(1, y, 1));
        h.expect("★E INTERPOLATED 8 次调用叶节点被算 " + c5.calls + " 次（应 8，不得提前定值）",
                c5.calls == 8);

        // ── F 值不变：命中缓存返回的仍是叶节点的值 ──
        h.expect("★F 缓存命中返回值不变（" + m1.compute(
                new DensityFunction.SinglePointContext(100, 0, 200)) + "，应 42.5）",
                m1.compute(new DensityFunction.SinglePointContext(100, 0, 200)) == 42.5);

        // ── G 换 (x,z) 必须重算 ──
        int before = c1.calls;
        m1.compute(new DensityFunction.SinglePointContext(101, 0, 200));
        h.expect("★G 换 x 后必须重算（" + before + " → " + c1.calls + "）", c1.calls == before + 1);

        h.report("P1-14 密度函数缓存语义");
    }

    private TestDensityCache() { }
}
