package com.CharunCore.server.utils;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * 物品战斗属性（原版 `ItemAttributeModifiers` 的**主手**取值）。
 *
 * <p>★★★【#76】原版每件物品的 `attack_damage` / `attack_speed` 是
 * `DataComponents.ATTRIBUTE_MODIFIERS` 里的**逐物品数据**（含 `add_value` /
 * `add_multiplied_base` / `add_multiplied_total` 三种运算），
 * 项目此前是一张手写 switch：
 * <ul>
 *   <li>**铜制工具全缺**（1.21.9 新增 `copper_sword`/`copper_axe`/`copper_pickaxe`/`copper_shovel`）
 *       ⇒ 铜剑按空手 1 点算；</li>
 *   <li>**锄全缺**（原版 1.0 伤害，但 `iron_hoe` 攻速 3.0 ≠ `wooden_hoe` 1.0）；</li>
 *   <li>**重锤 `mace` 写成 7.0**（原版 **6.0**，攻速 0.6 ⇒ 1667ms，项目按 4.0 算成 250ms）；</li>
 *   <li>**三叉戟攻速**：项目 909ms 是对的，但 `_hoe` 一律 250ms（原版木锄 1000ms）。</li>
 * </ul>
 *
 * <p>真值：`block/vanilla_item_attack.txt`（jar 导出，**1505 件物品**，
 * `W <item> <attack_damage> <attack_speed>`，主手槽位）。
 */
public final class ItemCombat {

    private ItemCombat() { }

    /** 红测开关：回退手写表。 */
    private static final boolean LEGACY = Boolean.getBoolean("charun.legacyItemAttack");

    /** 名字 → `{attack_damage, attack_speed}`；缺失时回退手写表。 */
    private static Map<String, double[]> TABLE = null;

    public static boolean legacy() {
        return LEGACY;
    }

    private static Map<String, double[]> table() {
        if (TABLE != null) return TABLE;
        Map<String, double[]> m = new HashMap<>();
        File f = new File("block/vanilla_item_attack.txt");
        if (!f.isFile()) f = new File("../block/vanilla_item_attack.txt");
        if (!f.isFile()) {
            TABLE = m;
            return TABLE;
        }
        int rows = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length != 4 || !"W".equals(q[0])) continue;
                try {
                    m.put(q[1], new double[]{Double.parseDouble(q[2]), Double.parseDouble(q[3])});
                    rows++;
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 vanilla_item_attack.txt: " + e.getMessage());
            m.clear();
        }
        TABLE = m;
        if (rows > 0) System.out.println("[数据] 物品战斗属性表 " + rows + " 项");
        return TABLE;
    }

    private static String strip(String item) {
        if (item == null) return null;
        return item.startsWith("minecraft:") ? item.substring("minecraft:".length()) : item;
    }

    /** 主手上的总攻击伤害（**已含**玩家基础 1 点）；空手/无属性物品 = 1.0。 */
    public static double attackDamage(String item) {
        String n = strip(item);
        if (LEGACY || n == null) return legacyAttackDamage(n);
        double[] v = table().get(n);
        return v != null ? v[0] : legacyAttackDamage(n);
    }

    /** 主手上的总攻击速度（**已含**玩家基础 4.0）；空手 = 4.0。 */
    public static double attackSpeed(String item) {
        String n = strip(item);
        if (LEGACY || n == null) return legacyAttackSpeed(n);
        double[] v = table().get(n);
        return v != null ? v[1] : legacyAttackSpeed(n);
    }

    /**
     * 武器给**生物**的近战加成。
     *
     * <p>物品表里的 `attack_damage` 是"玩家总伤害"（含基础 1 点），
     * 而生物近战 = `ATTACK_DAMAGE 属性 + 武器加成`，所以这里要减掉那 1 点。
     * 例：卫道士 5 + 铁斧(9−1) = 13、猪灵 5 + 金剑(4−1) = 8。
     */
    public static double weaponBonus(String item) {
        if (LEGACY) return 0;
        String n = strip(item);
        if (n == null) return 0;
        double[] v = table().get(n);
        if (v == null) return 0;
        return Math.max(0.0, v[0] - 1.0);
    }

    /** 【#81】物品在护甲槽上提供的 `knockback_resistance`（`block/vanilla_item_knockback.txt`）。 */
    private static Map<String, Double> KB_TABLE = null;

    private static Map<String, Double> kbTable() {
        if (KB_TABLE != null) return KB_TABLE;
        Map<String, Double> m = new HashMap<>();
        File f = new File("block/vanilla_item_knockback.txt");
        if (!f.isFile()) f = new File("../block/vanilla_item_knockback.txt");
        if (!f.isFile()) {
            KB_TABLE = m;
            return KB_TABLE;
        }
        int rows = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length != 3 || !"K".equals(q[0])) continue;
                try {
                    m.put(q[1], Double.parseDouble(q[2]));
                    rows++;
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 vanilla_item_knockback.txt: " + e.getMessage());
            m.clear();
        }
        KB_TABLE = m;
        if (rows > 0) System.out.println("[数据] 物品击退抗性表 " + rows + " 项");
        return KB_TABLE;
    }

    /** 【#81】该物品作为护甲提供的击退抗性（下界合金每件 0.1）。 */
    public static double knockbackResistance(String item) {
        String n = strip(item);
        if (n == null) return 0;
        Double v = kbTable().get(n);
        return v != null ? v : 0;
    }

    /** 旧的手写伤害表（仅回退用）。 */
    private static double legacyAttackDamage(String n) {
        if (n == null) return 1.0;
        return switch (n) {
            case "wooden_sword", "golden_sword" -> 4.0;
            case "stone_sword" -> 5.0;
            case "iron_sword" -> 6.0;
            case "diamond_sword" -> 7.0;
            case "netherite_sword" -> 8.0;
            case "wooden_axe", "golden_axe" -> 7.0;
            case "stone_axe" -> 9.0;
            case "iron_axe", "diamond_axe" -> 9.0;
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

    /** 旧的手写攻速表（仅回退用）。 */
    private static double legacyAttackSpeed(String n) {
        if (n == null) return 4.0;
        if (n.endsWith("_sword")) return 1.6;
        if (n.endsWith("_axe")) {
            if (n.startsWith("wooden") || n.startsWith("stone")) return 0.8;
            return 1.0;
        }
        if (n.endsWith("_pickaxe")) return 1.2;
        if (n.endsWith("_shovel")) return 1.0;
        if (n.endsWith("_hoe")) return 4.0;
        if (n.equals("trident")) return 1.1;
        if (n.equals("mace")) return 0.6;
        return 4.0;
    }
}
