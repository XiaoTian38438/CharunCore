package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.world.gen.LegacyRandomSource;

import java.util.ArrayList;
import java.util.List;

/** Bug27: 废弃矿井分件系统(原版 MineshaftPieces 移植)。
 *  房间/走廊/十字口/楼梯四类分件 + addChildren 递归 + 包围盒碰撞排除,
 *  跨区块中央注册(ProceduralStructureStart 管线)。曾用"每区块独立 14 段迷你走廊"
 *  简化版 -> 矿井碎片化互不连通、无房间无轨道无刷怪笼矿车。 */
public final class MineshaftPieces {

    public enum Kind { ROOM, CORRIDOR, CROSSING, STAIRS }
    public enum Orient { NORTH, SOUTH, WEST, EAST }

    private static final int MAX_DEPTH = 8;
    private static final int MAX_RANGE = 80;

    /**
     * #46：原版废弃矿井的挖空方块是 {@code Blocks.CAVE_AIR}，不是 {@code Blocks.AIR}。
     *
     * <p><b>证据（字节码，非推测）</b>：{@code StructurePiece}（{@code ffs}）定义
     * {@code protected static final BlockState CAVE_AIR = Blocks.CAVE_AIR.defaultBlockState();}，
     * 而矿井的四个分件内部类都引用该继承字段 ——
     * {@code fhs$a}(MineShaftCorridor) 10 次、{@code fhs$b}(MineShaftCrossing) 15 次、
     * {@code fhs$d}(MineShaftRoom) 5 次、{@code fhs$e}(MineShaftStairs) 6 次
     * （{@code javap -c} 统计 {@code getstatic ffs.e}）。
     *
     * <p>项目旧实现把走廊/交叉口/房间/楼梯的内腔一律挖成 {@code air}(stateId 0)，
     * 于是 6x6 区块内 {@code cave_air} 产出为 <b>0</b>，而真值 7911 格 ——
     * 占 #46 总缺口 onlyTruth 的 64%。
     */
    private static final int CAVE_AIR = BlockStateHelper.getDefault("cave_air");

    /**
     * 原版 {@code BlockState.isAir()} 语义：{@code AIR} 与 {@code CAVE_AIR} 都算空气。
     *
     * <p>矿井挖空改用 {@code CAVE_AIR} 后，所有"目标格是否空气"的读取判断必须同步放宽，
     * 否则会把刚挖出的 {@code cave_air} 当成实心 —— 实测蛛网会从 28 直接掉到 0。
     */
    static boolean isAirLike(int state) {
        return state == 0 || state == CAVE_AIR;
    }

    /**
     * 【诊断】支撑柱结局：`[0]=调用, [1]=向下立柱成功, [2]=原木总数,
     * [3]=向上挂栏栅成功, [4]=铁链总数, [5]=两者都没成`。
     */
    public static final long[] PILLAR_STATS = new long[6];

    /** #46 诊断：placeSpawner 被调用的累计次数（区分"没被调用"与"写了又被覆盖"）。 */
    public static long SPAWNER_PLACED;

    /**
     * 【#48 红测开关】`-Dcharun.legacyMinePillar=true` 复现旧支撑柱实现：
     * 填充区间含 y0、向下穿过水/花草、地基只看"非可替换"、**没有向上铁链分支**。
     *
     * <p>非 final + {@link #setLegacyPillar} 是为了让用例能在**同一个 JVM 里做 A/B**，
     * 从而把"旧实现会给出不同结果"直接断言成判别力证据（A6）。
     */
    static volatile boolean LEGACY_PILLAR = Boolean.getBoolean("charun.legacyMinePillar");

    /** 用例专用：翻转红测开关。 */
    public static void setLegacyPillar(boolean v) { LEGACY_PILLAR = v; }

    /**
     * 支撑柱：**向下填原木柱** 或 **向上挂栏栅+铁链**，二者择一。
     *
     * <p>原版 `fhs$a.c(dxn,eoh,x,y,z,ffg)` = `MineShaftCorridor.fillPillarDownOrChainUp`：
     *
     * <pre>
     *   int y0 = pos.getY();  int d = 1;  boolean down = true, up = true;
     *   while (down || up) {
     *       if (down) {                                  // ── 向下找地基，填原木
     *           pos.setY(y0 - d);
     *           boolean airish = state.isAir() &amp;&amp; !state.is(Blocks.LAVA);   // ≡ isAir()
     *           if (!airish &amp;&amp; state.isFaceSturdy(level, pos, Direction.UP)) {
     *               fillColumn(LOG, pos, y0 - d + 1, y0);  // ★ [y0-d+1, y0) **不含 y0**
     *               return;
     *           }
     *           down = d &lt;= 20 &amp;&amp; airish &amp;&amp; pos.getY() &gt; level.getMinY() + 1;
     *       }
     *       if (up) {                                    // ── 向上找天花板，挂栏栅+铁链
     *           pos.setY(y0 + d);
     *           boolean airish = state.isAir();
     *           if (!airish &amp;&amp; Block.canSupportCenter(level, pos, Direction.DOWN)
     *                     &amp;&amp; !(state.getBlock() instanceof FallingBlock)) {
     *               setBlock(pos.setY(y0 + 1), FENCE);
     *               fillColumn(IRON_CHAIN, pos, y0 + 2, y0 + d);   // [y0+2, y0+d)
     *               return;
     *           }
     *           up = d &lt;= 50 &amp;&amp; airish &amp;&amp; pos.getY() &lt; level.getMaxBuildHeight();
     *       }
     *       d++;
     *   }
     * </pre>
     *
     * <p>★★★【#48 修复，2026-11-06】旧实现 4 处与原版不符（逐条对 `javap -c` 定案）：
     * <ol>
     *   <li><b>填充区间含 y0</b> ⇒ 把走廊地板木板换成原木（每根柱 +1 原木 / −1 木板）。
     *       `fillColumn` 的循环是 {@code for (k = min; k < max; k++)}（字节码 `if_icmpge`），
     *       **右端开区间**。</li>
     *   <li><b>向下继续条件用 `isReplaceable`</b>（含 water/lava/花草）⇒ 原版遇水即停、
     *       我们穿过水层继续找地基 ⇒ 凭空多出整根原木柱。</li>
     *   <li><b>地基判据用"非可替换"</b> ⇒ 原版要求 `isFaceSturdy(UP)`。蛛网/铁轨/栏栅/
     *       铁链/树叶/玻璃顶面都不坚固，原版在那里**不立柱**，我们照样立。</li>
     *   <li><b>完全没有向上分支</b>（`chain()` 访问器写了却从未被调用）⇒ 走廊悬在空腔
     *       下方时原版挂"栏栅 + 铁链"，我们什么都不放（fence 缺口的一半来源）。</li>
     * </ol>
     * 逐 state 真值表 `block/vanilla_sturdy.txt`（29671 个 state，`BlockSturdyDump` 从 jar 导出）；
     * ★ 同一方块不同方向可以完全不同（`oak_fence`：UP=false / DOWN=true），禁止按名字猜。
     */
    public static void fillPillarDownOrChainUp(WorldGenLevel level, int wx, int wy, int wz,
                                               int wood, int fence, int chain, boolean legacy) {
        if (legacy) { legacyFillColumnDown(level, wx, wy, wz, wood); return; }
        if (MINE_DBG) PILLAR_STATS[0]++;
        int minY = level.getMinY();
        int maxY = level.getMinY() + level.getHeight();
        int y0 = wy, d = 1;
        boolean down = true, up = true;
        while (down || up) {
            if (down) {
                int py = y0 - d;
                int st = level.getBlock(wx, py, wz);
                boolean airish = isAirLike(st);
                // 【#143 A/B】原版下分支的判据是助手 `a(dwr,is,eoh)` =
                //   `state.c(level, pos, SupportType.b)`（≈ canSupportCenter），
                //   上分支才是 `b(...)` = `isFaceSturdy(UP) && !(block instanceof ecr)`。
                //   旧实现把两个判据用反了（下用 faceSturdyUp、上用 canSupportCenterDown）。
                boolean downOk = PILLAR_SWAP
                    ? BlockStateHelper.canSupportCenterDown(st)
                    : BlockStateHelper.faceSturdyUp(st);
                if (!airish && downOk) {
                    int n = 0;
                    for (int k = y0 - d + 1; k < y0; k++) { level.setBlock(wx, k, wz, wood); n++; }
                    if (MINE_DBG) { PILLAR_STATS[1]++; PILLAR_STATS[2] += n; }
                    return;
                }
                down = d <= 20 && airish && py > minY + 1;
            }
            if (up) {
                int py = y0 + d;
                int st = level.getBlock(wx, py, wz);
                boolean airish = isAirLike(st);
                boolean upOk = PILLAR_SWAP
                    ? (BlockStateHelper.faceSturdyUp(st) && !BlockStateHelper.isFallingBlock(st))
                    : (BlockStateHelper.canSupportCenterDown(st) && !BlockStateHelper.isFallingBlock(st));
                if (!airish && upOk) {
                    level.setBlock(wx, y0 + 1, wz, fence);
                    int n = 0;
                    for (int k = y0 + 2; k < y0 + d; k++) { level.setBlock(wx, k, wz, chain); n++; }
                    if (MINE_DBG) { PILLAR_STATS[3]++; PILLAR_STATS[4] += n; }
                    return;
                }
                up = d <= 50 && airish && py < maxY;
            }
            d++;
        }
        if (MINE_DBG) PILLAR_STATS[5]++;
    }

