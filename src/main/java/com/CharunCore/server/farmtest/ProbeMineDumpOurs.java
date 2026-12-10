package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

import java.util.HashMap;
import java.util.Map;

/** 把**我方**生成器在给定区域内的矿井方块坐标导出到文件（方法学对照用）。 */
public final class ProbeMineDumpOurs {
    public static void main(String[] args) {
        BlockStateHelper.init();
        int x0 = Integer.parseInt(args[0]), z0 = Integer.parseInt(args[1]);
        int x1 = Integer.parseInt(args[2]), z1 = Integer.parseInt(args[3]);
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        Map<Long, Chunk> cache = new HashMap<>();
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (int cx = Math.floorDiv(x0, 16); cx <= Math.floorDiv(x1, 16); cx++) {
            for (int cz = Math.floorDiv(z0, 16); cz <= Math.floorDiv(z1, 16); cz++) {
                long key = (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
                Chunk c = cache.get(key);
                if (c == null) { c = gen.generate(cx, cz); cache.put(key, c); }
                for (int y = -64; y < 320; y++) {
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            int wx = cx * 16 + lx, wz = cz * 16 + lz;
                            if (wx < x0 || wx > x1 || wz < z0 || wz > z1) continue;
                            if (!isMine(c.getBlock(lx, y, lz))) continue;
                            sb.append(wx).append(',').append(y).append(',').append(wz).append('\n');
                            n++;
                        }
                    }
                }
            }
        }
        try {
            java.nio.file.Files.write(java.nio.file.Paths.get("tmp-truth/.oursMine.txt"),
                sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception ex) { System.out.println("写入失败: " + ex); }
        System.out.println("导出我方矿井方块 " + n + " 个 → tmp-truth/.oursMine.txt");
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

    private ProbeMineDumpOurs() {}
}
