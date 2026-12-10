package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.MobEntity;

import java.lang.reflect.Method;

/**
 * #11：骑乘（马/驴/骡/猪/炽足兽）。
 *
 * <h2>根因</h2>
 * {@code interact}（{@code ServerboundInteractPacket}，1.21 = <b>0x3E</b>）这条包
 * <b>此前完全没有处理</b> —— 右键马/猪毫无反应，所以"没有骑乘功能"。
 * （矿车骑乘走的是方块交互路径，所以只有矿车能坐。）
 *
 * <h2>断言</h2>
 * <ol>
 *   <li>★ 手里有鞍 → 右键马：装鞍并骑上（{@code riddenEntity}、{@code passengerEid}）；</li>
 *   <li>★ 鞍被消耗（生存模式）；</li>
 *   <li>★ 已装鞍再右键 → 直接骑上（不消耗）；</li>
 *   <li>★ 下马后状态清空；</li>
 *   <li>★ 反面对照：手里没鞍时右键**不能**骑上。</li>
 * </ol>
 */
public final class TestRiding {

    public static void run() {
        try { runInner(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void runInner() throws Exception {
        FarmHarness.teardownAll();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#11 骑乘（马/猪）");

        NetworkHandler p = h.player;
        p.gameMode = 0;                                   // 生存：鞍会被消耗
        int saddle = BlockManager.getItemIdByName("saddle");
        h.expect("自检：saddle 物品存在", saddle > 0);

        Method dismount = NetworkHandler.class.getDeclaredMethod("dismount");
        dismount.setAccessible(true);

        // ① 手里没鞍 → 不能骑
        MobEntity horse0 = h.spawnMob("horse", h.ox + 3, h.oy, h.oz + 3);
        h.expect("自检：马已生成", horse0 != null);
        // ★ 本用例只验证"鞍 + 骑乘"，不验证驯服 —— 未驯服的马骑上只有 1/3 概率成功
        //   （驯服逻辑见 `taming` 用例），所以这里先把它设为已驯服。
        horse0.tamed = true;
        FarmHarness.interactEntity(p, horse0.id, false);
        h.expect("★ 反面对照：手里没鞍时右键不能骑上",
            p.riddenEntity == null && horse0.passengerEid < 0);

        // ② 拿鞍 → 右键：装鞍 + 骑上 + 消耗
        int held = 36 + p.heldItemSlot;
        p.data.inventoryIds[held] = saddle;
        p.data.inventoryCounts[held] = 1;
        FarmHarness.interactEntity(p, horse0.id, false);
        h.expect("★ 有鞍右键 → 骑上（riddenEntity）", p.riddenEntity == horse0);
        h.expect("★ 坐骑记录了乘客 eid", horse0.passengerEid == p.eid);
        h.expect("★ 已装鞍", horse0.saddled);
        h.expect("★ 鞍被消耗（生存模式）", p.data.inventoryIds[held] != saddle);

        // ③ 下马
        dismount.invoke(p);
        h.expect("★ 下马后 riddenEntity 清空", p.riddenEntity == null);
        h.expect("★ 下马后坐骑乘客清空", horse0.passengerEid < 0);
        h.expect("★ 鞍仍保留在坐骑上（原版行为）", horse0.saddled);

        // ④ 已装鞍 → 空手右键直接骑上
        p.data.inventoryIds[held] = 0;
        p.data.inventoryCounts[held] = 0;
        FarmHarness.interactEntity(p, horse0.id, false);
        h.expect("★ 已装鞍时空手右键也能骑上", p.riddenEntity == horse0
            && horse0.passengerEid == p.eid);

        h.report("#11 骑乘");
    }

    private TestRiding() {}
}
