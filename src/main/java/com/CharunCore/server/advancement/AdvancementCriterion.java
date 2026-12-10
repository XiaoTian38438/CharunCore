package com.CharunCore.server.advancement;

import java.util.List;
import java.util.Set;

/**
 * 一个 criterion：原版 {@code AdvancementCriterion} 的简化模型。
 *
 * <p>原版每个 criterion = {@code trigger} + {@code conditions}（一个很深的谓词树）。
 * 这里把 1584 个 advancement 里实际出现的条件归纳成 5 类可求值的形状，
 * 其余冷门 trigger（{@code tick} / {@code impossible} / {@code levitation} …）
 * 退化为"事件到达即满足"——它们都只出现 1~3 次，且不影响主进度树。
 *
 * @param name       criterion 名（同一 advancement 内唯一，requirements 用它引用）
 * @param trigger    触发类型（无 {@code minecraft:} 前缀）
 * @param items      {@code items} 条件（inventory_changed / consume_item / 等）
 * @param entityTypes 实体类型集合（player_killed_entity 等）
 * @param dimension  维度 key（changed_dimension / location）
 * @param recipeId   配方 id（recipe_unlocked / recipe_crafted）
 * @param impossible {@code minecraft:impossible}（永不满足）
 */
public record AdvancementCriterion(
        String name,
        String trigger,
        List<ItemPred> items,
        Set<String> entityTypes,
        String dimension,
        String recipeId,
        boolean impossible,
        /* ── 【#96】`location` 触发器的三类条件（原版 `player` 谓词树的三个叶子）── */
        String biome,          // predicate.location.biomes
        String structure,      // predicate.location.structures
        String stepBlock,      // predicate.stepping_on.block.blocks
        String feetItem,       // predicate.equipment.feet.items
        /* ── 【#153】`placed_block` / `item_used_on_block` / `enter_block` 的方块条件 ── */
        Set<String> blocks) {  // 允许的方块名集合；`#tag` 形式保留前缀

    /**
     * 物品谓词：{@code item}（精确名）/ {@code tag}（标签）/ {@code minCount}。
     * 三者可组合；{@code item} 与 {@code tag} 都为空表示"任意物品"。
     */
    public record ItemPred(String item, String tag, int minCount) {
        boolean matches(String name) {
            if (item != null) return item.equals(name);
            if (tag != null) return ItemTagIndex.inTag(tag, name);
            // ★★★【#151】空谓词**绝不能匹配任意物品**。原版 `ItemPredicate` 的 `items`
            //   是必填的 HolderSet；解析失败（或条目里没有 `items`）时会退化成
            //   `item==null && tag==null`，旧实现 `return true` ⇒ **背包里有任何物品就满足
            //   所有 `inventory_changed` 判据** ⇒ 实机"放一个侦测器立马获超多成就"。
            return false;
        }
    }

    /** 一次事件携带的上下文；只有与本次 trigger 相关的字段有值。 */
    public record Ctx(String item, int count, String entityType, String dimension,
                      String recipeId, String biome, Set<String> structures,
                      String stepBlock, String feetItem, String block) {
        /** 兼容旧调用：只有前 5 个字段的构造。 */
        public Ctx(String item, int count, String entityType, String dimension, String recipeId) {
            this(item, count, entityType, dimension, recipeId, null, null, null, null, null);
        }

        /** 【#96】`location` 触发：玩家所在群系 / 结构 / 脚下方块 / 靴子。 */
        public static Ctx location(String biome, Set<String> structures,
                                   String stepBlock, String feetItem) {
            return new Ctx(null, 0, null, null, null, biome, structures, stepBlock, feetItem, null);
        }

        /** 【#153】`placed_block` / `item_used_on_block` / `enter_block` 触发：携带方块名。 */
        public static Ctx block(String name) {
            return new Ctx(null, 0, null, null, null, null, null, null, null, name);
        }

        public static Ctx item(String item, int count) {
            return new Ctx(item, count, null, null, null);
        }
        public static Ctx entity(String type) {
            return new Ctx(null, 0, type, null, null);
        }
        public static Ctx dim(String dim) {
            return new Ctx(null, 0, null, dim, null);
        }
        public static Ctx recipe(String id) {
            return new Ctx(null, 0, null, null, id);
        }
        public static Ctx none() {
            return new Ctx(null, 0, null, null, null);
        }
    }

    /**
     * 该 criterion 是否被本次事件满足。
     *
     * <p>★ 语义：trigger 必须一致；然后按条件类型收紧：
     * <ul>
     *   <li>{@code items} 非空 → 事件物品必须命中其中一条（AND 于 count）；</li>
     *   <li>{@code entityTypes} 非空 → 事件实体必须在集合内；</li>
     *   <li>{@code dimension} 非空 → 维度必须相同；</li>
     *   <li>{@code recipeId} 非空 → 配方必须相同；</li>
     *   <li>条件全空 → 触发即满足（原版等价于空 predicate）。</li>
     * </ul>
     */
    /**
     * 【#153】单个方块条件匹配。`#tag` 形式用最小实现（只覆盖 vanilla 进度用到的两个标签），
     * 未识别标签**保守返回 false** —— 宁可漏发也不能误发（误发会让"放一个方块解锁一堆进度"）。
     */
    static boolean blockMatches(String cond, String name) {
        if (!cond.startsWith("#")) return cond.equals(name);
        String tag = cond.substring(1);
        return switch (tag) {
            case "minecraft:pale_oak_logs", "pale_oak_logs" ->
                name.contains("pale_oak") && (name.endsWith("_log") || name.endsWith("_wood"));
            case "minecraft:all_signs", "all_signs" ->
                name.endsWith("_sign") || name.endsWith("_wall_sign") || name.endsWith("_hanging_sign");
            default -> false;
        };
    }

    boolean matches(String eventTrigger, Ctx ctx) {
        if (impossible) return false;
        if (!trigger.equals(eventTrigger)) return false;

        if (items != null && !items.isEmpty()) {
            if (ctx.item() == null) return false;
            boolean any = false;
            for (ItemPred p : items) {
                if (p.matches(ctx.item()) && ctx.count() >= p.minCount()) {
                    any = true;
                    break;
                }
            }
            if (!any) return false;
        }
        if (entityTypes != null && !entityTypes.isEmpty()) {
            if (ctx.entityType() == null) return false;
            if (!entityTypes.contains(ctx.entityType())) return false;
        }
        if (dimension != null) {
            if (ctx.dimension() == null || !dimension.equals(ctx.dimension())) return false;
        }
        if (recipeId != null) {
            if (ctx.recipeId() == null || !recipeId.equals(ctx.recipeId())) return false;
        }
        // ── 【#96】location 的三类条件 ──
        if (biome != null && !biome.equals(ctx.biome())) return false;
        if (structure != null) {
            if (ctx.structures() == null || !ctx.structures().contains(structure)) return false;
        }
        if (stepBlock != null && !stepBlock.equals(ctx.stepBlock())) return false;
        if (feetItem != null && !feetItem.equals(ctx.feetItem())) return false;
        // ── 【#153】方块条件 ──
        if (blocks != null && !blocks.isEmpty()) {
            if (ctx.block() == null) return false;
            boolean any = false;
            for (String b : blocks) {
                if (blockMatches(b, ctx.block())) { any = true; break; }
            }
            if (!any) return false;
        }
        return true;
    }
}
