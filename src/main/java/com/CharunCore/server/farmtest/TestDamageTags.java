package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DamageTypes;

/**
 * #80 回归：**伤害类型标签**（`json/minecraft/tags/damage_type/*.json`，33 个）。
 *
 * <p>★★★ 原版伤害减免链每一步都由标签决定，项目原来用 7 个硬编码字符串：
 * <ul>
 *   <li>`#bypasses_armor`（**19** 条）—— 旧实现只认 7 条 ⇒
 *       **摔落/着火/龙息/石笋/冰冻/挤压/`generic` 全被护甲减免**；</li>
 *   <li>`#bypasses_enchantments`（`sonic_boom`）—— 旧实现用"穿甲就跳过保护"，
 *       于是**魔法/凋灵/摔落不吃保护附魔**（原版是吃的）；</li>
 *   <li>`#bypasses_resistance`（`generic_kill`/`out_of_world`）；</li>
 *   <li>`#is_fire` / `#is_projectile` / `#is_explosion` / `#is_fall` —— 决定哪个保护附魔生效。</li>
 * </ul>
 */
public final class TestDamageTags {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#80 伤害类型标签");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 护甲穿透：#bypasses_armor 19 条（项目有对应 source 的）全部为 true ──
        String[][] armorCases = {
                {"fall", "1"}, {"onFire", "1"}, {"generic", "1"}, {"dragon_breath", "1"},
                {"freeze", "1"}, {"stalagmite", "1"}, {"cramming", "1"}, {"magic", "1"},
                {"wither", "1"}, {"drown", "1"}, {"void", "1"}, {"suffocate", "1"},
                {"starve", "1"}, {"ender_pearl", "1"},
        };
        int aBad = 0;
        StringBuilder aDet = new StringBuilder();
        for (String[] c : armorCases) {
            boolean got = DamageTypes.bypassesArmor(c[0]);
            boolean want = "1".equals(c[1]);
            if (got != want) {
                aBad++;
                aDet.append(c[0]).append("=").append(got).append(" ");
            }
        }
        h.expect("★A 护甲穿透 14 条（摔落/着火/龙息/冰冻/石笋/挤压…原版全穿甲）不符 " + aBad
                + (aBad > 0 ? "：" + aDet : ""), aBad == 0);

        // ── B 反例：物理/爆炸/火焰不穿甲 ──
        int bBad = 0;
        StringBuilder bDet = new StringBuilder();
        for (String src : new String[]{"player", "mob", "arrow", "trident", "explosion",
                "lava", "inFire", "cactus", "sweetBerry", "lightning"}) {
            if (DamageTypes.bypassesArmor(src)) {
                bBad++;
                bDet.append(src).append(" ");
            }
        }
        h.expect("★B 反例 10 条（物理/爆炸/火焰/仙人掌**不**穿甲）误判 " + bBad
                + (bBad > 0 ? "：" + bDet : ""), bBad == 0);

        // ── C tag 规模自检（防导出/解析漂移）──
        h.expect("★C tag 规模：tag 数 " + DamageTypes.tagCount() + "（应 33）、"
                        + "bypasses_armor " + DamageTypes.tagSize("bypasses_armor") + "（应 19）、"
                        + "bypasses_enchantments " + DamageTypes.tagSize("bypasses_enchantments") + "（应 1）、"
                        + "bypasses_resistance " + DamageTypes.tagSize("bypasses_resistance") + "（应 2）",
                DamageTypes.tagCount() == 33
                        && DamageTypes.tagSize("bypasses_armor") == 19
                        && DamageTypes.tagSize("bypasses_enchantments") == 1
                        && DamageTypes.tagSize("bypasses_resistance") == 2);

        // ── D 端到端：穿全套钻石甲，摔落**不减免**、玩家攻击**减免** ──
        NetworkHandler p = h.player();
        int[] armorIds = {
                BlockManager.getItemIdByName("diamond_helmet"),
                BlockManager.getItemIdByName("diamond_chestplate"),
                BlockManager.getItemIdByName("diamond_leggings"),
                BlockManager.getItemIdByName("diamond_boots"),
        };
        for (int i = 0; i < 4; i++) {
            p.data.inventoryIds[5 + i] = armorIds[i];
            p.data.inventoryCounts[5 + i] = 1;
        }
        p.health = 20.0f;
        p.clearInvulnerability();
        p.damagePlayer(10.0f, "fall");
        float fallLoss = 20.0f - p.health;
        p.health = 20.0f;
        p.clearInvulnerability();
        p.damagePlayer(10.0f, "player");
        float hitLoss = 20.0f - p.health;
        // 清空护甲，避免影响后续用例
        for (int i = 0; i < 4; i++) {
            p.data.inventoryIds[5 + i] = 0;
            p.data.inventoryCounts[5 + i] = 0;
        }
        h.expect("★D 端到端（全套钻石甲）：摔落 10 点掉 " + String.format("%.2f", fallLoss)
                        + "（应 10.00，穿甲）；玩家攻击 10 点掉 " + String.format("%.2f", hitLoss)
                        + "（应 <10，护甲生效）",
                Math.abs(fallLoss - 10.0f) < 0.01f && hitLoss < 9.9f && hitLoss > 0.1f);

        // ── E is_fire / is_projectile / is_explosion / is_fall 定点 ──
        int eBad = 0;
        StringBuilder eDet = new StringBuilder();
        Object[][] eCases = {
                {"inFire", "is_fire", true}, {"onFire", "is_fire", true},
                {"lava", "is_fire", true}, {"fireball", "is_fire", true},
                {"player", "is_fire", false},
                {"arrow", "is_projectile", true}, {"trident", "is_projectile", true},
                {"fireball", "is_projectile", true}, {"player", "is_projectile", false},
                {"explosion", "is_explosion", true}, {"player", "is_explosion", false},
                {"fall", "is_fall", true}, {"ender_pearl", "is_fall", true},
                {"player", "is_fall", false},
        };
        for (Object[] c : eCases) {
            String src = (String) c[0];
            String tag = (String) c[1];
            boolean want = (Boolean) c[2];
            boolean got = DamageTypes.inTag(src, tag);
            if (got != want) {
                eBad++;
                if (eDet.length() < 200) eDet.append(src).append("@").append(tag).append("=").append(got).append(" ");
            }
        }
        h.expect("★E 分类标签 14 条（fireball 同时是 is_fire 与 is_projectile）不符 " + eBad
                + (eBad > 0 ? "：" + eDet : ""), eBad == 0);

        h.report("#80 伤害类型标签");
    }

    private TestDamageTags() { }
}
