package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;

/**
 * Bug4: 带 NBT 数据的物品放进容器后重启丢失。
 *
 * <p>清单原文：<i>"带nbt数据的物品无法在物品栏保存（附魔书/药水等物品）"</i>。
 * 报告核查后剩余缺口：容器持久化只落盘 damage/enchantments/potion/custom_name，
 * **lore / unbreakable / enchantment_glint_override 三类组件重启即丢**。
 *
 * <p>根因是两处"少传参数"：
 * <ol>
 *   <li>写入侧：箱子/发射器/末影箱持久化调用的是 5 参 {@code buildItemComponents}
 *       重载 → 只覆盖前 4 个组件；</li>
 *   <li>读取侧：{@code loadPairedFromBE} 拿到 {@code ItemComps} 后只回填 4 个字段，
 *       {@code lore/unbreakable/glint} 解析出来了却没用。</li>
 * </ol>
 * 另有酿造台分支在 {@code flushAll} 里新建 SlotMeta 时漏拷这三个字段。
 *
 * <p>本用例做**完整往返**：写入 → 刷盘 → 清内存 → 从方块实体重载 → 逐项校验。
 */
public final class TestContainerComponents {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("容器组件: lore/不可破坏/发光 往返(Bug4)");

        h.buildArena(16, 8, "stone");
        int ox = h.ox, oy = h.oy, oz = h.oz;

        h.set(ox, oy, oz, "chest");
        ContainerStore.ChestData d = h.chest(ox, oy, oz);
        int sword = BlockManager.getItemIdByName("iron_sword");
        h.expect("铁剑 id 有效", sword > 0);

        // 写入带三类扩展组件的物品
        d.setChestSlot(0, sword, 1, 7, null, null, "我的剑", "第一行\n第二行", true, 1);
        h.expect("写入后 meta.lore 就位", "第一行\n第二行".equals(d.meta.slotLore[0]));
        h.expect("写入后 meta.unbreakable 就位", d.meta.slotUnbreakable[0]);
        h.expect("写入后 meta.glint 就位", d.meta.slotGlint[0] == 1);

        // 刷盘 -> 清内存 -> 从方块实体重载
        ContainerStore.flushDirtyContainers();
        ContainerStore.clearAll();
        ContainerStore.ChestData r = h.chest(ox, oy, oz);

        h.expect("重载后槽 0 仍是铁剑", r.slots[0] == sword);
        h.expect("重载后数量为 1", r.slots[1] == 1);
        h.expect("重载后 damage 保留(7)", r.meta.slotDamage[0] == 7);
        h.expect("重载后自定义名保留", "我的剑".equals(r.meta.slotCustomName[0]));
        h.expect("★重载后 lore 保留(多行)", "第一行\n第二行".equals(r.meta.slotLore[0]));
        h.expect("★重载后 unbreakable 保留", r.meta.slotUnbreakable[0]);
        h.expect("★重载后 glint 保留", r.meta.slotGlint[0] == 1);

        // 空槽不得被凭空写入组件
        h.expect("空槽 lore 仍为空", r.meta.slotLore[1] == null);
        h.expect("空槽 unbreakable 仍为 false", !r.meta.slotUnbreakable[1]);
        h.expect("空槽 glint 仍为 0", r.meta.slotGlint[1] == 0);

        // 边界：glint 约定为 0=无(默认) / -1=强制关 / 1=强制开，三种都要原样往返
        r.setChestSlot(2, sword, 1, 0, null, null, null, null, false, -1);
        ContainerStore.flushDirtyContainers();
        ContainerStore.clearAll();
        ContainerStore.ChestData r2 = h.chest(ox, oy, oz);
        h.expect("glint=-1(强制关)原样往返", r2.meta.slotGlint[2] == -1);
        h.expect("lore=null 原样往返", r2.meta.slotLore[2] == null);

        h.report("容器组件 ContainerComponents");
        h.removePlayers();
    }
}