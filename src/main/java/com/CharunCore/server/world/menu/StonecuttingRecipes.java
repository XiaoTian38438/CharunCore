package com.CharunCore.server.world.menu;

import com.CharunCore.server.utils.BlockManager;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 【#64】切石机配方：从 {@code json/minecraft/recipe/**} 的 {@code minecraft:stonecutting}
 * 逐条加载（原版共 **254** 条），保留**产出数量**。
 *
 * <p>★★★ 旧实现是 {@code MenuUtil.stonecutterResults} 里一个手写 switch，两个硬伤：
 * <ol>
 *   <li><b>产出数量恒为 1</b>：{@code StonecutterMenu} 直接写 {@code sd.slots[3] = 1}，
 *       而原版 254 条里有 **115 条不是 1**（2 个 67 条、4 个 32 条、8 个 8 条）
 *       ⇒ 切台阶少给一半、切墙/砖少给 3/7 份；</li>
 *   <li><b>候选表手写</b>，只有几十个方块，大量可切方块（tuff 家族、deepslate 变种、
 *       copper 家族…）切不出东西。</li>
 * </ol>
 *
 * <p>数据来源是**项目自带的原版数据目录**（与 {@code AdvancementLoader} 同一套），
 * 不需要 jar。开关 {@code -Dcharun.legacyStonecutting=true} 回退旧 switch（红测用）。
 */
public final class StonecuttingRecipes {

    /** 输入物品名 → 产物列表；每项 = {项目 itemId, 数量}，顺序按配方 id 字典序（= 原版配方书顺序）。 */
    private static Map<String, List<int[]>> TABLE = null;

    private StonecuttingRecipes() {}

    /** 某输入的全部切石产物（含数量）；空列表 = 不可切。 */
    public static List<int[]> forInput(String inputName) {
        if (inputName == null) return List.of();
        String n = inputName.startsWith("minecraft:") ? inputName.substring(10) : inputName;
        Map<String, List<int[]>> t = table();
        List<int[]> v = t.get(n);
        return v != null ? v : List.of();
    }

    public static int recipeCount() {
        int n = 0;
        for (List<int[]> v : table().values()) n += v.size();
        return n;
    }

    private static Map<String, List<int[]>> table() {
        if (TABLE != null) return TABLE;
        Map<String, List<int[]>> out = new LinkedHashMap<>();
        if (Boolean.getBoolean("charun.legacyStonecutting")) {
            TABLE = out;      // 空表 ⇒ 调用方回退旧 switch
            return TABLE;
        }
        File root = new File("json/minecraft/recipe");
        if (!root.isDirectory()) root = new File("../json/minecraft/recipe");
        if (!root.isDirectory()) {
            TABLE = out;
            return TABLE;
        }
        List<File> files = new ArrayList<>();
        collect(root, files);
        files.sort(Comparator.comparing(File::getName));   // 确定性顺序
        for (File f : files) {
            try {
                JsonObject o;
                try (FileReader r = new FileReader(f)) {
                    o = JsonParser.parseReader(r).getAsJsonObject();
                }
                if (!"minecraft:stonecutting".equals(str(o, "type"))) continue;
                JsonElement ing = o.get("ingredient");
                if (ing == null) continue;
                JsonObject res = o.getAsJsonObject("result");
                if (res == null) continue;
                String outName = str(res, "id");
                if (outName == null) continue;
                if (outName.startsWith("minecraft:")) outName = outName.substring(10);
                int outId = BlockManager.getItemIdByName(outName);
                if (outId <= 0) continue;
                int count = res.has("count") ? res.get("count").getAsInt() : 1;
                List<String> ins = new ArrayList<>();
                if (ing.isJsonArray()) {
                    for (JsonElement e : ing.getAsJsonArray()) {
                        String s = e.getAsString();
                        ins.add(s.startsWith("minecraft:") ? s.substring(10) : s);
                    }
                } else {
                    String s = ing.getAsString();
                    ins.add(s.startsWith("minecraft:") ? s.substring(10) : s);
                }
                for (String in : ins) {
                    out.computeIfAbsent(in, k -> new ArrayList<>()).add(new int[]{outId, count});
                }
            } catch (Exception ignored) {
                // 单条损坏不影响整体
            }
        }
        TABLE = out;
        return TABLE;
    }

    private static void collect(File dir, List<File> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) collect(f, out);
            else if (f.getName().endsWith(".json")) out.add(f);
        }
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    /** 供用例清空缓存（重载数据用）。 */
    public static void resetForTest() {
        TABLE = null;
    }
}
