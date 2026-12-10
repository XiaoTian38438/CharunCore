package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;

/**
 * #46 续 10：宽范围反解真值晶洞的 (区块, idx, 原点约定)。
 *
 * <p>真值：种子 1234567，晶洞中心 (19,10,13)。
 *
 * <p>同时试两种「原点约定」：
 * <pre>
 *   M: pos = ChunkPos.getMiddleBlockPosition(minY) = (cx*16+8, ·, cz*16+8)   // 反编译确认
 *   C: pos = (cx*16, ·, cz*16)                                                // 旧实现
 * </pre>
 * 并扩大 idx 到 0..512、区块到 0..7，列出所有「origin 落在 中心 ±0..6」的组合。
 */
public final class ProbeGeodeWide {

    static final long SEED = 1234567L;
    static final int TX = 19, TZ = 13;

    public static void main(String[] args) {
        com.CharunCore.server.utils.BlockStateHelper.init();
        System.out.println("=== 宽范围反解（idx 0..512, 区块 0..7, 原点 M/C）===");
        for (String mode : new String[]{"M", "C"}) {
            int hits = 0;
            for (int cz = 0; cz <= 7; cz++) {
                for (int cx = 0; cx <= 7; cx++) {
                    int ox = mode.equals("M") ? (cx << 4) + 8 : (cx << 4);
                    int oz = mode.equals("M") ? (cz << 4) + 8 : (cz << 4);
                    for (int idx = 0; idx < 512; idx++) {
                        WorldgenRandom w = new WorldgenRandom(new XoroshiroRandomSource(0L));
                        long deco = w.setDecorationSeed(SEED, ox, oz);
                        WorldgenRandom r = new WorldgenRandom(new XoroshiroRandomSource(0L));
                        r.setFeatureSeed(deco, idx, 2);
                        if (!(r.nextFloat() < 1.0F / 24.0F)) continue;
                        int dx = r.nextInt(16);
                        int dz = r.nextInt(16);
                        int x = ox + dx, z = oz + dz;
                        if (x >= TX - 6 && x <= TX && z >= TZ - 6 && z <= TZ) {
                            System.out.printf("  模式%s 区块(%d,%d) idx=%-4d origin=(%d,%d) Δ=(%d,%d)%n",
                                mode, cx, cz, idx, x, z, x - TX, z - TZ);
                            hits++;
                        }
                    }
                }
            }
            System.out.println("模式" + mode + " 命中 " + hits);
        }
        System.out.flush();
        System.exit(0);
    }

    private ProbeGeodeWide() {}
}
