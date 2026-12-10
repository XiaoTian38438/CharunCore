package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.MobEntity;

import java.util.Map;
import java.util.TreeMap;

/**
 * #13：世界不会自动生成生物了。
 *
 * <h2>根因（反编译原版对照 + 实测坐实，非推测）</h2>
 * 原版 {@code SpawnPlacements} 对**不同生物类别用相反的光照判据**：
 * <ul>
 *   <li><b>怪物</b>：{@code Monster.isDarkEnoughToSpawn} —— 必须够黑（方块光 ≤ 0..7）；</li>
 *   <li><b>动物</b>：{@code Animal.checkAnimalSpawnRules} =
 *       {@code isBrightEnoughToSpawn} = {@code getRawBrightness(pos, 0) > 8} —— <b>必须够亮</b>。</li>
 * </ul>
 * 本引擎 {@code EntityManager.findSpawnY} 只有一个 {@code darkOnly} 布尔（= 要求够黑），
 * 被动物也传了 {@code true} → **规则被完全反转**：白天地表（光照 15）一只动物都刷不出来，
 * 夜里反而刷出动物。
 * <p>叠加第二处偏差：{@code despawnMobs} 对**所有**非村民生物做 32~128 格随机淘汰，
 * 而原版 {@code Animal.removeWhenFarAway(...)} 恒返回 {@code false}（动物不因距离消失）
 * → 夜里刷出的少量动物在白天被清掉，世界里几乎见不到生物。
 *
 * <h2>实测（Probe13c，露天草地平台，各锁定时段驱动 12000 刻）</h2>
 * <pre>
 *   修前：白天 动物 0 / 敌对 0 ；夜晚 动物 ~63 / 敌对 ~55   ← 规则反转
 *   修后：白天 动物 19 / 敌对 0 ；夜晚 动物 0 / 敌对 51     ← 与原版一致
 * </pre>
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 白天（dayTime=6000）露天草地刷出**被动物** ≥5；</li>
 *   <li>★ 白天敌对生物 ≤2（地表被照亮，怪物不该刷在明处）；</li>
 *   <li>★ 夜晚（dayTime=14000）刷出**敌对生物** ≥5；</li>
 *   <li>★ 夜晚被动物 ≤2（规则不得反转）；</li>
 *   <li>★ 被动物不因距离消失：放在 36 格处（32~128 格区间内）驱动 3600 刻后仍在。</li>
 * </ol>
 * 红测：① 被动物改回 {@code LightRule.DARK} → 断言 1、4 打挂；② 去掉 {@code isPassive} 豁免 →
 * 断言 5 打挂。
 */
public final class TestNaturalSpawning {

    /** 每个时段驱动的刻数（12000 刻 ≈ 10 分钟游戏时间）。 */
    private static final int PHASE_TICKS = 12000;

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(48, 40, "grass_block");
        h.naturalSpawning(true);

        FarmHarness.section("#13 自然刷怪：白昼动物 / 夜晚怪物");
        h.expect("难度为普通(2)（和平模式会清场，测不出刷怪）", Main.difficulty == 2);

        // ★ 假玩家设为创造模式：本用例只测**刷怪**，不测玩家生存。
        // 生存模式下夜里刷出的僵尸会把假玩家打死（实测 hp 20 -> 0、isDead=true），
        // 之后 trySpawnHostileMobs/trySpawnPassiveMobs 的 `if (player.isDead) continue;`
        // 与 despawnMobs 的"无活着玩家 -> nearest 恒为 MAX"会把刷怪与生物保活全部废掉
        // （实测：夜晚 0 敌对、测试用鸡被清掉）。这在生产环境不是 bug —— 真实玩家会跑会反击；
        // 而原版怪物本来就**不攻击创造/旁观玩家**（MobEntity 的目标筛选已实现该语义），
        // 且 #39 已确认创造模式不影响刷怪。
        h.player.gameMode = 1;

        // ── 被动物分类必须覆盖原版 Animal 集合（确定性断言） ─────────────
        // 附带的真 bug：MobEntity.isPassive() 名单只有 12 项，漏了 donkey / ocelot 等
        // —— 而 passivePoolFor 恰好会生成 donkey。漏判的后果是它们被当成敌对：
        // 计入敌对上限 + 被 32~128 格随机淘汰（原版动物不该消失）。
        java.util.List<String> notPassive = new java.util.ArrayList<>();
        for (String n : new String[]{
                "cow", "sheep", "pig", "chicken", "rabbit", "mooshroom",
                "horse", "donkey", "mule", "llama", "trader_llama",
                "cat", "ocelot", "parrot", "fox", "panda", "polar_bear", "bee",
                "goat", "camel", "sniffer", "armadillo", "frog", "tadpole",
                "turtle", "axolotl", "allay", "villager", "wandering_trader", "strider",
                "squid", "glow_squid", "dolphin", "bat",
                "cod", "salmon", "pufferfish", "tropical_fish"}) {
            MobEntity probe = new MobEntity(EntityManager.allocateId(), n, 0, 0, 0);
            if (!probe.isPassive()) notPassive.add(n);
        }
        h.expect("★ 被动物分类覆盖原版 Animal 集合（漏判 " + notPassive.size()
            + " 项: " + notPassive + "）", notPassive.isEmpty());

