package com.CharunCore.server.world.entity;

import java.io.FileReader;
import java.nio.file.Paths;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.ExplosionEngine;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.light.LightEngine;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.nbt.NbtType;

public class EntityManager {
    private static final Map<Integer, Entity> entities = new ConcurrentHashMap<>();
    private static final Map<NetworkHandler, Set<Integer>> trackingFor = new ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger nextId =
        new java.util.concurrent.atomic.AtomicInteger(1000);
    private static final Random spawnRng = new Random();

    private static final double TRACK_RANGE = 64.0;
    private static final double TRACK_RANGE_SQ = TRACK_RANGE * TRACK_RANGE;

    /** 全服实体上限（防止内存泄漏/OOM）。超过此数不再生成新实体。 */
    private static final int MAX_ENTITIES = 2000;

    public static final int DRAGON_PART_COUNT = 8;
    private static final Map<Integer, Integer> partOwner = new ConcurrentHashMap<>();

    private static final Map<String, Integer> ENTITY_TYPE_IDS = new HashMap<>();
    static {
        try {
            String path = Paths.get("data", "entities.json").toString();
            JsonArray array = JsonParser.parseReader(new FileReader(path)).getAsJsonArray();
            for (JsonElement el : array) {
                JsonObject obj = el.getAsJsonObject();
                int id = obj.get("id").getAsInt();
                String name = obj.get("name").getAsString();
                ENTITY_TYPE_IDS.put(name, id);
            }
            System.out.println("[数据] 已加载 " + ENTITY_TYPE_IDS.size() + " 个实体类型定义");
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 entities.json: " + e.getMessage());
        }
    }

    public static int allocateId() {
        return nextId.getAndIncrement();
    }

    public static int allocateIdBlock(int count) {
        return nextId.getAndAdd(count);
    }

