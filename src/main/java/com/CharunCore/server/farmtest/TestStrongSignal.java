package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import java.lang.reflect.Method;

/**
 * 方块域轴④d-2：**强充能**（`BlockState.getDirectSignal`）逐 state 与原版一致。
 *
 * <p>数据：`block/vanilla_signal.txt` 的**后 6 列**（`S &lt;id&gt; &lt;6×弱&gt; &lt;6×强&gt;`）。
 *
 * <p>★★★ **方向语义与弱信号相反**，这是本用例最容易搞错的地方：
 * <ul>
 *   <li>弱信号 `signalToState(state, d)`：`d` = **信号旅行方向**（源 → 接收方）；</li>
 *   <li>强信号 `strongSignalTo(state, d)`：`d` = **从被充能的方块指向电源**。</li>
 * </ul>
 * 依据：原版 `SignalGetter.getDirectSignalTo(pos)` 的字节码是
 * `getDirectSignal(pos.below(), DOWN)` / `(pos.above(), UP)` / `(pos.north(), NORTH)`…
 * —— 邻居位置与方向**成对同向**。物理校验：压力板/探测铁轨/幽匿感测体/讲台的强充能方向都是
 * **UP**，也就是"充它**下面**那块"（压力板充脚下那块，这是常识）✓；
 * 而中继器/观察者/绊线钩/避雷针是 **facing**。
 *
 * <p>#55 之前项目 `directSignalTo` 直接把**弱信号**当强信号用，于是：
 * `redstone_block` 会"强充能"邻居（原版 0）、拉杆/按钮/压力板强充能**六个方向**
 * （原版只充它依附的那一个）⇒ 旁路供电范围整体偏大，生电机器按原版接线反而不工作。
 */
public final class TestStrongSignal {

    /** {方块名, 属性名, 属性值, 唯一应有强输出的 dirIdx(-1=全 0), 期望等级} */
    private static final Object[][] CASES = {
            // 只弱不强
            {"redstone_block", null, null, -1, 0},
            {"target", "power", "9", -1, 0},
            {"daylight_detector", "power", "9", -1, 0},
            // 充"下面那块" → dirIdx = UP(1)
            {"oak_pressure_plate", "powered", "true", 1, 15},
            {"heavy_weighted_pressure_plate", "power", "7", 1, 7},
            {"detector_rail", "powered", "true", 1, 15},
            {"sculk_sensor", "power", "5", 1, 5},
            {"calibrated_sculk_sensor", "power", "4", 1, 4},
            {"lectern", "powered", "true", 1, 15},
            // 拉杆 face=floor → 依附下方 ⇒ dirIdx = UP(1)
            {"lever", "powered", "true", 1, 15},
            {"oak_button", "powered", "true", 1, 15},
            // 火把 → 只有 DOWN(0)
            {"redstone_torch", "lit", "true", 0, 15},
            {"redstone_wall_torch", "lit", "true", 0, 15},
            // 朝 facing → 用 facing=east ⇒ dirIdx = EAST(5)
            {"repeater", "powered", "true", 5, 15},
            {"observer", "powered", "true", 5, 15},
            {"lightning_rod", "powered", "true", 5, 15},
            {"tripwire_hook", "powered", "true", 5, 15},
    };

    /** 需要先把 facing 设成 east 的（否则方向对不上）。 */
    private static final java.util.Set<String> NEEDS_FACING = java.util.Set.of(
            "repeater", "observer", "lightning_rod", "tripwire_hook");

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#55 强充能（getDirectSignal）逐 state 与原版一致");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        Method m = reflect();

