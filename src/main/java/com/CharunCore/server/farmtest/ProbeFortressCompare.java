package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.structure2.NetherFortressPieces;
import com.CharunCore.server.worldgen.structure2.ProceduralStructureStart;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.LegacyRandomSource;

import java.util.List;

/**
 * 【#181】下界要塞分件与原版 harness（`VanillaFortress`）对比：件数 / 总包围盒 / 起始朝向。
 *
 * <p>实机反馈「下界要塞不连接且不完全」。先用这条对拍判断是**几何不对**（件数/包围盒不一致）
 * 还是**落块不全**（几何一致但区块里缺块）。
 */
public final class ProbeFortressCompare {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.THE_NETHER, 0, 200, 0);
        FarmHarness.section("#181 下界要塞分件对拍（对照 VanillaFortress）");

        long seed = 1234567L;
        int[][] anchors = {{100, -50}, {-6, -9}, {12, 4}};
        for (int[] a : anchors) {
            List<NetherFortressPieces.Piece> ps =
                ProceduralStructureStart.fortressPiecesForTest(seed, a[0], a[1]);
            int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
            int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
            int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
            for (NetherFortressPieces.Piece p : ps) {
                minX = Math.min(minX, p.boxView().minX); maxX = Math.max(maxX, p.boxView().maxX);
                minY = Math.min(minY, p.boxView().minY); maxY = Math.max(maxY, p.boxView().maxY);
                minZ = Math.min(minZ, p.boxView().minZ); maxZ = Math.max(maxZ, p.boxView().maxZ);
            }
            h.note(String.format("anchor(%d,%d) pieces=%d box=%d..%d / %d..%d / %d..%d",
                a[0], a[1], ps.size(), minX, maxX, minY, maxY, minZ, maxZ));
        }
        h.note("原版(1234567,100,-50) = pieces 44, box 1523..1698 / 49..64 / -864..-766");

        FarmHarness.teardownAll();
        h.report("#181 下界要塞分件对拍");
    }
}
