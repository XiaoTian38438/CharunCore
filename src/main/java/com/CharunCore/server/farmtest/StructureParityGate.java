package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.entity.EndDragonFight;
import com.CharunCore.server.world.light.LightEngine;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.LootTableLoader;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureStart;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 跨维度结构真值对拍门禁（对比 tmp-truth/parity_vanilla.csv）。
 * 输出 parity_report.csv / parity_summary.json 与控制台摘要。
 */
public final class StructureParityGate {

    private StructureParityGate() {}

    public static void run() {
        FarmHarness.boot();
        BlockStateHelper.init();
        BlockManager.init();
        LightEngine.init();
        FarmHarness.section("Structure Parity Gate (3-dim)");

        File vanillaCsv = new File("../tmp-truth/parity_vanilla.csv");
        if (!vanillaCsv.exists()) {
            vanillaCsv = new File("tmp-truth/parity_vanilla.csv");
        }
        if (!vanillaCsv.exists()) {
            System.out.println("[PARITY] 找不到 parity_vanilla.csv: " + vanillaCsv.getAbsolutePath());
            return;
        }
        File outDir = vanillaCsv.getParentFile();
        List<String[]> rows = readCsv(vanillaCsv);
        System.out.println("[PARITY] 加载原版基线行数=" + rows.size());

        List<String> csvOut = new ArrayList<>();
        csvOut.add("dim,seed,setId,structId,cx,cz,vPieces,cPieces,cStructId,vBox,cBox,vPlaced,cPlaced,status,note");

        Map<String, Integer> statusCounts = new LinkedHashMap<>();
        Map<String, String> perStructSummary = new LinkedHashMap<>();

        // 缓存 (dim, seed) 生成器以避免重复构建噪声路由器
        Map<String, DensityRouterChunkGenerator[]> genCache = new LinkedHashMap<>();
        int rowIdx = 0;

        for (String[] r : rows) {
            rowIdx++;
            if (r.length < 14) continue;
            String dimStr = r[0];
            long seed = Long.parseLong(r[1]);
            String setId = r[2];
            String structId = r[3];
            int cx = Integer.parseInt(r[4]);
            int cz = Integer.parseInt(r[5]);
            int vPieces = Integer.parseInt(r[6]);
            int vMinX = Integer.parseInt(r[7]), vMinY = Integer.parseInt(r[8]), vMinZ = Integer.parseInt(r[9]);
            int vMaxX = Integer.parseInt(r[10]), vMaxY = Integer.parseInt(r[11]), vMaxZ = Integer.parseInt(r[12]);
            int vPlaced = Integer.parseInt(r[13]);

            DimensionType dim = switch (dimStr) {
                case "nether" -> DimensionType.THE_NETHER;
                case "end" -> DimensionType.THE_END;
                default -> DimensionType.OVERWORLD;
            };

            String gk = dimStr + ":" + seed;
            DensityRouterChunkGenerator[] gens = genCache.get(gk);
            if (gens == null) {
                gens = new DensityRouterChunkGenerator[]{
                    new DensityRouterChunkGenerator(seed, dim),
                    new DensityRouterChunkGenerator(seed, dim)
                };
                genCache.put(gk, gens);
            }
            DensityRouterChunkGenerator genBase = gens[0];
            DensityRouterChunkGenerator genFull = gens[1];

            StructureManager2 mgr = StructureManager2.getInstance();
            mgr.clear();

            StructureManager2.DISABLED = true;
            Chunk bc = genBase.generate(cx, cz);
            StructureManager2.DISABLED = false;
            Chunk fc = genFull.generate(cx, cz);

            List<StructureStartLike> starts = new ArrayList<>(mgr.getStartsForChunk(dim, cx, cz));
            StructureStartLike matched = null;
            for (StructureStartLike s : starts) {
                if (structId.equals(s.getStructureId())) { matched = s; break; }
            }
            if (matched == null && !starts.isEmpty()) matched = starts.get(0);

            int cPieces = 0;
            String cStructId = matched != null ? String.valueOf(matched.getStructureId()) : "none";
            String cBoxStr = "none";
            int cPlaced = countDiff(bc, fc, dim);
            String status;
            String note = "";

            if (matched != null) {
                BoundingBox cbb = matched.getBoundingBox();
                cPieces = matched.getPieceCount();
                if (cbb != null) {
                    cBoxStr = cbb.minX + ".." + cbb.maxX + "," + cbb.minY + ".." + cbb.maxY + "," + cbb.minZ + ".." + cbb.maxZ;
                }
            }
            if (rowIdx % 10 == 0 || rowIdx == rows.size()) {
                System.out.println("[PARITY] 进度 " + rowIdx + "/" + rows.size() + " (" + dimStr + "/" + structId + ")");
            }

            if (cPlaced == 0 && matched == null) {
                status = "MISSING";
                note = "no_start_and_zero_diff";
            } else if (!structId.equals(cStructId) && matched == null) {
                status = "NO_START_NONJIGSAW";
                note = "placed_without_start=" + cPlaced;
            } else if (!structId.equals(cStructId)) {
                status = "ID_MISMATCH";
                note = "vanilla=" + structId + ",charun=" + cStructId;
            } else if (vPieces > 0 && Math.abs(vPieces - cPieces) > Math.max(2, vPieces / 3)) {
                status = "PIECES_DIFF";
                note = "v=" + vPieces + ",c=" + cPieces;
            } else {
                status = "OK_BASIC";
            }

            statusCounts.merge(status, 1, Integer::sum);
            perStructSummary.putIfAbsent(dimStr + "/" + structId, status + " (vP=" + vPieces + ",cP=" + cPieces + ",cPl=" + cPlaced + ")");

            String vBoxStr = vMinX + ".." + vMaxX + "," + vMinY + ".." + vMaxY + "," + vMinZ + ".." + vMaxZ;
            csvOut.add(String.format("%s,%d,%s,%s,%d,%d,%d,%d,%s,\"%s\",\"%s\",%d,%d,%s,%s",
                    dimStr, seed, setId, structId, cx, cz, vPieces, cPieces, cStructId, vBoxStr, cBoxStr, vPlaced, cPlaced, status, note));

            genBase.purgeChunkCache(new ArrayList<>(genBase.chunkCacheKeys()));
            genFull.purgeChunkCache(new ArrayList<>(genFull.chunkCacheKeys()));
            mgr.clear();
        }

        // 附加检查：末地祭坛 / 战利品 / spawn_overrides
        int portalBlocks = checkEndPortalParity();
        String lootNote = checkEndCityLootParity();
        int overrideCount = checkSpawnOverridesLoaded();

        File reportCsv = new File(outDir, "parity_report.csv");
        try (PrintWriter pw = new PrintWriter(new FileWriter(reportCsv, StandardCharsets.UTF_8))) {
            for (String line : csvOut) pw.println(line);
        } catch (Exception e) {
            System.out.println("[PARITY] 写报告失败: " + e);
        }

        File summaryJson = new File(outDir, "parity_summary.json");
        try (PrintWriter pw = new PrintWriter(new FileWriter(summaryJson, StandardCharsets.UTF_8))) {
            pw.println("{");
            pw.println("  \"totalRows\": " + rows.size() + ",");
            pw.println("  \"endPortalNonAirBlocks\": " + portalBlocks + ",");
            pw.println("  \"endCityLoot1000Rolls\": \"" + lootNote + "\",");
            pw.println("  \"spawnOverridesLoadedCount\": " + overrideCount + ",");
            pw.println("  \"statusCounts\": {");
            int si = 0;
            for (var en : statusCounts.entrySet()) {
                pw.println("    \"" + en.getKey() + "\": " + en.getValue() + (++si < statusCounts.size() ? "," : ""));
            }
            pw.println("  },");
            pw.println("  \"perStructure\": {");
            int pi = 0;
            for (var en : perStructSummary.entrySet()) {
                pw.println("    \"" + en.getKey() + "\": \"" + en.getValue() + "\"" + (++pi < perStructSummary.size() ? "," : ""));
            }
            pw.println("  }");
            pw.println("}");
        } catch (Exception e) {
            System.out.println("[PARITY] 写 JSON 失败: " + e);
        }

        System.out.println("[PARITY] 汇总: " + statusCounts);
        System.out.println("[PARITY] EndPortal non-air(no pillars expected=81): " + portalBlocks);
        System.out.println("[PARITY] EndCityLoot(1000 rolls): " + lootNote);
        System.out.println("[PARITY] SpawnOverrides loaded: " + overrideCount);
        System.out.println("[PARITY] 报告已输出: " + reportCsv.getPath());
    }

