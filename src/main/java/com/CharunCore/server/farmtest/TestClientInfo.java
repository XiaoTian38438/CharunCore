package com.CharunCore.server.farmtest;

import com.CharunCore.server.ServerConfig;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Method;
import java.util.function.Consumer;

/**
 * 【#93 / #94】`client_information` 与主手/副手。
 *
 * <p>两个真实缺陷：
 * <ol>
 *   <li><b>0x0D `client_information` 整条被忽略</b> —— 客户端渲染距离、主手、聊天可见性、
 *       皮肤部件、粒子设置全部不生效。视距永远用服务端配置 ⇒ 低配客户端被强塞 12 区块。</li>
 *   <li><b>0x3F/0x40 读了 `hand` 却丢弃</b> —— 永远用主手槽 {@code 36+heldSlot}，
 *       副手物品形同虚设（放方块/吃/盾/穿甲全部作用到主手物品上）。</li>
 * </ol>
 *
 * <p>红测：`-Dcharun.legacyClientInfo=true` 必须让 A/B/C 三段 FAIL。
 */
public final class TestClientInfo {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#93 client_information + 主手/副手");
        NetworkHandler p = h.player;
        p.isDead = false;

        // ══ A 解析 client_information（字段顺序由原版 `awp` 的字节码确定）══
        dispatch(p, 0x0D, pb -> {
            pb.writeString("zh_cn");      // readUtf(16)
            pb.writeByte(4);              // readByte  viewDistance
            pb.writeVarInt(1);            // readEnum  ChatVisiblity = SYSTEM
            // ★ 每个值都刻意选成与 PlayerData 默认值**不同**，否则红测零判别力（A6）
            pb.writeBoolean(false);       // readBoolean chatColors（默认 true）
            pb.getBuffer().writeByte(0x3F); // readUnsignedByte modelCustomisation（默认 0x7F）
            pb.writeVarInt(0);            // readEnum  HumanoidArm = LEFT（默认 1 = RIGHT）
            pb.writeBoolean(true);        // readBoolean textFilteringEnabled（默认 false）
            pb.writeBoolean(false);       // readBoolean allowsListing（默认 true）
            pb.writeVarInt(2);            // readEnum  ParticleStatus = MINIMAL
        });
        h.expect("★A 语言 = " + p.data.clientLanguage + "（应 zh_cn）",
                "zh_cn".equals(p.data.clientLanguage));
        h.expect("★A 客户端渲染距离 = " + p.data.clientViewDistance + "（应 4）",
                p.data.clientViewDistance == 4);
        h.expect("★A 聊天可见性 = " + p.data.chatVisibility + "（应 1）",
                p.data.chatVisibility == 1);
        h.expect("★A 聊天颜色 = " + p.data.chatColors + "（应 false，默认才是 true）", !p.data.chatColors);
        h.expect("★A 皮肤部件 = 0x" + Integer.toHexString(p.data.skinParts) + "（应 0x3f，默认 0x7f）",
                p.data.skinParts == 0x3F);
        h.expect("★A 主手 = " + p.data.mainHand + "（应 0 = 左手）", p.data.mainHand == 0);
        h.expect("★A 文本过滤 = " + p.data.textFiltering + "（应 true，默认 false）", p.data.textFiltering);
        h.expect("★A 允许列出 = " + p.data.allowsListing + "（应 false，默认 true）", !p.data.allowsListing);
        h.expect("★A 粒子状态 = " + p.data.particleStatus + "（应 2）", p.data.particleStatus == 2);

        // ══ B 生效视距 = min(服务端配置, 客户端渲染距离) ══
        int server = ServerConfig.viewDistance;
        p.data.clientViewDistance = 4;
        h.expect("★B 客户端 4 / 服务端 " + server + " ⇒ 生效 " + viewDist(p)
                + "（应 " + Math.max(2, Math.min(server, 4)) + "）",
                viewDist(p) == Math.max(2, Math.min(server, 4)));
        p.data.clientViewDistance = 32;
        h.expect("★B 客户端 32 大于服务端 ⇒ 夹到服务端 " + server + "（实测 " + viewDist(p) + "）",
                viewDist(p) == server);
        p.data.clientViewDistance = 0;
        h.expect("★B 客户端未知(0) ⇒ 回落到服务端 " + server + "（实测 " + viewDist(p) + "）",
                viewDist(p) == server);

        // ══ C 副手物品真的能用 ══
        p.heldItemSlot = 0;
        final int MAIN = 36, OFF = 45, HELM = 5;
        clearSlot(p, MAIN);
        clearSlot(p, OFF);
        clearArmor(p);

