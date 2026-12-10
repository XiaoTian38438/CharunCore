package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.BlockPredicates;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** 调试：内联 placement 过滤器为何没放行。 */
public final class ProbePatchFilter {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int stone = BlockStateHelper.getDefault("stone");
        int sand = BlockStateHelper.getDefault("sand");
        System.out.println("stone=" + stone + " sand=" + sand);

        Map<Long, Chunk> window = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) window.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
        }
        WorldGenLevel lv = new WorldGenLevel(0, 0, window, 1L, 63, -64, 384);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                lv.setBlock(8 + dx, 64, 8 + dz, stone);
                lv.setBlock(8 + dx, 63, 8 + dz, stone);
                lv.setBlock(8 + dx, 62, 8 + dz, stone);
            }
        }
        System.out.println("(8,64,8)=" + lv.getBlock(8, 64, 8) + " (8,65,8)=" + lv.getBlock(8, 65, 8));

        // ① 直接测 matching_blocks + offset
        JsonObject pred = new JsonObject();
        pred.addProperty("type", "minecraft:matching_blocks");
        pred.addProperty("blocks", "minecraft:stone");
        JsonArray off = new JsonArray();
        off.add(0); off.add(-1); off.add(0);
        pred.add("offset", off);
        Set<String> uns = new HashSet<>();
        BlockPredicates.BlockPredicate mb = BlockPredicates.parse(pred, uns);
        System.out.println("matching_blocks@stone offset[0,-1,0] test(8,65,8) = "
            + mb.test(lv, 8, 65, 8) + "  unsupported=" + uns);

        // ② 直接测 executePlacedRef
        JsonObject innerFeat = new JsonObject();
        innerFeat.addProperty("type", "simple_block");
        JsonObject toPlace = new JsonObject();
        toPlace.addProperty("type", "simple_state_provider");
        JsonObject st = new JsonObject();
        st.addProperty("Name", "minecraft:sand");
        toPlace.add("state", st);
        innerFeat.add("config", toPlace);
        JsonObject inner = new JsonObject();
        inner.add("feature", innerFeat);
        JsonArray pl = new JsonArray();
        JsonObject bpf = new JsonObject();
        bpf.addProperty("type", "minecraft:block_predicate_filter");
        bpf.add("predicate", pred);
        pl.add(bpf);
        inner.add("placement", pl);

        Set<String> uns2 = new HashSet<>();
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(20261024L), 0, 0, (bx, bz) -> 1);
        ctx.topPlaced = "probe";
        boolean r = FeaturePipeline.executePlacedRef(inner, ctx, 8, 65, 8);
        System.out.println("executePlacedRef = " + r + " → (8,65,8)=" + lv.getBlock(8, 65, 8)
            + " name=" + BlockStateHelper.getName(lv.getBlock(8, 65, 8)));

        // ②b 直接调 simple_block
        JsonObject sbCfg = new JsonObject();
        sbCfg.add("to_place", toPlace);
        FeaturePipeline.Ctx ctx1b = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(20261024L), 0, 0, (bx, bz) -> 1);
        ctx1b.topPlaced = "probe";
        boolean rb = FeatureTypes.place("simple_block", sbCfg, ctx1b, 8, 66, 8);
        System.out.println("simple_block 直接 = " + rb + " → (8,66,8)="
            + BlockStateHelper.getName(lv.getBlock(8, 66, 8)));

        // ③ 走 random_patch
        JsonObject patchCfg = new JsonObject();
        patchCfg.addProperty("tries", 20);
        patchCfg.addProperty("xz_spread", 0);
        patchCfg.addProperty("y_spread", 0);
        patchCfg.add("feature", inner);
        FeaturePipeline.Ctx ctx2 = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(20261024L), 0, 0, (bx, bz) -> 1);
        ctx2.topPlaced = "probe";
        FeatureTypes.place("random_patch", patchCfg, ctx2, 8, 65, 8);
        System.out.println("random_patch 后 (8,65,8)=" + BlockStateHelper.getName(lv.getBlock(8, 65, 8)));
        System.out.flush();
        System.exit(0);
    }

    private ProbePatchFilter() {}
}
