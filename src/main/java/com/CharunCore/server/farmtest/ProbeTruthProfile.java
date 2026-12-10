package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 临时探针：#46 —— 真值档里"洞穴位置"到底是什么方块？
 *
 * <p>动因:逐 Y cave_air 产出显示真值 cave_air 几乎全部集中在 y=0..20，而 y=-40..0 几乎没有。
 * carver 会全深度写 cave_air，这个分布违反 carver 语义，
 * 必须先弄清真值深处那些格位到底是什么（水？岩浆？还是被玩家改过），否则无法归因。
 */
public final class ProbeTruthProfile {

    static final long SEED = 1234567L;
    static final String TRUTH = "tmp-truth/world";

    public static void main(String[] args) {
        BlockStateHelper.init();
        int chunks = args.length > 0 ? Integer.parseInt(args[0]) : 4;
        int y0 = args.length > 1 ? Integer.parseInt(args[1]) : -64;
        int y1 = args.length > 2 ? Integer.parseInt(args[2]) : 60;

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        File region = new File(TRUTH + "/region");

        // 每 8 格一档，各档的真值方块种类直方图
        Map<Integer, Map<String, Integer>> truthProf = new LinkedHashMap<>();
        Map<Integer, Map<String, Integer>> oursProf = new LinkedHashMap<>();

        for (int cx = 0; cx < chunks; cx++) {
            for (int cz = 0; cz < chunks; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Map<Integer, int[]> truth = decode(tn);
                Chunk ours = gen.generate(cx, cz);
                for (int y = y0; y < y1; y++) {
                    int band = y / 8;
                    int[] sec = truth.get(y >> 4);
                    if (sec == null) continue;
                    Map<String, Integer> tm = truthProf.computeIfAbsent(band, k -> new HashMap<>());
                    Map<String, Integer> om = oursProf.computeIfAbsent(band, k -> new HashMap<>());
                    int idx = ((y & 15) << 8);
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            tm.merge(strip(BlockStateHelper.getName(sec[idx | (lz << 4) | lx])), 1, Integer::sum);
                            om.merge(strip(BlockStateHelper.getName(ours.getBlock(lx, y, lz))), 1, Integer::sum);
                        }
                    }
                }
            }
        }

        System.out.println("★ 真值档 vs 本项目: 每 8 格一档的方块种类 TOP6");
        for (Map.Entry<Integer, Map<String, Integer>> e : truthProf.entrySet()) {
            int band = e.getKey();
            System.out.printf("--- y=%d..%d%n", band * 8, band * 8 + 7);
            System.out.println("  真值: " + top(e.getValue()));
            Map<String, Integer> om = oursProf.get(band);
            if (om != null) System.out.println("  我方: " + top(om));
        }
        System.out.flush();
        System.exit(0);
    }

    private static String top(Map<String, Integer> m) {
        StringBuilder sb = new StringBuilder();
        m.entrySet().stream()
            .sorted((a, b) -> b.getValue() - a.getValue())
            .limit(6)
            .forEach(en -> sb.append(en.getKey()).append('=').append(en.getValue()).append(' '));
        return sb.toString();
    }

    private static String strip(String s) {
        if (s == null) return "?";
        return s.startsWith("minecraft:") ? s.substring(10) : s;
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

    private ProbeTruthProfile() {}
}