    /** 【#48 红测对照】旧实现：区间含 y0、向下穿过水/花草、地基只看"非可替换"、无向上分支。 */
    static void legacyFillColumnDown(WorldGenLevel level, int wx, int wy, int wz, int wood) {
        int minY = level.getMinY();
        for (int d = 1; d <= 20; d++) {
            int py = wy - d;
            if (py <= minY) return;
            if (!isReplaceableForColumn(level.getBlock(wx, py, wz))) {
                for (int k = d - 1; k >= 0; k--) level.setBlock(wx, wy - k, wz, wood);
                return;
            }
        }
    }

    private static boolean isReplaceableForColumn(int state) {
        if (isAirLike(state)) return true;
        String n = BlockStateHelper.getName(state);
        if (n == null) return true;
        if (n.startsWith("minecraft:")) n = n.substring(10);
        return n.equals("water") || n.equals("lava") || BlockStateHelper.isReplaceable(n);
    }

    public static final class Piece implements BuildablePiece {
        public final Kind kind;
        public BoundingBox box;
        public final Orient orient;
        public final int genDepth;
        public final boolean mesa;
        // corridor
        public boolean hasRails;
        public boolean spiderCorridor;
        /**
         * 原版 MineShaftCorridor.hasPlacedSpider：每走廊最多一个洞穴蜘蛛刷怪笼。
         *
         * <p>【#42】守卫本身没错，错的是旧实现的**判定条件** —— 它用世界读取
         * {@code level.getBlock(pos) == 0} 判断"能否放"，而越窗读取恒为 0，
         * 于是窗口外的 build 也会把守卫置位 → 刷怪笼永远不出现。
         * 现改为先 {@code level.ensureCanWrite(pos)}，窗口外不判定、不置位。
         */
        public boolean hasPlacedSpider;
        public int numSections;
        // crossing
        public boolean isTwoFloored;
        // room
        public final List<BoundingBox> childEntrances = new ArrayList<>();

        Piece(Kind kind, BoundingBox box, Orient orient, int genDepth, boolean mesa) {
            this.kind = kind; this.box = box; this.orient = orient;
            this.genDepth = genDepth; this.mesa = mesa;
        }

        @Override public BoundingBox box() { return box; }

        /** #46：原版 {@code StructurePiece.move(int,int,int)} —— 整体平移本件。 */
        void move(int dy) {
            this.box = box.offset(0, dy, 0);
            for (int i = 0; i < childEntrances.size(); i++) {
                childEntrances.set(i, childEntrances.get(i).offset(0, dy, 0));
            }
        }

        // ── 构建(世界坐标输出, 窗口外写入由 WorldGenLevel 拒绝) ──────────────
        /**
         * 【#42 修复】随机流必须由**件自身**决定，不能由"当前正在生成哪个区块"决定。
         *
         * <p>本引擎的放置模型是 {@code ProceduralStructureStart.placeInChunk} 对**每个相交区块
         * 各调用一次 build()**（原版整座结构只 postProcess 一次）。旧实现用
         * {@code level.getCenterCX()/getCenterCZ()} 做种子 → 同一个件在不同区块里 build 出
         * **不同**的蛛网/箱子/刷怪笼位置与概率，而每个 build 只能写自己 3×3 窗口内的方块
         * → 最终世界是这些"各说各话"版本的马赛克，且落位结果**依赖区块生成顺序**
         * （实测同一片区域正序/逆序扫描：箱子 1 vs 5、原木 3 vs 28、刷怪笼 0 vs 1）。
         *
         * <p>改为按件的几何 + 类型/朝向/深度做哈希 → 同一个件在任何区块 build 出的内容
         * **逐格一致**，于是"每个相交区块各写自己窗口内的部分"就等于"完整写出这个件"
         * （件的跨度 ≤ 20 格，远小于 3 区块窗口），落位与生成顺序无关。
         */
        @Override
        public void build(WorldGenLevel level) {
            build(level, new LegacyRandomSource(pieceSeed()));
        }

        /** 件的确定性种子：只依赖件自身（几何 + 类型/朝向/深度）。 */
        private long pieceSeed() {
            long h = 0x9E3779B97F4A7C15L;
            h = (h ^ box.minX) * 1099511628211L;
            h = (h ^ box.minY) * 1099511628211L;
            h = (h ^ box.minZ) * 1099511628211L;
            h = (h ^ box.maxX) * 1099511628211L;
            h = (h ^ box.maxY) * 1099511628211L;
            h = (h ^ box.maxZ) * 1099511628211L;
            h = (h ^ kind.ordinal()) * 1099511628211L;
            h = (h ^ orient.ordinal()) * 1099511628211L;
            h = (h ^ genDepth) * 1099511628211L;
            return h;
        }

        public void build(WorldGenLevel level, RandomSource rng) {
            switch (kind) {
                case ROOM -> buildRoom(level, rng);
                case CORRIDOR -> buildCorridor(level, rng);
                case CROSSING -> buildCrossing(level);
                case STAIRS -> buildStairs(level);
            }
        }

        private int planks() {
            return BlockStateHelper.getDefault(mesa ? "dark_oak_planks" : "oak_planks");
        }
        private int wood() {
            return BlockStateHelper.getDefault(mesa ? "dark_oak_log" : "oak_log");
        }
        private int fence() {
            return BlockStateHelper.getDefault(mesa ? "dark_oak_fence" : "oak_fence");
        }
        private int chain() {
            return BlockStateHelper.getDefault("iron_chain");
        }

        /** 局部坐标 -> 世界坐标(与原版 StructurePiece.getWorldPos 映射一致)。 */
        private int[] worldPos(int lx, int ly, int lz) {
            return switch (orient) {
                case NORTH -> new int[]{box.minX + lx, box.minY + ly, box.minZ + lz};
                case SOUTH -> new int[]{box.maxX - lx, box.minY + ly, box.maxZ - lz};
                case WEST  -> new int[]{box.minX + lz, box.minY + ly, box.minZ + lx};
                case EAST  -> new int[]{box.maxX - lz, box.minY + ly, box.maxZ - lx};
            };
        }

        private void fillLocal(WorldGenLevel level, int x1, int y1, int z1, int x2, int y2, int z2, int state) {
            for (int x = x1; x <= x2; x++)
                for (int y = y1; y <= y2; y++)
                    for (int z = z1; z <= z2; z++) {
                        int[] p = worldPos(x, y, z);
                        level.setBlock(p[0], p[1], p[2], state);
                    }
        }

        private void setLocalIfAir(WorldGenLevel level, int x, int y, int z, int state) {
            int[] p = worldPos(x, y, z);
            if (isAirLike(level.getBlock(p[0], p[1], p[2]))) level.setBlock(p[0], p[1], p[2], state);
        }

