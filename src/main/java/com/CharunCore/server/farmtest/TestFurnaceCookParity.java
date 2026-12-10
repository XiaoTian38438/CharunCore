package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;

/**
 * #11 熔炉烧炼节拍与进度箭头回归。
 *
 * <p>原版 {@code AbstractFurnaceBlockEntity.serverTick}（混淆名 {@code eko.a}）：
 * <pre>
 * if (isLit() && canBurn(...)) {
 *     ++cookingTimer;
 *     if (cookingTimer == cookingTotalTime) {
 *         cookingTimer = 0;
 *         cookingTotalTime = getTotalCookTime(level, this);   // 完成时重算
 *         if (burn(...)) { ... }
 *     }
 * } else {
 *     cookingTimer = 0;                                       // 不满足 → 直接归零
 * }
 * ...
 * } else if (!isLit() && cookingTimer > 0) {                   // -2 只在"未点火"
 *     cookingTimer = Mth.clamp(cookingTimer - 2, 0, cookingTotalTime);
 * }
 * </pre>
 *
 * <p>旧实现的 bug：把 {@code -2} 回退挂在 {@code else if (cookTime > 0)}，
 * 于是"点火中但输出格满"（lit + !canAccept）时会**每刻倒着退 2**，
 * 而不是像原版那样**直接归零** → 箭头先前进、再倒退，观感"无规律前进"。
 * 本用例对该机制做三条断言（正/反向各一 + 完成节拍）。
 */
public final class TestFurnaceCookParity {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(16);
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // ── 场景 A：正常烧炼，验证"每刻 +1、恰好 200 刻产出 1 个" ──
        FarmHarness.section("#11-A 正常烧炼节拍（每刻 +1，200 刻产 1）");
        h.set(ox, oy, oz, "furnace", FarmHarness.props("facing", "north", "lit", "false"));
        ContainerStore.FurnaceData f = h.furnace(ox, oy, oz, "furnace");
        f.slots[0] = BlockManager.getItemIdByName("raw_iron"); f.slots[1] = 8;
        f.slots[2] = BlockManager.getItemIdByName("coal");      f.slots[3] = 1;

        h.tickOnce();
        int after1 = f.cookTime;
        h.expect("首刻 cookTime == 1（每刻 +1，不是 +k）", after1 == 1);
        h.expect("首刻已点火 lit==true", f.lit);
        h.expect("cookTotal == 200（普通熔炉口径）", f.cookTotal == 200);

        h.tick(198);   // 累计 199 刻
        h.expect("第 199 刻 cookTime == 199（进度单调）", f.cookTime == 199);
        h.expect("第 199 刻尚无产出", f.slots[4] == 0);

        h.tickOnce();  // 第 200 刻 → 完成
        h.expect("第 200 刻 cookTime 归零", f.cookTime == 0);
        h.expect("第 200 刻产出 iron_ingot 且数量 == 1",
            f.slots[4] == BlockManager.getItemIdByName("iron_ingot") && f.slots[5] == 1);
        h.expect("输入 raw_iron 从 8 减到 7", f.slots[1] == 7);
        h.expect("燃烧仍持续（coal 1600 刻，200 刻未耗尽）", f.burnTime > 0);

        // ── 场景 B：★ 核心回归 —— 点火中但输出格满（lit && !canAccept）──
        //    原版语义：cookingTimer **直接归零**（不是 -2 慢退）。
        FarmHarness.section("#11-B 输出满时进度必须归零（原版语义，非 -2 慢退）");
        h.set(ox + 3, oy, oz, "furnace", FarmHarness.props("facing", "north", "lit", "false"));
        ContainerStore.FurnaceData f2 = h.furnace(ox + 3, oy, oz, "furnace");
        f2.slots[0] = BlockManager.getItemIdByName("raw_iron"); f2.slots[1] = 4;
        f2.slots[2] = BlockManager.getItemIdByName("coal");      f2.slots[3] = 1;
        h.tick(100);
        int mid = f2.cookTime;
        h.expect("先烧 100 刻，进度 == 100（前置条件成立）", mid == 100 && f2.lit);
        h.expect("此时输出格仍空", f2.slots[4] == 0);

        // 现在把输出格堵满 iron_ingot×64 → canAccept 变 false（lit 保持 true）
        f2.slots[4] = BlockManager.getItemIdByName("iron_ingot");
        f2.slots[5] = 64;
        h.tickOnce();
        h.expect("★ 输出满 1 刻后 cookTime == 0（原版直接归零，旧实现是 98）",
            f2.cookTime == 0);

        // 再跑 20 刻确认真的一直是 0（旧实现会 0→(满) 不可能升；但若实现是 -2，
        // 从 100 起 20 刻只会退到 60 ≠ 0，所以上面一条已足够区分）
        h.tick(20);
        h.expect("★ 输出持续满 20 刻后 cookTime 仍 == 0", f2.cookTime == 0);
        h.expect("输出格未被覆写（铁锭仍是 64）", f2.slots[5] == 64);

        // ── 场景 C：反向 —— 未点火时的 -2 回退仍必须保留（原版 clamp(-2)）──
        FarmHarness.section("#11-C 未点火才允许 -2 回退（不能把这条也删掉）");
        h.set(ox + 6, oy, oz, "furnace", FarmHarness.props("facing", "north", "lit", "false"));
        ContainerStore.FurnaceData f3 = h.furnace(ox + 6, oy, oz, "furnace");
        f3.slots[0] = BlockManager.getItemIdByName("raw_iron"); f3.slots[1] = 4;
        f3.slots[2] = BlockManager.getItemIdByName("coal");      f3.slots[3] = 1;
        h.tick(50);
        h.expect("先烧 50 刻，进度 == 50", f3.cookTime == 50);
        // 抽掉燃料 → 下一 tick 之内 burnTime 归零、lit 变 false
        f3.slots[2] = 0; f3.slots[3] = 0;
        f3.burnTime = 1;   // 让本刻燃尽
        h.tickOnce();
        h.expect("燃料耗尽 lit==false", !f3.lit);
        int before = f3.cookTime;
        h.tickOnce();
        h.expect("★ 未点火时按 -2 回退（" + before + " → " + f3.cookTime + "）",
            f3.cookTime == Math.max(0, before - 2));

        // ── 场景 D：高炉/烟熏炉 cookTotal == 100 ──
        FarmHarness.section("#11-D 高炉/烟熏炉烧炼总时长 == 100");
        h.set(ox + 9, oy, oz, "blast_furnace", FarmHarness.props("facing", "north", "lit", "false"));
        ContainerStore.FurnaceData f4 = h.furnace(ox + 9, oy, oz, "blast_furnace");
        f4.slots[0] = BlockManager.getItemIdByName("raw_iron"); f4.slots[1] = 4;
        f4.slots[2] = BlockManager.getItemIdByName("coal");      f4.slots[3] = 1;
        h.tickOnce();
        h.expect("高炉 cookTotal == 100", f4.cookTotal == 100);
        h.tick(99);
        h.expect("高炉第 100 刻产出 iron_ingot",
            f4.slots[4] == BlockManager.getItemIdByName("iron_ingot") && f4.cookTime == 0);

        h.report("#11 熔炉烧炼节拍/进度箭头");
    }
}
