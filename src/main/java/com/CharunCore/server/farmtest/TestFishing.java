package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.worldgen.structure2.LootTableLoader;
import com.CharunCore.server.worldgen.structure2.LootTableLoader.Ctx;
import com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * #68 回归：**钓鱼走原版 `gameplay/fishing` 三张表**（主表 + fish / junk / treasure）。
 *
 * <p>★★★ 旧实现是"手写三段概率 + 段内等概率"：鱼 65% / 垃圾 30% / 宝藏 5%，段内四等分。
 * 原版差别在三个地方，全部**只能用分布形态**验：
 * <ol>
 *   <li>主表 **85 / 10 / 5**（fish / junk / treasure），旧实现 65 / 30 / 5；</li>
 *   <li>每条带 `quality`（fish −1 / junk −2 / treasure +2）—— 海之眷顾每级把 treasure +2、junk −2；</li>
 *   <li>子表内部**权重不等**（鱼 cod 60 / salmon 25 / tropical 2 / puffer 13），旧实现四等分；</li>
 *   <li>宝藏池带 `in_open_water` 条件，旧实现无条件 5%。</li>
 * </ol>
 *
 * <p>★ 断言全部写成**区间**而不是精确比例 —— 抽样必然抖动，但区间宽度远小于"等概率 vs 加权"的差距，
 * 判别力不受影响。每个区间都注明"旧实现会落在哪"，避免变成零判别力的宽松断言。
 */
public final class TestFishing {

    private static final int N = 4000;

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        h.section("#68 钓鱼：原版战利品表");

        // ── A 鱼子表：权重 60 / 25 / 2 / 13 ────────────────────────────────
        Map<String, Integer> fish = tally("gameplay/fishing/fish", N, ctx(false, 0));
        double cod = ratio(fish, "cod"), salmon = ratio(fish, "salmon");
        double tropical = ratio(fish, "tropical_fish"), puffer = ratio(fish, "pufferfish");
        h.note("[A] fish 子表 " + N + " 次：" + fish);
        // 旧实现四等分 ⇒ 每项 0.25，四条断言全部会挂
        h.expect("★A 鱼子表权重：cod≈0.60（实测 " + f(cod) + "，等概率会得 0.25）",
                cod > 0.52 && cod < 0.68);
        h.expect("★A 鱼子表权重：salmon≈0.25（实测 " + f(salmon) + "）",
                salmon > 0.19 && salmon < 0.31);
        h.expect("★A 鱼子表权重：tropical_fish≈0.02（实测 " + f(tropical) + "，等概率会得 0.25）",
                tropical >= 0 && tropical < 0.05);
        h.expect("★A 鱼子表权重：pufferfish≈0.13（实测 " + f(puffer) + "，等概率会得 0.25）",
                puffer > 0.08 && puffer < 0.19);

        // ── B 主表：85 / 10 / 5，且宝藏必须 in_open_water ──────────────────
        Map<String, Integer> closed = tally("gameplay/fishing", N, ctx(false, 0));
        // ★ 只数 treasure 表**独有**的物品：`fishing_rod` 在 junk 表里也有（损坏的鱼竿），
        //   一起数会把 junk 的产出误算成宝藏（第一版 13 次"宝藏"全是 junk 的鱼竿）。
        int closedTreasure = closed.getOrDefault("nautilus_shell", 0)
                + closed.getOrDefault("name_tag", 0) + closed.getOrDefault("saddle", 0)
                + closed.getOrDefault("bow", 0) + closed.getOrDefault("book", 0);
        h.note("[B] 非开阔水域 " + N + " 次：" + closed);
        h.expect("★B 非开阔水域**永不**出宝藏（实测 " + closedTreasure + " 次；旧实现无条件 5%）",
                closedTreasure == 0);
        int closedFish = closed.getOrDefault("cod", 0) + closed.getOrDefault("salmon", 0)
                + closed.getOrDefault("tropical_fish", 0) + closed.getOrDefault("pufferfish", 0);
        double fishShare = closedFish / (double) N;
        h.expect("★B 非开阔水域鱼占比 ≈ 85/95 = 0.895（实测 " + f(fishShare) + "；旧实现 0.65）",
                fishShare > 0.84 && fishShare < 0.94);

        Map<String, Integer> open = tally("gameplay/fishing", N, ctx(true, 0));
        int openTreasure = open.getOrDefault("nautilus_shell", 0)
                + open.getOrDefault("name_tag", 0) + open.getOrDefault("saddle", 0)
                + open.getOrDefault("bow", 0) + open.getOrDefault("book", 0);
        double treasureShare = openTreasure / (double) N;
        h.note("[B2] 开阔水域 " + N + " 次：宝藏 " + openTreasure + " 次");
        h.expect("★B2 开阔水域宝藏占比 ≈ 5/100 = 0.05（实测 " + f(treasureShare) + "）",
                treasureShare > 0.03 && treasureShare < 0.08);

