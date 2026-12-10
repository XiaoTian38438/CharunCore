package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.ItemEntity;
import com.CharunCore.server.world.entity.ItemFrameEntity;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 物品展示框组件全链路（修复 `ItemFrameEntity` 只有 id+count 的缺口）。
 *
 * <h2>背景</h2>
 * 展示框原来**完全不跟踪物品组件**：
 * <ul>
 *   <li>右键放入附魔书/成书/改名物品 ⇒ 客户端只收到裸物品（无光效/无名字/无页内容）；</li>
 *   <li>空手取出/左键打掉 ⇒ 掉落物褪成白板书；</li>
 *   <li>实体 NBT 持久化只存 id+count ⇒ 区块重载后全部变白板。</li>
 * </ul>
 *
 * <p>本用例覆盖：放入(0x19 真实交互) → 元数据字节级(0x61 索引 9) → 旋转 →
 * 取出/打掉掉落带组件 → 实体 NBT 区块往返 → fixed 框不可改动(反面)。
 */
public final class TestItemFrameComponents {

    private static FarmHarness h;
    private static NetworkHandler p;

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("物品展示框组件: 放入/元数据/取出/落盘");
        p = h.player;
        h.buildArena(16, 8, "stone");

        int book = BlockManager.getItemIdByName("enchanted_book");
        int frameItem = BlockManager.getItemIdByName("item_frame");
        h.expect("自检: enchanted_book / item_frame 物品存在", book > 0 && frameItem > 0);

        sectionA(book);
        sectionB(book);
        sectionC(book);
        sectionD(book);
        sectionE(book);
        sectionG(book);
        sectionF(frameItem);

