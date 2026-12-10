package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.ChunkEncoder;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import java.util.Arrays;

/**
 * 【#25】区块数据包**往返解码**（按原版 `aeq`(ClientboundLevelChunkPacketData) 的读取逻辑）。
 *
 * <p>"重进服务器区块透明"最可能的一类原因是**包本身格式不对**：客户端解到一半抛异常、
 * 或把整段数据丢掉，表现就是"只有天空"。之前的两个真因（视距枚举 off-by-one、
 * `loadedChunks` 提前标记）已由 {@code TestChunkSendCoverage} 覆盖，但**载荷格式**
 * 一直没人验过。
 *
 * <p>线序（javap `aeq.a(xq)` 确认）：
 * <pre>
 *   int x, int z
 *   heightmaps: ByteBufCodecs.map  ⇒ VarInt 计数 + 每项 [VarInt typeId, VarInt len, long×len]
 *   VarInt dataLen + byte[dataLen]                       ← 段数据
 *   blockEntities: VarInt 计数 + 每项 [byte packedXZ, short y, VarInt typeId, NBT]
 *   light: 4×BitSet + VarInt skyArrayCount + 数组 + VarInt blockArrayCount + 数组
 * </pre>
 * 段数据内部（原版 `LevelChunkSection.write`）：每段 = {@code short nonAir} +
 * {@code PalettedContainer<BlockState>}（byte bits + 调色板 + BitStorage）+
 * {@code PalettedContainer<Biome>}（64 项）。
 *
 * <p>断言：解码出来的每个方块 state、每个 biome 与服务器区块**逐格一致**，
 * 非空计数一致，heightmap 值一致，光照掩码与数组条数自洽。
 */
public final class TestChunkPacket {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#25 区块数据包往返解码");

        long cells = 0, badCells = 0, badNonAir = 0, badBiome = 0, badHm = 0, badLight = 0;
        long hmCols = 0, badHmLen = 0;
        int chunks = 0;
        StringBuilder firstBad = new StringBuilder();

