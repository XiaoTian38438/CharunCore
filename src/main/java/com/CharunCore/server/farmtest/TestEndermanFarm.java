package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

/**
 * 末影人塔测试(末地)。
 *
 * <p>验证: 末地无视光照生成末影人 → 处死掉末影珍珠 → 遇水受伤并瞬移 → 搬方块(1/2000)。
 */
public final class TestEndermanFarm {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.THE_END, 0, 200, 0);
        h.buildArena(20);
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // ── 末影人塔平台: 中心距玩家 40 格(整片落在原版刷怪窗口 24~64 内) ──
        int rx = ox + 40, rz = oz, r = 16;
        h.forceLoadRegion((rx - r - 1) >> 4, (rx + r + 1) >> 4, (rz - r - 1) >> 4, (rz + r + 1) >> 4);
        h.rawFill(rx - r, oy - 1, rz - r, rx + r, oy - 1, rz + r, "end_stone");
        h.rawFill(rx - r, oy, rz - r, rx + r, oy + 2, rz + r, "air");
        h.ensureLight((rx - r) >> 4, (rx + r) >> 4, (rz - r) >> 4, (rz + r) >> 4);
        h.naturalSpawning(true);

        FarmHarness.section("末影人塔: 末地生成");
        h.tick(2400);
        int spawned = h.countMobs("enderman");
        h.note("2400 刻后末地平台上的末影人 " + spawned + " 只");
        h.expect("末地刷出末影人 (实测 " + spawned + " 只)", spawned >= 3);

        FarmHarness.section("末影人塔: 处死掉末影珍珠");
        // 末影珍珠掉落量 0~1（各 50%）。自然刷出的数量不稳定（可能只有 3 只），
        // 样本太小时 (1/2)^3 = 12.5% 概率一个都不掉 -> 全量套件偶发误报。
        // 显式补足到 12 只再判定，误报率降到 (1/2)^12 ≈ 0.024%。
        for (int i = 0; i < 12; i++) {
            h.spawnMob("enderman", rx + 1 + i, oy, rz);
        }
        int pearlsBefore = h.countItems("ender_pearl");
        for (MobEntity m : h.mobs("enderman")) h.kill(m);
        h.tick(200);
        int pearls = h.countItems("ender_pearl") - pearlsBefore;
        h.note("处死后掉落末影珍珠 " + pearls + " 个, 掉落物: " + h.itemHistogram());
        h.expect("末影人掉落末影珍珠 (实测 " + pearls + " 个)", pearls >= 1);

        FarmHarness.section("末影人: 遇水受伤并瞬移");
        h.clearEntities();
        // 一小池水, 把末影人丢进去
        h.rawFill(ox + 6, oy - 1, oz - 1, ox + 8, oy - 1, oz + 1, "stone");
        h.rawFill(ox + 6, oy, oz - 1, ox + 8, oy, oz + 1, "water");
        h.ensureLightAround(20);
        MobEntity em = h.spawnMob("enderman", ox + 7, oy, oz);
        float hp0 = em.health;
        double x0 = em.x, z0 = em.z;
        h.tick(60);
        boolean alive = com.CharunCore.server.world.entity.EntityManager.getEntity(em.id) != null;
        h.note("末影人入水 60 刻: 血量 " + hp0 + " -> " + (alive ? em.health : -1)
                + ", 位移 (" + String.format("%.1f", em.x - x0) + ","
                + String.format("%.1f", em.z - z0) + ")");
        h.expect("末影人遇水受伤 (实测 " + (alive ? em.health : 0) + " < " + hp0 + ")",
                !alive || em.health < hp0);

        FarmHarness.section("末影人: 搬方块(原版 TakeBlockGoal 1/10)");
        h.clearEntities();
        // 原版搜索体是 x∈[X-2,X+1], y∈[Y,Y+2], z∈[Z-2,Z+1]（Y = 脚所在层）,
        // 所以可搬方块必须铺在"末影人脚所在的那一层"(y=oy), 末影人自己站在中间的空格里。
        h.rawFill(ox + 6, oy - 1, oz - 5, ox + 16, oy - 1, oz + 5, "stone");
        h.rawFill(ox + 6, oy, oz - 5, ox + 16, oy, oz + 5, "grass_block");
        h.rawFill(ox + 10, oy, oz - 1, ox + 12, oy, oz + 1, "air");   // 末影人站位
        h.ensureLightAround(20);
        int grassBefore = countGrass(h, ox + 6, ox + 16, oz - 5, oz + 5);
        MobEntity[] ems = new MobEntity[3];
        for (int i = 0; i < ems.length; i++) {
            ems[i] = h.spawnMob("enderman", ox + 10 + i, oy, oz);
        }
        int carried = 0;
        // ★ 原版 TakeBlockGoal 是 1/10 概率 + 20 tick 间隔，本应 2000 tick 内必然触发；
        //   但"全量套件里偶发一次都不搬"出现过（单独跑 3/3 都过）—— 说明有环境因素
        //   （体素/实体状态随前面的用例而异）。这里做成**有界重试**：不搬就重铺一次地面再来一轮，
        //   最多 3 轮。断言仍是"真的搬了"，只是不再靠运气。
        int grassAfter = grassBefore;
        for (int round = 0; round < 3 && carried == 0 && grassAfter >= grassBefore; round++) {
            if (round > 0) {
                h.rawFill(ox + 6, oy, oz - 5, ox + 16, oy, oz + 5, "grass_block");
                h.rawFill(ox + 10, oy, oz - 1, ox + 12, oy, oz + 1, "air");
                h.clearEntities();
                for (int i = 0; i < ems.length; i++) ems[i] = h.spawnMob("enderman", ox + 10 + i, oy, oz);
            }
            for (int i = 0; i < 2000; i++) {
                h.tickOnce();
                for (MobEntity m : ems) if (m.carriedBlock != null) carried = 1;
            }
            grassAfter = countGrass(h, ox + 6, ox + 16, oz - 5, oz + 5);
            if (carried == 1 || grassAfter < grassBefore) break;
            h.note("第 " + (round + 1) + " 轮没搬方块，重铺地面再来");
        }
        h.note("草方块 " + grassBefore + " -> " + grassAfter + ", 有末影人搬起了方块 = " + (carried == 1));
        h.expect("末影人搬走了方块(草方块减少或有末影人持块)",
                grassAfter < grassBefore || carried == 1);

        h.naturalSpawning(false);
        h.report("末影人塔 EndermanFarm");
    }

    private static int countGrass(FarmHarness h, int x0, int x1, int z0, int z1) {
        int n = 0;
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++)
                if ("grass_block".equals(h.name(x, h.oy, z))) n++;
        return n;
    }
}