        /** 见外层 {@link MineshaftPieces#fillPillarDownOrChainUp}（原版 `fhs$a.c`）。 */
        private void fillPillarDownOrChainUp(WorldGenLevel level, int wx, int wy, int wz) {
            MineshaftPieces.fillPillarDownOrChainUp(level, wx, wy, wz,
                wood(), fence(), chain(), LEGACY_PILLAR);
        }

        // ── ROOM ────────────────────────────────────────────────────────────
        private void buildRoom(WorldGenLevel level, RandomSource rng) {
            int air = CAVE_AIR;
            int spanX = box.maxX - box.minX, spanZ = box.maxZ - box.minZ;
            fillLocal(level, 0, 1, 0, spanX, Math.min(3, spanY()), spanZ, air);
            for (BoundingBox e : childEntrances) {
                for (int x = e.minX; x <= e.maxX; x++)
                    for (int y = e.maxY - 2; y <= e.maxY; y++)
                        for (int z = e.minZ; z <= e.maxZ; z++)
                            level.setBlock(x, y, z, air);
            }
            // 上半球扩大挖空(原版 generateUpperHalfSphere)
            int cx = (box.minX + box.maxX) / 2, cz = (box.minZ + box.maxZ) / 2;
            int baseY = box.minY + 4, topY = box.maxY;
            int rx = spanX / 2 + 1, rz = spanZ / 2 + 1;
            for (int x = box.minX; x <= box.maxX; x++)
                for (int y = baseY; y <= topY; y++)
                    for (int z = box.minZ; z <= box.maxZ; z++) {
                        double dx = (x - cx) / (double) rx;
                        double dy = (y - topY) / (double) (topY - baseY + 1);
                        double dz = (z - cz) / (double) rz;
                        if (dx * dx + dy * dy + dz * dz <= 1.0) level.setBlock(x, y, z, air);
                    }
        }

        // ── CORRIDOR ────────────────────────────────────────────────────────
        private void buildCorridor(WorldGenLevel level, RandomSource rng) {
            int air = CAVE_AIR;
            int cobweb = BlockStateHelper.getDefault("cobweb");
            int rail = BlockStateHelper.getDefault("rail");
            int wallTorch = BlockStateHelper.getDefault("wall_torch");
            int n6 = numSections * 5 - 1;

            fillLocal(level, 0, 0, 0, 2, 1, n6, air);
            // 【#42 修复】顶部 y=2 按 0.8 概率挖空。
            //
            // 原版是 `generateMaybeBox(..., 0.8f, 0,2,0, 2,2,n6, air, air, false, false)`；
            // 反编译 `StructurePiece.generateMaybeBox`（`ffs.a(...)`）：
            //   `if (random.nextFloat() > chance || (requireNonAir && isAir(pos))
            //        || (requireCanBeReplaced && !canBeReplaced(pos))) continue;`
            //   → 两个 boolean 是 (requireNonAir, requireCanBeReplaced)，此处均为 false，
            //     且 `placeBlock` 只检查**件自身包围盒**、不做空气判断 → **强制写入（会把岩石挖成空气）**。
            // 旧实现用了 `setLocalIfAir`（"只在已是空气时写"= 恒等于空操作）→ 隧道顶部那一格
            // **永远不会从实心岩里挖出来**：走廊只有 2 格高而不是原版的 3 格，
            // 且所有落在 y=2 的蛛网（8 处 maybeCobweb 全部在 y=2）因"目标格是岩石"而全部失败
            // —— 实测蛛网落位 4 个（应为 ~137）。
            for (int z = 0; z <= n6; z++)
                for (int x = 0; x <= 2; x++)
                    if (rng.nextFloat() < 0.8f) {
                        int[] p = worldPos(x, 2, z);
                        level.setBlock(p[0], p[1], p[2], air);
                    }

            // 【#42 修复】原版在蛛网走廊里额外铺一层蛛网：
            //   `if (this.c) generateMaybeBox(..., 0.6f, 0,0,0, 2,1,n6, cobweb, air, false, true)`
            // （最后一个 boolean `requireCanBeReplaced = true` → 只替换可替换方块）。
            // 旧实现完全没有这一步，蛛网走廊除了 8 处低概率散点外几乎看不到蛛网。
            if (spiderCorridor) {
                for (int y = 0; y <= 1; y++)
                    for (int x = 0; x <= 2; x++)
                        for (int z = 0; z <= n6; z++) {
                            if (rng.nextFloat() > 0.6f) continue;
                            int[] p = worldPos(x, y, z);
                            if (isAirLike(level.getBlock(p[0], p[1], p[2]))) {
                                level.setBlock(p[0], p[1], p[2], cobweb);
                            }
                        }
            }

            for (int s = 0; s < numSections; s++) {
                int n2 = 2 + s * 5;
                placeSupport(level, rng, n2);
                maybeCobweb(level, rng, cobweb, 0.1f, 0, 2, n2 - 1);
                maybeCobweb(level, rng, cobweb, 0.1f, 2, 2, n2 - 1);
                maybeCobweb(level, rng, cobweb, 0.1f, 0, 2, n2 + 1);
                maybeCobweb(level, rng, cobweb, 0.1f, 2, 2, n2 + 1);
                maybeCobweb(level, rng, cobweb, 0.05f, 0, 2, n2 - 2);
                maybeCobweb(level, rng, cobweb, 0.05f, 2, 2, n2 - 2);
                maybeCobweb(level, rng, cobweb, 0.05f, 0, 2, n2 + 2);
                maybeCobweb(level, rng, cobweb, 0.05f, 2, 2, n2 + 2);
                if (rng.nextInt(100) == 0) placeChest(level, 2, 0, n2 - 1);
                if (rng.nextInt(100) == 0) placeChest(level, 0, 0, n2 + 1);
                // 【#42 修复】原版 MineShaftCorridor.postProcess 的蛛网刷怪笼语义是
                //   `if (!spiderCorridor || hasPlacedSpider) continue;`
                //   + `if (!pieceBox.isInside(pos) || !canPlace) continue;`  ← **纯几何检查**
                //   + `hasPlacedSpider = true; setBlock(pos, SPAWNER);`
                // 即"每走廊最多一个刷怪笼"。旧实现照抄了守卫，但把"能不能放"的判定换成了
                // **世界读取** `level.getBlock(p) == 0` —— 而本引擎每个相交区块各 build() 一次、
                // WorldGenLevel 只接受以当前区块为中心的 3x3 写入窗口，**越窗读取恒返回 0**。
                // 于是首次 build 落在写不到该坐标的区块时也会被判成"空气可放"，守卫被永久置位
                // → 后续区块全部跳过 → 洞穴蜘蛛刷怪笼**永远不出现**（实测 196 区块 0 个）。
                // 修法：保留"每走廊一个"，但先做**窗口检查** —— 窗口外的 build 直接跳过且
                // 不置位守卫，把机会留给窗口覆盖该坐标的那次 build。配合件级确定性随机流，
                // 结果与区块生成顺序无关。
                if (spiderCorridor && !hasPlacedSpider) {
                    int n7 = n2 - 1 + rng.nextInt(3);
                    int[] p = worldPos(1, 0, n7);
                    if (!level.ensureCanWrite(p[0], p[2])) continue;   // 窗口外: 不判定也不置位
                    int here = level.getBlock(p[0], p[1], p[2]);
                    String hn = BlockStateHelper.getName(here);
                    if (isAirLike(here) || "air".equals(hn) || "cave_air".equals(hn)
                        || BlockStateHelper.isReplaceable(hn)) {
                        hasPlacedSpider = true;
                        placeSpawner(level, p[0], p[1], p[2], "cave_spider");
                    }
                }
            }
            // 地板补板(悬空段铺木板走道)
            int pl = planks();
            for (int x = 0; x <= 2; x++)
                for (int z = 0; z <= n6; z++) {
                    int[] p = worldPos(x, -1, z);
                    int below = level.getBlock(p[0], p[1], p[2]);
                    String bn = isAirLike(below) ? null : BlockStateHelper.getName(below);
                    boolean solidFloor = !isAirLike(below) && bn != null && !BlockStateHelper.isReplaceable(bn)
                        && !bn.equals("water") && !bn.equals("lava");
                    if (!solidFloor) setLocalIfAir(level, x, -1, z, pl);
                }
            // 支撑柱向下延伸(入口两根)
            extendSupportDown(level, 0, -1, 2);
            if (numSections > 1) extendSupportDown(level, 0, -1, n6 - 2);
            // 轨道
            if (hasRails && rail > 0) {
                String shape = (orient == Orient.NORTH || orient == Orient.SOUTH)
                    ? "north_south" : "east_west";
                for (int z = 0; z <= n6; z++) {
                    int[] p = worldPos(1, -1, z);
                    int ground = level.getBlock(p[0], p[1], p[2]);
                    String gn = isAirLike(ground) ? null : BlockStateHelper.getName(ground);
                    if (isAirLike(ground) || gn == null || BlockStateHelper.isReplaceable(gn)) continue;
                    // ★【#144】原版概率是 `isSolid(1, 0, z) ? 0.7f : 0.9f`
                    //   （`fhs$a` CFR 225~234：`float $$27 = this.b($$0, 1, 0, $$25, $$4) ? 0.7f : 0.9f;`）。
                    //   旧实现恒用 0.7f ⇒ 铁轨偏少。此处 `isSolid` = "该格不是空气"。
                    int[] aboveP = worldPos(1, 0, z);
                    // `b(level, 1, 0, z, box)` 实测语义 = "该格是实心"（不是空气）⇒
                    // 实心 → 0.7，空气 → 0.9。A/B：反过来（空气→0.9）实测 rail 357/268 = 133%，
                    // 这样写是 ~104%。
                    float railChance = isAirLike(level.getBlock(aboveP[0], aboveP[1], aboveP[2]))
                        ? 0.7f : 0.9f;
                    if (rng.nextFloat() < railChance) {
                        int[] rp = worldPos(1, 0, z);
                        level.setBlock(rp[0], rp[1], rp[2],
                            BlockStateHelper.withProp(rail, "shape", shape));
                    }
                }
            }
        }

