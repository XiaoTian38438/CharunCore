package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;

import java.util.ArrayList;
import java.util.List;

/**
 * G8：对齐原版 {@code ListPoolElement}（{@code minecraft:list_pool_element}）。
 */
public class ListPoolElement extends StructurePoolElement {

    private final List<StructurePoolElement> elements;

    public ListPoolElement(List<StructurePoolElement> elements, Projection projection) {
        super(projection);
        this.elements = new ArrayList<>(elements);
        setProjection(projection);
    }

    public List<StructurePoolElement> getElements() {
        return elements;
    }

    @Override
    public StructurePoolElement setProjection(Projection projection) {
        super.setProjection(projection);
        if (elements != null && projection != null) {
            for (StructurePoolElement el : elements) {
                el.setProjection(projection);
            }
        }
        return this;
    }

    @Override
    public List<JigsawBlockInfo> getShuffledJigsawBlocks(
            StructureTemplateManager manager, int posX, int posY, int posZ,
            Rotation rotation, RandomSource random) {
        if (elements.isEmpty()) return List.of();
        return elements.get(0).getShuffledJigsawBlocks(manager, posX, posY, posZ, rotation, random);
    }

    @Override
    public BoundingBox getBoundingBox(StructureTemplateManager manager,
                                      int posX, int posY, int posZ, Rotation rotation) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        boolean any = false;
        for (StructurePoolElement el : elements) {
            if (el == EMPTY_SINGLETON) continue;
            BoundingBox bb = el.getBoundingBox(manager, posX, posY, posZ, rotation);
            if (!any) {
                minX = bb.minX; minY = bb.minY; minZ = bb.minZ;
                maxX = bb.maxX; maxY = bb.maxY; maxZ = bb.maxZ;
                any = true;
            } else {
                if (bb.minX < minX) minX = bb.minX;
                if (bb.minY < minY) minY = bb.minY;
                if (bb.minZ < minZ) minZ = bb.minZ;
                if (bb.maxX > maxX) maxX = bb.maxX;
                if (bb.maxY > maxY) maxY = bb.maxY;
                if (bb.maxZ > maxZ) maxZ = bb.maxZ;
            }
        }
        if (!any) return new BoundingBox(posX, posY, posZ, posX, posY, posZ);
        return new BoundingBox(minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Override
    public void place(WorldGenLevel level, StructureTemplateManager manager,
                      int posX, int posY, int posZ, Rotation rotation, Mirror mirror) {
        for (StructurePoolElement el : elements) {
            el.place(level, manager, posX, posY, posZ, rotation, mirror);
        }
    }

    @Override
    public void placeClipped(WorldGenLevel level, StructureTemplateManager manager,
                             int posX, int posY, int posZ, Rotation rotation, Mirror mirror,
                             int clipMinX, int clipMaxX, int clipMinZ, int clipMaxZ) {
        for (StructurePoolElement el : elements) {
            el.placeClipped(level, manager, posX, posY, posZ, rotation, mirror,
                    clipMinX, clipMaxX, clipMinZ, clipMaxZ);
        }
    }

    @Override
    public String toString() {
        return "List" + elements;
    }
}
