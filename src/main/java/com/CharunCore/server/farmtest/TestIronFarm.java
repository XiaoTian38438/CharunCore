package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

/**
 * 刷铁塔(原版 3 村民 + 僵尸恐慌 + 床)端到端测试。
 *
 * <p>布局按生电刷铁塔的标准做法: 每只村民关在 1×2 的密封单元格里, 紧邻自己的床。
 * <p>对照原版链路: 村民夜里睡过觉(LAST_SLEPT) → 看到僵尸进入恐慌 →
 * 每 100 刻 spawnGolemIfNeeded(需要 3 只同样想召唤的村民) → ±8 格内落脚点生成铁傀儡 →
 * 处死后掉落 3~5 个铁锭。
 */
public final class TestIronFarm {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(22);
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // ── 3 个 1x2 密封单元格: 村民格 + 床格 ──
        // 间距 4 格: 原版 spawnGolemIfNeeded 只在 10 格膨胀盒内统计"想召唤"的村民,
        // 间距 5 时村民游荡出去就会被排除(只有 2 只达标) -> 产铁量随机腰斩。
        int[] cellX = {ox - 4, ox, ox + 4};
        for (int cx : cellX) {
            // 地板(arena 已有) + 2 格高围墙
            for (int d = -1; d <= 2; d++) {
                h.rawSet(cx - 1, oy, oz + d, "stone"); h.rawSet(cx - 1, oy + 1, oz + d, "stone");
                h.rawSet(cx + 1, oy, oz + d, "stone"); h.rawSet(cx + 1, oy + 1, oz + d, "stone");
            }
            for (int dx = -1; dx <= 1; dx++) {
                h.rawSet(cx + dx, oy, oz - 1, "stone"); h.rawSet(cx + dx, oy + 1, oz - 1, "stone");
                h.rawSet(cx + dx, oy, oz + 2, "stone"); h.rawSet(cx + dx, oy + 1, oz + 2, "stone");
            }
            h.set(cx, oy, oz + 1, "white_bed", FarmHarness.props("part", "head", "facing", "north"));
            h.spawnMob("villager", cx, oy, oz);
        }
        h.ensureLightAround(22);
        h.expect("3 只村民已生成", h.countMobs("villager") == 3);

        // ── 僵尸: 实心石箱(5x5x3)中间掏一格关起来 ──
        // 要点:
        //  · 必须是实心的 —— 否则铁傀儡会在笼子里生成, 立刻把僵尸打死, 恐慌中断(产铁量腰斩)。
        //  · 放在村民正南 7 格, 三个单元格都在 12 格恐慌半径内, 且不覆盖村民单元格的墙与床。
        //  · 全封闭 -> 僵尸没有天光, 白天不烧, 恐慌能持续整场。
        int zx = ox, zz = oz - 7;
        h.rawFill(zx - 2, oy, zz - 2, zx + 2, oy + 2, zz + 2, "stone");
        h.rawFill(zx, oy, zz, zx, oy + 1, zz, "air");
        MobEntity zombie = h.spawnMob("zombie", zx, oy, zz);
        h.expect("僵尸已生成", h.countMobs("zombie") == 1);

        Main.dayTime = 13000;   // 夜晚: 村民必须先睡一觉才有 LAST_SLEPT

        FarmHarness.section("刷铁塔: 睡眠 / 恐慌");
        h.tick(400);
        int slept = 0, panicking = 0;
        for (MobEntity v : h.mobs("villager")) {
            if (v.lastSleptTick >= 0) slept++;
            if (v.panicUntil > Main.worldAge) panicking++;
        }
        h.expect("村民夜里睡过觉(LAST_SLEPT 已置位, 实测 " + slept + "/3)", slept == 3);
        h.expect("村民看到僵尸进入恐慌(实测 " + panicking + "/3)", panicking == 3);

        com.CharunCore.server.world.VillageSystem.DBG = true;
        com.CharunCore.server.world.VillageSystem.DBG_TRIGGER = 0;
        com.CharunCore.server.world.VillageSystem.DBG_NOWANT = 0;
        com.CharunCore.server.world.VillageSystem.DBG_FEW = 0;
        com.CharunCore.server.world.VillageSystem.DBG_NOSPOT = 0;
        com.CharunCore.server.world.VillageSystem.DBG_SPAWNED = 0;

        FarmHarness.section("刷铁塔: 铁傀儡生成 + 处死产铁");
        int golems = 0;
        for (int i = 0; i < 12000; i++) {
            h.tickOnce();
            if (i % 20 == 0) {
                for (MobEntity g : h.mobs("iron_golem")) { golems++; h.kill(g); }
            }
        }
        h.tick(200);
        int iron = h.countItems("iron_ingot");
        h.note("12000 刻内生成铁傀儡 " + golems + " 只, 场上铁锭 " + iron + " 个");
        h.note("触发=" + com.CharunCore.server.world.VillageSystem.DBG_TRIGGER
                + " 不想召唤=" + com.CharunCore.server.world.VillageSystem.DBG_NOWANT
                + " 村民不够=" + com.CharunCore.server.world.VillageSystem.DBG_FEW
                + " 找不到落点=" + com.CharunCore.server.world.VillageSystem.DBG_NOSPOT
                + " 成功=" + com.CharunCore.server.world.VillageSystem.DBG_SPAWNED);
        h.expect("刷铁塔产出铁傀儡 (实测 " + golems + " 只)", golems >= 8);

        FarmHarness.section("刷铁塔: 铁傀儡掉落");
        h.clearEntities();
        MobEntity g = h.spawnMob("iron_golem", ox + 10, oy, oz + 10);
        h.kill(g);
        h.tick(120);
        int dropIron = h.countItems("iron_ingot");
        h.expect("铁傀儡掉落 3~5 个铁锭 (实测 " + dropIron + " 个)", dropIron >= 3 && dropIron <= 5);

        com.CharunCore.server.world.VillageSystem.DBG = false;
        h.report("刷铁塔 IronFarm");
    }
}
