package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

import java.lang.reflect.Method;

/**
 * 生物交互全量审查（第 1 批：挤奶 / 剪羊毛 / 剪蘑菇）。
 *
 * <p>原版 {@code mobInteract} 的这些分支此前**全部缺失**（{@code interact} 0x3E 只处理骑乘/驯服）。
 */
public final class TestMobInteract {

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("生物交互：挤奶 / 剪羊毛 / 剪蘑菇");

        NetworkHandler p = h.player;
        p.gameMode = 0;
        int held = 36 + p.heldItemSlot;

        int bucket = BlockManager.getItemIdByName("bucket");
        int milk = BlockManager.getItemIdByName("milk_bucket");
        int shears = BlockManager.getItemIdByName("shears");
        int wool = BlockManager.getItemIdByName("white_wool");
        int redMush = BlockManager.getItemIdByName("red_mushroom");
        h.expect("自检：bucket/milk_bucket/shears/white_wool/red_mushroom 都存在",
            bucket > 0 && milk > 0 && shears > 0 && wool > 0 && redMush > 0);

        // ① 牛 + 桶 → 牛奶桶
        MobEntity cow = h.spawnMob("cow", h.ox + 3, h.oy, h.oz + 3);
        p.data.inventoryIds[held] = bucket;
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, cow.id, false);
        h.expect("★ 牛 + 桶 → 得到牛奶桶", countOf(p, milk) > 0);
        h.expect("★ 桶被消耗", countOf(p, bucket) == 0);

        // ② 反面对照：牛 + 剪刀 → 什么也不发生
        p.data.inventoryIds[held] = shears;
        p.data.inventoryCounts[held] = 1;
        int milkBefore = countOf(p, milk);
        FarmHarness.interactEntity(p, cow.id, false);
        h.expect("★ 反面对照：牛 + 剪刀 → 不产牛奶", countOf(p, milk) == milkBefore);

        // ③ 羊 + 剪刀 → 羊毛
        MobEntity sheep = h.spawnMob("sheep", h.ox + 5, h.oy, h.oz + 5);
        FarmHarness.interactEntity(p, sheep.id, false);
        // ★ 原版剪羊毛产出的是**掉落物**（ItemEntity），不是直接进背包；
        //   且数量是 1..3（`1 + random.nextInt(3)`），不是固定 1。
        h.expect("★ 羊 + 剪刀 → 掉落羊毛（1..3 个）",
            droppedCount(wool) >= 1 && droppedCount(wool) <= 3);
        h.expect("★ 羊已被标记为已剪毛", sheep.sheared);

        // ④ 哞菇 + 剪刀 → 5 红蘑菇
        MobEntity mooshroom = h.spawnMob("mooshroom", h.ox + 7, h.oy, h.oz + 7);
        p.data.inventoryIds[held] = shears;
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, mooshroom.id, false);
        // ★ 掉落 5 个红蘑菇（原版 `mooshroom.shear`）
        h.expect("★ 哞菇 + 剪刀 → 掉落 5 个红蘑菇", droppedCount(redMush) == 5);

        // ⑤ 反面对照：空手右键牛 → 无变化
        p.data.inventoryIds[held] = 0;
        p.data.inventoryCounts[held] = 0;
        int milk2 = countOf(p, milk);
        FarmHarness.interactEntity(p, cow.id, false);
        h.expect("★ 反面对照：空手右键牛 → 不产牛奶", countOf(p, milk) == milk2);

        // ⑥ 命名牌：给牛改名
        int tag = BlockManager.getItemIdByName("name_tag");
        h.expect("自检：name_tag 存在", tag > 0);
        p.data.inventoryIds[held] = tag;
        p.data.inventoryCounts[held] = 1;
        p.data.inventoryCustomName[held] = "TestCow";
        FarmHarness.interactEntity(p, cow.id, false);
        h.expect("★ 命名牌 → 生物记录了自定义名", "TestCow".equals(cow.customName));
        h.expect("★ 命名牌被消耗", countOf(p, tag) == 0);

        // ⑦ 繁殖：牛 + 小麦 → 进入**求爱期**（不是回血！）
        //    原版 `BreedableAnimal.mobInteract`：消耗食物 → `setInLove(null)`，
        //    loveTimer=600（30 秒），随后两只发情动物靠近才生幼崽。
        //    （早期实现误写成"回血 2 点"，与家畜的原版语义不符，已修正。）
        int wheat = BlockManager.getItemIdByName("wheat");
        h.expect("自检：wheat 存在", wheat > 0);
        h.expect("自检：牛未在求爱期", cow.loveTimer <= 0);
        float hpBefore = cow.health;
        p.data.inventoryIds[held] = wheat;
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, cow.id, false);
        h.expect("★ 牛 + 小麦 → 进入求爱期（loveTimer=600）", cow.loveTimer == 600);
        h.expect("★ 小麦被消耗", countOf(p, wheat) == 0);
        h.expect("★ 反面对照：小麦**不**回血（原版家畜喂食只触发繁殖）",
            cow.health == hpBefore);

        // ⑧ 反面对照：求爱期内再喂小麦 → 不再触发（loveTimer 已 > 0）
        p.data.inventoryIds[held] = wheat;
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, cow.id, false);
        // 无头测试里 MobEntity 不走 tick，loveTimer 不会自然衰减，所以这里恒为 600；
        // 关键断言是"小麦没被消耗"（说明 `loveTimer <= 0` 的守卫生效了）。
        h.expect("★ 反面对照：求爱期内重复喂食不叠加（小麦不被消耗、loveTimer 不变）",
            cow.loveTimer == 600 && countOf(p, wheat) == 1);

        // ⑨ 猪灵 + 金锭 → 以物易物
        MobEntity piglin = h.spawnMob("piglin", h.ox + 9, h.oy, h.oz + 9);
        int ingot = BlockManager.getItemIdByName("gold_ingot");
        int nugget = BlockManager.getItemIdByName("gold_nugget");
        p.data.inventoryIds[held] = ingot;
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, piglin.id, false);
        h.expect("★ 猪灵 + 金锭 → 得到金粒", countOf(p, nugget) > 0);
        h.expect("★ 金锭被消耗", countOf(p, ingot) == 0);

        // ⑩ 铁傀儡 + 铁锭 → 回血
        MobEntity golem = h.spawnMob("iron_golem", h.ox + 11, h.oy, h.oz + 11);
        int iron = BlockManager.getItemIdByName("iron_ingot");
        golem.health = 10.0f;
        p.data.inventoryIds[held] = iron;
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, golem.id, false);
        h.expect("★ 受伤铁傀儡 + 铁锭 → 回血", golem.health > 10.0f);

        // ⑪ 雪傀儡 + 剪刀 → 掉雕刻南瓜
        MobEntity snow = h.spawnMob("snow_golem", h.ox + 13, h.oy, h.oz + 13);
        int pumpkin = BlockManager.getItemIdByName("carved_pumpkin");
        p.data.inventoryIds[held] = shears;
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, snow.id, false);
        h.expect("★ 雪傀儡 + 剪刀 → 掉落雕刻南瓜", droppedCount(pumpkin) == 1);

        h.report("生物交互 第1批");
    }

    /** 统计当前世界里掉落的某物品总数（剪羊毛/剪蘑菇/剪南瓜都是掉落物）。 */
    private static int droppedCount(int itemId) {
        int n = 0;
        for (com.CharunCore.server.world.entity.Entity e
                : com.CharunCore.server.world.entity.EntityManager.getEntities().values()) {
            if (e instanceof com.CharunCore.server.world.entity.ItemEntity it
                    && it.itemId == itemId) {
                n += it.count;
            }
        }
        return n;
    }

    private static int countOf(NetworkHandler p, int itemId) {
        int n = 0;
        for (int i = 0; i < p.data.inventoryIds.length; i++) {
            if (p.data.inventoryIds[i] == itemId) n += p.data.inventoryCounts[i];
        }
        return n;
    }

    private TestMobInteract() {}
}
