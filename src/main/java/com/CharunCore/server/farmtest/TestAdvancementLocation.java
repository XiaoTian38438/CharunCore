package com.CharunCore.server.farmtest;

import com.CharunCore.server.advancement.AdvancementCriterion;
import com.CharunCore.server.advancement.AdvancementDef;
import com.CharunCore.server.advancement.AdvancementManager;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 【#96】进度系统补全：{@code location} 触发器 + {@code rewards.experience}。
 *
 * <p>两条真缺口（都用 JSON 全量统计量化过）：
 * <ol>
 *   <li><b>{@code location} 没有触发点</b>：原版 **65 个 criterion / 8 个进度**用它
 *       （{@code adventuring_time} 54 个群系、{@code explore_nether} 5 个、
 *       {@code find_end_city}/{@code find_bastion}/{@code find_fortress}/{@code follow_ender_eye}/
 *       {@code minecraft_trials_edition} 各 1 个结构、
 *       {@code walk_on_powder_snow_with_leather_boots} 的 stepping_on + equipment）。
 *       旧实现解析不了这些条件、也没有触发入口 ⇒ **这些进度永远不可能完成**。</li>
 *   <li><b>{@code rewards.experience} 连解析都没有</b>：**23 个进度**带经验奖励
 *       （{@code adventuring_time} 500、{@code kill_all_mobs} 100、{@code hero_of_the_village} 100 …），
 *       旧实现达成后一点经验都不给。</li>
 * </ol>
 *
 * <p>红测：`-Dcharun.legacyAdvLocation=true` 必须让 B/C/D 段 FAIL。
 */
public final class TestAdvancementLocation {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#96 进度 location 触发 + 经验奖励");
        NetworkHandler p = h.player;
        p.testPlayer = true;
        AdvancementManager.registerStateForTest(p);

        // ══ A 解析覆盖：65 个 location criterion 全部拿到条件 ══
        int locTotal = 0, locBiome = 0, locStruct = 0, locStep = 0;
        for (AdvancementDef d : AdvancementManager.all()) {
            for (AdvancementCriterion c : d.criterionDefs) {
                if (!"location".equals(c.trigger())) continue;
                locTotal++;
                if (c.biome() != null) locBiome++;
                if (c.structure() != null) locStruct++;
                if (c.stepBlock() != null) locStep++;
            }
        }
        h.expect("★A location criterion 共 " + locTotal + " 条（JSON 真值 65）", locTotal == 65);
        h.expect("★A 其中 biomes 条件 " + locBiome + " 条（应 59 = adventuring_time 54 + explore_nether 5）",
                locBiome == 59);
        h.expect("★A structures 条件 " + locStruct + " 条（应 5）", locStruct == 5);
        h.expect("★A stepping_on 条件 " + locStep + " 条（应 1）", locStep == 1);

        // ══ A2 真实入口的取值口径必须与 criterion 一致（否则线上永远匹配不上）══
        //   `RegistryHelper.biomeIdToName` 带 `minecraft:` 前缀，criterion 里是裸名 ⇒ 必须剥。
        String realBadlands = AdvancementManager.normalizeBiomeName(0);
        h.expect("★A2 群系 id 0 归一化后 = '" + realBadlands + "'（应 badlands，**不带** minecraft:）",
                "badlands".equals(realBadlands));
        boolean badlandsCriterionExists = false;
        for (AdvancementCriterion c : adv0().criterionDefs) {
            if ("badlands".equals(c.biome())) badlandsCriterionExists = true;
        }
        h.expect("★A2 adventuring_time 里存在 biome=badlands 的 criterion（真实路径能对上）",
                badlandsCriterionExists);

        // ══ B 群系：adventuring_time 的 54 个群系「少一个不完成、齐了才完成」══
        AdvancementDef adv = AdvancementManager.get("adventure/adventuring_time");
        List<String> biomes = new ArrayList<>();
        for (AdvancementCriterion c : adv.criterionDefs) {
            if (c.biome() != null) biomes.add(c.biome());
        }
        h.expect("★B adventuring_time 解析出 " + biomes.size() + " 个群系（应 54）", biomes.size() == 54);

