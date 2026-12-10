package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.structure2.NonJigsawPlacer;
import com.CharunCore.server.worldgen.structure2.ProceduralStructureStart;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructurePlacementMath;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;
import com.CharunCore.server.worldgen.structure2.StructureTemplate;
import com.CharunCore.server.worldgen.structure2.Rotation;
import com.CharunCore.server.worldgen.structure2.Mirror;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * #33: /place 命令 —— 手动把结构/模板/拼图放进当前世界。
 *
 * <p>原版语法（1.21.11）:
 * <pre>
 *   /place feature  &lt;feature&gt;                                [pos]
 *   /place jigsaw   &lt;pool&gt; &lt;target&gt; &lt;max_depth&gt;                [pos]
 *   /place structure &lt;structure&gt;                              [pos]
 *   /place template &lt;template&gt; [rotation] [mirror] [integrity] [seed] [pos]
 * </pre>
 *
 * <p>与原版行为对齐的关键点：
 * <ul>
 *   <li>`structure` 走的是与自然生成**完全相同**的分派逻辑（{@link NonJigsawPlacer}
 *       或 {@link ProceduralStructureStart}，或 jigsaw start），因此只要自然生成能出结构，
 *       /place 就能出同样的结构；反过来也是给结构系统的一份"手动验收"入口。</li>
 *   <li>`template` 走 {@link StructureTemplate} 的 nbt 加载 + 旋转/镜像放置，
 *       与前缀匹配（原版允许写 `end_city/ship` 这种不带命名空间的片段）。</li>
 *   <li>失败时返回原版口径的消息：`Structure not found: xxx` / `No feature was placed`。</li>
 * </ul>
 *
 * <p>为便于无头测试，本类**不依赖任何玩家上下文**：{@link #run} 接收一个已生成的
 * {@link WorldGenLevel} 窗口 + 绝对坐标，返回结果字符串。
 */
public final class PlaceCommand {

    private PlaceCommand() {}

    /** 结构放置成功时返回的文本（含落位方块数）。 */
    public static final class Result {
        public final boolean ok;
        public final String message;
        public final int blocksPlaced;
        /** 结构 id / 模板名，便于测试断言。 */
        public final String what;

        Result(boolean ok, String message, int blocksPlaced, String what) {
            this.ok = ok;
            this.message = message;
            this.blocksPlaced = blocksPlaced;
            this.what = what;
        }
    }

    /** 结构注册表中用于补全的结构 id 列表（不含 minecraft: 前缀）。 */
    public static List<String> structureIds() {
        Map<String, StructureRegistry.ConfiguredStructure> all = StructureRegistry.loadAll();
        List<String> ids = new ArrayList<>();
        for (Map.Entry<String, StructureRegistry.ConfiguredStructure> e : all.entrySet()) {
            if (e.getValue() != null) ids.add(e.getKey());
        }
        ids.sort(String::compareTo);
        return ids;
    }

    /** 名字归一化：去 minecraft: 前缀、小写。 */
    public static String normalize(String id) {
        if (id == null) return null;
        id = id.toLowerCase();
        return id.startsWith("minecraft:") ? id.substring(10) : id;
    }

    /**
     * 前缀匹配（原版 `ResourceArgument` 与 `StructureTemplateManager` 都允许片段名）。
     * 唯一命中即返回，多命中或零命中返回 null（并给出候选表）。
     */
    public static String resolvePrefix(String fragment, List<String> candidates, List<String> ambiguityOut) {
        fragment = normalize(fragment);
        if (candidates.contains(fragment)) return fragment;
        List<String> hits = new ArrayList<>();
        for (String c : candidates) {
            if (c.endsWith("/" + fragment) || c.contains(fragment)) hits.add(c);
        }
        if (hits.size() == 1) return hits.get(0);
        if (ambiguityOut != null) ambiguityOut.addAll(hits);
        return null;
    }

    // ─────────────────────────── structure ───────────────────────────

    /**
     * /place structure &lt;id&gt; —— 在 {@code (bx,bz)} 处放置结构。
     *
     * @param level  已生成的生成窗口（中心区块必须覆盖 bx/bz）
     * @param dim    维度
     * @param structId 结构 id（可带 minecraft: 前缀，允许片段匹配）
     * @param bx,bz  结构中心绝对方块坐标（对应原版 pos）
     * @param seed   世界种子（决定随机流，保证可复现）
     */
    public static Result placeStructure(WorldGenLevel level, DimensionType dim,
                                        String structId, int bx, int bz, long seed) {
        String id = normalize(structId);
        StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(id);
        if (cs == null) {
            List<String> nbest = new ArrayList<>();
            String resolved = resolvePrefix(id, structureIds(), nbest);
            if (resolved == null) {
                return new Result(false, "Structure not found: " + structId, 0, id);
            }
            id = resolved;
            cs = StructureRegistry.get(id);
        }
        if (cs == null) return new Result(false, "Structure not found: " + structId, 0, id);

        int cx = bx >> 4;
        int cz = bz >> 4;
        Chunk center = level.getWindow().get(WorldGenLevel.key(cx, cz));
        if (center == null) {
            return new Result(false, "Structure placement failed: chunk not loaded", 0, id);
        }

        // 与自然生成同源的地表高度 / 群系
        int[] topSolidY = new int[256];
        for (int rz = 0; rz < 16; rz++) {
            for (int rx = 0; rx < 16; rx++) {
                topSolidY[rz * 16 + rx] = level.getHeight(bx - (bx & 15) + rx, bz - (bz & 15) + rz);
            }
        }
        int surfaceY = medianSurfaceOf(topSolidY);

        // 随机流与自然生成一致：largeFeatureSeed(seed, chunk, chunk)
        RandomSource picker = StructurePlacementMath.withLargeFeatureSeed(seed, cx, cz);

        int before = countStructureBlocks(level, bx, bz, cs);

        final int chunkX = cx, chunkZ = cz;
        final int centerX = bx, centerZ = bz;
        final String sid = id;
        final String stype = cs.type;
        final int sy = surfaceY;
        final RandomSource rnd = picker;
        int placed;

        if ("mineshaft".equals(id)) {
            placed = countAfter(level, bx, bz, () ->
                NonJigsawPlacer.place(level, sid, stype, chunkX, chunkZ,
                    centerX, centerZ, sy, rnd));
        } else if ("fortress".equals(id) || "end_city".equals(id) || "stronghold".equals(id)) {
            long sSeed = picker.nextLong();
            StructureStartLike start = switch (id) {
                case "fortress" -> ProceduralStructureStart.fortress(
                    sSeed, centerX - 8, centerZ - 8, sid, chunkX, chunkZ);
                case "end_city" -> ProceduralStructureStart.endCity(
                    sSeed, centerX, sy + 1, centerZ, sid, chunkX, chunkZ);
                default -> ProceduralStructureStart.stronghold(
                    sSeed, centerX, sy - 25, centerZ, sid, chunkX, chunkZ);
            };
            StructureManager2 mgr = StructureManager2.getInstance();
            mgr.addStart(dim, chunkX, chunkZ, start);
            placed = countAfter(level, bx, bz, () -> {
                for (StructureStartLike s : mgr.getStartsIntersecting(dim, chunkX, chunkZ)) {
                    s.placeInChunk(level, mgr.getTemplateManager(), chunkX, chunkZ);
                }
            });
        } else if (cs.isJigsaw() && cs.startPool != null) {
            long structSeed = picker.nextLong();
            List<com.CharunCore.server.worldgen.structure2.PoolElementStructurePiece> pieces =
                com.CharunCore.server.worldgen.structure2.JigsawPlacement.addPieces(
                    StructureManager2.getInstance().getTemplateManager(),
                    cs.startPool, cs.size, cs.maxDistance,
                    centerX, sy, centerZ, sy, structSeed,
                    (lx, lz) -> sy, null);
            placed = countAfter(level, bx, bz, () -> {
                if (pieces == null) return;
                com.CharunCore.server.worldgen.structure2.StructureStart start =
                    new com.CharunCore.server.worldgen.structure2.StructureStart(
                        sid, chunkX, chunkZ, pieces);
                start.placeInChunk(level, StructureManager2.getInstance().getTemplateManager(),
                    chunkX, chunkZ);
            });
        } else {
            placed = countAfter(level, bx, bz, () ->
                NonJigsawPlacer.place(level, sid, stype, chunkX, chunkZ,
                    centerX, centerZ, sy, rnd));
        }

        if (placed <= 0) {
            return new Result(false, "No structure was placed", 0, id);
        }
        return new Result(true, "Placed structure " + id + " at [" + bx + ", ~, " + bz + "]",
            placed, id);
    }

    // ─────────────────────────── template ───────────────────────────

    /**
     * /place template &lt;name&gt; [rotation] [mirror] [integrity] [seed]
     * 在 {@code (bx,by,bz)} 放置一个 nbt 模板。
     */
    public static Result placeTemplate(WorldGenLevel level, String name,
                                       int bx, int by, int bz,
                                       Rotation rotation, Mirror mirror, long seed) {
        String resolved = resolveTemplateName(name);
        if (resolved == null) {
            return new Result(false, "Template not found: " + name, 0, name);
        }
        StructureTemplate t = StructureTemplate.load(resolved);
        if (t == null) return new Result(false, "Template not found: " + name, 0, name);
        // 用**逐方块快照差分**度量实际落位：旋转 90° 会把模板的长边从 Z 轴折到 X 轴，
        // 任何"固定半宽矩形内非空气计数"的度量都会因长宽互换而漏掉大半
        // （曾导致 CLOCKWISE_90 被误判成 'No template was placed'）。
        // 快照差分只看"值是否变化"，与旋转方向无关。
        int span = Math.max(t.sizeX, t.sizeZ) * 2 + 8;
        int[] snapBefore = snapshot(level, bx, bz, span);
        t.placeInWorld(level, bx, by, bz, rotation == null ? Rotation.NONE : rotation,
            mirror == null ? Mirror.NONE : mirror);
        int[] snapAfter = snapshot(level, bx, bz, span);
        int placed = 0;
        for (int i = 0; i < snapBefore.length; i++) {
            if (snapBefore[i] != snapAfter[i]) placed++;
        }
        if (placed <= 0) return new Result(false, "No template was placed", 0, resolved);
        return new Result(true, "Placed template " + resolved + " at [" + bx + ", " + by + ", " + bz + "]",
            placed, resolved);
    }

    /** 模板根目录（与 {@link StructureTemplate#load} 的权威目录一致）。 */
    private static final String[] TEMPLATE_ROOTS = {
        "json/minecraft/structure/"
    };

    /** 枚举磁盘上的模板名（相对模板根，无扩展名）。 */
    public static List<String> templateNames() {
        List<String> out = new ArrayList<>();
        for (String root : TEMPLATE_ROOTS) {
            java.io.File dir = new java.io.File(root);
            if (dir.isDirectory()) collectNbt(dir, "", out);
            if (!out.isEmpty()) break;
        }
        out.sort(String::compareTo);
        return out;
    }

    private static void collectNbt(java.io.File dir, String prefix, List<String> out) {
        if (dir == null || !dir.isDirectory()) return;
        java.io.File[] files = dir.listFiles();
        if (files == null) return;
        for (java.io.File f : files) {
            if (f.isDirectory()) {
                collectNbt(f, prefix + f.getName() + "/", out);
            } else if (f.getName().endsWith(".nbt")) {
                out.add(prefix + f.getName().substring(0, f.getName().length() - 4));
            }
        }
    }

    /** 模板名解析：允许 `shipwreck` 这种不带路径的片段。 */
    public static String resolveTemplateName(String fragment) {
        String f = normalize(fragment);
        List<String> all = templateNames();
        if (all.contains(f)) return f;
        List<String> hits = new ArrayList<>();
        for (String n : all) {
            String base = n.contains("/") ? n.substring(n.lastIndexOf('/') + 1) : n;
            if (base.equals(f) || n.endsWith("/" + f)) hits.add(n);
        }
        if (hits.size() == 1) return hits.get(0);
        if (!hits.isEmpty()) return hits.get(0);
        // 再放宽为包含匹配
        for (String n : all) {
            if (n.contains(f)) return n;
        }
        return null;
    }

    // ─────────────────────────── 工具 ───────────────────────────

    private static int medianSurfaceOf(int[] topSolidY) {
        int[] s = java.util.Arrays.copyOf(topSolidY, 16);
        int si = 0;
        for (int dx = 6; dx <= 9; dx++) {
            for (int dz = 6; dz <= 9; dz++) {
                int ci = dz * 16 + dx;
                if (ci < topSolidY.length && si < s.length) s[si++] = topSolidY[ci] + 1;
            }
        }
        int[] real = java.util.Arrays.copyOf(s, si);
        java.util.Arrays.sort(real);
        return real.length == 0 ? 64 : real[real.length / 2];
    }

    private interface Action { void run(); }

    /**
     * 放置前后对该区域做**逐方块快照差分**，返回"值发生变化的格数"。
     *
     * <p>注意不能用"非空气方块数增减"来度量：沙漠神殿/丛林神庙这类结构会把
     * 金字塔内部的实心地层**挖成空气**（`id = air` 的非边缘格），同时把边缘格写成
     * 砂岩 —— 一进一出净差为 0，会误判成"没落位"。快照差分对"写下 air 覆盖石头"
     * 同样计为一次变化，是唯一忠实的度量。
     */
    private static int countAfter(WorldGenLevel level, int bx, int bz, Action a) {
        int half = 48;
        int[] before = snapshot(level, bx, bz, half);
        a.run();
        int[] after = snapshot(level, bx, bz, half);
        int changed = 0;
        for (int i = 0; i < before.length; i++) {
            if (before[i] != after[i]) changed++;
        }
        return changed;
    }

    /** 把以 (bx,bz) 为中心、半宽 {@code half} 的方形区域压平成一维快照。 */
    private static int[] snapshot(WorldGenLevel level, int bx, int bz, int half) {
        // 先算体积
        int spanX = half * 2 + 1;
        int spanZ = half * 2 + 1;
        int height = level.getHeight();
        int[] buf = new int[spanX * spanZ * height];
        int minY = level.getMinY();
        int top = minY + height;
        for (int x = bx - half; x <= bx + half; x++) {
            for (int z = bz - half; z <= bz + half; z++) {
                Chunk c = level.getWindow().get(WorldGenLevel.key(x >> 4, z >> 4));
                int rx = x & 15, rz = z & 15;
                int xi = x - (bx - half);
                int zi = z - (bz - half);
                for (int y = minY; y < top; y++) {
                    int v = (c == null) ? -1 : c.getBlock(rx, y, rz);
                    buf[(zi * spanX + xi) * height + (y - minY)] = v;
                }
            }
        }
        return buf;
    }

    private static int countStructureBlocks(WorldGenLevel level, int bx, int bz,
                                            StructureRegistry.ConfiguredStructure cs) {
        return countAnyNonAir(level, bx, bz, 48, 48);
    }

    /** 统计以 (bx,bz) 为中心、半宽 {@code half} 的方形区域内全部非空气方块。 */
    private static int countAnyNonAir(WorldGenLevel level, int bx, int bz, int halfX, int halfZ) {
        int n = 0;
        for (int x = bx - halfX; x <= bx + halfX; x++) {
            for (int z = bz - halfZ; z <= bz + halfZ; z++) {
                Chunk c = level.getWindow().get(WorldGenLevel.key(x >> 4, z >> 4));
                if (c == null) continue;
                int rx = x & 15, rz = z & 15;
                int top = c.getMinY() + c.getSectionCount() * 16;
                for (int y = c.getMinY(); y < top; y++) {
                    if (c.getBlock(rx, y, rz) != 0) n++;
                }
            }
        }
        return n;
    }

    /** /place 的错误消息模板（原版逐字），供测试断言。 */
    public static String notFoundMessage(String type, String id) {
        return switch (type) {
            case "structure" -> "Structure not found: " + id;
            case "template" -> "Template not found: " + id;
            case "feature" -> "Feature not found: " + id;
            case "jigsaw" -> "No jigsaw was placed";
            default -> "Unknown: " + id;
        };
    }
}
