package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;

/**
 * 玩家侧环境伤害 / 生存状态测试。
 *
 * <p>{@code NetworkHandler.tickSurvival()} 里那一大段玩家机制此前**零覆盖** ——
 * {@code FarmHarness.tickOnce()} 只驱动世界子系统, 不驱动玩家逻辑, 于是
 * 溺水/岩浆/窒息/火烧/虚空/摔落/饥饿 这些路径在测试里从未真正执行过。
 * 开启 {@link FarmHarness#TICK_PLAYER} 后本用例把它们逐条打穿。
 *
 * <p><b>用例结构约定</b>: 每个子用例独占一间 5×5 竖井, 且必须按
 * {@code reset() → 铺介质 → 断言} 的顺序写。原因:
 * <ul>
 *   <li>{@code reset()} 会把竖井清空成空气(否则上一次残留的岩浆会在空跑 12 tick
 *       里把玩家打死, 触发死亡掉落副作用), 所以介质只能在 reset 之后铺;</li>
 *   <li>介质铺在 reset 之后, 玩家的眼睛/脚部方块才是真正浸在介质里 ——
 *       反过来铺会被清空, 断言会**假通过**(如"气泡没消耗"其实根本没泡在水里)。</li>
 * </ul>
 *
 * <p>全程 {@code naturalRegeneration=false}: 回血会在长 tick 段里偷偷改血量,
 * 让"掉了多少血"的断言不可靠。只有自然恢复那一节才打开。
 */
public final class TestEnvironmentDamage {

    private static int oy, oz;

    public static void run() {
        FarmHarness.boot();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(28);
        oy = h.oy;
        oz = h.oz;

        // 回血会污染血量断言 -> 全程关闭, 只在自然恢复那节临时打开
        WorldManager.setGameRule("naturalRegeneration", "false");
        Main.difficulty = 2;   // 普通难度(生电默认)

        // 【必须】驱动玩家逻辑。不开这一行, 下面所有环境伤害断言会**全部**失败 ——
        // 溺水/岩浆/窒息/火烧/虚空/摔落/饥饿全在 tickSurvival() 里, 世界 tick 不碰它。
        FarmHarness.TICK_PLAYER = true;
        try {
            drownCase(h);
            lavaCase(h);
            suffocateCase(h);
            fireCase(h);
            cactusMagmaCase(h);
            voidCase(h);
            fallCase(h);
            starveCase(h);
            effectCase(h);
            resistanceCase(h);
            totemCase(h);
            regenCase(h);
            creativeImmuneCase(h);
        } finally {
            FarmHarness.TICK_PLAYER = false;
            // 收尾: 恢复默认, 避免影响后续用例
            WorldManager.setGameRule("naturalRegeneration", "true");
            Main.difficulty = 2;
        }
        h.report("环境伤害 EnvironmentDamage");
    }

    // ══════════════════════════ 溺水 ══════════════════════════

