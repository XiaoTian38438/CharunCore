package com.CharunCore.server.world;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.feature.vanilla.BlockPredicates;

import java.util.Set;

/**
 * 原版 {@code net.minecraft.world.level.portal.PortalShape} 的忠实移植。
 *
 * <h2>为什么需要它（#23）</h2>
 * 旧实现 {@code NetworkHandler#tryIgniteNetherPortal} 是"以火为中心向四周扫描、要求门框完整"的
 * 自制算法，与原版有三处语义差异，正是玩家报告的两个症状：
 * <ol>
 *   <li><b>四角必须放方块</b> —— 旧算法把底行/顶行的校验从 {@code minW-1} 扫到 {@code maxW+1}，
 *       把**四个角**也纳入必检；原版 {@code hasTopFrame} 只校验宽度方向那一排、
 *       左右立柱只校验高度方向，**四个角从不检查**（原版允许缺角）。</li>
 *   <li><b>只有内侧明火才行</b> —— 旧代码只在"右键点到的方块是黑曜石"时才尝试点燃，
 *       而原版是在 {@code BaseFireBlock#onPlace} 里**任何一次火方块被放下**（打火石/火焰弹/
 *       <b>火焰蔓延</b>/岩浆引燃）都检查一次门框。所以"木板放在黑曜石边、火烧过去"在原版能开门，
 *       在旧实现里不会。</li>
 *   <li>尺寸上限/下限、内部是否允许已有火、门的"轴"判定等细节也都按原版重写。</li>
 * </ol>
 *
 * <h2>原版算法（反编译 {@code fma}，1.21.11）</h2>
 * 给定一个"候选内部格"与轴：
 * <ol>
 *   <li>先向下走到内部最底行；</li>
 *   <li>沿"右方向的反向"走到该方向的尽头（尽头外侧必须是黑曜石）→ 得到 {@code bottomLeft}；</li>
 *   <li>沿"右方向"量出宽度（外侧必须是黑曜石，且扫描途中脚下必须是黑曜石）；</li>
 *   <li>向上量出高度（每层左右立柱都必须是黑曜石、内部必须是"空"）；</li>
 *   <li>顶行（宽度方向一排）必须是黑曜石 —— <b>不含四角</b>；</li>
 *   <li>宽度 ∈ [2,21] 且高度 ∈ [3,21] 才算有效。</li>
 * </ol>
 * 其中"空"= 空气 / {@code #minecraft:fire} / 已有的下界传送门方块（所以内部残留的火不影响判定）。
 */
public final class PortalShape {

    public static final int MIN_WIDTH = 2;
    public static final int MAX_WIDTH = 21;
    public static final int MIN_HEIGHT = 3;
    public static final int MAX_HEIGHT = 21;

    private static volatile Set<String> fireTag;

    private final DimensionType dim;
    /** true = 轴为 X（门面朝南北，宽度沿 X）；false = 轴为 Z。 */
    private final boolean xAxis;
    /** 内部已有的下界传送门方块数量（原版 numPortalBlocks）。 */
    private final int numPortalBlocks;
    /** 内部"远端"那一列（原版 bottomLeft；宽度沿 {@link #rx}/{@link #rz} 反向展开）。 */
    private final int bx, by, bz;
    private final int width, height;

    /** 宽度方向步进：轴 X → WEST(-1,0)；轴 Z → SOUTH(0,+1)（原版 rightDir）。 */
    private final int rx, rz;

    private PortalShape(DimensionType dim, boolean xAxis, int numPortalBlocks,
                        int bx, int by, int bz, int width, int height) {
        this.dim = dim;
        this.xAxis = xAxis;
        this.numPortalBlocks = numPortalBlocks;
        this.bx = bx;
        this.by = by;
        this.bz = bz;
        this.width = width;
        this.height = height;
        this.rx = xAxis ? -1 : 0;
        this.rz = xAxis ? 0 : 1;
    }

    // ======================================================================
    // 对外入口
    // ======================================================================