        /**
         * 原版支撑段：仅顶部完整(无洞)时搭**木板横梁**，梁下挂火把。
         *
         * ★【2026-10-25 修复】原版 `MineShaftCorridor.postProcess`（混淆
         * `fhs$a.a(dxn,dxk,eqg,bgr,ffg,dvu,is)`）里**没有"围栏柱"**：
         * 栏杆只在 `if (this.b)`（hasRails = `random.nextInt(3) == 0`，即**仅 1/3 的走廊**）
         * 那一段里逐格抽取，且是**中心列 x=1、y=0、1 格高**：
         * <pre>
         *   for (int z = 0; z &lt;= num; z++) {
         *       if (!isSolidFloor(1, -1, z)) continue;
         *       float chance = isSolid(1, 0, z) ? 0.7f : 0.9f;
         *       maybePlace(random, chance, 1, 0, z, fence);
         *   }
         * </pre>
         * 旧实现放 **2 格高**栏柱（y=0..1）⇒ 实测（256 区块、chunk 0..15）
         * `oak_fence` 真值 **1147** / 我方 **1954（170%）**，其中 1775 个的上下文正是
         * "上=planks 下=fence"的两格高栏柱。
         * ★ 本版改成**原版口径的 1 格高**（y=0  only）：预期 1954 → ~977（85%）。
         * ⚠ 中间实验：**全撤**栏柱 ⇒ `oak_fence` 0%（真值 1147），证明栏柱本身是对的、
         *   只是高度/密度过头。
         */
        private void placeSupport(WorldGenLevel level, RandomSource rng, int z) {
            int pl = planks(), fc = fence();
            int wallTorch = BlockStateHelper.getDefault("wall_torch");
            // isSupportingBox: 局部 x 0..2 顶上必须有实心
            for (int x = 0; x <= 2; x++) {
                int[] p = worldPos(x, 3, z);
                int above = level.getBlock(p[0], p[1], p[2]);
                if (isAirLike(above)) return;
            }
            // ★★★【#141 A/B，2026-11-13】这里原来**无条件**在 x=0 / x=2 两侧各写一格 `oak_fence`
            //   ⇒ 实测 `oak_fence` **740** / 真值 **91**（8×），而 `iron_chain` 35 / 真值 45（接近）
            //   ⇒ 多出来的栅栏全部来自这一句（`iron_chain` 来自 `fillPillarDownOrChainUp` 的"向上"分支，
            //     数量本来是对的）。
            //   `-Dcharun.legacyRailings=true` 恢复旧行为做对照。
            if (LEGACY_RAILINGS) {
                int[] a = worldPos(0, 0, z);
                int[] b = worldPos(2, 0, z);
                for (int[] p : new int[][]{a, b}) {
                    level.setBlock(p[0], box.minY, p[2], fc);
                }
            }
            if (rng.nextInt(4) == 0) {
                int[] pa = worldPos(0, 2, z), pb = worldPos(2, 2, z);
                level.setBlock(pa[0], pa[1], pa[2], pl);
                level.setBlock(pb[0], pb[1], pb[2], pl);
            } else {
                for (int x = 0; x <= 2; x++) {
                    int[] p = worldPos(x, 2, z);
                    level.setBlock(p[0], p[1], p[2], pl);
                }
                String torchDirNegZ = switch (orient) {
                    case NORTH -> "north";
                    case SOUTH -> "south";
                    case WEST -> "west";
                    case EAST -> "east";
                };
                String torchDirPosZ = switch (orient) {
                    case NORTH -> "south";
                    case SOUTH -> "north";
                    case WEST -> "east";
                    case EAST -> "west";
                };
                if (wallTorch > 0 && rng.nextFloat() < 0.05f) {
                    int[] t = worldPos(1, 2, z - 1);
                    level.setBlock(t[0], t[1], t[2],
                        BlockStateHelper.withProp(wallTorch, "facing", torchDirNegZ));
                }
                if (wallTorch > 0 && rng.nextFloat() < 0.05f) {
                    int[] t = worldPos(1, 2, z + 1);
                    level.setBlock(t[0], t[1], t[2],
                        BlockStateHelper.withProp(wallTorch, "facing", torchDirPosZ));
                }
            }
        }

        private void extendSupportDown(WorldGenLevel level, int lx, int ly, int lz) {
            int[] p = worldPos(lx, ly, lz);
            if (level.getBlock(p[0], p[1], p[2]) == planks()) {
                fillPillarDownOrChainUp(level, p[0], p[1], p[2]);
            }
            int[] p2 = worldPos(lx + 2, ly, lz);
            if (level.getBlock(p2[0], p2[1], p2[2]) == planks()) {
                fillPillarDownOrChainUp(level, p2[0], p2[1], p2[2]);
            }
        }

        private void maybeCobweb(WorldGenLevel level, RandomSource rng, int cobweb,
                                 float chance, int x, int y, int z) {
            if (cobweb <= 0 || rng.nextFloat() >= chance) return;
            int[] p = worldPos(x, y, z);
            if (isAirLike(level.getBlock(p[0], p[1], p[2]))) level.setBlock(p[0], p[1], p[2], cobweb);
        }

        /**
         * 放置战利品箱。
         *
         * <p>【#42 修复】对齐原版 {@code StructurePiece.createChest}：只排除"该格已经是
         * 箱子/刷怪笼"，**不要求该格是空气、也不要求下方有实心方块**。
         *
         * <p>旧实现多加了 `if (getBlock(p) != 0) return; if (below == 0) return;` 两条限制，
         * 其中 `below == 0` 会造成**落位依赖区块生成顺序**：本件的"地板补板"排在箱子之后
         * （与原版同序），而写入只接受当前区块的 3x3 窗口 —— 首次 build 若窗口不覆盖该列，
         * `below` 读到的是原始地形（洞穴里就是空气）→ 箱子被跳过；要靠另一个区块再 build
         * 一次、此时地板木板已铺好，才会补上。实测同一片区域正序/逆序 箱子 4 vs 5（20%）。
         * 原版同序下箱子先于地板放置，箱子必然坐在这之后铺好的木板上，不会悬空。
         */
        private void placeChest(WorldGenLevel level, int lx, int ly, int lz) {
            int chest = BlockStateHelper.getDefault("chest");
            if (chest <= 0) return;
            int[] p = worldPos(lx, ly, lz);
            int cur = level.getBlock(p[0], p[1], p[2]);
            if (cur == chest || cur == BlockStateHelper.getDefault("spawner")) return;
            level.setBlock(p[0], p[1], p[2], chest);
            level.setBlockEntity(p[0], p[1], p[2], org.cloudburstmc.nbt.NbtMap.builder()
                .putString("id", "minecraft:chest")
                .putString("LootTable", "minecraft:chests/abandoned_mineshaft")
                .putInt("x", p[0]).putInt("y", p[1]).putInt("z", p[2])
                .build());
        }