    private static void drownCase(FarmHarness h) {
        FarmHarness.section("环境 1/12: 溺水");
        int cx = shaft(h, h.ox - 20);
        NetworkHandler p = reset(h, cx, oy + 1);
        // 原版判定用眼睛高度 y+1.62 所在方块 -> 必须真的把眼睛格灌满水
        h.rawFill(cx - 2, oy + 1, oz - 2, cx + 2, oy + 3, oz + 2, "water");
        h.expect("前置校验: 眼睛格确实是水", "water".equals(h.name(cx, oy + 2, oz)));

        h.tick(60);
        h.expect("水下气泡按刻递减 (60 刻后 " + p.data.airTicks + ", 原值 300)",
                p.data.airTicks == 240);

        // 氧气耗尽 -> 每 10 tick 2 点 drown 伤害
        p.data.airTicks = 5;
        float before = p.health;
        h.tick(30);
        h.note("溺水 30 刻扣血 " + fmt(before - p.health) + " (期望 6.0)");
        h.expect("缺氧后受到溺水伤害 (剩余 " + fmt(p.health) + ")",
                before - p.health > 5.0f);
        h.expect("伤害来源标记为 drown", "drown".equals(p.lastDamageType));
        h.expect("溺水不会直接淹死(20 血 30 刻只掉 6 点)", !p.isDead);

        // 水下呼吸药水: 气泡锁定满
        FarmHarness.section("环境 2/12: 水下呼吸药水 / 呼吸附魔");
        reset(h, cx, oy + 1);
        h.rawFill(cx - 2, oy + 1, oz - 2, cx + 2, oy + 3, oz + 2, "water");
        p.addEffect("water_breathing", 0, 600);
        h.tick(60);
        h.expect("水下呼吸药水期间气泡不消耗 (=" + p.data.airTicks + ")",
                p.data.airTicks == 300);
        p.clearEffects();

        // 呼吸附魔 I: 每刻 1/3 概率掉 1 格 -> 140 刻期望 ~47, 明显小于 140
        reset(h, cx, oy + 1);
        h.rawFill(cx - 2, oy + 1, oz - 2, cx + 2, oy + 3, oz + 2, "water");
        int respId = BlockManager.getEnchantId("respiration");
        p.data.inventoryIds[5] = BlockManager.getItemIdByName("iron_helmet");
        p.data.inventoryCounts[5] = 1;
        p.data.inventoryEnchants[5].put(respId, 1);
        int air0 = p.data.airTicks;
        h.tick(140);
        int used = air0 - p.data.airTicks;
        h.note("呼吸 I 140 刻消耗气泡 " + used + " 格 (无附魔应为 140)");
        h.expect("呼吸附魔延长氧气 (实际只掉 " + used + " 格, 无附魔应掉满 140)",
                used > 0 && used < 90);
    }

    // ══════════════════════════ 岩浆 ══════════════════════════

    private static void lavaCase(FarmHarness h) {
        FarmHarness.section("环境 3/12: 岩浆");
        int cx = shaft(h, h.ox - 10);
        NetworkHandler p = reset(h, cx, oy + 1);
        h.rawFill(cx - 2, oy + 1, oz - 2, cx + 2, oy + 2, oz + 2, "lava");
        h.expect("前置校验: 脚下格确实是岩浆", "lava".equals(h.name(cx, oy + 1, oz)));

        float before = p.health;
        h.tick(30);
        h.note("岩浆 30 刻扣血 " + fmt(before - p.health) + " (期望 12.0 = 3×4)");
        h.expect("岩浆每 10 tick 扣 4 点 (剩余 " + fmt(p.health) + ")",
                Math.abs((before - p.health) - 12.0f) < 0.6f);
        h.expect("岩浆伤害来源标记为 lava", "lava".equals(p.lastDamageType));
        h.expect("岩浆会点燃玩家 (fireTicks=" + p.fireTicks + ")", p.fireTicks > 0);
        h.expect("岩浆点燃时长按 300 刻(15 秒)", p.fireTicks > 200);

        FarmHarness.section("环境 4/12: 抗火药水完全免疫岩浆");
        reset(h, cx, oy + 1);
        h.rawFill(cx - 2, oy + 1, oz - 2, cx + 2, oy + 2, oz + 2, "lava");
        p.addEffect("fire_resistance", 0, 600);
        h.tick(60);
        h.expect("抗火期间岩浆不扣血 (=" + fmt(p.health) + ")", p.health >= 20.0f);
        h.expect("抗火期间不会被点燃 (fireTicks=" + p.fireTicks + ")", p.fireTicks == 0);
        p.clearEffects();
    }

    // ══════════════════════════ 窒息 ══════════════════════════

    private static void suffocateCase(FarmHarness h) {
        FarmHarness.section("环境 5/12: 窒息");
        int cx = shaft(h, h.ox);
        NetworkHandler p = reset(h, cx, oy + 1);
        // 眼睛所在方块 = floor(y+1.62) = oy+2 -> 塞实心方块
        h.rawSet(cx, oy + 2, oz, "stone");
        float before = p.health;
        h.tick(30);
        h.note("窒息 30 刻扣血 " + fmt(before - p.health) + " (期望 3.0)");
        h.expect("眼睛被实心方块占据时受窒息伤害 (剩余 " + fmt(p.health) + ")",
                Math.abs((before - p.health) - 3.0f) < 0.4f);
        h.expect("窒息伤害来源标记为 suffocate", "suffocate".equals(p.lastDamageType));

        // 站在平地上不该被误判窒息(历史上用 (int)y+1 会把脚下地面当头顶)
        FarmHarness.section("环境 5b: 站在平地上不误判窒息");
        reset(h, cx, oy + 1);
        h.expect("前置校验: 眼睛格是空气", h.isAir(cx, oy + 2, oz));
        h.tick(60);
        h.expect("露天平地不窒息 (=" + fmt(p.health) + ")", p.health >= 20.0f);
    }

