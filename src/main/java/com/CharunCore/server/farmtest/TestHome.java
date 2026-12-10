package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.OpList;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/**
 * #87 回归：**Home 系统**（`/sethome` `/home` `/delhome`）。
 *
 * <p>★★★ 旧实现 `/home` 直接传送到**世界出生点**（`WorldManager.getSpawnPoint()`），
 * 不是玩家自己的家；`sethome`/`delhome` 在 `Permissions` 里登记了等级却**从未实现**
 * （`PlayerData` 也没有 home 字段）。
 *
 * <p>现在：`PlayerData{homeSet, homeX/Y/Z, homeDim}`（GSON 自动落盘）；
 * `/home` 读家坐标，跨维度时先 `teleportToDimension` 再落点。
 */
public final class TestHome {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#87 Home 系统");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        NetworkHandler p = h.player();
        // 假玩家默认不在 op 列表；`/home` 需要 Lv1
        OpList.addOp(p.username, 4);

        // ── A 默认没有家 ──
        boolean noHome = !p.data.homeSet;
        double sx = p.x, sy = p.y, sz = p.z;
        p.testRunCommand("home");
        boolean stayed = Math.abs(p.x - sx) < 1e-6 && Math.abs(p.y - sy) < 1e-6
                && Math.abs(p.z - sz) < 1e-6;
        h.expect("★A 未设置家时：homeSet=" + p.data.homeSet + "（应 false）、/home 不改变坐标 "
                + stayed, noHome && stayed);

        // ── B /sethome 记录当前坐标与维度 ──
        p.x = 10.5; p.y = 70.0; p.z = 20.5;
        p.currentDim = DimensionType.OVERWORLD;
        p.testRunCommand("sethome");
        boolean setOk = p.data.homeSet
                && Math.abs(p.data.homeX - 10.5) < 1e-6
                && Math.abs(p.data.homeY - 70.0) < 1e-6
                && Math.abs(p.data.homeZ - 20.5) < 1e-6
                && "minecraft:overworld".equals(p.data.homeDim);
        h.expect("★B /sethome 记录 (" + p.data.homeX + ", " + p.data.homeY + ", " + p.data.homeZ
                + ") 维度 " + p.data.homeDim + "（应 10.5/70.0/20.5 + overworld）", setOk);

        // ── C 走远后 /home 回到记录点（不是世界出生点）──
        p.x = 500.0; p.y = 80.0; p.z = -300.0;
        p.testRunCommand("home");
        boolean back = Math.abs(p.x - 10.5) < 1e-6 && Math.abs(p.y - 70.0) < 1e-6
                && Math.abs(p.z - 20.5) < 1e-6;
        h.expect("★C 走远后 /home 回到 (10.5, 70.0, 20.5)，实测 ("
                + p.x + ", " + p.y + ", " + p.z + ")", back);

        // ── D 在下界设置家，回主世界后 /home 能跨维度回去 ──
        p.currentDim = DimensionType.THE_NETHER;
        p.x = 3.5; p.y = 40.0; p.z = 7.5;
        p.testRunCommand("sethome");
        boolean netherSet = "minecraft:the_nether".equals(p.data.homeDim)
                && Math.abs(p.data.homeX - 3.5) < 1e-6;
        p.currentDim = DimensionType.OVERWORLD;
        p.x = 100.0; p.y = 65.0; p.z = 100.0;
        p.testRunCommand("home");
        boolean crossed = p.currentDim == DimensionType.THE_NETHER
                && Math.abs(p.x - 3.5) < 1e-6 && Math.abs(p.z - 7.5) < 1e-6;
        h.expect("★D 下界设家（" + netherSet + "）后回主世界 /home ⇒ 维度 " + p.currentDim
                + " 坐标 (" + p.x + ", " + p.z + ")（应 THE_NETHER / 3.5, 7.5）",
                netherSet && crossed);

        // ── E /delhome 之后不再传送 ──
        p.currentDim = DimensionType.OVERWORLD;
        p.x = 50.0; p.y = 65.0; p.z = 50.0;
        p.testRunCommand("delhome");
        boolean cleared = !p.data.homeSet;
        double bx = p.x, by = p.y, bz = p.z;
        p.testRunCommand("home");
        boolean stayed2 = Math.abs(p.x - bx) < 1e-6 && Math.abs(p.y - by) < 1e-6
                && Math.abs(p.z - bz) < 1e-6;
        h.expect("★E /delhome 后 homeSet=" + p.data.homeSet + "（应 false）、/home 不再传送 " + stayed2,
                cleared && stayed2);

        h.report("#87 Home 系统");
    }

    private TestHome() { }
}
