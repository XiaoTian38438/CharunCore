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

/**
 * 矿井方块的**来源归因**：按「该格上方第 N 格是否是 planks」等上下文特征聚类，
 * 并统计每区块的分布（判断是"少数区块巨量"还是"普遍轻微超配"）。
 *
 * 用法：ProbeMineshaftAttrib [n] [start]
 */
public final class ProbeMineshaftAttrib {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 16;
        int start = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        File region = new File("../tmp-truth/world/region");
        if (!region.isDirectory()) region = new File("tmp-truth/world/region");
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        int fence = BlockStateHelper.getDefault("oak_fence");
        int log = BlockStateHelper.getDefault("oak_log");
        int planks = BlockStateHelper.getDefault("oak_planks");

        // 我方：fence/log 的上下文特征
        Map<String, Long> fenceCtx = new TreeMap<>();
        Map<String, Long> logCtx = new TreeMap<>();
        // 每区块计数直方图
        Map<Integer, Long> fencePerChunk = new TreeMap<>();
        Map<Integer, Long> logPerChunk = new TreeMap<>();
        // y 直方图（按 8 分桶）
        Map<Integer, Long> fenceY = new TreeMap<>();
        Map<Integer, Long> logY = new TreeMap<>();
        long tf = 0, tl = 0, of = 0, ol = 0;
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
                int myFence = 0, myLog = 0;
                for (int y = -64; y < 200; y++) {
                    int[] sec = null;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int o = ours.getBlock(lx, y, lz);
                            if (o != fence && o != log) continue;
                            // 上下文：上/下/左/右 4 格
                            String up = nm(ours.getBlock(lx, y + 1, lz));
                            String dn = nm(ours.getBlock(lx, y - 1, lz));
                            String ctx = "up=" + up + " dn=" + dn;
                            if (o == fence) {
                                myFence++;
                                fenceCtx.merge(ctx, 1L, Long::sum);
                                fenceY.merge(y / 8, 1L, Long::sum);
                            } else {
                                myLog++;
                                logCtx.merge(ctx, 1L, Long::sum);
                                logY.merge(y / 8, 1L, Long::sum);
                            }
                        }
                    }
                    if (sec != null) { /* unreachable */ }
                }
                fencePerChunk.merge(myFence, 1L, Long::sum);
                logPerChunk.merge(myLog, 1L, Long::sum);
                // 真值总量
                for (int y = -64; y < 200; y++) {
                    int[] sec = truth.get(y >> 4);
                    if (sec == null) continue;
                    for (int lz = 0; lz < 16; lz++)
                        for (int lx = 0; lx < 16; lx++) {
                            int t = sec[((y & 15) << 8) | (lz << 4) | lx];
                            if (t == fence) tf++;
                            else if (t == log) tl++;
                        }
                }
                of += myFence;
                ol += myLog;
            }
        }
        System.out.println("=== 矿井方块归因（区块 " + n + "x" + n + " 从 " + start + "，载入 " + loaded + "） ===");
        System.out.println("oak_fence: 真值=" + tf + " 我方=" + of);
        System.out.println("oak_log  : 真值=" + tl + " 我方=" + ol);
        System.out.println("--- 我方 oak_fence 上下文（上/下，前 8） ---");
        fenceCtx.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(8).forEach(e -> System.out.println("   " + e.getKey() + " : " + e.getValue()));
        System.out.println("--- 我方 oak_log 上下文（上/下，前 8） ---");
        logCtx.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(8).forEach(e -> System.out.println("   " + e.getKey() + " : " + e.getValue()));
        System.out.println("--- 我方 y 分桶（*8） fence ---");
        fenceY.forEach((k, v) -> System.out.println("   y[" + (k * 8) + ".." + (k * 8 + 7) + "] : " + v));
        System.out.println("--- 我方 y 分桶（*8） log ---");
        logY.forEach((k, v) -> System.out.println("   y[" + (k * 8) + ".." + (k * 8 + 7) + "] : " + v));
        System.out.println("--- 每区块 fence 数 -> 区块数（前 10） ---");
        fencePerChunk.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(10).forEach(e -> System.out.println("   " + e.getKey() + " 个/区块 : " + e.getValue() + " 区块"));
        System.out.println("--- 每区块 log 数 -> 区块数（前 10） ---");
        logPerChunk.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(10).forEach(e -> System.out.println("   " + e.getKey() + " 个/区块 : " + e.getValue() + " 区块"));
        System.out.flush();
        System.exit(0);
    }

    private static String nm(int st) {
        String s = BlockStateHelper.getName(st);
        if (s == null) return st == 0 ? "air" : ("state#" + st);
        return s.contains("[") ? s.substring(0, s.indexOf('[')) : s;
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

    private ProbeMineshaftAttrib() {}
}
