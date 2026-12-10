package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;

/** 真值世界实际生成了哪些区块（用于判断对照区域是否有效）。 */
public final class ProbeTruthChunksPresent {
    public static void main(String[] args) {
        BlockStateHelper.init();
        File region = new File("tmp-truth/world/region");
        int x0 = -32, x1 = 31, z0 = -32, z1 = 31;
        if (args.length >= 4) {
            x0 = Integer.parseInt(args[0]); z0 = Integer.parseInt(args[1]);
            x1 = Integer.parseInt(args[2]); z1 = Integer.parseInt(args[3]);
        }
        StringBuilder sb = new StringBuilder();
        int present = 0, absent = 0;
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn != null) { present++; } else { absent++; if (sb.length() < 400) sb.append('(').append(cx).append(',').append(cz).append(')'); }
            }
        }
        System.out.println("=== 真值区块存在性 X[" + x0 + ".." + x1 + "] Z[" + z0 + ".." + z1 + "] ===");
        System.out.println("存在 = " + present + "  缺失 = " + absent);
        System.out.println("缺失样本: " + sb);
        // ★ 打印若干区块的 Status（判断是否走到 features 阶段）
        int[][] probe = {{0, 0}, {-4, 1}, {-3, 5}, {0, 5}, {1, -4}, {2, 3}, {3, 6}, {0, 1}, {0, 2}, {-1, 2}, {-3, 8}, {6, 9}};
        for (int[] p : probe) {
            NbtMap tn = AnvilManager.loadChunkNbt(region, p[0], p[1]);
            String status = tn == null ? "<缺失>" : String.valueOf(tn.get("Status"));
            Object dv = tn == null ? null : tn.get("DataVersion");
            Object ver = tn == null ? null : tn.get("Version");
            System.out.println("  chunk(" + p[0] + "," + p[1] + ") Status = " + status
                + "  DataVersion = " + dv + "  Version = " + ver);
        }
        System.out.flush();
        System.exit(0);
    }
    private ProbeTruthChunksPresent() {}
}
