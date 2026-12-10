package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.structure2.ConcentricRingsStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureSet;

/**
 * 【方向 A 修复验证】导要塞（strongholds）环带区块位置。
 *
 * <p>用途：在改 {@code findBiomeHorizontal} 扫描语义前后各跑一次，对比位置是否变化，
 * 以及单次定位耗时。原版间距 32 区块、每世界 128 座要塞。
 */
public final class StrongholdRingProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;

        // 确保 resolver 已装好（用主世界生成器构造副作用注册）
        new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);

        StructureSet set = StructureSet.get("strongholds");
        if (set == null || set.getRings() == null) {
            System.out.println("strongholds set 缺失");
            System.exit(1);
        }
        ConcentricRingsStructurePlacement rings = set.getRings();

        long t0 = System.nanoTime();
        var positions = rings.ringPositions(seed);
        long dt = System.nanoTime() - t0;

        System.out.printf("seed=%d  要塞数=%d  耗时=%.1f ms%n", seed, positions.size(), dt / 1e6);

        // 打印并按 (x,z) 排序输出前若干，便于逐字对比
        positions.sort((p, q) -> p[0] != q[0] ? Integer.compare(p[0], q[0]) : Integer.compare(p[1], q[1]));
        StringBuilder sb = new StringBuilder();
        for (int[] p : positions) sb.append(p[0]).append(',').append(p[1]).append(' ');
        System.out.println("位置: " + sb.toString().trim());

        // 汇总校验和(位置序列的 FNV-1a)，便于一眼对比
        long h = 0xcbf29ce484222325L;
        for (int[] p : positions) {
            for (int v : p) {
                for (int b = 0; b < 4; b++) {
                    h ^= (v >>> (b * 8)) & 0xFF;
                    h *= 0x100000001b3L;
                }
            }
        }
        System.out.printf("位置校验和 = %016x%n", h);
        System.exit(0);
    }
}
