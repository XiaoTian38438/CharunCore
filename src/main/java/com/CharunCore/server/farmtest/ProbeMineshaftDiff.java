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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * #46 矿井规模对照：逐区块统计「矿井特征方块」（oak_planks / oak_fence / cobweb /
 * spawner / rail），真值 vs 我方，用于定位「矿井只有真值 ~20%」到底卡在哪一步：
 *   (a) 锚点区块集不一致（少生成整座矿井），还是
 *   (b) 锚点一致但单座规模偏小（分件树长不出来）。
 */
public final class ProbeMineshaftDiff {

    /**
     * ★ 只用**矿井专属**方块当特征：`rail` / `cobweb` / `spawner`。
     *
     * <p>早前把 {@code oak_planks/oak_fence/torch} 也算进来，结果被**村庄路灯柱**
     * （栅栏 + 火把，y≈64）污染 —— 实测孤立锚点 (-23,-23) 区域"真值矿井 4 格"
     * 其实是 (-304,64..67,-301) 一根路灯柱，不是矿井。
     */
    private static final String[] MARK = {
        "rail", "cobweb", "spawner",
        "powered_rail", "detector_rail", "activator_rail",
    };

    public static void main(String[] args) {
        BlockStateHelper.init();
        int x0 = args.length > 0 ? Integer.parseInt(args[0]) : -4;
        int z0 = args.length > 1 ? Integer.parseInt(args[1]) : -4;
        int x1 = args.length > 2 ? Integer.parseInt(args[2]) : 11;
        int z1 = args.length > 3 ? Integer.parseInt(args[3]) : 11;

        File region = new File("tmp-truth/world/region");
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        Map<Long, Integer> truth = new HashMap<>();
        Map<Long, Integer> mine = new HashMap<>();

        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                // ★ 只统计 **full** 状态的区块：真值世界是**部分生成**的，
                //   外围区块只到 structure_starts / initialize_light，根本没有 features/结构分件。
                if (tn != null && isFull(tn)) {
                    int c = countTruth(decode(tn));
                    if (c > 0) truth.put(k(cx, cz), c);
                }
                Chunk mc = gen.generate(cx, cz);
                int c2 = countMine(mc);
                if (c2 > 0) mine.put(k(cx, cz), c2);
            }
        }

        int tTotal = truth.values().stream().mapToInt(Integer::intValue).sum();
        int mTotal = mine.values().stream().mapToInt(Integer::intValue).sum();
        System.out.println("=== 矿井特征方块逐区块对照 X[" + x0 + ".." + x1 + "] Z[" + z0 + ".." + z1 + "] ===");
        System.out.println("真值: " + truth.size() + " 个区块有矿井, 方块合计 " + tTotal);
        System.out.println("我方: " + mine.size() + " 个区块有矿井, 方块合计 " + mTotal);
        System.out.printf("总量比 = %.1f%%%n", 100.0 * mTotal / Math.max(1, tTotal));

        // 真值侧矿井方块的完整包围盒（用于与 project 的分件并集盒对照）
        int tminX = Integer.MAX_VALUE, tmaxX = Integer.MIN_VALUE;
        int tminY = Integer.MAX_VALUE, tmaxY = Integer.MIN_VALUE;
        int tminZ = Integer.MAX_VALUE, tmaxZ = Integer.MIN_VALUE;
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Map<Integer, int[]> sec = decode(tn);
                for (Map.Entry<Integer, int[]> e : sec.entrySet()) {
                    int sy = e.getKey();
                    int[] s = e.getValue();
                    for (int i = 0; i < 4096; i++) {
                        if (!isMark(s[i])) continue;
                        int lx = i & 15, lz = (i >> 4) & 15, ly = (i >> 8) & 15;
                        int wx = cx * 16 + lx, wy = sy * 16 + ly, wz = cz * 16 + lz;
                        tminX = Math.min(tminX, wx); tmaxX = Math.max(tmaxX, wx);
                        tminY = Math.min(tminY, wy); tmaxY = Math.max(tmaxY, wy);
                        tminZ = Math.min(tminZ, wz); tmaxZ = Math.max(tmaxZ, wz);
                    }
                }
            }
        }
        if (tminX != Integer.MAX_VALUE) {
            System.out.println("真值矿井方块包围盒 X[" + tminX + ".." + tmaxX + "] Y[" + tminY + ".." + tmaxY
                + "] Z[" + tminZ + ".." + tmaxZ + "]  跨度="
                + (tmaxX - tminX + 1) + "x" + (tmaxY - tminY + 1) + "x" + (tmaxZ - tminZ + 1));
        }

        List<Long> all = new ArrayList<>();
        all.addAll(truth.keySet());
        for (long k : mine.keySet()) if (!truth.containsKey(k)) all.add(k);
        all.sort(null);
        System.out.println("\n  区块        真值   我方");
        int onlyTruth = 0, onlyMine = 0, both = 0;
        for (long k : all) {
            int t = truth.getOrDefault(k, 0), m = mine.getOrDefault(k, 0);
            String flag = "";
            if (t > 0 && m == 0) { flag = "  ← 真值有、我方无"; onlyTruth++; }
            else if (t == 0) { flag = "  ← 我方独有"; onlyMine++; }
            else { both++; if (m < t / 2) flag = "  ← 我方偏小"; }
            System.out.printf("  (%3d,%3d)  %5d  %5d%s%n", cx(k), cz(k), t, m, flag);
        }
        System.out.println("\n真值独有区块=" + onlyTruth + " 我方独有=" + onlyMine + " 两侧都有=" + both);
        System.out.flush();
        System.exit(0);
    }

    /** 真值区块是否已生成到 {@code minecraft:full}（只有这种区块才有完整的结构/特征）。 */
    private static boolean isFull(NbtMap tn) {
        Object st = tn.get("Status");
        return st != null && st.toString().endsWith("full");
    }

    private static int cx(long k) { return (int) (k >> 32); }
    private static int cz(long k) { return (int) k; }
    private static long k(int x, int z) { return (((long) x) << 32) | (z & 0xFFFFFFFFL); }

    private static int countMine(Chunk c) {
        int n = 0;
        for (int y = -64; y < 320; y++) {
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    if (isMark(c.getBlock(lx, y, lz))) n++;
                }
            }
        }
        return n;
    }

    private static int countTruth(Map<Integer, int[]> sec) {
        int n = 0;
        for (int[] s : sec.values()) {
            for (int i = 0; i < 4096; i++) if (isMark(s[i])) n++;
        }
        return n;
    }

    private static boolean isMark(int st) {
        if (st == 0) return false;
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return false;
        int b = nm.indexOf('[');
        if (b >= 0) nm = nm.substring(0, b);
        for (String m : MARK) if (nm.equals(m) || nm.equals("minecraft:" + m)) return true;
        return false;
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

    private ProbeMineshaftDiff() {}
}
