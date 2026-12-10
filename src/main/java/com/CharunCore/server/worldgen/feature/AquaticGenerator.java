package com.CharunCore.server.worldgen.feature;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;

public final class AquaticGenerator {

    private final int air, water;
    private final int stone, deepslate, dirt, grassBlock;
    private final int sand, sandstone, gravel, clay;
    private final int seagrass, tallSeagrass;
    /** ★ 2026-10-24：`tall_seagrass` 是双高植物，必须写 `half=lower` + `half=upper` 两格。 */
    private final int tallLower, tallUpper;
    private final int kelp, kelpPlant;
    private final int tubeCoral, brainCoral, bubbleCoral, fireCoral, hornCoral;
    private final int tubeCoralFan, brainCoralFan, bubbleCoralFan, fireCoralFan, hornCoralFan;
    private final int coralBlock;

    private static final int B_COLD_OCEAN = 6;
    private static final int B_DEEP_COLD_OCEAN = 9;
    private static final int B_DEEP_FROZEN_OCEAN = 11;
    private static final int B_DEEP_LUKEWARM_OCEAN = 12;
    private static final int B_DEEP_OCEAN = 13;
    private static final int B_FROZEN_OCEAN = 22;
    private static final int B_LUKEWARM_OCEAN = 29;
    private static final int B_OCEAN = 35;
    private static final int B_WARM_OCEAN = 58;
    private static final int B_RIVER = 41;
    private static final int B_FROZEN_RIVER = 24;
    private static final int B_SWAMP = 54;
    private static final int B_MANGROVE_SWAMP = 31;
    private static final int B_BEACH = 3;
    private static final int B_SNOWY_BEACH = 45;
    private static final int B_STONY_SHORE = 52;
    private static final int SEA_LEVEL = 63;

    private int[] topSolidY;

    public AquaticGenerator() {
        this.air = 0;
        this.water = BlockStateHelper.getDefault("water");
        this.stone = BlockStateHelper.getDefault("stone");
        this.deepslate = BlockStateHelper.getDefault("deepslate");
        this.dirt = BlockStateHelper.getDefault("dirt");
        this.grassBlock = BlockStateHelper.getDefault("grass_block");
        this.sand = BlockStateHelper.getDefault("sand");
        this.sandstone = BlockStateHelper.getDefault("sandstone");
        this.gravel = BlockStateHelper.getDefault("gravel");
        this.clay = BlockStateHelper.getDefault("clay");
        this.seagrass = BlockStateHelper.getDefault("seagrass");
        this.tallSeagrass = BlockStateHelper.getDefault("tall_seagrass");
        this.tallLower = BlockStateHelper.withProp(this.tallSeagrass, "half", "lower");
        this.tallUpper = BlockStateHelper.withProp(this.tallSeagrass, "half", "upper");
        this.kelp = BlockStateHelper.getDefault("kelp");
        this.kelpPlant = BlockStateHelper.getDefault("kelp_plant");
        this.tubeCoral = BlockStateHelper.getDefault("tube_coral");
        this.brainCoral = BlockStateHelper.getDefault("brain_coral");
        this.bubbleCoral = BlockStateHelper.getDefault("bubble_coral");
        this.fireCoral = BlockStateHelper.getDefault("fire_coral");
        this.hornCoral = BlockStateHelper.getDefault("horn_coral");
        this.tubeCoralFan = BlockStateHelper.getDefault("tube_coral_fan");
        this.brainCoralFan = BlockStateHelper.getDefault("brain_coral_fan");
        this.bubbleCoralFan = BlockStateHelper.getDefault("bubble_coral_fan");
        this.fireCoralFan = BlockStateHelper.getDefault("fire_coral_fan");
        this.hornCoralFan = BlockStateHelper.getDefault("horn_coral_fan");
        this.coralBlock = BlockStateHelper.getDefault("tube_coral_block");
    }

