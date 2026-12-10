package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 村庄定向诊断：枚举 villages 锚点 -> 逐个生成 -> 报告中心群系与是否注册了 start。
 * 用来判定"村庄到底生不生成"。
 */
public final class VillageProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        int r = args.length > 1 ? Integer.parseInt(args[1]) : 48;

        Map<String, StructureSet> sets = StructureSet.loadAll();
        StructureSet villages = null;
        for (Map.Entry<String, StructureSet> e : sets.entrySet()) {
            if (e.getKey().contains("village")) { villages = e.getValue(); break; }
        }
        if (villages == null) { System.out.println("找不到 villages structure_set"); System.exit(0); }

        List<int[]> anchors = new ArrayList<>();
        for (int cx = -r; cx <= r; cx++)
            for (int cz = -r; cz <= r; cz++)
                if (villages.getPlacementLike().isStructureChunk(seed, cx, cz)) anchors.add(new int[]{cx, cz});
        System.out.println("villages 锚点数 = " + anchors.size());

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        var mgr = com.CharunCore.server.worldgen.structure2.StructureManager2.getInstance();
        mgr.clear();

        int ok = 0;
        for (int[] a : anchors) {
            mgr.clear();
            var chunk = gen.generate(a[0], a[1]);
            List<StructureStartLike> st = mgr.getStartsForChunk(DimensionType.OVERWORLD, a[0], a[1]);
            int centerBiome = chunk.getBiome(2, 70, 2);
            String names = "";
            for (StructureStartLike s : st) names += s.getStructureId() + " ";
            if (!names.isEmpty()) ok++;
            System.out.printf("  锚点(%4d,%4d) 中心群系=%-4d starts=[%s]%n", a[0], a[1], centerBiome, names);
        }
        System.out.println("有 start 的锚点数 = " + ok + " / " + anchors.size());
        // 村庄可生成群系
        StructureRegistry.ConfiguredStructure cs = StructureRegistry.get("village_plains");
        System.out.println("village_plains biomesTag=" + (cs == null ? "未注册" : cs.biomesTag)
                + " startPool=" + (cs == null ? "-" : cs.startPool));
        System.exit(0);
    }
}
