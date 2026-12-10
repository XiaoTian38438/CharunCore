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
 * #46 临时探针：定位 y=0..15 洞���缺失的根因。
 *
 * <p>动因（已实测的缺口分布）：6x6 区块下 onlyTruth=12283，而 y=0..19 一个带就占
 * 7720（63%）。2x2 区块逐类型统计显示真值 y=0..15 有 785 格空气（286 air + 499 cave_air），
 * 我方为 0；其余所有深度段差异均 &lt; 0.2%。故根因必在"y=0..15 这一带为何不产空气"。
 *
 * <p>本探针回答：
 * <ol>
 *   <li>我方 y=0..15 到底填了什么方块（判断是被填充成固体，还是压根没进 carver）；</li>
 *   <li>真值 y=0..15 空气的邻居构成（是否泡在水中 =&gt; 湖; 是否贴花岗岩 =&gt; 洞穴）；</li>
 *   <li>真值该带空气与 y=32..63 的水是否连通（=&gt; 湖.feature 而非 carver）。</li>
 * </ol>
 */
public final class ProbeY0Band {

    static final long SEED = 1234567L;
    static final String TRUTH = "tmp-truth/world";

    public static void main(String[] args) {
        BlockStateHelper.init();
        int chunks = args.length > 0 ? Integer.parseInt(args[0]) : 2;

        DensityRouterChunkGenerator gen =
                new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        File region = new File(TRUTH + "/region");

        Map<String, Integer> oursHist = new LinkedHashMap<>();
        Map<String, Integer> truthHist = new LinkedHashMap<>();
        Map<String, Integer> truthAirHist = new LinkedHashMap<>();
        Map<String, Integer> neighborHist = new LinkedHashMap<>();
        int truthAirCount = 0;

        for (int cx = 0; cx < chunks; cx++) {
            for (int cz = 0; cz < chunks; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Map<Integer, int[]> truth = decode(tn);
                Chunk ours = gen.generate(cx, cz);

                for (int y = 0; y < 16; y++) {
                    int[] sec = truth.get(y >> 4);
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            String on = name(ours.getBlock(lx, y, lz));
                            oursHist.merge(on, 1, Integer::sum);
                            if (sec == null) continue;
                            int t = sec[((y & 15) << 8) | (lz << 4) | lx];
                            String tn2 = name(t);
                            truthHist.merge(tn2, 1, Integer::sum);
                            if (!tn2.contains("air")) continue;
                            truthAirCount++;
                            truthAirHist.merge(tn2, 1, Integer::sum);
                            // 上下左右邻居
                            neighborHist.merge("Y+" + name(sample(truth, y + 1, lx, lz)),
                                    1, Integer::sum);
                            neighborHist.merge("Y-" + name(sample(truth, y - 1, lx, lz)),
                                    1, Integer::sum);
                        }
                    }
                }
            }
        }

        System.out.println("=== 我方 y=0..15 方块直方图 (共 " + chunks * chunks + " 区块) ===");
        oursHist.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(12)
                .forEach(e -> System.out.printf("  %-28s %8d%n", e.getKey(), e.getValue()));

        System.out.println();
        System.out.println("=== 真值 y=0..15 空气类型 (共 " + truthAirCount + " 格) ===");
        truthAirHist.forEach((k, v) -> System.out.printf("  %-28s %8d%n", k, v));

        System.out.println();
        System.out.println("=== 真值 y=0..15 全方块直方图 (前 25) ===");
        truthHist.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(25)
                .forEach(e -> System.out.printf("  %-28s %8d%n", e.getKey(), e.getValue()));

        System.out.println();
        System.out.println("=== 真值 chunk(0,0) structures NBT ===");
        NbtMap t00 = AnvilManager.loadChunkNbt(region, 0, 0);
        if (t00 != null) {
            System.out.println("  keys = " + t00.keySet());
            if (t00.containsKey("structures")) {
                NbtMap st = t00.getCompound("structures");
                System.out.println("  structures.keys = " + st.keySet());
                if (st.containsKey("starts")) {
                    System.out.println("  starts = " + st.getCompound("starts"));
                }
            }
        }

        System.out.println();
        System.out.println("=== 真值 y=0..15 空气格的上下邻居 ===");
        neighborHist.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(14)
                .forEach(e -> System.out.printf("  %-28s %8d%n", e.getKey(), e.getValue()));

        System.out.println();
        com.CharunCore.server.worldgen.feature.vanilla.VanillaCarvers
                .dumpCarveYHist("probeY0Band");

        System.out.flush();
        System.exit(0);
    }

    private static int sample(Map<Integer, int[]> truth, int y, int lx, int lz) {
        if (y < -64 || y >= 320) return 0;
        int[] sec = truth.get(y >> 4);
        if (sec == null) return 0;
        return sec[((y & 15) << 8) | (lz << 4) | lx];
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

    private ProbeY0Band() {
    }
}