package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.DimensionType;

/**
 * 【#198/#200】末影龙蛋：**敲击瞬移** + **重力下落**。
 *
 * <p>原版 {@code DragonEggBlock}（混淆 `ecc`）：
 * <ul>
 *   <li>{@code extends FallingBlock} —— 有重力，拆掉底座会落地；</li>
 *   <li>{@code attack / use} 两条口子都调 {@code teleport}：生存模式敲它**不破坏**，
 *       而是在原位 ±5 格内找一个"可站立且上方有空间"的位置把自己挪过去；</li>
 *   <li>创造模式（gameMode==1）才会真的打掉。</li>
 * </ul>
 * 旧实现两条都缺：敲一下就正常掉落，拆掉底座它悬空。
 *
 * <p>红测：{@code -Dcharun.legacyDragonEgg=true} 恢复"敲即破坏、无重力"。
 */
public final class TestDragonEgg {

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.THE_END, 0, 120, 0);
        FarmHarness.section("#198/#200 末影龙蛋：敲击瞬移 + 重力");

        // ── 场景：一块 15x15 末地石平台，中央放龙蛋 ──
        h.rawFill(-7, 119, -7, 7, 119, 7, "end_stone");
        h.rawFill(-7, 120, -7, 7, 124, 7, "air");
        int ex = 0, ey = 120, ez = 0;
        h.set(ex, ey, ez, "dragon_egg");
        h.expect("前置：龙蛋已放置（实测 " + h.name(ex, ey, ez) + "）",
            "dragon_egg".equals(h.name(ex, ey, ez)));

        NetworkHandler p = h.addPlayer(3.5, 121, 3.5);

        // ── 1) 生存模式敲击 → 瞬移，不破坏、不掉落 ──
        int itemBefore = h.countItems("dragon_egg");
        p.testBreakBlock(ex, ey, ez);
        h.tick(2);

        boolean originEmpty = !"dragon_egg".equals(h.name(ex, ey, ez));
        int[] found = findEgg(h, ex, ey, ez, 8);
        h.note("敲击后原位=" + h.name(ex, ey, ez)
            + "，附近龙蛋=" + (found == null ? "无" : "(" + found[0] + "," + found[1] + "," + found[2] + ")")
            + "，掉落物 dragon_egg=" + (h.countItems("dragon_egg") - itemBefore));
        h.expect("★ 敲击后原位不再是龙蛋（原版：瞬移而非留存）", originEmpty);
        h.expect("★ 附近能找到龙蛋（说明真的挪走了，不是被破坏）", found != null);
        if (found != null) {
            h.expect("★ 落点下方有支撑（能站住）", !h.isAir(found[0], found[1] - 1, found[2]));
            h.expect("★ 落点自身是龙蛋", "dragon_egg".equals(h.name(found[0], found[1], found[2])));
            // 原版是 `nextInt(16)-nextInt(16)` ⇒ ±15；本实现取 ±8（观感更贴近"原地挪一下"）。
            h.expect("★ 落点在 ±8 格内（本实现的 teleport 半径）",
                Math.abs(found[0] - ex) <= 8 && Math.abs(found[2] - ez) <= 8
                    && Math.abs(found[1] - ey) <= 4);
        }
        h.expect("★ 不掉落龙蛋物品（原版不掉落，因为它没被破坏）",
            h.countItems("dragon_egg") == itemBefore);

        // ── 1b) 左键"开始挖"的瞬间（status=0）就必须瞬移，而不是等挖完 ──
        h.set(-4, 120, -4, "dragon_egg");
        boolean handled = p.testDragonEggAttack(-4, 120, -4);
        h.tick(2);
        int[] moved = findEgg(h, -4, 120, -4, 8);
        h.note("左键后 handled=" + handled + "，原位=" + h.name(-4, 120, -4)
            + "，附近龙蛋=" + (moved == null ? "无" : "(" + moved[0] + "," + moved[1] + "," + moved[2] + ")"));
        h.expect("★ 左键龙蛋被识别为\"攻击→瞬移\"（不是开始挖）", handled);
        h.expect("★ 左键后原位变空", !"dragon_egg".equals(h.name(-4, 120, -4)));
        h.expect("★ 左键后龙蛋还在（瞬移而非破坏）", findEgg(h, -4, 120, -4, 8) != null);

        // ── 2) 创造模式敲击 → 真的破坏 ──
        p.gameMode = 1;
        int[] cur = findEgg(h, ex, ey, ez, 8);
        if (cur == null) { h.set(ex, ey, ez, "dragon_egg"); cur = new int[]{ex, ey, ez}; }
        p.testBreakBlock(cur[0], cur[1], cur[2]);
        h.tick(2);
        h.expect("★ 创造模式敲击：龙蛋被真的打掉（实测 " + h.name(cur[0], cur[1], cur[2]) + "）",
            !"dragon_egg".equals(h.name(cur[0], cur[1], cur[2])));
        p.gameMode = 0;

        // ── 3) 重力：抽掉底座后要下落到底 ──
        int gx = -5, gz = 5;
        h.set(gx, 130, gz, "dragon_egg");
        h.set(gx, 129, gz, "end_stone");       // 底座
        h.set(gx, 128, gz, "air");
        h.set(gx, 127, gz, "air");
        h.expect("前置：悬空底座上的龙蛋（实测 " + h.name(gx, 130, gz) + "）",
            "dragon_egg".equals(h.name(gx, 130, gz)));
        h.set(gx, 129, gz, "air");             // 抽掉底座
        h.tick(40);
        int eggY = -1;
        for (int y = 119; y <= 131; y++) {
            if ("dragon_egg".equals(h.name(gx, y, gz))) { eggY = y; break; }
        }
        h.note("抽底座后龙蛋 y=" + eggY + "（落点 119 石面 ⇒ 应为 120）");
        h.expect("★ 龙蛋有重力：抽掉底座会下落（实测 y=" + eggY + "）", eggY > 0 && eggY < 130);
        h.expect("★ 落到最近的地面（末地石顶 119 上方 = 120，实测 " + eggY + "）", eggY == 120);

        FarmHarness.teardownAll();
        h.report("#198/#200 龙蛋");
    }

    private static int[] findEgg(FarmHarness h, int cx, int cy, int cz, int r) {
        for (int dy = -r; dy <= r; dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if ("dragon_egg".equals(h.name(cx + dx, cy + dy, cz + dz))) {
                        return new int[]{cx + dx, cy + dy, cz + dz};
                    }
                }
            }
        }
        return null;
    }

    private TestDragonEgg() {}
}
