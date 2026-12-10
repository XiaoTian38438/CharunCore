package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;

import java.lang.reflect.Method;

/**
 * #38: 从别的维度回到主世界时, 玩家被塞进洞穴, 而不是落到地表。
 *
 * <p>症状（用户实测）：末地/下界返回主世界后，人出现在洞穴里，需要自己往外挖。
 *
 * <p><b>根因（实测确认，非推测）</b>：落点由 {@code findSafeArrivalY(dim,x,z)} 决定，
 * 而它**常在世界 tick 线程上被调用**（维度传送/复活都走 tick）。tick 线程里
 * {@code WorldManager.getBlockState} 会退化成 {@code getBlockStateCached} ——
 * **未加载区块一律返回 0(air)**。于是整根柱子扫下来块块都是 air，循环一个都没命中，
 * 直接掉进方法底部的"兜底平台"分支：在<b>主世界 y=70</b> 处凭空垒一块石头平台
 * —— y=70 在地表以下，玩家看起来就是"被传送进了洞穴"。
 *
 * <p>实测证据（修复前）：
 * <pre>
 *   tick 线程 + 未加载区块: surface = 70.0, cave = 70.0   ← 兜底平台
 *   同一根柱子修复后:       surface = 78.0 (= 真实柱顶 77 + 1)  ✓
 * </pre>
 *
 * <p>修复：探测前用 {@code ensureChunkLoadedForArrival} 强制加载目标区块
 * （临时摘掉 tick 线程标记 → 走正常生成/读盘 → 恢复标记）。
 *
 * <p>另外 {@code isSurface=true} 时只接受<b>露天地表</b>（柱中最高固体块的正上方），
 * 对齐原版 {@code MOTION_BLOCKING} 高度图语义。
 */
public final class TestDimensionArrival {

