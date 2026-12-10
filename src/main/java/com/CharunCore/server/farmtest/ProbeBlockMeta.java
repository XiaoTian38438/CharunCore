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
 * 方块域轴③：**硬度 / 发光 / 遮挡** 与 jar 真值逐条对拍。
 *
 * <p>参考：{@code block/vanilla_block_meta.txt}（原版 jar 导出，
 * 见 {@code tmp-truth/harness/BlockMeta.java}）：
 * {@code M <name> <destroyTime> <explosionResistance> <lightEmission> <canOcclude> <isSolidRender>}
 *
 * <p>为什么要独立导出：项目侧 {@code BlockManager.getBlockHardness} 与
 * {@code LightEngine} 的数据都来自 {@code json/1.21.11/blocks.json}
 * （= PrismarineJS minecraft-data），拿它比对是同源自证。
 */
public final class ProbeBlockMeta {

    public static void main(String[] args) throws Exception {
        BlockStateHelper.init();
        BlockManager.init();
        LightEngine.init();

        File f = new File("block/vanilla_block_meta.txt");
        if (!f.isFile()) f = new File("../block/vanilla_block_meta.txt");

        Map<String, float[]> van = new LinkedHashMap<>();
        int[] flags = new int[1166];
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                if (!ln.startsWith("M ")) continue;
                String[] p = ln.split(" ");
                if (p.length < 7) continue;
                van.put(p[1], new float[]{
                    Float.parseFloat(p[2]),   // destroyTime
                    Float.parseFloat(p[3]),   // explosionResistance
                    Float.parseFloat(p[4]),   // lightEmission
                    Float.parseFloat(p[5]),   // canOcclude
                    Float.parseFloat(p[6])    // isSolidRender
                });
            }
        }
        System.out.println("=== 方块轴③对拍（参考 " + van.size() + " 方块） ===");

        int hardBad = 0, emitBad = 0, unbreakBad = 0, checked = 0;
        double sumAbsHard = 0;
        List<String> exHard = new ArrayList<>(), exEmit = new ArrayList<>(), exUnbreak = new ArrayList<>();

        for (Map.Entry<String, float[]> e : van.entrySet()) {
            String nm = e.getKey();
            float[] v = e.getValue();
            int def = BlockStateHelper.getDefault(nm);
            if (def <= 0 && !nm.equals("air")) continue;   // 项目没有该方块
            checked++;

            // ① 硬度（原版 destroyTime；-1 = 不可破坏）
            float ours = BlockManager.getBlockHardness(nm);
            float want = v[0];
            boolean vanUnbreak = want < 0.0f;
            boolean ourUnbreak = BlockManager.isUnbreakable(nm);
            if (vanUnbreak != ourUnbreak) {
                unbreakBad++;
                if (exUnbreak.size() < 12) exUnbreak.add(nm + " van=" + want + " ours=" + ours
                    + " ourUnbreak=" + ourUnbreak);
            } else if (!vanUnbreak) {
                double d = Math.abs(ours - want);
                if (d > 1e-6) {
                    hardBad++;
                    sumAbsHard += d;
                    if (exHard.size() < 15) exHard.add(nm + " van=" + want + " ours=" + ours);
                }
            }

            // ② 发光（LightEngine.emission，按 state id）
            int ourEmit = LightEngine.emission(def);
            int wantEmit = (int) v[2];
            if (ourEmit != wantEmit) {
                emitBad++;
                if (exEmit.size() < 15) exEmit.add(nm + " van=" + wantEmit + " ours=" + ourEmit);
            }
        }

        System.out.println("比对方块 = " + checked);
        System.out.println("① 硬度不一致 = " + hardBad
            + String.format("（%.2f%%，平均绝对差 %.3f）",
                100.0 * hardBad / Math.max(1, checked), sumAbsHard / Math.max(1, hardBad)));
        System.out.println("   不可破坏判定不一致 = " + unbreakBad);
        System.out.println("② 发光不一致 = " + emitBad
            + String.format("（%.2f%%）", 100.0 * emitBad / Math.max(1, checked)));
        if (!exHard.isEmpty()) System.out.println("  硬度例: " + exHard);
        if (!exUnbreak.isEmpty()) System.out.println("  不可破坏例: " + exUnbreak);
        if (!exEmit.isEmpty()) System.out.println("  发光例: " + exEmit);

        // ③ 项目完全没有的轴：爆炸抗性 / 遮挡
        int erMissing = 0;
        for (String nm : van.keySet()) if (!nm.isEmpty()) erMissing++;
        System.out.println("③ 爆炸抗性：项目**无任何表**（" + erMissing + " 个方块的原版值未落地）");
        System.out.flush();
        System.exit(0);
    }

    private ProbeBlockMeta() {}
}
