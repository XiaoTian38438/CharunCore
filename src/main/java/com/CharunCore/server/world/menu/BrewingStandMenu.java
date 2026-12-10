package com.CharunCore.server.world.menu;

import com.CharunCore.server.world.ContainerStore;

/**
 * 酿造台逻辑 (#12)。烧炼推进在 {@code ContainerStore.tickBrewing}。
 *
 * <p><b>⚠️ 本类目前是死代码（全仓零调用，仅保留作参考）。</b>
 * 实际进度下发在 {@code NetworkHandler:9700}：
 * {@code sendContainerProperty(windowId, 0, b.brewTime)}。
 *
 * <p>另注：原版 {@code BrewingStandBlockEntity} 只声明两个 data 槽
 * （{@code DATA_BREW_TIME=0}、{@code DATA_FUEL_USES=1}，已由反编译确认），
 * 故本类的 {@code DATA_FUEL_TIME=2} 属非原版多余属性。
 *
 * <p>客户端 data 槽（原版语义）：0=brewTime(进度)、1=fuel 剩余次数。
 */
public final class BrewingStandMenu {

    public static final int DATA_BREW_TIME = 0;
    public static final int DATA_FUEL = 1;
    /** ⚠️ 非原版：原版只有 data 0/1 两个槽，此属性客户端不识别。 */
    public static final int DATA_FUEL_TIME = 2;

    private BrewingStandMenu() {}

    public static void syncData(MenuHost host, int windowId, ContainerStore.BrewingData b) {
        if (b == null) return;
        host.sendProperty(windowId, DATA_BREW_TIME, b.brewTime);
        host.sendProperty(windowId, DATA_FUEL, ContainerStore.brewingFuelUses(b));
        // ★ 原版只有 0/1 两个槽（`checkContainerDataCount(containerData, 2)`），
        //   多发槽 2 是无效写，已移除。
    }
}
