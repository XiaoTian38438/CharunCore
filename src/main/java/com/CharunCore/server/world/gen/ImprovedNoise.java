package com.CharunCore.server.world.gen;

public final class ImprovedNoise {
    private static final float SHIFT_UP_EPSILON = 1.0E-7F;
    private final byte[] p;
    public final double xo, yo, zo;

    public ImprovedNoise(RandomSource random) {
        this.xo = random.nextDouble() * 256.0;
        this.yo = random.nextDouble() * 256.0;
        this.zo = random.nextDouble() * 256.0;
        this.p = new byte[256];
        for (int b = 0; b < 256; b++) this.p[b] = (byte)b;
        for (int b = 0; b < 256; b++) {
            int i = random.nextInt(256 - b);
            byte b1 = this.p[b];
            this.p[b] = this.p[b + i];
            this.p[b + i] = b1;
        }
    }

    /** 原版 {@code ImprovedNoise} 的 12 个梯度向量（混淆 {@code fkh.a}，静态表）。 */
    private static final int[][] GRAD = {
        {1, 1, 0}, {-1, 1, 0}, {1, -1, 0}, {-1, -1, 0},
        {1, 0, 1}, {-1, 0, 1}, {1, 0, -1}, {-1, 0, -1},
        {0, 1, 1}, {0, -1, 1}, {0, 1, -1}, {0, -1, -1},
        {1, 1, 0}, {0, -1, 1}, {-1, 1, 0}, {0, -1, -1}
    };
    private static final double F2 = 0.5 * (Math.sqrt(3.0) - 1.0);
    private static final double G2 = (3.0 - Math.sqrt(3.0)) / 6.0;

    /**
     * ★ 原版 {@code ImprovedNoise.noise(double x, double z)}（混淆 {@code fkh.a(double,double)}）
     * —— <b>2D Perlin</b>，与 3D 版是两套独立算法（不是 {@code noise(x,0,z)} 的特例）。
     *
     * <p>唯一需要它的地方是 {@code Biome.BIOME_INFO_NOISE}（octaves = {0}，即单个
     * octave 0 的 ImprovedNoise + scale 1 + normalization 1），它驱动
     * {@code noise_based_count}（kelp / seagrass / 部分花草的每区块数量）。
     *
     * <p>CFR 反编译 {@code fkh.java} 逐行移植：
     * <pre>
     *   double s = (x + z) * F2;
     *   int i = floor(x + s), j = floor(z + s);
     *   double t = (i + j) * G2;
     *   double x0 = x - (i - t), z0 = z - (j - t);
     *   ... 三个角点各贡献 dot(grad, dx, dz, 0) * falloff^4 ...
     *   return 70.0 * (c0 + c1 + c2);
     * </pre>
     */
    public double noise2D(double x, double z) {
        double s = (x + z) * F2;
        int i = Mth.floor(x + s);
        int j = Mth.floor(z + s);
        double t = (i + j) * G2;
        double x0 = x - (i - t);
        double z0 = z - (j - t);
        // 哪个角点更近：x0 > z0 ⇒ 取 (i+1, j)，否则取 (i, j+1)
        int i1, j1;
        if (x0 > z0) { i1 = 1; j1 = 0; } else { i1 = 0; j1 = 1; }
        double x1 = x0 - i1 + G2;
        double z1 = z0 - j1 + G2;
        double x2 = x0 - 1.0 + 2.0 * G2;
        double z2 = z0 - 1.0 + 2.0 * G2;
        int ii = i & 0xFF;
        int jj = j & 0xFF;
        int h0 = (perm(ii + perm(jj)) % 12);
        int h1 = (perm(ii + i1 + perm(jj + j1)) % 12);
        int h2 = (perm(ii + 1 + perm(jj + 1)) % 12);
        double c0 = contrib(h0, x0, z0);
        double c1 = contrib(h1, x1, z1);
        double c2 = contrib(h2, x2, z2);
        return 70.0 * (c0 + c1 + c2);
    }

    /** permutation 查询（原版 {@code h[idx & 0xFF]}）。 */
    private int perm(int idx) {
        return this.p[idx & 0xFF] & 0xFF;
    }

    /** 单角点贡献：{@code t = 0.5 - x² - z²; t<0 → 0; else t⁴ * dot(grad, x, z, 0)}。 */
    private static double contrib(int hash, double x, double z) {
        double t = 0.5 - x * x - z * z;
        if (t < 0.0) return 0.0;
        t *= t;
        int[] g = GRAD[hash];
        return t * t * (g[0] * x + g[1] * z + g[2] * 0.0);
    }

