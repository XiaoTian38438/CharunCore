package com.CharunCore.server.network;

import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.world.chunk.Chunk;

public class ChunkEncoder {

    /**
     * 区块包 BE 列表里的 `packedXZ`（原版 `BlockEntityInfo.create`）：
     * {@code (x & 15) << 4 | (z & 15)} —— **x 在高半字节、z 在低半字节**。
     *
     * <p>★★★【#9】旧实现写成 {@code x | (z << 4)}（两半反了）⇒ 客户端按
     * {@code x = packed >> 4, z = packed & 15} 解包，把每个 BE 放到 **(z, x)** 上 ⇒
     * 告示牌/箱子/床这些**靠 block entity 渲染**的方块在原位置没有 BE ⇒ **重进后变透明**。
     * 字节码依据：`aeq$a.a(BlockEntity)` 里 `jw.b(x) << 4 | jw.b(z)`；解码在 `aeq.a(...)`：
     * `x = chunkX + jw.b(packed >> 4)`、`z = chunkZ + jw.b(packed)`。
     */
    /** 【红测】复现 #9 修复前的反向打包（x 在低半字节、z 在高半字节）。 */
    public static boolean LEGACY_BE_PACK = Boolean.getBoolean("charun.legacyBePack");

    public static int packBlockEntityXZ(int rx, int rz) {
        if (LEGACY_BE_PACK) return (rx & 15) | ((rz & 15) << 4);
        return ((rx & 15) << 4) | (rz & 15);
    }

    public static void writeChunkPacket(PacketBuffer pb, Chunk chunk) {
        pb.writeInt(chunk.getX());
        pb.writeInt(chunk.getZ());

        pb.writeVarInt(2);

        int heightmapOffset = -chunk.getMinY(); // y - minY (overworld: +64, nether/end: +0)
        long[] wsData = packHeightmap(chunk.getHeightmapWorldSurface(), heightmapOffset);
        long[] mbData = packHeightmap(chunk.getHeightmapMotionBlocking(), heightmapOffset);

        pb.writeVarInt(1); // Heightmap.Types.WORLD_SURFACE id
        pb.writeVarInt(wsData.length);
        for (long l : wsData) pb.writeLong(l);

        pb.writeVarInt(4); // Heightmap.Types.MOTION_BLOCKING id
        pb.writeVarInt(mbData.length);
        for (long l : mbData) pb.writeLong(l);

        chunk.write(pb);

        // blockEntities 数组: VarInt 计数 + 每项 [packedXZ(byte) | y(short) | typeId(varint) | tag(NBT)]
        // 原版 ClientboundLevelChunkPacketData.BlockEntityInfo 线序 (1.21.11):
        //   packedXZ = ((x & 15) << 4) | (z & 15);   y 为 short（世界 y）;  typeId 为
        //   block_entity_type 注册表 id;  tag 为不含 id/x/y/z 的更新数据。
        // Bug9: 位置一律取自 blockEntityMap 的 key —— 曾从 BE NBT 的 x/y/z 读取,
        // 而 createInitialBlockEntity 多数分支不写坐标 -> 全部发到 (0,0,0),
        // 客户端把 BE 实例化在错误位置, 原位置的告示牌/床等 BE 方块重进后透明。
        java.util.Map<Long, org.cloudburstmc.nbt.NbtMap> beMap = chunk.getBlockEntityMap();
        // Bug9 诊断开关: -Dcharun.debugBe=1 时打印区块包携带的 BE(名称/坐标/typeId)
        if (BE_DEBUG && !beMap.isEmpty()) {
            StringBuilder sb = new StringBuilder("[BE诊断] chunk(" + chunk.getX() + "," + chunk.getZ()
                + ") be=" + beMap.size() + ":");
            int n = 0;
            for (var entry : beMap.entrySet()) {
                if (n++ >= 4) { sb.append(" ..."); break; }
                long k = entry.getKey();
                int rx = (int)(k & 15), rz = (int)((k >> 4) & 15), yy = (int)((k >> 16) & 0xFFFF) - 64;
                String id = entry.getValue().getString("id", "?");
                sb.append(" ").append(id.replace("minecraft:", "")).append("@")
                  .append(rx).append(",").append(yy).append(",").append(rz);
            }
            System.out.println(sb);
        }
        pb.writeVarInt(beMap.size());
        for (java.util.Map.Entry<Long, org.cloudburstmc.nbt.NbtMap> beEntry : beMap.entrySet()) {
            long beKey = beEntry.getKey();
            int rx = (int) (beKey & 15);
            int rz = (int) ((beKey >> 4) & 15);
            int y = (int) ((beKey >> 16) & 0xFFFF) - 64;
            org.cloudburstmc.nbt.NbtMap be = beEntry.getValue();
            String id = be.getString("id", "minecraft:chest");
            if (id.startsWith("minecraft:")) id = id.substring(10);
            // 用 RegistryHelper.blockEntityTypeId 统一规范化(oak_sign->sign, *_bed->bed 等),
            // 旧私有 blockEntityTypeId 不规范化材质前缀 -> 告示牌/床等返回 chest -> 客户端渲染错误/透明。
            int typeId = com.CharunCore.server.utils.RegistryHelper.blockEntityTypeId(id);
            pb.writeByte((byte) packBlockEntityXZ(rx, rz));
            pb.writeShort(y);
            pb.writeVarInt(typeId);
            // tag: 去掉 id/x/y/z, 保留数据 (Items/CustomName/LootTable 等)。
            // 用 writeAnonymousNbt(byte(10)+entries+TAG_End), 与原版 NbtIo.writeAnyTag 一致;
            // writeNbt 尾部多写一个 0x00 会在 BE 连续数组里每项错位 1 字节。
            org.cloudburstmc.nbt.NbtMapBuilder builder = org.cloudburstmc.nbt.NbtMap.builder();
            for (String key : be.keySet()) {
                if (key.equals("id") || key.equals("x") || key.equals("y") || key.equals("z")) continue;
                Object val = be.get(key);
                if (val instanceof String || val instanceof Integer || val instanceof Long
                    || val instanceof Byte || val instanceof Short || val instanceof Float
                    || val instanceof Double || val instanceof org.cloudburstmc.nbt.NbtMap
                    || val instanceof org.cloudburstmc.nbt.NbtList
                    || val instanceof int[] || val instanceof long[] || val instanceof byte[]) {
                    builder.put(key, val);
                }
            }
            pb.writeAnonymousNbt(builder.build());
        }

        writeLightData(pb, chunk);
    }