    public void generate(WorldGenLevel level, Chunk chunk, int chunkX, int chunkZ,
                         RandomSource rng, int[] colBiome, int[] topSolidY, boolean withPlants) {
        this.topSolidY = topSolidY;
        int baseX = chunkX * 16;
        int baseZ = chunkZ * 16;

        boolean hasWarmOcean = false;
        boolean hasColdOcean = false;
        boolean hasOcean = false;
        boolean hasRiver = false;
        boolean hasSwamp = false;
        boolean hasBeach = false;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int colIdx = lz * 16 + lx;
                int biome = colBiome[colIdx];
                hasWarmOcean |= isWarmOcean(biome);
                hasColdOcean |= isColdOcean(biome);
                hasOcean |= isOcean(biome);
                hasRiver |= biome == B_RIVER || biome == B_FROZEN_RIVER;
                hasSwamp |= biome == B_SWAMP || biome == B_MANGROVE_SWAMP;
                hasBeach |= biome == B_BEACH || biome == B_SNOWY_BEACH || biome == B_STONY_SHORE;
            }
        }

        boolean canPlaceDisks = hasWarmOcean || hasColdOcean || hasOcean || hasRiver || hasSwamp || hasBeach;
        if (canPlaceDisks) {
            placeDisks(level, baseX, baseZ, rng);
        }

        // ★★【2026-10-24】JSON 植被管线（step 9 VEGETAL_DECORATION）已经覆盖
        //   海带 / 海草 / 珊瑚，这里必须**跳过**，否则同一区块会放两遍：
        //   实测 jsonVeg=true 时 kelp_plant 从 5684 涨到 6186（真值 545），
        //   把水替换掉 ⇒ 含水层水 IoU 85.1% → 83.9%。
        if (!withPlants) {
            return;
        }

        // Vanilla placements (AquaticPlacements)。★ 2026-10-24 更正：原来第 6 个参数是
        // **布尔 tall**（暖洋恒 true=100%、其余恒 false=0%），而原版是 configured_feature
        // `seagrass_*` 里的 **probability**（逐字取自 1.21.11 jar 的 data/…/configured_feature/）：
        //   seagrass_short                -> probability 0.3（seagrass_normal / _cold / _warm）
        //   seagrass_tall                 -> probability 0.8（seagrass_deep / _deep_cold / _deep_warm）
        //   seagrass_slightly_less_short  -> probability 0.4（seagrass_river）
        //   seagrass_mid                  -> probability 0.6（seagrass_swamp）
        // 旧写法的后果：暖洋高海草 100%（应为 30%），其余群系 **高海草恒为 0**
        //（实测 6×6 区块：真值 tall_seagrass 212 格，手写版 **0**）。
        // ★★★【2026-10-25 忠实移植】原版每个海洋群系在 step 9 里**只登记一个** seagrass
        //   placed 特征（逐字取自 1.21.11 jar 的 worldgen/biome/*.json）：
        //     ocean              -> seagrass_normal      count 48, prob 0.3 (seagrass_short)
        //     deep_ocean         -> seagrass_deep        count 48, prob 0.8 (seagrass_tall)
        //     cold_ocean         -> seagrass_cold        count 32, prob 0.3
        //     deep_cold_ocean    -> seagrass_deep_cold   count 40, prob 0.8
        //     lukewarm/warm_ocean-> seagrass_warm        count 80, prob 0.3
        //     deep_lukewarm_ocean-> seagrass_deep_warm   count 80, prob 0.8
        //     frozen_ocean / deep_frozen_ocean -> **不登记任何 seagrass**（原版海里没有海草！）
        //     river -> seagrass_river count 48 prob 0.4 ; swamp -> seagrass_swamp count 64 prob 0.6
        //
        //   旧实现用**区块级 + 不互斥**的 if：
        //     hasWarmOcean / hasOcean(含暖洋+冷洋) / hasColdOcean / hasRiver / hasSwamp
        //   ⇒ 冷洋区块同时命中 hasColdOcean 与 hasOcean ⇒ 跑 32+48=80 次（原版 32，**2.5 倍**）；
        //     暖洋跑 80+48=128（原版 80）；**冻洋也跑**（原版完全没有）。
        //   实测（6×6 区块、chunk 0..5）：seagrass 真值 253、旧实现 867（343%）。
        //
        //   ★ 现在一次调用、**逐列**按该列群系查 (count, probability)，
        //     与原版 `biome` 修饰器（逐位置）语义一致。
        placeSeagrassByBiome(chunk, baseX, baseZ, rng, colBiome);

        // ── 海带（kelp）：同样逐列群系门 ──
        //   原版 biome JSON：warm/lukewarm/deep_lukewarm_ocean -> kelp_warm(ratio 80)；
        //   cold/deep_cold_ocean -> kelp_cold(ratio 120)；**frozen_ocean 不登记 kelp**。
        //   ocean/deep_ocean 也没有 kelp（原版只有暖/冷两族有）。
        if (hasWarmOcean) {
            placeKelp(chunk, baseX, baseZ, rng, 80, colBiome, this::isWarmOcean);
        }
        if (hasColdOcean) {
            placeKelp(chunk, baseX, baseZ, rng, 120, colBiome, this::isColdOceanKelp);
        }
        if (hasWarmOcean) {
            placeCoral(chunk, baseX, baseZ, rng);
        }
    }

    /** 原版 kelp 只在暖洋族 + 冷洋族出现；**冻洋不登记 kelp**（与 seagrass 同理）。 */
    private boolean isColdOceanKelp(int biome) {
        return biome == B_COLD_OCEAN || biome == B_DEEP_COLD_OCEAN;
    }

    private boolean isColdOcean(int biome) {
        return biome == B_COLD_OCEAN || biome == B_DEEP_COLD_OCEAN
            || biome == B_FROZEN_OCEAN || biome == B_DEEP_FROZEN_OCEAN;
    }

    private boolean isWarmOcean(int biome) {
        return biome == B_WARM_OCEAN || biome == B_LUKEWARM_OCEAN
            || biome == B_DEEP_LUKEWARM_OCEAN;
    }

    private boolean isOcean(int biome) {
        return isWarmOcean(biome) || isColdOcean(biome)
            || biome == B_OCEAN || biome == B_DEEP_OCEAN;
    }

    private void placeDisks(WorldGenLevel level, int baseX, int baseZ, RandomSource rng) {
        for (int i = 0; i < 3; i++) {
            int cx = baseX + rng.nextInt(16);
            int cz = baseZ + rng.nextInt(16);
            int cy = findWaterFloor(level, cx, cz);
            if (cy < -64) continue;
            if (level.getBlock(cx, cy + 1, cz) != water) continue;
            if (!isOpenWaterColumn(level, cx, cy, cz)) continue;
            int radius = 2 + rng.nextInt(5);
            placeDisk(level, cx, cy, cz, radius, 2, sand, sandstone,
                (b) -> b == dirt || b == grassBlock || b == sand || b == gravel);
        }

        for (int i = 0; i < 1; i++) {
            int cx = baseX + rng.nextInt(16);
            int cz = baseZ + rng.nextInt(16);
            int cy = findWaterFloor(level, cx, cz);
            if (cy < -64) continue;
            if (level.getBlock(cx, cy + 1, cz) != water) continue;
            if (!isOpenWaterColumn(level, cx, cy, cz)) continue;
            int radius = 2 + rng.nextInt(4);
            placeDisk(level, cx, cy, cz, radius, 2, gravel, gravel,
                (b) -> b == dirt || b == grassBlock || b == sand || b == gravel);
        }

        for (int i = 0; i < 1; i++) {
            int cx = baseX + rng.nextInt(16);
            int cz = baseZ + rng.nextInt(16);
            int cy = findWaterFloor(level, cx, cz);
            if (cy < -64) continue;
            if (level.getBlock(cx, cy + 1, cz) != water) continue;
            if (!isOpenWaterColumn(level, cx, cy, cz)) continue;
            int radius = 2 + rng.nextInt(2);
            placeDisk(level, cx, cy, cz, radius, 1, clay, clay,
                (b) -> b == dirt || b == clay || b == sand || b == gravel);
        }
    }

    // Water surface is at SEA_LEVEL-1: blocks y <= 62 are water, y == 63 (SEA_LEVEL) is air.
    // The open-water column must be checked up to the water top (y < SEA_LEVEL), not inclusive
    // of the air block at sea level, otherwise every ocean column is rejected.
    private boolean isOpenWaterColumn(WorldGenLevel level, int cx, int cy, int cz) {
        for (int y = cy + 1; y < SEA_LEVEL; y++) {
            if (level.getBlock(cx, y, cz) != water) return false;
        }
        return true;
    }

    private boolean isOpenWaterColumnChunk(Chunk chunk, int lx, int cy, int lz) {
        for (int y = cy + 1; y < SEA_LEVEL; y++) {
            if (chunk.getBlock(lx, y, lz) != water) return false;
        }
        return true;
    }

    private int findWaterFloor(WorldGenLevel level, int bx, int bz) {
        for (int y = 319; y >= -64; y--) {
            int block = level.getBlock(bx, y, bz);
            if (block != air && block != water) return y;
        }
        return -999;
    }

    private int findWaterFloor(Chunk chunk, int bx, int bz) {
        int lx = bx & 15;
        int lz = bz & 15;
        for (int y = 319; y >= -64; y--) {
            int block = chunk.getBlock(lx, y, lz);
            if (block != air && block != water) return y;
        }
        return -999;
    }

    private void placeDisk(WorldGenLevel level, int cx, int cy, int cz, int radius, int halfHeight,
                           int topBlock, int belowBlock,
                           java.util.function.IntPredicate targetTest) {
        int topY = cy + halfHeight;
        int bottomY = cy - halfHeight;
        int radiusSq = radius * radius;
        for (int dx = -radius; dx <= radius; dx++) {
            int bx = cx + dx;
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radiusSq) continue;
                int bz = cz + dz;
                boolean inRun = false;
                for (int y = topY; y >= bottomY; y--) {
                    int cur = level.getBlock(bx, y, bz);
                    if (targetTest.test(cur)) {
                        int place = topBlock;
                        if (level.getBlock(bx, y - 1, bz) == air) {
                            place = belowBlock;
                        }
                        level.setBlock(bx, y, bz, place);
                        inRun = true;
                    } else if (inRun) {
                        break;
                    }
                }
            }
        }
    }

    /**
     * 原版 {@code SeagrassFeature.place}（混淆 {@code ezd}，CFR 反编译逐行对照）：
     * <pre>
     *   if (level.getBlockState(p).is(WATER)) {
     *       boolean tall = rng.nextDouble() &lt; cfg.probability;   // ★ 在 water 判定之后才抽
     *       BlockState st = tall ? TALL_SEAGRASS : SEAGRASS;
     *       if (st.canSurvive(level, p)) {
     *           if (tall) { if (above is water) { setBlock(p, lower); setBlock(above, upper); } }
     *           else setBlock(p, st);
     *       }
     *   }
     * </pre>
     * ★ 高海草是**双高植物**：必须写 `half=lower` + `half=upper` 两格；只写下半段的话
     *   客户端会把它判成孤立方块并立即破坏 —— 等于白放。
     */
    /**
     * ★【2026-10-25 忠实移植】按**该列自己的群系**查 (count, probability) 后放海草。
     *
     * <p>原版每个海洋群系在 step 9 里只登记**一个** seagrass placed 特征
     * （逐字取自 1.21.11 jar 的 {@code worldgen/biome/*.json}）：
     * <table border="1">
     *   <tr><th>群系</th><th>placed</th><th>count</th><th>configured</th><th>probability</th></tr>
     *   <tr><td>ocean</td><td>seagrass_normal</td><td>48</td><td>seagrass_short</td><td>0.3</td></tr>
     *   <tr><td>deep_ocean</td><td>seagrass_deep</td><td>48</td><td>seagrass_tall</td><td>0.8</td></tr>
     *   <tr><td>cold_ocean</td><td>seagrass_cold</td><td>32</td><td>seagrass_short</td><td>0.3</td></tr>
     *   <tr><td>deep_cold_ocean</td><td>seagrass_deep_cold</td><td>40</td><td>seagrass_tall</td><td>0.8</td></tr>
     *   <tr><td>lukewarm_ocean / warm_ocean</td><td>seagrass_warm</td><td>80</td><td>seagrass_short</td><td>0.3</td></tr>
     *   <tr><td>deep_lukewarm_ocean</td><td>seagrass_deep_warm</td><td>80</td><td>seagrass_tall</td><td>0.8</td></tr>
     *   <tr><td>frozen_ocean / deep_frozen_ocean</td><td colspan="4"><b>不登记（原版海里没有海草）</b></td></tr>
     *   <tr><td>river / frozen_river</td><td>seagrass_river</td><td>48</td><td>_slightly_less_short</td><td>0.4</td></tr>
     *   <tr><td>swamp / mangrove_swamp</td><td>seagrass_swamp</td><td>64</td><td>seagrass_mid</td><td>0.6</td></tr>
     * </table>
     *
     * <p>旧实现用区块级 + **不互斥**的 if（{@code hasOcean} 含暖洋与冷洋）⇒
     * 冷洋跑 32+48=80 次（原版 32）、暖洋 128 次（原版 80）、冻洋也跑（原版没有）。
     * 实测 seagrass 真值 253 / 旧实现 867（**343%**）。
     */
    private void placeSeagrassByBiome(Chunk chunk, int baseX, int baseZ,
                                       RandomSource rng, int[] colBiome) {
        // ★ 原版语义：区块按其群系拿到 placed 列表，**每个 placed 跑自己的 count 次尝试**，
        //   每次随机一个位置，再由 `biome` 修饰器**逐位置**过滤（该列群系登记了它才留）。
        //   ⚠ count 是「这个 placed 的总尝试数」，**不是每列**（第一版按每列累加得
        //   12288 次 ⇒ seagrass 7613%，已纠正）。
        //   这里对区块内**出现过的每种群系**各跑一次其登记的 placed：
        //   混合区块会比原版多跑几个 placed，但每个都被逐列门限制，密度不会超。
        java.util.LinkedHashSet<Integer> present = new java.util.LinkedHashSet<>();
        for (int i = 0; i < 256; i++) present.add(colBiome[i]);
        for (int bi : present) {
            int count = seagrassCountForBiome(bi);
            if (count == 0) continue;
            double prob = seagrassProbForBiome(bi);
            for (int i = 0; i < count; i++) {
                int bx = baseX + rng.nextInt(16);
                int bz = baseZ + rng.nextInt(16);
                int lx = bx & 15;
                int lz = bz & 15;
                // 逐列群系门（对齐原版 `biome` 修饰器）
                if (colBiome[lz * 16 + lx] != bi) continue;
                placeSeagrassAt(chunk, bx, bz, lx, lz, rng, prob);
            }
        }
    }

    /** 该群系登记的海草 placed 特征的 count；0 = 不登记（不放海草）。 */
    private static int seagrassCountForBiome(int biome) {
        if (biome == B_OCEAN) return 48;                       // seagrass_normal
        if (biome == B_DEEP_OCEAN) return 48;                  // seagrass_deep
        if (biome == B_COLD_OCEAN) return 32;                  // seagrass_cold
        if (biome == B_DEEP_COLD_OCEAN) return 40;             // seagrass_deep_cold
        if (biome == B_LUKEWARM_OCEAN || biome == B_WARM_OCEAN) return 80;   // seagrass_warm
        if (biome == B_DEEP_LUKEWARM_OCEAN) return 80;         // seagrass_deep_warm
        if (biome == B_RIVER || biome == B_FROZEN_RIVER) return 48;         // seagrass_river
        if (biome == B_SWAMP || biome == B_MANGROVE_SWAMP) return 64;       // seagrass_swamp
        return 0;                                             // frozen_* 等：不登记
    }

    /** 该群系登记的海草 configured 的 probability。 */
    private static double seagrassProbForBiome(int biome) {
        if (biome == B_DEEP_OCEAN || biome == B_DEEP_COLD_OCEAN
            || biome == B_DEEP_LUKEWARM_OCEAN) return 0.8;     // seagrass_tall
        if (biome == B_RIVER || biome == B_FROZEN_RIVER) return 0.4;         // slightly_less_short
        if (biome == B_SWAMP || biome == B_MANGROVE_SWAMP) return 0.6;      // seagrass_mid
        return 0.3;                                            // seagrass_short
    }

    /** 在指定列放一株海草（水底第一格）；返回是否真的放下。 */
    private boolean placeSeagrassAt(Chunk chunk, int bx, int bz, int lx, int lz,
                                    RandomSource rng, double tallProb) {
        int floorY = findWaterFloor(chunk, bx, bz);
        if (floorY < -64) return false;
        int y = floorY + 1;
        if (chunk.getBlock(lx, y, lz) != water) return false;
        if (!isOpenWaterColumnChunk(chunk, lx, floorY, lz)) return false;
        boolean tall = rng.nextDouble() < tallProb;
        if (tall) {
            if (chunk.getBlock(lx, y + 1, lz) != water) return false;
            chunk.setBlock(lx, y, lz, tallLower != 0 ? tallLower : tallSeagrass);
            chunk.setBlock(lx, y + 1, lz, tallUpper != 0 ? tallUpper : tallSeagrass);
        } else {
            chunk.setBlock(lx, y, lz, seagrass);
        }
        return true;
    }

    /**
     * 原版 `kelp_warm` / `kelp_cold` 的 count 是 **`noise_based_count`**（不是固定值）：
     * <pre>
     *   n = ceil((BIOME_INFO_NOISE.getValue(chunkX/80.0, chunkZ/80.0) + offset) * noise_to_count_ratio)
     * </pre>
     * `kelp_warm` ratio=80、`kelp_cold` ratio=120，`noise_factor` 都是 80、offset 0。
     * 旧实现直接把 ratio 当固定 count（80/120）⇒ 每区块恒定放 80~120 株，
     * 实测 `kelp_plant` 超量 **11 倍**（5843 vs 真值 545），并把大量水替换成海带。
     */
    private void placeKelp(Chunk chunk, int baseX, int baseZ, RandomSource rng, int ratio,
                           int[] colBiome, java.util.function.IntPredicate biomeOk) {
        double noise = com.CharunCore.server.worldgen.feature.vanilla.PlacementModifiers
            .biomeInfoNoise(baseX / 80.0, baseZ / 80.0);
        int count = Math.max(0, (int) Math.ceil(noise * ratio));
        for (int i = 0; i < count; i++) {
            int bx = baseX + rng.nextInt(16);
            int bz = baseZ + rng.nextInt(16);
            int lx = bx & 15;
            int lz = bz & 15;
            // ★ 逐列群系门（对齐原版 `biome` 修饰器）
            if (!biomeOk.test(colBiome[lz * 16 + lx])) continue;
            int floorY = findWaterFloor(chunk, bx, bz);
            if (floorY < -64) continue;
            int startY = floorY + 1;
            if (chunk.getBlock(lx, startY, lz) != water) continue;
            if (!isOpenWaterColumnChunk(chunk, lx, floorY, lz)) continue;
            int height = 1 + rng.nextInt(10);
            int topY = startY + height;
            if (topY > 319) topY = 319;
            for (int y = startY; y < topY; y++) {
                if (chunk.getBlock(lx, y, lz) != water) break;
                if (y == topY - 1) {
                    chunk.setBlock(lx, y, lz, kelp);
                } else {
                    chunk.setBlock(lx, y, lz, kelpPlant);
                }
            }
        }
    }

    private void placeCoral(Chunk chunk, int baseX, int baseZ, RandomSource rng) {
        int[] corals = {tubeCoral, brainCoral, bubbleCoral, fireCoral, hornCoral};
        int[] fans = {tubeCoralFan, brainCoralFan, bubbleCoralFan, fireCoralFan, hornCoralFan};

        for (int i = 0; i < 20; i++) {
            int bx = baseX + rng.nextInt(16);
            int bz = baseZ + rng.nextInt(16);
            int lx = bx & 15;
            int lz = bz & 15;
            int floorY = findWaterFloor(chunk, bx, bz);
            if (floorY < -64) continue;

            // Coral structure: coral block base + coral plant on top
            int y = floorY + 1;
            if (chunk.getBlock(lx, y, lz) != water) continue;
            if (!isOpenWaterColumnChunk(chunk, lx, floorY, lz)) continue;

            // Place a coral block on the floor
            if (chunk.getBlock(lx, floorY, lz) == stone || chunk.getBlock(lx, floorY, lz) == sand
                || chunk.getBlock(lx, floorY, lz) == gravel) {
                int c = rng.nextInt(3);
                if (c == 0) {
                    // Coral block
                    int blockIdx = rng.nextInt(5);
                    int cb = switch (blockIdx) {
                        case 0 -> BlockStateHelper.getDefault("tube_coral_block");
                        case 1 -> BlockStateHelper.getDefault("brain_coral_block");
                        case 2 -> BlockStateHelper.getDefault("bubble_coral_block");
                        case 3 -> BlockStateHelper.getDefault("fire_coral_block");
                        default -> BlockStateHelper.getDefault("horn_coral_block");
                    };
                    chunk.setBlock(lx, y, lz, cb);
                    if (rng.nextInt(3) == 0 && y + 1 <= 319 && chunk.getBlock(lx, y + 1, lz) == water) {
                        chunk.setBlock(lx, y + 1, lz, corals[rng.nextInt(5)]);
                    }
                } else if (c == 1) {
                    // Coral fan on floor
                    chunk.setBlock(lx, y, lz, fans[rng.nextInt(5)]);
                } else {
                    // Coral plant directly on floor
                    chunk.setBlock(lx, y, lz, corals[rng.nextInt(5)]);
                }
            }
        }
    }
}
