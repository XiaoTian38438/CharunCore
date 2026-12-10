package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.*;

/**
 * 晶洞方块集逐格 diff：真值 vs 我方。
 * 输出 A\B（真值独有）、B\A（我方独有）的样本 + 各层方块计数，
 * 用于定位「体积偏大」到底偏在哪个层（smooth_basalt / calcite / amethyst_block / budding）。
 */
public final class ProbeGeodeDiff {

    static final long SEED = 1234567L;
    static final String[] MARK = {"smooth_basalt", "calcite", "amethyst_block", "budding_amethyst"};

    public static void main(String[] args) {
        BlockStateHelper.init();
        int x0 = args.length > 0 ? Integer.parseInt(args[0]) : 5;
        int y0 = args.length > 1 ? Integer.parseInt(args[1]) : -12;
        int z0 = args.length > 2 ? Integer.parseInt(args[2]) : 0;
        int x1 = args.length > 3 ? Integer.parseInt(args[3]) : 34;
        int y1 = args.length > 4 ? Integer.parseInt(args[4]) : 22;
        int z1 = args.length > 5 ? Integer.parseInt(args[5]) : 28;

        int[] markIds = new int[MARK.length];
        for (int i = 0; i < MARK.length; i++) markIds[i] = BlockStateHelper.getDefault(MARK[i]);
        Map<Integer, String> idName = new HashMap<>();
        for (int i = 0; i < MARK.length; i++) idName.put(markIds[i], MARK[i]);

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        File region = new File("tmp-truth/world/region");

        // 收集两侧（按区块加载）
        Map<String, Integer> truth = new HashMap<>();
        Map<String, Integer> mine = new HashMap<>();
        for (int cx = Math.floorDiv(x0, 16); cx <= Math.floorDiv(x1, 16); cx++) {
            for (int cz = Math.floorDiv(z0, 16); cz <= Math.floorDiv(z1, 16); cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                Chunk mc = gen.generate(cx, cz);
                Map<Integer, int[]> sec = tn == null ? null : decode(tn);
                for (int y = y0; y <= y1; y++) {
                    int[] s = sec == null ? null : sec.get(y >> 4);
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            int wx = cx * 16 + lx, wz = cz * 16 + lz;
                            if (wx < x0 || wx > x1 || wz < z0 || wz > z1) continue;
                            if (s != null) {
                                int st = s[((y & 15) << 8) | (lz << 4) | lx];
                                if (isMark(st, markIds)) truth.put(wx + "," + y + "," + wz, st);
                            }
                            int mst = mc.getBlock(lx, y, lz);
                            if (isMark(mst, markIds)) mine.put(wx + "," + y + "," + wz, mst);
                        }
                    }
                }
            }
        }

        System.out.println("=== 晶洞方块集 diff  X[" + x0 + ".." + x1 + "] Y[" + y0 + ".." + y1 + "] Z[" + z0 + ".." + z1 + "] ===");
        System.out.println("真值 = " + truth.size() + "   我方 = " + mine.size());
        int both = 0;
        Map<String, Integer> truthOnly = new TreeMap<>(), mineOnly = new TreeMap<>();
        for (Map.Entry<String, Integer> e : truth.entrySet()) {
            if (mine.containsKey(e.getKey())) both++;
            else truthOnly.merge(idName.get(e.getValue()), 1, Integer::sum);
        }
        for (Map.Entry<String, Integer> e : mine.entrySet()) {
            if (!truth.containsKey(e.getKey())) mineOnly.merge(idName.get(e.getValue()), 1, Integer::sum);
        }
        System.out.println("交集 = " + both + "  IoU = " + String.format("%.3f", both / (double) (truth.size() + mine.size() - both)));
        System.out.println("真值独有(" + (truth.size() - both) + "): " + truthOnly);
        System.out.println("我方独有(" + (mine.size() - both) + "): " + mineOnly);

        // 各层总计数
        Map<String, Integer> tCnt = new TreeMap<>(), mCnt = new TreeMap<>();
        for (int v : truth.values()) tCnt.merge(idName.get(v), 1, Integer::sum);
        for (int v : mine.values()) mCnt.merge(idName.get(v), 1, Integer::sum);
        System.out.println("真值各层: " + tCnt);
        System.out.println("我方各层: " + mCnt);

        // 样本
        List<String> mo = new ArrayList<>(mine.keySet()); mo.removeAll(truth.keySet());
        Collections.sort(mo);
        System.out.println("我方独有样本(前 20): " + mo.subList(0, Math.min(20, mo.size())));
        List<String> to = new ArrayList<>(truth.keySet()); to.removeAll(mine.keySet());
        Collections.sort(to);
        System.out.println("真值独有样本(前 20): " + to.subList(0, Math.min(20, to.size())));

        // ★ 关键：我方独有位置上，真值世界与「我方世界的原始地形」各是什么方块？
        //   若真值那边是水/熔岩(cannot_replace)，说明差异来自含水层而非晶洞本身。
        Map<Integer, String> idToName = new HashMap<>();
        for (int i = 0; i < MARK.length; i++) idToName.put(markIds[i], MARK[i]);
        System.out.println("我方独有位置的原始方块对照（前 30）：");
        int shown = 0;
        for (String k : mo) {
            if (shown++ >= 30) break;
            String[] ps = k.split(",");
            int x = Integer.parseInt(ps[0]), y = Integer.parseInt(ps[1]), z = Integer.parseInt(ps[2]);
            int cx = Math.floorDiv(x, 16), cz = Math.floorDiv(z, 16);
            NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
            int tSt = 0;
            if (tn != null) {
                Map<Integer, int[]> sec = decode(tn);
                int[] s = sec.get(y >> 4);
                if (s != null) tSt = s[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
            }
            String tn1 = BlockStateHelper.getName(tSt);
            System.out.println("  (" + x + "," + y + "," + z + ") 真值=" + tn1
                + "  我方写入=" + idName.get(mine.get(k)));
        }

        // 导出两侧完整集合（供 Python 与 harness 复算结果对照）
        try {
            List<String> t = new ArrayList<>(truth.keySet()); Collections.sort(t);
            List<String> m = new ArrayList<>(mine.keySet()); Collections.sort(m);
            java.nio.file.Files.write(java.nio.file.Paths.get("tmp-truth/.truthSet.txt"), t);
            java.nio.file.Files.write(java.nio.file.Paths.get("tmp-truth/.mineSet.txt"), m);
            System.out.println("已导出 tmp-truth/.truthSet.txt / .mineSet.txt");
        } catch (Exception ex) { System.out.println("导出失败: " + ex); }

        System.out.flush();
        System.exit(0);
    }

    private static boolean isMark(int st, int[] ids) {
        for (int m : ids) if (st == m) return true;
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

    private ProbeGeodeDiff() {}
}