    public double noise(double x, double y, double z) {
        return noise(x, y, z, 0.0, 0.0);
    }

    public double noise(double x, double y, double z, double yStretch, double yLimit) {
        double d1 = x + this.xo;
        double d2 = y + this.yo;
        double d3 = z + this.zo;
        int i = Mth.floor(d1);
        int j = Mth.floor(d2);
        int k = Mth.floor(d3);
        double d4 = d1 - i;
        double d5 = d2 - j;
        double d6 = d3 - k;
        double d7;
        if (yStretch != 0.0) {
            double d;
            if (yLimit >= 0.0 && yLimit < d5) {
                d = yLimit;
            } else {
                d = d5;
            }
            d7 = Mth.floor(d / yStretch + 1.0000000116860974E-7) * yStretch;
        } else {
            d7 = 0.0;
        }
        return sampleAndLerp(i, j, k, d4, d5 - d7, d6, d5);
    }

    /**
     * 【P1-14 性能】原版 16 个梯度向量拍平成一维 {@code double[48]}。
     *
     * <p>★★ 旧实现走 {@code SimplexNoise.GRADIENT[hash & 0xF]} —— 那是 {@code int[][]}，
     * 每次 {@code gradDot} 要付「数组头 load → 长度检查 → 子数组 load → 3 次元素 load」，
     * 外加一次静态方法调用；一次 {@code noise()} 里有 8 次。JFR 采样显示
     * {@code ImprovedNoise.p}（同一条数组访问路径）独占 base 生成的 **51% 自身时间**。
     * 拍平后只剩「基址 + 偏移」一次 load，且 int→double 的隐式转换也省掉。
     * 数值完全一致（梯度分量只有 0/±1，都能被 double 精确表示）。
     */
    private static final double[] GRADF = {
        1, 1, 0, -1, 1, 0, 1, -1, 0, -1, -1, 0,
        1, 0, 1, -1, 0, 1, 1, 0, -1, -1, 0, -1,
        0, 1, 1, 0, -1, 1, 0, 1, -1, 0, -1, -1,
        1, 1, 0, 0, -1, 1, -1, 1, 0, 0, -1, -1
    };

    private static double gradDot(int hash, double x, double y, double z) {
        int o = (hash & 0xF) * 3;
        return GRADF[o] * x + GRADF[o + 1] * y + GRADF[o + 2] * z;
    }

    private int p(int v) {
        return this.p[v & 0xFF] & 0xFF;
    }

    private double sampleAndLerp(int ix, int iy, int iz, double x, double y, double z, double yUnstretched) {
        // ★ 把 `p()` 的 14 次调用全部内联成直接数组读 —— 旧写法每次都要走一次
        //   私有方法调用（JFR 里 `p` 是最大的单点自身时间）。
        final byte[] pm = this.p;
        int i = pm[ix & 0xFF] & 0xFF;
        int j = pm[(ix + 1) & 0xFF] & 0xFF;
        int k = pm[(i + iy) & 0xFF] & 0xFF;
        int m = pm[(i + iy + 1) & 0xFF] & 0xFF;
        int n = pm[(j + iy) & 0xFF] & 0xFF;
        int i1 = pm[(j + iy + 1) & 0xFF] & 0xFF;

        double d1 = gradDot(pm[(k + iz) & 0xFF] & 0xFF, x, y, z);
        double d2 = gradDot(pm[(n + iz) & 0xFF] & 0xFF, x - 1.0, y, z);
        double d3 = gradDot(pm[(m + iz) & 0xFF] & 0xFF, x, y - 1.0, z);
        double d4 = gradDot(pm[(i1 + iz) & 0xFF] & 0xFF, x - 1.0, y - 1.0, z);
        double d5 = gradDot(pm[(k + iz + 1) & 0xFF] & 0xFF, x, y, z - 1.0);
        double d6 = gradDot(pm[(n + iz + 1) & 0xFF] & 0xFF, x - 1.0, y, z - 1.0);
        double d7 = gradDot(pm[(m + iz + 1) & 0xFF] & 0xFF, x, y - 1.0, z - 1.0);
        double d8 = gradDot(pm[(i1 + iz + 1) & 0xFF] & 0xFF, x - 1.0, y - 1.0, z - 1.0);

        double d9 = Mth.smoothstep(x);
        double d10 = Mth.smoothstep(yUnstretched);
        double d11 = Mth.smoothstep(z);

        return Mth.lerp3(d9, d10, d11, d1, d2, d3, d4, d5, d6, d7, d8);
    }
}
