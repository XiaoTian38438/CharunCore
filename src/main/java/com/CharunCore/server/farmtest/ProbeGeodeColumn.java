package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;

/** 打印真值世界若干列的方块，用于判断 cave_air 是洞穴还是结构/刷怪房。 */
public final class ProbeGeodeColumn {
    public static void main(String[] args) {
        BlockStateHelper.init();
        int[][] cols = {{15, 15}, {16, 15}, {15, 13}, {14, 14}, {20, 14}, {18, 13}};
        File region = new File("tmp-truth/world/region");
        for (int[] c : cols) {
            int x = c[0], z = c[1];
            int cx = x >> 4, cz = z >> 4;
            NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
            if (tn == null) { System.out.println("(" + x + ",*, " + z + ") 无区块"); continue; }
            Map<Integer, int[]> sec = decode(tn);
            StringBuilder sb = new StringBuilder();
            for (int y = -5; y <= 25; y++) {
                int[] s = sec.get(y >> 4);
                int st = s == null ? 0 : s[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
                sb.append(y).append(':').append(BlockStateHelper.getName(st)).append(' ');
            }
            System.out.println("列(" + x + "," + z + "): " + sb);
        }
        // 统计该区域 cave_air 总量 + 结构特征方块
        // ★ 每个 section 只数一次（早前版本在 y 循环里对整 section 重复计数 → 16× 虚高）。
        int caveAir = 0, spawner = 0, planks = 0, cobweb = 0, air = 0;
        int caId = BlockStateHelper.getDefault("cave_air");
        int spId = BlockStateHelper.getDefault("spawner");
        int airId = BlockStateHelper.getDefault("air");
        for (int cx = 0; cx < 3; cx++) for (int cz = 0; cz < 3; cz++) {
            NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
            if (tn == null) continue;
            Map<Integer, int[]> sec = decode(tn);
            for (int si = -4; si <= 3; si++) {          // y -64..59
                int[] s = sec.get(si);
                if (s == null) continue;
                for (int i = 0; i < 4096; i++) {
                    int st = s[i];
                    if (st == caId) caveAir++;
                    else if (st == airId) air++;
                    else if (st == spId) spawner++;
                    String n = BlockStateHelper.getName(st);
                    if (n != null) {
                        if (n.startsWith("oak_planks") || n.startsWith("oak_fence")) planks++;
                        if (n.startsWith("cobweb")) cobweb++;
                    }
                }
            }
        }
        int total = 9 * 8 * 4096;
        System.out.println("真值 区块(0..2,0..2) Y[-64..59]: cave_air=" + caveAir + " air=" + air
            + " spawner=" + spawner + " oak_planks/fence=" + planks + " cobweb=" + cobweb
            + "  (air占比 " + String.format("%.2f%%", 100.0 * air / total) + ")");

        // ★ 对照：我方生成器的同一区域结构特征方块计数
        com.CharunCore.server.world.DimensionType dt = com.CharunCore.server.world.DimensionType.OVERWORLD;
        com.CharunCore.server.worldgen.DensityRouterChunkGenerator gen =
            new com.CharunCore.server.worldgen.DensityRouterChunkGenerator(1234567L, dt);
        int mCaveAir = 0, mSpawner = 0, mPlanks = 0, mCobweb = 0, mAir = 0;
        for (int cx = 0; cx < 3; cx++) for (int cz = 0; cz < 3; cz++) {
            com.CharunCore.server.world.chunk.Chunk c = gen.generate(cx, cz);
            for (int y = -64; y <= 59; y++) for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
                int st = c.getBlock(lx, y, lz);
                if (st == caId) mCaveAir++;
                else if (st == airId) mAir++;
                else if (st == spId) mSpawner++;
                String n = BlockStateHelper.getName(st);
                if (n != null) {
                    if (n.startsWith("oak_planks") || n.startsWith("oak_fence")) mPlanks++;
                    if (n.startsWith("cobweb")) mCobweb++;
                }
            }
        }
        System.out.println("我方 区块(0..2,0..2) Y[-64..59]: cave_air=" + mCaveAir + " air=" + mAir
            + " spawner=" + mSpawner + " oak_planks/fence=" + mPlanks + " cobweb=" + mCobweb
            + "  (air占比 " + String.format("%.2f%%", 100.0 * mAir / total) + ")");
        System.out.flush();
        System.exit(0);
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

    private ProbeGeodeColumn() {}
}
