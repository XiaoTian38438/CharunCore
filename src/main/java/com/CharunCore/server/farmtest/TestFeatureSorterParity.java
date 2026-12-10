package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.FeatureDecoration;
import com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * 把原版 {@code FeatureSorter}（混淆 {@code dxy.a}）**逐行移植**过来，
 * 与项目的 {@link FeatureDecoration#computeVanillaOrder} 做输出比对。
 *
 * <h2>目的</h2>
 * {@code computeVanillaOrder} 是手写的拓扑排序。如果它的**算法**与原版有偏差，
 * step 内下标就会整体漂移 → {@code setFeatureSeed} 用错种子 → 该 step 特征全错位
 * （实测 <code>trees_*</code> 的 <code>spruce_log both</code> 仅 5/582）。
 * 本用例把「算法对不对」和「输入对不对」分开：
 * <ul>
 *   <li>本类 = 原版算法；输入用**同一份** {@link BiomeFeatureLists}。</li>
 *   <li>两者输出一致 ⇒ 算法没问题，下一步查「群系集合」是否等于原版 possibleBiomes()。</li>
 *   <li>两者输出不一致 ⇒ 手写移植有 bug，直接定位。</li>
 * </ul>
 *
 * <h2>原版判据（1.21.11 {@code dxy.a}）</h2>
 * <pre>
 * for (T biome : list) {
 *   List&lt;HolderSet&lt;PlacedFeature&gt;&gt; perStep = fn.apply(biome);
 *   maxStep = max(maxStep, perStep.size());
 *   for (int step = 0; step &lt; perStep.size(); step++)
 *     for (Holder h : perStep.get(step))
 *       nodes.add(new A(indexMap.computeIfAbsent(h.value(), n -&gt; counter++), step, h.value()));
 *   for (int i = 0; i + 1 &lt; nodes.size(); i++)
 *     edges.get(nodes.get(i)).add(nodes.get(i + 1));     // 相邻建边（跨 step 也建）
 * }
 * Comparator&lt;A&gt; ord = comparingInt(A::step).thenComparingInt(A::featureIndex);
 * DFS(edges) 后序 → Collections.reverse(post) → 按 step 过滤
 * </pre>
 */
public final class TestFeatureSorterParity {

    /** 原版 {@code dxy.A} 记录：(featureIndex, step, feature)。 */
    private record Node(int fi, int step, String feat) {}

    private static final Comparator<Node> ORD =
        Comparator.<Node>comparingInt(n -> n.step).thenComparingInt(n -> n.fi);

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#46 FeatureSorter 算法需与原版一致");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 360, 0);

        // ── 输入：与 computeVanillaOrder 同一份群系集 + 登记表 ──
        List<Integer> biomes = new ArrayList<>();
        for (int b : BiomeFeatureLists.registeredBiomeIds(DimensionType.OVERWORLD)) {
            if (BiomeFeatureLists.listsAnyFeature(b)) biomes.add(b);
        }
        // ★ 必须返回**每个群系真实登记到的 step 数**：原版 `maxStep = max(perStep.size())`，
        //   所以这里不能写死 `s < 16`（那会让 maxStep 恒为 16，而项目登记表只有 11 步）。
        //   `allFeatures(id)` 的 list.size() 就是该群系登记的最高 step + 1。
        Function<Integer, List<? extends Iterable<String>>> fn = b -> {
            List<List<String>> all = BiomeFeatureLists.allFeatures(b);
            int n = all == null ? 0 : all.size();
            List<List<String>> out = new ArrayList<>();
            for (int s = 0; s < n; s++) out.add(BiomeFeatureLists.featuresForStep(b, s));
            return out;
        };
        List<List<String>> vanilla = sortVanilla(biomes, fn);

        // ── 对照：项目实现 ──
        List<String>[] proj = FeatureDecoration.dumpOrderCopy(DimensionType.OVERWORLD);

        h.note("群系数=" + biomes.size() + "  原版 steps=" + vanilla.size()
            + "  项目 steps=" + (proj == null ? -1 : proj.length));
        h.expect("★ step 数一致 + 各 step 名单逐项一致",
            vanilla.size() == proj.length && sameAll(vanilla, proj));
        if (vanilla.size() == proj.length && !sameAll(vanilla, proj)) {
            for (int s = 0; s < vanilla.size(); s++) {
                if (!vanilla.get(s).equals(proj[s])) {
                    h.note("step " + s + " 不一致");
                    h.note("  原版: " + vanilla.get(s));
                    h.note("  项目: " + proj[s]);
                    break;
                }
            }
        }
        if (proj != null) {
            int idx = proj[9].indexOf("trees_taiga");
            h.note("trees_taiga 在 step 9 的下标（项目）= " + idx);
            h.expect("★ trees_taiga 能取到下标", idx >= 0);
        }

        h.report("#46 FeatureSorter");
    }

    private static boolean sameAll(List<List<String>> a, List<String>[] b) {
        if (a.size() != b.length) return false;
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i) == null && b[i] == null) continue;
            if (a.get(i) == null || b[i] == null) return false;
            if (!a.get(i).equals(b[i])) return false;
        }
        return true;
    }

    /** 原版 {@code dxy.a} 的逐行移植（含「相邻建边」与 DFS 后序反转）。 */
    private static List<List<String>> sortVanilla(List<Integer> biomes,
                                                  Function<Integer, List<? extends Iterable<String>>> fn) {
        java.util.Map<String, Integer> indexMap = new java.util.HashMap<>();
        int[] counter = {0};
        int maxStep = 0;
        TreeMap<Node, TreeSet<Node>> edges = new TreeMap<>(ORD);
        for (Integer b : biomes) {
            List<? extends Iterable<String>> perStep = fn.apply(b);
            maxStep = Math.max(maxStep, perStep.size());
            List<Node> nodes = new ArrayList<>();
            for (int step = 0; step < perStep.size(); step++) {
                for (String f : perStep.get(step)) {
                    Integer fi = indexMap.get(f);
                    if (fi == null) { fi = counter[0]++; indexMap.put(f, fi); }
                    nodes.add(new Node(fi, step, f));
                }
            }
            for (int i = 0; i + 1 < nodes.size(); i++) {
                edges.computeIfAbsent(nodes.get(i), k -> new TreeSet<>(ORD)).add(nodes.get(i + 1));
            }
        }
        // DFS 后序
        Set<Node> visited = new java.util.HashSet<>();
        Set<Node> inProgress = new LinkedHashSet<>();
        List<Node> post = new ArrayList<>();
        for (Node v : edges.keySet()) {
            if (visited.contains(v)) continue;
            dfs(v, edges, visited, inProgress, post);
        }
        Collections.reverse(post);
        List<List<String>> out = new ArrayList<>();
        for (int s = 0; s < maxStep; s++) {
            List<String> l = new ArrayList<>();
            for (Node n : post) if (n.step == s) l.add(n.feat);
            out.add(l);
        }
        return out;
    }

    private static void dfs(Node v, TreeMap<Node, TreeSet<Node>> edges,
                            Set<Node> visited, Set<Node> inProgress, List<Node> post) {
        visited.add(v);
        inProgress.add(v);
        TreeSet<Node> out = edges.get(v);
        if (out != null) {
            for (Node w : out) {
                if (inProgress.contains(w)) continue;   // 环：原版抛异常，这里保守跳过
                if (!visited.contains(w)) dfs(w, edges, visited, inProgress, post);
            }
        }
        inProgress.remove(v);
        post.add(v);
    }

    private TestFeatureSorterParity() {}
}