    public static void addEntity(Entity e) {
        // 实体数超限时不再加入（玩家和末影龙除外，防止 OOM）
        if (entities.size() >= MAX_ENTITIES && !(e instanceof EnderDragonEntity)) {
            return;
        }
        var spawnEvent = com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                new com.CharunCore.server.plugin.event.events.EntitySpawnEvent(e));
        if (spawnEvent.isCancelled()) return;
        entities.put(e.id, e);
        if (e instanceof EnderDragonEntity) {
            for (int i = 1; i <= DRAGON_PART_COUNT; i++) partOwner.put(e.id + i, e.id);
        }
    }

    /**
     * 客户端会为末影龙本地生成 8 个子部件, 其 entity id = 龙ID+1..龙ID+8。
     * 玩家攻击龙的头/身体时发来的是部件 ID, 这里映射回龙本体。
     */
    public static Entity resolveInteractTarget(int id) {
        Entity e = entities.get(id);
        if (e != null) return e;
        Integer owner = partOwner.get(id);
        return owner == null ? null : entities.get(owner);
    }

    // ══ 实体持久化 ══════════════════════════════════════════════════════════
    // 原版把实体写在所属区块 NBT 的 "entities" 列表里。此前 EntityManager 完全没有
    // 落盘路径(也没有 entities.dat), 于是重启后: 末地船挂鞘翅的展示框、潜影贝、所有生物、
    // 矿车与掉落物全部消失, 而区块方块仍在 —— 结构还在、框里的东西没了。
    /** 投射物/经验球/龙/玩家等瞬态或另有归属的实体不落盘。 */

    private static int chunkOf(double coord) { return (int) Math.floor(coord) >> 4; }

    public static java.util.List<NbtMap> serializeEntitiesInChunk(DimensionType dim, int cx, int cz) {
        java.util.List<NbtMap> out = new java.util.ArrayList<>();
        for (Entity e : entities.values()) {
            if (e.dim != dim) continue;
            if (chunkOf(e.x) != cx || chunkOf(e.z) != cz) continue;
            NbtMap m = entityToNbt(e);
            if (m != null) out.add(m);
        }
        return out;
    }

    /** 该区块是否有需要落盘的实体(卸载时即使区块未被标脏也必须存, 否则实体状态丢失)。 */
    public static boolean hasPersistentEntitiesInChunk(DimensionType dim, int cx, int cz) {
        for (Entity e : entities.values()) {
            if (e.dim != dim) continue;
            if (chunkOf(e.x) != cx || chunkOf(e.z) != cz) continue;
            if (isPersistent(e)) return true;
        }
        return false;
    }

    /** 区块卸载后移除已序列化落盘的持久实体，防止其在未加载区块中坠入虚空或在区块重载时重复生成。 */
    public static void unloadEntitiesInChunk(DimensionType dim, int cx, int cz) {
        java.util.List<Integer> toRemove = new java.util.ArrayList<>();
        for (Entity e : entities.values()) {
            if (e.dim != dim || !isPersistent(e)) continue;
            if (chunkOf(e.x) == cx && chunkOf(e.z) == cz) toRemove.add(e.id);
        }
        for (int id : toRemove) removeEntity(id);
    }

    private static boolean isPersistent(Entity e) {
        return e instanceof MobEntity || e instanceof ItemEntity
            || e instanceof ItemFrameEntity || e instanceof MinecartEntity;
    }

    private static NbtMapBuilder baseNbt(Entity e, String typeId) {
        NbtMapBuilder mb = NbtMap.builder()
            .putString("id", typeId)
            .putList("Pos", NbtType.FLOAT, java.util.List.of(
                (float) e.x, (float) e.y, (float) e.z))
            .putList("Motion", NbtType.DOUBLE, java.util.List.of(e.vx, e.vy, e.vz))
            .putList("Rotation", NbtType.FLOAT, java.util.List.of(e.yaw, e.pitch))
            .putShort("Fire", (short) Math.min(32767, Math.max(0, e.fireTicks)));
        if (!e.tags.isEmpty()) {
            mb.putList("Tags", NbtType.STRING, new java.util.ArrayList<>(e.tags));
        }
        return mb;
    }

    /** 装备槽专用: 空槽写成原版的 {@code minecraft:empty} 占位, 与模板 NBT 保持一致。 */
    private static NbtMap itemNbt(int itemId, int slot) {
        if (itemId <= 0) {
            return NbtMap.builder().putString("id", "minecraft:empty").build();
        }
        String name = BlockManager.itemIdToName(itemId);
        if (name == null || "unknown".equals(name)) name = "stone";
        return NbtMap.builder()
                .putString("id", "minecraft:" + name)
                .putByte("count", (byte) 1)
                .putByte("Slot", (byte) slot)
                .build();
    }

    private static NbtMap itemNbt(int itemId, int count, int damage,
                                  Map<Integer, Integer> enchants, String potion, String customName) {
        return itemNbt(itemId, count, damage, enchants, potion, customName,
                null, false, 0, -1, -1, null, null, null);
    }

    /** 完整组件版(ItemEntity 落盘用): 掉落物的附魔/药水/改名/耐久/纹饰/lore/
     *  不可破坏/发光/书页全部随实体持久化 —— 否则区块卸载后掉落的成书页全丢、
     *  带 lore 的物品重启变白板。 */
    private static NbtMap itemNbt(int itemId, int count, int damage,
                                  Map<Integer, Integer> enchants, String potion, String customName,
                                  String lore, boolean unbreakable, int glint,
                                  int trimMaterial, int trimPattern,
                                  String[] pages, String bookTitle, String bookAuthor) {
        String name = itemId > 0 ? BlockManager.itemIdToName(itemId) : null;
        if (name == null || "unknown".equals(name)) name = "stone";
        NbtMapBuilder ib = NbtMap.builder()
            .putString("id", "minecraft:" + name)
            .putByte("count", (byte) Math.max(1, Math.min(127, count)));
        NbtMapBuilder comp = NbtMap.builder();
        if (damage > 0) comp.putInt("damage", damage);
        if (potion != null) comp.putString("potion", potion);
        if (customName != null) comp.putString("custom_name", customName);
        if (enchants != null && !enchants.isEmpty()) {
            java.util.List<NbtMap> list = new java.util.ArrayList<>();
            for (var en : enchants.entrySet()) {
                String enName = BlockManager.getEnchantName(en.getKey());
                if (enName == null) continue;
                list.add(NbtMap.builder()
                    .putString("id", "minecraft:" + enName)
                    .putShort("lvl", (short) (int) en.getValue()).build());
            }
            if (!list.isEmpty()) comp.putList("enchantments", NbtType.COMPOUND, list);
        }
        if (lore != null) comp.putString("lore", lore);
        if (unbreakable) comp.putCompound("unbreakable", NbtMap.builder().build());
        if (glint != 0) comp.putInt("glint", glint);
        if (trimMaterial >= 0 && trimPattern >= 0) {
            comp.putString("trim_material", String.valueOf(trimMaterial));
            comp.putString("trim_pattern", String.valueOf(trimPattern));
        }
        if (pages != null && pages.length > 0) {
            comp.putList("book_pages", NbtType.STRING, new java.util.ArrayList<>(java.util.Arrays.asList(pages)));
        }
        if (bookTitle != null) {
            comp.putString("book_title", bookTitle);
            comp.putString("book_author", bookAuthor == null ? "" : bookAuthor);
        }
        NbtMap cm = comp.build();
        if (!cm.isEmpty()) ib.putCompound("components", cm);
        return ib.build();
    }

    /** 解析实体 NBT 里的物品 components(本地格式, 与 itemNbt 完整版互为逆运算)。
     *  ItemEntity 与 ItemFrameEntity 的读取共用 —— 展示框里的附魔书/成书
     *  区块重载后不得变白板。 */
    private static com.CharunCore.server.network.NetworkHandler.ItemMeta readItemCompsMeta(NbtMap comp) {
        java.util.Map<Integer, Integer> ench = new java.util.HashMap<>();
        java.util.List<NbtMap> enchList = comp.getList("enchantments", NbtType.COMPOUND);
        if (enchList != null && !enchList.isEmpty()) {
            for (NbtMap en : enchList) {
                String enName = en.getString("id", "");
                if (enName.startsWith("minecraft:")) enName = enName.substring(10);
                int eid = BlockManager.getEnchantId(enName);
                if (eid >= 0) ench.put(eid, (int) en.getShort("lvl", (short) 1));
            }
        }
        String lore = comp.containsKey("lore") ? comp.getString("lore") : null;
        boolean unbreakable = comp.containsKey("unbreakable");
        int glint = comp.containsKey("glint") ? comp.getInt("glint", 0) : 0;
        int trimM = -1, trimP = -1;
        if (comp.containsKey("trim_material")) {
            try {
                trimM = Integer.parseInt(comp.getString("trim_material"));
                trimP = Integer.parseInt(comp.getString("trim_pattern"));
            } catch (NumberFormatException ignored) {}
        }
        java.util.List<String> pg = comp.getList("book_pages", NbtType.STRING);
        String[] pages = (pg == null || pg.isEmpty()) ? null : pg.toArray(new String[0]);
        String bookTitle = comp.containsKey("book_title") ? comp.getString("book_title") : null;
        String bookAuthor = comp.containsKey("book_author") ? comp.getString("book_author") : null;
        com.CharunCore.server.network.NetworkHandler.ItemMeta m =
            com.CharunCore.server.network.NetworkHandler.ItemMeta.of(
                ench,
                comp.containsKey("potion") ? comp.getString("potion") : null,
                comp.containsKey("custom_name") ? comp.getString("custom_name") : null,
                comp.getInt("damage", 0), trimM, trimP, lore, unbreakable, glint);
        return (pages != null || bookTitle != null)
            ? m.withBook(pages == null ? null : java.util.Arrays.asList(pages), bookTitle, bookAuthor)
            : m;
    }

    /** 展示框内物品 → 内部 ItemMeta(供 DATA_ITEM 带组件写出)。 */
    private static com.CharunCore.server.network.NetworkHandler.ItemMeta frameItemMetaOf(ItemFrameEntity f) {
        return f.itemMeta();
    }

    /** 单个实体 → NBT; 非持久化类型返回 null。 */
    private static NbtMap entityToNbt(Entity e) {
        if (e instanceof MobEntity m) {
            NbtMapBuilder mb = baseNbt(e, "minecraft:" + m.entityName)
                .putFloat("Health", m.health)
                .putFloat("MaxHealth", m.maxHealth)
                .putBoolean("Baby", m.baby)
                .putBoolean("Sheared", m.sheared)
                .putBoolean("Tamed", m.tamed)
                .putBoolean("Sitting", m.sitting)
                .putBoolean("NoAI", m.noAI)
                .putInt("ConversionTime", m.cureTimer)
                .putInt("VillagerFood", m.villagerFood)
                .putBoolean("PersistenceRequired", m.persistRequired)
                .putInt("SlimeSize", m.slimeSize);
            // 状态效果必须随实体持久化: 僵尸村民治疗中的"虚弱"若丢失, 重启后治疗链会静默卡死
            if (!m.activeEffects.isEmpty()) {
                java.util.List<org.cloudburstmc.nbt.NbtMap> effs = new java.util.ArrayList<>();
                for (var en : m.activeEffects.entrySet()) {
                    effs.add(org.cloudburstmc.nbt.NbtMap.builder()
                        .putString("Id", en.getKey())
                        .putInt("Amp", en.getValue()[0])
                        .putInt("Ticks", en.getValue()[1])
                        .build());
                }
                mb.putList("MobEffects", org.cloudburstmc.nbt.NbtType.COMPOUND, effs);
            }
            // 原版 UUID 存法: OwnerMost/LeastSignificantBits 两个 long
            if (m.owner != null) mb.putLong("OwnerMost", m.owner.getMostSignificantBits())
                .putLong("OwnerLeast", m.owner.getLeastSignificantBits());
            // Bug38: 装备必须随实体持久化, 否则结构生物重进游戏就又变回空手
            boolean hasEq = false;
            for (int id : m.equipment) if (id > 0) { hasEq = true; break; }
            if (hasEq) {
                List<org.cloudburstmc.nbt.NbtMap> hands = new java.util.ArrayList<>();
                hands.add(itemNbt(m.equipment[MobEntity.SLOT_MAINHAND], 0));
                hands.add(itemNbt(m.equipment[MobEntity.SLOT_OFFHAND], 1));
                mb.putList("HandItems", org.cloudburstmc.nbt.NbtType.COMPOUND, hands);
                List<org.cloudburstmc.nbt.NbtMap> armors = new java.util.ArrayList<>();
                armors.add(itemNbt(m.equipment[MobEntity.SLOT_FEET], 0));
                armors.add(itemNbt(m.equipment[MobEntity.SLOT_LEGS], 1));
                armors.add(itemNbt(m.equipment[MobEntity.SLOT_CHEST], 2));
                armors.add(itemNbt(m.equipment[MobEntity.SLOT_HEAD], 3));
                mb.putList("ArmorItems", org.cloudburstmc.nbt.NbtType.COMPOUND, armors);
            }
            return mb.build();
        }
        if (e instanceof ItemEntity it) {
            return baseNbt(e, "minecraft:item")
                .putCompound("Item", itemNbt(it.itemId, it.count, it.itemDamage,
                    it.itemEnchants, it.itemPotion, it.itemCustomName,
                    it.itemLore, it.itemUnbreakable, it.itemGlint,
                    it.trimMaterial, it.trimPattern,
                    it.itemPages, it.itemBookTitle, it.itemBookAuthor))
                .putShort("Age", (short) Math.min(32767, Math.max(0, it.age)))
                .putShort("PickupDelay", (short) Math.min(32767, Math.max(0, it.pickupDelay)))
                .build();
        }
        if (e instanceof ItemFrameEntity f) {
            String frameTypeId = "glow_item_frame".equals(f.typeName)
                ? "minecraft:glow_item_frame" : "minecraft:item_frame";
            NbtMapBuilder fb = baseNbt(e, frameTypeId)
                .putInt("Facing", f.facing)
                .putInt("FrameRotation", f.frameRotation)
                .putBoolean("Fixed", f.fixed);
            if (f.itemId > 0) fb.putCompound("Item",
                // 完整组件: 展示框里的附魔书/成书/改名物品区块重载后不得变白板
                itemNbt(f.itemId, f.itemCount, f.itemDamage,
                    f.itemEnchants, f.itemPotion, f.itemCustomName,
                    f.itemLore, f.itemUnbreakable, f.itemGlint,
                    f.trimMaterial, f.trimPattern,
                    f.itemPages, f.itemBookTitle, f.itemBookAuthor));
            return fb.build();
        }
        if (e instanceof MinecartEntity mc) {
            NbtMapBuilder mb = baseNbt(e, "minecraft:minecart")
                .putString("Variant", mc.variant == null ? "minecart" : mc.variant)
                .putDouble("Fuel", mc.fuel);
            if (mc.invIds != null && mc.invCounts != null) {
                java.util.List<NbtMap> items = new java.util.ArrayList<>();
                for (int i = 0; i < mc.invIds.length && i < mc.invCounts.length; i++) {
                    if (mc.invIds[i] <= 0 || mc.invCounts[i] <= 0) continue;
                    items.add(itemNbt(mc.invIds[i], mc.invCounts[i], 0, null, null, null)
                        .toBuilder().putByte("Slot", (byte) i).build());
                }
                mb.putList("Items", NbtType.COMPOUND, items);
            }
            return mb.build();
        }
        return null;
    }

    /** 区块加载时恢复其实体(在 getChunk 的双检锁内调用, 不会重复恢复)。 */
    public static int restoreEntitiesFromNbt(DimensionType dim, NbtMap chunkNbt) {
        if (chunkNbt == null || !chunkNbt.containsKey("entities")) return 0;
        int n = 0;
        for (NbtMap m : chunkNbt.getList("entities", NbtType.COMPOUND)) {
            try {
                Entity e = entityFromNbt(dim, m);
                if (e != null) {
                    for (String t : m.getList("Tags", NbtType.STRING)) {
                        if (t != null && !e.tags.contains(t)) e.tags.add(t);
                    }
                    addEntity(e);
                    n++;
                }
            } catch (Exception ex) {
                System.err.println("[实体] 恢复失败: " + m.getString("id", "?") + " " + ex);
            }
        }
        return n;
    }

    /** /data get entity: 实体的完整原版风格序列化视图。 */
    public static NbtMap dumpEntity(Entity e) {
        NbtMap m = entityToNbt(e);
        if (m != null) return m;
        NbtMapBuilder b = baseNbt(e, "minecraft:" + (e.typeName == null ? "entity" : e.typeName));
        b.putFloat("Health", e.health);
        if (!e.tags.isEmpty()) b.putList("Tags", NbtType.STRING, new java.util.ArrayList<>(e.tags));
        return b.build();
    }

    /**
     * /data merge entity 与 /summon 的 NBT 落地: 只应用本核心真正支持的键,
     * 其余按原版行为忽略(原版同样只认已知标签)。返回被应用的键名列表。
     */
    public static java.util.List<String> applyEntityNbt(Entity e, NbtMap nbt) {
        java.util.List<String> applied = new java.util.ArrayList<>();
        if (nbt.containsKey("Health")) {
            e.health = Math.max(0.0f, nbt.getFloat("Health", e.health));
            applied.add("Health");
        }
        if (nbt.containsKey("Fire")) {
            e.fireTicks = nbt.getShort("Fire", (short) e.fireTicks);
            applied.add("Fire");
        }
        if (nbt.containsKey("air")) {
            e.airTicks = nbt.getShort("air", (short) e.airTicks);
            applied.add("air");
        }
        if (nbt.containsKey("Motion")) {
            e.vx = getD(nbt, "Motion", 0, e.vx);
            e.vy = getD(nbt, "Motion", 1, e.vy);
            e.vz = getD(nbt, "Motion", 2, e.vz);
            applied.add("Motion");
        }
        if (nbt.containsKey("Rotation")) {
            e.yaw = (float) getD(nbt, "Rotation", 0, e.yaw);
            e.pitch = (float) getD(nbt, "Rotation", 1, e.pitch);
            applied.add("Rotation");
        }
        if (nbt.containsKey("Tags")) {
            e.tags.clear();
            for (String t : nbt.getList("Tags", NbtType.STRING)) {
                if (t != null && !e.tags.contains(t)) e.tags.add(t);
            }
            applied.add("Tags");
        }
        if (nbt.containsKey("NoAI") && e instanceof MobEntity m) {
            m.noAI = nbt.getBoolean("NoAI", false);
            applied.add("NoAI");
        }
        if (nbt.containsKey("PersistenceRequired") && e instanceof MobEntity m) {
            m.persistRequired = nbt.getBoolean("PersistenceRequired", false);
            applied.add("PersistenceRequired");
        }
        if (nbt.containsKey("Age") && e instanceof MobEntity m) {
            int age = nbt.getInt("Age", 0);
            if (age < 0) {
                m.baby = true;
                m.width = Math.max(0.1, m.width * 0.5);
                m.height = Math.max(0.1, m.height * 0.5);
            }
            applied.add("Age");
        }
        // Bug38: 还原装备(与模板同构: HandItems 2 槽 / ArmorItems 4 槽[feet,legs,chest,head])。
        // 注意: entityFromNbt(读档) 与本方法(/data merge entity) 都要用, 故抽成共用。
        if (e instanceof MobEntity m && restoreEquipment(m, nbt)) applied.add("Equipment");
        return applied;
    }

    /**
     * 从 NBT 还原 {@link MobEntity} 的 6 槽装备。返回是否真的改动了装备。
     *
     * <p>Bug38: {@code HandItems} = [mainhand, offhand]；{@code ArmorItems} =
     * [feet, legs, chest, head]。空槽在存档里写成 {@code minecraft:empty},
     * 由 {@link #itemIdOf} 归零, 从而覆盖掉默认值而不是被跳过。
     */
    private static boolean restoreEquipment(MobEntity m, NbtMap nbt) {
        boolean touched = false;
        List<NbtMap> hand = nbt.getList("HandItems", NbtType.COMPOUND);
        if (hand != null) {
            if (hand.size() > 0) { m.setEquipment(MobEntity.SLOT_MAINHAND, itemIdOf(hand.get(0))); touched = true; }
            if (hand.size() > 1) { m.setEquipment(MobEntity.SLOT_OFFHAND, itemIdOf(hand.get(1))); touched = true; }
        }
        List<NbtMap> armor = nbt.getList("ArmorItems", NbtType.COMPOUND);
        if (armor != null) {
            for (int i = 0; i < 4 && i < armor.size(); i++) {
                m.setEquipment(2 + i, itemIdOf(armor.get(i)));
            }
            touched = true;
        }
        return touched;
    }

    /** NBT 物品 -> 物品 id；空槽/未知物品返回 0。 */
    private static int itemIdOf(NbtMap item) {
        if (item == null || item.isEmpty()) return 0;
        String in = item.getString("id");
        if (in == null || in.isEmpty()) return 0;
        if ("minecraft:empty".equals(in) || "empty".equals(in)) return 0;
        if (in.startsWith("minecraft:")) in = in.substring(10);
        return Math.max(0, BlockManager.getItemIdByName(in));
    }

    private static double getD(NbtMap m, String key, int idx, double def) {
        try {
            java.util.List<? extends Number> l = m.getList(key, NbtType.DOUBLE);
            if (l != null && l.size() > idx && l.get(idx) != null) return l.get(idx).doubleValue();
        } catch (Exception ignored) { }
        try {
            java.util.List<? extends Number> f = m.getList(key, NbtType.FLOAT);
            if (f != null && f.size() > idx && f.get(idx) != null) return f.get(idx).doubleValue();
        } catch (Exception ignored) { }
        return def;
    }

    private static Entity entityFromNbt(DimensionType dim, NbtMap m) {
        String rawId = m.getString("id", "");
        String type = rawId.startsWith("minecraft:") ? rawId.substring(10) : rawId;
        if (type.isEmpty() || "player".equals(type)) return null;
        double x = getD(m, "Pos", 0, 0), y = getD(m, "Pos", 1, 0), z = getD(m, "Pos", 2, 0);
        boolean appliedEquip = false;
        Entity e;
        switch (type) {
            case "item": {
                NbtMap item = m.getCompound("Item");
                if (item.isEmpty()) return null;
                String in = item.getString("id", "minecraft:stone");
                int iid = BlockManager.getItemIdByName(
                    in.startsWith("minecraft:") ? in.substring(10) : in);
                if (iid <= 0) return null;
                ItemEntity it = new ItemEntity(allocateId(), x, y, z, iid,
                    Math.max(1, item.getByte("count", (byte) 1)));
                NbtMap comp = item.getCompound("components");
                if (!comp.isEmpty()) it.applyItemMeta(readItemCompsMeta(comp));
                it.age = Math.max(0, (int) m.getShort("Age", (short) 0));
                it.pickupDelay = 10; // 重启后允许立即拾取
                e = it;
                break;
            }
            case "item_frame":
            case "glow_item_frame": {
                ItemFrameEntity f = new ItemFrameEntity(allocateId(), x, y, z,
                    m.getInt("Facing", 3));
                if ("glow_item_frame".equals(type)) f.typeName = "glow_item_frame";
                f.frameRotation = m.getInt("FrameRotation", 0);
                f.fixed = m.getBoolean("Fixed", false);
                NbtMap item = m.getCompound("Item");
                if (!item.isEmpty()) {
                    String in = item.getString("id", "");
                    int iid = BlockManager.getItemIdByName(
                        in.startsWith("minecraft:") ? in.substring(10) : in);
                    if (iid > 0) {
                        f.itemId = iid;
                        f.itemCount = Math.max(1, item.getByte("count", (byte) 1));
                        // 组件读回(与 ItemEntity 同一本地格式; 原来只读 id+count)
                        org.cloudburstmc.nbt.NbtMap fcomp = item.getCompound("components");
                        if (!fcomp.isEmpty()) f.applyItemMeta(readItemCompsMeta(fcomp));
                    }
                }
                e = f;
                break;
            }
            case "minecart": {
                MinecartEntity mc = new MinecartEntity(allocateId(),
                    m.getString("Variant", "minecart"), x, y, z);
                mc.fuel = m.getDouble("Fuel", 0.0);
                // 写入侧已序列化 Items, 读取侧此前漏接 -> 箱子/漏斗矿车内容物重启即丢
                if (mc.invIds != null && mc.invCounts != null && m.containsKey("Items")) {
                    for (NbtMap im : m.getList("Items", NbtType.COMPOUND)) {
                        String in = im.getString("id", "");
                        int iid = BlockManager.getItemIdByName(
                            in.startsWith("minecraft:") ? in.substring(10) : in);
                        if (iid <= 0) continue;
                        int slot = im.getByte("Slot", (byte) 0);
                        if (slot < 0 || slot >= mc.invIds.length) continue;
                        mc.invIds[slot] = iid;
                        mc.invCounts[slot] = Math.max(1, im.getByte("Count", (byte) 1));
                    }
                }
                e = mc;
                break;
            }
            default: {
                // 其余 id 一律按生物处理(zombie/creeper/shulker/…)
                MobEntity mo = new MobEntity(allocateId(), type, x, y, z);
                mo.maxHealth = m.getFloat("MaxHealth", mo.maxHealth);
                mo.health = m.getFloat("Health", mo.maxHealth);
                mo.baby = m.getBoolean("Baby", false);
                mo.sheared = m.getBoolean("Sheared", false);
                mo.tamed = m.getBoolean("Tamed", false);
                mo.sitting = m.getBoolean("Sitting", false);
                mo.noAI = m.getBoolean("NoAI", false);
                mo.cureTimer = m.getInt("ConversionTime", -1);
                mo.villagerFood = m.getInt("VillagerFood", 0);
                mo.persistRequired = m.getBoolean("PersistenceRequired", false) || mo.persistRequired;
                for (org.cloudburstmc.nbt.NbtMap em
                        : m.getList("MobEffects", org.cloudburstmc.nbt.NbtType.COMPOUND)) {
                    mo.addEffect(em.getString("Id", ""), em.getInt("Amp", 0), em.getInt("Ticks", 0));
                }
                mo.slimeSize = m.getInt("SlimeSize", mo.slimeSize);
                if (mo.slimeSize > 0) {
                    double s = 0.52 * mo.slimeSize + 0.32;
                    mo.width = s; mo.height = s;
                }
                if (m.containsKey("OwnerMost")) {
                    mo.owner = new java.util.UUID(m.getLong("OwnerMost", 0L),
                        m.getLong("OwnerLeast", 0L));
                }
                // Bug38: 装备必须在读档时还原。entityFromNbt 走自己的 switch 分支,
                // 不经过 applyEntityNbt(/data merge entity 的入口), 所以装备读取必须
                // 在这里显式接上 —— 否则模板生物只在内存里穿着装备, 重启读档又变空手。
                if (restoreEquipment(mo, m)) appliedEquip = true;
                e = mo;
                break;
            }
        }
        e.dim = dim;
        e.fireTicks = Math.max(0, (int) m.getShort("Fire", (short) 0));
        java.util.List<? extends Number> rot = m.getList("Rotation", NbtType.FLOAT);
        if (rot != null && rot.size() >= 2) {
            e.yaw = rot.get(0).floatValue();
            e.pitch = rot.get(1).floatValue();
        }
        e.vx = getD(m, "Motion", 0, 0);
        e.vy = getD(m, "Motion", 1, 0);
        e.vz = getD(m, "Motion", 2, 0);
        return e;
    }

    public static void removeEntity(int id) {
        Entity e = entities.remove(id);
        if (e == null) return;
        com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                new com.CharunCore.server.plugin.event.events.EntityDespawnEvent(e));
        if (e instanceof EnderDragonEntity) {
            for (int i = 1; i <= DRAGON_PART_COUNT; i++) partOwner.remove(e.id + i);
        }
        for (NetworkHandler handler : NetworkHandler.players.values()) {
            Set<Integer> seen = trackingFor.get(handler);
            if (seen == null || !seen.remove(id)) continue;
            if (handler.ctx == null) continue;
            handler.sendPacket(handler.ctx, 0x4B, pb -> {
                pb.writeVarInt(1);
                pb.writeVarInt(id);
            });
        }
    }

    /** Bug60: 仅移除客户端跟踪记录(不删实体) —— 玩家死亡移除模型后,
     *  重生时 syncTracking 会因 seen 不含该 id 而重新发送 spawn。 */
    public static void removeTrackingEverywhere(int eid) {
        for (Set<Integer> seen : trackingFor.values()) seen.remove(eid);
    }

    /**
     * 【测试/诊断】一次性清空全部实体、跟踪关系与末影龙部件归属。
     *
     * <p>用途：无头农场测试在**用例之间**回收内存 —— 前一个用例刷出的几十只生物
     * 若一直留在 {@link #entities} 里，会被后续每个 tick 继续驱动，累积到刷怪塔/
     * 末影人塔用例时直接把 JVM 撑爆（表现为整批测试在 EndermanFarm 段被 SIGTERM）。
     * 不清 {@code nextId}，保证跨用例实体 id 不复用。
     */
    public static void clearAll() {
        entities.clear();
        trackingFor.clear();
        partOwner.clear();
    }

    /** 只读访问全部实体(繁殖配对搜索用)。 */
    public static java.util.Map<Integer, Entity> getEntities() {
        return entities;
    }

    /** 两只同种可繁殖生物配对成功 → 在二者中点生成幼体。 */
    public static void spawnBaby(MobEntity a, MobEntity b) {
        double bx = (a.x + b.x) * 0.5 + 0.5;
        double by = Math.max(a.y, b.y);
        double bz = (a.z + b.z) * 0.5 + 0.5;
        MobEntity baby = new MobEntity(allocateId(), a.entityName, bx, by, bz);
        baby.dim = a.dim;
        baby.baby = true;
        baby.width *= 0.5;
        baby.height *= 0.5;
        baby.health = baby.maxHealth;
        addEntity(baby);
        broadcastBaby(baby);
    }

    /** 同步幼体标记(isBaby 元数据索引 17, BOOLEAN 序列化器 id 8, 1.21.11)。 */
    public static void broadcastBaby(MobEntity mob) {
        for (NetworkHandler handler : NetworkHandler.players.values()) {
            if (handler.ctx == null || handler.currentDim != mob.dim) continue;
            Set<Integer> seen = trackingFor.get(handler);
            if (seen == null || !seen.contains(mob.id)) continue;
            handler.sendPacket(handler.ctx, 0x61, pb -> { // entity_metadata/set_entity_data=0x61 (0x62=attach_entity/set_entity_link 栓绳包,固定 8 字节 2×i32; 曾误用 0x62 -> eid 大于 127 时载荷超出 8 字节, 客户端报 "N bytes extra" 断线)
                pb.writeVarInt(mob.id);
                pb.writeByte(17);
                pb.writeVarInt(8);               // BOOLEAN = 8（注册序 a,b,c,d,e,f,g,h,**k**=8）
                pb.writeBoolean(mob.baby);
                pb.writeByte(0xFF);
            });
        }
    }

    public static void onPlayerDisconnect(NetworkHandler handler) {
        trackingFor.remove(handler);
    }

    public static void onPlayerChangeDimension(NetworkHandler handler) {
        Set<Integer> seen = trackingFor.remove(handler);
        if (seen != null) seen.clear();
    }

    public static Collection<Entity> getAllEntities() {
        return entities.values();
    }

    public static Entity getEntity(int id) {
        return entities.get(id);
    }

    public static int countInDimension(DimensionType dim, Class<?> type) {
        int n = 0;
        for (Entity e : entities.values()) {
            if (e.dim == dim && type.isInstance(e)) n++;
        }
        return n;
    }

    /**
     * P4-4: 在指定位置生成可拾取的经验球实体(按原版面额拆分算法)。
     * 替代击杀时直接 addExperience 的写法, 使经验可被附近玩家争夺、被经验修补消耗。
     * NetworkHandler 击杀 mob 时应调用本方法代替直接 addExperience。
     *
     * @param dim 维度 id(对应 {@link DimensionType#id})
     */
    public static void spawnExperienceOrbs(double x, double y, double z, int amount, int dim) {
        spawnExperienceOrbs(x, y, z, amount, DimensionType.byId(dim));
    }

    /** 维度重载版本(直接传入 DimensionType)。 */
    public static void spawnExperienceOrbs(double x, double y, double z, int amount, DimensionType dim) {
        if (dim == null || amount <= 0) return;
        Random rng = new Random();
        int guard = 0;
        while (amount > 0 && guard++ < 120) {
            int v = amount >= 2477 ? 2477 : amount >= 1237 ? 1237 : amount >= 617 ? 617
                      : amount >= 307 ? 307 : amount >= 149 ? 149 : amount >= 73 ? 73
                      : amount >= 37 ? 37 : amount >= 17 ? 17 : amount >= 7 ? 7
                      : amount >= 3 ? 3 : 1;
            amount -= v;
            ExperienceOrbEntity orb = new ExperienceOrbEntity(allocateId(),
                x + (rng.nextDouble() - 0.5) * 1.5,
                y + rng.nextDouble() * 0.5,
                z + (rng.nextDouble() - 0.5) * 1.5, v);
            orb.dim = dim;
            orb.vx = (rng.nextDouble() - 0.5) * 0.1;
            orb.vy = rng.nextDouble() * 0.15;
            orb.vz = (rng.nextDouble() - 0.5) * 0.1;
            addEntity(orb);
        }
    }

    /** 在指定位置生成物品掉落实体（携带者与维度由调用方设置）。 */
    public static void spawnItemDrop(double x, double y, double z, int itemId, int count) {
        spawnItemDrop(x, y, z, itemId, count, null);
    }

    /** 带完整组件生成掉落物(展示框取出/打掉用: 附魔/改名/书页不丢)。 */
    public static void spawnItemDrop(double x, double y, double z, int itemId, int count,
                                     com.CharunCore.server.network.NetworkHandler.ItemMeta meta) {
        if (itemId <= 0 || count <= 0) return;
        ItemEntity drop = new ItemEntity(allocateId(), x, y, z, itemId, count);
        if (meta != null) drop.applyItemMeta(meta);
        com.CharunCore.server.plugin.event.EventManager.INSTANCE.fire(
                new com.CharunCore.server.plugin.event.events.ItemSpawnEvent(drop));
        addEntity(drop);
    }

    /** 掉落物 → 内部 ItemMeta(供元数据 DATA_ITEM 带组件写出)。 */
    private static com.CharunCore.server.network.NetworkHandler.ItemMeta itemMetaOf(ItemEntity it) {
        com.CharunCore.server.network.NetworkHandler.ItemMeta m =
            com.CharunCore.server.network.NetworkHandler.ItemMeta.of(
                it.itemEnchants, it.itemPotion, it.itemCustomName, it.itemDamage,
                it.trimMaterial, it.trimPattern,
                it.itemLore, it.itemUnbreakable, it.itemGlint);
        if (it.itemPages != null || it.itemBookTitle != null) {
            m = m.withBook(
                it.itemPages == null ? null : java.util.Arrays.asList(it.itemPages),
                it.itemBookTitle, it.itemBookAuthor);
        }
        return m;
    }

    /** 广播实体元数据(0x61)给跟踪它的所有玩家。 */
    public static void broadcastMetadata(Entity e) {
        for (NetworkHandler handler : NetworkHandler.players.values()) {
            if (handler.ctx == null || handler.currentDim != e.dim) continue;
            Set<Integer> seen = trackingFor.get(handler);
            if (seen == null || !seen.contains(e.id)) continue;
            if (e instanceof ItemFrameEntity frame) {
                handler.sendPacket(handler.ctx, 0x61, pb -> {
                    pb.writeVarInt(e.id);
                    // #50: 物品在索引 9(DATA_ITEM), 索引 8 是 DATA_DIRECTION, 写错会让客户端断线
                    pb.writeByte(9);
                    pb.writeVarInt(7);
                    // ★ 带 DataComponentPatch(与 sendSpawn 同一语义)
                    com.CharunCore.server.network.NetworkHandler.writeStackWithMeta(
                        pb, frame.itemId, frame.itemCount, frameItemMetaOf(frame));
                    pb.writeByte(10);       // DATA_ROTATION
                    pb.writeVarInt(1);
                    pb.writeVarInt(frame.frameRotation);
                    pb.writeByte(0xFF);
                });
            } else if (e instanceof FireworkRocketEntity fw) {
            handler.sendPacket(handler.ctx, 0x61, pb -> {
                pb.writeVarInt(e.id);
                if (fw.itemId > 0) {
                    pb.writeByte(8); // DATA_ID_FIREWORKS_ITEM
                    pb.writeVarInt(7); // ItemStack
                    com.CharunCore.server.network.NetworkHandler.writeStackWithMeta(pb, fw.itemId, 1, null);
                }
                pb.writeByte(9); // DATA_ATTACHED_TO_TARGET (OptionalInt)
                pb.writeVarInt(19);
                pb.writeVarInt(fw.attachedEntityId >= 0 ? fw.attachedEntityId + 1 : 0);
                pb.writeByte(10); // DATA_SHOT_AT_ANGLE (Boolean)
                pb.writeVarInt(8);
                pb.writeBoolean(fw.shotAtAngle);
                pb.writeByte(0xFF);
            });
        } else if (e instanceof EndCrystalEntity crystal) {
                handler.sendPacket(handler.ctx, 0x61, pb -> writeEndCrystalMetadata(pb, e.id, crystal));
            } else if (e instanceof LivingEntity le) {
                // ★【#12/#14 修复】这里原本只判 `MobEntity` —— 但**末影龙是 `LivingEntity`
                // 的直接子类、不是 `MobEntity`**，于是龙的血量元数据**从未广播**：
                // 客户端收不到 health=0 ⇒ 不播死亡动画（"击杀末影龙没有原版特效"）、
                // Boss 血条也不会随伤害刷新。放宽到 `LivingEntity` 即覆盖龙
                // （MobEntity 是其子类，行为不变）。
                handler.sendPacket(handler.ctx, 0x61, pb -> { // entity_metadata/set_entity_data=0x61 (0x62=attach_entity/set_entity_link 栓绳包,固定 8 字节 2×i32; 曾误用 0x62 -> eid 大于 127 时载荷超出 8 字节, 客户端报 "N bytes extra" 断线)
                    pb.writeVarInt(e.id);
                    // ★★★【命名牌 · 2026-10-22】客户端要看到名字必须同时发两项，
                    //   索引/序列化 id 均由 `cgk`(Entity) 的 <clinit> 与 `aly`(EntityDataSerializers)
                    //   的注册顺序在字节码上核对：
                    //     DATA_CUSTOM_NAME        = 索引 2，OPTIONAL_COMPONENT = 6
                    //     DATA_CUSTOM_NAME_VISIBLE= 索引 3，BOOLEAN            = 8
                    //   组件载荷用 **anonymousNbt**（0x0A + compound，无类型字节/名字前缀），
                    //   与 `AdvancementManager` 里已验证过的组件写法一致。
                    if (e instanceof MobEntity mob && mob.customName != null) {
                        writeCustomNameMetadata(pb, mob);
                    }
                    pb.writeByte(9);
                    pb.writeVarInt(3);
                    pb.writeFloat(le.health);
                    if (e instanceof MobEntity vm && "villager".equals(vm.entityName)) {
                        writeVillagerDataMetadata(pb, vm);
                    }
                    pb.writeByte(0xFF);
                });
            }
        }
    }

    /**
     * 写"自定义名"的两条 metadata 条目（不含结尾 0xFF）。
     *
     * <p>抽成独立方法是为了让无头用例能**对真实产出字节做往返解码断言**
     * （发送侧 ctx=null 会提前 return，抓不到包，只能直接校验编码）。
     *
     * <pre>
     * index 2  DATA_CUSTOM_NAME         type 6 (OPTIONAL_COMPONENT) → boolean(true) + anonymousNbt
     * index 3  DATA_CUSTOM_NAME_VISIBLE type 8 (BOOLEAN)            → true
     * </pre>
     */
    /**
     * ★★★【#152】末地水晶的元数据。
     *
     * <p>原版 `EndCrystal` **继承 `Entity`，不是 `LivingEntity`**：
     * <pre>
     *   DATA_BEAM_TARGET = 索引 8，OPTIONAL_BLOCK_POS
     *   DATA_SHOW_BOTTOM = 索引 9，BOOLEAN
     * </pre>
     * 而本项目让 `EndCrystalEntity extends LivingEntity`，于是落进了
     * "给 LivingEntity 写 index 9 = float(health)" 的分支 ⇒ 客户端在
     * `set_entity_data` 上报
     * <pre>
     *   Invalid entity data item type for field 9 on entity cyb['末地水晶']:
     *   old=true(class Boolean), new=1.0(class Float)
     * </pre>
     * 并**直接断线**（世界里存在水晶时必崩）。
     *
     * <p>⇒ 水晶必须走自己的分支：索引 9 写 **boolean**，绝不能写 float。
     */
    /**
     * ★★★【#164】村民的 `VillagerData` 元数据（**索引 17，序列化器 id 19**）。
     *
     * <p>实机"村民全部没职业"：服务端 `MobEntity.profession` 一直是有的（`initVillager`
     * 随机分配），但**从未下发过 `VillagerData`** ⇒ 客户端用默认值渲染 ⇒ 一律显示无业。
     *
     * <p>索引与 id 都是**从字节码逐层数出来的**，不是猜的：
     * <pre>
     *   cgk(Entity)         8 个 defineId  ⇒ 索引 0..7
     *   chl(LivingEntity)   7 个           ⇒ 索引 8..14（cd=health=**9**，与现有代码吻合）
     *   chn(Mob)            1 个           ⇒ 索引 15
     *   cht(PathfinderMob)  0 个
     *   dcw(AbstractVillager) 1 个 (cx)    ⇒ 索引 16
     *   dcx(Villager)       1 个 (cC)      ⇒ 索引 **17**，类型 `aly.t`
     * </pre>
     * `aly` 的 `static {}` 里序列化器按 a,b,c,… 顺序 putstatic（O/P 是别的类型要跳过），
     * 数到 `t` = 第 20 个 ⇒ **id 19**。
     *
     * <p>载荷（`dcy.d` 的 stream codec）：`VarInt type` + `VarInt profession` + `VarInt level`。
     * 职业 id 与类型 id 同样来自字节码里的注册顺序（见下方两个 switch）。
     */
    public static void writeVillagerDataMetadata(
            com.CharunCore.server.network.protocol.PacketBuffer pb, MobEntity mob) {
        pb.writeByte(18);                 // DATA_VILLAGER_DATA = **18**
                                         //   （客户端日志：field 17 是 Integer 型 —— 那是 AbstractVillager 的
                                         //    DATA_UNHAPPY；村民自己的 cC 访问器排在 18。写 17 会崩在
                                         //    "Invalid entity data item type for field 17"）
        pb.writeVarInt(18);               // VILLAGER_DATA = 18（注册序第 19 个 = `t`，类名 dcy；
                                         //  9 是 Rotation(3 个 float)，19 是 OPTIONAL_INT ——
                                         //  两者都会让客户端按错的 codec 解，直接断线）
        pb.writeVarInt(villagerTypeId(mob.villagerType));
        pb.writeVarInt(villagerProfessionId(mob.profession));
        pb.writeVarInt(Math.max(1, Math.min(5, mob.villagerLevel)));
    }

    /** 村民类型 id（`ddc` 静态字段声明顺序 = 注册顺序）。 */
    private static int villagerTypeId(String type) {
        if (type == null) return 2;
        return switch (type) {
            case "desert" -> 0;
            case "jungle" -> 1;
            case "savanna" -> 3;
            case "snow" -> 4;
            case "swamp" -> 5;
            case "taiga" -> 6;
            default -> 2;                 // plains
        };
    }

    /** 职业 id（`dda` 静态字段声明顺序 = 注册顺序；`none`=0）。 */
    private static int villagerProfessionId(String profession) {
        if (profession == null) return 0;
        String n = profession.startsWith("minecraft:") ? profession.substring(10) : profession;
        return switch (n) {
            case "armorer" -> 1;
            case "butcher" -> 2;
            case "cartographer" -> 3;
            case "cleric" -> 4;
            case "farmer" -> 5;
            case "fisherman" -> 6;
            case "fletcher" -> 7;
            case "leatherworker" -> 8;
            case "librarian" -> 9;
            case "mason" -> 10;
            case "nitwit" -> 11;
            case "shepherd" -> 12;
            case "toolsmith" -> 13;
            case "weaponsmith" -> 14;
            default -> 0;                 // none
        };
    }

    public static void writeEndCrystalMetadata(
            com.CharunCore.server.network.protocol.PacketBuffer pb, int eid, EndCrystalEntity c) {
        pb.writeVarInt(eid);
        pb.writeByte(9);                 // DATA_SHOW_BOTTOM
        pb.writeVarInt(8);               // BOOLEAN = 8（见 #187：注册序里 k=Boolean 是第 9 个 = 8；
                                         //  10 是 UUID，写 10 客户端会去读两个 long ⇒ 解码越界断线）
        pb.writeBoolean(c.showBottom);
        pb.writeByte(0xFF);
    }

    public static void writeCustomNameMetadata(
            com.CharunCore.server.network.protocol.PacketBuffer pb, MobEntity mob) {
        pb.writeByte(2);
        pb.writeVarInt(6);
        pb.writeBoolean(true);                 // Optional 存在位
        pb.writeAnonymousNbt(org.cloudburstmc.nbt.NbtMap.builder()
            .putString("text", mob.customName).build());
        pb.writeByte(3);
        pb.writeVarInt(8);
        pb.writeBoolean(true);                 // 名字始终可见
    }

    /**
     * 广播拴绳状态：`set_entity_link`（**0x62**）。
     *
     * <p>★ 载荷是 **两个 int（各 4 字节，共 8 字节）**，不是 varint —— 这条由项目此前
     * 踩过的断线事故定过（见 0x61 那行的注释）；`agq`(ClientboundSetEntityLinkPacket)
     * 反编译也是 `readInt/readInt`。
     *
     * <p>`destId = 0` 表示解开绳子（客户端据此销毁拴绳渲染）。
     */
    public static void broadcastLeash(Entity e) {
        int dest = (e instanceof MobEntity m) ? m.leashHolderEid : 0;
        for (NetworkHandler handler : NetworkHandler.players.values()) {
            if (handler.ctx == null || handler.currentDim != e.dim) continue;
            handler.sendPacket(handler.ctx, 0x62, pb -> {
                pb.writeInt(e.id);
                pb.writeInt(dest);
            });
        }
    }

    /**
     * 自然刷怪总开关。生产环境恒为 true; 无头测试/诊断关掉它, 否则夜间的测试场地
     * 会自己刷出僵尸/末影人, 把农场产出统计彻底搅乱。
     */
    public static volatile boolean NATURAL_SPAWNING = true;

    public static void tick() {
        java.util.List<Entity> toExplode = null;
        long tickNo = Main.worldAge;
        for (Entity e : entities.values()) {
            // B3: 远处实体降频 tick —— 距最近玩家 >32 格每 4 tick 一次, >64 格每 20 tick 一次。
            // /tp 或大范围加载后刷怪量暴涨, 全量逐刻 tick(AI+物理+查询)是主线程卡死(假死)的直接根因。
            if (e instanceof MobEntity m) {
                int interval = mobTickInterval(m);
                if (interval > 1 && (tickNo + e.id) % interval != 0) {
                    // B4: 降频只降 AI, 物理照跑 —— 曾整个 tick 跳过, 32 格外的生物
                    // 大部分时间完全静止(玩家看远处动物"站原地不动"的直接原因)。
                    try {
                        m.tickPhysics();
                        m.applyFluidPush();   // 水流推力必须在 AI/物理之后
                    } catch (Exception ex) {
                        System.err.println("[实体] tick 异常 id=" + e.id + ": " + ex);
                    }
                    continue;
                }
            }
            try {
                e.tick();
                // 【生电 F6】水流推力统一在 AI 之后施加(见 Entity.applyFluidPush 注释)
                e.applyFluidPush();
            } catch (Exception ex) {
                System.err.println("[实体] tick 异常 id=" + e.id + ": " + ex);
                if (System.getenv("ENTITY_DEBUG") != null) ex.printStackTrace();
            }
            if ("tnt".equals(e.typeName) && e.tntFuse >= 0) {
                e.tntFuse--;
                if (e.tntFuse <= 0) {
                    if (toExplode == null) toExplode = new java.util.ArrayList<>();
                    toExplode.add(e);
                }
            }
        }
        if (toExplode != null) {
            for (Entity tnt : toExplode) {
                removeEntity(tnt.id);
                ExplosionEngine.explode(tnt.dim, tnt.x, tnt.y + 0.5, tnt.z, 4.0f, true);
            }
        }
        syncTracking();

        if (NATURAL_SPAWNING) {
            if (spawnRng.nextInt(8) == 0) {
                trySpawnHostileMobs();
                trySpawnPhantoms();
            }
            if (spawnRng.nextInt(200) == 0) {
                trySpawnPassiveMobs();
            }
        }
        if (tickNo % 4 == 0) {
            despawnMobs();
        }
    }

    /** B3: 实体的 tick 间隔(按距最近玩家距离分级)。1=每刻, 4=远, 20=极远。 */
    private static int mobTickInterval(MobEntity m) {
        double nearestSq = Double.MAX_VALUE;
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.isDead || p.currentDim != m.dim) continue;
            double dx = m.x - p.x, dy = m.y - p.y, dz = m.z - p.z;
            double d = dx * dx + dy * dy + dz * dz;
            if (d < nearestSq) nearestSq = d;
        }
        if (nearestSq > 64.0 * 64.0) return 20;
        if (nearestSq > 32.0 * 32.0) return 4;
        return 1;
    }

    /** 自然消失: >128 格立即消失（含动物，作为防堆积的兜底）；
     *  32~128 格按原版节奏随机消失 —— **仅怪物**，动物按原版 {@code Animal.removeWhenFarAway=false} 不消失(#13)。
     *  村民与结构模板实体(persistRequired)永不消失。 */
    private static void despawnMobs() {
        for (Entity e : new java.util.ArrayList<>(entities.values())) {
            if (!(e instanceof MobEntity m)) continue;
            if (m.entityName.equals("villager")) continue;
            if (m.persistRequired) continue; // 结构模板实体(原版 PersistenceRequired) 永不消失
            double nearest = Double.MAX_VALUE;
            for (NetworkHandler p : NetworkHandler.players.values()) {
                if (p.isDead) continue;
                double dx = e.x - p.x, dy = e.y - p.y, dz = e.z - p.z;
                double d = dx * dx + dy * dy + dz * dz;
                if (d < nearest) nearest = d;
            }
            if (nearest > 128 * 128) {
                removeEntity(e.id);
                continue;
            }
            // 【#13 修复】动物不因距离消失 —— 原版 `Animal.removeWhenFarAway(...)` 恒返回 false，
            // 只有怪物才走 `MobCategory.MONSTER` 的 32~128 格随机淘汰。
            // 旧实现对**全部**非村民生物做随机淘汰，叠加"动物只在夜里生成"（见 lightOk）
            // 之后，世界里几乎见不到动物。这里保留 >128 格的兜底清理（防远处无限堆积），
            // 只去掉 32~128 格那一段 —— 那是玩家视野内、原版保证不会消失的区间。
            if (m.isPassive()) {
                m.despawnCounter = 0;
                continue;
            }
            if (nearest > 32 * 32) {
                m.despawnCounter++;
                // 约 30 秒后开始按概率消失(每刻 1/20)
                if (m.despawnCounter > 600 && spawnRng.nextInt(20) == 0) removeEntity(e.id);
            } else {
                m.despawnCounter = 0;
            }
        }
    }

    public static boolean hasSkyAccess(Entity e) {
        int bx = (int) Math.floor(e.x);
        int bz = (int) Math.floor(e.z);
        int top = e.dim.minY + e.dim.height - 1;
        for (int y = (int) Math.ceil(e.y) + 1; y <= top; y++) {
            // BUG8/BUG7: 用缓存只读, 避免生物 tick 时因未加载区块触发同步生成而卡死主线程
            int state = WorldManager.getBlockStateCached(e.dim, bx, y, bz);
            if (state == 0) continue;
            String n = BlockStateHelper.getName(state);
            if ("air".equals(n) || "cave_air".equals(n) || "void_air".equals(n)) continue;
            return false;
        }
        return true;
    }

    private static int surfaceLightLevel() {
        long dayTime = Main.dayTime;
        if (dayTime < 12500 || dayTime > 23000) return 15;
        if (dayTime < 13000 || dayTime > 22500) return 10;
        return 0;
    }

    /** 天空光衰减量(仿原版 skyDarken): 白天 0, 黄昏/黎明 5, 夜晚 11。 */
    private static int skyDarkenNow(DimensionType dim) {
        if (!dim.hasSkylight) return 0;
        long t = Main.dayTime;
        if (t < 12500 || t > 23000) return 0;
        if (t < 13000 || t > 22500) return 5;
        return 11;
    }

    private static final java.util.Set<String> LIGHT_EMITTERS = java.util.Set.of(
        "torch", "wall_torch", "glowstone", "lantern", "campfire", "soul_campfire",
        "redstone_torch", "redstone_wall_torch", "end_rod", "sea_pickle",
        "lava", "lava_cauldron", "shroomlight", "sea_lantern");

    /** 地下刷怪点周围是否有发光方块(近似光照检测, 使火把/荧石等能阻止刷怪)。 */
    private static boolean isLitNearby(DimensionType dim, int x, int y, int z) {
        for (int dy = -1; dy <= 2; dy++)
            for (int dx = -2; dx <= 2; dx++)
                for (int dz = -2; dz <= 2; dz++) {
                    int s = WorldManager.getBlockState(dim, x + dx, y + dy, z + dz);
                    if (s == 0) continue;
                    String n = BlockStateHelper.getName(s);
                    if (n != null && LIGHT_EMITTERS.contains(n)) return true;
                }
        return false;
    }

    /**
     * 在 (wx,wz) 列中找一个合法刷怪 Y 返回(脚底 Y)。
     * 原实现从世界顶向下扫描、只返回"列最高点", 导致主世界只在山顶刷、下界刷在基岩天花板。
     * 现改为: 从玩家参考高度(或随机高度)向下扫描寻找合法地表(包括地下洞穴),
     * 并对 hasCeiling 维度(下界)自地面向上兜底, 避免刷在天花板上。
     */
    private static int findSpawnY(DimensionType dim, int wx, int wz, double refY) {
        return findSpawnY(dim, wx, wz, refY,
            dim == DimensionType.THE_END ? LightRule.ANY : LightRule.DARK);
    }

    /**
     * 刷怪光照规则。原版 {@code SpawnPlacements} 对不同类别用**相反**的光照条件，
     * 旧实现一律套用"必须够黑"，导致被动物白天一只都刷不出来（见 #13）。
     */
    private enum LightRule {
        /** 怪物：必须够黑 —— 原版 {@code Monster.isDarkEnoughToSpawn}（方块光 ≤ 0..7）。 */
        DARK,
        /**
         * 动物：**必须够亮** —— 原版 {@code Animal.checkAnimalSpawnRules}
         * = {@code isBrightEnoughToSpawn} = {@code getRawBrightness(pos, 0) > 8}。
         * 这是与怪物**相反**的判据：动物在白天露天生成，夜里/洞里不生成。
         */
        BRIGHT,
        /** 不限光照 —— 末地末影人（原版豁免）、水生生物。 */
        ANY
    }

    /**
     * @param rule 光照规则（{@link LightRule}）。
     *   必须和地面判定一起在扫描循环内做 —— 曾先返回"列里第一个可站立点"再由调用方判光照,
     *   于是被照亮的屋顶/地表会把黑暗的洞穴、刷怪塔内部完全挡住(刷怪塔只在外顶刷、内部空转)。
     */
    private static int findSpawnY(DimensionType dim, int wx, int wz, double refY, LightRule rule) {
        int minY = dim.minY;
        int top = dim.minY + dim.height - 1;
        int start = (int) Math.min(top - 2, refY + 8.0);
        // 一半概率从整列随机高度开始, 增加洞穴/山体侧面刷怪多样性
        if (spawnRng.nextBoolean()) {
            start = minY + 2 + spawnRng.nextInt(Math.max(1, dim.height - 4));
        }
        if (start < minY + 2) start = minY + 2;
        for (int y = start; y >= minY; y--) {
            if (!validSpawnGround(dim, wx, y, wz)) continue;
            if (!lightOk(dim, wx, y + 1, wz, rule)) continue;
            return y + 1;
        }
        if (dim.hasCeiling) {
            for (int y = minY; y < top; y++) {
                if (!validSpawnGround(dim, wx, y, wz)) continue;
                if (!lightOk(dim, wx, y + 1, wz, rule)) continue;
                return y + 1;
            }
        }
        return -1;
    }

    /**
     * 按类别判定落点光照是否合格。
     *
     * <p>【#13 修复】原实现只有 `darkOnly` 一个布尔（= 要求够黑），被动物也传了 true ——
     * 而原版 {@code Animal.checkAnimalSpawnRules} 要求 {@code getRawBrightness(pos, 0) > 8}，
     * 即**必须够亮**，与怪物相反。后果：白天地表（光照 15）一只动物都刷不出来，
     * 夜里反而刷（规则被完全反转），叠加"动物也会被距离淘汰"后世界里几乎见不到动物。
     */
    private static boolean lightOk(DimensionType dim, int x, int y, int z, LightRule rule) {
        int light = lightAt(dim, x, y, z);
        return switch (rule) {
            case DARK -> light <= 7;
            case BRIGHT -> light > 8;    // 原版 isBrightEnoughToSpawn: rawBrightness > 8
            case ANY -> true;
        };
    }

    /**
     * 飞行生物（恶魂）的落点：整只必须待在**无碰撞的开阔空气**里。
     *
     * <p>【#29 修复】原版恶魂是 {@code FlyingMob}，注册的落点类型是
     * {@code SpawnPlacementTypes.NO_RESTRICTIONS}（"哪里都行"），真正的约束来自
     * {@code NaturalSpawner.isValidPositionForMob} 里的
     * {@code level.noCollision(entityType.getSpawnAABB(x,y,z))} —— 即
     * <b>4x4x4 的整只包围盒必须不与任何方块碰撞</b>。所以原版恶魂只出现在开阔空中
     * （下界岩浆海上方的巨大空腔、洞顶空间），绝不会卡在方块里。
     *
     * <p>旧实现让它走地面怪的 {@code findSpawnY}（"站在实心地面上的 2 格净空"），
     * 而 {@code MobEntity} 又漏了恶魂尺寸（退化成默认 0.6x1.95）→ 服务端认为它能塞进
     * 2 格小坑，客户端按 4x4x4 渲染 → 实机表现为"恶魂生成在地里"。
     *
     * <p>实测（{@code Probe29}，真实下界地形，6 轮 x 4000 刻）：修前 52 只恶魂里
     * <b>24 只（46%）</b>的 4x4x4 包围盒被方块占据。
     *
     * @param size 边长（恶魂 4）
     */
    private static int findAirSpawnY(DimensionType dim, int wx, int wz, double refY, int size) {
        int minY = dim.minY;
        int top = dim.minY + dim.height - 1;
        int start = (int) Math.min(top - size, refY + 16.0);
        if (start < minY + 1) start = minY + 1;
        for (int y = start; y >= minY + 1; y--) {
            if (airBoxFree(dim, wx, y, wz, size)) return y;
        }
        return -1;
    }

    /**
     * {@code size³} 的盒子是否全为空气。
     *
     * <p>实体坐标是 {@code (wx+0.5, y, wz+0.5)}，包围盒宽 {@code size} → 水平覆盖
     * {@code [wx - size/2, wx + size/2)}（向下取整后是 {@code wx-2 .. wx+1}，共 4 格），
     * 竖直从脚底 {@code y} 起 {@code size} 格。
     */
    private static boolean airBoxFree(DimensionType dim, int wx, int y, int wz, int size) {
        int half = size / 2;
        for (int dx = -half; dx < size - half; dx++)
            for (int dz = -half; dz < size - half; dz++)
                for (int dy = 0; dy < size; dy++)
                    if (!isAir(WorldManager.getBlockState(dim, wx + dx, y + dy, wz + dz))) return false;
        return true;
    }

    /** 原版 FlyingMob（需要"整只在空中"的落点）。 */
    private static boolean isFlyingMob(String type) {
        return "ghast".equals(type);
    }

    /** 原版刷怪光照: max(方块光, 天空光 - skyDarken)。 */
    private static int lightAt(DimensionType dim, int x, int y, int z) {
        int blockL = LightEngine.blockLight(dim, x, y, z);
        int skyL = LightEngine.skyLight(dim, x, y, z);
        return Math.max(blockL, skyL - skyDarkenNow(dim));
    }

    /** 合法刷怪地表: y 处为实心非液体方块, 且 y+1/y+2 为空气(可站立)。 */
    private static boolean validSpawnGround(DimensionType dim, int x, int y, int z) {        int s = WorldManager.getBlockState(dim, x, y, z);
        if (s == 0) return false;
        String n = BlockStateHelper.getName(s);
        if (n == null) return false;
        if (n.equals("air") || n.equals("cave_air") || n.equals("void_air")) return false;
        if (n.equals("water") || n.equals("lava")) return false;
        if (!isAir(WorldManager.getBlockState(dim, x, y + 1, z))) return false;
        if (!isAir(WorldManager.getBlockState(dim, x, y + 2, z))) return false;
        return true;
    }

    /** #39: 末地末影人生成净空 — 脚底(sy-1 已由 validSpawnGround 保证实心)上方 sy..sy+2 共 3 层、每层 3x3 全为空气。 */
    private static boolean endSpawnSpace(DimensionType dim, int sx, int sy, int sz) {
        for (int dy = 0; dy <= 2; dy++)
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    if (!isAir(WorldManager.getBlockState(dim, sx + dx, sy + dy, sz + dz))) return false;
        return true;
    }

    private static boolean isAir(int state) {
        if (state == 0) return true;
        String n = BlockStateHelper.getName(state);
        return n != null && (n.equals("air") || n.equals("cave_air") || n.equals("void_air"));
    }

    private static final boolean LEGACY_SPAWN_OVERRIDES =
        Boolean.getBoolean("charun.legacySpawnOverrides");

    private static String pickWeightedSpawn(
            java.util.List<com.CharunCore.server.worldgen.structure2.StructureRegistry.SpawnEntry> spawns) {
        int total = 0;
        for (var e : spawns) total += e.weight;
        if (total <= 0) return null;
        int roll = spawnRng.nextInt(total);
        int acc = 0;
        for (var e : spawns) {
            acc += e.weight;
            if (roll < acc) return e.type;
        }
        return spawns.get(0).type;
    }

    private static void trySpawnHostileMobs() {
        // 和平难度: 原版不生成敌对生物, 且已存在的会立刻消失。
        // 曾 difficulty 完全是装饰 -> 和平模式下夜里照样被僵尸围。
        if (Main.difficulty == 0) {
            despawnHostileMobs();
            return;
        }
        for (NetworkHandler player : NetworkHandler.players.values()) {
            // #39 修复: 原版创造/旁观模式生物照常生成(只是不主动攻击这些玩家)。
            // 曾跳过 gameMode 1/3 -> 创造模式测试末地时末影人永远不生成。
            if (player.isDead) continue;
            DimensionType dim = player.currentDim;

            int cap = hostileCapFor(dim);
            int mobCount = 0;
            for (Entity e : entities.values()) {
                if (!(e instanceof MobEntity m) || !countsAsHostile(m) || e.dim != dim) continue;
                double dx = e.x - player.x;
                double dz = e.z - player.z;
                if (dx * dx + dz * dz < 128 * 128) mobCount++;
            }
            if (mobCount > cap) continue;

            // P4-5: 每个触发允许刷多只(而非固定 1 只), 但受 per-chunk 上限约束
            int maxSpawns = Math.min(4, Math.max(1, (cap - mobCount) / 8 + 1));
            int done = 0;
            for (int attempt = 0; attempt < maxSpawns * 4 && done < maxSpawns; attempt++) {
                int angle = spawnRng.nextInt(360);
                int dist = 24 + spawnRng.nextInt(40); // 24~64 格
                int sx = (int) (player.x + Math.cos(Math.toRadians(angle)) * dist);
                int sz = (int) (player.z + Math.sin(Math.toRadians(angle)) * dist);
                if (!WorldManager.isChunkCached(dim, ((long) (sx >> 4) << 32) | ((sz >> 4) & 0xFFFFFFFFL))) continue;

                // G1: 检查水下神殿等水体 spawn_overrides (守卫者)
                if (!LEGACY_SPAWN_OVERRIDES && dim == DimensionType.OVERWORLD) {
                    int wy = findWaterY(dim, sx, sz, player.y);
                    if (wy >= 0) {
                        var wOv = com.CharunCore.server.worldgen.structure2.StructureManager2
                            .resolveSpawnOverride(dim, "monster", sx, wy, sz);
                        if (wOv != null && !wOv.spawns.isEmpty()) {
                            String wType = pickWeightedSpawn(wOv.spawns);
                            if (wType != null) {
                                int wPerChunk = 8;
                                if (hostileCountInChunk(dim, sx >> 4, sz >> 4) < wPerChunk) {
                                    MobEntity mob = new MobEntity(allocateId(), wType, sx + 0.5, wy, sz + 0.5);
                                    mob.dim = dim;
                                    mob.countsHostile = true;
                                    addEntity(mob);
                                    done++;
                                    continue;
                                }
                            }
                        }
                    }
                }

                // 光照判定已并入 findSpawnY(必须和地面判定一起扫描, 否则黑暗洞穴/刷怪塔
                // 会被上方被照亮的地表挡住)。末地特例(末影人无视光照)在 darkOnly 里处理。
                int sy = findSpawnY(dim, sx, sz, player.y);
                if (sy < 0) continue;

                int perChunkCap = dim == DimensionType.THE_END ? 5 : 8;
                if (hostileCountInChunk(dim, sx >> 4, sz >> 4) >= perChunkCap) continue; // per-chunk 上限

                String type = null;
                if (!LEGACY_SPAWN_OVERRIDES) {
                    var ov = com.CharunCore.server.worldgen.structure2.StructureManager2
                        .resolveSpawnOverride(dim, "monster", sx, sy, sz);
                    if (ov != null) {
                        if (ov.spawns.isEmpty()) continue; // 古城 / 试炼密室清空自然敌对刷怪
                        type = pickWeightedSpawn(ov.spawns);
                    }
                }
                if (type == null) {
                    String[] pool = hostilePoolFor(dim, biomeAt(dim, sx, sz));
                    // 凋灵骷髅只在下界堡垒内刷新(旧后备近似，仅在无结构数据时兜底)
                    if (dim == DimensionType.THE_NETHER && isFortressFloorAt(dim, sx, sy, sz)) {
                        pool = new String[]{"wither_skeleton", "wither_skeleton", "wither_skeleton",
                            "skeleton", "zombified_piglin"};
                    }
                    type = pool[spawnRng.nextInt(pool.length)];
                }
                // #39: 末地末影人需 solid ground + 上方 3x3x3 净空(光照已由末地特例豁免)。
                if (dim == DimensionType.THE_END && "enderman".equals(type)
                        && !endSpawnSpace(dim, sx, sy, sz)) continue;
                // 【#29】飞行生物（恶魂）改用"整只在开阔空中"的落点，覆盖上面按地面算出的 sy。
                // 放在选型之后是为了不打乱 spawnRng 的消费顺序（findAirSpawnY 不消耗随机数）。
                if (isFlyingMob(type)) {
                    int airY = findAirSpawnY(dim, sx, sz, player.y, 4);
                    if (airY < 0) continue;
                    sy = airY;
                }
                MobEntity mob = new MobEntity(allocateId(), type, sx + 0.5, sy, sz + 0.5);
                mob.dim = dim;
                mob.countsHostile = true; // #30: 经敌对刷怪器生成的中立怪(末影人/僵尸猪灵)计入上限并消失
                addEntity(mob);
                done++;
            }
        }
    }

    
    /** Bug30: 计入敌对容量/消失判定的统一谓词。末影人等中立生物按名称计入,
     *  否则旧实体(未设 countsHostile)既不占上限也永不消失 -> 末地无限堆积。 */
    /** 和平难度清场: 移除所有敌对生物(原版 Difficulty.PEACEFUL 语义)。 */
    private static void despawnHostileMobs() {
        java.util.List<Integer> doomed = new java.util.ArrayList<>();
        for (Entity e : entities.values()) {
            if (e instanceof MobEntity m && countsAsHostile(m)) doomed.add(e.id);
        }
        for (int id : doomed) removeEntity(id);
    }

    private static boolean countsAsHostile(MobEntity m) {
        if (m.isHostile() || m.countsHostile) return true;
        return switch (m.entityName) {
            case "enderman", "zombified_piglin", "piglin", "piglin_brute" -> true;
            default -> false;
        };
    }

    /**
     * 幻翼生成(原版 PhantomSpawner 语义): 连续 3 个游戏日不睡觉(≥72000 刻失眠)后,
     * 夜间在玩家上方 20~34 格、天光无遮挡处刷新, 数量随失眠天数上升并受难度上限约束。
     * 此前完全没有失眠计时与生成路径 -> 不睡觉零代价, 幻翼这个生物等于不存在。
     */
    private static void trySpawnPhantoms() {
        if (Main.difficulty == 0) return;
        long t = Main.dayTime % 24000L;
        if (t < 12542L || t > 23999L) return;              // 仅夜间
        for (NetworkHandler player : NetworkHandler.players.values()) {
            if (player.isDead || player.ctx == null) continue;
            if (player.gameMode == 1 || player.gameMode == 3) continue;
            DimensionType dim = player.currentDim;
            if (dim != DimensionType.OVERWORLD) continue;
            int since = player.insomniaTicks();
            if (since < 72000) continue;
            if (spawnRng.nextInt(4) != 0) continue;        // 节流(原版按累积概率)

            int existing = 0;
            for (Entity e : entities.values()) {
                if (!(e instanceof MobEntity m) || !"phantom".equals(m.entityName)) continue;
                if (e.dim != dim) continue;
                if (Math.abs(e.x - player.x) < 64 && Math.abs(e.z - player.z) < 64) existing++;
            }
            int cap = Main.difficulty >= 3 ? 3 : Main.difficulty == 2 ? 2 : 1;
            if (existing >= cap) continue;

            int want = Math.min(4, 1 + (since - 72000) / 24000);
            int count = 1 + spawnRng.nextInt(want);
            for (int i = 0; i < count && existing < cap; i++) {
                int px = (int) Math.floor(player.x) + spawnRng.nextInt(21) - 10;
                int pz = (int) Math.floor(player.z) + spawnRng.nextInt(21) - 10;
                int py = (int) Math.floor(player.y) + 20 + spawnRng.nextInt(15);
                if (py > dim.minY + dim.height - 2) continue;
                if (!phantomSpotFree(dim, px, py, pz)) continue;
                MobEntity ph = new MobEntity(allocateId(), "phantom", px + 0.5, py, pz + 0.5);
                ph.dim = dim;
                ph.countsHostile = true;
                addEntity(ph);
                existing++;
            }
        }
    }

    /** 落点为空气、且正上方直到世界顶无遮挡(天光 15) —— 原版幻翼要求能"看见天空"。 */
    private static boolean phantomSpotFree(DimensionType dim, int x, int y, int z) {
        if (WorldManager.getBlockStateCached(dim, x, y, z) != 0) return false;
        if (LightEngine.skyLight(dim, x, y, z) < 15) return false;
        return true;
    }

    private static void trySpawnPassiveMobs() {
        for (NetworkHandler player : NetworkHandler.players.values()) {
            if (player.isDead) continue;
            DimensionType dim = player.currentDim;
            if (dim != DimensionType.OVERWORLD) continue;

            int count = 0;
            for (Entity e : entities.values()) {
                if (!(e instanceof MobEntity m) || !m.isPassive() || e.dim != dim) continue;
                double dx = e.x - player.x;
                double dz = e.z - player.z;
                if (dx * dx + dz * dz < 96 * 96) count++;
            }
            if (count > 16) continue;

            // P4-8: 水生(鱿鱼)刷怪
            trySpawnAquatic(player);

            int angle = spawnRng.nextInt(360);
            int dist = 24 + spawnRng.nextInt(40);
            int baseX = (int) (player.x + Math.cos(Math.toRadians(angle)) * dist);
            int baseZ = (int) (player.z + Math.sin(Math.toRadians(angle)) * dist);

            // 群系专属的被动物池(原版按生物群系的 creature 生成标签)。
            // 曾固定 {cow,sheep,pig,chicken} -> 森林没有狼、平原没有马、沙漠没有兔,
            // 世界显得是空的, 驯养/坐骑/狐狸等玩法全部无从开始。
            String[] pool = passivePoolFor(biomeAt(dim, baseX, baseZ));
            String type = pool[spawnRng.nextInt(pool.length)];
            int herd = type.equals("chicken") ? 4 : 2 + spawnRng.nextInt(3);

            for (int i = 0; i < herd; i++) {
                int sx = baseX + spawnRng.nextInt(7) - 3;
                int sz = baseZ + spawnRng.nextInt(7) - 3;
                if (!WorldManager.isChunkCached(dim, ((long) (sx >> 4) << 32) | ((sz >> 4) & 0xFFFFFFFFL))) continue;
                // 【#13 修复】被动物必须用 BRIGHT（原版 Animal.checkAnimalSpawnRules:
                // rawBrightness > 8），曾误用 DARK -> 白天地表一只动物都刷不出来。
                int sy = findSpawnY(dim, sx, sz, player.y, LightRule.BRIGHT);
                if (sy < 0) continue;
                String spawnType = type;
                if (!LEGACY_SPAWN_OVERRIDES) {
                    var cOv = com.CharunCore.server.worldgen.structure2.StructureManager2
                        .resolveSpawnOverride(dim, "creature", sx, sy, sz);
                    if (cOv != null) {
                        if (cOv.spawns.isEmpty()) continue;
                        spawnType = pickWeightedSpawn(cOv.spawns);
                        if (spawnType == null) continue;
                    }
                }
                if (spawnType.equals(type)) {
                    int ground = WorldManager.getBlockState(dim, sx, sy - 1, sz);
                    String gname = BlockStateHelper.getName(ground);
                    // 原只允许 grass_block -> 雪原/沙漠永远刷不出兔子(雪块/沙地也算被动物生成地)
                    if (!"grass_block".equals(gname) && !"snow_block".equals(gname)
                            && !"sand".equals(gname) && !"coarse_dirt".equals(gname)) continue;
                }

                MobEntity mob = new MobEntity(allocateId(), spawnType, sx + 0.5, sy, sz + 0.5);
                mob.dim = dim;
                addEntity(mob);
            }
        }
    }

    /**
     * 群系 → 被动物生成池(对照原版各群系 creature 标签的成员, 只取本核心已有属性的类型)。
     * biomeId 取自 MultiNoiseBiomeSource 的注册表序号(与 DensityRouterChunkGenerator 的 B_* 一致)。
     */
    private static String[] passivePoolFor(int biomeId) {
        return switch (biomeId) {
            // 森林系: 狼 + 狐狸
            case 21, 20, 4, 36, 8, 60 -> new String[]{"wolf", "sheep", "pig", "cow", "chicken"};
            case 55, 48, 37, 38 -> new String[]{"wolf", "rabbit", "sheep", "pig", "chicken"};
            // 平原/向日葵平原/ Meadow: 马 + 驴
            case 40, 53, 32 -> new String[]{"horse", "donkey", "cow", "sheep", "pig", "chicken"};
            case 42, 43 -> new String[]{"horse", "donkey", "sheep", "cow", "pig"};
            // 雪地: 兔子为主
            case 46, 45, 47, 25, 23, 26 -> new String[]{"rabbit", "rabbit", "sheep", "pig"};
            // 沙漠/恶地: 兔子
            case 14, 0, 19, 64, 61, 62, 63 -> new String[]{"rabbit", "rabbit"};
            // 丛林: 豹猫 + 鹦鹉
            case 28, 50, 1 -> new String[]{"ocelot", "chicken", "pig", "sheep"};
            case 33 -> new String[]{"mooshroom", "mooshroom", "cow"};
            default -> new String[]{"cow", "sheep", "pig", "chicken"};
        };
    }

    // ── P4-5 / P4-8 辅助方法 ───────────────────────────────────────────────

    private static int hostileCapFor(DimensionType dim) {
        return switch (dim) {
            case THE_NETHER -> 40;
            // Bug30 二次收紧: 截图显示末地城区域末影人仍然爆多。
            // 末地敌对怪只有末影人一种 -> 全部容量都是它, 且每区块 8 只上限
            // 在城市跨几十区块时叠加成百只。降到 20/5 接近原版观感。
            case THE_END -> 20;
            default -> 50;
        };
    }

    private static int hostileCountInChunk(DimensionType dim, int cx, int cz) {
        int n = 0;
        for (Entity e : entities.values()) {
            if (!(e instanceof MobEntity m) || !countsAsHostile(m) || e.dim != dim) continue;
            if (((int) Math.floor(e.x) >> 4) == cx && ((int) Math.floor(e.z) >> 4) == cz) n++;
        }
        return n;
    }

    private static int biomeAt(DimensionType dim, int wx, int wz) {
        // BUG7: 用缓存只读, 避免刷怪时因未加载区块触发同步生成而卡死主 tick 线程
        var chunk = WorldManager.getChunkCached(dim, wx >> 4, wz >> 4);
        if (chunk == null) return 0;
        return chunk.getBiome(wx & 15, wz & 15);
    }

    /** 按维度 + 生物群系(项目自有 biome id)选择敌对种群权重池。
     *  Bug50: 原版烈焰人只从下界要塞刷怪笼生成, 不在任何自然生成列表 -> 已从下界池移除;
     *  下界按群系分池(原版 biomes spawns): 荒地=僵尸猪灵/恶魂, 灵魂沙谷=骷髅/恶魂/末影人,
     *  绯红森林=疣猪兽/猪灵/僵尸猪灵, 诡异森林=末影人, 玄武岩三角洲=岩浆怪/恶魂。 */
    /** 生成点是否落在下界砖(堡垒地板/墙体材料)上, 用于把凋灵骷髅限制在堡垒内刷新。 */
    private static boolean isFortressFloorAt(DimensionType dim, int x, int y, int z) {
        for (int dy = 0; dy >= -1; dy--) {
            int st = WorldManager.getBlockStateCached(dim, x, y + dy, z);
            if (st == 0) continue;
            String n = BlockStateHelper.getName(st);
            if (n != null && (n.equals("nether_bricks") || n.equals("chiseled_nether_bricks")
                    || n.equals("cracked_nether_bricks") || n.equals("red_nether_bricks")
                    || n.equals("nether_brick_stairs") || n.equals("nether_brick_fence"))) {
                return true;
            }
        }
        return false;
    }

    private static String[] hostilePoolFor(DimensionType dim, int biomeId) {
        if (dim == DimensionType.THE_NETHER)
            return switch (biomeId) {
                case 49 -> new String[]{"skeleton", "skeleton", "skeleton", "ghast", "enderman", "enderman"}; // soul_sand_valley
                case 7  -> new String[]{"hoglin", "hoglin", "zombified_piglin", "zombified_piglin", "piglin"}; // crimson_forest
                case 59 -> new String[]{"enderman", "enderman", "enderman", "enderman"};                       // warped_forest
                case 2  -> new String[]{"magma_cube", "magma_cube", "magma_cube", "ghast"};                    // basalt_deltas
                default -> new String[]{"zombified_piglin", "zombified_piglin", "zombified_piglin", "ghast"};  // nether_wastes
            };
        if (dim == DimensionType.THE_END)
            return new String[]{"enderman", "enderman", "enderman"};
        return switch (biomeId) {
            case 14 -> new String[]{"husk", "husk", "zombie", "spider", "skeleton"};       // 沙漠
            case 46, 48, 26 -> new String[]{"stray", "stray", "zombie", "spider"};          // 雪原/冰刺
            case 54, 31 -> new String[]{"zombie", "skeleton", "slime", "spider", "witch"};  // 沼泽/红树沼泽
            case 28, 50, 1 -> new String[]{"zombie", "spider", "skeleton"};                 // 丛林
            case 35, 29, 58, 22, 6, 9, 11, 12 -> new String[]{"drowned", "drowned", "zombie"}; // 海洋
            default -> new String[]{"zombie", "zombie", "skeleton", "creeper", "spider", "enderman"};
        };
    }

    /** P4-8: 在玩家附近水体中生成鱿鱼群。 */
    private static void trySpawnAquatic(NetworkHandler player) {
        if (spawnRng.nextInt(4) != 0) return; // 降低频率
        DimensionType dim = player.currentDim;
        int aquaticCount = 0;
        for (Entity e : entities.values()) {
            if (e instanceof MobEntity m && "squid".equals(m.entityName) && e.dim == dim) {
                double dx = e.x - player.x, dz = e.z - player.z;
                if (dx * dx + dz * dz < 64 * 64) aquaticCount++;
            }
        }
        if (aquaticCount > 6) return;
        for (int attempt = 0; attempt < 6; attempt++) {
            int angle = spawnRng.nextInt(360);
            int dist = 20 + spawnRng.nextInt(40);
            int sx = (int) (player.x + Math.cos(Math.toRadians(angle)) * dist);
            int sz = (int) (player.z + Math.sin(Math.toRadians(angle)) * dist);
            if (findWaterY(dim, sx, sz, player.y) < 0) continue;
            int group = 2 + spawnRng.nextInt(3);
            for (int i = 0; i < group; i++) {
                int ox = sx + spawnRng.nextInt(5) - 2;
                int oz = sz + spawnRng.nextInt(5) - 2;
                int oy = findWaterY(dim, ox, oz, player.y);
                if (oy < 0) continue;
                MobEntity mob = new MobEntity(allocateId(), "squid", ox + 0.5, oy, oz + 0.5);
                mob.dim = dim;
                addEntity(mob);
            }
            return;
        }
    }

    /** 在水中寻找合法生成 Y: y/y+1 为水, y-1 为固体(非水)。 */
    private static int findWaterY(DimensionType dim, int wx, int wz, double refY) {
        int minY = dim.minY;
        int top = dim.minY + dim.height - 1;
        int start = (int) Math.min(top - 2, refY + 6.0);
        if (start < minY + 2) start = minY + 2;
        for (int y = start; y >= minY; y--) {
            if (!isWater(dim, wx, y, wz)) continue;
            if (!isWater(dim, wx, y + 1, wz)) continue;
            if (isWater(dim, wx, y - 1, wz)) continue; // 下方须为固体
            return y;
        }
        return -1;
    }

    private static boolean isWater(DimensionType dim, int x, int y, int z) {
        return "water".equals(BlockStateHelper.getName(WorldManager.getBlockState(dim, x, y, z)));
    }

    /**
     * 掉落物位置同步周期（tick）。原版 `ServerEntity.updateInterval` 对掉落物是 **20**：
     * 客户端自己跑掉落物物理，服务端只在低频节点上校正一次。
     *
     * <p>★★★ 曾**每 tick** 发 `rel_entity_move(0x33)` —— 该包是相对**客户端当前位置**叠加的，
     * 而客户端同时还在跑自己的流体/重力物理 ⇒ 位移被算两遍 ⇒ 客户端冲过头，
     * 下一次同步又把它拉回 ⇒ 用户报的"水中掉落物来回抽搐；玩家离远了（收不到包）反而正常"。
     */
    public static int ITEM_SYNC_TICKS =
        Integer.getInteger("charun.itemSyncTicks", 20);

    /** 掉落物一次位置同步的决策结果（纯函数产物，便于无头对拍）。 */
    public record ItemSyncPlan(boolean send, double dx, double dy, double dz) {}

    /**
     * 纯函数：给定当前位置 / 上次同步位置 / 世界年龄 / 实体 id / 是否强制传送，
     * 决定本 tick 是否发位置同步、以及要发的**累计位移**。
     */
    public static ItemSyncPlan planItemSync(double x, double y, double z,
                                            double sx, double sy, double sz,
                                            int worldAge, int id, boolean teleport) {
        if (teleport) return new ItemSyncPlan(true, x - sx, y - sy, z - sz);
        int period = Math.max(1, ITEM_SYNC_TICKS);
        boolean due = Math.floorMod(worldAge + id, period) == 0;
        if (!due) return new ItemSyncPlan(false, 0, 0, 0);
        return new ItemSyncPlan(true, x - sx, y - sy, z - sz);
    }

    /**
     * 【#178】是不是"客户端靠插值渲染的投掷物"。
     *
     * <p>这类实体每 tick 都在动，客户端用 3 tick 插值才平滑；任何一次
     * `teleport_entity` 都会打断插值并强制吸附 ⇒ 实机"一卡一卡/一抖一抖"。
     * 它们**只要在动**就不该被周期重锚（停下来之后照常重锚，防止长期漂移）。
     */
    private static boolean isProjectile(Entity e) {
        if (e instanceof ArrowEntity || e instanceof FireworkRocketEntity) return true;
        String n = e.typeName;
        if (n == null) return false;
        return switch (n) {
            case "snowball", "egg", "ender_pearl", "trident", "experience_bottle",
                 "potion", "splash_potion", "lingering_potion", "fireball", "small_fireball",
                 "dragon_fireball", "wither_skull", "llama_spit", "shulker_bullet",
                 "fishing_bobber", "wind_charge", "breeze_wind_charge", "eye_of_ender",
                 "firework_rocket" -> true;
            default -> false;
        };
    }

    /** 【#178 红测】`-Dcharun.legacyProjectileTp=true`：恢复"每 60 tick 对投掷物也强制传送"。 */
    private static final boolean LEGACY_PROJECTILE_TP =
        Boolean.getBoolean("charun.legacyProjectileTp");

    private static void syncTracking() {
        // 先在每实体上统一计算本 tick 的移动增量(再对各玩家广播), 避免 prev 在第一个玩家处已归零。
        for (Entity e : entities.values()) {
            e.dxMove = e.x - e.prevX;
            e.dyMove = e.y - e.prevY;
            e.dzMove = e.z - e.prevZ;
            // Bug2 补充: 亚毫米级抖动(水中物品/生物物理的浮点残差)归零,
            // 否则静止实体每 tick 仍发增量包造成网络洪泛。
            if (Math.abs(e.dxMove) < 0.0005) e.dxMove = 0.0;
            if (Math.abs(e.dyMove) < 0.0005) e.dyMove = 0.0;
            if (Math.abs(e.dzMove) < 0.0005) e.dzMove = 0.0;
            // 仅当位移过大(>4 格)或首次同步(prevX 全 0)才用 full teleport(0x23);
            // 朝向变化由 entity_move_look(0x34) 携带, 不再触发全量传送。
            boolean tp = Math.abs(e.dxMove) > 4.0 || Math.abs(e.dyMove) > 4.0 || Math.abs(e.dzMove) > 4.0
                || (e.prevX == 0.0 && e.prevY == 0.0 && e.prevZ == 0.0);
            // Bug18: 每 60 tick 对所有实体错峰重锚定一次(原版 ClientboundTeleportEntity 同步周期)。
            // 曾只发相对增量 -> 客户端本地模拟与服务端积分发散, 水中掉落物"看得见捡不到"。
            // Bug18 三轮: 掉落物客户端本地模拟流体(顺水漂), 服务端每 60 tick 无条件传送会
            // 把已漂走的物品猛拉回服务端位置(注入服务端残余速度) -> "水中掉落物来回抽搐"。
            // 改为: 掉落物仅当本 tick 位移/漂移较大(>1 格)时才重锚定, 小漂移交给客户端模拟。
            if (com.CharunCore.server.Main.worldAge % 60 == e.id % 60) {
                double stepLen = Math.abs(e.dxMove) + Math.abs(e.dyMove) + Math.abs(e.dzMove);
                // ★★★【#178】**快速飞行的投掷物不要周期重锚**。
                //   箭/雪球/末影珍珠每 tick 走 2~3 格，客户端靠 `rel_entity_move` 做 3 tick 插值
                //   才平滑；每 60 tick 插一个 `teleport_entity`(0x23) 会**打断插值**并且强制吸附，
                //   实机就表现为"投掷物一卡一卡、一抖一抖，但抛物线轨迹是对的"（轨迹对正是因为它
                //   只影响插值/渲染，不影响服务端物理）。慢速实体仍按原逻辑重锚（防止长期漂移）。
                boolean fastProjectile = isProjectile(e) && stepLen > 0.05 && !LEGACY_PROJECTILE_TP;
                if (!fastProjectile
                        && (!(e instanceof ItemEntity) || stepLen > 1.0)) {
                    tp = true;
                }
            }
            e.needsTeleport = tp;
            e.needHeadRot = (e.yaw != e.prevYaw);
            if (e instanceof ItemEntity) {
                ItemSyncPlan plan = planItemSync(e.x, e.y, e.z, e.syncX, e.syncY, e.syncZ,
                    (int) com.CharunCore.server.Main.worldAge, e.id, tp);
                e.syncDue = plan.send();
                e.syncDx = plan.dx();
                e.syncDy = plan.dy();
                e.syncDz = plan.dz();
            } else {
                e.syncDue = false;
            }
        }

        for (NetworkHandler handler : NetworkHandler.players.values()) {
            if (handler.ctx == null) continue;
            Set<Integer> seen = trackingFor.computeIfAbsent(handler, k -> ConcurrentHashMap.newKeySet());

            for (Entity e : entities.values()) {
                if (e.id == handler.eid) continue;
                // #37 末影龙: 主岛盘旋半径可达 100+ 格, 远超普通实体 64 格跟踪范围。
                // 曾按统一 TRACK_RANGE=64 -> 玩家进末地后龙不在跟踪内, spawn 包永不发送,
                // 只见 boss bar 血条看不见龙模型。对龙用大范围跟踪(覆盖整个主岛)。
                double rangeSq = (e instanceof EnderDragonEntity) ? 256.0 * 256.0 : TRACK_RANGE_SQ;
                boolean inRange = e.dim == handler.currentDim
                    && sqDist(e, handler) <= rangeSq;

                if (inRange && seen.add(e.id)) {
                    sendSpawn(handler, e);
                } else if (!inRange && seen.remove(e.id)) {
                    final int rid = e.id;
                    handler.sendPacket(handler.ctx, 0x4B, pb -> {
                        pb.writeVarInt(1);
                        pb.writeVarInt(rid);
                    });
                }

                if (!inRange) continue;
                sendMove(handler, e);
            }

            seen.removeIf(id -> !entities.containsKey(id));
        }

        for (Entity e : entities.values()) {
            e.prevX = e.x; e.prevY = e.y; e.prevZ = e.z;
            e.prevYaw = e.yaw; e.prevPitch = e.pitch;
            // ★ 掉落物：本 tick 真发过同步才推进"上次同步位置"（否则累计位移会被吃掉）。
            if (e instanceof ItemEntity && e.syncDue) {
                e.syncX = e.x; e.syncY = e.y; e.syncZ = e.z;
            }
        }
    }

    private static double sqDist(Entity e, NetworkHandler h) {
        double dx = e.x - h.x;
        double dz = e.z - h.z;
        return dx * dx + dz * dz;
    }

    private static void sendMove(NetworkHandler handler, Entity e) {
        // 原版: 正常实体移动用轻量增量包, 远比 sync_entity_position(0x23) 全量双精度传送轻量
        // (曾误用 0x23 -> 每实体每 tick 发 54 字节 X 数百实体 => 客户端网络线程堵塞, FPS 骤降)。
        // dxMove/dyMove/dzMove 由 syncTracking 在外层统一计算, 此处直接广播不修改。
        // 完全静止且朝向无变化且已同步过 -> 不发任何包(进一步减负)。
        if (!e.needsTeleport && !e.needHeadRot && e.yaw == e.prevYaw && e.pitch == e.prevPitch
                && e.dxMove == 0.0 && e.dyMove == 0.0 && e.dzMove == 0.0 && e.syncedOnce) {
            return;
        }
        // ★★★【#18】掉落物：客户端自己跑物理 ⇒ **不能每 tick 发增量**，只在低频节点发**累计位移**。
        //   旧实现每 tick 发 `rel_entity_move(0x33)`，而该包相对客户端当前位置叠加，
        //   客户端自己又在动 ⇒ 位移算两遍 ⇒ 冲过头 → 下次同步拉回 ⇒ "水中掉落物来回抽搐"。
        if (e instanceof ItemEntity) {
            if (!e.syncDue) {
                if (e.needHeadRot) {
                    handler.sendPacket(handler.ctx, 0x51, pb -> {
                        pb.writeVarInt(e.id);
                        pb.writeByte((byte) (int) (e.yaw * 256.0f / 360.0f));
                    });
                }
                e.syncedOnce = true;
                return;
            }
            if (e.needsTeleport) {
                handler.sendPacket(handler.ctx, 0x23, pb -> {
                    pb.writeVarInt(e.id);
                    pb.writeDouble(e.x); pb.writeDouble(e.y); pb.writeDouble(e.z);
                    pb.writeDouble(e.vx); pb.writeDouble(e.vy); pb.writeDouble(e.vz);
                    pb.writeFloat(e.yaw); pb.writeFloat(e.pitch);
                    pb.writeBoolean(e.onGround);
                });
            } else {
                // 累计位移（自上次同步以来），不是本 tick 位移
                handler.sendPacket(handler.ctx, 0x33, pb -> {
                    pb.writeVarInt(e.id);
                    pb.writeShort((int) Math.round(e.syncDx * 4096.0));
                    pb.writeShort((int) Math.round(e.syncDy * 4096.0));
                    pb.writeShort((int) Math.round(e.syncDz * 4096.0));
                    pb.writeBoolean(e.onGround);
                });
            }
            if (e.needHeadRot) {
                handler.sendPacket(handler.ctx, 0x51, pb -> {
                    pb.writeVarInt(e.id);
                    pb.writeByte((byte) (int) (e.yaw * 256.0f / 360.0f));
                });
            }
            e.syncedOnce = true;
            return;
        }
        // ★★★【#18】掉落物：客户端自己跑物理 ⇒ **不能每 tick 发增量**，只在低频节点发**累计位移**。
        //   旧实现每 tick 发 `rel_entity_move(0x33)`，而该包相对客户端当前位置叠加，
        //   客户端自己又在动 ⇒ 位移算两遍 ⇒ 冲过头 → 下次同步拉回 ⇒ "水中掉落物来回抽搐"。
        if (e instanceof ItemEntity) {
            if (!e.syncDue) {
                if (e.needHeadRot) {
                    handler.sendPacket(handler.ctx, 0x51, pb -> {
                        pb.writeVarInt(e.id);
                        pb.writeByte((byte) (int) (e.yaw * 256.0f / 360.0f));
                    });
                }
                e.syncedOnce = true;
                return;
            }
            if (e.needsTeleport) {
                handler.sendPacket(handler.ctx, 0x23, pb -> {
                    pb.writeVarInt(e.id);
                    pb.writeDouble(e.x); pb.writeDouble(e.y); pb.writeDouble(e.z);
                    pb.writeDouble(e.vx); pb.writeDouble(e.vy); pb.writeDouble(e.vz);
                    pb.writeFloat(e.yaw); pb.writeFloat(e.pitch);
                    pb.writeBoolean(e.onGround);
                });
            } else {
                // 累计位移（自上次同步以来），不是本 tick 位移
                handler.sendPacket(handler.ctx, 0x33, pb -> {
                    pb.writeVarInt(e.id);
                    pb.writeShort((int) Math.round(e.syncDx * 4096.0));
                    pb.writeShort((int) Math.round(e.syncDy * 4096.0));
                    pb.writeShort((int) Math.round(e.syncDz * 4096.0));
                    pb.writeBoolean(e.onGround);
                });
            }
            if (e.needHeadRot) {
                handler.sendPacket(handler.ctx, 0x51, pb -> {
                    pb.writeVarInt(e.id);
                    pb.writeByte((byte) (int) (e.yaw * 256.0f / 360.0f));
                });
            }
            e.syncedOnce = true;
            return;
        }
        if (e instanceof BoatEntity boat && boat.passengerEid == handler.eid && boat.isClientDriven()) {
            e.syncedOnce = true;
            return;
        }
        // Bug24: 矿车走 1.21.2+ 专用 move_minecart(0x35) —— 客户端 NewMinecartBehavior
        // 只按 MinecartStep 列表插值, 对通用增量包(0x33/0x34)不插值, 仅靠每 60 tick 的
        // 0x23 瞬移一次 => "推了没反应/一顿一顿"。每 tick 发 1 个 step(位置+速度+朝向)。
        if (e instanceof MinecartEntity) {
            handler.sendPacket(handler.ctx, 0x35, pb -> {
                pb.writeVarInt(e.id);
                pb.writeVarInt(1);
                pb.writeDouble(e.x); pb.writeDouble(e.y); pb.writeDouble(e.z);
                pb.writeDouble(e.dxMove); pb.writeDouble(e.dyMove); pb.writeDouble(e.dzMove);
                pb.writeByte((byte) (int) Math.floor(e.yaw * 256.0f / 360.0f));
                pb.writeByte(0);
                pb.writeFloat(1.0f);
            });
            e.syncedOnce = true;
            return;
        }
        if (e.needsTeleport) {
            handler.sendPacket(handler.ctx, 0x23, pb -> {
                pb.writeVarInt(e.id);
                pb.writeDouble(e.x); pb.writeDouble(e.y); pb.writeDouble(e.z);
                pb.writeDouble(e.vx); pb.writeDouble(e.vy); pb.writeDouble(e.vz);
                pb.writeFloat(e.yaw); pb.writeFloat(e.pitch);
                pb.writeBoolean(e.onGround);
            });
        } else if (e.yaw != e.prevYaw || e.pitch != e.prevPitch) {
            // 移动 + 朝向都变化: entity_move_look(0x34) 合并增量位置与朝向
            handler.sendPacket(handler.ctx, 0x34, pb -> {
                pb.writeVarInt(e.id);
                pb.writeShort((int) (e.dxMove * 4096.0));
                pb.writeShort((int) (e.dyMove * 4096.0));
                pb.writeShort((int) (e.dzMove * 4096.0));
                pb.writeByte((byte) (int) (e.yaw * 256.0f / 360.0f));
                pb.writeByte((byte) (int) (e.pitch * 256.0f / 360.0f));
                pb.writeBoolean(e.onGround);
            });
        } else {
            // 仅位置变化: rel_entity_move(0x33)
            handler.sendPacket(handler.ctx, 0x33, pb -> {
                pb.writeVarInt(e.id);
                pb.writeShort((int) (e.dxMove * 4096.0));
                pb.writeShort((int) (e.dyMove * 4096.0));
                pb.writeShort((int) (e.dzMove * 4096.0));
                pb.writeBoolean(e.onGround);
            });
        }
        // 头旋转(0x51) 仅在 yaw 变化时发送
        if (e.needHeadRot) {
            handler.sendPacket(handler.ctx, 0x51, pb -> {
                pb.writeVarInt(e.id);
                pb.writeByte((byte) (int) (e.yaw * 256.0f / 360.0f));
            });
        }
        e.syncedOnce = true;
    }

    private static void sendSpawn(NetworkHandler handler, Entity e) {
        int typeId = getEntityTypeId(e);
        int frameFacing = (e instanceof ItemFrameEntity frame) ? frame.facing : 0;
        handler.sendPacket(handler.ctx, 0x01, pb -> {
            pb.writeVarInt(e.id);
            pb.writeUUID(uuidFor(e.id));
            pb.writeVarInt(typeId);
            pb.writeDouble(e.x);
            pb.writeDouble(e.y);
            pb.writeDouble(e.z);
            pb.writeLpVec3(e.vx, e.vy, e.vz);
            pb.writeByte((byte) (int) (e.pitch * 256.0f / 360.0f));
            pb.writeByte((byte) (int) (e.yaw * 256.0f / 360.0f));
            pb.writeByte((byte) (int) (e.yaw * 256.0f / 360.0f));
            int spawnData = frameFacing; // item_frame: data=facing
            if (e instanceof FishingBobberEntity fbe) spawnData = fbe.ownerEid; // 钓竿浮标: data=拥有者 entity id
            pb.writeVarInt(spawnData);
        });

        if (e instanceof ItemFrameEntity frame) {
            // #50: 展示框的元数据索引**不是 8**！
            // HangingEntity(czb) 先定义 DATA_DIRECTION=8, ItemFrame(czc) 再定义
            // DATA_ITEM=9 / DATA_ROTATION=10 —— 实测崩溃日志:
            //   "Invalid entity data item type for field 8 ... old=north(Direction), new=1 elytra(ItemStack)"
            // 客户端把索引 8 当朝向, 收到 ItemStack 直接断线。故物品必须写 9。
            handler.sendPacket(handler.ctx, 0x61, pb -> {
                pb.writeVarInt(e.id);
                pb.writeByte(9);        // DATA_ITEM
                pb.writeVarInt(7);      // type = ItemStack
                // ★ 带 DataComponentPatch: 框里的附魔书/成书/改名物品,
                //   客户端才显示光效/名字/页内容(原来只写裸物品)
                com.CharunCore.server.network.NetworkHandler.writeStackWithMeta(
                    pb, frame.itemId, frame.itemCount, frameItemMetaOf(frame));
                pb.writeByte(10);       // DATA_ROTATION
                pb.writeVarInt(1);      // type = INT
                pb.writeVarInt(frame.frameRotation);
                pb.writeByte(0xFF);
            });
        } else if (e instanceof ItemEntity item) {
            handler.sendPacket(handler.ctx, 0x61, pb -> { // entity_metadata/set_entity_data=0x61 (0x62=attach_entity/set_entity_link 栓绳包,固定 8 字节 2×i32; 曾误用 0x62 -> eid 大于 127 时载荷超出 8 字节, 客户端报 "N bytes extra" 断线)
                pb.writeVarInt(e.id);
                pb.writeByte(8);
                pb.writeVarInt(7);
                // ★ 掉落物的 DATA_ITEM 必须带 DataComponentPatch —— 原来只写
                //   writeSlot(裸物品), 掉落的附魔书没有光效、改名物品没有名字、
                //   成书连页内容都不发给客户端(悬浮提示空白)。
                com.CharunCore.server.network.NetworkHandler.writeStackWithMeta(
                    pb, item.itemId, item.count, itemMetaOf(item));
                pb.writeByte(0xFF);
            });
        } else if ("tnt".equals(e.typeName)) {
            // 引爆 TNT: FUSE 元数据(index 8, INT), 客户端据此渲染闪烁与缩放
            handler.sendPacket(handler.ctx, 0x61, pb -> { // entity_metadata/set_entity_data=0x61 (0x62=attach_entity/set_entity_link 栓绳包,固定 8 字节 2×i32; 曾误用 0x62 -> eid 大于 127 时载荷超出 8 字节, 客户端报 "N bytes extra" 断线)
                pb.writeVarInt(e.id);
                pb.writeByte(8);
                pb.writeVarInt(1);
                pb.writeVarInt(Math.max(0, e.tntFuse));
                pb.writeByte(0xFF);
            });
        } else if (e instanceof FireworkRocketEntity fw) {
            handler.sendPacket(handler.ctx, 0x61, pb -> {
                pb.writeVarInt(e.id);
                if (fw.itemId > 0) {
                    pb.writeByte(8); // DATA_ID_FIREWORKS_ITEM
                    pb.writeVarInt(7); // ItemStack
                    com.CharunCore.server.network.NetworkHandler.writeStackWithMeta(pb, fw.itemId, 1, null);
                }
                pb.writeByte(9); // DATA_ATTACHED_TO_TARGET (OptionalInt)
                pb.writeVarInt(19);
                pb.writeVarInt(fw.attachedEntityId >= 0 ? fw.attachedEntityId + 1 : 0);
                pb.writeByte(10); // DATA_SHOT_AT_ANGLE (Boolean)
                pb.writeVarInt(8);
                pb.writeBoolean(fw.shotAtAngle);
                pb.writeByte(0xFF);
            });
        } else if (e instanceof EndCrystalEntity crystal) {
            handler.sendPacket(handler.ctx, 0x61, pb -> writeEndCrystalMetadata(pb, e.id, crystal));
        } else if (e instanceof LivingEntity le) {
            // ★【#12 修复】放宽到 LivingEntity：末影龙不是 MobEntity，旧实现下
            // **重进末地时从不发送龙的血量** ⇒ 客户端认为它是满血/已死状态错乱
            // （用户描述"未击杀时没有阴影效果，或重进后没有效果"）。
            handler.sendPacket(handler.ctx, 0x61, pb -> { // entity_metadata/set_entity_data=0x61 (0x62=attach_entity/set_entity_link 栓绳包,固定 8 字节 2×i32; 曾误用 0x62 -> eid 大于 127 时载荷超出 8 字节, 客户端报 "N bytes extra" 断线)
                pb.writeVarInt(e.id);
                // Entry 1: flags (index 0, byte) — 含 ON_FIRE 位(0x01), 使燃烧中的生物一出生就显示火焰
                pb.writeByte(0);
                pb.writeVarInt(0);
                pb.writeByte(le.fireTicks > 0 ? (byte) 0x01 : (byte) 0x00);
                // Entry 2: health (index 9, float)
                pb.writeByte(9);
                pb.writeVarInt(3);
                pb.writeFloat(le.health);
                // 【#164】村民职业/类型/等级：不下发的话客户端一律渲染成"无业"
                if (e instanceof MobEntity vm && "villager".equals(vm.entityName)) {
                    writeVillagerDataMetadata(pb, vm);
                }
                pb.writeByte(0xFF);
            });
            if (e instanceof MobEntity mob) sendMobEquipment(handler, mob, e.id);
        } else if (e instanceof BoatEntity boat && boat.passengerEid >= 0) {
            final int pass = boat.passengerEid;
            handler.sendPacket(handler.ctx, 0x69, pb -> {
                pb.writeVarInt(e.id);
                pb.writeVarInt(1);
                pb.writeVarInt(pass);
            });
        } else if (e instanceof MinecartEntity mc && mc.passengerEid >= 0) {
            final int pass = mc.passengerEid;
            handler.sendPacket(handler.ctx, 0x69, pb -> {
                pb.writeVarInt(e.id);
                pb.writeVarInt(1);
                pb.writeVarInt(pass);
            });
        }
    }

    /** Bug55: skeleton-family spawn with weapon (entity_equipment 0x64, topBitSetTerminatedArray)。
     *  Never sent equipment -> skeletons rendered empty-handed ("melee like zombies"). */
    private static boolean EQUIP_WARNED = false;

    /**
     * 下发生物装备(0x64)。
     *
     * <p>Bug38: 原实现只按实体名硬编码(骷髅→弓/凋灵骷髅→石剑), 结构模板里真实的
     * {@code HandItems}/{@code ArmorItems} 从未被读取, 导致村民/僵尸村民等装饰盔甲全丢。
     * 现优先下发 {@link MobEntity#equipment}; 为空时才回退到按名字的默认武器。
     *
     * <p>槽位字节: 低位=槽号(0=mainhand 1=offhand 2=feet 3=legs 4=chest 5=head),
     * 高位=后续还有条目。
     */
    private static void sendMobEquipment(NetworkHandler handler, MobEntity mob, int entityId) {
        final int[] eq = mob.equipment;
        boolean any = false;
        for (int id : eq) if (id > 0) { any = true; break; }

        if (!any) {
            // 无模板装备: 保留按实体名的默认武器, 否则骷髅/凋灵骷髅会空手(与 Bug55 冲突)
            int itemId;
            switch (mob.entityName) {
                case "skeleton", "stray" -> itemId = com.CharunCore.server.utils.BlockManager.getItemIdByName("bow");
                case "wither_skeleton" -> itemId = com.CharunCore.server.utils.BlockManager.getItemIdByName("stone_sword");
                default -> { return; }
            }
            if (itemId <= 0) {
                // 曾静默 return 导致骷髅空手; 打印一次便于定位物品表映射问题
                if (!EQUIP_WARNED) {
                    EQUIP_WARNED = true;
                    System.err.println("[实体] " + mob.entityName + " 的武器物品 ID 无效(" + itemId + "), 装备包未发送");
                }
                return;
            }
            final int fid = itemId;
            handler.sendPacket(handler.ctx, 0x64, pb -> { // entity_equipment=0x64 (0x65=set_experience, 曾误用 0x65 -> 骷髅持弓广播被当经验包解码断线)
                pb.writeVarInt(entityId);
                // topBitSetTerminatedArray: high bit of slot byte = more entries follow
                pb.getBuffer().writeByte(0x80); // slot 0 = main hand, more follow
                pb.writeSlot(fid, 1);
                pb.getBuffer().writeByte(0x00); // slot 1 = off hand empty, last entry
                pb.writeSlot(0, 0);
            });
            return;
        }

        // 有真实装备: 只发非空槽, 末尾槽不带高位标记
        final int[] slots = new int[MobEntity.EQUIP_SLOT_COUNT];
        int count = 0;
        for (int s = 0; s < MobEntity.EQUIP_SLOT_COUNT; s++) {
            if (eq[s] > 0) slots[count++] = s;
        }
        if (count == 0) return;
        final int n = count;
        handler.sendPacket(handler.ctx, 0x64, pb -> {
            pb.writeVarInt(entityId);
            for (int i = 0; i < n; i++) {
                int slot = slots[i];
                boolean more = i < n - 1;
                pb.getBuffer().writeByte(more ? (byte) (slot | 0x80) : (byte) slot);
                pb.writeSlot(eq[slot], 1);
            }
        });
    }

    /** BUG8: 向所有追踪该实体的客户端广播"着火"状态位(index 0 的 0x01 位)。
     *  否则即便服务端已点燃 fireTicks, 客户端也看不到生物在燃烧(只掉血不显示火焰)。 */
    public static void broadcastEntityFire(Entity e, boolean onFire) {
        for (NetworkHandler handler : NetworkHandler.players.values()) {
            if (handler.ctx == null || handler.currentDim != e.dim) continue;
            Set<Integer> seen = trackingFor.get(handler);
            if (seen == null || !seen.contains(e.id)) continue;
            handler.sendPacket(handler.ctx, 0x61, pb -> { // entity_metadata/set_entity_data=0x61 (0x62=attach_entity/set_entity_link 栓绳包,固定 8 字节 2×i32; 曾误用 0x62 -> eid 大于 127 时载荷超出 8 字节, 客户端报 "N bytes extra" 断线)
                pb.writeVarInt(e.id);
                pb.writeByte(0);    // metadata index 0
                pb.writeVarInt(0);  // type = byte
                pb.writeByte(onFire ? (byte) 0x01 : (byte) 0x00); // 0x01 = ON_FIRE
                pb.writeByte(0xFF); // end of metadata
            });
        }
    }

    /** 死亡动画 + 死亡音效: 0x22 status=3 (LivingEntity.DEATH), 客户端播放死亡动画。 */
    public static void broadcastEntityDeath(Entity e) {
        String deathSound = null;
        if (e instanceof MobEntity mob) {
            String n = mob.entityName;
            if (n != null) {
                deathSound = switch (n) {
                    case "zombie", "husk", "zombie_villager", "drowned" -> "minecraft:entity.zombie.death";
                    case "skeleton", "stray", "wither_skeleton" -> "minecraft:entity.skeleton.death";
                    case "creeper" -> "minecraft:entity.creeper.death";
                    case "spider", "cave_spider" -> "minecraft:entity.spider.death";
                    case "enderman" -> "minecraft:entity.enderman.death";
                    case "witch" -> "minecraft:entity.witch.death";
                    default -> null;
                };
            }
        }
        final String snd = deathSound;
        for (NetworkHandler handler : NetworkHandler.players.values()) {
            if (handler.ctx == null || handler.currentDim != e.dim) continue;
            Set<Integer> seen = trackingFor.get(handler);
            if (seen == null || !seen.contains(e.id)) continue;
            handler.sendPacket(handler.ctx, 0x22, pb -> {
                pb.writeInt(e.id);
                pb.writeByte(3);
            });
            if (snd != null) {
                handler.sendSoundAt(snd, e.x, e.y + 1.0, e.z, 1.0f, 1.0f);
            }
        }
    }

    /** 向追踪该实体的玩家广播 entity_event(0x22)。 */
    public static void broadcastEntityEvent(Entity e, byte status) {
        for (NetworkHandler handler : NetworkHandler.players.values()) {
            if (handler.ctx == null || handler.currentDim != e.dim) continue;
            Set<Integer> seen = trackingFor.get(handler);
            if (seen == null || !seen.contains(e.id)) continue;
            handler.sendPacket(handler.ctx, 0x22, pb -> {
                pb.writeInt(e.id);
                pb.writeByte(status);
            });
        }
    }

    /** 广播音效给"看到该实体"的所有玩家(0x73 named sound)。 */
    public static void broadcastSoundAt(Entity e, String sound, float volume, float pitch) {
        for (NetworkHandler handler : NetworkHandler.players.values()) {
            if (handler.ctx == null || handler.currentDim != e.dim) continue;
            Set<Integer> seen = trackingFor.get(handler);
            if (seen == null || !seen.contains(e.id)) continue;
            handler.sendSoundAt(sound, e.x, e.y + 1.0, e.z, volume, pitch);
        }
    }

    /** 生物攻击动画: 0x22 entity_status status=4 (LivingEntity.ATTACK), 客户端播放攻击动作。 */
    public static void broadcastEntityAttack(Entity e) {
        for (NetworkHandler handler : NetworkHandler.players.values()) {
            if (handler.ctx == null || handler.currentDim != e.dim) continue;
            Set<Integer> seen = trackingFor.get(handler);
            if (seen == null || !seen.contains(e.id)) continue;
            handler.sendPacket(handler.ctx, 0x22, pb -> {
                pb.writeInt(e.id);
                pb.writeByte(4);
            });
        }
    }

    public static void broadcastEntityHurt(Entity e) {
        for (NetworkHandler handler : NetworkHandler.players.values()) {
            if (handler.ctx == null || handler.currentDim != e.dim) continue;
            Set<Integer> seen = trackingFor.get(handler);
            if (seen == null || !seen.contains(e.id)) continue;
            handler.sendPacket(handler.ctx, 0x22, pb -> {
                pb.writeInt(e.id);
                pb.writeByte(2);
            });
            // damage_event(0x19): 1.19.4+ 客户端据此播放受击方向倾斜动画
            NetworkHandler attacker = e instanceof LivingEntity le && le.lastAttacker != null
                    ? le.lastAttacker : null;
            final boolean hasAttacker = attacker != null;
            final int attackerEid = hasAttacker ? attacker.eid : 0;
            final double sx = hasAttacker ? attacker.x : e.x;
            final double sz = hasAttacker ? attacker.z : e.z;
            handler.sendPacket(handler.ctx, 0x19, pb -> {
                pb.writeVarInt(e.id);
                pb.writeVarInt(0);
                pb.writeVarInt(hasAttacker ? attackerEid + 1 : 0);
                pb.writeVarInt(hasAttacker ? attackerEid + 1 : 0);
                if (!hasAttacker) {
                    pb.writeBoolean(true);
                    pb.writeDouble(sx); pb.writeDouble(e.y + 1.0); pb.writeDouble(sz);
                } else {
                    pb.writeBoolean(false);
                }
            });
            if (e instanceof MobEntity mob) {
                handler.sendPacket(handler.ctx, 0x61, pb -> { // entity_metadata/set_entity_data=0x61 (0x62=attach_entity/set_entity_link 栓绳包,固定 8 字节 2×i32; 曾误用 0x62 -> eid 大于 127 时载荷超出 8 字节, 客户端报 "N bytes extra" 断线)
                    pb.writeVarInt(e.id);
                    pb.writeByte(9);
                    pb.writeVarInt(3);
                    pb.writeFloat(Math.max(0, mob.health));
                    pb.writeByte(0xFF);
                });
                // 受伤音效: 按实体类型播放对应 minecraft:entity.<type>.hurt
                String hurtSound = mobHurtSound(mob.entityName);
                if (hurtSound != null) {
                    handler.sendSoundAt(hurtSound, e.x, e.y + 1.0, e.z, 1.0f, 1.0f);
                }
            }
        }
    }

    /** 苦力怕膨胀状态元数据(index 16 INT): 1=膨胀中, -1=待机。客户端据此播放膨胀动画。 */
    public static void broadcastCreeperSwell(Entity e, int state) {
        for (NetworkHandler handler : NetworkHandler.players.values()) {
            if (handler.ctx == null || handler.currentDim != e.dim) continue;
            Set<Integer> seen = trackingFor.get(handler);
            if (seen == null || !seen.contains(e.id)) continue;
            handler.sendPacket(handler.ctx, 0x61, pb -> { // entity_metadata/set_entity_data=0x61 (0x62=attach_entity/set_entity_link 栓绳包,固定 8 字节 2×i32; 曾误用 0x62 -> eid 大于 127 时载荷超出 8 字节, 客户端报 "N bytes extra" 断线)
                pb.writeVarInt(e.id);
                pb.writeByte(16);
                pb.writeVarInt(1);
                pb.writeVarInt(state);
                pb.writeByte(0xFF);
            });
        }
    }

    /** 各类生物的受伤音效(缺失时回退通用 hurt)。 */
    private static String mobHurtSound(String name) {
        if (name == null) return "minecraft:entity.generic.hurt";
        return switch (name) {
            case "zombie", "husk", "zombie_villager", "drowned" -> "minecraft:entity.zombie.hurt";
            case "skeleton", "stray", "wither_skeleton" -> "minecraft:entity.skeleton.hurt";
            case "creeper" -> "minecraft:entity.creeper.hurt";
            case "spider", "cave_spider" -> "minecraft:entity.spider.hurt";
            case "enderman" -> "minecraft:entity.enderman.hurt";
            case "witch" -> "minecraft:entity.witch.hurt";
            case "slime" -> "minecraft:entity.slime.hurt";
            case "pig", "cow", "sheep", "chicken", "horse", "wolf", "cat", "rabbit", "bat", " villager" -> "minecraft:entity.generic.hurt";
            default -> "minecraft:entity.generic.hurt";
        };
    }

    private static UUID uuidFor(int entityId) {
        return new UUID(0x5941_4E52_4F4E_4700L, entityId & 0xFFFFFFFFL);
    }

    private static int getEntityTypeId(Entity e) {
        if (e instanceof ItemEntity) return 71;
        if (e instanceof MobEntity mob) {
            return entityTypeId(mob.entityName);
        }
        if (e.typeName != null) {
            return entityTypeId(e.typeName);
        }
        return 71;
    }

    public static int entityTypeId(String name) {
        Integer v = ENTITY_TYPE_IDS.get(name);
        if (v != null) return v;
        return switch (name) {
            case "allay" -> 2;
            case "armor_stand" -> 5;
            case "arrow" -> 6;
            case "trident" -> 135;
            case "bat" -> 10;
            case "blaze" -> 14;
            case "bogged" -> 16;
            case "breeze" -> 17;
            case "breeze_wind_charge" -> 18;
            case "wind_charge" -> 143;
            case "cave_spider" -> 22;
            case "chicken" -> 26;
            case "cod" -> 27;
            case "cow" -> 30;
            case "creeper" -> 32;
            case "drowned" -> 38;
            case "elder_guardian" -> 40;
            case "enderman" -> 41;
            case "endermite" -> 42;
            case "ender_dragon" -> 43;
            case "ender_pearl" -> 44;
            case "end_crystal" -> 45;
            case "evoker" -> 46;
            case "experience_orb" -> 49;
            case "eye_of_ender" -> 50;
            case "falling_block" -> 51;
            case "fireball" -> 52;
            case "fishing_bobber" -> 156;
            case "fox" -> 54;
            case "chest_minecart" -> 25;
            case "command_block_minecart" -> 29;
            case "ghast" -> 57;
            case "furnace_minecart" -> 56;
            case "hopper_minecart" -> 65;
            case "minecart" -> 85;
            case "tnt_minecart" -> 133;
            case "goat" -> 62;
            case "guardian" -> 63;
            case "hoglin" -> 64;
            case "horse" -> 66;
            case "husk" -> 67;
            case "iron_golem" -> 70;
            case "item" -> 71;
            case "glow_item_frame" -> 60;
            case "item_frame" -> 73;
            case "lightning_bolt" -> 77;
            case "llama" -> 78;
            case "magma_cube" -> 80;
            case "mooshroom" -> 86;
            case "ocelot" -> 91;
            case "panda" -> 96;
            case "parrot" -> 98;
            case "phantom" -> 99;
            case "pig" -> 100;
            case "piglin" -> 101;
            case "piglin_brute" -> 102;
            case "pillager" -> 103;
            case "polar_bear" -> 104;
            case "rabbit" -> 108;
            case "ravager" -> 109;
            case "salmon" -> 110;
            case "sheep" -> 111;
            case "shulker" -> 112;
            case "silverfish" -> 114;
            case "skeleton" -> 115;
            case "slime" -> 117;
            case "small_fireball" -> 118;
            case "snowball" -> 120;
            case "splash_potion" -> 105;     // splash potion 投掷物
            case "lingering_potion" -> 106;  // lingering potion 投掷物
            case "experience_bottle" -> 48;
            case "snow_golem" -> 121;
            case "spider" -> 124;
            case "squid" -> 127;
            case "stray" -> 128;
            case "strider" -> 129;
            case "tnt" -> 132;
            case "turtle" -> 137;
            case "vex" -> 138;
            case "villager" -> 139;
            case "vindicator" -> 140;
            case "warden" -> 142;
            case "witch" -> 144;
            case "wither" -> 145;
            case "wither_skeleton" -> 146;
            case "wither_skull" -> 147;
            case "wolf" -> 148;
            case "zoglin" -> 149;
            case "zombie" -> 150;
            case "zombie_villager" -> 153;
            case "zombified_piglin" -> 154;
            case "player" -> 155;
            default -> 150;
        };
    }
}
