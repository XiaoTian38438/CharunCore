package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;

import java.io.File;
import java.util.List;

/** 只读真值区块 NBT 的群系（不触发生成），用于确认真值窗口到底是什么群系。 */
public final class TruthBiomeDump {
    public static void main(String[] args) {
        BlockStateHelper.init();
        File region = new File("tmp-truth/world/region");
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        java.util.Map<String, Integer> tally = new java.util.TreeMap<>();
        for (int cx = 0; cx < n; cx++) {
            for (int cz = 0; cz < n; cz++) {
                NbtMap nbt = AnvilManager.loadChunkNbt(region, cx, cz);
                if (nbt == null) { System.out.println("(" + cx + "," + cz + ") 缺失"); continue; }
                Object st = nbt.get("Status");
                if (st == null || !st.toString().endsWith("full")) {
                    System.out.println("(" + cx + "," + cz + ") 非 full: " + st); continue;
                }
                java.util.Set<String> names = new java.util.TreeSet<>();
                List<NbtMap> sections = nbt.getList("sections", NbtType.COMPOUND);
                for (NbtMap sec : sections) {
                    if (!sec.containsKey("biomes")) continue;
                    NbtMap bio = sec.getCompound("biomes");
                    List<String> pal = bio.getList("palette", NbtType.STRING);
                    for (String p : pal) names.add(p);
                }
                StringBuilder sb = new StringBuilder();
                for (String nm : names) {
                    tally.merge(nm, 1, Integer::sum);
                    sb.append(nm.replace("minecraft:", "")).append(' ');
                }
                System.out.println("(" + cx + "," + cz + ") " + sb);
            }
        }
        System.out.println("=== 群系出现次数");
        tally.forEach((k, v) -> System.out.println("  " + k + " = " + v + " 区块"));
    }
}
