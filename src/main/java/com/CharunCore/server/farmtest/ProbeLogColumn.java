package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;
import java.util.TreeMap;

/** 矿井原木柱的**长度分布**：真值 vs 我方。用法：ProbeLogColumn [n] [start] */
public final class ProbeLogColumn {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 32;
        int start = args.length > 1 ? Integer.parseInt(args[1]) : -32;
        File region = new File("../tmp-truth/world/region");
        if (!region.isDirectory()) region = new File("tmp-truth/world/region");
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        int log = BlockStateHelper.getDefault("oak_log");
        // 长度 -> [真值计数, 我方计数]
        Map<Integer, long[]> hist = new TreeMap<>();
        long tTotal = 0, oTotal = 0;
        int loaded = 0;

        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth = decode(tn);
                if (truth == null) continue;
                Chunk ours = gen.generate(cx, cz);
                loaded++;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        for (int y = -64; y < 200; y++) {
                            // 我方
                            if (ours.getBlock(lx, y, lz) == log) {
                                // 只统计柱底（下方不是 oak_log）
                                if (ours.getBlock(lx, y - 1, lz) != log) {
                                    int len = 0;
                                    while (ours.getBlock(lx, y + len, lz) == log && len < 64) len++;
                                    hist.computeIfAbsent(len, k -> new long[2])[1]++;
                                    oTotal += len;
                                }
                            }
                            // 真值
                            int[] sec = truth.get(y >> 4);
                            if (sec == null) continue;
                            if (sec[((y & 15) << 8) | (lz << 4) | lx] != log) continue;
                            int[] below = truth.get((y - 1) >> 4);
                            int bv = below == null ? 0 : below[(((y - 1) & 15) << 8) | (lz << 4) | lx];
                            if (bv == log) continue;
                            int len = 0;
                            for (int k = 0; k < 64; k++) {
                                int[] sc = truth.get((y + k) >> 4);
                                if (sc == null) break;
                                if (sc[(((y + k) & 15) << 8) | (lz << 4) | lx] != log) break;
                                len++;
                            }
                            hist.computeIfAbsent(len, k -> new long[2])[0]++;
                            tTotal += len;
                        }
                    }
                }
            }
        }
        System.out.println("=== 矿井原木柱长度分布（区块 " + n + "x" + n + " 从 " + start + "，载入 " + loaded + "） ===");
        System.out.println("真值 oak_log 总数=" + tTotal + "  我方=" + oTotal);
        System.out.printf("%-8s %10s %10s %10s%n", "柱长", "真值柱数", "我方柱数", "我方/真值");
        hist.forEach((k, v) -> System.out.printf("%-8d %10d %10d %10s%n", k, v[0], v[1],
            v[0] == 0 ? "n/a" : String.format("%.1f%%", 100.0 * v[1] / v[0])));
        System.out.flush();
        System.exit(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = Class.forName("com.CharunCore.server.worldgen.WorldgenParityAudit")
                .getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            return (Map<Integer, int[]>) m.invoke(null, chunk);
        } catch (Throwable t) {
            return null;
        }
    }

    private ProbeLogColumn() {}
}