        private static final boolean BE_DEBUG = Boolean.parseBoolean(System.getProperty("charun.debugBe", "0"));

    private static final byte[] SKY_FULL_SECTION = new byte[2048];
    static {
        java.util.Arrays.fill(SKY_FULL_SECTION, (byte) 0xFF);
    }

    static void writeLightData(PacketBuffer pb, Chunk chunk) {
        chunk.ensureLight();
        byte[][] sky = chunk.skyLightSections();
        byte[][] block = chunk.blockLightSections();
        int sections = chunk.getSectionCount();
        // 原版语义 (ClientboundLightUpdatePacketData): 掩码位 b 对应
        // light section = minLightSection + b，其中 minLightSection = minSectionY - 1。
        // 即 bit0 = 世界底下方 padding section, bit1..N = 数据 section, bit N+1 = 世界顶上方 padding。
        // Bug40: 曾把数据 section 锚在 bit0 -> 客户端把所有光照整体下移 16 格渲染,
        // 火把/萤石/岩浆光斑全部落在地下, 表现为"所有光源只亮一格"。
        int lightSections = sections + 2;

        long skyMask = 0, blockMask = 0, emptySky = 0, emptyBlock = 0;
        java.util.List<byte[]> skyArrays = new java.util.ArrayList<>(lightSections);
        java.util.List<byte[]> blockArrays = new java.util.ArrayList<>(lightSections);
        for (int b = 0; b < lightSections; b++) {
            if (b == 0) {
                emptySky |= 1L;
                emptyBlock |= 1L;
                continue;
            }
            if (b > sections) {
                skyMask |= 1L << b;
                skyArrays.add(SKY_FULL_SECTION);
                emptyBlock |= 1L << b;
                continue;
            }
            int i = LEGACY_LIGHT_ANCHOR ? b : b - 1;   // 红测：锚在 bit0
            if (i >= sections) continue;                // 红测：顶部 padding 位不再写
            byte[] s = sky[i];
            if (s != null && isNonZero(s)) { skyMask |= 1L << b; skyArrays.add(s); }
            else emptySky |= 1L << b;
            byte[] bl = block[i];
            if (bl != null && isNonZero(bl)) { blockMask |= 1L << b; blockArrays.add(bl); }
            else emptyBlock |= 1L << b;
        }

        pb.writeBitSet(bitSetToLongs(skyMask));
        pb.writeBitSet(bitSetToLongs(blockMask));
        pb.writeBitSet(bitSetToLongs(emptySky));
        pb.writeBitSet(bitSetToLongs(emptyBlock));

        pb.writeVarInt(skyArrays.size());
        for (byte[] arr : skyArrays) {
            pb.writeVarInt(2048);
            pb.writeRawBytes(arr);
        }
        pb.writeVarInt(blockArrays.size());
        for (byte[] arr : blockArrays) {
            pb.writeVarInt(2048);
            pb.writeRawBytes(arr);
        }
    }