    // ══════════════════════════ 火烧 / 熄灭 ══════════════════════════

    private static void fireCase(FarmHarness h) {
        FarmHarness.section("环境 6/12: 火烧与水熄灭");
        int cx = shaft(h, h.ox + 10);
        NetworkHandler p = reset(h, cx, oy + 1);
        h.rawSet(cx, oy + 1, oz, "fire");

        float before = p.health;
        h.tick(30);
        h.expect("站在火里受伤 (剩余 " + fmt(p.health) + ")", p.health < before);
        h.expect("火烧来源标记为 inFire", "inFire".equals(p.lastDamageType));
        h.expect("火烧会点燃 (fireTicks=" + p.fireTicks + ")", p.fireTicks > 100);
        int burning = p.fireTicks;

        // 离开火源后仍持续灼伤, fireTicks 每刻递减
        h.rawSet(cx, oy + 1, oz, "air");
        float before2 = p.health;
        h.tick(30);
        h.expect("离开火源后仍持续灼伤 (" + fmt(before2) + " -> " + fmt(p.health) + ")",
                p.health < before2);
        h.expect("持续灼伤来源标记为 onFire", "onFire".equals(p.lastDamageType));
        h.expect("fireTicks 随时间递减 (" + burning + " -> " + p.fireTicks + ")",
                p.fireTicks < burning);

        // 站进水里立刻熄灭
        h.rawFill(cx - 2, oy + 1, oz - 2, cx + 2, oy + 2, oz + 2, "water");
        h.tick(2);
        h.expect("接触水立即熄灭 (fireTicks=" + p.fireTicks + ")", p.fireTicks == 0);
    }

    // ══════════════════════════ 仙人掌 / 岩浆块 ══════════════════════════

    private static void cactusMagmaCase(FarmHarness h) {
        FarmHarness.section("环境 7/12: 仙人掌 / 岩浆块");
        int cx = shaft(h, h.ox + 20);

        NetworkHandler p = reset(h, cx, oy + 1);
        h.rawSet(cx, oy, oz, "cactus");   // 脚下
        float before = p.health;
        h.tick(30);
        h.expect("踩仙人掌受伤 (剩余 " + fmt(p.health) + ")", p.health < before);
        h.expect("仙人掌伤害来源标记为 cactus", "cactus".equals(p.lastDamageType));
        h.expect("仙人掌不点燃玩家 (fireTicks=" + p.fireTicks + ")", p.fireTicks == 0);

        // 岩浆块: 灼伤但不点燃(原版语义)
        reset(h, cx, oy + 1);
        h.rawSet(cx, oy, oz, "magma_block");
        before = p.health;
        h.tick(30);
        h.expect("踩岩浆块受伤 (剩余 " + fmt(p.health) + ")", p.health < before);
        h.expect("岩浆块伤害来源标记为 inFire", "inFire".equals(p.lastDamageType));
        h.expect("岩浆块不点燃玩家 (fireTicks=" + p.fireTicks + ")", p.fireTicks == 0);
    }

    // ══════════════════════════ 虚空 ══════════════════════════

    private static void voidCase(FarmHarness h) {
        FarmHarness.section("环境 8/12: 掉出世界");
        int cx = shaft(h, h.ox - 20);
        NetworkHandler p = reset(h, cx, oy + 1);

        // 抗性提升对虚空无效(原版 outOfWorld 属 bypasses_invulnerability)
        p.addEffect("resistance", 0, 600);
        p.y = DimensionType.OVERWORLD.minY - 10;   // -74 < minY-4 = -68
        h.tick(2);
        h.expect("掉出世界立即死亡", p.isDead);
        h.expect("虚空伤害无视抗性提升", p.isDead);
        h.expect("死亡来源标记为 void", "void".equals(p.lastDamageType));
        h.expect("死亡信息为「掉出了世界」(=" + p.deathMessageFor(p.lastDamageType) + ")",
                p.deathMessageFor(p.lastDamageType).contains("掉出了世界"));
    }

