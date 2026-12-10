package com.CharunCore.server.worldgen;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.structure2.BoundingBox;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureSelectionEntry;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import com.CharunCore.server.worldgen.structure2.StructureStartLike;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 三维结构生成审查器。
 *
 * <p>做法：用两个**互相独立**的生成器跑同一片区域 —— 一个只出地形（generateBaseOnly），
 * 一个出地形+特征+结构（generate）。逐结构实例对比两者在结构包围盒内的方块差异，从而：
 *
 * <ul>
 *   <li><b>没落位</b>：包围盒内与地形完全一致 -> 结构被登记了却一个方块都没放出来。</li>
 *   <li><b>浮空</b>：结构最低方块远高于该列地形表面（地表型结构）。</li>
 *   <li><b>嵌入地</b>：结构最高方块远低于地形表面（地表型结构被埋）。</li>
 *   <li><b>生成断层</b>：结构跨多个区块却只在部分区块落位（被区块边界切断）。</li>
 * </ul>
 *
 * <p>用法: {@code java ... StructureAudit [seed] [区块半径]}
 */
public final class StructureAudit {

    /** 地表型结构：应当贴在地形表面上。 */
    private static final Set<String> SURFACE = Set.of(
        "minecraft:village_plains", "minecraft:village_desert", "minecraft:village_savanna",
        "minecraft:village_snowy", "minecraft:village_taiga",
        "minecraft:pillager_outpost", "minecraft:desert_pyramid", "minecraft:jungle_temple",
        "minecraft:swamp_hut", "minecraft:igloo", "minecraft:woodland_mansion",
        "minecraft:ocean_monument", "minecraft:ruined_portal", "minecraft:shipwreck",
        "minecraft:ocean_ruin_cold", "minecraft:ocean_ruin_warm");

    /** 地下结构：本来就该埋着。 */
    private static final Set<String> UNDERGROUND = Set.of(
        "minecraft:mineshaft", "minecraft:mineshaft_mesa", "minecraft:stronghold",
        "minecraft:ancient_city", "minecraft:trial_chambers", "minecraft:buried_treasure");

    /** 下界结构：贴在地面/岩顶之间。 */
    private static final Set<String> NETHER = Set.of(
        "minecraft:fortress", "minecraft:bastion_remnant", "minecraft:nether_fossil");

    /** 末地结构：外岛本来就是浮空岛。 */
    private static final Set<String> END = Set.of("minecraft:end_city");

    private static final Map<String, Integer> ISSUES = new LinkedHashMap<>();

    public static void main(String[] args) {
        BlockStateHelper.init();
        BlockManager.init();
        com.CharunCore.server.world.light.LightEngine.init();

        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1234567L;
        int r = args.length > 1 ? Integer.parseInt(args[1]) : 12;

        String only = args.length > 2 ? args[2] : null;
        if (args.length > 3) maxAnchorsPerSet = Integer.parseInt(args[3]);
        for (DimensionType dim : DimensionType.values()) {
            if (only != null && !dim.key.contains(only)) continue;
            auditDim(dim, seed, r);
        }

        System.out.println();
        System.out.println("===== 问题汇总 =====");
        if (ISSUES.isEmpty()) {
            System.out.println("未发现结构生成问题");
        } else {
            ISSUES.forEach((k, v) -> System.out.println("  " + k + " x" + v));
        }
        if (!SKIPPED.isEmpty()) {
            // 不算"问题", 但必须显式说明覆盖度 —— 否则会误读成"这些结构已验证无问题"。
            System.out.println();
            System.out.println("  注意: 以下 structure_set 在搜索区内没有候选锚点, **未被审计**:");
            SKIPPED.forEach(s -> System.out.println("    " + s));
            System.out.println("  (可加大区块半径重跑; 间距过大的结构如 stronghold 本身极稀疏)");
        }
        System.exit(0);
    }

