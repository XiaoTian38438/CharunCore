package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.light.LightEngine;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 方块域审查 P0-1 的**轴③：硬度 / 发光 / 爆炸抗性**，与 jar 真值逐条对齐。
 *
 * <h2>参考数据来源（独立、非自证）</h2>
 * {@code block/vanilla_block_meta.txt} 由原版 jar harness
 * （{@code tmp-truth/harness/BlockMeta.java}）导出，每行：
 * <pre>
 *   M &lt;name&gt; &lt;destroyTime&gt; &lt;explosionResistance&gt; &lt;lightEmission&gt; &lt;canOcclude&gt; &lt;isSolidRender&gt;
 * </pre>
 * 取法（全部反射，禁猜）：`dzq.B()`=defaultDestroyTime、`dzq.e()`=getExplosionResistance、
 * `eoh.k()`=getLightEmission、`eoh.t()`=canOcclude、`eoh.s()`=isSolidRender。
 *
 * <p>★ 为什么必须用 jar：项目侧 {@code BlockManager.getBlockHardness} 与 {@code LightEngine}
 * 的数据都来自 {@code json/1.21.11/blocks.json}（PrismarineJS minecraft-data），
 * 拿它比对是同源自证。本用例另外顺带验证了「blocks.json 的 hardness/resistance/emitLight
 * 与原版 jar **1166/1166 逐条一致**」这一前提。
 *
 * <p>★ 抗爆是本轴抓到的**真实 bug**：{@code ExplosionEngine.blastResistance} 曾是硬编码
 * switch + `default -> 1.0f`，而原版 1062/1166（91.1%）方块抗爆 ≠ 1.0
 * ⇒ command_block / structure_block / end_gateway / light（原版 3.6e6，爆炸免疫）会被炸掉。
 */
public final class TestBlockMeta {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("方块元数据 vs 原版（硬度 / 发光 / 爆炸抗性）");

        File f = new File("../block/vanilla_block_meta.txt");
        if (!f.isFile()) f = new File("block/vanilla_block_meta.txt");
        h.expect("自检: 原版方块元数据参考文件存在", f.isFile());
        if (!f.isFile()) { h.report("方块元数据"); h.removePlayers(); return; }

