package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 14：装饰中心 +8 模式下的 (chunk, idx) → origin 反解。
 *
 * <p>原版 applyBiomeDecoration 的装饰中心是
 * {@code ChunkPos.getMiddleBlockPosition(minY)} = (cx*16+8, minY, cz*16+8)。
 * 前一个探针 {@code ProbeGeodeIdx3} 用的是 cx*16（少 +8），
 * 因此本探针修正为 +8，与真实管线一致。
 */
public final class ProbeGeodePlus8 {
    static final long SEED = 1234567L;
    static final int TRUTH_X = 19, TRUTH_Z = 13;   // 真值盒中心

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        System.out.println("=== 装饰中心 +8 模式：区块 × idx → origin ===");
        int[] idxs = {0,1,2,3,4,5};
        for (int cz = 0; cz <= 3; cz++) {
            for (int cx = 0; cx <= 3; cx++) {
                int dcx = cx*16+8, dcz = cz*16+8;
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, dcx, dcz);
                StringBuilder sb = new StringBuilder();
                sb.append(String.format("区块(%d,%d) ctr=(%3d,%3d) deco=%-20d", cx, cz, dcx, dcz, deco));
                for (int idx : idxs) {
                    WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                    r.setFeatureSeed(deco, idx, 2);
                    boolean pass = r.nextFloat() < 1.0F/24.0F;
                    int dx = r.nextInt(16), dz = r.nextInt(16);
                    int ox = dcx + dx, oz = dcz + dz;
                    boolean near = Math.abs(ox-TRUTH_X)<=8 && Math.abs(oz-TRUTH_Z)<=8;
                    if (pass || near) {
                        sb.append(String.format("  [idx=%d pass=%-5s ->(%3d,%3d)]", idx, pass, ox, oz));
                    }
                }
                System.out.println(sb);
            }
        }
        System.out.println("\n★ 真值盒中心 (" + TRUTH_X + "," + TRUTH_Z + ")，origin 应≈(14..16, 4..8)");
        System.out.flush();
        System.exit(0);
    }
    private ProbeGeodePlus8() {}
}
