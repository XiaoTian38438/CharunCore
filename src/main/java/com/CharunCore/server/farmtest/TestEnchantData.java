package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.EnchantSystem;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * #70 回归：**附魔表与附魔台适用范围**。
 *
 * <p>★★★ 旧实现的三个硬伤（全部是"手写表 + 自造 category"造成的）：
 * <ol>
 *   <li><b>缺 4 个附魔</b>（`luck_of_the_sea` / `lure` / `swift_sneak` / `lunge`），
 *       且 2 个诅咒**名字写错**（`curse_of_binding` vs 原版 `binding_curse`）
 *       ⇒ `getEnchantId` 返回 -1 ⇒ 附魔台给出无效附魔；</li>
 *   <li><b>5 个附魔的 min/max cost 与 weight 抄错</b>（breach / piercing / quick_charge / riptide / wind_burst）；</li>
 *   <li><b>适用范围粒度过粗</b>：`itemCategory` 只认 `_sword`/工具/盔甲/bow/trident/crossbow/mace/book
 *       ⇒ **钓鱼竿返回 `none`（附魔台给不了鱼竿附魔）**；12 个护甲附魔混成 `armor`
 *       ⇒ **靴子能附上"水下呼吸"、头盔能附上"深海探索者"**。</li>
 * </ol>
 *
 * <p>判据全部来自原版数据：`json/minecraft/enchantment/*.json`（43 份）、
 * `json/minecraft/tags/enchantment/in_enchanting_table.json`、`json/minecraft/tags/item/enchantable/*.json`。
 */
public final class TestEnchantData {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        h.section("#70 附魔表 / 附魔台适用范围");

        // ── A 43 项全部定义（名字集合与 data/enchantment.json 一致）──
        Set<String> registry = registryNames();
        Set<String> defined = EnchantSystem.names();
        List<String> missing = new ArrayList<>(), extra = new ArrayList<>();
        for (String n : registry) if (!defined.contains(n)) missing.add(n);
        for (String n : defined) if (!registry.contains(n)) extra.add(n);
        h.expect("★A 附魔定义 " + defined.size() + " 项 / 注册表 " + registry.size() + " 项，"
                        + "缺 " + missing.size() + (missing.isEmpty() ? "" : "：" + missing)
                        + "，多 " + extra.size() + (extra.isEmpty() ? "" : "：" + extra),
                missing.isEmpty() && extra.isEmpty() && registry.size() == 43);

        // ── B 逐项 6 字段对拍原版 JSON ──
        int cmp = 0, bad = 0;
        StringBuilder badMsg = new StringBuilder();
        for (String n : registry) {
            JsonObject o = readEnchant(n);
            if (o == null) continue;
            int[] st = EnchantSystem.statsOf(n);
            cmp++;
            if (st == null) {
                bad++;
                if (badMsg.length() < 260) badMsg.append(n).append("(缺) ");
                continue;
            }
            int[] want = {
                    o.getAsJsonObject("min_cost").get("base").getAsInt(),
                    o.getAsJsonObject("min_cost").get("per_level_above_first").getAsInt(),
                    o.getAsJsonObject("max_cost").get("base").getAsInt(),
                    o.getAsJsonObject("max_cost").get("per_level_above_first").getAsInt(),
                    o.get("max_level").getAsInt(),
                    o.get("weight").getAsInt()
            };
            boolean same = true;
            for (int i = 0; i < 6; i++) if (st[i] != want[i]) same = false;
            if (!same) {
                bad++;
                if (badMsg.length() < 260) {
                    badMsg.append(n).append(" 我方").append(java.util.Arrays.toString(st))
                            .append(" 原版").append(java.util.Arrays.toString(want)).append("; ");
                }
            }
        }
        h.expect("★B 逐项对拍 min/max cost + max_level + weight：实际比对 " + cmp + " 项，不符 " + bad
                        + (bad > 0 ? "：" + badMsg : ""),
                cmp == 43 && bad == 0);

        // ── C 每个名字都能在注册表里查到 id（否则附魔台给出 -1）──
        int noId = 0;
        StringBuilder idMsg = new StringBuilder();
        for (String n : defined) {
            if (BlockManager.getEnchantId(n) < 0) {
                noId++;
                if (idMsg.length() < 200) idMsg.append(n).append(' ');
            }
        }
        h.expect("★C 所有已定义附魔都能查到注册 id（失败 " + noId + (noId > 0 ? "：" + idMsg : "") + "）",
                noId == 0);

        // ── D 附魔台端到端：适用范围（用 200 个种子统计"出现过哪些附魔"）──
        Set<String> fishing = roll("fishing_rod");
        h.expect("★D1 钓鱼竿能附上 luck_of_the_sea / lure（实测 " + fishing
                        + "；旧实现 itemCategory=null ⇒ 三槽全空）",
                fishing.contains("luck_of_the_sea") && fishing.contains("lure"));

        Set<String> helmet = roll("diamond_helmet");
        h.expect("★D2 头盔能附上 respiration / aqua_affinity（实测 " + helmet + "）",
                helmet.contains("respiration") && helmet.contains("aqua_affinity"));
        h.expect("★D3 头盔**不能**附上靴子专属（depth_strider / feather_falling / soul_speed），实测 " + helmet,
                !helmet.contains("depth_strider") && !helmet.contains("feather_falling")
                        && !helmet.contains("soul_speed"));

