package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import com.CharunCore.server.worldgen.noisechunk.NoiseChunk;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;

/**
 * #46 续 9：<b>物质规则链（MaterialRuleList）不得挂 density 守卫</b>回归。
 *
 * <h2>根因</h2>
 * 原版 {@code fec}(MaterialRuleList) 只做「第一个非 null 者胜出」，最后返回 null：
 * <pre>
 *   rule1 = ctx -&gt; aquifer.computeSubstance(ctx, density.compute(ctx))
 *   rule2 = ctx -&gt; veinifier.calculate(ctx)      // 无任何 density 守卫
 * </pre>
 * 于是当 {@code density <= 0} 但含水层因 <b>压力分支</b>返回 null 时，原版会继续跑
 * 矿脉判定；矿脉判定可以返回 granite/tuff（矿脉外壳）或 null，null 再落到调用方
 * → <b>默认方块（石头/深板岩）</b>。⇒ 这些格位在原版是<b>石头</b>。
 *
 * <p>项目曾在规则 2 上挂 {@code if (density <= 0) return 0;}（空气）短路，
 * 把「含水层压力边界」整片变成空气。该守卫是当初为了挡「矿脉回填空气」加的 ——
 * 而当时含水层的随机工厂键名还是错的（见 {@code aquiferparity}），压力分支大面积误触发。
 * 键名修好后该守卫变成纯粹的偏差。
 *
 * <h2>实测（6×6 区块，carvers ON）</h2>
 * | 指标 | 挂守卫 | 不挂（=原版） |
 * |---|---:|---:|
 * | 总洞穴 IoU | 82.49% | **84.30%** |
 * | 可验证层（普通 air）IoU | 92.4% | **94.7%** |
 * | 「非 cave_air 空气」IoU | 92.85% | **95.15%** |
 * | 过度雕刻（我方 air & 真值 石头/深板岩） | 5137 | **2629** |
 *
 * <h2>断言策略</h2>
 * A 段机制级（规则是否挂守卫）；B 段整合闸门（与真值比的过度雕刻格数），
 * 并在同一用例内做 <b>A/B 对照</b>（临时打开守卫 → 必须显著变差）。
 */
public final class TestMaterialRuleParity {

    private static final long SEED = 1234567L;
    private static final String PROP = "charun.veinGuard";

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#46 物质规则链不得挂 density 守卫");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 320, 0);

        File region = resolveTruthRegion();
        if (region == null) {
            h.expect("真值区域目录可解析", false);
            h.report("#46 物质规则链");
            return;
        }

        // ── A. 机制级：默认不得挂守卫 ──
        String old = System.getProperty(PROP);
        System.clearProperty(PROP);
        DensityRouterChunkGenerator g1 = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        g1.generate(0, 0);
        h.expect("★ 默认（原版语义）矿脉规则**不挂** density 守卫",
            !NoiseChunk.LAST_VEIN_RULE_GUARDED);

        // ── B. 整合闸门：过度雕刻格数 ──
        long noGuard = countOverCarve(region, g1);

        System.setProperty(PROP, "true");
        DensityRouterChunkGenerator g2 = new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        g2.generate(0, 0);
        h.expect("★ 打开 -Dcharun.veinGuard=true 后确实挂上守卫（A/B 开关有效）",
            NoiseChunk.LAST_VEIN_RULE_GUARDED);
        long withGuard = countOverCarve(region, g2);

        if (old == null) System.clearProperty(PROP); else System.setProperty(PROP, old);

        h.note("过度雕刻（我方=普通 air & 真值=石头/深板岩）6×6 区块："
            + "不挂守卫=" + noGuard + "  挂守卫=" + withGuard);
        h.expect("★ 不挂守卫时过度雕刻 < 3000（实测 " + noGuard + "）", noGuard < 3000);
        h.expect("★ A/B：挂守卫时过度雕刻显著更大（实测 " + withGuard + " > " + (noGuard + 1000) + "）",
            withGuard > noGuard + 1000);

        h.report("#46 物质规则链");
    }

    /** 统计「我方=普通 air 且 真值=石头/深板岩」的格数（6×6 区块，Y[-64,60)）。 */
    private static long countOverCarve(File region, DensityRouterChunkGenerator gen) {
        long n = 0;
        int minY = DimensionType.OVERWORLD.minY;
        for (int cx = 0; cx < 6; cx++) {
            for (int cz = 0; cz < 6; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Map<Integer, int[]> truth = decode(tn);
                Chunk ours = gen.generate(cx, cz);
                for (int y = minY; y < 60; y++) {
                    int[] sec = truth.get(y >> 4);
                    if (sec == null) continue;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int t = sec[((y & 15) << 8) | (lz << 4) | lx];
                            if (!isNamed(t, "stone") && !isNamed(t, "deepslate")) continue;
                            if (isNamed(ours.getBlock(lx, y, lz), "air")) n++;
                        }
                    }
                }
            }
        }
        return n;
    }

    private static boolean isNamed(int stateId, String name) {
        String n = BlockStateHelper.getName(stateId);
        return n != null && (n.equals(name) || n.startsWith(name + "["));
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

    private TestMaterialRuleParity() {}
}
