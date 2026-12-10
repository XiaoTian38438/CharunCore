package com.CharunCore.server.worldgen.feature.vanilla;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * block predicate JSON 解析与执行。
 * 同时兼容两种方言：BlockPredicate（"type": matching_blocks / all_of / ...）
 * 与 RulePredicate（"predicate_type": block_match / tag_match，用于 ore target 等）。
 */
public final class BlockPredicates {

    public interface BlockPredicate {
        boolean test(WorldGenLevel level, int x, int y, int z);
    }

    private static final Map<String, Set<String>> BLOCK_TAG_CACHE = new ConcurrentHashMap<>();

    /** 【诊断】`would_survive`（植被家族）**失败**时"下方方块"的直方图（恒开）。 */
    public static final Map<String, Long> WS_FAIL = new ConcurrentHashMap<>();
    static final String TAG_DIR = "json/minecraft/tags/block/";

    private BlockPredicates() {}

    public static String strip(String s) {
        return s != null && s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    /** 未知/不支持的谓词一律放行（安全跳过），仅记录。 */
    public static BlockPredicate parse(JsonElement el, Set<String> unsupported) {
        if (el == null || el.isJsonNull()) return (l, x, y, z) -> true;
        if (!el.isJsonObject()) return (l, x, y, z) -> true;
        JsonObject o = el.getAsJsonObject();
        String type = o.has("type")
            ? strip(o.get("type").getAsString())
            : (o.has("predicate_type") ? strip(o.get("predicate_type").getAsString()) : "true");
        switch (type) {
            case "true":
            case "always_true":
                return (l, x, y, z) -> true;
            case "false":
                return (l, x, y, z) -> false;
            case "all_of": {
                JsonArray arr = o.getAsJsonArray("predicates");
                BlockPredicate[] ps = arr.size() == 0 ? new BlockPredicate[0]
                    : StreamSupport.stream(arr.spliterator(), false)
                        .map(e -> parse(e, unsupported)).toArray(BlockPredicate[]::new);
                return (l, x, y, z) -> {
                    for (BlockPredicate p : ps) if (!p.test(l, x, y, z)) return false;
                    return true;
                };
            }
            case "any_of": {
                JsonArray arr = o.getAsJsonArray("predicates");
                BlockPredicate[] ps = arr.size() == 0 ? new BlockPredicate[0]
                    : StreamSupport.stream(arr.spliterator(), false)
                        .map(e -> parse(e, unsupported)).toArray(BlockPredicate[]::new);
                return (l, x, y, z) -> {
                    for (BlockPredicate p : ps) if (p.test(l, x, y, z)) return true;
                    return false;
                };
            }
            case "not": {
                BlockPredicate inner = parse(o.get("predicate"), unsupported);
                return (l, x, y, z) -> !inner.test(l, x, y, z);
            }
            case "matching_blocks":
            case "block_match": {
                int[] off = offset(o);
                Set<Integer> ids = new HashSet<>();
                JsonElement b = o.has("blocks") ? o.get("blocks") : o.get("block");
                if (b != null && b.isJsonArray()) {
                    for (JsonElement e : b.getAsJsonArray()) addId(ids, e.getAsString());
                } else if (b != null) {
                    addId(ids, b.getAsString());
                }
                int[] idArr = ids.stream().mapToInt(Integer::intValue).toArray();
                return (l, x, y, z) -> {
                    int cur = l.getBlock(x + off[0], y + off[1], z + off[2]);
                    for (int id : idArr) if (cur == id) return true;
                    return false;
                };
            }
            case "matching_block_tag":
            case "tag_match": {
                int[] off = offset(o);
                String tag = o.get("tag").getAsString();
                Set<String> names = blockTag(strip(tag));
                return (l, x, y, z) -> {
                    int cur = l.getBlock(x + off[0], y + off[1], z + off[2]);
                    String n = name(cur);
                    return n != null && names.contains(n);
                };
            }
            case "matching_fluids": {
                int[] off = offset(o);
                Set<String> fluids = new HashSet<>();
                JsonElement f = o.get("fluids");
                if (f != null && f.isJsonArray()) {
                    for (JsonElement e : f.getAsJsonArray()) fluids.add(strip(e.getAsString()));
                } else if (f != null) {
                    fluids.add(strip(f.getAsString()));
                }
                return (l, x, y, z) -> {
                    String n = name(l.getBlock(x + off[0], y + off[1], z + off[2]));
                    if (n == null) return false;
                    for (String fl : fluids) {
                        if ("water".equals(fl) && isWaterName(n)) return true;
                        if ("lava".equals(fl) && isLavaName(n)) return true;
                        if (n.equals(fl)) return true;
                    }
                    return false;
                };
            }
            case "would_survive": {
                // ★★★ 忠实移植（原版 `WouldSurvivePredicate` = `ewl`，1.21.11）：
                //   `boolean test(WorldGenLevel l, BlockPos p) { return state.canSurvive(l, p.offset(offset)); }`
                //   调用链：`eoh.a(dwr,is)` → `dzq.canSurvive(state, level, pos)`
                //   → `VegetationBlock.a(state, level, pos)`（`ejg`）：
                //        `BlockPos below = pos.below();
                //         return b(level.getBlockState(below), level, below);`
                //   → `VegetationBlock.b(soil, level, soilPos)`（字节码确认）：
                //        `return soil.is(bdp.ae /* #dirt */) || soil.is(dzs.cZ /* farmland */);`
                //   ⇒ **判据是「下方方块 ∈ #dirt ∪ {farmland}」**，与「目标格是否可进入」**无关**！
                //   ★ 旧的"近似"实现（可进入 + 下方固体顶面）过宽：石头上/沙子上/雪上也能通过，
                //     这正是树被接受过多（≈59% vs 真值 ≈50%）的直接原因之一。
                //   offset 默认 Vec3i.ZERO，故就是**当前位置的下方**。
                JsonObject st = o.has("state") ? o.getAsJsonObject("state") : null;
                int stateId = st != null ? StateProviders.stateFromJson(st) : 0;
                String stateName = name(stateId);
                // `would_survive` 只对实现了 `canSurvive` 的方块有意义；数据里唯一用途是
                // `spruce_sapling`（及其它树苗）⇒ 走 `VegetationBlock` 语义。
                // ★★★【2026-10-24 忠实移植】`sugar_cane` 有自己的 `canSurvive`，
                //   **不是** `VegetationBlock` 的 `#dirt ∪ {farmland}` 土壤规则。
                //   原版 `SugarCaneBlock`（混淆 `eif`，CFR 反编译逐行确认）：
                //   ```java
                //   protected boolean canSurvive(BlockState st, LevelReader lv, BlockPos p) {
                //       BlockState below = lv.getBlockState(p.below());
                //       if (below.is(this)) return true;                       // 叠在甘蔗上
                //       if (below.is(BlockTags.DIRT) || below.is(BlockTags.SAND)) {
                //           BlockPos bp = p.below();
                //           for (Direction d : Direction.Plane.HORIZONTAL) {    // 4 个水平方向
                //               BlockState nb = lv.getBlockState(bp.relative(d));
                //               if (lv.getFluidState(bp.relative(d)).is(Fluids.WATER)
                //                   || nb.is(Blocks.FROSTED_ICE)) return true;    // 邻格是水/霜冰
                //           }
                //       }
                //       return false;
                //   }
                //   ```
                //   映射核实：`bdp.ae` = #dirt、`bdp.F` = #sand、`dzs.lE` = frosted_ice。
                //   ⇒ 甘蔗必须长在 **#dirt/#sand（或另一株甘蔗）** 上，且**正下方那一层的
                //   水平邻格**要有水或霜冰。旧实现套用树苗的 `#dirt` 规则且不查水，
                //   虽然能挡住"下方是空气"这一种，但对沙地/霜冰判错。
                if (stateName != null && stateName.equals("sugar_cane")) {
                    Set<String> dirt = blockTag("dirt");
                    Set<String> sand = blockTag("sand");
                    return (l, x, y, z) -> {
                        String below = name(l.getBlock(x, y - 1, z));
                        if (below == null) return false;
                        if (below.equals("sugar_cane")) return true;
                        if (!dirt.contains(below) && !sand.contains(below)) return false;
                        // 4 个水平方向，检查 **pos.below() 那一层** 的邻格
                        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
                        for (int[] d : dirs) {
                            String nb = name(l.getBlock(x + d[0], y - 1, z + d[2]));
                            if (nb == null) continue;
                            if (nb.equals("water") || nb.equals("flowing_water")
                                || nb.equals("bubble_column") || nb.equals("frosted_ice")) {
                                return true;
                            }
                        }
                        return false;
                    };
                }
                boolean vegetation = stateName != null
                    && (stateName.endsWith("_sapling") || stateName.endsWith("_propagule")
                        || stateName.endsWith("_fungus") || plantLike(stateName));
                if (vegetation) {
                    // 土壤判据：#dirt ∪ {farmland}（`ejg.b`）。下方为 `#dirt` 时**不看** pos 本身。
                    Set<String> dirt = blockTag("dirt");
                    return (l, x, y, z) -> {
                        String n = name(l.getBlock(x, y - 1, z));
                        boolean ok = n != null && (dirt.contains(n) || n.equals("farmland"));
                        if (!ok) WS_FAIL.merge("below=" + (n == null ? "<null>" : n), 1L, Long::sum);
                        return ok;
                    };
                }
                // 其余方块（无自定义 canSurvive）：原版 `BlockBehaviour` 默认返回 true。
                return (l, x, y, z) -> true;
            }
            case "replaceable":
            case "replaceable_matching": {
                int[] off = offset(o);
                return (l, x, y, z) ->
                    canEnter(l.getBlock(x + off[0], y + off[1], z + off[2]));
            }
            case "solid": {
                int[] off = offset(o);
                return (l, x, y, z) ->
                    BlockStateHelper.isSolidOpaque(l.getBlock(x + off[0], y + off[1], z + off[2]));
            }
            case "has_sturdy_face": {
                String dir = o.has("direction") ? o.get("direction").getAsString() : "up";
                int[] d = dirOffset(dir);
                return (l, x, y, z) ->
                    BlockStateHelper.isSolidOpaque(
                        l.getBlock(x + d[0], y + d[1], z + d[2]));
            }
            case "inside_world_bounds": {
                int[] off = offset(o);
                return (l, x, y, z) -> {
                    int yy = y + off[1];
                    return yy >= l.getMinY() && yy < l.getMinY() + l.getHeight();
                };
            }
            default:
                // heightmap 等 JSON 中出现的其余类型安全跳过
                unsupported.add("predicate." + type);
                return (l, x, y, z) -> true;
        }
    }

    private static void addId(Set<Integer> ids, String name) {
        int id = BlockStateHelper.getDefault(strip(name));
        if (id != 0 || "air".equals(strip(name))) {
            if ("air".equals(strip(name))) { ids.add(0); ids.add(BlockStateHelper.getDefault("cave_air")); }
            else ids.add(id);
        }
    }

    private static int[] offset(JsonObject o) {
        if (!o.has("offset")) return new int[]{0, 0, 0};
        JsonArray a = o.getAsJsonArray("offset");
        return new int[]{a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()};
    }

    private static int[] dirOffset(String dir) {
        return switch (dir) {
            case "down" -> new int[]{0, -1, 0};
            case "up" -> new int[]{0, 1, 0};
            case "north" -> new int[]{0, 0, -1};
            case "south" -> new int[]{0, 0, 1};
            case "west" -> new int[]{-1, 0, 0};
            case "east" -> new int[]{1, 0, 0};
            default -> new int[]{0, 0, 0};
        };
    }

    public static String name(int stateId) {
        String n = BlockStateHelper.getName(stateId);
        return n == null ? null : strip(n);
    }

    public static boolean isWaterName(String n) {
        return n != null && (n.equals("water") || n.equals("flowing_water")
            || n.equals("bubble_column") || n.equals("kelp") || n.equals("seagrass")
            || n.equals("tall_seagrass"));
    }

    public static boolean isLavaName(String n) { return n != null && n.contains("lava"); }

    /** 目标格是否可被 feature 进入（空气或原版可替换方块）。 */
    public static boolean canEnter(int stateId) {
        if (stateId == 0) return true;
        String n = name(stateId);
        if (n == null) return false;
        if (n.contains("air")) return true;
        return BlockStateHelper.isReplaceable(n);
    }

    /** 近似 canSurvive 的支撑判定：下方为固体完整方块。 */
    public static boolean hasSolidTop(WorldGenLevel l, int x, int y, int z) {
        return BlockStateHelper.isSolidOpaque(l.getBlock(x, y, z));
    }

    /**
     * ★★★【#134】原版 `VegetationBlock.mayPlaceOn` 的**忠实移植**：下方 ∈ `#dirt ∪ {farmland}`。
     *
     * <p>字节码取证（1.21.11）：`ejg.b(eoh soil, dvt, is)` =
     * <pre>return soil.a(bdp.ae [BlockTags.DIRT]) || soil.a(dzs.cZ [Blocks.FARMLAND]);</pre>
     * `BushBlock`(`eaa`) / `DoublePlantBlock`(`ecb`) / `FlowerBlock`(`ecy`) 都继承这条规则，
     * `SimpleBlockFeature` 落块前调用的正是 `state.canSurvive(level,pos)` ⇒ 就是这条。
     *
     * <p>★ 旧的 {@link #hasSolidTop}（任意固体顶面）**过宽**：石头上、沙子上、雪块上都能通过。
     * 实测 `beach` 群系真值 **0** 株 `short_grass`，我方 **26** 株（全落在沙上）。
     */
    public static boolean hasDirtSoil(WorldGenLevel l, int x, int y, int z) {
        String bn = name(l.getBlock(x, y - 1, z));
        if (bn == null) return false;
        return bn.equals("farmland") || blockTag("dirt").contains(bn);
    }

    /**
     * ★★★【#134】哪些方块的原版 `canSurvive` 是 `#dirt ∪ {farmland}`。
     *
     * <p>**只登记 VegetationBlock 家族**（字节码确认继承链 `eaa`/`ecb`/`ecy`/`ego` → `ejg`）：
     * 草/蕨/双高植物/花/树苗/灌木。**不含**蘑菇（`MushroomBlock` 覆写为 `#mushroom_grow_block`）、
     * 仙人掌（`#sand`）、枯木（`#dead_bush_may_place_on`）、甘蔗（自带规则）、
     * 下界根须/菌索（`#nylium` 系）、睡莲/孢子花/地衣/藤蔓（附着类）。
     */
    public static boolean needsDirtSoil(String n) {
        if (n == null) return false;
        return switch (n) {
            case "short_grass", "tall_grass", "fern", "large_fern",
                 "dandelion", "poppy", "blue_orchid", "allium", "azure_bluet",
                 "red_tulip", "orange_tulip", "white_tulip", "pink_tulip",
                 "oxeye_daisy", "cornflower", "lily_of_the_valley", "torchflower",
                 "wither_rose", "open_eyeblossom", "closed_eyeblossom",
                 "bush", "firefly_bush", "wildflowers", "pink_petals", "leaf_litter",
                 "sweet_berry_bush",
                 "oak_sapling", "spruce_sapling", "birch_sapling", "jungle_sapling",
                 "acacia_sapling", "cherry_sapling", "dark_oak_sapling", "pale_oak_sapling" -> true;
            default -> false;
        };
    }

    /**
     * 方块是否需要"下方为固体"才能存在 —— 原版 {@code BlockState.canSurvive(level,pos)} 的近似。
     *
     * <p>★ 2026-10-24：`simple_block` 原来用的是 {@link #plantLike}，而它<b>不含蘑菇/花/作物</b>
     * （那些方块不是 replaceable，也匹配不到任何后缀规则）⇒ 特征把蘑菇、花直接放进半空。
     * 实测下界 `red_mushroom_nether`（rarity 1/2 + tries=96）每区块产出 51~65 个红蘑菇，
     * 真值 4 个区块一共只有 7 个；`patch_fire` 也超量 10 倍。
     *
     * <p>这里改为**显式列举**（枚举了全部 `simple_block` 实际放置的 23 种方块 + 常见作物），
     * 并显式排除"附着/悬挂"类（睡莲浮在水面、孢子花挂天花板、藤蔓/发光地衣贴面）。
     */
    public static boolean needsSupportBelow(String n) {
        if (n == null) return false;
        // 悬挂/附着/浮水类: 不要求下方固体
        if (n.equals("lily_pad") || n.equals("spore_blossom")
            || n.equals("glow_lichen") || n.contains("vine")
            || n.contains("hanging") || n.equals("sea_pickle")
            || n.contains("coral_fan")) {
            return false;
        }
        if (plantLike(n)) return true;
        return switch (n) {
            case "blue_orchid", "brown_mushroom", "red_mushroom", "bush", "closed_eyeblossom",
                 "open_eyeblossom", "crimson_roots", "warped_roots", "nether_sprouts",
                 "dead_bush", "firefly_bush", "large_fern", "lilac", "lily_of_the_valley",
                 "peony", "rose_bush", "sunflower", "short_grass", "tall_grass", "fern",
                 "sweet_berry_bush", "melon", "pumpkin", "cactus",
                 "wheat", "carrots", "potatoes", "beetroots", "torchflower_crop",
                 "pitcher_crop", "pumpkin_stem", "melon_stem",
                 "dandelion", "poppy", "azure_bluet", "allium", "oxeye_daisy",
                 "cornflower", "wither_rose", "torchflower",
                 "red_tulip", "orange_tulip", "white_tulip", "pink_tulip",
                 "fire", "soul_fire" -> true;
            default -> n.endsWith("_flower") || n.endsWith("_mushroom")
                || n.endsWith("_roots") || n.endsWith("_sprouts")
                || n.endsWith("_sapling") || n.endsWith("_fungus");
        };
    }

    public static boolean plantLike(String n) {
        if (n == null) return false;
        return BlockStateHelper.isReplaceable(n)
            || n.endsWith("_sapling") || n.endsWith("_propagule")
            || n.endsWith("_fungus") || n.endsWith("_coral")
            || n.contains("dripleaf") || n.equals("dead_bush")
            || n.equals("bamboo") || n.equals("sugar_cane")
            || n.equals("glow_lichen") || n.equals("vine")
            || n.endsWith("_sign");
    }

    public static boolean liquid(int stateId) {
        String n = name(stateId);
        return n != null && (isWaterName(n) || isLavaName(n));
    }

    /** 方块 tag 递归解析（json/minecraft/tags/block/<name>.json）。 */
    public static Set<String> blockTag(String tagNameNoPrefix) {
        return BLOCK_TAG_CACHE.computeIfAbsent(tagNameNoPrefix, t -> resolveTag(t, 0));
    }

    private static Set<String> resolveTag(String tag, int depth) {
        Set<String> out = new HashSet<>();
        if (depth > 5) return out;
        File f = new File(TAG_DIR + tag + ".json");
        if (!f.exists()) {
            // 兼容子目录 tag（如 wool 是单文件；shulker_boxes 等在根目录）
            return out;
        }
        try (FileInputStream fis = new FileInputStream(f);
             InputStreamReader r = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
            JsonObject json = com.google.gson.JsonParser.parseReader(r).getAsJsonObject();
            if (!json.has("values")) return out;
            for (JsonElement e : json.getAsJsonArray("values")) {
                String v = e.getAsString();
                if (v.startsWith("#")) {
                    out.addAll(resolveTag(strip(v.substring(1)), depth + 1));
                } else {
                    out.add(strip(v));
                }
            }
        } catch (Exception ignored) {}
        return out;
    }
}
