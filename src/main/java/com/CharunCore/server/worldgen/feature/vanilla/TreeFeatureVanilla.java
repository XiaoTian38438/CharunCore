package com.CharunCore.server.worldgen.feature.vanilla;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 原版 TreeFeature 的移植（对照 mapping/cfr-source .../feature/TreeFeature.java 与
 * trunkplacer/foliageplacer/treedecorator 包）。支持 oak/birch/fancy_oak/spruce/pine/
 * mega_pine/mega_spruce/jungle/dark_oak/acacia/cherry/azalea 的配置字段。
 */
public final class TreeFeatureVanilla {

    private TreeFeatureVanilla() {}

    private static final java.util.Set<String> UNSUPPORTED_FIELDS =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static java.util.Set<String> unsupportedFields() { return UNSUPPORTED_FIELDS; }

    private static void unsup(String f) { UNSUPPORTED_FIELDS.add(f); }

    private static String strip(String s) { return FeaturePipeline.strip(s); }

    // ── state providers ─────────────────────────────────────────────

    private record SP(int[] states, double[] weights, String intProp, int propMin, int propMax) {
        int sample(RandomSource rng) {
            if (states.length == 1) {
                if (intProp != null) return withInt(states[0], rng.nextInt(propMax - propMin + 1) + propMin);
                return states[0];
            }
            double total = 0;
            for (double w : weights) total += w;
            double r = rng.nextDouble() * total;
            for (int i = 0; i < states.length; i++) {
                r -= weights[i];
                if (r <= 0) {
                    if (intProp != null) return withInt(states[i], rng.nextInt(propMax - propMin + 1) + propMin);
                    return states[i];
                }
            }
            return states[states.length - 1];
        }
    }

    private static int withInt(int state, int v) {
        // 常见整数属性猜测：candles/age/pickles 由调用方传入属性名时才生效；此处默认 age
        return BlockStateHelper.withProp(state, "age", String.valueOf(v));
    }

    private static SP parseSP(JsonElement el) {
        JsonObject o = el.getAsJsonObject();
        String t = FeaturePipeline.strip(o.get("type").getAsString());
        switch (t) {
            case "simple_state_provider": {
                return new SP(new int[]{stateOf(o.getAsJsonObject("state"))}, new double[]{1}, null, 0, 0);
            }
            case "weighted_state_provider": {
                JsonArray entries = o.getAsJsonArray("entries");
                int n = entries.size();
                int[] st = new int[n];
                double[] w = new double[n];
                for (int i = 0; i < n; i++) {
                    JsonObject e = entries.get(i).getAsJsonObject();
                    st[i] = stateOf(e.getAsJsonObject("data"));
                    w[i] = e.get("weight").getAsDouble();
                }
                return new SP(st, w, null, 0, 0);
            }
            case "randomized_int_state_provider": {
                SP base = parseSP(o.get("source"));
                JsonObject ip = o.getAsJsonObject("property");
                String name = strip(ip.get("name").getAsString());
                int lo, hi;
                if (ip.has("values") && ip.get("values").isJsonArray()) {
                    lo = ip.getAsJsonArray("values").get(0).getAsInt();
                    hi = ip.getAsJsonArray("values").get(1).getAsInt();
                } else {
                    JsonObject vs = ip.getAsJsonObject("values");
                    lo = vs.get("min_inclusive").getAsInt();
                    hi = vs.get("max_inclusive").getAsInt();
                }
                return new SP(base.states(), base.weights(), name.equals("age") ? null : name, lo, hi);
            }
            default: {
                unsup("state_provider." + t);
                return new SP(new int[]{0}, new double[]{1}, null, 0, 0);
            }
        }
    }

    private static int stateOf(JsonObject stateObj) {
        String name = FeaturePipeline.strip(stateObj.get("Name").getAsString());
        int st = BlockStateHelper.getDefault(name);
        if (stateObj.has("Properties")) {
            for (var e : stateObj.getAsJsonObject("Properties").entrySet()) {
                st = BlockStateHelper.withProp(st, e.getKey(), e.getValue().getAsString());
            }
        }
        return st;
    }

    // ── 放置主流程 ──────────────────────────────────────────────────

    /** 【诊断】树种计数：`foliage_provider` 的方块名 → 调用次数（恒开，名字有界）。 */
    public static final java.util.Map<String, Long> TREE_SPECIES =
        new java.util.concurrent.ConcurrentHashMap<>();

