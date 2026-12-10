package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.BrewingSystem;

/**
 * #72 回归：**酿造配方与延长/增强变体**。
 *
 * <p>★★★ 旧实现的两个缺口：
 * <ol>
 *   <li><b>神龟药水（海龟壳）完全没接线</b> ⇒ 原版 13 种基础药水只做出 12 种
 *       （而 `POTION_NAME_TO_EFFECTS` 里早就写好了它的双效果串）；</li>
 *   <li><b>红石/荧石用 `×2` / `+1` 近似</b>，原版是**逐药水显式时长**：
 *       夜视 3600 → **9600**（不是 7200）、神龟 400 → **1200**（不是 800）。
 *       而且神龟是双效果串（`resistance|0|400,slowness|3|400`），
 *       旧 `applyModifier` 的 `p[2]` 解析会抛 `NumberFormatException`。</li>
 * </ol>
 */
public final class TestBrewing {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        h.section("#72 酿造配方 / 延长增强变体");

        // ── A 13 种基础材料全部能从粗制药水酿出 ──
        Object[][] base = {
                {"golden_carrot", "night_vision"}, {"spider_eye", "poison"},
                {"pufferfish", "water_breathing"}, {"sugar", "speed"},
                {"blaze_powder", "fire_resistance"}, {"magma_cream", "fire_resistance"},
                {"ghast_tear", "regeneration"}, {"fermented_spider_eye", "weakness"},
                {"phantom_membrane", "slow_falling"}, {"rabbit_foot", "jump_boost"},
                {"glistering_melon_slice", "instant_health"}, {"turtle_helmet", "resistance"},
        };
        int bad = 0;
        StringBuilder bm = new StringBuilder();
        for (Object[] row : base) {
            String ing = (String) row[0], wantEffect = (String) row[1];
            boolean can = BrewingSystem.canBrew("awkward_potion", ing, null);
            String eff = BrewingSystem.resolveBrewEffect("awkward_potion", ing, null);
            boolean ok = can && eff != null && eff.startsWith(wantEffect + "|");
            if (!ok) {
                bad++;
                if (bm.length() < 240) bm.append(ing).append("→").append(eff).append("; ");
            }
        }
        h.expect("★A 粗制药水 + " + base.length + " 种基础材料全部可酿且效果正确（不符 " + bad
                + (bad > 0 ? "：" + bm : "") + "）", bad == 0);

        // ── B 神龟药水是**双效果**（抗性提升 + 缓慢 III）──
        String turtle = BrewingSystem.resolveBrewEffect("awkward_potion", "turtle_helmet", null);
        h.expect("★B 海龟壳 → 神龟药水双效果（实测 " + turtle + "）",
                "resistance|0|400,slowness|3|400".equals(turtle));

        // ── C 神龟 + 红石 → 两段都延长到 1200（原版 long_turtle_master），且不抛异常 ──
        String longTurtle = null;
        try {
            longTurtle = BrewingSystem.resolveBrewEffect("potion", "redstone", turtle);
        } catch (Throwable t) {
            longTurtle = "抛异常:" + t.getClass().getSimpleName();
        }
        h.expect("★C 神龟 + 红石 → resistance|0|1200,slowness|3|1200（实测 " + longTurtle
                        + "；旧实现会抛 NumberFormatException）",
                "resistance|0|1200,slowness|3|1200".equals(longTurtle));

        // ── D 神龟 + 荧石 → 抗性提升 I、缓慢 III，各 400 ──
        String strongTurtle = BrewingSystem.resolveBrewEffect("potion", "glowstone_dust", turtle);
        h.expect("★D 神龟 + 荧石 → resistance|1|400,slowness|3|400（实测 " + strongTurtle + "）",
                "resistance|1|400,slowness|3|400".equals(strongTurtle));

        // ── E 神龟 + 发酵蛛眼：原版**没有**这条配方 ⇒ 不可酿 ──
        boolean turtleFerment = BrewingSystem.canBrew("potion", "fermented_spider_eye", turtle);
        h.expect("★E 神龟 + 发酵蛛眼**不可酿**（原版无此配方），实测 canBrew=" + turtleFerment,
                !turtleFerment);

