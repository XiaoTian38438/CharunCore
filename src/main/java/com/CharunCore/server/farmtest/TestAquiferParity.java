package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.gen.PositionalRandomFactory;
import com.CharunCore.server.world.gen.RandomSource;
import com.CharunCore.server.world.gen.RandomSupport;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import com.CharunCore.server.worldgen.density.DensityFunction;
import com.CharunCore.server.worldgen.noisechunk.NoiseChunk;
import com.CharunCore.server.worldgen.surfacerule.SurfaceSystem;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;

/**
 * #46 续 8：<b>含水层（Aquifer）位置随机工厂的命名空间键</b>回归。
 *
 * <h2>根因</h2>
 * 原版 {@code RandomState}（{@code eve}）构造：
 * <pre>
 *   this.a = $$0.d().a(seed).e();          // 世界种子派生的 PositionalRandomFactory
 *   this.f = this.a.a(amo.b("aquifer")).e();   // aquiferRandom
 *   this.g = this.a.a(amo.b("ore")).e();       // oreRandom
 * </pre>
 * 而 {@code evd.a(ResourceLocation)} 是 <b>default</b> 方法：
 * <pre>
 *   default public bgr a(amo $$0) { return this.a($$0.toString()); }
 * </pre>
 * ⇒ 传给 {@code fromHashOf(String)} 的是 {@code ResourceLocation.toString()}，
 * 即 <b>带命名空间的 {@code "minecraft:aquifer"}</b>。
 * {@code evf.a(String)} 用 <b>MD5(该字符串)</b> 取 128-bit 种子，
 * 所以裸 {@code "aquifer"} 会得到**完全不同的哈希** → 含水层单元中心
 * （{@code at(gx,gy,gz).nextInt(10/9/10)}）整体错位 → 局部 {@code fluidLevel} 错
 * → 真值是水的地方我方产 {@code air}（实测 6×6 区块 2863 处）。
 *
 * <p>同类错误还有两处：{@code "ore"}（矿脉）与 {@code "clay_bands"}（陶瓦条纹）。
 *
 * <h2>断言策略</h2>
 * A 段为<b>机制级</b>（键名 + 键名确实影响随机流）；
 * B 段为<b>与真值的整合闸门</b>（水的位置级失配数）。
 */
public final class TestAquiferParity {

    private static final long SEED = 1234567L;
    private static final String TRUTH = "tmp-truth/world";

    public static void run() {
        BlockStateHelper.init();
        // ★★★【#124】必须**自己**设种子：`NoiseHolder.sharedFactory()` 是全局单例，
        //   依赖"前面没有别的用例设过种子"就是顺序依赖（实测单独跑 PASS、全量跑 FAIL）。
        DensityFunction.NoiseHolder.setWorldSeed(SEED, 0L);
        FarmHarness.section("#46 含水层/矿脉/陶瓦条纹的随机工厂键名");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 300, 0);

        // ── A. 机制级：键名必须带命名空间 ──
        h.expect("NoiseChunk.AQUIFER_RANDOM_KEY == \"minecraft:aquifer\"",
            "minecraft:aquifer".equals(NoiseChunk.AQUIFER_RANDOM_KEY));
        h.expect("NoiseChunk.ORE_RANDOM_KEY == \"minecraft:ore\"",
            "minecraft:ore".equals(NoiseChunk.ORE_RANDOM_KEY));
        h.expect("SurfaceSystem.CLAY_BANDS_RANDOM_KEY == \"minecraft:clay_bands\"",
            "minecraft:clay_bands".equals(SurfaceSystem.CLAY_BANDS_RANDOM_KEY));

        // 键名确实影响随机流（证明"少命名空间"不是等价改写）
        RandomSupport.Seed128bit bareAq = RandomSupport.seedFromHashOf("aquifer");
        RandomSupport.Seed128bit nsAq = RandomSupport.seedFromHashOf("minecraft:aquifer");
        h.expect("★ seedFromHashOf(\"aquifer\") != seedFromHashOf(\"minecraft:aquifer\")",
            bareAq.seedLo() != nsAq.seedLo() || bareAq.seedHi() != nsAq.seedHi());

        RandomSupport.Seed128bit bareOre = RandomSupport.seedFromHashOf("ore");
        RandomSupport.Seed128bit nsOre = RandomSupport.seedFromHashOf("minecraft:ore");
        h.expect("★ seedFromHashOf(\"ore\") != seedFromHashOf(\"minecraft:ore\")",
            bareOre.seedLo() != nsOre.seedLo() || bareOre.seedHi() != nsOre.seedHi());

        RandomSupport.Seed128bit bareClay = RandomSupport.seedFromHashOf("clay_bands");
        RandomSupport.Seed128bit nsClay = RandomSupport.seedFromHashOf("minecraft:clay_bands");
        h.expect("★ seedFromHashOf(\"clay_bands\") != seedFromHashOf(\"minecraft:clay_bands\")",
            bareClay.seedLo() != nsClay.seedLo() || bareClay.seedHi() != nsClay.seedHi());

        // 单元中心随机流确实不同（at(0,0,0) 的第一个 nextInt(10)）
        PositionalRandomFactory bareF =
            DensityFunction.NoiseHolder.sharedFactory().fromHashOf("aquifer").forkPositional();
        PositionalRandomFactory nsF =
            DensityFunction.NoiseHolder.sharedFactory().fromHashOf("minecraft:aquifer").forkPositional();
        int bareFirst = bareF.at(0, 0, 0).nextInt(10);
        int nsFirst = nsF.at(0, 0, 0).nextInt(10);
        h.expect("★ 含水层单元中心随机流不同（裸键 ≠ 命名空间键）", bareFirst != nsFirst);
        h.note("含水层单元(0,0,0) 首值：裸键=" + bareFirst + " 命名空间键=" + nsFirst);

