package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 群系对拍：真值 DIM0 的 biome（NBT `biomes`）vs 我方 endBiome/colBiome 计算。
 *
 * <p>用法：{@code ProbeBiomeParity [n=16] [start=0]}
 */
public final class ProbeBiomeDiff {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 16;
        int start = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        Map<String, long[]> hist = new TreeMap<>();   // [truth, ours, mismatch]
        long total = 0, mismatch = 0;
        int loaded = 0;
        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                int[] truth = decodeBiomes(tn);
                if (truth == null) continue;
                loaded++;
                // 我方：生成的 Chunk 自带 4×4×4 群系（`getBiome(qx,qy,qz)`，索引 (qy<<4)|(qz<<2)|qx）
                com.CharunCore.server.world.chunk.Chunk ours = gen.generate(cx, cz);
                for (int qy = 0; qy < 4; qy++) {
                    for (int qz = 0; qz < 4; qz++) {
                        for (int qx = 0; qx < 4; qx++) {
                            int tb = truth[(qy << 4) | (qz << 2) | qx];
                            int ob = ours.getBiome(qx, qy, qz);
                            String tn2 = RegistryHelper.biomeIdToName(tb);
                            String on = RegistryHelper.biomeIdToName(ob);
                            total++;
                            if (tb != ob) mismatch++;
                            long[] e = hist.computeIfAbsent(tn2 + " -> " + on, k -> new long[3]);
                            e[0]++;
                            if (tb != ob) e[2]++;
                        }
                    }
                }
            }
        }
        System.out.println("=== 群系对拍 (区块 " + n + "x" + n + " 从 " + start + " 起) ===");
        System.out.println("载入 full 区块=" + loaded + " 采样点=" + total + " 不一致=" + mismatch
            + " (" + String.format("%.2f%%", 100.0 * mismatch / Math.max(1, total)) + ")");
        System.out.println("--- 真值群系 -> 我方群系（按不一致数排序，前 20） ---");
        hist.entrySet().stream()
            .filter(e -> e.getValue()[2] > 0)
            .sorted((a, b) -> Long.compare(b.getValue()[2], a.getValue()[2]))
            .limit(20)
            .forEach(e -> System.out.println("  " + e.getKey() + "  次数=" + e.getValue()[0]
                + " 不一致=" + e.getValue()[2]));
        System.out.println("--- 一致的群系（前 10） ---");
        hist.entrySet().stream()
            .filter(e -> e.getValue()[2] == 0)
            .sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]))
            .limit(10)
            .forEach(e -> System.out.println("  " + e.getKey() + "  次数=" + e.getValue()[0]));
        System.out.flush();
        System.exit(0);
    }

    /** 真值 NBT 的 biomes：palette(int[]) + data(long[])，4×4×4 = 64 项/区块。 */
    private static int[] decodeBiomes(NbtMap chunk) {
        try {
            Object biomes = chunk.get("biomes");
            if (biomes instanceof NbtMap bm) {
                Object pal = bm.get("palette");
                Object data = bm.get("data");
                if (!(pal instanceof java.util.List<?> pl) || !(data instanceof long[] dl)) return null;
                int[] palette = new int[pl.size()];
                for (int i = 0; i < pl.size(); i++) {
                    Object o = pl.get(i);
                    palette[i] = o instanceof Number num ? num.intValue() : 0;
                }
                int[] out = new int[64];
                for (int i = 0; i < 64; i++) {
                    int perLong = 64 / dl.length;
                    int bitIdx = i % perLong;
                    int shift = bitIdx * 3;
                    long word = dl[i / perLong];
                    int idx = (int) ((word >>> shift) & 0x7L);
                    out[i] = palette[Math.min(idx, palette.length - 1)];
                }
                return out;
            }
        } catch (Throwable t) {
            System.out.println("decodeBiomes 失败: " + t);
        }
        return null;
    }

    private static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private ProbeBiomeDiff() {}
}