        // ── F 单效果延长用**显式变体**：夜视 3600 → 9600（不是 ×2 的 7200）──
        String longNv = BrewingSystem.resolveBrewEffect("potion", "redstone", "night_vision|0|3600");
        h.expect("★F 夜视 + 红石 → 9600 刻（实测 " + longNv + "；旧实现 ×2 会给 7200）",
                "night_vision|0|9600".equals(longNv));
        String strongSwift = BrewingSystem.resolveBrewEffect("potion", "glowstone_dust", "speed|0|3600");
        h.expect("★G 迅捷 + 荧石 → speed|1|1800（原版 strong_swiftness 是 1800 不是 3600），实测 "
                + strongSwift, "speed|1|1800".equals(strongSwift));

        // ── H 反转仍正确（发酵蛛眼：夜视→隐身、治疗→伤害、其余→虚弱）──
        h.expect("★H1 夜视 + 发酵蛛眼 → 隐身",
                "invisibility|0|3600".equals(BrewingSystem.resolveBrewEffect(
                        "potion", "fermented_spider_eye", "night_vision|0|3600")));
        // ★ 旧版 H2 写的是"迅捷 + 发酵蛛眼 → 虚弱"——那是**基于旧错误规则**的断言，
        //   原版真值（`block/vanilla_brewing.txt`）是 `swiftness + fermented_spider_eye → slowness`。
        //   这里改测另一条显式变体：中毒 + 红石 → long_poison（1800 刻）。
        h.expect("★H2 中毒 + 红石 → poison|0|1800（long_poison）",
                "poison|0|1800".equals(BrewingSystem.resolveBrewEffect(
                        "potion", "redstone", "poison|0|900")));

        // ── I 水瓶 + 发酵蛛眼 → 虚弱（原版 46 条配方之一，旧实现只认粗制药水）──
        h.expect("★I 水瓶 + 发酵蛛眼 → weakness|0|1800（实测 "
                        + BrewingSystem.resolveBrewEffect("water_bottle", "fermented_spider_eye", null) + "）",
                "weakness|0|1800".equals(BrewingSystem.resolveBrewEffect(
                        "water_bottle", "fermented_spider_eye", null))
                        && BrewingSystem.canBrew("potion", "fermented_spider_eye", null));

        // ── J/K 反转是**逐药水显式**：跳跃/迅捷 → **缓慢**（旧实现一律给"虚弱"）──
        h.expect("★J 迅捷 + 发酵蛛眼 → slowness|0|1800（实测 "
                        + BrewingSystem.resolveBrewEffect("potion", "fermented_spider_eye", "speed|0|3600")
                        + "；旧实现给 weakness）",
                "slowness|0|1800".equals(BrewingSystem.resolveBrewEffect(
                        "potion", "fermented_spider_eye", "speed|0|3600")));
        h.expect("★K 跳跃 + 发酵蛛眼 → slowness|0|1800（实测 "
                        + BrewingSystem.resolveBrewEffect("potion", "fermented_spider_eye", "jump_boost|0|3600") + "）",
                "slowness|0|1800".equals(BrewingSystem.resolveBrewEffect(
                        "potion", "fermented_spider_eye", "jump_boost|0|3600")));

        // ── L 中毒 → 伤害（原版 harming = instant_damage）──
        h.expect("★L 中毒 + 发酵蛛眼 → instant_damage|0|1（实测 "
                        + BrewingSystem.resolveBrewEffect("potion", "fermented_spider_eye", "poison|0|900") + "）",
                "instant_damage|0|1".equals(BrewingSystem.resolveBrewEffect(
                        "potion", "fermented_spider_eye", "poison|0|900")));

        // ── M/N/O 原版**没有**反转配方的药水 ⇒ 不可酿（旧实现全给"虚弱"）──
        int bogus = 0;
        StringBuilder bb = new StringBuilder();
        for (String eff : new String[]{"fire_resistance|0|3600", "strength|0|3600", "regeneration|0|900"}) {
            String r = BrewingSystem.resolveBrewEffect("potion", "fermented_spider_eye", eff);
            boolean can = BrewingSystem.canBrew("potion", "fermented_spider_eye", eff);
            if (r != null || can) {
                bogus++;
                if (bb.length() < 200) bb.append(eff).append("→").append(r).append("; ");
            }
        }
        h.expect("★M 抗火/力量/再生 + 发酵蛛眼**不可酿**（原版无配方），误判 " + bogus
                + (bogus > 0 ? "：" + bb : ""), bogus == 0);

        h.report("#72 酿造配方 / 延长增强变体");
        FarmHarness.teardownAll();
    }

    private TestBrewing() {}
}
