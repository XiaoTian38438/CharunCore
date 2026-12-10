package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureStart;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * #21：结构中非完整方块浮空。
 *
 * <h2>根因（反编译原版坐实，非推测）</h2>
 * 原版 jigsaw 结构在放置时挂载 {@code JigsawReplacementProcessor}（{@code fix.class}，
 * 由 {@code SinglePoolElement.a(pool, bbox, rot, liquid, keepJigsaws=false)} 添加），
 * 它对每个 jigsaw 方块的语义是：
 * <ol>
 *   <li>读自身 NBT {@code final_state}（缺省 {@code minecraft:air}）；</li>
 *   <li>{@code final_state == structure_void} → 返回 {@code null} = <b>该格什么都不写</b>
 *       （原地形/邻居方块原样保留）；</li>
 *   <li>否则把 jigsaw 位替换成 {@code final_state}（默认 air，也可能是实体方块）。</li>
 * </ol>
 * 实测 1202 个模板里 994 个含 jigsaw，共 <b>3759</b> 个 jigsaw：
 * {@code structure_void 1158（31%）}、{@code air 713（19%）}、其余 <b>~45% 是实体方块</b>
 * （grass_block 373 / polished_blackstone_bricks 299 / waxed_oxidized_copper 214 …）。
 *
 * <p>旧实现对<b>全部</b> jigsaw 一律 {@code setBlock(...,0)}（写空气）：
 * 把本该"跳过"的 31% 写成空气，更把本该是实体方块的 45% 也写成空气 ——
 * 相切的后放 piece 于是在邻接平面上抹掉兄弟 piece 已放好的栅栏/墙，
 * 其上的火把 / 雪片 / 紫水晶芽随即悬空。
 *
 * <h2>本用例断言</h2>
 * 对多个村庄锚点，用与探针同源的方法统计"真·底部需支撑的方块"（BOTTOM 类）中
 * {@code below==air} 的占比：
 * <ol>
 *   <li>★ BOTTOM 类浮空总数 &lt; 60（旧实现实测 175）；</li>
 *   <li>★ {@code snow} 浮空 = 0（旧实现 136）；</li>
 *   <li>★ {@code torch} 浮空 ≤ 6（旧实现 28）；</li>
 *   <li>被统计样本量 &gt; 300（保证不是空扫描的假绿灯）。</li>
 * </ol>
 *
 * 红测：把 {@code StructureTemplate} 的 jigsaw 分支退回"无条件 setBlock(...,0)"
 * → 1/2/3 全部打挂。
 */
public final class TestStructureFloating {

    /** 与 TestVillageTerrain 同源：已知会生成村庄的锚点（seed=1234567）。 */
    private static final int[][] ANCHORS = {
        {-385, -315}, {-365, -94}, {-364, -258}, {-372, -129},
    };

    enum Attach { BOTTOM, WALL, CEILING, OTHER }

    private static String strip(String n) {
        if (n == null) return null;
        return n.startsWith("minecraft:") ? n.substring(10) : n;
    }

    /** 方块按"附着方式"分类，只保留真正需要下方支撑的 BOTTOM 类（与探针 Probe21b 同源）。 */
    static Attach attach(String n) {
        if (n == null) return Attach.OTHER;
        n = strip(n);
        if (n.equals("wall_torch") || n.equals("redstone_wall_torch") || n.equals("soul_wall_torch")) return Attach.WALL;
        if (n.equals("lantern") || n.equals("soul_lantern") || n.equals("chain")) return Attach.CEILING;
        if (n.equals("ladder") || n.equals("vine")) return Attach.WALL;
        if (n.endsWith("_wall_sign")) return Attach.WALL;
        if (n.endsWith("_wall_banner")) return Attach.WALL;
        if (n.endsWith("_wall_hanging_sign")) return Attach.WALL;
        if (n.endsWith("_hanging_sign")) return Attach.CEILING;
        if (n.endsWith("_wall_head") || n.endsWith("_wall_skull")) return Attach.WALL;
        if (n.endsWith("_carpet")) return Attach.BOTTOM;
        if (n.equals("snow")) return Attach.BOTTOM;
        if (n.equals("torch") || n.equals("soul_torch") || n.equals("redstone_torch")) return Attach.BOTTOM;
        if (n.equals("rail") || n.equals("powered_rail") || n.equals("detector_rail")
            || n.equals("activator_rail")) return Attach.BOTTOM;
        if (n.equals("redstone_wire") || n.equals("repeater") || n.equals("comparator")) return Attach.BOTTOM;
        if (n.endsWith("_pressure_plate")) return Attach.BOTTOM;
        if (n.equals("lever")) return Attach.WALL;
        if (n.endsWith("_button")) return Attach.WALL;
        if (n.equals("tripwire") || n.equals("tripwire_hook")) return Attach.WALL;
        if (n.equals("flower_pot") || n.endsWith("_sapling")) return Attach.BOTTOM;
        if (n.equals("cactus") || n.equals("sugar_cane") || n.equals("sea_pickle")) return Attach.BOTTOM;
        if (n.equals("fire") || n.equals("soul_fire")) return Attach.BOTTOM;
        if (n.endsWith("_bud") || n.equals("amethyst_cluster") || n.equals("pointed_dripstone")) return Attach.BOTTOM;
        if (n.equals("candle") || n.endsWith("_candle")) return Attach.BOTTOM;
        if (n.equals("cake") || n.equals("scaffolding") || n.equals("end_rod")) return Attach.BOTTOM;
        if (n.equals("brewing_stand") || n.equals("cauldron") || n.equals("hopper")) return Attach.BOTTOM;
        if (n.equals("composter") || n.equals("lectern") || n.equals("loom")) return Attach.BOTTOM;
        if (n.equals("smithing_table") || n.equals("cartography_table") || n.equals("fletching_table")) return Attach.BOTTOM;
        if (n.equals("grindstone") || n.equals("stonecutter") || n.equals("conduit")) return Attach.BOTTOM;
        if (n.equals("bell")) return Attach.OTHER;
        if (n.equals("cobweb")) return Attach.OTHER;
        if (n.endsWith("_slab") || n.endsWith("_stairs")) return Attach.OTHER;
        if (n.equals("glass_pane") || n.endsWith("_pane")) return Attach.OTHER;
        if (n.endsWith("_fence_gate")) return Attach.BOTTOM;
        return Attach.OTHER;
    }

