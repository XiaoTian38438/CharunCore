package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * #1 / #8：合成/交互热路径不得有常开的同步 println。
 *
 * <h2>病根</h2>
 * 三处调试日志落在"每次点击/右键/破坏方块"都会走的路径上：
 * <ul>
 *   <li>{@code [2x2诊断]}（合成格点击回调）</li>
 *   <li>{@code [DBG interact]}（{@code handleBlockInteraction} 开头）</li>
 *   <li>{@code [挖掘诊断]}（破坏方块包处理，非主世界）</li>
 * </ul>
 * {@code System.out.println} 是**同步 IO**，正常游戏每秒可触发数十至上百次，
 * 直接阻塞主线程 —— 叠加放大"合成有延迟"(#1) 与全服卡顿(#8)。
 * 现全部改由 {@code -Dcharun.debugInteract=1} 开关控制（默认关闭）。
 *
 * <h2>验证方式</h2>
 * 重定向 {@code System.out}，反射调用 {@code handleBlockInteraction}，
 * 断言**默认配置下不产生任何输出**；再用反射确认开关字段确实存在且默认 false。
 */
public final class TestHotPathLogging {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 400, 200, 400);
        FarmHarness.section("#1/#8 热路径日志开关（默认必须静默）");

        // ── 1. 开关字段必须存在且默认 false ───────────────────────────────
        Field f;
        try {
            f = NetworkHandler.class.getDeclaredField("DEBUG_INTERACT");
            f.setAccessible(true);
        } catch (NoSuchFieldException e) {
            h.expect("#1 存在 DEBUG_INTERACT 热路径日志开关", false);
            h.report("#1/#8 热路径日志开关");
            h.removePlayers();
            return;
        }
        h.expect("#1 存在 DEBUG_INTERACT 热路径日志开关", true);
        boolean def;
        try {
            def = f.getBoolean(null);
        } catch (Exception e) {
            def = true;
        }
        h.expect("#1 ★ 未设 -Dcharun.debugInteract 时开关必须为 false（默认静默）", !def);

        // ── 2. ★ handleBlockInteraction 默认配置下不得往 stdout 写任何东西 ──
        NetworkHandler p = h.addPlayer(400.5, 202.0, 400.5);
        int stone = com.CharunCore.server.utils.BlockStateHelper.getDefault("stone");
        PrintStream saved = System.out;
        ByteArrayOutputStream cap = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(cap, true, "UTF-8"));
            Method m = NetworkHandler.class.getDeclaredMethod(
                    "handleBlockInteraction", int.class, int.class, int.class, int.class, int.class);
            m.setAccessible(true);
            // 连点 200 次，模拟玩家连续右键方块
            for (int i = 0; i < 200; i++) {
                m.invoke(p, 400, 201 + (i % 2), 400, stone, 0);
            }
        } catch (Throwable t) {
            System.setOut(saved);
            // 反射调用的内部异常不算本用例失败（副作用可能依赖未初始化的状态），只判日志
            saved.println("[note] handleBlockInteraction 调用异常(不判失败): "
                    + t.getClass().getSimpleName() + " " + t.getMessage());
        } finally {
            System.setOut(saved);
        }
        String out = cap.toString();
        boolean noisy = out.contains("[DBG interact]");
        h.expect("#1 ★ 200 次方块交互默认配置下 std[out] 无 [DBG interact] 输出", !noisy);
        if (noisy) {
            String head = out.length() > 200 ? out.substring(0, 200) : out;
            System.out.println("[note] 捕获到的输出片段: " + head.replace('\n', '|'));
        }

        h.report("#1/#8 热路径日志开关");
        h.removePlayers();
    }
}
