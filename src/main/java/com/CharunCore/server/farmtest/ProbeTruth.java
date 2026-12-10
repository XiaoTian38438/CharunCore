package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;

/** 临时探针：诊断 #46 的真值档（tmp-truth/world/region）能否被读出。 */
public final class ProbeTruth {

    public static void main(String[] args) {
        BlockStateHelper.init();
        File region = new File("tmp-truth/world/region");
        System.out.println("region dir = " + region.getAbsolutePath());
        System.out.println("exists = " + region.exists());
        String[] files = region.list();
        System.out.println("files = " + (files == null ? "null" : String.join(",", files)));
        if (files != null) {
            for (String f : files) {
                File m = new File(region, f);
                System.out.println("  " + f + " size=" + m.length());
            }
        }
        for (int[] c : new int[][]{{0, 0}, {1, 1}, {5, 5}, {16, 16}, {31, 31}, {-1, -1}}) {
            NbtMap n = AnvilManager.loadChunkNbt(region, c[0], c[1]);
            System.out.println("chunk(" + c[0] + "," + c[1] + ") -> "
                + (n == null ? "null" : "sections="
                    + n.getList("sections", org.cloudburstmc.nbt.NbtType.COMPOUND).size()));
        }
    }

    private ProbeTruth() {}
}
