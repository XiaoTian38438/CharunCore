package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.RandomTickEngine;
import com.CharunCore.server.world.entity.MobEntity;

/**
 * 刷金塔 / 下界系列测试。
 *
 * <p>验证: 地狱门刷僵尸猪灵(仅下界、按难度概率、需玩家在 128 格内) → 处死掉腐肉/金锭 →
 * 猪灵群体仇恨 → 以物易物(金锭换战利品)。
 */
public final class TestGoldFarm {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.THE_NETHER, 0, 120, 0);
        h.buildArena(24);
        int ox = h.ox, oy = h.oy, oz = h.oz;
        Main.difficulty = 2;

        // ── 地狱门: 黑曜石底座 + 4x5 传送门方块 ──
        FarmHarness.section("刷金塔: 地狱门刷僵尸猪灵");
        int px = ox, pz = oz;
        h.rawFill(px - 1, oy - 2, pz - 1, px + 2, oy - 2, pz + 1, "netherrack");
        h.rawFill(px - 1, oy - 1, pz - 1, px + 2, oy - 1, pz + 1, "obsidian");
        for (int x = px; x <= px + 1; x++)
            for (int y = oy; y <= oy + 4; y++)
                h.set(x, y, pz, "nether_portal", FarmHarness.props("axis", "x"));
        h.expect("传送门方块已放置", "nether_portal".equals(h.name(px, oy + 2, pz)));

        int before = h.countMobs("zombified_piglin");
        // 直接驱动随机刻入口(原版每刻 1/2000 概率, 等价 tick 20000 次)
        for (int i = 0; i < 20000; i++) {
            RandomTickEngine.tickNetherPortal(h.dim, px, oy + 2, pz);
            RandomTickEngine.tickNetherPortal(h.dim, px + 1, oy + 3, pz);
        }
        int spawned = h.countMobs("zombified_piglin") - before;
        h.note("20000 次随机刻后刷出僵尸猪灵 " + spawned + " 只 (期望 ≈ 40)");
        h.expect("地狱门刷出僵尸猪灵 (实测 " + spawned + " 只)", spawned >= 5);

        FarmHarness.section("刷金塔: 主世界地狱门不刷");
        int owBefore = countPiglinsIn(h, DimensionType.OVERWORLD);
        for (int i = 0; i < 20000; i++) {
            RandomTickEngine.tickNetherPortal(DimensionType.OVERWORLD, px, oy + 2, pz);
        }
        h.expect("主世界的地狱门不刷猪灵(原版 NETHER_PORTAL_SPAWNS_PIGLINS 仅下界)",
                countPiglinsIn(h, DimensionType.OVERWORLD) == owBefore);

        FarmHarness.section("刷金塔: 和平难度不刷");
        int peaceBefore = h.countMobs("zombified_piglin");
        Main.difficulty = 0;
        for (int i = 0; i < 20000; i++) {
            RandomTickEngine.tickNetherPortal(h.dim, px, oy + 2, pz);
        }
        h.expect("和平难度不刷猪灵",
                h.countMobs("zombified_piglin") == peaceBefore);
        Main.difficulty = 2;

        FarmHarness.section("刷金塔: 处死掉落");
        int lootBefore = h.items().size();
        for (MobEntity m : h.mobs("zombified_piglin")) h.kill(m);
        h.tick(200);
        h.note("处死后掉落物: " + h.itemHistogram());
        h.expect("僵尸猪灵掉落腐肉/金锭", h.items().size() > lootBefore
                || h.itemHistogram().containsKey("rotten_flesh"));

        FarmHarness.section("下界: 猪灵群体仇恨(打一只, 16 格内全敌对)");
        h.clearEntities();
        MobEntity p1 = h.spawnMob("piglin", ox - 4, oy, oz);
        MobEntity p2 = h.spawnMob("piglin", ox - 2, oy, oz);
        MobEntity p3 = h.spawnMob("piglin", ox + 8, oy, oz);   // 12 格外(超过 16? 不, 在 16 内)
        MobEntity far = h.spawnMob("piglin", ox + 30, oy, oz); // 34 格外
        p1.damage(1.0f, "player");
        h.tick(2);
        h.note("p1=" + p1.isAngered() + " p2=" + p2.isAngered()
                + " p3=" + p3.isAngered() + " far=" + far.isAngered());
        h.expect("被打的猪灵进入敌对", p1.isAngered());
        h.expect("16 格内同类一起敌对", p2.isAngered() && p3.isAngered());
        h.expect("16 格外的猪灵不受影响", !far.isAngered());

        FarmHarness.section("下界: 猪灵以物易物");
        h.clearEntities();
        // 注意必须远离传送门方块: 猪灵生成在传送门里会被传送走, 以物易物就测不到
        int gx = ox + 8, gz = oz + 8;
        h.rawFill(gx - 1, oy - 1, gz - 1, gx + 2, oy + 2, gz + 1, "air");
        h.rawFill(gx - 1, oy - 1, gz - 1, gx + 2, oy - 1, gz + 1, "netherrack");
        h.ensureLightAround(24);
        MobEntity pig = h.spawnMob("piglin", gx, oy, gz);
        h.dropItem(gx + 1, oy + 1, gz, "gold_ingot", 1);
        // 【稳定性】猪灵 AI 可能先游荡再靠近金锭，固定 200 tick 窗口会偶发"还没拾取到"
        // 而误判失败。这里先**等拾取**（最多 400 tick），再给足 120 tick 的以物易物倒计时 + 余量。
        int waited = 0;
        while (waited < 400 && h.itemHistogram().containsKey("gold_ingot")) {
            h.tick(10);
            waited += 10;
        }
        h.tick(200);   // 原版拾取后 120 tick 才吐战利品
        h.note("以物易物后掉落物: " + h.itemHistogram());
        // 同时断言"金锭已被拾取"（否则掉落物为空也会误判为通过）
        h.expect("猪灵拾取金锭并吐出以物易物战利品",
                !h.itemHistogram().containsKey("gold_ingot") && !h.itemHistogram().isEmpty());

        h.report("刷金塔 GoldFarm");
    }

    private static int countPiglinsIn(FarmHarness h, DimensionType dim) {
        int n = 0;
        for (com.CharunCore.server.world.entity.Entity e
                : com.CharunCore.server.world.entity.EntityManager.getAllEntities()) {
            if (e instanceof MobEntity m && m.dim == dim
                    && "zombified_piglin".equals(m.entityName)) n++;
        }
        return n;
    }
}
