package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;

/**
 * #89 回归：**控制台专属命令拦截 + `/spreadplayers`**。
 *
 * <p>★★★ `stop`/`end`/`shutdown`/`reloadplugins`/`rp` 只在 `ConsoleCommandHandler` 里实现，
 * `config` 两边都没有，但它们都登记在**玩家** `Permissions` 表里 ⇒ 玩家输入会先过 Lv4/Lv5
 * 校验、再落 `default` 报"未知命令"（既误导又浪费一次校验）。
 * 现在 `Permissions.isConsoleOnly()` 前置拦截，给明确提示。
 *
 * <p>`/spreadplayers` 原版是 Lv2：把目标随机撒在中心 `maxRange` 半径内，彼此至少 `minGap`。
 */
public final class TestConsoleCmd {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#89 控制台专属命令 / spreadplayers");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        NetworkHandler p = h.player();
        OpList.addOp(p.username, 4);

        // ── A 6 个控制台专属命令全部识别 ──
        String[] consoleOnly = {"stop", "end", "shutdown", "reloadplugins", "rp", "config"};
        int aBad = 0;
        StringBuilder aDet = new StringBuilder();
        for (String c : consoleOnly) {
            if (!Permissions.isConsoleOnly(c)) {
                aBad++;
                aDet.append(c).append(" ");
            }
        }
        h.expect("★A 6 个控制台专属命令识别（stop/end/shutdown/reloadplugins/rp/config）漏 "
                + aBad + (aBad > 0 ? "：" + aDet : ""), aBad == 0);

        // ── B 反例：普通命令不能被误判为控制台专属 ──
        int bBad = 0;
        StringBuilder bDet = new StringBuilder();
        for (String c : new String[]{"home", "tp", "give", "seed", "spreadplayers", "rename"}) {
            if (Permissions.isConsoleOnly(c)) {
                bBad++;
                bDet.append(c).append(" ");
            }
        }
        h.expect("★B 反例 6 条（home/tp/give/seed/spreadplayers/rename 不是控制台专属）误判 "
                + bBad + (bBad > 0 ? "：" + bDet : ""), bBad == 0);

        // ── C 玩家执行 /stop 不产生副作用（不再落到 default 的"未知命令"路径）──
        p.x = 7.5; p.y = 70.0; p.z = 9.5;
        double cx = p.x, cy = p.y, cz = p.z;
        boolean noCrash;
        try {
            p.testRunCommand("stop");
            p.testRunCommand("reloadplugins");
            p.testRunCommand("config");
            noCrash = true;
        } catch (Throwable t) {
            noCrash = false;
        }
        boolean unchanged = Math.abs(p.x - cx) < 1e-6 && Math.abs(p.y - cy) < 1e-6
                && Math.abs(p.z - cz) < 1e-6;
        h.expect("★C 玩家执行 /stop /reloadplugins /config：不抛异常 " + noCrash
                + "、坐标不变 " + unchanged, noCrash && unchanged);

        // ── D /spreadplayers 登记 Lv2 ──
        int lv = Permissions.requiredLevel("spreadplayers");
        h.expect("★D /spreadplayers = Lv" + lv + "（应 2，原版需要 OP）", lv == 2);

        // ── E /spreadplayers 把玩家撒进半径内 ──
        p.x = 500.0; p.y = 70.0; p.z = 500.0;
        p.testRunCommand("spreadplayers 0 0 5 20");
        double dist = Math.hypot(p.x - 0, p.z - 0);
        h.expect("★E /spreadplayers 0 0 5 20 后位置 (" + (int) p.x + ", " + (int) p.z
                        + ")，距中心 " + String.format("%.2f", dist) + "（应 ≤ 20 且已被移动）",
                dist <= 20.0 + 1e-6 && dist > 1e-6);

        // ── F 参数非法 ⇒ 不传送 ──
        p.x = 300.0; p.y = 70.0; p.z = 300.0;
        double fx = p.x, fz = p.z;
        p.testRunCommand("spreadplayers abc def 5 20");
        boolean stayed = Math.abs(p.x - fx) < 1e-6 && Math.abs(p.z - fz) < 1e-6;
        h.expect("★F 非法参数 /spreadplayers abc def 5 20 ⇒ 不传送 " + stayed, stayed);

        h.report("#89 控制台命令 / spreadplayers");
    }

    private TestConsoleCmd() { }
}
