package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

/**
 * #5 续：怪物生成时的**默认手持物**。
 *
 * <p>实机反馈"骷髅不持弓"。根因：生产代码里**从未调用过 `MobEntity.setEquipment`**
 * （只有 farmtest 在用），所以所有怪物生成时都是空手 —— 骷髅/流浪者没有弓、
 * 掠夺者没有弩、卫道士没有斧，远程怪全部退化成近战杂兵。
 *
 * <p>原版各 Monster 构造器里是**硬编码** `setItemSlot(EquipmentSlot.MAINHAND, ...)`：
 * {@code Skeleton} → bow、{@code Stray} → bow、{@code WitherSkeleton} → stone_sword、
 * {@code Pillager} → crossbow、{@code Vindicator} → iron_axe。
 *
 * <p>红测：删掉 `initDefaultEquipment()` 调用 → 5 条主手断言全部打挂。
 */
public final class TestMobEquipment {

    public static void run() {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#5 怪物默认手持物（骷髅持弓）");

        check(h, "skeleton", "bow");
        check(h, "stray", "bow");
        check(h, "wither_skeleton", "stone_sword");
        check(h, "pillager", "crossbow");
        check(h, "vindicator", "iron_axe");

        // 反向对照：僵尸原版是空手（有概率捡起武器，不是天生带剑）
        MobEntity z = h.spawnMob("zombie", h.ox + 6, h.oy, h.oz + 6);
        h.expect("★ 反向对照：僵尸默认空手（原版不给剑）",
            z == null || z.equipment[MobEntity.SLOT_MAINHAND] == 0);

        h.report("#5 怪物手持物");
    }

    private static void check(FarmHarness h, String type, String item) {
        MobEntity m = h.spawnMob(type, h.ox + 3, h.oy, h.oz + 3);
        int want = BlockManager.getItemIdByName(item);
        int got = m == null ? -1 : m.equipment[MobEntity.SLOT_MAINHAND];
        h.expect("★ " + type + " 主手是 " + item + "（实测 id=" + got + "）", got == want);
    }

    private TestMobEquipment() {}
}
