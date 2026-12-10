package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.ItemCombat;
import com.CharunCore.server.world.entity.MobEntity;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * #76 回归：**武器伤害 / 攻速 / 生物近战**。
 *
 * <p>★★★ 原版每件物品的主手 `attack_damage` / `attack_speed` 是
 * `DataComponents.ATTRIBUTE_MODIFIERS` 的**逐物品数据**（1505 件），项目是手写 switch：
 * <ul>
 *   <li>**铜制工具全缺**（1.21.9 新增）⇒ 铜剑按空手 1 点算（原版 5.0）；</li>
 *   <li>**长矛（spear）全套全缺**（1.21.11 新增武器，铜 2 / 石 2 / 铁 3 / 钻石 4 / 下界合金 5）；</li>
 *   <li>**锄全缺攻速**（木锄 1.0、铁锄 3.0，项目一律 4.0 ⇒ 冷却 250ms 而不是 1000/333ms）；</li>
 *   <li>**重锤 `mace` 伤害写成 7.0**（原版 6.0）；**铁/钻石斧攻速 1.0**（原版 0.9）。</li>
 * </ul>
 * <p>生物侧：原版近战 = `ATTACK_DAMAGE 属性 + 主手武器加成`，项目是一张手写表，
 * 猪灵落 default（2 而不是 8）、猪灵蛮兵 7（应 13）、凋灵骷髅 8（应 6）。
 *
 * <p>真值：`block/vanilla_item_attack.txt`（1505 件） + `block/vanilla_entity_attr.txt`。
 */
public final class TestWeaponDamage {

