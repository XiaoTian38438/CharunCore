package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

/**
 * 矿井落位是否依赖「区块生成顺序」（= start 注册时序问题）。
 *
 * 三种顺序各跑一遍，统计同一组区块里的矿井方块数：
 *   A) 只生成目标区块本身
 *   B) 先按 x 外层、z 内层扫一遍全区域，再统计
 *   C) 先按 z 外层、x 内层扫一遍全区域，再统计
 * 若 A/B/C 结果不同 → 时序问题（邻居先生成导致锚点未注册）。
 */
public final class ProbeMineshaftOrder {

    private static final String[] MARK = {"oak_planks", "oak_fence", "cobweb", "spawner",
        "rail", "oak_log", "torch", "wall_torch"};

    public static void main(String[] args) {
        BlockStateHelper.init();
        int x0 = args.length > 0 ? Integer.parseInt(args[0]) : -4;
        int z0 = args.length > 1 ? Integer.parseInt(args[1]) : -4;
        int x1 = args.length > 2 ? Integer.parseInt(args[2]) : 11;
        int z1 = args.length > 3 ? Integer.parseInt(args[3]) : 11;

        for (String mode : new String[]{"A-only", "B-xz", "C-zx"}) {
            DensityRouterChunkGenerator gen =
                new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
            if (mode.equals("A-only")) {
                // 只生成目标区块
            } else if (mode.equals("B-xz")) {
                for (int cx = x0; cx <= x1; cx++) for (int cz = z0; cz <= z1; cz++) gen.generate(cx, cz);
            } else {
                for (int cz = z0; cz <= z1; cz++) for (int cx = x0; cx <= x1; cx++) gen.generate(cx, cz);
            }
            int total = 0, chunksWith = 0;
            StringBuilder zeros = new StringBuilder();
            for (int cx = x0; cx <= x1; cx++) {
                for (int cz = z0; cz <= z1; cz++) {
                    Chunk c = gen.generate(cx, cz);
                    int n = 0;
                    for (int y = -64; y < 320; y++)
                        for (int lx = 0; lx < 16; lx++)
                            for (int lz = 0; lz < 16; lz++)
                                if (isMark(c.getBlock(lx, y, lz))) n++;
                    if (n > 0) chunksWith++; else zeros.append('(').append(cx).append(',').append(cz).append(')');
                    total += n;
                }
            }
            System.out.println("[" + mode + "] 矿井方块合计=" + total + "  有矿井区块=" + chunksWith);
            System.out.println("        无矿井区块: " + (zeros.length() > 300 ? zeros.substring(0, 300) + "..." : zeros));
        }
        System.out.flush();
        System.exit(0);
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

    private ProbeMineshaftOrder() {}
}
