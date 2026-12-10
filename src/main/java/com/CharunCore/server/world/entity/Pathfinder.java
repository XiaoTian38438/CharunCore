package com.CharunCore.server.world.entity;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 轻量 A* 寻路：在生物与目标之间的有限网格内寻找绕障路径。
 * 仅作「下一步方向」建议；失败(null)时调用方回退为直线 homing。
 */
public final class Pathfinder {

    private Pathfinder() {}

    // 可通行：空气或非实心方块（水/树叶等视为可穿过）
    private static boolean passable(int state) {
        return state == 0 || !BlockStateHelper.isSolidOpaque(state);
    }

    /** 返回从 (sx,sy,sz) 走向 (tx,ty,tz) 的下一步方块增量 [dx,dy,dz]，无解返回 null。 */
    public static int[] step(DimensionType dim, double sx, double sy, double sz,
                             double tx, double ty, double tz) {
        int bx = (int) Math.floor(sx), by = (int) Math.floor(sy), bz = (int) Math.floor(sz);
        int ex = (int) Math.floor(tx), ey = (int) Math.floor(ty), ez = (int) Math.floor(tz);
        if (Math.abs(ex - bx) > 14 || Math.abs(ey - by) > 8 || Math.abs(ez - bz) > 14) return null;

        // 直线已可达则无需绕路。
        // ★ 但**垂直距离 > 1 时不能走直线捷径**：`lineClear` 只检查"脚格+头格可通行"，
        //   不检查"脚下有支撑"，否则村民会沿空气柱"悬空上升"（原版 `maxUpStep=1`）。
        if (Math.abs(ey - by) <= 1 && lineClear(dim, bx, by, bz, ex, ey, ez)) {
            return new int[] { Integer.compare(ex, bx), Integer.compare(ey, by), Integer.compare(ez, bz) };
        }

        int maxNodes = 1500;
        Map<Long, Node> nodes = new HashMap<>();
        List<Node> open = new ArrayList<>();
        Node start = new Node(bx, by, bz, 0, heur(bx, by, bz, ex, ey, ez), 0L);
        nodes.put(start.key, start);
        open.add(start);

        int searched = 0;
        while (!open.isEmpty() && searched < maxNodes) {
            searched++;
            open.sort(Comparator.comparingDouble(n -> n.f));
            Node cur = open.remove(0);
            if (cur.x == ex && cur.y == ey && cur.z == ez) {
                return firstStep(cur, bx, by, bz, ex, ey, ez, nodes);
            }
            for (int[] d : DIRS) {
                int nx = cur.x + d[0], ny = cur.y + d[1], nz = cur.z + d[2];
                int here = WorldManager.getBlockState(dim, nx, ny, nz);
                int head = WorldManager.getBlockState(dim, nx, ny + 1, nz);
                if (!passable(here) || !passable(head)) continue;

                // ★★★【村民寻路 · 2026-10-21】对齐原版 `WalkNodeEvaluator`：
                //   ① **向上**：`maxUpStep = 1`，且**脚下必须有实心支撑**才能起跳
                //      （旧实现直接放行 `{0,1,0}` 且不查支撑 ⇒ 村民会沿墙"悬空爬升"）；
                if (d[1] == 1) {
                    int ground = WorldManager.getBlockState(dim, cur.x, cur.y - 1, cur.z);
                    if (passable(ground)) continue;      // 无支撑，不能起跳
                }
                //   ② **向下**：落点下方必须实心（原版 `maxFallDistance=3`，这里更保守：
                //      只允许"逐格有支撑的下落"，不会从悬崖直坠）；
                if (d[1] == -1) {
                    if (passable(WorldManager.getBlockState(dim, nx, ny - 1, nz))) continue;
                }
                //   ③ **对角**：原版要求两侧至少一侧可通行，否则是"穿角"（会卡在墙里）；
                if (d[0] != 0 && d[2] != 0) {
                    boolean sideX = passable(WorldManager.getBlockState(dim, nx, cur.y, cur.z))
                        && passable(WorldManager.getBlockState(dim, nx, cur.y + 1, cur.z));
                    boolean sideZ = passable(WorldManager.getBlockState(dim, cur.x, cur.y, nz))
                        && passable(WorldManager.getBlockState(dim, cur.x, cur.y + 1, nz));
                    if (!sideX && !sideZ) continue;
                }
                long nk = key(nx, ny, nz);
                double ng = cur.g + (d[0] != 0 && d[2] != 0 && d[1] == 0 ? 1.414 : 1.0);
                Node exist = nodes.get(nk);
                if (exist == null) {
                    Node nn = new Node(nx, ny, nz, ng, ng + heur(nx, ny, nz, ex, ey, ez), cur.key);
                    nodes.put(nk, nn);
                    open.add(nn);
                } else if (ng < exist.g) {
                    exist.g = ng;
                    exist.f = ng + heur(nx, ny, nz, ex, ey, ez);
                    exist.parent = cur.key;
                }
            }
        }
        return null;
    }

