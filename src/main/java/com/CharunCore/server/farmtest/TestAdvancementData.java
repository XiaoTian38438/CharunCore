package com.CharunCore.server.farmtest;

import com.CharunCore.server.advancement.AdvancementDef;
import com.CharunCore.server.advancement.AdvancementManager;
import com.CharunCore.server.advancement.PlayerAdvancementState;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;

import java.util.List;
import java.util.Set;

/**
 * 二轮 #2：进度系统完全不是原版。
 *
 * <h2>原实现的三个硬伤</h2>
 * <ol>
 *   <li><b>只有 ~30 条手写子集</b>，而原版有 {@code json/minecraft/advancement/**} 共 **1584** 个
 *       （其中 1459 个是 {@code recipes/*} 的配方解锁进度，**没有 display**）；</li>
 *   <li><b>requirements 语义写反</b>：原版是<b>外层 AND、内层 OR</b>
 *       （{@code [["a","b"],["c"]]} = (a 或 b) 且 c），旧实现"授予第一个 criterion 即整体完成"
 *       —— 对 {@code kill_a_mob}（单组 OR）碰巧对，对 {@code adventuring_time}（每群系一组 AND）
 *       会在第一个群系就点亮；</li>
 *   <li><b>title/description 发纯 text</b>，而客户端只渲染 translate 组件（#10 已踩过一次）。</li>
 * </ol>
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 从 JSON 加载到 ≥1500 条（而不是手写的几十条）；</li>
 *   <li>★ 有 display / 无 display 的数量与源数据吻合（无 display 的不进 UI）；</li>
 *   <li>★ 关键进度的 parent / criteria / requirements 结构与 JSON 一致；</li>
 *   <li>★ requirements 求值：外层 AND、内层 OR（三条独立断言）；</li>
 *   <li>★ 物品标签展开正确（{@code #stone_tool_materials} 含 cobblestone）；</li>
 *   <li>★ 端到端：背包里放入工作台 → {@code story/root} 达成。</li>
 * </ol>
 *
 * <p>红测：把 {@code requirementsMet} 改回"非空即完成" ⇒ 断言 7/8 打挂；
 * 把 {@code loadRegistry} 改回 {@code buildRegistry()} ⇒ 断言 1~6 打挂。
 */
public final class TestAdvancementData {

