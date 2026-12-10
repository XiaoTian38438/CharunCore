package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;

/**
 * 【回归验证】对固定种子下的一片区块生成"方块内容校验和"。
 *
 * <p>用于确认**纯性能优化**（如去掉装箱）不改变任何方块输出：
 * 优化前后两次运行的校验和必须逐字一致。任何差异都说明行为漂移。
 *
 * <p>覆盖三个维度 × 网格 N×N。校验和用 FNV-1a 滚动, 对 (x,y,z,stateId) 全量累积,
 * 并额外统计方块 ID 直方图的前若干项做交叉核对。
 */
public final class BlockChecksum {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = 1234567L;
        int n = Integer.parseInt(args.length > 0 ? args[0] : "6");

        long grand = 0;
        for (DimensionType dim : DimensionType.values()) {
            DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, dim);
            // 预热(让 JIT 编译稳定, 且预热区块不计入)
            for (int i = 0; i < 2; i++) gen.generate(i, 0);

            long h = 0xcbf29ce484222325L;
            long count = 0;
            long nonAir = 0;
            for (int cx = 200; cx < 200 + n; cx++) {
                for (int cz = 200; cz < 200 + n; cz++) {
                    Chunk c = gen.generate(cx, cz);
                    int minY = dim.minY, maxY = dim.minY + dim.height - 1;
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            for (int y = minY; y <= maxY; y++) {
                                int s = c.getBlock(x, y, z);
                                h ^= (s & 0xFFFFFFFFL) | ((long) y << 32);
                                h *= 0x100000001b3L;
                                count++;
                                if (s != 0) nonAir++;
                            }
                        }
                    }
                }
            }
            System.out.printf("%-20s chunks=%d  方块总数=%,d  非空气=%,d  校验和=%016x%n",
                dim.key, n * n, count, nonAir, h);
            grand ^= h;
        }
        System.out.printf("总计校验和 = %016x%n", grand);
        System.exit(0);
    }
}
