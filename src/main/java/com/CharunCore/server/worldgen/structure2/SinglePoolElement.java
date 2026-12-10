package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class SinglePoolElement extends StructurePoolElement {

    private final String templateId;
    /**
     * G4: 默认开启 processor_list；红测 `-Dcharun.legacyProcessors=true`（或 `structureProcessors=false`）退回关闭。
     */
    private static final boolean PROC_ENABLED =
            !Boolean.getBoolean("charun.legacyProcessors")
            && !"false".equalsIgnoreCase(System.getProperty("charun.structureProcessors", "true"));
    private static final boolean LEGACY_JIGSAW_PRIORITY =
            Boolean.getBoolean("charun.legacyJigsawPriority");
    private static final boolean LEGACY_POOL_ELEMENTS =
            Boolean.getBoolean("charun.legacyPoolElements");

    /** 【#90】`template_pool` element 的 `processors` 字段（可为 null）。 */
    private final String processorsId;
    private final ProcessorList inlineProcessors;
    private final boolean legacy;

    public SinglePoolElement(String templateId, Projection projection) {
        this(templateId, projection, (String) null, false);
    }

    public SinglePoolElement(String templateId, Projection projection, String processorsId) {
        this(templateId, projection, processorsId, false);
    }

    public SinglePoolElement(String templateId, Projection projection, String processorsId, boolean legacy) {
        super(projection);
        this.templateId = templateId;
        this.processorsId = processorsId;
        this.inlineProcessors = null;
        this.legacy = legacy;
    }

    public SinglePoolElement(String templateId, Projection projection, ProcessorList inlineProcessors, boolean legacy) {
        super(projection);
        this.templateId = templateId;
        this.processorsId = null;
        this.inlineProcessors = inlineProcessors;
        this.legacy = legacy;
    }

    public String getTemplateId() { return templateId; }

    private StructureTemplate getTemplate(StructureTemplateManager manager) {
        return manager.getOrCreate(templateId);
    }

    @Override
    public List<JigsawBlockInfo> getShuffledJigsawBlocks(
            StructureTemplateManager manager, int posX, int posY, int posZ,
            Rotation rotation, RandomSource random) {
        StructureTemplate template = getTemplate(manager);
        if (template == null) return Collections.emptyList();
        List<JigsawBlockInfo> jigsaws = template.getJigsaws();
        List<JigsawBlockInfo> result = new ArrayList<>(jigsaws.size());
        for (JigsawBlockInfo j : jigsaws) {
            int[] transformed = template.transformPosition(j.x(), j.y(), j.z(), rotation, Mirror.NONE);
            int stateId = BlockTransform.transform(j.blockStateId(), rotation, Mirror.NONE);
            result.add(new JigsawBlockInfo(
                posX + transformed[0], posY + transformed[1], posZ + transformed[2],
                stateId, j.nbt(), j.pool(), j.name(), j.target(),
                j.rollable(), j.placementPriority(), j.selectionPriority()));
        }
        Collections.shuffle(result, new java.util.Random(random.nextLong()));
        if (!LEGACY_JIGSAW_PRIORITY && result.size() > 1) {
            result.sort((a, b) -> Integer.compare(b.selectionPriority(), a.selectionPriority()));
        }
        return result;
    }

    @Override
    public BoundingBox getBoundingBox(StructureTemplateManager manager,
            int posX, int posY, int posZ, Rotation rotation) {
        StructureTemplate template = getTemplate(manager);
        if (template == null) return new BoundingBox(posX, posY, posZ, posX, posY, posZ);
        return template.getBoundingBox(posX, posY, posZ, rotation);
    }

    private ProcessorList resolveProcessors() {
        if (!PROC_ENABLED) return null;
        return inlineProcessors != null ? inlineProcessors : ProcessorList.get(processorsId);
    }

    private boolean shouldSkipAir() {
        return legacy && !LEGACY_POOL_ELEMENTS;
    }

    @Override
    public void place(WorldGenLevel level, StructureTemplateManager manager,
            int posX, int posY, int posZ, Rotation rotation, Mirror mirror) {
        StructureTemplate template = getTemplate(manager);
        if (template == null) return;
        // 【#90】带 processor_list 放置（trail ruins 的 suspicious_gravel 就靠这个）
        template.placeInWorld(level, posX, posY, posZ, rotation, mirror, shouldSkipAir(),
                Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE,
                resolveProcessors());
    }

    /** 按区块裁剪的放置（见 {@link StructureTemplate#placeInWorld} 的裁剪说明）。 */
    @Override
    public void placeClipped(WorldGenLevel level, StructureTemplateManager manager,
            int posX, int posY, int posZ, Rotation rotation, Mirror mirror,
            int clipMinX, int clipMaxX, int clipMinZ, int clipMaxZ) {
        StructureTemplate template = getTemplate(manager);
        if (template == null) return;
        template.placeInWorld(level, posX, posY, posZ, rotation, mirror, shouldSkipAir(),
            clipMinX, clipMaxX, clipMinZ, clipMaxZ, resolveProcessors());
    }
}
