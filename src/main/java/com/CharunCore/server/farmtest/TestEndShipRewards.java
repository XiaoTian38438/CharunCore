package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.ItemFrameEntity;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.EndCityPieces;
import com.CharunCore.server.worldgen.structure2.LootTableLoader;
import com.CharunCore.server.worldgen.structure2.StructureMarkerProcessor;
import com.CharunCore.server.worldgen.structure2.StructureTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 【#45】末地船必须真的给鞘翅 + 战利品（此前因客户端崩溃一直"未验证"）。
 *
 * <p>原版 {@code EndCityPieces.handleDataMarker} 三条：
 * <pre>
 *   "Chest*"  -> 下方设箱子 + LootTable = minecraft:chests/end_city_treasure
 *   "Sentry*" -> 生成潜影贝
 *   "Elytra*" -> 生成 ItemFrame(朝 rotation.rotate(SOUTH)) 并 setItem(ELYTRA)
 * </pre>
 * 项目实现见 {@link StructureMarkerProcessor}。本用例**真跑一遍**：
 * 找一座带船的末地城 → 把船件放进 WorldGenLevel → 跑 marker 处理 →
 * 断言 ① 展示框存在且挂着鞘翅 ② 箱子方块存在且 BE 带 end_city_treasure ③ 该战利品表能真的掷出东西。
 *
 * <p>红测：把 {@code StructureMarkerProcessor} 里 Elytra 分支的 {@code setItem} 注释掉，
 * 断言 1 立刻红；把 {@code handleChest} 的 LootTable 改成别的表，断言 3 会红。
 */
public final class TestEndShipRewards {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.THE_END, 0, 200, 0);
        FarmHarness.section("#45 末地船：鞘翅 + 战利品");

        // ── 1) 找一座带船的末地城（固定种子序列，可复现）──
        EndCityPieces.CityPiece ship = null;
        long usedSeed = 0;
        for (long seed = 9000001L; seed < 9000001L + 4000 && ship == null; seed++) {
            List<EndCityPieces.CityPiece> ps = EndCityPieces.generate(seed, 0, 100, 0);
            for (EndCityPieces.CityPiece p : ps) {
                if (p.templateName().contains("ship")) { ship = p; usedSeed = seed; break; }
            }
        }
        h.expect("★ 能在种子序列里找到一座带「船」的末地城", ship != null);
        if (ship == null) { h.report("#45 末地船"); return; }
        h.note("船件 template=" + ship.templateName() + " rot=" + ship.rotation()
            + " seed=" + usedSeed + " box=" + ship.box());

        // ── 2) 放进 3×3 窗口（与 #49 的放置方式一致）──
        BoundingBox bb = ship.box();
        int ccx = (bb.minX + bb.maxX) / 2 >> 4;
        int ccz = (bb.minZ + bb.maxZ) / 2 >> 4;
        Map<Long, Chunk> window = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                window.put(WorldGenLevel.key(ccx + dx, ccz + dz), new Chunk(ccx + dx, ccz + dz));
            }
        }
        WorldGenLevel level = new WorldGenLevel(ccx, ccz, window, 1L, 63, 0, 256);
        ship.build(level);

        List<StructureTemplate.DataMarker> markers = level.getDataMarkers();
        int elytraMarkers = 0, chestMarkers = 0;
        for (StructureTemplate.DataMarker m : markers) {
            String md = m.metadata() == null ? "" : m.metadata();
            if (md.startsWith("Elytra")) elytraMarkers++;
            else if (md.startsWith("Chest")) chestMarkers++;
        }
        h.note("船件产生的 data marker：Elytra=" + elytraMarkers + " Chest=" + chestMarkers
            + " 合计=" + markers.size());
        h.expect("★ 船件里带 Elytra marker（原版船尾展示框）", elytraMarkers >= 1);
        h.expect("★ 船件里带 Chest marker（原版船内战利品）", chestMarkers >= 1);

        // ── 3) 跑 marker 处理 == 原版 handleDataMarker ──
        h.clearEntities();   // 保证下面的实体计数只反映本次船件
        StructureMarkerProcessor.process(level, DimensionType.THE_END);

        // 3a) 展示框 + 鞘翅
        int elytraId = BlockManager.getItemIdByName("elytra");
        h.expect("★ elytra 物品 id 可解析（实测 " + elytraId + "）", elytraId > 0);
        ItemFrameEntity frame = null;
        int frames = 0;
        for (Entity e : new ArrayList<>(EntityManager.getAllEntities())) {
            if (e instanceof ItemFrameEntity f) {
                frames++;
                if (f.itemId == elytraId) frame = f;
            }
        }
        h.note("生成的展示框 " + frames + " 个；挂鞘翅的 = " + (frame != null));
        h.expect("★ 船尾生成了展示框", frames >= 1);
        h.expect("★ 展示框里挂的是鞘翅（itemId 一致）", frame != null);
        if (frame != null) {
            h.expect("★ 鞘翅数量 = 1（实测 " + frame.itemCount + "）", frame.itemCount == 1);
            h.expect("★ 展示框在末地维度", frame.dim == DimensionType.THE_END);
            // 原版朝向来自 rotation.rotate(SOUTH) ⇒ 只能是 north/south/east/west 四值之一
            h.expect("★ 展示框朝向合法（facing 2..5，实测 " + frame.facing + "）",
                frame.facing >= 2 && frame.facing <= 5);
        }

        // 3b) 箱子方块 + 战利品表
        int chests = 0;
        boolean lootTableOk = false;
        String foundTable = "";
        for (Map.Entry<Long, Chunk> e : window.entrySet()) {
            int cx = (int) (e.getKey() >> 32);
            int cz = (int) (long) e.getKey();
            Chunk c = e.getValue();
            for (int rx = 0; rx < 16; rx++) {
                for (int rz = 0; rz < 16; rz++) {
                    for (int y = 0; y < 256; y++) {
                        if (!"chest".equals(BlockStateHelper.getName(c.getBlock(rx, y, rz)))) continue;
                        chests++;
                        org.cloudburstmc.nbt.NbtMap be = c.getBlockEntity(rx, y, rz);
                        if (be == null) continue;
                        String t = be.getString("LootTable", "");
                        if (t.contains("end_city_treasure")) { lootTableOk = true; foundTable = t; }
                    }
                }
            }
        }
        h.note("窗口内箱子 " + chests + " 个；带 end_city_treasure 的 = " + lootTableOk
            + (foundTable.isEmpty() ? "" : "（" + foundTable + "）"));
        h.expect("★ 船里真的放下了箱子方块", chests >= 1);
        h.expect("★ 箱子的 LootTable = minecraft:chests/end_city_treasure", lootTableOk);

        // ── 4) 该战利品表能真的掷出东西（不是空表） ──
        Map<Integer, LootTableLoader.LootEntry> slots =
            LootTableLoader.generateLootSlots("chests/end_city_treasure", 12345L, 27);
        int totalItems = 0;
        for (LootTableLoader.LootEntry le : slots.values()) totalItems += le.count;
        h.note("end_city_treasure 掷骰：占用槽位 " + slots.size() + " 个、物品合计 " + totalItems + " 件");
        h.expect("★ end_city_treasure 不是空表（掷出 ≥1 件，实测 " + totalItems + "）", totalItems >= 1);

        FarmHarness.teardownAll();
        h.report("#45 末地船奖励");
    }

    private TestEndShipRewards() {}
}
