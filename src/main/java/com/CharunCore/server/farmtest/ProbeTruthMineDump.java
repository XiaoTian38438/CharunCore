package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;

/** 把真值某区域内的矿井方块坐标导出到文件，供 Python 与各播种变体的**分件列表**做包含率比对。 */
public final class ProbeTruthMineDump {
    public static void main(String[] args) {
        BlockStateHelper.init();
        int x0 = Integer.parseInt(args[0]), z0 = Integer.parseInt(args[1]);
        int x1 = Integer.parseInt(args[2]), z1 = Integer.parseInt(args[3]);
        File region = new File("tmp-truth/world/region");
        StringBuilder sb = new StringBuilder();
        int n = 0;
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
                        if (wx < x0 || wx > x1 || wz < z0 || wz > z1) continue;
                        sb.append(wx).append(',').append(wy).append(',').append(wz).append('\n');
                        n++;
                    }
                }
            }
        }
        try {
            java.nio.file.Files.write(java.nio.file.Paths.get("tmp-truth/.truthMine.txt"),
                sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception ex) { System.out.println("写入失败: " + ex); }
        System.out.println("导出真值矿井方块 " + n + " 个 → tmp-truth/.truthMine.txt");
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

    private ProbeTruthMineDump() {}
}
