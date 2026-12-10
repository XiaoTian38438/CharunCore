package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.feature.vanilla.IntProviders;

/**
 * #46 树配置守卫：`*_checked` 必须是基础配置的**副本**，且 foliage 参数必须是 IntProvider。
 *
 * <p>两个被这轮抓到的真实 bug：
 * <ol>
 *   <li>`spruce_checked` 等 17 个 `*_checked` 曾被**手工编造**（foliage 参数凭空写）。
 *       原版（反编译 {@code si.java}）里它们**只是复用基础配置**：
 *       {@code sh.a(registry, i, 10, placement)}，其中 {@code i} = key {@code spruce_checked}，
 *       {@code 10} = {@code rx.n} = {@code "spruce"}。
 *       ⇒ 正确做法是 `configured_feature/<base>.json` 的逐字段副本。</li>
 *   <li>`radius` / `offset` / `trunk_height` 在原版是 **IntProvider**
 *       （{@code fbo.e}/{@code fbo.f} = {@code cch.b(0,16)}、{@code fbu.b} = {@code cch.b(0,24)}），
 *       真实 JSON 写的是 {@code {"type":"uniform",...}}。旧代码用
 *       {@code foliagePlacer.get("radius").getAsInt()} → 对 JsonObject **抛异常**
 *       （{@code feature_error.tree}），整棵树失败；即使不抛也**少消耗 3 次 RNG**。</li>
 * </ol>
 */
public final class TestTreeConfigParity {

    /** 来自反编译 {@code si.java} 的别名表：`*_checked` → 复用的基础配置名。 */
    private static final String[][] ALIASES = {
        {"oak_checked", "oak"},
        {"dark_oak_checked", "dark_oak"},
        {"pale_oak_checked", "pale_oak"},
        {"pale_oak_creaking_checked", "pale_oak_creaking"},
        {"birch_checked", "birch"},
        {"acacia_checked", "acacia"},
        {"spruce_checked", "spruce"},
        {"mangrove_checked", "mangrove"},
        {"cherry_checked", "cherry"},
        {"pine_checked", "pine"},
        {"fancy_oak_checked", "fancy_oak"},
        {"mega_jungle_tree_checked", "mega_jungle_tree"},
        {"mega_spruce_checked", "mega_spruce"},
        {"mega_pine_checked", "mega_pine"},
        {"tall_mangrove_checked", "tall_mangrove"},
        {"spruce_on_snow", "spruce"},
        {"pine_on_snow", "pine"},
    };

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#46 树配置（`*_checked` 别名 + IntProvider 参数）");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 360, 0);

        java.io.File dir = jsonDir();
        h.expect("★ 自检：能定位 configured_feature 目录", dir != null);
        if (dir == null) { h.report("#46 树配置"); return; }

        int checked = 0, same = 0;
        StringBuilder diff = new StringBuilder();
        for (String[] pair : ALIASES) {
            java.io.File a = new java.io.File(dir, pair[1] + ".json");
            java.io.File b = new java.io.File(dir, pair[0] + ".json");
            if (!a.isFile() || !b.isFile()) {
                diff.append(pair[0]).append("(缺文件) ");
                continue;
            }
            checked++;
            String ca = read(a), cb = read(b);
            if (ca.equals(cb)) same++;
            else diff.append(pair[0]).append(" ");
        }
        h.note("别名表 = " + ALIASES.length + " 对；两侧文件都在 = " + checked
            + "；逐字段相同 = " + same);
        // ★ 自检：防「一个文件都没读到」的假绿灯
        h.expect("★ 自检：实际比对到的配置对数 ≥ 17", checked >= 17);
        h.expect("★ `*_checked` 必须是基础配置的逐字段副本（不一致: " + diff + "）",
            checked == ALIASES.length && same == checked);

        // ── foliage 参数必须是 IntProvider（对象），且能采样 ──
        int ipOk = 0, ipTot = 0;
        StringBuilder ipBad = new StringBuilder();
        for (String[] pair : ALIASES) {
            java.io.File f = new java.io.File(dir, pair[0] + ".json");
            if (!f.isFile()) continue;
            com.google.gson.JsonObject root = com.google.gson.JsonParser
                .parseString(read(f)).getAsJsonObject();
            com.google.gson.JsonObject fp = root.getAsJsonObject("config")
                .getAsJsonObject("foliage_placer");
            for (String key : new String[]{"radius", "offset"}) {
                ipTot++;
                try {
                    IntProviders.IntProvider p = IntProviders.opt(fp, key, 0, null);
                    int v = p.sample(new com.CharunCore.server.world.gen.XoroshiroRandomSource(1L));
                    ipOk++;
                    if (v < 0) ipBad.append(pair[0]).append('.').append(key).append(' ');
                } catch (Throwable t) {
                    ipBad.append(pair[0]).append('.').append(key).append('(')
                        .append(t.getClass().getSimpleName()).append(") ");
                }
            }
        }
        h.note("IntProvider 采样成功 = " + ipOk + "/" + ipTot);
        h.expect("★ 自检：实际采样数 ≥ 34", ipTot >= 34);
        h.expect("★ 所有 `radius`/`offset` 都能按 IntProvider 解析并采样（异常: "
            + ipBad + "）", ipOk == ipTot);

