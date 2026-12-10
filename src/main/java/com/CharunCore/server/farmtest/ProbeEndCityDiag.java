package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.structure2.BiomeTagResolver;
import com.CharunCore.server.worldgen.structure2.RandomSpreadStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureSet;

import java.lang.reflect.Method;
import java.util.Set;

/** 末地城为何不生成：锚点 / 群系门 / 注册 三处逐层排查。 */
public final class ProbeEndCityDiag {

    public static void main(String[] args) throws Exception {
        BlockStateHelper.init();
        long seed = 1234567L;

        StructureRegistry.ConfiguredStructure cs = StructureRegistry.get("end_city");
        System.out.println("StructureRegistry.get(end_city) = " + (cs == null ? "null" : "type=" + cs.type
            + " biomesTag=" + cs.biomesTag + " jigsaw=" + cs.isJigsaw() + " step=" + cs.step));

        Set<Integer> biomes = BiomeTagResolver.getBiomesForStructure(cs == null ? null : cs.biomesTag);
        System.out.println("has_structure/end_city 解析出的群系 id = " + biomes);

        StructureSet set = StructureSet.get("end_cities");
        System.out.println("StructureSet.get(end_cities) = " + (set == null ? "null" : "ok"));
        if (set == null) { System.exit(0); }
        RandomSpreadStructurePlacement pl = set.getPlacement();
        System.out.println("placement = " + (pl == null ? "null" : pl.getClass().getSimpleName()));

        // 枚举大范围锚点，并统计"群系门通过"的数量（需要 endBiomeForChunk，故先反射）
        DensityRouterChunkGenerator gen0 =
            new DensityRouterChunkGenerator(seed, DimensionType.THE_END);
        Method endBiome0 = DensityRouterChunkGenerator.class.getDeclaredMethod(
            "endBiomeForChunk", int.class, int.class);
        endBiome0.setAccessible(true);

        int found = 0, passed = 0, inTheEnd = 0;
        StringBuilder sb = new StringBuilder();
        for (int cx = -400; cx <= 400; cx++) {
            for (int cz = -400; cz <= 400; cz++) {
                if (!pl.isStructureChunk(seed, cx, cz)) continue;
                found++;
                int b = (int) endBiome0.invoke(gen0, cx, cz);
                if (b == 56) inTheEnd++;
                if (biomes.contains(b)) {
                    passed++;
                    if (passed <= 10) sb.append('(').append(cx).append(',').append(cz)
                        .append(",b=").append(b).append(") ");
                }
            }
        }
        System.out.println("chunk[-400..400]² 内 end_cities 锚点 = " + found
            + "  其中落 the_end 群系 = " + inTheEnd + "  群系门通过 = " + passed);
        System.out.println("  通过的前 10 个: " + (sb.length() == 0 ? "(无)" : sb));
        if (passed == 0) { System.out.flush(); System.exit(0); }

        // 对前几个锚点：群系门 + 是否真的注册了 start
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(seed, DimensionType.THE_END);
        Method endBiome = DensityRouterChunkGenerator.class.getDeclaredMethod(
            "endBiomeForChunk", int.class, int.class);
        endBiome.setAccessible(true);

        int shown = 0;
        for (int cx = -400; cx <= 400 && shown < 6; cx++) {
            for (int cz = -400; cz <= 400 && shown < 6; cz++) {
                if (!pl.isStructureChunk(seed, cx, cz)) continue;
                if (!biomes.contains((int) endBiome.invoke(gen, cx, cz))) continue;
                shown++;
                int b = (int) endBiome.invoke(gen, cx, cz);
                boolean pass = biomes.contains(b);
                StringBuilder line = new StringBuilder();
                line.append("  锚点(").append(cx).append(',').append(cz).append(") biome=").append(b)
                    .append(" 群系门=").append(pass ? "通过" : "拒绝");
                if (pass) {
                    // 直接数方块: 有没有真的盖出末地城
                    var chunk = gen.generate(cx, cz);
                    int purpur = 0, bricks = 0, chorus = 0;
                    for (int y = 0; y < 256; y++) {
                        for (int lz = 0; lz < 16; lz++) {
                            for (int lx = 0; lx < 16; lx++) {
                                String nm = BlockStateHelper.getName(chunk.getBlock(lx, y, lz));
                                if (nm == null) continue;
                                if (nm.contains("[")) nm = nm.substring(0, nm.indexOf('['));
                                if (nm.startsWith("purpur")) purpur++;
                                else if (nm.equals("end_stone_bricks")) bricks++;
                                else if (nm.startsWith("chorus")) chorus++;
                            }
                        }
                    }
                    line.append(" 生成后 purpur=").append(purpur)
                        .append(" end_stone_bricks=").append(bricks)
                        .append(" chorus=").append(chorus);
                }
                System.out.println(line);
            }
        }
        System.out.flush();
        System.exit(0);
    }

    private ProbeEndCityDiag() {}
}
