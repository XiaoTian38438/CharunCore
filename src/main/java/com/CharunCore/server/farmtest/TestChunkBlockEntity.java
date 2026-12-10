package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.ChunkEncoder;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

/**
 * #9 "实体方块重进游戏后变透明（告示牌/箱子）" —— 区块包 BE 列表的 `packedXZ` 半字节反了。
 *
 * <p>原版 `ClientboundLevelChunkPacketData.BlockEntityInfo.create(BlockEntity)`：
 * <pre>
 *   int packedXZ = (x &amp; 15) &lt;&lt; 4 | (z &amp; 15);      // ★ x 在高半字节
 * </pre>
 * 客户端解包（`aeq.a(...)`）：
 * <pre>
 *   x = chunkX + ((packed &gt;&gt; 4) &amp; 15);
 *   z = chunkZ + (packed &amp; 15);
 * </pre>
 * 旧实现写成 `x | (z &lt;&lt; 4)` ⇒ 每个 BE 被放到 **(z, x)** 上 ⇒
 * 告示牌/箱子/床这类**靠 block entity 渲染**的方块在原位置没有 BE ⇒ 重进后"变透明"。
 *
 * <p>本用例直接解区块包的 BE 段（只放 1 个 BE，故不用跳过 NBT），断言解出的坐标与放置坐标一致。
 */
public final class TestChunkBlockEntity {

    public static void run() {
        FarmHarness.section("#9 区块包 BE 位置（packedXZ 半字节顺序）");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 纯函数：x 在高半字节 ──
        h.expect("A1 packBlockEntityXZ(1,3) = 0x13（实测 0x"
                + Integer.toHexString(ChunkEncoder.packBlockEntityXZ(1, 3)) + "）",
            ChunkEncoder.packBlockEntityXZ(1, 3) == 0x13);
        h.expect("A2 packBlockEntityXZ(14,2) = 0xE2（实测 0x"
                + Integer.toHexString(ChunkEncoder.packBlockEntityXZ(14, 2)) + "）",
            ChunkEncoder.packBlockEntityXZ(14, 2) == 0xE2);

        // ── B 端到端：把一个箱子放在 (1, y, 3)，解区块包看客户端会算成什么坐标 ──
        DensityRouterChunkGenerator gen =
            new DensityRouterChunkGenerator(1234567L, DimensionType.OVERWORLD);
        Chunk chunk = gen.generateBaseOnly(0, 0);
        int y = 100;
        int rx = 1, rz = 3;
        chunk.setBlockEntity(rx, y, rz, org.cloudburstmc.nbt.NbtMap.builder()
            .putString("id", "minecraft:chest")
            .putInt("x", 0).putInt("y", 0).putInt("z", 0)   // ★ 故意写错坐标：编码必须用 map key
            .build());

        ChunkEncoder.LEGACY_BE_PACK = false;
        int[] pos = decodeFirstBe(chunk);
        h.expect("B1 包里有 1 个 BE（实测 " + pos[0] + "）", pos[0] == 1);
        h.expect("B2 ★ 解出的 x = " + pos[1] + "（应 " + rx + "）、z = " + pos[3] + "（应 " + rz + "）",
            pos[1] == rx && pos[3] == rz);
        h.expect("B3 解出的 y = " + pos[2] + "（应 " + y + "）", pos[2] == y);
        h.expect("B4 typeId 已规范化（chest = 1，实测 " + pos[4] + "）", pos[4] == 1);

        // ── C 红测：反向打包 ⇒ 解出 (z, x) = (3, 1) ──
        ChunkEncoder.LEGACY_BE_PACK = true;
        int[] red = decodeFirstBe(chunk);
        ChunkEncoder.LEGACY_BE_PACK = false;
        h.expect("C1 ★ 红测：反向打包把 BE 放到 (" + red[1] + "," + red[3] + ")"
            + "（应为 (3,1)）⇒ 原位置没有 BE = 透明", red[1] == rz && red[3] == rx);

        h.report("#9 chunkbe");
    }

    /** 解区块包，返回 {@code {beCount, x, y, z, typeId}}（只放 1 个 BE，无需跳过 NBT）。 */
    private static int[] decodeFirstBe(Chunk chunk) {
        ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        ChunkEncoder.writeChunkPacket(pb, chunk);
        try {
            buf.readInt();                        // chunkX
            buf.readInt();                        // chunkZ
            int hmCount = readVarInt(buf);        // heightmaps
            for (int i = 0; i < hmCount; i++) {
                readVarInt(buf);                  // typeId
                int len = readVarInt(buf);
                for (int j = 0; j < len; j++) buf.readLong();
            }
            int dataLen = readVarInt(buf);        // sections 字节块
            buf.skipBytes(dataLen);
            int beCount = readVarInt(buf);
            if (beCount <= 0) return new int[]{beCount, 0, 0, 0, -1};
            int packed = buf.readUnsignedByte();
            int by = buf.readShort();
            int typeId = readVarInt(buf);
            // 客户端解包：x = (packed >> 4) & 15, z = packed & 15
            int bx = (packed >> 4) & 15;
            int bz = packed & 15;
            return new int[]{beCount, bx, by, bz, typeId};
        } finally {
            buf.release();
        }
    }

    private static int readVarInt(ByteBuf b) {
        int value = 0, position = 0;
        while (true) {
            byte cur = b.readByte();
            value |= (cur & 0x7F) << position;
            if ((cur & 0x80) == 0) return value;
            position += 7;
            if (position >= 32) throw new IllegalStateException("VarInt too big");
        }
    }

    private TestChunkBlockEntity() { }
}
