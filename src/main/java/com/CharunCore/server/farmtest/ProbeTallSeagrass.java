package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

/** 定位 jsonVeg 下端到端 tall_seagrass 计数为奇数的原因：找出孤立的半段并 dump 整列。 */
public final class ProbeTallSeagrass {

    public static void main(String[] args) {
        BlockStateHelper.init();
        DensityRouterChunkGenerator.JSON_VEG = true;
        int tl = BlockStateHelper.withProp(BlockStateHelper.getDefault("tall_seagrass"), "half", "lower");
        int tu = BlockStateHelper.withProp(BlockStateHelper.getDefault("tall_seagrass"), "half", "upper");
        System.out.println("lower=" + tl + " upper=" + tu);
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        int lower = 0, upper = 0, loneLower = 0, loneUpper = 0;
        StringBuilder sb = new StringBuilder();
        for (int cx = 0; cx < 6; cx++) {
            for (int cz = 0; cz < 6; cz++) {
                Chunk c = gen.generate(cx, cz);
                for (int y = -64; y < 200; y++) {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            int st = c.getBlock(x, y, z);
                            if (st == tl) {
                                lower++;
                                if (c.getBlock(x, y + 1, z) != tu) {
                                    loneLower++;
                                    if (loneLower <= 3) sb.append(dump(c, x, y, z, "lower 孤立"));
                                }
                            } else if (st == tu) {
                                upper++;
                                if (c.getBlock(x, y - 1, z) != tl) {
                                    loneUpper++;
                                    if (loneUpper <= 3) sb.append(dump(c, x, y, z, "upper 孤立"));
                                }
                            }
                        }
                    }
                }
            }
        }
        System.out.println("lower=" + lower + " upper=" + upper
            + " 孤立lower=" + loneLower + " 孤立upper=" + loneUpper);
        System.out.print(sb);
        System.out.flush();
        System.exit(0);
    }

    private static String dump(Chunk c, int x, int y, int z, String tag) {
        StringBuilder sb = new StringBuilder("── " + tag + " @(" + x + "," + y + "," + z + ") ──\n");
        for (int yy = y + 4; yy >= y - 6; yy--) {
            sb.append("    y=").append(yy).append("  ")
              .append(name(c.getBlock(x, yy, z))).append('\n');
        }
        return sb.toString();
    }

    private static String name(int st) {
        String nm = BlockStateHelper.getName(st);
        return nm == null ? (st == 0 ? "air" : ("state#" + st)) : nm;
    }

    private ProbeTallSeagrass() {}
}
