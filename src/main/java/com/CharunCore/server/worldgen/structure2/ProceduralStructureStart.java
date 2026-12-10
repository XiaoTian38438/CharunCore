package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.worldgen.WorldGenLevel;

import java.util.ArrayList;
import java.util.List;

/**
 * 过程化结构（NetherFortressPieces / EndCityPieces）的 StructureStartLike 适配：
 * 中央注册一次，跨区块按包围盒重复构建（WorldGenLevel 窗口外写入自动跳过）。
 */
public final class ProceduralStructureStart implements StructureStartLike {

    private final String structureId;
    private final int chunkX;
    private final int chunkZ;
    private final List<BuildablePiece> pieces;
    private BoundingBox totalBox;

    private ProceduralStructureStart(String structureId, int chunkX, int chunkZ,
                                     List<BuildablePiece> pieces) {
        this.structureId = structureId;
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.pieces = pieces;
    }

    /**
     * 下界要塞（原版 {@code NetherFortressStructure} / {@code fhv} + {@code fhu}）。
     *
     * <p>★★【#31 修复】随机源必须按原版重建，与 {@link #mineshaft} 同理：
     * 原版 {@code fhv.a(ffo.a)} 用 {@code ctx.random()} = {@code GenerationContext.createRandom}
     * = {@code new evp(new eur(0L)).c(levelSeed, cx, cz)}，起点
     * {@code new BlockPos(chunkPos.getMinBlockX()+2, 64, chunkPos.getMinBlockZ()+2)}。
     * 旧实现拿结构选择随机流的 {@code picker.nextLong()} 当种子 ⇒ 布局与世界种子/坐标
     * 的对应关系全错（实测同一锚点 (100,-50) seed=1234567：原版 44 件 / 旧实现 94 件）。
     *
     * @param levelSeed    世界种子（原版 {@code ChunkGeneratorStructureState.getLevelSeed()}）
     * @param anchorChunkX 锚点区块 X（{@code isStructureChunk} 为真者）
     * @param anchorChunkZ 锚点区块 Z
     */
    /** 【#181 对拍】只返回分件列表（不包 start），供与原版 harness 比件数/包围盒。 */
    public static List<NetherFortressPieces.Piece> fortressPiecesForTest(
            long levelSeed, int anchorChunkX, int anchorChunkZ) {
        WorldgenRandom rng = new WorldgenRandom(new LegacyRandomSource(0L));
        rng.setLargeFeatureSeed(levelSeed, anchorChunkX, anchorChunkZ);
        return NetherFortressPieces.generate(rng,
            (anchorChunkX << 4) + 2, (anchorChunkZ << 4) + 2);
    }

    public static ProceduralStructureStart fortress(long levelSeed, int anchorChunkX, int anchorChunkZ,
                                                    String id, int chunkX, int chunkZ) {
        WorldgenRandom rng = new WorldgenRandom(new LegacyRandomSource(0L));
        rng.setLargeFeatureSeed(levelSeed, anchorChunkX, anchorChunkZ);
        List<NetherFortressPieces.Piece> fp = NetherFortressPieces.generate(rng,
            (anchorChunkX << 4) + 2, (anchorChunkZ << 4) + 2);
        List<BuildablePiece> refs = new ArrayList<>();
        for (NetherFortressPieces.Piece p : fp) {
            refs.add(new BuildablePiece() {
                @Override public BoundingBox box() { return p.box; }
                @Override public void build(WorldGenLevel level) {
                    p.build(level, new LegacyRandomSource(
                        ((long) level.getCenterCX() * 341873128712L)
                            ^ ((long) level.getCenterCZ() * 132897987541L)));
                }
            });
        }
        return new ProceduralStructureStart(id, chunkX, chunkZ, refs);
    }

    public static ProceduralStructureStart endCity(long structureSeed, int startBlockX, int startY,
                                                   int startBlockZ, String id, int chunkX, int chunkZ) {
        List<EndCityPieces.CityPiece> cp = EndCityPieces.generate(structureSeed,
            startBlockX, startY, startBlockZ);
        List<BuildablePiece> refs = new ArrayList<>(cp);
        return new ProceduralStructureStart(id, chunkX, chunkZ, refs);
    }