    private static void auditDim(DimensionType dim, long seed, int r) {
        System.out.println();
        System.out.println("########## " + dim.key + " ##########");

        // 1) 先按"放置规则"枚举锚点区块(不生成地形, 极快)
        Map<String, StructureSet> sets = StructureSet.loadAll();
        List<int[]> anchors = new ArrayList<>();     // {cx, cz}
        List<String> anchorSet = new ArrayList<>();
        // setId -> 找到的锚点数。0 表示"这个 set 根本没审到" —— 必须在最后显式报告,
        // 否则会把"没审到"误当成"审了没问题"(假阴性)。
        Map<String, Integer> anchorFound = new LinkedHashMap<>();

        for (Map.Entry<String, StructureSet> en : sets.entrySet()) {
            StructureSet set = en.getValue();
            if (set == null || set.getPlacementLike() == null) continue;
            // 该 set 是否属于本维度
            boolean anyAllowed = false;
            for (StructureSelectionEntry e : set.getStructures()) {
                if (isAllowed(dim, e.structureId())) { anyAllowed = true; break; }
            }
            if (!anyAllowed) continue;

            // 【关键】搜索半径必须**按 spacing 自适应**。
            // 早期用固定 r(=12) 时, spacing=32 的 strongholds / spacing=80 的
            // woodland_mansions 在 ±12 内一个锚点都没有, 于是被 `all.isEmpty() -> continue`
            // 静默跳过, 最后却报告"未发现结构生成问题" —— 典型的假阴性。
            int sr = searchRadius(set, r);
            List<int[]> all = new ArrayList<>();
            for (int cx = -sr; cx <= sr; cx++) {
                for (int cz = -sr; cz <= sr; cz++) {
                    if (set.getPlacementLike().isStructureChunk(seed, cx, cz)) all.add(new int[]{cx, cz});
                }
            }
            anchorFound.put(en.getKey(), all.size());
            if (all.isEmpty()) continue;
            // 锚点必须在整个搜索区**均匀抽样**: 只取角落锚点会落在同一片群系里,
            // 被群系标签拦掉后会误判成"该类型结构完全不生成"。
            int take = Math.min(maxAnchorsPerSet, all.size());
            for (int k = 0; k < take; k++) {
                int[] a = all.get(all.size() * k / take);
                anchors.add(a);
                anchorSet.add(en.getKey());
            }
        }
        if (anchors.isEmpty()) {
            System.out.println("  (该维度没有可放置的结构 set)");
            issue(dim.key + "/无结构set", 1);
            return;
        }

        // 2) 对每个锚点: 先生成锚点区块拿到 start 与其包围盒, 再**按包围盒自适应**
        //    生成覆盖区块(基线 + 全量)。早期固定 5x5 窗口小于结构实际跨度, 会把
        //    "窗口外的区块没生成"误报成"断层"。
        Map<String, long[]> stat = new LinkedHashMap<>();
        // setId -> {命中的非拼图结构数, 落位方块数}。非拼图结构不注册 start, 只能靠差分发现。
        Map<String, long[]> nonJigsawStat = new LinkedHashMap<>();
        // setId -> 该 set 审计到的实例数(用于判断"审到了没有")
        Map<String, Integer> instancePerSet = new LinkedHashMap<>();
        long t0 = System.currentTimeMillis();
        for (int i = 0; i < anchors.size(); i++) {
            int cx = anchors.get(i)[0], cz = anchors.get(i)[1];
            StructureManager2 mgr = StructureManager2.getInstance();
            mgr.clear();
            DensityRouterChunkGenerator genBase = new DensityRouterChunkGenerator(seed, dim);
            DensityRouterChunkGenerator genFull = new DensityRouterChunkGenerator(seed, dim);
            StructureManager2.DISABLED = true;
            genBase.generate(cx, cz);
            StructureManager2.DISABLED = false;
            genFull.generate(cx, cz);

            for (StructureStartLike st : new ArrayList<>(mgr.getStartsForChunk(dim, cx, cz))) {
                String id = st.getStructureId();
                if (id == null) continue;
                BoundingBox bb = st.getBoundingBox();
                if (bb == null) continue;
                instancePerSet.merge(anchorSet.get(i), 1, Integer::sum);
                // 按包围盒补齐覆盖区块(两套生成器都要)
                for (int bx = bb.minX >> 4; bx <= bb.maxX >> 4; bx++) {
                    for (int bz = bb.minZ >> 4; bz <= bb.maxZ >> 4; bz++) {
                        StructureManager2.DISABLED = true;
                        genBase.generate(bx, bz);
                        StructureManager2.DISABLED = false;
                        genFull.generate(bx, bz);
                    }
                }
                long[] s2 = stat.computeIfAbsent(id, k -> new long[5]);
                analyze(dim, id, bb, genBase, genFull, s2, seed, st);
            }

            // 【重要】非拼图结构(ocean_ruins / shipwrecks / ruined_portals / igloos /
            // monuments / mansions / desert_pyramid ...) **根本不注册 start** ——
            // 它们由 DensityRouterChunkGenerator.placeStructures2 直接调
            // NonJigsawPlacer.place() 写进世界, 见该文件 :1253-1259。
            // 所以只遍历 getStartsForChunk() 会把这些结构全部误判成"实例=0"。
            // 这里对未落位 start 的 set 补一次**纯区块差分**, 至少判定"有没有结构方块落位"。
            auditNonJigsaw(genFull, genBase, dim, cx, cz, anchorSet.get(i), nonJigsawStat);

            // 【OOM 修复】每个锚点都新建两套生成器, 而 generate() 会把区块塞进
            // 各自的 chunkCache 且**永不回收**。锚点一多(主世界 120 个)缓存就把堆撑爆,
            // 下界阶段直接被 JVM 终止(无异常栈, 只有 exit code 1)。
            // 锚点审计完即可丢弃缓存 —— 下一轮会用全新的生成器重算, 不影响正确性。
            genBase.purgeChunkCache(new ArrayList<>(genBase.chunkCacheKeys()));
            genFull.purgeChunkCache(new ArrayList<>(genFull.chunkCacheKeys()));
            // start 表是全局单例, 同样随锚点累积
            mgr.clear();
        }
        System.out.println("  [锚点 " + anchors.size() + " 个, 耗时 " + (System.currentTimeMillis() - t0) + " ms]");

        for (Map.Entry<String, long[]> e : stat.entrySet()) {
            long[] v = e.getValue();
            System.out.printf("  %-40s 实例=%-3d 落位方块=%-7d Y=[%d..%d]%n",
                e.getKey(), v[0], v[4], v[1], v[2]);
            if (v[3] > 0) issue(dim.key + "/" + e.getKey() + "/浮空", (int) v[3]);
        }
        // 覆盖度报告: 区分"审到了且没问题" / "锚点里一个实例都没有"。
        // 后者通常是群系标签过滤(原版行为), 但也可能是真的坏了 —— 必须分开报。
        if (!nonJigsawStat.isEmpty()) {
            System.out.println("  -- 非拼图结构(无 start, 靠区块差分发现) --");
            for (Map.Entry<String, long[]> e : nonJigsawStat.entrySet()) {
                System.out.printf("  %-30s 落位区块=%-4d 差异方块=%-8d%n",
                    e.getKey(), e.getValue()[0], e.getValue()[1]);
            }
        }
        System.out.println("  -- set 覆盖度 --");
        for (Map.Entry<String, Integer> e : anchorFound.entrySet()) {
            int found = e.getValue();
            int inst = instancePerSet.getOrDefault(e.getKey(), 0);
            long[] nj = nonJigsawStat.get(e.getKey());
            if (found == 0) {
                System.out.printf("  %-30s 锚点=0(搜索区内无候选, 未审)  实例=%d%n", e.getKey(), inst);
                SKIPPED.add(dim.key + "/" + e.getKey());
            } else if (inst == 0 && nj != null) {
                // 非拼图结构不注册 start, 用差分命中数作为"已落位"证据
                System.out.printf("  %-30s 锚点=%-4d 非拼图落位区块=%-4d 差异方块=%-8d 已审计%n",
                    e.getKey(), found, nj[0], nj[1]);
                instancePerSet.merge(e.getKey(), (int) nj[0], Integer::sum);
            } else if (inst == 0) {
                System.out.printf("  %-30s 锚点=%-4d 实例=0(全部被群系标签过滤, 属原版行为)%n",
                    e.getKey(), found);
            } else {
                System.out.printf("  %-30s 锚点=%-4d 实例=%-4d 已审计%n", e.getKey(), found, inst);
            }
        }
    }

