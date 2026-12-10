package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * #46 续 10：<b>step 6（UNDERGROUND_ORES）必须走 JSON 特征管线</b>回归。
 *
 * <h2>根因</h2>
 * 矿脉 / 石变体 / 散矿在原版里全部是 {@code configured_feature/ore_*.json}
 * （{@code type: minecraft:ore} / {@code minecraft:scattered_ore}），由**特征管线**
 * 在 {@code GenerationStep.Decoration.UNDERGROUND_ORES}(6) 放置。
 * {@code BiomeFeatureLists} 已完整登记这些 placed_feature
 * （{@code ore_andesite_upper/lower}、{@code ore_copper(_large)}、{@code ore_diamond_*} …），
 * {@code FeatureTypes} 也实现了 {@code ore}/{@code scattered_ore}。
 *
 * <p>但主路径用的是**手写** {@code OreGenerator}（随机流与原版无关），
 * 于是两侧体量相近、位置几乎完全不相关。逐方块 IoU：
 *
 * <table border="1">
 *   <tr><th>方块</th><th>手写生成器</th><th>JSON 管线</th></tr>
 *   <tr><td>andesite</td><td>2.4%</td><td><b>79.8%</b></td></tr>
 *   <tr><td>granite</td><td>2.3%</td><td><b>72.9%</b></td></tr>
 *   <tr><td>diorite</td><td>2.6%</td><td><b>70.8%</b></td></tr>
 *   <tr><td>tuff</td><td>3.2%</td><td><b>77.5%</b></td></tr>
 *   <tr><td>copper_ore</td><td>0.5%</td><td><b>63.6%</b></td></tr>
 *   <tr><td>iron_ore</td><td>0.2%</td><td><b>87.3%</b></td></tr>
 *   <tr><td>deepslate_diamond_ore</td><td>0.0%</td><td><b>91.0%</b></td></tr>
 *   <tr><td>stone</td><td>60.5%</td><td><b>91.3%</b></td></tr>
 *   <tr><td>deepslate</td><td>77.7%</td><td><b>93.8%</b></td></tr>
 * </table>
 *
 * <p>★ 空气 IoU（{@code ProbeCaves}）**看不见**这个问题 ——
 * andesite/granite 都是「固体」，空气口径下与 stone 等价。
 * 必须单独看「<b>材质一致率</b>」：真值为固体的格位上，方块名是否相同。
 * 实测：手写 **69.42%** → JSON **93.12%**。
 *
 * <p>★ A/B 只能**跨进程**做：{@code JSON_ORE}/{@code LEGACY_ORE} 是
 * {@code static final}（类加载时求值），同一 JVM 内 {@code System.setProperty} 无效。
 */
public final class TestOreParity {

    private static final long SEED = 1234567L;
    private static final int CHUNKS = 6;

    private static final String[] NAMES = {
        "andesite", "granite", "diorite", "tuff",
        "copper_ore", "iron_ore", "coal_ore",
        "deepslate_iron_ore", "deepslate_diamond_ore", "deepslate_lapis_ore",
        "deepslate_redstone_ore", "deepslate_gold_ore",
        "stone", "deepslate"
    };

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#46 step 6 矿石必须走 JSON 特征管线");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 340, 0);

        File region = resolveTruthRegion();
        if (region == null) {
            h.expect("真值区域目录可解析", false);
            h.report("#46 矿石特征管线");
            return;
        }

        // ── 机制级：默认走 JSON 特征管线 ──
        DensityRouterChunkGenerator g1 =
            new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        g1.generate(0, 0);
        h.expect("★ 默认主世界矿石走 **JSON 特征管线**（实测 "
            + DensityRouterChunkGenerator.LAST_ORE_PATH + "）",
            "json".equals(DensityRouterChunkGenerator.LAST_ORE_PATH));

        Result json = measure(region, g1);

