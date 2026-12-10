package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;

/**
 * 框架自检：确认真空场地、方块读写、掉落物、漏斗→箱子转运、熔炉烧炼都能在无头环境跑起来。
 * 这一项不过，后面的农场测试结论全部不可信。
 */
public final class TestSmoke {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(24);

        FarmHarness.section("框架自检: 方块读写");
        h.set(h.ox + 3, h.oy, h.oz, "stone");
        h.expect("放置 stone 后可读回", "stone".equals(h.name(h.ox + 3, h.oy, h.oz)));
        h.expect("未放置处为空气", h.isAir(h.ox + 5, h.oy, h.oz));

        FarmHarness.section("框架自检: 掉落物重力");
        h.dropItem(h.ox + 6, h.oy + 3, h.oz, "iron_ingot", 5);
        h.tick(40);
        h.expect("掉落物落地不穿地板", h.countItems("iron_ingot") == 5);

        FarmHarness.section("框架自检: 漏斗 → 箱子");
        // 箱子嵌在地板层, 漏斗在其上方朝下
        h.set(h.ox + 10, h.oy - 1, h.oz, "chest");
        h.set(h.ox + 10, h.oy, h.oz, "hopper", FarmHarness.props("facing", "down"));
        ContainerStore.ChestData chest = h.chest(h.ox + 10, h.oy - 1, h.oz);
        h.expect("漏斗方块已放置", "hopper".equals(h.name(h.ox + 10, h.oy, h.oz)));
        h.expect("箱子方块已放置", "chest".equals(h.name(h.ox + 10, h.oy - 1, h.oz)));
        h.clearEntities();
        h.dropItem(h.ox + 10, h.oy + 2, h.oz, "iron_ingot", 8);
        h.tick(120);
        int inChest = h.chestCount(chest, "iron_ingot");
        h.expect("漏斗把掉落物送进箱子 (实测 " + inChest + "/8)", inChest == 8);

        FarmHarness.section("框架自检: 熔炉烧炼");
        h.set(h.ox + 14, h.oy, h.oz, "furnace", FarmHarness.props("facing", "north", "lit", "false"));
        ContainerStore.FurnaceData f = h.furnace(h.ox + 14, h.oy, h.oz, "furnace");
        int coalId = com.CharunCore.server.utils.BlockManager.getItemIdByName("coal");
        int ironOreId = com.CharunCore.server.utils.BlockManager.getItemIdByName("iron_ore");
        f.slots[0] = ironOreId; f.slots[1] = 1;   // 输入槽: 铁矿石 x1
        f.slots[2] = coalId;    f.slots[3] = 8;   // 燃料槽: 煤 x8
        h.tick(300);
        int outId = f.slots[4], outCnt = f.slots[5];
        String outName = outId > 0 ? com.CharunCore.server.utils.BlockManager.itemIdToName(outId) : "none";
        h.expect("熔炉产出铁锭 (实测 " + outName + " x" + outCnt + ")",
                "iron_ingot".equals(outName) && outCnt >= 1);

        h.report("框架自检 FarmSmoke");
    }
}
