package com.CharunCore.server.farmtest;

import com.CharunCore.server.worldgen.structure2.Enchantments;
import com.CharunCore.server.worldgen.structure2.LootTableLoader;
import com.CharunCore.server.worldgen.structure2.LootTableLoader.Ctx;
import com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * #69 回归：**战利品表的组件函数**（`set_damage` / `set_potion` / `set_name` /
 * `set_enchantments` / `enchant_randomly` / `enchant_with_levels`）。
 *
 * <p>★★★ 旧实现只取 `(itemId, count)`：箱子里的损坏弓、附魔书、药水、命名地图
 * 掉出来/进背包后**组件全部丢失** —— 附魔武器变白板、药水变水瓶、宝藏图没名字。
 *
 * <p>红测：`-Dcharun.legacyComponents=true`（只跳过组件函数，其余照常）。
 */
public final class TestLootComponents {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        h.section("#69 战利品组件");

        // ── A set_damage：古代城市的钻石锄，`damage` 比例 0.8~1.0 ──
        //   钻石锄最大耐久 1561 ⇒ floor(1561*0.8)=1248 … floor(1561*1.0)=1561 但 clamp 到 1560
        LootEntry hoe = find("chests/ancient_city", "diamond_hoe", 80);
        int hoeDmg = hoe == null ? -1 : hoe.damage;
        h.expect("★A set_damage：古代城市钻石锄损耗 ∈ [1248,1560]（实测 " + hoeDmg
                + "，旧实现恒 0 = 全新）", hoeDmg >= 1248 && hoeDmg <= 1560);

        // ── B set_potion：古代城市的药水 = 强效再生 ──
        LootEntry pot = find("chests/ancient_city", "potion", 80);
        String potName = pot == null ? null : pot.potion;
        h.expect("★B set_potion：古代城市药水 = strong_regeneration（实测 " + potName
                + "，旧实现恒 null = 水瓶）", "strong_regeneration".equals(potName));

        // ── C set_name：沉船图的命名 ──
        LootEntry map = find("chests/shipwreck_map", "map", 60);
        String mapName = map == null ? null : map.customName;
        h.expect("★C set_name：沉船图带自定义名（实测 " + mapName + "）",
                mapName != null && !mapName.isEmpty());

        // ── D set_enchantments：试炼密室铁剑（显式 sharpness/knockback 各 1）──
        LootEntry sword = find("equipment/trial_chamber_melee", "iron_sword", 80);
        Map<String, Integer> swordEnch = sword == null ? null : sword.enchants;
        boolean swordOk = swordEnch != null
                && (swordEnch.containsKey("sharpness") || swordEnch.containsKey("knockback"));
        h.expect("★D set_enchantments：试炼密室铁剑带 sharpness/knockback（实测 "
                + (swordEnch == null ? "无" : swordEnch) + "）", swordOk);

        // ── E enchant_randomly：52 张表，按 weight 抽 1 个，等级 ∈ [1,maxLevel] ──
        int[] rand = scanEnchanted(TABLES_RANDOMLY, 24);
        h.expect("★E enchant_randomly：19 张表里至少 16 张产出附魔（实测 " + rand[0] + "/19），"
                        + "且所有等级都在 [1,maxLevel] 内（越界 " + rand[1] + " 处）；未命中: " + MISSED.get(),
                rand[0] >= 16 && rand[1] == 0);

        // ── F enchant_with_levels：34 张表，附魔数 1..3，等级合法 ──
        int[] lv = scanEnchanted(TABLES_WITH_LEVELS, 24);
        h.expect("★F enchant_with_levels：9 张表里至少 7 张产出附魔（实测 " + lv[0] + "/9），"
                        + "且所有等级都在 [1,maxLevel] 内（越界 " + lv[1] + " 处）；未命中: " + MISSED.get(),
                lv[0] >= 7 && lv[1] == 0);

