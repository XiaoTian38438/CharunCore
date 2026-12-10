package com.CharunCore.server.world.gen;

public class PerlinNoise {
    private static final int ROUND_OFF = 33554432;
    private final ImprovedNoise[] noiseLevels;
    private final int firstOctave;
    private final double[] amplitudes;
    private final double lowestFreqValueFactor;
    private final double lowestFreqInputFactor;
    private final double maxValue;

    /**
     * 【P1-14 性能】把"非零振幅的 octave"压成紧凑数组。
     *
     * <p>原实现每层都做 `noiseLevels[b] != null` 判断并逐个乘 `inputFactor`/`valueFactor`，
     * 而实际噪声参数里大量振幅是 0（`temperature` = [1.5,0,1,0,0,0] ⇒ 6 层只跑 2 层；
     * `vegetation` 6 层跑 2 层；`ridge` 6 层跑 3 层）。这里在建表期就把 0 层剔掉，
     * 并把每层的 input/value 系数**预先算好**，热路径只剩一次数组读 + 一次噪声调用。
     *
     * <p>★ 浮点等价性：被剔除的层贡献恒为 `0.0 * v * vf = 0.0`，`result += 0.0` 不改变任何有限值；
     * 保留层的累加顺序与系数与原实现逐位一致。
     */
    private ImprovedNoise[] octNoise = new ImprovedNoise[0];
    private double[] octAmp = new double[0];
    private double[] octInput = new double[0];
    private double[] octValue = new double[0];

    public static PerlinNoise create(RandomSource random, int firstOctave, double[] amplitudes) {
        return new PerlinNoise(random, firstOctave, amplitudes, true);
    }

    public PerlinNoise(PositionalRandomFactory factory, int firstOctave, double[] amplitudes) {
        this.firstOctave = firstOctave;
        this.amplitudes = amplitudes;
        int count = amplitudes.length;
        this.noiseLevels = new ImprovedNoise[count];

        for (int i = 0; i < count; i++) {
            if (amplitudes[i] != 0.0) {
                int octave = firstOctave + i;
                this.noiseLevels[i] = new ImprovedNoise(factory.fromHashOf("octave_" + octave));
            }
        }

        int negativeOctaves = -firstOctave;
        this.lowestFreqInputFactor = Math.pow(2.0, -negativeOctaves);
        this.lowestFreqValueFactor = Math.pow(2.0, (count - 1)) / (Math.pow(2.0, count) - 1.0);
        this.maxValue = edgeValue(2.0);
        buildCompact();
    }

    public PerlinNoise(RandomSource random, int firstOctave, double[] amplitudes, boolean isNew) {
        this.firstOctave = firstOctave;
        this.amplitudes = amplitudes;
        int count = amplitudes.length;
        this.noiseLevels = new ImprovedNoise[count];
        if (isNew) {
            PositionalRandomFactory factory = random.forkPositional();
            for (int i = 0; i < count; i++) {
                if (amplitudes[i] != 0.0) {
                    int octave = firstOctave + i;
                    this.noiseLevels[i] = new ImprovedNoise(factory.fromHashOf("octave_" + octave));
                }
            }
        } else {
            int j = -firstOctave;
            ImprovedNoise first = new ImprovedNoise(random);
            if (j >= 0 && j < count) {
                if (amplitudes[j] != 0.0) {
                    this.noiseLevels[j] = first;
                }
            }
            for (int k = j - 1; k >= 0; k--) {
                if (k < count) {
                    if (amplitudes[k] != 0.0) {
                        this.noiseLevels[k] = new ImprovedNoise(random);
                    } else {
                        random.consumeCount(262);
                    }
                } else {
                    random.consumeCount(262);
                }
            }
        }
        int negativeOctaves = -firstOctave;
        this.lowestFreqInputFactor = Math.pow(2.0, -negativeOctaves);
        this.lowestFreqValueFactor = Math.pow(2.0, (amplitudes.length - 1)) / (Math.pow(2.0, amplitudes.length) - 1.0);
        this.maxValue = edgeValue(2.0);
        buildCompact();
    }

    /** 建表期压缩非零振幅层（见 {@link #octNoise} 的说明）。 */
    private void buildCompact() {
        int n = 0;
        for (ImprovedNoise noise : this.noiseLevels) if (noise != null) n++;
        this.octNoise = new ImprovedNoise[n];
        this.octAmp = new double[n];
        this.octInput = new double[n];
        this.octValue = new double[n];
        double inputFactor = this.lowestFreqInputFactor;
        double valueFactor = this.lowestFreqValueFactor;
        int k = 0;
        for (int b = 0; b < this.noiseLevels.length; b++) {
            if (this.noiseLevels[b] != null) {
                this.octNoise[k] = this.noiseLevels[b];
                this.octAmp[k] = this.amplitudes[b];
                this.octInput[k] = inputFactor;
                this.octValue[k] = valueFactor;
                k++;
            }
            inputFactor *= 2.0;
            valueFactor /= 2.0;
        }
    }

    public double getValue(double x, double y, double z) {
        return getValue(x, y, z, 0.0, 0.0, false);
    }

    public double getValue(double x, double y, double z, double yStretch, double yLimit, boolean useOriginY) {
        double result = 0.0;
        final ImprovedNoise[] ns = this.octNoise;
        final double[] in = this.octInput;
        final double[] amp = this.octAmp;
        final double[] vf = this.octValue;
        for (int k = 0; k < ns.length; k++) {
            ImprovedNoise noise = ns[k];
            double f = in[k];
            double v = noise.noise(
                wrap(x * f),
                useOriginY ? -noise.yo : wrap(y * f),
                wrap(z * f),
                yStretch * f,
                yLimit * f
            );
            result += amp[k] * v * vf[k];
        }
        return result;
    }

    public double maxValue() {
        return this.maxValue;
    }

    public double maxBrokenValue(double yMultiplier) {
        return edgeValue(yMultiplier + 2.0);
    }

    private double edgeValue(double value) {
        double result = 0.0;
        double vf = this.lowestFreqValueFactor;
        for (int b = 0; b < this.noiseLevels.length; b++) {
            ImprovedNoise noise = this.noiseLevels[b];
            if (noise != null) {
                result += this.amplitudes[b] * value * vf;
            }
            vf /= 2.0;
        }
        return result;
    }

    public ImprovedNoise getOctaveNoise(int index) {
        return this.noiseLevels[this.noiseLevels.length - 1 - index];
    }

    /**
     * 原版 {@code PerlinNoise.wrap}：把输入折到 ±2²⁴ 内。
     *
     * <p>【P1-14 性能】加恒等快路径：{@code |v| < 2²⁴} 时
     * {@code v/2²⁵ + 0.5 ∈ (0,1)} ⇒ {@code lfloor} 恒为 0 ⇒ 结果就是 {@code v}。
     * 世界里绝大多数坐标都落在这个区间，而 {@code Mth.lfloor}（一次除、一次加、
     * 一次 {@code Math.floor}、一次乘、一次减）每个 octave 要付 3 次
     * （x/y/z），JFR 里 `Mth.lfloor` 自身时间 2.9%。
     *
     * <p>★ 边界必须**严格**：{@code v = ±2²⁴} 时 {@code v/2²⁵+0.5} 正好是 0 或 1，
     * {@code lfloor} 不再是 0，所以条件用 {@code >} / {@code <} 而不是 {@code >=} / {@code <=}。
     */
    public static double wrap(double v) {
        if (v > -16777216.0 && v < 16777216.0) return v;
        return v - Mth.lfloor(v / 33554432.0 + 0.5) * 33554432.0;
    }
}
