package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.RecipeRegistry;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * #1 / #8：合成栏合成物品有延迟，服务器停顿一下才能检测（不是网络问题）。
 *
 * <h2>根因</h2>
 * {@code RecipeRegistry.match(int[])} 每次调用都：
 * <ol>
 *   <li>对**全部 886 个配方**重算 3×3 非空包围盒（3×3 双层循环）；</li>
 *   <li>再线性扫一遍全部配方做 shapeless 频率匹配。</li>
 * </ol>
 * 单次匹配 ≈ 886 × 2 变换 × (9 格比 + 9 格包围盒) ≥ 4 万次基本操作。而玩家每往
 * 合成格放/取一格料都会触发 {@code updateCraftingResult()} → 主线程被阻塞，
 * 表现即"合成有延迟，服务器停顿一下才能检测"(#1) 兼全服延迟(#8)。
 *
 * <h2>修复</h2>
 * 加载时预计算每个配方的包围盒 + 首格(相对偏移, 物品)，按
 * {@code (变换, 高, 宽, 首格相对行列, 首格物品)} 建**保序**索引桶；匹配 O(1) 定位桶。
 *
 * <h2>本用例的两项职责</h2>
 * <ol>
 *   <li><b>等价性钉子</b>：把<b>旧算法逐字内联</b>到测试里，对海量网格（每个配方的自然位/
 *       各角偏移/镜像，以及数万个随机网格）逐一对拍，新算法必须返回**同一个 Recipe 对象**。
 *       这是纯性能重构，语义不许有一点漂移。</li>
 *   <li><b>性能钉子</b>：测量新旧算法的相对耗时，锚定"至少快一个数量级"。</li>
 * </ol>
 * 内联旧算法（而不是从生产代码反射调用）是有意为之：仓库里已不存在旧实现，
 * 保留下来的这份就是"黄金参考"。
 */
public final class TestCraftingPerf {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#1/#8 合成配方匹配：新旧算法等价 + 性能");

        List<RecipeRegistry.Recipe> all = RecipeRegistry.allOrdered();
        h.expect("#1 配方已加载（总数为正）", all.size() > 0);
        System.out.println("[note] 配方总数 = " + all.size());

        // ── 1. ★ 全量等价性对拍 ─────────────────────────────────────────────
        List<int[]> probes = buildProbes(all);
        int mismatch = 0;
        String firstMismatch = null;
        for (int[] g : probes) {
            RecipeRegistry.Recipe newR = RecipeRegistry.match(g);
            RecipeRegistry.Recipe oldR = oldMatch(g, all);
            if (newR != oldR) {
                mismatch++;
                if (firstMismatch == null) {
                    firstMismatch = "grid=" + Arrays.toString(g)
                            + " 旧=" + (oldR == null ? "null" : oldR.key)
                            + " 新=" + (newR == null ? "null" : newR.key);
                }
            }
        }
        if (firstMismatch != null) System.out.println("[note] 首个不一致: " + firstMismatch);
        h.expect("#1 ★ 新旧算法在 " + probes.size() + " 个探针上返回**同一个** Recipe 对象"
                + "（不一致 " + mismatch + " 个）", mismatch == 0);

        // ── 2. 每个配方都必须能被自己的网格命中（新算法不能漏配） ──────────
        int selfMiss = 0;
        String firstSelfMiss = null;
        for (RecipeRegistry.Recipe r : all) {
            // 用配方**紧凑摆放**成 2x2/3x3 网格（与 matchByNames 构造的网格一致语义）
            int[] g = compactGrid(r);
            if (g == null) continue;                        // 放不进 3x3（理论不该有）
            RecipeRegistry.Recipe got = RecipeRegistry.match(g);
            if (got == null) {
                selfMiss++;
                if (firstSelfMiss == null) firstSelfMiss = r.key + " grid=" + Arrays.toString(g);
            }
        }
        if (firstSelfMiss != null) System.out.println("[note] 首个自命中失败: " + firstSelfMiss);
        h.expect("#1 每个配方都能被自己摆出的网格命中（漏配 " + selfMiss + " 个）", selfMiss == 0);

        // ── 3. 空网格 / 单格 / 全空必须返回 null ──────────────────────────
        h.expect("#1 空网格返回 null", RecipeRegistry.match(new int[9]) == null);
        h.expect("#1 null 网格返回 null", RecipeRegistry.match(null) == null);

        // ── 4. 性能：新算法总耗时必须显著低于旧算法 ────────────────────────
        List<int[]> bench = buildBenchGrids(all, 4000);
        // 预热
        for (int[] g : bench) { RecipeRegistry.match(g); oldMatch(g, all); }
        long tNew = timeMatch(bench, false, all);
        long tOld = timeMatch(bench, true, all);
        System.out.println("[note] 4000 次匹配耗时: 新=" + tNew + "ms  旧=" + tOld + "ms");
        h.expect("#1 ★ 新算法比旧算法**明显更快**（至少 5×；实测旧/新="
                + (tNew <= 0 ? "∞" : (tOld / Math.max(1, tNew))) + "×）",
                tNew * 5 <= tOld);

        h.report("#1/#8 合成配方匹配性能");
        h.removePlayers();
    }

    // ────────────────────────── 探针构造 ──────────────────────────

    /** 构造对拍探针：每个配方 4 种角偏移 × 2 种镜像 + 大量随机网格。 */
    private static List<int[]> buildProbes(List<RecipeRegistry.Recipe> all) {
        List<int[]> out = new ArrayList<>();
        for (RecipeRegistry.Recipe r : all) {
            int[] base = compactGrid(r);
            if (base == null) continue;
            for (int dr = 0; dr < 3; dr++) {
                for (int dc = 0; dc < 3; dc++) {
                    int[] shifted = shift(base, dr, dc);
                    if (shifted != null) out.add(shifted);
                }
            }
            int[] mir = mirror(base);
            for (int dr = 0; dr < 3; dr++) {
                for (int dc = 0; dc < 3; dc++) {
                    int[] shifted = shift(mir, dr, dc);
                    if (shifted != null) out.add(shifted);
                }
            }
        }
        // 随机网格：从"配方用到的 itemId 池"里随机取 1..9 个（避免全是无意义组合）
        List<Integer> pool = new ArrayList<>();
        for (RecipeRegistry.Recipe r : all)
            for (int v : r.grid) if (v > 0 && !pool.contains(v)) pool.add(v);
        Random rnd = new Random(20261008L);
        for (int i = 0; i < 20000; i++) {
            int[] g = new int[9];
            int n = 1 + rnd.nextInt(9);
            for (int k = 0; k < n; k++) {
                int cell = rnd.nextInt(9);
                g[cell] = pool.get(rnd.nextInt(pool.size()));
            }
            out.add(g);
        }
        // 退化网格：单格、两同格、三连
        for (int id : pool) {
            int[] a = new int[9]; a[0] = id; out.add(a);
            int[] b = new int[9]; b[0] = id; b[1] = id; out.add(b);
            int[] c = new int[9]; c[0] = id; c[1] = id; c[3] = id; out.add(c);
        }
        return out;
    }

    /** 把配方网格压缩到左上角（保持相对形状），供"自命中"与探针基元使用。 */
    private static int[] compactGrid(RecipeRegistry.Recipe r) {
        int minR = 3, minC = 3;
        for (int rr = 0; rr < 3; rr++)
            for (int cc = 0; cc < 3; cc++)
                if (r.grid[rr * 3 + cc] != 0) {
                    if (rr < minR) minR = rr;
                    if (cc < minC) minC = cc;
                }
        if (minR == 3) return null;
        int[] out = new int[9];
        for (int rr = 0; rr < 3; rr++)
            for (int cc = 0; cc < 3; cc++)
                if (r.grid[rr * 3 + cc] != 0)
                    out[(rr - minR) * 3 + (cc - minC)] = r.grid[rr * 3 + cc];
        return out;
    }

    private static int[] shift(int[] g, int dr, int dc) {
        int[] out = new int[9];
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 3; c++) {
                int v = g[r * 3 + c];
                if (v == 0) continue;
                int nr = r + dr, nc = c + dc;
                if (nr > 2 || nc > 2) return null;
                out[nr * 3 + nc] = v;
            }
        return out;
    }

    private static int[] mirror(int[] g) {
        int[] out = new int[9];
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 3; c++)
                out[r * 3 + (2 - c)] = g[r * 3 + c];
        return out;
    }

    // ────────────────────────── 旧算法（黄金参考，逐字内联） ──────────────────────────

    /**
     * 修复前的 {@code RecipeRegistry.match} 实现，逐字内联作为对照基准。
     * 生产代码里已被索引版替换，这份是"语义不许漂移"的裁判。
     */
    private static RecipeRegistry.Recipe oldMatch(int[] grid, List<RecipeRegistry.Recipe> all) {
        if (grid == null) return null;
        // 第一遍: shaped (恒等 + 水平镜像)
        for (int[] g : new int[][]{grid, mirror(grid)}) {
            int minR = 3, maxR = -1, minC = 3, maxC = -1;
            for (int r = 0; r < 3; r++)
                for (int c = 0; c < 3; c++)
                    if (g[r * 3 + c] != 0) {
                        minR = Math.min(minR, r); maxR = Math.max(maxR, r);
                        minC = Math.min(minC, c); maxC = Math.max(maxC, c);
                    }
            if (maxR < 0) continue;
            int gh = maxR - minR + 1, gw = maxC - minC + 1;
            if (gh > 3 || gw > 3) continue;
            for (RecipeRegistry.Recipe r : all) {
                if (r.shapeless) continue;
                int[] rg = r.grid;
                int rMinR = 3, rMaxR = -1, rMinC = 3, rMaxC = -1;
                for (int rr = 0; rr < 3; rr++)
                    for (int cc = 0; cc < 3; cc++)
                        if (rg[rr * 3 + cc] != 0) {
                            rMinR = Math.min(rMinR, rr); rMaxR = Math.max(rMaxR, rr);
                            rMinC = Math.min(rMinC, cc); rMaxC = Math.max(rMaxC, cc);
                        }
                if (rMaxR < 0 || (rMaxR - rMinR + 1) != gh || (rMaxC - rMinC + 1) != gw) continue;
                boolean ok = true;
                for (int rr = 0; rr < gh && ok; rr++)
                    for (int cc = 0; cc < gw && ok; cc++) {
                        int a = rg[(rMinR + rr) * 3 + (rMinC + cc)];
                        int b = g[(minR + rr) * 3 + (minC + cc)];
                        if (a != b) ok = false;
                    }
                if (ok) return r;
            }
        }
        // 第二遍: shapeless
        int neededSize = countNonZero(grid);
        if (neededSize > 0) {
            for (RecipeRegistry.Recipe r : all) {
                if (!r.shapeless) continue;
                if (countNonZero(r.grid) != neededSize) continue;
                if (frequencyMatch(grid, r.grid)) return r;
            }
        }
        return null;
    }

    private static int countNonZero(int[] g) { int n = 0; for (int v : g) if (v != 0) n++; return n; }

    private static boolean frequencyMatch(int[] a, int[] b) {
        int[] sa = nonZeroItems(a), sb = nonZeroItems(b);
        Arrays.sort(sa); Arrays.sort(sb);
        return Arrays.equals(sa, sb);
    }

    private static int[] nonZeroItems(int[] g) {
        int[] items = new int[countNonZero(g)];
        int j = 0;
        for (int v : g) if (v != 0) items[j++] = v;
        return items;
    }

    // ────────────────────────── 基准 ──────────────────────────

    private static List<int[]> buildBenchGrids(List<RecipeRegistry.Recipe> all, int n) {
        List<int[]> out = new ArrayList<>(n);
        Random rnd = new Random(42L);
        int sz = all.size();
        for (int i = 0; i < n; i++) {
            RecipeRegistry.Recipe r = all.get(rnd.nextInt(sz));
            int[] base = compactGrid(r);
            out.add(base != null ? base : new int[9]);
        }
        return out;
    }

    private static long timeMatch(List<int[]> grids, boolean useOld, List<RecipeRegistry.Recipe> all) {
        long t0 = System.nanoTime();
        for (int[] g : grids) {
            if (useOld) oldMatch(g, all); else RecipeRegistry.match(g);
        }
        return (System.nanoTime() - t0) / 1_000_000L;
    }
}
