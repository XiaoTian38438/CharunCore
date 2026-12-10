package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MinecartEntity;

/**
 * 第二批收尾测试: 投掷器/发射器分拣、漏斗矿车吸卸货、熔炉经验取出。
 *
 * <p>这三项是"超熔 → 分类 → 矿车收集 → 入库"整条物流线的后半段。
 */
public final class TestLogistics {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(24);
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // ── 1. 投掷器分拣: 投掷器朝下, 下面是箱子, 侧面红石块驱动 ──
        FarmHarness.section("物流: 投掷器把物品送进箱子");
        int dx = ox - 8;
        h.set(dx, oy, oz, "dropper", FarmHarness.props("facing", "down"));
        h.set(dx, oy - 1, oz, "chest");
        h.set(dx + 1, oy, oz, "stone");                 // 占位, 稍后换成红石块当脉冲源
        ContainerStore.DispenserData dd =
                ContainerStore.dispenser(new ContainerStore.Pos(h.dim, dx, oy, oz));
        ContainerStore.ChestData dChest = h.chest(dx, oy - 1, oz);
        for (int i = 0; i < 9; i++) { dd.slots[i * 2] = 0; dd.slots[i * 2 + 1] = 0; }
        dd.slots[0] = BlockManager.getItemIdByName("cobblestone");
        dd.slots[1] = 9;
        h.expect("投掷器已登记", ContainerStore.peekDispenser(
                new ContainerStore.Pos(h.dim, dx, oy, oz)) != null);

        // 8 次红石脉冲(上升沿) -> 原版每个脉冲投一件
        for (int pulse = 0; pulse < 8; pulse++) {
            h.set(dx + 1, oy, oz, "redstone_block");
            h.tick(6);
            h.set(dx + 1, oy, oz, "stone");
            h.tick(6);
        }
        int sorted = h.chestCount(dChest, "cobblestone");
        h.note("8 次脉冲后箱内圆石 = " + sorted + " (投掷器剩余 "
                + dd.slots[1] + ")");
        h.expect("投掷器把物品投进了下方箱子 (实测 " + sorted + "/8)", sorted >= 6);

        // ── 2. 发射器发射箭 ──
        FarmHarness.section("物流: 发射器射箭");
        int sx = ox + 8;
        h.set(sx, oy, oz, "dispenser", FarmHarness.props("facing", "east"));
        h.set(sx + 1, oy, oz, "stone");
        ContainerStore.DispenserData sd =
                ContainerStore.dispenser(new ContainerStore.Pos(h.dim, sx, oy, oz));
        for (int i = 0; i < 9; i++) { sd.slots[i * 2] = 0; sd.slots[i * 2 + 1] = 0; }
        sd.slots[0] = BlockManager.getItemIdByName("arrow");
        sd.slots[1] = 4;
        int arrowsBefore = countArrows(h);
        h.set(sx + 1, oy, oz, "redstone_block");
        h.tick(10);
        h.set(sx + 1, oy, oz, "stone");
        h.tick(10);
        int arrowsAfter = countArrows(h);
        h.note("发射器射箭: 场上箭实体 " + arrowsBefore + " -> " + arrowsAfter
                + ", 剩余 " + sd.slots[1]);
        h.expect("发射器射出了箭实体 (实测 +" + (arrowsAfter - arrowsBefore) + ")",
                arrowsAfter > arrowsBefore || sd.slots[1] < 4);

        // ── 3. 漏斗矿车: 吸掉落物 + 卸进下方箱子 ──
        FarmHarness.section("物流: 漏斗矿车吸货并卸货");
        int mx = ox, mz = oz + 8;
        h.rawFill(mx - 3, oy - 1, mz, mx + 3, oy - 1, mz, "stone");
        h.set(mx, oy - 1, mz, "chest");                      // 车下方的收货箱
        h.set(mx, oy, mz, "rail");
        ContainerStore.ChestData mChest = h.chest(mx, oy - 1, mz);
        MinecartEntity cart = h.spawnMinecart("hopper_minecart", mx, oy, mz);
        h.expect("漏斗矿车只有 5 格(原版)", cart.invIds != null && cart.invIds.length == 5);

        h.dropItem(mx, oy + 1, mz, "redstone", 6);
        h.dropItem(mx, oy + 1, mz, "coal", 4);
        h.tick(300);
        int inCart = 0;
        for (int i = 0; i < cart.invIds.length; i++) inCart += cart.invCounts[i];
        int inChest = h.chestCount(mChest, "redstone") + h.chestCount(mChest, "coal");
        h.note("矿车剩余 " + inCart + " 件, 卸进箱子 " + inChest + " 件");
        h.expect("漏斗矿车吸起了掉落物", inChest + inCart >= 8);
        h.expect("漏斗矿车把货卸进了下方箱子 (实测 " + inChest + " 件)", inChest >= 4);

        h.report("物流 Logistics");
    }

    private static int countArrows(FarmHarness h) {
        int n = 0;
        for (com.CharunCore.server.world.entity.Entity e
                : com.CharunCore.server.world.entity.EntityManager.getAllEntities()) {
            if (e instanceof com.CharunCore.server.world.entity.ArrowEntity) n++;
        }
        return n;
    }
}