    // ══════════════════════════ 摔落 ══════════════════════════

    private static void fallCase(FarmHarness h) {
        FarmHarness.section("环境 9/12: 摔落伤害");
        int cx = shaft(h, h.ox - 10);

        // 36 刻 × 0.5 格 = 18 格 -> 伤害 18-3 = 15
        NetworkHandler p = drop(h, cx, oy + 20, 36);
        float before = p.health;
        p.onGround = true;
        h.tickOnce();
        h.note("18 格摔落扣血 " + fmt(before - p.health) + " (期望 15.0)");
        h.expect("超过 3 格的摔落按 (距离-3) 扣血",
                Math.abs((before - p.health) - 15.0f) < 0.6f);
        h.expect("摔落伤害来源标记为 fall", "fall".equals(p.lastDamageType));

        // 3 格以内不扣血
        p = drop(h, cx, oy + 4, 4);   // 2 格
        before = p.health;
        p.onGround = true;
        h.tickOnce();
        h.expect("2 格摔落不扣血 (=" + fmt(p.health) + ")", p.health >= before);

        // 干草块免疫。判定读的是**脚下那格** blockY-1, 玩家脚在 oy+2 -> 干草块要铺在 oy+1
        p = drop(h, cx, oy + 20, 36);
        h.rawSet(cx, oy + 1, oz, "hay_block");
        h.expect("前置校验: 脚下格是干草块", "hay_block".equals(h.name(cx, oy + 1, oz)));
        before = p.health;
        p.onGround = true;
        h.tickOnce();
        h.expect("落在干草块上不摔伤 (=" + fmt(p.health) + ")", p.health >= before);

        // 蜂蜜块/史莱姆块同样免疫(抽查其一, 确认判定不是只硬编了干草块)
        p = drop(h, cx, oy + 20, 36);
        h.rawSet(cx, oy + 1, oz, "slime_block");
        before = p.health;
        p.onGround = true;
        h.tickOnce();
        h.expect("落在史莱姆块上不摔伤 (=" + fmt(p.health) + ")", p.health >= before);

        // 缓慢下降免疫
        p = drop(h, cx, oy + 20, 36);
        p.addEffect("slow_falling", 0, 600);
        before = p.health;
        p.onGround = true;
        h.tickOnce();
        h.expect("缓慢下降状态下不摔伤 (=" + fmt(p.health) + ")", p.health >= before);
        p.clearEffects();

        // 摔落缓冲附魔: EPF = 3×等级(数据 damage_protection = add linear base 3 / per_level 3),
        // 减伤 = damage × (1 - EPF/25)。IV -> EPF 12 -> ×0.52, 15 点摔伤剩 7.74。
        // (另: 皮靴本身 1 点护甲, 先把 15 削到 14.88, 故精确值 7.7376)
        p = drop(h, cx, oy + 20, 36);
        int ffId = BlockManager.getEnchantId("feather_falling");
        p.data.inventoryIds[8] = BlockManager.getItemIdByName("leather_boots");
        p.data.inventoryCounts[8] = 1;
        p.data.inventoryEnchants[8].put(ffId, 4);
        before = p.health;
        p.onGround = true;
        h.tickOnce();
        float dealt = before - p.health;
        h.note("摔落缓冲 IV 后 18 格摔落扣血 " + fmt(dealt) + " (原版期望 7.74)");
        h.expect("摔落缓冲 IV 按 EPF=12 减伤 48% (实测 " + fmt(dealt) + ")",
                Math.abs(dealt - 7.74f) < 0.2f);
        h.expect("减伤后仍非零(不是完全免疫)", dealt > 1.0f);
    }

    /**
     * 让玩家从 yStart 连续自由下落 steps 刻, 每刻 0.5 格。
     * 期间 {@code onGround=false}, 让 tickSurvival 累积 fallDistance。
     * 结束时玩家停在 {@code yStart - steps*0.5}, 尚未着地 —— 由调用方设 onGround=true 结算。
     */
    private static NetworkHandler drop(FarmHarness h, int cx, double yStart, int steps) {
        NetworkHandler p = reset(h, cx, yStart);
        for (int i = 0; i < steps; i++) {
            p.y -= 0.5;
            p.onGround = false;
            h.tickOnce();
        }
        return p;
    }

