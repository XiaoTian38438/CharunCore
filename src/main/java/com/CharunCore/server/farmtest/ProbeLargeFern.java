package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;

import java.util.HashMap;
import java.util.Map;

/**
 * #112 诊断：`large_fern` 只有真值 61%（144 区块：真值 698 / 我方 427）。
 *
 * <p>要点：`patch_large_fern` 的 `TRACE_BLOCKS` 记的是**成功次数**（= 株数），
 * 每株应落 2 个方块（`half=lower` + `half=upper`）。实测 290 次成功却只有 427 个方块
 * ⇒ **每株只有 1.47 块**，说明上半段在真实世界里被弄丢了。
 *
 * <p>本探针在**平整草地**上跑同一个特征，分别统计「株数（lower 数）」与「方块总数」，
 * 直接判定"1 株是否稳定落 2 块"。
 *
 * <p>用法：{@code ProbeLargeFern [calls=40] [seed=1234567]}
 */
public final class ProbeLargeFern {

    private static final int FLOOR_Y = 63;
    private static final int SURFACE_Y = 64;

    public static void main(String[] args) {
        BlockStateHelper.init();
        int calls = args.length > 0 ? Integer.parseInt(args[0]) : 40;
        long seed0 = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;

        int totalLower = 0, totalUpper = 0, totalSuccess = 0;
        int taiga = RegistryHelper.biomeNameToId("taiga");
        for (int i = 0; i < calls; i++) {
            WorldGenLevel lv = flat();
            FeaturePipeline.place("patch_large_fern", lv, 0, 0,
                new XoroshiroRandomSource(seed0 + i * 7919L), (bx, bz) -> taiga);
            int lower = 0, upper = 0;
            for (int x = -16; x < 32; x++) {
                for (int z = -16; z < 32; z++) {
                    for (int y = SURFACE_Y - 8; y <= SURFACE_Y + 10; y++) {
                        int st = lv.getBlock(x, y, z);
                        if (!"large_fern".equals(base(st))) continue;
                        if ("lower".equals(BlockStateHelper.getProp(st, "half"))) lower++;
                        else if ("upper".equals(BlockStateHelper.getProp(st, "half"))) upper++;
                    }
                }
            }
            totalLower += lower;
            totalUpper += upper;
            if (i < 5) {
                System.out.println("  call#" + i + " lower=" + lower + " upper=" + upper
                    + " (方块合计 " + (lower + upper) + ")");
            }
        }
        System.out.println("=== patch_large_fern 平整草地（" + calls + " 次调用）===");
        System.out.printf("  lower(株数)=%d  upper=%d  方块合计=%d  每株=%.2f%n",
            totalLower, totalUpper, totalLower + totalUpper,
            totalLower == 0 ? 0.0 : (double) (totalLower + totalUpper) / totalLower);
        System.out.flush();
        System.exit(0);
    }

    private static WorldGenLevel flat() {
        Map<Long, Chunk> w = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                w.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
        WorldGenLevel lv = new WorldGenLevel(0, 0, w, 1L, 63, -64, 384);
        int grass = BlockStateHelper.getDefault("grass_block");
        int dirt = BlockStateHelper.getDefault("dirt");
        int stone = BlockStateHelper.getDefault("stone");
        for (int x = -16; x < 32; x++) {
            for (int z = -16; z < 32; z++) {
                for (int y = -64; y < FLOOR_Y; y++) {
                    lv.setBlock(x, y, z, y > FLOOR_Y - 4 ? dirt : stone);
                }
                lv.setBlock(x, FLOOR_Y, z, grass);
            }
        }
        return lv;
    }

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return null;
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private ProbeLargeFern() {}
}
