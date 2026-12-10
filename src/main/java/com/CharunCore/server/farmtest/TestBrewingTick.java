package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;

/**
 * #8 酿造台**流水线**回归（配方本身由 `#72 brewing` 覆盖）。
 *
 * <p>用户报的四件事逐一对应：
 * ① "没有酿造的动效 / UI 没有进度效果" ⇒ 客户端 data 槽没发或值错；
 * ② "烈焰粉也没变成能量" ⇒ 燃料没扣；
 * ③ "放进去的东西也没有消失" ⇒ 材料没扣；
 * ④ "无法酿造" ⇒ 400 tick 后药水没转化。
 *
 * <p>原版语义（`javap -p -c elf` = `BrewingStandBlockEntity`）：
 * <ul>
 *   <li>槽位 0/1/2 = 瓶子、**3 = 材料**、**4 = 燃料**；</li>
 *   <li>`v` = 燃料**次数**（加一次置 **20**），`s` = `brewTime`（**400** 倒数）；</li>
 *   <li>`BrewingStandMenu` 只有 **2** 个 data 槽（`checkContainerDataCount(containerData, 2)`）：
 *       0 = brewTime、1 = 燃料次数（0..20）。</li>
 * </ul>
 */
public final class TestBrewingTick {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#8 酿造台：燃料 / 400 tick 进度 / 转化 / 材料消耗");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);

        int potion = BlockManager.getItemIdByName("potion");
        int wart = BlockManager.getItemIdByName("nether_wart");
        int blaze = BlockManager.getItemIdByName("blaze_powder");
        h.expect("基础物品 id 可解析（potion=" + potion + " nether_wart=" + wart
            + " blaze_powder=" + blaze + "）", potion > 0 && wart > 0 && blaze > 0);
        if (potion <= 0 || wart <= 0 || blaze <= 0) { h.report("#8 brewingtick"); return; }

        int x = h.ox + 8, y = h.oy + 1, z = h.oz + 8;
        h.set(x, y, z, "brewing_stand");
        ContainerStore.Pos pos = new ContainerStore.Pos(DimensionType.OVERWORLD, x, y, z);
        ContainerStore.BrewingData b = ContainerStore.brewing(pos);
        h.expect("酿造台数据已登记", b != null);
        if (b == null) { h.report("#8 brewingtick"); return; }

        // ── 布置：0 号瓶 = 水瓶（potion + 无效果）、材料 = 地狱疣、燃料 = 烈焰粉 ×3 ──
        b.slots[0] = potion; b.slots[1] = 1; b.potionType[0] = null;
        b.slots[6] = wart;   b.slots[7] = 1;
        b.slots[8] = blaze;  b.slots[9] = 3;

        h.expect("A0 初始 brewTime=0 / 燃料次数=0（实测 " + b.brewTime + " / "
                + ContainerStore.brewingFuelUses(b) + "）",
            b.brewTime == 0 && ContainerStore.brewingFuelUses(b) == 0);

        // ── A 第 1 tick：扣 1 个烈焰粉 + 燃料置 20 次 + 启动 400 tick ──
        ContainerStore.tick();
        h.expect("A1 ★ 烈焰粉 3 → 2（实测 " + b.slots[9] + "）", b.slots[9] == 2);
        // ★ 原版同一个 tick 里先 `v = 20` 再 `v--`（酿造启动扣 1 次）⇒ 启动后立刻是 **19**。
        //   （字节码 `elf.a`：offset 13-46 补燃料，offset 171-212 启动时 `v--`。）
        h.expect("A2 ★ 燃料次数 = 19（20 次补满 − 本次启动 1 次，实测 "
            + ContainerStore.brewingFuelUses(b) + "）", ContainerStore.brewingFuelUses(b) == 19);
        h.expect("A3 ★ 进度启动 brewTime=400（实测 " + b.brewTime + "）", b.brewTime == 400);

        // ── B 倒数 399 tick 后还剩 1，再 1 tick 才转化 ──
        for (int i = 0; i < 399; i++) ContainerStore.tick();
        h.expect("B1 399 tick 后 brewTime=1（实测 " + b.brewTime + "）", b.brewTime == 1);
        h.expect("B2 此时尚未转化（效果仍为 null，实测 " + b.potionType[0] + "）",
            b.potionType[0] == null);

        ContainerStore.tick();
        h.expect("B3 第 400 tick 后 brewTime 归零（实测 " + b.brewTime + "）", b.brewTime == 0);
        h.expect("B4 ★ 药水转化为粗制（awkward），实测 " + b.potionType[0],
            "awkward".equals(b.potionType[0]));
        h.expect("B5 ★ 材料被消耗（地狱疣 1 → " + b.slots[7] + "）",
            b.slots[7] == 0 && b.slots[6] == 0);
        h.expect("B6 瓶子仍在槽 0（id=" + b.slots[0] + "）", b.slots[0] > 0);
        h.expect("B7 一次燃料够 20 次：酿造 1 次后剩 19 次（实测 "
            + ContainerStore.brewingFuelUses(b) + "）", ContainerStore.brewingFuelUses(b) == 19);

