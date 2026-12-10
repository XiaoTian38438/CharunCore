package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.PlayerDataManager;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.ItemEntity;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 书页全链路流转(edit_book 后续修复)。
 *
 * <h2>背景</h2>
 * edit_book(0x17) 落地后, 书页只在<b>玩家背包与光标</b>之间完整流转;
 * 放进箱子/末影箱、掉在地上、关窗退回、区块卸载重载、玩家下线重进,
 * 页内容全部丢失(签名成书被褪成白板书)。本用例把整条链一次堵死:
 *
 * <ol>
 *   <li>签名成书(0x17 真实包) → <b>放入箱子/取出</b>(0x11 真实点击);</li>
 *   <li><b>铁砧关窗退回</b>(0x12): 放在铁砧里的书退回背包时页不丢;</li>
 *   <li><b>丢弃 → 掉落物 → 拾取</b>(0x11 slot=-999 真实包 + tick);</li>
 *   <li><b>箱子 BE 刷盘/清内存/重载</b>往返;</li>
 *   <li><b>玩家 .dat</b> 存档往返(修复 BookPages 只读不写);</li>
 *   <li><b>实体 NBT</b>(区块序列化)往返;</li>
 *   <li><b>字节级</b>: 掉落物元数据 DATA_ITEM 必须带组件 52/53;</li>
 *   <li>并堆防护: 带书页/lore 的掉落物不得互相合并。</li>
 * </ol>
 */
public final class TestBookFlow {

    private static Method handlePlay;
    private static NetworkHandler p;
    private static FarmHarness h;

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("书页全链路: 箱子/铁砧/掉落/落盘/元数据");
        p = h.player;
        handlePlay = NetworkHandler.class.getDeclaredMethod("handlePlay",
            ChannelHandlerContext.class, PacketBuffer.class, int.class);
        handlePlay.setAccessible(true);

        int writable = BlockManager.getItemIdByName("writable_book");
        int written = BlockManager.getItemIdByName("written_book");
        h.expect("自检: writable_book / written_book 物品存在", writable > 0 && written > 0);

        sectionA(writable, written);
        sectionB(written);
        sectionC(written);
        sectionD(writable, written);
        sectionE(written);
        sectionF(writable, written);
        sectionG(written);
        sectionH(written);
        sectionI(written);