    /**
     * 【红测开关】复现 #40 修复前的掩码锚点：把数据 section 锚在 **bit0**（正确是 bit1）。
     * 客户端会把整块光照下移 16 格渲染 ⇒ 表现为"所有光源只亮一格"。
     */
    public static boolean LEGACY_LIGHT_ANCHOR =
        Boolean.parseBoolean(System.getProperty("charun.legacyLightAnchor", "false"));

    /** 【用例入口】编码一次光照更新（0x2F 负载），供 `lightpacket` 往返解码校验。 */
    public static void writeLightUpdateForTest(PacketBuffer pb, Chunk chunk) {
        writeLightUpdate(pb, chunk);
    }

    static void writeLightUpdate(PacketBuffer pb, Chunk chunk) {
        pb.writeVarInt(chunk.getX());
        pb.writeVarInt(chunk.getZ());
        writeLightData(pb, chunk);
    }

    private static boolean isNonZero(byte[] arr) {
        for (byte b : arr) if (b != 0) return true;
        return false;
    }

    private static long[] bitSetToLongs(long mask) {
        if (mask == 0) return new long[0];
        return new long[]{mask};
    }

    /** block_entity_type 注册表 id（按原版 1.21.11 注册顺序, BlockEntityType.register 顺序）。
     *  用于 0x2C 区块包的 BE typeId 字段。 */
    private static int blockEntityTypeId(String name) {
        return switch (name) {
            case "furnace" -> 0;
            case "chest" -> 1;
            case "trapped_chest" -> 2;
            case "ender_chest" -> 3;
            case "jukebox" -> 4;
            case "dispenser" -> 5;
            case "dropper" -> 6;
            case "sign" -> 7;
            case "hanging_sign" -> 8;
            case "mob_spawner" -> 9;
            case "creaking_heart" -> 10;
            case "piston" -> 11;
            case "brewing_stand" -> 12;
            case "enchanting_table" -> 13;
            case "end_portal" -> 14;
            case "beacon" -> 15;
            case "skull" -> 16;
            case "daylight_detector" -> 17;
            case "hopper" -> 18;
            case "comparator" -> 19;
            case "banner" -> 20;
            case "structure_block" -> 21;
            case "end_gateway" -> 22;
            case "command_block" -> 23;
            case "shulker_box" -> 24;
            case "bed" -> 25;
            case "conduit" -> 26;
            case "barrel" -> 27;
            case "smoker" -> 28;
            case "blast_furnace" -> 29;
            case "lectern" -> 30;
            case "bell" -> 31;
            case "jigsaw" -> 32;
            case "campfire" -> 33;
            case "beehive" -> 34;
            case "sculk_sensor" -> 35;
            case "calibrated_sculk_sensor" -> 36;
            case "sculk_catalyst" -> 37;
            case "sculk_shrieker" -> 38;
            case "chiseled_bookshelf" -> 39;
            case "shelf" -> 40;
            case "brushable_block" -> 41;
            case "decorated_pot" -> 42;
            case "crafter" -> 43;
            case "trial_spawner" -> 44;
            case "vault" -> 45;
            case "test_block" -> 46;
            case "test_instance_block" -> 47;
            case "copper_golem_statue" -> 48;
            default -> 1; // 未知类型回退 chest
        };
    }

