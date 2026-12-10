package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.entity.ItemEntity;
import com.CharunCore.server.world.entity.MobEntity;
import com.CharunCore.server.worldgen.structure2.LootTableLoader;
import com.CharunCore.server.worldgen.structure2.LootTableLoader.Ctx;
import com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * #67 回归：**生物死亡掉落走原版实体战利品表**（`json/minecraft/loot_table/entities/*`，93 张）。
 *
 * <p>★★★ 旧实现是 `MobEntity.dropLoot()` 里一张 30 多分支的手写 switch，三个硬伤：
 * <ol>
 *   <li><b>没有 `killed_by_player` 概念</b> —— 摔死/烧死/被别的生物打死，照样掉全套；</li>
 *   <li><b>抢夺只有一种加成</b>（`+ nextInt(looting+1)`），而原版 `enchanted_count_increase`
 *       是 `uniform(min..max) * 等级`，每种生物的上限都不同；</li>
 *   <li><b>着火变熟肉靠 `burned ? cooked_x : x` 逐条硬编码</b>，不吃 `furnace_smelt` +
 *       `entity_properties.flags.is_on_fire` 这套门。</li>
 * </ol>
 *
 * <p>分段：A/B/C 定点硬编码（真红测）｜D 全表求值不抛异常｜E 端到端（生成牛 → 调 `dropLoot` → 看掉落）。
 */
public final class TestMobDrops {

    private TestMobDrops() {}