    public static boolean place(JsonObject cfg, WorldGenLevel level, int x, int y, int z, RandomSource rng) {
        SP trunkProvider = parseSP(cfg.get("trunk_provider"));
        SP foliageProvider = parseSP(cfg.get("foliage_provider"));
        SP dirtProvider = cfg.has("dirt_provider")
            ? parseSP(cfg.get("dirt_provider")) : null;
        JsonObject trunkPlacer = cfg.getAsJsonObject("trunk_placer");
        String tp = FeaturePipeline.strip(trunkPlacer.get("type").getAsString());
        int baseH = trunkPlacer.has("base_height") ? trunkPlacer.get("base_height").getAsInt() : 4;
        int randA = trunkPlacer.has("height_rand_a") ? trunkPlacer.get("height_rand_a").getAsInt() : 0;
        int randB = trunkPlacer.has("height_rand_b") ? trunkPlacer.get("height_rand_b").getAsInt() : 0;
        JsonObject foliagePlacer = cfg.getAsJsonObject("foliage_placer");
        String fp = FeaturePipeline.strip(foliagePlacer.get("type").getAsString());
        // 【诊断】树种计数（按 trunk_provider 的方块名 + foliage 类型）
        {
            String species = "?";
            try {
                JsonObject tpv = cfg.getAsJsonObject("trunk_provider");
                if (tpv != null && tpv.has("state") && tpv.get("state").isJsonObject()) {
                    com.google.gson.JsonElement nm =
                        tpv.getAsJsonObject("state").get("Name");
                    if (nm != null) species = FeaturePipeline.strip(nm.getAsString());
                }
            } catch (RuntimeException ignored) { }
            TREE_SPECIES.merge(species + "/" + fp, 1L, Long::sum);
        }
        // ★★★【#46 续 17】`radius` / `offset` / `trunk_height` 在原版里是
        //   **IntProvider**（`fbo.e`/`fbo.f` = `cch.b(0,16)`、`fbu.b` = `cch.b(0,24)`），
        //   真实 JSON 写的就是 `{"type":"minecraft:uniform","min_inclusive":2,"max_inclusive":3}`。
        //   旧代码用 `foliagePlacer.get("radius").getAsInt()` —— 对 JsonObject 调用会**抛异常**
        //   （`feature_error.tree`），整棵树直接失败；即使不抛也**少消耗 3 次 RNG**
        //   ⇒ 之后所有树的位置全部错位。
        IntProviders.IntProvider radiusP = IntProviders.opt(foliagePlacer, "radius", 2, null);
        IntProviders.IntProvider offsetP = IntProviders.opt(foliagePlacer, "offset", 0, null);
        IntProviders.IntProvider trunkHeightP = IntProviders.opt(foliagePlacer, "trunk_height", 0, null);
        // ★★★【RNG 顺序修复 · 2026-10-20】原版各 `foliageHeight(rng, height, cfg)` 的实现：
        //   - `BlobFoliagePlacer` / `FancyFoliagePlacer`：`return this.height;` ——
        //     配置里的 **`height` 常量，完全不消耗随机数**；
        //   - `SpruceFoliagePlacer`：`max(4, height - trunk_height.sample(rng))` —— 消耗 1 次。
        //   旧实现把 blob/fancy 写成 `offsetP.sample(rng)` ⇒ **每棵树多消耗 1 次随机数**
        //   ⇒ 整片森林从第一棵树起 RNG 流就偏（这是"树位置全不对"的又一层根因）。
        IntProviders.IntProvider foliageHeightP = IntProviders.opt(foliagePlacer, "height", 0, null);
        // ★ `MegaPineFoliagePlacer.foliageHeight()` = `crown_height.sample(rng)`（消耗 1 次），
        //   字段名不是 `height` —— 必须单独取。
        IntProviders.IntProvider crownHeightP = IntProviders.opt(foliagePlacer, "crown_height", 0, null);
        // ★ `RandomSpreadFoliagePlacer.foliageHeight()` = `foliage_height.sample(rng)`（字段名不同！）
        IntProviders.IntProvider spreadHeightP = IntProviders.opt(foliagePlacer, "foliage_height", 0, null);
        boolean ignoreVines = !cfg.has("ignore_vines") || cfg.get("ignore_vines").getAsBoolean();

        // ★ 树干高度必须先算出来：原版的 freeHeightScan 需要它（扫描要遍历 0..height+1）。
        int height = baseH + rng.nextInt(randA + 1) + rng.nextInt(randB + 1);
        if (height < 1) height = 1;
        // ★★ 调试必须打印**全部候选**，不能只打印被拒的：本会话曾因只看 REJECT 行
        //    把接受率算成 78%（实际 59%），并据此得出错误的「2×」结论。
        if (System.getProperty("charun.jsonDebug") != null) {
            System.out.println("[cand] tp=" + tp + " fp=" + fp + " x=" + x + " y=" + y + " z=" + z
                + " h=" + height);
        }

        // ★ 原版采样顺序（`TreeFeature.place` → `FoliagePlacer.createFoliage`）：
        //   trunkHeight(上面 2 次) → foliageHeight(1) → radius(1) → offset(1)。
        //   其中 `foliageHeight` = `foliagePlacer.foliageHeight(rng, height, cfg)`：
        //   spruce/pine 系为 `max(4, height - trunk_height.sample(rng))`，其余为 `offset` 派生。
        //   ★ `validTreePos` **不消耗 RNG**，所以把采样提到它前面**不改变随机流**，
        //     却能拿到真实 radius 用于足迹检查。
        boolean spruceLike = fp.contains("spruce") || fp.contains("pine");
        // ★★★【2026-10-25 修复】`pine_foliage_placer`（混淆 `fbs`）与
        //   `spruce_foliage_placer`（`fbu`）是**两个不同的类**，三个方法全都不一样。
        //   旧实现把 pine 当 spruce ⇒ 三重错误（实测 jsonVeg=true 下
        //   spruce_leaves 132% / spruce_log 123%）：
        //     ① `foliageHeight`：`fbu` = `max(4, height - trunk_height.sample(rng))`，
        //        而 `fbs` = **`height.sample(rng)`**（字段名是 `height`！）。
        //        pine 的 JSON 里**没有 trunk_height 字段** ⇒ `opt(...,"trunk_height",0,null)`
        //        取默认 0 ⇒ foliageHeight = max(4, 6..10) = 6..10，
        //        而原版 pine 是 **3..4**（行数多 1 倍以上 ⇒ 叶子严重过密）。
        //     ② `foliageRadius`：`fbs` = `radius.sample(rng) + rng.nextInt(max(k+1,1))`
        //        （`fbo.a(bgr,int)` 的上覆写，**多消耗 1 次随机数**），旧实现完全没这次抽取。
        //     ③ `createFoliage` 半径序列：`fbu` 是"锯齿递增"（0,1,0,1,2,1,2,3…），
        //        `fbs` 是"窄塔"（0,1,1,…,1,0），见 `pineFoliageVanilla`。
        boolean isPine = fp.equals("pine_foliage_placer");
        int sampledTrunkHeight = trunkHeightP.sample(rng);   // pine 的 JSON 无此字段 => 常量 0，不消耗
        int foliageHeight;
        if (fp.equals("spruce_foliage_placer")) {
            foliageHeight = Math.max(4, height - sampledTrunkHeight);
        } else if (isPine) {
            foliageHeight = foliageHeightP.sample(rng);      // `height` uniform(3,4)，消耗 1 次
        } else if (fp.equals("mega_pine_foliage_placer")) {
            foliageHeight = crownHeightP.sample(rng);        // crown_height（消耗 1 次）
        } else if (fp.equals("random_spread_foliage_placer")) {
            foliageHeight = spreadHeightP.sample(rng);       // foliage_height（常量则 0 消耗）
        } else {
            foliageHeight = foliageHeightP.sample(rng);      // 常量 → 不消耗
        }
        int radius = radiusP.sample(rng);
        if (isPine) {
            // `fbs.a(bgr, int)` = `super.foliageRadius(rng, k) + rng.nextInt(max(k+1,1))`
            //   => radius = radius.sample(rng) + rng.nextInt(max(k+1,1))，k = height - foliageHeight
            radius += rng.nextInt(Math.max(height - foliageHeight + 1, 1));
        }                          // ②
        int offset = offsetP.sample(rng);                          // ③

        // ★★★【#46 续 18】真正的原版检查 = `TreeFeature`（**`ezj`**，不是 `ewy`！）
        //   `ezj.a(dxn,bgr,is,BiConsumer,BiConsumer,fbo$b,fay)`：
        //     int trunkHeight  = trunkPlacer.getTreeHeight(rng);
        //     int foliageHeight= foliagePlacer.foliageHeight(rng, trunkHeight, cfg);
        //     int radius       = foliagePlacer.foliageRadius(rng, trunkHeight - foliageHeight);
        //     if (minY < level.minY+1 || maxY > level.maxY+1) return false;
        //     int free = freeHeightScan(level, trunkHeight, pos, cfg);      // ← 真正的检查
        //     if (free < trunkHeight && (minClipped.isEmpty() || free < minClipped.get()))
        //         return false;
        //
        //   `freeHeightScan`：从 h=0 扫到 trunkHeight+1，半径取
        //   `minimumSize.getSizeAtHeight(trunkHeight, h)`（two_layers：`h<limit ? lower : upper`），
        //   每格必须满足 `trunkPlacer.canPlace(level,pos) || (ignore_vines && isVine)`；
        //   一旦不满足就返回 `h - 2`。
        //
        //   ★ 教训：`ewy` 是 **HugeFungusFeature**（其配置类 `fae` 是 `cap_provider`/`stem_provider`），
        //     不是 TreeFeature —— 我之前按 `ewy` 写的「足迹必须 air/#leaves」是**错的**，
        //     导致大量本该放下的树被拒（实测只放下真值的 54%）。
        int minY = level.getMinY();
        int maxY = level.getMinY() + level.getHeight() - 1;
        if (y < minY + 1 || y + height + 1 > maxY + 1) return false;

        int freeHeight = freeHeightScan(level, height, x, y, z, cfg);
        int minClipped = minClippedHeight(cfg);
        if (freeHeight < height && (minClipped < 0 || freeHeight < minClipped)) {
            if (System.getProperty("charun.jsonDebug") != null) {
                System.out.println("[tree] x=" + x + " y=" + y + " z=" + z + " tp=" + tp
                    + " REJECT(free=" + freeHeight + "/" + height + ")");
            }
            return false;
        }

        // dirt 层替换 —— ★ 必须带原版 `setDirt` 的 `#dirt` tag 守卫。
        //   原版 `TreeFeature.setDirt`：
        //     if (!config.forceDirt() && level.getBlockState(pos).is(BlockTags.DIRT)) return;
        //   `#dirt` tag 含 grass_block / podzol / coarse_dirt / mycelium / moss_block /
        //   rooted_dirt —— 也就是说**草地上的树不会把草方块换成泥土**。
        //   旧实现无条件 3x3 全换 ⇒ 每棵树吃掉最多 9 个 grass_block：
        //   实测（6x6 区块、seed 1234567）grass_block 真值 6129 / 我方 5277（86.1%），
        //   dirt 相应偏多。加了守卫后两者都回到真值附近。
        //   ★ 跳过时不 sample，与原版一致（getState 只在真正写方块的分支里调用），
        //     所以不会额外消耗随机数。
        if (dirtProvider != null && y > level.getMinY()) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    String below = BlockStateHelper.getName(level.getBlock(x + dx, y - 1, z + dz));
                    // ① 已是 #dirt tag 内的土壤（grass_block/podzol/…）→ 不动
                    if (below != null && BlockPredicates.blockTag("dirt").contains(below)) continue;
                    // ② 空气/液体/树叶 → 不动（原版只对树干正下方那 1 格 setDirt，
                    //    绝不会在空气里凭空铺出一层泥土）
                    if (below == null || "air".equals(below) || "cave_air".equals(below)
                        || "water".equals(below) || "lava".equals(below)
                        || below.endsWith("_leaves") || below.endsWith("_log")
                        || below.endsWith("_wood") || below.endsWith("_stem")
                        || below.endsWith("_hyphae")) {
                        continue;
                    }
                    trySet(level, x + dx, y - 1, z + dz, dirtProvider.sample(rng), true);
                }
            }
        }

        // ★★★【#46 续 19】忠实移植路径：`StraightTrunkPlacer` + `Spruce/PineFoliagePlacer`。
        //   原版（`fdj.a` / `fbu.a` / `fbo.a`）：
        //     placeTrunk: setDirt(pos.below()) → height 根 log（`pos.above(0..h-1)`，只替换
        //                 `isAir || #replaceable_by_trees`）→ 附件 `Attachment(pos.above(height),0,false)`
        //     createFoliage: `r = rng.nextInt(2)`（★ 唯一的一次 RNG）；
        //                    `h` 从 `offset` 递减到 `-foliageHeight`，每层放一个半径 `r` 的盘；
        //                    盘内 `shouldSkipLocation = (dx==radius && dz==radius && radius>0)`；
        //                    放叶只替换 `isAir || #replaceable_by_trees`（且原方块非 persistent）。
        //   ★ 手写版在盘循环里调了 `rng.nextBoolean()`，与 vanilla **完全不同的 RNG 消耗**。
        // ★★★【2026-10-20】`straight_trunk_placer` + `blob_foliage_placer`（橡树/白桦/丛林等）
        //   忠实移植：原版 `BlobFoliagePlacer.createFoliage`（反编译 `fbj`）：
        //     for (i = offset; i >= offset - foliageHeight; i--)
        //         j = max(0, radius + radiusOffset - 1 - i / 2);   // i/2 整除 ⇒ 每 2 层 +1
        //         placeLeavesRow(pos, j, i, doubleTrunk);
        //   而 `FoliagePlacer.placeLeavesRow`（`fbo.a`）：
        //     for (dx = -r; dx <= r + pad; dx++)
        //       for (dz = -r; dz <= r + pad; dz++) {
        //         if (|dx|==r && |dz|==r && (rng.nextInt(2)==0 || yOffset==0)) continue;  // 四角 50%
        //         set(只替换 air / #replaceable_by_trees)
        //       }
        //   ★ 旧 `blobFoliage` 用**椭球**判定、**不消耗** nextInt(2)、且跳过树干 ⇒
        //     RNG 流从第一棵树起就与原版不同，整片森林位置全偏。
        // ★★★【2026-10-20】`fancy_trunk_placer` + `fancy_foliage_placer`（大橡树）
        //   忠实移植自 `FancyTrunkPlacer` / `FancyFoliagePlacer` 的 **javap 字节码**：
        //   RNG 消耗 = 每个分支候选 **2 次 `nextFloat`**（角度 + 半径），`placeLog` 不消耗。
        //   （★ CFR 产物把 `bgr.i()` 误标成 nextDouble，必须以字节码为准。）
        // ★★★【2026-10-20】`bending_trunk_placer`（杜鹃树 azalea_tree）
        //   原版 `BendingTrunkPlacer.placeTrunk`：
        //     dir = HORIZONTAL[random.nextInt(4)]; maxH = height - 1;
        //     for (i = 0..maxH) {
        //         if (i + 1 >= maxH + random.nextInt(2)) m.move(dir);   // ★ 每层都消耗 nextInt(2)
        //         if (isFree(m)) placeLog(m);
        //         if (i >= min_height_for_leaves) list.add(attachment(m.immutable()));
        //         m.move(UP);
        //     }
        //     int bend = bend_length.sample(random);
        //     for (i = 0..bend) { if (isFree(m)) placeLog(m); list.add(attachment); m.move(dir); }
        if ("bending_trunk_placer".equals(tp)) {
            placeVanillaBending(level, trunkProvider, foliageProvider, dirtProvider, rng,
                x, y, z, freeHeight, foliageHeight, radius, offset, cfg);
            return true;
        }
        // ★★★【2026-10-20】`bush_foliage_placer`（丛林灌木）
        //   原版 `BushFoliagePlacer.createFoliage`：
        //     for (i = offset; i >= offset - foliageHeight; i--)
        //         r = radius + radiusOffset + 1 - i;  placeLeavesRow(pos, r, i, doubleTrunk);
        //   跳过判定走父类（`dx==r && dz==r && nextInt(2)==0`）。
        if (fp.equals("bush_foliage_placer")) {
            for (int i = 0; i < height; i++) {
                trySet(level, x, y + i, z, trunkProvider.sample(rng), false);
            }
            for (int i = offset; i >= offset - foliageHeight; i--) {
                int r = radius + 1 - i;
                if (r < 0) continue;
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (dx == r && dz == r && (rng.nextInt(2) == 0 || i == 0)) continue;
                        tryLeafVanilla(level, x + dx, y + height - 1 + i, z + dz,
                            foliageProvider.sample(rng));
                    }
                }
            }
            return true;
        }
        // ★★★【2026-10-20】`mega_jungle_trunk_placer` + `jungle_foliage_placer`（巨型丛林树）
        //   ★ 原版 `jungle_foliage_placer` 与 `mega_jungle_foliage_placer` **共用
        //     `MegaJungleFoliagePlacer` 类**（`FoliagePlacerType` 里两个名字指向同一实现）。
        //   `MegaJungleTrunkPlacer extends GiantTrunkPlacer`：先做 Giant 的 2×2 树干，
        //   再按 `nextInt(4)` 步长螺旋生成侧枝（每枝 `nextFloat` 角度 + 5 段 log），
        //   侧枝附件 `radiusOffset = -2`、`doubleTrunk = false`。
        if ("mega_jungle_trunk_placer".equals(tp)
            && (fp.equals("jungle_foliage_placer") || fp.equals("mega_jungle_foliage_placer"))) {
            placeVanillaMegaJungle(level, trunkProvider, foliageProvider, dirtProvider, rng,
                x, y, z, freeHeight, foliageHeight, radius, offset, cfg);
            return true;
        }
        // ★★★【2026-10-20】`giant_trunk_placer` + `mega_pine_foliage_placer`（巨型松/巨型云杉）
        //   `GiantTrunkPlacer` **不消耗随机数**（2×2 树干 + 4 次 setDirt），
        //   返回单个附件 `(pos.above(height), 0, doubleTrunk=true)`。
        if ("giant_trunk_placer".equals(tp) && fp.equals("mega_pine_foliage_placer")) {
            placeVanillaGiant(level, trunkProvider, foliageProvider, dirtProvider, rng,
                x, y, z, freeHeight, foliageHeight, radius, offset, cfg);
            return true;
        }
        // ★★★【2026-10-20】`upwards_branching_trunk_placer` + `cherry_foliage_placer`（樱花/红树）
        //   ★ 字节码确认 `is$a.j:()Lis;`（**无参**）= `immutable()`，不是 `move()` ——
        //     所以每个分支附件都是**独立的新坐标**（CFR 里该方法名被错误映射）。
        //   RNG：每层 `nextFloat()`（放成功且非顶层时）→ 若成立：
        //        `nextInt(4)` 方向 + `extra_branch_length.sample` ×2 + `extra_branch_steps.sample`。
        if ("upwards_branching_trunk_placer".equals(tp) && fp.equals("cherry_foliage_placer")) {
            placeVanillaCherry(level, trunkProvider, foliageProvider, dirtProvider, rng,
                x, y, z, freeHeight, foliageHeight, radius, offset, cfg);
            return true;
        }
        // ★★★【2026-10-20】`random_spread_foliage_placer`（红树等）
        //   原版 `RandomSpreadFoliagePlacer.createFoliage`：
        //     for (i = 0; i < leaf_placement_attempts; i++) {
        //         m.setWithOffset(pos,
        //             nextInt(radius) - nextInt(radius),
        //             nextInt(foliageHeight) - nextInt(foliageHeight),
        //             nextInt(radius) - nextInt(radius));
        //         setBlock(...);   // 不判可替换性之外的任何条件
        //     }
        //   ★ 每次尝试消耗 **6 次 nextInt**；`pos` **不加 offset**。
        if (fp.equals("random_spread_foliage_placer")) {
            int attempts = foliagePlacer.has("leaf_placement_attempts")
                ? foliagePlacer.get("leaf_placement_attempts").getAsInt() : 128;
            int fy = y + height - 1;
            for (int i = 0; i < attempts; i++) {
                int dx = rng.nextInt(Math.max(1, radius)) - rng.nextInt(Math.max(1, radius));
                int dy = rng.nextInt(Math.max(1, foliageHeight)) - rng.nextInt(Math.max(1, foliageHeight));
                int dz = rng.nextInt(Math.max(1, radius)) - rng.nextInt(Math.max(1, radius));
                tryLeafVanilla(level, x + dx, fy + dy, z + dz, foliageProvider.sample(rng));
            }
            return true;
        }
        // ★★★【2026-10-20】`forking_trunk_placer` + `acacia_foliage_placer`（金合欢）
        //   RNG：nextInt(4)方向 → nextInt(4)分叉高度 → nextInt(3)步数
        //        → nextInt(4)第二方向 → (若不同) nextInt(2) → nextInt(3)
        if ("forking_trunk_placer".equals(tp) && fp.equals("acacia_foliage_placer")) {
            placeVanillaAcacia(level, trunkProvider, foliageProvider, dirtProvider, rng,
                x, y, z, freeHeight, radius, offset, cfg);
            return true;
        }
        // ★★★【2026-10-20】`dark_oak_trunk_placer` + `dark_oak_foliage_placer`（深色橡树）
        //   RNG 顺序（字节码/源码核对）：nextInt(4) 方向 → nextInt(4) → nextInt(3)
        //   → 每枝条 nextInt(3)（>0 跳过）→ nextInt(3)+2 → 树冠 nextBoolean（仅 1 次）
        if ("dark_oak_trunk_placer".equals(tp) && fp.equals("dark_oak_foliage_placer")) {
            placeVanillaDarkOak(level, trunkProvider, foliageProvider, dirtProvider, rng,
                x, y, z, freeHeight, radius, offset, cfg);
            return true;
        }
        if ("fancy_trunk_placer".equals(tp) && fp.equals("fancy_foliage_placer")) {
            placeVanillaFancy(level, trunkProvider, foliageProvider, dirtProvider, rng,
                x, y, z, freeHeight, foliageHeight, radius, offset, cfg);
            return true;
        }
        if ("straight_trunk_placer".equals(tp) && fp.equals("blob_foliage_placer")) {
            placeVanillaBlob(level, trunkProvider, foliageProvider, dirtProvider, rng,
                x, y, z, freeHeight, foliageHeight, radius, offset, cfg);
            return true;
        }
        if ("straight_trunk_placer".equals(tp)
            && (fp.equals("spruce_foliage_placer") || fp.equals("pine_foliage_placer"))) {
            // ★ 原版传给 `placeTrunk` / `createFoliage` 的是 **freeHeight**（可能被裁剪），
            //   不是 `trunkHeight`（`ezj.a` 里 `$$15 = this.a(level, trunkHeight, rootPos, cfg)`）。
            placeVanillaSpruce(level, trunkProvider, foliageProvider, dirtProvider, rng,
                x, y, z, freeHeight, foliageHeight, radius, offset, cfg, fp);
            if (System.getProperty("charun.jsonDebug") != null) {
                System.out.println("[ok] x=" + x + " y=" + y + " z=" + z
                    + " free=" + freeHeight + "/" + height + " fh=" + foliageHeight
                    + " r=" + radius + " off=" + offset);
            }
            return true;
        }

        boolean mega = tp.contains("mega") || tp.equals("giant_trunk_placer");
        int topY = y + height - 1;

        switch (tp) {
            case "straight_trunk_placer" -> {
                placeColumn(level, trunkProvider, rng, x, y, z, height, 0, 0, mega);
                blobFoliage(level, foliageProvider, rng, x, topY, z, radius, offset, height, mega ? 1 : 0);
            }
            case "forking_trunk_placer", "dark_oak_trunk_placer" -> {
                int splitH = Math.max(1, height / 2 + rng.nextInt(2));
                placeColumn(level, trunkProvider, rng, x, y, z, splitH, 0, 0, mega);
                if (mega || tp.equals("dark_oak_trunk_placer")) {
                    placeColumn(level, trunkProvider, rng, x + 1, y, z, splitH, 0, 0, true);
                    placeColumn(level, trunkProvider, rng, x, y, z + 1, splitH, 0, 0, true);
                    placeColumn(level, trunkProvider, rng, x + 1, y, z + 1, splitH, 0, 0, true);
                }
                int branchLen = 1 + rng.nextInt(2);
                for (int s = 0; s < 2; s++) {
                    int dx = (s == 0 || rng.nextBoolean()) ? branchLen : -branchLen;
                    int dz = dx == branchLen ? (rng.nextBoolean() ? branchLen : -branchLen) : branchLen;
                    int bx = x + dx, bz = z + dz;
                    int bh = height - splitH + rng.nextInt(2);
                    placeColumn(level, trunkProvider, rng, bx, y + splitH - 1, bz, bh, 0, 0, mega);
                    blobFoliage(level, foliageProvider, rng, bx, y + splitH + bh - 1, bz,
                        radius, offset, bh, mega ? 1 : 0);
                }
            }
            case "giant_trunk_placer" -> {
                for (int dy = 0; dy < height; dy++) {
                    trySetLog2x2(level, trunkProvider, rng, x, y + dy, z);
                }
                blobFoliage(level, foliageProvider, rng, x + 1, topY, z + 1, radius, offset, height, 1);
            }
            case "mega_jungle_trunk_placer" -> {
                for (int dy = 0; dy < height; dy++) trySetLog2x2(level, trunkProvider, rng, x, y + dy, z);
                for (int b = 0; b < 3 + rng.nextInt(3); b++) {
                    int by = y + height - 8 - b * 3 + rng.nextInt(3);
                    int dx = 1 + rng.nextInt(3), dz = 1 + rng.nextInt(3);
                    int sx = rng.nextBoolean() ? -1 : 1, sz = rng.nextBoolean() ? -1 : 1;
                    for (int k = 0; k <= dx; k++) trySet(level, x + sx * k, by, z, trunkProvider.sample(rng), false);
                    for (int k = 0; k <= dz; k++) trySet(level, x, by, z + sz * k, trunkProvider.sample(rng), false);
                    blobFoliage(level, foliageProvider, rng, x + sx * dx, by, z + sz * dz, 2, 0, 2, 0);
                }
                blobFoliage(level, foliageProvider, rng, x + 1, topY, z + 1, radius, offset, height, 1);
            }
            case "cherry_trunk_placer" -> {
                int lean = rng.nextInt(5) - 2;
                for (int dy = 0; dy < height; dy++) {
                    int off = dy > height / 2 ? Integer.signum(lean) : 0;
                    trySet(level, x + off, y + dy, z, trunkProvider.sample(rng), false);
                    if (dy == height / 2 && lean != 0)
                        trySet(level, x + off, y + dy, z + Integer.signum(lean), trunkProvider.sample(rng), false);
                }
                cherryFoliage(level, foliageProvider, rng, x + Integer.signum(lean), topY + 1, z, radius);
            }
            case "upward_branching_trunk_placer" -> {
                placeColumn(level, trunkProvider, rng, x, y, z, height, 0, 0, false);
                for (int b = 0; b < 2 + rng.nextInt(3); b++) {
                    int by = y + 1 + rng.nextInt(height - 1);
                    int dx = rng.nextInt(3) - 1, dz = rng.nextInt(3) - 1;
                    trySet(level, x + dx, by, z + dz, trunkProvider.sample(rng), false);
                }
                blobFoliage(level, foliageProvider, rng, x, topY, z, radius, offset, height, 0);
            }
            default -> {
                unsup("trunk." + tp);
                placeColumn(level, trunkProvider, rng, x, y, z, height, 0, 0, false);
                blobFoliage(level, foliageProvider, rng, x, topY, z, radius, offset, height, 0);
            }
        }

        // 特定树叶形态
        switch (fp) {
            case "spruce_foliage_placer", "pine_foliage_placer",
                 "mega_pine_foliage_placer", "mega_spruce_foliage_placer" -> {
                boolean pine = fp.startsWith("pine");
                // ★ 复用已采样的值（旧代码又调了一次 `getAsInt()` → 对 JsonObject 抛异常）
                int trunkHeight = spruceLike ? sampledTrunkHeight : height / 2;
                spruceFoliage(level, foliageProvider, rng, x, y, z, height, radius, trunkHeight, pine);
                return true;
            }
            case "acacia_foliage_placer" -> {
                acaciaFoliage(level, foliageProvider, rng, x, topY, z, radius, offset);
                return true;
            }
            default -> { /* 其余已在各分支放置 */ }
        }

        // 树干顶部保证一层叶帽（blob 分支未覆盖的 placer）
        ensureTopCap(level, foliageProvider, rng, x, topY, z, radius);

        // decorators（leave_vine/trunk_vine/cocoa 仅丛林相关，跳过 vine 细节；beehive 概率）
        if (cfg.has("decorators")) {
            for (JsonElement d : cfg.getAsJsonArray("decorators")) {
                JsonObject dj = d.getAsJsonObject();
                String dt = FeaturePipeline.strip(dj.get("type").getAsString());
                if (dt.equals("beehive_decorator") && rng.nextFloat() < dj.get("probability").getAsFloat()) {
                    int hx = x + rng.nextInt(3) - 1, hz = z + rng.nextInt(3) - 1;
                    int hy = y + height - rng.nextInt(2);
                    trySet(level, hx, hy, hz, BlockStateHelper.getDefault("bee_nest"), false);
                } else if (!dt.equals("leave_vine_decorator") && !dt.equals("trunk_vine_decorator")
                    && !dt.equals("cocoa_decorator") && !dt.equals("attached_to_leaves_decorator")
                    && !dt.equals("alter_ground_decorator")) {
                    unsup("decorator." + dt);
                }
            }
        }
        return true;
    }

    // ── 忠实移植：StraightTrunkPlacer + Spruce/PineFoliagePlacer ──────────────

    /** 原版 {@code ezj.d}：{@code isAir() || is(#replaceable_by_trees)}。 */
    private static boolean treeReplaceable(WorldGenLevel l, int x, int y, int z) {
        int st = l.getBlock(x, y, z);
        if (st == 0) return true;
        String n = BlockStateHelper.getName(st);
        if (n == null) return true;
        if (n.equals("air") || n.equals("cave_air") || n.equals("void_air")) return true;
        return BlockPredicates.blockTag("replaceable_by_trees").contains(n);
    }

    /** 原版 {@code fdk.c}：{@code is(#dirt) && !grass_block && !mycelium}。 */
    private static boolean isDirtLike(WorldGenLevel l, int x, int y, int z) {
        String n = BlockStateHelper.getName(l.getBlock(x, y, z));
        if (n == null) return false;
        return BlockPredicates.blockTag("dirt").contains(n)
            && !n.equals("grass_block") && !n.equals("mycelium");
    }

    /**
     * 原版 {@code StraightTrunkPlacer.placeTrunk}（{@code fdj.a}）+ 附件。
     *
     * <pre>
     * setDirt(pos.below());                       // force_dirt || !isDirtLike 时写 dirt_provider
     * for (i = 0; i &lt; height; i++) placeLog(pos.above(i));   // 只替换 isAir || #replaceable_by_trees
     * return new Attachment(pos.above(height), 0, false);
     * </pre>
     * ★ 三个 provider 都是 `simple_state_provider` ⇒ **不消耗 RNG**。
     */
    private static int[] placeStraightTrunkVanilla(WorldGenLevel l, SP trunkProvider, SP dirtProvider,
                                                   RandomSource rng, int x, int y, int z,
                                                   int height, boolean forceDirt) {
        if (dirtProvider != null && (forceDirt || !isDirtLike(l, x, y - 1, z))) {
            l.setBlock(x, y - 1, z, dirtProvider.sample(rng));
        }
        for (int i = 0; i < height; i++) {
            if (treeReplaceable(l, x, y + i, z)) {
                l.setBlock(x, y + i, z, trunkProvider.sample(rng));
            }
        }
        return new int[]{x, y + height, z};
    }

    /**
     * 原版 {@code FoliagePlacer.setFoliage}（{@code fbo.a(dwu,b,bgr,fay,is)}）：
     * 原方块 `persistent=true` 时跳过；否则只在 `isAir || #replaceable_by_trees` 处放叶。
     */
    private static void setFoliageVanilla(WorldGenLevel l, SP foliageProvider, RandomSource rng,
                                          int x, int y, int z) {
        int cur = l.getBlock(x, y, z);
        String cn = cur == 0 ? null : BlockStateHelper.getName(cur);
        if (cn != null && cn.startsWith("persistent=true")) return;   // 玩家放的树叶
        if (!treeReplaceable(l, x, y, z)) return;
        l.setBlock(x, y, z, foliageProvider.sample(rng));
    }

    /**
     * 原版 {@code SpruceFoliagePlacer.createFoliage}（{@code fbu.a}，9 参）。
     *
     * <pre>
     * int r = rng.nextInt(2);                     // ★ 唯一的一次 RNG
     * int r2 = 1, r3 = 0;
     * for (int h = offset; h &gt;= -foliageHeight; --h) {
     *     disc(att.pos(), r, h, att.trunk());
     *     if (r &gt;= r2) { r = r3; r3 = 1; r2 = Math.min(r2 + 1, radius + att.radiusOffset()); }
     *     else ++r;
     * }
     * </pre>
     * `disc` 的 `shouldSkipLocation` = {@code dx == radius && dz == radius && radius > 0}（**不耗 RNG**）。
     */
    private static void spruceFoliageVanilla(WorldGenLevel l, SP foliageProvider, RandomSource rng,
                                             int ax, int ay, int az, int foliageHeight,
                                             int radius, int offset) {
        int r = rng.nextInt(2);
        int r2 = 1, r3 = 0;
        for (int h = offset; h >= -foliageHeight; --h) {
            spruceLeafRowVanilla(l, foliageProvider, rng, ax, ay + h, az, r);
            if (r >= r2) {
                r = r3;
                r3 = 1;
                r2 = Math.min(r2 + 1, radius);   // att.radiusOffset() == 0
            } else {
                ++r;
            }
        }
    }

    /**
     * pine_foliage_placer（混淆 fbs）的 createFoliage —— 与 spruce_foliage_placer
     * （fbu，见 spruceFoliageVanilla）不是同一个算法：
     *   int r = 0;
     *   for (int l = offset; l >= offset - foliageHeight; --l) {   // 下界是 offset-fh
     *       placeLeavesRow(..., attachment.pos(), r, l, doubleTrunk);
     *       if (r >= 1 && l == offset - foliageHeight + 1) { r--; continue; }  // 倒数第二行收窄
     *       if (r >= radius + attachment.radiusOffset()) continue;
     *       ++r;
     *   }
     * 效果是"窄塔"：0,1,1,...,1,0；fbu 则是"锯齿递增" 0,1,0,1,2,1,2,3...
     * 且 fbs.createFoliage 不消耗随机数（shouldSkipLocation 不用 rng）。
     */
    private static void pineFoliageVanilla(WorldGenLevel l, SP foliageProvider, RandomSource rng,
                                           int ax, int ay, int az, int foliageHeight,
                                           int radius, int offset) {
        int r = 0;
        int lower = offset - foliageHeight;
        for (int h = offset; h >= lower; --h) {
            spruceLeafRowVanilla(l, foliageProvider, rng, ax, ay + h, az, r);
            if (r >= 1 && h == lower + 1) {
                --r;
                continue;
            }
            if (r >= radius) continue;
            ++r;
        }
    }

    /**
     * 【#113 红测开关】复现旧行为：一行叶子只剔 **(+r,+r) 一个角**（原版剔 **4 个角**）。
     */
    public static volatile boolean LEGACY_LEAF_CORNER =
        Boolean.parseBoolean(System.getProperty("charun.legacyLeafCorner", "false"));

    /**
     * 一行叶子：(2r+1) 实心方形，跳过 **4 个角**。
     *
     * <p>★★★【#113 修复】原版走的是 `FoliagePlacer.placeLeavesRow` → **`shouldSkipLocationSigned`**
     * （`fbo.b`），它先把坐标折成 `abs(dx)` / `abs(dz)`（`doubleTrunk` 时折成
     * `min(|dx|,|dx-1|)`），**再**调子类的 `shouldSkipLocation`。
     * 所以 `SpruceFoliagePlacer`（`fbu`）的 `dx == radius && dz == radius && radius > 0`
     * 实际判的是 **`|dx| == r && |dz| == r`** ⇒ 四个角全剔。
     * 旧实现只判 `dx == r && dz == r` ⇒ **每行多放 3 个叶子**（`spruce_leaves` 118% 的直接原因）。
     * ★ 该谓词**不消耗随机数**（`fbu`/`fbs` 都是），所以修它只改叶子数、不动 RNG 流。
     */
    private static void spruceLeafRowVanilla(WorldGenLevel l, SP foliageProvider, RandomSource rng,
                                             int cx, int cy, int cz, int r) {
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (LEGACY_LEAF_CORNER) {
                    if (dx == r && dz == r && r > 0) continue;
                } else if (Math.abs(dx) == r && Math.abs(dz) == r && r > 0) {
                    continue;
                }
                setFoliageVanilla(l, foliageProvider, rng, cx + dx, cy, cz + dz);
            }
        }
    }

    private static void placeVanillaSpruce(WorldGenLevel l, SP trunkProvider, SP foliageProvider,
                                           SP dirtProvider, RandomSource rng,
                                           int x, int y, int z, int height,
                                           int foliageHeight, int radius, int offset,
                                           com.google.gson.JsonObject cfg, String fp) {
        boolean forceDirt = cfg.has("force_dirt") && cfg.get("force_dirt").getAsBoolean();
        int[] att = placeStraightTrunkVanilla(l, trunkProvider, dirtProvider, rng, x, y, z,
            height, forceDirt);
        if ("pine_foliage_placer".equals(fp)) {
            pineFoliageVanilla(l, foliageProvider, rng, att[0], att[1], att[2],
                foliageHeight, radius, offset);
        } else {
            spruceFoliageVanilla(l, foliageProvider, rng, att[0], att[1], att[2],
                foliageHeight, radius, offset);
        }
    }

    // ================= bending（杜鹃树 azalea）=================

    /** 原版 `BendingTrunkPlacer`（foliage 由调用方按 `random_spread` 处理）。 */
    private static void placeVanillaBending(WorldGenLevel l, SP trunkP, SP foliageP, SP dirtP,
                                            RandomSource rng, int x, int y, int z, int height,
                                            int foliageHeight, int radius, int offset,
                                            JsonObject cfg) {
        JsonObject trunkCfg = cfg.has("trunk_placer") ? cfg.getAsJsonObject("trunk_placer") : new JsonObject();
        int minH = trunkCfg.has("min_height_for_leaves")
            ? trunkCfg.get("min_height_for_leaves").getAsInt() : 1;
        IntProviders.IntProvider bendP = IntProviders.opt(trunkCfg, "bend_length", 1, null);
        int[][] horiz = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        int[] dir = horiz[rng.nextInt(4)];
        int maxH = height - 1;
        setDirtVanilla(l, dirtP, rng, x, y - 1, z, cfg);
        java.util.List<int[]> attach = new java.util.ArrayList<>();
        int cx = x, cz = z;
        for (int i = 0; i <= maxH; i++) {
            if (i + 1 >= maxH + rng.nextInt(2)) {        // ★ 每层都消耗 nextInt(2)
                cx += dir[0];
                cz += dir[1];
            }
            int cy = y + i;
            if (isFreeVanilla(l, cx, cy, cz)) {
                placeLogVanilla(l, trunkP, rng, cx, cy, cz, cx, cy, cz, true);
            }
            if (i >= minH) attach.add(new int[]{cx, cy, cz});
        }
        int bend = bendP.sample(rng);
        int by = y + maxH + 1;                            // 循环末尾 move(UP) 后的位置
        for (int i = 0; i <= bend; i++) {
            if (isFreeVanilla(l, cx, by + i, cz)) {
                placeLogVanilla(l, trunkP, rng, cx, by + i, cz, cx, by + i, cz, true);
            }
            attach.add(new int[]{cx, by + i, cz});
            cx += dir[0];
            cz += dir[1];
        }
        // 树冠：random_spread（pos 不加 offset）
        int attempts = 0;
        if (cfg.has("foliage_placer")) {
            JsonObject fol = cfg.getAsJsonObject("foliage_placer");
            attempts = fol.has("leaf_placement_attempts") ? fol.get("leaf_placement_attempts").getAsInt() : 128;
        }
        for (int[] a2 : attach) {
            for (int i = 0; i < attempts; i++) {
                int dx = rng.nextInt(Math.max(1, radius)) - rng.nextInt(Math.max(1, radius));
                int dy = rng.nextInt(Math.max(1, foliageHeight)) - rng.nextInt(Math.max(1, foliageHeight));
                int dz = rng.nextInt(Math.max(1, radius)) - rng.nextInt(Math.max(1, radius));
                tryLeafVanilla(l, a2[0] + dx, a2[1] + dy, a2[2] + dz, foliageP.sample(rng));
            }
        }
    }

    // ================= mega_jungle（巨型丛林树）=================

    /** 原版 `MegaJungleTrunkPlacer` + `MegaJungleFoliagePlacer`。 */
    private static void placeVanillaMegaJungle(WorldGenLevel l, SP trunkP, SP foliageP, SP dirtP,
                                               RandomSource rng, int x, int y, int z, int height,
                                               int foliageHeight, int radius, int offset,
                                               JsonObject cfg) {
        // ① Giant 部分（2×2 树干）
        setDirtVanilla(l, dirtP, rng, x, y - 1, z, cfg);
        setDirtVanilla(l, dirtP, rng, x + 1, y - 1, z, cfg);
        setDirtVanilla(l, dirtP, rng, x, y - 1, z + 1, cfg);
        setDirtVanilla(l, dirtP, rng, x + 1, y - 1, z + 1, cfg);
        for (int i = 0; i < height; i++) {
            placeLogVanilla(l, trunkP, rng, x, y + i, z, x, y + i, z, true);
            if (i < height - 1) {
                placeLogVanilla(l, trunkP, rng, x + 1, y + i, z, x + 1, y + i, z, true);
                placeLogVanilla(l, trunkP, rng, x + 1, y + i, z + 1, x + 1, y + i, z + 1, true);
                placeLogVanilla(l, trunkP, rng, x, y + i, z + 1, x, y + i, z + 1, true);
            }
        }
        // 附件：{ax, ay, az, radiusOffset, doubleTrunk?1:0}
        java.util.List<int[]> attach = new java.util.ArrayList<>();
        attach.add(new int[]{x, y + height, z, 0, 1});      // Giant 的主附件 doubleTrunk=true
        // ② 螺旋侧枝
        for (int yy = height - 2 - rng.nextInt(4); yy > height / 2; yy -= 2 + rng.nextInt(4)) {
            float angle = rng.nextFloat() * (float) (Math.PI * 2);
            int dx = 0, dz = 0;
            for (int i = 0; i < 5; i++) {
                dx = (int) (1.5f + (float) Math.sin(angle) * i);
                dz = (int) (1.5f + (float) Math.cos(angle) * i);
                int by = y + yy - 3 + i / 2;
                placeLogVanilla(l, trunkP, rng, x + dx, by, z + dz, x + dx, by, z + dz, true);
            }
            attach.add(new int[]{x + dx, y + yy, z + dz, -2, 0});   // radiusOffset=-2, doubleTrunk=false
        }
        // ③ 树冠
        for (int[] a2 : attach) {
            megaJungleFoliageVanilla(l, foliageP, rng, a2[0], a2[1] + offset, a2[2],
                foliageHeight, radius, a2[3], a2[4] != 0);
        }
    }

    /** 原版 `MegaJungleFoliagePlacer.createFoliage`。 */
    private static void megaJungleFoliageVanilla(WorldGenLevel l, SP sp, RandomSource rng,
                                                 int cx, int cy, int cz, int foliageHeight,
                                                 int radius, int radiusOffset, boolean doubleTrunk) {
        // ★ 非 doubleTrunk 时 `1 + nextInt(2)`（消耗 1 次随机数）
        int h = doubleTrunk ? foliageHeight : 1 + rng.nextInt(2);
        int pad = doubleTrunk ? 1 : 0;
        for (int i = 0; i >= -h; i--) {
            int r = radius + radiusOffset + 1 - i;
            if (r < 0) continue;
            for (int dx = -r; dx <= r + pad; dx++) {
                for (int dz = -r; dz <= r + pad; dz++) {
                    if (dx + dz >= 7) continue;
                    if (dx * dx + dz * dz > r * r) continue;
                    tryLeafVanilla(l, cx + dx, cy + i, cz + dz, sp.sample(rng));
                }
            }
        }
    }

    // ================= giant（巨型松/云杉）=================

    /** 原版 `GiantTrunkPlacer` + `MegaPineFoliagePlacer`。 */
    private static void placeVanillaGiant(WorldGenLevel l, SP trunkP, SP foliageP, SP dirtP,
                                          RandomSource rng, int x, int y, int z, int height,
                                          int foliageHeight, int radius, int offset,
                                          JsonObject cfg) {
        setDirtVanilla(l, dirtP, rng, x, y - 1, z, cfg);
        setDirtVanilla(l, dirtP, rng, x + 1, y - 1, z, cfg);
        setDirtVanilla(l, dirtP, rng, x, y - 1, z + 1, cfg);
        setDirtVanilla(l, dirtP, rng, x + 1, y - 1, z + 1, cfg);
        for (int i = 0; i < height; i++) {
            placeLogVanilla(l, trunkP, rng, x, y + i, z, x, y + i, z, true);
            if (i < height - 1) {
                placeLogVanilla(l, trunkP, rng, x + 1, y + i, z, x + 1, y + i, z, true);
                placeLogVanilla(l, trunkP, rng, x + 1, y + i, z + 1, x + 1, y + i, z + 1, true);
                placeLogVanilla(l, trunkP, rng, x, y + i, z + 1, x, y + i, z + 1, true);
            }
        }
        // 单个附件在树干顶，doubleTrunk = true
        megaPineFoliageVanilla(l, foliageP, rng, x, y + height, z,
            foliageHeight, radius, offset);
    }

    /** 原版 `MegaPineFoliagePlacer.createFoliage`（不含 RNG）。 */
    private static void megaPineFoliageVanilla(WorldGenLevel l, SP sp, RandomSource rng,
                                               int cx, int cy, int cz,
                                               int foliageHeight, int radius, int offset) {
        int fh = Math.max(1, foliageHeight);
        int lastR = 0;
        for (int yy = cy - fh + offset; yy <= cy + offset; yy++) {
            int dy = cy - yy;
            int r = radius + (int) Math.floor((float) dy / (float) fh * 3.5f);
            int rr = (dy > 0 && r == lastR && (yy & 1) == 0) ? r + 1 : r;
            megaPineRow(l, sp, rng, cx, yy, cz, rr);
            lastR = r;
        }
    }

    /** `placeLeavesRow` + `MegaPineFoliagePlacer.shouldSkipLocation`（`dx+dz>=7 || dx²+dz²>r²`，无 RNG）。 */
    private static void megaPineRow(WorldGenLevel l, SP sp, RandomSource rng,
                                    int cx, int cy, int cz, int radius) {
        if (radius < 0) return;
        for (int dx = -radius; dx <= radius + 1; dx++) {     // doubleTrunk=true → pad=1
            for (int dz = -radius; dz <= radius + 1; dz++) {
                if (dx + dz >= 7) continue;
                if (dx * dx + dz * dz > radius * radius) continue;
                tryLeafVanilla(l, cx + dx, cy, cz + dz, sp.sample(rng));
            }
        }
    }

    // ================= cherry（樱花，upwards_branching）=================

    private static void placeVanillaCherry(WorldGenLevel l, SP trunkP, SP foliageP, SP dirtP,
                                           RandomSource rng, int x, int y, int z, int height,
                                           int foliageHeight, int radius, int offset,
                                           JsonObject cfg) {
        JsonObject trunkCfg = cfg.has("trunk_placer") ? cfg.getAsJsonObject("trunk_placer") : new JsonObject();
        JsonObject folCfg = cfg.has("foliage_placer") ? cfg.getAsJsonObject("foliage_placer") : new JsonObject();
        IntProviders.IntProvider stepsP = IntProviders.opt(trunkCfg, "extra_branch_steps", 1, null);
        IntProviders.IntProvider lenP = IntProviders.opt(trunkCfg, "extra_branch_length", 0, null);
        float prob = trunkCfg.has("place_branch_per_log_probability")
            ? trunkCfg.get("place_branch_per_log_probability").getAsFloat() : 0.5f;
        float wideHole = folCfg.has("wide_bottom_layer_hole_chance")
            ? folCfg.get("wide_bottom_layer_hole_chance").getAsFloat() : 0.25f;
        float cornerHole = folCfg.has("corner_hole_chance")
            ? folCfg.get("corner_hole_chance").getAsFloat() : 0.25f;

        setDirtVanilla(l, dirtP, rng, x, y - 1, z, cfg);
        int[][] horiz = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        java.util.List<int[]> attach = new java.util.ArrayList<>();
        for (int i = 0; i < height; i++) {
            int yy = y + i;
            boolean placed = placeLogVanilla(l, trunkP, rng, x, yy, z, x, yy, z, true);
            if (placed && i < height - 1 && rng.nextFloat() < prob) {
                int[] dir = horiz[rng.nextInt(4)];
                int len = lenP.sample(rng);
                int dy = Math.max(0, len - lenP.sample(rng) - 1);
                int steps = stepsP.sample(rng);
                cherryBranch(l, trunkP, rng, height, attach, x, z, yy, dir, dy, steps);
            }
            if (i == height - 1) attach.add(new int[]{x, yy + 1, z});
        }
        for (int[] a2 : attach) {
            cherryFoliageVanilla(l, foliageP, rng, a2[0], a2[1] + offset, a2[2],
                foliageHeight, radius, wideHole, cornerHole);
        }
    }

    /** 原版 `UpwardsBranchingTrunkPlacer` 的 `placeBranch`。 */
    private static void cherryBranch(WorldGenLevel l, SP trunkP, RandomSource rng, int height,
                                     java.util.List<int[]> attach, int sx, int sz, int y,
                                     int[] dir, int dy, int steps) {
        int topY = y + dy;
        int cx = sx, cz = sz;
        for (int i = dy; i < height && steps > 0; i++, steps--) {
            if (i < 1) continue;
            int yy = y + i;
            topY = yy;
            cx += dir[0];
            cz += dir[1];
            if (placeLogVanilla(l, trunkP, rng, cx, yy, cz, cx, yy, cz, true)) topY++;
            attach.add(new int[]{cx, yy, cz});     // = m.immutable()
        }
        if (topY - y > 1) {
            attach.add(new int[]{cx, topY, cz});
            attach.add(new int[]{cx, topY - 2, cz});   // p.below(2)
        }
    }

    /** 原版 `CherryFoliagePlacer.createFoliage`（悬挂叶层暂按普通层处理）。 */
    private static void cherryFoliageVanilla(WorldGenLevel l, SP sp, RandomSource rng,
                                             int cx, int cy, int cz, int foliageHeight,
                                             int radius, float wideHole, float cornerHole) {
        int r = radius - 1;                       // radius + radiusOffset(0) - 1
        cherryRow(l, sp, rng, cx, cy, cz, r - 2, foliageHeight - 3, wideHole, cornerHole);
        cherryRow(l, sp, rng, cx, cy, cz, r - 1, foliageHeight - 4, wideHole, cornerHole);
        for (int i = foliageHeight - 5; i >= 0; i--) {
            cherryRow(l, sp, rng, cx, cy, cz, r, i, wideHole, cornerHole);
        }
        cherryRow(l, sp, rng, cx, cy, cz, r, -1, wideHole, cornerHole);
        cherryRow(l, sp, rng, cx, cy, cz, r - 1, -2, wideHole, cornerHole);
    }

    /** `placeLeavesRow` + `CherryFoliagePlacer.shouldSkipLocation` 覆写。 */
    private static void cherryRow(WorldGenLevel l, SP sp, RandomSource rng,
                                  int cx, int cy, int cz, int radius, int yOffset,
                                  float wideHole, float cornerHole) {
        if (radius < 0) return;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                boolean skip;
                if (yOffset == -1 && (dx == radius || dz == radius)
                        && rng.nextFloat() < wideHole) {
                    skip = true;
                } else {
                    boolean corner = dx == radius && dz == radius;
                    if (radius > 2) {
                        skip = corner || (dx + dz > radius * 2 - 2 && rng.nextFloat() < cornerHole);
                    } else {
                        skip = corner && rng.nextFloat() < cornerHole;
                    }
                }
                if (skip) continue;
                tryLeafVanilla(l, cx + dx, cy + yOffset, cz + dz, sp.sample(rng));
            }
        }
    }

    // ================= acacia（金合欢）=================

    /** 原版 `ForkingTrunkPlacer` + `AcaciaFoliagePlacer`。 */
    private static void placeVanillaAcacia(WorldGenLevel l, SP trunkP, SP foliageP, SP dirtP,
                                           RandomSource rng, int x, int y, int z, int height,
                                           int radius, int offset, JsonObject cfg) {
        setDirtVanilla(l, dirtP, rng, x, y - 1, z, cfg);
        int[][] horiz = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};     // N,E,S,W
        int d1 = rng.nextInt(4);
        int forkY = height - rng.nextInt(4) - 1;
        int steps = 3 - rng.nextInt(3);
        int bx = x, bz = z;
        int top1 = Integer.MIN_VALUE;
        for (int i = 0; i < height; i++) {
            int by = y + i;
            if (i >= forkY && steps > 0) { bx += horiz[d1][0]; bz += horiz[d1][1]; steps--; }
            if (!placeLogVanilla(l, trunkP, rng, bx, by, bz, bx, by, bz, true)) continue;
            top1 = by + 1;
        }
        // 第一个树冠附件（radiusOffset = 1）
        if (top1 != Integer.MIN_VALUE) {
            acaciaFoliageVanilla(l, foliageP, rng, bx, top1 + offset, bz, radius, 1);
        }
        // 第二分支
        int d2 = rng.nextInt(4);
        if (d2 != d1) {
            int forkY2 = forkY - rng.nextInt(2) - 1;
            int steps2 = 1 + rng.nextInt(3);
            bx = x; bz = z;
            int top2 = Integer.MIN_VALUE;
            for (int i = forkY2; i < height && steps2 > 0; i++, steps2--) {
                if (i < 1) continue;
                int by = y + i;
                bx += horiz[d2][0]; bz += horiz[d2][1];
                if (!placeLogVanilla(l, trunkP, rng, bx, by, bz, bx, by, bz, true)) continue;
                top2 = by + 1;
            }
            if (top2 != Integer.MIN_VALUE) {
                acaciaFoliageVanilla(l, foliageP, rng, bx, top2 + offset, bz, radius, 0);
            }
        }
    }

    /** 原版 `AcaciaFoliagePlacer.createFoliage`（foliageHeight 恒 0）。 */
    private static void acaciaFoliageVanilla(WorldGenLevel l, SP sp, RandomSource rng,
                                             int cx, int cy, int cz, int radius, int radiusOffset) {
        // 三层：(r+ro) @ -1, (r-1) @ 0, (r+ro-1) @ 0 —— 注意 foliageHeight=0，故 yOffset 只 -1/0
        acaciaRow(l, sp, rng, cx, cy, cz, radius + radiusOffset, -1);
        acaciaRow(l, sp, rng, cx, cy, cz, radius - 1, 0);
        acaciaRow(l, sp, rng, cx, cy, cz, radius + radiusOffset - 1, 0);
    }

    /** `placeLeavesRow` + `AcaciaFoliagePlacer.shouldSkipLocation` 覆写。 */
    private static void acaciaRow(WorldGenLevel l, SP sp, RandomSource rng,
                                  int cx, int cy, int cz, int radius, int yOffset) {
        if (radius < 0) return;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                boolean skip;
                if (yOffset == 0) {
                    // 原版：return (dx > 1 || dz > 1) && dx != 0 && dz != 0;
                    skip = (dx > 1 || dz > 1) && dx != 0 && dz != 0;
                } else {
                    // 原版：return dx == radius && dz == radius && radius > 0;
                    skip = dx == radius && dz == radius && radius > 0;
                }
                if (skip) continue;
                tryLeafVanilla(l, cx + dx, cy + yOffset, cz + dz, sp.sample(rng));
            }
        }
    }

    // ================= dark_oak（深色橡树）=================

    /** 原版 `DarkOakTrunkPlacer` + `DarkOakFoliagePlacer`。 */
    private static void placeVanillaDarkOak(WorldGenLevel l, SP trunkP, SP foliageP, SP dirtP,
                                            RandomSource rng, int x, int y, int z, int height,
                                            int radius, int offset, JsonObject cfg) {
        // ① 4 次 setDirt（2×2 底面）
        setDirtVanilla(l, dirtP, rng, x, y - 1, z, cfg);
        setDirtVanilla(l, dirtP, rng, x + 1, y - 1, z, cfg);
        setDirtVanilla(l, dirtP, rng, x, y - 1, z + 1, cfg);
        setDirtVanilla(l, dirtP, rng, x + 1, y - 1, z + 1, cfg);
        // ② 随机方向：Direction.Plane.HORIZONTAL.getRandomDirection = {N,E,S,W}[nextInt(4)]
        int[][] horiz = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        int[] dir = horiz[rng.nextInt(4)];
        int shrinkStart = height - rng.nextInt(4);
        int shrinkLeft = 2 - rng.nextInt(3);
        int cx = x, cz = z;
        int topY = y + height - 1;
        for (int q = 0; q < height; q++) {
            if (q >= shrinkStart && shrinkLeft > 0) {
                cx += dir[0];
                cz += dir[1];
                shrinkLeft--;
            }
            int by = y + q;
            if (!isFreeVanilla(l, cx, by, cz)) continue;
            // 2×2 树干
            placeLogVanilla(l, trunkP, rng, cx, by, cz, cx, by, cz, true);
            placeLogVanilla(l, trunkP, rng, cx + 1, by, cz, cx + 1, by, cz, true);
            placeLogVanilla(l, trunkP, rng, cx, by, cz + 1, cx, by, cz + 1, true);
            placeLogVanilla(l, trunkP, rng, cx + 1, by, cz + 1, cx + 1, by, cz + 1, true);
        }
        // ③ 枝条（8 个外圈格，随机长度）
        for (int dx = -1; dx <= 2; dx++) {
            for (int dz = -1; dz <= 2; dz++) {
                if (dx >= 0 && dx <= 1 && dz >= 0 && dz <= 1) continue;
                if (rng.nextInt(3) > 0) continue;
                int len = rng.nextInt(3) + 2;
                for (int y2 = 0; y2 < len; y2++) {
                    int by = topY - y2 - 1;
                    placeLogVanilla(l, trunkP, rng, x + dx, by, z + dz, x + dx, by, z + dz, true);
                }
            }
        }
        // ④ 树冠（doubleTrunk=true）
        darkOakFoliageVanilla(l, foliageP, rng, cx, topY + offset, cz, radius);
    }

    /** 原版 `DarkOakFoliagePlacer.createFoliage`（doubleTrunk 分支）。 */
    private static void darkOakFoliageVanilla(WorldGenLevel l, SP sp, RandomSource rng,
                                              int cx, int cy, int cz, int radius) {
        darkOakRow(l, sp, rng, cx, cy, cz, radius + 2, -1);
        darkOakRow(l, sp, rng, cx, cy, cz, radius + 3, 0);
        darkOakRow(l, sp, rng, cx, cy, cz, radius + 2, 1);
        if (rng.nextBoolean()) {                       // ★ 原版 `h()` = nextBoolean，仅此处 1 次
            darkOakRow(l, sp, rng, cx, cy, cz, radius, 2);
        }
    }

    /** `placeLeavesRow` + `DarkOakFoliagePlacer.shouldSkipLocation` 的覆写。 */
    private static void darkOakRow(WorldGenLevel l, SP sp, RandomSource rng,
                                   int cx, int cy, int cz, int radius, int yOffset) {
        for (int dx = -radius; dx <= radius + 1; dx++) {     // doubleTrunk=true → pad=1
            for (int dz = -radius; dz <= radius + 1; dz++) {
                if (darkOakSkip(rng, dx, yOffset, dz, radius)) continue;
                tryLeafVanilla(l, cx + dx, cy + yOffset, cz + dz, sp.sample(rng));
            }
        }
    }

    /** 原版 `DarkOakFoliagePlacer.b(random,dx,yOffset,dz,radius,doubleTrunk)`（doubleTrunk=true）。 */
    private static boolean darkOakSkip(RandomSource rng, int dx, int yOffset, int dz, int radius) {
        // 先判"中心 2×2 的顶/底层"（不消耗随机数）
        if (yOffset == 0) {
            boolean inX = dx == -radius || dx >= radius;
            boolean inZ = dz == -radius || dz >= radius;
            if (inX && inZ) return true;
        }
        // 再按 yOffset 分支
        if (yOffset == 1) return dx + dz > radius * 2 - 2;
        // 其余走父类：dx == radius && dz == radius && nextInt(2)==0
        return dx == radius && dz == radius && (rng.nextInt(2) == 0 || yOffset == 0);
    }

    /** 原版 `TreeFeature.isFree`：air 或 #replaceable_by_trees。 */
    private static boolean isFreeVanilla(WorldGenLevel l, int x, int y, int z) {
        int cur = l.getBlock(x, y, z);
        return cur == 0 || replaceable(cur);
    }

    // ================= fancy（大橡树）=================

    /**
     * 【诊断】`FancyTrunkPlacer` 分阶段计数（`-Dcharun.featureTrace=true`）：
     * {@code [0]=调用, [1]=f>=0 的层数, [2]=分枝尝试, [3]=竖段成功, [4]=斜线成功, [5]=最终 attachment 数,
     *  [6]=树干高度和（用于算均高）}。
     */
    public static final long[] FANCY_STATS = new long[7];

    /** 原版 `FancyTrunkPlacer.a(dwu,...,int height, is pos, fay)` 的 `b(int,int)` 辅助。 */
    private static float fancyFoliageShape(int height, int y) {
        if ((float) y < (float) height * 0.3f) return -1.0f;
        float half = (float) height / 2.0f;
        float diff = half - (float) y;
        float sq = (float) Math.sqrt(half * half - diff * diff);
        if (diff == 0.0f) sq = half;
        else if (Math.abs(diff) >= half) return 0.0f;
        return sq * 0.5f;
    }

    /** 原版 `FancyTrunkPlacer.a(int,int)`：分支是否够高。 */
    private static boolean fancyHighEnough(int height, int dy) {
        return (double) dy >= (double) height * 0.2;
    }

    /** 原版 `placeLog` 的轴选择（`RotatedPillarBlock.AXIS`）。 */
    private static String logAxis(int x1, int z1, int x2, int z2) {
        int dx = Math.abs(x2 - x1), dz = Math.abs(z2 - z1);
        int m = Math.max(dx, dz);
        if (m == 0) return "y";
        return dx == m ? "x" : "z";
    }

    /**
     * 原版 `TrunkPlacer.placeLog(level, setter, random, from, to, force, config)`。
     * ★ 不消耗随机数（state 由固定 provider 给出），只做直线插值与替换判定。
     */
    private static boolean placeLogVanilla(WorldGenLevel l, SP sp, RandomSource rng,
                                           int x1, int y1, int z1, int x2, int y2, int z2,
                                           boolean force) {
        if (!force && x1 == x2 && y1 == y2 && z1 == z2) return true;
        int dx = x2 - x1, dy = y2 - y1, dz = z2 - z1;
        int n = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
        float fx = n == 0 ? 0 : (float) dx / n;
        float fy = n == 0 ? 0 : (float) dy / n;
        float fz = n == 0 ? 0 : (float) dz / n;
        for (int t = 0; t <= Math.max(n, 0); t++) {
            int px = x1 + (int) Math.floor(0.5 + t * fx);
            int py = y1 + (int) Math.floor(0.5 + t * fy);
            int pz = z1 + (int) Math.floor(0.5 + t * fz);
            if (force) {
                int st = BlockStateHelper.withProp(sp.sample(rng), "axis",
                    logAxis(x1, z1, px, pz));
                trySet(l, px, py, pz, st, true);
            } else {
                int cur = l.getBlock(px, py, pz);
                // ★【#122】原版 `TrunkPlacer.placeLog` 用的是 `TreeFeature.isFree`
                //   = `validTreePos || is(#logs)`，**不是** `validTreePos` 单条。
                if (!isFreeState(cur)) return false;
            }
        }
        return true;
    }

    /** 原版 `TrunkPlacer.setDirt`（固定 provider，不消耗随机数）。 */
    private static void setDirtVanilla(WorldGenLevel l, SP dirtP, RandomSource rng,
                                       int x, int y, int z, JsonObject cfg) {
        boolean force = cfg.has("force_dirt") && cfg.get("force_dirt").getAsBoolean();
        int cur = l.getBlock(x, y, z);
        String n = BlockStateHelper.getName(cur);
        boolean isDirt = n != null && (n.equals("dirt") || n.equals("grass_block")
            || n.equals("podzol") || n.equals("coarse_dirt") || n.equals("rooted_dirt")
            || n.equals("mud") || n.equals("mycelium"));
        if (isDirt || force) {
            trySet(l, x, y, z, dirtP.sample(rng), true);
        }
    }

    /**
     * 原版 `FancyFoliagePlacer.createFoliage`：
     * 顶层/底层半径 `r`，中间层 `r+1`；行内跳过判定是**圆**（不消耗随机数）。
     */
    private static void fancyFoliageVanilla(WorldGenLevel l, SP sp, RandomSource rng,
                                            int cx, int cy, int cz,
                                            int foliageHeight, int radius, int offset) {
        for (int i = offset; i >= offset - foliageHeight; i--) {
            int r = radius + ((i == offset || i == offset - foliageHeight) ? 0 : 1);
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if ((dx + 0.5f) * (dx + 0.5f) + (dz + 0.5f) * (dz + 0.5f) > (float) (r * r)) continue;
                    tryLeafVanilla(l, cx + dx, cy + i, cz + dz, sp.sample(rng));
                }
            }
        }
    }

    /** 忠实移植：`FancyTrunkPlacer` + `FancyFoliagePlacer`。 */
    private static void placeVanillaFancy(WorldGenLevel l, SP trunkP, SP foliageP, SP dirtP,
                                          RandomSource rng, int x, int y, int z, int height,
                                          int foliageHeight, int radius, int offset,
                                          JsonObject cfg) {
        if (FeaturePipeline.FEATURE_TRACE) {
            FANCY_STATS[0]++;
            FANCY_STATS[6] += height;
        }
        int j = height + 2;                                  // ① 原版 slot 8
        int k = (int) Math.floor((double) j * 0.618);        // ② slot 9
        setDirtVanilla(l, dirtP, rng, x, y - 1, z, cfg);
        int branches = Math.min(1, (int) Math.floor(1.382 + Math.pow(1.0 * j / 13.0, 2.0)));
        int topY = y + k;
        // coords: {ax, ay, az, attachY}
        java.util.List<int[]> coords = new java.util.ArrayList<>();
        coords.add(new int[]{x, y + (j - 5), z, topY});
        for (int n = j - 5; n >= 0; n--) {
            float f = fancyFoliageShape(j, n);
            if (f < 0.0f) continue;
            if (FeaturePipeline.FEATURE_TRACE) FANCY_STATS[1]++;
            for (int o = 0; o < branches; o++) {
                if (FeaturePipeline.FEATURE_TRACE) FANCY_STATS[2]++;
                double d3 = 1.0 * f * (rng.nextFloat() + 0.328);
                double d4 = (rng.nextFloat() * 2.0) * Math.PI;
                double d5 = d3 * Math.sin(d4) + 0.5;
                double d6 = d3 * Math.cos(d4) + 0.5;
                int p1x = x + (int) Math.floor(d5);
                int p1y = y + n - 1;
                int p1z = z + (int) Math.floor(d6);
                if (!placeLogVanilla(l, trunkP, rng, p1x, p1y, p1z, p1x, p1y + 5, p1z, false)) continue;
                if (FeaturePipeline.FEATURE_TRACE) FANCY_STATS[3]++;
                int r1 = x - p1x, r2 = z - p1z;
                double d7 = p1y - Math.sqrt(r1 * r1 + r2 * r2) * 0.381;
                int s2 = d7 > topY ? topY : (int) d7;
                if (!placeLogVanilla(l, trunkP, rng, x, s2, z, p1x, p1y, p1z, false)) continue;
                if (FeaturePipeline.FEATURE_TRACE) FANCY_STATS[4]++;
                coords.add(new int[]{p1x, p1y, p1z, s2});
            }
        }
        // 主干 + 分支连线
        placeLogVanilla(l, trunkP, rng, x, y, z, x, y + k, z, true);
        for (int[] c : coords) {
            int ay = c[3];
            if (ay == c[1] && c[0] == x && c[2] == z) continue;
            if (!fancyHighEnough(j, ay - y)) continue;
            placeLogVanilla(l, trunkP, rng, x, ay, z, c[0], c[1], c[2], true);
        }
        if (FeaturePipeline.FEATURE_TRACE) FANCY_STATS[5] += coords.size();
        // 树冠：每个够高的 attachment 放一顶
        for (int[] c : coords) {
            if (!fancyHighEnough(j, c[3] - y)) continue;
            fancyFoliageVanilla(l, foliageP, rng, c[0], c[1], c[2], foliageHeight, radius, offset);
        }
    }

    /** 忠实移植：`StraightTrunkPlacer` + `BlobFoliagePlacer`。 */
    private static void placeVanillaBlob(WorldGenLevel l, SP trunkProvider, SP foliageProvider,
                                         SP dirtProvider, RandomSource rng,
                                         int x, int y, int z, int height,
                                         int foliageHeight, int radius, int offset,
                                         com.google.gson.JsonObject cfg) {
        boolean forceDirt = cfg.has("force_dirt") && cfg.get("force_dirt").getAsBoolean();
        int[] att = placeStraightTrunkVanilla(l, trunkProvider, dirtProvider, rng, x, y, z,
            height, forceDirt);
        blobFoliageVanilla(l, foliageProvider, rng, att[0], att[1], att[2],
            foliageHeight, radius, offset);
    }

    /** 原版 `BlobFoliagePlacer.createFoliage`（`fbj.a`，9 参数版）。 */
    private static void blobFoliageVanilla(WorldGenLevel l, SP sp, RandomSource rng,
                                           int cx, int cy, int cz,
                                           int foliageHeight, int radius, int offset) {
        for (int i = offset; i >= offset - foliageHeight; i--) {
            int j = Math.max(0, radius - 1 - (i / 2));   // i/2 是整除：每 2 层才 +1
            placeLeavesRowVanilla(l, sp, rng, cx, cy, cz, j, i, false);
        }
    }

    /**
     * 原版 `FoliagePlacer.placeLeavesRow`（`fbo.a`，8 参数版）。
     *
     * <p>★ 三个关键点（缺一不可，否则 RNG 流偏移）：
     * <ol>
     *   <li>范围是 **方形** `-r .. r+pad`（不是椭球）；</li>
     *   <li>**四角** `(|dx|==r && |dz|==r)` 时调一次 `rng.nextInt(2)`，
     *       返回 0 或 `yOffset==0` 才跳过 —— 短路顺序是"先 nextInt"；</li>
     *   <li>只替换 **空气或 `#replaceable_by_trees`**（草/花/雪），不是只替换空气。</li>
     * </ol>
     */
    private static void placeLeavesRowVanilla(WorldGenLevel l, SP sp, RandomSource rng,
                                              int cx, int cy, int cz,
                                              int radius, int yOffset, boolean doubleTrunk) {
        int pad = doubleTrunk ? 1 : 0;
        for (int dx = -radius; dx <= radius + pad; dx++) {
            for (int dz = -radius; dz <= radius + pad; dz++) {
                // ★ 原版 `BlobFoliagePlacer.shouldSkipLocationRandomly`（反编译源码逐字）：
                //     return dx == radius && dz == radius && (random.nextInt(2) == 0 || yOffset == 0);
                //   ★ 注意是 **`dx == radius && dz == radius`（只判正方向、只剔除 (+r,+r) 一个角）**，
                //   不是 `Math.abs(...)`（那会剔除 4 个角 ⇒ nextInt(2) 消耗 4 倍 ⇒ RNG 流偏移）。
                // ★★★【#113 修复】原版 `placeLeavesRow` 走 `shouldSkipLocationSigned`（`fbo.b`）：
                //   先把坐标折成 `abs(dx)` / `abs(dz)`（`doubleTrunk` 时折成 `min(|dx|,|dx-1|)`）
                //   再判 ⇒ `dx == radius && dz == radius` 实际是 **四个角**。
                int ax = doubleTrunk ? Math.min(Math.abs(dx), Math.abs(dx - 1)) : Math.abs(dx);
                int az = doubleTrunk ? Math.min(Math.abs(dz), Math.abs(dz - 1)) : Math.abs(dz);
                boolean corner = LEGACY_LEAF_CORNER
                    ? (dx == radius && dz == radius)
                    : (ax == radius && az == radius);
                if (corner && (rng.nextInt(2) == 0 || yOffset == 0)) continue;
                tryLeafVanilla(l, cx + dx, cy + yOffset, cz + dz, sp.sample(rng));
            }
        }
    }

    /** 原版 `FoliagePlacer.setBlock`：只替换 air / #replaceable_by_trees。 */
    private static void tryLeafVanilla(WorldGenLevel l, int x, int y, int z, int leafState) {
        int cur = l.getBlock(x, y, z);
        if (cur == 0 || replaceable(cur)) l.setBlock(x, y, z, leafState);
    }

    private static void placeColumn(WorldGenLevel l, SP sp, RandomSource rng,
                                    int x, int yBase, int z, int h, int dx, int dz, boolean mega) {
        for (int i = 0; i < h; i++) {
            if (mega) trySetLog2x2(l, sp, rng, x, yBase + i, z);
            else trySet(l, x + dx, yBase + i, z + dz, sp.sample(rng), false);
        }
    }

    private static void trySetLog2x2(WorldGenLevel l, SP sp, RandomSource rng, int x, int y, int z) {
        for (int dx = 0; dx <= 1; dx++)
            for (int dz = 0; dz <= 1; dz++) trySet(l, x + dx, y, z + dz, sp.sample(rng), false);
    }

    /** 原版 BlobFoliagePlacer：球状叶层。 */
    private static void blobFoliage(WorldGenLevel l, SP sp, RandomSource rng,
                                    int cx, int cy, int cz, int radius, int offset, int trunkH, int megaPad) {
        int r = radius + megaPad;
        for (int dy = -r; dy <= r + offset; dy++) {
            int ly = cy + dy;
            // 【已尝试并回退 · 2026-10-20】把半径改成原版 `j = r - 1 - i/2` 后，
            //   `TestTreeConfigParity` 的 **spruce_log 逐位重合**立刻掉到 <5 ——
            //   因为改了树叶循环的**方块数与随机数消耗**，整片森林的 RNG 流随之偏移，
            //   后续所有树干位置都变了（真值档是原版，比的就是树干位置）。
            //   ⇒ 只改半径公式是**半成品**：必须同时把 `placeLeavesRow` 完整移植
            //     （方形 + 角落随机剔除 + 与之一致的 RNG 消耗）才能对齐。
            //   在完成那次移植前，先保留原实现，避免破坏已有的真值对齐。
            int rr = r - dy + (dy >= 0 ? 0 : 1);
            if (rr < 0) continue;
            for (int dx = -rr; dx <= rr; dx++)
                for (int dz = -rr; dz <= rr; dz++) {
                    if (dx * dx + dy * dy * 2 + dz * dz > rr * rr + rr) continue;
                    if (dx == 0 && dz == 0 && dy <= 0) continue; // 让出树干
                    tryLeaf(l, cx + dx, ly, cz + dz, sp.sample(rng), rng);
                }
        }
    }

    private static void ensureTopCap(WorldGenLevel l, SP sp, RandomSource rng,
                                     int x, int topY, int z, int radius) {
        tryLeaf(l, x, topY + 1, z, sp.sample(rng), rng);
        for (int[] d : new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
            tryLeaf(l, x + d[0], topY + 1, z + d[1], sp.sample(rng), rng);
        }
    }

    /** Spruce/PineFoliagePlacer：锥形分层。 */
    private static void spruceFoliage(WorldGenLevel l, SP sp, RandomSource rng,
                                      int x, int yBase, int z, int height, int radius, int trunkH, boolean pine) {
        int topY = yBase + height;
        // 顶帽
        tryLeaf(l, x, topY + 1, z, sp.sample(rng), rng);
        tryLeaf(l, x, topY, z, sp.sample(rng), rng);
        int start = Math.max(yBase + 2, topY - trunkH - radius * 2);
        int layer = 0;
        for (int ly = topY - 1; ly >= start; ly--) {
            int rr = pine ? ((layer % 2 == 0) ? (layer / 2 % 2 == 0 ? 1 : 2) : 1 + (layer % 4) / 2)
                          : (layer == 0 ? radius : 1 + (layer % 2));
            if (pine) rr = 1 + (layer / 2) % 3;
            rr = Math.min(rr, radius + 1);
            for (int dx = -rr; dx <= rr; dx++)
                for (int dz = -rr; dz <= rr; dz++) {
                    if (dx == 0 && dz == 0 && ly <= topY - 1 && Math.abs(dx) + Math.abs(dz) == 0) {
                        trySet(l, x, ly, z, sp.sample(rng), false); // 树干继续
                        continue;
                    }
                    if (Math.abs(dx) == rr && Math.abs(dz) == rr && rr > 1 && rng.nextBoolean()) continue;
                    tryLeaf(l, x + dx, ly, z + dz, sp.sample(rng), rng);
                }
            layer++;
        }
    }

    /** AcaciaFoliagePlacer：顶层圆盘 + 下层小盘。 */
    private static void acaciaFoliage(WorldGenLevel l, SP sp, RandomSource rng,
                                      int x, int topY, int z, int radius, int offset) {
        diskAt(l, sp, rng, x, topY, z, radius);
        diskAt(l, sp, rng, x - 1, topY - 1, z, radius - 1);
    }

    private static void diskAt(WorldGenLevel l, SP sp, RandomSource rng, int x, int y, int z, int r) {
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++) {
                if (Math.abs(dx) == r && Math.abs(dz) == r && r > 1) continue;
                tryLeaf(l, x + dx, y, z + dz, sp.sample(rng), rng);
            }
    }

    private static void cherryFoliage(WorldGenLevel l, SP sp, RandomSource rng,
                                      int x, int y, int z, int radius) {
        for (int dy = -1; dy <= 1; dy++) {
            int rr = radius - Math.abs(dy);
            for (int dx = -rr; dx <= rr; dx++)
                for (int dz = -rr; dz <= rr; dz++) {
                    int dd = dx * dx + dz * dz + dy * dy * 2;
                    if (dd > rr * rr + 1) continue;
                    if (rng.nextInt(6) == 0 && Math.abs(dx) == rr) continue;
                    tryLeaf(l, x + dx, y + dy, z + dz, sp.sample(rng), rng);
                }
        }
        tryLeaf(l, x, y + 2, z, sp.sample(rng), rng);
    }

    private static void tryLeaf(WorldGenLevel l, int x, int y, int z, int leafState, RandomSource rng) {
        if (l.getBlock(x, y, z) == 0) l.setBlock(x, y, z, leafState);
    }

    private static void trySet(WorldGenLevel l, int x, int y, int z, int state, boolean force) {
        int cur = l.getBlock(x, y, z);
        if (force || cur == 0 || replaceable(cur)) l.setBlock(x, y, z, state);
    }

    /**
     * 【红测开关】复现 #122 修复前的"按名字后缀猜可替换"。
     *
     * <p>旧实现：`_grass` / `fern` / `flower` / `sapling` / `carpet` / `snow` ——
     * **不含树叶**，也不含 `large_fern` / `tall_grass` / `vine` / `dead_bush` / `glow_lichen`。
     */
    public static boolean LEGACY_TREE_REPLACEABLE =
        Boolean.parseBoolean(System.getProperty("charun.legacyTreeReplaceable", "false"));

    /**
     * 原版 {@code TreeFeature.validTreePos}：{@code isAir() || is(#replaceable_by_trees)}。
     *
     * <p>★★★【#122 修复】旧实现是按名字后缀猜的（`_grass`/`fern`/`flower`/`sapling`/`carpet`/`snow`），
     * **漏掉了 `#minecraft:leaves`**（`replaceable_by_trees` 的第一项！）以及
     * `large_fern` / `tall_grass` / `vine` / `dead_bush` / `glow_lichen` / `hanging_roots` …
     * <p>后果：`FancyTrunkPlacer` 的分枝原木（`placeLogBlock` 非 force 分支）一旦扫到**树叶**就
     * 返回 false ⇒ 整个 attachment 被 `continue` 跳过（连带 6 根原木 + 一顶树冠）。
     * 实测 324 区块：真值 `oak_log` 里**非竖原木（分枝）91 条**，我方只有 **31 条**。
     */
    private static boolean replaceable(int state) {
        if (state == 0) return true;
        String n = BlockStateHelper.getName(state);
        if (n == null) return true;
        if (n.contains("[")) n = n.substring(0, n.indexOf('['));
        if (n.startsWith("minecraft:")) n = n.substring(10);
        if (n.equals("air") || n.equals("cave_air") || n.equals("void_air")) return true;
        if (LEGACY_TREE_REPLACEABLE) {
            return n.endsWith("_grass") || n.endsWith("fern") || n.endsWith("flower")
                || n.contains("sapling") || n.contains("carpet") || n.equals("snow");
        }
        return BlockPredicates.blockTag("replaceable_by_trees").contains(n);
    }

    /** 用例入口：暴露 {@link #replaceable(int)}（原版 {@code TreeFeature.validTreePos}）。 */
    public static boolean isReplaceableForTree(int state) {
        return replaceable(state);
    }

    /** 用例入口：暴露 {@link #isFreeState(int)}（原版 {@code TreeFeature.isFree}）。 */
    public static boolean isFreeForTree(int state) {
        return isFreeState(state);
    }

    /** 原版 {@code TreeFeature.isFree}：{@code validTreePos || is(#logs)}（分枝可以穿过已有原木）。 */
    private static boolean isFreeState(int state) {
        if (replaceable(state)) return true;
        String n = BlockStateHelper.getName(state);
        if (n == null) return true;
        if (n.contains("[")) n = n.substring(0, n.indexOf('['));
        if (n.startsWith("minecraft:")) n = n.substring(10);
        return BlockPredicates.blockTag("logs").contains(n);
    }

    /**
     * ★★★ 原版 {@code TreeFeature.freeHeightScan}（混淆 {@code ezj.a(dwu,int,is,fay)}）：
     * 「该位置能长多高」的**唯一**检查。返回可用高度（可能小于 {@code trunkHeight}）。
     *
     * <pre>
     * for (h = 0; h &lt;= trunkHeight + 1; h++) {
     *     int r = minimumSize.getSizeAtHeight(trunkHeight, h);   // two_layers: h&lt;limit ? lower : upper
     *     for (dx,dz in [-r..r]^2) {
     *         if (trunkPlacer.canPlace(level,pos) &amp;&amp; (ignoreVines || !isVine(level,pos))) continue;
     *         return h - 2;
     *     }
     * }
     * return trunkHeight;
     * </pre>
     *
     * <p>其中 {@code trunkPlacer.canPlace(pos)} = {@code (isAir || is(#replaceable_by_trees))
     * || is(#logs)}；{@code isVine} = {@code is(vine)}。
     *
     * <p>★ 调用方随后判：{@code if (free < trunkHeight && (minClipped.isEmpty()
     * || free < minClipped.get())) return false;}
     */
    private static int freeHeightScan(WorldGenLevel l, int trunkHeight, int x, int y, int z,
                                      com.google.gson.JsonObject cfg) {
        int limit = intOr(cfg, "minimum_size", "limit", 1);
        int lower = intOr(cfg, "minimum_size", "lower_size", 0);
        int upper = intOr(cfg, "minimum_size", "upper_size", 1);
        boolean ignoreVines = cfg.has("ignore_vines") && cfg.get("ignore_vines").getAsBoolean();

        for (int h = 0; h <= trunkHeight + 1; h++) {
            int r = h < limit ? lower : upper;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (canPlaceTrunk(l, x + dx, y + h, z + dz)
                        && (ignoreVines || !isVine(l, x + dx, y + h, z + dz))) {
                        continue;
                    }
                    if (System.getProperty("charun.jsonDebug") != null) {
                        System.out.println("[block] h=" + h + " r=" + r
                            + " at=" + BlockStateHelper.getName(l.getBlock(x + dx, y + h, z + dz)));
                    }
                    return h - 2;
                }
            }
        }
        return trunkHeight;
    }

    /** 原版 {@code TrunkPlacer.canPlace} = {@code (isAir || is(#replaceable_by_trees)) || is(#logs)}。 */
    private static boolean canPlaceTrunk(WorldGenLevel l, int x, int y, int z) {
        int st = l.getBlock(x, y, z);
        if (st == 0) return true;                     // 越窗/空 = 空气
        String n = BlockStateHelper.getName(st);
        if (n == null) return true;
        if (n.equals("air") || n.equals("cave_air") || n.equals("void_air")) return true;
        return BlockPredicates.blockTag("replaceable_by_trees").contains(n)
            || BlockPredicates.blockTag("logs").contains(n);
    }

    /** 原版 {@code TreeFeature.isVine}。 */
    private static boolean isVine(WorldGenLevel l, int x, int y, int z) {
        return "vine".equals(BlockStateHelper.getName(l.getBlock(x, y, z)));
    }

    /** 读 {@code <section>.<key>} 的 int，缺省返回 def。 */
    private static int intOr(com.google.gson.JsonObject cfg, String section, String key, int def) {
        if (!cfg.has(section) || !cfg.get(section).isJsonObject()) return def;
        com.google.gson.JsonObject o = cfg.getAsJsonObject(section);
        return o.has(key) ? o.get(key).getAsInt() : def;
    }

    /** {@code FeatureSize.min_clipped_height}（缺省 = -1 表示 empty）。 */
    private static int minClippedHeight(com.google.gson.JsonObject cfg) {
        if (!cfg.has("minimum_size") || !cfg.get("minimum_size").isJsonObject()) return -1;
        com.google.gson.JsonObject o = cfg.getAsJsonObject("minimum_size");
        return o.has("min_clipped_height") ? o.get("min_clipped_height").getAsInt() : -1;
    }
}