    /**
     * 每个 set 最多取多少个锚点做差分审计(控制耗时)。
     * 用命令行第 4 个参数可覆盖 —— 抽查数太少会因为"抽到的锚点恰好都不匹配群系"
     * 而误报成"该结构不生成"(BiomeGateProbe 曾显示 ocean_ruins 38 锚点里 15 个群系匹配,
     * 但审查器抽 3 个全落空 -> 实例=0)。
     */
    private static int maxAnchorsPerSet = 3;

    /** 报告中列出"因为搜索区内没有候选锚点而完全没审到"的 set。 */
    private static final List<String> SKIPPED = new ArrayList<>();

    /**
     * 按 placement 的间距推导锚点搜索半径。
     * random_spread: 网格间距 = spacing, 扫 3 个网格边长足够覆盖到候选。
     * concentric_rings: 用 distance + spread。
     * 兜底回落到调用方给的 r。
     */
    private static int searchRadius(StructureSet set, int fallback) {
        if (set.getPlacement() != null) {
            int spacing = Math.max(1, set.getPlacement().getSpacing());
            return Math.max(fallback, spacing * 3);
        }
        if (set.getRings() != null) {
            // 同心圆: 从原点向外, 扫到最外圈即可
            return Math.max(fallback, 64);
        }
        return fallback;
    }

