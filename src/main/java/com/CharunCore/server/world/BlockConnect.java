package com.CharunCore.server.world;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;

/**
 * 【#184】可连接方块（栅栏 / 石墙 / 玻璃板 / 铁栏杆）的连接与朝向自动推导。
 *
 * <h2>原版规则（1.21）</h2>
 * <ul>
 *   <li><b>栅栏</b> {@code FenceBlock.connectsTo}：邻块是栅栏、栅栏门，或侧面是完整实心面
 *       ⇒ 该方向连接。**不**连石墙 / 玻璃板。</li>
 *   <li><b>玻璃板 / 铁栏杆</b> {@code IronBarsBlock.attachesTo}：邻块是同类、栅栏、栅栏门，
 *       或完整实心面 ⇒ 连接。</li>
 *   <li><b>石墙</b> {@code WallBlock.updateShape}：
 *       <ul>
 *         <li>水平连接 {@code connectsTo}：同类墙、玻璃板/铁栏杆、轴向垂直的栅栏门、
 *             或（非连接例外方块的）完整坚固侧面；**不**连木栅栏。</li>
 *         <li>{@code low/tall}：由**正上方** {@code (x,y+1,z)} 的底面碰撞箱是否遮盖该方向臂决定
 *             （上方同方向也有墙/板/栅栏连接、或上方是实心底面 ⇒ {@code tall}，否则 {@code low}）。</li>
 *         <li>{@code up}（{@code shouldRaisePost}）：上方有 {@code up=true} 的墙、孤立柱、
 *             非对称连接（端头/拐角/T 字口）、非双 {@code tall} 直线且上方有柱覆盖/火把告示牌等 ⇒ {@code true}。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p>写入一律走 {@link WorldManager#setBlockRaw}（只改数据 + 脏标记），
 * 避免"改形状"再触发一轮流体/红石/光照通知；客户端用一次单块更新广播。
 */
public final class BlockConnect {

    private static final ThreadLocal<Boolean> BUSY = ThreadLocal.withInitial(() -> false);

    /** 红测开关：{@code -Dcharun.legacyConnect=true} 恢复"从不重算连接"的旧行为。 */
    private static final boolean LEGACY = Boolean.getBoolean("charun.legacyConnect");

    /** 红测开关：{@code -Dcharun.legacyWall=true} 恢复石墙旧连接推导（邻格上方判 tall / up 误清 / 误连栅栏）。 */
    public static boolean LEGACY_WALL = Boolean.getBoolean("charun.legacyWall");