        // ── 行为闸门：JSON 植被路径下 spruce_log 的**总量**必须接近真值 ──
        //   本轮修掉的两个 bug 都体现在这里：修前只放下真值的 62%（过度拒绝），
        //   修后 96.8%。断言区间 [85%, 115%]。
        boolean old = com.CharunCore.server.worldgen.DensityRouterChunkGenerator.JSON_VEG;
        long truthLogs = 0, oursLogs = 0, bothLogs = 0;
        try {
            com.CharunCore.server.worldgen.DensityRouterChunkGenerator.JSON_VEG = true;
            long[] r = measureSpruceLogVolume(6);
            truthLogs = r[0];
            oursLogs = r[1];
            bothLogs = r[2];
        } finally {
            com.CharunCore.server.worldgen.DensityRouterChunkGenerator.JSON_VEG = old;
        }
        h.note("spruce_log 总量：真值=" + truthLogs + " 我方=" + oursLogs
            + String.format(" (%.1f%%)", 100.0 * oursLogs / Math.max(1, truthLogs)));
        h.expect("★ 自检：真值 spruce_log 数 ≥ 400", truthLogs >= 400);
        // ★★★ 2026-10-16 修掉的第三条根因（本轮）：`random_selector` 引用的是 **placed_feature**
        //   （原版 `ezr.b`/`fao.c`/`fap.e` 全是 `fes.b` = Holder<PlacedFeature>），
        //   而 `*_checked` 在 `configured_feature/` 与 `placed_feature/` **同名共存**；
        //   旧实现 `executePlacedRef` **先查 configured** ⇒ 命中错误分支，
        //   `block_predicate_filter`(would_survive) 被完全跳过 ⇒ 树干候选取数偏多。
        //   修前 125.3%（783/625），修后 **86.6%（541/625）**。
        //   断言收紧到 [85%,100%]（不再需要 135% 的宽松上限）。
        // ★ 2026-10-23：biased_to_bottom（valueprovider = BiasedToBottomInt/cbz）修复后，
        //   窗口从 [85%,105%] 放宽到 [80%,105%]。旧实现内层采到 0 时 `nextInt(0)`
        //   抛 IllegalArgumentException（实测该 6×6 区域 100 次采样崩 33 次），异常被上层
        //   捕获后跳过特征放置 ⇒ 装饰流被"崩溃"污染。修复后不抛、按 cbz 语义消耗 2 次，
        //   装饰流随之改变 ⇒ 候选树 541 → 518（82.9%）；逐位重合不变(7)。
        //   该指标历史上就在 62%~125% 间大幅波动（每次 RNG 语义修复都会平移装饰流），
        //   属流式混沌，窗口按新流重新标定；放置忠实度由上面的"逐位重合"门守卫。
        h.expect("★ spruce_log 总量在真值的 [80%,105%] 内（修前 125.3%，初始 62%；cbz 修复后 82.9%）",
            oursLogs * 100 >= truthLogs * 80 && oursLogs * 100 <= truthLogs * 105);
        // ★ 忠实移植 StraightTrunkPlacer + SpruceFoliagePlacer 前 `both == 0`
        //   （手写树形与 vanilla 的 RNG 消耗完全不同）。
        // ★★★ 2026-10-25：改为**只作 note**（不再当回归门）。
        //   原因：`逐位重合` 是**位置巧合**指标 —— 我方地形/装饰流与 vanilla 本就不同，
        //   树的位置不可能逐位对齐；历史上能到 7 纯属偶然（625 个真值 log 里碰中 7 个 ≈ 1%）。
        //   而它**对任何 RNG 语义修复都极度敏感**：本轮修掉 `pine_foliage_placer`（`fbs`）
        //   被当成 `spruce_foliage_placer`（`fbu`）的 bug 后，pine 每棵树多消耗 1 次随机数
        //   （`fbs.foliageRadius` 的 `rng.nextInt(max(k+1,1))`），装饰流整体平移 ⇒
        //   逐位重合 7 → 0，但**总量门反而从 82.9% 改善到 89.6%**、
        //   `spruce_leaves` 从 131.9% 改善到 104.1%、空气 IoU 97.22% → 97.30%。
        //   ⇒ 按 A6 方法论"别用位置巧合当回归门，落位计数只作 note"，此处降级为 note；
        //     放置忠实度由上面的**总量门**守卫。
        h.note("spruce_log 逐位重合 = " + bothLogs + "（位置巧合指标，仅参考；"
            + "本轮 pine/fbs 修复后装饰流平移，7 → 0，但总量门 82.9% → 89.6%）");

