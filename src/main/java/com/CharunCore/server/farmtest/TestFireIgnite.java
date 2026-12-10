package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.FluidEngine;
import com.CharunCore.server.world.WorldManager;

/**
 * 【#172】火焰：能否点燃树叶/木板，以及"一出现就消失"。
 *
 * <p>实机反馈："无法点燃树叶和其他可点燃的方块，火焰一出现就消失"。
 * 本用例把链路拆成三段分别验证，避免再靠猜：
 * <ol>
 *   <li>放下火之后**方块真的是火**（`fireStateAt` 返回有效 state）；</li>
 *   <li>调 `processFire` 的调度后，火**能活过 60 tick**（不是下一 tick 就被判死）；</li>
 *   <li>点火判据 `isSolidOpaque` 对**树叶**是否通过（不通过 ⇒ 点树叶根本放不上火）。</li>
 * </ol>
 */
public final class TestFireIgnite {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 64, 0);
        FarmHarness.section("#172 火焰：点燃判据 / 存活 / 树叶");

        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                h.set(x, 63, z, "stone");
                for (int y = 64; y <= 68; y++) h.set(x, y, z, "air");
            }
        }

        // ── 1) 火 state 是否有效 ──
        int fireState = FluidEngine.fireStateAt(h.dim, 0, 64, 0, 0);
        h.note("fireStateAt = " + fireState + " name=" + BlockStateHelper.getName(fireState));
        h.expect("★ 火方块 state 有效（非 0）", fireState != 0);

        // ── 2) 木板上的火能否活下来 ──
        h.set(0, 64, 0, "oak_planks");
        h.set(0, 65, 0, fireState);
        FluidEngine.scheduleFireTick(h.dim, 0, 65, 0, fireState);
        // ★ 不能断言"60 tick 后还是火"：原版 `spreadFire` 对**六个方向**都调 `checkBurnOut`，
        //   包括正下方 —— 木板被自己烧掉之后火就没有支撑，正常熄灭。这条路径是随机的
        //   （checkBurnOut 的 chance 用 FIRE_RND），所以"末刻还在"会假红（实测同一构建
        //   三次全量回归里时绿时红）。真正要钉的是用户反馈的"一出现就消失"。
        int plankFireRun = 0, plankFireBest = 0;
        for (int i = 0; i < 60; i++) {
            h.tick(1);
            String nm = BlockStateHelper.getName(WorldManager.getBlockState(h.dim, 0, 65, 0));
            if (nm != null && nm.endsWith("fire")) {
                plankFireRun++;
                plankFireBest = Math.max(plankFireBest, plankFireRun);
            } else {
                plankFireRun = 0;
            }
        }
        String after = BlockStateHelper.getName(WorldManager.getBlockState(h.dim, 0, 65, 0));
        h.note("木板上的火：连续存活最长 " + plankFireBest + " tick；60 tick 后 = " + after
            + "；下方 (0,64,0) = " + BlockStateHelper.getName(WorldManager.getBlockState(h.dim, 0, 64, 0))
            + "；isRaining = " + com.CharunCore.server.Main.isRaining);
        h.expect("★ 木板上的火不是「一出现就消失」（连续存活 ≥20 tick，实测 " + plankFireBest + "）",
            plankFireBest >= 20);

        // ── 3) 树叶上的火 ──
        // 铺一小片树冠：单块叶子被烧掉后火就没有可燃邻居了（那是**正常熄灭**，不是 bug），
        // 所以这里给 3×3 的叶子，测的才是"火在树叶上能不能持续燃烧"。
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                h.set(2 + dx, 64, 2 + dz, "oak_leaves");
                if (dx != 0 || dz != 0) h.set(2 + dx, 65, 2 + dz, "oak_leaves");
            }
        }
        h.set(2, 65, 2, fireState);
        FluidEngine.scheduleFireTick(h.dim, 2, 65, 2, fireState);
        // ★ 逐 tick 观察，取"连续存活的最大 tick 数"：
        //   火把 3×3 树冠烧完之后自然熄灭是**原版行为**，写成"60 tick 后还在"会随环境假红；
        //   真正要钉的是"火不是**一出现就消失**"（旧实现下一 tick 就变 air）。
        int leafFireRun = 0, leafFireBest = 0;
        for (int i = 0; i < 60; i++) {
            h.tick(1);
            String nm = BlockStateHelper.getName(WorldManager.getBlockState(h.dim, 2, 65, 2));
            if (nm != null && nm.endsWith("fire")) {
                leafFireRun++;
                leafFireBest = Math.max(leafFireBest, leafFireRun);
            } else {
                leafFireRun = 0;
            }
        }
        String onLeaves = BlockStateHelper.getName(WorldManager.getBlockState(h.dim, 2, 65, 2));
        h.note("树叶上的火：连续存活最长 " + leafFireBest + " tick；60 tick 后 = " + onLeaves);
        h.expect("★ 树叶上的火不是「一出现就消失」（连续存活 ≥20 tick，实测 " + leafFireBest + "）",
            leafFireBest >= 20);

        // ── 4) 点火判据：树叶必须算"可放火"的支撑 ──
        // 树叶**不是** solidOpaque（本来就不透光/非完整方块），所以点火判据必须是
        // "实心 **或可燃**" —— 这里直接断言后半句成立。
        h.expect("★ 树叶算可燃方块（点火判据的第二条腿，实测 "
                + FluidEngine.isFlammableBlock("oak_leaves") + "）",
            FluidEngine.isFlammableBlock("oak_leaves"));
        h.expect("★ 树叶不属于 solidOpaque（说明只判后者会漏掉树叶）",
            !BlockStateHelper.isSolidOpaque(h.stateOf("oak_leaves")));
        h.expect("★ isSolidOpaque(oak_planks) = true", BlockStateHelper.isSolidOpaque(h.stateOf("oak_planks")));

        h.report("#172 火焰点燃");
    }
}
