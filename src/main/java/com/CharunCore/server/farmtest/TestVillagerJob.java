package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.MobEntity;
import com.CharunCore.server.network.protocol.PacketBuffer;
import io.netty.buffer.Unpooled;

/**
 * 【#164】村民职业：无业 → 认领工作站点 → 交易门控 + 元数据下发。
 *
 * <h2>实机反馈</h2>
 * "村民全部没职业，无职业村民却也能交易"。
 *
 * <p>根因有两处：
 * <ol>
 *   <li>`initVillager()` 随机分配职业 ⇒ 服务端有职业但**从未下发 `VillagerData` 元数据**
 *       ⇒ 客户端一律渲染成无业；</li>
 *   <li>因为服务端"总有职业"，所以**任何村民都能交易** —— 与"无业不能交易"相反。</li>
 * </ol>
 *
 * <p>修法：出生无业 → 8 格内认领工作站点（`JOB_SITE` 映射，原版 `PoiTypes`）→ 才有职业与交易；
 * 元数据按 **索引 17 / 序列化器 19** 下发（字节码逐层数出来的，见 `writeVillagerDataMetadata`）。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>附近没有工作站 ⇒ 认领失败、仍无业（不能交易）；</li>
 *   <li>放了讲台 ⇒ 认领成功、职业 = librarian；</li>
 *   <li>元数据字节：index=17、type=19、type_id=2(plains)、prof_id=9(librarian)、level=1；</li>
 *   <li>无业村民的 prof_id 必须是 0(none)。</li>
 * </ol>
 */
public final class TestVillagerJob {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 64, 0);
        FarmHarness.section("#164 村民职业：工作站点认领 + 元数据 + 交易门控");

        // 清出一片空气
        for (int x = -10; x <= 10; x++) {
            for (int z = -10; z <= 10; z++) {
                h.set(x, 63, z, "stone");
                for (int y = 64; y <= 67; y++) h.set(x, y, z, "air");
            }
        }

        // 确保测试块在 plains(40) 群系下测定类型映射（不依赖种子在 (0,0) 的随机群系）
        com.CharunCore.server.world.chunk.Chunk c00 =
            com.CharunCore.server.world.WorldManager.getChunk(DimensionType.OVERWORLD, 0, 0);
        if (c00 != null) {
            c00.setBiome(0, 64, 0, 40);
            c00.setBiome(8, 64, 8, 40);
        }

        // ── 1) 附近没有工作站 ──
        MobEntity v1 = h.spawnMob("villager", 0, 64, 0);
        boolean noJob = v1.tryClaimJob();
        h.expect("★ 附近没有工作站点 ⇒ 认领失败（实测 " + noJob + "）", !noJob);
        h.expect("★ 无业村民的职业为 null（不能交易）", v1.profession == null);

        // ── 2) 放讲台（librarian）──
        h.set(3, 64, 3, "lectern");
        MobEntity v2 = h.spawnMob("villager", 0, 64, 0);
        boolean got = v2.tryClaimJob();
        h.note("认领结果=" + got + "，职业=" + v2.profession);
        h.expect("★ 讲台 ⇒ 认领 librarian（实测 " + v2.profession + "）",
            got && "librarian".equals(v2.profession));

        // ── 3) 元数据字节（索引 17 / 序列化器 **9**）──
        String hex = dump(v2);
        h.note("有业村民元数据 = " + hex);
        // ★【#193】索引 18（0x12）：17 是 AbstractVillager 的 DATA_UNHAPPY（Integer），写 17 客户端直接崩。
        h.expect("★ 元数据 index=18（实测 " + hex.substring(0, 2) + "）", hex.startsWith("12"));
        // ★【#192】VILLAGER_DATA 的序列化器 id = **18**（注册序第 19 个 = `t`，类 dcy）。
        //   写 19 是 OPTIONAL_INT、写 9 是 Rotation(3 个 float)，都会让客户端按错 codec 解 ⇒ 断线。
        h.expect("★ 序列化器 id=18（0x12，实测 " + hex.substring(2, 4) + "）",
            hex.substring(2, 4).equals("12"));
        h.expect("★ 类型=plains(2) 职业=librarian(9) 等级=1（实测 "
            + hex.substring(4) + "）", hex.substring(4).equals("020901"));

        // ── 4) 无业村民必须是 none(0) ──
        MobEntity v3 = h.spawnMob("villager", 8, 64, 8);
        String hex3 = dump(v3);
        h.note("无业村民元数据 = " + hex3);
        h.expect("★ 无业村民职业 id=0（none，实测 " + hex3 + "）", hex3.endsWith("020001"));

        h.report("#164 村民职业");
    }

    /** 把村民元数据写成十六进制串（不含结尾 0xFF）。 */
    private static String dump(MobEntity v) {
        io.netty.buffer.ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        EntityManager.writeVillagerDataMetadata(pb, v);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < buf.readableBytes(); i++) sb.append(String.format("%02x", buf.getByte(i)));
        return sb.toString();
    }
}
