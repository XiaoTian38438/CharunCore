package com.CharunCore.server.world;

import com.CharunCore.server.utils.BlockManager;

import java.util.HashMap;
import java.util.Map;

public class BrewingSystem {

    public static boolean isBottle(int itemId) {
        if (itemId <= 0) return false;
        String n = BlockManager.itemIdToName(itemId);
        // #12 修复: 本服药水物品统一为 "potion"(效果存 inventoryPotion 字符串)。
        // 玩家放入的水瓶/粗制药水/成品药水 id 都是 potion -> 必须视为瓶子,
        // 曾只认 water_bottle/awkward_potion 等 -> 水瓶放进去 isBottle=false -> 无法酿造。
        return n != null && (n.equals("potion") || n.equals("water_bottle") || n.equals("awkward_potion")
                || n.equals("splash_potion") || n.equals("lingering_potion") || n.equals("glass_bottle"));
    }

    public static boolean isFuel(String itemName) {
        return "blaze_powder".equals(itemName);
    }

    /**
     * 基础酿造配方: 瓶子 + 材料 → 结果瓶子名。
     * 注意: 本服物品槽不序列化 NBT, 故药水类型在客户端无法区分 (均为 potion 物品);
     * 此处按名称计算, 若结果名无法解析为物品 id 则回退为原瓶子。
     */
    /** 【#72 红测开关】复现旧行为：无海龟壳配方 + 延长/增强用 ×2/+1 近似。 */
    // MARK_BREW_LEGACY
    private static final boolean LEGACY = Boolean.getBoolean("charun.legacyBrewing");

    private static final Map<String, String> BASE = new HashMap<>();
    static {
        // #12 修复: 玩家放入的水瓶在物品栏是 "potion"(效果为 null), 等价原版 water_bottle。
        BASE.put("potion+nether_wart", "awkward_potion");
        BASE.put("water_bottle+nether_wart", "awkward_potion");
        BASE.put("awkward_potion+golden_carrot", "potion");        // 夜视
        BASE.put("awkward_potion+spider_eye", "potion");           // 中毒
        BASE.put("awkward_potion+pufferfish", "potion");          // 水下呼吸
        BASE.put("awkward_potion+sugar", "potion");               // 迅捷
        BASE.put("awkward_potion+blaze_powder", "potion");        // 力量
        BASE.put("awkward_potion+magma_cream", "potion");         // 抗火(原版两种材料均可)
        BASE.put("awkward_potion+ghast_tear", "potion");          // 再生
        BASE.put("awkward_potion+fermented_spider_eye", "potion");// 虚弱
        BASE.put("awkward_potion+phantom_membrane", "potion");    // 缓降
        BASE.put("awkward_potion+rabbit_foot", "potion");         // 跳跃
        BASE.put("awkward_potion+glistering_melon_slice", "potion"); // 治疗
        BASE.put("potion+fermented_spider_eye", "potion");        // 反转(治疗→伤害/夜视→隐身/其余→虚弱)
        BASE.put("potion+redstone", "potion");                    // 延长
        BASE.put("potion+glowstone_dust", "potion");              // 增强
        BASE.put("potion+gunpowder", "splash_potion");            // 喷溅
        BASE.put("splash_potion+dragon_breath", "lingering_potion");
    }

    /** #12 水瓶/粗制等价: 物品栏 "potion" 且为水或粗制时还原内部瓶型。 */
    private static String normalizeBottle(String bottleName, String currentEffect) {
        if (bottleName == null) return null;
        String b = bottleName.startsWith("minecraft:") ? bottleName.substring(10) : bottleName;
        if ("potion".equals(b)) {
            if (currentEffect == null || currentEffect.isEmpty()
                    || "water".equals(currentEffect) || "water_bottle".equals(currentEffect)) {
                return "water_bottle";
            }
            if ("awkward".equals(currentEffect) || "awkward_potion".equals(currentEffect)) {
                return "awkward_potion";
            }
        }
        return b;
    }

    /** 把 Named 药水（如末地船 "strong_healing"）及无效果基础瓶型规范化，避免 modifyOne 越界崩溃。 */
    private static String normalizeEffect(String currentEffect) {
        if (currentEffect == null || currentEffect.isEmpty()) return null;
        String s = currentEffect.startsWith("minecraft:") ? currentEffect.substring(10) : currentEffect;
        if ("water".equals(s) || "water_bottle".equals(s) || "mundane".equals(s)
                || "thick".equals(s) || "awkward".equals(s) || "awkward_potion".equals(s)) {
            return null;
        }
        if (!s.contains("|")) {
            return com.CharunCore.server.network.NetworkHandler.potionEffectsOfName(s);
        }
        return s;
    }

