package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import org.cloudburstmc.nbt.NbtMap;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 【#174】保存调色盘（palette）竞态：**`getBlocks()` 返回内部活数组**，直接赋值不是快照。
 *
 * <p>实机症状（同一根因的三个表现）：
 * <ul>
 *   <li>`[Anvil 保存警告] section Y=... stateId=xxxxx 不在 palette 中，将使用 0 作为索引`
 *       —— 每出现一次就有**一个方块落盘变成空气**；</li>
 *   <li>「床在区块刷新后变为半床」—— 两格中有一格被吞；</li>
 *   <li>「end_gateway 在区块重载后不显示」—— 方块被吞（客户端靠方块实体渲染，方块没了就什么都没有）。</li>
 * </ul>
 *
 * <p><b>怎么让这个竞态稳定复现</b>：真要等那几微秒的窗口基本抓不到。所以：
 * <ol>
 *   <li>每一轮都用**全新区块**（palette 从零开始，任何并发写入的方块都必然是"新 stateId"）；</li>
 *   <li>启动一个写线程，持续往当前区块写**各不相同**的方块（含第一次出现在该区块的 id）；</li>
 *   <li>用 `-Dcharun.saveRaceDelayMs=3` 把「建完 palette → 算索引」之间撑开 3 ms。</li>
 * </ol>
 *
 * <p><b>A/B</b>：
 * <pre>
 *   修前（`-Dcharun.fakeSnapshot=true -Dcharun.saveRaceDelayMs=3`）⇒ 警告成批、哨兵被吞 ⇒ 本用例红
 *   修后（默认，clone 真副本）                                  ⇒ 零警告、哨兵恒定 ⇒ 绿
 * </pre>
 */
public final class TestSavePaletteRace {

    private static final int SENT_Y = 120;      // 主世界 → section 11
    private static final int RACE_BASE = 8;     // 写线程区域 x,z ∈ [8,15]，不与哨兵区重叠
    private static final int ROUNDS = 4;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#174 保存调色盘竞态（活数组 vs 真快照）");

        boolean fake = Boolean.getBoolean("charun.fakeSnapshot");
        long delay = Long.getLong("charun.saveRaceDelayMs", 0L);
        h.note("模式：fakeSnapshot=" + fake + ", saveRaceDelayMs=" + delay
            + "（红测应打 `-Dcharun.fakeSnapshot=true -Dcharun.saveRaceDelayMs=3`）");

        int bed = BlockStateHelper.getState("red_bed", FarmHarness.props(
            "part", "foot", "facing", "south", "occupied", "false"));
        int bedHead = BlockStateHelper.getState("red_bed", FarmHarness.props(
            "part", "head", "facing", "south", "occupied", "false"));
        int gw = BlockStateHelper.getDefault("end_gateway");
        int chest = BlockStateHelper.getDefault("chest");
        int stone = BlockStateHelper.getDefault("stone");
        // 写线程用的方块池：**必须远多于窗口内能写完的数量**，否则 palette 在第一轮就饱和，
        // 之后的写入不再产生"新 stateId"，竞态就抓不到了（第一版就是这么假绿的）。
        java.util.List<String> poolList = new java.util.ArrayList<>();
        String[] colors = {"white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"};
        for (String col : colors) {
            poolList.add(col + "_wool");
            poolList.add(col + "_concrete");
            poolList.add(col + "_terracotta");
            poolList.add(col + "_stained_glass");
        }
        for (String extra : new String[]{"dirt", "sand", "gravel", "oak_planks", "cobblestone",
                "andesite", "diorite", "granite", "oak_log", "birch_log", "spruce_log", "jungle_log",
                "acacia_log", "dark_oak_log", "coal_ore", "iron_ore", "gold_ore", "redstone_ore",
                "lapis_ore", "diamond_ore", "emerald_ore", "copper_ore", "stone_bricks", "bricks",
                "mossy_cobblestone", "obsidian", "netherrack", "soul_sand", "glowstone", "end_stone"}) {
            poolList.add(extra);
        }
        poolList.removeIf(n -> BlockStateHelper.getDefault(n) <= 0);
        int[] poolIds = new int[poolList.size()];
        for (int i = 0; i < poolIds.length; i++) poolIds[i] = BlockStateHelper.getDefault(poolList.get(i));

