package com.CharunCore.server.plugin.configuration;

import com.CharunCore.server.plugin.Yaml;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 对标 Paper/Bukkit {@code YamlConfiguration}（兼 {@code ConfigurationSection}）。
 * <p>同时实现 {@link Map} 接口以 100% 兼容旧插件 {@code getConfig().get("key")} 写法，
 * 并提供点分路径访问、类型安全取值与默认配置合并。
 */
public class YamlConfiguration extends AbstractMap<String, Object> {

    private final Map<String, Object> map;
    private YamlConfiguration defaults;
    private boolean copyDefaults = false;

    public YamlConfiguration() {
        this.map = new LinkedHashMap<>();
    }

    public YamlConfiguration(Map<String, Object> backing) {
        this.map = backing != null ? backing : new LinkedHashMap<>();
    }

    public static YamlConfiguration loadConfiguration(File file) {
        YamlConfiguration cfg = new YamlConfiguration();
        if (file != null && file.exists()) {
            try {
                cfg.load(file);
            } catch (IOException ignored) {}
        }
        return cfg;
    }

    public static YamlConfiguration loadConfiguration(Reader reader) {
        YamlConfiguration cfg = new YamlConfiguration();
        if (reader == null) return cfg;
        try {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[2048];
            int n;
            while ((n = reader.read(buf)) >= 0) sb.append(buf, 0, n);
            cfg.loadFromString(sb.toString());
        } catch (IOException ignored) {}
        return cfg;
    }

    public void load(File file) throws IOException {
        if (file == null || !file.exists()) return;
        loadFromString(Files.readString(file.toPath(), StandardCharsets.UTF_8));
    }

    public void loadFromString(String contents) {
        map.clear();
        if (contents != null && !contents.isBlank()) {
            Map<String, Object> parsed = Yaml.parse(contents);
            if (parsed != null) map.putAll(parsed);
        }
    }

    public void save(File file) throws IOException {
        if (file == null) return;
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
        Files.writeString(file.toPath(), saveToString(), StandardCharsets.UTF_8);
    }

    public String saveToString() {
        if (copyDefaults && defaults != null) {
            mergeDefaultsInto(defaults.map, map);
        }
        return Yaml.dump(map);
    }

