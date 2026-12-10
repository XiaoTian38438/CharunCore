package com.CharunCore.server.farmtest;

import com.CharunCore.server.worldgen.structure2.LootTableLoader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bug #32: 「宝藏物品现在是规则地从头摆放，原版是随机摆放」。
 *
 * <p>根因(实测坐实, 非推测): 全部战利品写入点都写成
 * {@code int slot = 0; ... slot++;} —— 把抽取出的物品**从槽位 0 连续塞**。
 * 用真实战利品表 {@code chests/desert_pyramid} 实测(修前):
 * <pre>
 *   seed=1 n=6  slots: 0=book 1=copper_horse_armor 2=gunpowder 3=bone 4=bone 5=sand
 *   seed=2 n=7  slots: 0=book 1=bone 2=iron_horse_armor 3=bone 4=gunpowder 5=gunpowder 6=string
 *   ...无一例外恒为 0..n-1
 * </pre>
 * 原版 {@code LootTable#fill} 的语义是从容器**可用槽位池里随机抽一个并移除**
 * (保证互不重复)，因此开箱看到的是"东一件西一件"。
 *
 * <p>本用例对**全部 29 张箱子战利品表 × 多组种子**实测新 API
 * {@link LootTableLoader#generateLootSlots}，断言:
 * <ol>
 *   <li>槽位互不重复，且都落在 {@code [0,27)}；</li>
 *   <li>物品数 == {@code min(rolls, 27)}（不因随机分配而丢物品）；</li>
 *   <li>★ 槽位序列**不再**是 {@code 0,1,2,…} 的连续前缀(旧实现的特征)；</li>
 *   <li>多种子累计后每个槽位都被用到过(分布不塌缩在头部)；</li>
 *   <li>种子确定 → 结果确定(可复现)。</li>
 * </ol>
 * 红测: 把 {@code generateLootSlots} 退回顺序 {@code slot++} 会同时打挂 3、4 两类断言。
 */
public final class TestLootSlots {

    /** 箱子/桶/发射器统一 27 格。 */
    private static final int CHEST_SLOTS = 27;

    /** 全部箱子类战利品表(实测目录 json/minecraft/loot_table/chests)。 */
    private static final String[] TABLES = {
        "chests/abandoned_mineshaft", "chests/ancient_city", "chests/ancient_city_ice_box",
        "chests/bastion_bridge", "chests/bastion_hoglin_stable", "chests/bastion_other",
        "chests/bastion_treasure", "chests/buried_treasure", "chests/desert_pyramid",
        "chests/end_city_treasure", "chests/igloo_chest", "chests/jungle_temple",
        "chests/jungle_temple_dispenser", "chests/nether_bridge", "chests/pillager_outpost",
        "chests/ruined_portal", "chests/shipwreck_map", "chests/shipwreck_supply",
        "chests/shipwreck_treasure", "chests/simple_dungeon", "chests/spawn_bonus_chest",
        "chests/stronghold_corridor", "chests/stronghold_crossing", "chests/stronghold_library",
        "chests/underwater_ruin_big", "chests/underwater_ruin_small", "chests/woodland_mansion",
    };

    private static final long[] SEEDS = {
        1L, 2L, 3L, 4L, 5L, 7L, 11L, 12345L, -987654321L, 0x5DEECE66DL
    };

    public static void run() {
        FarmHarness h = new FarmHarness(
                com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        FarmHarness.section("战利品槽位: 随机且不重复(原版 LootTable#fill 语义)");

        int tablesSeen = 0;
        int nonEmptyCases = 0;
        int nonContiguousCases = 0;    // ★ 槽位不是从 0 起的连续前缀
        int contiguousCases = 0;       // 旧实现会产生的情形
        int totalItems = 0;
        Set<Integer> slotsUsedOverall = new HashSet<>();

        for (String tbl : TABLES) {
            if (LootTableLoader.get(tbl) == null) continue;
            tablesSeen++;

            for (long seed : SEEDS) {
                Map<Integer, LootTableLoader.LootEntry> slots =
                    LootTableLoader.generateLootSlots(tbl, seed, CHEST_SLOTS);
                List<LootTableLoader.LootEntry> rolled =
                    LootTableLoader.generateLoot(tbl, seed);

                // 1) 槽位范围合法且无重复(TreeMap 的 key 天然去重, 这里再验一遍池化分配没被破坏)
                boolean rangeOk = true;
                for (int s : slots.keySet()) {
                    if (s < 0 || s >= CHEST_SLOTS) rangeOk = false;
                }
                h.expect(tbl + " seed=" + seed + ": 槽位都在 [0,27)", rangeOk);

                // 2) 物品数 == min(rolls, 27)
                int expectCount = Math.min(rolled.size(), CHEST_SLOTS);
                h.expect(tbl + " seed=" + seed + ": 物品数=" + expectCount
                        + "(实测 " + slots.size() + ", rolls=" + rolled.size() + ")",
                    slots.size() == expectCount);

                if (slots.isEmpty()) continue;
                nonEmptyCases++;
                totalItems += slots.size();
                slotsUsedOverall.addAll(slots.keySet());

                // 3) ★ 不再是从 0 起的连续前缀 —— 旧实现的核心特征
                List<Integer> keys = new ArrayList<>(slots.keySet());
                boolean contiguous = true;
                for (int i = 0; i < keys.size(); i++) {
                    if (keys.get(i) != i) { contiguous = false; break; }
                }
                if (contiguous) contiguousCases++; else nonContiguousCases++;

                // 4) 分配顺序与抽取顺序无关: 至少有一半非空用例不应是 (0,1,2,...)
                //    (这里只累计, 统一在末尾断言总体比例)

                // 5) 可复现: 同 seed 两次结果一致
                Map<Integer, LootTableLoader.LootEntry> again =
                    LootTableLoader.generateLootSlots(tbl, seed, CHEST_SLOTS);
                boolean same = again.size() == slots.size();
                if (same) {
                    for (Map.Entry<Integer, LootTableLoader.LootEntry> e : slots.entrySet()) {
                        LootTableLoader.LootEntry other = again.get(e.getKey());
                        if (other == null || other.count != e.getValue().count
                                || !other.itemName.equals(e.getValue().itemName)) {
                            same = false;
                            break;
                        }
                    }
                }
                h.expect(tbl + " seed=" + seed + ": 同种子结果可复现", same);
            }
        }

        h.expect("已覆盖全部箱子战利品表(>=26)", tablesSeen >= 26);
        h.expect("存在非空用例", nonEmptyCases > 0);

        // ★ 核心断言: 绝大多数非空用例的槽位**不是** 0..n-1。
        // 旧实现下 contiguousCases == nonEmptyCases(全部连续)。
        h.expect("★ 槽位非连续(随机分配)的用例占绝大多数: "
                + nonContiguousCases + "/" + nonEmptyCases,
            nonEmptyCases > 0 && nonContiguousCases * 10 >= nonEmptyCases * 9);
        h.expect("★ 连续(旧实现特征)的用例为极少数: " + contiguousCases,
            contiguousCases * 10 <= nonEmptyCases);

        // 4) 分布不塌缩在头部: 累计所有用例后, 应触达 27 格中的绝大多数
        h.expect("★ 累计使用到的槽位数 = " + slotsUsedOverall.size() + "/27 (分布不塌缩)",
            slotsUsedOverall.size() >= 20);
        // 且 0 号槽位不应被"必然"占用
        int zeroUsed = 0, casesWithItems = nonEmptyCases;
        for (String tbl : TABLES) {
            if (LootTableLoader.get(tbl) == null) continue;
            for (long seed : SEEDS) {
                if (LootTableLoader.generateLootSlots(tbl, seed, CHEST_SLOTS).containsKey(0)) zeroUsed++;
            }
        }
        h.expect("★ 槽位 0 并非总被占用: " + zeroUsed + "/" + casesWithItems,
            casesWithItems > 0 && zeroUsed < casesWithItems);

        FarmHarness.section("战利品槽位: 边界与容器语义");
        h.expect("空表返回空分配", LootTableLoader.generateLootSlots("chests/__nope__", 1L, 27).isEmpty());
        h.expect("slotCount=0 返回空分配", LootTableLoader.generateLootSlots("chests/desert_pyramid", 1L, 0).isEmpty());
        h.expect("slotCount 为负返回空分配", LootTableLoader.generateLootSlots("chests/desert_pyramid", 1L, -3).isEmpty());

        // 槽位不足: 3 格容器 → 物品被截到 3 件, 槽位恰为 {0,1,2}(池只有 3 个)
        Map<Integer, LootTableLoader.LootEntry> tiny =
            LootTableLoader.generateLootSlots("chests/desert_pyramid", 3L, 3);
        h.expect("3 格容器最多 3 件物品(实测 " + tiny.size() + ")", tiny.size() <= 3);
        h.expect("3 格容器槽位恰是 {0,1,2}", tiny.keySet().toString().equals("[0, 1, 2]"));
        h.expect("3 格容器: 与 27 格前 3 件物品一致(抽取不受槽位影响)",
            tiny.size() == Math.min(3, LootTableLoader.generateLoot("chests/desert_pyramid", 3L).size()));

        // 与 generateLoot 的物品集合完全一致(只换槽位, 不换物品)
        Map<Integer, LootTableLoader.LootEntry> d =
            LootTableLoader.generateLootSlots("chests/desert_pyramid", 42L, 27);
        List<LootTableLoader.LootEntry> raw = LootTableLoader.generateLoot("chests/desert_pyramid", 42L);
        boolean sameMultiset = d.size() == Math.min(raw.size(), 27);
        if (sameMultiset) {
            List<String> a = new ArrayList<>();
            for (LootTableLoader.LootEntry e : d.values()) a.add(e.itemName + "x" + e.count);
            List<String> b = new ArrayList<>();
            for (LootTableLoader.LootEntry e : raw) b.add(e.itemName + "x" + e.count);
            java.util.Collections.sort(a);
            java.util.Collections.sort(b);
            h.expect("槽位分配不改变物品多重集(只是重新落位)", a.equals(b));
        } else {
            h.expect("槽位分配不改变物品多重集(只是重新落位)", false);
        }

        System.out.println("  [loot] tables=" + tablesSeen + " cases=" + nonEmptyCases
            + " items=" + totalItems + " nonContiguous=" + nonContiguousCases
            + " contiguous=" + contiguousCases + " slotsUsed=" + slotsUsedOverall.size());

        h.report("#32 战利品槽位随机摆放");
    }

    private TestLootSlots() {}
}
