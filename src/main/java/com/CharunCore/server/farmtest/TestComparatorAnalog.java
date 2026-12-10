package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.RedstoneEngine;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.chunk.Chunk;

import java.util.HashMap;
import java.util.Map;

/**
 * #77 回归：**比较器的模拟输入（特殊方块）**。
 *
 * <p>★★★ 原版比较器读背后方块时走
 * `BlockStateBase.getAnalogOutputSignal(state, level, pos, dir)`，各块类各自覆写。
 * 项目只认 6 种容器（箱子/木桶/漏斗/熔炉/酿造台/发射器），
 * 其余 **7 类可读方块一律返回 0** ⇒ 堆肥桶分拣、蛋糕检测、蜂巢满度、重生锚、雕纹书架密码锁
 * 这些经典电路**全部失效**（比较器永远不亮）。
 *
 * <p>公式全部按字节码终裁（`eae`/`ebc`/`dzk`/`eeg`/`egh`/`eck`/`eav` 的
 * `protected int a(eoh, dwo, is, iz)`）。
 */
public final class TestComparatorAnalog {

    private static int analog(int x, int y, int z) {
        return RedstoneEngine.containerAnalogSignal(x, y, z);
    }

    private static boolean powered(FarmHarness h, int x, int y, int z) {
        return "true".equals(BlockStateHelper.getProp(h.state(x, y, z), "powered"));
    }

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#77 比较器模拟输入（特殊方块）");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        int y = 1, x = 2;

        // ── A 蛋糕：`(7 - bites) * 2`（★反向：吃得越多信号越弱）──
        int z = 70;
        h.rawFill(x - 1, y - 1, z - 1, x + 1, y + 1, z + 1, "air");
        h.rawFill(x - 1, y - 1, z - 1, x + 1, y - 1, z + 1, "stone");
        int[] cakeWant = {14, 12, 10, 8, 6, 4, 2};
        int cakeBad = 0;
        StringBuilder cakeDet = new StringBuilder();
        for (int bites = 0; bites <= 6; bites++) {
            h.set(x, y, z, "cake", FarmHarness.props("bites", String.valueOf(bites)));
            int got = analog(x, y, z);
            if (got != cakeWant[bites]) {
                cakeBad++;
                cakeDet.append("bites=").append(bites).append(" 得").append(got)
                        .append("(应").append(cakeWant[bites]).append(") ");
            }
        }
        h.expect("★A 蛋糕 7 档 `(7-bites)*2`（14/12/10/8/6/4/2）不符 " + cakeBad
                + (cakeBad > 0 ? "：" + cakeDet : ""), cakeBad == 0);

        // ── B 堆肥桶：level 0..8 直取 ──
        int z2 = 74, bBad = 0;
        StringBuilder bDet = new StringBuilder();
        for (int lv = 0; lv <= 8; lv++) {
            h.set(x, y, z2, "composter", FarmHarness.props("level", String.valueOf(lv)));
            int got = analog(x, y, z2);
            if (got != lv) { bBad++; bDet.append(lv).append("→").append(got).append(" "); }
        }
        h.expect("★B 堆肥桶 level 0..8 直取不符 " + bBad + (bBad > 0 ? "：" + bDet : ""), bBad == 0);

        // ── C 蜂巢/蜂箱：honey_level 0..5 ──
        int z3 = 78, cBad = 0;
        StringBuilder cDet = new StringBuilder();
        for (String bn : new String[]{"beehive", "bee_nest"}) {
            for (int lv = 0; lv <= 5; lv++) {
                h.set(x, y, z3, bn, FarmHarness.props("facing", "north",
                        "honey_level", String.valueOf(lv)));
                int got = analog(x, y, z3);
                if (got != lv) {
                    cBad++;
                    cDet.append(bn).append(":").append(lv).append("→").append(got).append(" ");
                }
            }
        }
        h.expect("★C 蜂巢/蜂箱 honey_level 0..5 直取不符 " + cBad + (cBad > 0 ? "：" + cDet : ""),
                cBad == 0);

