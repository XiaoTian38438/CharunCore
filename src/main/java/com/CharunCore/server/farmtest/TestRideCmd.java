package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.EntitySelector;
import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.command.VanillaCommands;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.BoatEntity;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.MinecartEntity;
import com.CharunCore.server.world.entity.MobEntity;

/**
 * #108：`/ride` 完全缺失（`set_passengers`(0x69) 只有矿车/船的内部路径会发，
 * 没有任何命令可以"把某个目标放到某个载具上"）。
 *
 * <h2>真值（`aqf` = `RideCommand`）</h2>
 * <pre>
 *   /ride &lt;target&gt; mount &lt;vehicle&gt;
 *   /ride &lt;target&gt; dismount
 *   权限等级 2（`ee.d` = LEVEL_GAMEMASTERS）
 * </pre>
 *
 * <h2>五类错误（`aqf` 的异常类型）</h2>
 * <pre>
 *   already_riding        target.dz() != null           目标已经在骑
 *   cant_ride_players     vehicle 是 Player             不能把玩家当载具
 *   loop                  vehicle ∈ target 的乘客栈      载具就是目标自己
 *   wrong_dimension       target.ao() != vehicle.ao()    维度不同
 *   mount.failure.generic startRiding 返回 false        类型不支持 / 已被占用
 * </pre>
 * ★ 顺序：already_riding → cant_ride_players → loop → wrong_dimension → generic。
 *
 * <h2>★ 语义要点</h2>
 * `mount` 是「把 target 放到 **vehicle 的**乘客位上」⇒ 写的是 **vehicle** 的
 * `passengerEid`（玩家用 `eid`、实体用 `id`），不是 target 自己的字段。
 *
 * <h2>红测</h2>
 * `-Dcharun.legacyRideCmd=true` ⇒ `/ride` 不被 `isHandled` 识别（= 命令不存在）。
 */
public final class TestRideCmd {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#108 骑乘（/ride）");

        NetworkHandler p = h.player();
        OpList.addOp(p.username, 4);
        h.clearEntities();

