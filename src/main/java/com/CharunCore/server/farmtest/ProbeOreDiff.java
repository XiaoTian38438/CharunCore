package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 逐方块名统计「真值 vs 我方」的 both/onlyT/onlyO/IoU，用来定位
 * 「某种方块整体错位」的问题（矿脉 / ore_* 团块 / 石变体）。
 *
 * <p>用法：{@code ProbeOreDiff [chunks] [blockName ...]}（不带方块名则用内置清单）。
 */
public final class ProbeOreDiff {

    private static final String[] DEFAULT_NAMES = {
        "andesite", "granite", "diorite", "tuff",
        "copper_ore", "iron_ore", "coal_ore", "deepslate_iron_ore",
        "deepslate_copper_ore", "deepslate_coal_ore", "deepslate_gold_ore",
        "deepslate_redstone_ore", "deepslate_diamond_ore", "deepslate_lapis_ore",
        "raw_copper_block", "raw_iron_block", "stone", "deepslate"
    };

    public static void main(String[] args) {
        BlockStateHelper.init();
        int chunks = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        String[] names = args.length > 1
            ? java.util.Arrays.copyOfRange(args, 1, args.length) : DEFAULT_NAMES;

        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值区域缺失"); return; }
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        Map<String, long[]> stat = new LinkedHashMap<>();   // both, onlyT, onlyO
        for (String n : names) stat.put(n, new long[3]);
        // ★ 材质一致率：在「真值为固体」的位置上，方块**名**是否一致
        //   （空气 IoU 看不见石变体/矿石错位，必须单独看这一口径）。
        long solidSame = 0, solidDiff = 0;

        int minY = DimensionType.OVERWORLD.minY;
        int full = 0;
        for (int cx = 0; cx < chunks; cx++) {
            for (int cz = 0; cz < chunks; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                full++;
                Map<Integer, int[]> truth = decode(tn);
                Chunk ours = gen.generate(cx, cz);
                for (int y = minY; y < 80; y++) {
                    int[] sec = truth.get(y >> 4);
                    if (sec == null) continue;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int t = sec[((y & 15) << 8) | (lz << 4) | lx];
                            int o = ours.getBlock(lx, y, lz);
                            String tnm = BlockStateHelper.getName(t);
                            String onm = BlockStateHelper.getName(o);
                            for (String n : names) {
                                boolean a = matches(tnm, n), b = matches(onm, n);
                                if (a && b) stat.get(n)[0]++;
                                else if (a) stat.get(n)[1]++;
                                else if (b) stat.get(n)[2]++;
                            }
                            if (tnm != null && isSolidName(tnm)) {
                                if (tnm.equals(onm)) solidSame++;
                                else solidDiff++;
                            }
                        }
                    }
                }
            }
        }

        System.out.println("=== 逐方块名对照 X[0.." + (chunks * 16 - 1) + "] Z[0.."
            + (chunks * 16 - 1) + "] Y[-64,80)  full 区块=" + full + " ===");
        System.out.printf("%-24s %10s %10s %10s %8s%n", "方块", "both", "onlyT", "onlyO", "IoU");
        for (String n : names) {
            long[] s = stat.get(n);
            long uni = s[0] + s[1] + s[2];
            System.out.printf("%-24s %10d %10d %10d %7.1f%%%n",
                n, s[0], s[1], s[2], uni == 0 ? 100.0 : 100.0 * s[0] / uni);
        }
        long solidTot = solidSame + solidDiff;
        System.out.printf("%n★ 材质一致率（真值为固体的格位上方块名相同）= %d/%d = %.2f%%%n",
            solidSame, solidTot, solidTot == 0 ? 100.0 : 100.0 * solidSame / solidTot);
        System.out.flush();
        System.exit(0);
    }

    private static boolean isSolidName(String n) {
        String base = n.contains("[") ? n.substring(0, n.indexOf('[')) : n;
        return !(base.equals("air") || base.equals("cave_air") || base.equals("water")
            || base.equals("lava") || base.equals("void_air"));
    }

    private static boolean matches(String name, String target) {
        return name != null && (name.equals(target) || name.startsWith(target + "["));
    }

    private static File resolveTruthRegion() {
        String[] cands = {"tmp-truth/world/region", "../tmp-truth/world/region",
                          "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"};
        for (String c : cands) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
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

    private ProbeOreDiff() {}
}
