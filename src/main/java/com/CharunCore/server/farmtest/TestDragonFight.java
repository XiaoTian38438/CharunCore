package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.EndCrystalEntity;
import com.CharunCore.server.world.entity.EndDragonFight;
import com.CharunCore.server.world.entity.EnderDragonEntity;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.ExperienceOrbEntity;

/**
 * 末影龙三条（#12 阴影/重进无效果、#13 无法复活、#14 击杀无特效且无经验）。
 *
 * <p><b>根因（代码审查 + 实测）</b>：
 * <ul>
 *   <li>{@code EnderDragonEntity extends LivingEntity}，**不是 {@code MobEntity}**；
 *       而 {@code EntityManager.broadcastMetadata} 与 {@code sendSpawn} 都只处理
 *       {@code MobEntity} ⇒ **龙的血量元数据从不发送**。客户端靠 {@code health<=0}
 *       判断进入死亡动画（之后自己递增 {@code deathTime}），因此：
 *       "击杀末影龙没有原版特效"（#14）、"未击杀时没有阴影/重进后没有效果"（#12）。</li>
 *   <li>{@code onDragonDeath} 把 12000 经验写在"遍历末地玩家"的循环里 ⇒ 多玩家时成倍（#14）。</li>
 *   <li>复活链路（建柱 + 四水晶检测 + {@code respawnDragon}）已实现，但此前没有回归用例（#13）。</li>
 * </ul>
 */
public final class TestDragonFight {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.THE_END, 0, 100, 0);
        FarmHarness.section("末影龙：血量同步 / 击杀经验 / 死亡收尾 / 四水晶复活");

        // ★ 顺序很关键：末地状态是**惰性加载**的（首次触碰时才读 world/end_dragon_state.dat）。
        //   先 changeDim 触发加载，再 reset —— 否则 reset 之后又被 loadState 覆盖回 dragonKilled=true。
        h.changeDim(DimensionType.THE_END);
        EndDragonFight.resetFightState();
        EndDragonFight.onPlayerEnterEnd(h.player());
        h.tick(20);

        // ★ 第二个末地玩家：旧实现把 12000 经验写在"遍历末地玩家"的循环里，
        //   两个玩家会生成 24000 ⇒ 这条断言能**精确区分**该缺陷（单玩家时两者都是 12000）。
        com.CharunCore.server.network.NetworkHandler p2 = h.addPlayer(2, 100, 2);
        p2.currentDim = DimensionType.THE_END;

        EnderDragonEntity dragon = EndDragonFight.getDragon();
        h.expect("进入末地后生成末影龙且满血 200（实际 " + (dragon == null ? "null" : dragon.health) + "）",
            dragon != null && Math.abs(dragon.health - 200.0f) < 0.01f);

        // 破坏全部水晶（水晶存活时龙免疫非水晶伤害）
        int crystals = 0;
        for (Entity e : EntityManager.getAllEntities()) {
            if (e instanceof EndCrystalEntity c) {
                EndDragonFight.onCrystalDestroyed(c);
                EntityManager.removeEntity(c.id);
                crystals++;
            }
        }
        h.note("破坏了 " + crystals + " 颗末影水晶");
        h.expect("末影水晶已全部破坏（龙不再免疫）", !EndDragonFight.hasLivingCrystals());

        // 击杀：走真实 damage 路径（验证血量元数据广播不抛异常）。
        // ★ 先等无敌帧衰减：破坏 10 颗水晶时 `onCrystalDestroyed` 会给龙 10 点伤害并置
        //   `invulnTicks=8`，不等待的话 `damage()` 会被无敌帧直接挡掉（实测踩过）。
        h.tick(12);
        if (dragon != null) {
            h.note("damage 前: health=" + dragon.health + " deathTime=" + dragon.deathTime
                + " invuln=" + dragon.invulnTicks + " livingCrystals=" + EndDragonFight.hasLivingCrystals()
                + " dragonKilled=" + EndDragonFight.isDragonKilled());
            try {
                dragon.damage(200.0f, "player");
            } catch (Throwable t) {
                h.note("damage 抛异常: " + t);
            }
            h.note("damage 后: health=" + dragon.health + " deathTime=" + dragon.deathTime
                + " dragonKilled=" + EndDragonFight.isDragonKilled());
        }
        h.tick(2);
        h.expect("末影龙已被击败（dragonKilled）", EndDragonFight.isDragonKilled());
        h.expect("龙血量归零（客户端据此进入死亡动画）", dragon == null || dragon.health <= 0.0f);

        // #14: 12000 经验（一次，不随玩家数翻倍）
        int xpTotal = 0;
        int orbCount = 0;
        for (Entity e : EntityManager.getAllEntities()) {
            if (e instanceof ExperienceOrbEntity orb) {
                xpTotal += orb.value;
                orbCount++;
            }
        }
        // ★ 旧实现把 12000 经验写在 `for (players) { if (p.ctx == null) continue; ... }` 里 ——
        //   经验球是**世界级掉落**，却绑在玩家连接上：ctx 为 null（断线/无头玩家）时**一颗都不掉**，
        //   多玩家时又会各掉一份。红测实测：还原后这里为 0 颗。
        h.expect("★ 击杀掉落 12000 经验（与玩家连接无关，实测 " + xpTotal + "，共 "
                + orbCount + " 颗经验球；旧实现绑在玩家循环里 ⇒ 无头玩家时 0 颗）",
            xpTotal == 12000);

        // #14: 死亡动画收尾 —— deathTime > 200 后实体移除
        int dragonId = dragon == null ? -1 : dragon.id;
        h.tick(215);
        h.expect("★ 死亡动画结束后龙实体被移除（id=" + dragonId + "）",
            dragonId < 0 || EntityManager.getEntity(dragonId) == null);

        // #13: 四水晶复活（原版放于出口传送门基岩框 y=podiumY+1）
        int py = EndDragonFight.getPodiumY() + 1;
        int[][] pillars = {{3, 0}, {-3, 0}, {0, 3}, {0, -3}};
        for (int[] p : pillars) {
            EntityManager.addEntity(new EndCrystalEntity(
                EntityManager.allocateId(), p[0] + 0.5, py, p[1] + 0.5));
        }
        h.tick(30);
        h.expect("★ 四柱顶各一颗水晶后末影龙重生（dragonKilled=false）", !EndDragonFight.isDragonKilled());
        EnderDragonEntity reborn = EndDragonFight.getDragon();
        h.expect("★ 重生后的末影龙满血 200（实际 " + (reborn == null ? "null" : reborn.health) + "）",
            reborn != null && Math.abs(reborn.health - 200.0f) < 0.01f);

        EndDragonFight.resetFightState();
        FarmHarness.teardownAll();
        h.report("#12/#13/#14 末影龙血量/经验/复活");
    }

    private TestDragonFight() {}
}
