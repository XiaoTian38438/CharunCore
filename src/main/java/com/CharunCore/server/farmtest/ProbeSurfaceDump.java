package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** dump 我方各群系的地表方块分布（找 grass_block 从哪来）。 */
public final class ProbeSurfaceDump {
    public static void main(String[] args) {
        BlockStateHelper.init();
        DensityRouterChunkGenerator.JSON_VEG = false;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        // biomeId -> surfaceBlock -> count
        Map<Integer, Map<String, Long>> byBiome = new TreeMap<>();
        for (int cx = 0; cx < 8; cx++) {
            for (int cz = 0; cz < 8; cz++) {
                Chunk c = gen.generate(cx, cz);
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int tsy = topSolidY(c, lx, lz);
                        int bi = c.getBiome(lx, Math.max(tsy, 63), lz);
                        String bn = name(c.getBlock(lx, tsy, lz));
                        byBiome.computeIfAbsent(bi, k -> new TreeMap<>()).merge(bn, 1L, Long::sum);
                    }
                }
            }
        }
        System.out.println("=== 我方地表方块分布（按群系，区块 8x8） ===");
        byBiome.forEach((bi, m) -> {
            String nm = RegistryHelper.biomeIdToName(bi);
            long tot = m.values().stream().mapToLong(Long::longValue).sum();
            StringBuilder sb = new StringBuilder();
            m.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(5).forEach(e -> sb.append(e.getKey()).append('=').append(e.getValue())
                    .append(String.format("(%.0f%%)", 100.0 * e.getValue() / tot)).append(' '));
            System.out.printf("  %-30s (id=%d) 共%d列 : %s%n", nm, bi, tot, sb);
        });

        // ── 真值侧：同样口径 ──
        java.io.File region = new java.io.File("../tmp-truth/world/region");
        if (!region.isDirectory()) region = new java.io.File("tmp-truth/world/region");
        if (region.isDirectory()) {
            Map<Integer, Map<String, Long>> truthByBiome = new TreeMap<>();
            for (int cx = 0; cx < 8; cx++) {
                for (int cz = 0; cz < 8; cz++) {
                    org.cloudburstmc.nbt.NbtMap tn =
                        com.CharunCore.server.world.AnvilManager.loadChunkNbt(region, cx, cz);
                    if (tn == null) continue;
                    Object st = tn.get("Status");
                    if (st == null || !st.toString().endsWith("full")) continue;
                    java.util.Map<Integer, int[]> blocks = decode(tn);
                    if (blocks == null) continue;
                    Chunk ours = gen.generate(cx, cz);
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int tsy = topSolidY(ours, lx, lz);
                            int bi = ours.getBiome(lx, Math.max(tsy, 63), lz);
                            int[] sec = blocks.get(tsy >> 4);
                            if (sec == null) continue;
                            int t = sec[((tsy & 15) << 8) | (lz << 4) | lx];
                            truthByBiome.computeIfAbsent(bi, k -> new TreeMap<>())
                                .merge(name(t), 1L, Long::sum);
                        }
                    }
                }
            }
            System.out.println("=== 真值地表方块分布（按我方群系，同口径） ===");
            truthByBiome.forEach((bi, m) -> {
                String nm = RegistryHelper.biomeIdToName(bi);
                long tot = m.values().stream().mapToLong(Long::longValue).sum();
                StringBuilder sb = new StringBuilder();
                m.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                    .limit(5).forEach(e -> sb.append(e.getKey()).append('=').append(e.getValue())
                        .append(String.format("(%.0f%%)", 100.0 * e.getValue() / tot)).append(' '));
                System.out.printf("  %-30s (id=%d) 共%d列 : %s%n", nm, bi, tot, sb);
            });
        }
        System.out.flush();
        System.exit(0);
    }

    private static String name(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return st == 0 ? "air" : ("state#" + st);
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<Integer, int[]> decode(org.cloudburstmc.nbt.NbtMap chunk) {
        try {
            java.lang.reflect.Method m = Class.forName(
                "com.CharunCore.server.worldgen.WorldgenParityAudit")
                .getDeclaredMethod("decode", org.cloudburstmc.nbt.NbtMap.class);
            m.setAccessible(true);
            return (java.util.Map<Integer, int[]>) m.invoke(null, chunk);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int topSolidY(Chunk c, int lx, int lz) {
        for (int y = 319; y >= -64; y--) if (c.getBlock(lx, y, lz) != 0) return y;
        return 63;
    }

    private ProbeSurfaceDump() {}
}
