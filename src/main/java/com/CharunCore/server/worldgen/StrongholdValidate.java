package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.structure2.ConcentricRingsStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureSet;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 【要塞环带回归】跨多个种子的不变量校验（一次 JVM 内跑完）。
 *
 * <p>校验项（全部必须通过）：
 * <ol>
 *   <li>要塞数量 == 128（原版每世界 128 座）；</li>
 *   <li>无重复区块位置（水库抽样不应产生碰撞）；</li>
 *   <li>环带分布 == {@code [3,6,10,15,21,28,36,9]}（环 k 中心 128+192k 区块，半宽 96）；</li>
 *   <li>全部落在合理半径区间内，无"未归类"点。</li>
 * </ol>
 *
 * <p>用法: {@code StrongholdValidate [seed1 seed2 ...]}（缺省用一组含边界值的种子）。
 * 失败时以非 0 退出码结束，便于 CI/脚本判定。
 */
public final class StrongholdValidate {

    /** 原版环带点数分布（三角数 T(n+1)，最外环特殊为 9）。 */
    private static final int[] EXPECTED_RINGS = {3, 6, 10, 15, 21, 28, 36, 9};

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();

        long[] seeds;
        if (args.length > 0) {
            seeds = new long[args.length];
            for (int i = 0; i < args.length; i++) seeds[i] = Long.parseLong(args[i]);
        } else {
            seeds = new long[]{1234567L, 42L, 1L, 0L, -1L, 2147483647L,
                               Long.MAX_VALUE, 1234567890123L};
        }

        // 建一次主世界生成器以装好 resolver（按维度归档）
        new DensityRouterChunkGenerator(seeds[0], DimensionType.OVERWORLD);
        StructureSet set = StructureSet.get("strongholds");
        if (set == null || set.getRings() == null) {
            System.err.println("strongholds structure_set 缺失");
            System.exit(2);
        }
        ConcentricRingsStructurePlacement rings = set.getRings();

        int failed = 0;
        for (long seed : seeds) {
            boolean ok = validateOne(rings, seed);
            if (!ok) failed++;
        }
        System.out.printf("%n=== 要塞环带校验: %d/%d 种子通过 ===%n",
            seeds.length - failed, seeds.length);
        System.exit(failed == 0 ? 0 : 1);
    }

    private static boolean validateOne(ConcentricRingsStructurePlacement rings, long seed) {
        List<int[]> pos = rings.ringPositions(seed);
        int n = pos.size();
        Set<Long> uniq = new HashSet<>();
        int dup = 0;
        int[] bands = new int[8];
        int other = 0;
        double minR = Double.MAX_VALUE, maxR = 0;
        for (int[] p : pos) {
            long key = ((long) p[0] << 32) | (p[1] & 0xFFFFFFFFL);
            if (!uniq.add(key)) dup++;
            double r = Math.hypot(p[0], p[1]);   // 区块坐标半径
            minR = Math.min(minR, r);
            maxR = Math.max(maxR, r);
            boolean hit = false;
            for (int k = 0; k < 8; k++) {
                if (r >= 32 + 192.0 * k && r <= 224 + 192.0 * k) { bands[k]++; hit = true; break; }
            }
            if (!hit) other++;
        }
        boolean ok = n == 128 && dup == 0 && other == 0 && java.util.Arrays.equals(bands, EXPECTED_RINGS);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) { if (i > 0) sb.append(','); sb.append(bands[i]); }
        System.out.printf("seed=%-20d n=%3d dup=%d rings=[%s] rChunk[%.0f,%.0f] %s%n",
            seed, n, dup, sb, minR, maxR, ok ? "OK" : "FAIL");
        return ok;
    }
}
