package com.CharunCore.server.world;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 原版 `attributes` 注册表的**运行时真值**（`block/vanilla_attributes.txt`）。
 *
 * <pre>
 *   A &lt;registryId&gt; &lt;name&gt; &lt;defaultValue&gt; &lt;syncable 0/1&gt; &lt;min|-&gt; &lt;max|-&gt;
 * </pre>
 *
 * <p>由 `tmp-truth/harness/AttributeDump.java` 从原版 jar 直接导出（35 条），
 * 见 `bug_memory.md` 的 #105 节。
 *
 * <p>★★★ **这张表必须查，不能凭"常识顺序"猜**：`update_attributes`(0x81) 的包体里
 * 属性用**注册表数字 id** 索引，id 错一位客户端就把 A 属性当 B 属性显示。实测反例：
 * <pre>
 *   20 = mining_efficiency      （旧代码以为是 movement_speed）
 *   22 = movement_speed         （旧代码从未发过）
 * </pre>
 * 旧 `sendAttributesUpdate` 正是把 0.7 发给了 **id 20 = mining_efficiency**，
 * 而真正的 `movement_speed`(22) 一个字节都没发。
 */
public final class AttributeRegistry {

    private AttributeRegistry() {}

    /** 一条属性定义。 */
    public static final class Def {
        public final int id;
        /** 去掉 `minecraft:` 前缀的名字。 */
        public final String name;
        public final double defaultValue;
        public final boolean syncable;
        /** 取值范围下限（非 `RangedAttribute` 时为 -Infinity）。 */
        public final double min;
        /** 取值范围上限（非 `RangedAttribute` 时为 +Infinity）。 */
        public final double max;

        Def(int id, String name, double defaultValue, boolean syncable, double min, double max) {
            this.id = id;
            this.name = name;
            this.defaultValue = defaultValue;
            this.syncable = syncable;
            this.min = min;
            this.max = max;
        }

        /** 原版 `Attribute.sanitizeValue`：`RangedAttribute` 会把值钳到 `[min, max]`。 */
        public double sanitize(double v) {
            if (Double.isNaN(v)) return defaultValue;
            if (v < min) return min;
            if (v > max) return max;
            return v;
        }
    }

    private static volatile Def[] byId = new Def[0];
    private static volatile Map<String, Def> byName = Map.of();
    private static volatile boolean loaded = false;

    /** 惰性加载（首次访问时读表；文件缺失时退化为空表并打警告）。 */
    private static void ensureLoaded() {
        if (loaded) return;
        synchronized (AttributeRegistry.class) {
            if (loaded) return;
            Map<Integer, Def> ids = new LinkedHashMap<>();
            Map<String, Def> names = new LinkedHashMap<>();
            File f = new File("block/vanilla_attributes.txt");
            if (!f.isFile()) f = new File("../block/vanilla_attributes.txt");
            if (f.isFile()) {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(
                        Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
                    String ln;
                    while ((ln = r.readLine()) != null) {
                        if (!ln.startsWith("A ")) continue;
                        String[] q = ln.trim().split("\\s+");
                        if (q.length < 5) continue;
                        int id = Integer.parseInt(q[1]);
                        String name = q[2];
                        if (name.startsWith("minecraft:")) name = name.substring(10);
                        double def = Double.parseDouble(q[3]);
                        boolean sync = "1".equals(q[4]);
                        double min = "-".equals(q[5]) ? Double.NEGATIVE_INFINITY : Double.parseDouble(q[5]);
                        double max = "-".equals(q[6]) ? Double.POSITIVE_INFINITY : Double.parseDouble(q[6]);
                        Def d = new Def(id, name, def, sync, min, max);
                        ids.put(id, d);
                        names.put(name, d);
                    }
                } catch (Exception e) {
                    System.err.println("[警告] 无法加载 vanilla_attributes.txt: " + e.getMessage());
                }
            } else {
                System.err.println("[警告] 找不到 block/vanilla_attributes.txt，属性表为空");
            }
            int max = -1;
            for (int k : ids.keySet()) if (k > max) max = k;
            Def[] arr = new Def[max + 1];
            for (Map.Entry<Integer, Def> e : ids.entrySet()) arr[e.getKey()] = e.getValue();
            byId = arr;
            byName = names;
            loaded = true;
            if (!names.isEmpty()) System.out.println("[数据] 属性表 " + names.size() + " 项");
        }
    }

    /** 按注册表 id 取定义；越界或空洞返回 null。 */
    public static Def byId(int id) {
        ensureLoaded();
        Def[] a = byId;
        return id >= 0 && id < a.length ? a[id] : null;
    }

    /**
     * 按名字取定义（自动去掉 `minecraft:` 前缀、忽略大小写）。
     *
     * @return 未知属性返回 null
     */
    public static Def byName(String raw) {
        ensureLoaded();
        if (raw == null) return null;
        String n = raw.trim();
        if (n.startsWith("minecraft:")) n = n.substring(10);
        Def d = byName.get(n);
        if (d == null) d = byName.get(n.toLowerCase());
        return d;
    }

    /** 全部定义（按 id 升序，跳过空洞）。 */
    public static java.util.List<Def> all() {
        ensureLoaded();
        java.util.List<Def> l = new java.util.ArrayList<>();
        for (Def d : byId) if (d != null) l.add(d);
        return l;
    }

    public static int size() {
        ensureLoaded();
        return byName.size();
    }

    // ── 常用属性的便捷常量（id 全部来自真值表，不手写数字）──────────────
    public static int id(String name) {
        Def d = byName(name);
        return d == null ? -1 : d.id;
    }

    public static double defaultValue(String name) {
        Def d = byName(name);
        return d == null ? 0.0 : d.defaultValue;
    }

    public static final String ARMOR = "armor";
    public static final String ARMOR_TOUGHNESS = "armor_toughness";
    public static final String ATTACK_DAMAGE = "attack_damage";
    public static final String ATTACK_SPEED = "attack_speed";
    public static final String KNOCKBACK_RESISTANCE = "knockback_resistance";
    public static final String MAX_ABSORPTION = "max_absorption";
    public static final String MAX_HEALTH = "max_health";
    public static final String MOVEMENT_SPEED = "movement_speed";
}