    // ══════════════════════════ 饥饿 ══════════════════════════

    private static void starveCase(FarmHarness h) {
        FarmHarness.section("环境 10/12: 饥饿");
        int cx = shaft(h, h.ox);
        NetworkHandler p = reset(h, cx, oy + 1);
        p.data.food = 0;
        p.data.saturation = 0.0f;

        h.tick(400);
        h.note("饥饿 400 刻扣血 " + fmt(20.0f - p.health) + " (普通难度期望 5.0)");
        h.expect("普通难度每 80 刻扣 1 点, 共 5 点 (剩余 " + fmt(p.health) + ")",
                Math.abs((20.0f - p.health) - 5.0f) < 0.4f);
        h.expect("饥饿伤害来源标记为 starve", "starve".equals(p.lastDamageType));

        // 和平难度不扣血
        Main.difficulty = 0;
        reset(h, cx, oy + 1);
        p.data.food = 0;
        p.data.saturation = 0.0f;
        h.tick(400);
        h.expect("和平难度不饿死 (=" + fmt(p.health) + ")", p.health >= 20.0f);
        Main.difficulty = 2;

        // 消耗链: 饱和度先被消耗, 耗尽后才扣食物值
        FarmHarness.section("环境 10b: 饱和度 → 食物值 消耗链");
        reset(h, cx, oy + 1);
        p.addExhaustion(20.0f);
        h.tick(1);
        h.expect("20 点消耗只吃饱和度, 食物值不变 (sat=" + fmt(p.data.saturation)
                        + ", food=" + p.data.food + ")",
                p.data.food == 20 && p.data.saturation <= 0.01f);
        p.addExhaustion(4.0f);
        h.tick(1);
        h.expect("饱和度耗尽后开始扣食物值 (food=" + p.data.food + ")",
                p.data.food == 19);
    }

    // ══════════════════════════ 持续状态效果结算 ══════════════════════════

