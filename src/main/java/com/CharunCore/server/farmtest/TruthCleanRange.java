package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * ★ 逐区块标注真值可信度（#46 前置）。
 *
 * <p>{@link TruthBaselineCheck} 已证明整档被人工改造，但污染并非均匀分布 ——
 * 部分区块是干净的原版生成结果。逐区块跑一次即可圈出"可用于相似度基准"的矩形范围，
 * 避免因为几个坏区块就否掉整份数据（也避免误用被污染的区块得出错误结论）。
 */
public final class TruthCleanRange {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int max = args.length > 0 ? Integer.parseInt(args[0]) : 32;
        String dir = args.length > 1 ? args[1] : "tmp-truth/world";
        File region = new File(dir + "/region");

        int minCleanCx = Integer.MAX_VALUE, maxCleanCx = Integer.MIN_VALUE;
        int minCleanCz = Integer.MAX_VALUE, maxCleanCz = Integer.MIN_VALUE;
        int clean = 0, dirty = 0, missing = 0;

        System.out.println("逐区块可信度 (D=干净, X=污染, .=未采样):");
        for (int cz = 0; cz < max; cz++) {
            StringBuilder row = new StringBuilder();
            for (int cx = 0; cx < max; cx++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) { row.append('.'); missing++; continue; }
                long bad = 0, total = 0;
                Map<Integer, int[]> truth = decode(tn);
                for (int y = DimensionType.OVERWORLD.minY; y < 320; y++) {
                    int[] sec = truth.get(y >> 4);
                    if (sec == null) continue;
                    for (int idx = 0; idx < 4096; idx++) {
                        String n = strip(BlockStateHelper.getName(sec[idx]));
                        if (n == null || n.isEmpty()) continue;
                        total++;
                        if (TruthBaselineCheck.isImpossibleByWorldGen(n)) bad++;
                    }
                }
                if (total == 0) { row.append('?'); continue; }
                // 判据：可疑方块占比超过 0.1% 即视为污染（自然生成绝不该出现这些）
                if (bad * 1000L > total) {
                    row.append('X'); dirty++;
                } else {
                    row.append('D'); clean++;
                    minCleanCx = Math.min(minCleanCx, cx); maxCleanCx = Math.max(maxCleanCx, cx);
                    minCleanCz = Math.min(minCleanCz, cz); maxCleanCz = Math.max(maxCleanCz, cz);
                }
            }
            System.out.printf("z=%-3d %s%n", cz, row);
        }

        System.out.printf("干净=%d  污染=%d  未采样=%d%n", clean, dirty, missing);
        if (clean == 0) {
            System.out.println("=> 没有干净区块, 整份存档不可用。");
        } else {
            System.out.printf("=> 可用干净范围: chunkX %d..%d, chunkZ %d..%d (%d 个区块)%n",
                minCleanCx, maxCleanCx, minCleanCz, maxCleanCz, clean);
            System.out.printf("   => 相似度诊断应只采样该范围, 且建议取内缩矩形避开边缘过渡区。");
        }
        System.out.flush();
        System.exit(0);
    }

    private static String strip(String s) {
        if (s == null) return "";
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod(
                "decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private TruthCleanRange() {}
}