        // ── G 所有附魔名都必须能在 enchantments.json 里查到（防拼错/命名空间残留）──
        int unknown = 0;
        StringBuilder ub = new StringBuilder();
        for (String t : ALL_COMPONENT_TABLES) {
            for (long s = 0; s < 6; s++) {
                for (LootEntry e : LootTableLoader.generateLoot(t, s * 17L + 3L, new Ctx())) {
                    if (e.enchants == null) continue;
                    for (String name : e.enchants.keySet()) {
                        if (Enchantments.maxLevel(name) <= 0) { unknown++; }
                        if (name.startsWith("minecraft:")) { unknown++; }
                        if (unknown <= 3) ub.append(name).append(' ');
                    }
                }
            }
        }
        h.expect("★G 附魔名全部可解析且无命名空间前缀（异常 " + unknown + (unknown > 0 ? "：" + ub : "") + "）",
                unknown == 0);

        h.report("#69 战利品组件");
        FarmHarness.teardownAll();
    }

    private static final ThreadLocal<String> MISSED = ThreadLocal.withInitial(() -> "");

    /** 在一张表里多试种子，找指定物品。 */
    private static LootEntry find(String table, String item, int seeds) {
        for (long s = 0; s < seeds; s++) {
            for (LootEntry e : LootTableLoader.generateLoot(table, s * 7919L + 11L, new Ctx())) {
                if (item.equals(e.itemName)) return e;
            }
        }
        return null;
    }

    /**
     * 对一批表各试 {@code seeds} 个种子，统计"至少产出一个带附魔条目"的表数，
     * 并检查所有附魔等级都在 {@code [1, maxLevel]}。
     *
     * @return {@code {命中表数, 等级越界次数}}
     */
    private static int[] scanEnchanted(String[] tables, int seeds) {
        int hit = 0, bad = 0;
        StringBuilder miss = new StringBuilder();
        for (String t : tables) {
            boolean any = false;
            for (long s = 0; s < seeds; s++) {
                for (LootEntry e : LootTableLoader.generateLoot(t, s * 104729L + 5L, new Ctx())) {
                    if (e.enchants == null || e.enchants.isEmpty()) continue;
                    any = true;
                    for (Map.Entry<String, Integer> en : e.enchants.entrySet()) {
                        int max = Enchantments.maxLevel(en.getKey());
                        if (max <= 0 || en.getValue() < 1 || en.getValue() > max) bad++;
                    }
                }
            }
            if (any) hit++;
            else if (miss.length() < 300) miss.append(t).append(' ');
        }
        MISSED.set(miss.toString());
        return new int[]{hit, bad};
    }

/** 出现 `enchant_randomly` 的 **19** 张表（52 是函数出现次数，不是表数）。 */
    private static final String[] TABLES_RANDOMLY = {
            "chests/abandoned_mineshaft",
            "chests/ancient_city",
            "chests/bastion_bridge",
            "chests/bastion_hoglin_stable",
            "chests/bastion_other",
            "chests/bastion_treasure",
            "chests/desert_pyramid",
            "chests/pillager_outpost",
            "chests/ruined_portal",
            "chests/shipwreck_supply",
            "chests/simple_dungeon",
            "chests/trial_chambers/corridor",
            "chests/trial_chambers/intersection_barrel",
            "chests/trial_chambers/reward_ominous_rare",
            "chests/trial_chambers/reward_rare",
            "chests/underwater_ruin_big",
            "chests/underwater_ruin_small",
            "chests/woodland_mansion",
            "gameplay/piglin_bartering",
    };

/** 出现 `enchant_with_levels` 的 **9** 张表（34 是函数出现次数）。 */
    private static final String[] TABLES_WITH_LEVELS = {
            "chests/ancient_city",
            "chests/end_city_treasure",
            "chests/jungle_temple",
            "chests/stronghold_corridor",
            "chests/stronghold_crossing",
            "chests/stronghold_library",
            "chests/trial_chambers/reward_ominous_rare",
            "chests/trial_chambers/reward_rare",
            "gameplay/fishing/treasure",
    };

    private static final String[] ALL_COMPONENT_TABLES = concat(TABLES_RANDOMLY, TABLES_WITH_LEVELS);

    private static String[] concat(String[] a, String[] b) {
        String[] out = new String[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private TestLootComponents() {}
}