    public static ProceduralStructureStart endCity(com.CharunCore.server.world.gen.RandomSource rnd,
                                                   Rotation rot, int startBlockX, int startY,
                                                   int startBlockZ, String id, int chunkX, int chunkZ) {
        List<EndCityPieces.CityPiece> cp = EndCityPieces.generate(rnd, rot, startBlockX, startY, startBlockZ);
        List<BuildablePiece> refs = new ArrayList<>(cp);
        return new ProceduralStructureStart(id, chunkX, chunkZ, refs);
    }

    /** Bug27: 主世界要塞（原版 StrongholdPieces 分件系统）。 */
    public static ProceduralStructureStart stronghold(long structureSeed, int startX, int startY,
                                                      int startZ, String id, int chunkX, int chunkZ) {
        List<StrongholdPieces.Piece> sp = StrongholdPieces.generate(structureSeed,
            startX, startY, startZ);
        return wrapStronghold(sp, id, chunkX, chunkZ);
    }

    public static ProceduralStructureStart strongholdFromLevelSeed(long levelSeed, String id, int chunkX, int chunkZ) {
        List<StrongholdPieces.Piece> sp = StrongholdPieces.generateFromLevelSeed(levelSeed, chunkX, chunkZ);
        return wrapStronghold(sp, id, chunkX, chunkZ);
    }

    private static ProceduralStructureStart wrapStronghold(List<StrongholdPieces.Piece> sp, String id, int chunkX, int chunkZ) {
        List<BuildablePiece> refs = new ArrayList<>();
        for (StrongholdPieces.Piece p : sp) {
            refs.add(new BuildablePiece() {
                @Override public BoundingBox box() { return p.box; }
                @Override public void build(WorldGenLevel level) {
                    p.build(level, new LegacyRandomSource(
                        level.getSeed() ^ ((long) level.getCenterCX() * 341873128712L)
                            ^ ((long) level.getCenterCZ() * 132897987541L)));
                }
            });
        }
        return new ProceduralStructureStart(id, chunkX, chunkZ, refs);
    }

    /**
     * 废弃矿井分件系统（原版 {@code MineshaftPieces}，混淆 {@code fhs}）。
     *
     * <p>★★ <b>种子必须按原版重建</b>：原版在
     * {@code ChunkGenerator.createStructures}（{@code eqg.a(dxk,jw,eqf,eqh,dvu,jr,eve,fjr,amt,jd)}，
     * 字节码 190-224）里为**每个锚点区块**新建一个随机源：
     * <pre>
     *   WorldgenRandom r = new evp(new eur(0L));
     *   r.c(levelSeed, chunkPos.h, chunkPos.i);      // evp.c(JII)
     * </pre>
     * 然后 {@code GenerationContext.createRandom} 内部同样再建一个
     * {@code evp(new eur(0L)).c(seed, cx, cz)}（{@code ffo$a.a(JLdvu;)Levp;} 字节码已确认），
     * 房间起点是 {@code chunkPos.getBlockX(2)/getBlockZ(2)} = {@code ax*16 + 2}。
     *
     * <p>★ 旧实现用「结构选择随机流的 {@code picker.nextLong()}」当种子，与上式的
     * {@code (cx*a ^ cz*b ^ seed)} 混合完全不同 —— 实测同一锚点 (-4,1)：
     * 原版 **158 件** / 包围盒 X[-110..-1] Y[-14..6] Z[-68..100]，
     * 旧实现 **57 件** / X[-79..-8] Y[18..27] Z[-63..87]。
     * 这正是「矿井只有真值 ~20%」的主因。
     *
     * @param levelSeed 世界种子（原版 {@code ChunkGeneratorStructureState.getLevelSeed()}）
     * @param anchorChunkX 锚点区块 X（= {@code isStructureChunk} 为真的那个区块）
     * @param anchorChunkZ 锚点区块 Z
     */
    /** 【#139 红测】`-Dcharun.noMinePreamble=true`：恢复"不抽 `findGenerationPoint` 开头那次 nextDouble`"。 */
    public static final boolean NO_MINE_PREAMBLE =
        Boolean.parseBoolean(System.getProperty("charun.noMinePreamble", "false"));