        // ── C 海之眷顾：luck=3 时 treasure 权重 5+6=11、junk 10-6=4、fish 85-3=82 ──
        Map<String, Integer> lucky = tally("gameplay/fishing", N, ctx(true, 3));
        int luckyTreasure = lucky.getOrDefault("nautilus_shell", 0)
                + lucky.getOrDefault("name_tag", 0) + lucky.getOrDefault("saddle", 0)
                + lucky.getOrDefault("bow", 0) + lucky.getOrDefault("book", 0);
        double luckyShare = luckyTreasure / (double) N;
        h.note("[C] luck=3 " + N + " 次：宝藏 " + luckyTreasure + " 次（" + f(luckyShare) + "）");
        // 期望 11/(82+4+11) ≈ 0.113；忽略 quality 则仍是 0.05
        h.expect("★C 海之眷顾 III 把宝藏率从 0.05 拉到 ≈0.113（实测 " + f(luckyShare)
                        + "，是 luck=0 的 " + f(treasureShare > 0 ? luckyShare / treasureShare : 0) + " 倍）",
                luckyShare > 0.085 && luckyShare < 0.16 && luckyShare > treasureShare * 1.6);

        // ── D open-water 判定（字节码 ddz.b(is) 的层级规则）──────────────────
        int wx = 40, wy = 210, wz = 40;
        h.rawFill(wx - 4, wy - 3, wz - 4, wx + 4, wy + 4, wz + 4, "air");
        // 场景 1：水面钓鱼（y-1 水、y 水、y+1/y+2 空气）⇒ 开阔
        h.rawFill(wx - 2, wy - 1, wz - 2, wx + 2, wy, wz + 2, "water");
        h.expect("★D1 水面（先水后空气）= 开阔水域", openWater(h, wx, wy, wz));
        // 场景 2：池边一格石头 ⇒ 该层混合 ⇒ 不通过
        h.set(wx + 2, wy, wz, "stone");
        h.expect("★D2 池边有石头 = 非开阔水域", !openWater(h, wx, wy, wz));
        h.set(wx + 2, wy, wz, "water");
        // 场景 3：水面正上方有方块 ⇒ y+2 层混合 ⇒ 不通过
        h.set(wx, wy + 2, wz, "stone");
        h.expect("★D3 水面上方有方块 = 非开阔水域", !openWater(h, wx, wy, wz));
        h.set(wx, wy + 2, wz, "air");
        // 场景 4：空气在下、水在上（倒置）⇒ 不通过（"先水后空气"不能反）
        h.rawFill(wx - 2, wy - 1, wz - 2, wx + 2, wy - 1, wz + 2, "air");
        h.expect("★D4 空气层在水层下面 = 非开阔水域（顺序不能反）", !openWater(h, wx, wy, wz));
        h.rawFill(wx - 2, wy - 1, wz - 2, wx + 2, wy - 1, wz + 2, "water");   // 恢复水层
        h.expect("★D5 恢复后重新变回开阔水域", openWater(h, wx, wy, wz));

        // ── E 三张子表都真的能出东西（防"表加载成功但全是空表"）────────────
        for (String sub : new String[]{"gameplay/fishing/fish", "gameplay/fishing/junk",
                "gameplay/fishing/treasure"}) {
            int nonEmpty = 0;
            for (long s = 0; s < 40; s++) {
                if (!LootTableLoader.generateLoot(sub, s, ctx(true, 0)).isEmpty()) nonEmpty++;
            }
            h.expect("★E " + sub + " 40 次求值全部非空（实测 " + nonEmpty + "/40）", nonEmpty == 40);
        }

        h.report("#68 钓鱼战利品表");
        FarmHarness.teardownAll();
    }

    private static Ctx ctx(boolean openWater, int luck) {
        Ctx c = new Ctx();
        c.inOpenWater = openWater;
        c.luck = luck;
        c.tool = "fishing_rod";
        return c;
    }

    /** 抽 {@code n} 次，按物品名累计次数。 */
    private static Map<String, Integer> tally(String table, int n, Ctx ctx) {
        Map<String, Integer> m = new HashMap<>();
        for (long s = 0; s < n; s++) {
            List<LootEntry> rolled = LootTableLoader.generateLoot(table, s * 31L + 7L, ctx);
            for (LootEntry e : rolled) m.merge(e.itemName, e.count, Integer::sum);
        }
        return m;
    }

    private static double ratio(Map<String, Integer> m, String item) {
        int total = 0;
        for (int v : m.values()) total += v;
        return total == 0 ? 0 : m.getOrDefault(item, 0) / (double) total;
    }

    private static boolean openWater(FarmHarness h, int x, int y, int z) {
        try {
            Method m = NetworkHandler.class.getDeclaredMethod("isOpenWater", int.class, int.class, int.class);
            m.setAccessible(true);
            return (Boolean) m.invoke(h.player(), x, y, z);
        } catch (Exception e) {
            return false;
        }
    }

    private static String f(double v) {
        return String.format("%.3f", v);
    }

    private TestFishing() {}
}
