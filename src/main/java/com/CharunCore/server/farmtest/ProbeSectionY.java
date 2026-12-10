package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.AnvilManager;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 诊断：真值区块 NBT 里 `sections[].Y` 到底是**绝对截面坐标**还是**从 minY 起的序号**。 */
public final class ProbeSectionY {

    public static void main(String[] args) {
        File region = null;
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) { region = f; break; }
        }
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        NbtMap tn = null;
        for (int cx = -6; cx < 0 && tn == null; cx++) {
            for (int cz = -6; cz < 0 && tn == null; cz++) {
                NbtMap t = AnvilManager.loadChunkNbt(region, cx, cz);
                if (t != null) { tn = t; System.out.println("chunk = (" + cx + "," + cz + ")"); }
            }
        }
        if (tn == null) { System.out.println("没有可用区块"); return; }

        System.out.println("DataVersion = " + tn.get("DataVersion"));
        System.out.println("yPos = " + tn.get("yPos"));
        Object secs = tn.get("sections");
        List<Integer> ys = new ArrayList<>();
        int withBiomes = 0;
        if (secs instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof NbtMap sec)) continue;
                Object yy = sec.get("Y");
                if (yy instanceof Number n) ys.add(n.intValue());
                if (sec.get("biomes") != null) withBiomes++;
            }
        }
        java.util.Collections.sort(ys);
        System.out.println("sections = " + ys.size() + "（有 biomes 的 " + withBiomes + "）");
        System.out.println("Y 取值 = " + ys);
        Object hm = tn.get("Heightmaps");
        if (hm instanceof NbtMap h) System.out.println("Heightmaps keys = " + h.keySet());
        System.out.flush();
        System.exit(0);
    }

    private ProbeSectionY() {}
}
