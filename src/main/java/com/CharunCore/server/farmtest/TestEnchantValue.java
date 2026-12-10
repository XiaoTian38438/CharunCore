package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.EnchantSystem;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * #71 回归：**逐物品附魔能力值**（`DataComponents.ENCHANTABLE` 的 `value`）。
 *
 * <p>★★★ 旧实现是名字前缀表（`iron_`=14、`golden_`=22…），与 #63 的耐久表同一类错误：
 * <ul>
 *   <li><b>护甲 ≠ 同材质工具</b>：铁护甲 **9**（不是 14）、金护甲 **25**（不是 22）；</li>
 *   <li><b>铜制工具/护甲完全没覆盖</b>：工具 **13**、护甲 **8**，旧实现回落 1；</li>
 *   <li><b>`mace` 15</b>、`shield`/`elytra` **0**（旧实现给 1）。</li>
 * </ul>
 * 附魔能力值直接决定附魔台 `power` 的随机上界 ⇒ 数值错会让"高级附魔出现率"整体偏移。
 *
 * <p>真值：`block/vanilla_item_enchant.txt`（jar 导出，1505 项 / 77 个非零）。
 */
public final class TestEnchantValue {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        h.section("#71 逐物品附魔能力值");

        // ── A 定点硬编码（不读表）：14 条覆盖"盔甲≠工具 / 铜 / mace / 0 值"四类 ──
        Object[][] fixed = {
                {"diamond_sword", 10}, {"diamond_pickaxe", 10}, {"diamond_helmet", 10},
                {"iron_sword", 14}, {"iron_helmet", 9},        // ★ 盔甲 ≠ 工具
                {"golden_sword", 22}, {"golden_boots", 25},    // ★ 金护甲比金工具高
                {"copper_sword", 13}, {"copper_helmet", 8},    // ★ 1.21 新增，旧实现给 1
                {"mace", 15},                                   // ★ 旧实现给 1
                {"wooden_axe", 15}, {"stone_hoe", 5},
                {"chainmail_leggings", 12}, {"turtle_helmet", 9},
                {"shield", 0}, {"elytra", 0},                   // ★ 旧实现给 1
                {"bow", 1}, {"fishing_rod", 1},
        };
        int bad = 0;
        StringBuilder bm = new StringBuilder();
        for (Object[] row : fixed) {
            String n = (String) row[0];
            int want = (Integer) row[1];
            int got = EnchantSystem.enchantabilityOf(n);
            if (got != want) {
                bad++;
                if (bm.length() < 260) bm.append(n).append(" 我方").append(got)
                        .append(" 原版").append(want).append("; ");
            }
        }
        h.expect("★A 定点 " + fixed.length + " 项附魔能力值（不符 " + bad + (bad > 0 ? "：" + bm : "") + "）",
                bad == 0);

        // ── B 全表 1505 项对拍 jar 真值 ──
        List<String[]> truth = readTruth();
        int cmp = 0, mismatch = 0;
        StringBuilder mm = new StringBuilder();
        for (String[] row : truth) {
            cmp++;
            int got = EnchantSystem.enchantabilityOf(row[0]);
            int want = Integer.parseInt(row[1]);
            if (got != want) {
                mismatch++;
                if (mm.length() < 300) mm.append(row[0]).append(" 我方").append(got)
                        .append(" 原版").append(want).append("; ");
            }
        }
        h.expect("★B 全表对拍：实际比对 " + cmp + " 项，不一致 " + mismatch
                        + (mismatch > 0 ? "：" + mm : ""),
                cmp == 1505 && mismatch == 0);

        // ── C 与旧前缀表的差集必须 = 1447（其中 72 项两边都 >0，是真实玩法差异）──
        int diff = 0, bothPositive = 0;
        for (String[] row : truth) {
            String n = row[0];
            int want = Integer.parseInt(row[1]);
            int legacy = EnchantSystem.legacyEnchantability(n);
            if (legacy != want) {
                diff++;
                if (legacy > 0 && want > 0) bothPositive++;
            }
        }
        h.expect("★C 与旧前缀表的差集 = 1447（实测 " + diff + "），其中两边都 >0 的 " + bothPositive
                        + " 项（应为 19：铁/金/铜/钻石/下界合金的**装备**，"
                        + "不含 iron_ingot/golden_apple 这类 want=0 的）—— 证明引擎真读了表",
                diff == 1447 && bothPositive == 19);

        h.report("#71 逐物品附魔能力值");
        FarmHarness.teardownAll();
    }

    /** 读 `block/vanilla_item_enchant.txt`：`E <id> <name> <value>`。 */
    private static List<String[]> readTruth() {
        List<String[]> out = new ArrayList<>();
        File f = new File("block/vanilla_item_enchant.txt");
        if (!f.isFile()) f = new File("../block/vanilla_item_enchant.txt");
        if (!f.isFile()) return out;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] p = ln.trim().split("\\s+");
                if (p.length == 4 && "E".equals(p[0])) out.add(new String[]{p[2], p[3]});
            }
        } catch (Exception ignored) {
            // 返回空表 ⇒ B/C 段会失败
        }
        return out;
    }

    private TestEnchantValue() {}
}
