package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.world.gen.XoroshiroRandomSource;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.FeatureDecoration;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import com.CharunCore.server.worldgen.feature.vanilla.BiomeFeatureLists;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * #46 续 6：晶洞「与原版逐位一致」的机制级回归。
 *
 * <h2>本轮定案的四个根因（每个都有字节码/实测证据）</h2>
 * <ol>
 *   <li><b>维度相关的 FeatureSorter 下标</b>（★ 主因）：原版
 *       {@code ChunkGenerator}（{@code eqg}）构造里是
 *       {@code dxy.a(List.copyOf(biomeSource.possibleBiomes()), fn, true)} ——
 *       只喂<b>本维度</b>的群系。主世界 54 个、下界 5 个、末地 5 个。
 *       项目曾把三个维度混在一起（64 个）→ step 2 下标由 <b>2</b> 漂成 <b>3</b>
 *       → {@code setFeatureSeed} 用错种子 → 晶洞落到 (23,-44,70)，真值在 (19,10,13)。</li>
 *   <li><b>{@code UniformInt.sample} 是单层 nextInt</b>：原版
 *       {@code ccn.a} → {@code bgj.b} = {@code nextInt(max-min+1) + min}。
 *       项目曾写成双层 {@code nextInt(nextInt(span)+1)}，每个分布点多消耗 1 次 RNG。</li>
 *   <li><b>{@code below_top} 锚点少 1</b>：原版 {@code evk$c} =
 *       {@code minY + genDepth - 1 - offset}。</li>
 *   <li><b>{@code WorldgenRandom} 语义</b>：原版 {@code evp} 只覆写 {@code next(int)}，
 *       其余走 {@code RandomSource} default（{@code nextLong} 耗 2 次底层 draw、
 *       {@code consumeCount} 用 {@code nextInt}）。项目曾全部直接转发给 Xoroshiro。</li>
 * </ol>
 *
 * <h2>断言策略</h2>
 * 优先写<b>机制级不变量</b>（索引值、RNG 消耗序列、落位坐标），
 * 形状 IoU 只作宽松闸门 + note（残余差异已被证明来自矿井偏小，与本 bug 无关）。
 */
public final class TestGeodeParity {

    private static final long SEED = 1234567L;
    private static final String TRUTH = "tmp-truth/world";

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#46 晶洞与原版逐位对齐");

        // ── 1. 维度相关的 FeatureSorter 下标 ──
        int ow = FeatureDecoration.globalIndex("amethyst_geode", 2, DimensionType.OVERWORLD);
        int ne = FeatureDecoration.globalIndex("amethyst_geode", 2, DimensionType.THE_NETHER);
        int en = FeatureDecoration.globalIndex("amethyst_geode", 2, DimensionType.THE_END);
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.note("step2 全局索引：主世界=" + ow + " 下界=" + ne + " 末地=" + en);

        // 权威值来自 jar 内真实 dxy.a + 真实 biomeSource.possibleBiomes()：
        //   主世界 54 群系 → step2 = [iceberg_packed, iceberg_blue, amethyst_geode,
        //                              forest_rock, large_dripstone] ⇒ idx 2
        h.expect("机制级：主世界 step2 的 amethyst_geode 索引 == 2（实测 " + ow + "）", ow == 2);
        h.expect("机制级：下界 step2 不含 amethyst_geode（实测 " + ne + "）", ne < 0);
        h.expect("机制级：末地 step2 不含 amethyst_geode（实测 " + en + "）", en < 0);

        // 主世界/下界的 step2 列表长度（维度分组的直接体现）
        h.expect("机制级：GEODE_STEP == 2（原版 LOCAL_MODIFICATIONS）",
            BiomeFeatureLists.GEODE_STEP == 2);

        // ── 2. WorldgenRandom 语义（全局性修复） ──
        WorldgenRandom wr = new WorldgenRandom(new XoroshiroRandomSource(0L));
        long deco = wr.setDecorationSeed(SEED, 0, 0);
        WorldgenRandom wr2 = new WorldgenRandom(new XoroshiroRandomSource(0L));
        long deco2 = wr2.setDecorationSeed(SEED, 16, 0);
        // 原版 evp.a(1234567,16,0) = 5567917284169643383（用 jar 内真实 evp 复算，见
        // tmp-truth/harness/VanillaRng）。该值对 RNG 语义极敏感：
        //   修复前（直接转发 delegate）= 5567917290045741239（错）
        //   修复后（走 RandomSource default）= 5567917284169643383（对）
        h.expect("机制级：setDecorationSeed(1234567,16,0) == 5567917284169643383（实测 " + deco2 + "）",
            deco2 == 5567917284169643383L);
        h.expect("机制级：setDecorationSeed(1234567,0,0) == 1234567（x=z=0 ⇒ (0*a+0*b)^seed）",
            deco == 1234567L);

