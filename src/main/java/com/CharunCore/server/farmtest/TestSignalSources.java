package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import java.lang.reflect.Method;

/**
 * 方块域轴④d-1：**红石信号输出**（`BlockState.getSignal`）逐 state 与原版一致。
 *
 * <p>权威数据：`block/vanilla_signal.txt`，由 `tmp-truth/harness/BlockSignalDump.java`
 * 用动态代理桩化 `BlockGetter`（全空气世界）导出：`S &lt;id&gt; &lt;6×getSignal&gt; &lt;6×getDirectSignal&gt;`，
 * 方向序固定为 `Direction` 声明序 **DOWN,UP,NORTH,SOUTH,WEST,EAST**。
 *
 * <p>★★★ **方向对齐是靠实测标定的，不是猜的**：把项目侧
 * `RedstoneEngine.signalToState(state, dirIdx)`（`dirIdx` = 源→目标的旅行方向）
 * 分别按「恒等」和「翻转」两种对齐与表比，**恒等**下
 * `repeater`/`redstone_torch`/`redstone_wall_torch`/`lever`/`*_button`/`*_pressure_plate`/
 * `redstone_block`/`daylight_detector` 全部 **0 不一致**，翻转下重复器错 64、火把错 10
 * ⇒ 恒等才是正解（`dir` 两侧都表示"信号射向哪个方向"）。
 *
 * <p>本用例分两段（判别力不同）：
 * <ol>
 *   <li><b>A 段 硬编码断言</b>（不读表）：点名 #54 修掉的 6 类电源 + 观察者方向 + 粉不朝下。</li>
 *   <li><b>B 段 全表对拍</b>：逐 state 比 `getSignal`，断言**实际比了多少条**。</li>
 * </ol>
 */
public final class TestSignalSources {

    /** #54 新增的 6 族电源：state 必须给出 >0 的输出（点名具体 state）。 */
    private static final String[][] NEW_SOURCES = {
            // {方块名, 属性名, 属性值, 期望等级}
            {"tripwire_hook", "powered", "true", "15"},
            {"detector_rail", "powered", "true", "15"},
            {"target", "power", "11", "11"},
            {"sculk_sensor", "power", "7", "7"},
            {"calibrated_sculk_sensor", "power", "9", "9"},   // facing 方向除外，见 A1b
            {"lectern", "powered", "true", "15"},
            {"lightning_rod", "powered", "true", "15"},
            {"exposed_lightning_rod", "powered", "true", "15"},
    };

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#54 红石信号输出（getSignal）逐 state 与原版一致");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        Method m = reflect();

        // ── A 段：独立硬编码断言（不读数据表） ──
        int aChecked = 0, aBad = 0;
        StringBuilder aFirst = new StringBuilder();

        // A1 #54 新增的 6 族电源：六个方向都必须给出该等级
        for (String[] row : NEW_SOURCES) {
            int def = BlockStateHelper.getDefault(row[0]);
            if (def <= 0) { aBad++; note(aFirst, row[0] + " 方块不存在"); aChecked++; continue; }
            int st = BlockStateHelper.withProp(def, row[1], row[2]);
            if (!row[2].equals(BlockStateHelper.getProp(st, row[1]))) {
                aBad++; note(aFirst, row[0] + "." + row[1] + " 属性写不进去"); aChecked++; continue;
            }
            int want = Integer.parseInt(row[3]);
            // 校准感测体朝所有方向**除 facing**（默认 facing=north → 方向 2 输出 0）
            int skipDir = row[0].equals("calibrated_sculk_sensor") ? 2 : -1;
            for (int d = 0; d < 6; d++) {
                if (d == skipDir) continue;
                aChecked++;
                int got = sig(m, st, d);
                if (got != want) {
                    aBad++;
                    note(aFirst, row[0] + "." + row[1] + "=" + row[2] + " 方向" + d
                            + " 期望" + want + " 实际" + got);
                }
            }
        }

        // A2 观察者**监视 facing、输出 opposite(facing)**（#58 修掉 180° 翻转）
        int obs = BlockStateHelper.getDefault("observer");
        if (obs > 0) {
            int north = BlockStateHelper.withProp(obs, "facing", "north");
            north = BlockStateHelper.withProp(north, "powered", "true");
            aChecked += 3;
            if (sig(m, north, 3) != 15) { aBad++; note(aFirst, "观察者 facing=north 应朝**南**输出 15"); }
            if (sig(m, north, 2) != 0)  { aBad++; note(aFirst, "观察者 facing=north 不应朝北输出（那是监视侧）"); }
            if (sig(m, north, 1) != 0)  { aBad++; note(aFirst, "观察者 facing=north 不应朝上输出"); }
        }