    private static int checkEndPortalParity() {
        // TestEndExitPortal / EndDragonFight onDragonDeath check (clear 9x34x9 probe box first)
        try {
            int py = EndDragonFight.getPodiumY();
            for (int dx = -4; dx <= 4; dx++) {
                for (int dy = -1; dy <= 32; dy++) {
                    for (int dz = -4; dz <= 4; dz++) {
                        com.CharunCore.server.world.WorldManager.setBlock(DimensionType.THE_END, dx, py + dy, dz, 0);
                    }
                }
            }
            EndDragonFight.buildExitPortalForTest();
            int count = 0;
            for (int dx = -4; dx <= 4; dx++) {
                for (int dy = -1; dy <= 32; dy++) {
                    for (int dz = -4; dz <= 4; dz++) {
                        int st = com.CharunCore.server.world.WorldManager.getBlockState(DimensionType.THE_END, dx, py + dy, dz);
                        if (st != 0) count++;
                    }
                }
            }
            return count;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static String checkEndCityLootParity() {
        Map<String, Integer> counts = new TreeMap<>();
        int totalItems = 0;
        for (int s = 1; s <= 1000; s++) {
            List<LootTableLoader.LootEntry> entries = LootTableLoader.generateLoot("chests/end_city_treasure", s);
            for (LootTableLoader.LootEntry e : entries) {
                counts.merge(e.itemName, e.count, Integer::sum);
                totalItems += e.count;
            }
        }
        return "total=" + totalItems + ",elytra=" + counts.getOrDefault("elytra", 0)
                + ",diamond=" + counts.getOrDefault("diamond", 0)
                + ",saddle=" + counts.getOrDefault("saddle", 0);
    }

    private static int checkSpawnOverridesLoaded() {
        int c = 0;
        for (String id : List.of("fortress", "monument", "pillager_outpost", "swamp_hut", "ancient_city", "trial_chambers")) {
            StructureRegistry.ConfiguredStructure cs = StructureRegistry.get(id);
            if (cs != null && !cs.spawnOverrides.isEmpty()) c++;
        }
        return c;
    }

    private static int countDiff(Chunk a, Chunk b, DimensionType dim) {
        if (a == null || b == null) return 0;
        int diff = 0;
        int minY = dim.minY, maxY = dim.minY + dim.height;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int y = minY; y < maxY; y++) {
                    if (a.getBlock(lx, y, lz) != b.getBlock(lx, y, lz)) diff++;
                }
            }
        }
        return diff;
    }

    private static List<String[]> readCsv(File f) {
        List<String[]> list = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(f, StandardCharsets.UTF_8))) {
            String header = br.readLine();
            String line;
            while ((line = br.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                int q = line.indexOf(",\"");
                String head = q > 0 ? line.substring(0, q) : line;
                list.add(head.split(","));
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return list;
    }
}