        // ── D 炼药锅三兄弟：level 1..3 ──
        int z4 = 82, dBad = 0;
        StringBuilder dDet = new StringBuilder();
        for (String cn : new String[]{"water_cauldron", "powder_snow_cauldron"}) {
            for (int lv = 1; lv <= 3; lv++) {
                h.set(x, y, z4, cn, FarmHarness.props("level", String.valueOf(lv)));
                int got = analog(x, y, z4);
                if (got != lv) {
                    dBad++;
                    dDet.append(cn).append(":").append(lv).append("→").append(got).append(" ");
                }
            }
        }
        // ★ 岩浆锅**没有 level 属性**（`eef` 直接 `return 3`）—— 第一版按 level 读，得 0
        h.set(x, y, z4, "lava_cauldron");
        int lava = analog(x, y, z4);
        if (lava != 3) { dBad++; dDet.append("lava_cauldron→").append(lava).append("(应3) "); }
        h.expect("★D 炼药锅（水/细雪 level 1..3，岩浆恒 3）不符 " + dBad
                + (dBad > 0 ? "：" + dDet : ""), dBad == 0);

        // ── E 重生锚：`floor(charges/4*15)` = 0/3/7/11/15 ──
        int z5 = 86;
        int[] anchorWant = {0, 3, 7, 11, 15};
        int eBad = 0;
        StringBuilder eDet = new StringBuilder();
        for (int c = 0; c <= 4; c++) {
            h.set(x, y, z5, "respawn_anchor", FarmHarness.props("charges", String.valueOf(c)));
            int got = analog(x, y, z5);
            if (got != anchorWant[c]) {
                eBad++;
                eDet.append(c).append("→").append(got).append("(应").append(anchorWant[c]).append(") ");
            }
        }
        h.expect("★E 重生锚 charges 0..4 → 0/3/7/11/15 不符 " + eBad + (eBad > 0 ? "：" + eDet : ""),
                eBad == 0);

        // ── F 末地传送门框架：有眼睛 15 / 无 0 ──
        int z6 = 90;
        h.set(x, y, z6, "end_portal_frame", FarmHarness.props("eye", "true", "facing", "north"));
        int eyeOn = analog(x, y, z6);
        h.set(x, y, z6, "end_portal_frame", FarmHarness.props("eye", "false", "facing", "north"));
        int eyeOff = analog(x, y, z6);
        h.expect("★F 末地传送门框架：有眼 " + eyeOn + "（应 15）/ 无眼 " + eyeOff + "（应 0）",
                eyeOn == 15 && eyeOff == 0);

        // ── G 雕纹书架：最高占用槽位 + 1（0..6）──
        int z7 = 94;
        int gBad = 0;
        StringBuilder gDet = new StringBuilder();
        for (int slot = 0; slot < 6; slot++) {
            Map<String, String> p = new HashMap<>();
            p.put("facing", "north");
            for (int i = 0; i < 6; i++) p.put("slot_" + i + "_occupied", i == slot ? "true" : "false");
            h.set(x, y, z7, "chiseled_bookshelf", p);
            int got = analog(x, y, z7);
            if (got != slot + 1) {
                gBad++;
                gDet.append("slot").append(slot).append("→").append(got)
                        .append("(应").append(slot + 1).append(") ");
            }
        }
        Map<String, String> empty = new HashMap<>();
        empty.put("facing", "north");
        for (int i = 0; i < 6; i++) empty.put("slot_" + i + "_occupied", "false");
        h.set(x, y, z7, "chiseled_bookshelf", empty);
        int emptyGot = analog(x, y, z7);
        h.expect("★G 雕纹书架最高槽位+1 不符 " + gBad + "，全空 = " + emptyGot + "（应 0）"
                + (gBad > 0 ? "：" + gDet : ""), gBad == 0 && emptyGot == 0);

        // ── H 非可读方块仍是 0（不能把普通方块也读成有信号）──
        int z8 = 98;
        h.set(x, y, z8, "stone");
        int stone = analog(x, y, z8);
        h.set(x, y, z8, "glass");
        int glass = analog(x, y, z8);
        h.expect("★H 石头/玻璃 仍为 0（实测 " + stone + "/" + glass + "）", stone == 0 && glass == 0);

        // ── I 端到端：堆肥桶 level 8 背后 ⇒ 比较器亮 ──
        int z9 = 102, x9 = 2, y9 = 1;
        h.rawFill(x9 - 2, y9 - 1, z9 - 2, x9 + 5, y9 + 2, z9 + 2, "air");
        h.rawFill(x9 - 2, y9 - 1, z9 - 2, x9 + 5, y9 - 1, z9 + 2, "stone");
        // facing = 输入侧（西侧放堆肥桶）
        h.set(x9, y9, z9, "composter", FarmHarness.props("level", "8"));
        h.set(x9 + 1, y9, z9, "comparator", FarmHarness.props("facing", "west",
                "mode", "compare", "powered", "false"));
        h.tick(4);
        boolean lit8 = powered(h, x9 + 1, y9, z9);
        h.set(x9, y9, z9, "composter", FarmHarness.props("level", "0"));
        h.tick(4);
        boolean lit0 = powered(h, x9 + 1, y9, z9);
        h.expect("★I 端到端：堆肥桶 level8 ⇒ 比较器亮 " + lit8 + "；level0 ⇒ 灭 " + (!lit0),
                lit8 && !lit0);