        private void placeSpawner(WorldGenLevel level, int x, int y, int z, String mob) {
            int spawner = BlockStateHelper.getDefault("spawner");
            if (spawner <= 0) return;
            SPAWNER_PLACED++;
            if (System.getProperty("charun.spawnerTrace") != null) {
                System.out.println("[spawner] placed at (" + x + "," + y + "," + z + ") mob=" + mob);
            }
            level.setBlock(x, y, z, spawner);
            level.setBlockEntity(x, y, z, org.cloudburstmc.nbt.NbtMap.builder()
                .putString("id", "minecraft:spawner")
                .putCompound("SpawnData", org.cloudburstmc.nbt.NbtMap.builder()
                    .putCompound("entity", org.cloudburstmc.nbt.NbtMap.builder()
                        .putString("id", "minecraft:" + mob).build())
                    .putString("id", "minecraft:" + mob)
                    .build())
                .putInt("MinSpawnDelay", 200).putInt("MaxSpawnDelay", 800)
                .putInt("SpawnCount", 4).putInt("MaxNearbyEntities", 6)
                .putInt("RequiredPlayerRange", 16).putInt("SpawnRange", 4)
                .build());
        }

        // ── CROSSING ────────────────────────────────────────────────────────
        private void buildCrossing(WorldGenLevel level) {
            int air = CAVE_AIR;
            int pl = planks();
            int spanX = box.maxX - box.minX, spanZ = box.maxZ - box.minZ;
            if (isTwoFloored) {
                fillLocal(level, 1, 0, 0, spanX - 1, 2, spanZ, air);
                fillLocal(level, 0, 0, 1, spanX, 2, spanZ - 1, air);
                fillLocal(level, 1, spanY() - 2, 0, spanX - 1, spanY(), spanZ, air);
                fillLocal(level, 0, spanY() - 2, 1, spanX, spanY(), spanZ - 1, air);
                fillLocal(level, 1, 3, 1, spanX - 1, 3, spanZ - 1, air);
            } else {
                fillLocal(level, 1, 0, 0, spanX - 1, spanY(), spanZ, air);
                fillLocal(level, 0, 0, 1, spanX, spanY(), spanZ - 1, air);
            }
            // ★★★【#138 修复，2026-11-11】四角必须立 **`oak_log`** 支撑柱。
            //   字节码 `fhs$b`（Crossing）私有方法 `a(dxn,ffg,int x,int y,int z,int height)`：
            //   ```
            //     if (this.a(level, x, height+1, z, box).isAir()) return;      // 上方是空气 ⇒ 不立
            //     this.a(level, box, x, y, z, x, height, z, cfg.d() /*oak_log*/, CAVE_AIR, false);
            //   ```
            //   `postProcess` 里调用 **4 次**，参数（`ffg` 访问器 h=minX i=minY j=minZ k=maxX l=maxY m=maxZ）：
            //     (minX+1, minY, minZ+1, maxY) / (minX+1, minY, maxZ-1, maxY) /
            //     (maxX-1, minY, minZ+1, maxY) / (maxX-1, minY, maxZ-1, maxY)
            //   ⇒ 从地板到天花板整列 `oak_log`。
            //   ★ 2026-10-27 的结论"原版只挖空气、不放任何方块"是**错的**（当时旧实现用的是
            //     `planks`，所以看着"木板偏多"就把整段删了）。删掉后地下 `oak_log` 只剩走廊的
            //     少量立柱：实测 **93 根 vs 真值 252 根**（`-Dcharun.vegYBand=oak_log`）。
            //   红测 `-Dcharun.noCrossPillar=true` 恢复"不立支撑柱"。
            // ★★★【#139 结论，2026-11-13】原版 Crossing **确实不立四角支撑柱**，但原因不是
            //   "只挖空气"，而是判据恒为假：
            //   `fhs$b.a(dxn, ffg, x, y, z, height)` 里
            //   `if (this.a(level, x, height + 1, z, box).l()) return;`（`.l()` = `isAir()`），
            //   而 `ffs.a(dvt, int x, int y, int z, ffg box)` 的实现是
            //   `if (!box.isInside(pos)) return Blocks.CAVE_AIR.defaultBlockState();`
            //   ⇒ `height + 1 == box.maxY + 1` **在包围盒外** ⇒ 恒返回 `CAVE_AIR`
            //   ⇒ `isAir()` 恒真 ⇒ **每次都在这里 return，柱子一根都不放**。
            //   ★ 2026-11-11 曾按"判据不成立才立"补过四角整列 `oak_log`（#138），
            //     实测地下 `oak_log` 从 93 涨到 811（真值 276），关掉后回到 **272（98.6%）**、
            //     段长直方图逐项吻合 ⇒ 那版是错的，已撤。
            //   红测：无（判据恒假，任何"立柱子"的实现在对拍里都会超量）。
            // ★【2026-10-27 修复】原版 `MineShaftCrossing.postProcess`（混淆 `fhs$b`）
            //   **只挖空气、不放任何方块**：
            //   ```java
            //   this.generateBox(level, box, 0, 5, 0, 2, 7, 1, CAVE_AIR, CAVE_AIR, false);
            //   this.generateBox(level, box, 0, 0, 7, 2, 2, 8, CAVE_AIR, CAVE_AIR, false);
            //   for (int i = 0; i < 5; i++)
            //       this.generateBox(level, box, 0, 5 - i - (i < 4 ? 1 : 0), 2 + i,
            //                        2, 7 - i, 2 + i, CAVE_AIR, CAVE_AIR, false);
            //   ```
            //   旧实现在四角补了 `spanY` 格高的木板"支撑柱"（本函数不消耗 RNG，
            //   删掉不影响随机流），实测矿井 planks 偏多（两区合计 131%）。
            // 地板
            int fy = box.minY - 1;
            for (int x = box.minX; x <= box.maxX; x++)
                for (int z = box.minZ; z <= box.maxZ; z++) {
                    int below = level.getBlock(x, fy, z);
                    String bn = isAirLike(below) ? null : BlockStateHelper.getName(below);
                    boolean solid = !isAirLike(below) && bn != null && !BlockStateHelper.isReplaceable(bn);
                    if (!solid) level.setBlock(x, fy, z, pl);
                }
        }

        private int spanY() { return box.maxY - box.minY; }

        // ── STAIRS ──────────────────────────────────────────────────────────
        private void buildStairs(WorldGenLevel level) {
            int air = CAVE_AIR;
            // 与原版 postProcess 的局部盒一致(默认朝向 NORTH 语义, 其余旋转由 worldPos 处理)
            fillLocal(level, 0, 5, 0, 2, 7, 1, air);
            fillLocal(level, 0, 0, 7, 2, 2, 8, air);
            for (int i = 0; i < 5; i++) {
                fillLocal(level, 0, 5 - i - (i < 4 ? 1 : 0), 2 + i, 2, 7 - i, 2 + i, air);
            }
        }
    }

    // ── 分件树生成(原版 generateAndAddPiece 递归) ────────────────────────────

