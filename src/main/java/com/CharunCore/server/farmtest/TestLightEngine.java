package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.light.LightEngine;

/**
 * Bug40: 火把只亮一格 —— 掩码修好了，源格覆写是否有问题。
 *
 * <p>清单称修复含两半：① `ChunkEncoder.writeLightData` 掩码错位（已修）；
 * ② "applyBlockLight 源格 Math.max 残留亮级"。报告核查发现代码里**没有** Math.max，
 * 但判断"实际不一定是错的"。
 *
 * <p>本用例用**实测**回答这个问题：在真实世界里放光源、读光照。
 *
 * <p>反编译原版 {@code BlockLightEngine}（混淆名 {@code fkj}）的 {@code checkNode}：
 * <pre>
 *   if (emission &lt; currentLight) {
 *       storage.setLightValue(pos, 0);      // 先归零
 *       enqueueDecrease(pos, pack(currentLight));
 *   } else {
 *       enqueueIncrease(pos, c);
 *   }
 *   if (emission &gt; 0) enqueueIncrease(pos, pack(emission));
 * </pre>
 * 即原版也是"归零 → 重算"，而非 `Math.max(cur, emission)` 简单取大。
 * 项目 `applyBlockLight` 的 `cur > newEm` 分支与之**语义一致**：
 * 归零后由 `unpropagate` 回收旧光、`propagate` 用邻居更高的光重新点亮该格。
 * 所以关键在于验证"邻居更高的光能否恢复该格"。
 */
public final class TestLightEngine {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("光照引擎: 光源传播与残留亮级(Bug40)");

        h.buildArena(16, 8, "stone");
        int ox = h.ox, oy = h.oy, oz = h.oz;

        h.expect("初始场地无方块光", bl(h, ox, oy, oz) == 0);

        // ── A. 基础传播: 火把不是"只亮一格" ──
        h.set(ox, oy, oz, "torch");
        h.expect("火把发光值 = 14", LightEngine.emission(h.stateOf("torch")) == 14);
        h.expect("源格 = 14", bl(h, ox, oy, oz) == 14);
        h.expect("相邻 +1 = 13", bl(h, ox + 1, oy, oz) == 13);
        h.expect("相邻 +2 = 12", bl(h, ox + 2, oy, oz) == 12);
        h.expect("相邻 +5 = 9", bl(h, ox + 5, oy, oz) == 9);
        h.expect("向上 +3 = 11", bl(h, ox, oy + 3, oz) == 11);
        h.expect("14 格外衰减到 0", bl(h, ox + 14, oy, oz) == 0);

        // 标题直击: 火把照亮的格子数必须远多于 1
        int lit = 0;
        for (int dx = -14; dx <= 14; dx++)
            for (int dz = -14; dz <= 14; dz++)
                for (int dy = -1; dy <= 8; dy++)
                    if (bl(h, ox + dx, oy + dy, oz + dz) > 0) lit++;
        h.expect("火把照亮远多于一格(实测 " + lit + " 格)", lit > 100);

        // ── B. 双火把重叠: 取最大值 ──
        h.set(ox + 10, oy, oz, "torch");
        h.expect("第二火把源格 = 14", bl(h, ox + 10, oy, oz) == 14);
        h.expect("两火把中点(各距5) = 9", bl(h, ox + 5, oy, oz) == 9);

        // ── C. 移除一个火把: 只剩另一个的光 ──
        h.set(ox, oy, oz, "air");
        h.expect("移除后源格只剩远处火把的光(距离10 -> 4)",
                bl(h, ox, oy, oz) == 4);
        h.expect("移除后 +2 格只剩远处火把的光(距离8 -> 6)",
                bl(h, ox + 2, oy, oz) == 6);
        h.expect("远处火把不受影响 = 14", bl(h, ox + 10, oy, oz) == 14);
        h.expect("远处火把 +1 = 13", bl(h, ox + 11, oy, oz) == 13);

        // 清场
        h.set(ox + 10, oy, oz, "air");
        h.expect("清场后 +2 格归零", bl(h, ox + 2, oy, oz) == 0);

        // ── D. ★ 核心: 低发光源放在高亮格上, 不得压低残留亮级 ──
        // 这正是清单说的"源格 Math.max 残留亮级"要保的行为。
        h.set(ox, oy, oz, "torch");                  // 14
        h.expect("火把 +3 = 11", bl(h, ox + 3, oy, oz) == 11);
        h.set(ox + 3, oy, oz, "soul_torch");         // emission 10 < 11
        h.expect("灵魂火把发光值 = 10",
                LightEngine.emission(h.stateOf("soul_torch")) == 10);
        h.expect("★ 低发光源放在 11 亮格: 保留 11 而非被压到 10",
                bl(h, ox + 3, oy, oz) == 11);
        h.expect("残留亮级继续外传: +4 = 10", bl(h, ox + 4, oy, oz) == 10);

        // 移走低发光源 -> 恢复火把的光
        h.set(ox + 3, oy, oz, "air");
        h.expect("移走低发光源后 +3 恢复 11", bl(h, ox + 3, oy, oz) == 11);

        // ── E. 反向: 低发光源被高发光源覆盖 -> 取高值 ──
        h.set(ox + 6, oy, oz, "soul_torch");         // 10
        h.expect("灵魂火把源格 = 10", bl(h, ox + 6, oy, oz) == 10);
        h.set(ox + 6, oy, oz, "glowstone");          // 15
        h.expect("换成荧石后源格 = 15", bl(h, ox + 6, oy, oz) == 15);
        h.expect("荧石 +1 = 14", bl(h, ox + 7, oy, oz) == 14);

        // ── F. 方块光与天光互不干扰 ──
        int skyAtTorch = LightEngine.skyLight(h.dim, ox, oy, oz);
        h.set(ox, oy, oz, "air");
        int skyAfter = LightEngine.skyLight(h.dim, ox, oy, oz);
        h.expect("移除火把不改变天光(方块光与天光相互独立)",
                skyAtTorch == skyAfter);

        h.report("光照引擎 LightEngine");
        h.removePlayers();
    }

    private static int bl(FarmHarness h, int x, int y, int z) {
        return LightEngine.blockLight(h.dim, x, y, z);
    }
}