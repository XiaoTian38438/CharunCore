package com.CharunCore.server.world.menu;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.ContainerStore;

/**
 * 切石机逻辑 (#18)。原版 StonecutterMenu：输入改变时列出所有可行配方(group)，选中某项改输出。
 * 客户端 data 槽 0 = selectedRecipeIndex。配方组由客户端按 registry 自行列出，服务端只需响应选中。
 */
public final class StonecutterMenu {

    public static final int DATA_SELECTED = 0; // container_data index 0

    private StonecutterMenu() {}

    /** 输入变化或打开时调用：根据输入重算候选，并据 selectedIndex 设定结果槽。 */
    public static void recompute(MenuHost host, int windowId, ContainerStore.StonecutterData sd) {
        if (sd == null) return;
        int inId = sd.slots[0];
        java.util.List<int[]> cands = inId > 0
                ? MenuUtil.stonecutterRecipes(BlockManager.itemIdToName(inId)) : java.util.List.of();
        sd.slots[2] = 0; sd.slots[3] = 0;
        if (cands.isEmpty()) {
            sd.selectedIndex = -1;
        } else if (sd.selectedIndex < 0 || sd.selectedIndex >= cands.size()) {
            sd.selectedIndex = -1; // 由客户端默认选中首项
        } else {
            int[] r = cands.get(sd.selectedIndex);
            sd.slots[2] = r[0];
            sd.slots[3] = r[1];   // ★【#64】原版产出数量（2/4/8），旧实现恒 1
        }
        sd.version++;
        host.sendContent(windowId, sd.slots, 2);
        host.sendProperty(windowId, DATA_SELECTED, sd.selectedIndex);
    }

    /** 玩家点击左侧第 index 个配方。 */
    public static void selectRecipe(MenuHost host, int windowId, ContainerStore.StonecutterData sd, int index) {
        if (sd == null) return;
        int inId = sd.slots[0];
        java.util.List<int[]> cands = inId > 0
                ? MenuUtil.stonecutterRecipes(BlockManager.itemIdToName(inId)) : java.util.List.of();
        if (index < 0 || index >= cands.size()) return;
        sd.selectedIndex = index;
        int[] r = cands.get(index);
        sd.slots[2] = r[0];
        sd.slots[3] = r[1];   // ★【#64】原版产出数量
        sd.version++;
        host.sendContent(windowId, sd.slots, 2);
        host.sendProperty(windowId, DATA_SELECTED, index);
    }

    /** 返回当前输入所有可行产物 id（group）。 */
    /** 返回当前输入所有可行产物 id（仅 id，供旧调用方使用）。 */
    public static int[] getGroup(ContainerStore.StonecutterData sd) {
        if (sd == null || sd.slots[0] <= 0) return new int[0];
        java.util.List<int[]> r = MenuUtil.stonecutterRecipes(BlockManager.itemIdToName(sd.slots[0]));
        int[] ids = new int[r.size()];
        for (int i = 0; i < r.size(); i++) ids[i] = r.get(i)[0];
        return ids;
    }
}