        Set<String> boots = roll("diamond_boots");
        h.expect("★D4 靴子能附上 depth_strider / feather_falling（实测 " + boots + "）",
                boots.contains("depth_strider") && boots.contains("feather_falling"));
        h.expect("★D5 靴子**不能**附上 respiration / aqua_affinity（实测 " + boots
                        + "；旧实现 12 个护甲附魔混成 armor ⇒ 会中）",
                !boots.contains("respiration") && !boots.contains("aqua_affinity"));

        Set<String> legs = roll("diamond_leggings");
        h.note("[诊断] swift_sneak: tag=" + EnchantSystem.supportedTagOf("swift_sneak")
                + " supports(diamond_leggings)=" + EnchantSystem.supports("swift_sneak", "diamond_leggings")
                + " treasure=" + EnchantSystem.isTreasure("swift_sneak")
                + " stats=" + java.util.Arrays.toString(EnchantSystem.statsOf("swift_sneak")));
        // ★★ 第二版断言又错了：`swift_sneak` **是宝藏附魔**（原版只能从远古城市/交易获得），
        //   附魔台本来就不该出。这里改为验证"数据与适用范围正确 + 附魔台确实不出"。
        h.expect("★D6 swift_sneak 是宝藏附魔（附魔台不出）、但适用范围=leg_armor：实测 treasure="
                        + EnchantSystem.isTreasure("swift_sneak") + " supports(diamond_leggings)="
                        + EnchantSystem.supports("swift_sneak", "diamond_leggings")
                        + " 附魔台实测 " + legs,
                EnchantSystem.isTreasure("swift_sneak")
                        && EnchantSystem.supports("swift_sneak", "diamond_leggings")
                        && !legs.contains("swift_sneak"));

        Set<String> sword = roll("diamond_sword");
        h.expect("★D7 剑能附上 sharpness、**不能**附上 efficiency（实测 " + sword + "）",
                sword.contains("sharpness") && !sword.contains("efficiency"));
        Set<String> pick = roll("diamond_pickaxe");
        h.expect("★D8 镐能附上 efficiency / fortune、**不能**附上 sharpness（实测 " + pick + "）",
                pick.contains("efficiency") && pick.contains("fortune") && !pick.contains("sharpness"));

        // ── E 宝藏附魔判定（= 不在 #in_enchanting_table 里）──
        // ★ `mending` 在原版**是宝藏附魔**（`#minecraft:non_treasure` 里没有它，只能靠交易/钓鱼/战利品）。
        //   第一版我按"经验修补很常见"想当然断言它非宝藏，被 `non_treasure.json` 打脸。
        h.expect("★E1 mending 是宝藏附魔（附魔台不出），efficiency 不是：实测 "
                        + EnchantSystem.isTreasure("mending") + "/" + EnchantSystem.isTreasure("efficiency"),
                EnchantSystem.isTreasure("mending") && !EnchantSystem.isTreasure("efficiency"));
        h.expect("★E2 binding_curse / vanishing_curse 是宝藏附魔，实测 "
                        + EnchantSystem.isTreasure("binding_curse") + "/"
                        + EnchantSystem.isTreasure("vanishing_curse"),
                EnchantSystem.isTreasure("binding_curse") && EnchantSystem.isTreasure("vanishing_curse"));

        // ── F supports 交叉判定（细粒度，不经过随机）──
        h.expect("★F1 sharpness 支持剑、不支持镐",
                EnchantSystem.supports("sharpness", "diamond_sword")
                        && !EnchantSystem.supports("sharpness", "diamond_pickaxe"));
        h.expect("★F2 respiration 支持头盔、不支持靴子",
                EnchantSystem.supports("respiration", "diamond_helmet")
                        && !EnchantSystem.supports("respiration", "diamond_boots"));
        h.expect("★F3 luck_of_the_sea 支持钓鱼竿",
                EnchantSystem.supports("luck_of_the_sea", "fishing_rod"));

        h.report("#70 附魔表 / 附魔台适用范围");
        FarmHarness.teardownAll();
    }

    /** 200 个种子跑附魔台（15 书架、30 级），收集三个槽位出现过的附魔名。 */
    private static Set<String> roll(String item) {
        Set<String> out = new HashSet<>();
        for (long seed = 1; seed <= 200; seed++) {
            EnchantSystem.Option[] opts = EnchantSystem.compute(item, 15, 30, seed * 7919L);
            for (EnchantSystem.Option o : opts) {
                if (o == null) continue;
                for (EnchantSystem.EnchantInstance e : o.enchantments) {
                    String nm = BlockManager.getEnchantName(e.enchantId);
                    if (nm != null) out.add(nm);
                }
            }
        }
        return out;
    }

    private static Set<String> registryNames() {
        Set<String> out = new HashSet<>();
        JsonObject root = readJson(new File("data/enchantment.json"));
        if (root == null) return out;
        JsonObject enc = root.getAsJsonObject("minecraft:enchantment");
        if (enc == null) return out;
        for (var el : enc.getAsJsonArray("value")) {
            String n = el.getAsJsonObject().get("name").getAsString();
            out.add(n.startsWith("minecraft:") ? n.substring(10) : n);
        }
        return out;
    }

    private static JsonObject readEnchant(String name) {
        File f = new File("json/minecraft/enchantment/" + name + ".json");
        if (!f.isFile()) f = new File("../json/minecraft/enchantment/" + name + ".json");
        return readJson(f);
    }

    private static JsonObject readJson(File f) {
        if (!f.isFile()) return null;
        try (InputStreamReader r = new InputStreamReader(Files.newInputStream(f.toPath()),
                StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(r).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    private TestEnchantData() {}
}
