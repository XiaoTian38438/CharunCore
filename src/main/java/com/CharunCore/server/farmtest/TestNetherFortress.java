package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.NetherFortressPieces;

import java.util.List;

/**
 * #31「下界要塞总是朝同一方向、互不连接；没有刷怪笼房间和宝藏」。
 *
 * <p>三条真根因（全部由<b>原版 jar 逐位对照</b>坐实，见 {@code tmp-truth/harness/VanillaFortress}）：
 * <ol>
 *   <li><b>随机源错</b>：项目拿结构选择随机流的 {@code picker.nextLong()} 当种子；
 *       原版是 {@code GenerationContext.createRandom} =
 *       {@code new WorldgenRandom(new LegacyRandomSource(0)).setLargeFeatureSeed(levelSeed, cx, cz)}。
 *       实测同一锚点 (100,-50)：原版 44 件 / 旧实现 94 件。</li>
 *   <li><b>方向索引映射错</b>：项目用 {@code Direction.from2DDataValue}
 *       （0=S 1=W 2=N 3=E）；原版 {@code StructurePiece.getRandomHorizontalDirection}
 *       走 {@code Direction.Plane.HORIZONTAL.random()}，其 faces 顺序是
 *       {@code {NORTH,EAST,SOUTH,WEST}}。同一 {@code nextInt(4)=1} ⇒ 原版 EAST、项目 WEST。</li>
 *   <li><b>makeBoundingBox 用了老版本公式</b>：1.21 只按轴交换 w/d、不平移；
 *       旧实现按方向平移且 N/W 两分支写反 ⇒ N/W 起始件整体偏 18 格。</li>
 * </ol>
 *
 * <p>本用例把原版 4 个锚点的（件数、起始朝向、总包围盒）作为<b>黄金值</b>逐项断言。
 */
public final class TestNetherFortress {

    /** 原版实测黄金值：{anchorX, anchorZ, pieces, dir, minX, maxX, minY, maxY, minZ, maxZ}。 */
    private static final int[][] GOLD = {
        {100, -50,  44, 'E', 1523, 1698, 49, 64,  -864, -766},
        {127, -37, 127, 'S', 1950, 2154, 48, 79,  -636, -478},
        {154, -24, 143, 'W', 2356, 2505, 48, 84,  -435, -265},
        {181, -11, 150, 'N', 2826, 3010, 48, 82,  -289, -128},
    };

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#31 下界要塞件图与原版逐位一致");

        java.util.Set<Character> dirs = new java.util.HashSet<>();
        int crossChunk = 0;
        int chestPieces = 0;
        int throneSpawner = 0;

        for (int[] g : GOLD) {
            int ax = g[0], az = g[1];
            WorldgenRandom rng = new WorldgenRandom(new LegacyRandomSource(0L));
            rng.setLargeFeatureSeed(1234567L, ax, az);
            List<NetherFortressPieces.Piece> ps =
                NetherFortressPieces.generate(rng, ax * 16 + 2, az * 16 + 2);
            BoundingBox tb = NetherFortressPieces.totalBox(ps);
            char dir = NetherFortressPieces.directionOf(ps.get(0));
            dirs.add(dir);

            boolean ok = ps.size() == g[2] && dir == (char) g[3]
                && tb.minX == g[4] && tb.maxX == g[5] && tb.minY == g[6]
                && tb.maxY == g[7] && tb.minZ == g[8] && tb.maxZ == g[9];
            h.expect("锚点(" + ax + "," + az + ") 件数/朝向/包围盒与原版一致"
                    + " [件数 " + ps.size() + "/" + g[2] + " 朝向 " + dir + "/" + (char) g[3]
                    + " box " + tb.minX + ".." + tb.maxX + " / " + tb.minY + ".." + tb.maxY
                    + " / " + tb.minZ + ".." + tb.maxZ + "]", ok);

            if (tb.maxX - tb.minX + 1 > 16 || tb.maxZ - tb.minZ + 1 > 16) crossChunk++;
            for (NetherFortressPieces.Piece p : ps) {
                String t = NetherFortressPieces.typeOf(p);
                if (t.contains("LeftTurn") || t.contains("RightTurn")) chestPieces++;
                if (t.contains("MonsterThrone")) throneSpawner++;
            }
        }

        h.expect("★ 朝向不再单一：4 个锚点覆盖 4 个水平方向（实际 " + dirs + "）", dirs.size() == 4);
        h.expect("★ 结构跨区块（4 个锚点的总包围盒跨度均 > 16 格）：" + crossChunk + "/4", crossChunk == 4);
        h.expect("★ 存在带战利品箱的转角件（CastleSmallCorridorLeft/RightTurn）共 " + chestPieces + " 个",
            chestPieces > 0);
        h.expect("★ 存在 MonsterThrone（含刷怪笼的宝藏房）共 " + throneSpawner + " 个", throneSpawner > 0);

        // ★ 接线断言：生产路径必须走原版随机源（覆盖 ProceduralStructureStart.fortress 的种子重建）。
        //   旧实现用 `picker.nextLong()` 当种子 ⇒ 这里会得到 94 件、包围盒也完全不同。
        com.CharunCore.server.worldgen.structure2.ProceduralStructureStart st =
            com.CharunCore.server.worldgen.structure2.ProceduralStructureStart.fortress(
                1234567L, 100, -50, "fortress", 100, -50);
        BoundingBox wb = st.getBoundingBox();
        h.expect("★ 生产接线走原版随机源 setLargeFeatureSeed(levelSeed,cx,cz)："
                + "锚点(100,-50) 包围盒 " + wb.minX + ".." + wb.maxX + " / " + wb.minY + ".." + wb.maxY
                + " / " + wb.minZ + ".." + wb.maxZ + "（原版 1523..1698 / 49..64 / -864..-766）",
            wb.minX == 1523 && wb.maxX == 1698 && wb.minY == 49
                && wb.maxY == 64 && wb.minZ == -864 && wb.maxZ == -766);

        FarmHarness.teardownAll();
        h.report("#31 下界要塞朝向/连接/宝藏");
    }

    private TestNetherFortress() {}
}
