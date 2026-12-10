package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.entity.EndDragonFight;

/**
 * 【#180】末地"出口祭坛"的形状必须与**原版 `EndPortalFeature`**（`exv.a(exz)`）逐格一致。
 *
 * <p>实机反馈：「末地祭坛样式有问题」。旧实现只在 `podiumY` 铺了一个半径 2.6 的
 * `end_portal` 圆盘 + 一颗龙蛋，而原版是一个**碗**：
 * <pre>
 *   dy &lt; 0, d ≤ 2.5      → BEDROCK         （下方实心碗）
 *   dy &lt; 0, 2.5 &lt; d ≤ 3.5 → END_STONE      （外围碎石圈）
 *   dy &gt; 0                → AIR            （上方清空）
 *   dy = 0, d ≤ 2.5       → END_PORTAL     （门面圆盘）
 *   dy = 0, 2.5 &lt; d ≤ 3.5 → BEDROCK        （地面基岩环）
 *   + 中心 above(0..3) 四格基岩柱、柱顶四支 wall_torch、柱顶上方龙蛋
 * </pre>
 */
public final class TestEndExitPortal {

    public static void run() {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.THE_END, 0, 200, 0);
        FarmHarness.section("#180 末地出口祭坛（原版 EndPortalFeature 逐格）");

        int cy = EndDragonFight.getPodiumY();
        EndDragonFight.buildExitPortalForTest();
        h.note("podiumY = " + cy);

        h.expect("★ 中心下方一格是基岩（实心碗，实测 " + name(0, cy - 1, 0) + "）",
            is(0, cy - 1, 0, "bedrock"));
        h.expect("★★ 半径 3 的地面是基岩环（实测 " + name(3, cy, 0) + "）",
            is(3, cy, 0, "bedrock"));
        h.expect("★★ 半径 2 的地面是 end_portal（实测 " + name(2, cy, 0) + "）",
            is(2, cy, 0, "end_portal"));
        h.expect("★★ 半径 3 的下方是 end_stone（外围碎石圈，实测 " + name(3, cy - 1, 0) + "）",
            is(3, cy - 1, 0, "end_stone"));
        h.expect("★★ 中心三格高处是基岩柱（实测 " + name(0, cy + 3, 0) + "）",
            is(0, cy + 3, 0, "bedrock"));
        h.expect("★ 中心五格高处是空气（实测 " + name(0, cy + 5, 0) + "）",
            is(0, cy + 5, 0, "air"));

        // 四支墙上的火把
        int torchY = cy + 2;
        String[][] sides = {{"north", "0", "-1"}, {"south", "0", "1"},
                            {"west", "-1", "0"}, {"east", "1", "0"}};
        int torches = 0;
        StringBuilder tb = new StringBuilder();
        for (String[] sd : sides) {
            int tx = Integer.parseInt(sd[1]), tz = Integer.parseInt(sd[2]);
            int st = WorldManager.getBlockState(DimensionType.THE_END, tx, torchY, tz);
            String nm = BlockStateHelper.getName(st);
            String facing = BlockStateHelper.getProp(st, "facing");
            if (nm != null && nm.endsWith("wall_torch")) torches++;
            tb.append(sd[0]).append('=').append(nm).append('/').append(facing).append(' ');
        }
        h.note("柱顶四支火把：" + tb);
        h.expect("★★ 柱顶四个水平方向各有一支 wall_torch（实测 " + torches + "/4）", torches == 4);

        h.expect("★★ 龙蛋在柱顶（实测 " + name(0, cy + 4, 0) + "）", is(0, cy + 4, 0, "dragon_egg"));

        // 旧实现会把半径 2.6 内全铺成门 → 检查"碗"里确实没有多余的门
        h.expect("★ 半径 1 的下方不是门（要是门就还是旧版平铺，实测 " + name(1, cy - 1, 0) + "）",
            !is(1, cy - 1, 0, "end_portal"));

        FarmHarness.teardownAll();
        h.report("#180 末地出口祭坛");
    }

    private static boolean is(int x, int y, int z, String want) {
        String n = name(x, y, z);
        if (n == null) return false;
        return want.equals(n) || n.endsWith(":" + want) || n.endsWith(want);
    }

    private static String name(int x, int y, int z) {
        int st = WorldManager.getBlockState(DimensionType.THE_END, x, y, z);
        if (st == 0) return "air";
        return BlockStateHelper.getName(st);
    }
}
