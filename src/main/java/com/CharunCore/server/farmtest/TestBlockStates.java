package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 方块表与原版**逐条**对齐（方块域审查 P0-1 的轴 ① state id + 轴 ② 属性表）。
 *
 * <h2>参考数据来源（独立、非自证）</h2>
 * {@code block/vanilla_blocks.txt} 由原版 jar harness
 * （{@code tmp-truth/harness/BlockStateIds.java}）导出：遍历
 * {@code Block.BLOCK_STATE_REGISTRY}（{@code dzq.k}，IdMapper），
 * 对每个 state 反查方块名并解析 {@code toString()}，聚合出：
 * <pre>
 *   B name min max default     每方块 state id 区间与默认态
 *   D name prop v1|v2|...      每属性值域（顺序即 state id 权重顺序）
 *   V name k=v,k2=v2           默认态各属性取值
 * </pre>
 *
 * <p>为什么不能用 {@code block/blocks.json} 自证：项目的方块表
 * （{@code BlockStateHelper}）本身就是从 PrismarineJS 的 minecraft-data 派生的，
 * 拿它当参照是**同源自证**。必须用原版 jar 独立导出。
 *
 * <p>枚举 {@code dzs}（Blocks）的静态字段会漏 24 个方块（copper_bars / copper_chain /
 * copper_lantern 及其氧化/打蜡变体，1.21.9+ 是**循环注册、无独立静态字段**）
 * ⇒ 只能遍历 BLOCK_STATE_REGISTRY，才得到正确的 1166。
 */
public final class TestBlockStates {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("方块表 vs 原版（state id + 属性表）");

        File f = new File("../block/vanilla_blocks.txt");
        if (!f.isFile()) f = new File("block/vanilla_blocks.txt");
        h.expect("自检: 原版方块表参考文件存在", f.isFile());
        if (!f.isFile()) { h.report("方块表"); h.removePlayers(); return; }

        int blocks = 0, maxId = -1;
        Map<String, Integer> def = new LinkedHashMap<>();
        Map<String, String> defVals = new LinkedHashMap<>();
        Map<String, List<String[]>> props = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                if (ln.startsWith("B ")) {
                    String[] p = ln.split(" ");
                    if (p.length < 5) continue;
                    blocks++;
                    def.put(p[1], Integer.parseInt(p[4]));
                    maxId = Math.max(maxId, Integer.parseInt(p[3]));
                } else if (ln.startsWith("D ")) {
                    String[] p = ln.split(" ", 4);
                    if (p.length < 4) continue;
                    props.computeIfAbsent(p[1], k -> new ArrayList<>()).add(new String[]{p[2], p[3]});
                } else if (ln.startsWith("V ")) {
                    String[] p = ln.split(" ", 3);
                    defVals.put(p[1], p.length > 2 ? p[2] : "");
                }
            }
        } catch (Exception e) {
            h.expect("读取参考表", false);
        }

        h.note("参考方块数 = " + blocks + "，最大 state id = " + maxId
            + "（总状态数应 = " + (maxId + 1) + "），有属性的方块 = " + props.size());

        // 轴 ① state id
        int defBad = 0, roundBad = 0;
        StringBuilder ex = new StringBuilder();
        for (Map.Entry<String, Integer> e : def.entrySet()) {
            String nm = e.getKey();
            int want = e.getValue();
            int ours = BlockStateHelper.getDefault(nm);
            if (ours != want) {
                defBad++;
                if (ex.length() < 240) ex.append(nm).append("(md=").append(want)
                    .append(" ours=").append(ours).append(") ");
            } else {
                String back = BlockStateHelper.getName(ours);
                if (back == null || !back.equals(nm)) {
                    roundBad++;
                    if (ex.length() < 240) ex.append("往返 ").append(nm).append("->").append(back).append(" ");
                }
            }
        }
        h.expect("★ 参考方块数 = 1166（与原版 jar 一致）", blocks == 1166);
        h.expect("★ 最大 state id = 29670 ⇒ 总状态数 29671", maxId == 29670);
        h.expect("★ 默认态 state id 全对齐（0 不一致）", defBad == 0);
        h.expect("★ getName(getDefault(name)) 往返一致（0 不一致）", roundBad == 0);

        // 轴 ② 属性表：名 / 顺序 / 值域（含顺序）/ 默认态取值
        int nameBad = 0, orderBad = 0, domBad = 0, dvBad = 0;
        StringBuilder exP = new StringBuilder();
        for (Map.Entry<String, List<String[]>> e : props.entrySet()) {
            String nm = e.getKey();
            List<BlockStateHelper.PropDef> ours = BlockStateHelper.propsOf(nm);
            if (ours == null) { nameBad++; continue; }
            List<String[]> md = e.getValue();
            Set<String> mdN = new LinkedHashSet<>(), ourN = new LinkedHashSet<>();
            for (String[] p : md) mdN.add(p[0]);
            for (BlockStateHelper.PropDef p : ours) ourN.add(p.name);
            if (!mdN.equals(ourN)) {
                nameBad++;
                if (exP.length() < 240) exP.append(nm).append(" 属性名 ").append(mdN)
                    .append("!=").append(ourN).append("; ");
                continue;
            }
            for (int i = 0; i < md.size(); i++) {
                if (!ours.get(i).name.equals(md.get(i)[0])) {
                    orderBad++;
                    if (exP.length() < 240) exP.append(nm).append(" 顺序@").append(i).append("; ");
                    break;
                }
                List<String> mv = Arrays.asList(md.get(i)[1].split("[|]"));
                if (!mv.equals(ours.get(i).values)) {
                    domBad++;
                    if (exP.length() < 240) exP.append(nm).append(".").append(md.get(i)[0])
                        .append(" 值域 ").append(mv).append("!=").append(ours.get(i).values).append("; ");
                }
            }
            // 默认态取值：逐属性与 V 行比对
            String vLine = defVals.get(nm);
            if (vLine != null && !vLine.isEmpty()) {
                int d = BlockStateHelper.getDefault(nm);
                for (String kv : vLine.split(",")) {
                    int eq = kv.indexOf('=');
                    if (eq <= 0) continue;
                    String k = kv.substring(0, eq).trim(), v = kv.substring(eq + 1).trim();
                    String oursV = BlockStateHelper.getProp(d, k);
                    if (!v.equals(oursV)) {
                        dvBad++;
                        if (exP.length() < 240) exP.append(nm).append(".").append(k)
                            .append(" 默认 ").append(v).append("!=").append(oursV).append("; ");
                    }
                }
            }
        }
        h.expect("★ 属性名集合全对齐（0 不一致）", nameBad == 0);
        h.expect("★ 属性声明顺序全对齐（0 不一致）", orderBad == 0);
        h.expect("★ 属性值域含顺序全对齐（0 不一致）", domBad == 0);
        h.expect("★ 默认态各属性取值全对齐（0 不一致）", dvBad == 0);
        if (ex.length() > 0) h.note("state id 不一致: " + ex);
        if (exP.length() > 0) h.note("属性表不一致: " + exP);

        h.report("方块表");
        h.removePlayers();
    }

    private TestBlockStates() {}
}
