package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;

/**
 * 统计真值世界在**给定包围盒**内的矿井专属方块数（rail/cobweb/spawner）。
 * 用于判断「原版算法算出的分件盒」在真值里到底有没有对应方块。
 *
 * 用法：ProbeTruthBox <x0> <y0> <z0> <x1> <y1> <z1>
 */
public final class ProbeTruthBox {
    public static void main(String[] args) {
        BlockStateHelper.init();
        int x0 = Integer.parseInt(args[0]), y0 = Integer.parseInt(args[1]), z0 = Integer.parseInt(args[2]);
        int x1 = Integer.parseInt(args[3]), y1 = Integer.parseInt(args[4]), z1 = Integer.parseInt(args[5]);
        File region = new File("tmp-truth/world/region");
        int n = 0;
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (int cx = Math.floorDiv(x0, 16); cx <= Math.floorDiv(x1, 16); cx++) {
            for (int cz = Math.floorDiv(z0, 16); cz <= Math.floorDiv(z1, 16); cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> sec = decode(tn);
                for (Map.Entry<Integer, int[]> e : sec.entrySet()) {
                    int sy = e.getKey();
                    int[] s = e.getValue();
                    for (int i = 0; i < 4096; i++) {
                        if (!isMine(s[i])) continue;
                        int lx = i & 15, lz = (i >> 4) & 15, ly = (i >> 8) & 15;
                        int wx = cx * 16 + lx, wy = sy * 16 + ly, wz = cz * 16 + lz;
                        if (wx < x0 || wx > x1 || wy < y0 || wy > y1 || wz < z0 || wz > z1) continue;
                        n++;
                        minX = Math.min(minX, wx); maxX = Math.max(maxX, wx);
                        minY = Math.min(minY, wy); maxY = Math.max(maxY, wy);
                        minZ = Math.min(minZ, wz); maxZ = Math.max(maxZ, wz);
                    }
                }
            }
        }
        System.out.println("真值盒 X[" + x0 + ".." + x1 + "] Y[" + y0 + ".." + y1 + "] Z[" + z0 + ".." + z1 + "]");
        System.out.println("矿井方块数 = " + n);
        if (n > 0) System.out.println("实际范围 X[" + minX + ".." + maxX + "] Y[" + minY + ".." + maxY + "] Z[" + minZ + ".." + maxZ + "]");
        System.out.flush();
        System.exit(0);
    }

    private static boolean isMine(int st) {
        if (st == 0) return false;
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return false;
        int b = nm.indexOf('[');
        if (b >= 0) nm = nm.substring(0, b);
        return nm.equals("rail") || nm.equals("cobweb") || nm.equals("spawner");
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

    private ProbeTruthBox() {}
}
