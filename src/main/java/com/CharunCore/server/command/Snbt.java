package com.CharunCore.server.command;

import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.nbt.NbtType;

import java.util.ArrayList;
import java.util.List;

/**
 * SNBT(原版文本 NBT)解析/序列化 + 数据路径 + 合并。
 * 供 /data、/summon 等需要携带 NBT 的命令使用。
 */
public final class Snbt {
    private Snbt() {}

    public static final class Bad extends RuntimeException {
        public Bad(String msg) { super(msg); }
    }

    // ───────────────────────── 解析 ─────────────────────────

    public static NbtMap parseCompound(String text) {
        P p = new P(text);
        p.ws();
        Object v = p.value();
        if (!(v instanceof NbtMap m)) throw new Bad("需要一个复合标签 {…}");
        return m;
    }

    public static Object parseValue(String text) {
        P p = new P(text);
        p.ws();
        Object v = p.value();
        p.ws();
        if (!p.done()) throw new Bad("尾部有多余内容: " + p.remain());
        return v;
    }

    private static final class P {
        final String s;
        int i;
        P(String s) { this.s = s; }
        boolean done() { return i >= s.length(); }
        String remain() { return s.substring(i); }
        char c() { return s.charAt(i); }
        void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

        void expect(char ch) {
            if (done()) throw new Bad("期望 '" + ch + "' 但内容已结束");
            if (c() != ch) throw new Bad("期望 '" + ch + "' 但得到 '" + c() + "' (位置 " + i + ")");
            i++;
        }

        Object value() {
            if (done()) throw new Bad("值缺失");
            char ch = c();
            if (ch == '{') return compound();
            if (ch == '[') return list();
            if (ch == '"' || ch == '\'') return quoted();
            return bare();
        }

        NbtMap compound() {
            expect('{');
            NbtMapBuilder b = NbtMap.builder();
            ws();
            while (!done() && c() == '}') { i++; return b.build(); }
            while (true) {
                ws();
                String key = key();
                ws();
                expect(':');
                ws();
                Object v = value();
                put(b, key, v);
                ws();
                if (!done() && c() == ',') {
                    i++;
                    ws();
                    if (!done() && c() == '}') { i++; return b.build(); }
                    continue;
                }
                ws();
                expect('}');
                return b.build();
            }
        }

        String key() {
            if (done()) throw new Bad("缺少键名");
            char ch = c();
            if (ch == '"' || ch == '\'') return quoted();
            int st = i;
            while (!done() && (Character.isLetterOrDigit(c()) || "_-+.".indexOf(c()) >= 0)) i++;
            if (st == i) throw new Bad("非法键名位置 " + i);
            return s.substring(st, i);
        }

        Object list() {
            expect('[');
            ws();
            // 类型化数组: [B; 1b,2b] / [I; 1,2] / [L; 1L,2L]
            if (i + 1 < s.length() && s.charAt(i + 1) == ';') {
                char t = s.charAt(i);
                if (t == 'B' || t == 'I' || t == 'L') {
                    i += 2;
                    List<Object> out = new ArrayList<>();
                    ws();
                    while (!done() && c() != ']') {
                        Object v = bare();
                        out.add(switch (t) {
                            case 'B' -> ((Number) v).byteValue();
                            case 'L' -> ((Number) v).longValue();
                            default -> ((Number) v).intValue();
                        });
                        ws();
                        if (!done() && c() == ',') { i++; ws(); }
                    }
                    expect(']');
                    return out;
                }
            }
            List<Object> out = new ArrayList<>();
            ws();
            if (!done() && c() == ']') { i++; return out; }
            while (true) {
                ws();
                out.add(value());
                ws();
                if (!done() && c() == ',') {
                    i++;
                    ws();
                    if (!done() && c() == ']') { i++; return out; }
                    continue;
                }
                expect(']');
                return out;
            }
        }

