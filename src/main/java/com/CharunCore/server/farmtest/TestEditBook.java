package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Method;
import java.util.List;

/**
 * 协议补缺：`edit_book`(0x17) —— 书与笔写字 / 签名成书。
 *
 * <h2>为什么补</h2>
 * 这条包此前**没有分支** ⇒ 书与笔完全无法写字（写完点"完成"毫无反应），
 * 成书/签名也不可能。
 *
 * <h2>包格式（反编译 `aiw`）</h2>
 * <pre>varint slot, varint 页数, [varint len + utf8]*页数, boolean hasTitle, [varint len + utf8]</pre>
 *
 * <p>★ {@code slot} 是**热键栏索引 0..8**（原版 {@code ddl.f(i) = i >= 0 && i < 9}），
 * 另接受 40（副手）—— 本项目背包约定热键栏在 36..44，所以要 **+36**。
 *
 * <h2>原版语义（`ayi`）</h2>
 * 有 title ⇒ 换成 {@code written_book} + {@code written_book_content(title, author, 0, pages, true)}；
 * 无 title ⇒ 只写回 {@code writable_book_pages}。
 */
public final class TestEditBook {

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("协议补缺：edit_book(0x17)");

        NetworkHandler p = h.player;
        Method handlePlay = NetworkHandler.class.getDeclaredMethod("handlePlay",
            ChannelHandlerContext.class, PacketBuffer.class, int.class);
        handlePlay.setAccessible(true);
        Method writeStack = NetworkHandler.class.getDeclaredMethod(
            "writeStackWithMeta", PacketBuffer.class, int.class, int.class,
            NetworkHandler.class.getDeclaredClasses()[0]);
        // 找到内部 ItemMeta record
        Class<?> metaCls = null;
        for (Class<?> c : NetworkHandler.class.getDeclaredClasses()) {
            if (c.getSimpleName().equals("ItemMeta")) metaCls = c;
        }
        writeStack.setAccessible(true);

        int writable = BlockManager.getItemIdByName("writable_book");
        int written = BlockManager.getItemIdByName("written_book");
        h.expect("自检：writable_book / written_book 物品存在", writable > 0 && written > 0);

        // 放进热键栏第 0 格 ⇒ 内部背包下标 36
        int HOTBAR0 = 36;
        p.data.inventoryIds[HOTBAR0] = writable;
        p.data.inventoryCounts[HOTBAR0] = 1;

        // ── ① 无 title：只写页 ───────────────────────────────────────────
        send(handlePlay, p, pb -> {
            pb.writeVarInt(0);          // slot = 热键栏 0
            pb.writeVarInt(2);          // 2 页
            pb.writeString("第一页");
            pb.writeString("第二页");
            pb.writeBoolean(false);     // 无 title
        });
        h.expect("★ 无 title → 物品仍是书与笔", p.data.inventoryIds[HOTBAR0] == writable);
        h.expect("★ 页已写回（2 页）",
            p.data.inventoryPages[HOTBAR0] != null
                && p.data.inventoryPages[HOTBAR0].length == 2);
        h.expect("★ 页内容正确",
            p.data.inventoryPages[HOTBAR0][0].equals("第一页")
                && p.data.inventoryPages[HOTBAR0][1].equals("第二页"));
        h.expect("★ 未签名 → 无标题", p.data.inventoryBookTitle[HOTBAR0] == null);

        // ── ② 有 title：签名成书 ─────────────────────────────────────────
        send(handlePlay, p, pb -> {
            pb.writeVarInt(0);
            pb.writeVarInt(2);
            pb.writeString("甲");
            pb.writeString("乙");
            pb.writeBoolean(true);
            pb.writeString("我的书");
        });
        h.expect("★ 有 title → 换成 written_book", p.data.inventoryIds[HOTBAR0] == written);
        h.expect("★ 标题已记录", "我的书".equals(p.data.inventoryBookTitle[HOTBAR0]));
        h.expect("★ 作者 = 玩家名", p.username.equals(p.data.inventoryBookAuthor[HOTBAR0]));
        h.expect("★ 页仍保留", p.data.inventoryPages[HOTBAR0] != null
            && p.data.inventoryPages[HOTBAR0].length == 2);

        // ── ③ 反面对照：非法 slot ────────────────────────────────────────
        int beforeId = p.data.inventoryIds[HOTBAR0];
        String beforeTitle = p.data.inventoryBookTitle[HOTBAR0];
        send(handlePlay, p, pb -> {
            pb.writeVarInt(100);        // 越界
            pb.writeVarInt(1);
            pb.writeString("x");
            pb.writeBoolean(false);
        });
        h.expect("★ 反面对照：越界 slot 不改变任何槽位",
            p.data.inventoryIds[HOTBAR0] == beforeId
                && java.util.Objects.equals(p.data.inventoryBookTitle[HOTBAR0], beforeTitle));

