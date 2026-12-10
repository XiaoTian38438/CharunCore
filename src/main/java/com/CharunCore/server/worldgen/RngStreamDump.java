package com.CharunCore.server.worldgen;

import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.world.gen.RandomSource;

/**
 * 诊断工具：直接从 Java 侧 dump Xoroshiro RNG 流，供与 Python 独立实现交叉验证。
 * 用法: java ... RngStreamDump <seed>
 */
public final class RngStreamDump {
    public static void main(String[] args) throws Exception {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        RandomSource rnd = new XoroshiroRandomSource(seed);
        System.out.println("seed = " + seed);
        System.out.println("--- rng stream ---");
        for (int i = 0; i < 4; i++) {
            System.out.println("nextDouble[" + i + "] = " + rnd.nextDouble());
            System.out.println("nextLong  [" + i + "] = " + rnd.nextLong());
        }
        // 重放松散骨架全部 128 点 (未做群系吸附), 输出为与 Python 参考一致的 SKEL 行
        RandomSource r = new XoroshiroRandomSource(seed);
        double angle = r.nextDouble() * Math.PI * 2.0;
        double dist = (4.0 * 32.0) + (r.nextDouble() - 0.5) * (32 * 2.5);
        int count = 128, spread = 3;
        int ringIdx = 0, ringNum = 0, ringMax = spread;
        StringBuilder sb = new StringBuilder("SKEL:");
        for (int index = 0; index < count; index++) {
            int nx = (int) Math.round(Math.cos(angle) * dist);
            int nz = (int) Math.round(Math.sin(angle) * dist);
            sb.append(' ').append(nx * 16 + 8).append(',').append(nz * 16 + 8);
            RandomSource searchRnd = new XoroshiroRandomSource(r.nextLong());
            ringIdx++;
            angle += Math.PI * 2.0 / (double) ringMax;
            if (ringIdx == ringMax) {
                ringNum++;
                ringIdx = 0;
                ringMax += 2 * ringMax / (ringNum + 1);
                if (ringMax > count - index) ringMax = count - index;
                angle += r.nextDouble() * Math.PI * 2.0;
            }
            dist = (4.0 * 32.0) + (6.0 * ringNum * 32.0) + (r.nextDouble() - 0.5) * (32 * 2.5);
        }
        System.out.println(sb);
    }
}
