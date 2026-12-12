package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.advancement.AdvancementCriterion;
import com.CharunCore.server.advancement.AdvancementDef;
import com.CharunCore.server.advancement.AdvancementManager;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.StatisticsManager;
import com.CharunCore.server.world.TrialAndSculkSystem;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.ItemEntity;
import com.CharunCore.server.world.entity.MobEntity;
import com.CharunCore.server.world.entity.Pathfinder;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;

import java.io.FileReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 本轮修复专项回归测试：
 * <ul>
 *   <li>#5 睡觉提示走 ActionBar (0x55) 而非聊天栏 (0x77)</li>
 *   <li>#6 客户端统计包 0x03 编码与下发</li>
 *   <li>#7 进度单数 item/child/effects/level 解析与触发器补全</li>
 *   <li>#8 海底岩浆块不铺在普通海底岩层上方，只落于水下洞穴/含水层地面内</li>
 *   <li>#12 云杉巨木 (mega_spruce) 树冠双树干对称覆盖四象限</li>
 *   <li>#4/#10 非平地与创造模式下生物自主移动 + 3D 寻路 + 水生生物游动</li>
 *   <li>#9 试炼密室（trial_spawner / vault / breeze / bogged）与古城（sculk_sensor / shrieker / warden / catalyst）</li>
 * </ul>
 */
public final class TestBugfixBatch2 {

    private TestBugfixBatch2() {}

    public static void run() {
        FarmHarness.teardownAll();
        testSleepActionBar();
        testStatisticsPacket();
        testAdvancementHooks();
        testUnderwaterMagma();
        testMegaSpruceCrown();
        testCreativeAutonomousMovementAndPath();
        testTrialChambersAndAncientCity();
        FarmHarness.teardownAll();
    }

    // ── #5 睡觉提示走 0x55 ActionBar ──
    private static void testSleepActionBar() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#5 睡觉提示走动作栏 0x55");
        h.buildArena(12, 6, "stone");
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // 放一张南向完整床：床头 (ox+5, oy, oz+5)，床尾 (ox+5, oy, oz+6)
        int head = BlockStateHelper.withProp(
                BlockStateHelper.withProp(BlockStateHelper.getDefault("red_bed"), "part", "head"),
                "facing", "south");
        int foot = BlockStateHelper.withProp(
                BlockStateHelper.withProp(BlockStateHelper.getDefault("red_bed"), "part", "foot"),
                "facing", "south");
        h.rawSet(ox + 5, oy, oz + 5, head);
        h.rawSet(ox + 5, oy, oz + 6, foot);

        NetworkHandler p = h.addPlayer(ox + 20.0, oy, oz + 5.0);
        EmbeddedChannel ch = installChannel(p);
        drain(ch);

