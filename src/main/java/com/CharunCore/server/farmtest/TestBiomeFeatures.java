package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * #123：群系特征清单（`features[step]`）逐群系逐 step 与原版 jar 对比。
 *
 * <h2>为什么需要这个用例</h2>
 * `BiomeFeatureLists` 是**手写**的 `merge(part(9,"a"), part(9,"b"), ...)` 表达式，
 * 60+ 个群系、409 个 `(biome, step)` 条目，人工核对必漏。而"某方块整体过量 145%"
 * 最可能的原因之一就是**某个群系多登记了一条特征**。
 *
 * <h2>真值来源</h2>
 * `block/vanilla_biome_features.txt`（由
 * {@code unzip -p tmp-truth/tools/server-inner.jar data/minecraft/worldgen/biome/*.json} 导出），
 * 格式 {@code biome<TAB>step<TAB>name,name,...}，**已排序**，名字不带 `minecraft:` 前缀。
 *
 * <h2>判别力</h2>
 * 用例自带两项自检：
 * <ol>
 *   <li>把真值表**人为删掉一行**再比 ⇒ 必须报出 1 处"缺失"；</li>
 *   <li>把真值表**人为改一个名字**再比 ⇒ 必须报出 1 处"内容不一致"。</li>
 * </ol>
 * 这两项保证比较器不是恒真。
 *
 * <p>实测结论（2026-11-08）：409 / 409 条**完全一致**（缺失 0、多出 0、内容不一致 0，
 * 连顺序都一致）⇒ `short_grass` 145.3% / `moss_block` 157.5% 的过量**不是登记错误**。
 */
public final class TestBiomeFeatures {

    private static final String TRUTH = "block/vanilla_biome_features.txt";

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(
            com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#123 群系特征清单（features[step]）逐条对拍");

        File f = resolve(TRUTH);
        if (f == null) {
            h.expect("真值表 " + TRUTH + " 存在", false);
            h.report("#123 群系特征清单");
            return;
        }
        Map<String, String> truth = load(f);
        Map<String, String> ours = dumpOurs();
        h.note("真值条目=" + truth.size() + " 我方条目=" + ours.size());

        int[] r = compare(truth, ours);
        h.expect("条目数一致（真值 " + truth.size() + " / 我方 " + ours.size() + "）",
            truth.size() == ours.size());
        h.expect("缺失条目 = 0（实测 " + r[0] + "）", r[0] == 0);
        h.expect("多出条目 = 0（实测 " + r[1] + "）", r[1] == 0);
        h.expect("内容/顺序不一致 = 0（实测 " + r[2] + "）", r[2] == 0);

        // ── 自检 1：删一行 ⇒ 必须报"缺失" ──
        Map<String, String> t1 = new LinkedHashMap<>(truth);
        String firstKey = t1.keySet().iterator().next();
        t1.remove(firstKey);
        // ★ 注意方向：真值表**少**一行 ⇒ 从"我方"看是**多出**（不是缺失）。
        //   第一版把断言写成 `[0] == 1` 直接 FAIL —— 又一次 A6。
        int[] c1 = compare(t1, ours);
        h.expect("★ 判别力：真值表删掉 `" + firstKey + "` ⇒ 必须报 1 处**多出**"
            + "（实测 缺失=" + c1[0] + " 多出=" + c1[1] + "）",
            c1[0] == 0 && c1[1] == 1 && c1[2] == 0);

        // ── 自检 2：改一个名字 ⇒ 必须报"内容不一致" ──
        Map<String, String> t2 = new LinkedHashMap<>(truth);
        String v = t2.get(firstKey);
        t2.put(firstKey, v + ",__fake_feature__");
        h.expect("★ 判别力：真值表多塞一条假特征 ⇒ 必须报 1 处内容不一致",
            compare(t2, ours)[2] == 1);

        h.report("#123 群系特征清单");
    }

    /** @return {@code [缺失, 多出, 内容不一致]} */
    private static int[] compare(Map<String, String> truth, Map<String, String> ours) {
        int miss = 0, extra = 0, bad = 0;
        for (String k : truth.keySet()) {
            if (!ours.containsKey(k)) miss++;
            else if (!truth.get(k).equals(ours.get(k))) bad++;
        }
        for (String k : ours.keySet()) if (!truth.containsKey(k)) extra++;
        return new int[]{miss, extra, bad};
    }

    private static Map<String, String> dumpOurs() {
        Map<String, String> out = new TreeMap<>();
        TreeSet<Integer> ids = new TreeSet<Integer>();
        for (int id : BiomeFeatureLists.registeredBiomeIds()) ids.add(id);
        for (int id : ids) {
            String name = RegistryHelper.biomeIdToName(id);
            if (name == null) continue;
            if (name.startsWith("minecraft:")) name = name.substring(10);
            String[][] steps = BiomeFeatureLists.stepsFor(id);
            if (steps == null) continue;
            for (int s = 0; s < steps.length; s++) {
                if (steps[s] == null || steps[s].length == 0) continue;
                StringBuilder sb = new StringBuilder();
                for (String n : steps[s]) {
                    if (n == null) continue;
                    if (n.startsWith("minecraft:")) n = n.substring(10);
                    if (sb.length() > 0) sb.append(',');
                    sb.append(n);
                }
                if (sb.length() == 0) continue;
                out.put(name + "\t" + s, sb.toString());
            }
        }
        return out;
    }

    private static Map<String, String> load(File f) {
        Map<String, String> out = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                int t1 = line.indexOf('\t');
                int t2 = line.indexOf('\t', t1 + 1);
                if (t1 < 0 || t2 < 0) continue;
                out.put(line.substring(0, t2), line.substring(t2 + 1));
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return out;
    }

    private static File resolve(String rel) {
        for (String c : new String[]{rel, "../" + rel,
                "C:/Users/tian_/Desktop/CharunCore/" + rel}) {
            File f = new File(c);
            if (f.isFile()) return f;
        }
        return null;
    }

    private TestBiomeFeatures() {}
}
