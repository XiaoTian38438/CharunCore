package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;

/** 统计**实际存档**（world/region）里的 magma_block / lava 数量与 y 分布。 */
public final class WorldMagmaCount {
    public static void main(String[] args) throws Exception {
        BlockStateHelper.init();
        File region = new File(args.length > 0 ? args[0] : "world/region");
        java.lang.reflect.Method decode = WorldgenParityAudit.class
            .getDeclaredMethod("decode", NbtMap.class);
        decode.setAccessible(true);
        long magma = 0, lava = 0, chunks = 0;
        java.util.TreeMap<Integer, long[]> byBand = new java.util.TreeMap<>();
        int lo = args.length > 1 ? Integer.parseInt(args[1]) : -16;
        int hi = args.length > 2 ? Integer.parseInt(args[2]) : 16;
        for (int cx = lo; cx < hi; cx++) {
            for (int cz = lo; cz < hi; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                @SuppressWarnings("unchecked")
                Map<Integer, int[]> sec = (Map<Integer, int[]>) decode.invoke(null, tn);
                chunks++;
                for (Map.Entry<Integer, int[]> e : sec.entrySet()) {
                    int[] s = e.getValue();
                    if (s == null) continue;
                    int sy = e.getKey();
                    for (int i = 0; i < 4096; i++) {
                        String n = BlockStateHelper.getName(s[i]);
                        if (n == null) continue;
                        boolean isMagma = n.equals("magma_block");
                        boolean isLava = n.startsWith("lava");
                        if (!isMagma && !isLava) continue;
                        if (isMagma) magma++; else lava++;
                        int wy = sy * 16 + (i >> 8);
                        long[] arr = byBand.computeIfAbsent(wy >> 4 << 4, k -> new long[2]);
                        if (isMagma) arr[0]++; else arr[1]++;
                    }
                }
            }
        }
        System.out.println("存档区块数 = " + chunks);
        System.out.println("magma_block = " + magma + "  (" + String.format("%.2f", (double) magma / Math.max(1, chunks)) + "/区块)");
        System.out.println("lava        = " + lava + "  (" + String.format("%.1f", (double) lava / Math.max(1, chunks)) + "/区块)");
        System.out.println("y 分布 (magma / lava):");
        byBand.forEach((y, v) -> {
            if (v[0] > 0 || v[1] > 0) {
                System.out.println("  y " + y + ".." + (y + 15) + " : magma=" + v[0] + " lava=" + v[1]);
            }
        });
        System.out.flush();
        System.exit(0);
    }
}
