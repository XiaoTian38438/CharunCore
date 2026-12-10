package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * 末地真值档扫描：DIM1 只有 4 个 region 文件（区块 -32..31），
 * 先确认这片区域里到底有没有紫颂树 / 末地城 / 黑曜石柱，再决定怎么对拍。
 *
 * <p>用法：{@code ProbeEndScan [r=32]}
 */
public final class ProbeEndScan {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int r = args.length > 0 ? Integer.parseInt(args[0]) : 32;
        File region = new File("tmp-truth/world/DIM1/region");
        if (!region.isDirectory()) { System.out.println("DIM1 region 缺失"); return; }

        Map<String, Long> hist = new LinkedHashMap<>();
        String[] watch = {"end_stone", "obsidian", "chorus_plant", "chorus_flower", "end_stone_bricks",
                          "purpur_block", "purpur_pillar", "purpur_stairs", "end_rod",
                          "magenta_stained_glass", "bedrock", "fire", "air", "cave_air"};
        for (String w : watch) hist.put(w, 0L);
        TreeSet<String> featureChunks = new TreeSet<>();
        int full = 0, notFull = 0, missing = 0;
        long total = 0;

        for (int cx = -r; cx < r; cx++) {
            for (int cz = -r; cz < r; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) { missing++; continue; }
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) { notFull++; continue; }
                full++;
                Map<Integer, int[]> blocks;
                try { blocks = decode(tn); } catch (Throwable t) { continue; }
                for (int y = 0; y < 256; y++) {
                    int[] sec = blocks.get(y >> 4);
                    if (sec == null) continue;
                    for (int i = 0; i < 4096; i++) {
                        int s = sec[i];
                        String nm = BlockStateHelper.getName(s);
                        if (nm == null) continue;
                        if (nm.contains("[")) nm = nm.substring(0, nm.indexOf('['));
                        total++;
                        Long cur = hist.get(nm);
                        if (cur != null) hist.put(nm, cur + 1);
                        if (nm.startsWith("chorus") || nm.startsWith("purpur")
                            || nm.equals("end_stone_bricks") || nm.equals("end_rod")) {
                            featureChunks.add(cx + "," + cz);
                        }
                    }
                }
            }
        }
        System.out.println("=== DIM1 真值扫描 (区块 -" + r + ".." + (r - 1) + ") ===");
        System.out.println("full=" + full + " 非full=" + notFull + " 缺失=" + missing + " 方块总数=" + total);
        hist.forEach((k, v) -> System.out.println("  " + k + " = " + v));
        System.out.println("含末地特征方块(chorus/purpur/end_stone_bricks/end_rod)的区块数 = "
            + featureChunks.size());
        int n = 0;
        StringBuilder sb = new StringBuilder();
        for (String c : featureChunks) {
            if (n++ >= 24) break;
            sb.append('(').append(c).append(") ");
        }
        System.out.println("  前若干: " + (sb.length() == 0 ? "(无)" : sb));
        System.out.flush();
        System.exit(0);
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod(
                "decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> rr = (Map<Integer, int[]>) m.invoke(null, chunk);
            return rr;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private ProbeEndScan() {}
}
