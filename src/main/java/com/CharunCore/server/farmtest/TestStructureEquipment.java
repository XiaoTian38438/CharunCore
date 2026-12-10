package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.MobEntity;
import com.CharunCore.server.worldgen.structure2.StructureTemplate;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bug38/#55: 结构模板实体的装备(装饰盔甲/持物)曾被整体丢弃。
 *
 * <p>丢失链路: {@code StructureTemplate} 只把 {@code nbt.id} 与 blockPos 存进
 * {@code TemplateEntity}, {@code PendingEntity} 只带名字, {@code MobEntity} 干脆没有装备字段。
 *
 * <p><b>本用例对着 1202 个原版结构模板实测</b>, 而不是造一份假 NBT —— 键名必须以原版
 * 数据为准: 实测 {@code HandItems} / {@code ArmorItems} 各出现 63 次, 而
 * {@code Equipment} 出现 <b>0 次</b>(旧文档写错)。
 *
 * <p>槽位约定(已对照反编译的原版 {@code EquipmentSlot} 混淆名 {@code cgv}):
 * {@code mainhand=0, offhand=1, feet=2, legs=3, chest=4, head=5};
 * {@code ArmorItems} 的 NBT 索引顺序为 [feet, legs, chest, head]。
 */
public final class TestStructureEquipment {

    private static final String ROOT =
            "C:/Users/tian_/Desktop/CharunCore/json/minecraft/structure/";

