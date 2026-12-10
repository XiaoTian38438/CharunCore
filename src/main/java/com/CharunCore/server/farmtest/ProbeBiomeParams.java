package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.worldgen.biome.Climate;
import com.CharunCore.server.worldgen.biome.OverworldBiomeBuilder;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.List;

/**
 * #115 诊断：我方 `OverworldBiomeBuilder` 的 MultiNoise 参数表 vs 原版 jar 导出。
 *
 * <p>动机：324 区块对拍里 y=0 多出 32 列 `lush_caves`（真值 0）。地下群系只有 3 条参数，
 * 若参数表本身与原版有差异，RTree 的近似最近邻会在**边界点**翻盘 —— 所以先验表，再验采样。
 *
 * <p>真值：`block/vanilla_biome_params.txt`（由 `tmp-truth/harness/VanillaBiomeParams.java` 导出），
 * 每行 `P tMin tMax hMin hMax cMin cMax eMin eMax dMin dMax wMin wMax offset name`。
 *
 * <p>用法：{@code ProbeBiomeParams [dump|diff]}
 */
public final class ProbeBiomeParams {

    public static void main(String[] args) {
        // 纯静态表，无需初始化
        String mode = args.length > 0 ? args[0] : "diff";

        List<String> ours = dumpOurs();
        System.out.println("[我方] 条目数 = " + ours.size());

        if ("dump".equals(mode)) {
            for (String s : ours) System.out.println(s);
            System.exit(0);
        }

        List<String> truth = loadTruth();
        System.out.println("[真值] 条目数 = " + truth.size());

        // 逐行比较（顺序敏感：RTree 结构依赖插入顺序，顺序错 = 树错 = 近似结果错）
        int n = Math.min(ours.size(), truth.size());
        int diffs = 0;
        for (int i = 0; i < n; i++) {
            if (!ours.get(i).equals(truth.get(i))) {
                if (diffs < 20) {
                    System.out.println("  #" + i);
                    System.out.println("    truth: " + truth.get(i));
                    System.out.println("    ours : " + ours.get(i));
                }
                diffs++;
            }
        }
        if (ours.size() != truth.size()) {
            System.out.println("  !! 条目数不一致: ours=" + ours.size() + " truth=" + truth.size());
            for (int i = n; i < Math.min(n + 10, Math.max(ours.size(), truth.size())); i++) {
                String t = i < truth.size() ? truth.get(i) : "(无)";
                String o = i < ours.size() ? ours.get(i) : "(无)";
                System.out.println("  #" + i + " truth: " + t);
                System.out.println("  #" + i + " ours : " + o);
            }
        }
        System.out.println("逐行不一致 = " + diffs + " / " + n);

        // 集合差（忽略顺序）：找出多出/缺少的条目
        java.util.Map<String, Integer> cnt = new java.util.HashMap<>();
        for (String s : truth) cnt.merge(s, 1, Integer::sum);
        for (String s : ours) cnt.merge(s, -1, Integer::sum);
        int extra = 0, missing = 0;
        for (var e : cnt.entrySet()) {
            if (e.getValue() > 0) { missing += e.getValue(); if (missing <= 8) System.out.println("  缺少 x" + e.getValue() + ": " + e.getKey()); }
            else if (e.getValue() < 0) { extra += -e.getValue(); if (extra <= 8) System.out.println("  多出 x" + (-e.getValue()) + ": " + e.getKey()); }
        }
        System.out.println("集合差: 缺少 " + missing + " 条, 多出 " + extra + " 条");
        System.out.flush();
        System.exit(0);
    }

    private static List<String> dumpOurs() {
        List<SimpleEntry<Climate.ParameterPoint, Integer>> list = OverworldBiomeBuilder.buildParameters();
        List<String> out = new ArrayList<>(list.size());
        for (SimpleEntry<Climate.ParameterPoint, Integer> e : list) {
            Climate.ParameterPoint p = e.getKey();
            StringBuilder sb = new StringBuilder("P");
            // parameterSpace() = 6 个气候参数 + 末尾 offset(单点)；原版导出格式是
            // 6 对区间 + 1 个 offset，所以只取前 6 个，再单独补 offset。
            List<Climate.Parameter> space = p.parameterSpace();
            for (int i = 0; i < 6; i++) {
                sb.append(' ').append(space.get(i).min()).append(' ').append(space.get(i).max());
            }
            sb.append(' ').append(p.offset());
            String nm = RegistryHelper.biomeIdToName(e.getValue());
            sb.append(' ').append(nm == null ? "#" + e.getValue() : nm);
            out.add(sb.toString());
        }
        return out;
    }

    private static List<String> loadTruth() {
        List<String> out = new ArrayList<>();
        File f = resolveTruth();
        if (f == null) throw new IllegalStateException("block/vanilla_biome_params.txt 缺失");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("#") || line.isBlank()) continue;
                out.add(line.trim());
            }
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
        return out;
    }

    private static File resolveTruth() {
        for (String c : new String[]{"block/vanilla_biome_params.txt",
                "../block/vanilla_biome_params.txt",
                "C:/Users/tian_/Desktop/CharunCore/block/vanilla_biome_params.txt"}) {
            File f = new File(c);
            if (f.isFile()) return f;
        }
        return null;
    }

    private ProbeBiomeParams() {}
}