    private static int[] firstStep(Node end, int bx, int by, int bz, int ex, int ey, int ez,
                                   Map<Long, Node> nodes) {
        Node n = end;
        while (n.parent != 0L) {
            Node p = nodes.get(n.parent);
            if (p == null) break;
            if (p.x == bx && p.y == by && p.z == bz) {
                return new int[] { Integer.compare(n.x, p.x), Integer.compare(n.y, p.y), Integer.compare(n.z, p.z) };
            }
            n = p;
        }
        return new int[] { Integer.compare(ex, bx), Integer.compare(ey, by), Integer.compare(ez, bz) };
    }

    /**
     * 从 (x0,y0,z0) 到 (x1,y1,z1) 的直线是否全程可通行（脚格 + 头格）。
     *
     * <p><b>曾是一个会让服务器线程永久挂死的死循环</b>：旧实现用 2D Bresenham 走 X/Z、
     * 每轮 `cy += sy` 走 Y，终止条件却是"三轴同时到达终点"。当**垂直距离大于水平距离**
     * （`|dy| > max(|dx|,|dz|)`）时，X/Z 先到终点并继续越走越远，`cx/cz` 永不回退，
     * 而 `cy` 早已停在 `y1` —— 循环条件永远不成立，主线程卡死在这一格。
     *
     * <p>触发场景极常见：僵尸/骷髅在坑里、目标在高 2 格以上的台子上，
     * 即"水平距离 1、垂直距离 2"。实测 {@code MobEntity.tick → Pathfinder.step} 直接卡住。
     *
     * <p>现改为**按最大轴长采样**：步数固定为 `max(|dx|,|dy|,|dz|)`，逐点插值检查，
     * 天然有界（最多 steps+1 次），不可能死循环。
     */
    private static boolean lineClear(DimensionType dim, int x0, int y0, int z0, int x1, int y1, int z1) {
        int dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        int steps = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
        for (int i = 0; i <= steps; i++) {
            double t = steps == 0 ? 0.0 : (double) i / steps;
            int cx = x0 + (int) Math.round(dx * t);
            int cy = y0 + (int) Math.round(dy * t);
            int cz = z0 + (int) Math.round(dz * t);
            if (!passable(WorldManager.getBlockState(dim, cx, cy, cz))
                    || !passable(WorldManager.getBlockState(dim, cx, cy + 1, cz))) return false;
        }
        return true;
    }

    private static double heur(int x, int y, int z, int ex, int ey, int ez) {
        double dx = Math.abs(x - ex), dy = Math.abs(y - ey), dz = Math.abs(z - ez);
        double min = Math.min(dx, dz), max = Math.max(dx, dz);
        return (max - min) + 1.414 * min + dy;
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x1FFFFL) << 42) | ((long) (y & 0x1FFFFL) << 21) | ((long) (z & 0x1FFFFL));
    }

    private static final int[][] DIRS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1},
        {1, 0, 1}, {1, 0, -1}, {-1, 0, 1}, {-1, 0, -1},
        {0, 1, 0}, {0, -1, 0}
    };

    private static final class Node {
        final int x, y, z;
        double g, f;
        long parent;
        final long key;
        Node(int x, int y, int z, double g, double f, long parent) {
            this.x = x; this.y = y; this.z = z; this.g = g; this.f = f; this.parent = parent;
            this.key = key(x, y, z);
        }
    }
}
