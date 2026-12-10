package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;

import java.util.Map;

/**
 * #7: 挖掉占位多格的方块只挖一格（如床、门等）。
 *
 * <p>症状（用户实测）：把门/床打掉一半后，另一半留在原地成为"幽灵方块" ——
 * 客户端还在渲染，但服务端已经认为那里是空气（或反之），通常再也破坏不掉。
 *
 * <p>根因：{@code placeBed} / {@code placeDoor} 放置时都正确地写了两格，
 * 但 {@code breakBlockAt} **完全没有多格方块的联动破坏逻辑** —— 挖掉哪格就只清哪格。
 * 原版在任一半被破坏时会同时移除两半。
 *
 * <p>本用例直接构造门（上/下半）与床（头/脚），分别挖两半中的任意一半，
 * 断言另一半必须一并消失。
 */
public final class TestMultiBlockBreak {

    private static final int BX = 2600;
    private static final int BZ = 2600;

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, BX, 200, BZ);
        FarmHarness.section("#7 多格方块(门/床)必须整块破坏, 不留幽灵半块");

        NetworkHandler p = h.player;
        WorldManager.getChunk(DimensionType.OVERWORLD, BX >> 4, BZ >> 4);
        WorldManager.generateFeatures(DimensionType.OVERWORLD, BX >> 4, BZ >> 4);
        h.rawFill(BX - 4, 199, BZ - 4, BX + 4, 205, BZ + 4, "air");
        h.rawFill(BX - 4, 198, BZ - 4, BX + 4, 198, BZ + 4, "stone");

        // ── A. 门：下半在 (BX,200,BZ)，上半在 (BX,201,BZ) ──────────────────
        placeDoorAt(h, p, BX, 200, BZ, "oak_door", "north");
        h.expect("场地就位: 门下半已放置", isDoor(h, BX, 200, BZ));
        h.expect("场地就位: 门上半已放置", isDoor(h, BX, 201, BZ));
        h.expect("门上下半的 half 属性正确",
                "lower".equals(halfOf(h, BX, 200, BZ)) && "upper".equals(halfOf(h, BX, 201, BZ)));

        // 挖下半 -> 上半也必须消失
        h.breakBlock(BX, 200, BZ);
        h.expect("#7 挖掉门下半后, 上半必须一并消失",
                WorldManager.getBlockState(DimensionType.OVERWORLD, BX, 200, BZ) == 0
                        && WorldManager.getBlockState(DimensionType.OVERWORLD, BX, 201, BZ) == 0);
        h.expect("#7 门破坏后不残留任何半块(整柱扫描)",
                countMatching(h, BX, BZ, "_door") == 0);

        // 反向：挖上半 -> 下半也必须消失
        placeDoorAt(h, p, BX, 200, BZ, "oak_door", "north");
        h.breakBlock(BX, 201, BZ);
        h.expect("#7 挖掉门上半后, 下半必须一并消失",
                WorldManager.getBlockState(DimensionType.OVERWORLD, BX, 200, BZ) == 0
                        && WorldManager.getBlockState(DimensionType.OVERWORLD, BX, 201, BZ) == 0);

        // 不同材质/朝向也要生效
        for (String[] d : new String[][]{{"iron_door", "east"}, {"dark_oak_door", "south"},
                                         {"crimson_door", "west"}}) {
            placeDoorAt(h, p, BX + 2, 200, BZ + 2, d[0], d[1]);
            h.breakBlock(BX + 2, 200, BZ + 2);
            h.expect("#7 " + d[0] + "(facing=" + d[1] + ") 挖下半后上半一并消失",
                    countMatching(h, BX + 2, BZ + 2, "_door") == 0);
        }

        // ── B. 床：foot 在 (BX,200,BZ)，head 沿 facing 方向一格 ────────────
        // facing=north -> facingOffset 给 (0,-1)（见 BlockStateHelper.facingOffset）
        int[] off = BlockStateHelper.facingOffset("north");
        int hx = BX + off[0], hz = BZ + off[1];
        placeBedAt(h, p, BX, 200, BZ, "red_bed", "north");
        h.expect("场地就位: 床 foot 已放置", isBed(h, BX, 200, BZ));
        h.expect("场地就位: 床 head 已放置", isBed(h, hx, 200, hz));
        h.expect("床 head/foot 的 part 属性正确",
                "foot".equals(partOf(h, BX, 200, BZ)) && "head".equals(partOf(h, hx, 200, hz)));

        // 挖 foot -> head 也必须消失
        h.breakBlock(BX, 200, BZ);
        h.expect("#7 挖掉床 foot 后, head 必须一并消失",
                WorldManager.getBlockState(DimensionType.OVERWORLD, BX, 200, BZ) == 0
                        && WorldManager.getBlockState(DimensionType.OVERWORLD, hx, 200, hz) == 0);
        h.expect("#7 床破坏后不残留任何半块(整柱扫描)",
                countMatching(h, BX, BZ, "_bed") == 0);

        // 反向：挖 head -> foot 也必须消失
        placeBedAt(h, p, BX, 200, BZ, "red_bed", "north");
        h.breakBlock(hx, 200, hz);
        h.expect("#7 挖掉床 head 后, foot 必须一并消失",
                WorldManager.getBlockState(DimensionType.OVERWORLD, BX, 200, BZ) == 0
                        && WorldManager.getBlockState(DimensionType.OVERWORLD, hx, 200, hz) == 0);
        h.expect("#7 从 head 侧破坏同样不残留",
                countMatching(h, BX, BZ, "_bed") == 0);

        // 四个朝向都要能正确定位 head
        for (String f : new String[]{"north", "south", "east", "west"}) {
            int[] o = BlockStateHelper.facingOffset(f);
            int hx2 = BX + o[0], hz2 = BZ + o[1];
            placeBedAt(h, p, BX, 200, BZ, "blue_bed", f);
            h.breakBlock(BX, 200, BZ);
            h.expect("#7 床 facing=" + f + " 挖 foot 后 head 一并消失",
                    WorldManager.getBlockState(DimensionType.OVERWORLD, hx2, 200, hz2) == 0
                            && countMatching(h, BX, BZ, "_bed") == 0);
        }

        // ── C. 不得误伤：并排的门 / 相邻的床不能被连带清掉 ────────────────
        placeDoorAt(h, p, BX - 2, 200, BZ, "oak_door", "north");
        placeDoorAt(h, p, BX - 1, 200, BZ, "oak_door", "north");
        h.breakBlock(BX - 2, 200, BZ);
        h.expect("#7 并排的第二扇门不得被误删",
                isDoor(h, BX - 1, 200, BZ) && isDoor(h, BX - 1, 201, BZ));

        // 单格方块（石头）破坏行为不受影响
        h.rawSet(BX + 4, 200, BZ + 4, "stone");
        h.breakBlock(BX + 4, 200, BZ + 4);
        h.expect("普通方块(石头)仍能正常破坏",
                WorldManager.getBlockState(DimensionType.OVERWORLD, BX + 4, 200, BZ + 4) == 0);

        h.report("#7 多格方块破坏");
        h.removePlayers();
    }

    // ── 辅助 ─────────────────────────────────────────────────────────────

    private static void placeDoorAt(FarmHarness h, NetworkHandler p, int x, int y, int z,
                                    String name, String facing) {
        Map<String, String> lower = Map.of("facing", facing, "half", "lower",
                "hinge", "left", "open", "false", "powered", "false");
        Map<String, String> upper = Map.of("facing", facing, "half", "upper",
                "hinge", "left", "open", "false", "powered", "false");
        // ★★★【2026-10-29】门需要下方支撑（原版 DoorBlock.canSurvive）：
        //   rawSet 会绕过放置校验，若脚下是空气就等于造了一扇**悬空的门** ——
        //   在逐方块支撑表启用后会被立即判掉，导致「并排第二扇门被误删」的假失败。
        //   这里补一块地板，让夹具在物理上成立（测试意图是「挖一扇不能连带另一扇」）。
        h.set(x, y - 1, z, "stone");
        h.rawSet(x, y, z, name, lower);
        h.rawSet(x, y + 1, z, name, upper);
    }

    private static void placeBedAt(FarmHarness h, NetworkHandler p, int fx, int fy, int fz,
                                   String name, String facing) {
        int[] off = BlockStateHelper.facingOffset(facing);
        Map<String, String> foot = Map.of("facing", facing, "occupied", "false", "part", "foot");
        Map<String, String> head = Map.of("facing", facing, "occupied", "false", "part", "head");
        h.rawSet(fx, fy, fz, name, foot);
        h.rawSet(fx + off[0], fy, fz + off[1], name, head);
    }

    private static boolean isDoor(FarmHarness h, int x, int y, int z) {
        String n = h.name(x, y, z);
        return n != null && n.endsWith("_door");
    }

    private static boolean isBed(FarmHarness h, int x, int y, int z) {
        String n = h.name(x, y, z);
        return n != null && n.endsWith("_bed");
    }

    private static String halfOf(FarmHarness h, int x, int y, int z) {
        return BlockStateHelper.getProp(h.state(x, y, z), "half");
    }

    private static String partOf(FarmHarness h, int x, int y, int z) {
        return BlockStateHelper.getProp(h.state(x, y, z), "part");
    }

    /** 在 (x,z) 这根柱的 y∈[195,205] 内统计名字含 suffix 的方块个数。 */
    private static int countMatching(FarmHarness h, int x, int z, String suffix) {
        int n = 0;
        for (int y = 195; y <= 205; y++) {
            String name = h.name(x, y, z);
            if (name != null && !name.equals("air") && name.endsWith(suffix)) n++;
        }
        return n;
    }
}
