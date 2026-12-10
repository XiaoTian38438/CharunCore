package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * #84 回归：**方块音效**（原版 `SoundType`，逐方块数据）。
 *
 * <p>★★★ 项目此前**挖方块/放方块完全没有声音**（只有 `RedstoneEngine` 里一处硬编码
 * `block.stone.place`）。原版每种材质有自己的 `break`/`step`/`place` 声音：
 * 石头"咚"、木头"笃"、草"沙沙"、玻璃"哗啦"、羊毛"噗"。
 *
 * <p>真值：`block/vanilla_block_sound.txt`（**1166** 个方块，`S &lt;block&gt; &lt;break&gt; &lt;step&gt; &lt;place&gt; &lt;hit&gt; &lt;fall&gt;`）。
 */
public final class TestBlockSound {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#84 方块音效（SoundType）");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 定点：各材质的 break 音效 ──
        String[][] cases = {
                {"stone", "minecraft:block.stone.break"},
                {"oak_log", "minecraft:block.wood.break"},
                {"grass_block", "minecraft:block.grass.break"},
                {"sand", "minecraft:block.sand.break"},
                {"glass", "minecraft:block.glass.break"},
                {"gravel", "minecraft:block.gravel.break"},
                {"iron_block", "minecraft:block.iron.break"},
                {"white_wool", "minecraft:block.wool.break"},
                {"anvil", "minecraft:block.anvil.break"},
                {"deepslate", "minecraft:block.deepslate.break"},
                {"amethyst_block", "minecraft:block.amethyst_block.break"},
        };
        int aBad = 0;
        StringBuilder aDet = new StringBuilder();
        for (String[] c : cases) {
            String got = BlockManager.blockSound(c[0], "break");
            if (!c[1].equals(got)) {
                aBad++;
                aDet.append(c[0]).append("=").append(got).append("(应").append(c[1]).append(") ");
            }
        }
        h.expect("★A 材质音效 11 条（石/木/草/沙/玻璃/砂砾/铁/羊毛/铁砧/深板岩/紫水晶）不符 " + aBad
                + (aBad > 0 ? "：" + aDet : ""), aBad == 0);

        // ── B place / step 两列也要对 ──
        int bBad = 0;
        StringBuilder bDet = new StringBuilder();
        for (String[] c : new String[][]{
                {"stone", "place", "minecraft:block.stone.place"},
                {"stone", "step", "minecraft:block.stone.step"},
                {"oak_log", "place", "minecraft:block.wood.place"},
                {"sand", "step", "minecraft:block.sand.step"},
        }) {
            String got = BlockManager.blockSound(c[0], c[1]);
            if (!c[2].equals(got)) {
                bBad++;
                bDet.append(c[0]).append("/").append(c[1]).append("=").append(got).append(" ");
            }
        }
        h.expect("★B place/step 4 条不符 " + bBad + (bBad > 0 ? "：" + bDet : ""), bBad == 0);

        // ── C 无音效的方块（水/岩浆是 intentionally_empty）⇒ null，不能发无效 id ──
        int cBad = 0;
        StringBuilder cDet = new StringBuilder();
        for (String n : new String[]{"water", "lava"}) {
            String got = BlockManager.blockSound(n, "break");
            if (got != null) {
                cBad++;
                cDet.append(n).append("=").append(got).append(" ");
            }
        }
        h.expect("★C 水/岩浆无音效（应 null，不能发 `minecraft:intentionally_empty`）误判 " + cBad
                + (cBad > 0 ? "：" + cDet : ""), cBad == 0);

        // ── D 全表：1166 个方块里除 3 个 intentionally_empty 外都要有音效 ──
        int total = 0, withSound = 0, bad = 0;
        StringBuilder dDet = new StringBuilder();
        File f = new File("block/vanilla_block_sound.txt");
        if (!f.isFile()) f = new File("../block/vanilla_block_sound.txt");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length < 6 || !"S".equals(q[0])) continue;
                total++;
                String snd = BlockManager.blockSound(q[1], "break");
                if ("intentionally_empty".equals(q[2])) {
                    if (snd != null) {
                        bad++;
                        if (dDet.length() < 160) dDet.append(q[1]).append("(应null) ");
                    }
                    continue;
                }
                if (snd == null) {
                    bad++;
                    if (dDet.length() < 160) dDet.append(q[1]).append("(缺) ");
                } else {
                    withSound++;
                    if (!snd.startsWith("minecraft:block.")) {
                        bad++;
                        if (dDet.length() < 160) dDet.append(q[1]).append("(格式) ");
                    }
                }
            }
        } catch (Exception e) {
            h.expect("★D 读取真值表失败：" + e, false);
            h.report("#84 方块音效");
            return;
        }
        h.expect("★D 全表 " + total + " 个方块：有音效 " + withSound + "（应 1163）、异常 " + bad
                + (bad > 0 ? "：" + dDet : ""), total >= 1160 && withSound == 1163 && bad == 0);

        // ── E 【#125】hit / fall 也必须能取到（原先表里只存 break/step/place 三列）──
        h.expect("E1 stone.hit = minecraft:block.stone.hit",
            "minecraft:block.stone.hit".equals(BlockManager.blockSound("stone", "hit")));
        h.expect("E2 oak_log.fall = minecraft:block.wood.fall",
            "minecraft:block.wood.fall".equals(BlockManager.blockSound("oak_log", "fall")));
        h.expect("E3 grass_block.hit = minecraft:block.grass.hit",
            "minecraft:block.grass.hit".equals(BlockManager.blockSound("grass_block", "hit")));
        h.expect("E4 gravel.fall = minecraft:block.gravel.fall",
            "minecraft:block.gravel.fall".equals(BlockManager.blockSound("gravel", "fall")));

        // 全表：hit/fall 两种也必须与真值表逐行一致（除 intentionally_empty）
        int badHF = 0;
        StringBuilder dHF = new StringBuilder();
        File f2 = new File("block/vanilla_block_sound.txt");
        if (!f2.isFile()) f2 = new File("../block/vanilla_block_sound.txt");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Files.newInputStream(f2.toPath()), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length < 7 || !"S".equals(q[0])) continue;
                if ("intentionally_empty".equals(q[2])) continue;
                String hit = BlockManager.blockSound(q[1], "hit");
                String fall = BlockManager.blockSound(q[1], "fall");
                if (!("minecraft:" + q[5]).equals(hit) || !("minecraft:" + q[6]).equals(fall)) {
                    badHF++;
                    if (dHF.length() < 160) dHF.append(q[1]).append(" ");
                }
            }
        } catch (Exception e) {
            badHF = -1;
        }
        h.expect("E5 全表 hit/fall 与真值逐行一致（不一致 " + badHF + (badHF > 0 ? "：" + dHF : "") + "）",
            badHF == 0);

        h.report("#84 方块音效");
    }

    private TestBlockSound() { }
}
