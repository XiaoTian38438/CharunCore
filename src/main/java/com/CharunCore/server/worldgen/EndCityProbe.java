package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.structure2.BiomeTagResolver;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 末地城定向诊断。
 *
 * <p>要回答的问题：审查区域里{@code end_city} 一个实例都没有，到底是
 * (a) 群系标签过滤（只允许 end_highlands/end_midlands），
 * (b) 末地外岛（main island 半径 ~1000，结构间距 20 区块 = 320 格）导致扫描区太小，
 * 还是 (c) 真的注册/放置逻辑坏了。
 *
 * <p>做法：枚举 end_cities 全部锚点 -> 逐个生成锚点区块 -> 打印中心群系名与 starts。
 * {@link StructureRegistry.ConfiguredStructure#biomesTag} 一起打印便于核对。
 */
public final class EndCityProbe {

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        int r = args.length > 1 ? Integer.parseInt(args[1]) : 400;

        StructureRegistry.ConfiguredStructure cs = StructureRegistry.get("end_city");
        System.out.println("end_city 注册 = " + (cs == null ? "未注册!" : "ok"));
        if (cs != null) {
            System.out.println("  biomesTag = " + cs.biomesTag);
            var ids = BiomeTagResolver.getBiomesForStructure(cs.biomesTag);
            System.out.println("  标签解析出群系 = " + (ids == null ? "解析失败" : names(ids)));
        }

        Map<String, StructureSet> sets = StructureSet.loadAll();
        StructureSet endCities = null;
        for (Map.Entry<String, StructureSet> e : sets.entrySet()) {
            if (e.getKey().contains("end_cit")) { endCities = e.getValue(); break; }
        }
        if (endCities == null) { System.out.println("找不到 end_cities structure_set"); System.exit(0); }

        List<int[]> anchors = new ArrayList<>();
        for (int cx = -r; cx <= r; cx++)
            for (int cz = -r; cz <= r; cz++)
                if (endCities.getPlacementLike().isStructureChunk(seed, cx, cz)) anchors.add(new int[]{cx, cz});
        System.out.println("半径 " + r + " 区块内 end_cities 锚点数 = " + anchors.size());

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.THE_END);
        StructureManager2 mgr = StructureManager2.getInstance();

        Map<String, Integer> biomeCount = new LinkedHashMap<>();
        int withStart = 0;
        for (int[] a : anchors) {
            mgr.clear();
            var chunk = gen.generate(a[0], a[1]);
            int centerBiome = chunk.getBiome(8, 64, 8);
            biomeCount.merge(biomeName(centerBiome), 1, Integer::sum);
            List<StructureStartLike> st = mgr.getStartsForChunk(DimensionType.THE_END, a[0], a[1]);
            String names = "";
            for (StructureStartLike s : st) names += s.getStructureId() + "(" + s.getClass().getSimpleName() + ") ";
            if (!names.isEmpty()) {
                withStart++;
                var bb = st.get(0).getBoundingBox();
                System.out.printf("  锚点(%5d,%5d) 群系=%-16s start=%s box=%s%n",
                    a[0], a[1], biomeName(centerBiome), names.trim(),
                    bb == null ? "null" : ("[" + bb.minX + "," + bb.minY + "," + bb.minZ
                        + " -> " + bb.maxX + "," + bb.maxY + "," + bb.maxZ + "]"));
            }
        }
        System.out.println("有 start 的锚点数 = " + withStart + " / " + anchors.size());
        System.out.println("锚点中心群系分布 = " + biomeCount);
        System.exit(0);
    }

    private static String biomeName(int id) {
        String n = com.CharunCore.server.utils.RegistryHelper.biomeIdToName(id);
        return n == null ? ("#" + id) : n;
    }

    private static String names(java.util.Collection<Integer> ids) {
        StringBuilder sb = new StringBuilder();
        for (int id : ids) sb.append(id).append('=').append(biomeName(id)).append(' ');
        return sb.toString().trim();
    }
}