        AtomicReference<Chunk> target = new AtomicReference<>();
        AtomicBoolean stop = new AtomicBoolean(false);
        AtomicLong writes = new AtomicLong();
        Thread writer = new Thread(() -> {
            int i = 0;
            while (!stop.get()) {
                Chunk c = target.get();
                if (c != null) {
                    int s = poolIds[i % poolIds.length];
                    int lx = RACE_BASE + (i % 8);
                    int lz = RACE_BASE + ((i / 8) % 8);
                    int ly = SENT_Y + (i % 3);
                    c.setBlock(lx, ly, lz, s);
                    writes.incrementAndGet();
                    i++;
                    // 节流：1 ms 一格。若不节流，几微秒内就把整个方块池写完，
                    // 等到真正进入"窗口"时 palette 早已包含全部 id ⇒ 竞态永远抓不到。
                    try { Thread.sleep(1); } catch (InterruptedException ignored) { }
                } else {
                    Thread.onSpinWait();
                }
            }
        }, "palette-race-writer");
        writer.setDaemon(true);
        writer.start();

        PrintStream realErr = System.err;
        ByteArrayOutputStream cap = new ByteArrayOutputStream();
        int badFoot = 0, badHead = 0, badGw = 0, badChest = 0, badStone = 0, rounds = 0;
        System.setErr(new PrintStream(cap, true, StandardCharsets.UTF_8));
        try {
            for (int r = 0; r < ROUNDS; r++) {
                // 主世界：minY=-64、24 层（与生成器一致，这样 SENT_Y=120 → section 11）
                final Chunk c = new Chunk(5 + r, 9, -64, 24);
                // 哨兵区：先铺石头，再放床两格 / 折跃门 / 箱子
                for (int x = 0; x <= 3; x++) {
                    for (int z = 0; z <= 3; z++) c.setBlock(x, SENT_Y, z, stone);
                }
                c.setBlock(1, SENT_Y, 1, bed);
                c.setBlock(1, SENT_Y, 2, bedHead);
                c.setBlock(2, SENT_Y, 2, gw);
                c.setBlock(3, SENT_Y, 3, chest);
                c.setBlockEntity(3, SENT_Y, 3, NbtMap.builder()
                    .putString("id", "minecraft:chest")
                    .putString("LootTable", "minecraft:chests/simple_dungeon")
                    .putLong("LootTableSeed", 7L)
                    .build());
                target.set(c);

                NbtMap nbt = RegistryHelper.createAnvilNbtFromChunk(c);
                target.set(null);
                Map<Integer, int[]> secs = TestChunkSaveRoundtrip.decode(nbt);
                int[] arr = secs.get(SENT_Y >> 4);
                rounds++;
                if (arr == null) { badStone++; continue; }
                int base = (SENT_Y & 15) << 8;
                String f = BlockStateHelper.getName(arr[base | (1 << 4) | 1]);
                String hd = BlockStateHelper.getName(arr[base | (2 << 4) | 1]);
                String g = BlockStateHelper.getName(arr[base | (2 << 4) | 2]);
                String ch = BlockStateHelper.getName(arr[base | (3 << 4) | 3]);
                String st = BlockStateHelper.getName(arr[base]);
                if (f == null || !f.endsWith("_bed")) badFoot++;
                if (hd == null || !hd.endsWith("_bed")) badHead++;
                if (g == null || !g.endsWith("end_gateway")) badGw++;
                if (ch == null || !ch.endsWith("chest")) badChest++;
                if (st == null || !st.endsWith("stone")) badStone++;
            }
        } finally {
            stop.set(true);
            target.set(null);
            System.setErr(realErr);
            try { writer.join(2000); } catch (InterruptedException ignored) { }
        }

        String err = cap.toString(StandardCharsets.UTF_8);
        int warns = 0, idx = 0;
        while ((idx = err.indexOf("不在 palette 中", idx)) >= 0) { warns++; idx += 5; }

        h.note("写线程共写入 " + writes.get() + " 次；保存 " + rounds + " 轮；palette 警告 "
            + warns + " 条；床 foot/head 坏 " + badFoot + "/" + badHead
            + "，折跃门坏 " + badGw + "，箱子坏 " + badChest + "，石头坏 " + badStone);
        h.expect("★★ 保存过程中不应出现任何 palette 警告（实测 " + warns + " 条）", warns == 0);
        h.expect("★★ 床 foot 每一轮都还在（坏 " + badFoot + "/" + rounds + "）", badFoot == 0);
        h.expect("★★ 床 head 每一轮都还在（坏 " + badHead + "/" + rounds + "）", badHead == 0);
        h.expect("★★ end_gateway 每一轮都还在（坏 " + badGw + "/" + rounds + "）", badGw == 0);
        h.expect("★★ 箱子每一轮都还在（坏 " + badChest + "/" + rounds + "）", badChest == 0);
        h.expect("★★ 石头底没有被吞（坏 " + badStone + "/" + rounds + "）", badStone == 0);

        FarmHarness.teardownAll();
        h.report("#174 保存调色盘竞态");
    }
}
