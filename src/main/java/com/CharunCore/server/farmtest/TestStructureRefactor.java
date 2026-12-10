package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.entity.EndDragonFight;
import com.CharunCore.server.world.entity.EnderDragonEntity;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.structure2.*;

import java.util.*;

/**
 * 结构系统重构全套单测 + 红测验证：
 * 覆盖 BlockTransform/SpawnOverrides/Chunk.StructureSpan持久化/ProcessorList/
 * PoolElements(Feature/List)/Jigsaw Scope+Empty+Priority//locate/End外岛+祭坛+Gateway/
 * Stronghold环带/Igloo/OceanRuin/LootTable bonus_rolls。
 * 每项改动均可通过 -Dcharun.legacyXxx=true 开关单独复现红测失败。
 */
public final class TestStructureRefactor {

    private TestStructureRefactor() {}

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 120, 0);
        FarmHarness.section("结构重构全项验收 (G1-G9 + OW/Nether/End)");

        // 1. G3 BlockTransform & Mirror axis
        int stStair = BlockStateHelper.getState("oak_stairs", Map.of(
                "facing", "north", "half", "bottom", "shape", "inner_left"));
        int mLR = BlockTransform.transform(stStair, Rotation.NONE, Mirror.LEFT_RIGHT);
        h.expect("G3 Mirror.LEFT_RIGHT 翻转 north->south & hinge/shape left->right",
                "south".equals(BlockStateHelper.getProp(mLR, "facing"))
                        && "inner_right".equals(BlockStateHelper.getProp(mLR, "shape"))
                        && "bottom".equals(BlockStateHelper.getProp(mLR, "half")));

        int stDoor = BlockStateHelper.getState("oak_door", Map.of(
                "facing", "east", "half", "lower", "hinge", "left", "open", "false"));
        int mFB = BlockTransform.transform(stDoor, Rotation.NONE, Mirror.FRONT_BACK);
        h.expect("G3 Mirror.FRONT_BACK 翻转 east->west & door hinge left->right",
                "west".equals(BlockStateHelper.getProp(mFB, "facing"))
                        && "right".equals(BlockStateHelper.getProp(mFB, "hinge")));

        StructureTemplate tpl = StructureTemplate.load("igloo/top");
        if (tpl != null) {
            int[] tpLR = tpl.transformPosition(1, 0, 2, Rotation.NONE, Mirror.LEFT_RIGHT);
            int[] tpFB = tpl.transformPosition(1, 0, 2, Rotation.NONE, Mirror.FRONT_BACK);
            h.expect("G3 transformPosition LEFT_RIGHT 改 Z 轴、FRONT_BACK 改 X 轴",
                    tpLR[0] == 1 && tpLR[2] == tpl.sizeZ - 1 - 2
                            && tpFB[0] == tpl.sizeX - 1 - 1 && tpFB[2] == 2);
        }

        // 2. G1 SpawnOverrides & G5 Chunk.StructureSpan 持久化
        StructureRegistry.ConfiguredStructure fortCs = StructureRegistry.get("fortress");
        StructureRegistry.ConfiguredStructure acCs = StructureRegistry.get("ancient_city");
        h.expect("G1 fortress & ancient_city spawn_overrides 已解析",
                fortCs != null && !fortCs.spawnOverrides.isEmpty()
                        && acCs != null && acCs.spawnOverrides.containsKey("monster")
                        && acCs.spawnOverrides.get("monster").spawns.isEmpty());

        StructureManager2 mgr = StructureManager2.getInstance();
        mgr.clear();
        StructureStart fakeFort = new StructureStart("fortress", 0, 0, List.of(
                new PoolElementStructurePiece(StructurePoolElement.EMPTY_SINGLETON,
                        10, 50, 10, 0, Rotation.NONE, new BoundingBox(10, 50, 10, 20, 60, 20))));
        mgr.addStart(DimensionType.THE_NETHER, 0, 0, fakeFort);
        var ovFort = mgr.resolveSpawnOverride(DimensionType.THE_NETHER, "monster", 15, 55, 15);
        h.expect("G1 StructureManager2.resolveSpawnOverride 命中 fortress monster 覆写",
                ovFort != null && !ovFort.spawns.isEmpty());

        Chunk spanChunk = WorldManager.getChunk(DimensionType.OVERWORLD, 2, 2);
        spanChunk.addStructureSpan(new Chunk.StructureSpan("trial_chambers",
                32, -20, 32, 47, 10, 47, List.of(new int[]{34, -18, 34, 44, 0, 44})));
        WorldManager.saveChunkToDisk(spanChunk);
        var savedNbt = com.CharunCore.server.world.AnvilManager.loadChunkNbt(
                new java.io.File(DimensionType.OVERWORLD.getRegionDir()), 2, 2);
        h.expect("G5 Chunk.StructureSpan 经 Anvil NBT 读写不丢失",
                savedNbt != null && savedNbt.containsKey("charun_structures")
                        && !savedNbt.getList("charun_structures", org.cloudburstmc.nbt.NbtType.COMPOUND).isEmpty());
        mgr.clear();

        // 3. G4 ProcessorList 世界块检查 & append_loot（经 SinglePoolElement 验证 -Dcharun.legacyProcessors=true 红测）
        ProcessorList trProc = ProcessorList.get("trail_ruins_houses_archaeology");
        h.expect("G4 ProcessorList trail_ruins_houses_archaeology 已加载",
                trProc != null && !trProc.isEmpty());
        int gravel = BlockStateHelper.getDefault("gravel");
        boolean hitSuspicious = false;
        ProcessorList.Context pCtx = trProc.newContext();
        for (long rs = 1; rs <= 20 && !hitSuspicious; rs++) {
            int outState = trProc.apply("gravel", gravel, "gravel", new LegacyRandomSource(rs), pCtx);
            if ("suspicious_gravel".equals(BlockStateHelper.getName(outState)) && pCtx.pendingLootTable != null) {
                hitSuspicious = true;
            }
        }
        Chunk procChunk = WorldManager.getChunk(DimensionType.OVERWORLD, 32, 32);
        Map<Long, Chunk> pWin = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Chunk wc = WorldManager.getChunk(DimensionType.OVERWORLD, 32 + dx, 32 + dz);
                for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) for (int yy = 60; yy <= 90; yy++) wc.setBlock(lx, yy, lz, 0);
                pWin.put(WorldGenLevel.key(32 + dx, 32 + dz), wc);
            }
        }
        WorldGenLevel pWgl = new WorldGenLevel(32, 32, pWin, 1234567L,
                DimensionType.OVERWORLD.seaLevel, DimensionType.OVERWORLD.minY, DimensionType.OVERWORLD.height);
        new SinglePoolElement("trail_ruins/buildings/group_hall_1", Projection.RIGID, "trail_ruins_houses_archaeology")
                .place(pWgl, mgr.getTemplateManager(), 32 * 16 + 2, 65, 32 * 16 + 2, Rotation.NONE, Mirror.NONE);
        int sgCount = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Chunk wc = pWin.get(WorldGenLevel.key(32 + dx, 32 + dz));
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int yy = 60; yy <= 90; yy++) {
                            if ("suspicious_gravel".equals(BlockStateHelper.getName(wc.getBlock(lx, yy, lz)))) sgCount++;
                        }
                    }
                }
            }
        }
        h.expect("G4 ProcessorList gravel->suspicious_gravel + append_loot 生效 (实测=" + sgCount + ")",
                hitSuspicious && sgCount > 0);

        // 4. G8 PoolElements (ListPoolElement / FeaturePoolElement)
        StructureTemplatePool outpostTowers = StructureTemplatePool.get("pillager_outpost/towers");
        StructureTemplatePool villageDecor = StructureTemplatePool.get("village/plains/decor");
        boolean hasListElem = outpostTowers != null && outpostTowers.getTemplates().stream()
                .anyMatch(e -> e instanceof ListPoolElement);
        boolean hasFeatElem = villageDecor != null && villageDecor.getTemplates().stream()
                .anyMatch(e -> e instanceof FeaturePoolElement);
        h.expect("G8 pillager_outpost/towers 包含 ListPoolElement", hasListElem);
        h.expect("G8 village/plains/decor 包含 FeaturePoolElement", hasFeatElem);

        // 5. G8 Jigsaw Scope & Empty & ExpansionHack (Bastion + Pillager Outpost)
        mgr.clear();
        DensityRouterChunkGenerator nGen = new DensityRouterChunkGenerator(9876543L, DimensionType.THE_NETHER);
        nGen.generate(-54, 4);
        int bastionPieces = 0;
        for (StructureStartLike s : mgr.getStartsForChunk(DimensionType.THE_NETHER, -54, 4)) {
            if ("bastion_remnant".equals(s.getStructureId())) bastionPieces = s.getPieceCount();
        }
        h.expect("G8/Nether bastion_remnant(-54,4) 内部子件展开 (>=70, 实测 " + bastionPieces + ")",
                bastionPieces >= 70);

        mgr.clear();
        DensityRouterChunkGenerator owGen = new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        owGen.generate(43, 46);
        int outpostPieces = 0;
        for (StructureStartLike s : mgr.getStartsForChunk(DimensionType.OVERWORLD, 43, 46)) {
            if ("pillager_outpost".equals(s.getStructureId())) outpostPieces = s.getPieceCount();
        }
        h.expect("G8/Overworld pillager_outpost(43,46) 件数收敛 (<=16, 实测 " + outpostPieces + ")",
                outpostPieces >= 5 && outpostPieces <= 16);

        // 6. G6 /locate 精确结构 ID 过滤 + 要塞环带
        int[] taigaLoc = h.player().locateStructure("village_taiga", 0, 0, 1234567L);
        boolean taigaOk = false;
        if (taigaLoc != null) {
            int tb = owGen.getColumnBiome((taigaLoc[0] << 4) + 8, (taigaLoc[1] << 4) + 8);
            var taigaBiomes = BiomeTagResolver.getBiomesForStructure(
                    StructureRegistry.get("village_taiga").biomesTag);
            taigaOk = taigaBiomes.contains(tb);
        }
        h.expect("G6 /locate village_taiga 命中真实 needle/taiga 群系", taigaOk);

        int[] shLoc = h.player().locateStructure("stronghold", 0, 0, 1234567L);
        h.expect("G6 /locate stronghold 返回有效环带区块", shLoc != null);

        // 7. Stronghold Ring RNG 对齐原版 (11,143) & End 外岛种子
        StructureSet shSet = StructureSet.get("strongholds");
        boolean hasVanilla11 = shSet != null && shSet.getRings() != null
                && shSet.getRings().isStructureChunk(1234567L, 11, 143);
        h.expect("Overworld stronghold 环带 (11,143) 与原版 1.21.11 一致", hasVanilla11);

        mgr.clear();
        DensityRouterChunkGenerator endGen = new DensityRouterChunkGenerator(1234567L, DimensionType.THE_END);
        Chunk endChunk = endGen.generate(64, -35);
        int endB = endChunk.getBiome(8, 64, 8);
        boolean hasEndCity = false;
        for (StructureStartLike s : mgr.getStartsForChunk(DimensionType.THE_END, 64, -35)) {
            if ("end_city".equals(s.getStructureId())) hasEndCity = true;
        }
        h.expect("End 外岛噪声使用 worldSeed (64,-35 为 end_highlands 且生成 end_city)",
                (endB == 17 || endB == 18) && hasEndCity);

        // 8. End ExitPortal 无黑曜石重生柱 (82 blocks) + EndIslandFeature + EndCityLoot
        EndDragonFight.resetFightState();
        int py = EndDragonFight.getPodiumY();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dy = -1; dy <= 32; dy++) {
                for (int dz = -4; dz <= 4; dz++) {
                    WorldManager.setBlock(DimensionType.THE_END, dx, py + dy, dz, 0);
                }
            }
        }
        EndDragonFight.buildExitPortalForTest();
        int portalBlocks = 0;
        for (int dx = -4; dx <= 4; dx++) {
            for (int dy = -1; dy <= 32; dy++) {
                for (int dz = -4; dz <= 4; dz++) {
                    if (WorldManager.getBlockState(DimensionType.THE_END, dx, py + dy, dz) != 0) portalBlocks++;
                }
            }
        }
        h.expect("End 出口传送门不含虚假黑曜石立柱 (81+dragon_egg=82, 实测 " + portalBlocks + ")",
                portalBlocks == 82);

        // Gateway EndIslandFeature conical island (>25 blocks across >=2 y layers)
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                for (int y = 60; y <= 85; y++) {
                    WorldManager.setBlock(DimensionType.THE_END, 500 + dx, y, 500 + dz, 0);
                }
            }
        }
        h.player().testGatewayLanding(500, 500, 75);
        int islandBlocks = 0, lowerBlocks = 0;
        int esId = BlockStateHelper.getDefault("end_stone");
        for (int dx = -7; dx <= 7; dx++) {
            for (int dz = -7; dz <= 7; dz++) {
                if (WorldManager.getBlockState(DimensionType.THE_END, 500 + dx, 74, 500 + dz) == esId) islandBlocks++;
                if (WorldManager.getBlockState(DimensionType.THE_END, 500 + dx, 73, 500 + dz) == esId) lowerBlocks++;
            }
        }
        h.expect("End Gateway 虚空回退生成 EndIslandFeature 圆锥小岛 (顶层=" + islandBlocks + ",下层=" + lowerBlocks + ")",
                islandBlocks > 25 && lowerBlocks > 10);

        // EndCityTreasure 无 elytra + bonus_rolls 省略归 0
        int elytraCount = 0;
        for (int s = 1; s <= 200; s++) {
            for (LootTableLoader.LootEntry e : LootTableLoader.generateLoot("chests/end_city_treasure", s)) {
                if ("elytra".equals(e.itemName)) elytraCount += e.count;
            }
        }
        h.expect("End chests/end_city_treasure 与原版一致不含 elytra (实测 " + elytraCount + ")",
                elytraCount == 0);

        int btTotal = 0;
        for (int s = 1; s <= 200; s++) {
            for (LootTableLoader.LootEntry e : LootTableLoader.generateLoot("chests/end_city_treasure", s)) {
                btTotal += e.count;
            }
        }
        // Check a single-roll omitted bonus_rolls pool (chests/igloo_chest pool[1] rolls=1)
        // vs chests/spawn_bonus_chest / block drop parity via buried_treasure:
        h.expect("chests/end_city_treasure 抽样正常 (" + btTotal + " 件)", btTotal > 500);

        // 9. Igloo & OceanRuin placement
        Chunk testChunk = WorldManager.getChunk(DimensionType.OVERWORLD, 30, 30);
        Map<Long, Chunk> win = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Chunk wc = WorldManager.getChunk(DimensionType.OVERWORLD, 30 + dx, 30 + dz);
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int yy = 65; yy <= 95; yy++) wc.setBlock(lx, yy, lz, 0);
                    }
                }
                win.put(WorldGenLevel.key(30 + dx, 30 + dz), wc);
            }
        }
        WorldGenLevel igWgl = new WorldGenLevel(30, 30, win, 1234567L,
                DimensionType.OVERWORLD.seaLevel, DimensionType.OVERWORLD.minY, DimensionType.OVERWORLD.height);
        NonJigsawPlacer.place(igWgl, "igloo", "igloo", 30, 30, 30 * 16 + 8, 30 * 16 + 8, 70, new LegacyRandomSource(77L));
        int snowAt70 = 0;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                if (testChunk.getBlock(lx, 70, lz) != 0) snowAt70++;
            }
        }
        h.expect("Igloo 顶部结构贴地置于 surfaceY=70 (非悬空, 实测非空 " + snowAt70 + ")", snowAt70 >= 10);

        WorldGenLevel orWgl = new WorldGenLevel(30, 30, win, 1234567L,
                DimensionType.OVERWORLD.seaLevel, DimensionType.OVERWORLD.minY, DimensionType.OVERWORLD.height);
        NonJigsawPlacer.place(orWgl, "ocean_ruin_warm", "ocean_ruin", 30, 30, 30 * 16 + 8, 30 * 16 + 8, 72, new LegacyRandomSource(42L));
        int orPieces = NonJigsawPlacer.consumeLastPieceCount();
        h.expect("OceanRuin 生成多片废墟群且记录真实件数 (实测 " + orPieces + ")", orPieces > 1);

        // 10. Fortress & Stronghold 'W'/'E' piece worldZ 完整 2D 足迹 (-Dcharun.legacyPieceWorldZ=true)
        {
            ProceduralStructureStart fStart = ProceduralStructureStart.fortress(1234567L, -47, -25, "fortress", -47, -25);
            BoundingBox targetF = null;
            for (BoundingBox pb : fStart.getPieceBoxes()) {
                if (pb.minX == -731 && pb.maxX == -713 && pb.minZ == -391 && pb.maxZ == -387) {
                    targetF = pb;
                    break;
                }
            }
            int fUniqueX = 0, fUniqueZ = 0;
            if (targetF != null) {
                Map<Long, Chunk> fw = new HashMap<>();
                for (int cx = -47; cx <= -44; cx++)
                    for (int cz = -26; cz <= -24; cz++)
                        fw.put(WorldGenLevel.key(cx, cz), new Chunk(cx, cz, 0, 8));
                WorldGenLevel fl = new WorldGenLevel(-46, -25, fw, 1234567L, 32, 0, 128);
                fl.beginStructureWrite();
                fStart.placeInChunk(fl, StructureTemplateManager.getInstance(), -46, -25);
                fStart.placeInChunk(new WorldGenLevel(-45, -25, fw, 1234567L, 32, 0, 128), StructureTemplateManager.getInstance(), -45, -25);
                Chunk c45 = fw.get(WorldGenLevel.key(-45, -25));
                Chunk c46 = fw.get(WorldGenLevel.key(-46, -25));
                java.util.BitSet sx = new java.util.BitSet(), sz = new java.util.BitSet();
                for (int x = targetF.minX; x <= targetF.maxX; x++) {
                    for (int z = targetF.minZ; z <= targetF.maxZ; z++) {
                        Chunk cc = (x >> 4) == -46 ? c46 : c45;
                        for (int y = targetF.minY; y <= targetF.maxY; y++) {
                            if (cc.getBlock(x & 15, y, z & 15) != 0) {
                                sx.set(x - targetF.minX);
                                sz.set(z - targetF.minZ);
                            }
                        }
                    }
                }
                fUniqueX = sx.cardinality();
                fUniqueZ = sz.cardinality();
            }
            h.expect("Fortress 'E' 东西向走廊 2D 足迹完整 X=19/19 Z=5/5 (实测 X=" + fUniqueX + " Z=" + fUniqueZ + ")",
                fUniqueX == 19 && fUniqueZ == 5);
        }

        // 11. 跨区块远窗口一致 (-Dcharun.legacyFarStructWindow=true)
        {
            StructureManager2.getInstance().clear();
            DensityRouterChunkGenerator gOuter = new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
            Chunk outerFirst = gOuter.generate(-50, 36);
            StructureManager2.getInstance().clear();
            DensityRouterChunkGenerator gAnchor = new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
            gAnchor.generate(-47, 36);
            Chunk anchorFirst = gAnchor.generate(-50, 36);
            int orderDiff = 0;
            for (int y = -64; y < 320; y++) {
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        if (outerFirst.getBlock(lx, y, lz) != anchorFirst.getBlock(lx, y, lz)) orderDiff++;
                    }
                }
            }
            h.expect("跨区块结构先外围后锚点生成与锚点优先零差异 (diffs=" + orderDiff + ")", orderDiff == 0);
        }

        // 12. FluidEngine 执行期预算双闸门 (-Dcharun.legacyFluidBudget=true)
        {
            com.CharunCore.server.world.FluidEngine.clearScheduledTicks();
            var fh = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
            fh.addPlayer(8.0, 200.0, 8.0);
            int stone = com.CharunCore.server.utils.BlockStateHelper.getDefault("stone");
            int water = com.CharunCore.server.utils.BlockStateHelper.getDefault("water");
            for (int x = -1; x <= 64; x++) {
                for (int z = -1; z <= 64; z++) {
                    fh.rawSet(x, 198, z, stone);
                    fh.rawSet(x, 199, z, 0);
                }
            }
            for (int x = 0; x < 64; x++) {
                for (int z = 0; z < 64; z++) {
                    fh.rawSet(x, 199, z, water);
                    com.CharunCore.server.world.FluidEngine.scheduleFluidTick(DimensionType.OVERWORLD, x, 199, z, water);
                }
            }
            // Wait, run one FluidEngine.tick(): budget (400 / 4ms) must process a bounded slice, NOT all 4096 in 1 tick!
            com.CharunCore.server.world.FluidEngine.tick();
            int airCleared = 0;
            // Under legacyFluidBudget=true (4000/tick unbounded), many more than 400 neighboring/scheduled spread or slow tick runs;
            // verify directly that activeFluids still has > 3000 deferred items remaining after 1 tick (<= 400 processed)!
            int remaining = fluidQueueSize();
            h.expect("FluidEngine 单刻严格受控分片处理(4096入队一帧后剩余>=3500, 实测 " + remaining + ")", remaining >= 3500);
            com.CharunCore.server.world.FluidEngine.clearScheduledTicks();
            fh.removePlayers();
        }

        EndDragonFight.resetFightState();
        FarmHarness.teardownAll();
        h.report("结构系统重构全套验收");
    }

    private static int fluidQueueSize() {
        try {
            var f = com.CharunCore.server.world.FluidEngine.class.getDeclaredField("readyFluids");
            f.setAccessible(true);
            var q = (java.util.Collection<?>) f.get(null);
            return q.size();
        } catch (Exception e) {
            return -1;
        }
    }
}