    public static String getBrewResult(String bottleName, String ingredientName) {
        if (bottleName == null || ingredientName == null) return null;
        String key = bottleName + "+" + ingredientName;
        return BASE.get(key);
    }

    public static String getBrewResult(String bottleName, String ingredientName, String currentEffect) {
        return getBrewResult(normalizeBottle(bottleName, currentEffect), ingredientName);
    }

    /**
     * 判断瓶子 + 材料是否可酿造 (对齐 PotionBrewing.hasMix)。
     * 修饰型酿造 (红石延长/荧石增强/发酵蛛眼反转) 结果瓶名不变, 仅效果字符串变化,
     * 故除比较瓶名外, 还需检查 resolveBrewEffect 是否产生新的效果字符串。
     */
    public static boolean canBrew(String bottleName, String ingredientName, String currentEffect) {
        if (bottleName == null || ingredientName == null) return false;
        String nb = normalizeBottle(bottleName, currentEffect);   // #12 水瓶(potion,无效果)->water_bottle
        String res = getBrewResult(nb, ingredientName);
        if (res != null && !res.equals(nb)) return true;          // 瓶名变化 (基础转化/喷溅/滞留)
        String normEff = normalizeEffect(currentEffect);
        String eff = resolveBrewEffect(nb, ingredientName, normEff);
        return eff != null && !eff.equals(normEff);               // 瓶名不变但效果变化 (修饰酿造)
    }

    /**
     * 由 "瓶子 + 材料" 计算该瓶子最终携带的药水效果字符串 "效果名|等级|持续刻"。
     * 仅在瓶子当前无效果(水/粗制药水)时作为基础效果; 已有基础效果时由 applyModifier 处理修饰。
     * 返回 null 表示该步骤不赋予效果(如 水+地狱疣→粗制药水)。
     */
    private static String baseEffect(String bottleName, String ingredientName) {
        // MARK_BREW_INVERT
        // ★【#73】原版 `PotionBrewing` 有 `water + fermented_spider_eye → weakness`（46 条配方之一），
        //   旧实现只处理"粗制药水"分支 ⇒ 水瓶直接丢发酵蛛眼酿不出东西。
        //   （另两条水瓶配方 `+glowstone → thick` / `+redstone → mundane` 产出的药水**没有任何效果**，
        //     项目用效果串表示药水，无法表达，记作结构性缺口。）
        // MARK_LEGACY_INVERT
        if ("water_bottle".equals(bottleName)) {
            if (!LEGACY && "fermented_spider_eye".equals(ingredientName)) return "weakness|0|1800";
            return null;
        }
        if (!"awkward_potion".equals(bottleName)) return null;
        // 持续时间对齐原版默认值: poison/regeneration 0:45(900), slow_falling 1:30(1800)
        return switch (ingredientName) {
            case "golden_carrot" -> "night_vision|0|3600";
            case "spider_eye" -> "poison|0|900";
            case "pufferfish" -> "water_breathing|0|3600";
            case "sugar" -> "speed|0|3600";
            case "blaze_powder", "magma_cream" -> "fire_resistance|0|3600";
            case "ghast_tear" -> "regeneration|0|900";
            case "fermented_spider_eye" -> "weakness|0|1800";
            case "phantom_membrane" -> "slow_falling|0|1800";
            case "rabbit_foot" -> "jump_boost|0|3600";
            case "glistering_melon_slice" -> "instant_health|0|1";
            // MARK_TURTLE
            // ★【#72】海龟壳 → 神龟药水（**双效果**：抗性提升 + 缓慢 III，各 20 秒）。
            //   旧实现没有这一条 ⇒ 原版 13 种基础药水只做出 12 种，**神龟药水根本酿不出来**
            //   （而 `NetworkHandler.POTION_NAME_TO_EFFECTS` 里早就写好了它的效果串）。
            case "turtle_helmet" -> LEGACY ? null : "resistance|0|400,slowness|3|400";
            default -> null;
        };
    }

