package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.BlockPredicates;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * 【#134 诊断】`hasDirtSoil` / `needsDirtSoil` / `#dirt` tag 的实际行为。
 *
 * <p>打印三件事：① `name(stateId)` 的字符串格式；② `blockTag("dirt")` 的内容格式；
 * ③ 在各种土壤上直接调 `simple_block` 的返回值和落块结果。
 *
 * <p>用法：{@code ProbeSoilGate}
 */
public final class ProbeSoilGate {

    public static void main(String[] args) {
        BlockStateHelper.init();
        System.out.println("=== #134 支撑判定诊断 ===");

        int sg = BlockStateHelper.getDefault("short_grass");
        System.out.println("name(short_grass stateId=" + sg + ") = " + BlockPredicates.name(sg));
        System.out.println("needsDirtSoil(short_grass) = " + BlockPredicates.needsDirtSoil("short_grass"));
        System.out.println("needsDirtSoil(minecraft:short_grass) = "
            + BlockPredicates.needsDirtSoil("minecraft:short_grass"));
        System.out.println("needsDirtSoil(tall_grass) = " + BlockPredicates.needsDirtSoil("tall_grass"));
        System.out.println("needsDirtSoil(fern) = " + BlockPredicates.needsDirtSoil("fern"));

        Set<String> dirt = BlockPredicates.blockTag("dirt");
        System.out.println("blockTag(dirt).size = " + dirt.size() + "  样例=" + dirt);
        System.out.println("  contains(\"grass_block\") = " + dirt.contains("grass_block"));
        System.out.println("  contains(\"minecraft:grass_block\") = " + dirt.contains("minecraft:grass_block"));

        // ── 合成平坦世界：地面 y=63，目标 y=64 ──
        for (String soilName : new String[]{"grass_block", "dirt", "farmland", "moss_block",
                                           "podzol", "sand", "stone", "coarse_dirt"}) {
            WorldGenLevel lv = flat(soilName);
            boolean gate = BlockPredicates.hasDirtSoil(lv, 8, 64, 8);
            boolean placed = placeShortGrass(lv, 8, 64, 8);
            String got = BlockPredicates.name(lv.getBlock(8, 64, 8));
            System.out.printf("土壤 %-14s hasDirtSoil=%-5s simple_block=%-5s 落块=%s%n",
                soilName, gate, placed, got);
        }
        // 双高植物：tall_grass 在草地上应当成功
        {
            WorldGenLevel lv = flat("grass_block");
            System.out.println("canEnter(air) = " + BlockPredicates.canEnter(lv.getBlock(8, 64, 8))
                + "  solidOpaque(below) = "
                + BlockStateHelper.isSolidOpaque(lv.getBlock(8, 63, 8))
                + "  needsSupportBelow(short_grass) = "
                + BlockPredicates.needsSupportBelow("short_grass"));
            System.out.println("large_fern on grass_block = " + place(lv, 10, 64, 10, "large_fern")
                + " → (10,64,10)=" + BlockPredicates.name(lv.getBlock(10, 64, 10)));
            boolean ok = place(lv, 8, 64, 8, "tall_grass");
            System.out.println("tall_grass on grass_block = " + ok + " → (8,64,8)="
                + BlockPredicates.name(lv.getBlock(8, 64, 8))
                + " (8,65,8)=" + BlockPredicates.name(lv.getBlock(8, 65, 8)));
        }
        System.exit(0);
    }

    private static boolean placeShortGrass(WorldGenLevel lv, int x, int y, int z) {
        return place(lv, x, y, z, "short_grass");
    }

    private static boolean place(WorldGenLevel lv, int x, int y, int z, String block) {
        com.google.gson.JsonObject cfg = com.google.gson.JsonParser.parseString(
            "{\"to_place\":{\"type\":\"minecraft:simple_state_provider\","
            + "\"state\":{\"Name\":\"minecraft:" + block + "\"}}}").getAsJsonObject();
        System.out.println("  [place] block=" + block + " cfg=" + cfg
            + " stateId=" + com.CharunCore.server.worldgen.feature.vanilla.StateProviders
                .stateFromJson(cfg.getAsJsonObject("to_place").getAsJsonObject("state")));
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
            lv, new com.CharunCore.server.world.gen.XoroshiroRandomSource(1L), 0, 0, (bx, bz) -> 0);
        return FeatureTypes.place("simple_block", cfg, ctx, x, y, z);
    }

    /** 地面 = 指定方块，y=63 一层；其余全空气。 */
    private static WorldGenLevel flat(String soil) {
        Map<Long, Chunk> w = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                w.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
        WorldGenLevel lv = new WorldGenLevel(0, 0, w, 1L, 63, -64, 384);
        int id = BlockStateHelper.getDefault(soil);
        for (int x = -16; x < 32; x++) {
            for (int z = -16; z < 32; z++) {
                for (int y = -64; y < 63; y++) lv.setBlock(x, y, z, BlockStateHelper.getDefault("stone"));
                lv.setBlock(x, 63, z, id);
            }
        }
        return lv;
    }
}