    private static final String[] HORIZ = {"north", "south", "west", "east"};
    private static final int[][] OFFS = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};

    private BlockConnect() {}

    // ── 分类 ────────────────────────────────────────────────────────────────

    static String bare(String name) {
        if (name == null) return null;
        return name.startsWith("minecraft:") ? name.substring(10) : name;
    }

    public static boolean isFence(String n) {
        return n != null && n.endsWith("_fence");            // *_fence_gate 不以 _fence 结尾
    }

    public static boolean isGate(String n) {
        return n != null && n.endsWith("_fence_gate");
    }

    public static boolean isPane(String n) {
        return n != null && (n.equals("glass_pane") || n.endsWith("_glass_pane") || n.equals("iron_bars"));
    }

    public static boolean isWall(String n) {
        return n != null && n.endsWith("_wall");             // oak_wall_sign 结尾是 sign，不会命中
    }

    public static boolean isConnectable(String n) {
        return isFence(n) || isPane(n) || isWall(n);
    }

    // ── 入口 ────────────────────────────────────────────────────────────────

    /** 方块变化后：把"形状依赖这一格"的方块全部重算一遍。 */
    public static void afterChange(DimensionType dim, int x, int y, int z, int oldState, int newState) {
        if (LEGACY || BUSY.get()) return;

        boolean any = isConnectable(bare(BlockStateHelper.getName(newState)))
                   || isConnectable(bare(BlockStateHelper.getName(oldState)));
        if (!any) {
            // 快速闸门：自己不是连接方块时，只有"邻居是连接方块"才需要继续。
            for (int[] o : OFFS) {
                if (isConnectable(bare(BlockStateHelper.getName(
                        WorldManager.getBlockState(dim, x + o[0], y, z + o[1]))))) { any = true; break; }
            }
            if (!any) {
                if (isConnectable(bare(BlockStateHelper.getName(
                        WorldManager.getBlockState(dim, x, y + 1, z))))) { any = true; }
                else if (isWall(bare(BlockStateHelper.getName(
                        WorldManager.getBlockState(dim, x, y - 1, z))))) { any = true; }
            }
        }
        if (!any) return;

        BUSY.set(true);
        try {
            recompute(dim, x, y, z);
            for (int[] o : OFFS) {
                int nx = x + o[0], nz = z + o[1];
                recompute(dim, nx, y, nz);
                if (!LEGACY_WALL) propagateWallDown(dim, nx, y - 1, nz);
            }
            if (LEGACY_WALL) {
                recompute(dim, x, y - 1, z);
            } else {
                propagateWallDown(dim, x, y - 1, z);
            }
        } finally {
            BUSY.set(false);
        }
    }

    /** 沿石墙柱向下传播重算：上方墙的连接/up 变化会影响正下方墙的 low/tall 与 up，直到不再变化或非墙。 */
    private static void propagateWallDown(DimensionType dim, int cx, int startY, int cz) {
        int minY = dim != null ? dim.minY : -64;
        for (int cy = startY; cy >= minY; cy--) {
            int st = WorldManager.getBlockState(dim, cx, cy, cz);
            String n = bare(BlockStateHelper.getName(st));
            if (!isWall(n)) break;
            int ns = compute(dim, cx, cy, cz, st, n);
            if (ns == st || ns == 0) break;
            if (!WorldManager.setBlockRaw(dim, cx, cy, cz, ns)) break;
            NetworkHandler.broadcastBlockChange(dim, cx, cy, cz, ns);
        }
    }

    /**
     * 重算 (x,y,z) 自己 + 它的 4 个水平邻居。
     * 只写数据、不递归，因此可以被 {@link #afterChange} 安全地批量调用。
     */
    public static void recompute(DimensionType dim, int x, int y, int z) {
        int st = WorldManager.getBlockState(dim, x, y, z);
        String n = bare(BlockStateHelper.getName(st));
        if (!isConnectable(n)) return;
        apply(dim, x, y, z, st, n);
        if (isWall(n) && LEGACY_WALL) {
            for (int[] o : OFFS) {
                int nx = x + o[0], nz = z + o[1];
                int nst = WorldManager.getBlockState(dim, nx, y, nz);
                String nn = bare(BlockStateHelper.getName(nst));
                if (isConnectable(nn)) apply(dim, nx, y, nz, nst, nn);
            }
        }
    }

    private static void apply(DimensionType dim, int x, int y, int z, int st, String n) {
        int ns = compute(dim, x, y, z, st, n);
        if (ns == st || ns == 0) return;
        // ★【#194】只有**真的写进区块**才广播；写失败还广播会让客户端与服务端形状不一致。
        if (!WorldManager.setBlockRaw(dim, x, y, z, ns)) return;
        NetworkHandler.broadcastBlockChange(dim, x, y, z, ns);
    }

    // ── 计算 ────────────────────────────────────────────────────────────────

    private static int compute(DimensionType dim, int x, int y, int z, int state, String self) {
        int out = state;
        boolean wall = isWall(self);
        int aboveState = wall ? WorldManager.getBlockState(dim, x, y + 1, z) : 0;
        String aboveName = wall ? bare(BlockStateHelper.getName(aboveState)) : null;

        String[] wallSides = wall ? new String[4] : null;
        for (int i = 0; i < 4; i++) {
            String dir = HORIZ[i];
            int nx = x + OFFS[i][0], nz = z + OFFS[i][1];
            int nst = WorldManager.getBlockState(dim, nx, y, nz);
            String nn = bare(BlockStateHelper.getName(nst));
            boolean solid = BlockStateHelper.isSolidOpaque(nst);

            if (wall) {
                String side = "none";
                if (LEGACY_WALL) {
                    if (isWall(nn) || isFence(nn) || isPane(nn) || isGate(nn) || solid) {
                        int up = WorldManager.getBlockState(dim, nx, y + 1, nz);
                        String upN = bare(BlockStateHelper.getName(up));
                        side = (isWall(upN) || isFence(upN) || isPane(upN)) ? "tall" : "low";
                    }
                } else if (connectsWall(nst, nn, dir, solid)) {
                    side = wallSideCovers(aboveState, aboveName, dir) ? "tall" : "low";
                }
                wallSides[i] = side;
                out = BlockStateHelper.withProp(out, dir, side);
            } else {
                boolean conn = isFence(self)
                    ? (isFence(nn) || isGate(nn) || solid)
                    : (isPane(nn) || isFence(nn) || isGate(nn) || solid);
                out = BlockStateHelper.withProp(out, dir, conn ? "true" : "false");
            }
        }
        if (wall) {
            boolean raise = LEGACY_WALL
                ? (BlockStateHelper.isSolidOpaque(aboveState) || isWall(aboveName))
                : shouldRaisePost(aboveState, aboveName, wallSides[0], wallSides[1], wallSides[2], wallSides[3]);
            out = BlockStateHelper.withProp(out, "up", raise ? "true" : "false");
        }
        return out;
    }

    /** 原版 {@code WallBlock.connectsTo}：墙/板/栏杆/垂直栅栏门/完整面（排除叶子/潜影盒/南瓜/屏障）。 */
    private static boolean connectsWall(int nst, String nn, String dir, boolean solid) {
        if (nn == null || nst == 0) return false;
        if (isWall(nn) || isPane(nn)) return true;
        if (isGate(nn)) {
            String gf = BlockStateHelper.getProp(nst, "facing");
            boolean nsDir = "north".equals(dir) || "south".equals(dir);
            return nsDir ? ("east".equals(gf) || "west".equals(gf))
                         : ("north".equals(gf) || "south".equals(gf));
        }
        if (isExceptionForConnection(nn)) return false;
        return solid || isDoubleSlab(nst, nn) || isGlassOrIce(nn);
    }

    /** 原版 {@code WallBlock.makeWallState}：正上方方块底面碰撞箱是否遮盖该方向墙臂 [7..9, 0..9]。 */
    private static boolean wallSideCovers(int aboveState, String aboveName, String dir) {
        if (aboveState == 0 || aboveName == null) return false;
        if (isWall(aboveName)) return !"none".equals(BlockStateHelper.getProp(aboveState, dir));
        if (isPane(aboveName) || isFence(aboveName)) {
            return "true".equals(BlockStateHelper.getProp(aboveState, dir));
        }
        if (isDoubleSlab(aboveState, aboveName)
                || (aboveName.endsWith("_slab") && "bottom".equals(BlockStateHelper.getProp(aboveState, "type")))) {
            return true;
        }
        if (aboveName.endsWith("_stairs") && "bottom".equals(BlockStateHelper.getProp(aboveState, "half"))) {
            return true;
        }
        if (isGlassOrIce(aboveName)) return true;
        return BlockStateHelper.isSolidOpaque(aboveState) && !isInsetBlock(aboveName);
    }

    /** 原版 {@code WallBlock.shouldRaisePost}：精确判定中间立柱 {@code up} 属性。 */
    private static boolean shouldRaisePost(int aboveState, String aboveName,
                                           String north, String south, String west, String east) {
        if (isWall(aboveName) && "true".equals(BlockStateHelper.getProp(aboveState, "up"))) {
            return true;
        }
        boolean nNone = "none".equals(north);
        boolean sNone = "none".equals(south);
        boolean wNone = "none".equals(west);
        boolean eNone = "none".equals(east);
        if ((nNone && sNone && wNone && eNone) || (nNone != sNone) || (wNone != eNone)) {
            return true;
        }
        if (("tall".equals(north) && "tall".equals(south))
                || ("tall".equals(west) && "tall".equals(east))) {
            return false;
        }
        if (aboveState == 0 || aboveName == null) return false;
        if (isWallPostOverride(aboveName)) return true;
        boolean hasCol = BlockManager.collisionShapesLoaded()
            ? BlockManager.hasCollision(aboveName)
            : BlockStateHelper.isSolidOpaque(aboveState);
        return hasCol && BlockStateHelper.canSupportCenterDown(aboveState);
    }

    /** 原版 {@code Block.isExceptionForConnection}。 */
    private static boolean isExceptionForConnection(String n) {
        return n.endsWith("_leaves") || n.equals("barrier")
            || n.equals("carved_pumpkin") || n.equals("jack_o_lantern")
            || n.equals("melon") || n.equals("pumpkin")
            || n.equals("shulker_box") || n.endsWith("_shulker_box");
    }

    /** 原版 {@code BlockTags.WALL_POST_OVERRIDE}：火把/告示牌/旗帜/压力板/绊线/仙人掌花。 */
    private static boolean isWallPostOverride(String n) {
        return n.equals("torch") || n.equals("wall_torch")
            || n.equals("soul_torch") || n.equals("soul_wall_torch")
            || n.equals("redstone_torch") || n.equals("redstone_wall_torch")
            || n.equals("copper_torch") || n.equals("copper_wall_torch")
            || n.equals("tripwire") || n.equals("cactus_flower")
            || n.endsWith("_sign") || n.endsWith("_wall_sign")
            || n.endsWith("_hanging_sign") || n.endsWith("_wall_hanging_sign")
            || n.endsWith("_banner") || n.endsWith("_wall_banner")
            || n.endsWith("_pressure_plate");
    }

    private static boolean isDoubleSlab(int st, String n) {
        return n.endsWith("_slab") && "double".equals(BlockStateHelper.getProp(st, "type"));
    }

    private static boolean isGlassOrIce(String n) {
        return n.equals("glass") || n.equals("tinted_glass") || n.endsWith("_stained_glass")
            || n.equals("ice");
    }

    /** 底座小于 16x16（如箱子 14x14、附魔台等）的固体方块：能遮盖中心柱 [7..9] 但不遮盖边缘壁 [0..9]。 */
    private static boolean isInsetBlock(String n) {
        return n.equals("chest") || n.equals("trapped_chest") || n.equals("ender_chest")
            || n.equals("enchanting_table") || n.equals("stonecutter") || n.equals("lectern")
            || n.equals("cauldron") || n.endsWith("_cauldron") || n.equals("anvil")
            || n.equals("chipped_anvil") || n.equals("damaged_anvil");
    }
}
