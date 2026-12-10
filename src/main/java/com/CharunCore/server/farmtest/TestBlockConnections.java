package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.structure2.BlockTransform;
import com.CharunCore.server.worldgen.structure2.Mirror;
import com.CharunCore.server.worldgen.structure2.Rotation;

import java.util.ArrayList;
import java.util.List;

/**
 * #22：自然生成的连续性方块（栅栏、石墙等）不能自动连接或自动选择朝向。
 *
 * <h2>根因（反编译原版对照 + 实测坐实，非推测）</h2>
 * 栅栏 / 墙 / 铁栏杆 / 玻璃板 / 藤蔓 / 红石线 / 竹子 / 绊线 都用
 * <b>四向连接属性 {@code north/east/south/west}</b> 表达"连到哪几边"。
 * 原版 {@code FenceBlock.rotate/mirror}、{@code WallBlock.rotate/mirror}、
 * {@code VineBlock}、{@code RedStoneWireBlock} 会把这四个值<b>整体重排</b>
 * （同时用旧值赋新值，不是逐个顺序赋值）：
 * <pre>
 *   FenceBlock.rotate(CLOCKWISE_90):  NORTH = old(WEST) / EAST = old(NORTH)
 *                                     SOUTH = old(EAST) / WEST = old(SOUTH)
 * </pre>
 * 项目 {@code BlockTransform.transform} 处理了 {@code facing}/{@code axis}/{@code rotation}/
 * {@code orientation}，**唯独漏了这组连接属性** →
 * 模板里烘焙好的连接在结构旋转后**方向全错**。
 * 实测（{@code Probe22}）：{@code north=true} 的栅栏经 CW90 仍是 {@code north=true}
 * （应为 {@code east=true}）、CW180 仍 north（应为 south）、CCW90 仍 north（应为 west）。
 * 这就是实机看到的"栅栏/石墙不会自动连接、朝向不对"。
 *
 * <p><b>为什么不需要"放置后自动连接"</b>：原版世界生成用 {@code setBlock(..., flags=2)}
 * （只同步客户端，**不触发邻居形状更新**），模板里的连接本来就是**烘焙**好的；
 * 程序化放置的孤立围栏柱（如废弃矿井的支撑柱）在原版也是默认状态。
 * 所以缺的只是"旋转"这一环 —— 修 {@code BlockTransform} 即可。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 6 种（旋转 × 镜像）组合下，4 个连接方向的映射与
 *       {@code FenceBlock.rotate/mirror} 的原版语义逐一吻合；</li>
 *   <li>★ 栅栏 / 铁栏杆 / 玻璃板 / 藤蔓 / 红石线 / 竹子 都走同一套变换；</li>
 *   <li>★ 墙（{@code none}/{@code low}/{@code tall} 值域）同样正确；</li>
 *   <li>★ 无连接属性的方块（石头/原木）不受影响。</li>
 * </ol>
 * 红测：注释掉 {@code transformConnections} 分支 → 断言 1、2、3 打挂（实测 24 项不符）。
 */
public final class TestBlockConnections {

    /** 索引 0=north 1=east 2=south 3=west。 */
    private static final String[] DIRS = {"north", "east", "south", "west"};

