package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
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
 * #81 回归：**击退抗性与攻击击退**。
 *
 * <p>★★★ 原版两个属性，项目一个都没接：
 * <ul>
 *   <li>`Attributes.KNOCKBACK_RESISTANCE` —— `LivingEntity.knockback` 里
 *       `strength *= 1 - 属性值`。铁傀儡/监守者 **1.0（纹丝不动）**、掠夺兽 0.75、
 *       疣猪兽/僵尸疣猪兽 0.6、鹦鹉螺 0.3；下界合金护甲每件 **+0.1**（全套 0.4）。</li>
 *   <li>`Attributes.ATTACK_KNOCKBACK` —— 生物攻击的击退基数
 *       （掠夺兽/监守者 **1.5**、疣猪兽/僵尸疣猪兽 1.0）。</li>
 * </ul>
 * <p>项目此前：属性包里 `knockback_resistance` 恒写 0，生物互打击退固定 `0.25`
 * ⇒ **空手能把铁傀儡打退 3 格**，所有生物击退手感一模一样。
 */
public final class TestKnockback {

    private static Map<String, double[]> loadEntityTruth() {
        Map<String, double[]> m = new HashMap<>();
        File f = new File("block/vanilla_entity_attr.txt");
        if (!f.isFile()) f = new File("../block/vanilla_entity_attr.txt");
        if (!f.isFile()) return m;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length != 4 || !"A".equals(q[0])) continue;
                if (!"knockback_resistance".equals(q[2]) && !"attack_knockback".equals(q[2])) continue;
                double[] row = m.get(q[1]);
                if (row == null) {
                    row = new double[]{Double.NaN, Double.NaN};
                    m.put(q[1], row);
                }
                if ("knockback_resistance".equals(q[2])) row[0] = Double.parseDouble(q[3]);
                else row[1] = Double.parseDouble(q[3]);
            }
        } catch (Exception ignored) { }
        return m;
    }

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#81 击退抗性 / 攻击击退");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 生物属性定点 ──
        String[][] cases = {
                {"iron_golem", "1.0", "0"},
                {"ravager", "0.75", "1.5"},
                {"hoglin", "0.6", "1.0"},
                {"zoglin", "0.6", "1.0"},
                {"zombie", "0", "0"},
                {"skeleton", "0", "0"},
        };
        int aBad = 0;
        StringBuilder aDet = new StringBuilder();
        for (String[] c : cases) {
            MobEntity m = new MobEntity(0, c[0], 0, 200, 0);
            double wantKr = Double.parseDouble(c[1]);
            double wantAk = Double.parseDouble(c[2]);
            if (Math.abs(m.knockbackResistance() - wantKr) > 1e-6
                    || Math.abs(m.attackKnockback - wantAk) > 1e-6) {
                aBad++;
                aDet.append(c[0]).append("(kr=").append(m.knockbackResistance())
                        .append(" 应").append(c[1]).append(", ak=").append(m.attackKnockback)
                        .append(" 应").append(c[2]).append(") ");
            }
        }
        h.expect("★A 生物击退属性 6 条（铁傀儡 kr=1.0 / 掠夺兽 0.75+ak1.5 / 疣猪兽 0.6+ak1.0）不符 "
                + aBad + (aBad > 0 ? "：" + aDet : ""), aBad == 0);

        // ── B 全表对拍（92 实体 × 2 属性）──
        Map<String, double[]> truth = loadEntityTruth();
        int bChecked = 0, bDiff = 0;
        StringBuilder bDet = new StringBuilder();
        for (Map.Entry<String, double[]> e : truth.entrySet()) {
            MobEntity m = new MobEntity(0, e.getKey(), 0, 200, 0);
            double wantKr = Double.isNaN(e.getValue()[0]) ? 0 : e.getValue()[0];
            double wantAk = Double.isNaN(e.getValue()[1]) ? 0 : e.getValue()[1];
            bChecked++;
            if (Math.abs(m.knockbackResistance() - wantKr) > 1e-6
                    || Math.abs(m.attackKnockback - wantAk) > 1e-6) {
                bDiff++;
                if (bDet.length() < 220) {
                    bDet.append(e.getKey()).append("(kr=").append(m.knockbackResistance())
                            .append("/").append(wantKr).append(" ak=").append(m.attackKnockback)
                            .append("/").append(wantAk).append(") ");
                }
            }
        }
        h.expect("★B 全表对拍（" + bChecked + " 个实体）不一致 " + bDiff
                + (bDiff > 0 ? "：" + bDet : ""), bChecked >= 90 && bDiff == 0);

        // ── C 物品侧：下界合金 4 件各 0.1 ──
        int cBad = 0;
        StringBuilder cDet = new StringBuilder();
        for (String it : new String[]{"netherite_helmet", "netherite_chestplate",
                "netherite_leggings", "netherite_boots"}) {
            double v = ItemCombat.knockbackResistance(it);
            if (Math.abs(v - 0.1) > 1e-6) {
                cBad++;
                cDet.append(it).append("=").append(v).append(" ");
            }
        }
        // 反例：钻石套没有击退抗性
        double diamond = ItemCombat.knockbackResistance("diamond_chestplate");
        h.expect("★C 物品击退抗性：下界合金 4 件各 0.1（不符 " + cBad + "），钻石胸甲 = "
                        + diamond + "（应 0）" + (cBad > 0 ? "：" + cDet : ""),
                cBad == 0 && Math.abs(diamond) < 1e-9);

        // ── D 玩家：全套下界合金 = 0.4；单件 = 0.1 ──
        NetworkHandler p = h.player();
        int[] armor = {
                BlockManager.getItemIdByName("netherite_helmet"),
                BlockManager.getItemIdByName("netherite_chestplate"),
                BlockManager.getItemIdByName("netherite_leggings"),
                BlockManager.getItemIdByName("netherite_boots"),
        };
        for (int i = 0; i < 4; i++) {
            p.data.inventoryIds[5 + i] = armor[i];
            p.data.inventoryCounts[5 + i] = 1;
        }
        double full = p.knockbackResistance();
        for (int i = 1; i < 4; i++) {
            p.data.inventoryIds[5 + i] = 0;
            p.data.inventoryCounts[5 + i] = 0;
        }
        double one = p.knockbackResistance();
        for (int i = 0; i < 4; i++) {
            p.data.inventoryIds[5 + i] = 0;
            p.data.inventoryCounts[5 + i] = 0;
        }
        h.expect("★D 玩家：全套下界合金 kr = " + String.format("%.2f", full) + "（应 0.40），"
                        + "单件 = " + String.format("%.2f", one) + "（应 0.10）",
                Math.abs(full - 0.4) < 1e-6 && Math.abs(one - 0.1) < 1e-6);

        // ── E 击退系数（1 - kr）：铁傀儡完全不动，僵尸全额 ──
        MobEntity golem = new MobEntity(0, "iron_golem", 0, 200, 0);
        MobEntity zom = new MobEntity(0, "zombie", 0, 200, 0);
        double golemKeep = 1.0 - golem.knockbackResistance();
        double zomKeep = 1.0 - zom.knockbackResistance();
        h.expect("★E 击退系数：铁傀儡 " + golemKeep + "（应 0 = 纹丝不动）、僵尸 "
                + zomKeep + "（应 1 = 全额）", golemKeep == 0.0 && zomKeep == 1.0);

        h.report("#81 击退抗性 / 攻击击退");
    }

    private TestKnockback() { }
}
