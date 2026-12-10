package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.light.LightEngine;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 方块域轴③b：**光照不透明度（lightBlock）逐 state 对拍**。
 *
 * <p>参考 {@code block/vanilla_light_block.txt}（原版 jar 导出，见
 * {@code tmp-truth/harness/BlockLightBlock.java}）：`L <stateId> <lightBlock> <canOcclude> <isSolidRender>`。
 * 项目侧对应 {@code LightEngine.opacity(stateId)}（数据源 `blocks.json` 的 `filterLight`）。
 *
 * <h2>★★★ 口径：必须按「行为等价」比，不能按裸值比</h2>
 * 项目的传播公式是
 * <pre>
 *   if (op &gt;= 15) continue;                       // 完全挡光
 *   if (sky &amp;&amp; 向下 &amp;&amp; level == 15 &amp;&amp; op == 0) new = 15;   // 竖直天空光不衰减
 *   else new = level - max(1, op);
 * </pre>
 * 原版 {@code LightEngine} 的公式形状相同，只是把 {@code op} 换成 {@code state.getLightBlock()}。
 * ⇒ 两者的**行为**只在这几处可区分：
 * <ul>
 *   <li>`op == 0` vs `lb == 0`（决定天空光竖直是否零衰减）</li>
 *   <li>`op >= 15` vs `lb >= 15`（决定是否完全挡光）</li>
 *   <li>1..14 区间内的具体数值</li>
 * </ul>
 * 裸值比较会把 `op=0 / lb=1`（墙、台阶等"非完整方块但不透天空光"）算成不一致，
 * 但它们在**方块光**上完全等价 ⇒ 必须先分类再判定。
 */
public final class ProbeLightBlock {

    public static void main(String[] args) throws Exception {
        BlockStateHelper.init();
        LightEngine.init();

        File f = new File("block/vanilla_light_block.txt");
        if (!f.isFile()) f = new File("../block/vanilla_light_block.txt");

        Map<Integer, int[]> van = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                if (!ln.startsWith("L ")) continue;
                String[] p = ln.split(" ");
                if (p.length < 5) continue;
                van.put(Integer.parseInt(p[1]), new int[]{
                    Integer.parseInt(p[2]), Integer.parseInt(p[3]), Integer.parseInt(p[4])});
            }
        }
        System.out.println("=== 光照不透明度对拍（参考 " + van.size() + " 个 state） ===");

        int checked = 0;
        Map<String, Integer> cls = new TreeMap<>();
        Map<String, long[]> byBlock = new TreeMap<>();     // name -> {严重数, 轻微数, 总数}
        Map<String, String> exSevere = new TreeMap<>();
        Map<String, String> exMinor = new TreeMap<>();

        for (Map.Entry<Integer, int[]> e : van.entrySet()) {
            int id = e.getKey();
            int lb = e.getValue()[0];
            if (lb < 0) continue;
            String nm = BlockStateHelper.getName(id);
            if (nm == null) continue;
            checked++;
            int op = LightEngine.opacity(id);
            long[] cnt = byBlock.computeIfAbsent(nm, k -> new long[3]);
            cnt[2]++;

            String kind;
            boolean severe;
            if (op == lb) {
                kind = "OK";
                severe = false;
            } else if (op == 0 && lb > 0) {
                kind = "D 我方透明/原版挡(天空光竖直会漏)";
                severe = false;
            } else if (op > 0 && lb == 0) {
                kind = "E 我方挡/原版透明";
                severe = true;
            } else if (op >= 15 && lb < 15) {
                kind = "F 我方完全挡光/原版可透";
                severe = true;
            } else if (op < 15 && lb >= 15) {
                kind = "G 我方可透/原版完全挡光";
                severe = true;
            } else {
                kind = "H 1..14 数值不同";
                severe = true;
            }
            cls.merge(kind, 1, Integer::sum);
            if (!"OK".equals(kind)) {
                if (severe) {
                    cnt[0]++;
                    if (!exSevere.containsKey(nm)) exSevere.put(nm, "state " + id + " op=" + op + " lb=" + lb + " [" + kind + "]");
                } else {
                    cnt[1]++;
                    if (!exMinor.containsKey(nm)) exMinor.put(nm, "state " + id + " op=" + op + " lb=" + lb);
                }
            }
        }

        int severeTotal = 0, minorTotal = 0;
        for (Map.Entry<String, Integer> e : cls.entrySet()) {
            System.out.println("  " + e.getKey() + " : " + e.getValue());
            if (e.getKey().startsWith("OK")) continue;
            if (e.getKey().startsWith("D")) minorTotal += e.getValue();
            else severeTotal += e.getValue();
        }
        System.out.println("比对 state 数 = " + checked);
        System.out.println("★★ 严重不一致 = " + severeTotal
            + String.format("（%.2f%%）", 100.0 * severeTotal / Math.max(1, checked)));
        System.out.println("★  轻微不一致（仅天空光竖直）= " + minorTotal
            + String.format("（%.2f%%）", 100.0 * minorTotal / Math.max(1, checked)));

        List<Map.Entry<String, long[]>> sev = new ArrayList<>();
        for (Map.Entry<String, long[]> e : byBlock.entrySet()) if (e.getValue()[0] > 0) sev.add(e);
        sev.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        System.out.println("--- 严重不一致的方块数 = " + sev.size() + "，前 25 ---");
        for (int i = 0; i < Math.min(25, sev.size()); i++) {
            Map.Entry<String, long[]> e = sev.get(i);
            System.out.println("   " + e.getKey() + " : " + e.getValue()[0] + " 严重 / "
                + e.getValue()[1] + " 轻微 / " + e.getValue()[2] + " 总   " + exSevere.get(e.getKey()));
        }
        System.out.flush();
        System.exit(0);
    }

    private ProbeLightBlock() {}
}
