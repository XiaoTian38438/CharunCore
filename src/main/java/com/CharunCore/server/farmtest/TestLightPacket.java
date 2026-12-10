package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.ChunkEncoder;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.light.LightEngine;

import io.netty.buffer.Unpooled;

/**
 * #40 的**协议层**校验：光照引擎算得对（`light` 用例已证 25 项），但客户端只看到"一格亮"——
 * 那问题只能在**发出去的包**里。本用例把 0x2F 光照更新的负载编码后用**独立解码器**
 * （按原版 `ClientboundLightUpdatePacketData` 线格式重写，不调用项目里任何编码函数）解回来，
 * 再逐方块与引擎值比对。
 *
 * <p>线格式（1.21.11）：
 * <pre>
 *   VarInt x, VarInt z,
 *   BitSet skyYMask, BitSet blockYMask, BitSet emptySkyYMask, BitSet emptyBlockYMask,
 *   VarInt skyCount,   skyCount  × (VarInt 2048 + 2048 bytes),
 *   VarInt blockCount, blockCount × (VarInt 2048 + 2048 bytes)
 * </pre>
 * 掩码位语义：`bit b` ↔ light section `minLightSection + b`，其中
 * `minLightSection = minSectionY - 1` ⇒ **bit0 = 世界底下方 padding，bit1..N = 数据 section**。
 * ★★★ 这正是 #40 曾经错的地方（把数据 section 锚在 bit0），客户端会把整块光照下移 16 格渲染。
 */
public final class TestLightPacket {

