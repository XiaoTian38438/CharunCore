package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.ItemEntity;
import com.CharunCore.server.world.entity.MobEntity;

/**
 * 水流搬运测试(生电 F6)。
 *
 * <p>刷怪塔/农田/掉落物收集全靠"水流把实体冲向下游"。原实现里实体在水中只有下沉与阻力,
 * 完全没有水平推力 —— 水道冲不动怪、掉落物原地打转。
 */
public final class TestWaterFlow {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(24);
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // ── 一条 12 格长的水渠: 西端水源, 向东流, 末端是 1 格深的坑 ──
        int z0 = oz;
        h.rawFill(ox - 6, oy - 1, z0, ox + 6, oy - 1, z0, "stone");
        for (int x = ox - 6; x <= ox + 6; x++) {
            for (int y = oy; y <= oy + 1; y++) {
                h.rawSet(x, y, z0 - 1, "stone");
                h.rawSet(x, y, z0 + 1, "stone");
            }
        }
        // 两端封口
        h.rawFill(ox - 7, oy, z0 - 1, ox - 7, oy + 1, z0 + 1, "stone");
        h.rawFill(ox + 7, oy, z0 - 1, ox + 7, oy + 1, z0 + 1, "stone");
        // 水源在西端, 让水自然向东蔓延
        h.set(ox - 6, oy, z0, "water", FarmHarness.props("level", "0"));
        h.ensureLightAround(24);
        h.tick(200);   // 等水流铺开

        String midName = h.name(ox, oy, z0);
        h.expect("水已沿水渠铺开 (中间格 = " + midName + ")", "water".equals(midName));

        FarmHarness.section("水流搬运: 掉落物");
        ItemEntity item = h.dropItem(ox - 4, oy, z0, "cobblestone", 1);
        double startX = item.x;
        h.tick(120);
        double movedX = item.x - startX;
        h.note("掉落物 120 刻沿水道位移 " + String.format("%.2f", movedX) + " 格 (x " +
                String.format("%.2f", startX) + " -> " + String.format("%.2f", item.x) + ")");
        h.expect("掉落物被水流冲向下游 (位移 " + String.format("%.2f", movedX) + " 格)", movedX > 1.0);

        FarmHarness.section("水流搬运: 生物");
        MobEntity pig = h.spawnMob("pig", ox - 4, oy, z0);
        double pigX0 = pig.x;
        h.tick(120);
        double pigMoved = pig.x - pigX0;
        h.note("生物 120 刻沿水道位移 " + String.format("%.2f", pigMoved) + " 格");
        h.expect("生物被水流冲向下游 (位移 " + String.format("%.2f", pigMoved) + " 格)", pigMoved > 0.8);

        FarmHarness.section("水流搬运: 静水不推");
        // 静水塘: 单独一格水源, 四周无水 -> flowVector 应为 null
        h.rawFill(ox - 10, oy - 1, oz - 10, ox - 6, oy - 1, oz - 6, "stone");
        h.set(ox - 8, oy, oz - 8, "water", FarmHarness.props("level", "0"));
        h.tick(40);
        double[] flow = com.CharunCore.server.world.FluidEngine.flowVector(
                h.dim, ox - 8, oy, oz - 8);
        h.expect("静水塘不产生水平推力", flow == null);

        h.report("水流搬运 WaterFlow");
    }
}