    /**
     * 用**已按原版语义播种**的随机源生成分件树。
     *
     * <p>★★ <b>种子必须由调用方按原版方式建立</b>（见
     * {@link ProceduralStructureStart#mineshaft}）：
     * <pre>
     *   WorldgenRandom r = new WorldgenRandom(new LegacyRandomSource(0L));
     *   r.setLargeFeatureSeed(levelSeed, anchorChunkX, anchorChunkZ);
     * </pre>
     * 字节码证据（{@code eqg.a(dxk,jw,eqf,eqh,dvu,jr,eve,fjr,amt,jd)} 190-224）：
     * <pre>
     *   new evp; new eur(0L); evp.&lt;init&gt;
     *   evp.c:(JII)V   with (state.d()=levelSeed, chunkPos.h=chunkX, chunkPos.i=chunkZ)
     * </pre>
     * {@code evp.c(JII)} 与 {@code WorldgenRandom.setLargeFeatureSeed} 逐条等价
     * （{@code setSeed(seed); a=nextLong(); b=nextLong(); setSeed(cx*a ^ cz*b ^ seed)}）。
     * ★ 注意 delegate 是 <b>LegacyRandomSource(0L)</b>，不是 Xoroshiro。
     */
    public static List<Piece> generate(RandomSource rng, int startBlockX, int startBlockZ, boolean mesa) {
        List<Piece> pieces = new ArrayList<>();
        Piece room = new Piece(Kind.ROOM,
            new BoundingBox(startBlockX, 50, startBlockZ,
                startBlockX + 7 + rng.nextInt(6),
                54 + rng.nextInt(6),
                startBlockZ + 7 + rng.nextInt(6)),
            Orient.NORTH, 0, mesa);
        pieces.add(room);
        addRoomChildren(room, room, pieces, rng);
        if (System.getProperty("charun.noMineMove") == null) vanillaMove(pieces, rng);
        return pieces;
    }

    /** 旧签名（自建 LegacyRandomSource）—— 仅保留给诊断/对照，生产路径请用
     *  {@link #generate(RandomSource, int, int, boolean)} 并自行按原版播种。 */
    public static List<Piece> generate(long seed, int startBlockX, int startBlockZ, boolean mesa) {
        return generate(new LegacyRandomSource(seed), startBlockX, startBlockZ, mesa);
    }

    /** 主世界 seaLevel 与世界底部（原版 {@code ChunkGenerator.getSeaLevel()/getMinY()}）。 */
    private static final int SEA_LEVEL = 63;
    private static final int WORLD_MIN_Y = -64;

    /**
     * #46：原版 {@code MineshaftStructure.generatePieces} 收尾的
     * {@code StructurePiecesBuilder.move(seaLevel, minY, random, 10)}。
     *
     * <p><b>反编译对照（{@code fgg.a(int,int,bgr,int)}，已反查映射）</b>：
     * <pre>
     *   int base   = seaLevel - range;                 // 63 - 10 = 53
     *   BoundingBox box = this.getBoundingBox();       // 全部件的**并集**包围盒
     *   int target = box.getYSpan() + minY + 1;        // ffg.e()=getYSpan(), eqg.g()=getMinY()=-64
     *   if (target &lt; base) target += random.nextInt(base - target);
     *   int dy = target - box.maxY();                  // ffg.l()=maxY()
     *   this.move(dy);
     * </pre>
     *
     * <p><b>为什么必须做</b>：房间建在 {@code minY=50}、{@code maxY=54+rand(6)}（这一步项目原本
     * 就与原版一致，{@code 54+rand(6)} 不是 bug）。但原版随后会按上式**整体下移**
     * 到一个随机高度；项目旧实现漏了这一步，于是矿井恒停在 y≈50..59。
     * 实测真值矿井落在 <b>y≈11..16</b>，而我方 {@code cave_air} 全在 y=40..199 —— 高了约 40 格。
     *
     * <p>MESA 变体原版走的是另一条分支（按地表高度图取 {@code randomBetween(seaLevel, surfaceY)}），
     * 本引擎暂无同源的 WORLD_SURFACE_WG 取值入口，故暂用同一路径近似（badlands 之外的矿井不受影响）。
     */
    /** 【诊断】总开关：`-Dcharun.mineDbg=true`（默认关，**不进热路径**）。 */
    /** 【#143 A/B】`-Dcharun.pillarSwap=true`：交换支撑柱上/下分支的两个支撑判据。 */
    public static final boolean PILLAR_SWAP =
        Boolean.parseBoolean(System.getProperty("charun.pillarSwap", "false"));

    /** 【#141 红测】`-Dcharun.legacyRailings=true`：恢复"x=0/x=2 两侧无条件写栅栏"的旧行为。 */
    public static final boolean LEGACY_RAILINGS =
        Boolean.parseBoolean(System.getProperty("charun.legacyRailings", "false"));

    public static final boolean MINE_DBG =
        Boolean.parseBoolean(System.getProperty("charun.mineDbg", "false"));

    /** 【诊断】每座矿道的 `{件数, 原始minY, 原始maxY, span, target, dy, 移动后minY, 移动后maxY}`。 */
    public static final java.util.List<long[]> MINE_STATS =
        java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    /** 【诊断】矿道**锚点区块**集合（区分"结构座数"与"被重建的次数"）。 */
    public static final java.util.Set<String> MINE_ANCHORS =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 当前正在生成的那座矿道的锚点（由 {@code ProceduralStructureStart.mineshaft} 设置）。 */
    static String anchorKey = "?";

    private static void vanillaMove(List<Piece> pieces, RandomSource rng) {
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (Piece p : pieces) {
            minY = Math.min(minY, p.box.minY);
            maxY = Math.max(maxY, p.box.maxY);
            minX = Math.min(minX, p.box.minX);
            maxX = Math.max(maxX, p.box.maxX);
            minZ = Math.min(minZ, p.box.minZ);
            maxZ = Math.max(maxZ, p.box.maxZ);
        }
        int span = maxY - minY + 1;
        int base = SEA_LEVEL - 10;
        int target = span + WORLD_MIN_Y + 1;
        if (target < base) {
            target += rng.nextInt(base - target);
        }
        int dy = target - maxY;
        for (Piece p : pieces) p.move(dy);
        if (MINE_DBG && MINE_STATS.size() < 4000) {
            MINE_STATS.add(new long[]{pieces.size(), minY, maxY, span, target, dy,
                minY + dy, maxY + dy, minX, maxX, minZ, maxZ});
            MINE_ANCHORS.add(anchorKey);
        }
    }

    private static boolean collides(List<Piece> pieces, BoundingBox bb) {
        for (Piece p : pieces) {
            BoundingBox b = p.box;
            if (bb.maxX >= b.minX && bb.minX <= b.maxX
                && bb.maxY >= b.minY && bb.minY <= b.maxY
                && bb.maxZ >= b.minZ && bb.minZ <= b.maxZ) return true;
        }
        return false;
    }

    /**
     * 原版 {@code MineshaftPieces.generateAndAddPiece}。
     *
     * <h2>【#42 修复】两处与原版不符，导致矿井拓扑失控</h2>
     * <ol>
     *   <li><b>子件深度没 +1</b> —— 原版建子件时传的是 {@code depth + 1}
     *       （反编译 {@code fhs.a(ffs,fft,bgr,int,int,int,iz,int)}：
     *       {@code c child = fhs.a(pieces, random, x, y, z, dir, depth + 1, type);}），
     *       而 {@code addChildren} 又把**自己的** {@code getGenDepth()} 传回来，
     *       于是每下一层深度 +1。旧实现传的是 {@code depth} 本身 →
     *       <b>主链深度恒为 0，{@code depth > 8} 的终止条件永远不成立</b> →
     *       矿井一路疯长到 400 件的人工上限（实测 40 座样本平均 390 件、跨度 179×194 格
     *       ≈12 区块、Y 掉到 -75），远超 3×3 预注册窗口 → 大片分件永久缺失（"互不连接"）。</li>
     *   <li><b>范围检查参照物错</b> —— 原版量的是**父件**包围盒
     *       （{@code Math.abs(x - parent.box.minX()) > 80}），旧实现量的是
     *       {@code pieces.get(0)}（房间）。</li>
     * </ol>
     * 两处修好后矿井规模回到原版量级（深度 ≤8），跨度收敛到数个区块。
     */
    private static Piece generateAndAddPiece(List<Piece> pieces, Piece parent, RandomSource rng,
                                            int x, int y, int z, Orient dir, int depth, boolean mesa) {
        if (depth > MAX_DEPTH) return null;
        if (Math.abs(x - parent.box.minX) > MAX_RANGE
            || Math.abs(z - parent.box.minZ) > MAX_RANGE) return null;
        // 总量保险: 递归深度被 MAX_DEPTH 约束后正常不会再撞上限, 保留作为兜底。
        if (pieces.size() >= 400) return null;
        Piece p = createRandomShaftPiece(pieces, rng, x, y, z, dir, depth + 1, mesa);
        if (p != null) {
            pieces.add(p);
            addChildren(p, parent, pieces, rng);
        }
        return p;
    }

