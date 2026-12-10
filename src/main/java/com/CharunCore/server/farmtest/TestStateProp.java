package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.BlockStateHelper.BlockData;
import com.CharunCore.server.utils.BlockStateHelper.PropDef;

import java.util.List;
import java.util.Map;

/**
 * 【P1-14 性能】`BlockStateHelper.getProp/withProp` 去掉 Map 之后的**全枚举等价性**验证。
 *
 * <p>旧实现：{@code parseState(stateId)} 建 {@code LinkedHashMap} → {@code get}/{@code put}
 * → {@code computeState}。新实现：直接用 stride 算下标、零分配。
 *
 * <p>★★ 这里走**全枚举差集**（A5：近似谓词当代理 = 系统性 bug 源）：
 * 对**全部 29671 个 state × 每个属性 × 每个取值**逐条对比新旧两条路径，
 * 并断言"实际比了多少条"，避免路径写错导致 0 比对假绿灯。
 */
public final class TestStateProp {

    public static void run() {
        FarmHarness h = new FarmHarness(
                com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        BlockStateHelper.init();

        int maxState = -1;
        java.util.Set<String> names = new java.util.HashSet<>();
        for (int i = 0; i < 40000; i++) {
            BlockData d = BlockStateHelper.getByState(i);
            if (d != null) { names.add(d.name); if (d.maxStateId > maxState) maxState = d.maxStateId; }
        }
        int blocks = names.size();

        long getCmp = 0, withCmp = 0, badGet = 0, badWith = 0, badUnknown = 0;
        long statesSeen = 0;
        String firstBad = null;

        for (int sid = 0; sid <= maxState; sid++) {
            BlockData d = BlockStateHelper.getByState(sid);
            if (d == null || sid < d.minStateId || sid > d.maxStateId) continue;
            statesSeen++;
            List<PropDef> props = d.props;

            // ① getProp 全属性
            for (PropDef p : props) {
                String oldV = d.parseState(sid).get(p.name);
                String newV = BlockStateHelper.getProp(sid, p.name);
                getCmp++;
                if (oldV == null ? newV != null : !oldV.equals(newV)) {
                    badGet++;
                    if (firstBad == null) {
                        firstBad = "getProp " + d.name + " state=" + sid + " " + p.name
                                + " 旧=" + oldV + " 新=" + newV;
                    }
                }
            }

            // ② withProp 全属性 × 全取值（含非法值）
            for (PropDef p : props) {
                for (String v : p.values) {
                    Map<String, String> m = d.parseState(sid);
                    m.put(p.name, v);
                    int oldS = d.computeState(m);
                    int newS = BlockStateHelper.withProp(sid, p.name, v);
                    withCmp++;
                    if (oldS != newS) {
                        badWith++;
                        if (firstBad == null) {
                            firstBad = "withProp " + d.name + " state=" + sid + " "
                                    + p.name + "=" + v + " 旧=" + oldS + " 新=" + newS;
                        }
                    }
                }
                // 非法值：旧实现 idx<0 → values[0]
                int oldS = d.computeState(withEntry(d.parseState(sid), p.name, "___no_such_value___"));
                int newS = BlockStateHelper.withProp(sid, p.name, "___no_such_value___");
                withCmp++;
                if (oldS != newS) {
                    badWith++;
                    if (firstBad == null) {
                        firstBad = "withProp(非法值) " + d.name + " state=" + sid + " " + p.name;
                    }
                }
            }

            // ③ 不存在的属性名 ⇒ 状态不变 / getProp 返回 null
            int sameSid = BlockStateHelper.withProp(sid, "___no_such_prop___", "x");
            if (sameSid != sid || BlockStateHelper.getProp(sid, "___no_such_prop___") != null) badUnknown++;
        }

        h.expect("★A 枚举覆盖：方块 " + blocks + " 个 / state " + statesSeen
                + " 个（应 = 29671 且 > 0）", blocks == 1166 && statesSeen == 29671);
        h.expect("★B getProp 全枚举比对 " + getCmp + " 条，不一致 " + badGet
                + "（应 > 50000 且 0 不一致）", getCmp > 50_000 && badGet == 0);
        h.expect("★C withProp 全枚举比对 " + withCmp + " 条，不一致 " + badWith
                + "（应 > 100000 且 0 不一致）", withCmp > 100_000 && badWith == 0);
        h.expect("★D 未知属性名：状态不变且 getProp=null（违例 " + badUnknown + "）", badUnknown == 0);
        if (firstBad != null) System.out.println("[首个不一致] " + firstBad);

        h.report("P1-14 状态属性零分配化");
    }

    private static Map<String, String> withEntry(Map<String, String> m, String k, String v) {
        m.put(k, v);
        return m;
    }

    private TestStateProp() { }
}