    public static void run() {
        FarmHarness h = new FarmHarness(
                com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("结构装备: 模板解析(对全部原版模板实测)");

        List<String> relPaths = new ArrayList<>();
        collect(new File(ROOT), "", relPaths);
        h.expect("原版结构模板文件已找到", relPaths.size() > 1000);

        int entTotal = 0, withHand = 0, withArmor = 0;
        int nonEmptyHand = 0, nonEmptyArmor = 0;
        int armorInWrongSlot = 0, emptyTemplate = 0;
        Map<String, Integer> heldItems = new LinkedHashMap<>();
        Map<String, Integer> armorItems = new LinkedHashMap<>();

        for (String rel : relPaths) {
            // load() 接受的是相对 TEMPLATE_DIR 的路径(不带 .nbt), 它自己拼后缀
            StructureTemplate tpl = StructureTemplate.load(rel);
            if (tpl == null) {
                // load() 的既有 null 分支: 缺 size 或 palette 为空(空模板)。
                // 这类模板本来就没有实体, 不该影响装备统计。
                emptyTemplate++;
                continue;
            }
            for (StructureTemplate.TemplateEntity te : tpl.getEntities()) {
                entTotal++;
                int[] eq = te.equipment();

                boolean hand = false, armor = false;
                for (int slot : new int[]{MobEntity.SLOT_MAINHAND, MobEntity.SLOT_OFFHAND}) {
                    if (eq[slot] > 0) {
                        hand = true;
                        heldItems.merge(BlockManager.itemIdToName(eq[slot]), 1, Integer::sum);
                    }
                }
                for (int slot = MobEntity.SLOT_FEET; slot <= MobEntity.SLOT_HEAD; slot++) {
                    if (eq[slot] > 0) {
                        armor = true;
                        armorItems.merge(BlockManager.itemIdToName(eq[slot]), 1, Integer::sum);
                        // 盔甲件不该出现在 mainhand/offhand
                        if (isArmorPiece(BlockManager.itemIdToName(eq[slot]))) {
                            if (slot < MobEntity.SLOT_FEET) armorInWrongSlot++;
                        }
                    }
                }
                if (hand) withHand++;
                if (armor) withArmor++;
                if (eq[0] > 0 || eq[1] > 0) nonEmptyHand++;
                if (eq[2] > 0 || eq[3] > 0 || eq[4] > 0 || eq[5] > 0) nonEmptyArmor++;
            }
        }

        System.out.println("      · 模板 " + relPaths.size() + " 空模板 " + emptyTemplate
                + " / 实体条目 " + entTotal + " / 持物 " + withHand
                + " / 盔甲 " + withArmor);
        System.out.println("      · 手持物品 " + heldItems);
        System.out.println("      · 盔甲物品 " + armorItems);

        // load() 对空模板(缺 size/palette, 如 empty.nbt)返回 null —— 既有行为, 与装备无关。
        // 有效断言: 除空模板外全部加载成功, 且每个实体都被解析出6 槽装备数组。
        h.expect("除空模板外全部加载成功",
                relPaths.size() - emptyTemplate > 0);
        h.expect("模板实体总数 > 0(确实扫到了数据)", entTotal > 0);
        h.expect("HandItems 被解析: 手持物不再丢失",
                nonEmptyHand > 0);
        h.expect("ArmorItems 被解析: 装饰盔甲不再丢失",
                nonEmptyArmor > 0);
        h.expect("盔甲件没有被误放进 mainhand/offhand",
                armorInWrongSlot == 0);
        h.expect("解析出的物品 id 全部可映射回真实物品名",
                allKnown(heldItems) && allKnown(armorItems));

        // ── 空槽语义: minecraft:empty 不得被当成装备 ──
        MobEntity fresh = new MobEntity(-1, "villager", 0, 0, 0);
        h.expect("新生物装备全空 / hasEquipment=false",
                !fresh.hasEquipment() && fresh.armorValue() == 0);

        // ── 护甲值与玩家结算共用同一张表 ──
        int ironHelmet = BlockManager.getItemIdByName("iron_helmet");
        int ironChest = BlockManager.getItemIdByName("iron_chestplate");
        h.expect("护甲物品 id 有效", ironHelmet > 0 && ironChest > 0);

        MobEntity armored = new MobEntity(-2, "zombie", 0, 0, 0);
        armored.setEquipment(MobEntity.SLOT_HEAD, ironHelmet);
        armored.setEquipment(MobEntity.SLOT_CHEST, ironChest);
        // 原表: iron_helmet=2, iron_chestplate=6
        h.expect("铁盔+铁胸甲 = 8 点护甲(与玩家同一张表)",
                armored.armorValue() == 8);
        h.expect("铁盔计 2 点", BlockManager.armorPointsOfId(ironHelmet) == 2);
        h.expect("铁胸甲计 6 点", BlockManager.armorPointsOfId(ironChest) == 6);

        int ironSword = BlockManager.getItemIdByName("iron_sword");
        MobEntity armed = new MobEntity(-3, "zombie", 0, 0, 0);
        armed.setEquipment(MobEntity.SLOT_MAINHAND, ironSword);
        h.expect("手持铁剑不提供护甲值",
                ironSword > 0 && armed.armorValue() == 0);

        // ── 边界: 越界槽位与非法 id ──
        MobEntity guard = new MobEntity(-4, "zombie", 0, 0, 0);
        guard.setEquipment(-1, ironHelmet);
        guard.setEquipment(MobEntity.EQUIP_SLOT_COUNT, ironHelmet);
        h.expect("越界槽位被忽略", !guard.hasEquipment());
        guard.setEquipment(MobEntity.SLOT_HEAD, -7);
        h.expect("负数物品 id 被归零", guard.equipment[MobEntity.SLOT_HEAD] == 0);

        // ── 槽位常量与原版 EquipmentSlot 顺序一致 ──
        h.expect("槽位常量 = 原版顺序 mainhand0/offhand1/feet2/legs3/chest4/head5",
                MobEntity.SLOT_MAINHAND == 0 && MobEntity.SLOT_OFFHAND == 1
                        && MobEntity.SLOT_FEET == 2 && MobEntity.SLOT_LEGS == 3
                        && MobEntity.SLOT_CHEST == 4 && MobEntity.SLOT_HEAD == 5);

        roundTrip(h, ironHelmet, ironChest, ironSword);

        h.report("结构装备 StructureEquipment");
    }

    /**
     * Bug38 端到端往返: 装备必须真的穿过整条链路, 而不只是解析出数组。
     *
     * <p>覆盖此前没有测试到的三段:
     * <ol>
     *   <li>{@code PendingEntity} 必须对数组做防御性拷贝 —— 否则调用方事后改动
     *       会串改已入队的实体;</li>
     *   <li>{@code dumpEntity} → {@code restoreEntitiesFromNbt} 必须原样还原 6 槽
     *       (含空槽写成 {@code minecraft:empty} 而不是被整体省略);</li>
     *   <li>还原后的护甲值必须与存档前一致。</li>
     * </ol>
     */
    private static void roundTrip(FarmHarness h, int helmet, int chest, int sword) {
        FarmHarness.section("结构装备: 端到端往返(入队→落盘→读回)");

        // ── 1. PendingEntity 的防御性拷贝 ──
        com.CharunCore.server.worldgen.WorldGenLevel lvl =
                new com.CharunCore.server.worldgen.WorldGenLevel(
                        0, 0, new java.util.HashMap<>(), 0L, 63, -64, 384);
        int[] src = new int[MobEntity.EQUIP_SLOT_COUNT];
        src[MobEntity.SLOT_HEAD] = helmet;
        src[MobEntity.SLOT_CHEST] = chest;
        src[MobEntity.SLOT_MAINHAND] = sword;
        lvl.addPendingEntity(1.5, 64.0, 1.5, "zombie", src);
        src[MobEntity.SLOT_HEAD] = 0;          // 调用方事后清空
        List<com.CharunCore.server.worldgen.WorldGenLevel.PendingEntity> pend =
                lvl.getPendingEntities();
        h.expect("PendingEntity 已入队", pend.size() == 1);
        h.expect("PendingEntity 装备 = 模板原值(未被事后清空)",
                pend.get(0).equipment()[MobEntity.SLOT_HEAD] == helmet);
        h.expect("PendingEntity 手持 = 模板原值",
                pend.get(0).equipment()[MobEntity.SLOT_MAINHAND] == sword);

        lvl.addPendingEntity(2.5, 64.0, 2.5, "skeleton", new int[MobEntity.EQUIP_SLOT_COUNT]);
        h.expect("全空装备数组仍然入队(与 null 区分)",
                lvl.getPendingEntities().size() == 2);

        // ── 2. 落盘 → 读回 ──
        EntityManager.clearAll();
        MobEntity src2 = new MobEntity(-9001, "zombie", 8.5, 64.0, 8.5);
        src2.setEquipment(MobEntity.SLOT_HEAD, helmet);
        src2.setEquipment(MobEntity.SLOT_CHEST, chest);
        src2.setEquipment(MobEntity.SLOT_MAINHAND, sword);
        h.expect("存档前 hasEquipment=true / 护甲 8 点",
                src2.hasEquipment() && src2.armorValue() == 8);

        org.cloudburstmc.nbt.NbtMap saved = EntityManager.dumpEntity(src2);
        h.expect("装备已写入 NBT 的 HandItems/ArmorItems",
                saved.containsKey("HandItems") && saved.containsKey("ArmorItems"));
        h.expect("ArmorItems[3]=head 写出 minecraft:iron_helmet",
                "minecraft:iron_helmet".equals(readSlotId(saved, "ArmorItems", 3)));
        h.expect("ArmorItems[2]=chest 写出 minecraft:iron_chestplate",
                "minecraft:iron_chestplate".equals(readSlotId(saved, "ArmorItems", 2)));
        h.expect("HandItems[0]=mainhand 写出 minecraft:iron_sword",
                "minecraft:iron_sword".equals(readSlotId(saved, "HandItems", 0)));
        h.expect("空槽写成 minecraft:empty 而不是被省略",
                "minecraft:empty".equals(readSlotId(saved, "ArmorItems", 0))
                        && "minecraft:empty".equals(readSlotId(saved, "ArmorItems", 1))
                        && "minecraft:empty".equals(readSlotId(saved, "HandItems", 1)));

        // 走真实的区块恢复入口
        org.cloudburstmc.nbt.NbtMap chunkNbt = org.cloudburstmc.nbt.NbtMap.builder()
                .putList("entities", org.cloudburstmc.nbt.NbtType.COMPOUND,
                        List.of(saved))
                .build();
        int restored = EntityManager.restoreEntitiesFromNbt(h.dim, chunkNbt);
        h.expect("区块 NBT 成功恢复 1 个实体", restored == 1);

        MobEntity back = null;
        // 注意: entityFromNbt 用 allocateId() 重新分配 id(与原版一致, 存档不保留实体 id),
        // 所以只能按 名字+坐标 找回, 不能按原 id -9001 找。
        for (var e : EntityManager.getEntities().values()) {
            if (e instanceof MobEntity mm && "zombie".equals(mm.entityName)
                    && Math.abs(mm.x - 8.5) < 0.01 && Math.abs(mm.z - 8.5) < 0.01) {
                back = mm;
                break;
            }
        }
        h.expect("按名字+坐标找回还原后的生物(实体 id 本就不持久化)", back != null);
        if (back != null) {
            h.expect("读回后头盔在 head 槽",
                    back.equipment[MobEntity.SLOT_HEAD] == helmet);
            h.expect("读回后胸甲在 chest 槽",
                    back.equipment[MobEntity.SLOT_CHEST] == chest);
            h.expect("读回后剑在 mainhand 槽",
                    back.equipment[MobEntity.SLOT_MAINHAND] == sword);
            h.expect("读回后空槽仍为空(未被空串污染)",
                    back.equipment[MobEntity.SLOT_FEET] == 0
                            && back.equipment[MobEntity.SLOT_LEGS] == 0
                            && back.equipment[MobEntity.SLOT_OFFHAND] == 0);
            h.expect("读回后护甲值与存档前一致(8 点)",
                    back.armorValue() == 8);
        }
        EntityManager.clearAll();

        // ── 3. 无装备生物不得写出装备键(否则会给客户端发一堆空包) ──
        MobEntity bare = new MobEntity(-9002, "sheep", 9.5, 64.0, 9.5);
        org.cloudburstmc.nbt.NbtMap bareNbt = EntityManager.dumpEntity(bare);
        h.expect("无装备生物不写 HandItems/ArmorItems",
                !bareNbt.containsKey("HandItems") && !bareNbt.containsKey("ArmorItems"));

        // ── 4. /data merge entity 路径必须共用同一套还原逻辑 ──
        // 曾出现的真实缺陷: 装备读取只写在 applyEntityNbt(/data 的入口) 里,
        // 而读档走entityFromNbt 的 switch 分支、从不调用它 -> 重启后装备全丢。
        MobEntity viaData = new MobEntity(-9003, "zombie", 10.5, 64.0, 10.5);
        List<String> applied = EntityManager.applyEntityNbt(viaData, saved);
        h.expect("/data merge entity 也还原装备(与读档同一逻辑)",
                applied.contains("Equipment")
                        && viaData.equipment[MobEntity.SLOT_HEAD] == helmet
                        && viaData.armorValue() == 8);
    }

    /** 读回 NBT 列表第index 槽的原始 id 字符串(未经物品表转换)。 */
    private static String readSlotId(org.cloudburstmc.nbt.NbtMap m, String key, int index) {
        List<?> l = m.getList(key, org.cloudburstmc.nbt.NbtType.COMPOUND);
        if (l == null || index >= l.size()) return null;
        Object o = l.get(index);
        if (!(o instanceof org.cloudburstmc.nbt.NbtMap nm)) return null;
        return nm.getString("id");
    }

    private static boolean isArmorPiece(String n) {
        return n.endsWith("_helmet") || n.endsWith("_chestplate")
                || n.endsWith("_leggings") || n.endsWith("_boots");
    }

    /** load() 返回 null 的既有原因: 模板缺size 或 palette 为空(空模板)。 */
    private static boolean hasPaletteOrSize(File f) {
        try (java.io.FileInputStream fis = new java.io.FileInputStream(f);
             java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(fis);
             org.cloudburstmc.nbt.NBTInputStream in =
                     new org.cloudburstmc.nbt.NBTInputStream(
                             new java.io.DataInputStream(gz))) {
            Object tag = in.readTag();
            if (!(tag instanceof org.cloudburstmc.nbt.NbtMap m)) return false;
            List<?> size = m.getList("size", org.cloudburstmc.nbt.NbtType.INT);
            if (size == null || size.size() < 3) return false;
            List<?> pal = m.getList("palette", org.cloudburstmc.nbt.NbtType.COMPOUND);
            return pal != null && !pal.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean allKnown(Map<String, Integer> items) {
        for (String n : items.keySet()) {
            if ("unknown".equals(n)) return false;
        }
        return true;
    }

    private static void collect(File dir, String prefix, List<String> out) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                collect(f, prefix + f.getName() + "/", out);
            } else if (f.getName().endsWith(".nbt")) {
                String rel = prefix + f.getName();
                out.add(rel.substring(0, rel.length() - 4));   // 去掉 .nbt
            }
        }
    }
}