        int[][] coords = {{0, 0}, {5, -3}, {-7, 9}};
        for (DimensionType dim : new DimensionType[]{DimensionType.OVERWORLD,
                DimensionType.THE_NETHER, DimensionType.THE_END}) {
            DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(1234567L, dim);
            for (int[] c : coords) {
                Chunk chunk = gen.generateBaseOnly(c[0], c[1]);
                chunks++;

                ByteBuf buf = Unpooled.buffer();
                PacketBuffer pb = new PacketBuffer(buf);
                ChunkEncoder.writeChunkPacket(pb, chunk);

                try {
                    int dx = buf.readInt(), dz = buf.readInt();
                    if (dx != c[0] || dz != c[1]) {
                        if (firstBad.length() == 0) firstBad.append("区块坐标错位 ").append(dx).append(',').append(dz);
                    }

                    // ── heightmaps ──
                    int hmCount = readVarInt(buf);
                    long[][] hms = new long[6][];
                    for (int i = 0; i < hmCount; i++) {
                        int id = readVarInt(buf);
                        int len = readVarInt(buf);
                        long[] v = new long[len];
                        for (int j = 0; j < len; j++) v[j] = buf.readLong();
                        if (id >= 0 && id < hms.length) hms[id] = v;
                    }
                    int hmOffset = -chunk.getMinY();
                    // ★ 原版 `SimpleBitStorage`：每 long 放 64/bits 个值、**不跨 long** ⇒
                    //   9 bit × 256 项 = ceil(256/7) = **37** 个 long。
                    int hmWantLen = (256 + (64 / 9) - 1) / (64 / 9);
                    if (hms[1] == null || hms[1].length != hmWantLen
                            || hms[4] == null || hms[4].length != hmWantLen) {
                        badHmLen++;
                        if (firstBad.length() == 0) {
                            firstBad.append("heightmap 长度 ws=").append(hms[1] == null ? "null" : hms[1].length)
                                    .append(" mb=").append(hms[4] == null ? "null" : hms[4].length)
                                    .append(" 期望 ").append(hmWantLen);
                        }
                    } else {
                        int[] ws = unpackHeightmap(hms[1], -hmOffset);
                        int[] mb = unpackHeightmap(hms[4], -hmOffset);
                        int[] tws = chunk.getHeightmapWorldSurface();
                        int[] tmb = chunk.getHeightmapMotionBlocking();
                        for (int i = 0; i < 256; i++) {
                            hmCols++;
                            if (ws[i] != tws[i] || mb[i] != tmb[i]) {
                                badHm++;
                                if (firstBad.length() == 0) {
                                    firstBad.append("heightmap 列").append(i)
                                            .append(" ws=").append(ws[i]).append('/').append(tws[i])
                                            .append(" mb=").append(mb[i]).append('/').append(tmb[i]);
                                }
                            }
                        }
                    }

                    // ── 段数据 ──
                    int dataLen = readVarInt(buf);
                    ByteBuf data = buf.readSlice(dataLen);
                    Chunk.Section[] secs = chunk.getSections();
                    int sectionCount = chunk.getSectionCount();
                    for (int s = 0; s < sectionCount; s++) {
                        int nonAir = data.readUnsignedShort();
                        int[] states = readBlockStates(data);
                        int[] biomes = readBiomes(data);

                        Chunk.Section sec = secs[s];
                        if (nonAir != sec.getNonAirCount()) badNonAir++;
                        int[] truth = sec.getBlocks();
                        int[] truthBiomes = sec.getBiomes();
                        for (int i = 0; i < 4096; i++) {
                            cells++;
                            if (states[i] != truth[i]) {
                                badCells++;
                                if (firstBad.length() == 0) {
                                    firstBad.append(dim.key).append('(').append(c[0]).append(',')
                                            .append(c[1]).append(") 段").append(s).append(" 格").append(i)
                                            .append(" 发=").append(states[i]).append(" 真=").append(truth[i]);
                                }
                            }
                        }
                        for (int i = 0; i < 64; i++) {
                            int want = truthBiomes[i] <= 0 ? BIOME_PLAINS : truthBiomes[i];
                            if (biomes[i] != want) badBiome++;
                        }
                    }

                    // ── block entities（逐个跳过 NBT）──
                    int beCount = readVarInt(buf);
                    for (int i = 0; i < beCount; i++) {
                        buf.readByte();          // packedXZ
                        buf.readShort();         // y
                        readVarInt(buf);         // typeId
                        skipNbt(buf);
                    }

                    // ── light：掩码与数组条数必须自洽 ──
                    long[] skyMask = readBitSet(buf);
                    long[] blockMask = readBitSet(buf);
                    long[] emptySky = readBitSet(buf);
                    long[] emptyBlock = readBitSet(buf);
                    int skyN = readVarInt(buf);
                    for (int i = 0; i < skyN; i++) buf.skipBytes(readVarInt(buf));
                    int blockN = readVarInt(buf);
                    for (int i = 0; i < blockN; i++) buf.skipBytes(readVarInt(buf));

                    int skyBits = popcount(skyMask), blockBits = popcount(blockMask);
                    boolean selfConsistent = skyBits == skyN && blockBits == blockN
                            && andIsZero(skyMask, blockMask) && andIsZero(skyMask, emptySky)
                            && andIsZero(blockMask, emptyBlock);
                    if (!selfConsistent) {
                        badLight++;
                        if (firstBad.length() == 0) {
                            firstBad.append(dim.key).append(" 光照不自洽 skyBits=").append(skyBits)
                                    .append(" skyN=").append(skyN).append(" blockBits=").append(blockBits)
                                    .append(" blockN=").append(blockN);
                        }
                    }
                    if (buf.isReadable()) {
                        if (firstBad.length() == 0) {
                            firstBad.append(dim.key).append(" 包尾残留 ").append(buf.readableBytes()).append(" 字节");
                        }
                    }
                } finally {
                    buf.release();
                }
            }
        }

