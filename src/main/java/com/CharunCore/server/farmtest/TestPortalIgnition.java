package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.PortalShape;

/**
 * #23：下界门检测/激活逻辑不对。
 *
 * <h2>根因（反编译原版 {@code PortalShape}(混淆名 {@code fma}) 对照坐实，非推测）</h2>
 * 旧实现 {@code NetworkHandler#tryIgniteNetherPortal} 是"以火为中心向四周扫、门框必须完整"的
 * 自制算法，与原版有两处语义差异，正好对应玩家报告的两个症状：
 * <ol>
 *   <li><b>四角不放就失效</b> —— 旧算法把底行/顶行从 {@code minW-1} 扫到 {@code maxW+1}，
 *       <b>四个角也纳入必检</b>；而原版 {@code hasTopFrame} 只校验"宽度方向那一排"，
 *       左右立柱只校验高度方向，<b>四个角从不检查</b>（原版缺角照样开门）。</li>
 *   <li><b>只有内侧明火才行</b> —— 旧代码只在"右键点到的方块是黑曜石"时才尝试点燃；
 *       而原版是在 {@code BaseFireBlock#onPlace} 里<b>任何一次火方块被放下</b>
 *       （打火石 / 火焰弹 / <b>火焰蔓延</b> / 岩浆引燃）都检查一次门框。
 *       所以"橡木木板放在黑曜石边、火烧过去"在原版能开门，旧实现里不会。</li>
 * </ol>
 * 修复：新增原版语义的 {@link PortalShape}，并把 4 处放火点（打火石 / 火焰弹 /
 * {@code FluidEngine} 的两处蔓延）统一接到 {@code PortalShape.tryIgnite}。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 标准 4×5 门（内部 2×3）四角齐全 → 点燃，内部 6 格全是 {@code nether_portal}；</li>
 *   <li>★★ <b>缺四角</b>的门框同样点燃（旧实现在此失效）；</li>
 *   <li>★ 大门（内部 6×8）点燃；</li>
 *   <li>★ Z 轴门点燃且 {@code axis=z}；X 轴门 {@code axis=x}；</li>
 *   <li>★ 火落在门框<b>内部任意一格</b>（不只是内侧明火）都能点燃；
 *       —— 这是"火蔓延进来"的等价路径；</li>
 *   <li>★ 负面对照：缺立柱 / 内部被堵 / 太窄 / 太矮 / 过大 / 不在门框内 → 均<b>不</b>点燃；</li>
 *   <li>★ 已经点着的门（内部已有传送门方块）不会被重复点燃。</li>
 * </ol>
 * 红测：给 {@code PortalShape} 加回"四角必须放黑曜石"的限制 → 断言 2 及 5 中缺角场景打挂。
 */
public final class TestPortalIgnition {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#23 下界门点燃（原版 PortalShape 语义）");

        // ── 1. 标准门（四角齐全）────────────────────────────────────────────
        clearAndBuild(h, 4, 5, true, true);
        boolean lit = PortalShape.tryIgnite(h.dim, h.ox + 1, h.oy + 1, h.oz);
        h.expect("★ 标准 4×5 门（四角齐全）被点燃", lit);
        h.expect("★ 内部 2×3=6 格全部变成 nether_portal（实测 " + countPortal(h) + "）",
            countPortal(h) == 6);
        h.expect("★ X 轴门的内部方块 axis=x",
            axisAt(h, h.ox + 1, h.oy + 1, h.oz).equals("x"));

        // ── 2. ★★ 缺四角 ───────────────────────────────────────────────────
        clearAndBuild(h, 4, 5, true, false);
        lit = PortalShape.tryIgnite(h.dim, h.ox + 1, h.oy + 1, h.oz);
        h.expect("★★ 缺四角的门框同样能点燃（原版从不检查四角；旧实现在此失效）", lit);
        h.expect("★★ 缺角门内部仍填满 6 格（实测 " + countPortal(h) + "）", countPortal(h) == 6);