    /**
     * 持续型状态效果的每 tick 结算。间隔与数值均对照原版二进制:
     * RegenerationMobEffect 间隔 50>>lv / 回 1 血, PoisonMobEffect 间隔 25>>lv / 扣 1 血且最低留 1,
     * WitherMobEffect 间隔 40>>lv / 扣 1 血, HungerMobEffect 每 tick 加 0.005×(lv+1) 消耗。
     */
    private static void effectCase(FarmHarness h) {
        FarmHarness.section("环境 10c: 饥饿效果(消耗速率)");
        int cx = shaft(h, h.ox - 20);
        NetworkHandler p = reset(h, cx, oy + 1);

        // 原版 HungerMobEffect: $$3.a(0.005f * (level+1)) —— 每 tick 仅 0.005。
        // 这里同时断言 exhaustion 与饱和度: 只测 exhaustion 会被"消耗达标即扣饱和度"
        // 的循环吃掉, 掩盖真实速率; 玩家真正感知的是**饱和度掉多快**。
        p.addEffect("hunger", 0, 6000);
        h.tick(100);
        h.note("饥饿 I 100 刻: 消耗=" + fmt(p.data.exhaustion) + " 饱和度=" + fmt(p.data.saturation)
                + " (原版期望 0.50 / 5.00 不变)");
        h.expect("饥饿 I 每 tick 只加 0.005 消耗 (实测 " + fmt(p.data.exhaustion) + ")",
                Math.abs(p.data.exhaustion - 0.5f) < 0.05f);
        h.expect("饥饿 I 100 刻不该动到饱和度 (实测 " + fmt(p.data.saturation) + ")",
                Math.abs(p.data.saturation - 5.0f) < 0.01f);

        reset(h, cx, oy + 1);
        p.addEffect("hunger", 1, 6000);
        h.tick(100);
        h.note("饥饿 II 100 刻: 消耗=" + fmt(p.data.exhaustion) + " 饱和度=" + fmt(p.data.saturation)
                + " (原版期望 1.00 / 5.00 不变)");
        h.expect("饥饿 II 按等级线性加倍 (实测 " + fmt(p.data.exhaustion) + ")",
                Math.abs(p.data.exhaustion - 1.0f) < 0.05f);
        h.expect("饥饿 II 100 刻不该动到饱和度 (实测 " + fmt(p.data.saturation) + ")",
                Math.abs(p.data.saturation - 5.0f) < 0.01f);
        p.clearEffects();

        FarmHarness.section("环境 10d: 再生 / 中毒 / 凋零");
        reset(h, cx, oy + 1);
        p.health = 10.0f;
        p.addEffect("regeneration", 0, 6000);
        h.tick(100);   // 间隔 50>>0 = 50 -> 2 次
        h.note("再生 I 100 刻回血 " + fmt(p.health - 10.0f) + " (原版期望 2.0)");
        h.expect("再生 I 每 50 刻回 1 点 (10 -> " + fmt(p.health) + ")",
                Math.abs((p.health - 10.0f) - 2.0f) < 0.2f);
        h.expect("回血不超过上限 20", p.health <= 20.0f);
        p.clearEffects();

        // 中毒: 间隔 25>>0 = 25 -> 100 刻扣 4 点; 且**不会致死**, 最低留 1 点
        reset(h, cx, oy + 1);
        p.addEffect("poison", 0, 6000);
        h.tick(100);
        h.note("中毒 I 100 刻扣血 " + fmt(20.0f - p.health) + " (原版期望 4.0)");
        h.expect("中毒 I 每 25 刻扣 1 点 (剩余 " + fmt(p.health) + ")",
                Math.abs((20.0f - p.health) - 4.0f) < 0.2f);
        h.tick(600);
        h.expect("中毒不会致死, 最低留 1 点 (剩余 " + fmt(p.health) + ")",
                p.health >= 1.0f && !p.isDead);
        h.expect("中毒伤害来源标记为 magic", "magic".equals(p.lastDamageType));
        p.clearEffects();

        // 凋零: 间隔 40>>0 = 40 -> 120 刻扣 3 点; 且**可以致死**
        reset(h, cx, oy + 1);
        p.addEffect("wither", 0, 6000);
        h.tick(120);
        h.note("凋零 I 120 刻扣血 " + fmt(20.0f - p.health) + " (原版期望 3.0)");
        h.expect("凋零 I 每 40 刻扣 1 点 (剩余 " + fmt(p.health) + ")",
                Math.abs((20.0f - p.health) - 3.0f) < 0.2f);
        p.clearEffects();

        reset(h, cx, oy + 1);
        p.health = 2.0f;
        p.addEffect("wither", 0, 6000);
        h.tick(120);
        h.expect("凋零可以致死(与中毒不同)", p.isDead);
        h.expect("凋零死亡来源标记为 wither", "wither".equals(p.lastDamageType));
        p.clearEffects();

        // ★ 上限贯通: health_boost 把 maxHealth 抬到 36, 但再生曾硬编码 20.0f
        //   → 喝完大补血药(生命上限 36)后, 再生药水只回血到 20 就卡住, 剩下 16 点永远补不上。
        //   原版 RegenerationMobEffect 是 heal(1.0) —— 无上限概念, 由 attribute 上限兜住。
        //   测法: 先打到 30(>旧硬编码上限 20), 再看再生能不能继续往上推。
        reset(h, cx, oy + 1);
        p.addEffect("health_boost", 3, 6000);   //  amplifier 3 = 大补血药 IV -> 20 + 4*4 = 36
        h.expect("前置校验: health_boost IV 上限应为 36", Math.abs(p.health - 36.0f) < 0.01f);
        p.health = 19.0f;
        p.addEffect("regeneration", 0, 6000);
        h.tick(300);   // 间隔 50 -> 6 次 -> 19 + 6 = 25, 越过旧硬编码上限 20
        h.note("health_boost IV 下再生 300 刻: 19 -> " + fmt(p.health) + " (原版期望 25.0)");
        h.expect("再生药水能回血越过 20(旧硬编码上限) = " + fmt(p.health),
                p.health > 24.0f);
        p.clearEffects();
        h.expect("清除 health_boost 后上限回落, 血量被截到 20", p.health <= 20.0f);

        // 自然恢复同理: 满食物条回血也不能卡在 20
        // 【注意】本类全程 naturalRegeneration=false, 用例内必须自己打开、结束前复原。
        reset(h, cx, oy + 1);
        WorldManager.setGameRule("naturalRegeneration", "true");
        p.addEffect("health_boost", 3, 6000);
        p.health = 12.0f;
        p.data.food = 20; p.data.saturation = 5.0f; p.data.exhaustion = 0.0f;
        h.tick(200);
        h.note("health_boost IV 下自然恢复 200 刻: 血量 " + fmt(p.health) + " (修复前最多 20.0)");
        h.expect("自然恢复同样受 health_boost 上限加成 (=" + fmt(p.health) + ")",
                p.health > 20.5f);
        p.clearEffects();
        WorldManager.setGameRule("naturalRegeneration", "false");
    }