        // ── A 段：独立硬编码断言 ──
        int aChecked = 0, aBad = 0;
        StringBuilder aFirst = new StringBuilder();
        for (Object[] row : CASES) {
            String name = (String) row[0];
            int def = BlockStateHelper.getDefault(name);
            if (def <= 0) { aChecked++; aBad++; note(aFirst, name + " 不存在"); continue; }
            int st = def;
            if (NEEDS_FACING.contains(name)) {
                st = BlockStateHelper.withProp(st, "facing", "east");
            }
            // 拉杆/按钮默认是 face=wall（朝向随 facing），显式改成 floor 才测得到"充下面那块"
            if (name.equals("lever") || name.equals("oak_button")) {
                st = BlockStateHelper.withProp(st, "face", "floor");
            }
            if (row[1] != null) {
                st = BlockStateHelper.withProp(st, (String) row[1], (String) row[2]);
                if (!row[2].equals(BlockStateHelper.getProp(st, (String) row[1]))) {
                    aChecked++; aBad++;
                    note(aFirst, name + "." + row[1] + " 属性写不进去");
                    continue;
                }
            }
            int wantDir = (Integer) row[3];
            int want = (Integer) row[4];
            for (int d = 0; d < 6; d++) {
                aChecked++;
                int got = strong(m, st, d);
                int expect = (wantDir < 0 || d == wantDir) ? (wantDir < 0 ? 0 : want) : 0;
                if (got != expect) {
                    aBad++;
                    note(aFirst, name + " 方向" + d + " 期望" + expect + " 实际" + got);
                }
            }
        }
        h.expect("★A 硬编码断言（不读数据表）：核对 " + aChecked + " 项，不一致 " + aBad
                + (aBad > 0 ? " —— 首批: " + aFirst : ""), aChecked > 90 && aBad == 0);

        // ── B 段：逐 state 全表对拍后 6 列 ──
        int compared = 0, mismatch = 0, wireSkipped = 0;
        StringBuilder bFirst = new StringBuilder();
        java.io.File f = new java.io.File("block/vanilla_signal.txt");
        if (!f.isFile()) f = new java.io.File("../block/vanilla_signal.txt");
        if (f.isFile()) {
            try (java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(f),
                        java.nio.charset.StandardCharsets.UTF_8))) {
                String ln;
                while ((ln = r.readLine()) != null) {
                    String[] p = ln.trim().split("\\s+");
                    if (p.length != 14 || !"S".equals(p[0])) continue;
                    int id = Integer.parseInt(p[1]);
                    // ★ 粉不提供强充能（项目归零，原版靠 isRedstoneConductor 门控），
                    //   桩化世界的裸 `getDirectSignal` 会照抄弱信号 ⇒ 不可比，跳过。
                    if ("redstone_wire".equals(BlockStateHelper.getName(id))) { wireSkipped += 6; continue; }
                    for (int d = 0; d < 6; d++) {
                        int exp = Integer.parseInt(p[8 + d]);
                        int got = strong(m, id, d);
                        compared++;
                        if (got != exp) {
                            mismatch++;
                            if (bFirst.length() < 400) {
                                bFirst.append(BlockStateHelper.getName(id)).append('#').append(id)
                                      .append("@").append(d).append("(期望").append(exp)
                                      .append("实际").append(got).append(") ");
                            }
                        }
                    }
                }
            } catch (Exception e) {
                h.expect("★B 逐 state 对拍：读取失败 " + e.getMessage(), false);
            }
        }
        h.expect("★B 逐 state 对拍 getDirectSignal：实际比对 " + compared
                        + " 条（跳过粉 " + wireSkipped + " 条），不一致 " + mismatch
                        + (mismatch > 0 ? " —— 首批: " + bFirst : ""),
                compared > 160000 && mismatch == 0);

        // 点名：红石块/阳光传感器绝不能强充能（否则"红石块旁边一切都被强充能"）
        h.expect("★ 红石块/阳光传感器/靶子 不提供强充能",
                strong(m, BlockStateHelper.getDefault("redstone_block"), 0) == 0
                && strong(m, BlockStateHelper.withProp(
                        BlockStateHelper.getDefault("daylight_detector"), "power", "9"), 1) == 0
                && strong(m, BlockStateHelper.withProp(
                        BlockStateHelper.getDefault("target"), "power", "9"), 1) == 0);

        FarmHarness.teardownAll();
        h.report("#55 强充能");
    }

    private static Method reflect() {
        try {
            Method m = Class.forName("com.CharunCore.server.world.RedstoneEngine")
                    .getDeclaredMethod("strongSignalTo", int.class, int.class);
            m.setAccessible(true);
            return m;
        } catch (Exception e) {
            throw new RuntimeException("无法反射 strongSignalTo", e);
        }
    }

    private static int strong(Method m, int state, int dirIdx) {
        try { return (Integer) m.invoke(null, state, dirIdx); }
        catch (Exception e) { return -1; }
    }

    private static void note(StringBuilder sb, String s) {
        if (sb.length() < 400) sb.append(s).append("; ");
    }

    private TestStrongSignal() {}
}