        // 3 个主世界区块 × 24 段 + 6 个下界/末地区块 × 16 段 = 168 段 × 4096 格
        h.expect("★A 覆盖 " + chunks + " 个区块（3 维度 × 3 坐标，含负坐标），逐格比对 " + cells + " 个方块",
                chunks == 9 && cells == 168L * 4096L);
        h.expect("★B 方块 state 逐格一致（不一致 " + badCells + "）", badCells == 0);
        h.expect("★C 每段非空计数一致（不一致 " + badNonAir + " 段）", badNonAir == 0);
        h.expect("★D 每段 64 个 biome 一致（不一致 " + badBiome + "）", badBiome == 0);
        h.expect("★E1 heightmap 的 long 数 = 37（原版 9bit×256 按「每 long 7 值」打包；不一致 "
                + badHmLen + " 个区块）", badHmLen == 0);
        h.expect("★E2 heightmap 按原版布局解包后 " + hmCols + " 列全部一致（不一致 " + badHm + "）",
                badHm == 0 && hmCols == 9L * 256L);
        h.expect("★F 光照掩码与数组条数自洽（不自洽 " + badLight + "）", badLight == 0);
        if (firstBad.length() > 0) System.out.println("[首个不一致] " + firstBad);

        // ── F 高度图优化（性能）的等价性：`isFluidLike` 表必须与旧的字符串判定逐 state 一致 ──
        //   `Chunk.computeHeightmaps` 原用 `getName(s).equals("water")||lava||bubble_column`，
        //   现改为按 stateId 查预计算表（省掉每列 1~3 次字符串比较）。
        int fluidBad = 0;
        String firstFluidBad = null;
        for (int id = 0; id < 30000; id++) {
            String n = com.CharunCore.server.utils.BlockStateHelper.getName(id);
            boolean want = n != null && (n.equals("water") || n.equals("lava")
                || n.equals("bubble_column"));
            boolean got = com.CharunCore.server.utils.BlockStateHelper.isFluidLike(id);
            if (want != got) {
                fluidBad++;
                if (firstFluidBad == null) firstFluidBad = id + ":" + n + "(want=" + want + ",got=" + got + ")";
            }
        }
        h.expect("F1 ★ isFluidLike 表与字符串判定逐 state 一致（不一致 " + fluidBad
                + (firstFluidBad != null ? "，首个 " + firstFluidBad : "") + "）",
            fluidBad == 0);

