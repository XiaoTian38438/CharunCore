package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import com.CharunCore.server.worldgen.structure2.MineshaftPieces;
import com.CharunCore.server.worldgen.structure2.RandomSpreadStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 对每个矿井锚点，统计**真值**在「jar 算法算出的分件 3D 包围盒」内的矿井方块数，
 * 以及真值在该盒 XZ 投影、全 Y 范围内的矿井方块数与 Y 直方图。
 *
 * 用途：判断真值世界的矿井到底是不是同一套算法 ——
 *   (a) 3D 盒内计数 ≈ jar 件数 → 完全一致；
 *   (b) 3D 盒内 ≈ 0、XZ 投影内很多 → 树一致但 Y 不同（move/版本差异）；
 *   (c) 两者都 ≈ 0 → 该锚点在真值里根本没有矿井。
 */
public final class ProbeMineshaftTruthVsJar {

    public static void main(String[] args) {
        BlockStateHelper.init();
        long seed = 1234567L;
        int r = args.length > 0 ? Integer.parseInt(args[0]) : 32;
        File region = new File("tmp-truth/world/region");

        StructureSet ms = StructureSet.get("mineshafts");
        RandomSpreadStructurePlacement p = ms.getPlacement();

        com.CharunCore.server.worldgen.DensityRouterChunkGenerator gen =
            new com.CharunCore.server.worldgen.DensityRouterChunkGenerator(seed,
                com.CharunCore.server.world.DimensionType.OVERWORLD);
        java.util.Map<Long, com.CharunCore.server.world.chunk.Chunk> cache = new HashMap<>();
        System.out.println("=== 逐锚点：jar 分件盒 vs 真值 vs 我方 ===");
        int n = 0;
        for (int ax = -r; ax < r; ax++) {
            for (int az = -r; az < r; az++) {
                if (!p.isStructureChunk(seed, ax, az)) continue;
                WorldgenRandom rng = new WorldgenRandom(new LegacyRandomSource(0L));
                rng.setLargeFeatureSeed(seed, ax, az);
                List<MineshaftPieces.Piece> mp =
                    MineshaftPieces.generate(rng, (ax << 4) + 2, (az << 4) + 2, false);
                int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
                int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
                for (MineshaftPieces.Piece pc : mp) {
                    minX = Math.min(minX, pc.box.minX); maxX = Math.max(maxX, pc.box.maxX);
                    minY = Math.min(minY, pc.box.minY); maxY = Math.max(maxY, pc.box.maxY);
                    minZ = Math.min(minZ, pc.box.minZ); maxZ = Math.max(maxZ, pc.box.maxZ);
                }

                int in3d = 0, inXZ = 0;
                Map<Integer, Integer> yHist = new HashMap<>();
                int yMin = Integer.MAX_VALUE, yMax = Integer.MIN_VALUE;
                int fullChunks = 0, otherChunks = 0;
                for (int cx = Math.floorDiv(minX, 16); cx <= Math.floorDiv(maxX, 16); cx++) {
                    for (int cz = Math.floorDiv(minZ, 16); cz <= Math.floorDiv(maxZ, 16); cz++) {
                        NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                        if (tn == null) continue;
                        Object st = tn.get("Status");
                        boolean full = st != null && st.toString().endsWith("full");
                        if (full) fullChunks++; else { otherChunks++; continue; }
                        Map<Integer, int[]> sec = decode(tn);
                        for (Map.Entry<Integer, int[]> e : sec.entrySet()) {
                            int sy = e.getKey();
                            int[] s = e.getValue();
                            for (int i = 0; i < 4096; i++) {
                                if (!isMine(s[i])) continue;
                                int lx = i & 15, lz = (i >> 4) & 15, ly = (i >> 8) & 15;
                                int wx = cx * 16 + lx, wy = sy * 16 + ly, wz = cz * 16 + lz;
                                if (wx < minX || wx > maxX || wz < minZ || wz > maxZ) continue;
                                inXZ++;
                                yHist.merge(wy, 1, Integer::sum);
                                yMin = Math.min(yMin, wy); yMax = Math.max(yMax, wy);
                                if (wy >= minY && wy <= maxY) in3d++;
                            }
                        }
                    }
                }
                // ★ 我方：在同一 3D 盒内数矿井方块（同签名、同过滤）
                int mine3d = 0, mineFull = 0, mineOther = 0;
                for (int cx = Math.floorDiv(minX, 16); cx <= Math.floorDiv(maxX, 16); cx++) {
                    for (int cz = Math.floorDiv(minZ, 16); cz <= Math.floorDiv(maxZ, 16); cz++) {
                        long key = (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
                        com.CharunCore.server.world.chunk.Chunk c = cache.get(key);
                        if (c == null) { c = gen.generate(cx, cz); cache.put(key, c); }
                        for (int y = Math.max(minY, -64); y <= Math.min(maxY, 319); y++) {
                            for (int lx = 0; lx < 16; lx++) {
                                for (int lz = 0; lz < 16; lz++) {
                                    int wx = cx * 16 + lx, wz = cz * 16 + lz;
                                    if (wx < minX || wx > maxX || wz < minZ || wz > maxZ) continue;
                                    if (isMine(c.getBlock(lx, y, lz))) mine3d++;
                                }
                            }
                        }
                    }
                }
                System.out.printf("锚点(%3d,%3d) 件=%-4d jar盒 X[%d..%d] Y[%d..%d] Z[%d..%d]"
                        + " | 真值3D盒内=%-5d 我方3D盒内=%-5d XZ投影(真)=%-5d (Y[%s..%s]) full区块=%d 其它=%d%n",
                    ax, az, mp.size(), minX, maxX, minY, maxY, minZ, maxZ,
                    in3d, mine3d, inXZ,
                    yMin == Integer.MAX_VALUE ? "-" : String.valueOf(yMin),
                    yMax == Integer.MIN_VALUE ? "-" : String.valueOf(yMax),
                    fullChunks, otherChunks);
                n++;
            }
        }
        System.out.println("锚点总数 = " + n);
        System.out.flush();
        System.exit(0);
    }

    private static boolean isMine(int st) {
        if (st == 0) return false;
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return false;
        int b = nm.indexOf('[');
        if (b >= 0) nm = nm.substring(0, b);
        return nm.equals("rail") || nm.equals("cobweb") || nm.equals("spawner");
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private ProbeMineshaftTruthVsJar() {}
}
