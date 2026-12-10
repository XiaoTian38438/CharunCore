package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import org.cloudburstmc.nbt.NbtMap;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 【#155】端到端检查：生成一个真实村庄，统计 `chest` 方块与它们的方块实体。
 *
 * <p>回答"村庄箱子里没有战利品"到底断在哪一环：
 * <ul>
 *   <li>模板里有 `LootTable`（{@link ProbeLootChests} 已证 62 个容器都有）；</li>
 *   <li>战利品表能产出物品（同前，每表 2~5 格）；</li>
 *   <li>⇒ 若世界里 `chest` 方块存在但 **BE 为 null / 没有 LootTable**，问题在放置或存档。</li>
 * </ul>
 */
public final class ProbeVillageChests {

    private static final int[][] ANCHORS = {{-385, -315}, {-365, -94}};

    public static void main(String[] args) {
        BlockStateHelper.init();
        long seed = 1234567L;
        int chestId = BlockStateHelper.getDefault("chest");
        int trappedId = BlockStateHelper.getDefault("trapped_chest");

        for (int[] a : ANCHORS) {
            int acx = a[0], acz = a[1];
            DensityRouterChunkGenerator gen =
                new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
            Map<String, Integer> stat = new LinkedHashMap<>();
            int chests = 0, withLoot = 0, beNull = 0, beNoLoot = 0;
            java.util.List<String> samples = new java.util.ArrayList<>();
            for (int dx = -6; dx <= 6; dx++) {
                for (int dz = -6; dz <= 6; dz++) {
                    int cx = acx + dx, cz = acz + dz;
                    Chunk c;
                    try {
                        c = gen.generate(cx, cz);
                    } catch (Throwable t) {
                        continue;
                    }
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            for (int y = -64; y < 200; y++) {
                                int st = c.getBlock(x, y, z);
                                if (st != chestId && st != trappedId) continue;
                                chests++;
                                int wx = (cx << 4) + x, wz = (cz << 4) + z;
                                NbtMap be = c.getBlockEntity(x, y, z);
                                if (be == null) {
                                    beNull++;
                                    if (samples.size() < 8) samples.add(wx + "," + y + "," + wz + " BE=null");
                                } else if (!be.containsKey("LootTable")) {
                                    beNoLoot++;
                                    if (samples.size() < 8) {
                                        samples.add(wx + "," + y + "," + wz + " BE keys=" + be.keySet());
                                    }
                                } else {
                                    withLoot++;
                                    stat.merge(be.getString("LootTable"), 1, Integer::sum);
                                }
                            }
                        }
                    }
                }
            }
            System.out.println("=== 锚点 (" + acx + "," + acz + ") 附近 13×13 区块 ===");
            System.out.println("  chest 方块 " + chests + "：有 LootTable " + withLoot
                + "，BE 为 null " + beNull + "，BE 存在但无 LootTable " + beNoLoot);
            for (String s : samples) System.out.println("  样本 " + s);
            stat.forEach((k, v) -> System.out.println("   " + k + " × " + v));
        }
    }
}
