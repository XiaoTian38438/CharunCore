package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

/**
 * 村民交易全链路审查。
 *
 * <h2>之前从未被任何用例覆盖</h2>
 * 交易实现早就在（`openMerchant` / `sendTradeList` / `executeTrade`），但**零用例**，
 * 所以下面三个缺陷一直没被发现：
 *
 * <ol>
 *   <li>★★★ <b>三个容器槽整体反序</b>：内部数组是 {@code [result, in1, in2]}，而发送时
 *       按 {@code slots[i*2] → 容器槽 i}。原版 `diu`(MerchantMenu) 构造器是
 *       {@code 0=输入1, 1=输入2, 2=结果}（逐行确认），于是客户端**左输入格显示结果**、
 *       **点输出格毫无反应**，反而点左输入格会成交。</li>
 *   <li>★★ <b>报价第 4 个 boolean 被当成"禁用"</b>：它其实是 {@code rewardExp}
 *       （`dvl` 写侧 {@code $$0.a($$1.r())}、读侧 {@code if ($$4) offer.s();}），
 *       旧代码写 {@code !available()} ⇒ 新交易不掉经验、用尽的交易反而掉。
 *       「售罄」是客户端按 {@code uses >= maxUses} 自己算的。</li>
 *   <li>★ <b>下标可能错位</b>：发送列表过滤了"数据不完整"的报价，成交却用未过滤列表
 *       ⇒ 过滤掉一条后，客户端选的第 N 条会落到服务端另一条上。</li>
 * </ol>
 *
 * <p>本用例对 `writeTradeList` 的**真实产出字节**做解码往返（发送侧 {@code ctx == null}
 * 会提前 return，抓不到包），并走**真实的 0x32 包分发**切换报价。
 */
public final class TestVillagerTrade {

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("村民交易（编码往返 / 槽位顺序 / 成交）");

        NetworkHandler p = h.player;
        p.gameMode = 0;                                  // 生存：真的扣料

        Method openMerchant = NetworkHandler.class.getDeclaredMethod("openMerchant", MobEntity.class);
        openMerchant.setAccessible(true);
        Method click = NetworkHandler.class.getDeclaredMethod(
            "handleContainerClick", int.class, int.class, int.class);
        click.setAccessible(true);
        Method writeTradeList = NetworkHandler.class.getDeclaredMethod(
            "writeTradeList", PacketBuffer.class, int.class, MobEntity.class);
        writeTradeList.setAccessible(true);
        Method handlePlay = NetworkHandler.class.getDeclaredMethod(
            "handlePlay", ChannelHandlerContext.class, PacketBuffer.class, int.class);
        handlePlay.setAccessible(true);

        MobEntity v = h.spawnMob("villager", h.ox + 3, h.oy, h.oz + 3);
        h.expect("自检：村民已生成", v != null);
        // 【#164】村民现在**出生无业**，必须认领工作站点才有职业与报价。
        //   放一张讲台（→ librarian），再让它认领 —— 同时验证新逻辑。
        h.set(h.ox + 4, h.oy, h.oz + 3, "lectern");
        v.initVillager();
        h.expect("自检：村民认领了工作站点（librarian）", v.tryClaimJob() && v.profession != null);

        List<MobEntity.VillagerTrade> trades = v.visibleTrades();
        h.expect("★ 有可用报价", !trades.isEmpty());
        boolean allValid = true;
        for (MobEntity.VillagerTrade t : trades) {
            if (t.costAId <= 0 || t.resultId <= 0 || t.resultCount <= 0) allValid = false;
        }
        h.expect("★ 每条报价的料/产物都有效", allValid);