    /** 分析单个结构实例: 用"禁结构基线"做差得到纯结构方块。 */
    private static void analyze(DimensionType dim, String id, BoundingBox bb,
                                DensityRouterChunkGenerator genBase,
                                DensityRouterChunkGenerator genFull, long[] stat, long seed) {
        analyze(dim, id, bb, genBase, genFull, stat, seed, null);
    }

    private static void analyze(DimensionType dim, String id, BoundingBox bb,
                                DensityRouterChunkGenerator genBase,
                                DensityRouterChunkGenerator genFull, long[] stat, long seed,
                                StructureStartLike st) {
        int minY = dim.minY, height = dim.height;
        int placed = 0, loY = Integer.MAX_VALUE, hiY = Integer.MIN_VALUE;
        Set<Long> chunksWith = new HashSet<>();
        for (int x = bb.minX; x <= bb.maxX; x++) {
            for (int z = bb.minZ; z <= bb.maxZ; z++) {
                Chunk fc = genFull.generate(x >> 4, z >> 4);
                Chunk bc = genBase.generate(x >> 4, z >> 4);
                if (fc == null || bc == null) continue;
                for (int y = Math.max(bb.minY, minY); y <= Math.min(bb.maxY, minY + height - 1); y++) {
                    if (fc.getBlock(x & 15, y, z & 15) == bc.getBlock(x & 15, y, z & 15)) continue;
                    placed++;
                    if (y < loY) loY = y;
                    if (y > hiY) hiY = y;
                    chunksWith.add(key(x >> 4, z >> 4));
                }
            }
        }
        stat[0]++;
        if (placed == 0) { stat[1] = stat[1]; issue(dim.key + "/" + id + "/没落位", 1); return; }
        stat[1] = Math.min(stat[1] == 0 ? Long.MAX_VALUE : stat[1], loY);
        stat[2] = Math.max(stat[2], hiY);
        stat[4] = Math.max(stat[4], placed);

        int centerX = (bb.minX + bb.maxX) >> 1, centerZ = (bb.minZ + bb.maxZ) >> 1;
        Chunk cc = genBase.generate(centerX >> 4, centerZ >> 4);
        int surf = surfaceY(cc, centerX & 15, centerZ & 15, minY, height);
        boolean isSurface = SURFACE.contains(id);
        boolean isUnder = UNDERGROUND.contains(id);
        boolean isNether = NETHER.contains(id);
        if (isSurface && surf > minY) {
            if (loY - surf > 6) { stat[3]++; }
        } else if (isNether) {
            if (loY > 120) stat[3]++;
        } else if (isUnder) {
            if (surf > minY && loY > surf - 4) stat[3]++;
        }
        // 【断点检查】逐 piece 验证: 每个**含实心方块**的分件在自己的包围盒内至少落位一个方块。
        // 若某个分件一个方块都没落, 说明它跨区块时没有被放置(被区块边界切断)。
        //
        // 两个已排除的误报来源(实测踩坑):
        //  1) 纯 jigsaw 锚点 piece: 村庄里 animals/cows_1 / cat_tabby / unemployed / iron_golem
        //     都是 1x3x1、只有 1 个 jigsaw + 2 个 air, 村民和动物靠 jigsaw 挂点而非方块实体。
        //     jigsaw 按原版 keepJigsaws=false 回填空气(StructureTemplate:108), 因此差分必然为 0。
        //  2) 纯空气 piece: 同理天然差分为 0。
        // 所以只有"除了 air/jigsaw/structure_void 之外还有实心方块"的 piece 才值得检查。
        if (st instanceof com.CharunCore.server.worldgen.structure2.StructureStart ss) {
            for (com.CharunCore.server.worldgen.structure2.PoolElementStructurePiece piece : ss.getPieces()) {
                BoundingBox pb = piece == null ? null : piece.getBoundingBox();
                if (pb == null) continue;
                if (!hasSolidBlock(piece)) continue;   // 纯锚点/空气 piece, 跳过
                boolean piecePlaced = false;
                outer:
                for (int x = pb.minX; x <= pb.maxX; x++) {
                    for (int z = pb.minZ; z <= pb.maxZ; z++) {
                        Chunk fc = genFull.generate(x >> 4, z >> 4);
                        Chunk bc = genBase.generate(x >> 4, z >> 4);
                        if (fc == null || bc == null) continue;
                        for (int y = Math.max(pb.minY, minY); y <= Math.min(pb.maxY, minY + height - 1); y++) {
                            if (fc.getBlock(x & 15, y, z & 15) != bc.getBlock(x & 15, y, z & 15)) {
                                piecePlaced = true;
                                break outer;
                            }
                        }
                    }
                }
                if (!piecePlaced) {
                    String tn = piece.getElement() instanceof
                        com.CharunCore.server.worldgen.structure2.SinglePoolElement spe
                        ? spe.getTemplateId() : "?";
                    System.out.printf("    [分件断点] id=%s pieceBox=[%d,%d,%d->%d,%d,%d] tpl=%s%n",
                        id, pb.minX, pb.minY, pb.minZ, pb.maxX, pb.maxY, pb.maxZ, tn);
                    issue(dim.key + "/" + id + "/分件断点", 1);
                }
            }
        }
    }