    public static void run() {
        BlockManager.init();
        FarmHarness.section("#67 生物掉落走原版实体战利品表");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 牛：活着 vs 着火 ──
        int rawBeef = BlockManager.getItemIdByName("beef");
        int cookedBeef = BlockManager.getItemIdByName("cooked_beef");
        int leather = BlockManager.getItemIdByName("leather");

        Ctx c = new Ctx();
        c.killedByPlayer = true;
        List<LootEntry> alive = LootTableLoader.generateLoot("entities/cow", 5L, c);
        h.expect("★A 牛（玩家击杀、未着火）→ 生牛肉 + 皮革，**没有**熟牛肉。实际 " + show(alive),
                contains(alive, "beef") && contains(alive, "leather") && !contains(alive, "cooked_beef"));

        Ctx fire = new Ctx();
        fire.killedByPlayer = true;
        fire.onFire = true;
        List<LootEntry> burned = LootTableLoader.generateLoot("entities/cow", 5L, fire);
        h.expect("★A2 牛（着火）→ **熟牛肉**（`furnace_smelt` + `entity_properties.is_on_fire`）。实际 "
                + show(burned), contains(burned, "cooked_beef") && !contains(burned, "beef"));

        // ── B 僵尸：非玩家击杀不应掉"玩家击杀专属"的稀有物 ──
        int rotten = BlockManager.getItemIdByName("rotten_flesh");
        Ctx noPlayer = new Ctx();
        noPlayer.killedByPlayer = false;
        int extra = 0;
        for (long seed = 0; seed < 40; seed++) {
            for (LootEntry e : LootTableLoader.generateLoot("entities/zombie", seed, noPlayer)) {
                if (!e.itemName.equals("rotten_flesh")) extra++;
            }
        }
        h.expect("★B 僵尸非玩家击杀 40 次：除腐肉外**没有**额外掉落（实测额外 " + extra + " 件）",
                extra == 0);
        boolean hasRotten = false;
        for (long seed = 0; seed < 40 && !hasRotten; seed++) {
            for (LootEntry e : LootTableLoader.generateLoot("entities/zombie", seed, noPlayer)) {
                if (e.itemName.equals("rotten_flesh") && e.count > 0) hasRotten = true;
            }
        }
        h.expect("★B2 僵尸 40 次里至少掉过一次腐肉（腐肉不受 killed_by_player 限制）", hasRotten);

        // ── C 铁傀儡：3~5 铁锭（刷铁塔的支柱）──
        boolean golemOk = false;
        for (long seed = 0; seed < 20 && !golemOk; seed++) {
            for (LootEntry e : LootTableLoader.generateLoot("entities/iron_golem", seed, new Ctx())) {
                if (e.itemName.equals("iron_ingot") && e.count >= 3 && e.count <= 5) golemOk = true;
            }
        }
        h.expect("★C 铁傀儡掉 3~5 个铁锭（刷铁塔成立的前提）", golemOk);

        // ── D 93 张实体表求值不抛异常 ──
        File dir = new File("json/minecraft/loot_table/entities");
        if (!dir.isDirectory()) dir = new File("../json/minecraft/loot_table/entities");
        String[] names = dir.list((d, n) -> n.endsWith(".json"));
        int evaluated = 0, threw = 0, nonEmpty = 0;
        StringBuilder dMsg = new StringBuilder();
        if (names != null) {
            for (String f : names) {
                String id = "entities/" + f.substring(0, f.length() - 5);
                for (int mode = 0; mode < 3; mode++) {
                    Ctx cc = new Ctx();
                    cc.killedByPlayer = mode >= 1;
                    cc.onFire = mode == 2;
                    cc.looting = mode == 2 ? 3 : 0;
                    try {
                        if (!LootTableLoader.generateLoot(id, 12345L, cc).isEmpty()) nonEmpty++;
                        evaluated++;
                    } catch (Throwable t) {
                        threw++;
                        if (dMsg.length() < 200) dMsg.append(id).append(':').append(t).append(' ');
                    }
                }
            }
        }
        h.expect("★D 实体表 " + (names == null ? 0 : names.length) + " 张 × 3 上下文 = " + evaluated
                        + " 次求值不抛异常（异常 " + threw + "，非空 " + nonEmpty + "）"
                        + (threw > 0 ? "：" + dMsg : ""),
                names != null && evaluated == names.length * 3 && threw == 0 && nonEmpty > 0);

        // ── E 端到端：生成牛 → 调 dropLoot → 看物品实体 ──
        MobEntity cow = h.spawnMob("cow", 8, 200, 8);
        int before = h.items().size();
        try {
            java.lang.reflect.Method m = MobEntity.class.getDeclaredMethod("dropLoot");
            m.setAccessible(true);
            m.invoke(cow);
        } catch (Exception e) {
            h.expect("★E 反射调用 MobEntity.dropLoot 失败: " + e, false);
        }
        List<ItemEntity> after = h.items();
        int beefCount = 0, leatherCount = 0;
        for (ItemEntity ie : after) {
            if (ie.itemId == rawBeef) beefCount += ie.count;
            if (ie.itemId == leather) leatherCount += ie.count;
        }
        h.expect("★E 端到端：牛 dropLoot 后新增 " + (after.size() - before) + " 个物品实体（生牛肉 "
                + beefCount + " / 皮革 " + leatherCount + "）",
                after.size() > before && (beefCount > 0 || leatherCount > 0));

        // ── F 端到端判别点：**唤魔者**（旧 switch 里根本没有这个分支 ⇒ 一件都不掉）──
        //   原版 `entities/evoker` 第一池是**必掉** totem_of_undying，第二池才是玩家击杀的绿宝石。
        int totem = BlockManager.getItemIdByName("totem_of_undying");
        int evokerDropped = 0;
        for (int i = 0; i < 6; i++) {
            MobEntity ev = h.spawnMob("evoker", 12 + i, 200, 12);
            int n0 = h.items().size();
            try {
                java.lang.reflect.Method m = MobEntity.class.getDeclaredMethod("dropLoot");
                m.setAccessible(true);
                m.invoke(ev);
            } catch (Exception ignored) { }
            int got = 0;
            for (ItemEntity ie : h.items()) if (ie.itemId == totem) got += ie.count;
            if (h.items().size() > n0 && got > 0) evokerDropped++;
        }
        h.expect("★F 端到端：唤魔者 6 次 dropLoot 全部掉出不死图腾（实际 " + evokerDropped
                + "/6；旧实现 `default -> {}` 一件不掉）", evokerDropped == 6);

        // ── G 判别点：烈焰棒**必须玩家击杀**才掉 ──
        //   ★ 原版 `entities/blaze` 的池带 `killed_by_player`；旧 switch 是
        //     `case "blaze" -> drops.add({"blaze_rod","0","1"})`（无条件）⇒ 摔死也掉。
        //   这一段是本用例**唯一在旧实现下必然失败**的断言（其余段旧实现碰巧也对）。
        int blazeRod = BlockManager.getItemIdByName("blaze_rod");
        int mobRods = 0, playerRods = 0;
        for (int i = 0; i < 20; i++) {
            h.clearEntities();                              // 清掉上一轮的物品
            MobEntity b = h.spawnMob("blaze", 20, 200, 20);
            if (b == null) continue;
            h.kill(b);                                      // 非玩家击杀
            for (ItemEntity ie : h.items()) if (ie.itemId == blazeRod) mobRods += ie.count;
        }
        for (int i = 0; i < 20; i++) {
            h.clearEntities();
            MobEntity b = h.spawnMob("blaze", 20, 200, 20);
            if (b == null) continue;
            h.killByPlayer(b);                              // 玩家击杀
            for (ItemEntity ie : h.items()) if (ie.itemId == blazeRod) playerRods += ie.count;
        }
        h.expect("★G 烈焰棒只有**玩家击杀**才掉：非玩家 20 只掉 " + mobRods
                + " 根、玩家 20 只掉 " + playerRods + " 根", mobRods == 0 && playerRods > 0);

        h.report("#67 生物掉落");
        FarmHarness.teardownAll();
    }

    private static boolean contains(List<LootEntry> list, String name) {
        for (LootEntry e : list) if (e.itemName.equals(name) && e.count > 0) return true;
        return false;
    }

    private static String show(List<LootEntry> list) {
        if (list.isEmpty()) return "空";
        StringBuilder sb = new StringBuilder();
        for (LootEntry e : list) sb.append(e.itemName).append('×').append(e.count).append(' ');
        return sb.toString().trim();
    }
}