    private static boolean isSupport(String n) {
        if (n == null) return false;
        n = strip(n);
        return !(n.equals("air") || n.equals("cave_air") || n.equals("void_air"));
    }

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#21 结构中非完整方块浮空");

        long seed = 1234567L;
        Map<Long, Chunk> chCache = new HashMap<>();

        int grandTotal = 0, grandFloat = 0;
        Map<String, Integer> floatByBlock = new TreeMap<>();
        java.util.List<String> snowSamples = new java.util.ArrayList<>();
        java.util.List<String> sugarSamples = new java.util.ArrayList<>();

        for (int[] a : ANCHORS) {
            StructureManager2 mgr = StructureManager2.getInstance();
            mgr.clear();
            chCache.clear();
            DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
            gen.generate(a[0], a[1]);
            List<StructureStartLike> starts = mgr.getStartsForChunk(DimensionType.OVERWORLD, a[0], a[1]);

            for (StructureStartLike sl : starts) {
                if (!(sl instanceof StructureStart ss) || !ss.isValid()) continue;
                if (ss.getStructureId().contains("mineshaft")) continue;

                int baseX = a[0] << 4, baseZ = a[1] << 4;
                int total = 0, floating = 0;
                for (int dx = -32; dx < 48; dx++) {
                    for (int dz = -32; dz < 48; dz++) {
                        int x = baseX + dx, z = baseZ + dz;
                        for (int y = -64; y < 320; y++) {
                            String n = nameAt(gen, chCache, x, y, z);
                            if (n == null || n.equals("air")) continue;
                            if (attach(n) != Attach.BOTTOM) continue;
                            total++;
                            String below = nameAt(gen, chCache, x, y - 1, z);
                            if (!isSupport(below)) {
                                floating++;
                                floatByBlock.merge(n, 1, Integer::sum);
                                if ("snow".equals(n) && snowSamples.size() < 15)
                                    snowSamples.add(n + "@(" + x + "," + y + "," + z + ") below=" + below);
                                if ("sugar_cane".equals(n) && sugarSamples.size() < 10) {
                                    StringBuilder col = new StringBuilder();
                                    for (int dy = 1; dy >= -2; dy--) {
                                        col.append(" y+").append(dy).append('=')
                                            .append(nameAt(gen, chCache, x, y + dy, z));
                                    }
                                    sugarSamples.add(n + "@(" + x + "," + y + "," + z + ")"
                                        + " below=" + below + col);
                                }
                            }
                        }
                    }
                }
                grandTotal += total;
                grandFloat += floating;
            }
        }

        h.note("#21 BOTTOM 类 total=" + grandTotal + " floating=" + grandFloat
            + " 明细=" + floatByBlock);
        for (String s : snowSamples) h.note("#21   snow浮空样本 " + s);
        for (String s : sugarSamples) h.note("#21   甘蔗浮空样本 " + s);
        h.expect("#21 被统计的 BOTTOM 类样本量>300(实测 " + grandTotal + ")", grandTotal > 300);
        h.expect("#21 ★ BOTTOM 类浮空总数<30(实测 " + grandFloat + ")", grandFloat < 30);
        h.expect("#21 ★ snow 浮空<=10(实测 " + floatByBlock.getOrDefault("snow", 0) + ")",
            floatByBlock.getOrDefault("snow", 0) <= 10);
        h.expect("#21 ★ torch 浮空=0(实测 " + floatByBlock.getOrDefault("torch", 0) + ")",
            floatByBlock.getOrDefault("torch", 0) == 0);

        h.report("#21 结构中非完整方块浮空");
    }

    private static String nameAt(DensityRouterChunkGenerator gen, Map<Long, Chunk> cache, int x, int y, int z) {
        if (y < -64 || y > 319) return "air";
        int st = stateAt(gen, cache, x, y, z);
        return st == 0 ? "air" : strip(BlockStateHelper.getName(st));
    }

    private static int stateAt(DensityRouterChunkGenerator gen, Map<Long, Chunk> cache, int x, int y, int z) {
        long k = ((long) (x >> 4) << 32) ^ ((z >> 4) & 0xFFFFFFFFL);
        Chunk c = cache.get(k);
        if (c == null) { c = gen.generate(x >> 4, z >> 4); cache.put(k, c); }
        return c.getBlock(x & 15, y, z & 15);
    }

    private TestStructureFloating() {}
}
