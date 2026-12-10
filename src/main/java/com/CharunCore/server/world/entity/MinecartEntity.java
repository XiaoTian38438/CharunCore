package com.CharunCore.server.world.entity;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.ExplosionEngine;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.network.NetworkHandler;

/**
 * 矿车实体（含 chest / furnace / tnt / hopper 变体）。
 *
 * 物理模型（对齐原版 OldMinecartBehavior）：
 *  - 静止/行驶时的 y = 所在轨道方块 Y + 0.0625（原版 0.0625 偏移）。
 *  - 沿轨道端口移动：直轨保持方向；弯道在方块中心翻转入射方向；坡道按 ascending_* 抬升 1 格。
 *  - 动力轨 / 激活轨通电 → 加速；动力轨未通电 → 刹车停住。
 *  - 动力矿车有燃料时自动前进；TNT 矿车踩在通电激活轨 → 引爆。
 *  - 骑乘：玩家右键上车（set_passengers 0x69），每 tick 跟随矿车位置；sneak 下车。
 */
public class MinecartEntity extends Entity {
    public String variant;            // minecart / chest_minecart / furnace_minecart / tnt_minecart / hopper_minecart
    public int passengerEid = -1;     // 当前骑乘者 entity id（-1 = 空）
    public int dirX = 0, dirZ = 1;    // 当前行进方向（单位向量）
    public double speed = 0.0;        // 当前速度（沿 dir；可负=反向）
    public int throttle = 0;          // 骑乘油门：+1 正向 / -1 反向 / 0 滑行
    public double lastInputYaw = 0.0; // 最近一次 vehicle_move 上报的玩家朝向
    public double fuel = 0.0;         // furnace_minecart 燃料剩余 tick
    public int[] invIds;              // chest/hopper 存储（暂未接 hopper 自动传输）
    public int[] invCounts;
    public boolean dead = false;
    /** Bug24: 推力冷却(刻) —— 玩家持续贴着矿车时每 5 刻才施加一次推力, 防推力与回中力逐刻对抗抖动。 */
    public int pushCooldown = 0;
    /** 【红测】复现 #24 修复前"先回中心再出发"的沿轨移动（会在中心附近来回抖）。 */
    public static boolean LEGACY_MINECART_MOVE =
        Boolean.getBoolean("charun.legacyMinecartMove");

    public MinecartEntity(int id, String variant, double x, double y, double z) {
        super(id, 0, x, y, z);
        this.variant = variant;
        this.typeName = variant;
        this.width = 0.98;
        this.height = 0.7;
        this.noPhysics = true;        // 自行处理轨道/重力物理
        if ("chest_minecart".equals(variant)) {
            invIds = new int[27];
            invCounts = new int[27];
        } else if ("hopper_minecart".equals(variant)) {
            invIds = new int[5];      // 原版漏斗矿车只有 5 格
            invCounts = new int[5];
        }
    }

    private static boolean isRail(String n) {
        return "rail".equals(n) || "powered_rail".equals(n)
            || "activator_rail".equals(n) || "detector_rail".equals(n);
    }

    /** 轨的两个端口方向（单位向量）。弯道在中心翻转入射方向。 */
    private static int[][] portsOf(String shape) {
        switch (shape) {
            case "north_south":            return new int[][]{{0, -1}, {0, 1}};
            case "east_west":              return new int[][]{{1, 0}, {-1, 0}};
            case "ascending_north":        return new int[][]{{0, -1}, {0, 1}};
            case "ascending_south":        return new int[][]{{0, -1}, {0, 1}};
            case "ascending_east":         return new int[][]{{1, 0}, {-1, 0}};
            case "ascending_west":         return new int[][]{{1, 0}, {-1, 0}};
            case "south_east":             return new int[][]{{0, 1}, {1, 0}};
            case "south_west":             return new int[][]{{0, 1}, {-1, 0}};
            case "north_west":             return new int[][]{{0, -1}, {-1, 0}};
            case "north_east":             return new int[][]{{0, -1}, {1, 0}};
            default:                       return new int[][]{{0, -1}, {0, 1}};
        }
    }

