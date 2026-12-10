package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 8：逐区块打印晶洞的 origin 候选（已用 +8 中块坐标 + 原版 idx=3）。
 *
 * <p>原版 {@code eqg.a} 反编译要点：
 * <pre>
 *   pos = ChunkPos.getMiddleBlockPosition(minY)          // (cx*16+8, minY, cz*16+8)
 *   decoSeed = worldgenRandom.setDecorationSeed(seed, pos.getX(), pos.getZ())
 *   ...
 *   worldgenRandom.setFeatureSeed(decoSeed, idx, step)
 *   placedFeature.placeWithBiomeCheck(level, this, random, pos)
 * </pre>
 * <p>因此 rarity_filter 用的是 {@code pos = (cx*16+8, minY, cz*16+8)}。
 */
public final class ProbeGeodeOrigin {

    static final long SEED = 1234567L;

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        int idx = 3;
        System.out.println("=== 各区块晶洞 origin（原版：pos=(cx*16+8, minY, cz*16+8), idx=" + idx + "）===");
        for (int cz = 0; cz <= 5; cz++) {
            for (int cx = 0; cx <= 5; cx++) {
                int decoX = (cx << 4) + 8;
                int decoZ = (cz << 4) + 8;
                WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                long deco = w.setDecorationSeed(SEED, decoX, decoZ);
                WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                r.setFeatureSeed(deco, idx, 2);
                boolean pass = r.nextFloat() < 1.0F / 24.0F;
                int dx = r.nextInt(16);
                int dz = r.nextInt(16);
                int y = -58 + r.nextInt(30 - (-58) + 1);   // min=above_bottom(6)=-58, max=30
                if (pass) {
                    System.out.printf("区块(%d,%d) deco=%d  pass=TRUE  origin=(%d, y=%d, %d)%n",
                        cx, cz, deco, decoX + dx, y, decoZ + dz);
                }
            }
        }
        System.out.println();
        System.out.println("★ 真值晶洞中心 = (19, 10, 13)");
        System.out.flush();
        System.exit(0);
    }

    private ProbeGeodeOrigin() {}
}
