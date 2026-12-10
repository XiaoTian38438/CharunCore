package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

/**
 * #43 诊断：下界要塞到底有没有放烈焰人刷怪笼。
 *
 * <p>用户报"下界要塞我没找到烈焰人刷怪笼"。已知代码在 `NetherFortressPieces.CastleSmallCorridor`
 * （`MonsterThrone` 变体）里 `l.setBlock(spawner)` + `setBlockEntity(spawnerNbt)`，
 * 且 #31 曾修过"只放一次"守卫导致的永久跳过。
 *
 * <p>本探针扫一片下界区块，统计：要塞件数（用 `nether_bricks` 计数近似）、`spawner` 方块数、
 * 每个 spawner 的 BE `SpawnData.entity.id`。
 */
public final class ProbeFortressSpawner {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int x0 = args.length > 2 ? Integer.parseInt(args[2]) : -n;
        int z0 = args.length > 3 ? Integer.parseInt(args[3]) : x0;

        int spawnerState = BlockStateHelper.getDefault("spawner");
        int bricksState = BlockStateHelper.getDefault("nether_bricks");
        System.out.println("[诊断] spawner stateId=" + spawnerState
            + " nether_bricks stateId=" + bricksState + " 区域=" + n + "x" + n
            + " X[" + x0 + ".." + (x0 + n - 1) + "] Z[" + z0 + ".." + (z0 + n - 1) + "]");

        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(seed, DimensionType.THE_NETHER);

        int spawners = 0, bricks = 0, chunks = 0, blaze = 0, other = 0;
        StringBuilder detail = new StringBuilder();
        for (int cx = x0; cx < x0 + n; cx++) {
            for (int cz = z0; cz < z0 + n; cz++) {
                Chunk c = gen.generate(cx, cz);
                chunks++;
                for (int y = -64; y < 200; y++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int st = c.getBlock(lx, y, lz);
                            if (st == spawnerState) {
                                spawners++;
                                if (detail.length() < 400) {
                                    detail.append(" @").append((cx << 4) + lx).append(",")
                                          .append(y).append(",").append((cz << 4) + lz);
                                }
                                org.cloudburstmc.nbt.NbtMap be = c.getBlockEntity(lx, y, lz);
                                String mob = null;
                                if (be != null && be.get("SpawnData") instanceof org.cloudburstmc.nbt.NbtMap sd) {
                                    if (sd.get("entity") instanceof org.cloudburstmc.nbt.NbtMap e) {
                                        mob = e.getString("id", null);
                                    }
                                    if (mob == null) mob = sd.getString("id", null);
                                }
                                if ("minecraft:blaze".equals(mob)) blaze++;
                                else { other++; if (detail.length() < 400) detail.append("[mob=").append(mob).append("]"); }
                            } else if (st == bricksState) {
                                bricks++;
                            }
                        }
                    }
                }
            }
        }
        System.out.println("[诊断] 区块=" + chunks + " 下界砖=" + bricks
            + " 刷怪笼=" + spawners + "（blaze=" + blaze + " 其它=" + other + "）");
        if (spawners > 0) System.out.println("[诊断] 位置:" + detail);
        System.out.println("[诊断] 判定: " + (spawners > 0 ? "要塞里确实放了刷怪笼" : "★ 一个刷怪笼都没有"));
        System.exit(0);
    }

    private ProbeFortressSpawner() { }
}
