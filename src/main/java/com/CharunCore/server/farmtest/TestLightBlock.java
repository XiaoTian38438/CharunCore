package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.light.LightEngine;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 方块域轴③b：**光照不透明度（lightBlock）逐 state 对齐原版**。
 *
 * <h2>参考数据（独立、非自证）</h2>
 * {@code block/vanilla_light_block.txt}，由原版 jar harness
 * （{@code tmp-truth/harness/BlockLightBlock.java}）导出：
 * {@code L <stateId> <lightBlock> <canOcclude> <isSolidRender>}，覆盖全部 29671 个 state。
 * 取法：{@code eoh.g()} = {@code BlockStateBase.getLightBlock()}。
 *
 * <h2>为什么必须逐 state</h2>
 * 原版 {@code lightBlock} = {@code solidRender ? 15 : (propagatesSkylightDown ? 0 : 1)}，
 * 是**逐 state** 的；而 {@code blocks.json} 的 {@code filterLight} 只是**默认态**的值
 * （实测与原版默认态 1166/1166 = 100% 一致）。
 * 拿方块级值套到全部 state 会错两类：
 * <ul>
 *   <li><b>34.35%</b> 的 state 属「原版仍挡光(lb≥1)、旧实现按 0」（墙/台阶/楼梯/栅栏的非默认态）
 *       ⇒ 天空光竖直不衰减，<b>屋顶不遮光</b>；</li>
 *   <li><b>0.68%</b> 属「旧实现挡光、原版透明」（活塞伸出态、珊瑚、sculk_vein、resin_clump）
 *       ⇒ 该亮的地方变暗。</li>
 * </ul>
 * 现已改为加载逐 state 表（{@code LightEngine.loadVanillaLightBlock}）；
 * 诊断开关 {@code -Dcharun.jsonLightTable=true} 可强制回退旧行为（红测用）。
 */
public final class TestLightBlock {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("光照不透明度逐 state vs 原版");

        File f = new File("../block/vanilla_light_block.txt");
        if (!f.isFile()) f = new File("block/vanilla_light_block.txt");
        h.expect("自检: 原版逐 state 不透明度参考文件存在", f.isFile());
        if (!f.isFile()) { h.report("光照不透明度"); h.removePlayers(); return; }

        Map<Integer, Integer> van = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                if (!ln.startsWith("L ")) continue;
                String[] p = ln.split(" ");
                if (p.length < 3) continue;
                int lb = Integer.parseInt(p[2]);
                if (lb >= 0) van.put(Integer.parseInt(p[1]), lb);
            }
        } catch (Exception e) {
            h.expect("读取参考表", false);
        }

        h.note("参考 state 数 = " + van.size());
        h.expect("★ 参考表覆盖全部 29671 个 state", van.size() == 29671);

        int checked = 0, bad = 0;
        StringBuilder ex = new StringBuilder();
        for (Map.Entry<Integer, Integer> e : van.entrySet()) {
            int id = e.getKey();
            if (BlockStateHelper.getName(id) == null) continue;
            checked++;
            int ours = LightEngine.opacity(id);
            if (ours != e.getValue()) {
                bad++;
                if (ex.length() < 300) ex.append(id).append("(").append(BlockStateHelper.getName(id))
                    .append(") van=").append(e.getValue()).append(" ours=").append(ours).append("; ");
            }
        }
        h.note("比对 state 数 = " + checked);
        h.expect("★ 不透明度逐 state 全对齐（0 不一致）", bad == 0);

        // ── 机制级不变量（旧实现的判别点） ──
        // ① 含水的非完整方块（`waterlogged=true` 的台阶/墙/楼梯）：原版因为有水 ⇒ lb=1，
        //    旧实现按方块级 filterLight（默认态 waterlogged=false）= 0 ⇒ **含水方块完全不衰减光**
        //    这是 D 类 10191 个 state 里 10128 个（99.4%）的真实成因。
        int slabWater = BlockStateHelper.getState("cobblestone_slab", Map.of("waterlogged", "true"));
        int wallWater = BlockStateHelper.getState("cobblestone_wall", Map.of("waterlogged", "true"));
        h.expect("★ 机制: 含水台阶(waterlogged=true) 不透明度 ≥ 1（旧实现为 0 ⇒ 光不衰减）",
            slabWater > 0 && LightEngine.opacity(slabWater) >= 1);
        h.expect("★ 机制: 含水墙(waterlogged=true) 不透明度 ≥ 1（旧实现为 0）",
            wallWater > 0 && LightEngine.opacity(wallWater) >= 1);
        // ①b 同一方块的**干态**必须仍是 0（别把整块方块一刀切成不透明）
        int slabDry = BlockStateHelper.getState("cobblestone_slab", Map.of("waterlogged", "false"));
        h.expect("★ 机制: 干台阶(waterlogged=false) 不透明度 = 0",
            slabDry > 0 && LightEngine.opacity(slabDry) == 0);
        // ② 活塞伸出态：原版 lb=0（透明），旧实现按 filterLight=15 处理 ⇒ 挡光
        int pistonExt = BlockStateHelper.getState("piston", Map.of("extended", "true"));
        h.expect("★ 机制: 活塞伸出态 不透明度 = 0（旧实现为 15 ⇒ 该亮的地方变暗）",
            pistonExt > 0 && LightEngine.opacity(pistonExt) == 0);
        // ③ 完整石方块必须仍为 15（别把表接反）
        h.expect("★ 机制: 石头默认态不透明度 = 15",
            LightEngine.opacity(BlockStateHelper.getDefault("stone")) == 15);
        // ④ 空气必须为 0
        h.expect("★ 机制: 空气不透明度 = 0", LightEngine.opacity(BlockStateHelper.getDefault("air")) == 0);

        if (ex.length() > 0) h.note("不一致示例: " + ex);

        h.report("光照不透明度");
        h.removePlayers();
    }

    private TestLightBlock() {}
}
