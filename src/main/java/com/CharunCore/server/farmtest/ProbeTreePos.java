package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists;
import com.CharunCore.server.worldgen.FeatureDecoration;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 把真值/我方指定方块的坐标各导出，用于看「树/植被落位」的 3D 分布。
 *
 * 用法：run.sh ProbeTreePos <block> [区块数]
 */
public final class ProbeTreePos {
    private static final String TRUTH = "tmp-truth/world/region";

    public static void main(String[] args) {
        BlockStateHelper.init();
        String block = args.length > 0 ? args[0] : "spruce_log";
        int n = args.length > 1 ? Integer.parseInt(args[1]) : 6;

        // 真值坐标
        File region = new File(TRUTH);
        if (!region.isDirectory()) region = new File("../" + TRUTH);
        List<int[]> tp = new ArrayList<>();
        for (int cx = 0; cx < n && region.isDirectory(); cx++) {
            for (int cz = 0; cz < n; cz++) {
                try {
                    NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                    if (tn == null) continue;
                    Object st = tn.get("Status");
                    if (st == null || !st.toString().endsWith("full")) continue;
                    Map<Integer, int[]> sec = decode(tn);
                    if (sec == null) continue;
                    for (int y = -64; y < 90; y++) {
                        int[] s = sec.get(y >> 4);
                        if (s == null) continue;
                        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                            String nm = BlockStateHelper.getName(s[((y & 15) << 8) | (lz << 4) | lx]);
                            if (nm != null && nm.contains(block)) {
                                tp.add(new int[]{cx * 16 + lx, y, cz * 16 + lz});
                            }
                        }
                    }
                } catch (Exception ignore) {}
            }
        }
        // 我方坐标：走完整个装饰管线（与真值生成等价）
        List<int[]> op = new ArrayList<>();
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        for (int cx = 0; cx < n; cx++) {
            for (int cz = 0; cz < n; cz++) {
                Chunk c = gen.generate(cx, cz);
                for (int y = -64; y < 90; y++)
                    for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                        String nm = BlockStateHelper.getName(c.getBlock(lx, y, lz));
                        if (nm != null && nm.contains(block)) op.add(new int[]{cx * 16 + lx, y, cz * 16 + lz});
                    }
            }
        }
        System.out.println("=== " + block + " ===");
        System.out.println("真值=" + tp.size() + "  我方=" + op.size());
        int same = 0;
        for (int[] a : tp) for (int[] b : op) if (a[0] == b[0] && a[1] == b[1] && a[2] == b[2]) { same++; break; }
        System.out.println("逐位一致(XYZ都同) = " + same);
        int sameXZ = 0;
        for (int[] a : tp) for (int[] b : op) if (a[0] == b[0] && a[2] == b[2]) { sameXZ++; break; }
        System.out.println("仅 XZ 一致 = " + sameXZ);
        int sameXY = 0;
        for (int[] a : tp) for (int[] b : op) if (a[0] == b[0] && a[1] == b[1]) { sameXY++; break; }
        System.out.println("仅 XY 一致 = " + sameXY);
        System.out.print("真值 Y 直方图: ");
        int[] hT = hist(tp), hO = hist(op);
        for (int i = 0; i < hT.length; i++) if (hT[i] > 0 || hO[i] > 0) System.out.print((i - 64) + ":" + hT[i] + "/" + hO[i] + " ");
        System.out.println();
        // ★ 逐区块「树数量」对照：每个 (x,z) 列取该列最低的 log 当树起点。
        //   数量对、位置不对 ⇒ RNG 流问题（in_square 的偏移）；数量不对 ⇒ count/weighted_list 问题。
        java.util.TreeMap<String, Integer> tc = new java.util.TreeMap<>();
        java.util.TreeMap<String, Integer> oc = new java.util.TreeMap<>();
        java.util.Map<Long, Integer> tLo = new java.util.HashMap<>(), oLo = new java.util.HashMap<>();
        for (int[] a : tp) {
            long k = (long) a[0] * 100000 + a[2];
            Integer old = tLo.get(k);
            if (old == null || a[1] < old) tLo.put(k, a[1]);
        }
        for (int[] a : op) {
            long k = (long) a[0] * 100000 + a[2];
            Integer old = oLo.get(k);
            if (old == null || a[1] < old) oLo.put(k, a[1]);
        }
        for (int[] a : tp) tc.merge("t" + (a[0] >> 4) + "_" + (a[2] >> 4), 1, Integer::sum);
        for (int[] a : op) oc.merge("o" + (a[0] >> 4) + "_" + (a[2] >> 4), 1, Integer::sum);
        System.out.println("--- 逐区块 log 数（真值/我方）---");
        for (int cx = 0; cx < n; cx++) {
            StringBuilder line = new StringBuilder();
            for (int cz = 0; cz < n; cz++) {
                int t = tc.getOrDefault("t" + cx + "_" + cz, 0);
                int o = oc.getOrDefault("o" + cx + "_" + cz, 0);
                line.append(String.format("(%d,%d) %d/%d   ", cx, cz, t, o));
            }
            System.out.println("  " + line);
        }
        System.out.print("真值样本: ");
        for (int i = 0; i < Math.min(24, tp.size()); i++) System.out.print("(" + tp.get(i)[0] + "," + tp.get(i)[1] + "," + tp.get(i)[2] + ") ");
        System.out.println();
        System.out.print("我方样本: ");
        for (int i = 0; i < Math.min(24, op.size()); i++) System.out.print("(" + op.get(i)[0] + "," + op.get(i)[1] + "," + op.get(i)[2] + ") ");
        System.out.println();
        System.out.flush();
        System.exit(0);
    }

    private static int[] hist(List<int[]> p) {
        int[] h = new int[200];
        for (int[] a : p) {
            int y = a[1] + 64;
            if (y >= 0 && y < h.length) h[y]++;
        }
        return h;
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod(
                "decode", NbtMap.class);
            m.setAccessible(true);
            return (Map<Integer, int[]>) m.invoke(null, chunk);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private ProbeTreePos() {}
}
