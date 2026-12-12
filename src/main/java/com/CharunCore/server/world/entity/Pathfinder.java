package com.CharunCore.server.world.entity;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.PriorityQueue;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 3D A* 寻路与移动导航核心（对齐并强化原版 {@code WalkNodeEvaluator} / {@code SwimNodeEvaluator} /
 * {@code FlyNodeEvaluator} + 路径拉直平滑 + 地表选点 + 危险规避 + 开门感知）。
 *
 * <p>特性：
 * <ul>
 *   <li>完整 3D A*：二进制最小堆 {@link PriorityQueue}；支持平走、斜向走（防穿角）、上跳 1 格
 *       （必须有实心支撑且头顶净空）与安全下坠（最多 {@code maxFall} 格）；</li>
 *   <li>地形全兼容：台阶/楼梯/耕地/草径/灵魂沙/泥巴/冰/开启的门与栅栏门等均正确识别为可站立或可通行，
 *       不再被 {@code isSolidOpaque=false} 误拒绝；栅栏/墙/关闭的栅栏门按 1.5 格高障拦截；</li>
 *   <li>避险代价：熔岩/火焰/仙人掌/甜浆果/凋灵玫瑰/点燃营火/细雪严格避让；岩浆块与水体按高惩罚代价绕路
 *       （陆地生物优先走干路，必要时仍可涉水脱困）；</li>
 *   <li>路径平滑（String-Pulling）：在可行走且无障碍的同层/斜向路段抽稀拐点，移动自然不折线抖动；</li>
 *   <li>游荡找点 {@link #pickWanderTarget}：按生物类型（陆地/水生/飞行）在真实地表/水体/空域多轮采样可用点，
 *       彻底解决起伏地形上按当前 {@code y} 选点导致寻路全失败而原地发呆的问题。</li>
 * </ul>
 */
public final class Pathfinder {

    /** 兼容 #186 负坐标符号扩展红测开关（-Dcharun.navPackLegacy=true）。 */
    public static final boolean NAV_PACK_LEGACY = Boolean.getBoolean("charun.navPackLegacy");

    public enum Mode { WALK, SWIM, FLY }

    public record NavOpts(
            Mode mode,
            int maxRange,
            int maxYDiff,
            int maxNodes,
            int clearanceHeight,
            int maxFall,
            boolean canOpenDoors,
            boolean freezeImmune,
            boolean allowPartial) {
        public static NavOpts walk(int clearanceHeight, boolean canOpenDoors, boolean freezeImmune, boolean allowPartial) {
            return new NavOpts(Mode.WALK, 28, 12, 1400, Math.max(1, clearanceHeight), 3,
                    canOpenDoors, freezeImmune, allowPartial);
        }

        public static NavOpts swim(int clearanceHeight) {
            return new NavOpts(Mode.SWIM, 24, 14, 900, Math.max(1, clearanceHeight), 0,
                    false, true, true);
        }

        public static NavOpts fly(int clearanceHeight) {
            return new NavOpts(Mode.FLY, 28, 18, 900, Math.max(1, clearanceHeight), 0,
                    false, true, true);
        }
    }

    private Pathfinder() {}

    // ================= 坐标系打包（26/12/26 位有符号） =================

    public static long packKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (y & 0xFFF) << 26) | (z & 0x3FFFFFFL);
    }

    public static int unpackX(long k) {
        return (int) (k >> 38);
    }

    public static int unpackY(long k) {
        int v = (int) ((k >> 26) & 0xFFF);
        if (NAV_PACK_LEGACY) return v;
        return (v & 0x800) != 0 ? v - 0x1000 : v;
    }

    public static int unpackZ(long k) {
        int v = (int) (k & 0x3FFFFFF);
        if (NAV_PACK_LEGACY) return v;
        return (v & 0x2000000) != 0 ? v - 0x4000000 : v;
    }

    // ================= 方块语义分类 =================

    private static String blockName(int state) {
        if (state == 0) return "air";
        String n = BlockStateHelper.getName(state);
        if (n == null) return "air";
        return n.startsWith("minecraft:") ? n.substring(10) : n;
    }

    public static boolean isWater(int state) {
        String n = blockName(state);
        return "water".equals(n) || "flowing_water".equals(n) || "bubble_column".equals(n)
                || "seagrass".equals(n) || "tall_seagrass".equals(n)
                || "kelp".equals(n) || "kelp_plant".equals(n);
    }

    /** 身体可穿过（不挡路）的方块：空气、植物、铁轨、地毯、水、开启的门/活板门，以及可选由智慧生物推开的木门。 */
    public static boolean isPassable(int state, boolean canOpenDoors) {
        if (state == 0) return true;
        String n = blockName(state);
        if ("air".equals(n) || "cave_air".equals(n) || "void_air".equals(n)) return true;
        if ("water".equals(n) || "flowing_water".equals(n) || "bubble_column".equals(n)) return true;
        if (n.endsWith("_door") && !"iron_door".equals(n)) {
            return "true".equals(BlockStateHelper.getProp(state, "open")) || canOpenDoors;
        }
        if (n.endsWith("_fence_gate")) {
            return "true".equals(BlockStateHelper.getProp(state, "open"));
        }
        if (n.endsWith("_trapdoor")) {
            return "true".equals(BlockStateHelper.getProp(state, "open"));
        }
        if (BlockStateHelper.isSolidOpaque(state)) return false;
        // 实心非完整碰撞方块（台阶/楼梯/栅栏/墙/玻璃板/铁栏杆/箱子/铁砧/床）会阻挡身体
        if (n.endsWith("_slab") || n.endsWith("_stairs") || n.endsWith("_fence")
                || n.endsWith("_wall") || n.endsWith("_pane") || "iron_bars".equals(n)
                || "glass".equals(n) || n.endsWith("_stained_glass") || "tinted_glass".equals(n)
                || n.endsWith("_leaves") || "chest".equals(n) || "trapped_chest".equals(n)
                || "ender_chest".equals(n) || n.endsWith("_shulker_box") || n.endsWith("_bed")
                || "anvil".equals(n) || "chipped_anvil".equals(n) || "damaged_anvil".equals(n)
                || "hopper".equals(n) || "cauldron".equals(n) || "water_cauldron".equals(n)
                || "lava_cauldron".equals(n) || "composter".equals(n) || "lectern".equals(n)
                || "stonecutter".equals(n) || "enchanting_table".equals(n) || "grindstone".equals(n)
                || "farmland".equals(n) || "dirt_path".equals(n) || "mud".equals(n)
                || "soul_sand".equals(n) || "ice".equals(n) || "packed_ice".equals(n) || "blue_ice".equals(n)
                || "slime_block".equals(n) || "honey_block".equals(n) || "bamboo".equals(n)
                || "cactus".equals(n) || "sweet_berry_bush".equals(n) || "cobweb".equals(n)) {
            return false;
        }
        if ("snow".equals(n)) {
            String layers = BlockStateHelper.getProp(state, "layers");
            if (layers != null) {
                try { return Integer.parseInt(layers) <= 2; } catch (NumberFormatException ignored) {}
            }
            return true;
        }
        return true;
    }

    /** 栅栏 / 石墙 / 关闭的栅栏门（碰撞高度 1.5，无法跳过）。 */
    public static boolean isTallBarrier(int state) {
        if (state == 0) return false;
        String n = blockName(state);
        if (n.endsWith("_fence") || n.endsWith("_wall")) return true;
        return n.endsWith("_fence_gate") && !"true".equals(BlockStateHelper.getProp(state, "open"));
    }

    /** 脚下方块能否支撑生物站立（包含半砖、楼梯、耕地、草径等非完整方块）。 */
    public static boolean canStandOn(int belowState) {
        if (belowState == 0) return false;
        if (isTallBarrier(belowState)) return false;
        if (BlockStateHelper.isSolidOpaque(belowState)) return true;
        String n = blockName(belowState);
        return n.endsWith("_slab") || n.endsWith("_stairs") || "dirt_path".equals(n)
                || "farmland".equals(n) || "soul_sand".equals(n) || "mud".equals(n)
                || "ice".equals(n) || "packed_ice".equals(n) || "blue_ice".equals(n)
                || "honey_block".equals(n) || "slime_block".equals(n) || "hopper".equals(n)
                || "lectern".equals(n) || "stonecutter".equals(n) || "enchanting_table".equals(n)
                || "composter".equals(n) || "cauldron".equals(n) || "chest".equals(n)
                || "trapped_chest".equals(n) || "ender_chest".equals(n) || n.endsWith("_bed")
                || n.endsWith("_shulker_box") || n.endsWith("_carpet") || "moss_carpet".equals(n)
                || ("snow".equals(n))
                || (n.endsWith("_trapdoor") && !"true".equals(BlockStateHelper.getProp(belowState, "open")))
                || n.endsWith("_leaves") || "glass".equals(n) || n.endsWith("_stained_glass")
                || "tinted_glass".equals(n);
    }

    /** 致命/强伤害方块：禁止主动踩入（除非起点已被困在里面脱困）。 */
    public static boolean isFatalHazard(DimensionType dim, int x, int y, int z, boolean freezeImmune) {
        for (int dy = -1; dy <= 0; dy++) {
            int st = WorldManager.getBlockStateCached(dim, x, y + dy, z);
            if (st == 0) continue;
            String n = blockName(st);
            if ("lava".equals(n) || "flowing_lava".equals(n) || "fire".equals(n)
                    || "soul_fire".equals(n) || "cactus".equals(n)
                    || "sweet_berry_bush".equals(n) || "wither_rose".equals(n)
                    || "lava_cauldron".equals(n)) {
                return true;
            }
            if (("campfire".equals(n) || "soul_campfire".equals(n))
                    && !"false".equals(BlockStateHelper.getProp(st, "lit"))) {
                return true;
            }
            if (!freezeImmune && "powder_snow".equals(n)) return true;
        }
        return false;
    }

    /** 检查站立格 (x,y,z) 对地面生物是否安全可站。 */
    public static boolean canStandAt(DimensionType dim, int x, int y, int z, int clearanceHeight, boolean canOpenDoors) {
        if (y <= -64 || y >= 319) return false;
        int below = WorldManager.getBlockStateCached(dim, x, y - 1, z);
        if (!canStandOn(below)) return false;
        for (int dy = 0; dy < clearanceHeight; dy++) {
            int st = WorldManager.getBlockStateCached(dim, x, y + dy, z);
            if (!isPassable(st, canOpenDoors)) return false;
        }
        return true;
    }

    private static boolean isClosedWoodenDoor(int state) {
        if (state == 0) return false;
        String n = blockName(state);
        return n.endsWith("_door") && !"iron_door".equals(n)
                && !"true".equals(BlockStateHelper.getProp(state, "open"));
    }

    /** 位置额外移动惩罚（陆地避水、避岩浆块、开门略加代价）。 */
    private static double stepPenalty(DimensionType dim, int x, int y, int z, boolean canOpenDoors) {
        double p = 0.0;
        int here = WorldManager.getBlockStateCached(dim, x, y, z);
        if (isWater(here)) p += 6.0;
        if (canOpenDoors && isClosedWoodenDoor(here)) p += 1.2;
        int below = WorldManager.getBlockStateCached(dim, x, y - 1, z);
        if ("magma_block".equals(blockName(below))) p += 12.0;
        return p;
    }

    // ================= 兼容旧 Pathfinder.step 接口 =================

    /** 返回从 (sx,sy,sz) 走向 (tx,ty,tz) 的下一步方块增量 [dx,dy,dz]，无解返回 null。 */
    public static int[] step(DimensionType dim, double sx, double sy, double sz,
                             double tx, double ty, double tz) {
        int bx = (int) Math.floor(sx), by = (int) Math.floor(sy), bz = (int) Math.floor(sz);
        int ex = (int) Math.floor(tx), ey = (int) Math.floor(ty), ez = (int) Math.floor(tz);
        if (Math.abs(ex - bx) > 14 || Math.abs(ey - by) > 8 || Math.abs(ez - bz) > 14) return null;

        if (Math.abs(ey - by) <= 1 && lineClear(dim, bx, by, bz, ex, ey, ez)) {
            return new int[]{Integer.compare(ex, bx), Integer.compare(ey, by), Integer.compare(ez, bz)};
        }
        // 使用保守 maxFall=1（兼容 TestPathfinder：无支撑不允许空中起跳/下坠）
        NavOpts opts = new NavOpts(Mode.WALK, 14, 8, 1200, 2, 1, false, false, false);
        int[] path = findPath(dim, bx, by, bz, ex, ey, ez, opts);
        if (path == null || path.length < 6) return null;
        return new int[]{
            Integer.compare(path[3], bx),
            Integer.compare(path[4], by),
            Integer.compare(path[5], bz)
        };
    }

    private static boolean lineClear(DimensionType dim, int x0, int y0, int z0, int x1, int y1, int z1) {
        int dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        int steps = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
        for (int i = 0; i <= steps; i++) {
            double t = steps == 0 ? 0.0 : (double) i / steps;
            int cx = x0 + (int) Math.round(dx * t);
            int cy = y0 + (int) Math.round(dy * t);
            int cz = z0 + (int) Math.round(dz * t);
            if (!isPassable(WorldManager.getBlockStateCached(dim, cx, cy, cz), false)
                    || !isPassable(WorldManager.getBlockStateCached(dim, cx, cy + 1, cz), false)) {
                return false;
            }
            if (isFatalHazard(dim, cx, cy, cz, false)) return false;
        }
        return true;
    }

    // ================= 统一 3D A* + 路径拉直 =================

    private static final int[][] CARDINAL_XZ = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] ALL_8_XZ = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1},
        {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };
    private static final int[][] DIRS_3D_6 = {
        {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}
    };

    public static int[] findPath(DimensionType dim, int sx, int sy, int sz,
                                 int gx, int gy, int gz, NavOpts opts) {
        if (Math.abs(gx - sx) > opts.maxRange || Math.abs(gz - sz) > opts.maxRange) return null;
        if (Math.abs(gy - sy) > opts.maxYDiff) return null;
        if (sx == gx && sy == gy && sz == gz) return new int[]{sx, sy, sz};

        if (opts.mode == Mode.SWIM) return findVolumePath(dim, sx, sy, sz, gx, gy, gz, opts, true);
        if (opts.mode == Mode.FLY) return findVolumePath(dim, sx, sy, sz, gx, gy, gz, opts, false);

        HashMap<Long, Double> gMap = new HashMap<>(256);
        HashMap<Long, Long> fromMap = new HashMap<>(256);
        PriorityQueue<long[]> open = new PriorityQueue<>((a, b) -> Double.compare(
                Double.longBitsToDouble(a[1]), Double.longBitsToDouble(b[1])));

        long start = packKey(sx, sy, sz);
        long goal = packKey(gx, gy, gz);
        gMap.put(start, 0.0);
        double startH = heur(sx, sy, sz, gx, gy, gz);
        open.add(new long[]{start, Double.doubleToLongBits(startH)});

        long bestPartial = start;
        double bestPartialH = startH;
        int expanded = 0;

        while (!open.isEmpty() && expanded < opts.maxNodes) {
            long[] top = open.poll();
            long cur = top[0];
            if (cur == goal) break;
            double curG = gMap.getOrDefault(cur, Double.MAX_VALUE);
            // 优先队列陈旧条目跳过
            int cx = unpackX(cur), cy = unpackY(cur), cz = unpackZ(cur);
            double expectedF = curG + heur(cx, cy, cz, gx, gy, gz);
            if (Double.longBitsToDouble(top[1]) > expectedF + 1e-6) continue;
            expanded++;

            double curH = heur(cx, cy, cz, gx, gy, gz);
            if (curH < bestPartialH) {
                bestPartialH = curH;
                bestPartial = cur;
            }

            boolean startInWater = isWater(WorldManager.getBlockStateCached(dim, cx, cy, cz));
            boolean startHasGround = canStandOn(WorldManager.getBlockStateCached(dim, cx, cy - 1, cz));

            for (int[] d : ALL_8_XZ) {
                int dx = d[0], dz = d[1];
                int nx = cx + dx, nz = cz + dz;
                boolean diag = (dx != 0 && dz != 0);

                // 对角移动严禁穿墙角：两个正交侧都必须身体净空，且不能是高栏杆
                if (diag) {
                    if (!hasBodyClearance(dim, cx + dx, cy, cz, opts)
                            || !hasBodyClearance(dim, cx, cy, cz + dz, opts)
                            || isTallBarrier(WorldManager.getBlockStateCached(dim, cx + dx, cy, cz))
                            || isTallBarrier(WorldManager.getBlockStateCached(dim, cx, cy, cz + dz))) {
                        continue;
                    }
                }

                // 在平走、上跳 1 格、下坠 1..maxFall 格中找第一个落脚高度
                for (int stepDy = 0; stepDy >= -opts.maxFall - 1; stepDy--) {
                    int tryDy = (stepDy == 0) ? 0 : (stepDy == -1 ? 1 : stepDy + 1);
                    // tryDy 遍历顺序: 0, +1, -1, -2, ..., -maxFall
                    if (diag && tryDy != 0) continue; // 斜跳/斜落易挂边角，只在同层走对角

                    if (tryDy == 1) {
                        // 原版 WalkNodeEvaluator：必须脚下有实心支撑才能上跳 1 格，且当前格头顶预留 1 格
                        if (!startHasGround && !startInWater) continue;
                        int headRoom = WorldManager.getBlockStateCached(dim, cx, cy + opts.clearanceHeight, cz);
                        if (!isPassable(headRoom, opts.canOpenDoors)) continue;
                    }

                    int ny = cy + tryDy;
                    if (!canStandOrSwimStep(dim, nx, ny, nz, opts)) continue;
                    if (isFatalHazard(dim, nx, ny, nz, opts.freezeImmune)) continue;

                    // 下坠时检查垂直落下通道是否全部可穿过
                    if (tryDy < 0) {
                        boolean dropClear = true;
                        for (int checkY = ny + opts.clearanceHeight; checkY <= cy + opts.clearanceHeight - 1; checkY++) {
                            if (!isPassable(WorldManager.getBlockStateCached(dim, nx, checkY, nz), opts.canOpenDoors)) {
                                dropClear = false;
                                break;
                            }
                        }
                        if (!dropClear) continue;
                    }

                    double moveCost = diag ? 1.414 : 1.0;
                    if (tryDy == 1) moveCost += 0.5;
                    else if (tryDy < 0) moveCost += 0.25 * (-tryDy);
                    moveCost += stepPenalty(dim, nx, ny, nz, opts.canOpenDoors);

                    long nk = packKey(nx, ny, nz);
                    double ng = curG + moveCost;
                    if (ng < gMap.getOrDefault(nk, Double.MAX_VALUE)) {
                        gMap.put(nk, ng);
                        fromMap.put(nk, cur);
                        double nf = ng + heur(nx, ny, nz, gx, gy, gz);
                        open.add(new long[]{nk, Double.doubleToLongBits(nf)});
                    }
                    break;
                }
            }
        }

        long targetNode = gMap.containsKey(goal) ? goal
                : (opts.allowPartial && bestPartial != start && bestPartialH + 1.0 < startH ? bestPartial : 0L);
        if (targetNode == 0L) return null;

        int[] raw = reconstructPath(start, targetNode, sx, sy, sz, fromMap);
        return opts.mode == Mode.WALK ? smoothWalkPath(dim, raw, opts) : raw;
    }

    private static boolean canStandOrSwimStep(DimensionType dim, int x, int y, int z, NavOpts opts) {
        if (y <= -64 || y >= 319) return false;
        if (!hasBodyClearance(dim, x, y, z, opts)) return false;
        int below = WorldManager.getBlockStateCached(dim, x, y - 1, z);
        if (isTallBarrier(below)) return false;
        if (canStandOn(below)) return true;
        // 水中允许漂浮/涉水通过
        return isWater(WorldManager.getBlockStateCached(dim, x, y, z));
    }

    private static boolean hasBodyClearance(DimensionType dim, int x, int y, int z, NavOpts opts) {
        for (int dy = 0; dy < opts.clearanceHeight; dy++) {
            int st = WorldManager.getBlockStateCached(dim, x, y + dy, z);
            if (!isPassable(st, opts.canOpenDoors)) return false;
        }
        return true;
    }

    /** 3D 体积 A*（供水生游泳和飞行生物使用）。 */
    private static int[] findVolumePath(DimensionType dim, int sx, int sy, int sz,
                                        int gx, int gy, int gz, NavOpts opts, boolean mustWater) {
        HashMap<Long, Double> gMap = new HashMap<>(128);
        HashMap<Long, Long> fromMap = new HashMap<>(128);
        PriorityQueue<long[]> open = new PriorityQueue<>((a, b) -> Double.compare(
                Double.longBitsToDouble(a[1]), Double.longBitsToDouble(b[1])));

        long start = packKey(sx, sy, sz);
        long goal = packKey(gx, gy, gz);
        gMap.put(start, 0.0);
        double startH = heur(sx, sy, sz, gx, gy, gz);
        open.add(new long[]{start, Double.doubleToLongBits(startH)});

        long bestPartial = start;
        double bestH = startH;
        int expanded = 0;

        while (!open.isEmpty() && expanded < opts.maxNodes) {
            long[] top = open.poll();
            long cur = top[0];
            if (cur == goal) break;
            expanded++;
            int cx = unpackX(cur), cy = unpackY(cur), cz = unpackZ(cur);
            double curG = gMap.getOrDefault(cur, Double.MAX_VALUE);
            double curH = heur(cx, cy, cz, gx, gy, gz);
            if (curH < bestH) { bestH = curH; bestPartial = cur; }

            for (int[] d : DIRS_3D_6) {
                int nx = cx + d[0], ny = cy + d[1], nz = cz + d[2];
                if (ny <= -64 || ny >= 319) continue;
                int st = WorldManager.getBlockStateCached(dim, nx, ny, nz);
                if (mustWater) {
                    if (!isWater(st)) continue;
                } else {
                    if (!hasBodyClearance(dim, nx, ny, nz, opts)) continue;
                    if (isFatalHazard(dim, nx, ny, nz, true)) continue;
                }
                long nk = packKey(nx, ny, nz);
                double ng = curG + 1.0;
                if (ng < gMap.getOrDefault(nk, Double.MAX_VALUE)) {
                    gMap.put(nk, ng);
                    fromMap.put(nk, cur);
                    open.add(new long[]{nk, Double.doubleToLongBits(ng + heur(nx, ny, nz, gx, gy, gz))});
                }
            }
        }
        long targetNode = gMap.containsKey(goal) ? goal : (opts.allowPartial && bestPartial != start ? bestPartial : 0L);
        return targetNode == 0L ? null : reconstructPath(start, targetNode, sx, sy, sz, fromMap);
    }

    private static int[] reconstructPath(long start, long end, int sx, int sy, int sz, HashMap<Long, Long> fromMap) {
        ArrayList<Integer> rev = new ArrayList<>();
        long cur = end;
        int guard = 0;
        while (cur != start && guard++ < 4096) {
            rev.add(unpackX(cur));
            rev.add(unpackY(cur));
            rev.add(unpackZ(cur));
            Long p = fromMap.get(cur);
            if (p == null) break;
            cur = p;
        }
        rev.add(sx); rev.add(sy); rev.add(sz);
        int n = rev.size() / 3;
        int[] out = new int[rev.size()];
        for (int i = 0; i < n; i++) {
            int src = (n - 1 - i) * 3;
            out[i * 3] = rev.get(src);
            out[i * 3 + 1] = rev.get(src + 1);
            out[i * 3 + 2] = rev.get(src + 2);
        }
        return out;
    }

    /** 路径拉直平滑：同一水平层上无障碍、无跌落/危险时跳过冗余拐点，使生物走直线而非锯齿形折线。 */
    private static int[] smoothWalkPath(DimensionType dim, int[] raw, NavOpts opts) {
        if (raw == null || raw.length <= 9) return raw;
        int n = raw.length / 3;
        ArrayList<Integer> out = new ArrayList<>();
        out.add(raw[0]); out.add(raw[1]); out.add(raw[2]);
        int anchor = 0;
        while (anchor < n - 1) {
            int ay = raw[anchor * 3 + 1];
            int furthest = anchor + 1;
            for (int probe = n - 1; probe > anchor + 1; probe--) {
                if (raw[probe * 3 + 1] != ay) continue; // 保留上下台阶高度拐点
                if (walkSegmentClear(dim, raw[anchor * 3], ay, raw[anchor * 3 + 2],
                        raw[probe * 3], raw[probe * 3 + 2], opts)) {
                    furthest = probe;
                    break;
                }
            }
            out.add(raw[furthest * 3]);
            out.add(raw[furthest * 3 + 1]);
            out.add(raw[furthest * 3 + 2]);
            anchor = furthest;
        }
        int[] res = new int[out.size()];
        for (int i = 0; i < out.size(); i++) res[i] = out.get(i);
        return res;
    }

    private static boolean walkSegmentClear(DimensionType dim, int x0, int y, int z0, int x1, int z1, NavOpts opts) {
        int dx = x1 - x0, dz = z1 - z0;
        int steps = Math.max(Math.abs(dx), Math.abs(dz)) * 2;
        if (steps <= 1) return true;
        int lastBx = x0, lastBz = z0;
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            int bx = (int) Math.floor(x0 + 0.5 + dx * t);
            int bz = (int) Math.floor(z0 + 0.5 + dz * t);
            // 检查正交插值经过的角避免擦碰柱子
            if (bx != lastBx && bz != lastBz) {
                if (!canStandAt(dim, bx, y, lastBz, opts.clearanceHeight, opts.canOpenDoors)
                        || !canStandAt(dim, lastBx, y, bz, opts.clearanceHeight, opts.canOpenDoors)) {
                    return false;
                }
            }
            if (!canStandAt(dim, bx, y, bz, opts.clearanceHeight, opts.canOpenDoors)) return false;
            if (isFatalHazard(dim, bx, y, bz, opts.freezeImmune)) return false;
            int here = WorldManager.getBlockStateCached(dim, bx, y, bz);
            if (isWater(here)) return false;
            int below = WorldManager.getBlockStateCached(dim, bx, y - 1, bz);
            if ("magma_block".equals(blockName(below))) return false;
            lastBx = bx; lastBz = bz;
        }
        return true;
    }

    private static double heur(int x, int y, int z, int gx, int gy, int gz) {
        double dx = Math.abs(x - gx), dy = Math.abs(y - gy), dz = Math.abs(z - gz);
        double min = Math.min(dx, dz), max = Math.max(dx, dz);
        return (max - min) + 1.414 * min + dy * 1.15;
    }

    // ================= 智能游荡目标选点（解决 #10 山坡/非平地原地不动） =================

    /** 解析某列 (x,z) 在 refY 上下可站立的真实地面高度 Y；找不到返回 Integer.MIN_VALUE。 */
    public static int findWalkableSurfaceY(DimensionType dim, int x, int refY, int z,
                                           int clearanceHeight, boolean canOpenDoors, boolean freezeImmune) {
        int lo = Math.max(-63, refY - 6);
        int hi = Math.min(317, refY + 6);
        int bestY = Integer.MIN_VALUE;
        int bestDiff = Integer.MAX_VALUE;
        for (int y = lo; y <= hi; y++) {
            if (!canStandAt(dim, x, y, z, clearanceHeight, canOpenDoors)) continue;
            if (isFatalHazard(dim, x, y, z, freezeImmune)) continue;
            int diff = Math.abs(y - refY);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestY = y;
            }
        }
        return bestY;
    }

    /**
     * 对齐原版 {@code LandRandomPos} / {@code WaterAvoidingRandomStrollGoal} / 飞行与水生游荡：
     * 在给定中心附近多轮采样真实可达目标点 {@code {tx, ty, tz}}，找不到有效点时返回 null。
     */
    public static double[] pickWanderTarget(DimensionType dim, double x, double y, double z,
                                            Mode mode, int clearanceHeight, boolean canOpenDoors,
                                            boolean freezeImmune, ThreadLocalRandom rng) {
        int refY = (int) Math.floor(y);
        if (mode == Mode.FLY) {
            for (int attempt = 0; attempt < 8; attempt++) {
                double ang = rng.nextDouble() * Math.PI * 2.0;
                double dist = 4.0 + rng.nextInt(8);
                int tx = (int) Math.floor(x + Math.cos(ang) * dist);
                int tz = (int) Math.floor(z + Math.sin(ang) * dist);
                int ty = Math.max(-60, Math.min(315, refY + rng.nextInt(7) - 3));
                // 尽量保持在地面以上合适高度，不钻地也不冲平流层
                if (hasBodyClearance(dim, tx, ty, tz, NavOpts.fly(clearanceHeight))
                        && !isFatalHazard(dim, tx, ty, tz, true)) {
                    return new double[]{tx + 0.5, ty, tz + 0.5};
                }
            }
            return null;
        }
        if (mode == Mode.SWIM) {
            for (int attempt = 0; attempt < 10; attempt++) {
                double ang = rng.nextDouble() * Math.PI * 2.0;
                double dist = 3.0 + rng.nextInt(8);
                int tx = (int) Math.floor(x + Math.cos(ang) * dist);
                int tz = (int) Math.floor(z + Math.sin(ang) * dist);
                int ty = refY + rng.nextInt(5) - 2;
                if (isWater(WorldManager.getBlockStateCached(dim, tx, ty, tz))) {
                    return new double[]{tx + 0.5, ty, tz + 0.5};
                }
            }
            return null;
        }
        // 陆地游荡：优先干地、其次可站水域，先尝试 4..10 格，若处于狭窄空间再回退到 1..3 格
        double[] waterFallback = null;
        for (int attempt = 0; attempt < 12; attempt++) {
            double ang = rng.nextDouble() * Math.PI * 2.0;
            double dist = attempt < 9 ? (3.0 + rng.nextInt(8)) : (1.5 + rng.nextDouble() * 2.0);
            int tx = (int) Math.floor(x + Math.cos(ang) * dist);
            int tz = (int) Math.floor(z + Math.sin(ang) * dist);
            int ty = findWalkableSurfaceY(dim, tx, refY, tz, clearanceHeight, canOpenDoors, freezeImmune);
            if (ty == Integer.MIN_VALUE) continue;
            int here = WorldManager.getBlockStateCached(dim, tx, ty, tz);
            if (!isWater(here)) {
                return new double[]{tx + 0.5, ty, tz + 0.5};
            }
            if (waterFallback == null) waterFallback = new double[]{tx + 0.5, ty, tz + 0.5};
        }
        return waterFallback;
    }
}
