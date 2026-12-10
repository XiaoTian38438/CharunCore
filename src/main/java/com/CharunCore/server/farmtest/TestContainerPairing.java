package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;

import java.util.Map;

/**
 * 容器配对测试：箱子/陷阱箱的大箱子判定（Bug51）。
 *
 * <p>原版语义（{@code ChestBlock}）：两个箱子能拼成大箱子，当且仅当
 * <ol>
 *   <li>水平相邻，且位于对方 {@code facing} 的顺时针侧（左箱→顺时针侧是右箱）；</li>
 *   <li>两者 {@code type} 互补（一个 {@code left}、一个 {@code right}）；</li>
 *   <li>两者 {@code facing} 相同；</li>
 *   <li>两者上方都不是实体方块。</li>
 * </ol>
 *
 * <p><b>为什么单独测</b>：Bug51 的修复把「相邻箱子共享同一份 27 格数据」改成
 * 「每箱独立 + 打开时拼成 generic_9x6」，但配对判定只比了方块名，
 * 导致两个 {@code type=single} 的箱子相邻也会被拼成 54 格窗口 ——
 * 修复本身引入了新 bug。本用例把四种组合都钉死。
 */
public final class TestContainerPairing {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(40);
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // 全部用例都在同一块空地上，y 层固定
        int y = oy + 1;
        int x0 = ox - 12;

        FarmHarness.section("容器: 大箱子配对判定");

        // ── 1. type=single 相邻 → 不得配对（本次修复的核心断言）──
        twoChests(h, x0, y, oz, "chest",
                Map.of("facing", "north", "type", "single", "waterlogged", "false"),
                Map.of("facing", "north", "type", "single", "waterlogged", "false"));
        ContainerStore.Pos a = new ContainerStore.Pos(DimensionType.OVERWORLD, x0, y, oz);
        ContainerStore.Pos b = new ContainerStore.Pos(DimensionType.OVERWORLD, x0 + 1, y, oz);
        h.expect("前置校验: 两个箱子都已放置",
                "chest".equals(h.name(x0, y, oz)) && "chest".equals(h.name(x0 + 1, y, oz)));
        h.expect("前置校验: 两者 type 均为 single",
                "single".equals(typeOf(h, x0, y, oz)) && "single".equals(typeOf(h, x0 + 1, y, oz)));
        h.expect("两个 single 箱子相邻**不**配对(修复前会误判为 54 格大箱)",
                ContainerStore.findChestPartner(a) == null
                        && ContainerStore.findChestPartner(b) == null);

        // ── 2. left + right 互补且在顺时针侧 → 配对 ──
        // facing=north 的顺时针侧是 east, 故 left 箱在 (x0,oz), right 箱应在其东侧 (x0+1,oz)
        twoChests(h, x0, y, oz, "chest",
                Map.of("facing", "north", "type", "left", "waterlogged", "false"),
                Map.of("facing", "north", "type", "right", "waterlogged", "false"));
        h.expect("前置校验: left/right type 已写入",
                "left".equals(typeOf(h, x0, y, oz)) && "right".equals(typeOf(h, x0 + 1, y, oz)));
        ContainerStore.Pos leftPos = new ContainerStore.Pos(DimensionType.OVERWORLD, x0, y, oz);
        ContainerStore.Pos rightPos = new ContainerStore.Pos(DimensionType.OVERWORLD, x0 + 1, y, oz);
        ContainerStore.Pos p1 = ContainerStore.findChestPartner(leftPos);
        ContainerStore.Pos p2 = ContainerStore.findChestPartner(rightPos);
        h.expect("left 箱的另一半在顺时针(东)侧", p1 != null && p1.x() == x0 + 1 && p1.z() == oz);
        h.expect("right 箱的另一半在逆时针(西)侧", p2 != null && p2.x() == x0 && p2.z() == oz);

        // ── 3. type 相同(left+left) → 不得配对 ──
        twoChests(h, x0, y, oz, "chest",
                Map.of("facing", "north", "type", "left", "waterlogged", "false"),
                Map.of("facing", "north", "type", "left", "waterlogged", "false"));
        h.expect("两个 left 箱相邻不配对(type 未互补)",
                ContainerStore.findChestPartner(
                        new ContainerStore.Pos(DimensionType.OVERWORLD, x0, y, oz)) == null);

        // ── 4. facing 不同 → 不得配对（原版要求两者 facing 相同）──
        twoChests(h, x0, y, oz, "chest",
                Map.of("facing", "north", "type", "left", "waterlogged", "false"),
                Map.of("facing", "east", "type", "right", "waterlogged", "false"));
        h.expect("facing 不同的 left/right 不配对",
                ContainerStore.findChestPartner(
                        new ContainerStore.Pos(DimensionType.OVERWORLD, x0, y, oz)) == null);

        // ── 5. left 在逆时针侧（配对位置错）→ 不得配对 ──
        // left 箱在 (x0+1)，其顺时针(东)侧是 (x0+2)，但把 right 放在西侧 (x0)
        h.rawSet(x0, y, oz, "chest",
                Map.of("facing", "north", "type", "right", "waterlogged", "false"));
        h.rawSet(x0 + 1, y, oz, "chest",
                Map.of("facing", "north", "type", "left", "waterlogged", "false"));
        h.expect("left 箱的 right 邻居不在顺时针侧 → 不配对",
                ContainerStore.findChestPartner(
                        new ContainerStore.Pos(DimensionType.OVERWORLD, x0 + 1, y, oz)) == null);

