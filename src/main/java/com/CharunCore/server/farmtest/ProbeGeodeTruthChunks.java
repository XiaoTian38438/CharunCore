package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;

/**
 * 判定真值世界晶洞到底由哪个区块产生：
 * 逐区块打印该区块内的晶洞方块数与包围盒，用于和 (chunk -> idx) 的 RNG 预言对照。
 */
public final class ProbeGeodeTruthChunks {

    private static final String[] MARK = {"smooth_basalt", "calcite", "amethyst_block", "budding_amethyst"};

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 12;
        int[] markIds = new int[MARK.length];
        for (int i = 0; i < MARK.length; i++) markIds[i] = BlockStateHelper.getDefault(MARK[i]);

        File region = new File("tmp-truth/world/region");
        System.out.println("=== 真值逐区块晶洞方块统计（" + n + "x" + n + "） ===");
        for (int cx = 0; cx < n; cx++) {
            for (int cz = 0; cz < n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Map<Integer, int[]> sec = decode(tn);
                int cnt = 0;
                int minX = 999, maxX = -999, minY = 999, maxY = -999, minZ = 999, maxZ = -999;
                for (int y = -64; y < 320; y++) {
                    int[] s = sec.get(y >> 4);
                    if (s == null) continue;
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            int st = s[((y & 15) << 8) | (lz << 4) | lx];
                            if (isMark(st, markIds)) {
                                cnt++;
                                int wx = cx * 16 + lx, wz = cz * 16 + lz;
                                minX = Math.min(minX, wx); maxX = Math.max(maxX, wx);
                                minY = Math.min(minY, y); maxY = Math.max(maxY, y);
                                minZ = Math.min(minZ, wz); maxZ = Math.max(maxZ, wz);
                            }
                        }
                    }
                }
                if (cnt > 0) {
                    System.out.printf("区块(%d,%d) 方块=%-5d X[%d..%d] Y[%d..%d] Z[%d..%d]%n",
                        cx, cz, cnt, minX, maxX, minY, maxY, minZ, maxZ);
                }
            }
        }
        System.out.flush();
        System.exit(0);
    }

    private static boolean isMark(int st, int[] ids) {
        for (int m : ids) if (st == m) return true;
        return false;
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = com.CharunCore.server.worldgen.WorldgenParityAudit.class
                .getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private ProbeGeodeTruthChunks() {}
}