    private static Map<String, double[]> loadItems() {
        Map<String, double[]> m = new HashMap<>();
        File f = new File("block/vanilla_item_attack.txt");
        if (!f.isFile()) f = new File("../block/vanilla_item_attack.txt");
        if (!f.isFile()) return m;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length != 4 || !"W".equals(q[0])) continue;
                m.put(q[1], new double[]{Double.parseDouble(q[2]), Double.parseDouble(q[3])});
            }
        } catch (Exception ignored) { }
        return m;
    }

    /** 旧手写表（用于差集统计，证明引擎真读了表）。 */
    private static double legacyDamage(String n) {
        return switch (n) {
            case "wooden_sword", "golden_sword" -> 4.0;
            case "stone_sword" -> 5.0;
            case "iron_sword" -> 6.0;
            case "diamond_sword" -> 7.0;
            case "netherite_sword" -> 8.0;
            case "wooden_axe", "golden_axe" -> 7.0;
            case "stone_axe", "iron_axe", "diamond_axe" -> 9.0;
            case "netherite_axe" -> 10.0;
            case "wooden_pickaxe", "golden_pickaxe" -> 2.0;
            case "stone_pickaxe" -> 3.0;
            case "iron_pickaxe" -> 4.0;
            case "diamond_pickaxe" -> 5.0;
            case "netherite_pickaxe" -> 6.0;
            case "wooden_shovel", "golden_shovel" -> 2.5;
            case "stone_shovel" -> 3.5;
            case "iron_shovel" -> 4.5;
            case "diamond_shovel" -> 5.5;
            case "netherite_shovel" -> 6.5;
            case "trident" -> 9.0;
            case "mace" -> 7.0;
            default -> 1.0;
        };
    }

    private static double legacySpeed(String n) {
        if (n.endsWith("_sword")) return 1.6;
        if (n.endsWith("_axe")) {
            return (n.startsWith("wooden") || n.startsWith("stone")) ? 0.8 : 1.0;
        }
        if (n.endsWith("_pickaxe")) return 1.2;
        if (n.endsWith("_shovel")) return 1.0;
        if (n.endsWith("_hoe")) return 4.0;
        if (n.equals("trident")) return 1.1;
        if (n.equals("mace")) return 0.6;
        return 4.0;
    }

    private static String fmt(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return String.format("%.3f", v);
    }

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        h.section("#76 武器伤害 / 攻速 / 生物近战");

        Map<String, double[]> truth = loadItems();

        // ── A 定点：铜制 / 长矛 / 锄 / 重锤 四类旧表完全没覆盖或写错的 ──
        String[][] dmgCases = {
                {"copper_sword", "5"}, {"copper_axe", "9"}, {"copper_pickaxe", "3"},
                {"copper_shovel", "3.5"}, {"copper_spear", "2"},
                {"stone_spear", "2"}, {"iron_spear", "3"}, {"diamond_spear", "4"},
                {"netherite_spear", "5"}, {"mace", "6"},
                {"wooden_hoe", "1"}, {"iron_hoe", "1"},
                {"iron_sword", "6"}, {"netherite_axe", "10"}, {"trident", "9"},
                {"diamond_shovel", "5.5"}, {"wooden_pickaxe", "2"}, {"shield", "1"},
        };
        int dmgBad = 0;
        StringBuilder aSb = new StringBuilder();
        for (String[] c : dmgCases) {
            double got = ItemCombat.attackDamage(c[0]);
            double want = Double.parseDouble(c[1]);
            if (Math.abs(got - want) > 1e-6) {
                dmgBad++;
                if (aSb.length() < 240) aSb.append(c[0]).append("=").append(fmt(got))
                        .append("(应").append(c[1]).append(") ");
            }
        }
        h.expect("★A 伤害 18 条定点（铜制/长矛/锄/重锤）不符 " + dmgBad
                + (dmgBad > 0 ? "：" + aSb : ""), dmgBad == 0);

        // ── B 全表 1505 件伤害对拍 ──
        int checked = 0, diff = 0;
        StringBuilder bSb = new StringBuilder();
        for (Map.Entry<String, double[]> e : truth.entrySet()) {
            checked++;
            double got = ItemCombat.attackDamage(e.getKey());
            if (Math.abs(got - e.getValue()[0]) > 1e-6) {
                diff++;
                if (bSb.length() < 240) bSb.append(e.getKey()).append("=").append(fmt(got))
                        .append("(应").append(fmt(e.getValue()[0])).append(") ");
            }
        }
        h.expect("★B 全表伤害对拍（" + checked + " 件）不一致 " + diff + (diff > 0 ? "：" + bSb : ""),
                checked >= 1500 && diff == 0);

        // ── C 攻速定点（冷却 = 1000 / speed）──
        String[][] spdCases = {
                // ★ 只有**铁斧**是 0.9；钻石斧仍是 1.0（第一版想当然写成 0.9，被 B/D 全表对拍当场否掉）
                {"iron_sword", "1.6"}, {"iron_axe", "0.9"}, {"diamond_axe", "1"},
                {"wooden_axe", "0.8"}, {"wooden_hoe", "1"}, {"iron_hoe", "3"},
                {"stone_hoe", "2"}, {"copper_hoe", "2"},
                {"trident", "1.1"}, {"mace", "0.6"}, {"iron_pickaxe", "1.2"},
                {"iron_spear", "1.053"}, {"wooden_spear", "1.538"},
        };
        int spdBad = 0;
        StringBuilder cSb = new StringBuilder();
        for (String[] c : spdCases) {
            double got = ItemCombat.attackSpeed(c[0]);
            double want = Double.parseDouble(c[1]);
            if (Math.abs(got - want) > 2e-3) {
                spdBad++;
                if (cSb.length() < 240) cSb.append(c[0]).append("=").append(fmt(got))
                        .append("(应").append(c[1]).append(") ");
            }
        }
        h.expect("★C 攻速 13 条定点（锄/矛/铁斧/重锤）不符 " + spdBad
                + (spdBad > 0 ? "：" + cSb : ""), spdBad == 0);

        // ── D 全表攻速对拍 ──
        int spdDiff = 0;
        StringBuilder dSb = new StringBuilder();
        for (Map.Entry<String, double[]> e : truth.entrySet()) {
            double got = ItemCombat.attackSpeed(e.getKey());
            if (Math.abs(got - e.getValue()[1]) > 2e-3) {
                spdDiff++;
                if (dSb.length() < 240) dSb.append(e.getKey()).append("=").append(fmt(got))
                        .append("(应").append(fmt(e.getValue()[1])).append(") ");
            }
        }
        h.expect("★D 全表攻速对拍（" + checked + " 件）不一致 " + spdDiff
                + (spdDiff > 0 ? "：" + dSb : ""), spdDiff == 0);

        // ── E 生物近战 = ATTACK_DAMAGE 属性 + 主手武器加成 ──
        String[][] mobCases = {
                {"zombie", "3"}, {"skeleton", "2"}, {"wither_skeleton", "6"},
                {"vindicator", "13"}, {"piglin", "8"}, {"piglin_brute", "13"},
                {"iron_golem", "15"}, {"ravager", "12"}, {"pillager", "5"},
                {"hoglin", "6"}, {"wolf", "4"}, {"enderman", "7"},
                {"blaze", "6"}, {"slime", "2"}, {"ghast", "17"},
        };
        int mobBad = 0;
        StringBuilder eSb = new StringBuilder();
        for (String[] c : mobCases) {
            MobEntity m = new MobEntity(0, c[0], 0, 200, 0);
            double got = m.rawAttackDamage();
            double want = Double.parseDouble(c[1]);
            if (Math.abs(got - want) > 1e-4) {
                mobBad++;
                if (eSb.length() < 260) eSb.append(c[0]).append("=").append(fmt(got))
                        .append("(应").append(c[1]).append(") ");
            }
        }
        h.expect("★E 生物近战 15 条（属性 + 武器：猪灵 8 / 蛮兵 13 / 凋灵骷髅 6）不符 " + mobBad
                + (mobBad > 0 ? "：" + eSb : ""), mobBad == 0);

        // ── F 与旧手写表的差集（证明引擎真读了表，不是碰巧）──
        int dmgDiff = 0, spdDiff2 = 0;
        for (Map.Entry<String, double[]> e : truth.entrySet()) {
            if (Math.abs(legacyDamage(e.getKey()) - e.getValue()[0]) > 1e-6) dmgDiff++;
            if (Math.abs(legacySpeed(e.getKey()) - e.getValue()[1]) > 2e-3) spdDiff2++;
        }
        h.expect("★F 与旧手写表的差集：伤害 " + dmgDiff + " 件（应 10）、攻速 " + spdDiff2
                + " 件（应 14）", dmgDiff == 10 && spdDiff2 == 14);

        h.report("#76 武器伤害 / 攻速");
    }
}