        for (int i = 0; i < biomes.size() - 1; i++) {
            AdvancementManager.testFireLocation(p, biomes.get(i), null, null, null);
        }
        boolean afterPartial = AdvancementManager.isDoneForTest(p, "adventure/adventuring_time");
        h.expect("★B 只走遍 " + (biomes.size() - 1) + "/54 个群系 ⇒ **不**完成（54 条 requirements 是 AND）",
                !afterPartial);
        // ★ 红测时 biomes 为空，这里必须防 get(-1) —— 否则用例崩溃、失败数不可复现
        if (!biomes.isEmpty()) {
            AdvancementManager.testFireLocation(p, biomes.get(biomes.size() - 1), null, null, null);
        }
        h.expect("★B 走遍全部 54 个群系 ⇒ adventuring_time 完成",
                AdvancementManager.isDoneForTest(p, "adventure/adventuring_time"));

        // ══ C 结构：end_city 命中才完成，bastion 不误判 ══
        AdvancementManager.registerStateForTest(p);
        AdvancementManager.testFireLocation(p, "the_end", Set.of("bastion_remnant"), null, null);
        h.expect("★C 站在 bastion ⇒ find_end_city **不**完成（结构 id 必须精确匹配）",
                !AdvancementManager.isDoneForTest(p, "end/find_end_city"));
        AdvancementManager.testFireLocation(p, "the_end", Set.of("end_city"), null, null);
        h.expect("★C 站在 end_city ⇒ find_end_city 完成",
                AdvancementManager.isDoneForTest(p, "end/find_end_city"));

        // ══ D stepping_on + equipment：两者都对才完成 ══
        AdvancementManager.registerStateForTest(p);
        AdvancementManager.testFireLocation(p, "snowy_plains", null, "powder_snow", "iron_boots");
        h.expect("★D 踩细雪但穿铁靴 ⇒ 不完成（原版要求皮革靴）",
                !AdvancementManager.isDoneForTest(p,
                    "adventure/walk_on_powder_snow_with_leather_boots"));
        AdvancementManager.testFireLocation(p, "snowy_plains", null, "powder_snow", "leather_boots");
        h.expect("★D 踩细雪 + 皮革靴 ⇒ 完成",
                AdvancementManager.isDoneForTest(p,
                    "adventure/walk_on_powder_snow_with_leather_boots"));

        // ══ E rewards.experience ══
        int expCount = 0;
        for (AdvancementDef d : AdvancementManager.all()) if (d.rewardExperience > 0) expCount++;
        h.expect("★E 带经验奖励的进度 " + expCount + " 个（JSON 真值 23）", expCount == 23);
        AdvancementDef adv2 = AdvancementManager.get("adventure/adventuring_time");
        h.expect("★E adventuring_time 的奖励经验 = " + adv2.rewardExperience + "（应 500）",
                adv2.rewardExperience == 500);

        AdvancementManager.registerStateForTest(p);
        p.data.xpLevel = 0;
        p.data.xpTotal = 0;
        p.data.xpProgress = 0;
        long before = totalXp(p);
        AdvancementDef arbalistic = AdvancementManager.get("adventure/arbalistic");
        h.expect("★E arbalistic 奖励经验 = " + (arbalistic == null ? -1 : arbalistic.rewardExperience)
                + "（应 85）", arbalistic != null && arbalistic.rewardExperience == 85);
        if (arbalistic != null) {
            AdvancementManager.grantOne(p, "adventure/arbalistic");
            long gained = totalXp(p) - before;
            h.expect("★E 达成后实际到手经验 " + gained + "（应 85，且跨等级换算正确）", gained == 85);
        }

        h.report("#96 进度 location + 经验奖励");
    }

    private static AdvancementDef adv0() {
        return AdvancementManager.get("adventure/adventuring_time");
    }

    /** 当前总经验（等级折算 + 余量），与 {@code NetworkHandler.xpForLevel} 同一公式。 */
    private static long totalXp(NetworkHandler p) {
        long t = 0;
        for (int l = 0; l < p.data.xpLevel; l++) t += xpForLevel(l);
        return t + p.data.xpTotal;
    }

    private static int xpForLevel(int level) {
        if (level >= 30) return 112 + (level - 30) * 9;
        if (level >= 15) return 37 + (level - 15) * 5;
        return 7 + level * 2;
    }

    private TestAdvancementLocation() { }
}