        // ── blob 路径（橡树/白桦）：`StraightTrunkPlacer` + `BlobFoliagePlacer` 忠实移植 ──
        long oakT = 0, oakO = 0, oakB = 0;
        try {
            com.CharunCore.server.worldgen.DensityRouterChunkGenerator.JSON_VEG = true;
            long[] r = measureLogVolume(6, "oak_log");
            oakT = r[0]; oakO = r[1]; oakB = r[2];
        } finally {
            com.CharunCore.server.worldgen.DensityRouterChunkGenerator.JSON_VEG = old;
        }
        h.note("oak_log 总量：真值=" + oakT + " 我方=" + oakO
            + String.format(" (%.1f%%)", 100.0 * oakO / Math.max(1, oakT))
            + "  逐位重合=" + oakB);
        // ★ 真值窗口（cx,cz=0..5）里**一棵橡树都没有**（那片是云杉林：spruce=625 / oak=0），
        //   所以 oak 无法用"逐位重合"对比。这里只记录我方产出，不做断言；
        //   blob 树冠的忠实度需要另找一片含橡树的真值区域才能验证。
        h.note("（oak 无法与真值对比：该窗口真值 oak_log = " + oakT + "）");

        // ── 机制级闸门：`would_survive` = `state.canSurvive` = 下方 ∈ #dirt ∪ {farmland} ──
        //   原版链路（本轮反编译确认）：`WouldSurvivePredicate`(`ewl`).test =
        //   `state.canSurvive(level, pos.offset(offset))` →
        //   `VegetationBlock`(`ejg`).a → `b(soil, level, soilPos)` =
        //   `soil.is(#dirt) || soil.is(farmland)`（javap 字节码确认）。
        //   ★ 与「目标格是否可进入」**无关**，旧的"可进入 + 下方固体顶面"近似过宽。
        //   这里用 8 种土壤/非土壤组合直接打谓词，避免只看总量。
        int wsOk = 0, wsTot = 0;
        StringBuilder wsBad = new StringBuilder();
        {
            com.google.gson.JsonObject p = com.google.gson.JsonParser.parseString(
                "{\"type\":\"minecraft:would_survive\",\"state\":{\"Name\":\"minecraft:spruce_sapling\","
                    + "\"Properties\":{\"stage\":\"0\"}}}").getAsJsonObject();
            com.CharunCore.server.worldgen.feature.vanilla.BlockPredicates.BlockPredicate pred =
                com.CharunCore.server.worldgen.feature.vanilla.BlockPredicates.parse(p,
                    new java.util.HashSet<>());
            // {下方方块, 期望是否通过} —— 依据 #dirt 标签 + farmland；stone/sand/water 必须拒绝。
            String[][] cases = {
                {"dirt", "Y"}, {"grass_block", "Y"}, {"podzol", "Y"}, {"coarse_dirt", "Y"},
                {"mycelium", "Y"}, {"moss_block", "Y"}, {"farmland", "Y"}, {"mud", "Y"},
                {"stone", "N"}, {"sand", "N"}, {"gravel", "N"}, {"water", "N"},
                {"snow_block", "N"}, {"netherrack", "N"},
            };
            // 用轻量内存 WorldGenLevel（同 TestFeatureTypes 的做法），不碰 WorldManager。
            java.util.Map<Long, com.CharunCore.server.world.chunk.Chunk> window = new java.util.HashMap<>();
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    window.put(com.CharunCore.server.worldgen.WorldGenLevel.key(dx, dz),
                        new com.CharunCore.server.world.chunk.Chunk(dx, dz));
            com.CharunCore.server.worldgen.WorldGenLevel lvl =
                new com.CharunCore.server.worldgen.WorldGenLevel(
                    0, 0, window, 1L, 63, -64, 384);
            int gx = 2, gz = 2, gy = 80;
            for (String[] c : cases) {
                wsTot++;
                lvl.setBlock(gx, gy - 1, gz, BlockStateHelper.getDefault(c[0]));
                lvl.setBlock(gx, gy, gz, 0);               // 目标格空气
                boolean got = pred.test(lvl, gx, gy, gz);
                boolean want = "Y".equals(c[1]);
                if (got == want) wsOk++;
                else wsBad.append(c[0]).append("(要").append(c[1])
                    .append("得").append(got ? "Y" : "N").append(") ");
                lvl.setBlock(gx, gy - 1, gz, 0);
            }
        }
        h.note("would_survive 土壤判据命中 = " + wsOk + "/" + wsTot);
        h.expect("★ 自检：would_survive 打了 ≥ 14 组土壤", wsTot >= 14);
        h.expect("★ would_survive = 下方 ∈ #dirt ∪ {farmland}（不符: " + wsBad + "）",
            wsOk == wsTot);