        // ── ④ 反面对照：非书物品 + 无 title ──────────────────────────────
        int HOTBAR1 = 37;
        p.data.inventoryIds[HOTBAR1] = BlockManager.getItemIdByName("stone");
        p.data.inventoryCounts[HOTBAR1] = 1;
        send(handlePlay, p, pb -> {
            pb.writeVarInt(1);          // 热键栏 1
            pb.writeVarInt(1);
            pb.writeString("y");
            pb.writeBoolean(false);
        });
        h.expect("★ 反面对照：非书物品不写页",
            p.data.inventoryPages[HOTBAR1] == null);

        // ── ⑤ 组件字节往返：writeStackWithMeta 对成书应写 53 号组件 ──────
        Object meta = buildMeta(metaCls, List.of("甲", "乙"), "我的书", p.username);
        io.netty.buffer.ByteBuf buf = Unpooled.buffer();
        PacketBuffer sb = new PacketBuffer(buf);
        writeStack.invoke(p, sb, written, 1, meta);
        int count = sb.readVarInt();
        int itemId = sb.readVarInt();
        int nSet = sb.readVarInt();
        int nRemoved = sb.readVarInt();
        h.expect("★ 包体 count/itemId 正确", count == 1 && itemId == written);
        h.expect("★ DataComponentPatch 只设 1 项、移除 0 项", nSet == 1 && nRemoved == 0);
        int compId = sb.readVarInt();
        h.expect("★ 组件 id = 53（written_book_content）", compId == 53);
        // 解码 written_book_content：title(Filterable<String>) / author / generation / pages / resolved
        String title = sb.readString();
        boolean titleFiltered = sb.readByte() != 0;
        String author = sb.readString();
        int gen = sb.readVarInt();
        int nPages = sb.readVarInt();
        h.expect("★ 标题/作者/世代正确",
            "我的书".equals(title) && !titleFiltered
                && p.username.equals(author) && gen == 0);
        h.expect("★ 页数正确", nPages == 2);
        boolean pageOk = true;
        for (int i = 0; i < nPages; i++) {
            int nbtType = sb.readByte();               // 0x0A
            if (nbtType != 0x0A) { pageOk = false; break; }
            String txt = readCompoundText(sb);
            boolean hasFiltered = sb.readByte() != 0;
            if (hasFiltered) { pageOk = false; break; }
            if (!txt.equals(i == 0 ? "甲" : "乙")) pageOk = false;
        }
        h.expect("★ 每页都是 NBT Component 且文本正确（无 filtered 变体）", pageOk);
        boolean resolved = sb.readByte() != 0;
        h.expect("★ resolved = true", resolved);
        h.expect("★ 包体无多余字节", buf.readableBytes() == 0);

        h.report("协议补缺：edit_book");
    }

    /** 构造带书页的内部 ItemMeta（record 不可变，用 withBook）。 */
    private static Object buildMeta(Class<?> metaCls, List<String> pages,
                                    String title, String author) throws Exception {
        Method of = metaCls.getDeclaredMethod("of", java.util.Map.class, String.class,
            String.class, int.class, int.class, int.class, String.class, boolean.class, int.class);
        of.setAccessible(true);
        Object base = of.invoke(null, java.util.Map.of(), null, null, 0, -1, -1, null, false, 0);
        Method withBook = metaCls.getDeclaredMethod("withBook", List.class, String.class, String.class);
        withBook.setAccessible(true);
        return withBook.invoke(base, pages, title, author);
    }

    /** 读一个无名字前缀的 compound 里的 text 字段（只覆盖 TAG_String）。 */
    private static String readCompoundText(PacketBuffer in) throws Exception {
        String text = null;
        while (true) {
            int t = in.getBuffer().readUnsignedByte();
            if (t == 0) return text;                       // TAG_End
            if (t != 8) throw new java.io.IOException("unexpected NBT type " + t);
            int nameLen = in.getBuffer().readUnsignedShort();
            byte[] nb = new byte[nameLen];
            in.getBuffer().readBytes(nb);
            String name = new String(nb, java.nio.charset.StandardCharsets.UTF_8);
            int vLen = in.getBuffer().readUnsignedShort();
            byte[] vb = new byte[vLen];
            in.getBuffer().readBytes(vb);
            if ("text".equals(name)) text = new String(vb, java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private interface Writer { void write(PacketBuffer pb); }

    private static void send(Method handlePlay, NetworkHandler p, Writer w) {
        try {
            io.netty.buffer.ByteBuf buf = Unpooled.buffer();
            PacketBuffer pb = new PacketBuffer(buf);
            w.write(pb);
            handlePlay.invoke(p, null, pb, 0x17);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private TestEditBook() {}
}