    /**
     * 原版 {@code BaseFireBlock#onPlace} 的那一步：在"火被放下的位置"寻找**尚未点燃**的门框
     * 并填满传送门方块。先试 X 轴再试 Z 轴（原版 {@code findEmptyPortalShape(level,pos,Axis.X)}
     * 内部就是这么回退的）。
     *
     * @return 是否真的点燃了一座传送门
     */
    public static boolean tryIgnite(DimensionType dim, int x, int y, int z) {
        PortalShape s = findEmptyPortalShape(dim, x, y, z, true);
        if (s == null) return false;
        s.createPortalBlocks();
        return true;
    }

    /** 原版 {@code findEmptyPortalShape}：找到形状有效且**内部还没有传送门方块**的门框。 */
    public static PortalShape findEmptyPortalShape(DimensionType dim, int x, int y, int z, boolean startXAxis) {
        for (boolean axis : startXAxis ? new boolean[]{true, false} : new boolean[]{false, true}) {
            PortalShape s = build(dim, x, y, z, axis);
            if (s.isValid() && s.numPortalBlocks == 0) return s;
        }
        return null;
    }

    /** 原版 {@code findAnyShape}：只要求形状有效（内部可以有传送门方块）。 */
    public static PortalShape findAnyShape(DimensionType dim, int x, int y, int z, boolean xAxis) {
        return build(dim, x, y, z, xAxis);
    }

    public boolean isValid() {
        return width >= MIN_WIDTH && width <= MAX_WIDTH
            && height >= MIN_HEIGHT && height <= MAX_HEIGHT;
    }

    /** 原版 {@code isComplete}：形状有效且内部每一格都已是传送门方块。 */
    public boolean isComplete() {
        return isValid() && numPortalBlocks == width * height;
    }

    public int width() { return width; }
    public int height() { return height; }
    public int numPortalBlocks() { return numPortalBlocks; }
    public boolean xAxis() { return xAxis; }

    /** 原版 {@code createPortalBlocks}：把内部填成对应轴的 {@code nether_portal}。 */
    public void createPortalBlocks() {
        int portal = BlockStateHelper.getDefault("nether_portal");
        if (portal == 0) return;
        int st = BlockStateHelper.withProp(portal, "axis", xAxis ? "x" : "z");
        for (int i = 0; i < width; i++) {
            for (int j = 0; j < height; j++) {
                int px = bx + rx * i, py = by + j, pz = bz + rz * i;
                WorldManager.setBlock(dim, px, py, pz, st);
                NetworkHandler.broadcastBlockChange(dim, px, py, pz, st);
            }
        }
    }

    // ======================================================================
    // 原版算法逐步移植
    // ======================================================================

    private static PortalShape build(DimensionType dim, int x, int y, int z, boolean xAxis) {
        int rx = xAxis ? -1 : 0;
        int rz = xAxis ? 0 : 1;
        int[] bl = calculateBottomLeft(dim, x, y, z, rx, rz);
        if (bl == null) return new PortalShape(dim, xAxis, 0, x, y, z, 0, 0);
        int w = calculateWidth(dim, bl[0], bl[1], bl[2], rx, rz);
        if (w == 0) return new PortalShape(dim, xAxis, 0, bl[0], bl[1], bl[2], 0, 0);
        int[] num = {0};
        int h = calculateHeight(dim, bl[0], bl[1], bl[2], rx, rz, w, num);
        return new PortalShape(dim, xAxis, num[0], bl[0], bl[1], bl[2], w, h);
    }

    /** 原版 {@code calculateBottomLeft}：先下到底，再朝"右方向的反向"走到尽头前一格。 */
    private static int[] calculateBottomLeft(DimensionType dim, int x, int y, int z, int rx, int rz) {
        int minY = Math.max(dim.minY, y - 21);
        int cy = y;
        while (cy > minY && isEmpty(WorldManager.getBlockState(dim, x, cy - 1, z))) cy--;
        int ox = -rx, oz = -rz;                       // 原版 dir.getOpposite()
        int d = distanceUntilEdgeAboveFrame(dim, x, cy, z, ox, oz) - 1;
        if (d < 0) return null;
        return new int[]{x + ox * d, cy, z + oz * d};
    }

    /** 原版 {@code calculateWidth}：沿 rightDir 量宽，越界即 0。 */
    private static int calculateWidth(DimensionType dim, int x, int y, int z, int rx, int rz) {
        int w = distanceUntilEdgeAboveFrame(dim, x, y, z, rx, rz);
        return (w >= MIN_WIDTH && w <= MAX_WIDTH) ? w : 0;
    }

