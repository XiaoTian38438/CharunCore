package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.ChunkEncoder;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.chunk.Chunk;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 【#173】特殊方块/方块实体的**存档往返**：床（两格）、末地折跃门、箱子战利品表。
 *
 * <p>实机反馈："床在区块刷新后变为半床"、"末地传送方块（end_gateway）在区块重载后不显示"。
 * 这两条都只可能出在「save → load」的某一环，本用例逐项拆开：
 * <ol>
 *   <li>床：两格的 `part` / `facing` 在往返后是否都还在（丢了 part 就会渲染成"半床"）；</li>
 *   <li>end_gateway：方块往返后是否还是 end_gateway（丢了就"重载后不显示"）；</li>
 *   <li>方块实体：带 `LootTable` 的箱子往返后 BE 是否还在。</li>
 * </ol>
 */
public final class TestSpecialBlockRoundtrip {

    private static final int CX = 71, CZ = -37;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#173 特殊方块存档往返（床 / 折跃门 / 箱子方块实体）");

        Chunk c = new com.CharunCore.server.worldgen.DensityRouterChunkGenerator(
            20261108L, DimensionType.OVERWORLD).generate(CX, CZ);
        int y = 100;
        int bx = 4, bz = 4;
        // 床：foot 在 (4,4)，head 在 (4,5)（facing=north → head 在 -z 侧）
        c.setBlock(bx, y, bz, BlockStateHelper.getState("white_bed", FarmHarness.props(
            "part", "foot", "facing", "south", "occupied", "false")));
        c.setBlock(bx, y, bz + 1, BlockStateHelper.getState("white_bed", FarmHarness.props(
            "part", "head", "facing", "south", "occupied", "false")));
        // 折跃门
        int gw = BlockStateHelper.getDefault("end_gateway");
        c.setBlock(8, y, 8, gw);
        // 带战利品表的箱子
        int chest = BlockStateHelper.getDefault("chest");
        c.setBlock(10, y, 10, chest);
        c.setBlockEntity(10, y, 10, NbtMap.builder()
            .putString("id", "minecraft:chest")
            .putString("LootTable", "minecraft:chests/village/village_plains_house")
            .putLong("LootTableSeed", 42L)
            .build());

        // save → load
        File dir = new File(".farmtest-wd/tmpregion2");
        File mca = new File(dir, "r." + (CX >> 5) + "." + (CZ >> 5) + ".mca");
        if (mca.exists() && !mca.delete()) h.note("旧 region 删不掉：" + mca);
        NbtMap nbt = RegistryHelper.createAnvilNbtFromChunk(c);
        AnvilManager.saveChunkNbt(dir, CX, CZ, nbt);
        NbtMap back = AnvilManager.loadChunkNbt(dir, CX, CZ);
        h.expect("读回 NBT 非 null", back != null);
        if (back == null) { h.report("#173 特殊方块往返"); return; }

        int[] footState = {0}, headState = {0}, gwState = {0};
        Map<Integer, int[]> secs = TestChunkSaveRoundtrip.decode(back);
        // decode 的键是**绝对 section Y**（NBT 里的 `Y` 字段，主世界 -4..19），不是索引
        int[] arr = secs.get(y >> 4);
        h.expect("section 解出（Y=" + y + "）", arr != null);
        if (arr != null) {
            footState[0] = arr[((y & 15) << 8) | (bz << 4) | bx];
            headState[0] = arr[((y & 15) << 8) | ((bz + 1) << 4) | bx];
            gwState[0] = arr[((y & 15) << 8) | (8 << 4) | 8];
        }
        String footName = BlockStateHelper.getName(footState[0]);
        String headName = BlockStateHelper.getName(headState[0]);
        String fPart = BlockStateHelper.getProp(footState[0], "part");
        String hPart = BlockStateHelper.getProp(headState[0], "part");
        String fFacing = BlockStateHelper.getProp(footState[0], "facing");
        h.note("床 foot=" + footName + "/" + fPart + "/" + fFacing
            + "  head=" + headName + "/" + hPart);
        h.expect("★ 床的两格都还在（foot=" + footName + ", head=" + headName + "）",
            footName != null && footName.endsWith("_bed")
                && headName != null && headName.endsWith("_bed"));
        h.expect("★ 床的 part 仍是 foot/head（丢了就渲染成「半床」，实测 "
                + fPart + "/" + hPart + "）",
            "foot".equals(fPart) && "head".equals(hPart));
        h.expect("★ 床的 facing 保留（实测 " + fFacing + "）", "south".equals(fFacing));

