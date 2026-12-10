package com.CharunCore.server.advancement;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.FileReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 物品标签索引：读 {@code json/minecraft/tags/item/*.json}，并把 {@code #tag} 嵌套展开。
 *
 * <p>为什么需要它：{@code inventory_changed} 的条件大量写成
 * {@code {"items": "#minecraft:stone_tool_materials"}}（story/mine_stone 就是）。
 * 若忽略 tag 条件，该成就"一进游戏就完成"—— 比不实现更糟。
 */
final class ItemTagIndex {

    /** tag 名（无命名空间）→ 直接或间接成员物品名（无命名空间）。 */
    private static final Map<String, Set<String>> TAGS = new HashMap<>();

    static {
        load();
    }

    private ItemTagIndex() {}

    /** {@code tag} 是否包含物品 {@code item}（两者都可带或不带 minecraft: 前缀）。 */
    static boolean inTag(String tag, String item) {
        Set<String> set = TAGS.get(strip(tag));
        return set != null && set.contains(strip(item));
    }

    static Set<String> members(String tag) {
        return TAGS.getOrDefault(strip(tag), Set.of());
    }

    private static String strip(String s) {
        if (s == null) return null;
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    private static void load() {
        File[] files = new File("json/minecraft/tags/item").listFiles(
            (d, n) -> n.endsWith(".json"));
        if (files == null) return;
        // 先收集原始条目（可能含 #嵌套），再反复展开直到收敛
        Map<String, List<String>> raw = new HashMap<>();
        for (File f : files) {
            String tag = f.getName().substring(0, f.getName().length() - 5);
            try (FileReader r = new FileReader(f)) {
                JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
                if (!root.has("values")) continue;
                List<String> vals = new ArrayList<>();
                for (JsonElement e : root.getAsJsonArray("values")) {
                    if (e.isJsonPrimitive()) vals.add(e.getAsString());
                    else if (e.isJsonObject() && e.getAsJsonObject().has("id")) {
                        vals.add(e.getAsJsonObject().get("id").getAsString());
                    }
                }
                raw.put(tag, vals);
            } catch (Exception ignored) {
                // 单个标签损坏不影响其它
            }
        }
        // 展开：BFS 收集所有非 # 成员
        for (String tag : raw.keySet()) {
            Set<String> out = new HashSet<>();
            Set<String> seenTags = new HashSet<>();
            Deque<String> queue = new ArrayDeque<>();
            queue.add(tag);
            while (!queue.isEmpty()) {
                String t = queue.poll();
                if (!seenTags.add(t)) continue;
                for (String v : raw.getOrDefault(t, List.of())) {
                    if (v.startsWith("#")) queue.add(strip(v.substring(1)));
                    else out.add(strip(v));
                }
            }
            TAGS.put(tag, out);
        }
    }

    /** 供调试/用例使用：已加载的标签数量。 */
    static int tagCount() {
        return TAGS.size();
    }

    static JsonArray unused(JsonArray a) {
        return a;
    }
}
