package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.entity.MobEntity;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * #75 回归：**实体属性**（原版 `DefaultAttributes` 表）。
 *
 * <p>★★★ 生命值 / 移动速度 / 追踪范围 / 天生护甲，原版全是**逐实体数据表**，
 * 项目是手写 switch + 写死常量，后果：
 * <ul>
 *   <li>生命值错 9 项（`cave_spider` 16→12、`sheep` 10→8、`strider` 10→20、`piglin_brute` 30→50…）；</li>
 *   <li>**追踪范围写死 16** ⇒ 僵尸看不见 16 格外的玩家（原版 35）、末影人 64、恶魂 100；</li>
 *   <li>**天生护甲完全没接** ⇒ 僵尸（2 点）、凋灵（4 点）挨打和裸怪一样；</li>
 *   <li>移动速度只有 4 个分支（默认 0.18），恶魂/骷髅/僵尸全都一样快。</li>
 * </ul>
 *
 * <p>真值：`block/vanilla_entity_attr.txt`（jar 导出，92 实体 / 2040 条）。
 */
public final class TestEntityAttr {

    /** 项目 `MobEntity` 已实现的生物。 */
    private static final String[] IMPLEMENTED = {
            "blaze", "cat", "cave_spider", "chicken", "cow", "creeper", "enderman", "ghast",
            "glow_squid", "hoglin", "horse", "iron_golem", "llama", "magma_cube", "phantom",
            "pig", "piglin", "piglin_brute", "pillager", "rabbit", "ravager", "sheep", "shulker",
            "skeleton", "slime", "snow_golem", "spider", "squid", "strider", "villager",
            "vindicator", "witch", "wither", "wither_skeleton", "wolf", "zoglin", "zombie",
            "zombified_piglin", "axolotl", "drowned", "husk", "stray", "mooshroom", "ocelot",
            "donkey", "mule", "trader_llama", "evoker",
    };

    /** 生命值原版随机（马 15+nextInt(8)），表里 53 只是模板。 */
    private static boolean randomHp(String n) {
        return switch (n) {
            case "horse", "donkey", "mule", "llama", "trader_llama" -> true;
            default -> false;
        };
    }

    private static boolean flying(String n) {
        return switch (n) {
            case "ghast", "phantom", "bat", "bee", "allay", "parrot", "wither", "ender_dragon",
                 "vex", "blaze" -> true;
            default -> false;
        };
    }

