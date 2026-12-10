package com.CharunCore.server.worldgen.structure2;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 附魔表（`json/1.21.11/enchantments.json`，43 项）：供战利品表的
 * `enchant_randomly` / `enchant_with_levels` / `set_enchantments` 使用。
 *
 * <p>★★★ 字段来源（PrismarineJS 导出，与原版 `Enchantments` 注册顺序一致）：
 * {@code name / maxLevel / weight / treasureOnly / curse / exclude / category}。
 *
 * <p>★★ 本类**只做"随机抽一个附魔"的近似**，不实现原版 `EnchantmentHelper.selectEnchantment`
 * 的完整成本模型（那需要逐级 `enchantment.getMinCost(level)` 与书架加成）。
 * 对**战利品**来说可观察差异只有"附了哪些魔"，不影响物品是否可用；
 * 精确复现需要原版随机流，属后续单独一项。
 */
public final class Enchantments {

    /** 一条附魔定义。 */
    public static final class Def {
        public final String name;
        public final int maxLevel;
        public final int weight;
        public final boolean treasureOnly;
        public final boolean curse;
        public final List<String> exclude;

        Def(String name, int maxLevel, int weight, boolean treasureOnly, boolean curse,
            List<String> exclude) {
            this.name = name;
            this.maxLevel = maxLevel;
            this.weight = weight;
            this.treasureOnly = treasureOnly;
            this.curse = curse;
            this.exclude = exclude;
        }
    }

    private static List<Def> ALL = null;

    private Enchantments() {}

    /** 惰性加载；失败返回空表（调用方回退"不附魔"）。 */
    public static synchronized List<Def> all() {
        if (ALL != null) return ALL;
        List<Def> out = new ArrayList<>();
        File f = new File("json/1.21.11/enchantments.json");
        if (!f.isFile()) f = new File("../json/1.21.11/enchantments.json");
        if (!f.isFile()) {
            ALL = out;
            return ALL;
        }
        try (InputStreamReader r = new InputStreamReader(Files.newInputStream(f.toPath()),
                StandardCharsets.UTF_8)) {
            JsonArray arr = JsonParser.parseReader(r).getAsJsonArray();
            for (JsonElement el : arr) {
                JsonObject o = el.getAsJsonObject();
                String name = o.get("name").getAsString();
                int maxLevel = o.has("maxLevel") ? o.get("maxLevel").getAsInt() : 1;
                int weight = o.has("weight") ? o.get("weight").getAsInt() : 1;
                boolean treasure = o.has("treasureOnly") && o.get("treasureOnly").getAsBoolean();
                boolean curse = o.has("curse") && o.get("curse").getAsBoolean();
                List<String> exclude = new ArrayList<>();
                if (o.has("exclude") && o.get("exclude").isJsonArray()) {
                    for (JsonElement ex : o.getAsJsonArray("exclude")) exclude.add(ex.getAsString());
                }
                out.add(new Def(name, maxLevel, Math.max(1, weight), treasure, curse, exclude));
            }
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 enchantments.json: " + e.getMessage());
            out.clear();
        }
        ALL = out;
        return ALL;
    }

    /**
     * 按 weight 加权挑一个附魔（原版 `EnchantRandomlyFunction` 用 `Enchantment.getWeight()`）。
     *
     * @param rng     随机源
     * @param allow   **白名单**（null = 全部）；由 `options` 的 tag / 名字 / 数组展开而来
     * @param exclude 已选中的附魔名（这些及其 `exclude` 列表里的都要跳过）
     */
    // MARK_TAG_SUPPORT
    public static Def pick(Random rng, List<String> allow, List<String> exclude) {
        List<Def> pool = new ArrayList<>();
        int total = 0;
        for (Def d : all()) {
            if (allow != null && !allow.contains(d.name)) continue;
            if (conflicts(d, exclude)) continue;
            pool.add(d);
            total += d.weight;
        }
        if (pool.isEmpty() || total <= 0) return null;
        int roll = rng.nextInt(total);
        int acc = 0;
        for (Def d : pool) {
            acc += d.weight;
            if (roll < acc) return d;
        }
        return pool.get(pool.size() - 1);
    }

    /** 原版 `exclude` 是**双向**的：A 排除 B ⇒ 有 A 就不能有 B，有 B 也不能有 A。 */
    private static boolean conflicts(Def d, List<String> chosen) {
        for (String c : chosen) {
            if (c.equals(d.name)) return true;
            if (d.exclude.contains(c)) return true;
            for (Def other : all()) {
                if (other.name.equals(c) && other.exclude.contains(d.name)) return true;
            }
        }
        return false;
    }

    /**
     * 展开附魔 tag（`json/minecraft/tags/enchantment/<name>.json`）。
     * ★ `values` 里可能有 `#other_tag` 嵌套，递归展开并防环（深度上限 4）。
     */
    public static List<String> tag(String name) {
        List<String> out = new ArrayList<>();
        expandTag(strip(name), out, 0);
        return out;
    }

    private static void expandTag(String name, List<String> out, int depth) {
        if (depth > 4) return;
        File f = new File("json/minecraft/tags/enchantment/" + name + ".json");
        if (!f.isFile()) f = new File("../json/minecraft/tags/enchantment/" + name + ".json");
        if (!f.isFile()) return;
        try (InputStreamReader r = new InputStreamReader(Files.newInputStream(f.toPath()),
                StandardCharsets.UTF_8)) {
            JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
            if (!o.has("values")) return;
            for (JsonElement el : o.getAsJsonArray("values")) {
                String v = el.getAsString();
                if (v.startsWith("#")) {
                    expandTag(strip(v.substring(1)), out, depth + 1);
                } else {
                    String bare = strip(v);
                    if (!out.contains(bare)) out.add(bare);
                }
            }
        } catch (Exception ignored) {
            // tag 读不出来就当空表（调用方会退回"全部附魔"）
        }
    }

    private static String strip(String s) {
        if (s == null) return "";
        return s.startsWith("minecraft:") ? s.substring("minecraft:".length()) : s;
    }

    public static int maxLevel(String name) {
        for (Def d : all()) if (d.name.equals(name)) return d.maxLevel;
        return 1;
    }
}