    private static Piece createRandomShaftPiece(List<Piece> pieces, RandomSource rng,
                                                int x, int y, int z, Orient dir, int depth, boolean mesa) {
        int roll = rng.nextInt(100);
        if (roll >= 80) {
            BoundingBox bb = findCrossing(pieces, rng, x, y, z, dir);
            if (bb != null) return newCrossing(depth, bb, dir, mesa);
        } else if (roll >= 70) {
            BoundingBox bb = findStairs(pieces, rng, x, y, z, dir);
            if (bb != null) return new Piece(Kind.STAIRS, bb, dir, depth, mesa);
        } else {
            BoundingBox bb = findCorridorSize(pieces, rng, x, y, z, dir);
            if (bb != null) {
                Piece c = new Piece(Kind.CORRIDOR, bb, dir, depth, mesa);
                c.hasRails = rng.nextInt(3) == 0;
                c.spiderCorridor = !c.hasRails && rng.nextInt(23) == 0;
                c.numSections = (dir == Orient.NORTH || dir == Orient.SOUTH)
                    ? spanZ(bb) / 5 : spanX(bb) / 5;
                return c;
            }
        }
        return null;
    }

    private static Piece newCrossing(int depth, BoundingBox bb, Orient dir, boolean mesa) {
        Piece c = new Piece(Kind.CROSSING, bb, dir, depth, mesa);
        c.isTwoFloored = spanY(bb) > 3;
        return c;
    }

    private static BoundingBox findCrossing(List<Piece> pieces, RandomSource rng,
                                            int x, int y, int z, Orient dir) {
        int h = rng.nextInt(4) == 0 ? 6 : 2;
        BoundingBox bb = switch (dir) {
            case NORTH -> new BoundingBox(x - 1, y, z - 4, x + 3, y + h, z);
            case SOUTH -> new BoundingBox(x - 1, y, z, x + 3, y + h, z + 4);
            case WEST  -> new BoundingBox(x - 4, y, z - 1, x, y + h, z + 3);
            case EAST  -> new BoundingBox(x, y, z - 1, x + 4, y + h, z + 3);
        };
        if (collides(pieces, bb)) return null;
        return bb;
    }

    private static BoundingBox findStairs(List<Piece> pieces, RandomSource rng,
                                          int x, int y, int z, Orient dir) {
        BoundingBox bb = switch (dir) {
            case NORTH -> new BoundingBox(x, y - 5, z - 8, x + 2, y + 2, z);
            case SOUTH -> new BoundingBox(x, y - 5, z, x + 2, y + 2, z + 8);
            case WEST  -> new BoundingBox(x - 8, y - 5, z, x, y + 2, z + 2);
            case EAST  -> new BoundingBox(x, y - 5, z, x + 8, y + 2, z + 2);
        };
        if (collides(pieces, bb)) return null;
        return bb;
    }

    private static BoundingBox findCorridorSize(List<Piece> pieces, RandomSource rng,
                                                int x, int y, int z, Orient dir) {
        int sections = rng.nextInt(3) + 2;
        while (sections > 0) {
            int len = sections * 5;
            BoundingBox bb = switch (dir) {
                case NORTH -> new BoundingBox(x, y, z - (len - 1), x + 2, y + 2, z);
                case SOUTH -> new BoundingBox(x, y, z, x + 2, y + 2, z + len - 1);
                case WEST  -> new BoundingBox(x - (len - 1), y, z, x, y + 2, z + 2);
                case EAST  -> new BoundingBox(x, y, z, x + len - 1, y + 2, z + 2);
            };
            if (!collides(pieces, bb)) return bb;
            sections--;
        }
        return null;
    }

    /**
     * 原版 {@code BoundingBox.getXSpan()/getYSpan()/getZSpan()}（混淆 {@code ffg.d()/e()/f()}）。
     *
     * <p>★ 字节码证据（1.21.11 {@code ffg}）：
     * <pre>
     *   ffg.d(): getfield ffg.g:I (maxX); getfield ffg.d:I (minX); isub; iconst_1; iadd; ireturn
     *   ffg.e(): maxY - minY + 1
     *   ffg.f(): maxZ - minZ + 1
     * </pre>
     * ⇒ <b>都是闭区间长度，必须 +1</b>。旧实现漏了 +1，导致
     * {@code addRoomChildren} 的循环上界与 {@code rng.nextInt(span)} 的取值范围全部偏小 1
     * —— 房间每边少生成一个开口，整棵分件树规模大幅缩水
     * （实测锚点 (-4,1)：我方 58 件 vs 原版 158 件）。
     */
    private static int spanX(BoundingBox bb) { return bb.maxX - bb.minX + 1; }
    private static int spanY(BoundingBox bb) { return bb.maxY - bb.minY + 1; }
    private static int spanZ(BoundingBox bb) { return bb.maxZ - bb.minZ + 1; }

    /**
     * ★★ {@code parent} 是**原始**父件（原版 {@code fhs.a(ffs,fft,bgr,...)} 里一路透传的
     * {@code $$0}），不是当前件的直接父件。它只用于
     * {@code Math.abs(x - parent.getBoundingBox().minX()) > 80} 这个范围闸门，
     * 而该闸门一旦命中就 {@code return null}、**跳过 {@code createRandomShaftPiece} 的
     * {@code nextInt(100)}** —— 所以传错 parent 会让整条随机流错位
     * （实测锚点 (-3,5)：第 75 件起分叉，件数 115 vs 原版 154）。
     */
    private static void addChildren(Piece p, Piece parent, List<Piece> pieces, RandomSource rng) {
        switch (p.kind) {
            case ROOM -> addRoomChildren(p, parent, pieces, rng);
            case CORRIDOR -> addCorridorChildren(p, parent, pieces, rng);
            case CROSSING -> addCrossingChildren(p, parent, pieces, rng);
            case STAIRS -> addStairsChildren(p, parent, pieces, rng);
        }
    }

    private static void addRoomChildren(Piece room, Piece parent, List<Piece> pieces, RandomSource rng) {
        int depth = room.genDepth;
        BoundingBox b = room.box;
        int yRange = Math.max(1, spanY(b) - 3 - 1);
        for (int n = 0; n < spanX(b)
                && (n += rng.nextInt(spanX(b))) + 3 <= spanX(b); n += 4) {
            Piece child = generateAndAddPiece(pieces, parent, rng,
                b.minX + n, b.minY + rng.nextInt(yRange) + 1, b.minZ - 1, Orient.NORTH, depth, room.mesa);
            if (child != null) room.childEntrances.add(new BoundingBox(
                child.box.minX, child.box.minY, b.minZ, child.box.maxX, child.box.maxY, b.minZ + 1));
        }
        for (int n = 0; n < spanX(b)
                && (n += rng.nextInt(spanX(b))) + 3 <= spanX(b); n += 4) {
            Piece child = generateAndAddPiece(pieces, parent, rng,
                b.minX + n, b.minY + rng.nextInt(yRange) + 1, b.maxZ + 1, Orient.SOUTH, depth, room.mesa);
            if (child != null) room.childEntrances.add(new BoundingBox(
                child.box.minX, child.box.minY, b.maxZ - 1, child.box.maxX, child.box.maxY, b.maxZ));
        }
        for (int n = 0; n < spanZ(b)
                && (n += rng.nextInt(spanZ(b))) + 3 <= spanZ(b); n += 4) {
            Piece child = generateAndAddPiece(pieces, parent, rng,
                b.minX - 1, b.minY + rng.nextInt(yRange) + 1, b.minZ + n, Orient.WEST, depth, room.mesa);
            if (child != null) room.childEntrances.add(new BoundingBox(
                b.minX, child.box.minY, child.box.minZ, b.minX + 1, child.box.maxY, child.box.maxZ));
        }
        for (int n = 0; n < spanZ(b)
                && (n += rng.nextInt(spanZ(b))) + 3 <= spanZ(b); n += 4) {
            Piece child = generateAndAddPiece(pieces, parent, rng,
                b.maxX + 1, b.minY + rng.nextInt(yRange) + 1, b.minZ + n, Orient.EAST, depth, room.mesa);
            if (child != null) room.childEntrances.add(new BoundingBox(
                b.maxX - 1, child.box.minY, child.box.minZ, b.maxX, child.box.maxY, child.box.maxZ));
        }
    }

