package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;

/**
 * 自动熔炉(超熔)端到端测试: 原料箱 → 漏斗 → 熔炉 → 漏斗 → 产出箱, 侧边漏斗供燃料。
 *
 * <p>这条链同时压测: 容器放置即注册(F1)、漏斗 8 刻节拍与吸物区(F2)、漏斗↔熔炉的
 * 输入/燃料/输出槽定向、熔炉燃烧与经验存储、比较器读容器满度。
 */
public final class TestSuperSmelter {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(20);
        int ox = h.ox, oy = h.oy, oz = h.oz;
        int x = ox;

        // 原料箱 → 漏斗(朝下) → 熔炉
        h.set(x, oy + 3, oz, "chest");
        h.set(x, oy + 2, oz, "hopper", FarmHarness.props("facing", "down"));
        h.set(x, oy + 1, oz, "furnace", FarmHarness.props("facing", "north", "lit", "false"));
        // 燃料箱 → 漏斗(朝西) → 熔炉侧面(燃料槽)
        h.set(x + 1, oy + 2, oz, "chest");
        h.set(x + 1, oy + 1, oz, "hopper", FarmHarness.props("facing", "west"));
        // 熔炉下方漏斗 → 产出箱(嵌在地板层)
        h.set(x, oy, oz, "hopper", FarmHarness.props("facing", "down"));
        h.set(x, oy - 1, oz, "chest");
        h.ensureLightAround(20);

        ContainerStore.ChestData inChest = h.chest(x, oy + 3, oz);
        ContainerStore.ChestData fuelChest = h.chest(x + 1, oy + 2, oz);
        ContainerStore.ChestData outChest = h.chest(x, oy - 1, oz);
        h.chestPut(inChest, 0, "raw_iron", 16);
        h.chestPut(fuelChest, 0, "coal", 16);

        FarmHarness.section("超熔: 放置即注册(F1)");
        h.expect("熔炉已登记进 ContainerStore",
                ContainerStore.peekFurnace(new ContainerStore.Pos(h.dim, x, oy + 1, oz)) != null);
        h.expect("输入漏斗已登记",
                ContainerStore.peekHopper(new ContainerStore.Pos(h.dim, x, oy + 2, oz)) != null);
        h.expect("漏斗默认未被红石锁死(F3)",
                !"false".equals(com.CharunCore.server.utils.BlockStateHelper.getProp(
                        h.state(x, oy + 2, oz), "enabled")));

        FarmHarness.section("超熔: 全自动烧炼");
        h.tick(4000);
        int ingot = h.chestCount(outChest, "iron_ingot");
        int leftIn = h.chestCount(inChest, "raw_iron");
        ContainerStore.FurnaceData f = ContainerStore.peekFurnace(new ContainerStore.Pos(h.dim, x, oy + 1, oz));
        h.note("产出箱铁锭=" + ingot + ", 原料箱剩余=" + leftIn
                + ", 熔炉烧炼进度=" + (f == null ? "-" : f.cookTime + "/" + f.cookTotal)
                + ", 累计经验=" + (f == null ? "-" : String.format("%.1f", f.xpStore)));
        h.expect("原料被漏斗送入熔炉并烧成铁锭 (实测 " + ingot + "/16)", ingot >= 14);
        h.expect("产出被漏斗送进产出箱 (箱内 " + ingot + " 个)", ingot > 0);
        h.expect("熔炉积累了经验(取出时发放)", f != null && f.xpStore > 0);

        FarmHarness.section("超熔: 比较器读容器满度(模拟信号)");
        // 比较器贴在产出箱旁边。★#59 之后 facing 是**输入侧**（原版 `DiodeBlock.getStateForPlacement`
        // 存 `opposite(视线)`）-> 箱子在西侧 ⇒ facing=west。
        h.set(x + 1, oy - 1, oz, "comparator", FarmHarness.props("facing", "west", "mode", "compare"));
        h.tick(20);
        String powered = com.CharunCore.server.utils.BlockStateHelper.getProp(h.state(x + 1, oy - 1, oz), "powered");
        h.note("产出箱(" + ingot + " 个铁锭)旁比较器 powered=" + powered);
        h.expect("有物品的容器旁比较器输出信号", "true".equals(powered));

        h.report("自动熔炉 SuperSmelter");
    }
}