        // ── ① 编码 → 解码往返 ─────────────────────────────────────────────
        io.netty.buffer.ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        writeTradeList.invoke(null, pb, 7, v);
        byte[] bytes = new byte[pb.readableBytes()];
        buf.readBytes(bytes);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));

        int windowId = readVarInt(in);
        int count = readVarInt(in);
        h.expect("★ 包体窗口 id = 7", windowId == 7);
        h.expect("★ 报价条数 = visibleTrades 条数", count == trades.size());

        boolean fieldsOk = true, rewardOk = true;
        for (int i = 0; i < count; i++) {
            MobEntity.VillagerTrade t = trades.get(i);
            int aId = readVarInt(in), aCnt = readVarInt(in), aPred = readVarInt(in);
            int rCnt = readVarInt(in), rId = readVarInt(in);
            int rSet = readVarInt(in), rRem = readVarInt(in);
            boolean hasB = in.readUnsignedByte() != 0;
            int bId = 0, bCnt = 0, bPred = 0;
            if (hasB) { bId = readVarInt(in); bCnt = readVarInt(in); bPred = readVarInt(in); }
            boolean rewardExp = in.readUnsignedByte() != 0;
            int uses = in.readInt(), maxUses = in.readInt(), xp = in.readInt();
            int special = in.readInt();
            float mult = in.readFloat();
            int demand = in.readInt();

            if (aId != t.costAId || aCnt != t.costACount || aPred != 0) fieldsOk = false;
            if (rId != t.resultId || rCnt != t.resultCount || rSet != 0 || rRem != 0) fieldsOk = false;
            if (hasB != (t.costBId > 0)) fieldsOk = false;
            if (hasB && (bId != t.costBId || bCnt != t.costBCount || bPred != 0)) fieldsOk = false;
            if (uses != t.uses || maxUses != t.maxUses || xp != t.xp) fieldsOk = false;
            if (special != t.specialPrice) fieldsOk = false;
            if (Math.abs(mult - t.priceMult) > 1e-6f) fieldsOk = false;
            if (demand != t.demand) fieldsOk = false;
            if (!rewardExp) rewardOk = false;            // ★ 必须是 true
        }
        h.expect("★ 每条报价的字段与内部数据逐项一致（成本/产物/次数/经验/倍率/需求）", fieldsOk);
        h.expect("★ 第 4 个 boolean 是 rewardExp，且恒为 true", rewardOk);

        int level = readVarInt(in), vxp = readVarInt(in);
        boolean showProgress = in.readUnsignedByte() != 0;
        boolean canRestock = in.readUnsignedByte() != 0;
        h.expect("★ 等级/经验与村民一致", level == v.villagerLevel && vxp == v.villagerXp);
        h.expect("★ showProgress / canRestock 均为 true", showProgress && canRestock);
        h.expect("★ 包体没有多余字节", in.available() == 0);

        // ── ② 打开界面：结果槽必须已填产物 ────────────────────────────────
        openMerchant.invoke(p, v);
        int wid = p.merchantWindowId;
        h.expect("★ openMerchant 分配了窗口 id", wid >= 0);
        int[] slots = merchantSlots(p, wid);
        MobEntity.VillagerTrade t0 = trades.get(0);
        h.expect("★ 结果槽（内部索引 4,5）已填第 0 条报价的产物",
            slots[4] == t0.resultId && slots[5] == t0.resultCount);
        h.expect("★ 两个输入槽初始为空", slots[0] == 0 && slots[2] == 0);

        // ── ③ 反面对照：点左输入槽(0) 不能成交 ───────────────────────────
        p.giveItem(t0.costAId, t0.costACount + 2);
        if (t0.costBId > 0) p.giveItem(t0.costBId, t0.costBCount + 2);
        int beforeResult = countOf(p, t0.resultId);
        click.invoke(p, wid, 0, 0);
        h.expect("★ 反面对照：点输入槽 0 不会成交（结果槽是 2）",
            countOf(p, t0.resultId) == beforeResult);

        // ── ④ 点结果槽(2) 成交：扣料 + 给产物 ───────────────────────────
        int beforeA = countOf(p, t0.costAId);
        int beforeUses = t0.uses;
        click.invoke(p, wid, 2, 0);
        h.expect("★ 点结果槽成交：拿到产物", countOf(p, t0.resultId) == beforeResult + t0.resultCount);
        h.expect("★ 成本 A 精确扣除", beforeA - countOf(p, t0.costAId) == t0.costACount);
        h.expect("★ 该报价的 uses +1", t0.uses == beforeUses + 1);

        // ── ⑤ 走真实 0x32 包切换报价：结果槽跟着换 ───────────────────────
        if (trades.size() > 1) {
            selectTrade(handlePlay, p, 1);
            MobEntity.VillagerTrade t1 = trades.get(1);
            int[] s2 = merchantSlots(p, wid);
            h.expect("★ 切换到第 1 条报价后，结果槽换成它的产物",
                s2[4] == t1.resultId && s2[5] == t1.resultCount);

            p.giveItem(t1.costAId, t1.costACount + 1);
            if (t1.costBId > 0) p.giveItem(t1.costBId, t1.costBCount + 1);
            int beforeR1 = countOf(p, t1.resultId);
            int beforeA1 = countOf(p, t1.costAId);
            click.invoke(p, wid, 2, 0);
            h.expect("★ 下标一致：扣的是第 1 条报价的料",
                beforeA1 - countOf(p, t1.costAId) == t1.costACount);
            h.expect("★ 下标一致：给的是第 1 条报价的产物",
                countOf(p, t1.resultId) == beforeR1 + t1.resultCount);
        }

        // ── ⑥ 售罄：用到只剩 1 次，成交后结果槽必须自动清空 ─────────────
        if (t0.maxUses >= 2) {
            selectTrade(handlePlay, p, 0);               // 切回第 0 条
            t0.uses = t0.maxUses - 1;
            p.giveItem(t0.costAId, t0.costACount);
            if (t0.costBId > 0) p.giveItem(t0.costBId, t0.costBCount);
            click.invoke(p, wid, 2, 0);                  // 最后一次成交
            h.expect("★ 成交后 uses 达到上限（售罄）", t0.uses == t0.maxUses);
            int[] s3 = merchantSlots(p, wid);
            h.expect("★ 售罄后结果槽自动清空（不再显示产物）", s3[4] == 0 && s3[5] == 0);

            int soldOutBefore = countOf(p, t0.resultId);
            click.invoke(p, wid, 2, 0);
            h.expect("★ 售罄后点结果槽不成交（产物不再增加）",
                countOf(p, t0.resultId) == soldOutBefore);
        }

        h.report("村民交易");
    }

    /** 走真实的 `serverbound_select_trade`(0x32) 包切换报价。 */
    private static void selectTrade(Method handlePlay, NetworkHandler p, int index)
            throws Exception {
        io.netty.buffer.ByteBuf sb = Unpooled.buffer();
        PacketBuffer spb = new PacketBuffer(sb);
        spb.writeVarInt(index);
        handlePlay.invoke(p, null, spb, 0x32);
    }

    private static int[] merchantSlots(NetworkHandler p, int windowId) throws Exception {
        Field f = NetworkHandler.class.getDeclaredField("openMerchants");
        f.setAccessible(true);
        Map<?, ?> map = (Map<?, ?>) f.get(p);
        Object session = map.get(windowId);
        Field sf = session.getClass().getDeclaredField("slots");
        sf.setAccessible(true);
        return (int[]) sf.get(session);
    }

    private static int readVarInt(DataInputStream in) throws java.io.IOException {
        int value = 0, position = 0;
        while (true) {
            int b = in.readUnsignedByte();
            value |= (b & 0x7F) << position;
            if ((b & 0x80) == 0) return value;
            position += 7;
            if (position > 35) throw new java.io.IOException("varint too long");
        }
    }

    private static int countOf(NetworkHandler p, int itemId) {
        int n = 0;
        for (int i = 0; i < p.data.inventoryIds.length; i++) {
            if (p.data.inventoryIds[i] == itemId) n += p.data.inventoryCounts[i];
        }
        return n;
    }

    private TestVillagerTrade() {}
}
