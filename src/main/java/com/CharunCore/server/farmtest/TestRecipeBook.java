package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;

import java.lang.reflect.Method;

/**
 * 协议补缺：`recipe_book_change_settings`(0x2D) / `recipe_book_seen_recipe`(0x2E)。
 *
 * <h2>为什么补</h2>
 * 两个包此前**都没有分支**：
 * <ul>
 *   <li>0x2D：客户端回报"配方书面板开/关 + 是否过滤"。不收 ⇒ 玩家关掉合成面板后，
 *       下次 {@code sendRecipeBookSettings} 又按**硬编码值**把它打开
 *       （服务端覆盖玩家的选择，面板自己弹回来）。</li>
 *   <li>0x2E：客户端标记某配方"已看过"。不收 ⇒ 无法实现"新配方"高亮消除。</li>
 * </ul>
 *
 * <p>包格式（反编译）：
 * <ul>
 *   <li>{@code ajm}: {@code readEnum(dja.class)} + {@code readBoolean()} + {@code readBoolean()}
 *       —— readEnum 读 **1 字节枚举序号**；{@code dja} = RecipeBookType
 *       (CRAFTING/SMELTING/BLAST_FURNACE/SMOKER)。</li>
 *   <li>{@code ajn}: 单字段 record，{@code aao.a(dsa.a, ...)} ⇒ 载荷就是一个配方 id 字符串。</li>
 * </ul>
 */
public final class TestRecipeBook {

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("协议补缺：配方书设置/已看标记");

        NetworkHandler p = h.player;
        Method handlePlay = NetworkHandler.class.getDeclaredMethod("handlePlay",
            ChannelHandlerContext.class, PacketBuffer.class, int.class);
        handlePlay.setAccessible(true);
        // writeRecipeBookSettings 的第二个参数是内部 record PlayerDataMask
        Class<?> maskCls = null;
        for (Class<?> c : NetworkHandler.class.getDeclaredClasses()) {
            if (c.getSimpleName().equals("PlayerDataMask")) maskCls = c;
        }
        Method w = NetworkHandler.class.getDeclaredMethod("writeRecipeBookSettings",
            PacketBuffer.class, maskCls);
        w.setAccessible(true);

        h.expect("自检：默认只开合成面板（掩码 0b0001）", p.data.recipeBookOpenMask == 0b0001);

        // ── ① 0x2D：关掉合成面板 ─────────────────────────────────────────
        send(handlePlay, p, 0x2D, pb -> {
            pb.writeByte(0);        // 类别 0 = CRAFTING（readEnum = 1 字节序号）
            pb.writeBoolean(false); // open
            pb.writeBoolean(false); // filtering
        });
        h.expect("★ 0x2D 关闭合成面板 → openMask 清除 bit0", p.data.recipeBookOpenMask == 0);

        // ── ② 0x2D：打开熔炉面板 + 过滤 ─────────────────────────────────
        send(handlePlay, p, 0x2D, pb -> {
            pb.writeByte(1);        // 1 = SMELTING
            pb.writeBoolean(true);
            pb.writeBoolean(true);
        });
        h.expect("★ 0x2D 打开熔炉 + 过滤 → openMask bit1、filterMask bit1",
            p.data.recipeBookOpenMask == 0b0010 && p.data.recipeBookFilterMask == 0b0010);

        // ── ③ 0x2D：反面对照：非法类别不该改掩码 ─────────────────────────
        send(handlePlay, p, 0x2D, pb -> {
            pb.writeByte(9);        // 非法类别
            pb.writeBoolean(true);
            pb.writeBoolean(true);
        });
        h.expect("★ 反面对照：非法类别不改掩码",
            p.data.recipeBookOpenMask == 0b0010 && p.data.recipeBookFilterMask == 0b0010);

        // ── ④ writeRecipeBookSettings 产出字节与状态一致 ─────────────────
        io.netty.buffer.ByteBuf buf = Unpooled.buffer();
        PacketBuffer sb = new PacketBuffer(buf);
        var ctor = maskCls.getDeclaredConstructors()[0];
        ctor.setAccessible(true);   // 嵌套 record 的规范构造器不是 public
        Object mask = ctor.newInstance(
            p.data.recipeBookOpenMask, p.data.recipeBookFilterMask);
        w.invoke(null, sb, mask);
        boolean[] flags = new boolean[8];
        for (int i = 0; i < 8; i++) flags[i] = buf.readByte() != 0;
        h.expect("★ 0x4A 包体按 CRAFTING/SMELTING/BLAST/SMOKER 顺序写出 8 个 boolean",
            buf.readableBytes() == 0);
        h.expect("★ 包体反映真实状态（crafting 关 / smelting 开且过滤）",
            !flags[0] && !flags[1] && flags[2] && flags[3]);

        // ── ⑤ 0x2E：标记配方已看过 ───────────────────────────────────────
        h.expect("自检：初始无已看配方", p.data.recipeBookSeen.isEmpty());
        send(handlePlay, p, 0x2E, pb -> pb.writeString("minecraft:oak_planks"));
        h.expect("★ 0x2E 记录配方 id", p.data.recipeBookSeen.contains("minecraft:oak_planks"));
        send(handlePlay, p, 0x2E, pb -> pb.writeString("minecraft:stick"));
        h.expect("★ 0x2E 可累积多条", p.data.recipeBookSeen.size() == 2);
        // 重复标记不应重复计数
        send(handlePlay, p, 0x2E, pb -> pb.writeString("minecraft:oak_planks"));
        h.expect("★ 反面对照：重复标记同一配方不重复计数", p.data.recipeBookSeen.size() == 2);
        // 空字符串不该入库
        send(handlePlay, p, 0x2E, pb -> pb.writeString(""));
        h.expect("★ 反面对照：空配方 id 不入库", p.data.recipeBookSeen.size() == 2);

        h.report("协议补缺：配方书");
    }

    private interface Writer { void write(PacketBuffer pb); }

    private static void send(Method handlePlay, NetworkHandler p, int id, Writer wr) {
        try {
            io.netty.buffer.ByteBuf buf = Unpooled.buffer();
            PacketBuffer pb = new PacketBuffer(buf);
            wr.write(pb);
            handlePlay.invoke(p, null, pb, id);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private TestRecipeBook() {}
}