    /** 期望映射：{rotation.ordinal, mirror.ordinal} -> 输入方向索引 -> 输出方向索引。 */
    private static int[][] expected(Rotation rot, Mirror mirror) {
        int[] map = new int[4];
        // 先镜像（与 vanilla state.mirror(m).rotate(r) 同序）
        for (int i = 0; i < 4; i++) map[i] = i;
        switch (mirror) {
            case LEFT_RIGHT -> { map[0] = 2; map[2] = 0; }          // north<->south
            case FRONT_BACK -> { map[1] = 3; map[3] = 1; }          // east<->west
            default -> { }
        }
        // 再旋转：CW90 north->east, east->south, ...（方向本身顺时针转一格）
        int shift = switch (rot) {
            case CLOCKWISE_90 -> 1;
            case CLOCKWISE_180 -> 2;
            case COUNTERCLOCKWISE_90 -> 3;
            default -> 0;
        };
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) out[i] = (map[i] + shift) & 3;
        return new int[][]{out};
    }

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#22 方块连接属性的旋转/镜像");

        Rotation[] rots = {Rotation.NONE, Rotation.CLOCKWISE_90,
            Rotation.CLOCKWISE_180, Rotation.COUNTERCLOCKWISE_90};
        Mirror[] mirs = {Mirror.NONE, Mirror.LEFT_RIGHT, Mirror.FRONT_BACK};

        // ── 1. 六种组合 × 四个方向 逐一比对 ─────────────────────────────
        // 注意：1.21 的 bamboo 已经**没有** north/east/south/west 属性（改用 leaves/stage），
        // 不在这组里；下面还会对"没有该属性"的方块自动跳过，避免将来加错名单误报。
        String[] fenceKinds = {"oak_fence", "iron_bars", "glass_pane", "vine",
            "redstone_wire", "nether_brick_fence", "mangrove_roots"};
        int checked = 0;
        List<String> bad = new ArrayList<>();
        for (String kind : fenceKinds) {
            if (BlockStateHelper.getProp(BlockStateHelper.getDefault(kind), "north") == null) {
                h.note("  跳过 " + kind + "：该方块没有 north/east/south/west 属性");
                continue;
            }
            String on = connValue(kind);
            for (Rotation rot : rots) {
                for (Mirror mir : mirs) {
                    int[] exp = expected(rot, mir)[0];
                    for (int d = 0; d < 4; d++) {
                        int st = connState(kind, d);
                        int out = BlockTransform.transform(st, rot, mir);
                        for (int i = 0; i < 4; i++) {
                            boolean want = (exp[d] == i);
                            boolean got = on.equals(BlockStateHelper.getProp(out, DIRS[i]));
                            checked++;
                            if (want != got && bad.size() < 8) {
                                bad.add(kind + " " + rot + "/" + mir + " 输入 " + DIRS[d]
                                    + " 期望输出 " + DIRS[exp[d]] + " 实际 " + DIRS[i] + "=" + got);
                            }
                        }
                    }
                }
            }
        }
        h.expect("★ 连接属性在 6 种旋转/镜像组合下与原版语义逐一吻合（共校验 " + checked
            + " 项，不符 " + bad.size() + " 项）", bad.isEmpty());
        for (String b : bad) h.note("  " + b);

        // ── 2. 墙（none/low/tall 值域） ──────────────────────────────────
        List<String> badWall = new ArrayList<>();
        for (Rotation rot : rots) {
            for (Mirror mir : mirs) {
                int[] exp = expected(rot, mir)[0];
                for (int d = 0; d < 4; d++) {
                    int st = BlockStateHelper.withProp(
                        BlockStateHelper.getDefault("cobblestone_wall"), DIRS[d], "tall");
                    int out = BlockTransform.transform(st, rot, mir);
                    for (int i = 0; i < 4; i++) {
                        boolean want = (exp[d] == i);
                        boolean got = "tall".equals(BlockStateHelper.getProp(out, DIRS[i]));
                        if (want != got) badWall.add(rot + "/" + mir + " " + DIRS[d] + "->" + DIRS[i]);
                    }
                }
            }
        }
        h.expect("★ 墙的 none/low/tall 连接值同样被正确旋转/镜像（不符 " + badWall.size() + "）",
            badWall.isEmpty());

        // ── 3. 无连接属性的方块不受影响 ──────────────────────────────────
        int stone = BlockStateHelper.getDefault("stone");
        int log = BlockStateHelper.getDefault("oak_log");
        h.expect("★ 石头（无连接属性）经旋转后不变",
            BlockTransform.transform(stone, Rotation.CLOCKWISE_90, Mirror.NONE) == stone);
        h.expect("★ 原木经 CW90 只改 axis（y 轴不变）",
            BlockTransform.transform(log, Rotation.CLOCKWISE_90, Mirror.NONE) == log);

        // ── 4. 交叉验证: facing 分支未被破坏 ────────────────────────────
        int torch = BlockStateHelper.withProp(
            BlockStateHelper.getDefault("wall_torch"), "facing", "north");
        int rot90 = BlockTransform.transform(torch, Rotation.CLOCKWISE_90, Mirror.NONE);
        h.expect("★ wall_torch facing north 经 CW90 -> east（facing 分支未受影响）",
            "east".equals(BlockStateHelper.getProp(rot90, "facing")));

        h.report("#22 方块连接属性");
    }

    /**
     * 该方块 north/east/south/west 的"已连接"合法值。
     *
     * <p>不同方块值域不同：栅栏/铁栏杆/玻璃板/藤蔓是 {@code true}/{@code false}，
     * **红石线与竹子是 {@code none}/{@code side}**，墙是 {@code none}/{@code low}/{@code tall}。
     * 用错值 {@code withProp} 会静默不生效（实测：给 redstone_wire 传 "true" 导致 8 项误报）。
     */
    private static String connValue(String kind) {
        int base = BlockStateHelper.getDefault(kind);
        for (String cand : new String[]{"true", "side", "tall", "low", "up"}) {
            int t = BlockStateHelper.withProp(base, "north", cand);
            if (cand.equals(BlockStateHelper.getProp(t, "north"))) return cand;
        }
        return "true";
    }

    /** 构造"只有第 d 个方向连接"的状态（用该方块自己的合法值）。 */
    private static int connState(String kind, int d) {
        int st = BlockStateHelper.getDefault(kind);
        String on = connValue(kind);
        for (int i = 0; i < 4; i++) {
            if (BlockStateHelper.getProp(st, DIRS[i]) == null) continue;   // 该方块没有这个属性
            st = BlockStateHelper.withProp(st, DIRS[i], i == d ? on : "false");
        }
        return st;
    }

    private TestBlockConnections() {}
}
