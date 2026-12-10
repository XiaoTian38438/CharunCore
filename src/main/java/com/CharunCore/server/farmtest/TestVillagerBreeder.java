package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

/**
 * 村民繁殖机测试。
 *
 * <p>原版规则: 双方成年且各攒够 12 点食物(面包 4 / 胡萝卜·马铃薯·甜菜根 1)、都不在
 * 5 分钟繁殖冷却中, 且 48 格内有一张未被认领的床 —— 才会生一只幼年村民。
 */
public final class TestVillagerBreeder {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(20);
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // ── 繁殖围栏: 9x5 内部, 2 格高墙 ──
        int x0 = ox - 4, x1 = ox + 4, z0 = oz - 2, z1 = oz + 2;
        for (int x = x0; x <= x1; x++) {
            for (int y = oy; y <= oy + 1; y++) {
                h.rawSet(x, y, z0, "stone");
                h.rawSet(x, y, z1, "stone");
            }
        }
        for (int z = z0; z <= z1; z++) {
            for (int y = oy; y <= oy + 1; y++) {
                h.rawSet(x0, y, z, "stone");
                h.rawSet(x1, y, z, "stone");
            }
        }
        h.ensureLightAround(20);

        // ── 2 只村民 + 3 张床(2 张自用, 1 张留给幼崽) ──
        h.set(ox - 3, oy, oz - 1, "white_bed", FarmHarness.props("part", "head", "facing", "north"));
        h.set(ox + 3, oy, oz - 1, "white_bed", FarmHarness.props("part", "head", "facing", "north"));
        h.set(ox, oy, oz - 1, "white_bed", FarmHarness.props("part", "head", "facing", "north"));
        // 【测试加固】两只村民相距 4 格（原为 6 格）：
        //  · tryBreed 要求配偶在 5 格内（bestD=25）—— 相距 6 格时必须靠游荡走近，是随机的，
        //    偶发整轮不繁殖；
        //  · pickupFood 捡食半径 2 格 —— 相距 4 格时两堆食物互不重叠，不会"一只吃两堆"。
        MobEntity a = h.spawnMob("villager", ox - 2, oy, oz + 1);
        MobEntity b = h.spawnMob("villager", ox + 2, oy, oz + 1);

        FarmHarness.section("村民繁殖: 无食物不繁殖");
        Main.dayTime = 6000;   // 白天: 村民不会走回床, 位置稳定便于投喂
        h.tick(1200);
        h.expect("没喂食物时不繁殖(实测 " + h.countMobs("villager") + " 只)", h.countMobs("villager") == 2);

        FarmHarness.section("村民繁殖: 喂食 12 点 → 产崽");
        // 分两次投喂: 先各 6 个(6 食物点, 不够 12 不会繁殖)验证"捡食", 再补到 12 触发繁殖。
        // 投在村民实时位置(它们会游荡), 且两者间距 6 格(捡食半径 2 格)避免互相抢食。
        // ★ 投喂前把两只复位到固定位置（相距 4 格）：上面 1200 刻的游荡可能已让它们贴在一起，
        //   此时"投在各自脚下"的两堆都落在同一只的 2 格捡食半径内 -> 一只吃 12 点、另一只 0 点
        //   （实测 a.food=12 b.food=0），整轮不繁殖。复位后两堆相距 4 格，互不重叠。
        resetPair(a, b, ox, oy, oz);
        h.dropItem(ox - 2, oy + 1, oz + 1, "carrot", 6);
        h.dropItem(ox + 2, oy + 1, oz + 1, "carrot", 6);
        tickPinned(h, 40, a, b);   // 钉住投喂: 否则游荡可能让一只抢走两堆
        h.note("捡食后 a.food=" + a.villagerFood + " b.food=" + b.villagerFood);
        // 村民会游荡, 可能一只把两堆都吃了 —— 断言"两堆都被捡走"而不是"谁吃哪堆"
        h.expect("村民捡起了食物 (合计 " + (a.villagerFood + b.villagerFood) + " 点)",
                a.villagerFood + b.villagerFood >= 12);

        resetPair(a, b, ox, oy, oz);
        h.dropItem(ox - 2, oy + 1, oz + 1, "carrot", 6);
        h.dropItem(ox + 2, oy + 1, oz + 1, "carrot", 6);
        tickPinned(h, 40, a, b);   // 同上, 确保两只都补到 12 点
        h.note("补食后 a.food=" + a.villagerFood + " b.food=" + b.villagerFood);

        h.tick(1200);              // 放开: 相距 4 格已在配对半径内, 无需靠游荡
        int total = h.countMobs("villager");
        int babies = 0;
        for (MobEntity v : h.mobs("villager")) if (v.baby) babies++;
        h.note("繁殖后村民总数=" + total + ", 幼崽=" + babies);
        h.expect("繁殖出幼年村民 (总数 " + total + ")", total >= 3 && babies >= 1);

        FarmHarness.section("村民繁殖: 冷却期内不再繁殖");
        h.dropItem((int) Math.floor(a.x), oy + 1, (int) Math.floor(a.z), "carrot", 24);
        h.tick(1200);
        int after = h.countMobs("villager");
        h.note("冷却期内再喂食后总数=" + after);
        h.expect("冷却期内不会继续生 (实测 " + after + " 只)", after == total);

        h.report("村民繁殖机 VillagerBreeder");
    }

    /**
     * 驱动 n 刻并把指定生物钉在原地。
     *
     * <p>用途：投喂期间固定村民位置，保证"各吃各的那堆"。
     * 不能全程钉住 —— {@code tryBreed} 要求配偶在 5 格内，放开后它们仍需能自由走动。
     */
    /** 把两只村民复位到固定位置（相距 4 格，位于各自床旁）。 */
    private static void resetPair(MobEntity a, MobEntity b, int ox, int oy, int oz) {
        a.x = ox - 2 + 0.5; a.y = oy; a.z = oz + 1 + 0.5; a.vx = 0; a.vz = 0; a.vy = 0;
        b.x = ox + 2 + 0.5; b.y = oy; b.z = oz + 1 + 0.5; b.vx = 0; b.vz = 0; b.vy = 0;
    }

    private static void tickPinned(FarmHarness h, int n, MobEntity... pins) {
        double[][] p = new double[pins.length][3];
        for (int i = 0; i < pins.length; i++) {
            p[i][0] = pins[i].x; p[i][1] = pins[i].y; p[i][2] = pins[i].z;
        }
        for (int t = 0; t < n; t++) {
            for (int i = 0; i < pins.length; i++) {
                pins[i].x = p[i][0]; pins[i].y = p[i][1]; pins[i].z = p[i][2];
                pins[i].vx = 0; pins[i].vz = 0;
            }
            h.tickOnce();
        }
    }
}