    private static void addCorridorChildren(Piece p, Piece parent, List<Piece> pieces, RandomSource rng) {
        int depth = p.genDepth;
        BoundingBox b = p.box;
        int roll = rng.nextInt(4);
        int yJitter = b.minY - 1 + rng.nextInt(3);
        switch (p.orient) {
            case NORTH -> {
                if (roll <= 1) generateAndAddPiece(pieces, parent, rng, b.minX, yJitter, b.minZ - 1, Orient.NORTH, depth, p.mesa);
                else if (roll == 2) generateAndAddPiece(pieces, parent, rng, b.minX - 1, yJitter, b.minZ, Orient.WEST, depth, p.mesa);
                else generateAndAddPiece(pieces, parent, rng, b.maxX + 1, yJitter, b.minZ, Orient.EAST, depth, p.mesa);
            }
            case SOUTH -> {
                if (roll <= 1) generateAndAddPiece(pieces, parent, rng, b.minX, yJitter, b.maxZ + 1, Orient.SOUTH, depth, p.mesa);
                else if (roll == 2) generateAndAddPiece(pieces, parent, rng, b.minX - 1, yJitter, b.maxZ - 3, Orient.WEST, depth, p.mesa);
                else generateAndAddPiece(pieces, parent, rng, b.maxX + 1, yJitter, b.maxZ - 3, Orient.EAST, depth, p.mesa);
            }
            case WEST -> {
                if (roll <= 1) generateAndAddPiece(pieces, parent, rng, b.minX - 1, yJitter, b.minZ, Orient.WEST, depth, p.mesa);
                else if (roll == 2) generateAndAddPiece(pieces, parent, rng, b.minX, yJitter, b.minZ - 1, Orient.NORTH, depth, p.mesa);
                else generateAndAddPiece(pieces, parent, rng, b.minX, yJitter, b.maxZ + 1, Orient.SOUTH, depth, p.mesa);
            }
            case EAST -> {
                if (roll <= 1) generateAndAddPiece(pieces, parent, rng, b.maxX + 1, yJitter, b.minZ, Orient.EAST, depth, p.mesa);
                else if (roll == 2) generateAndAddPiece(pieces, parent, rng, b.maxX - 3, yJitter, b.minZ - 1, Orient.NORTH, depth, p.mesa);
                else generateAndAddPiece(pieces, parent, rng, b.maxX - 3, yJitter, b.maxZ + 1, Orient.SOUTH, depth, p.mesa);
            }
        }
        if (depth >= MAX_DEPTH) return;
        // 侧面支线
        if (p.orient == Orient.NORTH || p.orient == Orient.SOUTH) {
            for (int z = b.minZ + 3; z + 3 <= b.maxZ; z += 5) {
                int r = rng.nextInt(5);
                if (r == 0) generateAndAddPiece(pieces, parent, rng, b.minX - 1, b.minY, z, Orient.WEST, depth + 1, p.mesa);
                else if (r == 1) generateAndAddPiece(pieces, parent, rng, b.maxX + 1, b.minY, z, Orient.EAST, depth + 1, p.mesa);
            }
        } else {
            for (int x = b.minX + 3; x + 3 <= b.maxX; x += 5) {
                int r = rng.nextInt(5);
                if (r == 0) generateAndAddPiece(pieces, parent, rng, x, b.minY, b.minZ - 1, Orient.NORTH, depth + 1, p.mesa);
                else if (r == 1) generateAndAddPiece(pieces, parent, rng, x, b.minY, b.maxZ + 1, Orient.SOUTH, depth + 1, p.mesa);
            }
        }
    }

    private static void addCrossingChildren(Piece p, Piece parent, List<Piece> pieces, RandomSource rng) {
        int depth = p.genDepth;
        BoundingBox b = p.box;
        switch (p.orient) {
            case NORTH -> {
                generateAndAddPiece(pieces, parent, rng, b.minX + 1, b.minY, b.minZ - 1, Orient.NORTH, depth, p.mesa);
                generateAndAddPiece(pieces, parent, rng, b.minX - 1, b.minY, b.minZ + 1, Orient.WEST, depth, p.mesa);
                generateAndAddPiece(pieces, parent, rng, b.maxX + 1, b.minY, b.minZ + 1, Orient.EAST, depth, p.mesa);
            }
            case SOUTH -> {
                generateAndAddPiece(pieces, parent, rng, b.minX + 1, b.minY, b.maxZ + 1, Orient.SOUTH, depth, p.mesa);
                generateAndAddPiece(pieces, parent, rng, b.minX - 1, b.minY, b.minZ + 1, Orient.WEST, depth, p.mesa);
                generateAndAddPiece(pieces, parent, rng, b.maxX + 1, b.minY, b.minZ + 1, Orient.EAST, depth, p.mesa);
            }
            case WEST -> {
                generateAndAddPiece(pieces, parent, rng, b.minX + 1, b.minY, b.minZ - 1, Orient.NORTH, depth, p.mesa);
                generateAndAddPiece(pieces, parent, rng, b.minX + 1, b.minY, b.maxZ + 1, Orient.SOUTH, depth, p.mesa);
                generateAndAddPiece(pieces, parent, rng, b.minX - 1, b.minY, b.minZ + 1, Orient.WEST, depth, p.mesa);
            }
            case EAST -> {
                generateAndAddPiece(pieces, parent, rng, b.minX + 1, b.minY, b.minZ - 1, Orient.NORTH, depth, p.mesa);
                generateAndAddPiece(pieces, parent, rng, b.minX + 1, b.minY, b.maxZ + 1, Orient.SOUTH, depth, p.mesa);
                generateAndAddPiece(pieces, parent, rng, b.maxX + 1, b.minY, b.minZ + 1, Orient.EAST, depth, p.mesa);
            }
        }
        if (p.isTwoFloored) {
            if (rng.nextBoolean()) generateAndAddPiece(pieces, parent, rng, b.minX + 1, b.minY + 4, b.minZ - 1, Orient.NORTH, depth, p.mesa);
            if (rng.nextBoolean()) generateAndAddPiece(pieces, parent, rng, b.minX - 1, b.minY + 4, b.minZ + 1, Orient.WEST, depth, p.mesa);
            if (rng.nextBoolean()) generateAndAddPiece(pieces, parent, rng, b.maxX + 1, b.minY + 4, b.minZ + 1, Orient.EAST, depth, p.mesa);
            if (rng.nextBoolean()) generateAndAddPiece(pieces, parent, rng, b.minX + 1, b.minY + 4, b.maxZ + 1, Orient.SOUTH, depth, p.mesa);
        }
    }

    private static void addStairsChildren(Piece p, Piece parent, List<Piece> pieces, RandomSource rng) {
        int depth = p.genDepth;
        BoundingBox b = p.box;
        switch (p.orient) {
            case NORTH -> generateAndAddPiece(pieces, parent, rng, b.minX, b.minY, b.minZ - 1, Orient.NORTH, depth, p.mesa);
            case SOUTH -> generateAndAddPiece(pieces, parent, rng, b.minX, b.minY, b.maxZ + 1, Orient.SOUTH, depth, p.mesa);
            case WEST -> generateAndAddPiece(pieces, parent, rng, b.minX - 1, b.minY, b.minZ, Orient.WEST, depth, p.mesa);
            case EAST -> generateAndAddPiece(pieces, parent, rng, b.maxX + 1, b.minY, b.minZ, Orient.EAST, depth, p.mesa);
        }
    }
}
