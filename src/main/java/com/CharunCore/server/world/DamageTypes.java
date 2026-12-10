package com.CharunCore.server.world;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 原版**伤害类型标签**（`json/minecraft/tags/damage_type/*.json`，33 个 tag）。
 *
 * <p>★★★【#80】原版伤害减免链的每一步都由**标签**决定，不是按来源字符串硬编码：
 * <ul>
 *   <li>`#minecraft:bypasses_armor`（**19** 条）—— 命中则**跳过护甲**；</li>
 *   <li>`#minecraft:bypasses_enchantments`（`sonic_boom`）—— 跳过保护附魔；</li>
 *   <li>`#minecraft:bypasses_resistance`（`generic_kill`/`out_of_world`）—— 跳过抗性提升；</li>
 *   <li>`#minecraft:is_fire` / `is_projectile` / `is_explosion` / `is_fall` —— 决定哪个保护附魔生效。</li>
 * </ul>
 *
 * <p>项目原来把 `bypasses_armor` 写成 7 个字符串的 switch，于是
 * **摔落（`fall`）、着火（`on_fire`）、龙息（`dragon_breath`）、石笋、冰冻、挤压** 全部被护甲减免
 * —— 穿全套钻石甲从 30 格摔下来只掉一半血。
 */
public final class DamageTypes {

    private DamageTypes() { }

    /** 红测开关：回退到硬编码的 7 条。 */
    private static final boolean LEGACY = Boolean.getBoolean("charun.legacyDamageTags")
            // 【#83】收尾四项（盾牌黑名单/无敌帧/女巫/饥饿）共用同一个红测开关
            || Boolean.getBoolean("charun.legacyCombatFinish");

    /**
     * 项目内部伤害来源字符串 → 原版 `damage_type` id。
     * ★ 项目没有完整的 damage_type 体系，这里做**显式映射**（不猜）。
     */
    private static final Map<String, String> SRC = new HashMap<>();
    static {
        SRC.put("player", "player_attack");
        SRC.put("mob", "mob_attack");
        SRC.put("dragon", "mob_attack");
        SRC.put("generic", "generic");
        SRC.put("plugin", "generic");
        SRC.put("magic", "magic");
        SRC.put("wither", "wither");
        SRC.put("witherRose", "wither");
        SRC.put("void", "out_of_world");
        SRC.put("starve", "starve");
        SRC.put("suffocate", "in_wall");
        SRC.put("drown", "drown");
        SRC.put("ender_pearl", "ender_pearl");
        SRC.put("fall", "fall");
        SRC.put("onFire", "on_fire");
        SRC.put("inFire", "in_fire");
        SRC.put("lava", "lava");
        SRC.put("fireball", "fireball");
        SRC.put("explosion", "explosion");
        SRC.put("arrow", "arrow");
        SRC.put("trident", "trident");
        SRC.put("lightning", "lightning_bolt");
        SRC.put("cactus", "cactus");
        SRC.put("sweetBerry", "sweet_berry_bush");
        SRC.put("dragon_breath", "dragon_breath");
        SRC.put("freeze", "freeze");
        SRC.put("stalagmite", "stalagmite");
        SRC.put("cramming", "cramming");
        SRC.put("sonic_boom", "sonic_boom");
        SRC.put("thorns", "thorns");
        SRC.put("wind_charge", "wind_charge");
        SRC.put("firework", "fireworks");
    }

    /** tag 名 → 成员集合（已展开嵌套 `#tag`）。 */
    private static Map<String, Set<String>> TAGS = null;

    private static Map<String, Set<String>> tags() {
        if (TAGS != null) return TAGS;
        Map<String, Set<String>> m = new HashMap<>();
        File dir = new File("json/minecraft/tags/damage_type");
        if (!dir.isDirectory()) dir = new File("../json/minecraft/tags/damage_type");
        if (!dir.isDirectory()) {
            TAGS = m;
            return TAGS;
        }
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        if (files == null) {
            TAGS = m;
            return TAGS;
        }
        for (File f : files) {
            String name = f.getName().substring(0, f.getName().length() - 5);
            Set<String> out = new HashSet<>();
            expand(name, out, 0);
            m.put(name, out);
        }
        TAGS = m;
        return TAGS;
    }

    /** 展开单个 tag 文件；`values` 里的 `#other` 递归（深度上限 4）。 */
    private static void expand(String name, Set<String> out, int depth) {
        if (depth > 4) return;
        File f = new File("json/minecraft/tags/damage_type/" + name + ".json");
        if (!f.isFile()) f = new File("../json/minecraft/tags/damage_type/" + name + ".json");
        if (!f.isFile()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String ln;
            while ((ln = r.readLine()) != null) sb.append(ln);
            com.google.gson.JsonObject o =
                    com.google.gson.JsonParser.parseString(sb.toString()).getAsJsonObject();
            if (!o.has("values")) return;
            for (com.google.gson.JsonElement el : o.getAsJsonArray("values")) {
                String v = el.getAsString();
                if (v.startsWith("#")) {
                    expand(strip(v.substring(1)), out, depth + 1);
                } else {
                    out.add(strip(v));
                }
            }
        } catch (Exception ignored) {
            // tag 读不出来就当空表
        }
    }