        h.note("A/B（跨进程）：手写生成器材质一致率 69.42%"
            + "（`-Dcharun.legacyOre=true -Dcharun.jsonOre=false`）");
        h.note(String.format("材质一致率（JSON 管线）= %.2f%%", 100.0 * json.solidAgree));
        h.note(String.format("andesite=%.1f%%  granite=%.1f%%  diorite=%.1f%%  tuff=%.1f%%",
            100.0 * json.iou("andesite"), 100.0 * json.iou("granite"),
            100.0 * json.iou("diorite"), 100.0 * json.iou("tuff")));
        h.note(String.format("copper_ore=%.1f%%  iron_ore=%.1f%%  coal_ore=%.1f%%",
            100.0 * json.iou("copper_ore"), 100.0 * json.iou("iron_ore"),
            100.0 * json.iou("coal_ore")));
        h.note(String.format("deepslate_iron=%.1f%%  deepslate_diamond=%.1f%%  deepslate_lapis=%.1f%%"
                + "  deepslate_redstone=%.1f%%  deepslate_gold=%.1f%%",
            100.0 * json.iou("deepslate_iron_ore"), 100.0 * json.iou("deepslate_diamond_ore"),
            100.0 * json.iou("deepslate_lapis_ore"), 100.0 * json.iou("deepslate_redstone_ore"),
            100.0 * json.iou("deepslate_gold_ore")));
        h.note(String.format("stone=%.1f%%  deepslate=%.1f%%",
            100.0 * json.iou("stone"), 100.0 * json.iou("deepslate")));

        // ── 整合闸门 ──
        h.expect("★ 材质一致率 ≥ 90%（实测 " + String.format("%.2f%%", 100.0 * json.solidAgree) + "）",
            json.solidAgree >= 0.90);
        h.expect("★ andesite IoU ≥ 70%（实测 "
            + String.format("%.1f%%", 100.0 * json.iou("andesite")) + "）",
            json.iou("andesite") >= 0.70);
        h.expect("★ copper_ore IoU ≥ 55%（实测 "
            + String.format("%.1f%%", 100.0 * json.iou("copper_ore")) + "）",
            json.iou("copper_ore") >= 0.55);
        h.expect("★ deepslate_diamond_ore IoU ≥ 85%（实测 "
            + String.format("%.1f%%", 100.0 * json.iou("deepslate_diamond_ore")) + "）",
            json.iou("deepslate_diamond_ore") >= 0.85);
        h.expect("★ stone IoU ≥ 85%（实测 "
            + String.format("%.1f%%", 100.0 * json.iou("stone")) + "）",
            json.iou("stone") >= 0.85);
        h.expect("★ deepslate IoU ≥ 90%（实测 "
            + String.format("%.1f%%", 100.0 * json.iou("deepslate")) + "）",
            json.iou("deepslate") >= 0.90);

        h.report("#46 矿石特征管线");
    }

    private static final class Result {
        final Map<String, long[]> per = new LinkedHashMap<>();   // both, onlyT, onlyO
        long solidSame = 0, solidDiff = 0;
        double solidAgree;

        double iou(String n) {
            long[] s = per.get(n);
            if (s == null) return 0;
            long uni = s[0] + s[1] + s[2];
            return uni == 0 ? 1.0 : (double) s[0] / uni;
        }
    }

    private static Result measure(File region, DensityRouterChunkGenerator gen) {
        Result r = new Result();
        for (String n : NAMES) r.per.put(n, new long[3]);
        int minY = DimensionType.OVERWORLD.minY;
        for (int cx = 0; cx < CHUNKS; cx++) {
            for (int cz = 0; cz < CHUNKS; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth = decode(tn);
                Chunk ours = gen.generate(cx, cz);
                for (int y = minY; y < 80; y++) {
                    int[] sec = truth.get(y >> 4);
                    if (sec == null) continue;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int t = sec[((y & 15) << 8) | (lz << 4) | lx];
                            int o = ours.getBlock(lx, y, lz);
                            String tnm = BlockStateHelper.getName(t);
                            String onm = BlockStateHelper.getName(o);
                            for (String n : NAMES) {
                                boolean a = matches(tnm, n), b = matches(onm, n);
                                if (a && b) r.per.get(n)[0]++;
                                else if (a) r.per.get(n)[1]++;
                                else if (b) r.per.get(n)[2]++;
                            }
                            if (tnm != null && isSolidName(tnm)) {
                                if (tnm.equals(onm)) r.solidSame++;
                                else r.solidDiff++;
                            }
                        }
                    }
                }
            }
        }
        long tot = r.solidSame + r.solidDiff;
        r.solidAgree = tot == 0 ? 1.0 : (double) r.solidSame / tot;
        return r;
    }

    private static boolean isSolidName(String n) {
        String base = n.contains("[") ? n.substring(0, n.indexOf('[')) : n;
        return !(base.equals("air") || base.equals("cave_air") || base.equals("water")
            || base.equals("lava") || base.equals("void_air"));
    }

    private static boolean matches(String name, String target) {
        return name != null && (name.equals(target) || name.startsWith(target + "["));
    }

    private static File resolveTruthRegion() {
        String[] cands = {"tmp-truth/world/region", "../tmp-truth/world/region",
                          "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"};
        for (String c : cands) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod(
                "decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private TestOreParity() {}
}
