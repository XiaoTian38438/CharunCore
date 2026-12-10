package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;

import java.util.List;
import java.util.Map;

/**
 * G8：对齐原版 {@code FeaturePoolElement}（{@code minecraft:feature_pool_element}）。
 */
public class FeaturePoolElement extends StructurePoolElement {

    private static volatile int downSouthJigsawState = -1;

    private final String featureId;

    public FeaturePoolElement(String featureId, Projection projection) {
        super(projection);
        this.featureId = featureId;
    }

    public String getFeatureId() {
        return featureId;
    }

    private static int getJigsawState() {
        int st = downSouthJigsawState;
        if (st < 0) {
            st = BlockStateHelper.getState("jigsaw", Map.of("orientation", "down_south"));
            downSouthJigsawState = st;
        }
        return st;
    }

    @Override
    public List<JigsawBlockInfo> getShuffledJigsawBlocks(
            StructureTemplateManager manager, int posX, int posY, int posZ,
            Rotation rotation, RandomSource random) {
        return List.of(new JigsawBlockInfo(
                posX, posY, posZ, getJigsawState(), null,
                "empty", "bottom", "empty", true, 0, 0));
    }

    @Override
    public BoundingBox getBoundingBox(StructureTemplateManager manager,
                                      int posX, int posY, int posZ, Rotation rotation) {
        return new BoundingBox(posX, posY, posZ, posX, posY, posZ);
    }

    @Override
    public void place(WorldGenLevel level, StructureTemplateManager manager,
                      int posX, int posY, int posZ, Rotation rotation, Mirror mirror) {
        long s = (posX * 341873128712L) ^ (posZ * 132897987541L) ^ (posY * 31L);
        FeaturePipeline.placeAt(featureId, level, posX, posY, posZ, new LegacyRandomSource(s));
    }

    @Override
    public void placeClipped(WorldGenLevel level, StructureTemplateManager manager,
                             int posX, int posY, int posZ, Rotation rotation, Mirror mirror,
                             int clipMinX, int clipMaxX, int clipMinZ, int clipMaxZ) {
        if (posX < clipMinX || posX > clipMaxX || posZ < clipMinZ || posZ > clipMaxZ) return;
        place(level, manager, posX, posY, posZ, rotation, mirror);
    }

    @Override
    public String toString() {
        return "Feature[" + featureId + "]";
    }
}