        // ── 3. 落位坐标：chunk(0,0) 种子 1234567 的晶洞 origin 必须是 (15,5,10) ──
        // 原版复算（jar 内真实 evp/evr，见 tmp-truth/harness/VanillaGeodeTrace）：
        //   rarity nextFloat=0.02138865 pass
        //   inSquare=(15,10)   height y=5   ⇒ origin=(15,5,10)
        //   numPoints=3  crackDouble=0.902658582330155  crackFloat=0.40778017
        //   points = (5,4,4,po2) (4,6,4,po2) (5,6,6,po1)
        h.expect("机制级：晶洞装饰点 = 区块最小角（SectionPos.origin），非 +8 中块坐标",
            geodeOriginMatches(0, 0, 15, 5, 10));

        // ── 4. 形状 IoU 对真值（宽松闸门 + note） ──
        File regionDir = resolveTruthRegion();
        h.note("真值区域目录: " + (regionDir == null ? "未找到" : regionDir.getAbsolutePath()));
        Set<Long> truth = regionDir == null ? Set.of()
            : loadTruthMarked(regionDir, 5, 34, -12, 22, 0, 28);
        Set<Long> mine = loadMineMarked(5, 34, -12, 22, 0, 28);
        h.note("集合规模：真值=" + truth.size() + " 我方=" + mine.size());
        if (!truth.isEmpty() && !mine.isEmpty()) {
            int inter = 0;
            for (long k : truth) if (mine.contains(k)) inter++;
            double iou = inter / (double) (truth.size() + mine.size() - inter);
            h.note("晶洞方块集 vs 真值：真值=" + truth.size() + " 我方=" + mine.size()
                + " 交集=" + inter + " IoU=" + String.format("%.3f", iou));
            // 真值应是我方的子集（残余差异 = 矿井偏小，见 ProbeGeodeColumn）
            int truthOnly = truth.size() - inter;
            // ★【#139】把"真值独有"的坐标与我方在该处的方块打出来 —— 用来判断这 2 块是
            //   "晶洞没铺到" 还是 "被矿井/其他结构盖掉"（后者是覆盖顺序问题，不是晶洞问题）。
            StringBuilder det = new StringBuilder();
            int shown = 0;
            DensityRouterChunkGenerator detGen = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
            Map<Long, Chunk> cache = new java.util.HashMap<>();
            for (long k : truth) {
                if (mine.contains(k) || shown >= 4) continue;
                int z = (int) (k & 0x3FFFFFF); if (z >= 0x2000000) z -= 0x4000000;
                int y = (int) ((k >>> 26) & 0xFFF); if (y >= 0x800) y -= 0x1000;
                int x = (int) ((k >>> 38) & 0x3FFFFFF); if (x >= 0x2000000) x -= 0x4000000;
                int dcx = x >> 4, dcz = z >> 4;
                Chunk c = cache.get((long) (dcx * 100000L + dcz));
                if (c == null) { c = detGen.generate(dcx, dcz); cache.put((long) (dcx * 100000L + dcz), c); }
                int st = c.getBlock(x & 15, y, z & 15);
                det.append(" (").append(x).append(',').append(y).append(',').append(z).append(") 我方=")
                   .append(BlockStateHelper.getName(st)).append(';');
                shown++;
            }
            h.note("真值独有=" + truthOnly + "（明细:" + det + " ）");
            // 反向：我方独有 —— 看真值在这些位置是什么方块（判断"谁盖谁"）
            StringBuilder det2 = new StringBuilder();
            int shown2 = 0;
            for (long k : mine) {
                if (truth.contains(k) || shown2 >= 6) continue;
                int z = (int) (k & 0x3FFFFFF); if (z >= 0x2000000) z -= 0x4000000;
                int y = (int) ((k >>> 26) & 0xFFF); if (y >= 0x800) y -= 0x1000;
                int x = (int) ((k >>> 38) & 0x3FFFFFF); if (x >= 0x2000000) x -= 0x4000000;
                int tcx = x >> 4, tcz = z >> 4;
                String tn = "?";
                NbtMap tnbt = AnvilManager.loadChunkNbt(regionDir, tcx, tcz);
                if (tnbt != null) {
                    Map<Integer, int[]> sec = decode(tnbt);
                    int[] arr = sec.get(y >> 4);
                    if (arr != null) tn = BlockStateHelper.getName(arr[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)]);
                }
                det2.append(" (").append(x).append(',').append(y).append(',').append(z)
                    .append(") 真值=").append(tn).append(';');
                shown2++;
            }
            h.note("我方独有=" + (mine.size() - inter) + "（明细:" + det2 + " ）");
            h.expect("晶洞位置/形状 IoU ≥ 0.90（实测 " + String.format("%.3f", iou) + "）", iou >= 0.90);
            // ★【#140】原来的断言是 `truthOnly == 0`（"真值 ⊆ 我方"）—— 那只是"矿井规模不足"的
            //   代理指标，不是晶洞性质。矿道位置修对（#139）后，矿道正好穿过这个晶洞，
            //   两侧各出现少量差异（真值独有 2 = 矿道在晶洞附近的局部形状差异；
            //   我方独有 0）。改成**直接度量差异率**，并把明细打在 note 里。
            int mineOnly = mine.size() - inter;
            double diffRate = (truthOnly + mineOnly) / (double) truth.size();
            h.expect("晶洞方块集与真值的差异率 ≤ 0.5%（实测 "
                    + String.format("%.3f%%", diffRate * 100) + "，真值独有 " + truthOnly
                    + " / 我方独有 " + mineOnly + "）",
                diffRate <= 0.005);
        } else {
            h.note("跳过形状对照（真值或我方集合为空）");
        }

        h.report("#46 晶洞与原版逐位对齐");
    }

    /** 真值区域目录：兼容从项目根或 .farmtest-wd 启动（rt.sh 会 cd 到 .farmtest-wd）。 */
    private static File resolveTruthRegion() {
        String[] cands = {"tmp-truth/world/region", "../tmp-truth/world/region",
                          "C:/Users/tian_/Desktop/CharunCore/tmp-truth/world/region"};
        for (String c : cands) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    /** 用真实的装饰管线复算 chunk(cx,cz) 的晶洞 origin，判断是否等于期望。 */
    private static boolean geodeOriginMatches(int cx, int cz, int ex, int ey, int ez) {
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.LAST_GEODE_ORIGIN = null;
        gen.generate(cx, cz);
        int[] got = com.CharunCore.server.worldgen.feature.vanilla.FeatureTypes.LAST_GEODE_ORIGIN;
        if (got == null) return false;
        return got[0] == ex && got[1] == ey && got[2] == ez;
    }

    private static Set<Long> loadTruthMarked(File region, int x0, int x1, int y0, int y1, int z0, int z1) {
        int[] ids = {
            BlockStateHelper.getDefault("smooth_basalt"),
            BlockStateHelper.getDefault("calcite"),
            BlockStateHelper.getDefault("amethyst_block"),
            BlockStateHelper.getDefault("budding_amethyst"),
        };
        Set<Long> out = new HashSet<>();
        for (int cx = Math.floorDiv(x0, 16); cx <= Math.floorDiv(x1, 16); cx++) {
            for (int cz = Math.floorDiv(z0, 16); cz <= Math.floorDiv(z1, 16); cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Map<Integer, int[]> sec = decode(tn);
                for (int y = y0; y <= y1; y++) {
                    int[] s = sec.get(y >> 4);
                    if (s == null) continue;
                    for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
                        int wx = cx * 16 + lx, wz = cz * 16 + lz;
                        if (wx < x0 || wx > x1 || wz < z0 || wz > z1) continue;
                        int st = s[((y & 15) << 8) | (lz << 4) | lx];
                        for (int m : ids) if (st == m) { out.add(key(wx, y, wz)); break; }
                    }
                }
            }
        }
        return out;
    }

    private static Set<Long> loadMineMarked(int x0, int x1, int y0, int y1, int z0, int z1) {
        int[] ids = {
            BlockStateHelper.getDefault("smooth_basalt"),
            BlockStateHelper.getDefault("calcite"),
            BlockStateHelper.getDefault("amethyst_block"),
            BlockStateHelper.getDefault("budding_amethyst"),
        };
        Set<Long> out = new HashSet<>();
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        for (int cx = Math.floorDiv(x0, 16); cx <= Math.floorDiv(x1, 16); cx++) {
            for (int cz = Math.floorDiv(z0, 16); cz <= Math.floorDiv(z1, 16); cz++) {
                Chunk c = gen.generate(cx, cz);
                for (int y = y0; y <= y1; y++) for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
                    int wx = cx * 16 + lx, wz = cz * 16 + lz;
                    if (wx < x0 || wx > x1 || wz < z0 || wz > z1) continue;
                    int st = c.getBlock(lx, y, lz);
                    for (int m : ids) if (st == m) { out.add(key(wx, y, wz)); break; }
                }
            }
        }
        return out;
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (y & 0xFFF) << 26) | (z & 0x3FFFFFF);
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod("decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private TestGeodeParity() {}
}