    public static void run() {
        FarmHarness.section("#40 光照更新包(0x2F) 往返解码校验");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(16, 8, "stone");
        int ox = h.ox, oy = h.oy, oz = h.oz;

        // 火把放在原点上方 1 格（地板之上），光照应铺满 14 格半径
        h.set(ox, oy + 1, oz, "torch");
        h.ensureLightAround(24);

        Chunk chunk = WorldManager.getChunkCached(DimensionType.OVERWORLD, ox >> 4, oz >> 4);
        h.expect("能取到测试区块", chunk != null);
        if (chunk == null) { h.report("#40 lightpacket"); return; }

        int sections = chunk.getSectionCount();
        int minSectionY = chunk.getMinY() >> 4;

        // ── A. 正常编码 → 独立解码 → 逐方块比对 ──
        ChunkEncoder.LEGACY_LIGHT_ANCHOR = false;
        Decoded dec = decode(encode(chunk));

        h.expect("包内 chunkX/Z = (" + chunk.getX() + "," + chunk.getZ() + ")",
            dec.x == chunk.getX() && dec.z == chunk.getZ());
        h.expect("区块有 " + sections + " 个 section（原版主世界 24）", sections == 24);
        h.expect("block 掩码位数为 " + Long.bitCount(dec.blockMask)
                + "，与数组个数 " + dec.blockArrays.size() + " 一致",
            Long.bitCount(dec.blockMask) == dec.blockArrays.size());
        h.expect("sky 掩码位数与数组个数一致",
            Long.bitCount(dec.skyMask) == dec.skyArrays.size());

        int badLen = 0;
        for (byte[] a : dec.blockArrays) if (a.length != 2048) badLen++;
        for (byte[] a : dec.skyArrays) if (a.length != 2048) badLen++;
        h.expect("所有光照数组长度 = 2048（异常 " + badLen + " 个）", badLen == 0);

        // 逐方块：引擎值 vs 解码值（掩码内取数组、empty 掩码取 0、两者都没有则视为"未改动"跳过）
        int mism = 0, compared = 0;
        for (int y = chunk.getMinY(); y < chunk.getMinY() + (sections << 4); y++) {
            int sec = (y >> 4) - minSectionY;                 // 数据 section 序号
            int bit = sec + 1;                                 // 掩码位
            boolean inMask = (dec.blockMask & (1L << bit)) != 0;
            boolean isEmpty = (dec.emptyBlock & (1L << bit)) != 0;
            if (!inMask && !isEmpty) continue;                 // 客户端保留旧值
            byte[] arr = inMask ? dec.blockByBit.get(bit) : null;
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    int want = LightEngine.blockLight(DimensionType.OVERWORLD,
                        (chunk.getX() << 4) + lx, y, (chunk.getZ() << 4) + lz);
                    int got = arr == null ? 0 : nibble(arr, lx, y, lz);
                    compared++;
                    if (want != got) mism++;
                }
            }
        }
        h.expect("★ 逐方块（" + compared + " 格）引擎值 == 解码值（不一致 " + mism + "）", mism == 0);

        // 定点：火把那一格必须解出 14，且它的相邻格 13
        int torchY = oy + 1;
        int gotTorch = dec.get(chunk, ox, torchY, oz);
        h.expect("★ 解码后火把所在格 = 14（实测 " + gotTorch + "）", gotTorch == 14);
        h.expect("★ 解码后火把 +1 格 = 13（实测 " + dec.get(chunk, ox + 1, torchY, oz) + "）",
            dec.get(chunk, ox + 1, torchY, oz) == 13);
        h.expect("★ 解码后火把 +5 格 = 9（实测 " + dec.get(chunk, ox + 5, torchY, oz) + "）",
            dec.get(chunk, ox + 5, torchY, oz) == 9);
        h.expect("★ 解码后 14 格外 = 0（实测 " + dec.get(chunk, ox + 14, torchY, oz) + "）",
            dec.get(chunk, ox + 14, torchY, oz) == 0);

        // 掩码位必须"高一位"：火把所在的 section 不能落在 bit0（padding）
        int torchSec = (torchY >> 4) - minSectionY;
        h.expect("★ 火把所在 section(" + torchSec + ") 的掩码位 = " + (torchSec + 1)
                + "，且 bit0（世界下方 padding）不在 block 掩码里",
            (dec.blockMask & (1L << (torchSec + 1))) != 0 && (dec.blockMask & 1L) == 0);

        // ── B. 红测：恢复"锚在 bit0"的旧掩码 ⇒ 必须解出错位 ──
        ChunkEncoder.LEGACY_LIGHT_ANCHOR = true;
        Decoded red = decode(encode(chunk));
        ChunkEncoder.LEGACY_LIGHT_ANCHOR = false;

        int redMism = 0;
        for (int y = chunk.getMinY(); y < chunk.getMinY() + (sections << 4); y++) {
            int sec = (y >> 4) - minSectionY;
            int bit = sec + 1;
            boolean inMask = (red.blockMask & (1L << bit)) != 0;
            boolean isEmpty = (red.emptyBlock & (1L << bit)) != 0;
            if (!inMask && !isEmpty) continue;
            byte[] arr = inMask ? red.blockByBit.get(bit) : null;
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    int want = LightEngine.blockLight(DimensionType.OVERWORLD,
                        (chunk.getX() << 4) + lx, y, (chunk.getZ() << 4) + lz);
                    int got = arr == null ? 0 : nibble(arr, lx, y, lz);
                    if (want != got) redMism++;
                }
            }
        }
        int redTorch = red.get(chunk, ox, torchY, oz);
        h.expect("★ 红测（锚在 bit0）：逐方块不一致必须 > 0（实测 " + redMism + "）", redMism > 0);
        h.expect("★ 红测：火把格解码值 ≠ 14（实测 " + redTorch + "）⇒ 判别力已证", redTorch != 14);

        h.report("#40 lightpacket");
    }

    // ── 编码 ────────────────────────────────────────────────────────────────

    private static byte[] encode(Chunk chunk) {
        io.netty.buffer.ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        ChunkEncoder.writeLightUpdateForTest(pb, chunk);
        byte[] out = new byte[buf.readableBytes()];
        buf.getBytes(buf.readerIndex(), out);
        buf.release();
        return out;
    }

    // ── 独立解码器（按原版线格式重写，不复用项目编码代码）──────────────────────

    private static final class Decoded {
        int x, z;
        long skyMask, blockMask, emptySky, emptyBlock;
        java.util.List<byte[]> skyArrays = new java.util.ArrayList<>();
        java.util.List<byte[]> blockArrays = new java.util.ArrayList<>();
        /** 掩码位 → 该位的 2048 字节数组（block 光）。 */
        java.util.Map<Integer, byte[]> blockByBit = new java.util.HashMap<>();

        /** 取某坐标的 block light（按掩码语义：掩码内取数组，empty 取 0，都没有返回 -1）。 */
        int get(Chunk chunk, int wx, int wy, int wz) {
            int minSectionY = chunk.getMinY() >> 4;
            int sec = (wy >> 4) - minSectionY;
            int bit = sec + 1;
            if ((blockMask & (1L << bit)) != 0) {
                byte[] a = blockByBit.get(bit);
                if (a == null) return -2;
                return nibble(a, wx & 15, wy, wz & 15);
            }
            if ((emptyBlock & (1L << bit)) != 0) return 0;
            return -1;
        }
    }

    private static Decoded decode(byte[] payload) {
        io.netty.buffer.ByteBuf buf = Unpooled.wrappedBuffer(payload);
        PacketBuffer pb = new PacketBuffer(buf);
        Decoded d = new Decoded();
        d.x = pb.readVarInt();
        d.z = pb.readVarInt();
        d.skyMask = orBits(pb.readBitSet());
        d.blockMask = orBits(pb.readBitSet());
        d.emptySky = orBits(pb.readBitSet());
        d.emptyBlock = orBits(pb.readBitSet());
        int nSky = pb.readVarInt();
        for (int i = 0; i < nSky; i++) {
            int len = pb.readVarInt();
            d.skyArrays.add(pb.readRawBytes(len));
        }
        int nBlk = pb.readVarInt();
        for (int i = 0; i < nBlk; i++) {
            int len = pb.readVarInt();
            d.blockArrays.add(pb.readRawBytes(len));
        }
        // 把 block 数组按掩码位的**升序**回填（原版就是按位顺序写出）
        int idx = 0;
        for (int bit = 0; bit < 64; bit++) {
            if ((d.blockMask & (1L << bit)) == 0) continue;
            if (idx >= d.blockArrays.size()) break;
            d.blockByBit.put(bit, d.blockArrays.get(idx++));
        }
        buf.release();
        return d;
    }

    private static long orBits(long[] a) {
        long m = 0;
        for (long v : a) m |= v;
        return m;
    }

    /** 原版光照 nibble：index = (y&amp;15)&lt;&lt;8 | (z&amp;15)&lt;&lt;4 | (x&amp;15)，低 nibble = 偶数 x。 */
    private static int nibble(byte[] arr, int x, int y, int z) {
        int i = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
        return (arr[i >> 1] >> ((x & 1) << 2)) & 15;
    }
}
