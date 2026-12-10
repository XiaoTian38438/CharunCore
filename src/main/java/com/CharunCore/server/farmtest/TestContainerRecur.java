package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;

/**
 * #91 回归：**`ContainerStore` 延迟加载的无限递归**。
 *
 * <p>★★★ 调用链：`WorldManager.getChunk` → `convertNbtToChunk` → `ContainerStore.furnace`
 * → `loadFurnaceFromBE` → `WorldManager.getChunk` → …
 *
 * <p>根因：`loaded` 标记在**加载之后**才置位，重入时仍为 `false` ⇒ 无限递归。
 * 任何"遍历一片区域"的度量都会 `StackOverflowError`
 * （实测在村庄锚点窗口数方块时崩，`trailruins` 用例因此改过判据）。
 *
 * <p>修法：所有 5 个延迟加载点（campfire / dispenser / chest / furnace / brewing）
 * 一律**先置 `loaded` 再加载**。
 */
public final class TestContainerRecur {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#91 ContainerStore 递归");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        NetworkHandler p = h.player();
        long seed = WorldManager.getSeed();

        // ── A 遍历村庄锚点周围 3×3 区块不栈溢出（这是之前必崩的场景）──
        int[] va = p.locateStructure("village", 0, 0, seed);
        boolean noOverflow = false;
        String err = "";
        if (va != null) {
            try {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        WorldManager.getChunk(DimensionType.OVERWORLD, va[0] + dx, va[1] + dz);
                    }
                }
                noOverflow = true;
            } catch (StackOverflowError e) {
                err = "StackOverflowError";
            } catch (Throwable t) {
                err = t.getClass().getSimpleName();
            }
        }
        h.expect("★A 遍历村庄锚点 3×3 区块不栈溢出（锚点 "
                + (va == null ? "无" : va[0] + "," + va[1]) + "，结果 "
                + (noOverflow ? "正常" : err) + "）", va != null && noOverflow);

        // ── B 直接对一批坐标调 furnace()/chest() 不崩 ──
        boolean apiOk = true;
        try {
            for (int i = 0; i < 32; i++) {
                ContainerStore.Pos pos = new ContainerStore.Pos(DimensionType.OVERWORLD,
                        (va == null ? 0 : va[0] * 16) + i * 3, 64, (va == null ? 0 : va[1] * 16) + i * 3);
                ContainerStore.furnace(pos, "furnace");
                ContainerStore.chest(pos);
            }
        } catch (Throwable t) {
            apiOk = false;
        }
        h.expect("★B 连续 32 次 furnace()/chest() 不抛异常 " + apiOk, apiOk);

        // ── C 重入后 loaded 已置位（再次调用不重复加载）──
        ContainerStore.Pos p0 = new ContainerStore.Pos(DimensionType.OVERWORLD,
                (va == null ? 0 : va[0] * 16), 64, (va == null ? 0 : va[1] * 16));
        ContainerStore.FurnaceData f1 = ContainerStore.furnace(p0, "furnace");
        ContainerStore.FurnaceData f2 = ContainerStore.furnace(p0, "furnace");
        h.expect("★C 同一坐标两次 furnace() 返回同一实例 " + (f1 == f2), f1 == f2);

        h.report("#91 ContainerStore 递归");
    }

    private TestContainerRecur() { }
}
