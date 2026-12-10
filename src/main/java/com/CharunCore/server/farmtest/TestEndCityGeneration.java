package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.EndCityPieces;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * #49：末地城「分件错位、塔身与手臂互不相连」（截图 3）。
 *
 * <h2>根因（反编译原版 + 实测坐实，非推测）</h2>
 * 本引擎有两套旋转约定，{@link EndCityPieces} 的件原点用**纯向量（pure）**约定，
 * 而 {@code StructureTemplate.placeInWorld} 内部走**尺寸相对（SR）**约定：
 * <pre>
 *   pure：{@code StructureTemplate.transform(pos, mirror, rotation, pivot=ZERO)}
 *         （反编译 {@code fjq.a(is,eev,egm,is)}）—— CW90 (x,z)-&gt;(-z,x) 等
 *   SR  ：{@code StructureTemplate.transformPosition} 绕**模板盒中心**旋转，
 *         结果恒落在 [0, 旋转后尺寸) 内 —— CW90 (x,z)-&gt;(sizeZ-1-z, x)
 *   SR(x) = pure(x) + shift   （shift 即 srShift）
 *   world(local p) = pureOrigin + pure(p) = srOrigin + SR(p)
 *   ⇒ srOrigin = pureOrigin − shift        ★ 减
 * </pre>
 * 旧实现写成 {@code pureOrigin + shift}（加），于是每个**旋转过**的件整体偏移 {@code 2 × shift}。
 * 实测（seed=9000001）：{@code tower_base}(CCW90, 7×7×7, shift=[0,6]) 声明盒
 * {@code X[1..7] Z[-7..-1]}，实际落位 {@code X[1..7] Z[5..11]} = 声明 + 2×shift。
 * <p>后果有两层：① 直接看到的"分件错位"；② {@link EndCityPieces.CityPiece#box()} 与
 * {@code placeInChunk} 的裁剪、{@code recursiveChildren} 的碰撞检测都用 box() ——
 * 盒子与实际落位不符 → 跨区块裁剪丢块、碰撞判定失效 → 塔身与手臂断开。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 每个件的**实际落位方块包围盒 ⊆ 声明 box()**（用包含判定：模板实心块未必触到盒边）；</li>
 *   <li>★ 整座末地城（排除天然位于桥下 ~70 格的末地船）的实际落位**连通块恒为 1**；</li>
 *   <li>每个件都真的放下了方块（没有"登记了却没落位"）；</li>
 *   <li>分件图覆盖原版应有的件类型（base_floor / tower_* / bridge_* 等）；</li>
 *   <li>★ 定向：旋转件的落位必须落在声明盒内（不依赖统计）。</li>
 * </ol>
 * 红测：把 {@code srShift} 的符号改回 {@code +} → 断言 1、2、5 打挂
 * （实测不一致率 74.2%、11/12 座连通块 &gt;1）。
 */
public final class TestEndCityGeneration {

    /** 末地城种子（固定，保证可复现）。 */
    private static final long[] SEEDS = {
        9000001L, 9104730L, 9209459L, 9314188L, 9418917L, 9523646L, 9628375L, 9733104L,
    };

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.THE_END, 0, 200, 0);
        FarmHarness.section("#49 末地城生成");

        int totalPieces = 0, notInside = 0, noBlocks = 0, disconnected = 0, samples = 0;
        Set<String> kinds = new TreeSet<>();
        List<String> diag = new ArrayList<>();

        for (long seed : SEEDS) {
            List<EndCityPieces.CityPiece> ps = EndCityPieces.generate(seed, 0, 100, 0);
            if (ps.size() < 3) continue;
            samples++;
            totalPieces += ps.size();

            List<BoundingBox> actual = new ArrayList<>();
            int notInsideThis = 0, noBlocksThis = 0;
            for (EndCityPieces.CityPiece p : ps) {
                kinds.add(kindOf(p.templateName()));
                BoundingBox declared = p.box();
                BoundingBox act = placeAndMeasure(p);
                if (act == null) {
                    noBlocks++;
                    noBlocksThis++;
                    actual.add(null);
                    continue;
                }
                boolean inside = act.minX >= declared.minX && act.maxX <= declared.maxX
                    && act.minY >= declared.minY && act.maxY <= declared.maxY
                    && act.minZ >= declared.minZ && act.maxZ <= declared.maxZ;
                if (!inside) {
                    notInside++;
                    notInsideThis++;
                    if (diag.size() < 4) {
                        diag.add("  " + p.templateName() + " rot=" + p.rotation()
                            + " 声明 X[" + declared.minX + ".." + declared.maxX
                            + "] Z[" + declared.minZ + ".." + declared.maxZ
                            + "] 实际 X[" + act.minX + ".." + act.maxX
                            + "] Z[" + act.minZ + ".." + act.maxZ + "]");
                    }
                }
                // 末地船在原版就位于桥下 ~70 格，天然不属于同一连通块 -> 连通性统计排除它
                actual.add("ship".equals(p.templateName()) ? null : act);
            }
            if (components(actual) > 1) disconnected++;
            if (diag.size() > 0 && samples <= 1) {
                h.note("越盒样例：" );
                for (String d : diag) h.note(d);
            }
        }

        h.expect("样本数 ≥ 5（实测 " + samples + "）", samples >= 5);
        h.note("分件总数 = " + totalPieces + "；件类型 = " + kinds);

        h.expect("★ 所有件实际落位都落在声明 box() 内（越盒 " + notInside + "/" + totalPieces
            + String.format(" = %.1f%%", 100.0 * notInside / Math.max(1, totalPieces)) + "）",
            notInside == 0);
        h.expect("★ 末地城连通块恒为 1（断开样本 " + disconnected + "/" + samples + "）",
            disconnected == 0);
        h.expect("每个件都放下了方块（空件 " + noBlocks + "）", noBlocks == 0);
        h.expect("件类型覆盖 base_floor / tower / bridge（实测 " + kinds + "）",
            kinds.contains("base_floor") && kinds.contains("tower") && kinds.contains("bridge"));

        // ── 定向断言：单独验证"旋转件必须落在声明盒内" ─────────────────────
        targetCheck(h);

        h.report("#49 末地城生成");
    }

    /** 定向：找一个旋转过的件，逐块验证落位都在声明盒内。 */
    private static void targetCheck(FarmHarness h) {
        EndCityPieces.CityPiece target = null;
        for (long seed : SEEDS) {
            for (EndCityPieces.CityPiece p : EndCityPieces.generate(seed, 0, 100, 0)) {
                if (p.rotation() != com.CharunCore.server.worldgen.structure2.Rotation.NONE) {
                    target = p;
                    break;
                }
            }
            if (target != null) break;
        }
        h.expect("找到旋转过的件作为定向样本", target != null);
        if (target == null) return;

        BoundingBox declared = target.box();
        BoundingBox act = placeAndMeasure(target);
        h.expect("★ 定向样本 " + target.templateName() + " rot=" + target.rotation()
                + " 实际落位 ⊆ 声明盒（声明 X[" + declared.minX + ".." + declared.maxX
                + "] Z[" + declared.minZ + ".." + declared.maxZ + "]）",
            act != null && act.minX >= declared.minX && act.maxX <= declared.maxX
                && act.minZ >= declared.minZ && act.maxZ <= declared.maxZ);
    }

    // ── 工具 ─────────────────────────────────────────────────────────────

    /** 把单件放进足够大的 3x3 窗口里放置，返回实际写入方块的包围盒（无方块返回 null）。 */
    private static BoundingBox placeAndMeasure(EndCityPieces.CityPiece p) {
        BoundingBox bb = p.box();
        int ccx = (bb.minX + bb.maxX) / 2 >> 4;
        int ccz = (bb.minZ + bb.maxZ) / 2 >> 4;
        Map<Long, Chunk> window = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                window.put(WorldGenLevel.key(ccx + dx, ccz + dz), new Chunk(ccx + dx, ccz + dz));
        WorldGenLevel level = new WorldGenLevel(ccx, ccz, window, 1L, 63, 0, 256);
        p.build(level);

        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        boolean any = false;
        for (Map.Entry<Long, Chunk> e : window.entrySet()) {
            int cx = (int) (e.getKey() >> 32), cz = (int) (long) e.getKey();
            Chunk c = e.getValue();
            for (int rx = 0; rx < 16; rx++)
                for (int rz = 0; rz < 16; rz++)
                    for (int y = 0; y < 256; y++) {
                        if (c.getBlock(rx, y, rz) == 0) continue;
                        any = true;
                        int wx = (cx << 4) + rx, wz = (cz << 4) + rz;
                        minX = Math.min(minX, wx); maxX = Math.max(maxX, wx);
                        minY = Math.min(minY, y);  maxY = Math.max(maxY, y);
                        minZ = Math.min(minZ, wz); maxZ = Math.max(maxZ, wz);
                    }
        }
        return any ? new BoundingBox(minX, minY, minZ, maxX, maxY, maxZ) : null;
    }

    /** 件类型归并（用于断言覆盖度）。 */
    private static String kindOf(String template) {
        if (template.startsWith("tower") || template.startsWith("fat_tower")) return "tower";
        if (template.startsWith("bridge")) return "bridge";
        if (template.startsWith("base_")) return "base_floor";
        if (template.startsWith("second_") || template.startsWith("third_")) return "floor";
        return template;
    }

    /** 盒子相接/重叠算连通。 */
    private static int components(List<BoundingBox> bs) {
        int n = bs.size();
        int[] par = new int[n];
        for (int i = 0; i < n; i++) par[i] = i;
        for (int i = 0; i < n; i++) {
            if (bs.get(i) == null) continue;
            for (int j = i + 1; j < n; j++) {
                if (bs.get(j) == null) continue;
                BoundingBox a = bs.get(i), b = bs.get(j);
                if (a.maxX + 1 >= b.minX && b.maxX + 1 >= a.minX
                    && a.maxY + 1 >= b.minY && b.maxY + 1 >= a.minY
                    && a.maxZ + 1 >= b.minZ && b.maxZ + 1 >= a.minZ) par[find(par, i)] = find(par, j);
            }
        }
        Set<Integer> roots = new HashSet<>();
        for (int i = 0; i < n; i++) if (bs.get(i) != null) roots.add(find(par, i));
        return roots.size();
    }

    private static int find(int[] p, int i) {
        while (p[i] != i) { p[i] = p[p[i]]; i = p[i]; }
        return i;
    }

    private TestEndCityGeneration() {}
}