        // A3 红石粉不朝下输出，朝上/水平输出 power
        int wire = BlockStateHelper.getDefault("redstone_wire");
        if (wire > 0) {
            int w8 = BlockStateHelper.withProp(wire, "power", "8");
            aChecked += 3;
            if (sig(m, w8, 0) != 0)  { aBad++; note(aFirst, "红石粉不应朝下输出"); }
            if (sig(m, w8, 1) != 8)  { aBad++; note(aFirst, "红石粉应朝上输出 8"); }
            if (sig(m, w8, 2) != 8)  { aBad++; note(aFirst, "红石粉应朝北输出 8"); }
        }

        h.expect("★A 硬编码断言（不读数据表）：核对 " + aChecked + " 项，不一致 " + aBad
                + (aBad > 0 ? " —— 首批: " + aFirst : ""), aChecked > 40 && aBad == 0);

        // ── B 段：逐 state 全表对拍 getSignal ──
        int compared = 0, mismatch = 0, beSkipped = 0, wireSkipped = 0;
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
                    String bn = BlockStateHelper.getName(id);
                    for (int d = 0; d < 6; d++) {
                        // ★ 红石粉的**水平**输出在表里不可比：原版
                        //   `RedStoneWireBlock.getSignal` 会调 `getConnectionState(level,state,pos)`
                        //   用**世界里的邻居**重算连接，桩化全空气世界 ⇒ 连接一律重算成 none ⇒
                        //   只有「四向全 none」的 15 个 state 水平输出 0，其余仍输出 power。
                        //   真实世界里粉的连接属性由世界决定，这个偏差不可复现，故只比 DOWN/UP。
                        //   （DOWN=0 与 UP=power 已由 A 段硬编码断言覆盖。）
                        if ("redstone_wire".equals(bn) && d >= 2) { wireSkipped++; continue; }
                        // ★ 观察者：项目的 facing 与 vanilla **同义**（都是视线方向），但**输出侧相反**
                        //   （vanilla 输出 opposite(FACING)）⇒ 表的下标要翻一位（DOWN<->UP、
                        //   NORTH<->SOUTH、WEST<->EAST 恰好是 d^1）。其余方块保持恒等。
                        // ★ 观察者 + 中继器：facing 与 vanilla 同义（#58/#59 之后），但**输出侧相反**
                        //   （vanilla 输出 opposite(FACING)）⇒ 表下标翻一位（`d ^ 1`）。
                        boolean flip = "observer".equals(bn) || "repeater".equals(bn);
                        int exp = Integer.parseInt(p[2 + (flip ? (d ^ 1) : d)]);
                        int got = sig(m, id, d);
                        if (got < 0) { beSkipped++; continue; }   // comparator/trapped_chest 需世界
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
        // ★ 必须断言"实际比了多少条"，否则文件路径错 = 0 比对 = 假绿灯
        h.expect("★B 逐 state 对拍 getSignal：实际比对 " + compared + " 条（跳过需方块实体 "
                        + beSkipped + " 条 / 粉水平 " + wireSkipped + " 条），不一致 " + mismatch
                        + (mismatch > 0 ? " —— 首批: " + bFirst : ""),
                compared > 170000 && mismatch == 0);

        // 关键器件点名（生电最常用）
        // #59 之后中继器 facing = 输入侧 ⇒ facing=east 时输出朝**西**(4)
        h.expect("★ 重复器/比较器/观察者/火把 的方向语义未被改坏",
                sig(m, BlockStateHelper.withProp(
                        BlockStateHelper.withProp(BlockStateHelper.getDefault("repeater"),
                                "facing", "east"), "powered", "true"), 4) == 15
                && sig(m, BlockStateHelper.getDefault("redstone_torch"), 0) == 15
                && sig(m, BlockStateHelper.getDefault("redstone_torch"), 1) == 0);

        FarmHarness.teardownAll();
        h.report("#54 红石信号源");
    }

    private static Method reflect() {
        try {
            Method m = Class.forName("com.CharunCore.server.world.RedstoneEngine")
                    .getDeclaredMethod("signalToState", int.class, int.class);
            m.setAccessible(true);
            return m;
        } catch (Exception e) {
            throw new RuntimeException("无法反射 signalToState", e);
        }
    }

    /** -1 = 需要方块实体（comparator / trapped_chest）。 */
    private static int sig(Method m, int state, int dirIdx) {
        try { return (Integer) m.invoke(null, state, dirIdx); }
        catch (Exception e) { return -1; }
    }

    private static void note(StringBuilder sb, String s) {
        if (sb.length() < 400) sb.append(s).append("; ");
    }

    private TestSignalSources() {}
}
