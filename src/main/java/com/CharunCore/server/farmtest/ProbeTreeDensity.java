package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;
import java.util.TreeMap;

/**
 * 树密度对拍：按**列群系**统计 真值 vs 我方 的树干数量。
 *
 * <p>用法：{@code ProbeTreeDensity [n=16] [start=0]}
 */
public final class ProbeTreeDensity {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 16;
        int start = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        File region = new File("../tmp-truth/world/region");
        if (!region.isDirectory()) region = new File("tmp-truth/world/region");
        DensityRouterChunkGenerator.JSON_VEG = false;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        // biome -> [truthLogs, ourLogs, truthChunks, ourChunks]
        Map<String, long[]> byBiome = new TreeMap<>();
        Map<Integer, long[]> colCount = new TreeMap<>();   // biomeId -> [列数]
        int oak = BlockStateHelper.getDefault("oak_log");
        int spruce = BlockStateHelper.getDefault("spruce_log");
        int birch = BlockStateHelper.getDefault("birch_log");

        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Chunk ours = gen.generate(cx, cz);
                // ★ 每区块只 decode 一次真值（旧版每格都反射 decode 整个区块 ⇒ 1700 万次）
                Map<Integer, int[]> truth = decodeOnce(tn);
                if (truth == null) continue;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int tsy = topSolidY(ours, lx, lz);
                        int bi = ours.getBiome(lx, Math.max(tsy, 63), lz);
                        colCount.computeIfAbsent(bi, k -> new long[1])[0]++;
                        long myLogs = 0, truthLogs = 0;
                        // 树只可能在地表附近：扫 y 40..140 足够（且快 5 倍）
                        for (int y = 40; y < 140; y++) {
                            int o = ours.getBlock(lx, y, lz);
                            if (o == oak || o == spruce || o == birch) myLogs++;
                            int[] sec = truth.get(y >> 4);
                            if (sec == null) continue;
                            int t = sec[((y & 15) << 8) | (lz << 4) | lx];
                            if (t == oak || t == spruce || t == birch) truthLogs++;
                        }
                        String bn = RegistryHelper.biomeIdToName(bi);
                        long[] e = byBiome.computeIfAbsent(bn, k -> new long[4]);
                        e[0] += truthLogs;
                        e[1] += myLogs;
                    }
                }
            }
        }
        System.out.println("=== 树密度对拍（按我方列群系，区块 " + n + "x" + n + " 从 " + start + " 起） ===");
        System.out.printf("%-26s %8s %10s %10s %8s%n", "群系", "列数", "真值树干", "我方树干", "我方/真值");
        byBiome.entrySet().stream()
            .sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]))
            .forEach(e -> {
                long t = e.getValue()[0], o = e.getValue()[1];
                System.out.printf("%-26s %8d %10d %10d %8s%n", e.getKey(),
                    colCount.getOrDefault(biomeId(e.getKey()), new long[1])[0], t, o,
                    t == 0 ? "n/a" : String.format("%.0f%%", 100.0 * o / t));
            });
        System.out.flush();
        System.exit(0);
    }

    private static int biomeId(String name) {
        return com.CharunCore.server.utils.RegistryHelper.biomeNameToId(name);
    }

    private static int topSolidY(Chunk c, int lx, int lz) {
        for (int y = 319; y >= -64; y--) if (c.getBlock(lx, y, lz) != 0) return y;
        return 63;
    }

    /** 每区块只解码一次真值方块（复用 {@code WorldgenParityAudit.decode}）。 */
    @SuppressWarnings("unchecked")
    private static Map<Integer, int[]> decodeOnce(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = Class.forName(
                "com.CharunCore.server.worldgen.WorldgenParityAudit")
                .getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            return (Map<Integer, int[]>) m.invoke(null, chunk);
        } catch (Throwable t) {
            return null;
        }
    }

    private ProbeTreeDensity() {}
}