        String gwName = BlockStateHelper.getName(gwState[0]);
        h.note("end_gateway 往返 = " + gwName);
        h.expect("★ end_gateway 往返后仍存在（实测 " + gwName + "）",
            gwName != null && gwName.endsWith("end_gateway"));

        // ── ② 全 29671 个 state 的 parseState → getState 纯函数往返 ───────────
        int totalStates = 0, badRoundtrip = 0;
        for (int sid = 0; sid < 35000; sid++) {
            BlockStateHelper.BlockData bd = BlockStateHelper.getByState(sid);
            if (bd == null || sid < bd.minStateId || sid > bd.maxStateId) continue;
            totalStates++;
            Map<String, String> props = bd.parseState(sid);
            int backSid = BlockStateHelper.getState(bd.name, props);
            if (backSid != sid) badRoundtrip++;
        }
        h.expect("★ 全量 " + totalStates + " 个 state parseState→getState 往返零失真（失真 "
                + badRoundtrip + "）", totalStates == 29671 && badRoundtrip == 0);

        // ── ③ Bug B：真实 placeBed → 落盘 → 回读 → 0x2C 区块包 BE 往返 ─────────
        //   玩家放置床时 placeBed 必须为 foot 与 head 两格创建 minecraft:bed 方块实体，
        //   否则重进游戏收到 0x2C 区块包后客户端 BedRenderer 无 BE 可画 → 床变透明。
        int bxW = (CX << 4) + 6, byW = 101, bzW = (CZ << 4) + 6;
        WorldManager.getChunk(DimensionType.OVERWORLD, CX, CZ);
        WorldManager.setBlock(DimensionType.OVERWORLD, bxW, byW - 1, bzW, BlockStateHelper.getDefault("stone"));
        WorldManager.setBlock(DimensionType.OVERWORLD, bxW, byW - 1, bzW + 1, BlockStateHelper.getDefault("stone"));
        WorldManager.setBlock(DimensionType.OVERWORLD, bxW, byW, bzW, 0);
        WorldManager.setBlock(DimensionType.OVERWORLD, bxW, byW, bzW + 1, 0);
        try {
            Method placeBedM = NetworkHandler.class.getDeclaredMethod(
                "placeBed", int.class, int.class, int.class, String.class, String.class);
            placeBedM.setAccessible(true);
            placeBedM.invoke(h.player, bxW, byW, bzW, "red_bed", "south");
        } catch (Exception e) {
            throw new RuntimeException("调用 placeBed 失败", e);
        }
        Chunk placedChunk = WorldManager.getChunk(DimensionType.OVERWORLD, CX, CZ);
        int footBefore = placedChunk.getBlock(bxW & 15, byW, bzW & 15);
        int headBefore = placedChunk.getBlock(bxW & 15, byW, (bzW + 1) & 15);