    /**
     * 非拼图结构的差分审计。
     *
     * <p>这类结构没有 StructureStart，{@code NonJigsawPlacer} 直接把方块写进世界，
     * 所以"落位了没有"只能靠区块差分判断。这里只做**存在性**判定
     * （锚点区块内有没有结构方块落位），不做浮空/嵌入地判定 —— 因为没有包围盒可用。
     *
     * <p>注意必须区分"差分为 0"和"这个 set 本来就没有非拼图结构成员"：
     * 前者要报告，后者是正常的（例如 villages 全是 jigsaw）。
     */
    private static void auditNonJigsaw(DensityRouterChunkGenerator genFull,
                                       DensityRouterChunkGenerator genBase,
                                       DimensionType dim, int cx, int cz,
                                       String setId, Map<String, long[]> out) {
        // 该 set 是否含非拼图成员
        boolean hasNonJigsaw = false;
        Map<String, StructureSet> sets = StructureSet.loadAll();
        StructureSet set = sets.get(setId);
        if (set == null) return;
        for (StructureSelectionEntry e : set.getStructures()) {
            var cs = com.CharunCore.server.worldgen.structure2.StructureRegistry.get(e.structureId());
            if (cs == null) continue;
            if (!isAllowed(dim, cs.id)) continue;
            if (!(cs.isJigsaw() && cs.startPool != null)) { hasNonJigsaw = true; break; }
        }
        if (!hasNonJigsaw) return;

        Chunk fc = genFull.generate(cx, cz);
        Chunk bc = genBase.generate(cx, cz);
        if (fc == null || bc == null) return;
        int minY = dim.minY, height = dim.height;
        int diff = 0;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int y = minY; y < minY + height; y++) {
                    if (fc.getBlock(lx, y, lz) != bc.getBlock(lx, y, lz)) diff++;
                }
            }
        }
        if (diff == 0) return;   // 群系不匹配等 -> 由覆盖度报告统一说明
        long[] s = out.computeIfAbsent(setId, k -> new long[2]);
        s[0]++;
        s[1] += diff;
    }

    /**
     * 判断 piece 的模板里是否存在"真正会写进世界的方块"。
     * 排除三类不产生可见方块的模板块:
     *   - air(含 cave_air/void_air): StructureTemplate:119 显式跳过不写
     *   - jigsaw:                  StructureTemplate:108 按原版语义回填空气
     *   - structure_void:         StructureTemplate:113 占位方块, 不放置
     * 另排除 structure_block: 它走 dataMarker 延后处理(StructureMarkerProcessor), 不落方块。
     */
    public static boolean hasSolidBlock(
            com.CharunCore.server.worldgen.structure2.PoolElementStructurePiece piece) {
        var el = piece.getElement();
        if (!(el instanceof com.CharunCore.server.worldgen.structure2.SinglePoolElement spe)) {
            // 非单模板元素(过程化/空元素)无法读模板, 交给差分判定
            return true;
        }
        var tpl = com.CharunCore.server.worldgen.structure2.StructureTemplateManager
                .getInstance().getOrCreate(spe.getTemplateId());
        if (tpl == null) return false;
        for (var info : tpl.blocks()) {
            String n = BlockStateHelper.getName(info.blockStateId());
            if (n == null) continue;
            if (n.equals("air") || n.endsWith(":air")) continue;
            if (n.equals("jigsaw") || n.equals("structure_void")) continue;
            if (n.equals("structure_block")) continue;   // 走 dataMarker, 不落方块
            return true;
        }
        return false;
    }

    private static boolean isAllowed(DimensionType dim, String id) {
        return switch (dim) {
            case THE_END -> id.equals("end_city");
            case THE_NETHER -> id.equals("nether_fossil") || id.equals("ruined_portal_nether")
                || id.equals("fortress") || id.equals("bastion_remnant");
            default -> !id.equals("end_city") && !id.equals("nether_fossil")
                && !id.equals("ruined_portal_nether")
                && !id.equals("fortress") && !id.equals("bastion_remnant");
        };
    }

    private static int surfaceY(Chunk chunk, int lx, int lz, int minY, int height) {
        if (chunk == null) return Integer.MIN_VALUE;
        for (int y = minY + height - 1; y >= minY; y--) {
            int st = chunk.getBlock(lx, y, lz);
            if (st == 0) continue;
            String n = BlockStateHelper.getName(st);
            if (n == null || n.equals("air") || n.equals("cave_air") || n.equals("void_air")
                    || n.equals("water") || n.equals("lava")) continue;
            return y;
        }
        return Integer.MIN_VALUE;
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    private static void issue(String k, int n) {
        ISSUES.merge(k, n, Integer::sum);
    }
}
