package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

/**
 * #10「服务器内 UI 全是英文，全部改成中文」。
 *
 * <p><b>根因</b>：容器/界面标题发的是**硬编码英文纯文本**组件
 * （{@code {"text":"Chest"}} / {@code "Crafting Table"} / {@code "Furnace"} …）。
 * 原版客户端只会**按自己的语言文件渲染 {@code translate} 组件**，纯文本永远不会被翻译
 * ⇒ 中文客户端看到的仍是英文。
 *
 * <p><b>修复</b>：统一改发 {@code {"translate":"container.*"}}（键名取自原版
 * {@code en_us.json}），Boss 名称改发 {@code entity.minecraft.ender_dragon}，
 * 成就公告改发 {@code chat.type.advancement.*} + {@code chat.square_brackets}。
 *
 * <p>本用例走**真实开箱路径**（{@code openCraftingTable} → 0x39 open_screen）捕获字节，
 * 断言标题是 translate 组件、且不再出现硬编码英文。
 */
public final class TestI18n {

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#10 界面标题走 translate 组件（客户端按语言渲染）");

        // ── 1. 真实路径：打开工作台 → 0x39 的标题必须是 translate ──────────
        io.netty.channel.embedded.EmbeddedChannel ch =
            new io.netty.channel.embedded.EmbeddedChannel(
                new io.netty.channel.ChannelInboundHandlerAdapter());
        try {
            Field f = NetworkHandler.class.getDeclaredField("ctx");
            f.setAccessible(true);
            f.set(h.player(), ch.pipeline().firstContext());
        } catch (Exception e) {
            throw new RuntimeException("安装 EmbeddedChannel 失败", e);
        }

        h.player().openCraftingTable();
        ch.runPendingTasks();

        String frames = drainAsText(ch);
        h.expect("★ 打开工作台发出的 0x39 标题为 translate(container.crafting)",
            frames.contains("container.crafting"));
        h.expect("★ 不再出现硬编码英文 \"Crafting Table\"",
            !frames.contains("Crafting Table"));

        // ── 2. 容器标题键与原版 en_us.json 一致（逐个核对） ────────────────
        String[][] expect = {
            {"container.chest", "Chest"},
            {"container.chestDouble", "Large Chest"},
            {"container.enderchest", "Ender Chest"},
            {"container.shulkerBox", "Shulker Box"},
            {"container.barrel", "Barrel"},
            {"container.crafting", "Crafting"},
            {"container.furnace", "Furnace"},
            {"container.blast_furnace", "Blast Furnace"},
            {"container.smoker", "Smoker"},
            {"container.hopper", "Item Hopper"},
            {"container.dispenser", "Dispenser"},
            {"container.dropper", "Dropper"},
            {"container.stonecutter", "Stonecutter"},
            {"container.grindstone_title", "Repair & Disenchant"},
            {"container.upgrade", "Upgrade Gear"},
        };
        StringBuilder bad = new StringBuilder();
        for (String[] e : expect) {
            org.cloudburstmc.nbt.NbtMap comp = NetworkHandler.containerTitle(e[0]);
            Object tr = comp.get("translate");
            Object tx = comp.get("text");
            if (!e[0].equals(tr) || tx != null) bad.append(e[0]).append(" ");
        }
        h.expect("★ 15 个容器标题全部为 {translate: key} 且无 text 字段"
                + (bad.length() > 0 ? "（异常: " + bad + "）" : ""), bad.length() == 0);

        // ── 3. 源码层面：不得再残留硬编码容器标题英文 ──────────────────────
        // ★ 路径坑：`rt.sh` 会 `cd .farmtest-wd`，相对路径读不到文件 → 空串 → 断言恒真（假绿灯）。
        //   两个候选路径都试，并且**先断言确实读到了内容**。
        String src = readSource("../src/main/java/com/CharunCore/server/network/NetworkHandler.java");
        if (src.isEmpty()) {
            src = readSource("src/main/java/com/CharunCore/server/network/NetworkHandler.java");
        }
        h.expect("源码扫描前置：确实读到了 NetworkHandler.java（" + src.length() + " 字节）",
            src.length() > 1000);
        String[] banned = {"\"Crafting Table\"", "\"Ender Chest\"", "\"Shulker Box\"",
            "\"Barrel\"", "\"Blast Furnace\"", "\"Smoker\"", "\"Item Hopper\"",
            "\"Dispenser\"", "\"Dropper\"", "\"Stonecutter\"", "\"Grindstone\"",
            "\"Smithing Table\""};
        StringBuilder left = new StringBuilder();
        for (String b : banned) if (src.contains(b)) left.append(b).append(" ");
        h.expect("★ NetworkHandler 内不再有硬编码容器标题英文"
                + (left.length() > 0 ? "（残留: " + left + "）" : ""), left.length() == 0);

        FarmHarness.teardownAll();
        h.report("#10 界面标题本地化");
    }

    private static String drainAsText(io.netty.channel.embedded.EmbeddedChannel ch) {
        StringBuilder sb = new StringBuilder();
        Object m;
        while ((m = ch.readOutbound()) != null) {
            if (m instanceof io.netty.buffer.ByteBuf b) {
                byte[] all = new byte[b.readableBytes()];
                b.getBytes(b.readerIndex(), all);
                sb.append(new String(all, StandardCharsets.UTF_8));
                b.release();
            }
        }
        return sb.toString();
    }

    private static String readSource(String path) {
        try {
            return new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(path)),
                StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private TestI18n() {}
}
