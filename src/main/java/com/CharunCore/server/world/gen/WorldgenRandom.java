package com.CharunCore.server.world.gen;

/**
 * 对应原版 {@code net.minecraft.world.level.levelgen.WorldgenRandom}（混淆 {@code evp}）。
 *
 * <p>★★★ <b>关键语义（反编译 {@code evp} + {@code euf} 双重确认）</b>：
 * 原版 {@code WorldgenRandom} <b>extends LegacyRandomSource</b>，内部持有一个
 * delegate（这里是 {@code XoroshiroRandomSource}），但它
 * <b>只覆写 {@code next(int bits)}（混淆 {@code c(I)}）这一个基元</b>：
 * <pre>
 *   public int c(int bits) {          // = next(bits)
 *       ++this.counter;               // ★ 统计用计数器
 *       return this.delegate.c(bits); // 委托给 Xoroshiro 的 next(bits)
 *   }
 *   public void setSeed(long s) { this.delegate.setSeed(s); }   // ★ 只设 delegate
 * </pre>
 * 而 {@code nextLong / nextInt / nextInt(bound) / nextFloat / nextDouble / nextBoolean}
 * <b>全部走 {@code RandomSource}（{@code euf}）的 default 实现</b>，这些 default 又都建立在
 * {@code next(bits)} 之上：
 * <ul>
 *   <li>{@code nextLong()}  = {@code (next(32) << 32) + next(32)}  —— <b>消耗 2 次</b>底层 nextLong</li>
 *   <li>{@code nextInt(b)}  = 经典 31-bit 取模拒绝法（{@code next(31)}）—— 1 次</li>
 *   <li>{@code nextFloat()} = {@code next(24) * 2^-24} —— 1 次</li>
 *   <li>{@code nextDouble()} = {@code ((next(26) << 27) + next(27)) * 2^-53} —— <b>消耗 2 次</b></li>
 * </ul>
 *
 * <p>★ <b>修复前</b>：本类把 {@code nextLong/nextInt/nextFloat/...} 全部**直接转发**给
 * Xoroshiro delegate，等价于「WorldgenRandom 就是 Xoroshiro」。这会同时造成两处错误：
 * <ol>
 *   <li><b>取值不同</b>：原版 {@code nextLong} 只保留每步的高 32 位再拼接；
 *       直接转发会拿到完整的 64 位。</li>
 *   <li><b>消耗次数不同</b>：原版一次 {@code nextLong()} 消耗 2 次底层 draw，
 *       直接转发只消耗 1 次 —— 整条随机流从第一次调用起就错位。</li>
 * </ol>
 * 实测（种子 1234567）：{@code setDecorationSeed(1234567, 16, 0)} 修复前
 * {@code 5567917290045741239} vs 原版 {@code 5567917284169643383}。
 * 由于晶洞/特征的位置完全由该种子决定，这会命中完全不同的区块与坐标。
 */
public final class WorldgenRandom implements RandomSource {
    private final RandomSource randomSource;
    /** 原版 {@code evp.e}：每次 {@code next(bits)} 自增，仅诊断用。 */
    private int count;

    /**
     * ★ 对应原版 {@code evp.k()}（继承自 {@code eur}）：{@code eus(this)}。
     * Box-Muller 缓存双采样，内部 {@code nextDouble()} 走 {@link RandomSource} default
     * （2 次 {@code next(bits)}），与放置阶段真实消耗一致。
     * ★ 注意：原版 {@code evp.setSeed}（混淆 {@code b(J)}）<b>不</b>重置该缓存
     * （它覆写 {@code eur.b(J)} 且不调 super），此处同样<b>不</b>重置以逐位对齐。
     */
    private final MarsagliaPolarGaussian gaussianSource = new MarsagliaPolarGaussian(this);

    public WorldgenRandom(RandomSource randomSource) {
        this.randomSource = randomSource;
    }

    /** 原版 {@code evp.l()}：取计数器。 */
    public int getCount() {
        return count;
    }

    public long setDecorationSeed(long levelSeed, int blockX, int blockZ) {
        randomSource.setSeed(levelSeed);
        long a = nextLong() | 1L;
        long b = nextLong() | 1L;
        long seed = (long) blockX * a + (long) blockZ * b ^ levelSeed;
        randomSource.setSeed(seed);
        return seed;
    }

    public void setFeatureSeed(long decorationSeed, int featureIndex, int step) {
        randomSource.setSeed(decorationSeed + featureIndex + 10000L * step);
    }

    public void setLargeFeatureSeed(long levelSeed, int chunkX, int chunkZ) {
        randomSource.setSeed(levelSeed);
        long a = nextLong();
        long b = nextLong();
        long seed = (long) chunkX * a ^ (long) chunkZ * b ^ levelSeed;
        randomSource.setSeed(seed);
    }

    public void setLargeFeatureWithSalt(long levelSeed, int chunkX, int chunkZ, int salt) {
        randomSource.setSeed((long) chunkX * 341873128712L + (long) chunkZ * 132897987541L + levelSeed + salt);
    }

    @Override
    public RandomSource fork() {
        return randomSource.fork();
    }

    @Override
    public PositionalRandomFactory forkPositional() {
        return randomSource.forkPositional();
    }

    @Override
    public void setSeed(long seed) {
        randomSource.setSeed(seed);
    }

    /**
     * ★ 唯一真正委托的基元（原版 {@code evp.c(I)}）。
     * 其余 {@code nextLong/nextInt/...} 一律走 {@link RandomSource} 的 default 实现。
     */
    @Override
    public int next(int bits) {
        ++count;
        return randomSource.next(bits);
    }

    @Override
    public double nextGaussian() {
        return this.gaussianSource.nextGaussian();
    }

    // ★ 以下方法**不得**再覆写转发 —— 必须继承 RandomSource 的 default，
    //   否则会破坏「nextLong 消耗 2 次底层 draw」等原版语义（见类注释）。
    //   （历史 bug：此处曾把 nextLong/nextInt/nextFloat/nextDouble/nextBoolean/
    //    nextGaussian/consumeCount 全部转发给 delegate，导致随机流整体错位。）
}