        // ★★ 金标准：用 jar 内**真实**类（evr/evr$a + evf）复算的同一条链
        //    （tmp-truth/harness/VanillaAquiferKey，seed=1234567）：
        //      r0 = new evr(seed); F0 = r0.e();  F1 = F0.a(key).e();
        //      v  = F1.a(0,0,0).a(10)
        //    → "aquifer"=8 / "minecraft:aquifer"=4
        //      "ore"=0 / "minecraft:ore"=5
        //      "clay_bands"=7 / "minecraft:clay_bands"=3
        //      含水层网格单元 (3,4,5)：裸键 dx=2,dy=8,dz=8；命名空间键 dx=6,dy=4,dz=2
        h.expect("★★ 命名空间键 at(0,0,0).nextInt(10) == jar 复算值 4（逐位一致）", nsFirst == 4);
        h.expect("★ 裸键 at(0,0,0).nextInt(10) == 8（即修复前的错误流）", bareFirst == 8);

        PositionalRandomFactory nsF2 = DensityFunction.NoiseHolder.sharedFactory()
            .fromHashOf("minecraft:aquifer").forkPositional();
        RandomSource cell = nsF2.at(3, 4, 5);
        int cdx = cell.nextInt(10), cdy = cell.nextInt(9), cdz = cell.nextInt(10);
        h.expect("★★ 命名空间键网格单元(3,4,5) 偏移 == jar 复算 (dx=6,dy=4,dz=2)",
            cdx == 6 && cdy == 4 && cdz == 2);

        h.expect("★★ 矿脉键 at(0,0,0).nextInt(10) == jar 复算值 5",
            DensityFunction.NoiseHolder.sharedFactory().fromHashOf(NoiseChunk.ORE_RANDOM_KEY)
                .forkPositional().at(0, 0, 0).nextInt(10) == 5);
        h.expect("★★ 陶瓦条纹键 at(0,0,0).nextInt(10) == jar 复算值 3",
            DensityFunction.NoiseHolder.sharedFactory().fromHashOf(SurfaceSystem.CLAY_BANDS_RANDOM_KEY)
                .forkPositional().at(0, 0, 0).nextInt(10) == 3);

        // ── B. 整合闸门：与真值比「水」的位置级失配 ──
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(SEED, DimensionType.OVERWORLD);
        File region = resolveTruthRegion();
        if (region == null) { h.expect("真值区域目录可解析", false); h.report("#46 含水层随机工厂键名"); return; }

        long truthWater = 0, oursWater = 0, bothWater = 0;
        long truthWaterOursAir = 0;
        int loaded = 0, truthNonAir = 0;
        String firstNameSample = null;
        int minY = DimensionType.OVERWORLD.minY;
        for (int cx = 0; cx < 6; cx++) {
            for (int cz = 0; cz < 6; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                loaded++;
                Map<Integer, int[]> truth = decode(tn);
                Chunk ours = gen.generate(cx, cz);
                for (int y = minY; y < 60; y++) {
                    int[] sec = truth.get(y >> 4);
                    if (sec == null) continue;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int ti = ((y & 15) << 8) | (lz << 4) | lx;
                            int t = sec[ti];
                            int o = ours.getBlock(lx, y, lz);
                            if (t != 0) {
                                truthNonAir++;
                                if (firstNameSample == null) firstNameSample = BlockStateHelper.getName(t);
                            }
                            // ★ 必须按**方块名**判定，不能按 stateId：真值里水的 state
                            //   是 water[level=N]，与 getDefault("water") 的 stateId 不同。
                            boolean tw = isNamed(t, "water");
                            boolean ow = isNamed(o, "water");
                            if (tw) truthWater++;
                            if (ow) oursWater++;
                            if (tw && ow) bothWater++;
                            if (tw && (isNamed(o, "air") || isNamed(o, "cave_air"))) {
                                truthWaterOursAir++;
                            }
                        }
                    }
                }
            }
        }
        h.note("诊断：载入区块=" + loaded + " 真值非空气=" + truthNonAir
            + " 首个方块名=" + firstNameSample);
        h.note("6×6 区块 Y[" + minY + ",60)：真值水=" + truthWater + " 我方水=" + oursWater
            + " 交集=" + bothWater + "  真值水我方空气=" + truthWaterOursAir);
        if (truthWater > 0) {
            h.note(String.format("水体积比 = %.1f%%", 100.0 * oursWater / truthWater));
        }
        long onlyT = truthWater - bothWater;
        long onlyO = oursWater - bothWater;
        double waterIou = bothWater / (double) Math.max(1, bothWater + onlyT + onlyO);
        h.note(String.format("水 IoU = %.1f%%  (both=%d onlyT=%d onlyO=%d)",
            100.0 * waterIou, bothWater, onlyT, onlyO));
        h.expect("★ 水 IoU >= 85%", waterIou >= 0.85);
        h.expect("★ 「真值是水、我方是空气」失配 < 500", truthWaterOursAir < 500);

        h.report("#46 含水层随机工厂键名");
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

    /** 按方块名判定（真值里的 state 不是 default state，不能用 stateId 比较）。 */
    private static boolean isNamed(int stateId, String name) {
        String n = BlockStateHelper.getName(stateId);
        return n != null && (n.equals(name) || n.startsWith(name + "["));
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

    private TestAquiferParity() {}
}
