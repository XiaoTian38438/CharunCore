package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

import java.lang.reflect.Method;

/**
 * #11 续：驯服（狼 / 猫 / 马）。
 *
 * <p>走**真实** {@code interact}(<b>0x19</b>) 包 → {@code handleMobInteract}，与原版一致：
 * 狼喂骨头、猫喂生鳕鱼/生鲑鱼，各 **1/3** 概率驯服；马未驯服时骑上去也有 1/3 概率成功，
 * 否则被甩下。
 *
 * <p>概率断言用**多次循环**（30 次失败概率 (2/3)^30 ≈ 5e-6），并带负面对照。
 */
public final class TestTaming {

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#11 驯服（狼/猫/马）");

        NetworkHandler p = h.player;
        p.gameMode = 0;
        int held = 36 + p.heldItemSlot;

        // ① 狼 + 骨头：1/3 概率，循环 30 次必成
        MobEntity wolf = h.spawnMob("wolf", h.ox + 3, h.oy, h.oz + 3);
        int bone = BlockManager.getItemIdByName("bone");
        h.expect("自检：bone 存在", bone > 0);
        h.expect("自检：狼未驯服", !wolf.tamed);
        // 负面对照：手里是泥土
        p.data.inventoryIds[held] = BlockManager.getItemIdByName("dirt");
        p.data.inventoryCounts[held] = 64;
        FarmHarness.interactEntity(p, wolf.id, false);
        h.expect("★ 反面对照：喂非食物不能驯服", !wolf.tamed);

        p.data.inventoryIds[held] = bone;
        p.data.inventoryCounts[held] = 64;
        for (int i = 0; i < 30 && !wolf.tamed; i++) FarmHarness.interactEntity(p, wolf.id, false);
        h.expect("★ 狼 + 骨头（1/3 概率，30 次内）→ 已驯服", wolf.tamed);
        h.expect("★ 驯服后记录了主人 UUID", wolf.owner != null && wolf.owner.equals(p.uuid));
        h.expect("★ 骨头被消耗", p.data.inventoryCounts[held] < 64);

        // ② 猫 + 生鳕鱼
        MobEntity cat = h.spawnMob("cat", h.ox + 5, h.oy, h.oz + 5);
        int cod = BlockManager.getItemIdByName("cod");
        h.expect("自检：cod 存在", cod > 0);
        p.data.inventoryIds[held] = cod;
        p.data.inventoryCounts[held] = 64;
        for (int i = 0; i < 30 && !cat.tamed; i++) FarmHarness.interactEntity(p, cat.id, false);
        h.expect("★ 猫 + 生鳕鱼（1/3 概率，30 次内）→ 已驯服", cat.tamed);

        // ③ 马：骑上去有 1/3 概率驯服，否则被甩下
        MobEntity horse = h.spawnMob("horse", h.ox + 7, h.oy, h.oz + 7);
        int saddle = BlockManager.getItemIdByName("saddle");
        p.data.inventoryIds[held] = saddle;
        p.data.inventoryCounts[held] = 64;
        boolean mountedOnce = false;
        for (int i = 0; i < 30 && !horse.tamed; i++) {
            FarmHarness.interactEntity(p, horse.id, false);
            if (p.riddenEntity == horse) { mountedOnce = true; break; }
        }
        h.expect("★ 马未驯服时骑上（1/3 概率，30 次内）→ 已驯服", horse.tamed);
        h.expect("★ 驯服成功后确实骑上去了", mountedOnce && p.riddenEntity == horse);

        h.report("#11 驯服");
    }

    private TestTaming() {}
}
