package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.worldgen.structure2.BiomeTagResolver;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;
import com.CharunCore.server.worldgen.structure2.StructureSet;

/**
 * #90：**trail ruins 的元数据三层校验**。
 *
 * <p>★★★ 本轮最重要的结论是**度量边界**，不是"结构未落位"：
 * 无头测试环境里 `DensityRouterChunkGenerator.registerStructuresForChunk`
 * **一次都没被调用**（`[诊断] MARK_ENTRY` 计数 0）⇒ `placeFeatures` 整段不走
 * ⇒ **任何 jigsaw 结构在测试里都不会落位**。
 * 因此"锚点窗口数不到 `suspicious_gravel`/`terracotta`"**不能**推出"trail ruins 有 bug"
 * —— 村庄在同样度量下也是 0。方块层判据必须换到真实服务器或 `StructureAudit`。
 *
 * <p>本用例只校验**能在无头环境可靠验证的元数据**：
 * <ol>
 *   <li>锚点：`locateStructure` 能定位；</li>
 *   <li>结构集：`StructureSet.loadAll()` 含 `trail_ruins`；</li>
 *   <li>结构定义：`StructureRegistry` 的 `type/pool/size/start_height/step` 解析正确；</li>
 *   <li>群系门：锚点群系在 `#has_structure/trail_ruins` 允许集合内。</li>
 * </ol>
 */
public final class TestTrailRuins {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#90 trail ruins 元数据");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        NetworkHandler p = h.player();
        long seed = WorldManager.getSeed();

        // ── A 锚点可定位 ──
        int[] anchor = p.locateStructure("trail_ruins", 0, 0, seed);
        h.expect("★A 能在 200 环内找到 trail_ruins 锚点（实测 " +
                (anchor == null ? "无" : "区块 " + anchor[0] + "," + anchor[1]) + "）", anchor != null);
        if (anchor == null) {
            h.report("#90 trail ruins");
            return;
        }

        // ── B 结构集加载（20 个 set 里必须有 trail_ruins）──
        var sets = StructureSet.loadAll();
        h.expect("★B 结构集 " + sets.size() + " 个，含 trail_ruins = "
                + sets.containsKey("trail_ruins"), sets.size() == 20 && sets.containsKey("trail_ruins"));

        // ── C 结构定义解析（type/pool/size/start_height/step）──
        var cs = StructureRegistry.get("trail_ruins");
        boolean csOk = cs != null && "jigsaw".equals(cs.type)
                && "trail_ruins/tower".equals(cs.startPool)
                && cs.size == 7
                && cs.startHeightMin == -15
                && "underground_structures".equals(cs.step);
        h.expect("★C 结构定义：" + (cs == null ? "null"
                        : ("type=" + cs.type + " pool=" + cs.startPool + " size=" + cs.size
                           + " hMin=" + cs.startHeightMin + " step=" + cs.step))
                + "（应 jigsaw / trail_ruins/tower / 7 / -15 / underground_structures）", csOk);

        // ── D 群系门：锚点群系在允许集合内 ──
        var gen = WorldManager.getGenerator(DimensionType.OVERWORLD);
        int abiome = gen == null ? -1 : gen.getColumnBiome(anchor[0] * 16 + 8, anchor[1] * 16 + 8);
        java.util.Set<Integer> allowed = BiomeTagResolver.getBiomesForStructure("trail_ruins");
        h.expect("★D 锚点群系 " + abiome + " 在 #has_structure/trail_ruins（" + allowed.size()
                        + " 个）内 = " + allowed.contains(abiome),
                allowed.size() == 6 && allowed.contains(abiome));

        // ── E 事实记录（非断言）：方块层判据在无头环境不可用 ──
        System.out.println("[诊断] 无头环境 registerStructuresForChunk 未被调用 ⇒ "
                + "任何 jigsaw 结构都不落位；方块层判据（suspicious_gravel/terracotta）"
                + "必须换真实服务器或 StructureAudit 验证");

        h.report("#90 trail ruins");
    }

    private TestTrailRuins() { }
}
