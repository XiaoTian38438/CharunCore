package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.MobEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * #20：中立生物被激怒后无法攻击玩家。
 *
 * <h2>根因（反编译扫描服务端 jar + 实测坐实，非推测）</h2>
 * 语义对应原版 {@code net.minecraft.world.entity.NeutralMob}：实现它的类会被挂上
 * {@code HurtByTargetGoal} + {@code ResetUniversalAngerTargetGoal}，
 * 从而"被玩家打 → 记仇 → 反击 → 一段时间后消气"。
 *
 * <p><b>完整实现集合</b>（扫描 1.21.11 服务端 jar 常量池里引用 {@code NeutralMob} 的类）：
 * <pre>IronGolem、Bee、Wolf、PolarBear、EnderMan、ZombifiedPiglin</pre>
 * （羊驼/海豚/猪灵/山羊/河豚**都不实现**它，各有别的机制。）
 *
 * <p>项目旧 {@code isNeutral()} 只有 wolf/zombified_piglin/enderman/piglin/piglin_brute
 * → <b>铁傀儡、蜜蜂、北极熊被玩家打后既不记仇也不还手</b>：
 * {@code damage()} 里的 {@code isNeutral() && "player".equals(source)} 不成立 →
 * {@code angeredTimer} 永不置位 → {@code chasePlayer} 的
 * {@code isHostile() || (isNeutral() && angeredTimer > 0)} 也永不成立。
 * 铁傀儡尤其明显：原版打它会被 13 点伤害反打，这里却站着不动。
 *
 * <h2>第二处：中立动物被"被打就逃"吃掉</h2>
 * {@code damage()} 里 {@code if (isPassive()) fleeTimer = 60;} 对
 * bee/polar_bear/iron_golem 同样成立（它们既是 isPassive 又是 isNeutral），
 * 而 {@code fleeTimer > 0} 的分支**优先于** {@code chasePlayer} →
 * 记仇被逃跑吃掉。实测：蜜蜂被打后一路飞走 14 格、全程没还手。
 * 修复：{@code isPassive() && !isNeutral()}。
 *
 * <h2>实测（{@code Probe20}，每种生物独立一轮，每轮 teardownAll 回收）</h2>
 * <pre>
 *   修前：iron_golem / bee / polar_bear 被激怒后 玩家血量 20 -> 20（不还手）
 *   修后：7 种中立生物全部反打 ——
 *         iron_golem 20->7(13)、enderman 20->13(7)、wolf 20->16(4)、
 *         bee/polar_bear/piglin/zombified_piglin 20->18(2)
 * </pre>
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ {@code isNeutral()} 覆盖原版 NeutralMob 的完整集合；</li>
 *   <li>★ 每种中立生物：打一下 → 进入愤怒态 → 200 刻内打到玩家（玩家掉血）；</li>
 *   <li>★ 反向对照：普通被动物（牛）被打**不**进入愤怒态（只逃跑）；</li>
 *   <li>★ 反向对照：僵尸（敌对）本来就不需要"激怒"即会攻击。</li>
 * </ol>
 * 红测：① {@code isNeutral()} 回退原名单 → 断言 1、2 打挂；② 去掉 {@code !isNeutral()}
 * → 断言 2 里的 bee 打挂（飞走不还手）。
 */
public final class TestNeutralMobAnger {

    /** 原版 NeutralMob 的完整实现集合（反编译扫描 jar 得到）。 */
    private static final String[] VANILLA_NEUTRAL = {
        "iron_golem", "bee", "wolf", "polar_bear", "enderman", "zombified_piglin",
    };

    /** 逐个验证"被玩家打后会反击"的类型（含项目额外纳入的猪灵）。 */
    private static final String[] SHOULD_FIGHT_BACK = {
        "wolf", "zombified_piglin", "enderman", "piglin",
        "iron_golem", "bee", "polar_bear",
    };

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(14, 10, "stone");
        // ★ 必须用**夜晚**：buildArena 没有屋顶，白天(6000)末影人会受日光伤害
        //   并**随机传送** → 「移动/掉血」度量变成位置巧合（实测全量套件里
        //   偶发 移动=0.59、掉血=0.0；单独跑 3~4 次则稳定 移动≈3.1、掉血=7.0）。
        //   末影人本就是夜行生物，白天测激怒是在测一个"环境正在伤害它"的场景。
        Main.dayTime = 18000;
        Main.difficulty = 2;
        FarmHarness.section("#20 中立生物被激怒后反击玩家");

        // ── 1. 中立集合覆盖原版 NeutralMob ───────────────────────────────
        List<String> missing = new ArrayList<>();
        for (String t : VANILLA_NEUTRAL) {
            MobEntity probe = new MobEntity(EntityManager.allocateId(), t, 0, 0, 0);
            if (!probe.isNeutral()) missing.add(t);
        }
        h.expect("★ isNeutral() 覆盖原版 NeutralMob 集合（缺 " + missing + "）", missing.isEmpty());

