package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.MobEntity;
import com.CharunCore.server.world.entity.PotionEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Bug52: 药水全链路 —— 酿造 / 饮用 / 投掷 / 溅射。
 *
 * <p>清单原文：<i>"吃东西没有吃的动画，喝药水没有受到效果，喷溅型、滞留性无法使用，
 * 且使用完了不管是什么类型，全部变为瓶子，而不是喷溅瓶"</i>。
 *
 * <p>报告核查结论：前三条已在代码里实现；最后一条"全部变为瓶子"与源码**相反**
 * （喷溅瓶被扣除后直接生成投掷物，从不产出空瓶），疑似更早版本的症状。
 * 报告另点出一处**真实隐患**：投掷物若拿不到效果串（`effects == null`），
 * {@code PotionEntity.smash} 会整体跳过 —— 即"喷溅瓶命中却毫无效果"。
 *
 * <p>本用例对着**真实酿造台 / 真实实体 tick** 跑完整链路，逐环验证，而不是只读代码。
 */
public final class TestPotion {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("药水: 酿造→投掷→溅射→饮用(Bug52)");

        h.buildArena(16, 8, "stone");
        int ox = h.ox, oy = h.oy, oz = h.oz;

        int potionId = BlockManager.getItemIdByName("potion");
        int gunpowderId = BlockManager.getItemIdByName("gunpowder");
        int blazeId = BlockManager.getItemIdByName("blaze_powder");
        int splashId = BlockManager.getItemIdByName("splash_potion");
        int lingeringId = BlockManager.getItemIdByName("lingering_potion");
        int breathId = BlockManager.getItemIdByName("dragon_breath");
        int bottleId = BlockManager.getItemIdByName("glass_bottle");
        h.expect("药水/火药/烈焰粉/喷溅瓶/滞留瓶/龙息/玻璃瓶 id 均有效",
                potionId > 0 && gunpowderId > 0 && blazeId > 0
                        && splashId > 0 && lingeringId > 0 && breathId > 0 && bottleId > 0);

        // ── 1. 酿造: 药水 + 火药 → 喷溅药水 ──
        h.set(ox, oy, oz, "brewing_stand");
        ContainerStore.BrewingData b = ContainerStore.brewing(
                new ContainerStore.Pos(h.dim, ox, oy, oz));

        b.slots[0] = potionId; b.slots[1] = 1;
        b.potionType[0] = "speed|0|3600";
        b.slots[6] = gunpowderId; b.slots[7] = 1;
        b.slots[8] = blazeId;     b.slots[9] = 1;

        h.tick(460);   // 400 tick 酿造 + 余量

        h.expect("★ 酿造后瓶子变为喷溅药水(而非普通瓶子)",
                b.slots[0] == splashId);
        h.expect("喷溅化不改变效果串", "speed|0|3600".equals(b.potionType[0]));
        h.expect("火药材料被消耗", b.slots[7] == 0);
        h.expect("燃料被消耗(烈焰粉)", b.slots[8] == 0 || b.slots[9] < 1);

        // ── 2. 滞留: 喷溅药水 + 龙息 → 滞留药水 ──
        b.slots[6] = breathId; b.slots[7] = 1;
        b.slots[8] = blazeId;  b.slots[9] = 1;
        h.tick(460);
        h.expect("★ 喷溅 + 龙息 → 滞留药水", b.slots[0] == lingeringId);
        h.expect("滞留化仍保留效果串", "speed|0|3600".equals(b.potionType[0]));

        // ── 3. 投掷: 携带效果的喷溅瓶 → 投掷物必须带效果 ──
        NetworkHandler p = h.player;
        int held = 36;                       // 快捷栏 0 -> 背包槽 36
        p.heldItemSlot = 0;
        p.data.inventoryIds[held] = splashId;
        p.data.inventoryCounts[held] = 1;
        p.data.inventoryPotion[held] = "speed|0|3600";
        p.yaw = 0f; p.pitch = 25f;           // yaw=0 -> 朝 +Z, 略朝下 -> 落在近处

        invokeThrowPotion(p, false);
        PotionEntity pot = findPotion(h);
        h.expect("投掷生成药水投掷物", pot != null);
        h.expect("★ 投掷物携带效果串(非 null) —— 报告担心的隐患点",
                pot != null && potEffects(pot) != null
                        && potEffects(pot).contains("speed"));

        // ── 4. 溅射: 落地后必须对半径内生物生效 ──
        MobEntity mob = h.spawnMob("zombie", ox + 1, oy, oz + 1);
        h.expect("目标生物已生成且无效果", mob.activeEffects.isEmpty());

