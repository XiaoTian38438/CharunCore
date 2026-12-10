package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * #46 续 12：真值晶洞的**精确包围盒**（用于反推 origin）。
 *
 * <p>{@code ProbeGeodeShape} 只给了质心；这里给 min/max，
 * 因为原版晶洞的几何是「origin ± 半径」的立方体，包围盒中心才是 origin 的估计。
 */
public final class ProbeGeodeBBox {

    static final long SEED = 1234567L;
    static final String TRUTH = "tmp-truth/world";
    private static final String[] MARK = {
        "smooth_basalt", "calcite", "amethyst_block", "budding_amethyst",
        "small_amethyst_bud", "medium_amethyst_bud", "large_amethyst_bud", "amethyst_cluster"
    };

    public static void main(String[] args) {
        BlockStateHelper.init();
        int chunks = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        int[] ids = new int[MARK.length];
        for (int i = 0; i < MARK.length; i++) ids[i] = BlockStateHelper.getDefault(MARK[i]);

        File region = new File(TRUTH + "/region");
        Map<String, Integer> cells = new LinkedHashMap<>();
        for (int cx = 0; cx < chunks; cx++) {
            for (int cz = 0; cz < chunks; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Map<Integer, int[]> sec = decode(tn);
                for (int y = -64; y < 320; y++) {
                    int[] s = sec.get(y >> 4);
                    if (s == null) continue;
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            int st = s[((y & 15) << 8) | (lz << 4) | lx];
                            for (int m : ids) {
                                if (st == m) {
                                    cells.put((cx * 16 + lx) + "," + y + "," + (cz * 16 + lz), st);
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }
        List<List<String>> clumps = floodFill(cells);
        clumps.sort((a, b) -> b.size() - a.size());
        System.out.println("=== 真值晶洞包围盒（" + chunks + "x" + chunks + " 区块）===");
        System.out.println("全部标记方块数 = " + cells.size() + "  团数 = " + clumps.size());
        int shown = 0;
        for (List<String> cl : clumps) {
            if (shown++ >= 5) break;
            int nX = Integer.MAX_VALUE, xX = Integer.MIN_VALUE;
            int nY = Integer.MAX_VALUE, xY = Integer.MIN_VALUE;
            int nZ = Integer.MAX_VALUE, xZ = Integer.MIN_VALUE;
            for (String k : cl) {
                String[] p = k.split(",");
                int x = Integer.parseInt(p[0]), y = Integer.parseInt(p[1]), z = Integer.parseInt(p[2]);
                nX = Math.min(nX, x); xX = Math.max(xX, x);
                nY = Math.min(nY, y); xY = Math.max(xY, y);
                nZ = Math.min(nZ, z); xZ = Math.max(xZ, z);
            }
            System.out.printf("  团 #%d 方块=%d  X[%d..%d] Y[%d..%d] Z[%d..%d]  尺寸=%dx%dx%d 盒中心=(%d,%d,%d)%n",
                shown, cl.size(), nX, xX, nY, xY, nZ, xZ,
                xX - nX + 1, xY - nY + 1, xZ - nZ + 1,
                (nX + xX) / 2, (nY + xY) / 2, (nZ + xZ) / 2);
        }
        System.out.flush();
        System.exit(0);
    }

    private static List<List<String>> floodFill(Map<String, Integer> cells) {
        List<List<String>> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String start : cells.keySet()) {
            if (seen.contains(start)) continue;
            List<String> clump = new ArrayList<>();
            java.util.ArrayDeque<String> q = new java.util.ArrayDeque<>();
            q.add(start); seen.add(start);
            while (!q.isEmpty()) {
                String cur = q.poll();
                clump.add(cur);
                String[] p = cur.split(",");
                int x = Integer.parseInt(p[0]), y = Integer.parseInt(p[1]), z = Integer.parseInt(p[2]);
                for (int[] d : new int[][]{{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}}) {
                    String nk = (x + d[0]) + "," + (y + d[1]) + "," + (z + d[2]);
                    if (cells.containsKey(nk) && !seen.contains(nk)) { seen.add(nk); q.add(nk); }
                }
            }
            out.add(clump);
        }
        return out;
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

    private ProbeGeodeBBox() {}
}
