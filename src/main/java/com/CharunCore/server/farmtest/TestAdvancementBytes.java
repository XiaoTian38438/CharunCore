package com.CharunCore.server.farmtest;

import com.CharunCore.server.advancement.AdvancementDef;
import com.CharunCore.server.advancement.AdvancementFrame;
import com.CharunCore.server.advancement.AdvancementManager;
import com.CharunCore.server.advancement.PlayerAdvancementState;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import io.netty.buffer.Unpooled;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 【#176】成就包**字节级对拍**：把我们编码出的 `update_advancements` 包体写进文件，
 * 再用**原版 `aht`（ClientboundUpdateAdvancementsPacket）解码器**读一遍。
 *
 * <p>为什么要这么绕：实机「成就界面只显示第一个图标 / 名称不绿 / 悬停无详情」，
 * 数据侧（图标、父节点、frame）已确认全对，那就只剩**字节布局**。
 * 反编译只能看到字段顺序，看不到"某个字段到底是 NBT 还是裸 varint"这类细节，
 * 而这类细节错一个字节，客户端后面全部错位 —— 表现就是"只有第一个正常"。
 *
 * <p>本用例只负责**产出文件**（`tmp-truth/adv_body.bin`）并做基本自检；
 * 真正的原版解码在 `tmp-truth/harness/VanillaAdvancementDecode.java` 里跑。
 */
public final class TestAdvancementBytes {

    private static final int SAMPLE = 24;

    public static void run() {
        BlockStateHelper.init();
        BlockManager.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#176 成就包字节级对拍（产出 adv_body.bin）");

        List<String> ids = new ArrayList<>(AdvancementManager.advancementIds());

        // ── 框类型 wire 值：原版 ai 枚举声明顺序是 task, challenge, goal ──
        h.expect("★ GOAL 的协议值 = 2（原版 order: task,challenge,goal）",
            AdvancementFrame.GOAL.id == 2);
        h.note("wireId: TASK=" + AdvancementFrame.TASK.wireId()
            + " CHALLENGE=" + AdvancementFrame.CHALLENGE.wireId()
            + " GOAL=" + AdvancementFrame.GOAL.wireId()
            + "  (legacy=" + Boolean.getBoolean("charun.legacyFrame") + ")");
        h.expect("★ CHALLENGE 的协议值 = 1", AdvancementFrame.CHALLENGE.id == 1);
        h.expect("★ 实际写出 GOAL=2 / CHALLENGE=1（红测 -Dcharun.legacyFrame=true 会翻）",
            AdvancementFrame.GOAL.wireId() == 2 && AdvancementFrame.CHALLENGE.wireId() == 1);
        AdvancementDef arb = AdvancementManager.defOf("minecraft:adventure/arbalistic");
        if (arb != null) {
            h.expect("adventure/arbalistic 的 frame = CHALLENGE（JSON 如此）",
                arb.frame == AdvancementFrame.CHALLENGE);
        }
        AdvancementDef dragonBreath = AdvancementManager.defOf("minecraft:end/dragon_breath");
        if (dragonBreath != null) {
            h.expect("end/dragon_breath 的 frame = GOAL（JSON 如此）",
                dragonBreath.frame == AdvancementFrame.GOAL);
        }

        // 取前若干条"有 display"的（它们字段最多，最容易暴露错位）
        List<AdvancementDef> picked = new ArrayList<>();
        for (String id : ids) {
            AdvancementDef d = AdvancementManager.defOf(id);
            if (d != null && d.hasDisplay) picked.add(d);
            if (picked.size() >= SAMPLE) break;
        }
        h.note("样本条数 = " + picked.size() + "（注册表共 " + ids.size() + "）");
        h.expect("至少有 10 条带 display 的样本", picked.size() >= 10);
        if (picked.size() < 10) { h.report("#176 成就包字节级对拍"); return; }

        PlayerAdvancementState st = new PlayerAdvancementState();
        // 让第一条"已完成"，其余未完成：这样进度条目两种形态都会出现
        AdvancementDef first = picked.get(0);
        if (!first.criteria.isEmpty()) {
            st.grant(first.id, first.criteria.get(0));
        }

        PacketBuffer pb = new PacketBuffer(Unpooled.buffer());
        pb.writeBoolean(true);                  // reset
        pb.writeVarInt(picked.size());          // advancementMapping
        for (AdvancementDef d : picked) AdvancementManager.encodeAdvancementForTest(pb, d);
        pb.writeVarInt(0);                      // removed
        pb.writeVarInt(picked.size());          // progressMapping
        for (AdvancementDef d : picked) AdvancementManager.encodeProgressForTest(pb, d, st);
        pb.writeBoolean(true);                  // showAdvancements

        byte[] body = new byte[pb.getBuffer().readableBytes()];
        pb.getBuffer().getBytes(pb.getBuffer().readerIndex(), body);
        // 用例的 cwd 是 `.farmtest-wd`，写绝对路径免得两边对不上
        File out = new File("C:/Users/tian_/Desktop/CharunCore/tmp-truth/adv_body.bin");
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(body);
        } catch (Exception e) {
            h.expect("写出 adv_body.bin 失败：" + e, false);
        }
        h.note("包体字节数 = " + body.length + "，已写入 " + out.getAbsolutePath());

        // 基本自检：前 6 字节应是 reset(01) + VarInt(24) + id 长度(0x1d=29 左右)
        h.note(String.format("首 8 字节 = %02x %02x %02x %02x %02x %02x %02x %02x",
            body[0], body[1], body[2], body[3], body[4], body[5], body[6], body[7]));
        h.expect("★ reset=true 且 mapping 条数 = 样本数",
            body[0] == 1 && (body[1] & 0xFF) == picked.size());

        // ── 全量包体：1584 条一起过原版解码器 ──────────────────────────
        // 24 条样本只能证明"这一批"布局对；只要有一条（比如某个 recipe 进度）写错，
        // 真机上就是整棵树崩掉。全量才能保证 1584 条逐条可读。
        writeFullBody(h, ids, st);

        FarmHarness.teardownAll();
        h.report("#176 成就包字节级对拍");
    }

    private static void writeFullBody(FarmHarness h, List<String> ids, PlayerAdvancementState st) {
        List<AdvancementDef> all = new ArrayList<>();
        for (String id : ids) {
            AdvancementDef d = AdvancementManager.defOf(id);
            if (d != null) all.add(d);
        }
        PacketBuffer pb = new PacketBuffer(Unpooled.buffer(1 << 20));
        pb.writeBoolean(true);
        pb.writeVarInt(all.size());
        for (AdvancementDef d : all) AdvancementManager.encodeAdvancementForTest(pb, d);
        pb.writeVarInt(0);
        pb.writeVarInt(all.size());
        for (AdvancementDef d : all) AdvancementManager.encodeProgressForTest(pb, d, st);
        pb.writeBoolean(true);

        byte[] body = new byte[pb.getBuffer().readableBytes()];
        pb.getBuffer().getBytes(pb.getBuffer().readerIndex(), body);
        File out = new File("C:/Users/tian_/Desktop/CharunCore/tmp-truth/adv_body_full.bin");
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(body);
        } catch (Exception e) {
            h.expect("写出 adv_body_full.bin 失败：" + e, false);
            return;
        }
        h.note("全量包体 = " + body.length + " 字节 / " + all.size() + " 条 → " + out.getName());
        h.expect("★ 全量条数 = 注册表条数", all.size() == ids.size());
    }
}
