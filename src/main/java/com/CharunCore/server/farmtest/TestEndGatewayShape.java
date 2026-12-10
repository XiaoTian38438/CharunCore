package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.entity.EndDragonFight;

/**
 * 【#197】末地折跃门：**外观与原版 {@code EndGatewayFeature} 逐格一致**。
 *
 * <p>原版在一个 3×5×3 盒子里（dx,dz ∈ [-1,1]；dy ∈ [-2,2]）按三条规则落块：
 * <pre>
 *   中心                    -> end_gateway（带 BE，ExitPortal 指向外岛）
 *   dy == 0 的其余 8 格      -> AIR（门平面清空）
 *   dy == ±2 且 dx==dz==0    -> BEDROCK（上下中柱）
 *   其余 (恰好 x/z 之一为 0) -> BEDROCK（上下"十字帽"）
 *   四角 (dx、dz 都非 0)     -> AIR
 * </pre>
 * 旧实现是 2×2×2 门 + 5×5 基岩地板 + 四角立柱（自定义形状），实机"折跃门样式不对"。
 *
 * <p>红测：`-Dcharun.legacyWall=true` 不影响这里；改回旧布局会让本用例直接红。
 */
public final class TestEndGatewayShape {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.THE_END, 0, 200, 0);
        FarmHarness.section("#197 折跃门外观（原版 EndGatewayFeature 布局）");

        // 选一个远离出生点的坐标，避免踩到祭坛
        int gx = 40, gy = 100, gz = 40;
        EndDragonFight.placeGatewayForTest(gx, gy, gz);

        h.expect("★ 中心是 end_gateway（实测 " + h.name(gx, gy, gz) + "）",
            "end_gateway".equals(h.name(gx, gy, gz)));

        int bedrockOk = 0, bedrockWant = 0, airOk = 0, airWant = 0;
        StringBuilder bad = new StringBuilder();
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    boolean sx = dx == 0, sy = dy == 0, sz = dz == 0;
                    boolean dy2 = Math.abs(dy) == 2;
                    if (sx && sy && sz) continue;                   // 中心已断言
                    String want;
                    if (sy) want = "air";
                    else if (dy2 && sx && sz) want = "bedrock";
                    else if ((!sx && !sz) || dy2) want = "air";
                    else want = "bedrock";
                    String got = h.name(gx + dx, gy + dy, gz + dz);
                    if ("bedrock".equals(want)) {
                        bedrockWant++;
                        if ("bedrock".equals(got)) bedrockOk++;
                        else if (bad.length() < 160) bad.append(" (" + dx + "," + dy + "," + dz + ")want bed got " + got);
                    } else {
                        airWant++;
                        if ("air".equals(got)) airOk++;
                        else if (bad.length() < 160) bad.append(" (" + dx + "," + dy + "," + dz + ")want air got " + got);
                    }
                }
            }
        }
        h.note("基岩格 " + bedrockOk + "/" + bedrockWant + "，空气格 " + airOk + "/" + airWant
            + (bad.length() > 0 ? "；异常" + bad : ""));
        h.expect("★ 上下中柱 + 十字帽共 12 格基岩全部到位", bedrockOk == bedrockWant);
        h.expect("★ 门平面与四角全部清空（原版只有一扇门，没有地板/立柱）", airOk == airWant);
        h.expect("★ 上下各只 6 格基岩（不是 5×5 平台）", bedrockWant == 12);

        // 门方块实体：ExitPortal 必须是落点
        Chunk c = com.CharunCore.server.world.WorldManager
            .getChunkCached(DimensionType.THE_END, gx >> 4, gz >> 4);
        org.cloudburstmc.nbt.NbtMap be = c == null ? null : c.getBlockEntity(gx & 15, gy, gz & 15);
        h.expect("★ 门方块带方块实体", be != null);
        if (be != null) {
            h.expect("★ BE id = minecraft:end_gateway（实测 " + be.getString("id", "") + "）",
                "minecraft:end_gateway".equals(be.getString("id", "")));
            h.expect("★ BE 带 ExitPortal（原版落点）", be.containsKey("ExitPortal"));
        }

        // 环位坐标：原版公式（floor(96cos), y=75）
        int[] p0 = EndDragonFight.scatterPositionForTest(0);
        h.note("环位 0 = (" + p0[0] + "," + p0[1] + "," + p0[2] + ")");
        h.expect("★ 环位 y 恒为 75（原版悬空门，不是贴地）", p0[1] == 75);
        h.expect("★ 环位在半径 96 的环上（实测 " + Math.hypot(p0[0], p0[2]) + "）",
            Math.abs(Math.hypot(p0[0], p0[2]) - 96) < 1.5);

        // ── 落点安全：**绝不能把人送进虚空**（#199） ──
        // 取主岛外侧（半径 400，原版这一带是空海）当一个"可能没地"的落点。
        FarmHarness.section("#199 折跃门落点：任何情况都必须踩得到东西");
        int lx = 400, lz = 400;
        com.CharunCore.server.world.WorldManager.getChunk(DimensionType.THE_END, lx >> 4, lz >> 4);
        com.CharunCore.server.network.NetworkHandler bot = h.addPlayer(0.5, 201, 0.5);
        int[] land = bot.testGatewayLanding(lx, lz, 75);
        h.note("落点 = (" + land[0] + "," + land[1] + "," + land[2] + ")，脚下方块 = "
            + h.name(land[0], land[1] - 1, land[2]));
        h.expect("★ 落点 Y 合法（不是 -1 / 0 / 越界）", land[1] > 0 && land[1] < 250);
        String below = h.name(land[0], land[1] - 1, land[2]);
        h.expect("★ 落点下方**必须有实心方块**（虚空必须补平台，实测 " + below + "）",
            !h.isAir(land[0], land[1] - 1, land[2])
                && below != null && !below.contains("water"));
        h.expect("★ 落点上方 2 格可站人（不被方块卡住）",
            h.isAir(land[0], land[1], land[2]) && h.isAir(land[0], land[1] + 1, land[2]));

        // ── 落点旁的返程门：几何要与环位门一致，BE 要指回主岛 ──
        int rgx = land[0] + 4, rgy = land[1], rgz = land[2];
        h.expect("★ 落点旁有返程门（实测 " + h.name(rgx, rgy, rgz) + "）",
            "end_gateway".equals(h.name(rgx, rgy, rgz)));
        int rbed = 0;
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    boolean sx = dx == 0, sy = dy == 0, sz = dz == 0;
                    if (sx && sy && sz) continue;
                    boolean dy2 = Math.abs(dy) == 2;
                    boolean wantBed;
                    if (sy) wantBed = false;                       // 门平面清空
                    else if (dy2 && sx && sz) wantBed = true;      // 上下中柱
                    else if ((!sx && !sz) || dy2) wantBed = false;  // 四角 / 其余
                    else wantBed = true;                           // 十字帽
                    if (!wantBed) continue;
                    if ("bedrock".equals(h.name(rgx + dx, rgy + dy, rgz + dz))) rbed++;
                }
            }
        }
        h.expect("★ 返程门也是 12 格基岩十字帽（实测 " + rbed + "）", rbed == 12);

        Chunk rc = com.CharunCore.server.world.WorldManager
            .getChunkCached(DimensionType.THE_END, rgx >> 4, rgz >> 4);
        org.cloudburstmc.nbt.NbtMap rbe = rc == null ? null : rc.getBlockEntity(rgx & 15, rgy, rgz & 15);
        h.expect("★ 返程门带方块实体", rbe != null);
        if (rbe != null) {
            h.expect("★ 返程门 ExactTeleport=1（原版外岛返程门语义）",
                rbe.getByte("ExactTeleport") == 1);
            boolean pointsHome = rbe.containsKey("ExitPortal");
            h.note("返程门 ExitPortal = " + (pointsHome ? rbe.getIntArray("ExitPortal") : null));
            h.expect("★ 返程门 ExitPortal 指向主岛中心附近", pointsHome
                && Math.abs(rbe.getIntArray("ExitPortal")[0]) <= 4
                && Math.abs(rbe.getIntArray("ExitPortal")[2]) <= 4);
        }

        // ── 出口方向：沿径向外推时必须能找到陆地（#199 续） ──
        FarmHarness.section("#199 出口目标：沿径向外推能找到陆地");
        int[] radii = {1024, 1280, 1536};
        int[] hits = new int[radii.length];
        for (int ri = 0; ri < radii.length; ri++) {
            int rad = radii[ri];
            for (int k = 0; k < 8; k++) {
                double a2 = k * Math.PI * 2.0 / 8;
                int px = (int) Math.floor(Math.cos(a2) * rad);
                int pz = (int) Math.floor(Math.sin(a2) * rad);
                com.CharunCore.server.world.WorldManager.getChunk(DimensionType.THE_END, px >> 4, pz >> 4);
                boolean any = false;
                for (int y = 120; y >= 30 && !any; y--) {
                    if (!h.isAir(px, y, pz)) any = true;
                }
                if (any) hits[ri]++;
            }
            h.note("半径 " + rad + "：8 个方向中有陆地 " + hits[ri] + " 个");
        }
        int best = Math.max(hits[0], Math.max(hits[1], hits[2]));
        // 折跃门的落点搜索从 1024 起每 16 格外推，直到 2200 ⇒ 到 1280 时已覆盖多数方向
        h.expect("★ 1024~1536 之间至少一半方向能找到陆地（最好 " + best + "/8）", best >= 4);

        FarmHarness.teardownAll();
        h.report("#197 折跃门外观");
    }

    private TestEndGatewayShape() {}
}
