package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/** 统计主世界若干区块的 magma_block / lava 数量（末尾显式 exit，避免 JVM 不退出被误判为卡死）。 */
public final class MagmaCount {
    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        // ★ 先看 stateId：如果 magma_block 与常见方块（stone/deepslate）撞号，
        //   客户端会把石头渲染成岩浆块 —— 那是渲染 bug，不是生成 bug。
        System.out.println("stateId: magma_block=" + BlockStateHelper.getDefault("magma_block")
            + " stone=" + BlockStateHelper.getDefault("stone")
            + " deepslate=" + BlockStateHelper.getDefault("deepslate")
            + " lava=" + BlockStateHelper.getDefault("lava")
            + " water=" + BlockStateHelper.getDefault("water")
            + " dirt=" + BlockStateHelper.getDefault("dirt"));
        int r = args.length > 0 ? Integer.parseInt(args[0]) : 3;
        int ox = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        int oz = args.length > 2 ? Integer.parseInt(args[2]) : 0;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        int totalMagma = 0, totalLava = 0;
        java.util.Map<String, Integer> belowTally = new java.util.TreeMap<>();
        for (int cx = ox; cx < ox + r; cx++) {
            for (int cz = oz; cz < oz + r; cz++) {
                var c = gen.generate(cx, cz);
                int magma = 0, lava = 0;
                for (int y = -64; y < 200; y++) {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            String n = BlockStateHelper.getName(c.getBlock(x, y, z));
                            if (n == null) continue;
                            if (n.equals("magma_block")) magma++;
                            else if (n.startsWith("lava")) lava++;
                        }
                    }
                }
                totalMagma += magma;
                totalLava += lava;
                // ★ 统计每个 magma_block 下方是什么方块（定位"浅层 9 倍"的成因：
                //   若大量是 ice，说明 `colHeight(OCEAN_FLOOR)` 把冰面当成了海底）。
                for (int y = -64; y < 200; y++) {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            String n = BlockStateHelper.getName(c.getBlock(x, y, z));
                            if (n == null || !n.equals("magma_block")) continue;
                            String below = BlockStateHelper.getName(c.getBlock(x, y - 1, z));
                            belowTally.merge(below == null ? "air" : below, 1, Integer::sum);
                        }
                    }
                }
                StringBuilder hist = new StringBuilder();
                for (int band = -64; band < 200; band += 16) {
                    int cnt = 0;
                    for (int y = band; y < band + 16 && y < 200; y++)
                        for (int x = 0; x < 16; x++)
                            for (int z = 0; z < 16; z++) {
                                String n = BlockStateHelper.getName(c.getBlock(x, y, z));
                                if (n != null && n.equals("magma_block")) cnt++;
                            }
                    if (cnt > 0) hist.append("y").append(band).append("=").append(cnt).append(" ");
                }
                System.out.println("chunk(" + cx + "," + cz + ") magma=" + magma + " lava=" + lava
                    + (hist.length() > 0 ? "  [" + hist.toString().trim() + "]" : ""));
            }
        }
        System.out.println("magma 下方方块分布（前 12）:");
        belowTally.entrySet().stream()
            .sorted((a4, b4) -> b4.getValue() - a4.getValue())
            .limit(12)
            .forEach(e -> System.out.println("  " + e.getKey() + " = " + e.getValue()));
        System.out.println("合计 " + (r * r) + " 区块: magma=" + totalMagma
            + " (平均 " + String.format("%.1f", (double) totalMagma / (r * r)) + "/区块)"
            + "  lava=" + totalLava + " (平均 " + String.format("%.1f", (double) totalLava / (r * r)) + "/区块)");
        System.out.flush();
        System.exit(0);
    }
}
