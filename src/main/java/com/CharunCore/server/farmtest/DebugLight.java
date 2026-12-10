package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.light.LightEngine;

public final class DebugLight {
    public static void main(String[] args) {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(26);
        int ox = h.ox, oy = h.oy, oz = h.oz;
        int r = 16;
        h.rawFill(ox - r, oy + 3, oz - r, ox + r, oy + 3, oz + r, "stone");
        for (int x = ox - r; x <= ox + r; x++) {
            for (int y = oy; y <= oy + 3; y++) {
                h.rawSet(x, y, oz - r, "stone");
                h.rawSet(x, y, oz + r, "stone");
            }
        }
        for (int z = oz - r; z <= oz + r; z++) {
            for (int y = oy; y <= oy + 3; y++) {
                h.rawSet(ox - r, y, z, "stone");
                h.rawSet(ox + r, y, z, "stone");
            }
        }
        h.ensureLightAround(26);
        int roofState = h.state(ox, oy + 3, oz);
        System.out.println("LIGHT roofBlock=" + h.name(ox, oy + 3, oz)
                + " opacity=" + LightEngine.opacity(roofState)
                + " sky@roof=" + LightEngine.skyLight(h.dim, ox, oy + 3, oz)
                + " sky@above=" + LightEngine.skyLight(h.dim, ox, oy + 4, oz));
        for (int y = oy + 6; y >= oy - 1; y--) {
            System.out.println("LIGHT y=" + y + " name=" + h.name(ox, y, oz)
                    + " sky=" + LightEngine.skyLight(h.dim, ox, y, oz)
                    + " block=" + LightEngine.blockLight(h.dim, ox, y, oz));
        }
        StringBuilder sb = new StringBuilder("SLICE y=" + (oy + 1) + " x=-20..20: ");
        for (int x = -20; x <= 20; x++) sb.append(LightEngine.skyLight(h.dim, x, oy + 1, oz)).append(",");
        System.out.println("LIGHT " + sb);
        StringBuilder sb2 = new StringBuilder("SLICE y=204: ");
        for (int x = -20; x <= 20; x++) sb2.append(LightEngine.skyLight(h.dim, x, oy + 4, oz)).append(",");
        System.out.println("LIGHT " + sb2);
        System.out.println("LIGHT chunkMinY=" + com.CharunCore.server.world.WorldManager
                .getChunkCached(h.dim, 0, 0).getMinY()
                + " chunkCount=" + com.CharunCore.server.world.WorldManager
                .getChunkCached(h.dim, 0, 0).getSectionCount());
        System.exit(0);
    }
}
