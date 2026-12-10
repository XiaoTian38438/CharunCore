package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.TreeMap;

/**
 * 「我方是 grass_block 但真值不是」的格子归因：按真值方块名 + 群系 + y 分层统计。
 *
 * <p>用法：{@code ProbeGrassLoss [n=16] [start=0]}
 */
public final class ProbeGrassLoss {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 16;
        int start = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        File region = new File("../tmp-truth/world/region");
        if (!region.isDirectory()) region = new File("tmp-truth/world/region");
        DensityRouterChunkGenerator.JSON_VEG = false;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        int grass = BlockStateHelper.getDefault("grass_block");
        Map<String, Long> byTruthBlock = new TreeMap<>();
        Map<String, Long> byBiome = new TreeMap<>();
        Map<Integer, Long> byY = new TreeMap<>();
        Map<String, Long> belowUs = new TreeMap<>();
        long truthGrass = 0, oursGrass = 0, extra = 0, missing = 0;

        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth = decode(tn);
                if (truth == null) continue;
                Chunk ours = gen.generate(cx, cz);
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int tsy = topSolidY(ours, lx, lz);
                        String bn = RegistryHelper.biomeIdToName(
                            ours.getBiome(lx, Math.max(tsy, 63), lz));
                        for (int y = 40; y < 140; y++) {
                            int o = ours.getBlock(lx, y, lz);
                            int[] sec = truth.get(y >> 4);
                            int t = sec == null ? 0 : sec[((y & 15) << 8) | (lz << 4) | lx];
                            if (t == grass) truthGrass++;
                            if (o == grass) oursGrass++;
                            if (o == grass && t != grass) {
                                extra++;
                                byTruthBlock.merge(name(t), 1L, Long::sum);
                                byBiome.merge(bn, 1L, Long::sum);
                                byY.merge(y, 1L, Long::sum);
                                belowUs.merge(name(ours.getBlock(lx, y - 1, lz)), 1L, Long::sum);
                            }
                            if (t == grass && o != grass) missing++;
                        }
                    }
                }
            }
        }
        System.out.println("=== grass_block 归因（区块 " + n + "x" + n + " 从 " + start + " 起） ===");
        System.out.println("真值 grass=" + truthGrass + " 我方 grass=" + oursGrass
            + " 我方多出=" + extra + " 我方缺失=" + missing);
        System.out.println("--- 我方 grass 而真值是（前 12） ---");
        byTruthBlock.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(12).forEach(e -> System.out.println("  真值=" + e.getKey() + " : " + e.getValue()));
        System.out.println("--- 我方 grass 下方的方块（前 8） ---");
        belowUs.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(8).forEach(e -> System.out.println("  " + e.getKey() + " : " + e.getValue()));
        System.out.println("--- 按群系（前 8） ---");
        byBiome.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(8).forEach(e -> System.out.println("  " + e.getKey() + " : " + e.getValue()));
        System.out.println("--- 按 y（前 10） ---");
        byY.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(10).forEach(e -> System.out.println("  y=" + e.getKey() + " : " + e.getValue()));
        System.out.flush();
        System.exit(0);
    }

    private static String name(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return st == 0 ? "air" : ("state#" + st);
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private static int topSolidY(Chunk c, int lx, int lz) {
        for (int y = 319; y >= -64; y--) if (c.getBlock(lx, y, lz) != 0) return y;
        return 63;
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            Method m = WorldgenParityAudit.class.getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            return (Map<Integer, int[]>) m.invoke(null, chunk);
        } catch (Exception e) {
            return null;
        }
    }

    private ProbeGrassLoss() {}
}