        // ── 3. 大门 ────────────────────────────────────────────────────────
        clearAndBuild(h, 8, 10, true, false);
        lit = PortalShape.tryIgnite(h.dim, h.ox + 3, h.oy + 1, h.oz);
        h.expect("★ 大门（内部 6×8）被点燃（实测 portal=" + countPortal(h) + "）", lit);
        h.expect("★ 大门内部 6×8=48 格填满（实测 " + countPortal(h) + "）", countPortal(h) == 48);

        // ── 4. Z 轴门 ──────────────────────────────────────────────────────
        clearAndBuild(h, 4, 5, false, false);
        lit = PortalShape.tryIgnite(h.dim, h.ox, h.oy + 1, h.oz + 1);
        h.expect("★ Z 轴门被点燃", lit);
        h.expect("★ Z 轴门的内部方块 axis=z（实测 " + axisAt(h, h.ox, h.oy + 1, h.oz + 1) + "）",
            axisAt(h, h.ox, h.oy + 1, h.oz + 1).equals("z"));

        // ── 5. 火落在门框内部任意一格都要能点燃（火蔓延路径）────────────────
        clearAndBuild(h, 5, 6, true, false);
        boolean all = true;
        StringBuilder sb = new StringBuilder();
        for (int ix = 1; ix <= 3; ix++) {
            for (int iy = 1; iy <= 4; iy++) {
                clearInterior(h, 5, 6, true);
                boolean ok = PortalShape.tryIgnite(h.dim, h.ox + ix, h.oy + iy, h.oz);
                if (!ok) { all = false; sb.append('(').append(ix).append(',').append(iy).append(')'); }
            }
        }
        h.expect("★ 火落在内部任意一格都能点燃（失败点：" + sb + "）", all);

        // 火不在最底行也要能点燃（火蔓延常常先烧到上层）
        clearAndBuild(h, 4, 6, true, false);
        h.expect("★ 火落在内部上层（非底行）也能点燃",
            PortalShape.tryIgnite(h.dim, h.ox + 1, h.oy + 3, h.oz));

        // ── 6. 负面对照 ────────────────────────────────────────────────────
        clearAndBuild(h, 4, 5, true, true);
        h.rawSet(h.ox + 3, h.oy + 2, h.oz, "air");   // 打掉右立柱中段（外框宽 4 → 立柱在 x=0 与 x=3）
        h.expect("★ 负面对照：右立柱缺一格 → 不点燃",
            !PortalShape.tryIgnite(h.dim, h.ox + 1, h.oy + 1, h.oz));

        clearAndBuild(h, 4, 5, true, true);
        h.rawSet(h.ox + 2, h.oy + 1, h.oz, "stone"); // 内部被堵
        h.expect("★ 负面对照：内部被实体方块堵住 → 不点燃",
            !PortalShape.tryIgnite(h.dim, h.ox + 1, h.oy + 1, h.oz));

        clearAndBuild(h, 3, 5, true, true);          // 内部宽 1 < 2
        h.expect("★ 负面对照：内部宽 1（<最小 2）→ 不点燃",
            !PortalShape.tryIgnite(h.dim, h.ox + 1, h.oy + 1, h.oz));

        clearAndBuild(h, 4, 4, true, true);          // 内部高 2 < 3
        h.expect("★ 负面对照：内部高 2（<最小 3）→ 不点燃",
            !PortalShape.tryIgnite(h.dim, h.ox + 1, h.oy + 1, h.oz));

        clearAndBuild(h, 24, 5, true, true);         // 内部宽 22 > 21
        h.expect("★ 负面对照：内部宽 22（>最大 21）→ 不点燃",
            !PortalShape.tryIgnite(h.dim, h.ox + 1, h.oy + 1, h.oz));

        clearAndBuild(h, 4, 5, true, true);
        h.expect("★ 负面对照：火在门框外（远离黑曜石）→ 不点燃",
            !PortalShape.tryIgnite(h.dim, h.ox + 12, h.oy + 1, h.oz));

        // ── 7. 已点着的门不会被重复点燃 ────────────────────────────────────
        clearAndBuild(h, 4, 5, true, true);
        PortalShape.tryIgnite(h.dim, h.ox + 1, h.oy + 1, h.oz);
        h.expect("★ 已点着的门（内部已全是传送门方块）不会被重复点燃（numPortalBlocks≠0）",
            !PortalShape.tryIgnite(h.dim, h.ox + 1, h.oy + 1, h.oz));

