package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;

/**
 * 逐方块打印某 (x,z) 竖直列的「真值 vs 我方」，用于定位过度雕刻的形态
 * （整段水平带 = 密度偏移；零散竖直串 = 噪声/插值差异）。
 *
 * <p>用法：{@code ProbeColumnDiff <x> <z> [y0] [y1]}
 */
public final class ProbeColumnDiff {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int x = Integer.parseInt(args[0]);
        int z = Integer.parseInt(args[1]);
        int y0 = args.length > 2 ? Integer.parseInt(args[2]) : -64;
        int y1 = args.length > 3 ? Integer.parseInt(args[3]) : 60;

        File region = resolveTruthRegion();
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        int cx = x >> 4, cz = z >> 4;
        NbtMap tn = region == null ? null : AnvilManager.loadChunkNbt(region, cx, cz);
        if (tn == null) { System.out.println("真值区块缺失"); return; }
        Map<Integer, int[]> truth = decode(tn);
        Chunk ours = gen.generate(cx, cz);
        int lx = x & 15, lz = z & 15;

        System.out.println("=== 列 (" + x + "," + z + ") Y[" + y0 + "," + y1 + ") ===");
        int diffAirStone = 0;
        for (int y = y1 - 1; y >= y0; y--) {
            int[] sec = truth.get(y >> 4);
            int t = sec == null ? 0 : sec[((y & 15) << 8) | (lz << 4) | lx];
            int o = ours.getBlock(lx, y, lz);
            String tnm = BlockStateHelper.getName(t);
            String onm = BlockStateHelper.getName(o);
            boolean air = o == 0 || "air".equals(onm);
            boolean stone = tnm != null && (tnm.startsWith("stone") || tnm.startsWith("deepslate"));
            String mark = (air && stone) ? "   <== 过度雕刻" : "";
            if (air && stone) diffAirStone++;
            System.out.printf("y=%4d  真值=%-24s 我方=%-24s%s%n", y, tnm, onm, mark);
        }
        System.out.println("本列过度雕刻格数 = " + diffAirStone);
        System.out.flush();
        System.exit(0);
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

    private ProbeColumnDiff() {}
}
