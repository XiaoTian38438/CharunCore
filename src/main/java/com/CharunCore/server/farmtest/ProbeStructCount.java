package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/** 结构相关方块（废弃矿井等）的对拍计数。用法：ProbeStructCount [n] [start] */
public final class ProbeStructCount {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 16;
        int start = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        File region = new File("../tmp-truth/world/region");
        if (!region.isDirectory()) region = new File("tmp-truth/world/region");
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        String[] watch = {"oak_planks", "oak_fence", "rail", "powered_rail", "torch",
            "cobweb", "oak_log", "spruce_planks", "spruce_fence", "chain", "lantern",
            "gravel", "dirt_path", "moss_block", "suspicious_gravel", "cobblestone",
            "rail_off", "detector_rail", "activator_rail", "oak_sign", "spruce_sign"};
        Map<String, long[]> hist = new LinkedHashMap<>();
        for (String w : watch) hist.put(w, new long[2]);

        int loaded = 0;
        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth = decode(tn);
                if (truth == null) continue;
                Chunk ours = gen.generate(cx, cz);
                loaded++;
                for (int y = -64; y < 200; y++) {
                    int[] sec = truth.get(y >> 4);
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int t = sec == null ? 0 : sec[((y & 15) << 8) | (lz << 4) | lx];
                            int o = ours.getBlock(lx, y, lz);
                            String tnm = base(t), onm = base(o);
                            long[] ht = hist.get(tnm);
                            if (ht != null) ht[0]++;
                            long[] ho = hist.get(onm);
                            if (ho != null) ho[1]++;
                        }
                    }
                }
            }
        }
        System.out.println("=== 结构方块对拍（区块 " + n + "x" + n + " 从 " + start + "，载入 " + loaded + "） ===");
        System.out.printf("%-18s %10s %10s %9s%n", "方块", "真值", "我方", "我方/真值");
        hist.forEach((k, v) -> {
            if (v[0] == 0 && v[1] == 0) return;
            System.out.printf("%-18s %10d %10d %9s%n", k, v[0], v[1],
                v[0] == 0 ? "n/a" : String.format("%.1f%%", 100.0 * v[1] / v[0]));
        });
        System.out.flush();
        System.exit(0);
    }

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return st == 0 ? "air" : null;
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = Class.forName("com.CharunCore.server.worldgen.WorldgenParityAudit")
                .getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            return (Map<Integer, int[]>) m.invoke(null, chunk);
        } catch (Throwable t) {
            return null;
        }
    }

    private ProbeStructCount() {}
}