        h.report("#25 区块数据包往返");
    }

    /** 与 {@code Chunk.BIOME_PLAINS} 一致（原版 plains 群系注册 id）。 */
    private static final int BIOME_PLAINS = 40;

    // ── 解码器（按原版 read 逻辑）────────────────────────────────────────

    private static int[] readBlockStates(ByteBuf b) {
        int[] out = new int[4096];
        int bits = b.readUnsignedByte();
        if (bits == 0) {
            Arrays.fill(out, readVarInt(b));
            return out;
        }
        int[] pal = null;
        if (bits <= 8) {                       // 本地调色板
            int n = readVarInt(b);
            pal = new int[n];
            for (int i = 0; i < n; i++) pal[i] = readVarInt(b);
        }
        int vpl = 64 / bits;
        int longs = (4096 + vpl - 1) / vpl;
        long mask = (1L << bits) - 1;
        long[] st = new long[longs];
        for (int i = 0; i < longs; i++) st[i] = b.readLong();
        for (int i = 0; i < 4096; i++) {
            int v = (int) ((st[i / vpl] >>> ((i % vpl) * bits)) & mask);
            out[i] = pal != null ? pal[v] : v;
        }
        return out;
    }

    private static int[] readBiomes(ByteBuf b) {
        int[] out = new int[64];
        int bits = b.readUnsignedByte();
        if (bits == 0) {
            Arrays.fill(out, readVarInt(b));
            return out;
        }
        int[] pal = null;
        if (bits <= 3) {                       // 本地调色板（本项目只产出 0/1/2/3/7）
            int n = readVarInt(b);
            pal = new int[n];
            for (int i = 0; i < n; i++) pal[i] = readVarInt(b);
        }
        int vpl = 64 / bits;
        int longs = (64 + vpl - 1) / vpl;
        long mask = (1L << bits) - 1;
        long[] st = new long[longs];
        for (int i = 0; i < longs; i++) st[i] = b.readLong();
        for (int i = 0; i < 64; i++) {
            int v = (int) ((st[i / vpl] >>> ((i % vpl) * bits)) & mask);
            out[i] = pal != null ? pal[v] : v;
        }
        return out;
    }

    private static long[] readBitSet(ByteBuf b) {
        int n = readVarInt(b);
        long[] v = new long[n];
        for (int i = 0; i < n; i++) v[i] = b.readLong();
        return v;
    }

    /**
     * 按原版 `SimpleBitStorage`（`bgy.a(int)` 字节码）解包 heightmap：
     * {@code cell = index / valuesPerLong}、{@code off = (index % valuesPerLong) * bits}，
     * **不跨 long**。返回值 + {@code minY} 还原成世界 y。
     */
    private static int[] unpackHeightmap(long[] data, int minY) {
        int bits = 9, vpl = 64 / bits;
        long mask = (1L << bits) - 1;
        int[] out = new int[256];
        for (int i = 0; i < 256; i++) {
            int cell = i / vpl;
            int off = (i - cell * vpl) * bits;
            out[i] = (int) ((data[cell] >>> off) & mask) + minY;
        }
        return out;
    }

    private static int popcount(long[] v) {
        int n = 0;
        for (long l : v) n += Long.bitCount(l);
        return n;
    }

    private static boolean andIsZero(long[] a, long[] b) {
        for (int i = 0; i < Math.min(a.length, b.length); i++) if ((a[i] & b[i]) != 0) return false;
        return true;
    }

    private static int readVarInt(ByteBuf b) {
        int v = 0, shift = 0;
        while (true) {
            byte x = b.readByte();
            v |= (x & 127) << shift;
            if ((x & 128) == 0) return v;
            shift += 7;
            if (shift > 35) throw new IllegalStateException("VarInt 过长");
        }
    }

    /** 跳过一个（带类型字节的）NBT 标签。 */
    private static void skipNbt(ByteBuf b) {
        int t = b.readUnsignedByte();
        if (t == 0) return;
        skipNbtString(b);
        skipNbtPayload(b, t);
    }

    private static void skipNbtPayload(ByteBuf b, int t) {
        switch (t) {
            case 1 -> b.skipBytes(1);
            case 2 -> b.skipBytes(2);
            case 3 -> b.skipBytes(4);
            case 4 -> b.skipBytes(8);
            case 5 -> b.skipBytes(4);
            case 6 -> b.skipBytes(8);
            case 7 -> b.skipBytes(b.readInt());
            case 8 -> skipNbtString(b);
            case 9 -> {
                int et = b.readUnsignedByte();
                int n = b.readInt();
                for (int i = 0; i < n; i++) skipNbtPayload(b, et);
            }
            case 10 -> {
                while (true) {
                    int ct = b.readUnsignedByte();
                    if (ct == 0) break;
                    skipNbtString(b);
                    skipNbtPayload(b, ct);
                }
            }
            case 11 -> b.skipBytes(b.readInt() * 4);
            case 12 -> b.skipBytes(b.readInt() * 8);
            default -> throw new IllegalStateException("未知 NBT tag " + t);
        }
    }

    /** NBT 字符串长度是 **unsigned short**（不是 VarInt）。 */
    private static void skipNbtString(ByteBuf b) {
        b.skipBytes(b.readUnsignedShort());
    }

    private TestChunkPacket() { }
}