        String quoted() {
            char q = c();
            i++;
            StringBuilder sb = new StringBuilder();
            while (!done() && c() != q) {
                if (c() == '\\' && i + 1 < s.length()) {
                    i++;
                    char e = c();
                    switch (e) {
                        case 'n' -> sb.append('\n');
                        case 't' -> sb.append('\t');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'r' -> sb.append('\r');
                        case 'u' -> {
                            if (i + 4 >= s.length()) throw new Bad("\\u 转义不完整");
                            sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                            i += 4;
                        }
                        default -> sb.append(e);
                    }
                    i++;
                } else {
                    sb.append(c());
                    i++;
                }
            }
            expect(q);
            return sb.toString();
        }

        Object bare() {
            int st = i;
            while (!done()) {
                char ch = c();
                if (ch == ',' || ch == '}' || ch == ']' || Character.isWhitespace(ch)) break;
                i++;
            }
            String tok = s.substring(st, i);
            if (tok.isEmpty()) throw new Bad("值为空 (位置 " + st + ")");
            return scalar(tok);
        }
    }

    /** 数字/布尔字面量 → NBT 值。 */
    static Object scalar(String tok) {
        if (tok.equalsIgnoreCase("true") || tok.equalsIgnoreCase("false")) {
            return (byte) (tok.equalsIgnoreCase("true") ? 1 : 0);
        }
        char last = Character.toLowerCase(tok.charAt(tok.length() - 1));
        if (tok.length() > 1) {
            switch (last) {
                case 'b' -> { return Byte.parseByte(tok.substring(0, tok.length() - 1)); }
                case 's' -> { return Short.parseShort(tok.substring(0, tok.length() - 1)); }
                case 'l' -> { return Long.parseLong(tok.substring(0, tok.length() - 1)); }
                case 'f' -> { return Float.parseFloat(tok.substring(0, tok.length() - 1)); }
                case 'd' -> { return Double.parseDouble(tok.substring(0, tok.length() - 1)); }
                default -> { }
            }
        }
        try {
            long l = Long.parseLong(tok);
            if (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) return (int) l;
            return l;
        } catch (NumberFormatException ignored) { }
        try {
            return Double.parseDouble(tok);
        } catch (NumberFormatException ignored) { }
        return tok;
    }

    // ───────────────────────── 序列化 ─────────────────────────