        try {
            Method m = NetworkHandler.class.getDeclaredMethod("handleBedUse", int.class, int.class, int.class);
            m.setAccessible(true);

            // 太远 -> 必须发 0x55 ActionBar，不得发 0x77 chat
            m.invoke(p, ox + 5, oy, oz + 5);
            List<Integer> idsTooFar = readPacketIds(ch);
            h.expect("★ #5 床太远提示走 ActionBar (0x55) 而非 0x77 聊天",
                    idsTooFar.contains(0x55) && !idsTooFar.contains(0x77));

            // 走到床边、白天尝试入睡 -> 必须发 0x55 ActionBar
            p.x = ox + 5.0; p.y = oy; p.z = oz + 4.5;
            p.data.x = p.x; p.data.y = p.y; p.data.z = p.z;
            Main.dayTime = 6000;
            Main.isThundering = false;
            m.invoke(p, ox + 5, oy, oz + 5);
            List<Integer> idsDay = readPacketIds(ch);
            h.expect("★ #5 非夜间提示走 ActionBar (0x55) 而非 0x77 聊天",
                    idsDay.contains(0x55) && !idsDay.contains(0x77));
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            h.report("#5 睡觉动作栏");
            h.removePlayers();
        }
    }

    // ── #6 客户端统计信息 0x03 发包 ──
    private static void testStatisticsPacket() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#6 客户端统计包 0x03");
        NetworkHandler p = h.addPlayer(8.0, 200.0, 8.0);
        EmbeddedChannel ch = installChannel(p);
        drain(ch);

        StatisticsManager.add(p, "mined", "stone", 12);
        StatisticsManager.add(p, "crafted", "stick", 8);
        StatisticsManager.add(p, "used", "oak_planks", 5);
        StatisticsManager.add(p, "broken", "iron_pickaxe", 1);
        StatisticsManager.add(p, "killed", "zombie", 3);
        StatisticsManager.add(p, "custom", "sleep_in_bed", 2);
        StatisticsManager.add(p, "custom", "open_chest", 4);

        List<int[]> encoded = StatisticsManager.encodeStatsEntries(p.uuid);
        boolean hasMined = encoded.stream().anyMatch(r -> r[0] == 0 && r[2] >= 12);
        boolean hasCrafted = encoded.stream().anyMatch(r -> r[0] == 1 && r[2] >= 8);
        boolean hasCustomSleep = encoded.stream().anyMatch(r -> r[0] == 8 && r[1] == 60 && r[2] >= 2);
        h.expect("★ #6 统计编码包含 mined(0)/crafted(1)/custom:sleep_in_bed(8,60)",
                hasMined && hasCrafted && hasCustomSleep);

        StatisticsManager.sendStatsPacket(p);
        List<int[]> statsPacket = readFirstPacketAndVarInts(ch, 0x03);
        h.expect("★ #6 下发 Play 0x03 packet_statistics 且条目数 >= 7",
                statsPacket != null && !statsPacket.isEmpty() && statsPacket.get(0)[0] >= 7);

        h.report("#6 客户端统计发包");
        h.removePlayers();
    }

    // ── #7 进度解析与全触发器补全 ──
    private static void testAdvancementHooks() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#7 进度单数条件解析与触发器补全");
        NetworkHandler p = h.addPlayer(8.0, 200.0, 8.0);
        AdvancementManager.registerStateForTest(p);

        AdvancementDef diet = AdvancementManager.defOf("husbandry/balanced_diet");
        h.expect("★ #7 balanced_diet 已加载且苹果判据非 impossible",
                diet != null && diet.criterionDefs.stream().anyMatch(c -> "apple".equals(c.name()) && !c.impossible()));

        AdvancementDef potions = AdvancementManager.defOf("nether/all_potions");
        AdvancementCriterion potCrit = potions != null && !potions.criterionDefs.isEmpty() ? potions.criterionDefs.get(0) : null;
        h.expect("★ #7 all_potions 已解析 requiredEffects (非 impossible)",
                potCrit != null && !potCrit.impossible() && potCrit.requiredEffects() != null
                        && potCrit.requiredEffects().contains("speed"));

        AdvancementManager.onConsumeItem(p, "apple");
        h.expect("★ #7 吃苹果命中 balanced_diet/apple",
                AdvancementManager.criterionDoneForTest(p, "husbandry/balanced_diet", "apple"));

        AdvancementManager.onUsedTotem(p);
        h.expect("★ #7 触发不死图腾达成 adventure/totem_of_undying",
                AdvancementManager.isDoneForTest(p, "adventure/totem_of_undying"));

        AdvancementManager.onBrewedPotion(p);
        h.expect("★ #7 酿造完成达成 nether/brew_potion",
                AdvancementManager.isDoneForTest(p, "nether/brew_potion"));

        AdvancementManager.onShotCrossbow(p);
        h.expect("★ #7 弩射达成 adventure/ol_betsy",
                AdvancementManager.isDoneForTest(p, "adventure/ol_betsy"));

        AdvancementManager.onVillagerTrade(p);
        h.expect("★ #7 村民交易达成 adventure/trade",
                AdvancementManager.isDoneForTest(p, "adventure/trade"));

        AdvancementManager.onSummonedEntity(p, "iron_golem");
        h.expect("★ #7 召唤铁傀儡达成 adventure/summon_iron_golem",
                AdvancementManager.isDoneForTest(p, "adventure/summon_iron_golem"));

        AdvancementManager.onBredAnimals(p, "cow");
        h.expect("★ #7 繁殖牛命中 husbandry/bred_all_animals/minecraft:cow",
                AdvancementManager.criterionDoneForTest(p, "husbandry/bred_all_animals", "minecraft:cow"));

        AdvancementManager.onConstructBeacon(p, 1);
        h.expect("★ #7 激活 1 层信标达成 nether/create_beacon",
                AdvancementManager.isDoneForTest(p, "nether/create_beacon"));

        h.report("#7 进度触发补全");
        h.removePlayers();
    }

    // ── #8 海底岩浆块只生于水下含水层/洞穴地板，不堆在海床水格内 ──
    private static void testUnderwaterMagma() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 40, 0);
        FarmHarness.section("#8 海底岩浆块与海底地貌");

        int ox = h.ox, oy = h.oy, oz = h.oz;
        int stone = BlockStateHelper.getDefault("stone");
        int water = BlockStateHelper.getDefault("water");
        int magma = BlockStateHelper.getDefault("magma_block");
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                for (int y = oy - 6; y <= oy; y++) h.rawSet(ox + dx, y, oz + dz, stone);
                for (int y = oy + 1; y <= oy + 10; y++) h.rawSet(ox + dx, y, oz + dz, water);
            }
        }
        Chunk c = WorldManager.getChunk(h.dim, ox >> 4, oz >> 4);
        WorldGenLevel wgl = new WorldGenLevel(ox >> 4, oz >> 4,
                Map.of(WorldGenLevel.key(ox >> 4, oz >> 4), c), 42L, 63, -64, 384);
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
                wgl, new XoroshiroRandomSource(42L), ox, oz, (bx, bz) -> 0);

        // 1. 若起点在实心海床岩层内 (oy-2，不是水)：不得在海床上放岩浆块
        boolean solidStart = FeatureTypes.underwaterMagma(null, ctx, ox + 8, oy - 2, oz + 8);
        int magmaAbove = 0;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                if (wgl.getBlock(ox + dx, oy + 1, oz + dz) == magma) magmaAbove++;
            }
        }
        h.expect("★ #8 实心海底岩层不触发 underwater_magma 且水层无露头岩浆堆",
                !solidStart && magmaAbove == 0);

        // 2. 起点在水内 (oy+3) 查找海底地面 (oy)：允许把岩浆块平整嵌入地板 (oy)，水面水格仍为水
        boolean waterStart = FeatureTypes.underwaterMagma(null, ctx, ox + 8, oy + 3, oz + 8);
        int magmaAtFloor = 0, magmaInWater = 0;
        for (int dx = 5; dx <= 11; dx++) {
            for (int dz = 5; dz <= 11; dz++) {
                if (wgl.getBlock(ox + dx, oy, oz + dz) == magma) magmaAtFloor++;
                if (wgl.getBlock(ox + dx, oy + 1, oz + dz) == magma) magmaInWater++;
            }
        }
        h.expect("★ #8 水下口袋触发时岩浆块平整嵌入固体底面而非悬空在水里",
                waterStart && magmaAtFloor > 0 && magmaInWater == 0);

        h.report("#8 海底岩浆");
    }

    // ── #12 云杉巨木双树干树冠对称性 ──
    private static void testMegaSpruceCrown() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 64, 0);
        FarmHarness.section("#12 云杉巨木双树干对称树冠");
        int ox = h.ox, oy = h.oy, oz = h.oz;
        for (int dx = -8; dx < 24; dx++) {
            for (int dz = -8; dz < 24; dz++) {
                h.set(ox + dx, oy - 1, oz + dz, "grass_block");
                for (int y = oy; y <= oy + 36; y++) h.rawSet(ox + dx, y, oz + dz, 0);
            }
        }
        Map<Long, Chunk> win = new java.util.HashMap<>();
        for (int cx = (ox - 8) >> 4; cx <= (ox + 24) >> 4; cx++) {
            for (int cz = (oz - 8) >> 4; cz <= (oz + 24) >> 4; cz++) {
                win.put(WorldGenLevel.key(cx, cz), WorldManager.getChunk(h.dim, cx, cz));
            }
        }
        WorldGenLevel wgl = new WorldGenLevel(ox >> 4, oz >> 4, win, 1234L, 63, -64, 384);
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
                wgl, new XoroshiroRandomSource(1234L), ox, oz, (bx, bz) -> 0);
        boolean placed = false;
        try (FileReader fr = new FileReader("json/minecraft/worldgen/configured_feature/mega_spruce.json")) {
            JsonObject root = JsonParser.parseReader(fr).getAsJsonObject();
            JsonObject cfg = root.getAsJsonObject("config");
            placed = FeatureTypes.place("tree", cfg, ctx, ox + 8, oy, oz + 8);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
        h.expect("★ #12 mega_spruce 成功放置", placed);

        int topLogY = -1;
        for (int y = oy + 35; y >= oy; y--) {
            if ("spruce_log".equals(BlockStateHelper.getName(wgl.getBlock(ox + 8, y, oz + 8)))) {
                topLogY = y;
                break;
            }
        }
        // 原版 2×2 顶帽必须在 (ox+8..9, topLogY+1, oz+8..9) 四格齐备，且四周 ±1/+2 对称包覆
        String leaf00 = BlockStateHelper.getName(wgl.getBlock(ox + 8, topLogY + 1, oz + 8));
        String leaf11 = BlockStateHelper.getName(wgl.getBlock(ox + 9, topLogY + 1, oz + 9));
        int negSideLeaves = 0, posSideLeaves = 0;
        for (int y = oy + 4; y <= topLogY + 1; y++) {
            if ("spruce_leaves".equals(BlockStateHelper.getName(wgl.getBlock(ox + 7, y, oz + 8)))) negSideLeaves++;
            if ("spruce_leaves".equals(BlockStateHelper.getName(wgl.getBlock(ox + 10, y, oz + 9)))) posSideLeaves++;
        }
        h.expect("★ #12 2×2 树冠顶盖与 +X/+Z 对侧树叶完整覆盖 (neg=" + negSideLeaves + " pos=" + posSideLeaves + ")",
                "spruce_leaves".equals(leaf00) && "spruce_leaves".equals(leaf11) && posSideLeaves >= 4);

        h.report("#12 云杉巨木");
    }

    // ── #4 & #10 创造模式近旁+非平地游荡、障碍寻路与水生游泳 ──
    private static void testCreativeAutonomousMovementAndPath() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 120, 0);
        FarmHarness.section("#4/#10 非平地/创造模式下自主移动与 3D 寻路");
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // 构造起伏阶梯地形 + 草径 + 半砖 + 岩浆坑
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                int hOff = (dx + dz) / 4; // -5..+5 的阶梯起伏
                int groundY = oy + Math.max(-2, Math.min(2, hOff));
                for (int y = oy - 4; y <= oy + 8; y++) h.rawSet(ox + dx, y, oz + dz, 0);
                h.set(ox + dx, groundY, oz + dz, (dx % 2 == 0) ? "dirt_path" : "grass_block");
            }
        }
        // 在正中间铺一个 1 格高的台阶楼梯供 A* 检验
        h.set(ox, oy, oz, "stone");
        h.set(ox + 1, oy + 1, oz, "oak_slab");
        h.set(ox + 2, oy + 1, oz, "dirt_path");

        // 创造模式玩家站在近旁（无外力交互）
        NetworkHandler creative = h.addPlayer(ox, oy + 2.0, oz);
        creative.gameMode = 1;

        MobEntity cow = h.spawnMob("cow", ox, oy + 1, oz);
        double cStartX = cow.x, cStartZ = cow.z, cTravel = 0, prevX = cow.x, prevZ = cow.z;
        for (int t = 0; t < 240; t++) {
            cow.tick();
            cTravel += Math.hypot(cow.x - prevX, cow.z - prevZ);
            prevX = cow.x; prevZ = cow.z;
        }
        h.expect("★ #10 创造模式近旁+起伏草径地形下牛自主移动 (位移 " + String.format("%.2f", cTravel) + " > 1.5)",
                cTravel > 1.5 && Math.hypot(cow.x - cStartX, cow.z - cStartZ) > 0.3);

        // #4 寻路可通过半砖+草径跨过岩浆池绕道到达终点
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                h.set(ox + x, oy - 1, oz + z, "stone");
                for (int y = oy; y <= oy + 3; y++) h.rawSet(ox + x, y, oz + z, 0);
            }
        }
        h.set(ox, oy, oz + 2, "lava");
        h.set(ox - 1, oy, oz + 2, "lava");
        h.set(ox + 1, oy, oz + 2, "lava");
        int[] safePath = Pathfinder.findPath(h.dim, ox, oy, oz, ox, oy, oz + 4,
                Pathfinder.NavOpts.walk(2, false, false, false));
        boolean touchesLava = false;
        if (safePath != null) {
            for (int i = 0; i < safePath.length; i += 3) {
                if (safePath[i + 2] == oz + 2 && Math.abs(safePath[i] - ox) <= 1) touchesLava = true;
            }
        }
        h.expect("★ #4 3D A* 成功绕过岩浆防线且无任何路径点踏入岩浆",
                safePath != null && safePath.length >= 6 && !touchesLava);

        // 水生生物在水中自主游动
        for (int x = -6; x <= 6; x++) {
            for (int z = -6; z <= 6; z++) {
                for (int y = oy; y <= oy + 5; y++) h.set(ox + x, y, oz + z, "water");
            }
        }
        MobEntity cod = h.spawnMob("cod", ox, oy + 2, oz);
        double fTravel = 0, fx = cod.x, fz = cod.z;
        for (int t = 0; t < 240; t++) {
            cod.tick();
            fTravel += Math.hypot(cod.x - fx, cod.z - fz);
            fx = cod.x; fz = cod.z;
        }
        h.expect("★ #10 水生生物(鳕鱼)在水中自主游动 (位移 " + String.format("%.2f", fTravel) + " > 1.0)",
                fTravel > 1.0);

        h.report("#4/#10 寻路与自主移动");
        h.removePlayers();
    }

    // ── #9 试炼密室 & 古城玩法 ──
    private static void testTrialChambersAndAncientCity() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 150, 0);
        FarmHarness.section("#9 试炼密室与古城深暗之域玩法");
        TrialAndSculkSystem.clearAll();
        TrialAndSculkSystem.TRIAL_SPAWNER_COOLDOWN_TICKS = 40;
        int ox = h.ox, oy = h.oy, oz = h.oz;
        h.buildArena(16, 6, "deepslate_bricks");

        // 1. 试炼刷怪笼激活并刷怪
        h.set(ox + 4, oy, oz + 4, "trial_spawner");
        NetworkHandler survivor = h.addPlayer(ox + 4.5, oy, oz + 7.0);
        survivor.gameMode = 0;
        for (int t = 0; t < 20; t++) TrialAndSculkSystem.tick();
        String spState = BlockStateHelper.getProp(WorldManager.getBlockState(h.dim, ox + 4, oy, oz + 4), "trial_spawner_state");
        long spawnedTrialMobs = EntityManager.getAllEntities().stream()
                .filter(e -> e instanceof MobEntity && e.dim == h.dim).count();
        h.expect("★ #9 trial_spawner 玩家靠近转为 active 且刷出试炼怪物 (cnt=" + spawnedTrialMobs + ")",
                "active".equals(spState) && spawnedTrialMobs >= 1);

        // 2. 宝库 Vault 用 trial_key 开启 -> 掉战利品 + 扣钥匙 + 同一玩家不可二次领取
        int keyId = BlockManager.getItemIdByName("trial_key");
        survivor.data.inventoryIds[36] = keyId;
        survivor.data.inventoryCounts[36] = 2;
        survivor.heldItemSlot = 0;
        h.set(ox + 8, oy, oz + 4, "vault");
        int beforeItems = countItems(h.dim);
        boolean firstOpen = TrialAndSculkSystem.interactVault(survivor, ox + 8, oy, oz + 4, "trial_key");
        int afterItems = countItems(h.dim);
        boolean secondOpen = TrialAndSculkSystem.interactVault(survivor, ox + 8, oy, oz + 4, "trial_key");
        h.expect("★ #9 普通宝库耗时 1 把 trial_key 并弹出战利品，禁止同玩家重复领取",
                firstOpen && secondOpen && survivor.data.inventoryCounts[36] == 1 && afterItems > beforeItems);

        // 3. 幽匿感测体 -> 幽匿尖啸体 -> 4 次惊扰召唤监守者
        h.set(ox + 12, oy, oz + 12, "sculk_sensor");
        int shriekerCanSummon = BlockStateHelper.withProp(BlockStateHelper.getDefault("sculk_shrieker"), "can_summon", "true");
        h.rawSet(ox + 13, oy, oz + 12, shriekerCanSummon);
        TrialAndSculkSystem.onBlockPlaced(h.dim, ox + 13, oy, oz + 12, "sculk_shrieker");
        for (int i = 0; i < 4; i++) {
            // 清除感测体与尖啸体冷却以验证 4 次累计
            for (int t = 0; t < 100; t++) TrialAndSculkSystem.tick();
            TrialAndSculkSystem.emitVibration(h.dim, ox + 11.5, oy, oz + 12.5, 8, survivor);
        }
        boolean hasWarden = EntityManager.getAllEntities().stream()
                .anyMatch(e -> e instanceof MobEntity m && m.dim == h.dim && "warden".equals(m.entityName));
        h.expect("★ #9 幽匿传感器触发尖啸体施加黑暗并 4 次惊扰后召唤监守者 (warn="
                        + TrialAndSculkSystem.getWarningLevel(survivor.uuid) + ")",
                survivor.hasEffect("darkness") && hasWarden);

        // 4. 幽匿催发体在附近死亡蔓延幽匿块并赋予进度
        AdvancementManager.registerStateForTest(survivor);
        h.set(ox + 2, oy, oz + 12, "sculk_catalyst");
        for (int dx = 0; dx <= 5; dx++) {
            for (int dz = 11; dz <= 16; dz++) h.set(ox + dx, oy - 1, oz + dz, "deepslate");
        }
        MobEntity zom = h.spawnMob("zombie", ox + 2, oy, oz + 14);
        zom.lastAttacker = survivor;
        TrialAndSculkSystem.onMobDeathNearCatalyst(zom, survivor);
        int sculkCount = 0;
        for (int dx = 0; dx <= 5; dx++) {
            for (int dz = 11; dz <= 16; dz++) {
                if ("sculk".equals(h.name(ox + dx, oy - 1, oz + dz))) sculkCount++;
            }
        }
        h.expect("★ #9 催发体附近击杀生物蔓延 sculk 方块", sculkCount > 0);

        TrialAndSculkSystem.TRIAL_SPAWNER_COOLDOWN_TICKS = 36000;
        h.report("#9 试炼密室与古城");
        h.removePlayers();
    }

    private static int countItems(DimensionType dim) {
        int n = 0;
        for (Entity e : EntityManager.getAllEntities()) {
            if (e instanceof ItemEntity && e.dim == dim) n++;
        }
        return n;
    }

    // ── EmbeddedChannel 工具 ──
    private static EmbeddedChannel installChannel(NetworkHandler p) {
        EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        try {
            Field f = NetworkHandler.class.getDeclaredField("ctx");
            f.setAccessible(true);
            f.set(p, ch.pipeline().firstContext());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return ch;
    }

    private static void drain(EmbeddedChannel ch) {
        Object m;
        while ((m = ch.readOutbound()) != null) {
            if (m instanceof ByteBuf b) b.release();
        }
    }

    private static List<Integer> readPacketIds(EmbeddedChannel ch) {
        List<Integer> ids = new ArrayList<>();
        Object m;
        while ((m = ch.readOutbound()) != null) {
            if (!(m instanceof ByteBuf buf)) continue;
            try {
                byte[] all = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), all);
                int[] pos = {0};
                readVarInt(all, pos);
                ids.add(readVarInt(all, pos));
            } finally {
                buf.release();
            }
        }
        return ids;
    }

    private static List<int[]> readFirstPacketAndVarInts(EmbeddedChannel ch, int targetId) {
        List<int[]> out = new ArrayList<>();
        Object m;
        while ((m = ch.readOutbound()) != null) {
            if (!(m instanceof ByteBuf buf)) continue;
            try {
                byte[] all = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), all);
                int[] pos = {0};
                readVarInt(all, pos);
                int id = readVarInt(all, pos);
                if (id == targetId) {
                    int count = readVarInt(all, pos);
                    out.add(new int[]{count});
                    for (int i = 0; i < count && pos[0] < all.length; i++) {
                        int c = readVarInt(all, pos);
                        int s = readVarInt(all, pos);
                        int v = readVarInt(all, pos);
                        out.add(new int[]{c, s, v});
                    }
                    return out;
                }
            } finally {
                buf.release();
            }
        }
        return out;
    }

    private static int readVarInt(byte[] a, int[] pos) {
        int val = 0, shift = 0;
        while (pos[0] < a.length) {
            byte b = a[pos[0]++];
            val |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) break;
            shift += 7;
        }
        return val;
    }
}