    public static ProceduralStructureStart mineshaft(long levelSeed, int anchorChunkX, int anchorChunkZ,
                                                     boolean mesa, String id, int chunkX, int chunkZ) {
        // ★ 诊断开关 -Dcharun.mineSeed=legacy：还原"用结构选择流 picker.nextLong() 当种子"的
        //   旧行为（实测与真值档更接近，但与 1.21.11 jar 算法不符）。仅供 A/B 度量用。
        WorldgenRandom rng;
        if ("legacy".equals(System.getProperty("charun.mineSeed", ""))) {
            WorldgenRandom picker = new WorldgenRandom(new LegacyRandomSource(0L));
            picker.setLargeFeatureSeed(levelSeed, anchorChunkX, anchorChunkZ);
            picker.nextInt(2);
            rng = new WorldgenRandom(new LegacyRandomSource(0L));
            rng.setSeed(picker.nextLong());
        } else {
            rng = new WorldgenRandom(new LegacyRandomSource(0L));
            rng.setLargeFeatureSeed(levelSeed, anchorChunkX, anchorChunkZ);
        }
        // ★★★【#139】原版 `fht.a(ffo$a)`（MineshaftStructure.findGenerationPoint）的**第一条指令**
        //   就是 `ctx.random().nextDouble()` 并把结果丢弃（`evp.j()` + `pop2`）：
        //   <pre>
        //     0: aload_1; invokevirtual ffo$a.f()   // ctx.random()
        //     4: invokevirtual evp.j()              // nextDouble()
        //     7: pop2                               // 丢弃（但消耗 2 次 LCG 抽取）
        //   </pre>
        //   ⇒ 房间、分件树、`StructurePiecesBuilder.move` 全部在这 **2 次抽取之后**才跑。
        //   旧实现漏了这一步 ⇒ 整棵树与 `move` 的随机流整体错位：实测同一锚点 (-6,-9)
        //   我方包围盒 Y[24..46]，真值世界里同一个结构在 y≈0..15（偏高 31 格）。
        //   红测 `-Dcharun.noMinePreamble=true` 恢复"不抽那一次 nextDouble"。
        if (!NO_MINE_PREAMBLE) rng.nextDouble();
        MineshaftPieces.anchorKey = anchorChunkX + "," + anchorChunkZ;
        List<MineshaftPieces.Piece> mp = MineshaftPieces.generate(rng,
            (anchorChunkX << 4) + 2, (anchorChunkZ << 4) + 2, mesa);
        List<BuildablePiece> refs = new ArrayList<>(mp);
        return new ProceduralStructureStart(id, chunkX, chunkZ, refs);
    }

    @Override public String getStructureId() { return structureId; }
    @Override public int getChunkX() { return chunkX; }
    @Override public int getChunkZ() { return chunkZ; }
    @Override public boolean isValid() { return !pieces.isEmpty(); }
    @Override public int getPieceCount() { return pieces.size(); }
    @Override public List<BoundingBox> getPieceBoxes() {
        List<BoundingBox> out = new ArrayList<>(pieces.size());
        for (BuildablePiece p : pieces) out.add(p.box());
        return out;
    }

    @Override public BoundingBox getBoundingBox() {
        if (totalBox == null) {
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (BuildablePiece p : pieces) {
                BoundingBox bb = p.box();
                minX = Math.min(minX, bb.minX); maxX = Math.max(maxX, bb.maxX);
                minY = Math.min(minY, bb.minY); maxY = Math.max(maxY, bb.maxY);
                minZ = Math.min(minZ, bb.minZ); maxZ = Math.max(maxZ, bb.maxZ);
            }
            totalBox = new BoundingBox(minX, minY, minZ, maxX, maxY, maxZ);
        }
        return totalBox;
    }

    @Override
    public void placeInChunk(WorldGenLevel level, StructureTemplateManager manager,
                             int chunkX, int chunkZ) {
        int chunkMinX = chunkX << 4, chunkMaxX = chunkMinX + 15;
        int chunkMinZ = chunkZ << 4, chunkMaxZ = chunkMinZ + 15;
        for (BuildablePiece p : pieces) {
            BoundingBox bb = p.box();
            if (bb.maxX < chunkMinX || bb.minX > chunkMaxX) continue;
            if (bb.maxZ < chunkMinZ || bb.minZ > chunkMaxZ) continue;
            p.build(level);
        }
    }
}
