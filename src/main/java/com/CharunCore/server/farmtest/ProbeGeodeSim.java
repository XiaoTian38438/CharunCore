package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.world.gen.NormalNoise;

import java.util.ArrayList;
import java.util.List;

/**
 * #46 续 14：用项目自身的 RNG 精确复刻原版 {@code GeodeFeature.place}（{@code eyd.a}）
 * 的**几何**（只算「哪些格子属于晶洞」，不写方块），扫描 (chunk, idx)，找出
 * 与真值包围盒 {@code X[14..24] Y[4..17] Z[9..20]} 一致的组合。
 *
 * <p>对照 {@code tmp-truth/tools/allsrc/eyd.java}：
 * <pre>
 *   numPoints = distribution_points.sample(rng)      // UniformInt(3,4) 双层
 *   span      = numPoints / outerWallDistance.getMaxValue()   // 6
 *   t16 = 1/sqrt(layers.filling=1.7)
 *   t17 = 1/sqrt(inner_layer=2.2 + span)
 *   t18 = 1/sqrt(middle_layer=3.2 + span)
 *   t19 = 1/sqrt(outer_layer=4.2 + span)
 *   t20 = 1/sqrt(crack.baseCrackSize=2.0 + nextDouble()/2 + (numPoints>3 ? span : 0))
 *   generateCracks = nextFloat() < 0.95
 *   points: numPoints 次 { o1,o2,o3 = outer_wall_distance.sample (3 次独立) ;
 *                          off = point_offset.sample ; points += (pos+o1,o2,o3, off) }
 *   crackBase: roll=nextInt(4) ; r=numPoints*2+1 ; 3 个基点
 *   noise = NormalNoise(new WorldgenRandom(new LegacyRandomSource(levelSeed)), -4, {1.0})
 *   主循环 33^3：sumP = Σ invSqrt(dist²+off) + noise*0.05 ; sumC = 同（crack 点）
 *     if (sumP < t19) skip
 *     if (cracks && sumC >= t20 && sumP < t16) -> crack 格
 *     if (sumP >= t16) -> filling(air)
 *     if (sumP >= t17) -> inner(budding/amethyst)
 *     if (sumP >= t18) -> middle(calcite)
 *     if (sumP >= t19) -> outer(smooth_basalt)
 * </pre>
 */
public final class ProbeGeodeSim {

    static final long SEED = 1234567L;
    // 真值包围盒（ProbeGeodeBBox 实测，晶洞方块 = smooth_basalt/calcite/amethyst_block/budding + buds）
    static final int TX0 = 14, TX1 = 24, TY0 = 4, TY1 = 17, TZ0 = 9, TZ1 = 20;

    public static void main(String[] args) {
        BlockStateHelper.init();
        System.out.println("=== 晶洞几何模拟反解（真值 bbox X[14..24] Y[4..17] Z[9..20]）===");

        // 只考虑晶洞方块（不含 buds，后者是 potential placement，很少且只在表面上）
        best = null;
        for (int cz = 0; cz <= 3; cz++) {
            for (int cx = 0; cx <= 3; cx++) {
                int ox0 = (cx << 4), oz0 = (cz << 4);
                for (int idx = 0; idx < 1024; idx++) {
                    WorldgenRandom decoRng = new WorldgenRandom(new XoroshiroRandomSource(0L));
                    long deco = decoRng.setDecorationSeed(SEED, ox0, oz0);
                    // 先做轻量的 rarity_filter 预筛（nextFloat()<1/24）+ in_square，
                    // 只有通过的才跑几何 —— 否则 4x4x128 次 33^3 会超时。
                    WorldgenRandom pre = new WorldgenRandom(new XoroshiroRandomSource(0L));
                    pre.setFeatureSeed(deco, idx, 2);
                    if (!(pre.nextFloat() < 1.0F / 24.0F)) continue;
                    int ox = ox0 + pre.nextInt(16);
                    int oz = oz0 + pre.nextInt(16);
                    Result r = simulate(pre, ox, oz, deco);
                    if (r == null) continue;
                    compare(cx, cz, idx, ox, oz, r);
                }
            }
        }
        System.out.println();
        System.out.println("★ 最优候选：");
        if (best == null) System.out.println("  （无）");
        else System.out.printf("  区块(%d,%d) idx=%d origin=(%d,%d)  模拟 bbox X[%d..%d] Y[%d..%d] Z[%d..%d]%n",
            best.cx, best.cz, best.idx, best.ox, best.oz,
            best.r.px0, best.r.px1, best.r.py0, best.r.py1, best.r.pz0, best.r.pz1);
        System.out.flush();
        System.exit(0);
    }

    static Best best;

    static void compare(int cx, int cz, int idx, int ox, int oz, Result r) {
        // 真值 bbox 中心 (19,10,14)；模拟 bbox 中心
        int pcx = (r.px0 + r.px1) / 2, pcy = (r.py0 + r.py1) / 2, pcz = (r.pz0 + r.pz1) / 2;
        int tcx = (TX0 + TX1) / 2, tcy = (TY0 + TY1) / 2, tcz = (TZ0 + TZ1) / 2;
        int d = Math.abs(pcx - tcx) + Math.abs(pcy - tcy) + Math.abs(pcz - tcz);
        // 尺寸差
        int sd = Math.abs((r.px1 - r.px0) - (TX1 - TX0))
               + Math.abs((r.py1 - r.py0) - (TY1 - TY0))
               + Math.abs((r.pz1 - r.pz0) - (TZ1 - TZ0));
        if (best == null || d < best.d || (d == best.d && sd < best.sd)) {
            best = new Best(cx, cz, idx, ox, oz, r, d, sd);
        }
        if (d <= 2) {
            System.out.printf("  ★ 区块(%d,%d) idx=%-3d origin=(%d,%d) 模拟 bbox X[%d..%d] Y[%d..%d] Z[%d..%d] 中心距=%d%n",
                cx, cz, idx, ox, oz, r.px0, r.px1, r.py0, r.py1, r.pz0, r.pz1, d);
        }
    }

