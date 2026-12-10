package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

/**
 * 【#186】A* 坐标打包：**负坐标必须带符号扩展**。
 *
 * <p>实机反馈的"生物一卡一卡 / 原地转圈 / 追不到人"里有一整个半边世界是这条引起的：
 * {@code navKey} 把 y 压成 12 位、z 压成 26 位，但 {@code navUnpackY/Z} 解包时
 * **没做符号扩展** ——
 * <pre>
 *   z = -6  →  k &amp; 0x3FFFFFF = 67108858   （不是 -6）
 *   y = -1  →  (k&gt;&gt;26) &amp; 0xFFF = 4095     （不是 -1）
 * </pre>
 * 于是 A* 从起点展开出来的邻居坐标全落在错误位置，找不到路，
 * 生物只能原地待机。**z&lt;0 的半个主世界、y&lt;0 的整层地下**都受影响。
 *
 * <p>判别方法：批量放 40 头牛在地面上跑 400 tick，统计"一步都没走"的数量。
 * 修复前实测 **16~21 / 40**；修复后 **0 / 40**。
 * 红测：{@code -Dcharun.navPackLegacy=true} 恢复旧解包 ⇒ 卡死数立刻回到 ~50%。
 */
public final class ProbeWanderStall {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 64, 0);
        FarmHarness.section("#186 A* 坐标打包：负 z / 负 y 的符号扩展");

        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                h.set(x, 63, z, "stone");
                for (int y = 64; y <= 66; y++) h.set(x, y, z, "air");
            }
        }

        int stalledNeg = 0, stalledPos = 0, total = 40;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < total; i++) {
            int sx = (i % 8) * 3 - 10;
            int sz = (i / 8) * 3 - 6;           // 前 3 排全部落在 z<0
            MobEntity cow = h.spawnMob("cow", sx, 64, sz);
            double px = cow.x, pz = cow.z, travelled = 0;
            for (int t = 0; t < 400; t++) {
                cow.tick();
                travelled += Math.hypot(cow.x - px, cow.z - pz);
                px = cow.x; pz = cow.z;
            }
            if (travelled < 0.5) {
                if (sz < 0) stalledNeg++; else stalledPos++;
                if (sb.length() < 200) sb.append(" (").append(sx).append(',').append(sz).append(')');
            }
        }
        h.note("400 tick 一步未走：z<0 段 " + stalledNeg + "，z≥0 段 " + stalledPos
            + (sb.length() > 0 ? "；明细" + sb : ""));
        h.expect("★ z<0 的生物也能寻路（卡死 0 头，实测 " + stalledNeg + "）", stalledNeg == 0);
        h.expect("★ z≥0 对照段没有回归（卡死 0 头，实测 " + stalledPos + "）", stalledPos == 0);

        // ── 负 y（地下）也要能走：挖一条 y=-20 的坑道，让僵尸往 -z 走 ──
        for (int x = -6; x <= 6; x++) {
            for (int z = -14; z <= 6; z++) {
                h.set(x, -21, z, "stone");
                h.set(x, -20, z, "air");
                h.set(x, -19, z, "air");
            }
        }
        MobEntity z2 = h.spawnMob("zombie", 0, -20, 0);
        double zx = z2.x, zz = z2.z, zTravel = 0;
        for (int t = 0; t < 200; t++) {
            z2.navFollowTarget(0.5, -20, -8.5, 0.2);
            double nx = z2.x + z2.vx, nz = z2.z + z2.vz;
            if (!"stone".equals(h.name((int) Math.floor(nx), -20, (int) Math.floor(z2.z)))) z2.x = nx;
            if (!"stone".equals(h.name((int) Math.floor(z2.x), -20, (int) Math.floor(nz)))) z2.z = nz;
            zTravel += Math.hypot(z2.x - zx, z2.z - zz);
            zx = z2.x; zz = z2.z;
        }
        h.note("y=-20 坑道内僵尸：位移 " + fmt(zTravel) + " 格，终点 z=" + fmt(z2.z));
        h.expect("★ 负 y 的地下也能寻路（位移 > 3 格，实测 " + fmt(zTravel) + "）", zTravel > 3.0);

        FarmHarness.teardownAll();
        h.report("#186 A* 坐标打包");
    }

    private static String fmt(double v) {
        return String.format("%.2f", v);
    }
}