    /** 上坡方向（仅 ascending_*）。 */
    private static int[] upDirOf(String shape) {
        switch (shape) {
            case "ascending_north": return new int[]{0, -1};
            case "ascending_south": return new int[]{0, 1};
            case "ascending_east":  return new int[]{1, 0};
            case "ascending_west":  return new int[]{-1, 0};
            default:                return null;
        }
    }

    /**
     * 漏斗矿车吸取掉落物: 水平 1.5 格、竖直 -0.5..+2 格范围内的物品实体被吸入 27 格库存。
     * 原版漏斗矿车每刻可吸一次(比漏斗快得多), 是大型农场"轨道抽物品"的基础。
     */
    /** 漏斗矿车卸货冷却(刻): 原版与漏斗同为 8 刻节拍。 */
    private int unloadCooldown = 0;

    /**
     * 把车内物品推进"正下方的容器"(原版 MinecartHopper 的 push 方向)。
     * 这就是刷怪塔/农田末端"矿车收集 → 卸进箱子"的那一步。
     */
    private void pushDownToContainer() {
        if (unloadCooldown > 0) { unloadCooldown--; return; }
        if (invIds == null || invCounts == null) return;
        for (int i = 0; i < invIds.length; i++) {
            if (invIds[i] <= 0 || invCounts[i] <= 0) continue;
            com.CharunCore.server.world.ContainerStore.Pos below =
                new com.CharunCore.server.world.ContainerStore.Pos(dim,
                    (int) Math.floor(x), (int) Math.floor(y) - 1, (int) Math.floor(z));
            if (com.CharunCore.server.world.ContainerStore.insertOneAt(below, invIds[i], null, -1)) {
                invCounts[i]--;
                if (invCounts[i] <= 0) invIds[i] = 0;
            }
            unloadCooldown = 8;
            return;
        }
        unloadCooldown = 8;
    }

