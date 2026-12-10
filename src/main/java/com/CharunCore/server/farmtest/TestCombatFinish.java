package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DamageTypes;
import com.CharunCore.server.world.entity.MobEntity;

/**
 * #83 回归：战斗域收尾四项。
 *
 * <ul>
 *   <li>**盾牌黑名单**：原版 `#bypasses_shield`（含嵌套 `#bypasses_armor`，展开 28 条）——
 *       项目原来是 7 条白名单，**爆炸挡不住**（原版能挡）；</li>
 *   <li>**无敌帧穿透**：`#bypasses_invulnerability`（`generic_kill`/`out_of_world`）
 *       完全无视无敌帧（掉虚空每 tick 掉血，不是每 10 刻）；</li>
 *   <li>**女巫抗性**：`#witch_resistant_to`（magic/indirect_magic/sonic_boom/thorns）× **0.15**；</li>
 *   <li>**受伤饥饿**：`damage_type.exhaustion`（31 个是 0.1、19 个是 0）。</li>
 * </ul>
 */
public final class TestCombatFinish {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#83 战斗域收尾（盾牌 / 无敌帧 / 女巫 / 饥饿）");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 盾牌黑名单 ──
        Object[][] aCases = {
                {"player", true}, {"mob", true}, {"arrow", true}, {"trident", true},
                {"fireball", true},
                {"explosion", true},          // ★ 旧白名单漏了 ⇒ 爆炸挡不住
                {"fall", false}, {"void", false}, {"magic", false},
                {"lava", false}, {"inFire", false}, {"cactus", false},
                {"sweetBerry", false}, {"drown", false}, {"starve", false},
        };
        int aBad = 0;
        StringBuilder aDet = new StringBuilder();
        for (Object[] c : aCases) {
            boolean got = !DamageTypes.bypassesShield((String) c[0]);
            boolean want = (Boolean) c[1];
            if (got != want) {
                aBad++;
                aDet.append(c[0]).append("=").append(got).append(" ");
            }
        }
        h.expect("★A 盾牌黑名单 15 条（爆炸**能挡**、摔落/魔法/岩浆/仙人掌挡不住）误判 " + aBad
                + (aBad > 0 ? "：" + aDet : ""), aBad == 0);

        // ── B 无敌帧穿透 ──
        boolean voidPierce = DamageTypes.bypassesInvulnerability("void");
        boolean playerPierce = DamageTypes.bypassesInvulnerability("player");
        NetworkHandler p = h.player();
        p.health = 20.0f;
        p.clearInvulnerability();
        p.damagePlayer(3.0f, "void");
        float afterFirst = p.health;
        p.damagePlayer(3.0f, "void");     // 无敌帧内、同强度 ⇒ 只有"穿透"才会再掉
        float afterSecond = p.health;
        p.health = 20.0f;
        p.clearInvulnerability();
        p.damagePlayer(3.0f, "player");
        float afterHit1 = p.health;
        p.damagePlayer(3.0f, "player");
        float afterHit2 = p.health;
        h.expect("★B 无敌帧穿透：void " + voidPierce + "（应 true）/ player " + playerPierce
                        + "（应 false）；端到端 void 连打两次 " + String.format("%.1f→%.1f→%.1f", 20f, afterFirst, afterSecond)
                        + "（应两次都掉）、player 连打两次 "
                        + String.format("%.1f→%.1f→%.1f", 20f, afterHit1, afterHit2) + "（应只掉一次）",
                voidPierce && !playerPierce
                        && Math.abs(afterSecond - 14.0f) < 0.01f
                        && Math.abs(afterHit1 - 17.0f) < 0.01f
                        && Math.abs(afterHit2 - 17.0f) < 0.01f);

        // ── C 女巫抗性 ×0.15 ──
        MobEntity witch = new MobEntity(0, "witch", 0, 200, 0);
        witch.damage(10.0f, "magic");
        double witchLost = witch.maxHealth - witch.health;
        MobEntity zombie = new MobEntity(0, "zombie", 0, 200, 0);
        zombie.damage(10.0f, "magic");
        double zombieLost = zombie.maxHealth - zombie.health;
        MobEntity witch2 = new MobEntity(0, "witch", 0, 200, 0);
        witch2.damage(10.0f, "player");
        double witchPhys = witch2.maxHealth - witch2.health;
        h.expect("★C 女巫抗性：magic 10 点只掉 " + String.format("%.2f", witchLost)
                        + "（应 1.50）；僵尸掉 " + String.format("%.2f", zombieLost)
                        + "（应 10.00）；女巫受物理 " + String.format("%.2f", witchPhys)
                        + "（应 10.00，只抗魔法类）",
                Math.abs(witchLost - 1.5f) < 0.01f
                        && Math.abs(zombieLost - 10.0f) < 0.01f
                        && Math.abs(witchPhys - 10.0f) < 0.01f);

        // ── D 受伤饥饿 ──
        Object[][] dCases = {
                {"player", 0.1f}, {"mob", 0.1f}, {"arrow", 0.1f}, {"lava", 0.1f},
                {"explosion", 0.1f}, {"cactus", 0.1f},
                {"fall", 0f}, {"starve", 0f}, {"drown", 0f}, {"magic", 0f},
                {"void", 0f}, {"wither", 0f},
        };
        int dBad = 0;
        StringBuilder dDet = new StringBuilder();
        for (Object[] c : dCases) {
            float got = DamageTypes.exhaustion((String) c[0]);
            float want = (Float) c[1];
            if (Math.abs(got - want) > 1e-6) {
                dBad++;
                dDet.append(c[0]).append("=").append(got).append(" ");
            }
        }
        h.expect("★D 受伤饥饿 12 条（近战/弹射物/火/岩浆/爆炸 0.1；摔落/饥饿/溺水/魔法/虚空 0）不符 "
                + dBad + (dBad > 0 ? "：" + dDet : ""), dBad == 0);

        // ── E tag 规模自检 ──
        h.expect("★E tag 规模：bypasses_shield " + DamageTypes.tagSize("bypasses_shield")
                        + "（应 29 = 19(#bypasses_armor) + 10）、witch_resistant_to "
                        + DamageTypes.tagSize("witch_resistant_to") + "（应 4）、"
                        + "bypasses_invulnerability " + DamageTypes.tagSize("bypasses_invulnerability")
                        + "（应 2）",
                DamageTypes.tagSize("bypasses_shield") == 29
                        && DamageTypes.tagSize("witch_resistant_to") == 4
                        && DamageTypes.tagSize("bypasses_invulnerability") == 2);

        h.report("#83 战斗域收尾");
    }

    private TestCombatFinish() { }
}
