package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.lang.reflect.Method;
import java.util.Map;

/**
 * 从真值存档 dump 一棵云杉树的真实形态（每层水平切片），
 * 用于验证原版 pine / spruce 叶环的半径序列与「叶子是否高于顶格原木」。
 *
 * 用法：ProbeTreeShape [n]
 */
public final class ProbeTreeShape {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 3;
        File region = new File("../tmp-truth/world/region");
        if (!region.isDirectory()) region = new File("tmp-truth/world/region");
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);

        int spruceLog = BlockStateHelper.getDefault("spruce_log");
        int dumped = 0;
        for (int cx = 0; cx < n && dumped < 4; cx++) {
            for (int cz = 0; cz < n && dumped < 4; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth = decode(tn);
                if (truth == null) continue;
                Chunk ours = gen.generate(cx, cz);
                for (int lz = 1; lz < 15 && dumped < 4; lz++) {
                    for (int lx = 1; lx < 15 && dumped < 4; lx++) {
                        // 找该列最高 spruce_log
                        int topLog = -1;
                        for (int y = 150; y >= 40; y--) {
                            int[] sec = truth.get(y >> 4);
                            if (sec == null) continue;
                            if (sec[((y & 15) << 8) | (lz << 4) | lx] == spruceLog) { topLog = y; break; }
                        }
                        if (topLog < 0) continue;
                        // 往下找树干底（连续 spruce_log）
                        int botLog = topLog;
                        while (botLog > 40) {
                            int[] sec = truth.get((botLog - 1) >> 4);
                            if (sec == null) break;
                            if (sec[(((botLog - 1) & 15) << 8) | (lz << 4) | lx] != spruceLog) break;
                            botLog--;
                        }
                        if (topLog - botLog < 5) continue;   // 只取高树（排除灌木/残干）
                        // 孤立性：±6 列内不能有别的 spruce_log 顶，否则切片会混入邻树
                        boolean isolated = true;
                        for (int dz2 = -6; dz2 <= 6 && isolated; dz2++) {
                            for (int dx2 = -6; dx2 <= 6; dx2++) {
                                if (dx2 == 0 && dz2 == 0) continue;
                                int bx = lx + dx2, bz = lz + dz2;
                                if (bx < 0 || bx > 15 || bz < 0 || bz > 15) continue;
                                for (int y2 = botLog - 2; y2 <= topLog + 2; y2++) {
                                    int[] sc = truth.get(y2 >> 4);
                                    if (sc == null) continue;
                                    if (sc[((y2 & 15) << 8) | (bz << 4) | bx] == spruceLog) { isolated = false; break; }
                                }
                                if (!isolated) break;
                            }
                        }
                        if (!isolated) continue;
                        // 群系
                        String bn = RegistryHelper.biomeIdToName(
                            ours.getBiome(lx, Math.max(topSolidY(ours, lx, lz), 63), lz));
                        dumped++;
                        System.out.println("════ 树 #" + dumped + " @chunk(" + cx + "," + cz + ") 列("
                            + lx + "," + lz + ") 群系=" + bn
                            + " 树干 y=" + botLog + ".." + topLog + "（高 " + (topLog - botLog + 1) + "）════");
                        // 紧凑：每层打 leaf 数 + 该层叶子的最大 |dx|/|dz|（半径估计）
                        for (int y = topLog + 5; y >= botLog - 1; y--) {
                            int[] sec = truth.get(y >> 4);
                            if (sec == null) continue;
                            StringBuilder sb = new StringBuilder();
                            int logs = 0, leaves = 0, other = 0;
                            for (int dz = -4; dz <= 4; dz++) {
                                for (int dx = -4; dx <= 4; dx++) {
                                    int bx = lx + dx, bz = lz + dz;
                                    if (bx < 0 || bx > 15 || bz < 0 || bz > 15) { sb.append(' '); continue; }
                                    int t = sec[((y & 15) << 8) | (bz << 4) | bx];
                                    char c;
                                    if (t == spruceLog) { c = 'L'; logs++; }
                                    else if (isLeaves(t)) { c = 'o'; leaves++; }
                                    else if (t == 0) c = '.';
                                    else { c = '?'; other++; }
                                    sb.append(c);
                                }
                                sb.append('\n');
                            }
                            // 半径估计：以该列为中心，叶子的最大 |dx| 与 |dz|
                            int maxDx = 0, maxDz = 0, minDx = 0, minDz = 0;
                            for (int dz = -6; dz <= 6; dz++) {
                                for (int dx = -6; dx <= 6; dx++) {
                                    int bx = lx + dx, bz = lz + dz;
                                    if (bx < 0 || bx > 15 || bz < 0 || bz > 15) continue;
                                    int t = sec[((y & 15) << 8) | (bz << 4) | bx];
                                    if (t == 0 || !isLeaves(t)) continue;
                                    maxDx = Math.max(maxDx, dx); minDx = Math.min(minDx, dx);
                                    maxDz = Math.max(maxDz, dz); minDz = Math.min(minDz, dz);
                                }
                            }
                            System.out.println("  y=" + y + " log=" + logs + " leaf=" + leaves
                                + "  x[" + minDx + "," + maxDx + "] z[" + minDz + "," + maxDz + "]");
                        }
                        // 只 dump 前 1 棵的完整切片，其余只打树干高度
                        if (dumped >= 2) { /* 继续 */ }
                    }
                }
            }
        }
        System.out.flush();
        System.exit(0);
    }

    private static boolean isLeaves(int st) {
        String nm = BlockStateHelper.getName(st);
        return nm != null && nm.contains("leaves");
    }

    private static int topSolidY(Chunk c, int lx, int lz) {
        for (int y = 319; y >= -64; y--) if (c.getBlock(lx, y, lz) != 0) return y;
        return 63;
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            Method m = WorldgenParityAudit.class.getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            return (Map<Integer, int[]>) m.invoke(null, chunk);
        } catch (Exception e) {
            return null;
        }
    }

    private ProbeTreeShape() {}
}