    public static void run() {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#2 进度系统（JSON 数据驱动 + requirements 语义）");

        int n = AdvancementManager.registrySize();
        h.note("  已加载进度数 = " + n);
        h.expect("★ 从 JSON 加载到 ≥1500 条进度（旧实现只有几十条手写）", n >= 1500);

        // ── ② display 有无 ──────────────────────────────────────────────
        int withDisplay = 0;
        for (String id : AdvancementManager.advancementIds()) {
            AdvancementDef d = AdvancementManager.defOf(id);
            if (d != null && d.hasDisplay) withDisplay++;
        }
        h.note("  有 display 的进度 = " + withDisplay + " / " + n);
        h.expect("★ 有 display 的进度在 100~200 之间（源数据是 125 个）",
            withDisplay >= 100 && withDisplay <= 200);
        h.expect("★ recipes/* 的进度没有 display（不进 UI）",
            !AdvancementManager.defOf("minecraft:recipes/brewing/blaze_powder").hasDisplay);
        h.expect("★ story/root 有 display", AdvancementManager.defOf("minecraft:story/root").hasDisplay);

        // ── ②b【#176】UI 三件事：图标能不能画、父节点能不能连上、frame 合法 ──
        //   实机「成就界面只显示第一个图标 / 名称不绿 / 悬停无详情」最先要排除的是**数据**问题：
        //   图标 id 若是 0，客户端收到的是空物品栈 ⇒ 画面上没有图标；
        //   父节点若与 id 形式不一致，客户端建树时会把子节点丢掉 ⇒ 只剩根节点一个图标。
        int noIcon = 0, badFrame = 0, badParent = 0, rootCnt = 0, shownIcon = 0;
        java.util.Set<String> allIds = new java.util.HashSet<>(AdvancementManager.advancementIds());
        StringBuilder iconSample = new StringBuilder();
        for (String id : AdvancementManager.advancementIds()) {
            AdvancementDef d = AdvancementManager.defOf(id);
            if (d == null) continue;
            if (d.parentId == null) rootCnt++;
            if (!d.hasDisplay) continue;
            if (d.iconItemId <= 0) noIcon++;
            else shownIcon++;
            if (d.frame == null || d.frame.id < 0 || d.frame.id > 2) badFrame++;
            if (iconSample.length() < 200) {
                iconSample.append(id).append("=icon").append(d.iconItemId).append(' ');
            }
            if (d.parentId != null && (!d.parentId.contains(":") || !allIds.contains(d.parentId))) {
                badParent++;
            }
        }
        h.note("UI 侧：有图标 " + shownIcon + " / 空图标 " + noIcon + " / 根节点 " + rootCnt
            + " / frame 越界 " + badFrame + " / 父节点失联 " + badParent);
        h.note("图标样本：" + iconSample);
        h.expect("★★ 有 display 的进度**都有图标**（空图标实测 " + noIcon + " 个）", noIcon == 0);
        h.expect("★ frame 全在 0..2（越界 " + badFrame + "）", badFrame == 0);
        h.expect("★★ 所有 parent 都能在注册表里找到且带命名空间（失联 " + badParent + "）",
            badParent == 0);

        // ── ③ 结构 ────────────────────────────────────────────────────
        AdvancementDef root = AdvancementManager.defOf("minecraft:story/root");
        h.expect("★ story/root 是根节点（无 parent）", root.parentId == null);
        h.expect("★ story/root 的 title 是 translate key（不是纯文本）", root.titleTranslate);
        h.expect("★ story/root 的 background 已加载", root.background != null);
        AdvancementDef mineStone = AdvancementManager.defOf("minecraft:story/mine_stone");
        h.expect("★ story/mine_stone 的 parent 是 story/root",
            "minecraft:story/root".equals(mineStone.parentId));
        h.expect("★ story/mine_stone 有 1 个 criterion", mineStone.criteria.size() == 1);

        // ── ④ requirements 语义（外层 AND、内层 OR）────────────────────
        h.expect("★ 单组 OR：[[a,b]] 满足 a 即整体满足",
            PlayerAdvancementState.requirementsMet(List.of(List.of("a", "b")), Set.of("a")));
        h.expect("★ 多组 AND：[[a],[b]] 只满足 a **不**算完成",
            !PlayerAdvancementState.requirementsMet(List.of(List.of("a"), List.of("b")), Set.of("a")));
        h.expect("★ 多组 AND：[[a],[b]] 同时满足 a、b 才算完成",
            PlayerAdvancementState.requirementsMet(List.of(List.of("a"), List.of("b")),
                Set.of("a", "b")));

        // ── ⑤ 物品标签展开 ────────────────────────────────────────────
        h.expect("★ 物品标签 #stone_tool_materials 含 cobblestone",
            AdvancementManager.itemInTag("stone_tool_materials", "cobblestone"));
        h.expect("★ 物品标签 #stone_tool_materials **不**含 diamond",
            !AdvancementManager.itemInTag("stone_tool_materials", "diamond"));

        // ── ⑥ 端到端：背包有工作台 → story/root ────────────────────────
        NetworkHandler p = h.player();
        AdvancementManager.registerStateForTest(p);
        int ct = BlockManager.getItemIdByName("crafting_table");
        h.expect("★ 工作台物品 id 可解析（场景有效）", ct > 0);
        p.data.inventoryIds[36] = ct;
        p.data.inventoryCounts[36] = 1;
        AdvancementManager.tickInventory(p);
        h.expect("★ 背包里有工作台 → story/root 达成", AdvancementManager.isDoneForTest(p, "story/root"));
        h.expect("★ 达成后写入持久化集合",
            p.data.unlockedAdvancements != null
                && p.data.unlockedAdvancements.contains("minecraft:story/root"));
        h.expect("★ 未满足的进度不会被误点亮（story/mine_stone 需要 stone_tool_materials 的任意物品，"
                + "工作台不在其中）",
            !AdvancementManager.isDoneForTest(p, "story/mine_stone"));

        // ── ⑦【#179】击杀末影龙 → end/kill_dragon（判据是 entity[].predicate.type）──
        AdvancementManager.onMobKill(p, "ender_dragon");
        h.expect("★★ 击杀末影龙 → end/kill_dragon 达成（实测 "
                + AdvancementManager.isDoneForTest(p, "minecraft:end/kill_dragon") + "）",
            AdvancementManager.isDoneForTest(p, "minecraft:end/kill_dragon"));
        h.expect("★ 对照：杀末影龙**不会**点亮 end/elytra",
            !AdvancementManager.isDoneForTest(p, "minecraft:end/elytra"));

        // ── ⑦【#179】击杀末影龙 → end/kill_dragon（判据是 entity[].predicate.type）──
        AdvancementManager.onMobKill(p, "ender_dragon");
        h.expect("★★ 击杀末影龙 → end/kill_dragon 达成（实测 "
                + AdvancementManager.isDoneForTest(p, "minecraft:end/kill_dragon") + "）",
            AdvancementManager.isDoneForTest(p, "minecraft:end/kill_dragon"));
        h.expect("★ 对照：杀末影龙**不会**点亮 end/elytra",
            !AdvancementManager.isDoneForTest(p, "minecraft:end/elytra"));

        h.report("#2 进度系统");
    }

    private TestAdvancementData() {}
}
