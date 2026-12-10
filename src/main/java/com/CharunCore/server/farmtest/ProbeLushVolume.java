package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 3D 群系**体积**对拍：按 4×4×4 单元统计 `lush_caves` / `dripstone_caves` / `deep_dark`。
 *
 * <p>为什么需要它：`moss_block` 182% / `cave_vines` 575% 的直接原因是
 * `vegetation_patch` **片数偏多**（实测 12 片 moss patch，按真值反推约 6.5 片）。
 * 片数由「有多少候选位置的 3D 群系是 lush_caves」决定（漏斗：40500 次尝试 → 1450 过 EnvScan
 * → **7** 过 biome 过滤）。所以先量"我方 lush_caves 体积是否约为真值 2 倍"。
 *
 * <p>单元粒度与 `ProbeBiome3D` 一致：`sections[].biomes` 每 section **64 项**（4×4×4），
 * 索引 `(qy<<4)|(qz<<2)|qx`；解码一律委托 {@link ProbeBiome3D#truthBiome}（不写第二份解码器）。
 *
 * <p>用法：{@code ProbeLushVolume [chunks=18] [seed=1234567] [start=-18]}
 */
public final class ProbeLushVolume {

    private static final String[] WATCH = {"lush_caves", "dripstone_caves", "deep_dark"};

    public static void main(String[] args) {
        BlockStateHelper.init();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 18;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 1234567L;
        int start = args.length > 2 ? Integer.parseInt(args[2]) : -n;
        File region = ProbeBiome3D.resolveTruthRegion();
        if (region == null) { System.out.println("真值 region 缺失"); return; }

        Map<String, long[]> hist = new LinkedHashMap<>();
        for (String w : WATCH) hist.put(w, new long[2]);
        long cells = 0, chunks = 0, diffCells = 0;

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, DimensionType.OVERWORLD);
        for (int cx = start; cx < start + n; cx++) {
            for (int cz = start; cz < start + n; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                Chunk ours = gen.generate(cx, cz);
                chunks++;
                for (int secY = -4; secY < 20; secY++) {
                    for (int qy = 0; qy < 4; qy++) {
                        for (int qz = 0; qz < 4; qz++) {
                            for (int qx = 0; qx < 4; qx++) {
                                int lx = (qx << 2) + 2;
                                int lz = (qz << 2) + 2;
                                int y = (secY << 4) + (qy << 2) + 2;
                                String t = ProbeBiome3D.truthBiome(tn, lx, y, lz);
                                int oid = ours.getBiome(lx, y, lz);
                                String o = ProbeBiome3D.shortName(oid);
                                cells++;
                                if (t != null && !t.equals(o)) diffCells++;
                                long[] ht = hist.get(t);
                                if (ht != null) ht[0]++;
                                long[] ho = hist.get(o);
                                if (ho != null) ho[1]++;
                            }
                        }
                    }
                }
            }
        }

        System.out.println("=== 3D 群系体积对拍 (" + chunks + " 区块, seed=" + seed + ") ===");
        System.out.printf("可比单元=%d  单元不一致=%.3f%%%n", cells,
            cells == 0 ? 0.0 : 100.0 * diffCells / cells);
        System.out.printf("%-18s %10s %10s %9s%n", "群系", "真值单元", "我方单元", "我方/真值");
        for (Map.Entry<String, long[]> e : hist.entrySet()) {
            long t = e.getValue()[0], o = e.getValue()[1];
            System.out.printf("%-18s %10d %10d %9s%n", e.getKey(), t, o,
                t == 0 ? "n/a" : String.format("%.1f%%", 100.0 * o / t));
        }
        System.out.flush();
        System.exit(0);
    }

    private ProbeLushVolume() {}
}
