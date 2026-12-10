package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

/**
 * 刷怪塔测试: 黑暗房间里自然刷怪 → 处死 → 掉落物。
 *
 * <p>布局按真实刷怪塔: 玩家在塔外 24~64 格(原版刷怪距离窗口), 塔身是被屋顶封死的黑暗空间。
 * 同时验证: 亮度 > 7 不刷(白天露天屋顶不刷)、刷怪上限、以及"从被照亮的地表继续往下
 * 找黑暗处"。
 */
public final class TestMobFarm {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(20);
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // ── 刷怪塔: 中心距玩家 40 格(房间横跨 24~56 格, 整片都落在原版刷怪窗口内) ──
        int rx = ox + 40, rz = oz, r = 16;
        h.forceLoadRegion((rx - r - 1) >> 4, (rx + r + 1) >> 4, (rz - r - 1) >> 4, (rz + r + 1) >> 4);
        h.rawFill(rx - r, oy - 1, rz - r, rx + r, oy - 1, rz + r, "stone");   // 地板
        h.rawFill(rx - r, oy, rz - r, rx + r, oy + 2, rz + r, "air");         // 净空 3 格
        h.rawFill(rx - r, oy + 3, rz - r, rx + r, oy + 3, rz + r, "stone");   // 屋顶
        for (int x = rx - r; x <= rx + r; x++) {
            for (int y = oy; y <= oy + 3; y++) {
                h.rawSet(x, y, rz - r, "stone");
                h.rawSet(x, y, rz + r, "stone");
            }
        }
        for (int z = rz - r; z <= rz + r; z++) {
            for (int y = oy; y <= oy + 3; y++) {
                h.rawSet(rx - r, y, z, "stone");
                h.rawSet(rx + r, y, z, "stone");
            }
        }
        h.ensureLight((rx - r) >> 4, (rx + r) >> 4, (rz - r) >> 4, (rz + r) >> 4);

        // ── 白天: 露天屋顶被照亮(不刷), 塔内全黑(刷) ──
        Main.dayTime = 6000;
        h.naturalSpawning(true);

        FarmHarness.section("刷怪塔: 光照");
        int roofLight = com.CharunCore.server.world.light.LightEngine.skyLight(h.dim, rx, oy + 4, rz);
        int roomLight = com.CharunCore.server.world.light.LightEngine.skyLight(h.dim, rx, oy + 1, rz);
        h.note("屋顶上方天光=" + roofLight + ", 塔内天光=" + roomLight);
        h.expect("塔内全黑(天光 0)", roomLight == 0);
        h.expect("屋顶被照亮(天光 15)", roofLight == 15);

        FarmHarness.section("刷怪塔: 刷怪");
        h.tick(2400);
        int spawned = h.mobs().size();
        int onRoof = 0;
        for (MobEntity m : h.mobs()) if (m.y > oy + 3.5) onRoof++;
        h.note("2400 刻后塔内敌对生物 " + spawned + " 只, 屋顶上 " + onRoof + " 只");
        h.expect("黑暗塔内刷出敌对生物 (实测 " + spawned + " 只)", spawned >= 3);
        h.expect("没有刷到被照亮的屋顶上 (实测 " + onRoof + " 只)", onRoof == 0);

        FarmHarness.section("刷怪塔: 刷怪上限");
        h.tick(2400);
        int after = h.mobs().size();
        h.note("再跑 2400 刻后总数 " + after + " 只(上限 50)");
        h.expect("受刷怪上限约束, 不会无限堆积 (实测 " + after + ")", after <= 55);

        FarmHarness.section("刷怪塔: 处死掉落");
        for (MobEntity m : h.mobs()) h.kill(m);
        h.tick(200);
        h.note("处死后掉落物: " + h.itemHistogram());
        h.expect("处死后产生掉落物", !h.itemHistogram().isEmpty());

        h.naturalSpawning(false);
        h.report("刷怪塔 MobFarm");
    }
}
