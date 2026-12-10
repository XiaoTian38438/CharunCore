package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.feature.vanilla.TreeFeatureVanilla;

/**
 * #122：树的"可替换"判定必须走 {@code #minecraft:replaceable_by_trees} 标签，
 * 不能按方块名后缀猜。
 *
 * <h2>字节码依据</h2>
 * <ul>
 *   <li>{@code fca.a(dwu,is)}（= {@code TrunkPlacer.validTreePos}）直接转发到
 *       {@code ezj.d(dwu,is)}（= {@code TreeFeature.validTreePos}）
 *       ⇒ {@code isAir() || is(#replaceable_by_trees)}。</li>
 *   <li>{@code #minecraft:replaceable_by_trees} 的**第一项就是 `#minecraft:leaves`**
 *       （`unzip -p tmp-truth/tools/server-inner.jar data/minecraft/tags/block/replaceable_by_trees.json`），
 *       另外还含 `large_fern` / `tall_grass` / `vine` / `dead_bush` / `glow_lichen` / `hanging_roots` …</li>
 *   <li>`FancyTrunkPlacer` 的分枝原木（`fdf.a(..., placeDirt=false)`）逐格检查
 *       {@code validTreePos}，**任何一格不合格就 `return false`** ⇒ 整个 attachment 被丢弃
 *       （连带最多 6 根原木 + 一顶树冠）。</li>
 * </ul>
 *
 * <h2>判别力</h2>
 * 红测开关 {@code TreeFeatureVanilla.LEGACY_TREE_REPLACEABLE}（或
 * {@code -Dcharun.legacyTreeReplaceable=true}）恢复旧的后缀启发式 ⇒
 * B/C/D/E 四项必须翻转成 false。
 *
 * <p>实测（324 区块，种子 1234567）：真值 `oak_log` 里**非竖原木（分枝/倒木）64 条**，
 * 修复前 **15** 条、修复后 **18** 条 ⇒ 本条只解释了其中 3 条，剩余缺口另有原因
 * （高橡树/fancy_oak 数量偏少：真值树干段长 7~12 的树 13 棵，我方 7 棵）。
 */
public final class TestTreeReplaceable {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(
            com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#122 TreeFeature.validTreePos = isAir || #replaceable_by_trees");

        int air = 0;
        int leaves = BlockStateHelper.getDefault("oak_leaves");
        int largeFern = BlockStateHelper.getDefault("large_fern");
        int tallGrass = BlockStateHelper.getDefault("tall_grass");
        int vine = BlockStateHelper.getDefault("vine");
        int stone = BlockStateHelper.getDefault("stone");
        int log = BlockStateHelper.getDefault("oak_log");

        // ── A 空气：新旧都必须是 true（防"修过头"） ──
        h.expect("A 空气可替换", TreeFeatureVanilla.isReplaceableForTree(air));

        // ── F 石头不可替换：新旧都必须是 false（防"修过头"） ──
        h.expect("F 石头不可替换", !TreeFeatureVanilla.isReplaceableForTree(stone));

        // ── 旧实现（红测） ──
        // ★ 注意：旧启发式 `endsWith("_grass") || endsWith("fern")` **恰好覆盖**了
        //   `large_fern` / `tall_grass`，所以它们不是判别项（第一版误当成判别项，红测直接 FAIL
        //   —— 这正是 A6「新反向对照必须先在故意改坏的实现上跑出 FAIL」要抓的东西）。
        //   真正被漏掉的是 **树叶**、`vine`、`dead_bush`、`glow_lichen`。
        TreeFeatureVanilla.LEGACY_TREE_REPLACEABLE = true;
        boolean oldLeaves = TreeFeatureVanilla.isReplaceableForTree(leaves);
        boolean oldVine = TreeFeatureVanilla.isReplaceableForTree(vine);
        boolean oldBush = TreeFeatureVanilla.isReplaceableForTree(
            BlockStateHelper.getDefault("dead_bush"));
        boolean oldLichen = TreeFeatureVanilla.isReplaceableForTree(
            BlockStateHelper.getDefault("glow_lichen"));
        boolean oldFern = TreeFeatureVanilla.isReplaceableForTree(largeFern);
        boolean oldTall = TreeFeatureVanilla.isReplaceableForTree(tallGrass);
        h.note("红测(旧后缀启发式): leaves=" + oldLeaves + " vine=" + oldVine
            + " dead_bush=" + oldBush + " glow_lichen=" + oldLichen
            + " | large_fern=" + oldFern + " tall_grass=" + oldTall
            + "（后两个被 `endsWith` 巧合覆盖，不是判别项）");
        h.expect("★ 红测：旧实现把**树叶**判成不可替换（分枝被丢弃的根因）", !oldLeaves);
        h.expect("★ 红测：旧实现把 vine 判成不可替换", !oldVine);
        h.expect("★ 红测：旧实现把 dead_bush 判成不可替换", !oldBush);
        h.expect("★ 红测：旧实现把 glow_lichen 判成不可替换", !oldLichen);

        // ── 修复后 ──
        TreeFeatureVanilla.LEGACY_TREE_REPLACEABLE = false;
        boolean newLeaves = TreeFeatureVanilla.isReplaceableForTree(leaves);
        boolean newVine = TreeFeatureVanilla.isReplaceableForTree(vine);
        boolean newBush = TreeFeatureVanilla.isReplaceableForTree(
            BlockStateHelper.getDefault("dead_bush"));
        boolean newLichen = TreeFeatureVanilla.isReplaceableForTree(
            BlockStateHelper.getDefault("glow_lichen"));
        boolean newFern = TreeFeatureVanilla.isReplaceableForTree(largeFern);
        boolean newTall = TreeFeatureVanilla.isReplaceableForTree(tallGrass);
        h.note("修复后: leaves=" + newLeaves + " vine=" + newVine
            + " dead_bush=" + newBush + " glow_lichen=" + newLichen
            + " large_fern=" + newFern + " tall_grass=" + newTall);
        h.expect("B 树叶在 #replaceable_by_trees 里 ⇒ 可替换", newLeaves);
        h.expect("C vine 可替换", newVine);
        h.expect("D dead_bush 可替换", newBush);
        h.expect("E glow_lichen 可替换", newLichen);
        h.expect("H large_fern / tall_grass 也仍然可替换（旧实现巧合正确，别改坏）",
            newFern && newTall);

        // ── G isFree 额外接受 #logs（原版 TreeFeature.isFree） ──
        h.expect("G `isFree` 额外接受原木（validTreePos 不接受、isFree 接受）",
            !TreeFeatureVanilla.isReplaceableForTree(log)
                && TreeFeatureVanilla.isFreeForTree(log));

        h.report("#122 TreeFeature.validTreePos = isAir || #replaceable_by_trees");
    }

    private TestTreeReplaceable() {}
}