        put(p, OFF, "iron_helmet", 1);
        dispatch(p, 0x40, pb -> { pb.writeVarInt(1); pb.writeVarInt(11); });   // hand = OFF_HAND
        h.expect("★C use_item(hand=1) ⇒ 副手的 iron_helmet 被穿上头盔槽（实测 '"
                        + name(p, HELM) + "'）",
                "iron_helmet".equals(name(p, HELM)));
        h.expect("★C 副手槽已清空（是搬运不是复制，实测 count=" + p.data.inventoryCounts[OFF] + "）",
                p.data.inventoryCounts[OFF] == 0);

        // 反证：hand=0（主手为空）时副手的头盔**不应**被动到
        clearSlot(p, MAIN);
        clearSlot(p, OFF);
        clearArmor(p);
        put(p, OFF, "diamond_helmet", 1);
        dispatch(p, 0x40, pb -> { pb.writeVarInt(0); pb.writeVarInt(12); });   // hand = MAIN_HAND
        h.expect("★C use_item(hand=0) 且主手为空 ⇒ 头盔槽仍空（实测 '" + name(p, HELM) + "'）",
                p.data.inventoryCounts[HELM] == 0);
        h.expect("★C 副手的 diamond_helmet 原样保留（实测 '" + name(p, OFF) + "'）",
                "diamond_helmet".equals(name(p, OFF)));

        // ══ D custom_payload 记录客户端品牌 ══
        dispatch(p, 0x15, pb -> {
            pb.writeString("minecraft:brand");
            pb.writeString("fabric");
        });
        h.expect("★D 品牌 = '" + p.clientBrand + "'（应 fabric）", "fabric".equals(p.clientBrand));

        // ══ E 其余 7 个包必须被显式消费且不抛异常 / 不改坐标 ══
        double x0 = p.data.x, z0 = p.data.z;
        dispatch(p, 0x25, pb -> pb.getBuffer().writeLong(123456789L));   // ping_request
        dispatch(p, 0x2C, pb -> pb.writeVarInt(7));                      // pong
        dispatch(p, 0x02, pb -> pb.writeVarInt(3));                      // bundle_item_selected
        dispatch(p, 0x09, pb -> pb.getBuffer().writeByte(0));            // chat_session_update（空体）
        dispatch(p, 0x0F, pb -> { });                                    // configuration_acknowledged
        dispatch(p, 0x14, pb -> pb.writeString("minecraft:x"));          // cookie_response
        dispatch(p, 0x16, pb -> pb.writeVarInt(0));                      // debug_subscription_request
        dispatch(p, 0x30, pb -> { pb.getBuffer().writeLong(0); pb.getBuffer().writeLong(0);
                                  pb.writeVarInt(3); });                 // resource_pack
        h.expect("★E 8 个包全部消费成功且坐标未变（" + x0 + "," + z0 + "）",
                p.data.x == x0 && p.data.z == z0);

        h.report("#93 client_information + 主手/副手");
    }

    // ── 工具 ────────────────────────────────────────────────────────────
    private static int viewDist(NetworkHandler p) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("effectiveViewDistance");
            m.setAccessible(true);
            return (Integer) m.invoke(p);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void dispatch(NetworkHandler p, int id, Consumer<PacketBuffer> writer) {
        ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        writer.accept(pb);
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("handlePlay",
                    ChannelHandlerContext.class, PacketBuffer.class, int.class);
            m.setAccessible(true);
            m.invoke(p, null, pb, id);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 handlePlay(0x" + Integer.toHexString(id) + ") 失败", e);
        } finally {
            buf.release();
        }
    }

    private static void put(NetworkHandler p, int slot, String item, int count) {
        p.data.inventoryIds[slot] = BlockManager.getItemIdByName(item);
        p.data.inventoryCounts[slot] = count;
        p.data.inventoryDamage[slot] = 0;
        p.data.inventoryEnchants[slot] = null;
        p.data.inventoryCustomName[slot] = null;
    }

    private static void clearSlot(NetworkHandler p, int slot) {
        p.data.inventoryIds[slot] = 0;
        p.data.inventoryCounts[slot] = 0;
        p.data.inventoryDamage[slot] = 0;
        p.data.inventoryEnchants[slot] = null;
        p.data.inventoryCustomName[slot] = null;
    }

    private static void clearArmor(NetworkHandler p) {
        for (int i = 5; i <= 8; i++) clearSlot(p, i);
    }

    private static String name(NetworkHandler p, int slot) {
        if (p.data.inventoryCounts[slot] <= 0) return "";
        return BlockManager.itemIdToName(p.data.inventoryIds[slot]);
    }

    private TestClientInfo() { }
}
