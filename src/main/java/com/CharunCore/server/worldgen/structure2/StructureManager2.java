package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.WorldGenLevel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class StructureManager2 {

    private static final StructureManager2 INSTANCE = new StructureManager2();

    // 按维度分层存储：主世界/下界/末地结构互不干扰。
    // 曾共用一张 (chunkX,chunkZ) 表 → 下界/末地生成时命中主世界 start → 结构泄漏到错误维度。
    private final Map<DimensionType, Map<Long, List<StructureStartLike>>> chunkStarts =
            new java.util.EnumMap<>(DimensionType.class);
    private final StructureTemplateManager templateManager = StructureTemplateManager.getInstance();

    private final Map<DimensionType, java.util.Set<Long>> registeredAnchors =
            new java.util.EnumMap<>(DimensionType.class);
    private final Map<DimensionType, java.util.concurrent.ConcurrentHashMap<Long, java.util.concurrent.locks.ReentrantLock>> anchorLocks =
            new java.util.EnumMap<>(DimensionType.class);

    private StructureManager2() {
        for (DimensionType d : DimensionType.values()) {
            // ★★★【#160】区块是**多线程并发生成**的（`pumpChunkSends` 的 IO 线程池）：
            //   一个线程在 `addStart`，另一个线程在 `getStartsIntersecting` 里遍历 `.values()`
            //   ⇒ `ConcurrentModificationException`（实机 `/tp` 到新区域即触发，整个区块生成失败）。
            //   内层换成 `ConcurrentHashMap` + 快照遍历即可。
            chunkStarts.put(d, new java.util.concurrent.ConcurrentHashMap<>());
            registeredAnchors.put(d, java.util.concurrent.ConcurrentHashMap.newKeySet());
            anchorLocks.put(d, new java.util.concurrent.ConcurrentHashMap<>());
        }
    }

    public static StructureManager2 getInstance() {
        return INSTANCE;
    }

    public boolean isAnchorRegistered(DimensionType dim, int chunkX, int chunkZ) {
        return registeredAnchors.get(dim).contains(chunkKey(chunkX, chunkZ));
    }

    public void markAnchorRegistered(DimensionType dim, int chunkX, int chunkZ) {
        registeredAnchors.get(dim).add(chunkKey(chunkX, chunkZ));
    }

    public java.util.concurrent.locks.ReentrantLock lockForAnchor(DimensionType dim, int chunkX, int chunkZ) {
        return anchorLocks.get(dim).computeIfAbsent(chunkKey(chunkX, chunkZ),
                k -> new java.util.concurrent.locks.ReentrantLock());
    }

    public void clear() {
        for (Map<Long, List<StructureStartLike>> byChunk : chunkStarts.values()) byChunk.clear();
        for (java.util.Set<Long> s : registeredAnchors.values()) s.clear();
        for (var m : anchorLocks.values()) m.clear();
    }

    public List<StructureStartLike> getStartsForChunk(DimensionType dim, int chunkX, int chunkZ) {
        return chunkStarts.get(dim).getOrDefault(chunkKey(chunkX, chunkZ), new ArrayList<>());
    }

    /** 注册结构 start；同维度同 id 同中心区块去重（防区块重载后重复放置双份结构） */
    public void addStart(DimensionType dim, int chunkX, int chunkZ, StructureStartLike start) {
        List<StructureStartLike> list = chunkStarts.get(dim)
                .computeIfAbsent(chunkKey(chunkX, chunkZ),
                    k -> java.util.Collections.synchronizedList(new ArrayList<>()));
        for (StructureStartLike s : list) {
            if (s.getStructureId().equals(start.getStructureId())
                    && s.getChunkX() == start.getChunkX()
                    && s.getChunkZ() == start.getChunkZ()) {
                return;
            }
        }
        list.add(start);
    }

    public List<StructureStartLike> getStartsIntersecting(DimensionType dim, int chunkX, int chunkZ) {
        List<StructureStartLike> result = new ArrayList<>();
        int chunkMinX = chunkX << 4;
        int chunkMinZ = chunkZ << 4;
        int chunkMaxX = chunkMinX + 15;
        int chunkMaxZ = chunkMinZ + 15;
        // 快照遍历：外层 `.values()` 与内层 `List` 都可能被其他线程同时修改
        for (List<StructureStartLike> starts : new ArrayList<>(chunkStarts.get(dim).values())) {
            for (StructureStartLike start : new ArrayList<>(starts)) {
                BoundingBox bb = start.getBoundingBox();
                if (bb == null) continue;
                if (bb.maxX >= chunkMinX && bb.minX <= chunkMaxX
                    && bb.maxZ >= chunkMinZ && bb.minZ <= chunkMaxZ) {
                    result.add(start);
                }
            }
        }
        return result;
    }

    /**
     * 结构放置总开关。审查/诊断时打开可以拿到"只有地形+特征、没有结构"的基线区块，
     * 与正常区块逐方块相减即得纯结构方块(用于浮空/嵌入/没落位的精确判定)。
     */
    public static volatile boolean DISABLED = false;

    public void placeStructuresForChunk(WorldGenLevel level, DimensionType dim, int chunkX, int chunkZ) {
        if (DISABLED) return;
        List<StructureStartLike> starts = getStartsIntersecting(dim, chunkX, chunkZ);
        // ★★★【#181】结构只写**当前区块**（原版 `StructureStart.placeInChunk` 语义）。
        //   允许 ±1 区块会让跨区块分件把方块写进还没生成的邻居块 ⇒ 邻居生成时被地形覆盖
        //   ⇒ 实机"下界要塞不连接且不完全"（分件几何本身与原版逐值一致）。
        level.beginStructureWrite();
        com.CharunCore.server.world.chunk.Chunk targetChunk = null;
        try {
            targetChunk = level.getChunkByCoord(chunkX, chunkZ);
        } catch (Throwable ignored) {}
        try {
            for (StructureStartLike start : starts) {
                start.placeInChunk(level, templateManager, chunkX, chunkZ);
                if (targetChunk != null) {
                    recordStartToChunk(targetChunk, start);
                }
            }
        } finally {
            level.endStructureWrite();
        }
    }

    public static void recordStartToChunk(com.CharunCore.server.world.chunk.Chunk chunk, StructureStartLike start) {
        if (chunk == null || start == null || start.getStructureId() == null) return;
        BoundingBox bb = start.getBoundingBox();
        if (bb == null) return;
        List<BoundingBox> pbs = start.getPieceBoxes();
        List<int[]> flat = new ArrayList<>(pbs.size());
        for (BoundingBox pb : pbs) {
            flat.add(new int[]{pb.minX, pb.minY, pb.minZ, pb.maxX, pb.maxY, pb.maxZ});
        }
        chunk.addStructureSpan(new com.CharunCore.server.world.chunk.Chunk.StructureSpan(
            start.getStructureId(), bb.minX, bb.minY, bb.minZ, bb.maxX, bb.maxY, bb.maxZ, flat));
    }

    /** G1: 按原版 ChunkGenerator.getMobsAt 查询 (x,y,z) 处是否命中结构的 spawn_overrides。 */
    public static StructureRegistry.SpawnOverride resolveSpawnOverride(
            DimensionType dim, String category, int x, int y, int z) {
        if (Boolean.getBoolean("charun.legacySpawnOverrides")) return null;
        if (dim == null || category == null) return null;
        String cat = category.toLowerCase();
        com.CharunCore.server.world.chunk.Chunk c =
            com.CharunCore.server.world.WorldManager.getChunkCached(dim, x >> 4, z >> 4);
        if (c != null) {
            for (com.CharunCore.server.world.chunk.Chunk.StructureSpan sp : c.getStructureSpans()) {
                StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(sp.structId());
                if (cs == null || cs.spawnOverrides.isEmpty()) continue;
                StructureRegistry.SpawnOverride ov = cs.spawnOverrides.get(cat);
                if (ov == null) continue;
                boolean hit = ov.pieceBoundingBox ? sp.containsPiece(x, y, z) : sp.containsFull(x, y, z);
                if (hit) return ov;
            }
        }
        for (StructureStartLike start : getInstance().getStartsIntersecting(dim, x >> 4, z >> 4)) {
            StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(start.getStructureId());
            if (cs == null || cs.spawnOverrides.isEmpty()) continue;
            StructureRegistry.SpawnOverride ov = cs.spawnOverrides.get(cat);
            if (ov == null) continue;
            if (ov.pieceBoundingBox) {
                for (BoundingBox pb : start.getPieceBoxes()) {
                    if (pb.contains(x, y, z)) return ov;
                }
            } else {
                BoundingBox fb = start.getBoundingBox();
                if (fb != null && fb.contains(x, y, z)) return ov;
            }
        }
        return null;
    }

    private static long chunkKey(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    public StructureTemplateManager getTemplateManager() {
        return templateManager;
    }
}
