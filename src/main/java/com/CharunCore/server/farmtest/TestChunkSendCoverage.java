package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * #25 续：区块"成片永久透明"（2026-10-18 实机截图）。
 *
 * <h2>两个真因</h2>
 * <ol>
 *   <li><b>视距枚举 off-by-one</b>：`sendInitialChunks` 用
 *       {@code int dx = (d <= radius) ? -d : d - radius - 1;} 扫 dx，
 *       d=r+1 时又得到 0（重复中心列），且最大值只到 r-1
 *       ⇒ <b>`dx = +r` 那一整列（2r+1 个区块）永远不入队</b>
 *       → 某个方向上整条视距透明。</li>
 *   <li><b>`loadedChunks` 提前标记</b>：IO 线程里就 `loadedChunks.add(key)`，
 *       而发包任务只是 `ctx.executor().execute(...)` 排到 event loop；
 *       发包时若 `batch` 还空就 `return`（一个都不发）——这些区块已被标记 loaded，
 *       `updateViewCentre` 也不再补发 ⇒ <b>永久透明</b>。</li>
 * </ol>
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 偏移数量 = (2r+1)²-1（不多不少）；</li>
 *   <li>★ 四至 (r,0)/(0,r)/(-r,0)/(0,-r) 都在；</li>
 *   <li>★ 无重复、且覆盖全部 dx,dz ∈ [-r,r]；</li>
 *   <li>★ 按距离升序（近处先发）。</li>
 * </ol>
 *
 * <p>红测：把 {@code viewOffsets} 换回旧的 `d - radius - 1` 写法 ⇒
 * 数量变成 (2r+1)²-(2r+1)，四至里的 (r,0) 缺失。
 */
public final class TestChunkSendCoverage {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#25 视距区块覆盖完整（成片透明修复）");

        for (int r : new int[]{2, 4, 8}) {
            List<int[]> offs = NetworkHandler.viewOffsets(r);
            int expect = (2 * r + 1) * (2 * r + 1) - 1;
            h.expect("★ r=" + r + " 偏移数量 = (2r+1)²-1（实测 " + offs.size()
                + "，期望 " + expect + "）", offs.size() == expect);

            Set<Long> seen = new HashSet<>();
            boolean dup = false, oob = false;
            for (int[] o : offs) {
                if (!seen.add((long) o[0] << 32 | (o[1] & 0xFFFFFFFFL))) dup = true;
                if (Math.abs(o[0]) > r || Math.abs(o[1]) > r) oob = true;
            }
            h.expect("★ r=" + r + " 无重复偏移", !dup);
            h.expect("★ r=" + r + " 全部落在 [-r,r] 内", !oob);
            h.expect("★ r=" + r + " 覆盖全部 (2r+1)²-1 个格子",
                seen.size() == expect);

            // 四至：旧实现在这里会漏 (r,0)
            h.expect("★ r=" + r + " 含 (r,0) —— 旧 off-by-one 漏的就是这一列",
                seen.contains((long) r << 32));
            h.expect("★ r=" + r + " 含 (-r,0)",
                seen.contains(((long) (-r) << 32) | 0xFFFFFFFFL));
            h.expect("★ r=" + r + " 含 (0,r)", seen.contains((long) r));
            h.expect("★ r=" + r + " 含 (0,-r)", seen.contains((-r) & 0xFFFFFFFFL));
        }

        // 距离升序：第一个必须是距离 1
        List<int[]> o4 = NetworkHandler.viewOffsets(4);
        int firstD = o4.get(0)[0] * o4.get(0)[0] + o4.get(0)[1] * o4.get(0)[1];
        h.expect("★ 按距离升序（首项距离平方 = 1，实测 " + firstD + "）", firstD == 1);
        boolean sorted = true;
        for (int i = 1; i < o4.size(); i++) {
            int p = o4.get(i - 1)[0] * o4.get(i - 1)[0] + o4.get(i - 1)[1] * o4.get(i - 1)[1];
            int c = o4.get(i)[0] * o4.get(i)[0] + o4.get(i)[1] * o4.get(i)[1];
            if (c < p) { sorted = false; break; }
        }
        h.expect("★ 整体非降序（近处先发）", sorted);

        h.report("#25 视距区块覆盖");
    }

    private TestChunkSendCoverage() {}
}
