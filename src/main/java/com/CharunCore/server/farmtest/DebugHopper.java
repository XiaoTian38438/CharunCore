package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.ItemEntity;

public final class DebugHopper {
    public static void main(String[] args) {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(24);
        int hx = h.ox + 10, hy = h.oy, hz = h.oz;
        h.set(hx, hy - 1, hz, "chest");
        h.set(hx, hy, hz, "hopper", FarmHarness.props("facing", "down"));
        int st = h.state(hx, hy, hz);
        System.out.println("HOPSTATE enabled=" + BlockStateHelper.getProp(st, "enabled")
                + " facing=" + BlockStateHelper.getProp(st, "facing"));
        ContainerStore.HopperData hd = ContainerStore.peekHopper(new ContainerStore.Pos(h.dim, hx, hy, hz));
        System.out.println("REGISTERED=" + (hd != null));
        h.clearEntities();
        ItemEntity ie = h.dropItem(hx, hy + 2, hz, "iron_ingot", 8);
        for (int i = 0; i < 24; i++) {
            h.tickOnce();
            double dy = ie.y - (hy + 1.0);
            System.out.println("T" + i + " cd=" + hd.transferCd + " item.y=" + String.format("%.3f", ie.y)
                    + " dy=" + String.format("%.3f", dy) + " delay=" + ie.pickupDelay
                    + " hop0=" + hd.slots[0] + "/" + hd.slots[1]);
        }
        ContainerStore.ChestData c = h.chest(hx, hy - 1, hz);
        System.out.println("CHEST=" + java.util.Arrays.toString(java.util.Arrays.copyOf(c.slots, 6)));
        System.exit(0);
    }
}
