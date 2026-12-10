package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.structure2.NetherFortressPieces;

/**
 * #43 "下界要塞我没找到烈焰人刷怪笼" —— 实测结论：**要塞里有刷怪笼，而且都是烈焰人**。
 *
 * <p>这一条是**负结果**（不是 bug），但值得钉成用例，因为：
 * <ol>
 *   <li>要塞很稀疏（原版间距 27 区块），用户"没找到"很正常 —— 本用例给出可复现的坐标；</li>
 *   <li>#31 曾修过"只放一次"守卫导致的**永久跳过**（`hasPlacedSpawner` + 3×3 写窗口），
 *       这类回归一旦发生就会静默地"房间有、笼子没有"，必须有用例盯着。</li>
 * </ol>
 *
 * <p>区域 X[0..5] Z[-8..-3]（36 区块，种子 1234567）里有一座要塞：
 * 下界砖 3000+ 块、刷怪笼 2 个（@34,63,-86 与 @58,63,-73），两者的 BE 都是
 * {@code SpawnData.entity.id = minecraft:blaze}。
 */
public final class TestFortressSpawner {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#43 下界要塞烈焰人刷怪笼");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);

        int spawnerState = BlockStateHelper.getDefault("spawner");
        int bricksState = BlockStateHelper.getDefault("nether_bricks");
        h.expect("基础方块 id 可解析（spawner=" + spawnerState + " nether_bricks="
            + bricksState + "）", spawnerState > 0 && bricksState > 0);

        int x0 = 0, z0 = -8, n = 6;
        Stats st = scan(x0, z0, n, false);
        h.note("区域 X[" + x0 + ".." + (x0 + n - 1) + "] Z[" + z0 + ".." + (z0 + n - 1)
            + "]: 下界砖=" + st.bricks + " 刷怪笼=" + st.spawners + "（blaze=" + st.blaze + "）");

        h.expect("A1 要塞存在（下界砖 " + st.bricks + " > 1000）", st.bricks > 1000);
        h.expect("A2 ★ 要塞里有刷怪笼（" + st.spawners + " ≥ 1）", st.spawners >= 1);
        h.expect("A3 ★ 每个刷怪笼的 BE 都是烈焰人（blaze=" + st.blaze
            + " / spawner=" + st.spawners + "）", st.spawners >= 1 && st.blaze == st.spawners);
        // ★ 阈值取 8 而不是 20：王座厅地面是 7×7，但 5×5×5 盒里还含空气（厅内空间），
        //   实测两个笼子分别是 11 / 20+ 块砖。这里只判"不是裸放在野外"。
        h.expect("A4 刷怪笼在砖房内（每个笼子 5×5×5 内至少 8 块下界砖，最少 "
            + st.minBricksAround + "）", st.spawners >= 1 && st.minBricksAround >= 8);

        // ── B 红测：复现 #31 修复前的"守卫导致永久跳过" ──
        NetherFortressPieces.LEGACY_NO_SPAWNER = true;
        Stats red = scan(x0, z0, n, false);
        NetherFortressPieces.LEGACY_NO_SPAWNER = false;
        h.expect("B1 ★ 红测（跳过放笼子）：要塞仍在（砖 " + red.bricks + "）但刷怪笼 = 0（实测 "
            + red.spawners + "）", red.bricks > 1000 && red.spawners == 0);

        h.report("#43 fortress");
    }

    private static final class Stats {
        int bricks, spawners, blaze, minBricksAround = Integer.MAX_VALUE;
    }

    private static Stats scan(int x0, int z0, int n, boolean unused) {
        Stats s = new Stats();
        int spawnerState = BlockStateHelper.getDefault("spawner");
        int bricksState = BlockStateHelper.getDefault("nether_bricks");
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.THE_NETHER);
        for (int cx = x0; cx < x0 + n; cx++) {
            for (int cz = z0; cz < z0 + n; cz++) {
                Chunk c = gen.generate(cx, cz);
                for (int y = -64; y < 200; y++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int st = c.getBlock(lx, y, lz);
                            if (st == bricksState) { s.bricks++; continue; }
                            if (st != spawnerState) continue;
                            s.spawners++;
                            org.cloudburstmc.nbt.NbtMap be = c.getBlockEntity(lx, y, lz);
                            String mob = null;
                            if (be != null && be.get("SpawnData") instanceof org.cloudburstmc.nbt.NbtMap sd) {
                                if (sd.get("entity") instanceof org.cloudburstmc.nbt.NbtMap e) {
                                    mob = e.getString("id", null);
                                }
                                if (mob == null) mob = sd.getString("id", null);
                            }
                            if ("minecraft:blaze".equals(mob)) s.blaze++;
                            int around = 0;
                            for (int dx = -2; dx <= 2; dx++)
                                for (int dy = -2; dy <= 2; dy++)
                                    for (int dz = -2; dz <= 2; dz++)
                                        if (c.getBlock(lx + dx, y + dy, lz + dz) == bricksState) around++;
                            s.minBricksAround = Math.min(s.minBricksAround, around);
                        }
                    }
                }
            }
        }
        return s;
    }

    private TestFortressSpawner() { }
}
