package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;

/**
 * #46 临时探针：真值 vs 项目的**空气方块类型逐段分布**。
 *
 * <p>动因（决定性矛盾）：
 * <ul>
 *   <li>ProbeCaves 实测「cave_air IoU = 0.00%, onlyOurs=0」—— 项目从不产出 cave_air；</li>
 *   <li>但全量反编译(4645 文件)证实原版 carver 与 Aquifer 都只写 AIR/WATER/LAVA，
 *       从不写 CAVE_AIR（CAVE_AIR 仅出现在 7 处，全是标签与 CaveFeatures 的 rooted_azalea）；</li>
 *   <li>而真值 y=0..15 确有 502 格 cave_air，y=16 以上与 y&lt;0 全都没有。</li>
 * </ul>
 * 这个矛盾必须实测拆解，不能推测。本探针把每个 y 段的空气类型全部列出：
 * air / cave_air / water / lava 各多少，以及真值洞穴里是否泡在水里。
 */
public final class ProbeCaveAirOrigin {

    static final long SEED = 1234567L;
    static final String TRUTH = "tmp-truth/world";

    private static final String[] KINDS = {"air", "cave_air", "water", "lava"};
    private static final int[] YSEG_LO = {-64, -48, -32, -16, 0, 16, 32, 64, 160};
    private static final int NSEG = YSEG_LO.length - 1;

    public static void main(String[] args) {
        BlockStateHelper.init();
        int chunks = args.length > 0 ? Integer.parseInt(args[0]) : 2;

        DensityRouterChunkGenerator gen =
                new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        File region = new File(TRUTH + "/region");

        // [段][真值|我方][air, cave_air, water, lava]
        long[][][] cnt = new long[2][NSEG][4];
        long[] truthAirTotal = new long[4];
        long[] oursAirTotal = new long[4];

        for (int cx = 0; cx < chunks; cx++) {
            for (int cz = 0; cz < chunks; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Map<Integer, int[]> truth = decode(tn);
                Chunk ours = gen.generate(cx, cz);

                for (int y = -64; y < 320; y++) {
                    int seg = segOf(y);
                    int[] sec = truth.get(y >> 4);
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            if (sec != null) {
                                int t = sec[((y & 15) << 8) | (lz << 4) | lx];
                                int k = kindOf(t);
                                if (k >= 0) { cnt[0][seg][k]++; truthAirTotal[k]++; }
                            }
                            int o = ours.getBlock(lx, y, lz);
                            int ko = kindOf(o);
                            if (ko >= 0) { cnt[1][seg][ko]++; oursAirTotal[ko]++; }
                        }
                    }
                }
            }
        }

        System.out.println("=== 真值空气类总计: air=" + truthAirTotal[0]
                + " cave_air=" + truthAirTotal[1]
                + " water=" + truthAirTotal[2] + " lava=" + truthAirTotal[3]);
        System.out.println("=== 我方空气类总计: air=" + oursAirTotal[0]
                + " cave_air=" + oursAirTotal[1]
                + " water=" + oursAirTotal[2] + " lava=" + oursAirTotal[3]);

        System.out.println();
        System.out.println("y段        | 真值: air  cave_air  water   lava"
                + "  | 我方: air  cave_air  water   lava");
        for (int s = 0; s < NSEG; s++) {
            long tSum = sum(cnt[0][s]), oSum = sum(cnt[1][s]);
            if (tSum == 0 && oSum == 0) continue;
            System.out.printf("%-11s| %8d %9d %7d %6d  | %8d %9d %7d %6d%n",
                    YSEG_LO[s] + ".." + (YSEG_LO[s + 1] - 1),
                    cnt[0][s][0], cnt[0][s][1], cnt[0][s][2], cnt[0][s][3],
                    cnt[1][s][0], cnt[1][s][1], cnt[1][s][2], cnt[1][s][3]);
        }

        System.out.println();
        System.out.println("★ 判读:");
        if (truthAirTotal[1] > 0 && oursAirTotal[1] == 0) {
            System.out.println("  - 真值有 cave_air=" + truthAirTotal[1] + "，我方 0");
            long hiT = 0, hiO = 0;
            for (int s = 0; s < NSEG; s++) { hiT += cnt[0][s][1]; hiO += cnt[1][s][1]; }
            System.out.println("  - cave_air 全部集中在: ");
            for (int s = 0; s < NSEG; s++) {
                if (cnt[0][s][1] > 0) {
                    System.out.println("      y=" + YSEG_LO[s] + ".." + (YSEG_LO[s + 1] - 1)
                            + " : " + cnt[0][s][1]);
                }
            }
        }
        if (truthAirTotal[2] == 0 && oursAirTotal[2] > 0) {
            System.out.println("  - 真值 water=0 而我方 water>0 => 含水层语义不符");
        }
        System.out.flush();
        System.exit(0);
    }

    private static long sum(long[] a) {
        long s = 0;
        for (long v : a) s += v;
        return s;
    }

    private static int segOf(int y) {
        for (int i = 0; i < NSEG; i++) {
            if (y < YSEG_LO[i + 1]) return i;
        }
        return NSEG - 1;
    }

    /** @return 0=air 1=cave_air 2=water 3=lava, -1=非空气类 */
    private static int kindOf(int st) {
        if (st == 0) return 0;
        String n = BlockStateHelper.getName(st);
        if (n == null) return -1;
        if (n.startsWith("minecraft:")) n = n.substring(10);
        switch (n) {
            case "air": return 0;
            case "cave_air": return 1;
            case "water": return 2;
            case "lava": return 3;
            default: return -1;
        }
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod(
                    "decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private ProbeCaveAirOrigin() {
    }
}