package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;

/**
 * #11 信标：金字塔层数 + 效果决策。
 *
 * <p>用户报「选了主/副效果还是吃不到 buff、效果也不能保存」。两个真因：
 * <ol>
 *   <li><b>层数只在"打开 UI / 确认效果"时算一次</b>，`beaconEffectTick` 直接读 BE 里的 `Levels`。
 *       金字塔后补、被拆、或从未确认过效果（BE 无 `Levels`）⇒ 层数恒 0 ⇒
 *       `if (levels &lt; 1) continue;` 把所有效果挡掉。原版是**每 tick 从世界重算**（`updateBase`）。</li>
 *   <li><b>效果决策错</b>：旧实现主效果一律 amp=1、副效果 amp=2，且副效果不看层数。
 *       原版：主效果 amp 0；**副效果只有 4 层才有**；4 层且主副相同 ⇒ 主效果升 II 级（amp 1）。</li>
 * </ol>
 *
 * <p>本用例对两个纯函数做判定：`ContainerStore.beaconLevels` 与 `beaconEffectsFor`。
 */
public final class TestBeaconLevel {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#11 信标：金字塔层数 / 效果决策");
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);

        int x = h.ox + 8, y = h.oy + 1, z = h.oz + 8;
        h.set(x, y, z, "beacon");
        h.expect("A0 没有底座 ⇒ 0 层（实测 "
            + ContainerStore.beaconLevels(DimensionType.OVERWORLD, x, y, z) + "）",
            ContainerStore.beaconLevels(DimensionType.OVERWORLD, x, y, z) == 0);

        // ── A 逐层加底座：3×3 → 1 层，5×5 → 2 层，7×7 → 3 层，9×9 → 4 层 ──
        for (int l = 1; l <= 4; l++) {
            for (int dx = -l; dx <= l; dx++)
                for (int dz = -l; dz <= l; dz++)
                    h.set(x + dx, y - l, z + dz, "iron_block");
            int got = ContainerStore.beaconLevels(DimensionType.OVERWORLD, x, y, z);
            h.expect("A" + l + " 加到第 " + l + " 层（" + (2 * l + 1) + "×" + (2 * l + 1)
                + "）⇒ levels=" + l + "（实测 " + got + "）", got == l);
        }

        // ── B 挖掉最上层**内部**一块 ⇒ 掉回 3 层（整层必须实心，不是空心环）──
        //   ★ 必须挖内部：挖角落的话"只查外环"的近似也会失败（角在环上），红测就没有判别力。
        h.set(x + 1, y - 4, z + 1, "air");
        h.expect("B1 顶层内部缺一块 ⇒ 3 层（实测 "
            + ContainerStore.beaconLevels(DimensionType.OVERWORLD, x, y, z) + "）",
            ContainerStore.beaconLevels(DimensionType.OVERWORLD, x, y, z) == 3);
        // ★ 红测：只检查外环 (|dx|==l 或 |dz|==l) 的旧近似会漏掉内部空洞 ⇒ 仍判 4 层。
        int ringOnly = ringOnlyLevels(h, x, y, z);
        h.expect("B2 ★ 红测（只查外环的旧近似）会给 " + ringOnly + " 层 ⇒ 判别力已证", ringOnly == 4);
        h.set(x + 1, y - 4, z + 1, "iron_block");
        h.expect("B3 补回内部 ⇒ 回到 4 层", ContainerStore.beaconLevels(DimensionType.OVERWORLD, x, y, z) == 4);

        // ── C 非底座方块不算（金块/钻石块算，石头不算）──
        h.set(x + 4, y - 4, z + 4, "stone");
        h.expect("C1 顶层换成石头 ⇒ 3 层", ContainerStore.beaconLevels(DimensionType.OVERWORLD, x, y, z) == 3);
        h.set(x + 4, y - 4, z + 4, "gold_block");
        h.expect("C2 顶层换成金块 ⇒ 4 层", ContainerStore.beaconLevels(DimensionType.OVERWORLD, x, y, z) == 4);
        h.set(x + 4, y - 4, z + 4, "diamond_block");
        h.expect("C3 顶层换成钻石块 ⇒ 4 层", ContainerStore.beaconLevels(DimensionType.OVERWORLD, x, y, z) == 4);
        h.set(x + 4, y - 4, z + 4, "iron_block");

        // ── D 效果决策（原版 `BeaconBlockEntity.applyEffects`）──
        // D1 1 层：只给主效果，amp 0，无副效果
        int[] e1 = ContainerStore.beaconEffectsFor(0, 1, 1);      // speed + slowness
        h.expect("D1 1 层：主=0/amp0、无副效果（实测 {" + e1[0] + "," + e1[1] + "," + e1[2] + "," + e1[3] + "}）",
            e1[0] == 0 && e1[1] == 0 && e1[2] == -1);

        // D2 3 层：仍然没有副效果（原版副效果只在 4 层）
        int[] e3 = ContainerStore.beaconEffectsFor(0, 1, 3);
        h.expect("D2 3 层：仍无副效果（实测 secondary=" + e3[2] + "）", e3[2] == -1);

        // D3 4 层 + 主副不同：主 amp0、副 amp0
        int[] e4 = ContainerStore.beaconEffectsFor(0, 1, 4);
        h.expect("D3 4 层 + 主副不同：主=0/amp0、副=1/amp0（实测 {"
            + e4[0] + "," + e4[1] + "," + e4[2] + "," + e4[3] + "}）",
            e4[0] == 0 && e4[1] == 0 && e4[2] == 1 && e4[3] == 0);

        // D4 4 层 + 主副相同：主效果升 II 级、不再单独给副效果
        int[] e4s = ContainerStore.beaconEffectsFor(0, 0, 4);
        h.expect("D4 4 层 + 主副相同：主 amp=1 且无副效果（实测 {"
            + e4s[0] + "," + e4s[1] + "," + e4s[2] + "}）",
            e4s[0] == 0 && e4s[1] == 1 && e4s[2] == -1);

        // D5 主效果为 -1（不选）⇒ 什么都不给
        int[] eNone = ContainerStore.beaconEffectsFor(-1, 1, 4);
        h.expect("D5 没选主效果 ⇒ 全不施加", eNone[0] == -1 && eNone[2] == -1);

        // D6 层数为 0 ⇒ 全不施加（防"没底座也给 buff"）
        int[] e0 = ContainerStore.beaconEffectsFor(0, 1, 0);
        h.expect("D6 0 层 ⇒ 全不施加", e0[0] == -1 && e0[2] == -1);

        // ── E 时长：(9 + 2L) * 20 = 220/260/300/340 ──
        int[] want = {220, 260, 300, 340};
        boolean durOk = true;
        StringBuilder durDetail = new StringBuilder();
        for (int l = 1; l <= 4; l++) {
            int d = ContainerStore.beaconDuration(l);
            if (d != want[l - 1]) { durOk = false; durOk = false; }
            durDetail.append(l).append("层=").append(d).append(" ");
        }
        h.expect("E1 时长 = (9+2L)*20（实测 " + durDetail.toString().trim() + "）", durOk);

        h.report("#11 beaconlevel");
    }

    /** 【红测】旧近似：只检查第 l 层的**外环**（|dx|==l 或 |dz|==l），不检查内部。 */
    private static int ringOnlyLevels(FarmHarness h, int x, int y, int z) {
        int levels = 0;
        for (int l = 1; l <= 4; l++) {
            boolean ok = true;
            for (int dx = -l; dx <= l && ok; dx++) {
                for (int dz = -l; dz <= l; dz++) {
                    if (Math.abs(dx) != l && Math.abs(dz) != l) continue;   // 只看外环
                    String n = h.name(x + dx, y - l, z + dz);
                    if (!"iron_block".equals(n) && !"gold_block".equals(n)
                        && !"diamond_block".equals(n) && !"emerald_block".equals(n)
                        && !"netherite_block".equals(n)) { ok = false; break; }
                }
            }
            if (!ok) break;
            levels = l;
        }
        return levels;
    }

    private TestBeaconLevel() { }
}