    /**
     * 原版 {@code getDistanceUntilEdgeAboveFrame}：沿 (dx,dz) 走，直到
     * <ul>
     *   <li>撞到黑曜石 → 返回当前距离；</li>
     *   <li>撞到非黑曜石实体 → 0；</li>
     *   <li>脚下的方块不是黑曜石 → 0（保证底行是黑曜石）。</li>
     * </ul>
     */
    private static int distanceUntilEdgeAboveFrame(DimensionType dim, int x, int y, int z, int dx, int dz) {
        for (int i = 0; i <= MAX_WIDTH; i++) {
            int px = x + dx * i, pz = z + dz * i;
            int st = WorldManager.getBlockState(dim, px, y, pz);
            if (!isEmpty(st)) {
                if (isObsidian(st)) return i;
                break;
            }
            if (!isObsidian(WorldManager.getBlockState(dim, px, y - 1, pz))) break;
        }
        return 0;
    }

    /** 原版 {@code calculateHeight}：量高 + 顶行校验，越界即 0。 */
    private static int calculateHeight(DimensionType dim, int x, int y, int z,
                                       int rx, int rz, int width, int[] numOut) {
        int h = distanceUntilTop(dim, x, y, z, rx, rz, width, numOut);
        if (h < MIN_HEIGHT || h > MAX_HEIGHT) return 0;
        if (!hasTopFrame(dim, x, y, z, rx, rz, width, h)) return 0;
        return h;
    }

    /**
     * 原版 {@code getDistanceUntilTop}：逐层向上，要求
     * 左立柱（rightDir 反向偏移 1）与右立柱（rightDir 偏移 width）都是黑曜石、
     * 且宽度方向的每一格都是"空"；同时统计内部已有的传送门方块数。
     */
    private static int distanceUntilTop(DimensionType dim, int x, int y, int z,
                                        int rx, int rz, int width, int[] numOut) {
        for (int i = 0; i < MAX_WIDTH; i++) {
            if (!isObsidian(WorldManager.getBlockState(dim, x - rx, y + i, z - rz))) return i;
            if (!isObsidian(WorldManager.getBlockState(dim,
                    x + rx * width, y + i, z + rz * width))) return i;
            for (int j = 0; j < width; j++) {
                int st = WorldManager.getBlockState(dim, x + rx * j, y + i, z + rz * j);
                if (!isEmpty(st)) return i;
                if (isNetherPortal(st)) numOut[0]++;
            }
        }
        return MAX_WIDTH;
    }

    /**
     * 原版 {@code hasTopFrame}：顶行（宽度方向 width 格）必须是黑曜石。
     *
     * <p>★ 只查这一排 —— <b>四个角都不查</b>，这正是原版"缺角也能开门"的来源，
     * 也是 #23 旧实现失效的原因。
     */
    private static boolean hasTopFrame(DimensionType dim, int x, int y, int z,
                                       int rx, int rz, int width, int height) {
        for (int i = 0; i < width; i++) {
            if (!isObsidian(WorldManager.getBlockState(dim,
                    x + rx * i, y + height, z + rz * i))) return false;
        }
        return true;
    }

    // ======================================================================
    // 方块判据
    // ======================================================================

    /** 原版 {@code isEmpty}：空气 / {@code #minecraft:fire} / 下界传送门方块。 */
    private static boolean isEmpty(int st) {
        if (st == 0) return true;
        String n = BlockStateHelper.getName(st);
        if (n == null) return false;
        if (n.contains("air")) return true;
        if ("nether_portal".equals(n)) return true;
        return fireTag().contains(n);
    }

    private static boolean isObsidian(int st) {
        return st != 0 && "obsidian".equals(BlockStateHelper.getName(st));
    }

    private static boolean isNetherPortal(int st) {
        return st != 0 && "nether_portal".equals(BlockStateHelper.getName(st));
    }

    private static Set<String> fireTag() {
        Set<String> t = fireTag;
        if (t == null) {
            t = BlockPredicates.blockTag("fire");
            fireTag = t;
        }
        return t;
    }
}
