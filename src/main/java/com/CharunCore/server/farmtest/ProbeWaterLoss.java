package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;
import java.util.TreeMap;

/**
 * 「真值是水、我方不是水」的格子里，我方放的是什么？—— 定位 jsonVeg 打开后
 * 含水层水 IoU 从 85.1% 掉到 83.9% 的原因（我方水少 778 格）。
 *
 * <p>口径与 {@code TestAquiferParity} 完全一致（6×6、Y[-64,60)、不过滤 Status）。
 */
public final class ProbeWaterLoss {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        Map<String, Long> lostTo = new TreeMap<>();
        Map<String, Long> gainedFrom = new TreeMap<>();
        long truthWater = 0, oursWater = 0, both = 0;
        int loaded = 0;
        for (int cx = 0; cx < n; cx++) {
            for (int cz = 0; cz < n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                loaded++;
                Map<Integer, int[]> truth;
                try { truth = decode(tn); } catch (Throwable t) { continue; }
                Chunk ours = gen.generate(cx, cz);
                for (int y = -64; y < 60; y++) {
                    int[] sec = truth.get(y >> 4);
                    if (sec == null) continue;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int t = sec[((y & 15) << 8) | (lz << 4) | lx];
                            int o = ours.getBlock(lx, y, lz);
                            boolean tw = isNamed(t, "water");
                            boolean ow = isNamed(o, "water");
                            if (tw) truthWater++;
                            if (ow) oursWater++;
                            if (tw && ow) { both++; continue; }
                            if (tw) lostTo.merge(base(o), 1L, Long::sum);
                            else if (ow) gainedFrom.merge(base(t), 1L, Long::sum);
                        }
                    }
                }
            }
        }
        System.out.println("=== 含水层水失配归因 (区块 " + n + "x" + n + ", jsonVeg="
            + DensityRouterChunkGenerator.JSON_VEG + ") ===");
        System.out.println("载入区块=" + loaded + " 真值水=" + truthWater + " 我方水=" + oursWater
            + " 交集=" + both + " IoU=" + String.format("%.1f%%",
            100.0 * both / Math.max(1, truthWater + oursWater - both)));
        System.out.println("--- 真值是水、我方放的是（前 15）---");
        lostTo.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(15).forEach(e -> System.out.println("  " + e.getKey() + " = " + e.getValue()));
        System.out.println("--- 我方是水、真值放的是（前 15）---");
        gainedFrom.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(15).forEach(e -> System.out.println("  " + e.getKey() + " = " + e.getValue()));
        System.out.flush();
        System.exit(0);
    }

    private static boolean isNamed(int st, String name) {
        String nm = BlockStateHelper.getName(st);
        return nm != null && (nm.equals(name) || nm.startsWith(name + "["));
    }

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return st == 0 ? "air" : ("state#" + st);
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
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

    private ProbeWaterLoss() {}
}
