package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists;

import java.util.TreeSet;

/**
 * 群系特征清单审计：把本项目每个群系的 **每个 step 的 placed 特征列表** 按
 * `biome<TAB>step<TAB>name,name,...` 形式 dump 出来，供与 jar 内
 * `data/minecraft/worldgen/biome/*.json` 逐群系逐 step 对比。
 *
 * <p>动机：`short_grass` 145.3% / `moss_block` 157.5% 这类"整体过量"最可能的原因就是
 * **某个群系多登记了一条特征**（或某条特征被登记到两个 step）。而
 * `BiomeFeatureLists` 是手写的 `merge(...)` 表达式，人工核对 60+ 群系极易漏。
 *
 * <p>用法：{@code ProbeBiomeFeatures}（无参数，输出到 stdout）
 */
public final class ProbeBiomeFeatures {

    public static void main(String[] args) {
        BlockStateHelper.init();
        // 触发 BiomeFeatureLists 的静态初始化
        BiomeFeatureLists.stepsFor(0);

        TreeSet<Integer> ids = new TreeSet<Integer>();
        for (int id : BiomeFeatureLists.registeredBiomeIds()) ids.add(id);
        int rows = 0;
        for (int id : ids) {
            String name = RegistryHelper.biomeIdToName(id);
            if (name == null) continue;
            if (name.startsWith("minecraft:")) name = name.substring(10);
            String[][] steps = BiomeFeatureLists.stepsFor(id);
            if (steps == null) continue;
            for (int s = 0; s < steps.length; s++) {
                if (steps[s] == null || steps[s].length == 0) continue;
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < steps[s].length; i++) {
                    String n = steps[s][i];
                    if (n == null) continue;
                    if (n.startsWith("minecraft:")) n = n.substring(10);
                    if (sb.length() > 0) sb.append(',');
                    sb.append(n);
                }
                if (sb.length() == 0) continue;
                System.out.println(name + "\t" + s + "\t" + sb);
                rows++;
            }
        }
        System.out.println("# rows=" + rows + " biomes=" + ids.size());
        System.out.flush();
        System.exit(0);
    }

    private ProbeBiomeFeatures() {}
}