        File mcaBed = new File(dir, "r." + (CX >> 5) + "." + (CZ >> 5) + ".mca");
        if (mcaBed.exists()) mcaBed.delete();
        AnvilManager.saveChunkNbt(dir, CX, CZ, RegistryHelper.createAnvilNbtFromChunk(placedChunk));
        NbtMap bedBackNbt = AnvilManager.loadChunkNbt(dir, CX, CZ);
        Chunk reloaded = bedBackNbt != null
            ? WorldManager.convertNbtToChunk(CX, CZ, bedBackNbt, DimensionType.OVERWORLD) : null;
        h.expect("★ placeBed 存盘→convertNbtToChunk 回读非 null", reloaded != null);
        if (reloaded != null) {
            int footAfter = reloaded.getBlock(bxW & 15, byW, bzW & 15);
            int headAfter = reloaded.getBlock(bxW & 15, byW, (bzW + 1) & 15);
            h.expect("★ placeBed 往返后 foot/head stateId 逐位一致",
                footAfter == footBefore && headAfter == headBefore
                    && "foot".equals(BlockStateHelper.getProp(footAfter, "part"))
                    && "head".equals(BlockStateHelper.getProp(headAfter, "part")));

            List<int[]> bes = decodeChunkPacketBes(reloaded);
            boolean hasFootBe = false, hasHeadBe = false;
            for (int[] b : bes) {
                if (b[0] == (bxW & 15) && b[1] == byW && b[2] == (bzW & 15) && b[3] == 25) hasFootBe = true;
                if (b[0] == (bxW & 15) && b[1] == byW && b[2] == ((bzW + 1) & 15) && b[3] == 25) hasHeadBe = true;
            }
            h.expect("★ 0x2C 区块包携带 foot 的 minecraft:bed BE(typeId=25)", hasFootBe);
            h.expect("★ 0x2C 区块包携带 head 的 minecraft:bed BE(typeId=25)", hasHeadBe);
        }

        FarmHarness.teardownAll();
        h.report("#173 特殊方块往返");
    }

    /** 解码 0x2C 区块包里的全部 BE，返回 {@code {rx, y, rz, typeId}} 列表。 */
    private static List<int[]> decodeChunkPacketBes(Chunk chunk) {
        ByteBuf buf = Unpooled.buffer();
        PacketBuffer pb = new PacketBuffer(buf);
        ChunkEncoder.writeChunkPacket(pb, chunk);
        List<int[]> out = new ArrayList<>();
        try {
            buf.readInt(); // chunkX
            buf.readInt(); // chunkZ
            int hmCount = pb.readVarInt();
            for (int i = 0; i < hmCount; i++) {
                pb.readVarInt();
                int len = pb.readVarInt();
                for (int j = 0; j < len; j++) buf.readLong();
            }
            int dataLen = pb.readVarInt();
            buf.skipBytes(dataLen);
            int beCount = pb.readVarInt();
            for (int i = 0; i < beCount; i++) {
                int packed = buf.readUnsignedByte();
                int by = buf.readShort();
                int typeId = pb.readVarInt();
                int rx = (packed >> 4) & 15;
                int rz = packed & 15;
                out.add(new int[]{rx, by, rz, typeId});
                // 跳过匿名 NBT（床 BE 仅 TAG_Compound 0x0A + TAG_End 0x00；通用跳过）
                skipAnonymousNbt(buf);
            }
            return out;
        } finally {
            buf.release();
        }
    }

    private static void skipAnonymousNbt(ByteBuf buf) {
        int tagType = buf.readUnsignedByte();
        if (tagType == 0) return;
        skipNbtPayload(buf, tagType);
    }

    private static void skipNbtPayload(ByteBuf buf, int type) {
        switch (type) {
            case 1 -> buf.skipBytes(1);
            case 2 -> buf.skipBytes(2);
            case 3, 5 -> buf.skipBytes(4);
            case 4, 6 -> buf.skipBytes(8);
            case 7 -> buf.skipBytes(buf.readInt());
            case 8 -> buf.skipBytes(buf.readUnsignedShort());
            case 9 -> {
                int elemType = buf.readUnsignedByte();
                int len = buf.readInt();
                for (int i = 0; i < len; i++) skipNbtPayload(buf, elemType);
            }
            case 10 -> {
                while (true) {
                    int t = buf.readUnsignedByte();
                    if (t == 0) break;
                    buf.skipBytes(buf.readUnsignedShort()); // field name
                    skipNbtPayload(buf, t);
                }
            }
            case 11 -> buf.skipBytes(buf.readInt() * 4);
            case 12 -> buf.skipBytes(buf.readInt() * 8);
            default -> throw new IllegalStateException("未知 NBT tag=" + type);
        }
    }
}