        tickUntilPotionGone(h, mob);         // 投掷物飞行 -> 落地碎裂(目标钉住, 见方法注释)
        h.expect("★ 溅射把效果施加到了附近生物",
                mob.activeEffects.containsKey("speed"));
        h.expect("投掷物已碎裂消失", findPotion(h) == null);

        // ── 5. 无效果喷溅瓶: 不得崩溃, 也不得凭空产生效果 ──
        int held2 = 37;
        p.data.inventoryIds[held2] = splashId;
        p.data.inventoryCounts[held2] = 1;
        p.data.inventoryPotion[held2] = null;   // 水瓶式: 无效果
        p.heldItemSlot = 1;
        MobEntity mob2 = h.spawnMob("zombie", ox + 1, oy, oz + 1);
        int before2 = mob2.activeEffects.size();
        invokeThrowPotion(p, false);
        tickUntilPotionGone(h, mob2);
        h.expect("无效果喷溅瓶落地不崩溃", true);
        h.expect("无效果喷溅瓶不凭空产生效果",
                mob2.activeEffects.size() == before2);

        // ── 6. 投掷不返还空瓶(对齐原版: 喷溅/滞留整瓶消耗) ──
        int bottlesBefore = countItem(p, bottleId);
        int held3 = 38;
        p.data.inventoryIds[held3] = splashId;
        p.data.inventoryCounts[held3] = 1;
        p.data.inventoryPotion[held3] = "speed|0|3600";
        p.heldItemSlot = 2;
        invokeThrowPotion(p, false);
        tickUntilPotionGone(h);
        h.expect("投掷喷溅瓶不返还玻璃瓶(原版整瓶消耗)",
                countItem(p, bottleId) == bottlesBefore);

        // ── 7. 饮用普通药水: 施加效果 + 返还空瓶 ──
        int held4 = 39;
        p.data.inventoryIds[held4] = potionId;
        p.data.inventoryCounts[held4] = 1;
        p.data.inventoryPotion[held4] = "speed|0|3600";
        p.heldItemSlot = 3;
        int bottlesBefore2 = countItem(p, bottleId);
        invokeStartDrink(p, held4);
        // 饮用需等 1.6s 结算, 用真实时间推进
        try { Thread.sleep(1750); } catch (InterruptedException ignored) { }
        invokeTickEating(p);
        h.expect("★ 饮用后玩家获得效果", p.hasEffect("speed"));
        h.expect("饮用后返还空瓶(原版行为)", countItem(p, bottleId) > bottlesBefore2);
        // 注意: 返还的玻璃瓶会落进刚空出的同一个槽, 所以不能断言"该槽为空",
        // 只能断言"该槽已不再是药水"。
        h.expect("饮用后药水被消耗(该槽不再是药水)",
                p.data.inventoryIds[held4] != potionId);

        // ── 5. ★ 药水名 → 效果串（创造模式拿药水的路径）──────────────────────
        //   实机 1~3 条（喝药无效 / 喷溅无效 / 滞留无效）的统一根因：
        //   `inventoryPotion` 存的是**药水名**（"swiftness"），而所有消费方
        //   （饮用结算 / PotionEntity.smash）按 "effect|amp|dur" 解析 → 全被跳过。
        String swift = potionEffectsOfName("swiftness");
        String longSw = potionEffectsOfName("long_swiftness");
        String strongSw = potionEffectsOfName("strong_swiftness");
        String turtle = potionEffectsOfName("turtle_master");
        h.note("  swiftness=" + swift + "  long=" + longSw + "  strong=" + strongSw);
        h.expect("★ swiftness 映射为 speed|0|3600", "speed|0|3600".equals(swift));
        h.expect("★ long_swiftness 映射为 speed|0|9600", "speed|0|9600".equals(longSw));
        h.expect("★ strong_swiftness 映射为 speed|1|1800", "speed|1|1800".equals(strongSw));
        h.expect("★ turtle_master 有两个效果（resistance + slowness）",
            turtle != null && turtle.contains("resistance") && turtle.contains("slowness"));
        h.expect("★ water 无效果（映射为空）",
            potionEffectsOfName("water") == null || potionEffectsOfName("water").isEmpty());
        h.expect("★ 映射出的效果串能被 parsePotion 解析（时长 3600）",
            parsePotionOf(p, swift)[2] == 3600);
        h.expect("★ 旧格式（裸药水名）parsePotion 解析失败——正是「没有效果」的根因",
            parsePotionOf(p, "swiftness")[2] == 0);

