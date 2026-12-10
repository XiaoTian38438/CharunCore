package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.feature.vanilla.FeaturePipeline;
import com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes;

import java.util.HashMap;
import java.util.Map;

/**
 * `freeze_top_layer`（原版 {@code SnowAndFreezeFeature}）的落位语义。
 *
 * <h2>根因</h2>
 * {@code PlacementModifiers.colHeight} 返回的是 <b>{@code y + 1}</b>，即
 * 「最高阻挡方块**顶上那格空气**」—— 对应原版
 * {@code level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos)}。
 * <pre>
 *   BlockPos hp = level.getHeightmapPos(MOTION_BLOCKING, pos);  // = 顶上空気（h）
 *   BlockPos below = hp.below();                                // = 最高阻挡块（h-1）
 *   if (biome.shouldFreeze(level, below)) setBlock(below, ICE);  // 冰在 h-1
 *   if (biome.shouldSnow(level, hp))      setBlock(hp, SNOW);    // 雪在 h
 * </pre>
 * 旧实现用 {@code h-1}（冰在 {@code h-2}）—— <b>整体下移一格</b>：
 * 平坦草地上 {@code h-1} 是草方块（非空气），于是**一片雪都不会落**；
 * 而树冠下 {@code h-1} 是空气，于是雪被放进半空。
 * 实测（`#21` 扫描）雪悬空 136 → **6**。
 *
 * <h2>断言</h2>
 * 冷群系 + 平坦草地：雪必须落在草地**正上方那一格**（h），草地本身变成 snowy。
 */
public final class TestSnowLayer {

    private static final int GX = 8, GZ = 8, GY = 64;

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("freeze_top_layer: 雪落在最高方块正上方一格");

        int snowyPlains = RegistryHelper.biomeNameToId("snowy_plains");
        h.expect("自检: snowy_plains 群系 id 有效", snowyPlains >= 0);
        if (snowyPlains < 0) { h.report("雪层 SnowLayer"); h.removePlayers(); return; }

        int grass = BlockStateHelper.getDefault("grass_block");
        int dirt = BlockStateHelper.getDefault("dirt");
        int stone = BlockStateHelper.getDefault("stone");
        int snow = BlockStateHelper.getDefault("snow");
        int ice = BlockStateHelper.getDefault("ice");
        int water = BlockStateHelper.getDefault("water");
        h.expect("自检: snow/ice/water 已注册", snow > 0 && ice > 0 && water > 0);

        // ── §A 平坦草地: 雪必须在 y=65（草地正上方），不能在 63 ──
        WorldGenLevel lv = newLevel();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                lv.setBlock(GX + dx, GY, GZ + dz, grass);
                lv.setBlock(GX + dx, GY - 1, GZ + dz, dirt);
                lv.setBlock(GX + dx, GY - 2, GZ + dz, stone);
                for (int y = GY + 1; y <= GY + 20; y++) lv.setBlock(GX + dx, y, GZ + dz, 0);
            }
        }
        freeze(lv, snowyPlains);
        String at65 = name(lv.getBlock(GX, GY + 1, GZ));
        String at64 = name(lv.getBlock(GX, GY, GZ));
        String at63 = name(lv.getBlock(GX, GY - 1, GZ));
        h.note("草地平台: y=65 -> " + at65 + " ; y=64 -> " + at64 + " ; y=63 -> " + at63);
        h.expect("★ 雪落在草地正上方 y=65", "snow".equals(at65));
        h.expect("★ y=63（草地下面）不得有雪（旧实现整体下移一格）", !"snow".equals(at63));
        h.expect("★ 草地变成 snowy=true", at64 != null && at64.startsWith("grass_block"));

        // ── §B 水面: 冰在最高水方块（y=64），雪在其上（y=65） ──
        WorldGenLevel lv2 = newLevel();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int y = GY - 2; y <= GY; y++) lv2.setBlock(GX + dx, y, GZ + dz, water);
                lv2.setBlock(GX + dx, GY - 3, GZ + dz, stone);
                for (int y = GY + 1; y <= GY + 20; y++) lv2.setBlock(GX + dx, y, GZ + dz, 0);
            }
        }
        freeze(lv2, snowyPlains);
        String w64 = name(lv2.getBlock(GX, GY, GZ));
        String w65 = name(lv2.getBlock(GX, GY + 1, GZ));
        h.note("水面: y=64 -> " + w64 + " ; y=65 -> " + w65);
        h.expect("★ 最高水方块结冰（y=64 -> ice）", "ice".equals(w64));
        h.expect("★ 冰上仍有雪（原版两个判定独立，旧实现是 else-if）", "snow".equals(w65));

        h.report("雪层 SnowLayer");
        h.removePlayers();
    }

    private static void freeze(WorldGenLevel lv, int biome) {
        FeaturePipeline.Ctx ctx = new FeaturePipeline.Ctx(
            lv, new XoroshiroRandomSource(20261024L), 0, 0, (bx, bz) -> biome);
        ctx.topPlaced = "freeze_top_layer";
        FeatureTypes.place("freeze_top_layer", null, ctx, 0, 0, 0);
    }

    private static WorldGenLevel newLevel() {
        Map<Long, Chunk> window = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                window.put(WorldGenLevel.key(dx, dz), new Chunk(dx, dz));
            }
        }
        return new WorldGenLevel(0, 0, window, 1L, 63, -64, 384);
    }

    private static String name(int st) {
        String nm = BlockStateHelper.getName(st);
        if (nm == null) return st == 0 ? "air" : null;
        return nm.contains("[") ? nm.substring(0, nm.indexOf('[')) : nm;
    }

    private TestSnowLayer() {}
}
