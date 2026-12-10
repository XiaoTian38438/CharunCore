package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * #63 回归：**逐物品的最大耐久 / 堆叠上限 / 食物属性**必须与原版一致。
 *
 * <p>权威数据：原版 jar 实测（{@code tmp-truth/harness/ItemMetaDump.java}），
 * 遍历 {@code BuiltInRegistries.ITEM}（1505 项）导出 {@code block/vanilla_item_meta.txt}：
 * <pre>
 *   I &lt;itemId&gt; &lt;name&gt; &lt;maxStackSize&gt; &lt;maxDamage&gt; &lt;damageable&gt; &lt;nutrition&gt; &lt;saturation&gt; &lt;canAlwaysEat&gt;
 * </pre>
 *
 * <p>★★★ 三段判别力不同，**故意分开**：
 * <ol>
 *   <li><b>A 段：硬编码断言</b>（不读数据表）。旧实现是"名字前缀猜"，因此
 *       「铁头盔 165 ≠ 铁镐 250」「金苹果没有耐久」「铁锭没有耐久」「铜镐 190」这几条
 *       必然 FAIL —— 这才是真正的红测。</li>
 *   <li><b>B 段：全表对拍</b>。表 vs 表，同源，只能抓"表被截断/只加载一部分"；
 *       所以必须同时断言**实际比了多少条**（1505），否则路径错会 0 比对假绿灯。</li>
 *   <li><b>B2 段：证明引擎真的用了表</b>。把引擎答案与**旧前缀实现**求差集，
 *       差集必须正好等于 66（33 凭空给耐久 + 15 漏判 + 18 数值错）。
 *       ★ 只断言"表里有值"是零判别力 —— 把实现改回旧版仍会全绿。</li>
 * </ol>
 */
public final class TestItemMeta {

    /** 原版真值（写死，不读文件）：物品名 → 最大耐久。0 = 无耐久。 */
    private static final Object[][] DUR = {
            // ── 工具：四档 + 铜（1.21 新增）+ 下界合金 ──
            {"wooden_pickaxe", 59}, {"stone_pickaxe", 131}, {"copper_pickaxe", 190},
            {"iron_pickaxe", 250}, {"golden_pickaxe", 32}, {"diamond_pickaxe", 1561},
            {"netherite_pickaxe", 2031},
            {"copper_sword", 190}, {"copper_axe", 190}, {"copper_shovel", 190}, {"copper_hoe", 190},
            // ── 盔甲：★ 与同材质工具**不同**，前缀实现必然错 ──
            {"leather_helmet", 55}, {"leather_chestplate", 80}, {"leather_leggings", 75}, {"leather_boots", 65},
            {"chainmail_helmet", 165}, {"chainmail_chestplate", 240}, {"chainmail_leggings", 225}, {"chainmail_boots", 195},
            {"iron_helmet", 165}, {"iron_chestplate", 240}, {"iron_leggings", 225}, {"iron_boots", 195},
            {"golden_helmet", 77}, {"golden_chestplate", 112}, {"golden_leggings", 105}, {"golden_boots", 91},
            {"diamond_helmet", 363}, {"diamond_chestplate", 528}, {"diamond_leggings", 495}, {"diamond_boots", 429},
            {"netherite_helmet", 407}, {"netherite_chestplate", 592}, {"netherite_leggings", 555}, {"netherite_boots", 481},
            {"turtle_helmet", 275}, {"wolf_armor", 64},
            // ── 其余可损坏物品 ──
            {"bow", 384}, {"crossbow", 465}, {"trident", 250}, {"shield", 336}, {"elytra", 432},
            {"fishing_rod", 64}, {"flint_and_steel", 64}, {"shears", 238}, {"brush", 64},
            {"carrot_on_a_stick", 25}, {"warped_fungus_on_a_stick", 100}, {"mace", 500},
            // ── ★ 无耐久，但旧前缀实现会"凭空给耐久" ──
            {"iron_ingot", 0}, {"iron_block", 0}, {"iron_ore", 0}, {"iron_bars", 0}, {"iron_door", 0},
            {"iron_nugget", 0}, {"iron_chain", 0}, {"iron_horse_armor", 0},
            {"golden_apple", 0}, {"golden_carrot", 0}, {"golden_horse_armor", 0},
            {"diamond", 0}, {"diamond_block", 0}, {"diamond_ore", 0}, {"diamond_horse_armor", 0},
            {"netherite_ingot", 0}, {"netherite_block", 0}, {"netherite_scrap", 0},
            {"wooden_sword", 59}, {"stone", 0}, {"stone_bricks", 0}, {"stick", 0}, {"dirt", 0},
    };

