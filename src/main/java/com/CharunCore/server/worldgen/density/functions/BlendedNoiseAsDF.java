package com.CharunCore.server.worldgen.density.functions;

import com.CharunCore.server.world.gen.BlendedNoise;
import com.CharunCore.server.worldgen.density.DensityFunction;

public final class BlendedNoiseAsDF implements DensityFunction {
    private final String key;
    private final double xzScale;
    private final double yScale;
    private final double xzFactor;
    private final double yFactor;
    private final double smearScaleMultiplier;
    private BlendedNoise noise;
    private double minValue;
    private double maxValue;
    private boolean initialized;
    /** #46：构造时快照的 useLegacyRandomSource，避免惰性求值读到被其它维度改写的全局值。 */
    private final boolean legacyRandomSource;
    /** #46：同样快照世界种子，legacy 分支要用（worldSeed 也是可变全局）。 */
    private final long worldSeed;

    public BlendedNoiseAsDF(String key, double xzScale, double yScale, double xzFactor, double yFactor, double smearScaleMultiplier) {
        this.key = key;
        this.xzScale = xzScale;
        this.yScale = yScale;
        this.xzFactor = xzFactor;
        this.yFactor = yFactor;
        this.smearScaleMultiplier = smearScaleMultiplier;
        this.legacyRandomSource = DensityFunction.NoiseHolder.useLegacyRandomSource();
        this.worldSeed = DensityFunction.NoiseHolder.worldSeed();
    }

    private BlendedNoise noise() {
        if (!initialized) {
            // 原版 RandomState.NoiseWiringHelper.wrapNew：
            //   legacy_random_source=true  -> new LegacyRandomSource(worldSeed)
            //   否则                        -> factory.fromHashOf("minecraft:terrain")
            //
            // ★#46：这里读的必须是**本实例所属维度**的标志，而不是全局可变状态。
            // 原因：DensityRouterChunkGenerator 构造函数里 (OVERWORLD && seed!=0) 会调用
            // WorldManager.getIoExecutor()，这会触发 WorldManager 的静态初始化块，
            // 该块又按 overworld -> nether -> end 顺序新建三个生成器，
            // 于是本构造还没返回，全局 USE_LEGACY_RANDOM 就已被 END 置为 true。
            // 而本方法是惰性的 —— 若在 compute() 时才读全局值，
            // 主世界的 base_3d_noise 就会错用 LegacyRandomSource(worldSeed)，
            // 与原版 fromHashOf("minecraft:terrain") 完全不同（实测 (1,68,0) 处
            // 0.284723 vs -0.018591），直接导致最终密度与地表高度全部偏移。
            //故在构造时把标志快照下来，之后一律用快照。
            com.CharunCore.server.world.gen.RandomSource r =
                legacyRandomSource
                    ? new com.CharunCore.server.world.gen.LegacyRandomSource(worldSeed)
                    : DensityFunction.NoiseHolder.sharedFactory().fromHashOf("minecraft:terrain");
            BlendedNoise n = new BlendedNoise(r,
                xzScale, yScale, xzFactor, yFactor, smearScaleMultiplier);
            this.noise = n;
            this.minValue = -n.maxValue();
            this.maxValue = n.maxValue();
            this.initialized = true;
        }
        return noise;
    }

    @Override public double compute(FunctionContext ctx) {
        return noise().compute(ctx.blockX(), ctx.blockY(), ctx.blockZ());
    }

    @Override public void fillArray(double[] array, ContextProvider provider) {
        for (int i = 0; i < array.length; i++) array[i] = compute(provider.forIndex(i));
    }

    @Override public BlendedNoiseAsDF mapAll(Visitor visitor) {
        return this;
    }

    @Override public double minValue() {
        if (!initialized) noise();
        return minValue;
    }
    @Override public double maxValue() {
        if (!initialized) noise();
        return maxValue;
    }
}