        h.report("药水 Potion");
        h.removePlayers();
    }

    /** 统计玩家背包内某物品总数。 */
    private static int countItem(NetworkHandler p, int itemId) {
        int n = 0;
        for (int i = 0; i < p.data.inventoryIds.length; i++) {
            if (p.data.inventoryIds[i] == itemId) n += p.data.inventoryCounts[i];
        }
        return n;
    }

    private static PotionEntity findPotion(FarmHarness h) {
        for (Entity e : com.CharunCore.server.world.entity.EntityManager.getAllEntities()) {
            if (e instanceof PotionEntity pe) return pe;
        }
        return null;
    }

    /** 推进世界直到投掷物消失(碎裂/超时), 上限 120 tick 防止死循环。 */
    private static void tickUntilPotionGone(FarmHarness h) {
        tickUntilPotionGone(h, null);
    }

    /**
     * 同上，但可把某个生物**钉在原地**。
     *
     * <p>【测试加固】溅射距离判定用的是"生物中心 vs 药水落点"（半径 4），
     * 而目标生物会追踪玩家自己走位 —— 它恰好处于半径**临界点**（水平 2.5~3.5 格）。
     * 于是任何影响 AI 走位的改动（实测：跳跃初速 0.42→0.49 使最大升高 0.90→1.26 格）
     * 都会让这条断言无故翻转，而溅射逻辑本身没有任何变化。
     * 本用例测的是"溅射落地后对半径内生物生效"，与生物走位无关，故把目标钉住。
     */
    private static void tickUntilPotionGone(FarmHarness h, MobEntity pin) {
        double px = 0, py = 0, pz = 0;
        if (pin != null) { px = pin.x; py = pin.y; pz = pin.z; }
        for (int i = 0; i < 120; i++) {
            if (pin != null) { pin.x = px; pin.y = py; pin.z = pz; pin.vx = 0; pin.vz = 0; }
            h.tickOnce();
            if (findPotion(h) == null) return;
        }
    }

    // ── 反射访问私有方法/字段 ──────────────────────────────────────────
    private static void invokeThrowPotion(NetworkHandler p, boolean lingering) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("throwPotion", boolean.class);
            m.setAccessible(true);
            m.invoke(p, lingering);
        } catch (Exception e) {
            throw new RuntimeException("调用 throwPotion 失败", e);
        }
    }

    private static void invokeStartDrink(NetworkHandler p, int slot) {
        try {
            Field fin = NetworkHandler.class.getDeclaredField("eatingFinishAt");
            fin.setAccessible(true);
            fin.setLong(p, System.currentTimeMillis() + 1600L);
            Field fs = NetworkHandler.class.getDeclaredField("eatingSlot");
            fs.setAccessible(true);
            fs.setInt(p, slot);
            Field fm = NetworkHandler.class.getDeclaredField("eatingMode");
            fm.setAccessible(true);
            fm.setInt(p, 1);
        } catch (Exception e) {
            throw new RuntimeException("设置饮用状态失败", e);
        }
    }

    private static void invokeTickEating(NetworkHandler p) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("tickEating");
            m.setAccessible(true);
            m.invoke(p);
        } catch (Exception e) {
            throw new RuntimeException("调用 tickEating 失败", e);
        }
    }

    /** 反射读 NetworkHandler.POTION_NAME_TO_EFFECTS。 */
    @SuppressWarnings("unchecked")
    private static String potionEffectsOfName(String name) {
        try {
            Field f = NetworkHandler.class.getDeclaredField("POTION_NAME_TO_EFFECTS");
            f.setAccessible(true);
            java.util.Map<String, String> m = (java.util.Map<String, String>) f.get(null);
            return m.get(name);
        } catch (Exception e) {
            throw new RuntimeException("反射读取 POTION_NAME_TO_EFFECTS 失败", e);
        }
    }

    /** 反射调 NetworkHandler.parsePotion(String) → [effectId, amp, duration]。 */
    private static int[] parsePotionOf(NetworkHandler p, String s) {
        try {
            java.lang.reflect.Method m = NetworkHandler.class.getDeclaredMethod(
                "parsePotion", String.class);
            m.setAccessible(true);
            return (int[]) m.invoke(p, s);
        } catch (Exception e) {
            throw new RuntimeException("反射调用 parsePotion 失败", e);
        }
    }

    private static String potEffects(PotionEntity pot) {
        try {
            Field f = PotionEntity.class.getDeclaredField("effects");
            f.setAccessible(true);
            return (String) f.get(pot);
        } catch (Exception e) {
            throw new RuntimeException("反射读取 PotionEntity.effects 失败", e);
        }
    }
}