        // ── 6. 箱子正上方有实体方块时不得配对（原版 canMerge 规则）──
        twoChests(h, x0, y, oz, "chest",
                Map.of("facing", "north", "type", "left", "waterlogged", "false"),
                Map.of("facing", "north", "type", "right", "waterlogged", "false"));
        h.expect("无遮挡时 left/right 可配对(对照用例)",
                ContainerStore.findChestPartner(
                        new ContainerStore.Pos(DimensionType.OVERWORLD, x0, y, oz)) != null);
        h.rawSet(x0, y + 1, oz, "stone");
        h.expect("本箱上方被实体方块压住 → 不配对",
                ContainerStore.findChestPartner(
                        new ContainerStore.Pos(DimensionType.OVERWORLD, x0, y, oz)) == null);
        h.rawSet(x0, y + 1, oz, 0);
        h.rawSet(x0 + 1, y + 1, oz, "stone");
        h.expect("邻箱上方被实体方块压住 → 不配对",
                ContainerStore.findChestPartner(
                        new ContainerStore.Pos(DimensionType.OVERWORLD, x0, y, oz)) == null);
        h.rawSet(x0 + 1, y + 1, oz, 0);

        // ── 7. 非箱子方块不参与配对 ──
        h.rawSet(x0, y, oz, 0);
        h.rawSet(x0 + 1, y, oz, 0);
        h.rawSet(x0, y, oz, "barrel");
        h.expect("木桶不参与大箱子配对",
                ContainerStore.findChestPartner(
                        new ContainerStore.Pos(DimensionType.OVERWORLD, x0, y, oz)) == null);

h.expect("前置校验: 两只箱子内容互相独立(Bug51 核心)",
                ContainerStore.chest(new ContainerStore.Pos(DimensionType.OVERWORLD, x0 - 4, y, oz))
                        != ContainerStore.chest(new ContainerStore.Pos(DimensionType.OVERWORLD, x0 - 5, y, oz)));

        // ── 8. computeChestPair: 放置时写 type 的唯一依据 ──
       // 「两个箱子放不成大箱子」的直接原因是这里没写出 left/right, 故必须钉死。
     FarmHarness.section("容器: 放置时 type 推导(computeChestPair)");
        // 原版 getClockWise: north->east, east->south, south->west, west->north
   // 预期: 本箱在顺时针侧时为 left, 邻箱在顺时针侧时为 right
        record Case(String facing, int dx, int dz) {}
        Case[] cases = {
       new Case("north", 1, 0),    // 顺时针 -> east
      new Case("east", 0, 1),     // 顺时针 -> south
         new Case("south", -1, 0),   // 顺时针 -> west
         new Case("west", 0, -1),    // 顺时针 -> north
        };
        for (Case c : cases) {
            int bx = x0 - 8, bz = oz + 8;   // 独立区域, 避免互相干扰
            h.rawSet(bx, y, bz, "chest",
        Map.of("facing", c.facing(), "type", "single", "waterlogged", "false"));
            h.rawSet(bx + c.dx(), y, bz + c.dz(), "chest",
        Map.of("facing", c.facing(), "type", "single", "waterlogged", "false"));
        ContainerStore.Pos self = new ContainerStore.Pos(DimensionType.OVERWORLD, bx, y, bz);
            ContainerStore.ChestPair pr = ContainerStore.computeChestPair(self);
            h.expect("facing=" + c.facing() + ": 邻箱在顺时针侧 → 本箱推导为 left",
        pr != null && "left".equals(pr.myType())
        && "right".equals(pr.otherType())
     && c.dx() == pr.dx() && c.dz() == pr.dz());
        }

        // 邻居 facing 不同 → 不得合并
    int bx = x0 - 8, bz = oz + 8;
        h.rawSet(bx, y, bz, "chest",
          Map.of("facing", "north", "type", "single", "waterlogged", "false"));
        h.rawSet(bx + 1, y, bz, "chest",
     Map.of("facing", "south", "type", "single", "waterlogged", "false"));
        h.expect("邻居 facing 不同 → computeChestPair 返回 null",
       ContainerStore.computeChestPair(
        new ContainerStore.Pos(DimensionType.OVERWORLD, bx, y, bz)) == null);

        // 单箱(四周无箱) → null, 保持 single
        h.rawSet(bx + 4, y, bz, "chest",
        Map.of("facing", "north", "type", "single", "waterlogged", "false"));
        h.expect("孤立单箱 → computeChestPair 返回 null",
        ContainerStore.computeChestPair(
        new ContainerStore.Pos(DimensionType.OVERWORLD, bx + 4, y, bz)) == null);

        // chest 不能与 trapped_chest 合并
        h.rawSet(bx, y, bz, "chest",
          Map.of("facing", "north", "type", "single", "waterlogged", "false"));
        h.rawSet(bx + 1, y, bz, "trapped_chest",
                Map.of("facing", "north", "type", "single", "waterlogged", "false"));
        h.expect("chest 不与 trapped_chest 合并",
      ContainerStore.computeChestPair(
      new ContainerStore.Pos(DimensionType.OVERWORLD, bx, y, bz)) == null);

        h.report("容器配对 ContainerPairing");
    }

    /** 并排放两个箱子。 */
    private static void twoChests(FarmHarness h, int x, int y, int z, String kind,
                                  Map<String, String> p0, Map<String, String> p1) {
        h.rawSet(x, y, z, kind, p0);
        h.rawSet(x + 1, y, z, kind, p1);
    }

    private static String typeOf(FarmHarness h, int x, int y, int z) {
        return BlockStateHelper.getProp(h.state(x, y, z), "type");
    }
}