    /** 原版真值：堆叠上限（只列与 64 不同的，其余一律 64）。 */
    private static final Object[][] STACK = {
            // ★ `air` 原版堆叠 1、项目表写 64 —— 空气不可获取，不列为功能差异（B 段同样跳过）。
            {"ender_pearl", 16}, {"snowball", 16}, {"egg", 16}, {"arrow", 64},
            {"bucket", 16}, {"water_bucket", 1}, {"lava_bucket", 1}, {"milk_bucket", 1},
            {"potion", 1}, {"splash_potion", 1}, {"lingering_potion", 1},
            {"iron_sword", 1}, {"diamond_pickaxe", 1}, {"shield", 1}, {"elytra", 1},
            {"cake", 1}, {"honey_bottle", 16}, {"armor_stand", 16}, {"oak_sign", 16}, {"white_banner", 16},
    };

    /** 原版真值：食物营养值（44 项，抽代表）。 */
    private static final Object[][] FOOD = {
            {"apple", 4}, {"golden_apple", 4}, {"enchanted_golden_apple", 4},
            {"bread", 5}, {"cooked_beef", 8}, {"beef", 3}, {"cooked_porkchop", 8}, {"porkchop", 3},
            {"golden_carrot", 6}, {"carrot", 3}, {"baked_potato", 5}, {"potato", 1},
            {"melon_slice", 2}, {"cookie", 2}, {"sweet_berries", 2}, {"glow_berries", 2},
            {"dried_kelp", 1}, {"beetroot", 1}, {"beetroot_soup", 6}, {"mushroom_stew", 6},
            {"rabbit_stew", 10}, {"chorus_fruit", 4}, {"rotten_flesh", 4}, {"spider_eye", 2},
            {"honey_bottle", 6}, {"pumpkin_pie", 8}, {"cooked_chicken", 6}, {"chicken", 2},
    };

    private TestItemMeta() {}