    public static String write(Object tag) {
        StringBuilder sb = new StringBuilder();
        write(tag, sb);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static void write(Object tag, StringBuilder sb) {
        if (tag instanceof NbtMap m) {
            sb.append('{');
            boolean first = true;
            for (var e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(quoteKey(e.getKey())).append(':');
                write(e.getValue(), sb);
            }
            sb.append('}');
            return;
        }
        if (tag instanceof List<?> l) {
            if (l.isEmpty()) { sb.append("[]"); return; }
            Object f = l.get(0);
            if (f instanceof Byte) { sb.append("[B;"); join(l, sb, "b"); sb.append(']'); return; }
            if (f instanceof Integer) { sb.append("[I;"); join(l, sb, ""); sb.append(']'); return; }
            if (f instanceof Long) { sb.append("[L;"); join(l, sb, "L"); sb.append(']'); return; }
            sb.append('[');
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) sb.append(',');
                write(l.get(i), sb);
            }
            sb.append(']');
            return;
        }
        if (tag instanceof byte[] a) { sb.append("[B;").append(joinPrim(a, "b")).append(']'); return; }
        if (tag instanceof int[] a) { sb.append("[I;").append(joinPrim(a, "")).append(']'); return; }
        if (tag instanceof long[] a) { sb.append("[L;").append(joinPrim(a, "L")).append(']'); return; }
        if (tag instanceof String st) { sb.append(quote(st)); return; }
        if (tag instanceof Byte b) { sb.append(b).append('b'); return; }
        if (tag instanceof Short sh) { sb.append(sh).append('s'); return; }
        if (tag instanceof Integer in) { sb.append(in); return; }
        if (tag instanceof Long lo) { sb.append(lo).append('L'); return; }
        if (tag instanceof Float fl) { sb.append(fl).append('f'); return; }
        if (tag instanceof Double dobj) { sb.append(dobj).append('d'); return; }
        sb.append(String.valueOf(tag));
    }

    private static void join(List<?> l, StringBuilder sb, String suffix) {
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(l.get(i)).append(suffix);
        }
    }

    private static String joinPrim(byte[] a, String suffix) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); sb.append(a[i]).append(suffix); }
        return sb.toString();
    }

    private static String joinPrim(int[] a, String suffix) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); sb.append(a[i]).append(suffix); }
        return sb.toString();
    }

    private static String joinPrim(long[] a, String suffix) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); sb.append(a[i]).append(suffix); }
        return sb.toString();
    }

    private static String quoteKey(String k) {
        for (int i = 0; i < k.length(); i++) {
            char c = k.charAt(i);
            if (!(Character.isLetterOrDigit(c) || "_-+.".indexOf(c) >= 0)) return quote(k);
        }
        return k.isEmpty() ? "\"\"" : k;
    }

    static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c == '\n') sb.append("\\n");
            else sb.append(c);
        }
        return sb.append('"').toString();
    }

    // ───────────────────────── 合并 ─────────────────────────

    /** 原版 /data merge 语义: 复合递归合并, 列表按类型与长度逐元素合并, 否则整体替换。 */
    public static NbtMap merge(NbtMap base, NbtMap patch) {
        NbtMapBuilder b = base.toBuilder();
        for (var e : patch.entrySet()) {
            String key = e.getKey();
            Object nv = e.getValue();
            Object ov = base.get(key);
            if (ov instanceof NbtMap om && nv instanceof NbtMap nm) {
                b.putCompound(key, merge(om, nm));
            } else if (ov instanceof List<?> ol && nv instanceof List<?> nl
                    && !ol.isEmpty() && !nl.isEmpty()
                    && typeOf(ol.get(0)) == typeOf(nl.get(0))) {
                List<Object> out = new ArrayList<>(ol);
                for (int i = 0; i < nl.size(); i++) {
                    Object pv = nl.get(i);
                    if (i < out.size() && out.get(i) instanceof NbtMap om2 && pv instanceof NbtMap nm2) {
                        out.set(i, merge(om2, nm2));
                    } else if (i < out.size()) {
                        out.set(i, pv);
                    } else {
                        out.add(pv);
                    }
                }
                put(b, key, out);
            } else {
                put(b, key, nv);
            }
        }
        return b.build();
    }

    private static Class<?> typeOf(Object o) { return o == null ? Void.class : o.getClass(); }

    @SuppressWarnings("unchecked")
    static void put(NbtMapBuilder b, String key, Object v) {
        if (v instanceof Byte x) b.putByte(key, x);
        else if (v instanceof Short x) b.putShort(key, x);
        else if (v instanceof Integer x) b.putInt(key, x);
        else if (v instanceof Long x) b.putLong(key, x);
        else if (v instanceof Float x) b.putFloat(key, x);
        else if (v instanceof Double x) b.putDouble(key, x);
        else if (v instanceof String x) b.putString(key, x);
        else if (v instanceof NbtMap x) b.putCompound(key, x);
        else if (v instanceof List<?> x) {
            // NbtMapBuilder.putList 的泛型签名无法从 ? 列表推导, 这里按元素类型显式原始调用
            @SuppressWarnings({"unchecked", "rawtypes"})
            org.cloudburstmc.nbt.NbtMapBuilder ignored = x.isEmpty()
                ? b.putList(key, (NbtType) NbtType.END, (List) x)
                : b.putList(key, (NbtType) nbtTypeOf(x.get(0)), (List) x);
        } else throw new Bad("无法写入的值类型: " + (v == null ? "null" : v.getClass().getSimpleName()));
    }

    private static NbtType<?> nbtTypeOf(Object v) {
        if (v instanceof Byte) return NbtType.BYTE;
        if (v instanceof Short) return NbtType.SHORT;
        if (v instanceof Integer) return NbtType.INT;
        if (v instanceof Long) return NbtType.LONG;
        if (v instanceof Float) return NbtType.FLOAT;
        if (v instanceof Double) return NbtType.DOUBLE;
        if (v instanceof String) return NbtType.STRING;
        if (v instanceof NbtMap) return NbtType.COMPOUND;
        if (v instanceof List) return NbtType.LIST;
        return NbtType.END;
    }

    // ───────────────────────── 数据路径 ─────────────────────────

    /** 解析 "a.b[0].c" → ["a","b",0,"c"]。 */
    public static List<Object> path(String text) {
        List<Object> out = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '.') { i++; continue; }
            if (c == '[') {
                int j = text.indexOf(']', i);
                if (j < 0) throw new Bad("路径方括号未闭合");
                String in = text.substring(i + 1, j).trim();
                try {
                    out.add(Integer.parseInt(in));
                } catch (NumberFormatException e) {
                    // ["key"] 形式的字符串键
                    String un = in.length() >= 2 && (in.charAt(0) == '"' || in.charAt(0) == '\'')
                        ? in.substring(1, in.length() - 1) : in;
                    out.add(un);
                }
                i = j + 1;
                if (i < text.length() && text.charAt(i) == '.') i++;
                continue;
            }
            int st = i;
            while (i < text.length() && text.charAt(i) != '.' && text.charAt(i) != '[') i++;
            out.add(text.substring(st, i));
            if (i < text.length() && text.charAt(i) == '.') i++;
        }
        return out;
    }

    /** 取路径值; 路径为空返回根; 不存在返回 null。 */
    public static Object get(Object node, List<Object> steps) {
        Object cur = node;
        for (Object step : steps) {
            if (step instanceof String k) {
                if (!(cur instanceof NbtMap m) || !m.containsKey(k)) return null;
                cur = m.get(k);
            } else if (step instanceof Integer idx) {
                if (!(cur instanceof List<?> l) || idx < 0 || idx >= l.size()) return null;
                cur = l.get(idx);
            }
        }
        return cur;
    }

    public static NbtMap remove(Object root, List<Object> steps) {
        if (steps.isEmpty()) throw new Bad("不能删除根标签");
        Object v = removeAt(root, steps, 0);
        return v instanceof NbtMap m ? m : NbtMap.EMPTY;
    }

    @SuppressWarnings("unchecked")
    private static Object removeAt(Object node, List<Object> steps, int i) {
        Object step = steps.get(i);
        boolean last = i == steps.size() - 1;
        if (step instanceof String k) {
            if (!(node instanceof NbtMap m) || !m.containsKey(k)) throw new Bad("路径不存在: " + k);
            if (last) {
                NbtMapBuilder b = NbtMap.builder();
                for (var e : m.entrySet()) if (!e.getKey().equals(k)) put(b, e.getKey(), e.getValue());
                return b.build();
            }
            NbtMapBuilder b = m.toBuilder();
            put(b, k, removeAt(m.get(k), steps, i + 1));
            return b.build();
        }
        int idx = (Integer) step;
        if (!(node instanceof List<?> l) || idx < 0 || idx >= l.size()) throw new Bad("列表下标越界: " + idx);
        List<Object> out = new ArrayList<>(l);
        out.set(idx, last ? null : removeAt(l.get(idx), steps, i + 1));
        if (last) out.remove(idx);
        return out;
    }

    public static NbtMap set(Object root, List<Object> steps, Object value) {
        if (steps.isEmpty()) throw new Bad("路径不能为空");
        Object v = setAt(root, steps, 0, value);
        return v instanceof NbtMap m ? m : NbtMap.EMPTY;
    }

    private static Object setAt(Object node, List<Object> steps, int i, Object value) {
        Object step = steps.get(i);
        boolean last = i == steps.size() - 1;
        if (step instanceof String k) {
            NbtMap m = node instanceof NbtMap mm ? mm : NbtMap.EMPTY;
            NbtMapBuilder b = m.toBuilder();
            b.remove(k);
            put(b, k, last ? value : setAt(last ? null : m.get(k), steps, i + 1, value));
            return b.build();
        }
        int idx = (Integer) step;
        List<Object> out = node instanceof List<?> l ? new ArrayList<>(l) : new ArrayList<>();
        while (out.size() <= idx) out.add("");
        out.set(idx, last ? value : setAt(out.get(idx), steps, i + 1, value));
        return out;
    }
}