        FarmHarness.teardownAll();
        h.report("展示框组件 ItemFrameComponents");
    }

    // ── §A 放入带组件物品(0x19 真实交互) ───────────────────────────────
    private static void sectionA(int book) {
        // 手持: 附魔书 + 自定义名(模拟从铁砧/背包拿出的带组件物品)
        int HOT = 36;
        p.data.inventoryIds[HOT] = book;
        p.data.inventoryCounts[HOT] = 1;
        p.data.inventoryEnchants[HOT] = new java.util.HashMap<>(Map.of(
            BlockManager.getEnchantId("sharpness"), 3));
        p.data.inventoryCustomName[HOT] = "框中之书";

        ItemFrameEntity frame = spawnFrame(3);
        FarmHarness.interactEntity(p, frame.id, false);   // 右键放入

        h.expect("★ 框内收到 enchanted_book", frame.itemId == book && frame.itemCount == 1);
        h.expect("★ 框内保留自定义名", "框中之书".equals(frame.itemCustomName));
        h.expect("★ 框内保留附魔",
            frame.itemEnchants != null
                && Integer.valueOf(3).equals(frame.itemEnchants.get(BlockManager.getEnchantId("sharpness"))));
        h.expect("★ 生存模式放入后手持数 -1", p.data.inventoryCounts[HOT] == 0);
    }

    // ── §B 旋转: 同类物品右键 → 旋转 +1 ───────────────────────────────
    private static void sectionB(int book) {
        ItemFrameEntity frame = null;
        for (var e : EntityManager.getEntities().values()) {
            if (e instanceof ItemFrameEntity f && f.itemId == book) frame = f;
        }
        h.expect("自检: 找到展示框", frame != null);
        if (frame == null) return;
        p.data.inventoryIds[36] = book;
        p.data.inventoryCounts[36] = 1;
        FarmHarness.interactEntity(p, frame.id, false);
        h.expect("★ 同类物品右键 → 旋转 +1", frame.frameRotation == 1);
        h.expect("★ 旋转不替换框内物品", frame.itemId == book);
    }

    // ── §C 元数据字节级: sendSpawn 的 DATA_ITEM(索引 9) 必须带组件 ─────
    private static void sectionC(int book) throws Exception {
        ItemFrameEntity frame = null;
        for (var e : EntityManager.getEntities().values()) {
            if (e instanceof ItemFrameEntity f && f.itemId == book) frame = f;
        }
        h.expect("自检: 找到带书展示框", frame != null);
        if (frame == null) return;

        EmbeddedChannel ch = new EmbeddedChannel(new io.netty.channel.ChannelInboundHandlerAdapter());
        p.ctx = ch.pipeline().firstContext();
        p.currentDim = DimensionType.OVERWORLD;
        drain(ch);
        syncSpawn();
        Frame meta = null;
        for (Frame f : drain(ch)) if (f.id == 0x61) meta = f;
        h.expect("自检: 发出 0x61 元数据包", meta != null);
        if (meta == null) { p.ctx = null; return; }

        PacketBuffer in = new PacketBuffer(Unpooled.wrappedBuffer(meta.body));
        int eid = in.readVarInt();
        int idx = in.getBuffer().readUnsignedByte();
        int type = in.readVarInt();
        h.expect("★ DATA_ITEM 索引=9(索引 8 是 DATA_DIRECTION, 写错客户端断线)", idx == 9 && type == 7);
        h.expect("★ eid 正确", eid == frame.id);
        int cnt = in.readVarInt();
        int iid = in.readVarInt();
        int nSet = in.readVarInt();
        int nRemoved = in.readVarInt();
        h.expect("★ count/itemId 正确", cnt == 1 && iid == book);
        h.expect("★ 恰好 2 个组件(custom_name + enchantments)、0 移除", nSet == 2 && nRemoved == 0);
        int comp1 = in.readVarInt();
        h.expect("★ 第一个组件 = 6(custom_name)", comp1 == 6);
        if (in.readByte() != 0x0A) { h.expect("★ custom_name 是匿名 NBT", false); return; }
        String name = readCompoundText(in);
        h.expect("★ 自定义名内容正确", "框中之书".equals(name));
        int comp2 = in.readVarInt();
        // ★ 附魔书的附魔走 stored_enchantments(41), 普通物品才是 enchantments(13)
        h.expect("★ 第二个组件 = 41(stored_enchantments, 附魔书)", comp2 == 41);
        int enchSize = in.readVarInt();
        int enchId = in.readVarInt();
        int enchLvl = in.readVarInt();
        h.expect("★ 附魔条目正确(sharpness 3)",
            enchSize == 1 && enchId == BlockManager.getEnchantId("sharpness") && enchLvl == 3);
        int rotIdx = in.getBuffer().readUnsignedByte();
        int rotType = in.readVarInt();
        int rotVal = in.readVarInt();
        h.expect("★ DATA_ROTATION 索引=10/类型=1/值=1", rotIdx == 10 && rotType == 1 && rotVal == 1);
        h.expect("★ 元数据以 0xFF 结尾且无多余字节",
            (in.readByte() & 0xFF) == 0xFF && meta.body.length == in.getBuffer().readerIndex());
        p.ctx = null;
    }

    // ── §D 空手取出: 掉落物带组件 ──────────────────────────────────────
    private static void sectionD(int book) {
        p.data.inventoryIds[36] = 0;
        p.data.inventoryCounts[36] = 0;
        ItemFrameEntity frame = null;
        for (var e : EntityManager.getEntities().values()) {
            if (e instanceof ItemFrameEntity f && f.itemId == book) frame = f;
        }
        h.expect("自检: 框内仍有书", frame != null);
        if (frame == null) return;
        FarmHarness.interactEntity(p, frame.id, false);   // 空手 ⇒ 取出

        h.expect("★ 取出后框内清空", frame.itemId == 0 && frame.itemCount == 0);
        h.expect("★ 取出后框内组件清空",
            frame.itemCustomName == null && frame.itemEnchants == null);
        ItemEntity drop = null;
        for (ItemEntity it : h.items()) if (it.itemId == book) drop = it;
        h.expect("★ 取出生成掉落物", drop != null);
        if (drop != null) {
            h.expect("★ 取出物保留自定义名", "框中之书".equals(drop.itemCustomName));
            h.expect("★ 取出物保留附魔",
                drop.itemEnchants != null
                    && Integer.valueOf(3).equals(drop.itemEnchants.get(BlockManager.getEnchantId("sharpness"))));
        }
    }

    // ── §E 左键打掉: dropWithFrame 带组件 + 框自身掉落 ─────────────────
    private static void sectionE(int book) throws Exception {
        ItemFrameEntity frame = null;
        for (var e : EntityManager.getEntities().values()) {
            if (e instanceof ItemFrameEntity f && f.itemId == 0) frame = f;   // §D 取空的那个
        }
        if (frame == null) {
            for (var e : EntityManager.getEntities().values()) {
                if (e instanceof ItemFrameEntity f) frame = f;
            }
        }
        h.expect("自检: 找到展示框", frame != null);
        if (frame == null) return;
        // 重新放入一本带组件的书
        frame.setItem(book, 1, NetworkHandler.ItemMeta.of(
            new java.util.HashMap<>(Map.of(BlockManager.getEnchantId("sharpness"), 5)),
            null, "将掉之书", 0, -1, -1));
        // 清掉 §D 取出时留下的掉落物, 否则后面按 itemId 匹配会张冠李戴
        for (ItemEntity it : new ArrayList<>(h.items())) EntityManager.removeEntity(it.id);
        int before = h.items().size();

        // 左键攻击(type=1): 连同内含物品一起打掉
        Method handlePlay = NetworkHandler.class.getDeclaredMethod("handlePlay",
            ChannelHandlerContext.class, PacketBuffer.class, int.class);
        handlePlay.setAccessible(true);
        ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        pb.writeVarInt(frame.id);
        pb.writeVarInt(1);          // type = ATTACK
        pb.writeBoolean(false);     // secondary
        handlePlay.invoke(p, null, pb, 0x19);

        h.expect("★ 攻击后展示框被移除",
            EntityManager.getEntities().get(frame.id) == null);
        int frameItemId = BlockManager.getItemIdByName("item_frame");
        boolean bookDropped = false, frameDropped = false;
        String droppedName = null;
        for (ItemEntity it : h.items()) {
            if (it.itemId == book) { bookDropped = true; droppedName = it.itemCustomName; }
            if (it.itemId == frameItemId) frameDropped = true;
        }
        h.expect("★ 框内物品掉出且带自定义名", bookDropped && "将掉之书".equals(droppedName));
        h.expect("★ 展示框自身也掉落", frameDropped);
        h.note("打掉前掉落物数 " + before + " → 后 " + h.items().size());
    }

    // ── §F 实体 NBT(区块序列化)往返: 展示框组件重载不丢 ───────────────
    private static void sectionF(int frameItem) {
        EntityManager.clearAll();
        int written = BlockManager.getItemIdByName("written_book");
        ItemFrameEntity f = new ItemFrameEntity(EntityManager.allocateId(), 0.5, 200.5, 0.5, 3);
        f.dim = DimensionType.OVERWORLD;
        f.frameRotation = 5;
        f.setItem(written, 1, NetworkHandler.ItemMeta.of(null, null, null, 0, -1, -1)
            .withBook(java.util.List.of("框内甲页", "框内乙页"), "框内之书", "框内作者"));
        EntityManager.addEntity(f);

        List<org.cloudburstmc.nbt.NbtMap> ser =
            EntityManager.serializeEntitiesInChunk(DimensionType.OVERWORLD, 0, 0);
        h.expect("自检: 区块 (0,0) 序列化出 1 个实体", ser.size() == 1);
        if (ser.isEmpty()) return;
        org.cloudburstmc.nbt.NbtMap itemTag = ser.get(0).getCompound("Item");
        org.cloudburstmc.nbt.NbtMap comps = itemTag.getCompound("components");
        h.expect("★ 序列化 NBT 含书页列表",
            comps.getList("book_pages", org.cloudburstmc.nbt.NbtType.STRING) != null
                && comps.containsKey("book_title"));

        EntityManager.clearAll();
        org.cloudburstmc.nbt.NbtMap chunkNbt = org.cloudburstmc.nbt.NbtMap.builder()
            .putList("entities", org.cloudburstmc.nbt.NbtType.COMPOUND, ser).build();
        int n = EntityManager.restoreEntitiesFromNbt(DimensionType.OVERWORLD, chunkNbt);
        h.expect("自检: 从 NBT 恢复 1 个实体", n == 1);
        ItemFrameEntity back = null;
        for (var e : EntityManager.getEntities().values()) {
            if (e instanceof ItemFrameEntity bf) back = bf;
        }
        h.expect("自检: 恢复出展示框", back != null);
        if (back == null) return;
        h.expect("★ 往返: 框内物品/数量/朝向/旋转保留",
            back.itemId == written && back.itemCount == 1
                && back.facing == 3 && back.frameRotation == 5);
        h.expect("★ 往返: 书页保留",
            back.itemPages != null && back.itemPages.length == 2
                && "框内甲页".equals(back.itemPages[0])
                && "框内乙页".equals(back.itemPages[1]));
        h.expect("★ 往返: 书名/作者保留",
            "框内之书".equals(back.itemBookTitle)
                && "框内作者".equals(back.itemBookAuthor));
        h.expect("★ 反面: 空框不写 Item 标签(恢复后 itemId=0)",
            new ItemFrameEntity(EntityManager.allocateId(), 8.5, 200.5, 8.5, 2).itemId == 0);
    }

    // ── §G 反面: fixed 框(地图房)不可改动 ──────────────────────────────
    private static void sectionG(int book) {
        ItemFrameEntity fixedFrame = spawnFrame(2);
        fixedFrame.fixed = true;
        fixedFrame.setItem(book, 1, null);
        p.data.inventoryIds[36] = book;
        p.data.inventoryCounts[36] = 1;
        FarmHarness.interactEntity(p, fixedFrame.id, false);
        h.expect("★ 反面: fixed 框放入被拒(仍是原样 1 本)",
            fixedFrame.itemId == book && fixedFrame.itemCount == 1);
        p.data.inventoryIds[36] = 0;
        p.data.inventoryCounts[36] = 0;
        FarmHarness.interactEntity(p, fixedFrame.id, false);
        h.expect("★ 反面: fixed 框取出被拒", fixedFrame.itemId == book);
    }

    // ── 辅助 ──────────────────────────────────────────────────────────────

    private static ItemFrameEntity spawnFrame(int facing) {
        ItemFrameEntity f = new ItemFrameEntity(EntityManager.allocateId(), 0.5, 201.0, 0.5, facing);
        f.dim = DimensionType.OVERWORLD;
        EntityManager.addEntity(f);
        return f;
    }

    /** 驱动一次实体跟踪同步(私有 syncTracking): 走真实 sendSpawn 路径。 */
    private static void syncSpawn() throws Exception {
        Method sync = EntityManager.class.getDeclaredMethod("syncTracking");
        sync.setAccessible(true);
        sync.invoke(null);
    }

    private record Frame(int id, byte[] body) {}

    private static List<Frame> drain(EmbeddedChannel ch) {
        List<Frame> out = new ArrayList<>();
        Object msg;
        while ((msg = ch.readOutbound()) != null) {
            if (msg instanceof ByteBuf b) {
                byte[] all = new byte[b.readableBytes()];
                b.getBytes(b.readerIndex(), all);
                int[] pos = {0};
                readVarInt(all, pos);
                int id = readVarInt(all, pos);
                byte[] body = new byte[all.length - pos[0]];
                System.arraycopy(all, pos[0], body, 0, body.length);
                out.add(new Frame(id, body));
                b.release();
            }
        }
        return out;
    }

    private static int readVarInt(byte[] b, int[] pos) {
        int value = 0, size = 0;
        while (true) {
            byte cur = b[pos[0]++];
            value |= (cur & 0x7F) << (size++ * 7);
            if (size > 5) throw new IllegalStateException("VarInt 过长");
            if ((cur & 0x80) != 0x80) return value;
        }
    }

    /** 读一个匿名 compound 里的 text 字段(只覆盖 TAG_String)。 */
    private static String readCompoundText(PacketBuffer in) {
        String text = null;
        while (true) {
            int t = in.getBuffer().readUnsignedByte();
            if (t == 0) return text;
            if (t != 8) throw new IllegalStateException("unexpected NBT type " + t);
            int nameLen = in.getBuffer().readUnsignedShort();
            byte[] nb = new byte[nameLen];
            in.getBuffer().readBytes(nb);
            int vLen = in.getBuffer().readUnsignedShort();
            byte[] vb = new byte[vLen];
            in.getBuffer().readBytes(vb);
            if ("text".equals(new String(nb, java.nio.charset.StandardCharsets.UTF_8))) {
                text = new String(vb, java.nio.charset.StandardCharsets.UTF_8);
            }
        }
    }

    private TestItemFrameComponents() {}
}