        FarmHarness.teardownAll();
        h.report("书页全链路 BookFlow");
    }

    // ── §A 签名成书基线(0x17 真实包) ────────────────────────────────────
    private static void sectionA(int writable, int written) throws Exception {
        int HOT0 = 36;
        p.data.inventoryIds[HOT0] = writable;
        p.data.inventoryCounts[HOT0] = 1;
        send(0x17, pb -> {
            pb.writeVarInt(0);          // 热键栏 0
            pb.writeVarInt(2);
            pb.writeString("甲页");
            pb.writeString("乙页");
            pb.writeBoolean(true);      // 有 title ⇒ 签名
            pb.writeString("签名书");
        });
        h.expect("★ 有 title → 换成 written_book", p.data.inventoryIds[HOT0] == written);
        h.expect("★ 页就位(2 页)",
            p.data.inventoryPages[HOT0] != null && p.data.inventoryPages[HOT0].length == 2);
        h.expect("★ 页内容正确",
            "甲页".equals(p.data.inventoryPages[HOT0][0])
                && "乙页".equals(p.data.inventoryPages[HOT0][1]));
        h.expect("★ 标题/作者就位",
            "签名书".equals(p.data.inventoryBookTitle[HOT0])
                && p.username.equals(p.data.inventoryBookAuthor[HOT0]));
    }

    // ── §B 放入箱子/取出(0x11 真实点击) ─────────────────────────────────
    private static void sectionB(int written) throws Exception {
        h.buildArena(16, 8, "stone");
        h.set(0, 200, 0, "chest");
        ContainerStore.Pos chestPos = new ContainerStore.Pos(DimensionType.OVERWORLD, 0, 200, 0);
        ContainerStore.chest(chestPos); // 确保数据存在
        registerWindow("openChests", 70, chestPos);
        ContainerStore.ChestData cd = ContainerStore.chest(chestPos);

        // 玩家热键栏 36 ⇔  chest 窗口槽 54; 玩家主背包 9 ⇔ 窗口槽 27
        click(70, 54, 0);    // 拿起书(→ 光标)
        click(70, 0, 0);     // 放进箱子槽 0
        h.expect("★ 箱子槽 0 收到 written_book",
            cd.slots[0] == written && cd.slots[1] == 1);
        h.expect("★ 箱子 SlotMeta 书页就位(2 页)",
            cd.meta.slotPages[0] != null && cd.meta.slotPages[0].length == 2
                && "甲页".equals(cd.meta.slotPages[0][0])
                && "乙页".equals(cd.meta.slotPages[0][1]));
        h.expect("★ 箱子 SlotMeta 书名/作者就位",
            "签名书".equals(cd.meta.slotBookTitle[0])
                && p.username.equals(cd.meta.slotBookAuthor[0]));
        h.expect("★ 反面对照: 空槽 1 无书字段",
            cd.meta.slotPages[1] == null && cd.meta.slotBookTitle[1] == null);

        click(70, 0, 0);     // 从箱子拿起(→ 光标, readSlotMeta→loadCarriedFrom)
        click(70, 27, 0);    // 放回玩家主背包槽 9
        h.expect("★ 取出后玩家槽 9 物品正确",
            p.data.inventoryIds[9] == written && p.data.inventoryCounts[9] == 1);
        h.expect("★ 取出后玩家槽 9 书页不丢",
            p.data.inventoryPages[9] != null && p.data.inventoryPages[9].length == 2
                && "甲页".equals(p.data.inventoryPages[9][0])
                && "乙页".equals(p.data.inventoryPages[9][1]));
        h.expect("★ 取出后书名/作者不丢",
            "签名书".equals(p.data.inventoryBookTitle[9])
                && p.username.equals(p.data.inventoryBookAuthor[9]));
    }

    // ── §C 铁砧关窗退回(0x12): 放在铁砧里的书退回背包时页不丢 ──────────
    private static void sectionC(int written) throws Exception {
        ContainerStore.Pos anvilPos = new ContainerStore.Pos(DimensionType.OVERWORLD, 2, 200, 0);
        ContainerStore.anvil(anvilPos);
        registerWindow("openAnvil", 71, anvilPos);

        // 铁砧窗口: 槽 3 ⇔ 玩家主背包 9
        click(71, 3, 0);     // 从玩家槽 9 拿起书
        click(71, 0, 0);     // 放进铁砧左槽
        ContainerStore.AnvilData ad = ContainerStore.anvil(anvilPos);
        h.expect("自检: 铁砧左槽收到书", ad.slots[0] == written && ad.slots[1] == 1);
        h.expect("★ 铁砧 AnvilData 书页就位",
            ad.leftPages != null && ad.leftPages.length == 2
                && "签名书".equals(ad.leftBookTitle));

        // 关窗(0x12): 铁砧输入槽物品退回背包
        send(0x12, pb -> pb.writeByte(71));   // ★ close_window 的 windowId 是 signed byte
        boolean found = false;
        for (int i = 0; i < 46 && !found; i++) {
            found = p.data.inventoryIds[i] == written
                && p.data.inventoryPages[i] != null
                && "签名书".equals(p.data.inventoryBookTitle[i])
                && p.username.equals(p.data.inventoryBookAuthor[i]);
        }
        h.expect("★ 关窗后退回背包的书页/书名/作者不丢", found);
    }

    // ── §D 丢弃 → 掉落物 → 拾取(0x11 slot=-999 真实包 + tick) ───────────
    private static void sectionD(int writable, int written) throws Exception {
        // 一本新书(热键栏 4 ⇒ 玩家槽 40), 签名成书
        p.data.inventoryIds[40] = writable;
        p.data.inventoryCounts[40] = 1;
        send(0x17, pb -> {
            pb.writeVarInt(4);
            pb.writeVarInt(1);
            pb.writeString("掉落页");
            pb.writeBoolean(true);
            pb.writeString("掉落书");
        });
        h.expect("自检: 热键栏 4 签名成书",
            p.data.inventoryIds[40] == written
                && "掉落书".equals(p.data.inventoryBookTitle[40]));

        click(0, 40, 0);     // 从背包拿起(窗口 0 槽 = 玩家槽)
        // 丢出(slot=-999, 左键 = 丢整组; 携带者为刚拿起的书)
        send(0x11, pb -> {
            pb.writeVarInt(0);          // windowId
            pb.writeVarInt(0);          // stateId
            pb.writeShort(-999);        // 窗口外
            pb.writeByte(0);            // button 0 = 左键
            pb.writeVarInt(0);          // clickType 0 = PICKUP
            pb.writeVarInt(0);          // 无 changed slots
            pb.writeByte(0);            // 光标 HashedStack = 空
        });

        ItemEntity drop = null;
        for (ItemEntity it : h.items()) {
            if (it.itemId == written && it.count == 1) drop = it;
        }
        h.expect("★ 掉落物实体已生成", drop != null);
        if (drop != null) {
            h.expect("★ 掉落物携带书页",
                drop.itemPages != null && drop.itemPages.length == 1
                    && "掉落页".equals(drop.itemPages[0]));
            h.expect("★ 掉落物携带书名/作者",
                "掉落书".equals(drop.itemBookTitle)
                    && p.username.equals(drop.itemBookAuthor));
        }

        // tick 过 pickupDelay(40); 抛出速度 vz=0.3 会把物品推离拾取半径,
        // 再把玩家移到物品处(等价于"走过去捡"), tick 数帧触发真实拾取判定
        h.tick(70);
        ItemEntity rest = null;
        for (ItemEntity it2 : h.items()) {
            if (it2.itemId == written && it2.count == 1) rest = it2;
        }
        if (rest != null) {
            p.x = rest.x; p.y = rest.y; p.z = rest.z;
            h.tick(5);
        }
        boolean picked = false;
        for (int i = 0; i < 46 && !picked; i++) {
            picked = p.data.inventoryIds[i] == written
                && p.data.inventoryPages[i] != null
                && p.data.inventoryPages[i].length == 1
                && "掉落页".equals(p.data.inventoryPages[i][0])
                && "掉落书".equals(p.data.inventoryBookTitle[i]);
        }
        h.expect("★ 拾取后背包中书页/书名保留", picked);
    }

    // ── §E 箱子 BE 刷盘/清内存/重载往返 ─────────────────────────────────
    private static void sectionE(int written) {
        h.set(5, 200, 0, "chest");
        ContainerStore.Pos pos = new ContainerStore.Pos(DimensionType.OVERWORLD, 5, 200, 0);
        ContainerStore.ChestData d = ContainerStore.chest(pos);
        d.setChestSlot(0, written, 1, 0, null, null, null, null, false, 0,
            new String[]{"存档页一", "存档页二"}, "存档书", "存档作者");
        h.expect("写入后 meta 就位",
            d.meta.slotPages[0] != null && d.meta.slotPages[0].length == 2
                && "存档书".equals(d.meta.slotBookTitle[0]));

        ContainerStore.flushDirtyContainers();
        ContainerStore.clearAll();
        ContainerStore.ChestData r = ContainerStore.chest(pos);
        h.expect("★ 重载后槽 0 物品/数量正确",
            r.slots[0] == written && r.slots[1] == 1);
        h.expect("★ 重载后书页保留",
            r.meta.slotPages[0] != null && r.meta.slotPages[0].length == 2
                && "存档页一".equals(r.meta.slotPages[0][0])
                && "存档页二".equals(r.meta.slotPages[0][1]));
        h.expect("★ 重载后书名/作者保留",
            "存档书".equals(r.meta.slotBookTitle[0])
                && "存档作者".equals(r.meta.slotBookAuthor[0]));
        h.expect("★ 反面对照: 空槽 1 无书字段",
            r.meta.slotPages[1] == null && r.meta.slotBookTitle[1] == null);
    }

    // ── §F 玩家 .dat 存档往返(修复 BookPages 只读不写) ──────────────────
    private static void sectionF(int writable, int written) throws Exception {
        PlayerDataManager.init(); // items.json → ITEM_NAME_TO_ID(load 读取侧需要)
        // 热键栏 5 ⇒ 玩家槽 41, 再签一本
        p.data.inventoryIds[41] = writable;
        p.data.inventoryCounts[41] = 1;
        send(0x17, pb -> {
            pb.writeVarInt(5);
            pb.writeVarInt(2);
            pb.writeString("存档A");
            pb.writeString("存档B");
            pb.writeBoolean(true);
            pb.writeString("下线书");
        });
        h.expect("自检: 热键栏 5 签名成书",
            p.data.inventoryIds[41] == written
                && "下线书".equals(p.data.inventoryBookTitle[41]));

        PlayerDataManager.save(p.uuid, p.data);
        com.CharunCore.server.world.PlayerData loaded = PlayerDataManager.load(p.uuid);
        h.expect("自检: .dat 可读回", loaded != null);
        if (loaded == null) return;
        h.expect("★ .dat 往返: 槽 41 物品正确",
            loaded.inventoryIds[41] == written && loaded.inventoryCounts[41] == 1);
        h.expect("★ .dat 往返: 书页保留",
            loaded.inventoryPages[41] != null && loaded.inventoryPages[41].length == 2
                && "存档A".equals(loaded.inventoryPages[41][0])
                && "存档B".equals(loaded.inventoryPages[41][1]));
        h.expect("★ .dat 往返: 书名/作者保留",
            "下线书".equals(loaded.inventoryBookTitle[41])
                && p.username.equals(loaded.inventoryBookAuthor[41]));
    }

    // ── §G 实体 NBT(区块序列化)往返 ─────────────────────────────────────
    private static void sectionG(int written) {
        EntityManager.clearAll();
        ItemEntity it = new ItemEntity(EntityManager.allocateId(), 0.5, 200.5, 0.5, written, 1);
        it.dim = DimensionType.OVERWORLD;
        it.itemPages = new String[]{"区块页一", "区块页二"};
        it.itemBookTitle = "区块书";
        it.itemBookAuthor = "区块作者";
        it.itemLore = "第一行\n第二行";
        it.itemGlint = 1;
        EntityManager.addEntity(it);

        List<org.cloudburstmc.nbt.NbtMap> ser =
            EntityManager.serializeEntitiesInChunk(DimensionType.OVERWORLD, 0, 0);
        h.expect("自检: 区块 (0,0) 序列化出 1 个实体", ser.size() == 1);
        if (ser.isEmpty()) return;
        org.cloudburstmc.nbt.NbtMap itemTag = ser.get(0).getCompound("Item");
        h.expect("★ 序列化 NBT 含书页列表",
            itemTag.getCompound("components").getList("book_pages",
                org.cloudburstmc.nbt.NbtType.STRING) != null);

        EntityManager.clearAll();
        org.cloudburstmc.nbt.NbtMap chunkNbt = org.cloudburstmc.nbt.NbtMap.builder()
            .putList("entities", org.cloudburstmc.nbt.NbtType.COMPOUND, ser).build();
        int n = EntityManager.restoreEntitiesFromNbt(DimensionType.OVERWORLD, chunkNbt);
        h.expect("自检: 从 NBT 恢复 1 个实体", n == 1);
        ItemEntity back = null;
        for (var e : EntityManager.getEntities().values()) {
            if (e instanceof ItemEntity ie && ie.itemId == written) back = ie;
        }
        h.expect("自检: 恢复出掉落物实体", back != null);
        if (back == null) return;
        h.expect("★ 实体 NBT 往返: 书页保留",
            back.itemPages != null && back.itemPages.length == 2
                && "区块页一".equals(back.itemPages[0])
                && "区块页二".equals(back.itemPages[1]));
        h.expect("★ 实体 NBT 往返: 书名/作者保留",
            "区块书".equals(back.itemBookTitle)
                && "区块作者".equals(back.itemBookAuthor));
        h.expect("★ 实体 NBT 往返: lore/发光保留(同类漏拷)",
            "第一行\n第二行".equals(back.itemLore) && back.itemGlint == 1);
    }

    // ── §H 字节级: 掉落物 DATA_ITEM 元数据必须带组件 52/53 ──────────────
    private static void sectionH(int written) throws Exception {
        EntityManager.clearAll();
        EmbeddedChannel ch = new EmbeddedChannel(new io.netty.channel.ChannelInboundHandlerAdapter());
        p.ctx = ch.pipeline().firstContext();
        p.currentDim = DimensionType.OVERWORLD;

        // 成书(有标题) ⇒ 组件 53
        ItemEntity signed = new ItemEntity(EntityManager.allocateId(), 0.5, 200.5, 0.5, written, 1);
        signed.dim = DimensionType.OVERWORLD;
        signed.itemPages = new String[]{"元数据甲", "元数据乙"};
        signed.itemBookTitle = "元数据书";
        signed.itemBookAuthor = p.username;
        EntityManager.addEntity(signed);
        drain(ch);
        syncSpawn();   // 走真实生成路径: sendSpawn(0x01) + DATA_ITEM 元数据(0x61)
        List<Frame> frames = drain(ch);
        Frame meta = null;
        for (Frame f : frames) if (f.id == 0x61) meta = f;
        h.expect("自检: 发出 0x61 元数据包", meta != null);
        if (meta != null) {
            PacketBuffer in = new PacketBuffer(Unpooled.wrappedBuffer(meta.body));
            int eid = in.readVarInt();
            int idx = in.getBuffer().readUnsignedByte();
            int type = in.readVarInt();
            h.expect("★ DATA_ITEM 索引=8 / 类型=7(ItemStack)", idx == 8 && type == 7);
            int cnt = in.readVarInt();
            int iid = in.readVarInt();
            int nSet = in.readVarInt();
            int nRemoved = in.readVarInt();
            h.expect("★ count/itemId 正确", cnt == 1 && iid == written && eid == signed.id);
            h.expect("★ 恰好 1 个组件、0 移除", nSet == 1 && nRemoved == 0);
            int compId = in.readVarInt();
            h.expect("★ 组件 id = 53(written_book_content)", compId == 53);
            String title = in.readString();
            boolean titleFiltered = in.readByte() != 0;
            String author = in.readString();
            int gen = in.readVarInt();
            int nPages = in.readVarInt();
            h.expect("★ 标题/作者/世代正确",
                "元数据书".equals(title) && !titleFiltered
                    && p.username.equals(author) && gen == 0);
            h.expect("★ 页数正确(2)", nPages == 2);
            boolean pageOk = true;
            for (int i = 0; i < nPages; i++) {
                if (in.readByte() != 0x0A) { pageOk = false; break; }
                String txt = readCompoundText(in);
                if (in.readByte() != 0) { pageOk = false; break; }  // 无 filtered 变体
                if (!txt.equals(i == 0 ? "元数据甲" : "元数据乙")) pageOk = false;
            }
            h.expect("★ 每页都是 NBT Component 且文本正确", pageOk);
            h.expect("★ resolved = true", in.readByte() != 0);
            // ★ readByte() 返回有符号字节: 0xFF = -1, 必须 & 0xFF 再比
            h.expect("★ 元数据以 0xFF 结尾且无多余字节",
                (in.readByte() & 0xFF) == 0xFF
                    && meta.body.length == in.getBuffer().readerIndex());
        }

        // 书与笔(有页无标题) ⇒ 组件 52
        ItemEntity plain = new ItemEntity(EntityManager.allocateId(), 1.5, 200.5, 0.5,
            BlockManager.getItemIdByName("writable_book"), 1);
        plain.dim = DimensionType.OVERWORLD;
        plain.itemPages = new String[]{"只有页"};
        EntityManager.addEntity(plain);
        drain(ch);
        syncSpawn();
        Frame m2 = null;
        for (Frame f : drain(ch)) if (f.id == 0x61) m2 = f;
        h.expect("自检: 书与笔也发出 0x61", m2 != null);
        if (m2 != null) {
            PacketBuffer in = new PacketBuffer(Unpooled.wrappedBuffer(m2.body));
            in.readVarInt(); in.getBuffer().readUnsignedByte(); in.readVarInt();
            in.readVarInt(); in.readVarInt();
            int nSet = in.readVarInt();
            in.readVarInt();
            int compId = in.readVarInt();
            h.expect("★ 无标题 ⇒ 组件 id = 52(writable_book_pages)", compId == 52 && nSet == 1);
            int nPages = in.readVarInt();
            String pg = in.readString();
            boolean filtered = in.readByte() != 0;
            h.expect("★ 52 载荷: 1 页且内容正确(无 filtered)",
                nPages == 1 && "只有页".equals(pg) && !filtered);
        }

        // 无组件物品 ⇒ nSet = 0
        ItemEntity bare = new ItemEntity(EntityManager.allocateId(), 2.5, 200.5, 0.5,
            BlockManager.getItemIdByName("stone"), 3);
        bare.dim = DimensionType.OVERWORLD;
        EntityManager.addEntity(bare);
        drain(ch);
        syncSpawn();
        Frame m3 = null;
        for (Frame f : drain(ch)) if (f.id == 0x61) m3 = f;
        h.expect("自检: 石头也发出 0x61", m3 != null);
        if (m3 != null) {
            PacketBuffer in = new PacketBuffer(Unpooled.wrappedBuffer(m3.body));
            in.readVarInt(); in.getBuffer().readUnsignedByte(); in.readVarInt();
            int cnt = in.readVarInt();
            int iid = in.readVarInt();
            int nSet = in.readVarInt();
            int nRemoved = in.readVarInt();
            h.expect("★ 无组件 ⇒ patch 为空(0,0)",
                cnt == 3 && iid == BlockManager.getItemIdByName("stone")
                    && nSet == 0 && nRemoved == 0);
        }
        p.ctx = null;
    }

    // ── §I 并堆防护: 带书页/lore 的掉落物不得互相合并 ───────────────────
    private static void sectionI(int written) {
        ItemEntity a = new ItemEntity(EntityManager.allocateId(), 0.5, 200.5, 0.5, written, 1);
        ItemEntity b = new ItemEntity(EntityManager.allocateId(), 0.5, 200.5, 0.5, written, 1);
        h.expect("自检: 无组件 ⇒ sameComponents=true",
            a.sameComponents() && b.sameComponents());
        b.itemPages = new String[]{"另一本书"};
        h.expect("★ 带书页 ⇒ sameComponents=false(不并堆)", !b.sameComponents());
        b.itemPages = null;
        b.itemLore = "传说";
        h.expect("★ 带 lore ⇒ sameComponents=false(原来会并堆吞组件)", !b.sameComponents());
        b.itemLore = null;
        b.itemGlint = 1;
        h.expect("★ 带发光 ⇒ sameComponents=false", !b.sameComponents());
    }

    // ── 辅助 ──────────────────────────────────────────────────────────────

    private interface Writer { void write(PacketBuffer pb); }

    /** 经 handlePlay 分发一个真实服务端包(ctx=null, 与既有用例同一套路)。 */
    private static void send(int packetId, Writer w) throws Exception {
        ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        w.write(pb);
        handlePlay.invoke(p, null, pb, packetId);
    }

    /** 真实 0x11 container_click: 左键(button=0) 拿起/放入。 */
    private static void click(int windowId, int slot, int button) throws Exception {
        send(0x11, pb -> {
            pb.writeVarInt(windowId);
            pb.writeVarInt(0);          // stateId
            pb.writeShort(slot);
            pb.writeByte(button);
            pb.writeVarInt(0);          // clickType 0 = PICKUP
            pb.writeVarInt(0);          // 无 changed slots
            pb.writeByte(0);            // 光标 HashedStack = 空
        });
    }

    /** 往 openXxx 窗口 Map 注册 windowId(value 类型必须与字段声明一致)。 */
    @SuppressWarnings("unchecked")
    private static void registerWindow(String mapField, int windowId, Object value) throws Exception {
        Field f = NetworkHandler.class.getDeclaredField(mapField);
        f.setAccessible(true);
        Map<Object, Object> m = (Map<Object, Object>) f.get(p);
        m.put(windowId, value);
    }

    /** 驱动一次实体跟踪同步(私有 syncTracking): 进入范围的实体走真实
     *  sendSpawn 路径 —— add_entity(0x01) + DATA_ITEM 元数据(0x61)。 */
    private static void syncSpawn() throws Exception {
        Method sync = EntityManager.class.getDeclaredMethod("syncTracking");
        sync.setAccessible(true);
        sync.invoke(null);
    }

    private record Frame(int id, byte[] body) {}

    /** 读出站帧: [长度 varint][包 id varint][载荷]。 */
    private static List<Frame> drain(EmbeddedChannel ch) {
        List<Frame> out = new ArrayList<>();
        Object msg;
        while ((msg = ch.readOutbound()) != null) {
            if (msg instanceof ByteBuf b) {
                byte[] all = new byte[b.readableBytes()];
                b.getBytes(b.readerIndex(), all);
                int[] pos = {0};
                readVarInt(all, pos);                 // 跳过长度前缀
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
            if (t == 0) return text;                       // TAG_End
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

    private TestBookFlow() {}
}