    private static Map<String, double[]> loadTruth() {
        Map<String, double[]> m = new HashMap<>();
        File f = new File("block/vanilla_entity_attr.txt");
        if (!f.isFile()) f = new File("../block/vanilla_entity_attr.txt");
        if (!f.isFile()) return m;
        String[] keys = {"max_health", "movement_speed", "attack_damage", "follow_range", "armor"};
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length != 4 || !"A".equals(q[0])) continue;
                int idx = -1;
                for (int i = 0; i < keys.length; i++) if (keys[i].equals(q[2])) { idx = i; break; }
                if (idx < 0) continue;
                double[] row = m.get(q[1]);
                if (row == null) {
                    row = new double[]{Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN};
                    m.put(q[1], row);
                }
                row[idx] = Double.parseDouble(q[3]);
            }
        } catch (Exception ignored) { }
        return m;
    }

    private static String fmt(double v) {
        if (Double.isNaN(v)) return "-";
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return String.format("%.3f", v);
    }

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        h.section("#75 实体属性（生命值 / 移速 / 追踪范围 / 护甲）");

        Map<String, double[]> truth = loadTruth();

        // ── A 定点硬编码：覆盖"抄错 / 漏项 / 写死常量"三类 ──
        String[][] hpCases = {
                {"cave_spider", "12"}, {"sheep", "8"}, {"strider", "20"}, {"piglin_brute", "50"},
                {"axolotl", "14"}, {"zombie", "20"}, {"skeleton", "20"}, {"enderman", "40"},
                {"iron_golem", "100"}, {"wither", "300"}, {"ravager", "100"}, {"cow", "10"},
                {"chicken", "4"}, {"blaze", "20"}, {"ghast", "10"},
        };
        int hpBad = 0;
        StringBuilder hpSb = new StringBuilder();
        for (String[] c : hpCases) {
            MobEntity m = new MobEntity(0, c[0], 0, 200, 0);
            double want = Double.parseDouble(c[1]);
            if (Math.abs(m.maxHealth - want) > 1e-6) {
                hpBad++;
                if (hpSb.length() < 220) hpSb.append(c[0]).append("=").append(fmt(m.maxHealth))
                        .append("(应").append(c[1]).append(") ");
            }
        }
        h.expect("★A 生命值 15 条定点（洞穴蜘蛛/羊/炽足兽/猪灵蛮兵/美西螈/凋灵…）不符 " + hpBad
                + (hpBad > 0 ? "：" + hpSb : ""), hpBad == 0);

        // ── B 全表对拍：已实现实体的生命值 ──
        int hpChecked = 0, hpDiff = 0;
        StringBuilder bSb = new StringBuilder();
        for (String n : IMPLEMENTED) {
            double[] t = truth.get(n);
            if (t == null || Double.isNaN(t[0])) continue;
            if ("slime".equals(n) || "magma_cube".equals(n) || randomHp(n)) continue;
            MobEntity m = new MobEntity(0, n, 0, 200, 0);
            hpChecked++;
            if (Math.abs(m.maxHealth - t[0]) > 1e-6) {
                hpDiff++;
                if (bSb.length() < 240) bSb.append(n).append("=").append(fmt(m.maxHealth))
                        .append("(应").append(fmt(t[0])).append(") ");
            }
        }
        h.expect("★B 已实现实体生命值全对拍（" + hpChecked + " 项，排除史莱姆/马类随机）不一致 "
                + hpDiff + (hpDiff > 0 ? "：" + bSb : ""), hpChecked >= 30 && hpDiff == 0);

        // ── C 追踪范围：此前写死 16 ──
        int frChecked = 0, frDiff = 0, frNonDefault = 0;
        StringBuilder cSb = new StringBuilder();
        for (String n : IMPLEMENTED) {
            double[] t = truth.get(n);
            if (t == null || Double.isNaN(t[3])) continue;
            MobEntity m = new MobEntity(0, n, 0, 200, 0);
            frChecked++;
            if (t[3] != 16.0) frNonDefault++;
            if (Math.abs(m.followRange - t[3]) > 1e-6) {
                frDiff++;
                if (cSb.length() < 240) cSb.append(n).append("=").append(fmt(m.followRange))
                        .append("(应").append(fmt(t[3])).append(") ");
            }
        }
        h.expect("★C 追踪范围逐实体对齐（" + frChecked + " 项，其中 " + frNonDefault
                + " 项**不是** 16）不一致 " + frDiff + (frDiff > 0 ? "：" + cSb : ""),
                frChecked >= 30 && frDiff == 0 && frNonDefault >= 8);

        // ── D 移动速度：此前只有 4 个分支 ──
        int spChecked = 0, spDiff = 0;
        StringBuilder dSb = new StringBuilder();
        for (String n : IMPLEMENTED) {
            double[] t = truth.get(n);
            if (t == null || Double.isNaN(t[1]) || flying(n)) continue;
            MobEntity m = new MobEntity(0, n, 0, 200, 0);
            spChecked++;
            double want = t[1] * 0.78;                       // SPEED_SCALE
            if (Math.abs(m.baseMoveSpeed() - want) > 1e-6) {
                spDiff++;
                if (dSb.length() < 240) dSb.append(n).append("=")
                        .append(fmt(m.baseMoveSpeed())).append("(应").append(fmt(want)).append(") ");
            }
        }
        h.expect("★D 移动速度 = 原版 MOVEMENT_SPEED × 0.78（" + spChecked + " 项，飞行生物豁免）不一致 "
                + spDiff + (spDiff > 0 ? "：" + dSb : ""), spChecked >= 25 && spDiff == 0);

        // ── E 天生护甲属性 + 端到端减伤 ──
        double zArmor = -1, wArmor = -1;
        MobEntity z = new MobEntity(0, "zombie", 0, 200, 0);
        zArmor = z.totalArmor();
        MobEntity w = new MobEntity(0, "wither", 0, 200, 0);
        wArmor = w.totalArmor();
        h.expect("★E1 天生护甲：僵尸 " + fmt(zArmor) + "（应 2）、凋灵 " + fmt(wArmor) + "（应 4）",
                Math.abs(zArmor - 2.0) < 1e-6 && Math.abs(wArmor - 4.0) < 1e-6);

        // 原版 CombatRules：10 点伤害打僵尸(armor=2) ⇒ g=clamp(2-5, 0.4, 20)=0.4 ⇒ 10*(1-0.4/25)=9.84
        MobEntity z2 = new MobEntity(0, "zombie", 0, 200, 0);
        float before = z2.health;
        z2.damage(10.0f, "player");
        float lost = before - z2.health;
        h.expect("★E2 端到端减伤：10 点打僵尸实际掉 " + String.format("%.3f", lost)
                + "（原版 9.84；无护甲时为 10.000）", Math.abs(lost - 9.84f) < 0.02f);

        // 魔法来源不吃护甲
        MobEntity z3 = new MobEntity(0, "zombie", 0, 200, 0);
        float b3 = z3.health;
        z3.damage(10.0f, "magic");
        float lost3 = b3 - z3.health;
        h.expect("★E3 魔法伤害穿透护甲：掉 " + String.format("%.3f", lost3) + "（应 10.000）",
                Math.abs(lost3 - 10.0f) < 1e-3);

        // ── F 真值表规模自检（防导出漂移）──
        h.expect("★F 真值表规模：实体 " + truth.size() + " 个（应 92）", truth.size() == 92);

        h.report("#75 实体属性");
    }
}
