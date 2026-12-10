package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/** #46 续 11：模式 M 下 (idx, step) 联合反解。 */
public final class ProbeGeodeStepIdx {

    static final long SEED = 1234567L;
    static final int TX = 19, TZ = 13;

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        System.out.println("=== 模式M (cx*16+8) 下 (idx, step) 联合反解 ===");
        for (int step = 0; step <= 10; step++) {
            for (int cz = 0; cz <= 3; cz++) {
                for (int cx = 0; cx <= 3; cx++) {
                    int ox = (cx << 4) + 8, oz = (cz << 4) + 8;
                    for (int idx = 0; idx < 64; idx++) {
                        WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                        long deco = w.setDecorationSeed(SEED, ox, oz);
                        WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                        r.setFeatureSeed(deco, idx, step);
                        if (!(r.nextFloat() < 1.0F / 24.0F)) continue;
                        int dx = r.nextInt(16), dz = r.nextInt(16);
                        int x = ox + dx, z = oz + dz;
                        if (x >= TX - 6 && x <= TX && z >= TZ - 6 && z <= TZ) {
                            System.out.printf("  step=%d 区块(%d,%d) idx=%-3d origin=(%d,%d) Δ=(%d,%d)%n",
                                step, cx, cz, idx, x, z, x - TX, z - TZ);
                        }
                    }
                }
            }
        }
        System.out.flush();
        System.exit(0);
    }

    private ProbeGeodeStepIdx() {}
}
