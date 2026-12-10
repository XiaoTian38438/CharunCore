package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

/**
 * #112 诊断：`Biome` 放置修饰器看到的三维群系 vs 区块里存的群系。
 *
 * <p>动机：`large_fern` 只有真值 61%，但**每次调用的株数是对的**（我方 12.3 / 真值 12.1），
 * 差的是**调用次数**（我方 18 / 真值约 28.8）。调用次数被 `rarity_filter(5)` 与
 * `biome` 过滤器两道门卡住，若 `biomeIdAt(x,y,z)` 在地表高度返回了错的群系，
 * 就会系统性地**误杀所有特征**（`seagrass` 76.6%、`tall_seagrass` 80.1%、
 * `large_fern` 61.2% 都可能是同一个根因）。
 *
 * <p>用法：{@code ProbeBiomeAt [chunks=6] [seed=1234567]}
 */
public final class ProbeBiomeAt {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = -n;

        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);

        long total = 0, same = 0;
        java.util.Map<String, Integer> pair = new java.util.TreeMap<>();
        java.util.Map<String, Integer> chunkBiome = new java.util.TreeMap<>();

        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                Chunk c = gen.generate(cx, cz);
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int surfY = Integer.MIN_VALUE;
                        for (int y = 200; y >= -64; y--) {
                            if (c.getBlock(lx, y, lz) != 0) { surfY = y; break; }
                        }
                        if (surfY == Integer.MIN_VALUE) continue;
                        int wx = (cx << 4) + lx, wz = (cz << 4) + lz;
                        int fromChunk = c.getBiome(lx, surfY, lz);
                        int fromFeatures = gen.featureBiomeAt(wx, surfY, wz);
                        total++;
                        String a = shortName(fromChunk), b = shortName(fromFeatures);
                        chunkBiome.merge(a, 1, Integer::sum);
                        if (fromChunk == fromFeatures) same++;
                        else pair.merge(a + " -> " + b, 1, Integer::sum);
                    }
                }
            }
        }

        System.out.println("=== Biome 修饰器 vs 区块群系（地表列，" + n + "x" + n + " 区块）===");
        System.out.printf("  采样列=%d  一致=%d (%.2f%%)%n",
            total, same, total == 0 ? 0.0 : 100.0 * same / total);
        System.out.println("--- 区块里的群系分布 ---");
        for (var e : chunkBiome.entrySet()) {
            System.out.printf("  %-28s %7d%n", e.getKey(), e.getValue());
        }
        System.out.println("--- 不一致的组合（区块 -> 特征管线）---");
        int shown = 0;
        for (var e : pair.entrySet()) {
            if (shown++ >= 20) { System.out.println("  ..."); break; }
            System.out.printf("  %-52s %7d%n", e.getKey(), e.getValue());
        }
        System.out.flush();
        System.exit(0);
    }

    private static String shortName(int id) {
        String n = RegistryHelper.biomeIdToName(id);
        if (n == null) return "#" + id;
        return n.startsWith("minecraft:") ? n.substring(10) : n;
    }

    private ProbeBiomeAt() {}
}