    private void collectNearbyItems() {
        if (invIds == null || invCounts == null) return;
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof ItemEntity item)) continue;
            if (item.dim != dim || item.pickupDelay > 0) continue;
            double dx = item.x - x, dz = item.z - z, dy = item.y - y;
            if (Math.abs(dx) > 1.5 || Math.abs(dz) > 1.5 || dy < -0.5 || dy > 2.0) continue;
            int max = com.CharunCore.server.utils.BlockManager
                .getStackSize(com.CharunCore.server.utils.BlockManager
                    .itemIdToName(item.itemId));
            int slot = -1;
            for (int i = 0; i < invIds.length; i++) {
                if (invIds[i] == item.itemId && invCounts[i] < max) { slot = i; break; }
            }
            if (slot < 0) {
                for (int i = 0; i < invIds.length; i++) {
                    if (invIds[i] <= 0) { slot = i; break; }
                }
            }
            if (slot < 0) return;                      // 车已满
            if (invIds[slot] <= 0) { invIds[slot] = item.itemId; invCounts[slot] = 0; }
            int add = Math.min(item.count, max - invCounts[slot]);
            if (add <= 0) continue;
            invCounts[slot] += add;
            item.count -= add;
            if (item.count <= 0) EntityManager.removeEntity(item.id);
            return;                                    // 每刻只吸一次(与原版节流一致)
        }
    }

    @Override
    public void tick() {
        if (dead) return;
        if (fireTicks > 0) fireTicks--;
        if (pushCooldown > 0) pushCooldown--;

        // 漏斗矿车: 吸货 + 卸货(轨道物流/农场收集线的核心)。
        // 原版 MinecartHopper: 吸取上方/周围的掉落物, 并在"下方是容器"时按 8 刻节拍把货推下去
        // —— 缺了卸货, 矿车吸满 5 格后整条收集线就堵死(农场产出全堆在车里)。
        if ("hopper_minecart".equals(variant)) {
            collectNearbyItems();
            pushDownToContainer();
        }

        // TNT 矿车：踩在通电激活轨 -> 引爆
        if ("tnt_minecart".equals(variant)) {
            int cy = (int) Math.floor(y);
            int st = WorldManager.getBlockState(dim, (int) Math.floor(x), cy, (int) Math.floor(z));
            if ("activator_rail".equals(BlockStateHelper.getName(st))
                    && "true".equals(BlockStateHelper.getProp(st, "powered"))) {
                explode();
                return;
            }
        }

        // Bug24 三轮: 矿车改为纯服务端权威(1.21.2+ NewMinecartBehavior 语义),
        // 删除 clientDriven 混合双权威 —— 曾骑乘时在"客户端位置流"与"服务端格子物理"
        // 之间反复切换, 两套物理互搏导致坐车抖动/开不动/推车没反应。
        int rx = (int) Math.floor(x), rz = (int) Math.floor(z), ry = (int) Math.floor(y);
        int state = WorldManager.getBlockState(dim, rx, ry, rz);
        String rname = BlockStateHelper.getName(state);
        if (!isRail(rname)) {
            tickOffRail(rx, ry, rz);
            return;
        }
        tickOnRail(rx, ry, rz, state, rname);
    }

    private void tickOffRail(int rx, int ry, int rz) {
        applyPushOffRail();
        vy -= 0.08;
        if (vy < -3.0) vy = -3.0;
        y += vy;
        int fy = (int) Math.floor(y);
        int fst = WorldManager.getBlockState(dim, rx, fy, rz);
        String fn = BlockStateHelper.getName(fst);
        if (isRail(fn)) {
            y = fy + 0.0625; vy = 0;
        } else if (isSolid(rx, fy, rz)) {
            y = fy + 1.0; vy = 0; speed = 0;
        } else if (y < dim.minY - 16) {
            remove();
            return;
        }
        speed *= 0.9;
        if (Math.abs(speed) < 0.003) speed = 0;
        updateRider();
    }

    private void tickOnRail(int rx, int ry, int rz, int state, String rname) {
        String shape = BlockStateHelper.getProp(state, "shape");
        boolean railPowered = "true".equals(BlockStateHelper.getProp(state, "powered"));
        boolean isPowered = "powered_rail".equals(rname);
        boolean isActivator = "activator_rail".equals(rname);
        int[][] ports = portsOf(shape);

        // 实体/玩家碰撞推车(原版: 生物/玩家可推车)。在轨则沿轨轴施加, 排除乘客。
        applyPushFromCollisions(ports);

        // 静止且无动力/无输入 -> 仅设定默认方向，不移动
        if (speed == 0 && throttle == 0 && fuel <= 0 && !(isPowered && railPowered) && !(isActivator && railPowered)) {
            dirX = ports[0][0]; dirZ = ports[0][1];
        }

        // 骑乘控制（玩家朝向投影到轨轴 -> 油门）。#24 修复: 曾 throttle==0 时强制巡航 0.3,
        // 玩家不按键矿车也自己走/反直觉; 改为无输入则摩擦滑行, 有输入才按玩家朝向选轨口。
        if (passengerEid >= 0) {
            if (throttle != 0) {
                // 按玩家朝向选离朝向最近的轨口(原版 Minecart 转弯由玩家朝向引导)
                double fdx = -Math.sin(Math.toRadians(lastInputYaw));
                double fdz = Math.cos(Math.toRadians(lastInputYaw));
                int[][] ports3 = portsOf(shape);
                int best0 = ports3[0][0], best1 = ports3[0][1];
                double bestDot = -2.0;
                for (int[] p : ports3) {
                    double dot = p[0] * fdx + p[1] * fdz;
                    if (dot > bestDot) { bestDot = dot; best0 = p[0]; best1 = p[1]; }
                }
                if (throttle > 0) { dirX = best0; dirZ = best1; }
                else { dirX = -best0; dirZ = -best1; } // S 倒退 = 与朝向相反
                double maxS = 0.3;
                speed = (throttle > 0 ? 1 : -1) * Math.min(Math.abs(speed) + 0.05, maxS);
            } else {
                // 无转向输入: 摩擦滑行(原版松手后减速), 不强制恒速
                speed *= 0.97;
                if (Math.abs(speed) < 0.004) speed = 0;
            }
        }

        // 动力矿车：有燃料自动前进
        if ("furnace_minecart".equals(variant) && fuel > 0) {
            if (speed == 0) { dirX = ports[0][0]; dirZ = ports[0][1]; }
            double sgn = speed >= 0 ? 1 : -1;
            if (speed == 0) sgn = 1;
            speed = sgn * Math.min(Math.abs(speed) + 0.02, 0.3);
            fuel--;
        }

        // 动力轨 / 激活轨通电加速
        if ((isPowered || isActivator) && railPowered) {
            double sgn = speed >= 0 ? 1 : -1;
            if (speed == 0) { dirX = ports[0][0]; dirZ = ports[0][1]; sgn = 1; }
            speed = sgn * Math.min(Math.abs(speed) + 0.06, 0.5);
        }
        // 动力轨未通电且速度很低且无骑乘 -> 刹车停住
        if (isPowered && !railPowered && Math.abs(speed) < 0.12 && throttle == 0 && passengerEid < 0) {
            speed = 0;
        }
        // 普通轨 / 无输入摩擦
        if (!isPowered && !isActivator && passengerEid < 0 && fuel <= 0) {
            speed *= 0.97;
            if (Math.abs(speed) < 0.004) speed = 0;
        }
        if (speed > 0.6) speed = 0.6;
        if (speed < -0.6) speed = -0.6;

        if (LEGACY_MINECART_MOVE) {
            // 【红测】复现 #24 修复前的"先回中心再出发"逻辑
            double lcx = rx + 0.5, lcz = rz + 0.5;
            double offX = x - lcx, offZ = z - lcz;
            double off = Math.abs(offX) + Math.abs(offZ);
            double lstep = Math.abs(speed);
            if (off > 0.02 && lstep > 0) {
                if (Math.abs(offX) >= Math.abs(offZ) && dirX != 0) {
                    x += Math.signum(-offX) * Math.min(lstep, Math.abs(offX));
                } else if (dirZ != 0) {
                    z += Math.signum(-offZ) * Math.min(lstep, Math.abs(offZ));
                }
                y = ry + 0.0625;
            } else {
                x = lcx; z = lcz; y = ry + 0.0625;
                int entryX = -dirX, entryZ = -dirZ;
                boolean entryOk = false;
                for (int[] p : ports) {
                    if (p[0] == entryX && p[1] == entryZ) { entryOk = true; break; }
                }
                if (entryOk) {
                    for (int[] p : ports) {
                        if (!(p[0] == entryX && p[1] == entryZ)) { dirX = p[0]; dirZ = p[1]; break; }
                    }
                } else {
                    dirX = ports[0][0]; dirZ = ports[0][1];
                }
                int nry2 = ry;
                int[] up2 = upDirOf(shape);
                if (up2 != null && up2[0] == dirX && up2[1] == dirZ) nry2 = ry + 1;
                int nrx = rx + dirX, nrz = rz + dirZ;
                int nst = WorldManager.getBlockState(dim, nrx, nry2, nrz);
                String nname = BlockStateHelper.getName(nst);
                if (isRail(nname)) {
                    double tx = nrx + 0.5, tz = nrz + 0.5, ty = nry2 + 0.0625;
                    double ddx = tx - x, ddz = tz - z;
                    double dist = Math.hypot(ddx, ddz);
                    if (dist > 1e-6) {
                        if (lstep >= dist) { x = tx; z = tz; y = ty; }
                        else {
                            x += ddx / dist * lstep;
                            z += ddz / dist * lstep;
                            y += (ty - y) * (lstep / dist);
                        }
                    }
                } else {
                    speed = 0;
                }
            }
            this.yaw = (float) Math.toDegrees(Math.atan2(-dirX, dirZ));
            updateRider();
            return;
        }

        // ── 移动（#24 修复）──
        // ★★★ 旧实现是"先把车吸回当前格中心、再从中心朝下一格出发"，于是每 tick：
        //   ① 在中心 ⇒ `x = cx` 并前进 step；② 下一 tick `off = step > 0.02` ⇒ **又朝中心走回来**
        //   ⇒ 在中心附近来回抖、永远出不了这一格（用户报的"试图移动时高频抖动 / 开不动"）。
        // 正确做法：**始终朝「当前格中心 + dir」前进**，只在接近中心时才允许转向（不提前切角）。
        double cx = rx + 0.5, cz = rz + 0.5;
        double step = Math.abs(speed);
        // ★ "中心是否已过去"：把 (中心 - 位置) 投影到行进方向。
        //   不能用 `off <= 0.05` —— 速度 0.3 时一步 0.3 格，会**跨过**中心（1.35 → 1.61），
        //   永远满足不了 0.05 ⇒ 弯道永远不转（第一版就踩了这个坑）。
        double ahead = (cx - x) * dirX + (cz - z) * dirZ;

        int[] up = upDirOf(shape);
        int nry = (up != null && up[0] == dirX && up[1] == dirZ) ? ry + 1 : ry;

        if (ahead <= 1e-6 && step > 0) {
            // 到达/越过中心：决定出口方向（弯道翻转入射方向）。
            // ★ 这里**不吸附**到中心：车可能已越过中心，吸附会把它往回拉（又变成抖动）。
            //   转向逻辑对合法轨道是幂等的（重复执行结果不变），所以每 tick 重跑安全。
            int entryX = -dirX, entryZ = -dirZ;
            boolean entryOk = false;
            for (int[] p : ports) {
                if (p[0] == entryX && p[1] == entryZ) { entryOk = true; break; }
            }
            if (entryOk) {
                for (int[] p : ports) {
                    if (!(p[0] == entryX && p[1] == entryZ)) { dirX = p[0]; dirZ = p[1]; break; }
                }
            } else {
                dirX = ports[0][0]; dirZ = ports[0][1];
            }
            up = upDirOf(shape);
            nry = (up != null && up[0] == dirX && up[1] == dirZ) ? ry + 1 : ry;
            // 前方必须是"能进得去"的轨道，否则停住（原版撞到轨尽头也会停）
            int nrx = rx + dirX, nrz = rz + dirZ;
            int nst = WorldManager.getBlockState(dim, nrx, nry, nrz);
            String nname = BlockStateHelper.getName(nst);
            boolean canEnter = false;
            if (isRail(nname)) {
                int[][] nports = portsOf(BlockStateHelper.getProp(nst, "shape"));
                for (int[] p : nports) {
                    if (p[0] == -dirX && p[1] == -dirZ) { canEnter = true; break; }
                }
            }
            if (!canEnter) speed = 0;
        }

        if (Math.abs(speed) > 0) {
            double tx = cx + dirX, tz = cz + dirZ, ty = nry + 0.0625;
            double ddx = tx - x, ddz = tz - z;
            double dist = Math.hypot(ddx, ddz);
            if (dist > 1e-6) {
                double move = Math.min(step, dist);
                x += ddx / dist * move;
                z += ddz / dist * move;
                // 坡道按行进比例渐变抬升（曾每格瞬移 1 格 → 视觉抖动）
                y += (ty - y) * (move / dist);
            }
        }

        // 朝向：使模型对准行进方向（与项目 (-sin,cos) 习惯一致）
        this.yaw = (float) Math.toDegrees(Math.atan2(-dirX, dirZ));
        updateRider();
    }

    private void updateRider() {
        if (passengerEid < 0) return;
        for (NetworkHandler h : NetworkHandler.players.values()) {
            if (h.eid == passengerEid) {
                h.x = this.x;
                h.z = this.z;
                h.y = this.y + 0.7;
                h.onGround = true;
                break;
            }
        }
    }

    private boolean isSolid(int x, int y, int z) {
        int st = WorldManager.getBlockState(dim, x, y, z);
        if (st == 0) return false;
        String n = BlockStateHelper.getName(st);
        return !("water".equals(n) || "lava".equals(n) || "air".equals(n)
            || "rail".equals(n) || "powered_rail".equals(n)
            || "activator_rail".equals(n) || "detector_rail".equals(n));
    }

    // ── 碰撞推车(原版: 生物/玩家可推矿车) ──────────────────────────────────
    // 在轨: 沿最近且顺向的轨轴施加速度; 落地: 直接给 vx/vz。均排除乘客。

    private void applyPushFromCollisions(int[][] ports) {
        for (Entity e : EntityManager.getEntities().values()) {
            if (e == this || e.dim != dim || e instanceof MinecartEntity) continue;
            if (e instanceof ItemEntity) continue; // 原版: 掉落物不推矿车(矿车反而推掉落物)
            tryPushOnRail(e.x, e.y, e.z, e.width, e.height, ports, Double.NaN);
        }
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.eid == passengerEid || p.currentDim != dim) continue;
            tryPushOnRail(p.x, p.y, p.z, 0.6, 1.8, ports, p.yaw);
        }
    }

    private void tryPushOnRail(double ex, double ey, double ez, double ew, double eh, int[][] ports, double pusherYaw) {
        double dx = x - ex, dz = z - ez;
        if (Math.abs(y - ey) > (height / 2 + eh / 2) + 0.5) return;
        double dist = Math.hypot(dx, dz);
        double minDist = (width / 2 + ew / 2) + 0.05;
        // Bug24 修复: 只在真正碰撞重叠(dist < minDist)时推车。曾放宽到 minDist+0.25,
        // 玩家/生物只是站在矿车旁边(未接触)也每刻被判定为"推" -> 空车原地高频抖动。
        if (dist >= minDist || dist < 1e-4) return;
        // Bug24: 推车方向 = 推动者视线方向在轨轴上的投影(原版玩家推车语义)。
        // 曾用"推离推动者"的径向方向 -> 侧向贴脸时径向垂直轨轴不推(无法开动),
        // 正对时又与回中力逐刻对抗(高频抖动)。
        double pdx, pdz;
        if (!Double.isNaN(pusherYaw)) {
            pdx = -Math.sin(Math.toRadians(pusherYaw));
            pdz = Math.cos(Math.toRadians(pusherYaw));
        } else {
            pdx = dx / dist;
            pdz = dz / dist;
        }
        if (pushCooldown > 0) return;
        double best = -2; int bdx = dirX, bdz = dirZ;
        for (int[] p : ports) {
            double dot = pdx * p[0] + pdz * p[1];
            if (dot > best) { best = dot; bdx = p[0]; bdz = p[1]; }
        }
        if (best <= 0.3) return; // 视线与轨轴几乎垂直, 不推
        pushCooldown = 5;
        dirX = bdx; dirZ = bdz;
        speed = Math.min(0.35, Math.max(Math.abs(speed), 0.16));
    }

    private void applyPushOffRail() {
        for (Entity e : EntityManager.getEntities().values()) {
            if (e == this || e.dim != dim || e instanceof MinecartEntity) continue;
            if (e instanceof ItemEntity) continue;
            tryPushOffRail(e.x, e.y, e.z, e.width, e.height);
        }
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.eid == passengerEid || p.currentDim != dim) continue;
            tryPushOffRail(p.x, p.y, p.z, 0.6, 1.8);
        }
    }

    private void tryPushOffRail(double ex, double ey, double ez, double ew, double eh) {
        double dx = x - ex, dz = z - ez;
        if (Math.abs(y - ey) > (height / 2 + eh / 2) + 0.5) return;
        double dist = Math.hypot(dx, dz);
        double minDist = (width / 2 + ew / 2) + 0.05;
        if (dist >= minDist || dist < 1e-4) return; // Bug24: 同上, 仅真实重叠才推
        double pdx = dx / dist, pdz = dz / dist;
        vx += pdx * 0.06; vz += pdz * 0.06;
        double sp = Math.hypot(vx, vz);
        if (sp > 0.6) { vx = vx / sp * 0.6; vz = vz / sp * 0.6; }
    }

    /** 破坏矿车：掉落对应物品（TNT 矿车则先引爆）。 */
    public void breakCart() {
        if (dead) return;
        if ("tnt_minecart".equals(variant)) { explode(); return; }
        dropItem();
        remove();
    }

    /** 掉落矿车物品。 */
    public void dropItem() {
        int itemId = BlockManager.getItemIdByName(variant);
        if (itemId > 0) {
            ItemEntity drop = new ItemEntity(EntityManager.allocateId(), x, y + 0.3, z, itemId, 1);
            drop.dim = dim;
            EntityManager.addEntity(drop);
        }
        // 车厢内的储存必须一起掉出(箱子/漏斗矿车被打破时), 否则漏斗矿车吸进来的物品直接消失
        if (invIds != null && invCounts != null) {
            for (int i = 0; i < invIds.length; i++) {
                if (invIds[i] <= 0 || invCounts[i] <= 0) continue;
                ItemEntity stow = new ItemEntity(EntityManager.allocateId(),
                    x, y + 0.3, z, invIds[i], invCounts[i]);
                stow.dim = dim;
                EntityManager.addEntity(stow);
                invIds[i] = 0;
                invCounts[i] = 0;
            }
        }
    }

    /** TNT 矿车引爆。 */
    public void explode() {
        if (dead) return;
        dead = true;
        ExplosionEngine.explode(dim, x, y + 0.5, z, 4.0f, false);
        dropItem();
        remove();
    }
}
