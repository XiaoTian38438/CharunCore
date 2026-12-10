package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;

import java.lang.reflect.Method;
import java.util.List;

/**
 * #66 回归：**方块破坏必须走原版战利品表**（而不是"名字映射 + 十几个 switch 特例"）。
 *
 * <p>被测入口是 {@code NetworkHandler.blockLootDrops(name, state, heldSlotId, silk, fortune)} ——
 * 破坏方块时的唯一掉落来源。本用例用反射直接调它，覆盖**接线**（上下文怎么从 state/工具构造），
 * 与 {@code loottable} 用例（表本身的语法）互补。
 *
 * <p>★★★ 旧实现的判别点：
 * <ul>
 *   <li>没有"条件"概念 ⇒ 玻璃/冰/海晶灯这类**只有精准采集才掉**的方块，徒手也能掉；</li>
 *   <li>树叶走 `rollLeavesDrop` 特例 ⇒ 剪刀掉落与概率树苗只能逐条硬编码；</li>
 *   <li>时运是"统一加 `fortuneBonus()` 再按 `fortuneCap` 截断" ⇒ 作物（二项）与矿石（乘算）
 *       用同一套加成。</li>
 * </ul>
 */
public final class TestBlockDrops {

    private TestBlockDrops() {}

    public static void run() {
        BlockManager.init();
        BlockStateHelper.init();
        FarmHarness.section("#66 方块破坏掉落走原版战利品表");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        int stoneState = BlockStateHelper.getDefault("stone");
        int glassState = BlockStateHelper.getDefault("glass");
        int coalState = BlockStateHelper.getDefault("coal_ore");
        int leavesState = BlockStateHelper.getDefault("acacia_leaves");
        int wheatState = BlockStateHelper.withProp(BlockStateHelper.getDefault("wheat"), "age", "7");
        int wheatYoung = BlockStateHelper.withProp(BlockStateHelper.getDefault("wheat"), "age", "0");

        int cobble = BlockManager.getItemIdByName("cobblestone");
        int stoneId = BlockManager.getItemIdByName("stone");
        int glassId = BlockManager.getItemIdByName("glass");
        int coalId = BlockManager.getItemIdByName("coal");
        int leavesId = BlockManager.getItemIdByName("acacia_leaves");
        int shearsId = BlockManager.getItemIdByName("shears");
        int pickaxeId = BlockManager.getItemIdByName("diamond_pickaxe");
        int wheatId = BlockManager.getItemIdByName("wheat");
        int seedsId = BlockManager.getItemIdByName("wheat_seeds");

        // ── A 徒手 / 精准采集 ──
        h.expect("★A stone 徒手 → 圆石 ×1（实际 " + show(drops("stone", stoneState, 0, 0, 0)) + "）",
                has(drops("stone", stoneState, 0, 0, 0), cobble, 1));
        h.expect("★A2 stone 精准采集 → 石头本身 ×1（实际 " + show(drops("stone", stoneState, pickaxeId, 1, 0)) + "）",
                has(drops("stone", stoneState, pickaxeId, 1, 0), stoneId, 1));
        h.expect("★A3 glass 徒手 → **空**（只有精准采集才掉；旧实现会掉玻璃）实际 "
                        + show(drops("glass", glassState, 0, 0, 0)),
                drops("glass", glassState, 0, 0, 0).isEmpty());
        h.expect("★A4 glass 精准采集 → 玻璃 ×1（实际 " + show(drops("glass", glassState, pickaxeId, 1, 0)) + "）",
                has(drops("glass", glassState, pickaxeId, 1, 0), glassId, 1));

        // ── B 矿石 ──
        h.expect("★B coal_ore 徒手 → 煤 ×1（实际 " + show(drops("coal_ore", coalState, pickaxeId, 0, 0)) + "）",
                has(drops("coal_ore", coalState, pickaxeId, 0, 0), coalId, 1));
        h.expect("★B2 coal_ore 精准采集 → 煤矿石本身（实际 "
                        + show(drops("coal_ore", coalState, pickaxeId, 1, 0)) + "）",
                has(drops("coal_ore", coalState, pickaxeId, 1, 0),
                        BlockManager.getItemIdByName("coal_ore"), 1));

        // ── C 树叶：剪刀掉本体，徒手只掉概率产物 ──
        h.expect("★C acacia_leaves + 剪刀 → 树叶本身 ×1（实际 "
                        + show(drops("acacia_leaves", leavesState, shearsId, 0, 0)) + "）",
                has(drops("acacia_leaves", leavesState, shearsId, 0, 0), leavesId, 1));
        boolean noSelf = true;
        for (int i = 0; i < 30; i++) {
            for (int[] p : drops("acacia_leaves", leavesState, 0, 0, 0)) {
                if (p[0] == leavesId) noSelf = false;
            }
        }
        h.expect("★C2 acacia_leaves 徒手 30 次**从不**掉树叶本身（旧实现走 rollLeavesDrop 特例）", noSelf);

        // ── D 作物：成熟度决定产物（block_state_property age）──
        h.expect("★D wheat age=7 → 小麦 ×1 + 种子（实际 " + show(drops("wheat", wheatState, 0, 0, 0)) + "）",
                has(drops("wheat", wheatState, 0, 0, 0), wheatId, 1));
        boolean youngHasSeeds = false, youngHasWheat = false;
        for (int i = 0; i < 20; i++) {
            for (int[] p : drops("wheat", wheatYoung, 0, 0, 0)) {
                if (p[0] == seedsId) youngHasSeeds = true;
                if (p[0] == wheatId) youngHasWheat = true;
            }
        }
        h.expect("★D2 wheat age=0 → 只有种子、**没有**小麦（实际 种子=" + youngHasSeeds + " 小麦=" + youngHasWheat + "）",
                youngHasSeeds && !youngHasWheat);

        h.report("#66 方块掉落");
        FarmHarness.teardownAll();
    }

    private static List<int[]> drops(String name, int state, int held, int silk, int fortune) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("blockLootDrops",
                    String.class, int.class, int.class, int.class, int.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<int[]> r = (List<int[]>) m.invoke(null, name, state, held, silk, fortune);
            return r;
        } catch (Exception e) {
            throw new RuntimeException("反射调用 blockLootDrops 失败", e);
        }
    }

    private static boolean has(List<int[]> drops, int itemId, int count) {
        for (int[] p : drops) if (p[0] == itemId && p[1] == count) return true;
        return false;
    }

    private static String signature(List<int[]> drops) {
        StringBuilder sb = new StringBuilder();
        for (int[] p : drops) sb.append(p[0]).append('x').append(p[1]).append(';');
        return sb.toString();
    }

    private static String show(List<int[]> drops) {
        if (drops.isEmpty()) return "空";
        StringBuilder sb = new StringBuilder();
        for (int[] p : drops) sb.append(BlockManager.itemIdToName(p[0])).append('×').append(p[1]).append(' ');
        return sb.toString().trim();
    }
}