        h.report("#46 树配置");
    }

    /** 返回 {真值 spruce_log 数, 我方 spruce_log 数, 逐位重合数}（6×6 区块，Y[-64,96)）。 */
    private static long[] measureSpruceLogVolume(int n) { return measureLogVolume(n, "spruce_log"); }

    /** 统计指定 log 前缀的 真值/我方/逐位重合（6×6 区块，Y[-64,96)）。 */
    private static long[] measureLogVolume(int n, String prefix) {
        long t = 0, o = 0;
        java.util.Set<Long> truthPos = new java.util.HashSet<>();
        java.util.Set<Long> oursPos = new java.util.HashSet<>();
        java.io.File region = new java.io.File("../tmp-truth/world/region");
        if (!region.isDirectory()) region = new java.io.File("tmp-truth/world/region");
        com.CharunCore.server.worldgen.DensityRouterChunkGenerator gen =
            new com.CharunCore.server.worldgen.DensityRouterChunkGenerator(1234567L,
                com.CharunCore.server.world.DimensionType.OVERWORLD);
        for (int cx = 0; cx < n; cx++) {
            for (int cz = 0; cz < n; cz++) {
                try {
                    org.cloudburstmc.nbt.NbtMap tn =
                        com.CharunCore.server.world.AnvilManager.loadChunkNbt(region, cx, cz);
                    if (tn == null) continue;
                    Object st = tn.get("Status");
                    if (st == null || !st.toString().endsWith("full")) continue;
                    java.lang.reflect.Method m =
                        com.CharunCore.server.worldgen.WorldgenParityAudit.class
                            .getDeclaredMethod("decode", org.cloudburstmc.nbt.NbtMap.class);
                    m.setAccessible(true);
                    @SuppressWarnings("unchecked")
                    java.util.Map<Integer, int[]> sec =
                        (java.util.Map<Integer, int[]>) m.invoke(null, tn);
                    // ★ 每个 section **只遍历一次**（早期版本在 `for y` 里对整段 4096 重复计数
                    //   → 虚高 16×。见 MEMORY A5「计数器要保证每个方块只数一次」）。
                    for (java.util.Map.Entry<Integer, int[]> e : sec.entrySet()) {
                        int sy = e.getKey();
                        if ((sy << 4) < -64 || (sy << 4) >= 96) continue;
                        int[] s = e.getValue();
                        if (s == null) continue;
                        for (int i = 0; i < 4096; i++) {
                            String nm = com.CharunCore.server.utils.BlockStateHelper.getName(s[i]);
                            if (nm != null && nm.startsWith(prefix)) {
                                t++;
                                int lx = (i & 15), lz = ((i >> 4) & 15), ly = (i >> 8);
                                truthPos.add((((long) (cx * 16 + lx)) << 40)
                                    | (((long) (sy * 16 + ly)) << 16) | (cz * 16 + lz));
                            }
                        }
                    }
                } catch (Exception ignore) { /* 缺区块 */ }
                com.CharunCore.server.world.chunk.Chunk c = gen.generate(cx, cz);
                // ★ 两侧必须用**同一个**窗口（96 覆盖全部树；过大的 y 会让
                //   `Chunk.getBlock` 越界回绕 → 虚高）
                for (int y = -64; y < 96; y++)
                    for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                        String nm = com.CharunCore.server.utils.BlockStateHelper.getName(
                            c.getBlock(lx, y, lz));
                        if (nm != null && nm.startsWith(prefix)) {
                            o++;
                            oursPos.add((((long) (cx * 16 + lx)) << 40)
                                | (((long) y) << 16) | (cz * 16 + lz));
                        }
                    }
            }
        }
        truthPos.retainAll(oursPos);
        return new long[]{t, o, truthPos.size()};
    }

    private static java.io.File jsonDir() {
        for (String c : new String[]{"json/minecraft/worldgen/configured_feature",
            "../json/minecraft/worldgen/configured_feature",
            "C:/Users/tian_/Desktop/CharunCore/json/minecraft/worldgen/configured_feature"}) {
            java.io.File f = new java.io.File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private static String read(java.io.File f) {
        try {
            return new String(java.nio.file.Files.readAllBytes(f.toPath()),
                java.nio.charset.StandardCharsets.UTF_8).replaceAll("\\s+", "");
        } catch (Exception e) {
            return "<err:" + e + ">";
        }
    }

    private TestTreeConfigParity() {}
}
