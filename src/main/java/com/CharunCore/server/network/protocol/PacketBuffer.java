package com.CharunCore.server.network.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufOutputStream;
import org.cloudburstmc.nbt.NBTOutputStream;
import org.cloudburstmc.nbt.NbtMap;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public class PacketBuffer {
    private final ByteBuf buffer;

    public PacketBuffer(ByteBuf buffer) { this.buffer = buffer; }

    /** 尚未读取的字节数（用于往返编码/解码校验）。 */
    public int readableBytes() { return buffer.readableBytes(); }

    // ─────────────────────────────────────────────────────────────────────────
    // NBT WRITING
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Named NBT: writes byte(10) + short(0) + compound_payload + TAG_End.
     * writeValue(tag, 10) already writes the compound entries AND TAG_End,
     * so we don't add another byte(0) after it.
     *
     * Used for protocol fields that expect "full NBT" with type+name prefix.
     * Note: chunk heightmaps in 1.21.4+ use a different format (see ChunkEncoder).
     */
    public void writeNbt(NbtMap tag) {
        if (tag == null) { buffer.writeByte(0); return; }
        try {
            buffer.writeByte(10);
            //buffer.writeShort(0); // empty name
            ByteBufOutputStream bbos = new ByteBufOutputStream(buffer);
            NBTOutputStream nbtOut = new NBTOutputStream(new DataOutputStream(bbos));
            nbtOut.writeValue((Object) tag,10);
            buffer.writeByte(0);
            bbos.flush();
        } catch (IOException e) { e.printStackTrace(); }
    }

    /**
     * Anonymous NBT: writes ONLY the compound payload, as expected by protocol 774
     * for Text Component fields (system_chat, profileless_chat, etc.).
     *
     * The client reads anonymousNbt fields without a leading type byte or name.
     * cloudburstmc's writeValue(tag) writes compound entries + TAG_End(0x00)
     * automatically — exactly what we need.
     *
     * IMPORTANT: For a null/empty tag, writes byte(0) = TAG_End (empty compound).
     */
    public void writeAnonymousNbt(NbtMap tag) {
        if (tag == null) { buffer.writeByte(0); return; }
        try {
            buffer.writeByte(10);
            ByteBufOutputStream bbos = new ByteBufOutputStream(buffer);
            NBTOutputStream nbtOut = new NBTOutputStream(new DataOutputStream(bbos));
            nbtOut.writeValue((Object) tag);
            bbos.flush();
        } catch (IOException e) { e.printStackTrace(); }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // EXISTING METHODS — unchanged
    // ─────────────────────────────────────────────────────────────────────────

    public int readByte() { return buffer.readByte(); }
    public int readShort() { return buffer.readShort(); }

    public void writeVarInt(int value) {
        while ((value & -128) != 0) { buffer.writeByte(value & 127 | 128); value >>>= 7; }
        buffer.writeByte(value);
    }

    public static int varIntSize(int value) {
        int size = 1;
        while ((value & -128) != 0) { size++; value >>>= 7; }
        return size;
    }

    public void writeByteArray(byte[] data) { writeVarInt(data.length); buffer.writeBytes(data); }

    public int readInt() { return buffer.readInt(); }

    public void writeSlot(int id, int count) {
        if (count <= 0 || id <= 0) {
            writeVarInt(0);
        } else {
            writeVarInt(count);
            writeVarInt(id);
            writeVarInt(0);
            writeVarInt(0);
        }
    }

    /**
     * Item stack with a DataComponentPatch (1.21.11 wire format).
     * Layout: count VarInt, itemId VarInt, then DataComponentPatch =
     *   VarInt(nSet), VarInt(nRemoved), [for each set: componentId VarInt, value].
     * Empty patch = (0, 0) which matches the legacy writeSlot trailing pair.
     *
     * Component ids (data_component_type 注册表, 按 DataComponents 声明顺序):
     *   3  = minecraft:damage (物品已受损耐久, VarInt)
     *   6  = minecraft:custom_name (Optional<Component>)
     *   13 = minecraft:enchantments (ItemEnchantments: size + (id,level)* + showInTooltip)
     *   41 = minecraft:stored_enchantments (附魔书用)
     *   49 = minecraft:potion_contents
     *
     * enchants: map of (enchantmentRegistryId -> level); book=true writes
     *   stored_enchantments (id 41), else enchantments (id 13).
     * potion: (mobEffectId, amplifier, durationTicks); component id 49 = potion_contents.
     * damage: 已损失耐久值 (>0 才写); component id 3.
     */
    public void writeStackWithComponents(int id, int count,
            java.util.Map<Integer, Integer> enchants, boolean book,
            int potionEffectId, int potionAmp, int potionDuration) {
        writeStackWithComponents(id, count, enchants, book, potionEffectId, potionAmp, potionDuration, null, 0);
    }

    public void writeStackWithComponents(int id, int count,
            java.util.Map<Integer, Integer> enchants, boolean book,
            int potionEffectId, int potionAmp, int potionDuration, String customName) {
        writeStackWithComponents(id, count, enchants, book, potionEffectId, potionAmp, potionDuration, customName, 0);
    }

    public void writeStackWithComponents(int id, int count,
            java.util.Map<Integer, Integer> enchants, boolean book,
            int potionEffectId, int potionAmp, int potionDuration, String customName, int damage) {
        writeStackWithComponents(id, count, enchants, book, potionEffectId, potionAmp, potionDuration, customName, damage, -1, -1, -1);
    }

    /** #19 扩展: trimMaterial/trimPattern 为盔甲纹饰组件 (minecraft:trim, component id 54),
     *  值 = ArmorTrim(material holder VarInt, pattern holder VarInt); -1 表示无。
     *  potionRegistryId: minecraft:potion 注册表 holder id (水=0/凡品=1/浓稠=2/粗制=3 等), -1=无。
     *  用于水瓶等"无效果但有药水类型"的物品, 避免客户端渲染成"不可合成的药水"。 */
    public void writeStackWithComponents(int id, int count,
            java.util.Map<Integer, Integer> enchants, boolean book,
            int potionEffectId, int potionAmp, int potionDuration, String customName, int damage,
            int trimMaterial, int trimPattern) {
        writeStackWithComponents(id, count, enchants, book, potionEffectId, potionAmp, potionDuration, customName, damage, trimMaterial, trimPattern, -1);
    }

    public void writeStackWithComponents(int id, int count,
            java.util.Map<Integer, Integer> enchants, boolean book,
            int potionEffectId, int potionAmp, int potionDuration, String customName, int damage,
            int trimMaterial, int trimPattern, int potionRegistryId) {
        if (count <= 0 || id <= 0) { writeVarInt(0); return; }
        boolean hasEnch = enchants != null && !enchants.isEmpty();
        boolean hasPotion = potionEffectId > 0 || potionRegistryId >= 0;
        boolean hasName = customName != null && !customName.isEmpty();
        boolean hasDamage = damage > 0;
        boolean hasTrim = trimMaterial >= 0 && trimPattern >= 0;
        int nSet = (hasDamage ? 1 : 0) + (hasEnch ? 1 : 0) + (hasPotion ? 1 : 0) + (hasName ? 1 : 0) + (hasTrim ? 1 : 0);
        writeVarInt(count);
        writeVarInt(id);
        writeVarInt(nSet);
        writeVarInt(0); // removed count
        if (hasDamage) {
            // minecraft:damage (id 3): 已损失耐久值, VarInt。
            // 不写则客户端永远显示满耐久 -> 玩家误以为耐久不消耗。
            writeVarInt(3);
            writeVarInt(damage);
        }
        if (hasEnch) {
            // ItemEnchantments 组件值 (1.21.11): size VarInt + (id VarInt, level VarInt)* 。
            // 注意: 1.21.10+ 已移除 trailing show_in_tooltip boolean; 曾多写 1 字节
            // -> 客户端读下一个槽位时错位, 报 "No value with id 116" / "found N bytes extra"。
            writeVarInt(book ? 41 : 13);
            writeVarInt(enchants.size());
            for (java.util.Map.Entry<Integer, Integer> e : enchants.entrySet()) {
                writeVarInt(e.getKey());
                writeVarInt(e.getValue());
            }
        }
        if (hasPotion) {
            writeVarInt(49); // minecraft:potion_contents
            // PotionContents 组件值 (1.21.11): Optional<Holder<Potion>> + Optional<Integer> customColor
            //   + List<MobEffectInstance> + Optional<String> customName。
            if (potionRegistryId >= 0) {
                writeBoolean(true);  // potion holder 存在
                writeVarInt(potionRegistryId);
            } else {
                writeBoolean(false); // potion (optional Holder<Potion>) absent
            }
            writeBoolean(false); // customColor (optional Int) absent
            if (potionEffectId > 0) {
                // customEffects: list of MobEffectInstance
                writeVarInt(1);
                writeVarInt(potionEffectId);   // MobEffect holder registry id
                writeVarInt(potionAmp);        // amplifier
                writeVarInt(potionDuration);   // duration ticks
                writeBoolean(false);           // ambient
                writeBoolean(true);            // showParticles
                writeBoolean(true);            // showIcon
                writeBoolean(false);           // hiddenEffect (optional MobEffectInstance) absent
            } else {
                writeVarInt(0);                // 无 custom_effects
            }
            writeBoolean(false);           // customName (optional String) absent
        }
        if (hasName) {
            writeVarInt(6);  // minecraft:custom_name (声明顺序 id=6, 曾误用 4=UNBREAKABLE)
            // 组件值是 Component (NBT 标签), 不是 Optional<Component>。
            // custom_name 的 StreamCodec 直接写一个 NBT tag, 无 boolean 前缀;
            // 曾多写 writeBoolean(true) -> 客户端按 NBT 读到 0x01(TAG_BYTE) 而非 TAG_COMPOUND -> 解析失败踢出。
            writeAnonymousNbt(org.cloudburstmc.nbt.NbtMap.builder().putString("text", customName).build());
        }
        if (hasTrim) {
            // #19 minecraft:trim (component id 54): ArmorTrim = material(TrimMaterial holder) + pattern(TrimPattern holder)。
            // 原版 ArmorTrim.STREAM_CODEC = StreamCodec.composite(TrimMaterial.STREAM_CODEC, TrimPattern.STREAM_CODEC),
            // 二者均为 ByteBufCodecs.holder(registry, direct) —— 对 REFERENCE holder 仅写 VarInt(registryId+1), 无 present 布尔、无 tooltip 布尔。
            // trimMaterial/trimPattern 已是原版注册表 id（见 NetworkHandler.trimMaterialId/trimPatternId，取自 dumped_registries reg_4/reg_3.bin）。
            writeVarInt(54);
            writeVarInt(trimMaterial + 1);
            writeVarInt(trimPattern + 1);
        }
    }

    private static double lpSanitize(double d) {
        if (!Double.isFinite(d)) return 0.0;
        return Math.max(-1.7179869183E10, Math.min(1.7179869183E10, d));
    }

    private static long lpPack(double d) {
        return Math.round((d * 0.5 + 0.5) * 32766.0);
    }

    // ── 书本组件（edit_book 用）───────────────────────────────────────────
    // 组件 id 由 `ki`(DataComponents) 静态字段声明顺序枚举得到，并用已知锚点校验：
    //   damage=3 / custom_name=6 / enchantments=13 / stored_enchantments=41 /
    //   potion_contents=49 / trim=54  —— 全部与项目既有值吻合。
    /** 52 = minecraft:writable_book_pages（`dpk`）。 */
    public static final int COMP_WRITABLE_BOOK_PAGES = 52;
    /** 53 = minecraft:written_book_content（`dpl`）。 */
    public static final int COMP_WRITTEN_BOOK_CONTENT = 53;

    /**
     * 写 `Filterable<String>`：raw 值 + (boolean + 可选 filtered 值)。
     *
     * <p>`axx`(Filterable) 的流编码 = {@code aao.a(codec, raw, codec.apply(optional), filtered, ctor)}
     * —— 即先写 raw，再写一个 Optional。
     */
    private void writeFilterableString(String raw, String filtered) {
        writeString(raw == null ? "" : raw);
        if (filtered == null || filtered.isEmpty()) {
            writeBoolean(false);
        } else {
            writeBoolean(true);
            writeString(filtered);
        }
    }

    /**
     * `writable_book_pages`(id 52) 的载荷：
     * <pre>varint 页数 + 每页 Filterable&lt;String&gt;</pre>
     * 页数上限 100、每页上限 1024 字符（`dpk` 的 `aam.b(1024).a(aam.c(100))`）。
     */
    public void writeWritableBookPages(java.util.List<String> pages) {
        if (pages == null || pages.isEmpty()) { writeVarInt(0); return; }
        int n = Math.min(pages.size(), 100);
        writeVarInt(n);
        for (int i = 0; i < n; i++) {
            String pg = pages.get(i);
            writeFilterableString(pg == null ? "" : pg, null);
        }
    }

    /**
     * `written_book_content`(id 53) 的载荷（`dpl.j`）：
     * <pre>Filterable&lt;String&gt; title, String author, varint generation,
     * varint 页数 + 每页(Filterable&lt;Component&gt;), boolean resolved</pre>
     */
    public void writeWrittenBookContent(String title, String author, int generation,
                                        java.util.List<String> pages, boolean resolved) {
        writeFilterableString(title == null ? "" : title, null);   // title（≤32）
        writeString(author == null ? "" : author);                  // author
        writeVarInt(generation);                                    // generation
        int n = pages == null ? 0 : Math.min(pages.size(), 100);
        writeVarInt(n);
        for (int i = 0; i < n; i++) {
            String pg = pages.get(i);
            // 每页是一个 Component（NBT），Filterable = component + boolean + optional component
            writeAnonymousNbt(org.cloudburstmc.nbt.NbtMap.builder()
                .putString("text", pg == null ? "" : pg).build());
            writeBoolean(false);                                    // 无 filtered 变体
        }
        writeBoolean(resolved);                                      // resolved
    }

    public void writeVelocity(double vX, double vY, double vZ) {
        int sx = (int) Math.max(-32768, Math.min(32767, Math.round(vX * 8000.0)));
        int sy = (int) Math.max(-32768, Math.min(32767, Math.round(vY * 8000.0)));
        int sz = (int) Math.max(-32768, Math.min(32767, Math.round(vZ * 8000.0)));
        buffer.writeShort(sx);
        buffer.writeShort(sy);
        buffer.writeShort(sz);
    }

    // LpVec3 velocity encoding for the spawn_entity (add_entity) packet (1.21.11).
    // Mirrors Mojang net.minecraft.network.LpVec3.write exactly.
    // Zero magnitude writes a single 0 byte; non-zero writes 6 bytes (+ optional VarInt).
    public void writeLpVec3(double vX, double vY, double vZ) {
        double x = sanitizeLp(vX);
        double y = sanitizeLp(vY);
        double z = sanitizeLp(vZ);
        double max = Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z)));
        if (max < 3.051944088384301E-5) {
            buffer.writeByte(0);
            return;
        }
        long l1 = (long) Math.ceil(max);
        boolean continuation = ((l1 & 3L) != l1);
        long l2 = continuation ? (l1 & 3L | 4L) : l1;
        long l3 = packLp(x / l1) << 3L;
        long l4 = packLp(y / l1) << 18L;
        long l5 = packLp(z / l1) << 33L;
        long l6 = l2 | l3 | l4 | l5;
        buffer.writeByte((byte) (int) l6);
        buffer.writeByte((byte) (int) (l6 >> 8L));
        buffer.writeInt((int) (l6 >> 16L));
        if (continuation) {
            writeVarInt((int) (l1 >> 2L));
        }
    }

    private static double sanitizeLp(double d) {
        return !Double.isFinite(d) ? 0.0 : Math.max(-1.7179869183E10, Math.min(1.7179869183E10, d));
    }

    private static long packLp(double d) {
        return Math.round((d * 0.5 + 0.5) * 32766.0);
    }

    public void writeAngle(float degrees) {
        byte angle = (byte) (Math.floor(degrees * 256.0F / 360.0F) % 256);
        buffer.writeByte(angle);
    }

    public void writeTextComponent(String text, String color) {
        NbtMap component = NbtMap.builder().putString("text", text).putString("color", color).build();
        writeNbt(component);
    }

    public void writePlayerMetadata(byte flags, byte skinParts) {
        buffer.writeByte(0); writeVarInt(0); buffer.writeByte(flags);
        buffer.writeByte(17); writeVarInt(0); buffer.writeByte(skinParts);
        buffer.writeByte(0xFF);
    }

    public void writePosition(int x, int y, int z) {
        long packed = ((long)(x & 0x3FFFFFF) << 38) | ((long)(z & 0x3FFFFFF) << 12) | (long)(y & 0xFFF);
        buffer.writeLong(packed);
    }

    public int[] readPosition() {
        long val = buffer.readLong();
        int x = (int)(val >> 38);          // 26-bit signed
        int z = (int)(val << 26 >> 38);    // 26-bit signed (shift left 26 to discard x, then right 38)
        int y = (int)(val << 52 >> 52);    // 12-bit signed (lowest 12 bits)
        return new int[]{x, y, z};
    }

    public int readVarInt() {
        int value = 0, size = 0; byte b;
        while (true) {
            if (!buffer.isReadable()) return -1;
            b = buffer.readByte();
            value |= (b & 127) << (size++ * 7);
            if ((b & 128) != 128) break;
        }
        return value;
    }

    public String readString() {
        int len = readVarInt(); byte[] bytes = new byte[len]; buffer.readBytes(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public int readUnsignedShort() { return buffer.readUnsignedShort(); }
    public long readLong() { return buffer.readLong(); }


    /** VarLong 写入（原版 `FriendlyByteBuf.writeVarLong`）：0 ⇒ 1 字节，最大 10 字节。 */
    public void writeVarLong(long value) {
        while ((value & -128L) != 0L) {
            buffer.writeByte((int) (value & 127L) | 128);
            value >>>= 7;
        }
        buffer.writeByte((int) value);
    }

    /** VarLong 读取（原版 `FriendlyByteBuf.readVarLong`）。 */
    public long readVarLong() {
        long result = 0L;
        int shift = 0;
        byte b;
        do {
            b = buffer.readByte();
            result |= (long) (b & 127) << shift;
            shift += 7;
        } while (shift < 64 && (b & 128) != 0);
        return result;
    }
    public float readFloat() { return buffer.readFloat(); }
    public double readDouble() { return buffer.readDouble(); }
    public boolean readBoolean() { return buffer.readBoolean(); }

    public void writeString(String s) {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        writeVarInt(bytes.length); buffer.writeBytes(bytes);
    }

    public void writeBitSet(long[] longs) {
        writeVarInt(longs.length);
        for (long l : longs) buffer.writeLong(l);
    }

    public void writeLongArray(long[] array) {
        writeVarInt(array.length);
        for (long l : array) buffer.writeLong(l);
    }

    public void writeUUID(UUID uuid) {
        buffer.writeLong(uuid.getMostSignificantBits());
        buffer.writeLong(uuid.getLeastSignificantBits());
    }

    public void writeShort(int v) { buffer.writeShort(v); }
    public void writeInt(int i) { buffer.writeInt(i); }
    public void writeLong(long l) { buffer.writeLong(l); }
    public void writeDouble(double d) { buffer.writeDouble(d); }
    public void writeFloat(float f) { buffer.writeFloat(f); }
    public void writeBoolean(boolean b) { buffer.writeByte(b ? 1 : 0); }
    public void writeByte(int b) { buffer.writeByte(b); }
    public void writeRawBytes(byte[] bytes) { buffer.writeBytes(bytes); }

    /** 读定长原始字节（往返解码用例用：原版 `writeByteArray` = VarInt 长度 + 裸字节）。 */
    public byte[] readRawBytes(int len) {
        byte[] b = new byte[len];
        buffer.readBytes(b);
        return b;
    }

    /** 读 BitSet（原版 `FriendlyByteBuf.writeBitSet` = VarInt long 数 + 若干 long）。 */
    public long[] readBitSet() {
        int n = readVarInt();
        long[] out = new long[n];
        for (int i = 0; i < n; i++) out[i] = readLong();
        return out;
    }
    public ByteBuf getBuffer() { return buffer; }
}
