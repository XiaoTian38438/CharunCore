package com.CharunCore.server.worldgen;

import com.CharunCore.server.worldgen.structure2.Mirror;
import com.CharunCore.server.worldgen.structure2.Rotation;
import com.CharunCore.server.worldgen.structure2.StructureTemplate;
import com.CharunCore.server.world.chunk.Chunk;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class WorldGenLevel {

    public static final int WRITE_RADIUS = 1;

    private final int centerCX;
    private final int centerCZ;
    private final Map<Long, Chunk> window;
    private final long seed;
    private final int seaLevel;
    private final int minY;
    private final int height;

    /** 结构 data markers（structure_block 方块, 含 metadata）——生成完成后由
     *  StructureMarkerProcessor 统一处理（Chest→战利品 / Sentry→潜影贝 / Elytra→鞘翅）。 */
    private final List<StructureTemplate.DataMarker>
        dataMarkers = new ArrayList<>();

    /** 结构自带生物（模板 entities 列表）——生成完成后统一 flush 到 EntityManager。
     *  equipment 为 6 槽物品 id [mainhand, offhand, feet, legs, chest, head]（0=空），
     *  可为 null。Bug38: 旧实现只带名字，模板里的盔甲/手持物全丢。 */
    public record PendingEntity(double x, double y, double z, String name, int[] equipment) {}

    private final List<PendingEntity> pendingEntities = new ArrayList<>();

    public void addPendingEntity(double x, double y, double z, String name) {
        addPendingEntity(x, y, z, name, null);
    }

    public void addPendingEntity(double x, double y, double z, String name, int[] equipment) {
        pendingEntities.add(new PendingEntity(x, y, z, name,
                equipment == null ? null : equipment.clone()));
    }

    public List<PendingEntity> getPendingEntities() {
        return pendingEntities;
    }

    public WorldGenLevel(int centerCX, int centerCZ, Map<Long, Chunk> window,
                         long seed, int seaLevel, int minY, int height) {
        this.centerCX = centerCX;
        this.centerCZ = centerCZ;
        this.window = window;
        this.seed = seed;
        this.seaLevel = seaLevel;
        this.minY = minY;
        this.height = height;
    }

    public void addDataMarker(int x, int y, int z, String metadata,
                              Rotation rotation,
                              Mirror mirror) {
        dataMarkers.add(new StructureTemplate.DataMarker(
            x, y, z, metadata, rotation, mirror));
    }

    public List<StructureTemplate.DataMarker>
        getDataMarkers() {
        return dataMarkers;
    }

    private static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    public Chunk getChunkByCoord(int cx, int cz) {
        Chunk c = window.get(chunkKey(cx, cz));
        if (c == null) {
            throw new IllegalStateException("Requested chunk (" + cx + "," + cz
                + ") unavailable during world generation");
        }
        return c;
    }

    public Chunk getChunk(int absBlockX, int absBlockZ) {
        return getChunkByCoord(absBlockX >> 4, absBlockZ >> 4);
    }

    public boolean ensureCanWrite(int absBlockX, int absBlockZ) {
        int cx = absBlockX >> 4;
        int cz = absBlockZ >> 4;
        return Math.abs(cx - centerCX) <= WRITE_RADIUS
            && Math.abs(cz - centerCZ) <= WRITE_RADIUS;
    }

    /**
     * ★★★【#181】结构落块的"只写当前区块"模式。
     *
     * <p>特征（树/草）需要 `WRITE_RADIUS=1`：树冠/大蕨确实会跨到隔壁区块，而隔壁那份
     * 按原版是**同一批特征**写出来的。但**结构**不是：原版 `StructureStart.placeInChunk`
     * 只写 chunk 与分件包围盒的交集；写进邻居区块的方块会在邻居自己生成时被地形覆盖/丢弃。
     *
     * <p>实测症状（下界要塞）：分件几何与原版**完全一致**（44 件、包围盒逐值相同），
     * 但世界里"走廊互不连接、整体残缺" —— 因为要塞跨度 ~11×7 区块，
     * 一旦允许写 ±1 区块，邻块里那部分方块就会丢。
     */
    private boolean clipToCenterChunk = false;

    public void beginStructureWrite() { clipToCenterChunk = true; }

    public void endStructureWrite() { clipToCenterChunk = false; }

    /** 【#181 红测】`-Dcharun.legacyStructWrite=true`：恢复"结构可以写 ±1 区块"。 */
    public static final boolean LEGACY_STRUCT_WRITE =
        Boolean.getBoolean("charun.legacyStructWrite");

    private boolean trackWrites = false;
    private int wMinX, wMinY, wMinZ, wMaxX, wMaxY, wMaxZ;

    public void resetWriteBounds() {
        trackWrites = true;
        wMinX = wMinY = wMinZ = Integer.MAX_VALUE;
        wMaxX = wMaxY = wMaxZ = Integer.MIN_VALUE;
    }

    public int[] consumeWriteBounds() {
        trackWrites = false;
        if (wMinX > wMaxX) return null;
        return new int[]{wMinX, wMinY, wMinZ, wMaxX, wMaxY, wMaxZ};
    }

    public boolean setBlock(int absX, int y, int absZ, int stateId) {
        if (clipToCenterChunk && !LEGACY_STRUCT_WRITE
                && ((absX >> 4) != centerCX || (absZ >> 4) != centerCZ)) {
            return false;
        }
        if (!ensureCanWrite(absX, absZ)) return false;
        Chunk c = getChunk(absX, absZ);
        int rx = absX & 15;
        int rz = absZ & 15;
        c.setBlock(rx, y, rz, stateId);
        if (trackWrites) {
            if (absX < wMinX) wMinX = absX; if (absX > wMaxX) wMaxX = absX;
            if (y < wMinY) wMinY = y; if (y > wMaxY) wMaxY = y;
            if (absZ < wMinZ) wMinZ = absZ; if (absZ > wMaxZ) wMaxZ = absZ;
        }
        return true;
    }

    public void setBlockEntity(int absX, int y, int absZ, org.cloudburstmc.nbt.NbtMap nbt) {
        if (!ensureCanWrite(absX, absZ)) return;
        Chunk c = getChunk(absX, absZ);
        int rx = absX & 15;
        int rz = absZ & 15;
        c.setBlockEntity(rx, y, rz, nbt);
    }

    public int getBlock(int absX, int y, int absZ) {
        int cx = absX >> 4;
        int cz = absZ >> 4;
        Chunk c = window.get(chunkKey(cx, cz));
        if (c == null) return 0;
        int rx = absX & 15;
        int rz = absZ & 15;
        return c.getBlock(rx, y, rz);
    }

    /**
     * 原版 {@code LevelAccessor.scheduleTick(BlockPos, Fluid, int)} 的等价物。
     *
     * <p>世界生成期没有真实 tick 队列，但真值侧（原版）在晶洞裂纹分支里会对相邻流体
     * 调这个方法。其效果只是「让该流体下一 tick 重算」，<b>不改变当前方块</b>，
     * 因此在离线生成里可安全地视为 no-op —— 关键是它<em>不是</em>写空气。
     *
     * <p>本方法保留为显式入口，避免后续再把「调度流体刻」误译成「清掉流体」。
     */
    public void scheduleFluidTick(int absX, int y, int absZ) {
        // 无 tick 队列：语义上无当前 tick 的可见效果。显式留空以免被误当作写方块。
    }

    public int getHeight(int absBlockX, int absBlockZ) {
        Chunk c = getChunk(absBlockX, absBlockZ);
        int rx = absBlockX & 15;
        int rz = absBlockZ & 15;
        int[] hm = c.getHeightmapWorldSurface();
        return hm[rz * 16 + rx];
    }

    public long getSeed() { return seed; }
    public int getMinY() { return minY; }
    public int getHeight() { return height; }
    public int getSeaLevel() { return seaLevel; }
    public int getCenterCX() { return centerCX; }
    public int getCenterCZ() { return centerCZ; }

    public Map<Long, Chunk> getWindow() { return window; }

    public static long key(int cx, int cz) { return chunkKey(cx, cz); }
}
