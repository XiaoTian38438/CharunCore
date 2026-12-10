package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.WorldGenLevel;

import java.util.List;

/** Bug51: 原版 Beardifier —— 结构(村庄/掠夺者前哨/远古城市/试炼密室等)对地形的增密修正。
 *  曾无任何 terrain adaptation -> 结构下方没有"地基", 村庄房屋悬空/嵌地、同一高度。
 *  本实现按原版 Beardifier 的核函数(exp(-len^2/16) 衰减)以方块后处理方式应用:
 *  d>0 回填石/deepslate(地形向结构底部隆起), d<0 挖开方块(解除山体掩埋)。
 *  在 carveOverworld 之后、placeStructures2 之前调用(结构随后覆盖自己的内部空间)。 */
public final class Beardifier {

    private Beardifier() {}

    /** #30 诊断开关：{@code -Dcharun.beardifier.carve=false} 关闭"d<-0.08 挖开方块"分支。 */
    public static final boolean CARVE_ENABLED =
        !"false".equalsIgnoreCase(System.getProperty("charun.beardifier.carve"));

    /** #30 诊断计数：被 carve 分支挖掉的方块总数（跨线程累加，仅诊断用）。 */
    public static volatile long carvedCount = 0;

    public static final class Rigid {
        final BoundingBox box;
        final String adjustment;   // none/beard_thin/beard_box/encapsulate/bury
        final int groundLevelDelta;
        public Rigid(BoundingBox box, String adjustment, int groundLevelDelta) {
            this.box = box; this.adjustment = adjustment; this.groundLevelDelta = groundLevelDelta;
        }
    }

    public record Junction(int x, int y, int z) {}

    /** 与原版一致: 中心距平方 -> exp(-d2/16) 的 12 格衰减核。 */
    private static double kernel(int dx, int dy, int dz) {
        double d2 = dx * (double) dx + (dy + 0.5) * (dy + 0.5) + dz * (double) dz;
        if (d2 > 12.0 * 12.0) return 0.0;
        return Math.exp(-d2 / 16.0);
    }

    private static double beardContribution(int dx, int dy, int dz, int n9) {
        if (dx < -12 || dx >= 12 || n9 < -12 || n9 >= 12 || dz < -12 || dz >= 12) return 0.0;
        double l2 = dx * (double) dx + (dy + 0.5) * (dy + 0.5) + dz * (double) dz;
        if (l2 > 12.0 * 12.0 || l2 < 1.0e-6) return 0.0;
        double l = Math.sqrt(l2);
        // 原版 getBeardContribution(eud.a): 分子/距离用 dy, 衰减核用 n9 并限定 [-12, 11]
        double d3 = -(dy + 0.5) / (l * 1.4142135623730951);
        return d3 * kernel(dx, n9, dz);
    }