        // ── 8. 走 NetworkHandler 的委托链路（打火石/火焰弹最终调的那个方法）──
        clearAndBuild(h, 4, 5, true, false);
        NetworkHandler p = h.player;
        p.currentDim = h.dim;
        h.expect("★ NetworkHandler.tryIgniteNetherPortal 委托到 PortalShape 后同样点燃",
            invokeTryIgnite(p, h.ox + 1, h.oy + 1, h.oz));

        FarmHarness.teardownAll();
        h.report("#23 下界门点燃");
    }

    // ────────────────────────── 场景搭建 ──────────────────────────

    /**
     * 在测试场地原点搭一个门框：外框 {@code outerW}×{@code outerH}（沿 Y 高），厚度 1。
     * 内部尺寸 = {@code (outerW-2) × (outerH-2)}。
     *
     * @param xAxis   true = 宽度沿 X（门面朝南北）；false = 宽度沿 Z
     * @param corners 是否放上四个角（原版并不需要）
     */
    private static void clearAndBuild(FarmHarness h, int outerW, int outerH,
                                      boolean xAxis, boolean corners) {
        for (int i = 0; i < 30; i++) {
            for (int j = 0; j < 14; j++) {
                for (int k = 0; k < 4; k++) {
                    h.rawSet(h.ox + i, h.oy + j, h.oz + k, "air");
                }
            }
        }
        int w = xAxis ? outerW : 1;
        int d = xAxis ? 1 : outerW;
        for (int ix = 0; ix < w; ix++) {
            for (int iz = 0; iz < d; iz++) {
                for (int iy = 0; iy < outerH; iy++) {
                    boolean edgeY = (iy == 0 || iy == outerH - 1);
                    boolean edgeXZ = xAxis ? (ix == 0 || ix == w - 1) : (iz == 0 || iz == d - 1);
                    if (!edgeY && !edgeXZ) continue;                 // 内部
                    if (!edgeY && !edgeXZ) continue;
                    boolean corner = edgeY && edgeXZ;
                    if (!edgeY || !edgeXZ) {
                        h.rawSet(h.ox + ix, h.oy + iy, h.oz + iz, "obsidian");
                    } else if (corners) {
                        h.rawSet(h.ox + ix, h.oy + iy, h.oz + iz, "obsidian");
                    }
                }
            }
        }
    }

    private static void clearInterior(FarmHarness h, int outerW, int outerH, boolean xAxis) {
        int w = xAxis ? outerW : 1;
        int d = xAxis ? 1 : outerW;
        for (int ix = 0; ix < w; ix++) {
            for (int iz = 0; iz < d; iz++) {
                for (int iy = 0; iy < outerH; iy++) {
                    boolean edgeY = (iy == 0 || iy == outerH - 1);
                    boolean edgeXZ = xAxis ? (ix == 0 || ix == w - 1) : (iz == 0 || iz == d - 1);
                    if (!edgeY && !edgeXZ) h.rawSet(h.ox + ix, h.oy + iy, h.oz + iz, "air");
                }
            }
        }
    }

    private static int countPortal(FarmHarness h) {
        int n = 0;
        for (int i = -2; i < 30; i++)
            for (int j = -2; j < 16; j++)
                for (int k = -2; k < 6; k++)
                    if ("nether_portal".equals(h.name(h.ox + i, h.oy + j, h.oz + k))) n++;
        return n;
    }

    private static String axisAt(FarmHarness h, int x, int y, int z) {
        int st = h.state(x, y, z);
        String a = com.CharunCore.server.utils.BlockStateHelper.getProp(st, "axis");
        return a == null ? "" : a;
    }

    private static boolean invokeTryIgnite(NetworkHandler p, int x, int y, int z) {
        try {
            java.lang.reflect.Method m = NetworkHandler.class.getDeclaredMethod(
                "tryIgniteNetherPortal", int.class, int.class, int.class);
            m.setAccessible(true);
            return (Boolean) m.invoke(p, x, y, z);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 tryIgniteNetherPortal 失败", e);
        }
    }

    private TestPortalIgnition() {}
}