        // ── 白天 ─────────────────────────────────────────────────────────
        int[] day = runPhase(h, 6000);
        h.note("白天(dayTime=6000) " + PHASE_TICKS + " 刻 -> 被动物 " + day[0] + " / 敌对 " + day[1]
            + "（其中地表明处 " + day[2] + "）  " + histogram());
        h.expect("★ 白天露天草地刷出被动物 ≥5（实测 " + day[0] + "）", day[0] >= 5);
        // 判据用「地表明处的敌对生物」——被照亮的露天平台绝不该刷怪（原版硬保证）；
        // 平台下方洞穴里的黑暗怪属于正常，且会因 >128 格被兜底清掉，计数不稳定，故不纳入。
        h.expect("★ 白天露天平台（y≥oy）上敌对生物 == 0（实测 " + day[2] + "）", day[2] == 0);

        // ── 夜晚 ─────────────────────────────────────────────────────────
        int[] night = runPhase(h, 14000);
        h.note("夜晚(dayTime=14000) " + PHASE_TICKS + " 刻 -> 被动物 " + night[0] + " / 敌对 " + night[1]
            + "（其中地表明处 " + night[2] + "）  " + histogram());
        h.expect("★ 夜晚刷出敌对生物 ≥5（实测 " + night[1] + "）", night[1] >= 5);
        h.expect("★ 夜晚被动物 ≤2（光照规则不得反转，实测 " + night[0] + "）", night[0] <= 2);
        h.expect("★ 夜晚露天平台上也刷出敌对生物（光照规则对怪物生效，实测 " + night[2] + "）",
            night[2] >= 1);

        // ── 动物不因距离消失 ─────────────────────────────────────────────
        // 加固：把鸡关进 5x5 石围栏，避免它自己走到平台边缘掉下去（那是测试设计问题，不是被测行为）。
        h.clearEntities();
        Main.dayTime = 6000;
        int px = h.ox + 36, pz = h.oz;
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++) {
                if (Math.abs(dx) != 2 && Math.abs(dz) != 2) continue;
                for (int y = 0; y <= 2; y++) h.rawSet(px + dx, h.oy + y, pz + dz, "stone");
            }
        MobEntity chicken = h.spawnMob("chicken", px, h.oy, pz);
        h.expect("测试用鸡已放置（36 格处的围栏内）", chicken != null);
        h.expect("难度为普通(2)，否则敌对刷怪会被和平模式清场", Main.difficulty == 2);
        // ★ 必须按 **id** 追踪这一只 —— 白天会自然刷出新的鸡，按名字找会把它们误认成"没消失"。
        final int cid = chicken.id;
        h.tick(3600);
        boolean alive = false;
        for (Entity e : EntityManager.getAllEntities()) {
            if (e.id == cid) { alive = true; break; }
        }
        h.expect("★ 被动物在 36 格处驱动 3600 刻后仍存在（原版 Animal.removeWhenFarAway=false；"
            + "旧实现会随机淘汰）", alive);

        h.naturalSpawning(false);
        h.report("#13 自然刷怪");
    }

    /** 诊断：刷怪依赖"有活着的玩家"，把关键状态打出来便于定位（全套回归里曾出现夜晚空场）。 */
    private static String env(FarmHarness h) {
        return "players=" + com.CharunCore.server.network.NetworkHandler.players.size()
            + " dead=" + h.player.isDead + " hp=" + h.player.health
            + " worldAge=" + Main.worldAge + " diff=" + Main.difficulty
            + " natSpawn=" + EntityManager.NATURAL_SPAWNING;
    }

    /** 锁定时段驱动 PHASE_TICKS 刻，返回 [被动物数, 敌对数, 露天平台上的敌对数]。 */
    private static int[] runPhase(FarmHarness h, int dayTime) {
        h.note("  阶段前: " + env(h));
        h.clearEntities();
        for (int i = 0; i < PHASE_TICKS; i++) {
            Main.dayTime = dayTime;      // 锁定正午 / 午夜
            h.tickOnce();
        }
        int passive = 0, hostile = 0, surfaceHostile = 0;
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity m) || e.dim != DimensionType.OVERWORLD) continue;
            if (m.isPassive()) { passive++; continue; }
            hostile++;
            if (m.y >= h.oy - 0.5) surfaceHostile++;   // 站在露天平台地表那一层
        }
        h.note("  阶段后: " + env(h));
        return new int[]{passive, hostile, surfaceHostile};
    }

    private static Map<String, Integer> histogram() {
        Map<String, Integer> m = new TreeMap<>();
        for (Entity e : EntityManager.getAllEntities()) {
            if (!(e instanceof MobEntity mob)) continue;
            if (e.dim != DimensionType.OVERWORLD) continue;
            m.merge(mob.entityName, 1, Integer::sum);
        }
        return m;
    }

    private TestNaturalSpawning() {}
}
