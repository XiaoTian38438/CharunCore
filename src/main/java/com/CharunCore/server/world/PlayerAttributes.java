package com.CharunCore.server.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 单个玩家的**可写属性表**（= 原版 `AttributeMap` + `AttributeInstance`）。
 *
 * <p>原版每个 `LivingEntity` 持有一张 `AttributeMap`，每个属性是一个 `AttributeInstance`：
 * 一个**基础值** + 若干 `AttributeModifier`。`/attribute` 就是操作这两样东西。
 *
 * <p>★★★ **取值公式逐字节取自 `cio.i()`（`AttributeInstance.calculateValue`）**：
 * <pre>
 *   double d1 = base;
 *   for (m : ADD_VALUE)             d1 += m.amount;
 *   double d3 = d1;                                  // ★ 快照，含已加的 ADD_VALUE
 *   for (m : ADD_MULTIPLIED_BASE)   d3 += d1 * m.amount;   // ★ 乘的是 d1 而不是原始 base
 *   for (m : ADD_MULTIPLIED_TOTAL)  d3 *= 1 + m.amount;
 *   return attribute.sanitizeValue(d3);               // RangedAttribute 钳到 [min,max]
 * </pre>
 * ★ `ADD_MULTIPLIED_BASE` 乘的是「base + 所有 ADD_VALUE」而不是裸 base —— 直觉容易写错。
 * ★ 三种 operation 的**处理顺序固定**（先加、再按基值加、最后整体乘），与添加顺序无关。
 *
 * <p>本类只负责"玩家自身可改的属性"，装备/药水带来的属性仍由
 * `NetworkHandler` 现算后作为**基础值**传入（与原版"装备是 ADD_VALUE 修饰符"在
 * 数值上等价，只是我们把它折叠进 base 了）。
 */
public final class PlayerAttributes {

    /** 原版 `AttributeModifier.Operation` 序号（`ciq$a` 枚举声明序）。 */
    public static final int OP_ADD_VALUE = 0;
    public static final int OP_ADD_MULTIPLIED_BASE = 1;
    public static final int OP_ADD_MULTIPLIED_TOTAL = 2;

    /** 一条属性修饰符（= 原版 `ciq`：`ResourceLocation` id + double amount + Operation）。 */
    public static final class Mod {
        /** 资源位置文本，形如 `minecraft:test`（原版 1.21 起修饰符只按 id 区分，没有独立名字）。 */
        public final String id;
        public final double amount;
        public final int operation;

        public Mod(String id, double amount, int operation) {
            this.id = id;
            this.amount = amount;
            this.operation = operation;
        }

        @Override
        public String toString() {
            return id + " " + amount + " " + opName(operation);
        }
    }

    public static String opName(int op) {
        return switch (op) {
            case OP_ADD_VALUE -> "add_value";
            case OP_ADD_MULTIPLIED_BASE -> "add_multiplied_base";
            case OP_ADD_MULTIPLIED_TOTAL -> "add_multiplied_total";
            default -> "unknown(" + op + ")";
        };
    }

    /** 命令里的 operation 字面量 → 序号；未知返回 -1。 */
    public static int parseOp(String s) {
        if (s == null) return -1;
        return switch (s.toLowerCase()) {
            case "add_value", "add" -> OP_ADD_VALUE;
            case "add_multiplied_base", "multiply_base" -> OP_ADD_MULTIPLIED_BASE;
            case "add_multiplied_total", "multiply" -> OP_ADD_MULTIPLIED_TOTAL;
            default -> -1;
        };
    }

    /** `/attribute ... base set` 的覆盖值（属性名 → 值）。空 = 用默认/装备算出的 base。 */
    private final Map<String, Double> baseOverride = new HashMap<>();
    /** 属性名 → 修饰符列表（保持插入序，便于回显）。 */
    private final Map<String, List<Mod>> mods = new LinkedHashMap<>();

    // ── 基础值 ──────────────────────────────────────────────────────────

    public boolean hasBaseOverride(String attr) {
        return baseOverride.containsKey(attr);
    }

    /**
     * 实际基础值：有 `/attribute base set` 覆盖就用覆盖值，否则用调用方给的
     * 「装备/状态算出来的值」，再退到注册表默认值。
     */
    public double base(String attr, double computed) {
        Double o = baseOverride.get(attr);
        if (o != null) return o;
        if (!Double.isNaN(computed)) return computed;
        return AttributeRegistry.defaultValue(attr);
    }

    /** `/attribute ... base set`：原版会 `sanitizeValue` 后再存（`AttributeInstance.setBaseValue`）。 */
    public double setBase(String attr, double v) {
        AttributeRegistry.Def def = AttributeRegistry.byName(attr);
        double val = def != null ? def.sanitize(v) : v;
        baseOverride.put(attr, val);
        return val;
    }

    /** `/attribute ... base reset`：删掉覆盖，回到默认值。 */
    public boolean resetBase(String attr) {
        return baseOverride.remove(attr) != null;
    }

    // ── 修饰符 ──────────────────────────────────────────────────────────

    public List<Mod> modifiers(String attr) {
        List<Mod> l = mods.get(attr);
        return l == null ? List.of() : l;
    }

    public boolean hasModifier(String attr, String id) {
        for (Mod m : modifiers(attr)) if (m.id.equals(id)) return true;
        return false;
    }

    /** 加修饰符；id 已存在时返回 false（原版报 `modifier_already_present`）。 */
    public boolean addModifier(String attr, String id, double amount, int operation) {
        if (hasModifier(attr, id)) return false;
        mods.computeIfAbsent(attr, k -> new ArrayList<>()).add(new Mod(id, amount, operation));
        return true;
    }

    /** 删修饰符；不存在返回 false。 */
    public boolean removeModifier(String attr, String id) {
        List<Mod> l = mods.get(attr);
        if (l == null) return false;
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).id.equals(id)) { l.remove(i); return true; }
        }
        return false;
    }

    /**
     * 某个修饰符的值（原版 `AttributeMap.getModifierValue`）。
     *
     * @return 找不到返回 {@link Double#NaN}
     */
    public double modifierValue(String attr, String id) {
        for (Mod m : modifiers(attr)) if (m.id.equals(id)) return m.amount;
        return Double.NaN;
    }

    // ── 总数值 ──────────────────────────────────────────────────────────

    /**
     * 属性**总数值**（含所有修饰符），并按原版 `sanitizeValue` 钳位。
     *
     * @param attr     属性名（不带 `minecraft:`）
     * @param computed 调用方算出的基础值；传 {@link Double#NaN} 表示用注册表默认值
     */
    public double total(String attr, double computed) {
        double base = base(attr, computed);
        List<Mod> l = modifiers(attr);
        double d1 = base;
        for (Mod m : l) if (m.operation == OP_ADD_VALUE) d1 += m.amount;
        double d3 = d1;
        for (Mod m : l) if (m.operation == OP_ADD_MULTIPLIED_BASE) d3 += d1 * m.amount;
        for (Mod m : l) if (m.operation == OP_ADD_MULTIPLIED_TOTAL) d3 *= 1.0 + m.amount;
        AttributeRegistry.Def def = AttributeRegistry.byName(attr);
        return def != null ? def.sanitize(d3) : d3;
    }

    /** 清空全部覆盖与修饰符（重生/换维度时原版会重建实体，这里显式清）。 */
    public void clear() {
        baseOverride.clear();
        mods.clear();
    }
}