    /**
     * 打包 heightmap 为原版线格式。
     *
     * <p>★★★【#25 修复】旧实现有两个**真错误**（`TestChunkPacket` 的往返解码当场抓出）：
     * <ol>
     *   <li><b>打包布局错</b>：旧实现用"连续位流"（`bitOffset = i*9`，还会跨 long），
     *       256×9 bit ⇒ **36 个 long**。而原版 {@code SimpleBitStorage}（`bgy.a(int)` 字节码）
     *       是 {@code valuesPerLong = 64/bits = 7}、{@code cell = index/7}、
     *       {@code off = (index%7)*9}，**不跨 long** ⇒ {@code ceil(256/7) = 37} 个 long。
     *       客户端拿 36 个 long 去读第 252..255 项会越界（`data[36]`）。</li>
     *   <li><b>偏移符号反了</b>：原版存的是 {@code y + 1 - worldMinY}（`Heightmap.setHeight`），
     *       旧实现写成 {@code heightmap[i] - (-worldMinY)} = {@code y + 1 - 64}，
     *       主世界（worldMinY = -64）**整列低了 128 格**，绝大多数被 clamp 成 0。</li>
     * </ol>
     *
     * @param heightmap 每列的世界 y+1（见 {@code Chunk.computeHeightmaps}）
     * @param minYOffset 等于 {@code -chunk.getMinY()}（主世界 +64 / 下界末地 0）
     */
    /** 【#25 红测开关】复现旧行为：连续位流（36 个 long）+ 偏移符号写反。 */
    private static final boolean LEGACY_HEIGHTMAP = Boolean.getBoolean("charun.legacyHeightmap");

    private static long[] packHeightmapLegacy(int[] heightmap, int minYOffset) {
        int bitsPerEntry = 9;
        int longCount = (256 * bitsPerEntry + 63) / 64;
        long[] result = new long[longCount];
        for (int i = 0; i < 256; i++) {
            int value = heightmap[i] - minYOffset;
            if (value < 0) value = 0;
            if (value > 383) value = 383;
            int bitOffset = i * bitsPerEntry;
            int longIndex = bitOffset / 64;
            int bitIndex = bitOffset % 64;
            result[longIndex] |= ((long) value & ((1L << bitsPerEntry) - 1)) << bitIndex;
            if (bitIndex + bitsPerEntry > 64 && longIndex + 1 < longCount) {
                result[longIndex + 1] |= ((long) value & ((1L << bitsPerEntry) - 1)) >> (64 - bitIndex);
            }
        }
        return result;
    }

    private static long[] packHeightmap(int[] heightmap, int minYOffset) {
        if (LEGACY_HEIGHTMAP) return packHeightmapLegacy(heightmap, minYOffset);
        final int bitsPerEntry = 9;
        final int valuesPerLong = 64 / bitsPerEntry;                    // 7（原版口径）
        final int longCount = (256 + valuesPerLong - 1) / valuesPerLong; // 37
        final long mask = (1L << bitsPerEntry) - 1;
        long[] result = new long[longCount];

        for (int i = 0; i < 256; i++) {
            int value = heightmap[i] + minYOffset;   // ★ y+1 - worldMinY，worldMinY 为负 ⇒ 加
            if (value < 0) value = 0;
            if (value > 511) value = 511;            // 9 bit 上限（原版值域 0..384）
            int cell = i / valuesPerLong;
            int off = (i - cell * valuesPerLong) * bitsPerEntry;
            result[cell] |= ((long) value & mask) << off;
        }
        return result;
    }
}