    /**
     * 对已有基础效果字符串施加修饰材料(红石延长/荧石增强/发酵蛛眼反转)。
     * 红石: 持续刻 ×2 (上限 9600)。荧石: 等级 +1。发酵蛛眼: 夜视→隐身, 其余→虚弱。
     * 火药/龙息: 仅改变物品名(喷溅/滞留), 效果字符串不变。
     */
    private static String applyModifier(String eff, String ingredientName) {
        if (eff == null) return null;
        // MARK_BREW_VARIANT
        // ★【#72】延长/增强优先查原版**逐药水显式变体**（`long_`/`strong_`），
        //   查不到才回退"×2 / +1"近似。旧实现对夜视给出 7200（原版 9600）、
        //   对神龟给出 800（原版 1200），而且神龟是双效果串会直接抛 NumberFormatException。
        if (!LEGACY && ("redstone".equals(ingredientName) || "glowstone_dust".equals(ingredientName))) {
            String prefix = "redstone".equals(ingredientName) ? "long_" : "strong_";
            String variant = com.CharunCore.server.network.NetworkHandler
                    .potionVariantEffects(eff, prefix);
            if (variant != null) return variant;
        }
        String[] parts = eff.split(",");
        if (parts.length > 1) {
            // ★【#72】多效果药水（目前只有 `turtle_master` 系列：抗性提升 + 缓慢）。
            //   旧实现直接 `p[2]` 取时长 ⇒ 遇到 `"400,slowness|3|400"` 会
            //   `NumberFormatException`（因为当时根本酿不出神龟药水，所以没暴露）。
            //   原版也没有"神龟 + 发酵蛛眼"的配方 ⇒ 直接判不可酿。
            if ("fermented_spider_eye".equals(ingredientName)) return null;
            StringBuilder sb = new StringBuilder();
            for (String part : parts) {
                String mod = modifyOne(part, ingredientName);
                if (mod == null) return null;
                if (sb.length() > 0) sb.append(',');
                sb.append(mod);
            }
            return sb.toString();
        }
        return modifyOne(eff, ingredientName);
    }

    /** 单条 `效果|等级|时长` 的修饰（红石延长 / 荧石增强 / 发酵蛛眼反转）。 */
    private static String modifyOne(String eff, String ingredientName) {
        if (eff == null) return null;
        if (!"redstone".equals(ingredientName) && !"glowstone_dust".equals(ingredientName)
                && !"fermented_spider_eye".equals(ingredientName)) {
            return eff;
        }
        String[] p = eff.split("\\|");
        if (p.length < 3) return null;
        String name = p[0];
        int amp, dur;
        try {
            amp = Integer.parseInt(p[1]);
            dur = Integer.parseInt(p[2]);
        } catch (NumberFormatException e) {
            return null;
        }
        return switch (ingredientName) {
            case "redstone" -> name + "|" + amp + "|" + Math.min(9600, dur * 2);
            case "glowstone_dust" -> name + "|" + Math.min(255, amp + 1) + "|" + dur;
            case "fermented_spider_eye" -> {
                // ★★【#73】原版反转是**逐药水显式**的（`PotionBrewing` 46 条配方里的 12 条），
                //   不是"其余一律虚弱"。旧实现把 `leaping`/`swiftness` 反成虚弱（原版是**缓慢**）、
                //   把 `fire_resistance`/`strength`/`regeneration` 反成虚弱（原版**没有配方，不可酿**）。
                //   真值：`block/vanilla_brewing.txt`。
                if ("night_vision".equals(name)) yield "invisibility|0|3600";
                if ("instant_health".equals(name)) yield "instant_damage|0|1";
                if (LEGACY) yield "weakness|0|1800";      // 旧规则：其余一律虚弱
                if ("poison".equals(name)) yield "instant_damage|" + (amp > 0 ? 1 : 0) + "|1";
                if ("speed".equals(name) || "jump_boost".equals(name)) yield "slowness|0|1800";
                yield null;   // 原版无反转配方 ⇒ 不可酿
            }
            default -> eff;
        };
    }

    /** 计算酿造完成后瓶子应携带的效果字符串(供 ContainerStore 写入 potionType)。 */
    public static String resolveBrewEffect(String bottleName, String ingredientName, String currentEffect) {
        if (bottleName == null || ingredientName == null) return null;
        String nb = normalizeBottle(bottleName, currentEffect);
        String normEff = normalizeEffect(currentEffect);
        if (normEff != null) return applyModifier(normEff, ingredientName);
        return baseEffect(nb, ingredientName);
    }
}
