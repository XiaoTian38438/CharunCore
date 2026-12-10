package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 洞穴系统同种子逐区块对比：地下空洞体积 + 深度分布 + 水/熔岩填充。 */
public final class CaveParityDiag {
    public static void main(String[] args) {
        BlockStateHelper.init();
        long seed = 1234567L;
        // 可选参数: 采样半径(默认 8 -> 256 区块)。小半径用于快速迭代, 因为两侧都按同一批区块统计。
        int radius = args.length > 0 ? Integer.parseInt(args[0]) : 8;
        File truth = new File("C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region");
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);

        long vCave = 0, oCave = 0, vWater = 0, oWater = 0, vLava = 0, oLava = 0;
        long vCarved = 0, oCarved = 0;
        long[] vDepth = new long[5], oDepth = new long[5];
        int chunks = 0, matchCaveChunks = 0;
        StringBuilder sb = new StringBuilder();

        for (int cx = -radius; cx < radius; cx++) {
            for (int cz = -radius; cz < radius; cz++) {
                NbtMap nbt = AnvilManager.loadChunkNbt(truth, cx, cz);
                if (nbt == null || !nbt.containsKey("sections")) continue;
                String status = nbt.getString("Status");
                if (!status.equals("minecraft:full") && !status.equals("full")) continue;
                chunks++;

                long[] vStat = caveStatsFromNbt(nbt);
                long t0 = System.nanoTime();
                Chunk ours = gen.generate(cx, cz);
                long t1 = System.nanoTime();
                long[] oStat = caveStatsFromChunk(ours);
                long t2 = System.nanoTime();
                if (System.getenv("CAVE_VERBOSE") != null) {
                    System.err.printf("chunk(%d,%d) gen=%.1fms stats=%.1fms%n",
                        cx, cz, (t1 - t0) / 1e6, (t2 - t1) / 1e6);
                }
                vCave += vStat[0]; oCave += oStat[0];
                vWater += vStat[1]; oWater += oStat[1];
                vLava += vStat[2]; oLava += oStat[2];
                
                for (int d = 0; d < 5; d++) { vDepth[d] += vStat[3 + d]; oDepth[d] += oStat[3 + d]; }
                if (Math.abs(vStat[0] - oStat[0]) < 200) matchCaveChunks++;
                if (chunks <= 6) sb.append(String.format(
                    "chunk(%-3d,%-3d) caveV=%6d/%6d water=%5d/%5d lava=%3d/%3d%n",
                    cx, cz, vStat[0], oStat[0], vStat[1], oStat[1], vStat[2], oStat[2]));
            }
        }
        System.out.print(sb);
        System.out.printf("chunks=%d caveVolume: vanilla=%d ours=%d (%.0f%%)%n", chunks, vCave, oCave,
            100.0 * oCave / Math.max(1, vCave));
        System.out.printf("waterBelow: vanilla=%d ours=%d | lava: vanilla=%d ours=%d%n", vWater, oWater, vLava, oLava);
        String[] sb2 = {"<-54", "-54..-1", "0..31", "32..63", "64..95", "96..127", "128+"};
        System.out.println("★地表高度分布 (每列最高非空气 y): vanilla vs ours");
        for (int d = 0; d < 7; d++) {
            System.out.printf("  %-9s %8d %8d  (%s)%n", sb2[d], V_SURF[d], O_SURF[d],
                V_SURF[d] == 0 ? "n/a" : String.format("%.0f%%", 100.0 * O_SURF[d] / V_SURF[d]));
        }
        System.out.println("depth bands (y): vanilla vs ours");
        String[] bands = {"<-54", "-54..-1", "0..31", "32..63", "64+"};
        for (int d = 0; d < 5; d++) {
            System.out.printf("  %-8s %9d %9d%n", bands[d], vDepth[d], oDepth[d]);
        }
        System.out.println("chunks with |caveDiff|<200: " + matchCaveChunks + "/" + chunks);
        // 必须显式退出: WorldManager 的 IO 线程池是非守护线程, main 返回后 JVM 不会自行结束,
        // 被外部 timeout 杀掉时块缓冲的 stdout 会整体丢失(表现为"没有任何输出")。
        System.out.flush();
        System.exit(0);
    }

    /**
     * cave_air 的 stateId。
     *
     * <p><b>必须是方法而不是 static final 字段</b>：静态字段在类加载时求值，
     * 早于 {@code main()} 里的 {@code BlockStateHelper.init()}，那时方块表还是空的
     * → 返回 0 → 度量会把 cave_air 当成普通空气/固体, 结果全错。
     * 曾因此得出"157% 超量 / 深部无洞穴"的错误结论。
     */
    private static int caveAirId() { return BlockStateHelper.getDefault("cave_air"); }

    /** 地表高度直方图(每列最高非空气方块的 y): 7 档。用于判断深度偏斜是否来自地形差异。 */
    public static final long[] V_SURF = new long[7];
    public static final long[] O_SURF = new long[7];
    static void tallySurf(long[] h, int topY) {
        int b = topY < -54 ? 0 : topY < 0 ? 1 : topY < 32 ? 2 : topY < 64 ? 3
              : topY < 96 ? 4 : topY < 128 ? 5 : 6;
        h[b]++;
    }
    private static final int AIR = BlockStateHelper.getDefault("air");

    /** 返回 [空洞体积, 水体积, 熔岩体积, 5 档深度分布] */
    static long[] caveStatsFromNbt(NbtMap nbt) {
        long[] out = new long[8];
        int[] topSolid = new int[256];
        java.util.Arrays.fill(topSolid, -64);
        for (NbtMap sec : nbt.getList("sections", NbtType.COMPOUND)) {
            NbtMap bs = sec.getCompound("block_states");
            List<NbtMap> palette = bs.getList("palette", NbtType.COMPOUND);
            long[] data = bs.getLongArray("data");
            if (data.length == 0 || palette.size() <= 1) continue;
            int sy = sec.getByte("Y") * 16;
            int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
            int vpl = 64 / bits;
            String[] names = new String[palette.size()];
            for (int p = 0; p < palette.size(); p++) names[p] = strip(palette.get(p).getString("Name"));
            for (int idx = 0; idx < 4096; idx++) {
                long l = data[idx / vpl];
                int v = (int) ((l >>> ((idx % vpl) * bits)) & ((1L << bits) - 1));
                if (v >= names.length) continue;
                String n = names[v];
                int y = sy + (idx >> 8);
                int ci = ((idx >> 4) & 15) * 16 + (idx & 15);
                if (!n.equals("air") && !n.equals("cave_air")) {
                    if (y > topSolid[ci]) topSolid[ci] = y;
                } else {
                    out[0]++;
                    int band = y < -54 ? 0 : y < 0 ? 1 : y < 32 ? 2 : y < 64 ? 3 : 4;
                    out[3 + band]++;
                }
                if (n.equals("water")) out[1]++;
                if (n.equals("lava")) out[2]++;
            }
        }
        // 减去海洋水体：把无固体支撑的整列空气（水面以上）与水下空气分开
        // 简化：只统计低于该列最高固体 2 格以下的空气为"洞穴"
        for (int ci = 0; ci < 256; ci++) {
            int top = topSolid[ci];
            if (top <= -64) continue;
            tallySurf(V_SURF, top);
            // 重新扫描剔除非洞穴空气（把空气行数据恢复到 out）——此处用二次扫描
        }
        return recount(nbt, out, topSolid);
    }

    private static long[] recount(NbtMap nbt, long[] out, int[] topSolid) {
        // 直接按列二次统计：低于 topSolid-1 的空气才算洞穴空气
        long[] r = new long[8];
        int[][] solid = new int[256][];
        for (int ci = 0; ci < 256; ci++) solid[ci] = null;
        for (NbtMap sec : nbt.getList("sections", NbtType.COMPOUND)) {
            NbtMap bs = sec.getCompound("block_states");
            List<NbtMap> palette = bs.getList("palette", NbtType.COMPOUND);
            long[] data = bs.getLongArray("data");
            if (data.length == 0 || palette.size() <= 1) continue;
            int sy = sec.getByte("Y") * 16;
            int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
            int vpl = 64 / bits;
            String[] names = new String[palette.size()];
            for (int p = 0; p < palette.size(); p++) names[p] = strip(palette.get(p).getString("Name"));
            for (int idx = 0; idx < 4096; idx++) {
                long l = data[idx / vpl];
                int v = (int) ((l >>> ((idx % vpl) * bits)) & ((1L << bits) - 1));
                if (v >= names.length) continue;
                String n = names[v];
                int y = sy + (idx >> 8);
                int ci = ((idx >> 4) & 15) * 16 + (idx & 15);
                int top = topSolid[ci];
                if (top <= -64) continue;
                if ((n.equals("air") || n.equals("cave_air")) && y <= top - 1) {
                    int band = y < -54 ? 0 : y < 0 ? 1 : y < 32 ? 2 : y < 64 ? 3 : 4;
                    r[0]++; r[3 + band]++;
                }
                if (n.equals("water") && y < 63) r[1]++;
                if (n.equals("lava")) r[2]++;
            }
        }
        return r;
    }

    /** 项目侧统计：列顶面之上是地表，顶面以下的空气为洞穴；水位以下的水为水体。 */
    static long[] caveStatsFromChunk(Chunk chunk) {
        long[] r = new long[8];
        int minY = chunk.getMinY();
        int maxY = minY + chunk.getSectionCount() * 16 - 1;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int top = minY - 1;
                for (int y = maxY; y >= minY; y--) {
                    int bb = chunk.getBlock(lx, y, lz);
                    if (bb != 0 && bb != caveAirId()) { top = y; break; }
                }
                if (top < minY) continue;
                tallySurf(O_SURF, top);
                boolean sawWater = false;
                for (int y = top - 1; y >= minY; y--) {
                    int b = chunk.getBlock(lx, y, lz);
                    if (b == 0 || b == caveAirId()) {
                        int band = y < -54 ? 0 : y < 0 ? 1 : y < 32 ? 2 : y < 64 ? 3 : 4;
                        r[0]++; r[3 + band]++;
                    } else {
                        String n = shortName(BlockStateHelper.getName(b));
                        if (n.equals("water")) { r[1]++; sawWater = true; }
                        if (n.equals("lava")) r[2]++;
                    }
                }
                // 水位列：把海洋水体算作 water 而非洞穴（已在循环内按 water 计数，air 不会在海底以下出现）
            }
        }
        return r;
    }

    private static String strip(String s) { return s.startsWith("minecraft:") ? s.substring(10) : s; }
    private static String shortName(String n) { return n == null ? "" : (n.startsWith("minecraft:") ? n.substring(10) : n); }
}