        try {
            // ── A 权限与接线 ──
            h.expect("A ★ /ride 权限等级 2（实测 " + Permissions.requiredLevel("ride") + "）",
                Permissions.requiredLevel("ride") == 2);
            h.expect("A ★ /ride 已被 isHandled 识别", VanillaCommands.isHandled("ride"));

            // ── B 未骑乘时 dismount → not_riding（不崩、不改状态）──
            h.expect("B 初始未骑乘（实测 " + p.vehicleEntity() + "）", p.vehicleEntity() == null);
            p.testRunCommand("ride " + p.username + " dismount");
            h.expect("B ★ 未骑乘时 dismount 不改状态", p.vehicleEntity() == null);

            // ── C mount 到矿车 ──
            MinecartEntity cart = h.spawnMinecart("minecart", 2, 201, 8);   // typeName = "minecart"   // typeName = "minecart"
            p.testRunCommand("ride " + p.username + " mount @e[type=minecart,limit=1]");
            h.expect("C ★★ mount 成功：vehicleEntity() 是矿车（实测 " + p.vehicleEntity() + "）",
                p.vehicleEntity() == cart);
            h.expect("C ★★ 乘客位写在**载具**上：cart.passengerEid == 玩家 eid（实测 "
                + cart.passengerEid + " / " + p.eid + "）", cart.passengerEid == p.eid);

            // ── D 已骑乘时再 mount → already_riding（状态不变）──
            // ★ 用不同 variant 当**唯一类型名**（`MinecartEntity.typeName = variant`）⇒ 选择器可精确定位；
            //   第一版全用 "minecart" + `distance=0..8`，而矿车在 ~9 格外 ⇒ 选不到，mount 全红。
            MinecartEntity cart2 = h.spawnMinecart("chest_minecart", 5, 201, 8);
            p.testRunCommand("ride " + p.username + " mount @e[type=chest_minecart,limit=1]");
            h.expect("D ★ already_riding：仍是原来那辆（实测 " + p.vehicleEntity() + "）",
                p.vehicleEntity() == cart);
            h.expect("D ★ 另一辆车没被占（实测 " + cart2.passengerEid + "）", cart2.passengerEid == -1);

            // ── E dismount ──
            p.testRunCommand("ride " + p.username + " dismount");
            h.expect("E ★ dismount 后不再骑乘（实测 " + p.vehicleEntity() + "）",
                p.vehicleEntity() == null);
            h.expect("E ★ 载具乘客位被清空（实测 " + cart.passengerEid + "）", cart.passengerEid == -1);

            // ── F 载具是玩家 → cant_ride_players ──
            NetworkHandler other = h.addPlayer(3, 201, 8);
            p.testRunCommand("ride " + p.username + " mount " + other.username);
            h.expect("F ★★ cant_ride_players：玩家不能当载具（实测 " + p.vehicleEntity() + "）",
                p.vehicleEntity() == null);

            // ── G loop：载具就是目标自己 ──
            MobEntity pig = h.spawnMob("pig", 4, 201, 8);
            p.testRunCommand("ride @e[type=pig,limit=1] mount @e[type=pig,limit=1]");
            h.expect("G ★★ loop：生物不能骑自己（实测 " + pig.passengerEid + "）",
                pig.passengerEid == -1);

            // ── H 已被占用 → generic ──
            cart2.passengerEid = other.eid;   // 先把座位占了
            p.testRunCommand("ride " + p.username + " mount @e[type=chest_minecart,limit=1]");
            h.expect("H ★★ 座位已占 → generic（实测 " + p.vehicleEntity() + "）",
                p.vehicleEntity() == null);
            h.expect("H 原乘客没被顶掉（实测 " + cart2.passengerEid + " / " + other.eid + "）",
                cart2.passengerEid == other.eid);
            cart2.passengerEid = -1;

            // ── I 不支持的载具类型 → generic ──
            Entity plain = new Entity(EntityManager.allocateId(), 0, 6.5, 201, 8.5);
            plain.typeName = "armor_stand";
            plain.dim = DimensionType.OVERWORLD;
            EntityManager.addEntity(plain);
            p.testRunCommand("ride " + p.username + " mount @e[type=armor_stand,limit=1]");
            h.expect("I ★★ 不支持的类型 → generic（实测 " + p.vehicleEntity() + "）",
                p.vehicleEntity() == null);

            // ── J wrong_dimension ──
            MinecartEntity netherCart = h.spawnMinecart("furnace_minecart", 7, 201, 8);
            netherCart.dim = DimensionType.THE_NETHER;
            p.testRunCommand("ride " + p.username + " mount @e[type=furnace_minecart,limit=1]");
            h.expect("J ★★ wrong_dimension：跨维度载具被拒（实测 " + p.vehicleEntity() + "）",
                p.vehicleEntity() == null);
            h.expect("J 跨维度载具座位没被占（实测 " + netherCart.passengerEid + "）",
                netherCart.passengerEid == -1);

            // ── K 船载具 ──
            BoatEntity boat = new BoatEntity(EntityManager.allocateId(), "oak_boat", 9.5, 201.2, 8.5);
            boat.dim = DimensionType.OVERWORLD;
            EntityManager.addEntity(boat);
            p.testRunCommand("ride " + p.username + " mount @e[type=oak_boat,limit=1]");
            h.expect("K ★ 船也能骑（实测 " + p.vehicleEntity() + "）", p.vehicleEntity() == boat);
            h.expect("K 船乘客位 = 玩家 eid（实测 " + boat.passengerEid + "）",
                boat.passengerEid == p.eid);
            p.testRunCommand("ride " + p.username + " dismount");
            h.expect("K 下船后清空（实测 " + boat.passengerEid + "）", boat.passengerEid == -1);

            // ── L 生物载具（猪）──
            p.testRunCommand("ride " + p.username + " mount @e[type=pig,limit=1]");
            h.expect("L ★ 生物也能当载具（实测 " + p.vehicleEntity() + "）", p.vehicleEntity() == pig);
            h.expect("L 猪的乘客位 = 玩家 eid（实测 " + pig.passengerEid + "）",
                pig.passengerEid == p.eid);
            p.testRunCommand("ride " + p.username + " dismount");
            h.expect("L 下猪后清空（实测 " + pig.passengerEid + "）", pig.passengerEid == -1);

            // ── M 实体目标骑矿车（生物骑矿车）──
            MinecartEntity cart3 = h.spawnMinecart("hopper_minecart", 11, 201, 8);
            p.testRunCommand("ride @e[type=pig,limit=1] mount @e[type=hopper_minecart,limit=1]");
            h.expect("M ★★ 生物目标骑上矿车：cart.passengerEid == 猪的 id（实测 "
                + cart3.passengerEid + " / " + pig.id + "）", cart3.passengerEid == pig.id);
            // 再 dismount 应清空
            p.testRunCommand("ride @e[type=pig,limit=1] dismount");
            h.expect("M ★ 生物目标 dismount 清空座位（实测 " + cart3.passengerEid + "）",
                cart3.passengerEid == -1);

            // ── N 非法子命令 / 缺参数不崩 ──
            p.testRunCommand("ride " + p.username + " teleport");
            p.testRunCommand("ride");
            p.testRunCommand("ride " + p.username);
            p.testRunCommand("ride " + p.username + " mount");
            p.testRunCommand("ride no_such_player mount @e[type=minecart,limit=1]");
            h.expect("N ★ 非法/缺参路径都不改变骑乘状态（实测 " + p.vehicleEntity() + "）",
                p.vehicleEntity() == null);

            // ── O 实体类型名（选择器依赖）──
            h.expect("O entityType(矿车) = minecart（实测 " + EntitySelector.entityType(cart) + "）",
                "minecart".equals(EntitySelector.entityType(cart)));
            h.expect("O entityType(猪) = pig（实测 " + EntitySelector.entityType(pig) + "）",
                "pig".equals(EntitySelector.entityType(pig)));
        } finally {
            if (p.vehicleEntity() != null) p.dismountNow();
            h.clearEntities();
        }
        h.report("#108 骑乘（/ride）");
    }

    private TestRideCmd() {}
}