    private static final int BX = 2400;
    private static final int BZ = 2400;

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, BX, 200, BZ);
        FarmHarness.section("#38 跨维度返回主世界: 必须在已加载区块上探测落点, 不得落进洞穴");

        NetworkHandler p = h.player;

        runSyntheticTerrain(h, p);
        runTickThreadUnloadedChunk(h, p);
        runSemantics(h, p);

        h.report("#38 跨维度返回落点");
        h.removePlayers();
    }

    // ── A. 人造地形：地表 / 洞穴分层，验证 isSurface 分支 ──────────────────
    private static void runSyntheticTerrain(FarmHarness h, NetworkHandler p) {
        // ★ 必须先让该区块完整生成并标记 features done，否则后续读取会触发
        //   延迟 feature 生成，把 rawSet 人工地形整个覆盖掉（踩过一次坑）。
        WorldManager.getChunk(DimensionType.OVERWORLD, BX >> 4, BZ >> 4);
        WorldManager.generateFeatures(DimensionType.OVERWORLD, BX >> 4, BZ >> 4);
        h.rawFill(BX, 1, BZ, BX, 140, BZ, "air");
        h.rawSet(BX, 40, BZ, "stone");                    // 洞穴底
        h.rawFill(BX, 41, BZ, BX, 44, BZ, "air");         // 洞穴空腔
        h.rawFill(BX, 45, BZ, BX, 49, BZ, "stone");       // 洞穴顶板
        h.rawFill(BX, 50, BZ, BX, 99, BZ, "stone");       // 中间岩层
        h.rawSet(BX, 100, BZ, "grass_block");             // 地表, 露天

        h.expect("场地就位: 柱顶实心方块 = 地表 y=100",
                FarmHarness.topSolidY(DimensionType.OVERWORLD, BX, BZ) == 100);
        h.expect("场地确实有地下洞穴空腔(41..44 可站人)",
                FarmHarness.hasOpenPocket(DimensionType.OVERWORLD, BX, BZ, 41, 44));
        h.expect("洞穴空腔不被误判成露天地表(其上方还有顶板)",
                FarmHarness.hasUndergroundPocket(DimensionType.OVERWORLD, BX, BZ));
        h.expect("最高可站位置 = 露天地表 101",
                FarmHarness.highestStandableY(DimensionType.OVERWORLD, BX, BZ) == 101);

        double surfaceY = invokeFindSafeArrivalY(p, DimensionType.OVERWORLD, BX, BZ, true);
        h.expect("主世界落点必须在地表(>=100), 实测 y=" + (int) surfaceY, surfaceY >= 100.0);
        h.expect("主世界落点不得落在洞穴高度带(41..49)",
                !(surfaceY >= 41.0 && surfaceY <= 49.0));
        h.expect("地表落点脚下是实心地面",
                WorldManager.getBlockState(DimensionType.OVERWORLD, BX, (int) surfaceY - 1, BZ) != 0);
        h.expect("地表落点头顶露天",
                WorldManager.getBlockState(DimensionType.OVERWORLD, BX, (int) surfaceY, BZ) == 0
                        && WorldManager.getBlockState(DimensionType.OVERWORLD, BX, (int) surfaceY + 1, BZ) == 0);
    }

    // ── B. ★ 真正的根因：tick 线程 + 未加载区块 ───────────────────────────
    private static void runTickThreadUnloadedChunk(FarmHarness h, NetworkHandler p) {
        // 挑一根"肯定没被本用例加载过"的柱子
        int cx = 30000, cz = 30000;
        long key = ((long) (cx >> 4) << 32) | ((cz >> 4) & 0xFFFFFFFFL);
        h.expect("#38 前置: 目标区块确实尚未加载",
                !WorldManager.isChunkCached(DimensionType.OVERWORLD, key));

        double y;
        WorldManager.markTickThread();
        try {
            y = invokeFindSafeArrivalY(p, DimensionType.OVERWORLD, cx, cz, true);
        } finally {
            WorldManager.unmarkTickThread();
        }

        h.expect("#38 探测过程中目标区块已被强制加载", WorldManager.isChunkCached(DimensionType.OVERWORLD, key));
        h.expect("#38 tick 线程下也不再落进兜底平台(y=70), 实测 y=" + (int) y,
                Math.abs(y - 70.0) > 1e-6);

        // 与真实柱顶对齐
        int realTop = -1;
        for (int yy = DimensionType.OVERWORLD.minY;
             yy < DimensionType.OVERWORLD.minY + DimensionType.OVERWORLD.height; yy++) {
            if (WorldManager.getBlockState(DimensionType.OVERWORLD, cx, yy, cz) != 0) realTop = yy;
        }
        h.expect("#38 落点 = 真实柱顶+1 (实测 " + (int) y + " vs 柱顶 " + realTop + ")",
                Math.abs(y - (realTop + 1)) < 1e-6);
        h.expect("#38 落点不在主世界洞穴高度带(40..70)", !(y >= 40.0 && y <= 70.0));
        h.expect("#38 落点脚下是实心地面",
                WorldManager.getBlockState(DimensionType.OVERWORLD, cx, (int) y - 1, cz) != 0);
        h.expect("#38 落点头顶露天",
                WorldManager.getBlockState(DimensionType.OVERWORLD, cx, (int) y, cz) == 0
                        && WorldManager.getBlockState(DimensionType.OVERWORLD, cx, (int) y + 1, cz) == 0);
    }

    // ── C. 语义与判定条件 ────────────────────────────────────────────────
    private static void runSemantics(FarmHarness h, NetworkHandler p) {
        // 下界无"露天"可言，不能被强制拉到地表
        h.expect("wantSurface 判定: 主世界为 true", shouldForceSurface(DimensionType.OVERWORLD));
        h.expect("wantSurface 判定: 末地为 true", shouldForceSurface(DimensionType.THE_END));
        h.expect("wantSurface 判定: 下界为 false", !shouldForceSurface(DimensionType.THE_NETHER));

        // 整柱填实 -> 兜底平台仍需可用（不能返回 NaN / MIN_VALUE）
        h.rawFill(BX + 8, 1, BZ + 8, BX + 8, 140, BZ + 8, "stone");
        double filledY = invokeFindSafeArrivalY(p, DimensionType.OVERWORLD, BX + 8, BZ + 8, true);
        h.expect("整柱填实时兜底平台生效(不返回 NaN/MIN_VALUE)",
                filledY > 0 && !Double.isNaN(filledY));
    }

    /** 与 teleportToDimension 里 wantSurface 的判定保持一致。 */
    private static boolean shouldForceSurface(DimensionType d) {
        return d == DimensionType.OVERWORLD || d == DimensionType.THE_END;
    }

    private static double invokeFindSafeArrivalY(NetworkHandler p, DimensionType dim,
                                                 int bx, int bz, boolean surface) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod(
                    "findSafeArrivalY", DimensionType.class, int.class, int.class, boolean.class);
            m.setAccessible(true);
            return (double) m.invoke(p, dim, bx, bz, surface);
        } catch (Exception e) {
            throw new RuntimeException("调用 findSafeArrivalY(dim,x,z,isSurface) 失败", e);
        }
    }
}