    record Best(int cx, int cz, int idx, int ox, int oz, Result r, int d, int sd) {}

    record Result(int px0, int px1, int py0, int py1, int pz0, int pz1, int count) {}

    /** 复刻 eyd.a 的几何判定，返回「非空气晶洞格」的包围盒。 */
    static Result simulate(RandomSource rng0, int ox, int oz, long deco) {
        RandomSource rng = rng0;
        // ★ height_range 是 placement 链的最后一环，在 feature.place **之前**执行：
        //   uniform(above_bottom(6)=-58 .. absolute(30))，单层 nextInt。
        //   顺序：rarity(nextFloat) -> in_square(2×nextInt16) -> height_range(nextInt) -> place
        int yOrigin = -58 + rng.nextInt(30 - (-58) + 1);

        int numPoints = uniform(rng, 3, 4);
        // outer_wall_distance max = 6 (JSON)
        double span = (double) numPoints / 6.0;
        double t16 = 1.0 / Math.sqrt(1.7);
        double t17 = 1.0 / Math.sqrt(2.2 + span);
        double t18 = 1.0 / Math.sqrt(3.2 + span);
        double t19 = 1.0 / Math.sqrt(4.2 + span);
        double t20 = 1.0 / Math.sqrt(2.0 + rng.nextDouble() / 2.0 + (numPoints > 3 ? span : 0.0));
        boolean cracks = rng.nextFloat() < 0.95F;

        // 分布点
        List<int[]> pts = new ArrayList<>();     // {dx,dy,dz,off}
        List<int[]> cracksPts = new ArrayList<>();
        for (int i = 0; i < numPoints; i++) {
            int a = uniform(rng, 4, 6);
            int b = uniform(rng, 4, 6);
            int c = uniform(rng, 4, 6);
            int off = uniform(rng, 1, 2);
            pts.add(new int[]{a, b, c, off});
        }
        if (cracks) {
            int roll = rng.nextInt(4);
            int r = numPoints * 2 + 1;
            if (roll == 0) { cracksPts.add(new int[]{r,7,0}); cracksPts.add(new int[]{r,5,0}); cracksPts.add(new int[]{r,1,0}); }
            else if (roll == 1) { cracksPts.add(new int[]{0,7,r}); cracksPts.add(new int[]{0,5,r}); cracksPts.add(new int[]{0,1,r}); }
            else if (roll == 2) { cracksPts.add(new int[]{r,7,r}); cracksPts.add(new int[]{r,5,r}); cracksPts.add(new int[]{r,1,r}); }
            else { cracksPts.add(new int[]{0,7,0}); cracksPts.add(new int[]{0,5,0}); cracksPts.add(new int[]{0,1,0}); }
        }
        // NormalNoise
        WorldgenRandom noiseRng = new WorldgenRandom(new LegacyRandomSource(SEED));
        NormalNoise noise = new NormalNoise(noiseRng,
            new NormalNoise.NoiseParameters(-4, new double[]{1.0}));

        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE;
        int y0 = Integer.MAX_VALUE, y1 = Integer.MIN_VALUE;
        int z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
        int cnt = 0;
        for (int dx = -16; dx <= 16; dx++) {
            for (int dy = -16; dy <= 16; dy++) {
                for (int dz = -16; dz <= 16; dz++) {
                    int wx = ox + dx, wy = yOrigin + dy, wz = oz + dz;
                    double n = noise.getValue(wx, wy, wz) * 0.05;
                    double sumP = 0.0, sumC = 0.0;
                    for (int[] p : pts) {
                        double q = (wx - (ox + p[0]));
                        double q2 = (wy - (yOrigin + p[1]));
                        double q3 = (wz - (oz + p[2]));
                        sumP += invSqrt(q*q + q2*q2 + q3*q3 + p[3]) + n;
                    }
                    for (int[] p : cracksPts) {
                        double q = (wx - (ox + p[0]));
                        double q2 = (wy - (yOrigin + p[1]));
                        double q3 = (wz - (oz + p[2]));
                        sumC += invSqrt(q*q + q2*q2 + q3*q3 + 2) + n;
                    }
                    if (sumP < t19) continue;
                    if (cracks && sumC >= t20 && sumP < t16) continue;
                    if (sumP >= t16) continue;
                    cnt++;
                    if (wx < x0) x0 = wx; if (wx > x1) x1 = wx;
                    if (wy < y0) y0 = wy; if (wy > y1) y1 = wy;
                    if (wz < z0) z0 = wz; if (wz > z1) z1 = wz;
                }
            }
        }
        if (x1 < x0) return null;
        return new Result(x0, x1, y0, y1, z0, z1, cnt);
    }

    static double invSqrt(double x) { return 1.0 / Math.sqrt(x); }

    /** 原版 UniformInt.sample（双层）。 */
    static int uniform(RandomSource rng, int min, int max) {
        if (max <= min) return min;
        return min + rng.nextInt(rng.nextInt(max - min + 1) + 1);
    }

    private ProbeGeodeSim() {}
}
