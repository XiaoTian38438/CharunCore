package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

public final class DebugVillage {
    public static void main(String[] args) {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(20);
        int ox = h.ox, oy = h.oy, oz = h.oz;
        int x0 = ox - 4, x1 = ox + 4, z0 = oz - 4, z1 = oz + 4;
        for (int x = x0; x <= x1; x++) {
            h.rawSet(x, oy, z0, "stone"); h.rawSet(x, oy + 1, z0, "stone");
            h.rawSet(x, oy, z1, "stone"); h.rawSet(x, oy + 1, z1, "stone");
        }
        for (int z = z0; z <= z1; z++) {
            h.rawSet(x0, oy, z, "stone"); h.rawSet(x0, oy + 1, z, "stone");
            h.rawSet(x1, oy, z, "stone"); h.rawSet(x1, oy + 1, z, "stone");
        }
        h.ensureLightAround(20);
        int[][] beds = {{ox - 1, oz - 1}, {ox + 1, oz - 1}, {ox - 1, oz + 1}};
        for (int[] b : beds) h.set(b[0], oy, b[1], "white_bed", FarmHarness.props("part", "head", "facing", "north"));
        h.spawnMob("villager", ox, oy, oz - 1);
        h.spawnMob("villager", ox + 2, oy, oz - 1);
        h.spawnMob("villager", ox, oy, oz + 1);
        h.spawnMob("zombie", ox + 7, oy, oz);
        Main.dayTime = 13000;
        for (int i = 0; i < 12; i++) {
            h.tick(100);
            StringBuilder sb = new StringBuilder("T" + (i * 100) + " ");
            for (MobEntity v : h.mobs("villager")) {
                sb.append("[id=").append(v.id).append(" bed=").append(v.hasHomeBed ? v.homeBedX + "," + v.homeBedZ : "-")
                  .append(" slept=").append(v.lastSleptTick)
                  .append(" pos=").append(String.format("%.1f,%.1f,%.1f", v.x, v.y, v.z))
                  .append(" tgt=").append(v.hasMoveTarget).append("] ");
            }
            sb.append("golem=").append(h.countMobs("iron_golem"));
            System.out.println(sb);
        }
        System.exit(0);
    }
}