    // ══════════════════════════ 抗性提升 ══════════════════════════

    private static void resistanceCase(FarmHarness h) {
        FarmHarness.section("环境 11/12: 抗性提升减免");
        int cx = shaft(h, h.ox + 10);

        // 原版 LivingEntity.getDamageAfterMagicAbsorb:
        //   damage *= max(1 - (level+1)*5/25, 0)
        // 抗性 I 减伤 20% -> 岩浆 4 点变 3.2 点
        NetworkHandler p = reset(h, cx, oy + 1);
        h.rawFill(cx - 2, oy + 1, oz - 2, cx + 2, oy + 2, oz + 2, "lava");
        p.addEffect("resistance", 0, 600);
        float before = p.health;
        h.tick(30);   // 3 次结算
        float dealt = before - p.health;
        h.note("抗性 I 下岩浆 30 刻扣血 " + fmt(dealt) + " (原版期望 9.6 = 3×3.2)");
        h.expect("抗性 I 减伤 20% (实测每次 " + fmt(dealt / 3.0f) + ", 原版 3.2)",
                Math.abs(dealt - 9.6f) < 0.4f);

        // 抗性 IV -> 减伤 80% -> 每次理论 0.8 点。实测 2.52 而非 2.4:
        // 站在岩浆里同一 tick 会挨两次伤害(lava 4 点 + inFire 1 点), 各自过一次抗性,
        // 再叠加无敌帧"只有更强伤害才穿透"的语义, 结算次数与理论值有 ~5% 偏差。
        // 断言只关心"减伤 80% 且**不是**免疫"这个语义, 故给 0.4 容差。
        reset(h, cx, oy + 1);
        h.rawFill(cx - 2, oy + 1, oz - 2, cx + 2, oy + 2, oz + 2, "lava");
        p.addEffect("resistance", 3, 600);
        before = p.health;
        h.tick(30);
        dealt = before - p.health;
        h.note("抗性 IV 下岩浆 30 刻扣血 " + fmt(dealt) + " (理论 2.4, 免疫则是 0)");
        h.expect("抗性 IV 减伤 80% 而非免疫 (实测每次 " + fmt(dealt / 3.0f) + ", 理论 0.8)",
                Math.abs(dealt - 2.4f) < 0.4f);
        p.clearEffects();
    }

    // ══════════════════════════ 不死图腾 ══════════════════════════

    private static void totemCase(FarmHarness h) {
        FarmHarness.section("环境 11b: 不死图腾保命");
        int cx = shaft(h, h.ox + 20);
        NetworkHandler p = reset(h, cx, oy + 1);
        h.give("totem_of_undying", 1);
        h.holdItem("totem_of_undying");

        p.damagePlayer(100.0f, "generic");
        h.expect("致死伤害被图腾拦下, 留 1 点血 (=" + fmt(p.health) + ")", p.health == 1.0f);
        h.expect("图腾被消耗 (剩余 " + h.invCount("totem_of_undying") + ")",
                h.invCount("totem_of_undying") == 0);
        h.expect("触发再生效果", p.hasEffect("regeneration"));
        h.expect("未死亡", !p.isDead);
    }

    // ══════════════════════════ 自然恢复 ══════════════════════════