    public static void run() {
        BlockManager.init();
        FarmHarness.section("#63 物品域：逐物品耐久 / 堆叠 / 食物与原版一致");

        // ══════════════════════════════════════════════════════════════════
        // A 段：硬编码断言（不读数据表）
        // ══════════════════════════════════════════════════════════════════
        int aDur = 0, aDurBad = 0;
        StringBuilder first = new StringBuilder();
        for (Object[] row : DUR) {
            String name = (String) row[0];
            int want = (Integer) row[1];
            int got = BlockManager.getMaxDurability(name);
            aDur++;
            if (got != want) {
                aDurBad++;
                if (first.length() < 260) first.append(name).append(" 期望").append(want)
                        .append(" 实际").append(got).append("; ");
            }
        }
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        h.expect("★A 硬编码耐久断言（不读数据表）" + aDur + " 项，不一致 " + aDurBad
                + (aDurBad > 0 ? " —— 首批: " + first : ""), aDur >= 60 && aDurBad == 0);

        // A 分组小结（便于定位是哪一类错）
        int armorBad = 0;
        for (Object[] row : DUR) {
            String n = (String) row[0];
            if (!(n.endsWith("_helmet") || n.endsWith("_chestplate")
                    || n.endsWith("_leggings") || n.endsWith("_boots"))) continue;
            if (BlockManager.getMaxDurability(n) != (Integer) row[1]) armorBad++;
        }
        h.expect("★A1 盔甲耐久 ≠ 同材质工具（前缀实现必错，24 件盔甲中不一致 " + armorBad + "）",
                armorBad == 0);
        h.expect("★A2 非装备物品无耐久（铁锭/铁块/金苹果/钻石块/下界合金锭…）",
                BlockManager.getMaxDurability("iron_ingot") == 0
                        && BlockManager.getMaxDurability("iron_block") == 0
                        && BlockManager.getMaxDurability("golden_apple") == 0
                        && BlockManager.getMaxDurability("diamond_block") == 0
                        && BlockManager.getMaxDurability("netherite_ingot") == 0);
        h.expect("★A3 1.21 新物品（铜工具 190 / mace 500 / brush 64 / wolf_armor 64 / 萝卜钓竿 25）",
                BlockManager.getMaxDurability("copper_pickaxe") == 190
                        && BlockManager.getMaxDurability("mace") == 500
                        && BlockManager.getMaxDurability("brush") == 64
                        && BlockManager.getMaxDurability("wolf_armor") == 64
                        && BlockManager.getMaxDurability("carrot_on_a_stick") == 25);

        int aStack = 0, aStackBad = 0;
        for (Object[] row : STACK) {
            aStack++;
            if (BlockManager.getStackSize((String) row[0]) != (Integer) row[1]) aStackBad++;
        }
        h.expect("★A4 堆叠上限硬编码 " + aStack + " 项，不一致 " + aStackBad, aStackBad == 0);

        int aFood = 0, aFoodBad = 0;
        for (Object[] row : FOOD) {
            aFood++;
            if (foodNutrition((String) row[0]) != (Integer) row[1]) aFoodBad++;
        }
        h.expect("★A5 食物营养值硬编码 " + aFood + " 项，不一致 " + aFoodBad, aFoodBad == 0);

        // ══════════════════════════════════════════════════════════════════
        // B 段：全表对拍（必须断言实际比了多少条）
        // ══════════════════════════════════════════════════════════════════
        File tf = new File("block/vanilla_item_meta.txt");
        if (!tf.isFile()) tf = new File("../block/vanilla_item_meta.txt");
        if (!tf.isFile()) {
            h.expect("★B 找不到 block/vanilla_item_meta.txt", false);
            h.report("#63 物品域");
            FarmHarness.teardownAll();
            return;
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(tf.toPath(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            h.expect("★B 读取 vanilla_item_meta.txt 失败: " + e.getMessage(), false);
            h.report("#63 物品域");
            FarmHarness.teardownAll();
            return;
        }

        int compared = 0, mismatch = 0;
        int durMismatch = 0, stackMismatch = 0, foodMismatch = 0;
        int damageable = 0, foodItems = 0;
        StringBuilder bFirst = new StringBuilder();
        for (String ln : lines) {
            String[] p = ln.trim().split("\\s+");
            if (p.length != 9 || !"I".equals(p[0])) continue;
            String name = p[2];
            int wantStack = Integer.parseInt(p[3]);
            int wantDmg = Integer.parseInt(p[4]);
            int wantDamageable = Integer.parseInt(p[5]);
            int wantNut = Integer.parseInt(p[6]);
            compared++;
            if (wantDamageable != 0) damageable++;
            if (wantNut >= 0) foodItems++;

            int gotDmg = BlockManager.getMaxDurability(name);
            if (gotDmg != wantDmg) {
                durMismatch++;
                if (bFirst.length() < 240) bFirst.append(name).append(" 期望").append(wantDmg)
                        .append(" 实际").append(gotDmg).append("; ");
            }
            // 堆叠：air 原版为 1，项目表写 64（空气不可获取，仅记录不判错）
            int gotStack = BlockManager.getStackSize(name);
            if (gotStack != wantStack && !"air".equals(name)) {
                stackMismatch++;
                if (bFirst.length() < 240) bFirst.append(name).append(" 堆叠期望").append(wantStack)
                        .append(" 实际").append(gotStack).append("; ");
            }
            if (wantNut >= 0 && foodNutrition(name) != wantNut) {
                foodMismatch++;
                if (bFirst.length() < 240) bFirst.append(name).append(" 营养期望").append(wantNut)
                        .append(" 实际").append(foodNutrition(name)).append("; ");
            }
            boolean stackBad = gotStack != wantStack && !"air".equals(name);
            boolean foodBad = wantNut >= 0 && foodNutrition(name) != wantNut;
            if (gotDmg != wantDmg || stackBad || foodBad) {
                mismatch++;
            }
        }
        h.expect("★B 逐物品全表对拍：实际比对 " + compared + " 条（应为 1505；可损坏 " + damageable
                        + " / 食物 " + foodItems + "），不一致 " + mismatch
                        + "（耐久 " + durMismatch + " / 堆叠 " + stackMismatch + " / 食物 " + foodMismatch + "）"
                        + (mismatch > 0 ? " —— 首批: " + bFirst : ""),
                compared == 1505 && mismatch == 0);

        // ══════════════════════════════════════════════════════════════════
        // B2 段：证明引擎真的用了表（与旧前缀实现的差集必须 = 66）
        // ══════════════════════════════════════════════════════════════════
        int delta = 0;
        List<String> deltaNames = new ArrayList<>();
        for (String ln : lines) {
            String[] p = ln.trim().split("\\s+");
            if (p.length != 9 || !"I".equals(p[0])) continue;
            String name = p[2];
            if (BlockManager.getMaxDurability(name) != BlockManager.legacyDurability(name)) {
                delta++;
                if (deltaNames.size() < 8) deltaNames.add(name);
            }
        }
        h.expect("★B2 引擎答案与旧前缀实现的差集 = " + delta + "（应为 66 —— 33 凭空给耐久 + 15 漏判"
                        + " + 18 数值错；首批: " + String.join(" ", deltaNames) + "）",
                delta == 66);

        // 两处入口必须同一答案（曾经 NetworkHandler 与 MenuUtil 各一张表、互相矛盾）
        int entryDiff = 0;
        for (String ln : lines) {
            String[] p = ln.trim().split("\\s+");
            if (p.length != 9 || !"I".equals(p[0])) continue;
            String name = p[2];
            if (BlockManager.getMaxDurability(name)
                    != com.CharunCore.server.world.menu.MenuUtil.getMaxDurability(name)) entryDiff++;
        }
        h.expect("★B3 两处耐久入口（NetworkHandler / MenuUtil）答案一致（不一致 " + entryDiff + "）",
                entryDiff == 0);

        h.note("[报告] 原版 1505 物品：可损坏 " + damageable + " / 食物 " + foodItems
                + "；项目堆叠上限 1504/1505 正确（仅 air 标 64，空气不可获取）");

        h.report("#63 物品域：逐物品耐久 / 堆叠 / 食物");
        FarmHarness.teardownAll();
    }

    /** 读项目的食物营养表（`json/1.21.11/foods.json`），缺失返回 -1。 */
    private static int foodNutrition(String name) {
        if (FOODS == null) {
            FOODS = new HashMap<>();
            for (File f : new File[]{new File("json/1.21.11/foods.json"),
                    new File("../json/1.21.11/foods.json")}) {
                if (!f.isFile()) continue;
                try {
                    com.google.gson.JsonArray arr = com.google.gson.JsonParser
                            .parseReader(new java.io.FileReader(f)).getAsJsonArray();
                    for (com.google.gson.JsonElement e : arr) {
                        com.google.gson.JsonObject o = e.getAsJsonObject();
                        String n = o.get("name").getAsString();
                        if (n.startsWith("minecraft:")) n = n.substring(10);
                        FOODS.put(n, (int) o.get("foodPoints").getAsDouble());
                    }
                } catch (Exception ignored) { }
                break;
            }
        }
        Integer v = FOODS.get(name);
        return v != null ? v : -1;
    }

    private static Map<String, Integer> FOODS;
}
