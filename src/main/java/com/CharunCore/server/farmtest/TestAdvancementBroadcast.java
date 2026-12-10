package com.CharunCore.server.farmtest;

import com.CharunCore.server.advancement.AdvancementFrame;
import com.CharunCore.server.advancement.AdvancementManager;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;

import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.ChannelInboundHandlerAdapter;

import org.cloudburstmc.nbt.NbtMap;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * #3：玩家获得成就不会全服广播。
 *
 * <h2>根因</h2>
 * {@code AdvancementManager.fire()} 达成成就时只调 {@code sendProgress(nh, def)} ——
 * **只给本人**下发进度更新（发 toast），全服聊天栏一条公告都没有。原版是
 * {@code PlayerList#broadcastSystemMessage(type.createAnnouncement(...), false)}，
 * 所有人（含达成者）都能在聊天栏看到。
 *
 * <h2>原版权威语义（反编译核对）</h2>
 * <pre>
 *   // net.minecraft.advancements.AdvancementType (混淆名 ai) #createAnnouncement
 *   yh.a("chat.type.advancement." + this.e, player.getDisplayName(), title)
 * </pre>
 * 文案（en_us.json 权威值）：
 * <ul>
 *   <li>task      → {@code %s has made the advancement %s}</li>
 *   <li>goal      → {@code %s has reached the goal %s}</li>
 *   <li>challenge → {@code %s has completed the challenge %s}</li>
 * </ul>
 * 成就标题按 {@code chat.square_brackets} = {@code [%s]} 包裹。
 *
 * <h2>验证方式</h2>
 * 用 {@link EmbeddedChannel} 拦截 {@code 0x77}(system_chat) 字节流，
 * 反序列化 anonymousNbt 组件，逐字断言最终展示文本。
 */
public final class TestAdvancementBroadcast {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 600, 200, 600);
        FarmHarness.section("#3 成就达成必须全服广播（0x77 system_chat）");

        NetworkHandler p = h.addPlayer(600.5, 202.0, 600.5);
        EmbeddedChannel ch = installCtx(p);

        // onLogin 建立本人进度状态（fire() 需要 STATES 里有记录）
        AdvancementManager.onLogin(p);
        ch.runPendingTasks();
        drainFrames(ch);   // 丢弃登录全量同步(0x80)等

        // ── 1. ★ TASK 成就（story/mine_stone）达成必须广播 ─────────────────
        // ★ 二轮 #2：原版 story/mine_stone 的 trigger 是 **inventory_changed**
        //   （背包里有 `#stone_tool_materials`），**不是** mined_block ——
        //   旧用例用 onBlockBreak 触发，是建立在手写定义上的假设。
        p.data.inventoryIds[36] = BlockManager.getItemIdByName("cobblestone");
        p.data.inventoryCounts[36] = 1;
        AdvancementManager.tickInventory(p);
        ch.runPendingTasks();
        List<ChatMsg> msgs = readSystemChats(ch);
        h.expect("#3 ★ 破坏石头达成成就后必须收到全服广播(0x77)", !msgs.isEmpty());
        if (!msgs.isEmpty()) {
            String text = msgs.get(msgs.size() - 1).plain();
            System.out.println("[note] TASK 广播原文 = " + text);
            // ★【#10】公告改为 translate 组件（客户端按语言渲染），断言结构而非英文文案：
            //   {chat.type.advancement.task}(<玩家名>{chat.square_brackets}(石器时代))
            // 标题本身也是 translate key（JSON 里的 advancements.story.mine_stone.title）
            h.expect("#10 ★ TASK 公告 = translate(chat.type.advancement.task) + with[玩家名, [标题]]",
                    text.equals("{chat.type.advancement.task}(" + p.username
                        + "{chat.square_brackets}({advancements.story.mine_stone.title}))"));
            h.expect("#10 公告不再含硬编码英文模板",
                    !text.contains("has made the advancement"));
        }

        // ── 2. ★ 同一成就不得重复广播 ─────────────────────────────────────
        int before = readSystemChats(ch).size();
        AdvancementManager.tickInventory(p);
        AdvancementManager.tickInventory(p);
        ch.runPendingTasks();
        h.expect("#3 ★ 已完成的成就重复触发不得再广播",
                readSystemChats(ch).size() == before);

        // ── 3. 未达成的其他成就仍能正常广播（不是"只发一次就静默"） ─────────
        // 原版 story/upgrade_tools 同样是 inventory_changed（背包里有石镐）
        p.data.inventoryIds[37] = BlockManager.getItemIdByName("stone_pickaxe");
        p.data.inventoryCounts[37] = 1;
        AdvancementManager.tickInventory(p);
        ch.runPendingTasks();
        List<ChatMsg> m3 = readSystemChats(ch);
        h.expect("#3 另一个成就(stone_pickaxe)仍会广播", !m3.isEmpty());
        if (!m3.isEmpty()) {
            String t = m3.get(m3.size() - 1).plain();
            System.out.println("[note] 第二条广播 = " + t);
            // #10 后标题走 `chat.square_brackets` translate 包裹，摊平后为 `{chat.square_brackets}(标题)`
            h.expect("#10 第二条广播含其标题（chat.square_brackets 包裹）",
                    t.contains("{chat.square_brackets}({advancements.story.upgrade_tools.title})"));
        }

        // ── 4. ★ GOAL 与 CHALLENGE 的文案键必须不同 ────────────────────────
        h.expect("#3 GOAL 文案键后缀 = goal",
                AdvancementFrame.GOAL.announcementSuffix().equals("goal"));
        h.expect("#3 CHALLENGE 文案键后缀 = challenge",
                AdvancementFrame.CHALLENGE.announcementSuffix().equals("challenge"));
        h.expect("#3 TASK 文案键后缀 = task",
                AdvancementFrame.TASK.announcementSuffix().equals("task"));

        // ── 5. announceChat=false 的成就不得广播（原版 display 语义） ────────
        // ★ 原版**所有**进度都有 criteria（story/root 也要"拿到工作台"），
        //   它的区别只是 display.announce_to_chat=false → 达成时不广播。
        h.expect("#3 story/root 的 announce_to_chat=false（达成不广播）",
                !AdvancementManager.announceChatOf("minecraft:story/root"));

        h.report("#3 成就全服广播");
        h.removePlayers();
    }

    // ────────────────────────── 帧/组件解析 ──────────────────────────

    /** 一条 system_chat 的纯文本展示形式。 */
    private record ChatMsg(String plain) {}

    private static EmbeddedChannel installCtx(NetworkHandler p) {
        EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        try {
            Field f = NetworkHandler.class.getDeclaredField("ctx");
            f.setAccessible(true);
            f.set(p, ch.pipeline().firstContext());
        } catch (Exception e) {
            throw new RuntimeException("安装 EmbeddedChannel 失败", e);
        }
        return ch;
    }

    private static void drainFrames(EmbeddedChannel ch) {
        Object m;
        while ((m = ch.readOutbound()) != null) {
            if (m instanceof io.netty.buffer.ByteBuf b) b.release();
        }
    }

    /** 读出全部 0x77 并解出展示文本。 */
    private static List<ChatMsg> readSystemChats(EmbeddedChannel ch) {
        List<ChatMsg> out = new ArrayList<>();
        Object msg;
        while ((msg = ch.readOutbound()) != null) {
            if (!(msg instanceof io.netty.buffer.ByteBuf buf)) continue;
            try {
                byte[] all = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), all);
                int[] pos = {0};
                readVarInt(all, pos);                 // 长度前缀
                int id = readVarInt(all, pos);        // 包 ID
                if (id != 0x77) continue;
                // anonymousNbt 载荷 = 0x0A + compound 条目 + 0x00（无名字前缀）
                byte[] rest = new byte[all.length - pos[0]];
                System.arraycopy(all, pos[0], rest, 0, rest.length);
                NbtMap comp = readRootCompound(rest);
                out.add(new ChatMsg(flatten(comp)));
            } catch (Throwable t) {
                // 非 0x77 或解析失败：忽略该帧
            } finally {
                buf.release();
            }
        }
        return out;
    }

    /**
     * 解析根匿名 compound。
     *
     * <p>★ 注意：{@code writeAnonymousNbt} 的输出是「{@code 0x0A} 类型字节 + compound
     * **内容**（无名字前缀）」。{@code writeValue(tag)} 在有前置 {@code writeByte(10)}
     * 的情况下只写内容体，所以**不能**直接用标准 {@code NBTInputStream.readTag()} ——
     * 它会按"类型 + 名字 + 载荷"读取，把紧跟的第一个 TAG 误当成名字长度。
     * 这里手工跳过类型字节后逐条目解析。
     */
    private static NbtMap readRootCompound(byte[] payload) {
        try {
            if (payload.length == 0) return null;
            java.io.DataInputStream dis = new java.io.DataInputStream(
                    new java.io.ByteArrayInputStream(payload));
            int type = dis.readUnsignedByte();          // 应为 0x0A
            if (type != 0x0A) return null;
            return (NbtMap) readPayload(dis, type);     // 直接读 compound 内容体
        } catch (Throwable t) {
            return null;
        }
    }

    /** 按 NBT type 读取一个**无名字**的载荷。仅覆盖聊天组件用到的类型。 */
    private static Object readPayload(java.io.DataInputStream in, int type) throws java.io.IOException {
        switch (type) {
            case 1: return in.readByte();
            case 2: return in.readShort();
            case 3: return in.readInt();
            case 4: return in.readLong();
            case 5: return in.readFloat();
            case 6: return in.readDouble();
            case 7: { int n = in.readInt(); byte[] b = new byte[n]; in.readFully(b); return b; }
            case 8: { int n = in.readUnsignedShort(); byte[] b = new byte[n]; in.readFully(b);
                      return new String(b, java.nio.charset.StandardCharsets.UTF_8); }
            case 9: {   // TAG_List
                int elemType = in.readUnsignedByte();
                int n = in.readInt();
                List<Object> list = new ArrayList<>(Math.max(0, n));
                for (int i = 0; i < n; i++) list.add(readPayload(in, elemType));
                return list;
            }
            case 10: {  // TAG_Compound
                java.util.LinkedHashMap<String, Object> map = new java.util.LinkedHashMap<>();
                while (true) {
                    int t = in.readUnsignedByte();
                    if (t == 0) break;                  // TAG_End
                    int n = in.readUnsignedShort();
                    byte[] nb = new byte[n];
                    in.readFully(nb);
                    String name = new String(nb, java.nio.charset.StandardCharsets.UTF_8);
                    map.put(name, readPayload(in, t));
                }
                return NbtMap.fromMap(map);
            }
            default: throw new java.io.IOException("未知 NBT type " + type);
        }
    }

    /** 把聊天组件拍平成展示文本（拼接 text 与 extra[].text）。 */
    @SuppressWarnings("unchecked")
    /**
     * 把组件摊平成可断言的字符串。
     *
     * <p>★【#10】服务端现在发的是 **translate 组件**（客户端按语言渲染），
     * 所以这里把 {@code translate} 渲染成 {@code {key}}、{@code with} 渲染成 {@code (参数…)}，
     * 纯 {@code text} 原样输出。例：
     * {@code {chat.type.advancement.task}(Steve{chat.square_brackets}(石器时代))}。
     */
    private static String flatten(NbtMap comp) {
        StringBuilder sb = new StringBuilder();
        flattenInto(comp, sb);
        return sb.toString();
    }

    private static void flattenInto(NbtMap comp, StringBuilder sb) {
        if (comp == null) return;
        Object t = comp.get("text");
        if (t instanceof String s) sb.append(s);
        Object tr = comp.get("translate");
        if (tr instanceof String s) sb.append('{').append(s).append('}');
        Object with = comp.get("with");
        if (with instanceof List<?> list) {
            sb.append('(');
            for (Object o : list) if (o instanceof NbtMap nm) flattenInto(nm, sb);
            sb.append(')');
        }
        Object extra = comp.get("extra");
        if (extra instanceof List<?> list) {
            for (Object o : list) if (o instanceof NbtMap nm) flattenInto(nm, sb);
        }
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
}
