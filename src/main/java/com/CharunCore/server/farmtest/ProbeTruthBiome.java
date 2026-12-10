package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;
import java.util.TreeSet;

/**
 * #110 诊断（**纯真值侧**，不跑我方生成器）：真值 region 里每个区块的
 * 「地表 section 群系调色板」+ `fern` / `short_grass` / `large_fern` 方块数。
 *
 * <p>目的：验证一个假设 —— `fern` 偏少可能不是植被特征的问题，而是**群系指派**的问题：
 * <ul>
 *   <li>`taiga` / `snowy_taiga` 的 `patch_grass_taiga_2` 是 **count=1**</li>
 *   <li>`old_growth_pine_taiga` / `old_growth_spruce_taiga` 的 `patch_grass_taiga` 是 **count=7**</li>
 * </ul>
 * 若真值里 fern 特别多的区块其实是 old_growth（而我们算成 taiga），
 * 那 7 倍的差异就足以解释「fern 只有真值 46%」，且真正的缺陷在群系层。
 *
 * <p>用法：{@code ProbeTruthBiome [chunks=6]}
 */
public final class ProbeTruthBiome {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        int start = -n;
        File region = resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        System.out.println("=== 真值区块：地表群系调色板 + 植被方块数（纯真值侧）===");
        System.out.printf("  %-10s %-40s %6s %6s %8s%n", "chunk", "chunk biomes (all sections)", "fern", "grass", "largeF");
        long tFern = 0, tGrass = 0, tLarge = 0;
        int chunks = 0;
        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth;
                try { truth = decode(tn); } catch (Throwable t) { continue; }
                chunks++;
                int fern = 0, grass = 0, large = 0;
                for (int y = -64; y < 200; y++) {
                    int[] sec = truth.get(y >> 4);
                    if (sec == null) continue;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            String nm = base(sec[((y & 15) << 8) | (lz << 4) | lx]);
                            if (nm == null) continue;
                            switch (nm) {
                                case "fern" -> fern++;
                                case "short_grass" -> grass++;
                                case "large_fern" -> large++;
                                default -> { }
                            }
                        }
                    }
                }
                tFern += fern; tGrass += grass; tLarge += large;
                System.out.printf("  (%3d,%3d)  %-40s %6d %6d %8d%n",
                    cx, cz, allBiomes(tn), fern, grass, large);
            }
        }
        System.out.printf("合计: 区块=%d fern=%d short_grass=%d large_fern=%d%n",
            chunks, tFern, tGrass, tLarge);
        System.out.flush();
        System.exit(0);
    }

    /**
     * 区块全部 section 的 `biomes.palette` 并集（映射成名字）。
     *
     * <p>★★★ 踩坑记录：`biomes.palette` 的元素是**字符串**（`"minecraft:taiga"`），
     * **不是数字 id**（第一版按 `instanceof Number` 过滤 ⇒ 全部落空、输出全是 `?`）。
     * 而 `block_states` 的 palette 才是数字 —— 两种都要处理。
     *
     * <p>★ 只取并集、不区分位置：够判断 `old_growth_*_taiga` 是否在场。
     */
    private static String allBiomes(NbtMap chunk) {
        Object secs = chunk.get("sections");
        if (!(secs instanceof java.util.List<?> list)) return "?";
        TreeSet<String> pal = new TreeSet<>();
        for (Object o : list) {
            if (!(o instanceof NbtMap sec)) continue;
            Object bio = sec.get("biomes");
            if (!(bio instanceof NbtMap bm)) continue;
            Object pp = bm.get("palette");
            if (!(pp instanceof java.util.List<?> pl)) continue;
            for (Object q : pl) pal.add(name(q));
        }
        return pal.isEmpty() ? "?" : String.join("/", pal);
    }

    private static String name(Object q) {
        if (q instanceof Number nn) {
            String nm = RegistryHelper.biomeIdToName(nn.intValue());
            nm = nm == null ? "#" + nn.intValue() : nm;
            return nm.startsWith("minecraft:") ? nm.substring(10) : nm;
        }
        String nm = String.valueOf(q);
        return nm.startsWith("minecraft:") ? nm.substring(10) : nm;
    }

    private static File resolveTruthRegion() {
        for (String c : new String[]{"tmp-truth/world/region", "../tmp-truth/world/region",
                "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod(
                "decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String base(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return null;
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private ProbeTruthBiome() {}
}
