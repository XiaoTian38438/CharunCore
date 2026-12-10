package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.worldgen.WorldGenLevel;

import java.util.List;

public class StructureStart implements StructureStartLike {
    private final String structureId;
    private final int chunkX;
    private final int chunkZ;
    private final List<PoolElementStructurePiece> pieces;
    private int references;

    public StructureStart(String structureId, int chunkX, int chunkZ,
                          List<PoolElementStructurePiece> pieces) {
        this.structureId = structureId;
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.pieces = pieces;
        this.references = 0;
    }

    public String getStructureId() { return structureId; }
    public int getChunkX() { return chunkX; }
    public int getChunkZ() { return chunkZ; }
    public List<PoolElementStructurePiece> getPieces() { return pieces; }
    @Override public int getPieceCount() { return pieces != null ? pieces.size() : 0; }
    @Override public List<BoundingBox> getPieceBoxes() {
        if (pieces == null || pieces.isEmpty()) return List.of();
        List<BoundingBox> out = new java.util.ArrayList<>(pieces.size());
        for (PoolElementStructurePiece p : pieces) out.add(p.getBoundingBox());
        return out;
    }
    public int getReferences() { return references; }
    public void addReference() { references++; }

    public boolean isValid() { return pieces != null && !pieces.isEmpty(); }

    public BoundingBox getBoundingBox() {
        if (pieces == null || pieces.isEmpty()) return null;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (PoolElementStructurePiece p : pieces) {
            BoundingBox bb = p.getBoundingBox();
            minX = Math.min(minX, bb.minX); maxX = Math.max(maxX, bb.maxX);
            minY = Math.min(minY, bb.minY); maxY = Math.max(maxY, bb.maxY);
            minZ = Math.min(minZ, bb.minZ); maxZ = Math.max(maxZ, bb.maxZ);
        }
        return new BoundingBox(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /**
     * 在指定区块内放置与该区块相交的分件。
     *
     * <p>【Bug 修复】原实现对每个相交区块都重放**整个** piece。多数模板重复放置无害
     * （写同样的方块），但对"纯 jigsaw 连接板"是致命的：{@code pillager_outpost/feature_plate}
     * 是 16x4x32 / 2032 air + 16 jigsaw，而 {@code StructureTemplate} 的 jigsaw 分支会
     * <b>无条件 setBlock(...,0)</b>；该 plate 的 jigsaw 挂点与兄弟 piece（cage/tent/logs）的
     * 实心方块<b>实测重叠 9 处</b>。后放的连接板把先放好的笼子/帐篷/木堆清成空气，
     * 表现为"piece 有实心方块但世界里全空"（实测 31 个 piece 里 13 个被清空）。
     *
     * <p>修复方式对齐原版 {@code StructurePiece.placeInChunk} 语义：**按当前区块裁剪**，
     * 每个区块只写落在自己范围内的那部分方块。这样每块方块恰好被写一次，
     * 既不重复覆盖兄弟 piece，也不会丢块。
     *
     * <p>【实测对照】用 {@code ClipIntegrityProbe} 在 village_taiga 锚点 (38,-15) 上，
     * 以三种生成次序量差分方块数：
     * <pre>
     *   口径                裁剪版(本实现)   去重版(每piece只放一次)
     *   按bbox行序(仿审查)        5973             5321
     *   外扩1圈(仿真实加载)       5973             5375
     *   仅bbox内区块              5973             5375
     * </pre>
     * 裁剪版三种次序**完全一致**(5973)，说明落位与区块生成顺序无关 —— 这正是正确行为；
     * 去重版随次序漂移且少放约 600 块(3x3 写入窗口外的部分被丢)。
     *
     * <p>另注：审查器报出的"落位方块"是 {@code stat[4]=max(placed)}，而 120 个锚点里
     * village 实例只有 1 个；早期误把两次审查该值的差异(6376 vs 5027)当成回退，
     * 实为两次抽样命中的<b>不同村庄实例</b>，不可比。同锚点对照才是有效口径。
     */
    public void placeInChunk(WorldGenLevel level, StructureTemplateManager manager, int chunkX, int chunkZ) {
        int chunkMinX = chunkX << 4;
        int chunkMinZ = chunkZ << 4;
        int chunkMaxX = chunkMinX + 15;
        int chunkMaxZ = chunkMinZ + 15;
        for (PoolElementStructurePiece piece : pieces) {
            BoundingBox bb = piece.getBoundingBox();
            if (bb.maxX < chunkMinX || bb.minX > chunkMaxX) continue;
            if (bb.maxZ < chunkMinZ || bb.minZ > chunkMaxZ) continue;
            piece.placeClipped(level, manager, chunkMinX, chunkMaxX, chunkMinZ, chunkMaxZ);
        }
    }
}
