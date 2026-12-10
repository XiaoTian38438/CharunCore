package com.CharunCore.server.worldgen.biome;

import com.CharunCore.server.worldgen.density.NoiseRouter;

public class MultiNoiseBiomeSource {

    private final Climate.ParameterList<Integer> parameters;

    public MultiNoiseBiomeSource() {
        this.parameters = new Climate.ParameterList<>(OverworldBiomeBuilder.buildParameters());
    }

    public Climate.Sampler createSampler(NoiseRouter router) {
        return new Climate.Sampler(
            router.temperature(),
            router.vegetation(),
            router.continents(),
            router.erosion(),
            router.depth(),
            router.ridges()
        );
    }

    public int getBiome(Climate.TargetPoint target) {
        return parameters.findValue(target);
    }

    /**
     * 【性能】按 quart 坐标缓存的群系查询。
     *
     * <p>{@code Climate.ParameterList.findValue} 目前走的是**暴力最近邻**（RTree 因剪枝 bug 被禁用，
     * 见 Climate.java 注释），每次要对约 1000 条参数点算 fitness。而地表系统
     * （{@code BiomeManager.getBiome}）是**逐方块**查询群系 —— 一个区块就有上万次查询，
     * JFR 采样显示 **78% 的区块生成时间都耗在这里**。
     *
     * <p>群系是位置(quart 坐标)的纯函数，缓存绝对安全。用线程本地直接映射缓存
     * （无锁、无争用），命中后只是两次数组读取。
     */
    private static final int CACHE_BITS = 13;                  // 8192 槽
    private static final int CACHE_SIZE = 1 << CACHE_BITS;
    private static final long EMPTY = Long.MIN_VALUE;

    private static final class Cache {
        final long[] keys = new long[CACHE_SIZE];
        final int[] vals = new int[CACHE_SIZE];
        Cache() { java.util.Arrays.fill(keys, EMPTY); }
    }

    private static final ThreadLocal<Cache> CACHE = ThreadLocal.withInitial(Cache::new);

    /** 【临时诊断】调用计数（Miss = 真正跑了 Climate.Sampler.sample）。 */
    public static final java.util.concurrent.atomic.AtomicLong CALLS =
            new java.util.concurrent.atomic.AtomicLong();
    public static final java.util.concurrent.atomic.AtomicLong MISSES =
            new java.util.concurrent.atomic.AtomicLong();
    /** 【临时诊断】仅 generateBase 内的未命中数（由 IN_BASE 开关）。 */
    public static final java.util.concurrent.atomic.AtomicLong BASE_MISSES =
            new java.util.concurrent.atomic.AtomicLong();
    /**
     * 【性能诊断】"当前线程正在跑 generateBase"标记。
     * ★ 必须按线程：区块生成会被 `WorldManager` 派到非 tick 线程，用静态 volatile
     * 会把别的线程的特征放置也算成 base 的未命中。
     */
    public static final ThreadLocal<boolean[]> IN_BASE = ThreadLocal.withInitial(() -> new boolean[1]);

    public int getBiome(int quartX, int quartY, int quartZ, Climate.Sampler sampler) {
        CALLS.incrementAndGet();
        long key = (((long) (quartX & 0xFFFFFF)) << 32)
                 | (((long) (quartY & 0xFF)) << 24)
                 | (quartZ & 0xFFFFFF);
        Cache c = CACHE.get();
        int slot = (int) (mix(key) & (CACHE_SIZE - 1));
        if (c.keys[slot] == key) return c.vals[slot];
        MISSES.incrementAndGet();
        if (IN_BASE.get()[0]) BASE_MISSES.incrementAndGet();
        int v = getBiome(sampler.sample(quartX, quartY, quartZ));
        c.keys[slot] = key;
        c.vals[slot] = v;
        return v;
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
        z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return z ^ (z >>> 33);
    }
}