    private static void regenCase(FarmHarness h) {
        FarmHarness.section("环境 11c: 自然恢复 / gamerule 关闭");
        int cx = shaft(h, h.ox + 20);
        NetworkHandler p = reset(h, cx, oy + 1);

        // gamerule 关闭 -> 不回血
        WorldManager.setGameRule("naturalRegeneration", "false");
        p.health = 10.0f;
        h.tick(200);
        h.expect("naturalRegeneration=false 时不回血 (=" + fmt(p.health) + ")",
                p.health <= 10.5f);

        // 打开 -> 吃饱时按饱和度回血
        WorldManager.setGameRule("naturalRegeneration", "true");
        p.health = 10.0f;
        p.data.food = 20;
        p.data.saturation = 5.0f;
        h.tick(60);
        h.note("饱和度 5 时 60 刻恢复 " + fmt(p.health - 10.0f) + " 点血");
        h.expect("naturalRegeneration=true 时自然回血 (10 -> " + fmt(p.health) + ")",
                p.health > 11.0f);
        h.expect("回血不超过上限 20", p.health <= 20.0f);
    }

    // ══════════════════════════ 创造免疫 ══════════════════════════

    private static void creativeImmuneCase(FarmHarness h) {
        FarmHarness.section("环境 11d: 创造模式免疫环境伤害");
        int cx = shaft(h, h.ox - 10);
        NetworkHandler p = reset(h, cx, oy + 1);
        p.gameMode = 1;
        h.rawFill(cx - 2, oy + 1, oz - 2, cx + 2, oy + 2, oz + 2, "lava");
        h.tick(60);
        h.expect("创造模式泡岩浆不掉血 (=" + fmt(p.health) + ")", p.health >= 20.0f);
        h.expect("创造模式不会被点燃 (fireTicks=" + p.fireTicks + ")", p.fireTicks == 0);
        p.gameMode = 0;
    }

    // ══════════════════════════ 工具 ══════════════════════════

    /**
     * 开一间 5×5 的独立竖井: oy-1 铺石地板(摔落判定要读脚下格), oy..oy+8 清成空气。
     * 返回中心格 x。
     */
    private static int shaft(FarmHarness h, int cx) {
        h.rawFill(cx - 2, oy - 1, oz - 2, cx + 2, oy - 1, oz + 2, "stone");
        h.rawFill(cx - 2, oy, oz - 2, cx + 2, oy + 8, oz + 2, "air");
        return cx;
    }

    /**
     * 把玩家复位到 (cx+0.5, y, oz+0.5) 的干净状态, 并把竖井清空成空气。
     *
     * <p>清空竖井是为了让随后空跑的 12 tick 待在空气里 —— 否则上一条残留的岩浆/火
     * 会在空跑时把玩家打死, 触发 {@code sendDeathScreen} 的死亡掉落副作用。
     * 因此调用方必须在 reset 之后才铺介质。
     *
     * <p>同步重置 lastX/lastY/lastZ —— 否则 tickSurvival 会把"这一瞬移"
     * 当成一次水平移动, 凭空加一堆消耗, 干扰饥饿/消耗链的断言。
     * 随后空跑 12 tick 让上一条残留的 {@code invulnTicks} 过期。
     */
    private static NetworkHandler reset(FarmHarness h, int cx, double y) {
        NetworkHandler p = h.player();
        shaft(h, cx);
        p.clearEffects();
        p.x = cx + 0.5;
        p.y = y;
        p.z = oz + 0.5;
        p.lastX = p.x;
        p.lastY = p.y;
        p.lastZ = p.z;
        p.health = 20.0f;
        p.isDead = false;
        p.fireTicks = 0;
        p.onGround = true;
        p.lastDamageType = null;
        p.godMode = false;
        p.data.food = 20;
        p.data.saturation = 5.0f;
        p.data.exhaustion = 0.0f;
        p.data.airTicks = 300;
        for (int i = 0; i < p.data.inventoryEnchants.length; i++) {
            p.data.inventoryEnchants[i].clear();
            p.data.inventoryIds[i] = 0;
            p.data.inventoryCounts[i] = 0;
        }
        h.tick(12);   // 让无敌帧过期
        p.lastDamageType = null;
        p.health = 20.0f;
        return p;
    }

    private static String fmt(float v) {
        return String.format("%.2f", v);
    }
}