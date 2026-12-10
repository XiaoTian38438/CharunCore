package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

public final class DebugBed {
    public static void main(String[] args) {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(20);
        int ox = h.ox, oy = h.oy, oz = h.oz;
        h.set(ox - 1, oy, oz - 1, "white_bed", FarmHarness.props("part", "head", "facing", "north"));
        int st = h.state(ox - 1, oy, oz - 1);
        System.out.println("BED name=" + h.name(ox - 1, oy, oz - 1) + " stateId=" + st
                + " part=" + BlockStateHelper.getProp(st, "part"));
        System.out.println("defaultState white_bed=" + BlockStateHelper.getDefault("white_bed")
                + " props=" + BlockStateHelper.getByState(BlockStateHelper.getDefault("white_bed")).parseState(
                        BlockStateHelper.getDefault("white_bed")));
        MobEntity v = h.spawnMob("villager", ox, oy, oz - 1);
        Main.dayTime = 13000;
        for (int i = 0; i < 40; i++) {
            h.tickOnce();
            if (i % 10 == 0 || i == 39) {
                System.out.println("T" + i + " dayTime=" + Main.dayTime + " homeBed=" + v.hasHomeBed + "@" + v.homeBedX + "," + v.homeBedZ
                        + " lastSlept=" + v.lastSleptTick + " pos=(" + String.format("%.2f", v.x)
                        + "," + String.format("%.2f", v.y) + "," + String.format("%.2f", v.z) + ")");
            }
        }
        System.exit(0);
    }
}