    @SuppressWarnings("unchecked")
    private static void mergeDefaultsInto(Map<String, Object> src, Map<String, Object> dst) {
        for (Entry<String, Object> e : src.entrySet()) {
            Object cur = dst.get(e.getKey());
            if (e.getValue() instanceof Map<?, ?> sub && cur instanceof Map<?, ?> curMap) {
                mergeDefaultsInto((Map<String, Object>) sub, (Map<String, Object>) curMap);
            } else if (!dst.containsKey(e.getKey())) {
                dst.put(e.getKey(), deepCopy(e.getValue()));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Object deepCopy(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> copy = new LinkedHashMap<>();
            m.forEach((k, val) -> copy.put(String.valueOf(k), deepCopy(val)));
            return copy;
        }
        if (v instanceof List<?> l) {
            List<Object> copy = new ArrayList<>(l.size());
            l.forEach(item -> copy.add(deepCopy(item)));
            return copy;
        }
        return v;
    }

    // ── 默认值管理（对标 FileConfigurationOptions）───────────────────

    public void setDefaults(YamlConfiguration defaults) {
        this.defaults = defaults;
    }

    public YamlConfiguration getDefaults() {
        return defaults;
    }

    public void addDefault(String path, Object value) {
        if (defaults == null) defaults = new YamlConfiguration();
        defaults.set(path, value);
    }

    public Options options() {
        return new Options(this);
    }

    public static final class Options {
        private final YamlConfiguration owner;
        Options(YamlConfiguration owner) { this.owner = owner; }
        public Options copyDefaults(boolean copy) { owner.copyDefaults = copy; return this; }
        public boolean copyDefaults() { return owner.copyDefaults; }
    }

    // ── Map 接口兼容 ──────────────────────────────────────────────────

    @Override
    public Set<Entry<String, Object>> entrySet() {
        return map.entrySet();
    }

    @Override
    public Object put(String key, Object value) {
        return map.put(key, value);
    }

    @Override
    public Object get(Object key) {
        if (key == null) return null;
        String k = String.valueOf(key);
        if (map.containsKey(k)) return map.get(k);
        if (k.indexOf('.') >= 0) return getByPath(k);
        return defaults != null ? defaults.get(k) : null;
    }

    @Override
    public boolean containsKey(Object key) {
        if (key == null) return false;
        String k = String.valueOf(key);
        if (map.containsKey(k)) return true;
        return k.indexOf('.') >= 0 && contains(k);
    }

    // ── Paper/Bukkit 点分路径 API ─────────────────────────────────────

    @SuppressWarnings("unchecked")
    private Object getRaw(String path, boolean checkDefaults) {
        if (path == null || path.isEmpty()) return null;
        if (map.containsKey(path)) return map.get(path);
        String[] parts = path.split("\\.");
        Object cur = map;
        for (String p : parts) {
            if (!(cur instanceof Map<?, ?> m) || !m.containsKey(p)) {
                cur = null;
                break;
            }
            cur = m.get(p);
        }
        if (cur != null) return cur;
        return checkDefaults && defaults != null ? defaults.getRaw(path, true) : null;
    }

    public Object get(String path, Object def) {
        Object v = getRaw(path, true);
        return v != null ? v : def;
    }

    public boolean contains(String path) {
        return getRaw(path, false) != null;
    }

    public boolean isSet(String path) {
        return getRaw(path, false) != null;
    }

    @SuppressWarnings("unchecked")
    public void set(String path, Object value) {
        if (path == null || path.isEmpty()) return;
        String[] parts = path.split("\\.");
        Map<String, Object> cur = map;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = cur.get(parts[i]);
            if (!(next instanceof Map<?, ?>)) {
                if (value == null) return;
                Map<String, Object> sub = new LinkedHashMap<>();
                cur.put(parts[i], sub);
                cur = sub;
            } else {
                cur = (Map<String, Object>) next;
            }
        }
        String leaf = parts[parts.length - 1];
        if (value == null) cur.remove(leaf);
        else cur.put(leaf, value instanceof YamlConfiguration yc ? yc.map : value);
    }

    private Object getByPath(String path) {
        return getRaw(path, true);
    }

    public String getString(String path) { return getString(path, null); }
    public String getString(String path, String def) {
        Object v = getRaw(path, true);
        return v == null ? def : String.valueOf(v);
    }

    public int getInt(String path) { return getInt(path, 0); }
    public int getInt(String path, int def) {
        Object v = getRaw(path, true);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    public long getLong(String path) { return getLong(path, 0L); }
    public long getLong(String path, long def) {
        Object v = getRaw(path, true);
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s) {
            try { return Long.parseLong(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    public double getDouble(String path) { return getDouble(path, 0.0); }
    public double getDouble(String path, double def) {
        Object v = getRaw(path, true);
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s) {
            try { return Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    public boolean getBoolean(String path) { return getBoolean(path, false); }
    public boolean getBoolean(String path, boolean def) {
        Object v = getRaw(path, true);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) {
            if ("true".equalsIgnoreCase(s) || "yes".equalsIgnoreCase(s)) return true;
            if ("false".equalsIgnoreCase(s) || "no".equalsIgnoreCase(s)) return false;
        }
        return def;
    }

    public List<?> getList(String path) { return getList(path, List.of()); }
    public List<?> getList(String path, List<?> def) {
        Object v = getRaw(path, true);
        return v instanceof List<?> l ? l : def;
    }

    public List<String> getStringList(String path) {
        Object v = getRaw(path, true);
        if (!(v instanceof List<?> l)) return List.of();
        List<String> out = new ArrayList<>(l.size());
        for (Object o : l) if (o != null) out.add(String.valueOf(o));
        return out;
    }

    public List<Integer> getIntegerList(String path) {
        Object v = getRaw(path, true);
        if (!(v instanceof List<?> l)) return List.of();
        List<Integer> out = new ArrayList<>(l.size());
        for (Object o : l) {
            if (o instanceof Number n) out.add(n.intValue());
            else if (o != null) {
                try { out.add(Integer.parseInt(String.valueOf(o).trim())); } catch (NumberFormatException ignored) {}
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public YamlConfiguration getConfigurationSection(String path) {
        Object v = getRaw(path, true);
        if (v instanceof YamlConfiguration yc) return yc;
        if (v instanceof Map<?, ?> m) return new YamlConfiguration((Map<String, Object>) m);
        return null;
    }

    public YamlConfiguration createSection(String path) {
        Map<String, Object> sub = new LinkedHashMap<>();
        set(path, sub);
        return new YamlConfiguration(sub);
    }

    public Set<String> getKeys(boolean deep) {
        Set<String> keys = new LinkedHashSet<>();
        collectKeys("", map, deep, keys);
        return keys;
    }

    @SuppressWarnings("unchecked")
    private static void collectKeys(String prefix, Map<String, Object> src, boolean deep, Set<String> out) {
        for (Entry<String, Object> e : src.entrySet()) {
            String full = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            out.add(full);
            if (deep && e.getValue() instanceof Map<?, ?> sub) {
                collectKeys(full, (Map<String, Object>) sub, true, out);
            }
        }
    }

    public Map<String, Object> rawMap() {
        return map;
    }
}