        Map<String, float[]> van = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                if (!ln.startsWith("M ")) continue;
                String[] p = ln.split(" ");
                if (p.length < 7) continue;
                van.put(p[1], new float[]{
                    Float.parseFloat(p[2]), Float.parseFloat(p[3]), Float.parseFloat(p[4]),
                    Float.parseFloat(p[5]), Float.parseFloat(p[6])});
            }
        } catch (Exception e) {
            h.expect("读取参考表", false);
        }

        h.note("参考方块数 = " + van.size());

        // ── 表是否载入（未载入时后续断言会假绿，必须先断言） ──
        int tableSize = BlockManager.explosionResistanceTableSize();
        if (tableSize == 0) BlockManager.init();
        tableSize = BlockManager.explosionResistanceTableSize();
        h.expect("★ 抗爆表已载入（条目数 > 0）", tableSize > 0);
        h.note("抗爆表条目数 = " + tableSize);

        int hardBad = 0, emitBad = 0, resBad = 0, unbreakBad = 0;
        List<String> exHard = new ArrayList<>(), exEmit = new ArrayList<>(),
                     exRes = new ArrayList<>(), exUnbreak = new ArrayList<>();

        for (Map.Entry<String, float[]> e : van.entrySet()) {
            String nm = e.getKey();
            float[] v = e.getValue();
            int def = BlockStateHelper.getDefault(nm);
            if (def <= 0 && !nm.equals("air")) continue;      // 项目没有该方块

            // ① 硬度（原版 destroyTime；<0 = 不可破坏）
            float wantH = v[0];
            boolean vanUnbreak = wantH < 0.0f;
            if (vanUnbreak != BlockManager.isUnbreakable(nm) && !nm.equals("air") && !nm.endsWith("_air")) {
                unbreakBad++;
                if (exUnbreak.size() < 8) exUnbreak.add(nm);
            }
            if (!vanUnbreak) {
                float ourH = BlockManager.getBlockHardness(nm);
                if (Math.abs(ourH - wantH) > 1e-6f) {
                    hardBad++;
                    if (exHard.size() < 8) exHard.add(nm + " van=" + wantH + " ours=" + ourH);
                }
            }

            // ② 发光（按 state id）
            int ourEmit = LightEngine.emission(def);
            int wantEmit = (int) v[2];
            if (ourEmit != wantEmit) {
                emitBad++;
                if (exEmit.size() < 8) exEmit.add(nm + " van=" + wantEmit + " ours=" + ourEmit);
            }

            // ③ 爆炸抗性
            float ourRes = BlockManager.getExplosionResistance(nm);
            if (Math.abs(ourRes - v[1]) > 1e-3f) {
                resBad++;
                if (exRes.size() < 8) exRes.add(nm + " van=" + v[1] + " ours=" + ourRes);
            }
        }

        h.expect("★ 硬度全对齐（0 不一致）", hardBad == 0);
        h.expect("★ 不可破坏判定全对齐（air 系列除外，0 不一致）", unbreakBad == 0);
        h.expect("★ 发光值全对齐（0 不一致）", emitBad == 0);
        h.expect("★ 爆炸抗性全对齐（0 不一致）", resBad == 0);

        // ── 机制级不变量：爆炸免疫方块必须 ≥ 1e6（旧实现按 1.0 会炸掉它们） ──
        // ⚠ obsidian 抗爆只有 1200（不是 3.6e6），不属"爆炸免疫"，别放进来
        String[] immune = {"bedrock", "barrier", "command_block", "structure_block",
            "end_gateway", "end_portal_frame", "light"};
        StringBuilder immBad = new StringBuilder();
        for (String nm : immune) {
            if (BlockManager.getExplosionResistance(nm) < 1.0e6f) immBad.append(nm).append(' ');
        }
        h.expect("★ 爆炸免疫方块抗爆 ≥ 1e6（bedrock/command_block/end_gateway/light…）",
            immBad.length() == 0);

        // ── 机制级不变量：脆方块必须 < 1（旧实现 default 1.0 会"炸不动"） ──
        h.expect("★ 极脆方块抗爆 < 1（oak_sapling/花/torch 等原版 0.0）",
            BlockManager.getExplosionResistance("oak_sapling") < 1.0f
                && BlockManager.getExplosionResistance("torch") < 1.0f);

        // ── ★★★ 引擎级断言（判别力所在）：直接问 ExplosionEngine 的抗爆取值 ──
        // 旧实现是硬编码 switch + default 1.0f ⇒ 这三条全部失败：
        //   command_block 返回 1.0（不是负数） / bricks 返回 1.0（不是 6.0） / oak_sapling 返回 1.0（不是 0.0）
        h.expect("★ 引擎: command_block 爆炸免疫（抗爆返回负值）",
            com.CharunCore.server.world.ExplosionEngine.blastResistance("command_block") < 0.0f);
        h.expect("★ 引擎: bricks 抗爆 = 6.0（旧实现 default 1.0 会过度破坏）",
            Math.abs(com.CharunCore.server.world.ExplosionEngine.blastResistance("bricks") - 6.0f) < 1e-4f);
        h.expect("★ 引擎: oak_sapling 抗爆 = 0.0（旧实现 default 1.0 会炸不动）",
            Math.abs(com.CharunCore.server.world.ExplosionEngine.blastResistance("oak_sapling")) < 1e-4f);

        if (!exHard.isEmpty()) h.note("硬度不一致: " + exHard);
        if (!exUnbreak.isEmpty()) h.note("不可破坏不一致: " + exUnbreak);
        if (!exEmit.isEmpty()) h.note("发光不一致: " + exEmit);
        if (!exRes.isEmpty()) h.note("抗爆不一致: " + exRes);

        h.report("方块元数据");
        h.removePlayers();
    }

    private TestBlockMeta() {}
}
