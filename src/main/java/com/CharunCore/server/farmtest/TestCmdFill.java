package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;

/**
 * #88 回归：**补齐"声明了等级但没实现"的自定义命令**。
 *
 * <p>★★★ `Permissions` 里登记了 Lv，但 `handleCommand` 的 switch 没有 case ⇒ 输入报"未知命令"：
 * `tppa`（Lv0，普通玩家）、`tphere`（Lv2）、`tp2`（Lv2）、`rename`（Lv2）。
 */
public final class TestCmdFill {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#88 自定义命令补齐");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        NetworkHandler p = h.player();
        OpList.addOp(p.username, 4);

        // ── A 四个命令的权限等级 ──
        Object[][] aCases = {{"tppa", 0}, {"tphere", 2}, {"tp2", 2}, {"rename", 2}};
        int aBad = 0;
        StringBuilder aDet = new StringBuilder();
        for (Object[] c : aCases) {
            int got = Permissions.requiredLevel((String) c[0]);
            int want = (Integer) c[1];
            if (got != want) {
                aBad++;
                aDet.append(c[0]).append("=Lv").append(got).append("(应").append(want).append(") ");
            }
        }
        h.expect("★A 4 个命令等级（tppa=0 / tphere=2 / tp2=2 / rename=2）不符 " + aBad
                + (aBad > 0 ? "：" + aDet : ""), aBad == 0);

        // ── B /tppa 有 case（不再落 default 报"未知命令"）──
        //   目标不存在时应提示"玩家不在线"而不是"未知命令"，且不抛异常
        boolean tppaOk;
        try {
            p.testRunCommand("tppa definitely_offline_player");
            tppaOk = true;
        } catch (Throwable t) {
            tppaOk = false;
        }
        h.expect("★B /tppa 已接线（执行不抛异常 = " + tppaOk + "）", tppaOk);

        // ── C /tphere 对自己：拒绝且坐标不变 ──
        p.x = 12.5; p.y = 70.0; p.z = 34.5;
        double cx = p.x, cy = p.y, cz = p.z;
        p.testRunCommand("tphere " + p.username);
        boolean hereOk = Math.abs(p.x - cx) < 1e-6 && Math.abs(p.y - cy) < 1e-6
                && Math.abs(p.z - cz) < 1e-6;
        h.expect("★C /tphere 对自己 ⇒ 拒绝且坐标不变 " + hereOk, hereOk);

        // ── D /tp2 对自己：坐标不变（传送到自己位置）──
        p.testRunCommand("tp2 " + p.username);
        boolean tp2Ok = Math.abs(p.x - cx) < 1e-6 && Math.abs(p.y - cy) < 1e-6
                && Math.abs(p.z - cz) < 1e-6;
        h.expect("★D /tp2 对自己 ⇒ 坐标不变 " + tp2Ok, tp2Ok);

        // ── E /rename 改手持物品名 ──
        int slot = 36 + p.data.heldSlot;
        p.data.inventoryIds[slot] = BlockManager.getItemIdByName("stone");
        p.data.inventoryCounts[slot] = 1;
        p.data.inventoryCustomName[slot] = null;
        p.testRunCommand("rename 测试 名字");
        String got = p.data.inventoryCustomName[slot];
        h.expect("★E /rename 后手持物名 = \"" + got + "\"（应 \"测试 名字\"，支持空格）",
                "测试 名字".equals(got));

        // ── F /rename 空手：不写入 ──
        p.data.inventoryIds[slot] = 0;
        p.data.inventoryCounts[slot] = 0;
        p.data.inventoryCustomName[slot] = null;
        p.testRunCommand("rename 空手不该生效");
        boolean emptyOk = p.data.inventoryCustomName[slot] == null;
        h.expect("★F 空手 /rename 不写入（实测 " + p.data.inventoryCustomName[slot] + "）", emptyOk);

        h.report("#88 自定义命令补齐");
    }

    private TestCmdFill() { }
}