    private static String strip(String s) {
        if (s == null) return "";
        return s.startsWith("minecraft:") ? s.substring("minecraft:".length()) : s;
    }

    /** 项目来源字符串 → 原版 damage_type id（未知则原样返回）。 */
    public static String vanillaId(String source) {
        if (source == null) return "";
        String v = SRC.get(source);
        return v != null ? v : strip(source);
    }

    /** 某来源是否属于某个伤害类型 tag。 */
    public static boolean inTag(String source, String tag) {
        if (LEGACY) return false;
        String id = vanillaId(source);
        Set<String> set = tags().get(tag);
        return set != null && set.contains(id);
    }

    /** 护甲是否**完全无效**（原版 `#bypasses_armor`，19 条）。 */
    public static boolean bypassesArmor(String source) {
        if (LEGACY) return legacyBypassesArmor(source);
        return inTag(source, "bypasses_armor");
    }

    /** 保护附魔是否无效（原版 `#bypasses_enchantments`）。 */
    public static boolean bypassesEnchantments(String source) {
        if (LEGACY) return "void".equals(source);
        return inTag(source, "bypasses_enchantments");
    }

    /** 抗性提升是否无效（原版 `#bypasses_resistance`）。 */
    public static boolean bypassesResistance(String source) {
        if (LEGACY) return "void".equals(source);
        return inTag(source, "bypasses_resistance");
    }

    public static boolean isFire(String source) {
        if (LEGACY) {
            return "lava".equals(source) || "fire".equals(source) || "onFire".equals(source);
        }
        return inTag(source, "is_fire");
    }

    public static boolean isProjectile(String source) {
        if (LEGACY) {
            return switch (source == null ? "" : source) {
                case "projectile", "arrow", "trident", "fireball", "firework" -> true;
                default -> false;
            };
        }
        return inTag(source, "is_projectile");
    }

    public static boolean isExplosion(String source) {
        if (LEGACY) return "explosion".equals(source);
        return inTag(source, "is_explosion");
    }

    public static boolean isFall(String source) {
        if (LEGACY) return "fall".equals(source);
        return inTag(source, "is_fall");
    }

    /** 盾牌是否**挡不住**（原版 `#bypasses_shield`，10 条：岩浆/火/仙人掌/铁砧/落石…）。 */
    public static boolean bypassesShield(String source) {
        if (LEGACY) return false;
        return inTag(source, "bypasses_shield");
    }

    /** 无敌帧是否**无效**（原版 `#bypasses_invulnerability`：`generic_kill`/`out_of_world`）。 */
    public static boolean bypassesInvulnerability(String source) {
        if (LEGACY) return false;   // 旧实现里根本没有"穿透无敌帧"的概念
        return inTag(source, "bypasses_invulnerability");
    }

    /** 女巫对这些伤害**只吃 15%**（原版 `#witch_resistant_to`：`magic`/`indirect_magic`/`sonic_boom`/`thorns`）。 */
    public static boolean isWitchResistant(String source) {
        if (LEGACY) return false;
        return inTag(source, "witch_resistant_to");
    }

    /** 【#83】该伤害类型让玩家消耗的饥饿值（`damage_type` 的 `exhaustion` 字段，31 个为 0.1）。 */
    private static final Map<String, Float> EXHAUSTION = new HashMap<>();

    public static float exhaustion(String source) {
        if (LEGACY) return 0f;
        String id = vanillaId(source);
        if (EXHAUSTION.containsKey(id)) return EXHAUSTION.get(id);
        float v = 0f;
        File f = new File("json/minecraft/damage_type/" + id + ".json");
        if (!f.isFile()) f = new File("../json/minecraft/damage_type/" + id + ".json");
        if (f.isFile()) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String ln;
                while ((ln = r.readLine()) != null) sb.append(ln);
                com.google.gson.JsonObject o =
                        com.google.gson.JsonParser.parseString(sb.toString()).getAsJsonObject();
                if (o.has("exhaustion")) v = o.get("exhaustion").getAsFloat();
            } catch (Exception ignored) {
                // 读不出来按 0
            }
        }
        EXHAUSTION.put(id, v);
        return v;
    }

    /** 旧实现：7 条硬编码（仅回退/红测用）。 */
    private static boolean legacyBypassesArmor(String source) {
        if (source == null) return false;
        return switch (source) {
            case "void", "starve", "magic", "wither", "ender_pearl", "suffocate", "drown" -> true;
            default -> false;
        };
    }

    /** 已加载的 tag 数（诊断/测试用）。 */
    public static int tagCount() {
        return tags().size();
    }

    /** 某 tag 的成员数（诊断/测试用）。 */
    public static int tagSize(String tag) {
        Set<String> s = tags().get(tag);
        return s == null ? -1 : s.size();
    }
}
