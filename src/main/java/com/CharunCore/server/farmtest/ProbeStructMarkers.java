package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * #46 临时探针：结构/特征「标记方块」全高度计数（真值 vs 我方）。
 *
 * <p>动因（已实测）：真值 y=0..15 的空气来自<b>紫水晶晶洞</b>（smooth_basalt/calcite/
 * amethyst_block/budding_amethyst 分层）与<b>废弃矿井</b>（oak_planks/oak_fence/cobweb），
 * 而 ProbeY0Band 显示我方同带这两类方块为 0。本探针回答关键区分：
 * <ul>
 *   <li>我方这些标记方块在全高度也恒为 0 =&gt; 生成器<b>完全没跑</b>（或产出被覆盖）；</li>
 *   <li>我方有但位置/数量不同 =&gt; 生成器跑了但<b>RNG/放置语义不符</b>。</li>
 * </ul>
 * 这决定了修法是"接通调用"还是"对齐 RNG"。
 */
public final class ProbeStructMarkers {

    static final long SEED = 1234567L;
    static final String TRUTH = "tmp-truth/world";

    /** 晶洞与矿井的特征方块。 */
    private static final String[] MARKERS = {
        "smooth_basalt", "calcite", "amethyst_block", "budding_amethyst",
        "amethyst_cluster", "small_amethyst_bud", "medium_amethyst_bud", "large_amethyst_bud",
        "oak_planks", "oak_fence", "cobweb", "cave_air", "spawner", "rail", "chest",
    };

    public static void main(String[] args) {
        BlockStateHelper.init();
        int chunks = args.length > 0 ? Integer.parseInt(args[0]) : 6;

        DensityRouterChunkGenerator gen =
                new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        File region = new File(TRUTH + "/region");

        Map<String, long[]> cnt = new LinkedHashMap<>();
        for (String m : MARKERS) cnt.put(m, new long[2]);   // [0]=truth [1]=ours

        // 每个区块的晶洞标记数, 用于判断"是否完全没跑"
        long truthChunksWithGeode = 0, oursChunksWithGeode = 0;
        long truthChunksWithMineshaft = 0, oursChunksWithMineshaft = 0;

        for (int cx = 0; cx < chunks; cx++) {
            for (int cz = 0; cz < chunks; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                Map<Integer, int[]> truth = tn == null ? null : decode(tn);
                Chunk ours = gen.generate(cx, cz);
                boolean tGeo = false, oGeo = false, tMine = false, oMine = false;

                for (int y = -64; y < 320; y++) {
                    int[] sec = truth == null ? null : truth.get(y >> 4);
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            if (sec != null) {
                                String s = name(sec[((y & 15) << 8) | (lz << 4) | lx]);
                                long[] c = cnt.get(s);
                                if (c != null) {
                                    c[0]++;
                                    if (s.equals("smooth_basalt") || s.equals("amethyst_block")) tGeo = true;
                                    if (s.equals("oak_planks") || s.equals("oak_fence") || s.equals("cobweb")) tMine = true;
                                }
                            }
                            String o = name(ours.getBlock(lx, y, lz));
                            long[] c2 = cnt.get(o);
                            if (c2 != null) {
                                c2[1]++;
                                if (o.equals("smooth_basalt") || o.equals("amethyst_block")) oGeo = true;
                                if (o.equals("oak_planks") || o.equals("oak_fence") || o.equals("cobweb")) oMine = true;
                            }
                        }
                    }
                }
                if (tGeo) truthChunksWithGeode++;
                if (oGeo) oursChunksWithGeode++;
                if (tMine) truthChunksWithMineshaft++;
                if (oMine) oursChunksWithMineshaft++;
            }
        }

        System.out.println("=== " + chunks + "x" + chunks + " 区块标记方块计数 ===");
        System.out.printf("%-20s %12s %12s%n", "方块", "真值", "我方");
        cnt.forEach((k, v) -> System.out.printf("%-20s %12d %12d%n", k, v[0], v[1]));
        System.out.println();
        System.out.println("含晶洞标记的区块数:  真值=" + truthChunksWithGeode + "  我方=" + oursChunksWithGeode);
        System.out.println("含矿井标记的区块数:  真值=" + truthChunksWithMineshaft + "  我方=" + oursChunksWithMineshaft);
        System.out.println("★ placeSpawner 累计调用 = "
            + com.CharunCore.server.worldgen.structure2.MineshaftPieces.SPAWNER_PLACED);
        System.out.flush();
        System.exit(0);
    }

    private static String name(int st) {
        if (st == 0) return "air";
        String n = BlockStateHelper.getName(st);
        if (n == null) return "?" + st;
        return n.startsWith("minecraft:") ? n.substring(10) : n;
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

    private ProbeStructMarkers() {
    }
}