    private static double buryContribution(double dx, double dy, double dz) {
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d <= 0.0) return 1.0;
        if (d >= 6.0) return 0.0;
        return 1.0 - d / 6.0;
    }

    /** 计算世界坐标 (x,y,z) 的总修正值(原版 Beardifier.compute)。 */
    public static double compute(int x, int y, int z, List<Rigid> rigids, List<Junction> junctions) {
        double d = 0.0;
        for (Rigid r : rigids) {
            BoundingBox bb = r.box;
            int dx = Math.max(0, Math.max(bb.minX - x, x - bb.maxX));
            int dz = Math.max(0, Math.max(bb.minZ - z, z - bb.maxZ));
            int gy = bb.minY + r.groundLevelDelta;
            int dy = y - gy;
            int n9;
            switch (r.adjustment) {
                case "bury", "beard_thin" -> n9 = dy;
                case "beard_box" -> n9 = Math.max(0, Math.max(gy - y, y - bb.maxY));
                case "encapsulate" -> n9 = Math.max(0, Math.max(bb.minY - y, y - bb.maxY));
                default -> n9 = 0;
            }
            double c = switch (r.adjustment) {
                case "bury" -> buryContribution(dx, n9 / 2.0, dz);
                case "beard_thin", "beard_box" -> beardContribution(dx, dy, dz, n9) * 0.8;
                case "encapsulate" -> buryContribution(dx / 2.0, n9 / 2.0, dz / 2.0) * 0.8;
                default -> 0.0;
            };
            d += c;
        }
        for (Junction j : junctions) {
            int dx = x - j.x, dy = y - j.y, dz = z - j.z;
            d += beardContribution(dx, dy, dz, dy) * 0.4;
        }
        return d;
    }

    /** 对整个区块应用 Beardifier 后处理。rigids/junctions 来自周围 3x3 已注册 start。
     *
     *  <p><b>Bug21 定稿</b>：本方法被拆为两个阶段，由生成器在**不同时机**分别调用：
     *  <ol>
     *    <li>{@link #applyDensity} —— 密度层等效（d&gt;0 回填 / d&lt;0 挖开）。
     *        <b>必须在结构放置之前</b>：结构随后覆盖自己的内部空间。</li>
     *    <li>{@link #applyStubs} —— 桩基（片段地板下方缺支撑时向下填石柱）。
     *        <b>必须在结构放置之后</b>：结构模板会把显式 air 写进地形
     *        （实测 y=86 被某 piece 写成 air），把结构放置前填好的桩基清掉，
     *        导致雪片(snow, template y=0 地板层)悬空 —— 这就是 #21 中 snow 浮空的根因。</li>
     *  </ol>
     *  原先两者都在结构放置之前，桩基成果被结构放置覆盖。 */
    public static void applyToChunk(WorldGenLevel level, Chunk chunk, int chunkX, int chunkZ,
                                    List<Rigid> rigids, List<Junction> junctions) {
        applyDensity(level, chunk, chunkX, chunkZ, rigids, junctions);
        applyStubs(level, chunk, chunkX, chunkZ, rigids, junctions);
    }

    /** 阶段一：密度层等效（d&gt;0 回填石柱 / d&lt;0 挖开可挖方块）。结构放置**之前**调用。 */
    public static void applyDensity(WorldGenLevel level, Chunk chunk, int chunkX, int chunkZ,
                                    List<Rigid> rigids, List<Junction> junctions) {
        if (rigids.isEmpty() && junctions.isEmpty()) return;
        int baseX = chunkX << 4, baseZ = chunkZ << 4;
        int stone = BlockStateHelper.getDefault("stone");
        int deepslate = BlockStateHelper.getDefault("deepslate");
        int minY = level.getMinY(), maxY = level.getMinY() + level.getHeight() - 1;

        // 受影响包围盒 = 全部 rigid 核范围并集, 裁剪到本区块
        int minX = baseX, maxX = baseX + 15, minZ = baseZ, maxZ = baseZ + 15;
        int yMin = maxY, yMax = minY;
        for (Rigid r : rigids) {
            minX = Math.min(minX, r.box.minX - 12); maxX = Math.max(maxX, r.box.maxX + 12);
            minZ = Math.min(minZ, r.box.minZ - 12); maxZ = Math.max(maxZ, r.box.maxZ + 12);
            yMin = Math.min(yMin, Math.max(minY, r.box.minY + r.groundLevelDelta - 12));
            yMax = Math.max(yMax, Math.min(maxY, r.box.maxY + 12));
        }
        for (Junction j : junctions) {
            yMin = Math.min(yMin, Math.max(minY, j.y - 12));
            yMax = Math.max(yMax, Math.min(maxY, j.y + 12));
        }
        minX = Math.max(minX, baseX); maxX = Math.min(maxX, baseX + 15);
        minZ = Math.max(minZ, baseZ); maxZ = Math.min(maxZ, baseZ + 15);

        // Bug#2: 回填的地基要"地表化" —— 原版 Beardifier 在密度层工作, 表面规则随后
        // 正常长草; 我们是方块后处理, 直接填 stone 会留下一圈灰色石壁截断观感。
        // 记录回填格, 收尾时给顶面 1 层草方块、下面 2 层泥土。
        java.util.HashSet<Long> filled = new java.util.HashSet<>();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = yMin; y <= yMax; y++) {
                    double d = compute(x, y, z, rigids, junctions);
                    if (d > 0.08) {
                        int cur = level.getBlock(x, y, z);
                        // 仅当下方已有支撑(或已抵达界底)时才向上延伸地形，避免在陡坡/河谷上方凭空长出悬空水平石板
                        if (cur == 0 && (y <= minY || level.getBlock(x, y - 1, z) != 0)) {
                            level.setBlock(x, y, z, y < 0 ? deepslate : stone);
                            filled.add(((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFFL));
                        }
                    } else if (CARVE_ENABLED && d < -0.08) {
                        int cur = level.getBlock(x, y, z);
                        if (cur != 0 && isCarvable(cur)) {
                            level.setBlock(x, y, z, 0);
                            carvedCount++;
                        }
                    }
                }
            }
        }
        if (!filled.isEmpty()) {
            int grass = BlockStateHelper.getDefault("grass_block");
            int dirt = BlockStateHelper.getDefault("dirt");
            for (long pk : filled) {
                // 算术右移符号扩展 26 位有符号 x/z 与 12 位 y（负坐标曾丢失符号导致地表化失效、整片裸石）
                int x = (int) (pk >> 38);
                int z = (int) (pk << 26 >> 38);
                int y = (int) (pk << 52 >> 52);
                boolean aboveFilled = filled.contains((((long) (x & 0x3FFFFFF)) << 38)
                    | (((long) (z & 0x3FFFFFF)) << 12) | ((y + 1) & 0xFFFL));
                if (aboveFilled) continue;
                int above = level.getBlock(x, y + 1, z);
                String an = BlockStateHelper.getName(above);
                boolean airAbove = above == 0 || (an != null && (an.endsWith("air") || an.endsWith("leaves")
                    || an.endsWith("log") || an.endsWith("water")));
                if (airAbove) {
                    level.setBlock(x, y, z, grass);
                    // 顶面下面两层回填改泥土, 过渡自然
                    for (int dy = 1; dy <= 2; dy++) {
                        long belowKey = (((long) (x & 0x3FFFFFF)) << 38)
                            | (((long) (z & 0x3FFFFFF)) << 12) | ((y - dy) & 0xFFFL);
                        if (filled.contains(belowKey)) {
                            level.setBlock(x, y - dy, z, dirt);
                        }
                    }
                }
            }
        }
    }

    /**
     * 阶段二：桩基 —— 片段地板下方缺支撑时向下填石柱。
     *
     * <p><b>必须在结构放置之后调用</b>（见 {@link #applyToChunk} 的说明）：结构模板会把
     * 显式 air 写进地形，清掉结构放置前填好的地基。
     *
     * <p>对 {@code beard_thin}/{@code beard_box} 片段，从 {@code box.minY + gld - 1} 起
     * 向下逐格检查：遇到 air/水/岩浆就回填 stone（≤28 格），遇到任意实体方块即停
     * （视为触地）。结构已放置后，片段地板下沿的空洞正是它要补的。
     */
    public static void applyStubs(WorldGenLevel level, Chunk chunk, int chunkX, int chunkZ,
                                  List<Rigid> rigids, List<Junction> junctions) {
        if (rigids.isEmpty()) return;
        int baseX = chunkX << 4, baseZ = chunkZ << 4;
        int stone = BlockStateHelper.getDefault("stone");
        int deepslate = BlockStateHelper.getDefault("deepslate");
        int grass = BlockStateHelper.getDefault("grass_block");
        int dirt = BlockStateHelper.getDefault("dirt");
        int minY = level.getMinY();
        for (Rigid r : rigids) {
            if (!r.adjustment.equals("beard_thin") && !r.adjustment.equals("beard_box")) continue;
            int bottom = r.box.minY + r.groundLevelDelta - 1;
            int px0 = Math.max(r.box.minX, baseX), px1 = Math.min(r.box.maxX, baseX + 15);
            int pz0 = Math.max(r.box.minZ, baseZ), pz1 = Math.min(r.box.maxZ, baseZ + 15);
            for (int px = px0; px <= px1; px++) {
                for (int pz = pz0; pz <= pz1; pz++) {
                    int aboveFloor = level.getBlock(px, bottom + 1, pz);
                    if (aboveFloor == 0) continue; // 建筑投影外沿空气格不额外垫起裸石台
                    String aboveName = BlockStateHelper.getName(aboveFloor);
                    boolean dressTop = isStubDressableTop(aboveName);
                    int filledTopY = Integer.MIN_VALUE;
                    int filledBottomY = Integer.MAX_VALUE;
                    for (int y = bottom; y > Math.max(minY, bottom - 28); y--) {
                        int cur = level.getBlock(px, y, pz);
                        if (cur == 0) {
                            level.setBlock(px, y, pz, y < 0 ? deepslate : stone);
                            if (filledTopY == Integer.MIN_VALUE) filledTopY = y;
                            filledBottomY = y;
                            continue;
                        }
                        String cn = BlockStateHelper.getName(cur);
                        if (cn != null && (cn.equals("water") || cn.equals("lava"))) {
                            level.setBlock(px, y, pz, y < 0 ? deepslate : stone);
                            if (filledTopY == Integer.MIN_VALUE) filledTopY = y;
                            filledBottomY = y;
                            continue;
                        }
                        break; // 触地(任意实体方块) —— 桩到此为止
                    }
                    if (dressTop && filledTopY == bottom) {
                        level.setBlock(px, bottom, pz, grass);
                        for (int dy = 1; dy <= 2 && (bottom - dy) >= filledBottomY; dy++) {
                            level.setBlock(px, bottom - dy, pz, dirt);
                        }
                    }
                }
            }
        }
    }

    private static boolean isStubDressableTop(String name) {
        if (name == null) return false;
        if (name.startsWith("minecraft:")) name = name.substring(10);
        return name.equals("snow") || name.equals("short_grass") || name.equals("tall_grass")
            || name.contains("fence") || name.contains("carpet") || name.contains("door")
            || name.contains("wall") || name.equals("dirt_path") || name.equals("grass_block");
    }

    private static boolean isCarvable(int state) {
        String n = BlockStateHelper.getName(state);
        if (n == null) return false;
        if (n.startsWith("minecraft:")) n = n.substring(10);
        return n.equals("stone") || n.equals("deepslate") || n.equals("dirt")
            || n.equals("grass_block") || n.equals("gravel") || n.equals("sand")
            || n.equals("sandstone") || n.equals("tuff") || n.equals("granite")
            || n.equals("diorite") || n.equals("andesite") || n.equals("netherrack")
            || n.equals("end_stone") || n.equals("water") || n.equals("lava");
    }
}
