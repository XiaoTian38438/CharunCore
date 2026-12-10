package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

/** 定位"雪悬空"：dump 雪块所在整列，看支撑是被谁抹掉的。 */
public final class ProbeSnowFloat {

    public static void main(String[] args) {
        BlockStateHelper.init();
        DensityRouterChunkGenerator.JSON_VEG = true;
        int cx = args.length > 0 ? Integer.parseInt(args[0]) : -386;
        int cz = args.length > 1 ? Integer.parseInt(args[1]) : -315;
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        Chunk c = gen.generate(cx, cz);
        int found = 0;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                for (int y = 60; y < 140; y++) {
                    String nm = name(c.getBlock(lx, y, lz));
                    if (!"snow".equals(nm)) continue;
                    String below = name(c.getBlock(lx, y - 1, lz));
                    if (below != null && !"air".equals(below)) continue;
                    found++;
                    if (found > 4) continue;
                    System.out.println("── snow 悬空 @ (" + (cx * 16 + lx) + "," + y + ","
                        + (cz * 16 + lz) + ") 整列 ──");
                    for (int yy = y + 3; yy >= y - 8; yy--) {
                        System.out.println("    y=" + yy + "  " + name(c.getBlock(lx, yy, lz)));
                    }
                }
            }
        }
        System.out.println("该区块 snow 悬空总数 = " + found);
        System.out.flush();
        System.exit(0);
    }

    private static String name(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return st == 0 ? "air" : ("state#" + st);
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private ProbeSnowFloat() {}
}
