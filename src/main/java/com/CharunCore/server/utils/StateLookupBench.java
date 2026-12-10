package com.CharunCore.server.utils;

import java.util.TreeMap;

/**
 * 【性能】stateId 查找的微基准：直接数组 O(1) vs TreeMap.floorEntry（O(log n) + 装箱）。
 *
 * <p>动机：JFR 显示区块生成的 {@code computeTopSolidY} 逐列调用
 * {@code BlockStateHelper.getName(stateId)}，而旧实现走 TreeMap.floorEntry，
 * {@code TreeMap.getFloorEntry} 独占约 3.1% 的生成时间。本基准用与真实一致的
 * 数据分布（1166 个方块、stateId 0..29670 连续区间）量化两种实现的差距。
 */
public final class StateLookupBench {

    public static void main(String[] args) {
        // 构造与真实一致的分布：1166 个方块，stateId 连续铺满 0..29670
        int nBlocks = 1166;
        int total = 29671;
        Object[] arr = new Object[total];
        TreeMap<Integer, Object> map = new TreeMap<>();
        int per = total / nBlocks;
        int idx = 0;
        Object lastBd = null;
        for (int i = 0; i < nBlocks; i++) {
            int min = idx;
            int max = Math.min(total - 1, idx + per - 1);
            Object bd = new Object();
            for (int s = min; s <= max; s++) arr[s] = bd;
            map.put(min, bd);
            lastBd = bd;
            idx = max + 1;
        }
        // 补齐尾部（真实数据里 stateId 是连续铺满的，没有空洞）
        for (int s = idx; s < total; s++) arr[s] = lastBd;

        // 模拟 computeTopSolidY 的访问：从高位往下扫，命中一个地表方块后停止
        // 简化：随机 30 万次 stateId 查找（覆盖全区间）
        int N = 300_000;
        int[] keys = new int[N];
        java.util.Random r = new java.util.Random(42);
        for (int i = 0; i < N; i++) keys[i] = r.nextInt(total);

        // 预热
        for (int w = 0; w < 3; w++) { runArr(arr, keys); runMap(map, keys); }

        long t1 = System.nanoTime();
        long s1 = runArr(arr, keys);
        long t2 = System.nanoTime();
        long s2 = runMap(map, keys);
        long t3 = System.nanoTime();

        double arrNs = (t2 - t1) / (double) N;
        double mapNs = (t3 - t2) / (double) N;
        System.out.printf("数组 O(1)      : %.1f ns/次  (checksum=%d)%n", arrNs, s1);
        System.out.printf("TreeMap.floorEntry: %.1f ns/次  (checksum=%d)%n", mapNs, s2);
        System.out.printf("加速比: %.2fx%n", mapNs / arrNs);
        System.out.println(s1 == s2 ? "两实现结果一致 ✓" : "结果不一致 ✗");
    }

    private static long runArr(Object[] arr, int[] keys) {
        long s = 0;
        for (int k : keys) { Object o = arr[k]; if (o != null) s += System.identityHashCode(o); }
        return s;
    }

    private static long runMap(TreeMap<Integer, Object> map, int[] keys) {
        long s = 0;
        for (int k : keys) {
            java.util.Map.Entry<Integer, Object> e = map.floorEntry(k);
            if (e != null) s += System.identityHashCode(e.getValue());
        }
        return s;
    }
}
