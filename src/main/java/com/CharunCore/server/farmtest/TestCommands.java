package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.utils.BlockStateHelper;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * #86 回归：**命令权限等级**。
 *
 * <p>★★★ 项目 `Permissions.requiredLevel(cmd)` 对**未登记**的命令一律返回 **Lv4**。
 * 而 `handleCommand` 的 switch 里已经实现、却没登记到表里的有 **12 个**：
 * <ul>
 *   <li>`/tpa` `/tpaccept` `/tpdeny` `/tpahere` —— 玩家互传，普通玩家**完全用不了**；</li>
 *   <li>`/experience` 要 Lv4 而 `/xp` 只要 Lv2（**同一个命令的两个名字权限不同**）；</li>
 *   <li>`/ec` `/ops` `/speed` `/clearitems` `/killitems` `/removeitems` `/tp`。</li>
 * </ul>
 * <p>另有 `/seed` 定成 **Lv0**（原版 Lv2）⇒ 任何玩家都能看世界种子。
 *
 * <p>真值：`block/vanilla_commands.txt`（**91** 个原版命令，`C &lt;cmd&gt; &lt;level&gt; &lt;class&gt;`，
 * 等级由 `Commands`(`ee`) 的权限谓词常量反推：`ee.b`=0、`c..f`=1..4）。
 */
public final class TestCommands {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#86 命令权限等级");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 曾经漏登记的 12 个命令：等级必须正确（不能是默认 4）──
        Object[][] aCases = {
                {"tpa", 0}, {"tpaccept", 0}, {"tpdeny", 0}, {"tpahere", 0},
                {"experience", 2}, {"tp", 2},
                {"ec", 1}, {"ops", 1},
                {"speed", 2}, {"clearitems", 2}, {"killitems", 2}, {"removeitems", 2},
        };
        int aBad = 0;
        StringBuilder aDet = new StringBuilder();
        for (Object[] c : aCases) {
            String cmd = (String) c[0];
            int want = (Integer) c[1];
            int got = Permissions.requiredLevel(cmd);
            if (got != want) {
                aBad++;
                aDet.append(cmd).append("=Lv").append(got).append("(应").append(want).append(") ");
            }
        }
        h.expect("★A 12 个漏登记命令等级（tpa/tpaccept/tpdeny/tpahere=0、experience=2、ec=1…）不符 "
                + aBad + (aBad > 0 ? "：" + aDet : ""), aBad == 0);

        // ── B 默认值不能改坏：完全未知的命令仍是 Lv4 ──
        int unknown = Permissions.requiredLevel("definitely_not_a_command");
        h.expect("★B 未登记命令仍默认 Lv4（实测 " + unknown + "）—— 防止把默认值改成 0",
                unknown == 4);

        // ── C /seed 原版 Lv2（需要 OP），不能是 0 ──
        int seed = Permissions.requiredLevel("seed");
        h.expect("★C /seed = Lv" + seed + "（应 2；原版需要 OP，Lv0 等于任何人能看种子）",
                seed == 2);

        // ── D 原版命令表规模 + 覆盖率统计 ──
        Map<String, Integer> vanilla = new HashMap<>();
        int unknownLv = 0;
        File f = new File("block/vanilla_commands.txt");
        if (!f.isFile()) f = new File("../block/vanilla_commands.txt");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length < 4 || !"C".equals(q[0])) continue;
                if ("?".equals(q[2])) {
                    unknownLv++;
                    vanilla.put(q[1], -1);
                } else {
                    vanilla.put(q[1], Integer.parseInt(q[2]));
                }
            }
        } catch (Exception e) {
            h.expect("★D 读取原版命令表失败：" + e, false);
            h.report("#86 命令权限");
            return;
        }
        int known = 0;
        for (String c : vanilla.keySet()) if (Permissions.knows(c)) known++;
        h.expect("★D 原版命令表 " + vanilla.size() + " 条（应 91，其中等级未解析 " + unknownLv
                + " 条），项目已登记 " + known + " 条", vanilla.size() == 91);

        // ── E 已登记的原版命令里，等级分布要合理（至少不是全 4）──
        int lv2 = 0, lv3 = 0, lv4 = 0;
        for (Map.Entry<String, Integer> e : vanilla.entrySet()) {
            if (!Permissions.knows(e.getKey())) continue;
            int lv = Permissions.requiredLevel(e.getKey());
            if (lv == 2) lv2++;
            else if (lv == 3) lv3++;
            else if (lv == 4) lv4++;
        }
        h.expect("★E 已登记原版命令的等级分布：Lv2 " + lv2 + " / Lv3 " + lv3 + " / Lv4 " + lv4
                + "（原版对应 2/3/4 级）", lv2 + lv3 + lv4 >= 30 && lv2 >= 15);

        h.report("#86 命令权限");
    }

    private TestCommands() { }
}
