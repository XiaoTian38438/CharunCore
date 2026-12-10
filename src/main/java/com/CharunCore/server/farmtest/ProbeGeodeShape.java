package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * #46 续 5 诊断：晶洞几何对照（真值 vs 我方）。
 *
 * <p>目的：{@code ProbeStructMarkers} 显示我方晶洞方块总数是真值的 ~2.5×
 * （smooth_basalt 665 vs 276），但「含晶洞区块数」两边都是 4 ——
 * 所以是<b>单个晶洞体积/形状</b>差异，不是数量差异。
 *
 * <p>本探针用 6-连通洪水填充把 smooth_basalt/calcite/amethyst_block/budding_amethyst
 * 聚成「团」，逐团打印：中心、X/Y/Z 跨度、方块数。两侧逐团对照即可定位是
 * 「半径偏大」还是「多出额外的团」。
 *
 * <p>必须用 {@code .farmtest-wd/run.sh} 跑（它 cd 到项目根，相对路径 tmp-truth 才有效）。
 */
public final class ProbeGeodeShape {

    static final long SEED = 1234567L;
    static final String TRUTH = "tmp-truth/world";

    private static final String[] MARK = {
        "smooth_basalt", "calcite", "amethyst_block", "budding_amethyst"
    };

    public static void main(String[] args) {
        BlockStateHelper.init();
        int chunks = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        // 可选：起始区块偏移（默认 0,0）。用于覆盖真值里 z<0 的晶洞（如 chunk(11,-1)）。
        int cx0 = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        int cz0 = args.length > 2 ? Integer.parseInt(args[2]) : 0;

        int[] markIds = new int[MARK.length];
        for (int i = 0; i < MARK.length; i++) markIds[i] = BlockStateHelper.getDefault(MARK[i]);

        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        File region = new File(TRUTH + "/region");

        System.out.println("=== 晶洞团几何对照（" + chunks + "x" + chunks + " 区块, 种子 "
            + SEED + "） ===");

        for (int pass = 0; pass < 2; pass++) {
            boolean truthSide = pass == 0;
            System.out.println();
            System.out.println(truthSide ? "── 真值 ──" : "── 我方 ──");

            Map<String, Integer> cells = new LinkedHashMap<>();
            for (int cx = cx0; cx < cx0 + chunks; cx++) {
                for (int cz = cz0; cz < cz0 + chunks; cz++) {
                    if (truthSide) {
                        NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                        if (tn == null) continue;
                        Map<Integer, int[]> sec = decode(tn);
                        for (int y = -64; y < 320; y++) {
                            int[] s = sec.get(y >> 4);
                            if (s == null) continue;
                            for (int lx = 0; lx < 16; lx++) {
                                for (int lz = 0; lz < 16; lz++) {
                                    int st = s[((y & 15) << 8) | (lz << 4) | lx];
                                    if (isMark(st, markIds)) {
                                        cells.put(key(cx * 16 + lx, y, cz * 16 + lz), st);
                                    }
                                }
                            }
                        }
                    } else {
                        Chunk c = gen.generate(cx, cz);
                        for (int y = -64; y < 320; y++) {
                            for (int lx = 0; lx < 16; lx++) {
                                for (int lz = 0; lz < 16; lz++) {
                                    int st = c.getBlock(lx, y, lz);
                                    if (isMark(st, markIds)) {
                                        cells.put(key(cx * 16 + lx, y, cz * 16 + lz), st);
                                    }
                                }
                            }
                        }
                    }
                }
            }

            List<List<long[]>> clumps = floodFill(cells);
            clumps.sort((a, b) -> b.size() - a.size());
            System.out.println("  团数=" + clumps.size() + "  总方块=" + cells.size());
            int shown = 0;
            for (List<long[]> cl : clumps) {
                if (shown++ >= 8) break;
                int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
                int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
                int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
                long sx = 0, sy = 0, sz = 0;
                for (long[] p : cl) {
                    minX = (int) Math.min(minX, p[0]); maxX = (int) Math.max(maxX, p[0]);
                    minY = (int) Math.min(minY, p[1]); maxY = (int) Math.max(maxY, p[1]);
                    minZ = (int) Math.min(minZ, p[2]); maxZ = (int) Math.max(maxZ, p[2]);
                    sx += p[0]; sy += p[1]; sz += p[2];
                }
                System.out.printf("  团 #%d  方块=%-5d 中心=(%d,%d,%d) 跨度=%dx%dx%d%n",
                    shown, cl.size(), sx / cl.size(), sy / cl.size(), sz / cl.size(),
                    maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1);
            }
        }
        System.out.flush();
        System.exit(0);
    }

    private static boolean isMark(int st, int[] markIds) {
        for (int m : markIds) if (st == m) return true;
        return false;
    }

    /** 用字符串 key 避免手写位打包出错（诊断工具不该自己成为根因）。 */
    private static String key(int x, int y, int z) { return x + "," + y + "," + z; }

    private static int kx(String k) { return Integer.parseInt(k.substring(0, k.indexOf(','))); }
    private static int ky(String k) {
        int a = k.indexOf(','), b = k.indexOf(',', a + 1);
        return Integer.parseInt(k.substring(a + 1, b));
    }
    private static int kz(String k) { return Integer.parseInt(k.substring(k.lastIndexOf(',') + 1)); }

    /** 6-连通洪水填充。 */
    private static List<List<long[]>> floodFill(Map<String, Integer> cells) {
        List<List<long[]>> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String start : cells.keySet()) {
            if (seen.contains(start)) continue;
            List<long[]> clump = new ArrayList<>();
            java.util.ArrayDeque<String> q = new java.util.ArrayDeque<>();
            q.add(start);
            seen.add(start);
            while (!q.isEmpty()) {
                String cur = q.poll();
                int x = kx(cur), y = ky(cur), z = kz(cur);
                clump.add(new long[]{x, y, z});
                for (int[] d : new int[][]{{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}}) {
                    String nk = key(x + d[0], y + d[1], z + d[2]);
                    if (cells.containsKey(nk) && !seen.contains(nk)) {
                        seen.add(nk);
                        q.add(nk);
                    }
                }
            }
            out.add(clump);
        }
        return out;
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

    private ProbeGeodeShape() {}
}
