package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 与原版同种子存档逐方块对比(主世界 / 下界 / 末地)。
 *
 * 真值: tmp-truth/world (原版 1.21.11 Paper 服务端, level-seed=1234567,
 * level-type=normal, generate-structures=true, 区块 -32..31 三维度已生成)。
 *
 * 两侧都归一到本核心的方块状态 id 空间(名字 + Properties -> BlockStateHelper.getState),
 * 因此可以直接比 id; 报表同时给出"真值方块名 → 我们的方块名"的混淆计数, 便于定位缺失特性。
 *
 * 用法: java ... WorldgenParityAudit [dim=overworld|nether|end|all] [half=半径区块数]
 */
public final class WorldgenParityAudit {

    static final long SEED = 1234567L;
    static final String TRUTH = "tmp-truth/world";

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        String which = args.length > 0 ? args[0] : "overworld";
        int half = args.length > 1 ? parseOr(args[1], 8) : 8;

        if (which.equals("stats")) {
            stats(Integer.parseInt(args[1]));
            System.exit(0);
        }
        if (which.equals("stats")) {
            stats(half);
            System.exit(0);
        }
        if (which.equals("map")) {
            map(Integer.parseInt(args[1]), args[2], Integer.parseInt(args[3]));
            System.exit(0);
        }
        if (which.equals("sweepAll")) {
            sweepAll(Integer.parseInt(args[1]), Integer.parseInt(args[2]), args[3], args[4]);
            System.exit(0);
        }
        if (which.equals("sweep")) {
            sweep(Integer.parseInt(args[1]), Integer.parseInt(args[2]), args[3],
                Integer.parseInt(args[4]), args.length > 5 ? args[5] : "stone");
            System.exit(0);
        }
        if (which.equals("sweepD")) {
            sweepDilated(Integer.parseInt(args[1]), Integer.parseInt(args[2]), args[3], args[4],
                args.length > 5 ? Integer.parseInt(args[5]) : 600);
            System.exit(0);
        }
        if (which.equals("blobhist")) {
            blobhist(args[1], Integer.parseInt(args[2]));
            System.exit(0);
        }
        if (which.equals("jsonfeat")) {
            jsonFeatures(half);
            System.exit(0);
        }
        if (which.equals("detail")) {
            DimensionType dd = args.length > 4 && args[4].equals("nether") ? DimensionType.THE_NETHER
                : args.length > 4 && args[4].equals("end") ? DimensionType.THE_END : DimensionType.OVERWORLD;
            detail(dd, Integer.parseInt(args[1]), Integer.parseInt(args[2]),
                args.length > 3 && args[3].equals("base"));
            System.exit(0);
        }
        boolean base = args.length > 2 && args[2].equals("base");
        if (which.equals("all") || which.equals("overworld")) {
            run("overworld", new File(TRUTH + "/region"), DimensionType.OVERWORLD, half, base);
        }
        if (which.equals("all") || which.equals("nether")) {
            run("nether", new File(TRUTH + "/DIM-1/region"), DimensionType.THE_NETHER, half, base);
        }
        if (which.equals("all") || which.equals("end")) {
            run("end", new File(TRUTH + "/DIM1/region"), DimensionType.THE_END, half, base);
        }
        System.exit(0);
    }

    /** 水平切片对照图: X=两侧都是该方块, t=只有真值, o=只有我们, .=都无。 */
    static void map(int y, String blockName, int chunks) {
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        File region = new File(TRUTH + "/region");
        int want = BlockStateHelper.getDefault(blockName);
        int size = chunks * 16;
        char[] grid = new char[size * (size + 1)];
        int both = 0, onlyT = 0, onlyO = 0;
        for (int cx = 0; cx < chunks; cx++) {
            for (int czChunk = 0; czChunk < chunks; czChunk++) {
                Chunk ours = chunkCache(gen, cx, czChunk);
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, czChunk);
                int[] sec = null;
                if (tn != null) {
                    sec = TRUTH_CACHE.computeIfAbsent(cx + ":" + czChunk, k -> decode(tn)).get(y >> 4);
                }
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int x = cx * 16 + lx, z = czChunk * 16 + lz;
                        boolean tb = sec != null && sec[((y & 15) << 8) | (lz << 4) | lx] == want;
                        boolean ob = ours.getBlock(lx, y, lz) == want;
                        grid[z * (size + 1) + x] = tb && ob ? 'X' : tb ? 't' : ob ? 'o' : '.';
                        if (tb && ob) both++; else if (tb) onlyT++; else if (ob) onlyO++;
                    }
                }
            }
        }
        StringBuilder out = new StringBuilder();
        out.append("y=").append(y).append(" block=").append(blockName)
            .append("  both=").append(both).append(" truthOnly=").append(onlyT)
            .append(" oursOnly=").append(onlyO).append('\n');
        for (int z = 0; z < size; z += 2) {
            for (int x = 0; x < size; x += 2) out.append(grid[z * (size + 1) + x]);
            out.append('\n');
        }
        System.out.print(out);
    }

    static final Map<String, Map<Integer, int[]>> TRUTH_CACHE = new HashMap<>();
    static final Map<String, Chunk> OUR_CHUNKS = new HashMap<>();

    static Chunk chunkCache(DensityRouterChunkGenerator gen, int cx, int cz) {
        return OUR_CHUNKS.computeIfAbsent(cx + ":" + cz, k -> gen.generate(cx, cz));
    }

    /** 逐 Y 体积统计对照: 判断"整体偏少/偏多"(参数错误) 还是"数量对但位置错"(种子/顺序错误)。 */
    static void stats(int chunks) {
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        File region = new File(TRUTH + "/region");
        String[] kinds = {"air", "stone", "deepslate", "tuff", "granite", "andesite", "diorite",
            "copper_ore", "deepslate_iron_ore", "water", "lava", "bedrock"};
        int[] want = new int[kinds.length];
        for (int i = 0; i < kinds.length; i++) want[i] = BlockStateHelper.getDefault(kinds[i]);
        long[][] t = new long[512][kinds.length];
        long[][] o = new long[512][kinds.length];
        for (int cx = 0; cx < chunks; cx++) {
            for (int cz = 0; cz < chunks; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Map<Integer, int[]> truth = TRUTH_CACHE.computeIfAbsent(cx + ":" + cz, k -> decode(tn));
                Chunk ours = gen.generate(cx, cz);
                for (int y = DimensionType.OVERWORLD.minY; y < 320; y++) {
                    int sy = y >> 4, ry = y & 15;
                    int[] sec = truth.get(sy);
                    if (sec == null) continue;
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            int idx = (ry << 8) | (lz << 4) | lx;
                            for (int k = 0; k < kinds.length; k++) {
                                if (sec[idx] == want[k]) t[y - DimensionType.OVERWORLD.minY][k]++;
                                if (ours.getBlock(lx, y, lz) == want[k]) o[y - DimensionType.OVERWORLD.minY][k]++;
                            }
                        }
                    }
                }
            }
        }
        System.out.println("y    " + String.join(" ", pad(kinds)));
        for (int y = DimensionType.OVERWORLD.minY; y < 90; y += 4) {
            int i = y - DimensionType.OVERWORLD.minY;
            StringBuilder sb = new StringBuilder(String.format("%4d ", y));
            for (int k = 0; k < kinds.length; k++) {
                sb.append(String.format("%5d/%-5d ", t[i][k], o[i][k]));
            }
            System.out.println(sb);
        }
    }

    static int parseOr(String s, int fallback) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return fallback; }
    }

    static String[] pad(String[] names) {
        String[] out = new String[names.length];
        for (int i = 0; i < names.length; i++) {
            out[i] = String.format("%5s/%-5s", names[i].substring(0, Math.min(5, names[i].length())), "");
        }
        return out;
    }

    /** 单区块逐 Y 差异明细: 定位系统性层面错误(深板岩梯度/含水层/基岩层/洞穴)与随机特性错位。 */
    static void detail(DimensionType dim, int cx, int cz, boolean baseOnly) {
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, dim);
        File region = new File(dim == DimensionType.THE_NETHER ? TRUTH + "/DIM-1/region"
            : dim == DimensionType.THE_END ? TRUTH + "/DIM1/region" : TRUTH + "/region");
        NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
        if (tn == null) { System.out.println("无真值区块 " + cx + "," + cz); return; }
        Map<Integer, int[]> truth = decode(tn);
        Chunk ours = baseOnly ? gen.generateBaseOnly(cx, cz) : gen.generate(cx, cz);
        System.out.println("══ 区块(" + cx + "," + cz + ") " + (baseOnly ? "仅地形" : "完整") + " ══");
        for (int sectionY = (dim.minY >> 4); sectionY < (dim.minY >> 4) + (dim.height >> 4); sectionY++) {
            int[] tb = truth.get(sectionY);
            if (tb == null) continue;
            Map<String, Long> pairs = new HashMap<>();
            int yBase = sectionY << 4, diff = 0;
            for (int i = 0; i < 4096; i++) {
                int y = yBase + ((i >> 8) & 15);
                int oid = ours.getBlock(i & 15, y, (i >> 4) & 15);
                if (oid == tb[i]) continue;
                diff++;
                pairs.merge(y + ": " + nameOf(tb[i]) + " -> " + nameOf(oid), 1L, Long::sum);
            }
            if (diff == 0) continue;
            System.out.printf("  层 y=%d  差异=%d/4096%n", yBase, diff);
            pairs.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(4).forEach(e -> System.out.println("      " + e.getValue() + "  " + e.getKey()));
        }
    }

    // ── 统计容器 ──

    static final class Stats {
        long blocks, diff, airShapeDiff;
        int minY;
        final long[] airShapePerY = new long[512];
        final long[] totalPerY = new long[512];
        int chunksCompared, chunksMissingTruth, chunksMissingStatus;
        final Map<String, Long> confusion = new HashMap<>();      // "truth -> ours"
        final Map<String, long[]> perName = new HashMap<>();      // truth 名字 -> [total, diff]
        final Map<String, Long> oursName = new HashMap<>();       // 我们的名字 -> total
        final Map<Integer, long[]> perY = new TreeMap<>();         // y -> [total, diff]
        final Map<String, long[]> perSection = new HashMap<>();
    }

    static boolean isAir(int id) {
        if (id == 0) return true;
        String n = nameOf(id);
        return n.equals("air") || n.equals("cave_air") || n.equals("void_air");
    }

    static void run(String label, File truthRegion, DimensionType dim, int half, boolean baseOnly) {
        long t0 = System.currentTimeMillis();
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, dim);
        Stats st = new Stats();
        st.minY = dim.minY;

        for (int cx = -half; cx < half; cx++) {
            for (int cz = -half; cz < half; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(truthRegion, cx, cz);
                if (tn == null) { st.chunksMissingTruth++; continue; }
                String status = tn.getString("Status", "minecraft:full");
                if (!status.contains("full")) {   // 只比完整生成的区块
                    st.chunksMissingStatus++;
                    continue;
                }
                Map<Integer, int[]> truth = decode(tn);
                Chunk ours = baseOnly ? gen.generateBaseOnly(cx, cz) : gen.generate(cx, cz);
                st.chunksCompared++;
                int minY = dim.minY;
                int sections = dim.height >> 4;
                for (int sy = 0; sy < sections; sy++) {
                    int sectionY = (minY >> 4) + sy;
                    int[] tb = truth.get(sectionY);
                    int yBase = sectionY << 4;
                    long[] sec = st.perSection.computeIfAbsent(label, k -> new long[2]);
                    for (int i = 0; i < 4096; i++) {
                        int rx = i & 15, rz = (i >> 4) & 15, ry = (i >> 8) & 15;
                        int y = yBase + ry;
                        int oursId = ours.getBlock(rx, y, rz);
                        int truthId = tb == null ? 0 : tb[i];
                        st.blocks++;
                        sec[0]++;
                        int yi = y - dim.minY;
                        st.totalPerY[yi]++;
                        long[] py = st.perY.computeIfAbsent(y, k -> new long[2]);
                        py[0]++;
                        if (isAir(oursId) != isAir(truthId)) {
                            st.airShapeDiff++;
                            st.airShapePerY[yi]++;
                        }
                        String tn2 = nameOf(truthId);
                        st.oursName.merge(nameOf(oursId), 1L, Long::sum);
                        long[] pn = st.perName.computeIfAbsent(tn2, k -> new long[2]);
                        pn[0]++;
                        if (oursId != truthId) {
                            st.diff++;
                            sec[1]++;
                            py[1]++;
                            pn[1]++;
                            st.confusion.merge(tn2 + "  ->  " + nameOf(oursId), 1L, Long::sum);
                        }
                    }
                }
            }
        }

        report(label, st, System.currentTimeMillis() - t0);
    }

    /** (step, index) 全组合扫描: 找出能复现真值团块位置的装饰种子对。 */
    static void sweepAll(int cx, int cz, String placed, String targetName) {
        int target = BlockStateHelper.getDefault(targetName);
        File region = new File(TRUTH + "/region");
        NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
        if (tn == null) { System.out.println("无真值区块"); return; }
        Map<Integer, int[]> truth = decode(tn);
        final int maxIdx = 200;
        long[][][] rows = new long[11][maxIdx][2];
        DensityRouterChunkGenerator nbr = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        java.util.Map<Long, Chunk> neighbors = new java.util.HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                neighbors.put(WorldGenLevel.key(cx + dx, cz + dz), nbr.generateBaseOnly(cx + dx, cz + dz));
            }
        }
        for (int step = 0; step < 11; step++) {
            for (int idx = 0; idx < maxIdx; idx++) {
                if (idx % 40 == 0) {
                    neighbors.clear();
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            if (dx == 0 && dz == 0) continue;
                            neighbors.put(WorldGenLevel.key(cx + dx, cz + dz),
                                nbr.generateBaseOnly(cx + dx, cz + dz));
                        }
                    }
                }
                java.util.Map<Long, Chunk> window = new java.util.HashMap<>(neighbors);
                DensityRouterChunkGenerator fresh = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
                Chunk center = fresh.generateBaseOnly(cx, cz);
                window.put(WorldGenLevel.key(cx, cz), center);
                // 只统计"这次放置新写出来的目标方块": 地表本来就有的 dirt/grass 会把打分冲平,
                // 上一版 sweepAll 因此得到 11×200 全部近似同分的无效结果。
                java.util.BitSet pristineTarget = new java.util.BitSet(16 * 16 * 384);
                for (int y = -64; y < 320; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            if (center.getBlock(x, y, z) == target) {
                                pristineTarget.set(((y + 64) * 16 + z) * 16 + x);
                            }
                        }
                    }
                }
                WorldGenLevel level = new WorldGenLevel(cx, cz, window, SEED, 63, -64, 384);
                java.util.function.IntBinaryOperator biomeAt = (x, z) -> {
                    Chunk c = window.get(WorldGenLevel.key(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
                    return c == null ? 0 : c.getBiome(Math.floorMod(x, 16), 64, Math.floorMod(z, 16));
                };
                com.CharunCore.server.world.gen.WorldgenRandom wr =
                    new com.CharunCore.server.world.gen.WorldgenRandom(
                        new com.CharunCore.server.world.gen.XoroshiroRandomSource(0L));
                long deco = wr.setDecorationSeed(SEED, cx * 16, cz * 16);
                wr.setFeatureSeed(deco, idx, step);
                try {
                    FeaturePipeline.place(placed, level, cx << 4, cz << 4, wr, biomeAt);
                } catch (Throwable t) {
                    System.out.println("place 失败 step=" + step + " idx=" + idx + " " + t);
                    return;
                }
                int yLo = Math.max(-64, DimensionType.OVERWORLD.minY);
                for (int y = yLo; y < 320; y++) {
                    int[] tsec = truth.get(y >> 4);
                    if (tsec == null) continue;
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            int cell = ((y + 64) * 16 + z) * 16 + x;
                            if (pristineTarget.get(cell)) continue;
                            if (center.getBlock(x, y, z) != target) continue;
                            if (tsec[((y & 15) << 8) | (z << 4) | x] == target) rows[step][idx][0]++;
                            else rows[step][idx][1]++;
                        }
                    }
                }
            }
            System.out.println("  ... step " + step + " 完成");
        }
        java.util.List<long[]> flat = new java.util.ArrayList<>();
        for (int s = 0; s < 11; s++) {
            for (int i = 0; i < maxIdx; i++) flat.add(new long[]{s, i, rows[s][i][0], rows[s][i][1]});
        }
        flat.sort((a, b) -> Long.compare(b[2] * 4 - b[3], a[2] * 4 - a[3]));
        System.out.println("特征 " + placed + " 目标 " + targetName + " —— (step,index) 最优组合");
        for (int k = 0; k < 12 && k < flat.size(); k++) {
            long[] r = flat.get(k);
            System.out.printf("   step=%2d idx=%3d 命中=%d 写错=%d%n", r[0], r[1], r[2], r[3]);
        }
    }

    /**
     * 抗地形裁剪的 (step,index) 检测: 不看逐格重合, 而是看"我们新写的团块格子附近(切比雪夫≤2)
     * 真值是否也有该方块"。地形仍差 1.24% 时, 精确逐格评分永远到不了峰值, 会误判成索引不对。
     */
    static void sweepDilated(int cx, int cz, String placed, String targetName, int maxIdx) {
        int target = BlockStateHelper.getDefault(targetName);
        File region = new File(TRUTH + "/region");
        NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
        if (tn == null) { System.out.println("无真值区块"); return; }
        Map<Integer, int[]> truth = decode(tn);
        java.util.HashSet<Long> truthCells = new java.util.HashSet<>();
        for (int y = -64; y < 320; y++) {
            int[] sec = truth.get(y >> 4);
            if (sec == null) continue;
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    if (sec[((y & 15) << 8) | (z << 4) | x] == target) truthCells.add(cellKey(x, y, z));
                }
            }
        }
        System.out.println("真值 " + targetName + " 格数(本区块)=" + truthCells.size());
        DensityRouterChunkGenerator nbr = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        java.util.Map<Long, Chunk> neighbors = new java.util.HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                neighbors.put(WorldGenLevel.key(cx + dx, cz + dz), nbr.generateBaseOnly(cx + dx, cz + dz));
            }
        }
        long[][] rows = new long[11 * maxIdx][3];
        int r = 0;
        for (int step = 0; step < 11; step++) {
            for (int idx = 0; idx < maxIdx; idx++, r++) {
                java.util.Map<Long, Chunk> window = new java.util.HashMap<>(neighbors);
                DensityRouterChunkGenerator fresh = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
                Chunk center = fresh.generateBaseOnly(cx, cz);
                window.put(WorldGenLevel.key(cx, cz), center);
                boolean[] before = new boolean[16 * 384 * 16];
                for (int y = -64; y < 320; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            if (center.getBlock(x, y, z) == target) before[((y + 64) * 16 + z) * 16 + x] = true;
                        }
                    }
                }
                WorldGenLevel level = new WorldGenLevel(cx, cz, window, SEED, 63, -64, 384);
                java.util.function.IntBinaryOperator biomeAt = (x, z) -> {
                    Chunk c = window.get(WorldGenLevel.key(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
                    return c == null ? 0 : c.getBiome(Math.floorMod(x, 16), 64, Math.floorMod(z, 16));
                };
                com.CharunCore.server.world.gen.WorldgenRandom wr =
                    new com.CharunCore.server.world.gen.WorldgenRandom(
                        new com.CharunCore.server.world.gen.XoroshiroRandomSource(0L));
                long deco = wr.setDecorationSeed(SEED, cx * 16, cz * 16);
                wr.setFeatureSeed(deco, idx, step);
                try {
                    FeaturePipeline.place(placed, level, cx << 4, cz << 4, wr, biomeAt);
                } catch (Throwable t) {
                    System.out.println("place 失败 step=" + step + " idx=" + idx + " " + t);
                    return;
                }
                for (int y = -64; y < 320; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            int cell = ((y + 64) * 16 + z) * 16 + x;
                            if (before[cell] || center.getBlock(x, y, z) != target) continue;
                            rows[r][2]++;
                            if (near(truthCells, x, y, z)) rows[r][0]++;
                        }
                    }
                }
            }
            System.out.println("  step " + step + " 完成");
        }
        // rows 布局: [0]=新写格子中"附近有真值"的数量, [2]=新写格子数; [1] 未用
        java.util.List<long[]> scored = new java.util.ArrayList<>();
        int k = 0;
        for (int step = 0; step < 11; step++) {
            for (int idx = 0; idx < maxIdx; idx++, k++) {
                scored.add(new long[]{step, idx, rows[k][0], rows[k][2]});
            }
        }
        scored.sort((a, b) -> Double.compare(
            b[3] == 0 ? 0 : (double) b[2] / b[3] * Math.min(b[3], 200),
            a[3] == 0 ? 0 : (double) a[2] / a[3] * Math.min(a[3], 200)));
        System.out.println("特征 " + placed + " 目标 " + targetName + " —— 邻近命中率高优 (step,index)");
        for (int i = 0; i < 12 && i < scored.size(); i++) {
            long[] s = scored.get(i);
            System.out.printf("   step=%2d idx=%4d 新写=%d 附近有真值=%d (%.0f%%)%n",
                s[0], s[1], s[3], s[2], s[3] == 0 ? 0 : 100.0 * s[2] / s[3]);
        }
    }

    static long cellKey(int x, int y, int z) {
        return ((long) (y + 64) << 10) | ((long) z << 5) | x;
    }

    static boolean near(java.util.HashSet<Long> set, int x, int y, int z) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (set.contains(cellKey(x + dx, y + dy, z + dz))) return true;
                }
            }
        }
        return false;
    }

    /** 索引扫描: 固定某 placed feature, 遍历 (index, step) 种子, 找出能复现真值的装饰索引。
     *  若某索引命中数远高于其余, 说明特征算法+放置修饰器已与原版一致, 只差索引表。 */
    static void sweep(int cx, int cz, String placed, int step, String targetName) {
        int target = BlockStateHelper.getDefault(targetName);
        File region = new File(TRUTH + "/region");
        NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
        if (tn == null) { System.out.println("无真值区块"); return; }
        Map<Integer, int[]> truth = decode(tn);
        DensityRouterChunkGenerator base = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        java.util.Map<Long, Chunk> window = new java.util.HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                window.put(WorldGenLevel.key(cx + dx, cz + dz), base.generateBaseOnly(cx + dx, cz + dz));
            }
        }
        java.util.function.IntBinaryOperator biomeAt = (x, z) -> {
            Chunk c = window.get(WorldGenLevel.key(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
            return c == null ? 0 : c.getBiome(Math.floorMod(x, 16), 64, Math.floorMod(z, 16));
        };
        long[][] rows = new long[400][2];
        for (int idx = 0; idx < rows.length; idx++) {
            Chunk center = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD)
                .generateBaseOnly(cx, cz);
            window.put(WorldGenLevel.key(cx, cz), center);
            int[] before = new int[16 * 16 * 384];
            for (int y = 0; y < 384; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) before[(y * 16 + z) * 16 + x] = center.getBlock(x, y - 64, z);
                }
            }
            WorldGenLevel level = new WorldGenLevel(cx, cz, window, SEED, 63, -64, 384);
            com.CharunCore.server.world.gen.WorldgenRandom wr =
                new com.CharunCore.server.world.gen.WorldgenRandom(
                    new com.CharunCore.server.world.gen.XoroshiroRandomSource(0L));
            long deco = wr.setDecorationSeed(SEED, cx * 16, cz * 16);
            wr.setFeatureSeed(deco, idx, step);
            try {
                FeaturePipeline.place(placed, level, cx << 4, cz << 4, wr, biomeAt);
            } catch (Throwable t) {
                System.out.println("place 失败 idx=" + idx + " " + t);
                break;
            }
            for (int y = 0; y < 384; y++) {
                int[] tsec = truth.get((y - 64) >> 4);
                if (tsec == null) continue;
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int i = (y * 16 + z) * 16 + x;
                        int after = center.getBlock(x, y - 64, z);
                        if (after == before[i]) continue;
                        int tid = tsec[((y & 15) << 8) | (z << 4) | x];
                        if (tid == after) rows[idx][0]++; else rows[idx][1]++;
                    }
                }
            }
        }
        Integer[] order = new Integer[rows.length];
        for (int i = 0; i < rows.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Long.compare(rows[b][0], rows[a][0]));
        System.out.println("特征 " + placed + " step=" + step + " 区块(" + cx + "," + cz + ") 目标=" + targetName
            + " —— 命中最高的索引 (index: 命中/写错)");
        for (int k = 0; k < 8; k++) {
            int i = order[k];
            System.out.printf("   idx=%3d  命中=%d 写错=%d%n", i, rows[i][0], rows[i][1]);
        }
        System.out.println("未支持/缺失项: " + FeaturePipeline.unsupportedTypes());
    }

    /** 团块形状对照: 只由 ore_* 特征产生的方块(如 diorite)做 6 连通分量尺寸直方图,
     *  用来区分"形状/尺寸不对"与"仅种子-索引不对"。 */
    static void blobhist(String blockName, int chunks) {
        int target = BlockStateHelper.getDefault(blockName);
        File region = new File(TRUTH + "/region");
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        long[] hT = new long[6], hO = new long[6];
        long[] sT = new long[3], sO = new long[3];   // [components, cells, maxSize]
        for (int cx = 0; cx < chunks; cx++) {
            for (int cz = 0; cz < chunks; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Map<Integer, int[]> truth = decode(tn);
                Chunk ours = jsonDecorated(gen, cx, cz);
                countComponents(truth, target, hT, sT);
                countComponentsOf(ours, target, hO, sO);
            }
        }
        String[] buckets = {"<=8", "9-32", "33-64", "65-128", "129-256", ">256"};
        System.out.println("团块尺寸直方图 目标=" + blockName + " 区块=" + chunks + "x" + chunks);
        System.out.printf("%-10s %12s %12s%n", "桶", "真值", "我们(JSON管线)");
        for (int i = 0; i < buckets.length; i++) {
            System.out.printf("%-10s %12d %12d%n", buckets[i], hT[i], hO[i]);
        }
        System.out.printf("分量数 %d / %d, 总格数 %d / %d, 最大 %d / %d, 平均 %.1f / %.1f%n",
            sT[0], sO[0], sT[1], sO[1], sT[2], sO[2],
            sT[0] == 0 ? 0 : (double) sT[1] / sT[0], sO[0] == 0 ? 0 : (double) sO[1] / sO[0]);
    }

    static Chunk jsonDecorated(DensityRouterChunkGenerator gen, int cx, int cz) {
        java.util.Map<Long, Chunk> window = new java.util.HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                window.put(WorldGenLevel.key(cx + dx, cz + dz), gen.generateBaseOnly(cx + dx, cz + dz));
            }
        }
        WorldGenLevel level = new WorldGenLevel(cx, cz, window, SEED, 63, -64, 384);
        java.util.function.IntBinaryOperator biomeAt = (x, z) -> {
            Chunk c = window.get(WorldGenLevel.key(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
            return c == null ? 0 : c.getBiome(Math.floorMod(x, 16), 64, Math.floorMod(z, 16));
        };
        FeatureDecoration.decorate(level, cx, cz, SEED, biomeAt);
        return window.get(WorldGenLevel.key(cx, cz));
    }

    static int bucket(long size) {
        if (size <= 8) return 0;
        if (size <= 32) return 1;
        if (size <= 64) return 2;
        if (size <= 128) return 3;
        if (size <= 256) return 4;
        return 5;
    }

    static void countComponents(Map<Integer, int[]> truth, int target, long[] hist, long[] stats) {
        boolean[] seen = new boolean[16 * 384 * 16];
        java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int yi = 0; yi < 384; yi++) {
                    int start = (yi * 16 + z) * 16 + x;
                    if (seen[start] || !truthCell(truth, x, yi - 64, z, target)) continue;
                    long size = 0;
                    q.add(start); seen[start] = true;
                    while (!q.isEmpty()) {
                        int code = q.poll(); size++;
                        int cx2 = code & 15, cz2 = (code >> 4) & 15, cy2 = code >> 8;
                        int y = cy2 - 64;
                        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
                        for (int[] d : dirs) {
                            int nx = cx2 + d[0], nz = cz2 + d[1], ny = cy2 + d[2];
                            if (nx < 0 || nx > 15 || nz < 0 || nz > 15 || ny < 0 || ny >= 384) continue;
                            int ncode = (ny * 16 + nz) * 16 + nx;
                            if (seen[ncode]) continue;
                            if (!truthCell(truth, nx, ny - 64, nz, target)) continue;
                            seen[ncode] = true;
                            q.add(ncode);
                        }
                    }
                    hist[bucket(size)]++;
                    stats[0]++; stats[1] += size; stats[2] = Math.max(stats[2], size);
                }
            }
        }
    }

    static boolean truthCell(Map<Integer, int[]> truth, int x, int y, int z, int target) {
        if (y < -64 || y >= 320) return false;
        int[] sec = truth.get(y >> 4);
        return sec != null && sec[((y & 15) << 8) | (z << 4) | x] == target;
    }

    static void countComponentsOf(Chunk chunk, int target, long[] hist, long[] stats) {
        boolean[] seen = new boolean[16 * 384 * 16];
        java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int yi = 0; yi < 384; yi++) {
                    int start = (yi * 16 + z) * 16 + x;
                    if (seen[start] || chunk.getBlock(x, yi - 64, z) != target) continue;
                    long size = 0;
                    q.add(start); seen[start] = true;
                    while (!q.isEmpty()) {
                        int code = q.poll(); size++;
                        int cx2 = code & 15, cz2 = (code >> 4) & 15, cy2 = code >> 8;
                        for (int[] d : dirs) {
                            int nx = cx2 + d[0], nz = cz2 + d[1], ny = cy2 + d[2];
                            if (nx < 0 || nx > 15 || nz < 0 || nz > 15 || ny < 0 || ny >= 384) continue;
                            int ncode = (ny * 16 + nz) * 16 + nx;
                            if (seen[ncode] || chunk.getBlock(nx, ny - 64, nz) != target) continue;
                            seen[ncode] = true;
                            q.add(ncode);
                        }
                    }
                    hist[bucket(size)]++;
                    stats[0]++; stats[1] += size; stats[2] = Math.max(stats[2], size);
                }
            }
        }
    }

    /** 影子模式: 仅地形 + 数据驱动特征管线(FeatureDecoration/FeaturePipeline), 与真值比对。
     *  用来在改动生产路径之前量化「JSON 管线是否比手写装饰更接近原版」。 */
    static void jsonFeatures(int half) {
        long t0 = System.currentTimeMillis();
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        File region = new File(TRUTH + "/region");
        Stats st = new Stats();
        st.minY = DimensionType.OVERWORLD.minY;
        for (int cx = -half; cx < half; cx++) {
            for (int cz = -half; cz < half; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) { st.chunksMissingTruth++; continue; }
                if (!tn.getString("Status", "minecraft:full").contains("full")) { st.chunksMissingStatus++; continue; }
                java.util.Map<Long, Chunk> window = new java.util.HashMap<>();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        window.put(WorldGenLevel.key(cx + dx, cz + dz),
                            gen.generateBaseOnly(cx + dx, cz + dz));
                    }
                }
                Chunk chunk = window.get(WorldGenLevel.key(cx, cz));
                WorldGenLevel level = new WorldGenLevel(cx, cz, window, SEED, 63, -64, 384);
                java.util.function.IntBinaryOperator biomeAt = (x, z) -> {
                    Chunk c = window.get(WorldGenLevel.key(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
                    return c == null ? 0 : c.getBiome(Math.floorMod(x, 16), 64, Math.floorMod(z, 16));
                };
                FeatureDecoration.decorate(level, cx, cz, SEED, biomeAt);
                Map<Integer, int[]> truth = decode(tn);
                st.chunksCompared++;
                for (int sy = 0; sy < 24; sy++) {
                    int sectionY = (-64 >> 4) + sy;
                    int[] tb = truth.get(sectionY);
                    int yBase = sectionY << 4;
                    for (int i = 0; i < 4096; i++) {
                        int y = yBase + ((i >> 8) & 15);
                        int oursId = chunk.getBlock(i & 15, y, (i >> 4) & 15);
                        int truthId = tb == null ? 0 : tb[i];
                        st.blocks++;
                        int yi = y - st.minY;
                        st.totalPerY[yi]++;
                        if (isAir(oursId) != isAir(truthId)) st.airShapePerY[yi]++;
                        String tname = nameOf(truthId);
                        st.perName.computeIfAbsent(tname, k -> new long[2])[0]++;
                        st.oursName.merge(nameOf(oursId), 1L, Long::sum);
                        if (oursId != truthId) {
                            st.diff++;
                            st.perName.get(tname)[1]++;
                            st.confusion.merge(tname + "  ->  " + nameOf(oursId), 1L, Long::sum);
                        }
                    }
                }
            }
        }
        report("overworld+JSON特征", st, System.currentTimeMillis() - t0);
        System.out.println("── 未支持的特征/修饰器 (" + FeaturePipeline.unsupportedTypes().size() + ") ──");
        FeaturePipeline.unsupportedTypes().stream().sorted().limit(60)
            .forEach(s -> System.out.println("   " + s));
    }

    static void report(String label, Stats st, long ms) {
        double idPct = st.blocks == 0 ? 0 : 100.0 * (st.blocks - st.diff) / st.blocks;
        System.out.println("════════ " + label + " 逐方块对比 ════════");
        System.out.printf("区块=%d 缺真值=%d 状态非full=%d 方块=%d 不同=%d 一致率=%.4f%% 用时=%dms%n",
            st.chunksCompared, st.chunksMissingTruth, st.chunksMissingStatus,
            st.blocks, st.diff, idPct, ms);
        System.out.printf("几何(实心/空)不同=%d (%.4f%% 不同)%n", st.airShapeDiff,
            st.blocks == 0 ? 0 : 100.0 * st.airShapeDiff / st.blocks);
        StringBuilder sb = new StringBuilder();
        for (int y = st.minY; y < st.minY + 512; y++) {
            if (st.totalPerY[y - st.minY] == 0) continue;
            double r = 100.0 * st.airShapePerY[y - st.minY] / st.totalPerY[y - st.minY];
            if (r > 3.0) sb.append(String.format(" y=%d:%.1f%%", y, r));
        }
        if (sb.length() > 0) System.out.println("── 几何差异>3% 的 Y ──" + sb);
        System.out.println("── 真值方块 → 我们 (差异数) ──");
        st.confusion.entrySet().stream()
            .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
            .limit(30)
            .forEach(e -> System.out.printf("  %12d  %s%n", e.getValue(), e.getKey()));
        System.out.println("── 差异最多的 Y (差异/总数) ──");
        st.perY.entrySet().stream()
            .sorted((a, b) -> Long.compare(b.getValue()[1], a.getValue()[1]))
            .limit(12)
            .forEach(e -> System.out.printf("  y=%4d  %8d / %8d  (%.3f%%)%n", e.getKey(),
                e.getValue()[1], e.getValue()[0],
                e.getValue()[0] == 0 ? 0 : 100.0 * e.getValue()[1] / e.getValue()[0]));
        System.out.println("── 差异最多的方块类型 (按真值) ──");
        st.perName.entrySet().stream()
            .sorted((a, b) -> Long.compare(b.getValue()[1], a.getValue()[1]))
            .limit(15)
            .forEach(e -> System.out.printf("  %12d / %10d  %s%n", e.getValue()[1], e.getValue()[0],
                e.getKey()));
        System.out.println("── 体积对照 (真值总数 / 我们总数 / 比值) ──");
        String[] probe = {"granite", "diorite", "andesite", "tuff", "copper_ore", "coal_ore",
            "iron_ore", "deepslate_iron_ore", "diamond_ore", "emerald_ore", "obsidian",
            "dirt", "gravel", "clay", "sand", "kelp_plant", "seagrass", "spruce_leaves",
            "oak_leaves", "tuff_bricks", "deepslate_tiles", "crying_obsidian"};
        for (String b : probe) {
            long[] t = st.perName.get(b);
            long tv = t == null ? 0 : t[0];
            long ov = st.oursName.getOrDefault(b, 0L);
            if (tv == 0 && ov == 0) continue;
            System.out.printf("  %-20s %10d / %10d  x%.2f%n", b, tv, ov, tv == 0 ? 0 : (double) ov / tv);
        }
    }

    static String nameOf(int stateId) {
        if (stateId == 0) return "air";
        String n = BlockStateHelper.getName(stateId);
        return n == null ? ("unknown:" + stateId) : n;
    }

    /** 真值区块 NBT -> sectionY : int[4096] 本核心状态 id。 */
    static Map<Integer, int[]> decode(NbtMap chunk) {
        Map<Integer, int[]> out = new HashMap<>();
        for (NbtMap sec : chunk.getList("sections", NbtType.COMPOUND)) {
            int sectionY = sec.getByte("Y");
            if (!sec.containsKey("block_states")) continue;
            NbtMap states = sec.getCompound("block_states");
            List<NbtMap> palette = states.getList("palette", NbtType.COMPOUND);
            if (palette.isEmpty()) continue;
            int[] paletteStates = new int[palette.size()];
            for (int i = 0; i < palette.size(); i++) {
                NbtMap entry = palette.get(i);
                String name = entry.getString("Name").replace("minecraft:", "");
                if (entry.containsKey("Properties")) {
                    NbtMap propsNbt = entry.getCompound("Properties");
                    Map<String, String> props = new HashMap<>();
                    for (String key : propsNbt.keySet()) {
                        props.put(key, String.valueOf(propsNbt.get(key)));
                    }
                    int s = BlockStateHelper.getState(name, props);
                    paletteStates[i] = s > 0 ? s : BlockStateHelper.getDefault(name);
                } else {
                    paletteStates[i] = BlockStateHelper.getDefault(name);
                }
            }
            int[] blocks = new int[4096];
            if (palette.size() == 1) {
                java.util.Arrays.fill(blocks, paletteStates[0]);
            } else if (states.containsKey("data")) {
                long[] data = states.getLongArray("data");
                int bpe = com.CharunCore.server.utils.RegistryHelper
                    .computeBpeForRead(palette.size());
                if (bpe < 1) bpe = 4;
                int[] idx = com.CharunCore.server.utils.BitStorage.unpack(bpe, data, 4096);
                for (int i = 0; i < 4096 && i < idx.length; i++) {
                    int p = idx[i];
                    if (p >= 0 && p < paletteStates.length) blocks[i] = paletteStates[p];
                }
            }
            out.put(sectionY, blocks);
        }
        return out;
    }
}
