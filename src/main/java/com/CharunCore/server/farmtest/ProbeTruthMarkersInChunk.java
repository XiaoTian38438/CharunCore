package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;
import java.util.TreeMap;

/** 打印真值某区块里「疑似矿井」方块的**真实名字与坐标**，判断度量是否被其他结构污染。 */
public final class ProbeTruthMarkersInChunk {
    public static void main(String[] args) {
        BlockStateHelper.init();
        int cx = args.length > 0 ? Integer.parseInt(args[0]) : 0;
        int cz = args.length > 1 ? Integer.parseInt(args[1]) : 5;
        File region = new File("tmp-truth/world/region");
        NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
        if (tn == null) { System.out.println("无区块"); System.exit(1); }
        Map<Integer, int[]> sec = decode(tn);
        Map<String, Integer> cnt = new TreeMap<>();
        for (Map.Entry<Integer, int[]> e : sec.entrySet()) {
            int sy = e.getKey();
            int[] s = e.getValue();
            for (int i = 0; i < 4096; i++) {
                int st = s[i];
                if (st == 0) continue;
                String nm = BlockStateHelper.getName(st);
                if (nm == null) continue;
                int b = nm.indexOf('[');
                String base = b >= 0 ? nm.substring(0, b) : nm;
                if (base.endsWith("rail") || base.equals("cobweb") || base.equals("spawner")
                    || base.equals("oak_planks") || base.equals("oak_fence") || base.equals("oak_log")) {
                    int lx = i & 15, lz = (i >> 4) & 15, ly = (i >> 8) & 15;
                    String key = base + " @(" + (cx * 16 + lx) + "," + (sy * 16 + ly) + "," + (cz * 16 + lz) + ")";
                    cnt.merge(base, 1, Integer::sum);
                    if (cnt.size() <= 40) System.out.println("   " + key);
                }
            }
        }
        System.out.println("chunk(" + cx + "," + cz + ") 汇总: " + cnt);
        System.out.flush();
        System.exit(0);
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private ProbeTruthMarkersInChunk() {}
}