        // ── 2. 逐类型：打一下 → 愤怒 → 反击 ──────────────────────────────
        //
        // ★ 每种类型用**独立 harness + teardownAll 隔离**，这是唯一可靠的形态：
        //  · 若共用一个 harness：中立生物 200 刻能打 10 次（末影人 7 点/次 = 70 点），
        //    假玩家会被打死，而 `isDead=true` 会让 `nearestPlayer` 循环里的
        //    `if (player.isDead) continue;` 跳过所有玩家 → 后续类型全部索不到目标、原地不动。
        //  · 若改用"逐刻复位 health"规避死亡：`damagePlayer` 的无敌帧 `invulnTicks`
        //    **只在 `tickSurvival()` 里递减**，而 `FarmHarness.TICK_PLAYER` 默认 false
        //    → 无敌帧永不衰减，第 2 次及以后的伤害会被 `if (damage <= lastDamageAmount) return;`
        //    拦掉，度量同样失真。
        // 所以：一轮一个 harness，只设一次血量，跑完直接读最终血量（<20 即"被打过"）。
        //
        // ★★ 但**必须先清掉外层 h 的假玩家**（下面这行 teardownAll）：
        //   外层 `h` 也是一个 FarmHarness，它在构造时同样往 `NetworkHandler.players`
        //   塞了一个假玩家，而它与 `hh` **坐标完全相同**（都是 (0,200,0)）。
        //   于是第 1 轮（wolf）里 `nearestPlayer` 有**两个等距候选**，选谁取决于
        //   `ConcurrentHashMap<UUID,…>` 的迭代顺序（UUID 每轮随机）→ 约 1/3 概率
        //   选中**外层的**玩家，生物照样追上并造成伤害，但本用例读的是 `hh.player.health`
        //   → 实测"移动=3.00 格、掉血 0.0"（偶发 FAIL）。
        //   清掉后每轮恰好一个玩家，`nearestPlayer` 唯一。
        FarmHarness.teardownAll();
        for (String type : SHOULD_FIGHT_BACK) {
            FarmHarness hh = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
            hh.buildArena(14, 10, "stone");
            // ★ 必须用**夜晚**：buildArena 没有屋顶，白天(6000)末影人会受日光伤害
        //   并**随机传送** → 「移动/掉血」度量变成位置巧合（实测全量套件里
        //   偶发 移动=0.59、掉血=0.0；单独跑 3~4 次则稳定 移动≈3.1、掉血=7.0）。
        //   末影人本就是夜行生物，白天测激怒是在测一个"环境正在伤害它"的场景。
        Main.dayTime = 18000;
            Main.difficulty = 2;
            MobEntity mob = hh.spawnMob(type, hh.ox + 3, hh.oy, hh.oz);
            if (mob == null) { h.expect(type + " 可生成", false); FarmHarness.teardownAll(); continue; }
            double x0 = mob.x, z0 = mob.z;

            mob.damage(1.0f, "player");
            boolean angered = mob.isAngered();
            hh.tick(200);

            float hp = hh.player.health;
            double moved = Math.hypot(mob.x - x0, mob.z - z0);
            h.note(String.format("  %-18s 愤怒=%-5s 移动=%.2f 格 玩家血量 20.0 -> %.1f",
                type, angered, moved, hp));
            h.expect("★ " + type + " 被玩家打后进入愤怒态", angered);
            h.expect("★ " + type + " 被激怒后追击并打到玩家（实测掉血 "
                + String.format("%.1f", 20.0f - hp) + "）", hp < 20.0f);

            FarmHarness.teardownAll();   // 隔离：清实体/区块/玩家，避免污染下一个类型
        }

        // ── 3. 反向：普通被动物被打不记仇（只逃跑） ──────────────────────
        // 注意：上面循环里的 teardownAll() 已清空 NetworkHandler.players，
        // 外层 h 的假玩家已不在表里 -> 反向对照必须各用独立 harness。
        {
            FarmHarness hc = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
            hc.buildArena(14, 10, "stone");
            // ★ 必须用**夜晚**：buildArena 没有屋顶，白天(6000)末影人会受日光伤害
        //   并**随机传送** → 「移动/掉血」度量变成位置巧合（实测全量套件里
        //   偶发 移动=0.59、掉血=0.0；单独跑 3~4 次则稳定 移动≈3.1、掉血=7.0）。
        //   末影人本就是夜行生物，白天测激怒是在测一个"环境正在伤害它"的场景。
        Main.dayTime = 18000; Main.difficulty = 2;
            MobEntity cow = hc.spawnMob("cow", hc.ox + 3, hc.oy, hc.oz);
            cow.damage(1.0f, "player");
            h.expect("★ 反向对照：牛被打后**不**进入愤怒态（原版被动物只逃跑）", !cow.isAngered());
            hc.tick(200);
            h.expect("★ 反向对照：牛不会反击玩家（实测血量 " + hc.player.health + "）",
                hc.player.health >= 20.0f);
            FarmHarness.teardownAll();
        }

        // ── 4. 反向：僵尸无需激怒即攻击 ──────────────────────────────────
        {
            FarmHarness hz = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
            hz.buildArena(14, 10, "stone");
            // ★ 必须用**夜晚**：buildArena 没有屋顶，白天(6000)末影人会受日光伤害
        //   并**随机传送** → 「移动/掉血」度量变成位置巧合（实测全量套件里
        //   偶发 移动=0.59、掉血=0.0；单独跑 3~4 次则稳定 移动≈3.1、掉血=7.0）。
        //   末影人本就是夜行生物，白天测激怒是在测一个"环境正在伤害它"的场景。
        Main.dayTime = 18000; Main.difficulty = 2;
            hz.spawnMob("zombie", hz.ox + 3, hz.oy, hz.oz);
            hz.tick(200);
            h.expect("★ 反向对照：僵尸（敌对）无需激怒即攻击玩家（实测血量 "
                + hz.player.health + "）", hz.player.health < 20.0f);
            FarmHarness.teardownAll();
        }

        h.report("#20 中立生物激怒");
    }

    private TestNeutralMobAnger() {}
}