        // ── J 唱片机：每张唱片 → 曲子的 `comparator_output`（不是"有唱片就 15"）──
        // MARK_JUKEBOX_TEST
        int z10 = 110, x10 = 2, y10 = 1;
        h.rawFill(x10 - 2, y10 - 1, z10 - 2, x10 + 3, y10 + 2, z10 + 2, "air");
        h.rawFill(x10 - 2, y10 - 1, z10 - 2, x10 + 3, y10 - 1, z10 + 2, "stone");
        h.set(x10, y10, z10, "jukebox", FarmHarness.props("has_record", "true"));
        Chunk jch = WorldManager.getChunk(com.CharunCore.server.world.DimensionType.OVERWORLD,
                x10 >> 4, z10 >> 4);
        String[][] discCases = {
                {"music_disc_5", "15"}, {"music_disc_relic", "14"}, {"music_disc_13", "1"},
                {"music_disc_cat", "2"}, {"music_disc_blocks", "3"},
                {"music_disc_pigstep", "13"}, {"music_disc_creator_music_box", "11"},
                {"music_disc_stal", "8"},
        };
        int jBad = 0;
        StringBuilder jDet = new StringBuilder();
        for (String[] c : discCases) {
            jch.setBlockEntity(x10 & 15, y10, z10 & 15,
                    org.cloudburstmc.nbt.NbtMap.builder()
                            .putString("id", "minecraft:jukebox")
                            .putInt("x", x10).putInt("y", y10).putInt("z", z10)
                            .putCompound("RecordItem", org.cloudburstmc.nbt.NbtMap.builder()
                                    .putString("id", "minecraft:" + c[0])
                                    .putByte("Count", (byte) 1).build())
                            .build());
            int got = analog(x10, y10, z10);
            int want = Integer.parseInt(c[1]);
            if (got != want) {
                jBad++;
                jDet.append(c[0]).append("=").append(got).append("(应").append(want).append(") ");
            }
        }
        h.expect("★J 唱片机 8 张唱片 → 各自 comparator_output（5→15 / relic→14 / 13→1）不符 "
                + jBad + (jBad > 0 ? "：" + jDet : ""), jBad == 0);

        // ── K 无唱片 ⇒ 0 ──
        jch.setBlockEntity(x10 & 15, y10, z10 & 15,
                org.cloudburstmc.nbt.NbtMap.builder()
                        .putString("id", "minecraft:jukebox")
                        .putInt("x", x10).putInt("y", y10).putInt("z", z10)
                        .build());
        int noDisc = analog(x10, y10, z10);
        h.expect("★K 空唱片机 = " + noDisc + "（应 0）", noDisc == 0);

        // ── L 端到端：放入唱片后比较器点亮 ──
        int z11 = 114, x11 = 2, y11 = 1;
        h.rawFill(x11 - 2, y11 - 1, z11 - 2, x11 + 4, y11 + 2, z11 + 2, "air");
        h.rawFill(x11 - 2, y11 - 1, z11 - 2, x11 + 4, y11 - 1, z11 + 2, "stone");
        h.set(x11, y11, z11, "jukebox", FarmHarness.props("has_record", "true"));
        Chunk jch2 = WorldManager.getChunk(com.CharunCore.server.world.DimensionType.OVERWORLD,
                x11 >> 4, z11 >> 4);
        jch2.setBlockEntity(x11 & 15, y11, z11 & 15,
                org.cloudburstmc.nbt.NbtMap.builder()
                        .putString("id", "minecraft:jukebox")
                        .putInt("x", x11).putInt("y", y11).putInt("z", z11)
                        .putCompound("RecordItem", org.cloudburstmc.nbt.NbtMap.builder()
                                .putString("id", "minecraft:music_disc_5")
                                .putByte("Count", (byte) 1).build())
                        .build());
        h.set(x11 + 1, y11, z11, "comparator", FarmHarness.props("facing", "west",
                "mode", "compare", "powered", "false"));
        h.tick(4);
        boolean discLit = powered(h, x11 + 1, y11, z11);
        h.expect("★L 端到端：唱片机放 music_disc_5 ⇒ 比较器亮 " + discLit, discLit);

        h.report("#77 比较器模拟输入");
    }

    private TestComparatorAnalog() { }
}
