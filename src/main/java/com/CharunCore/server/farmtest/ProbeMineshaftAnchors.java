package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.structure2.RandomSpreadStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureSet;

/**
 * #46 矿井锚点：复算 project 的 mineshafts structure_set 的 isStructureChunk，
 * 与 jar 内真实 fgl.b（LEGACY_TYPE_3）的结果对照。
 *
 * 真值（seed=1234567, freq=0.004, salt=0, spacing=1, sep=0），chunk ∈ [-32..31]²：
 * 17 个通过：(-23,-23)(-7,-17)(-6,-22)(-6,-9)(-4,1)(-3,5)(-3,28)(3,-28)(3,-5)(4,-32)(4,-1)
 *           (6,9)(6,22)(7,17)(18,-18)(23,23)(24,-20)
 */
public final class ProbeMineshaftAnchors {

    public static void main(String[] args) {
        BlockStateHelper.init();
        long seed = 1234567L;
        int r = args.length > 0 ? Integer.parseInt(args[0]) : 32;

        StructureSet ms = StructureSet.get("mineshafts");
        if (ms == null) { System.out.println("找不到 mineshafts structure_set"); System.exit(1); }
        RandomSpreadStructurePlacement p = ms.getPlacement();
        if (p == null) { System.out.println("mineshafts 无 random_spread placement"); System.exit(1); }

        int pass = 0, total = 0;
        StringBuilder sb = new StringBuilder();
        for (int x = -r; x < r; x++) {
            for (int z = -r; z < r; z++) {
                total++;
                if (p.isStructureChunk(seed, x, z)) {
                    pass++;
                    sb.append('(').append(x).append(',').append(z).append(')');
                }
            }
        }
        System.out.println("=== project mineshafts isStructureChunk ===");
        System.out.println("total=" + total + " pass=" + pass);
        System.out.println(sb);
        System.out.flush();
        System.exit(0);
    }

    private ProbeMineshaftAnchors() {}
}