        // ── C 客户端 data 槽：只有 2 个 ──
        int[] props = ContainerStore.brewingProperties(b);
        h.expect("C1 ★ data 槽个数 = 2（原版 `checkContainerDataCount(containerData, 2)`，实测 "
            + props.length + "）", props.length == 2);
        h.expect("C2 槽0 = brewTime（实测 " + props[0] + "）", props[0] == b.brewTime);
        h.expect("C3 槽1 = 燃料次数 0..20（实测 " + props[1] + "）",
            props[1] >= 0 && props[1] <= 20);

        // 燃料次数按 400 tick 一格往下掉（不是连续衰减）
        b.fuelTime = 8000;
        h.expect("C4 fuelTime=8000 ⇒ 20 次", ContainerStore.brewingFuelUses(b) == 20);
        b.fuelTime = 7600;
        h.expect("C5 fuelTime=7600 ⇒ 19 次（刚好掉一格）", ContainerStore.brewingFuelUses(b) == 19);
        b.fuelTime = 400;
        h.expect("C6 fuelTime=400 ⇒ 1 次", ContainerStore.brewingFuelUses(b) == 1);
        b.fuelTime = 399;
        h.expect("C7 fuelTime=399（不足一次）⇒ 0 次（实测 "
            + ContainerStore.brewingFuelUses(b) + "）", ContainerStore.brewingFuelUses(b) == 0);
        b.fuelTime = 0;
        h.expect("C8 fuelTime=0 ⇒ 0 次", ContainerStore.brewingFuelUses(b) == 0);

        // ── C9 有燃料但没东西可酿 ⇒ 补满 20 次且**不扣**（原版补燃料不看能否可酿，
        //   但启动才扣，所以此时应停在 20）──
        ContainerStore.BrewingData fresh = new ContainerStore.BrewingData();
        fresh.slots[8] = blaze; fresh.slots[9] = 1;
        ContainerStore.tickBrewingForTest(pos, fresh);
        h.expect("C9 没东西可酿时补满 20 次且不扣（实测 "
            + ContainerStore.brewingFuelUses(fresh) + "）",
            ContainerStore.brewingFuelUses(fresh) == 20 && fresh.brewTime == 0);

        // ── D 没材料时不启动（防"空烧燃料"）──
        b.slots[6] = 0; b.slots[7] = 0;
        b.potionType[0] = null;
        b.brewTime = 0;
        for (int i = 0; i < 5; i++) ContainerStore.tick();
        h.expect("D1 没材料时 brewTime 不启动（实测 " + b.brewTime + "）", b.brewTime == 0);

        // ── E 没燃料时不启动（防"凭空酿造"）──
        b.slots[6] = wart; b.slots[7] = 1;
        b.fuelTime = 0; b.slots[8] = 0; b.slots[9] = 0;
        b.potionType[0] = null;
        b.brewTime = 0;
        for (int i = 0; i < 5; i++) ContainerStore.tick();
        h.expect("E1 没燃料时 brewTime 不启动（实测 " + b.brewTime + "）", b.brewTime == 0);
        h.expect("E2 燃料次数 = 0（实测 " + ContainerStore.brewingFuelUses(b) + "）",
            ContainerStore.brewingFuelUses(b) == 0);

        // ── F ★ 区块加载即登记（旧实现只在打开 UI 时登记 ⇒ 关掉界面酿造就停了）──
        b.slots[6] = wart; b.slots[7] = 2;
        b.slots[8] = blaze; b.slots[9] = 1;      // 前面 E 段把燃料清空了，这里补回来
        b.fuelTime = 8000;
        b.brewTime = 0;
        b.potionType[0] = null;
        ContainerStore.persistBrewingAndGet(pos, b);     // 写进 block entity
        ContainerStore.removeBrewing(pos);               // 模拟"关掉界面/重启"
        h.expect("F1 移除后登记表里没有它（peek=" + ContainerStore.peekBrewing(pos) + "）",
            ContainerStore.peekBrewing(pos) == null);
        ContainerStore.onChunkLoaded(DimensionType.OVERWORLD, x >> 4, z >> 4);
        ContainerStore.BrewingData reloaded = ContainerStore.peekBrewing(pos);
        h.expect("F2 ★ 区块加载后自动登记（peek=" + (reloaded != null) + "）", reloaded != null);
        if (reloaded != null) {
            h.expect("F3 重载后材料还在（槽3 count=" + reloaded.slots[7] + "）", reloaded.slots[7] == 2);
            h.expect("F3b ★ 重载后燃料/进度也读回（fuelTime=" + reloaded.fuelTime
                + " 次数=" + ContainerStore.brewingFuelUses(reloaded) + "）",
                ContainerStore.brewingFuelUses(reloaded) == 20);
            // 关着界面也要能继续酿
            for (int i = 0; i < 401; i++) ContainerStore.tick();
            h.expect("F4 ★ 不打开 UI 也能酿造完成（效果=" + reloaded.potionType[0] + "）",
                "awkward".equals(reloaded.potionType[0]));
        }

        h.report("#8 brewingtick");
    }

    private TestBrewingTick() { }
}
