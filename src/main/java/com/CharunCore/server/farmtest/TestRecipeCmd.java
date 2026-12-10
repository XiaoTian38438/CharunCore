package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.command.VanillaCommands;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

import java.util.List;

/**
 * #107：`/recipe give|take` 完全缺失（`recipe_book_add` 只在登录/渐进解锁时被动发，
 * 没有命令、没有"收回配方"的能力，`recipe_book_remove`(0x49) 一个字节都没发过）。
 *
 * <h2>真值（`aqc` = `RecipeCommand`）</h2>
 * <pre>
 *   /recipe give &lt;targets&gt; &lt;recipe&gt;      /recipe give &lt;targets&gt; *
 *   /recipe take &lt;targets&gt; &lt;recipe&gt;      /recipe take &lt;targets&gt; *
 *   权限等级 2（`ee.d` = LEVEL_GAMEMASTERS）
 *   ★★★ 实际变动条数为 0 时**抛 failed 异常**（`if (n == 0) throw`），不是静默成功
 * </pre>
 *
 * <h2>包</h2>
 * <pre>
 *   recipe_book_add(0x48)    = varint 条数 + 每条 RecipeDisplayEntry + boolean replace
 *   recipe_book_remove(0x49) = varint 条数 + 每条 varint displayId
 * </pre>
 * ★ `aft` 的 codec = `aam.a()`（集合）包 `dsa.a`，`dsa.a` = `aam.h` = **VAR_INT**。
 *
 * <h2>★ 配方 id 的近似</h2>
 * 本项目 `recipes.json` 是整数 key 的紧凑格式，**没有原版那种 ResourceLocation**；
 * 但配方书展示条目已按**产物物品去重** ⇒ 一条展示条目 ↔ 一个产物物品 ⇒ 用
 * `minecraft:&lt;产物名&gt;` 当配方 id（1:1、可读）。`*` = 全部**合成**配方。
 *
 * <h2>红测</h2>
 * `-Dcharun.legacyRecipeCmd=true` ⇒ `/recipe` 不被 `isHandled` 识别（= 命令不存在）。
 */
public final class TestRecipeCmd {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#107 配方解锁（/recipe）");

        NetworkHandler p = h.player();
        OpList.addOp(p.username, 4);

        try {
            // ── A 权限与接线 ──
            h.expect("A ★ /recipe 权限等级 2（实测 " + Permissions.requiredLevel("recipe") + "）",
                Permissions.requiredLevel("recipe") == 2);
            h.expect("A ★ /recipe 已被 isHandled 识别", VanillaCommands.isHandled("recipe"));

            // ── B 配方 id ↔ displayId ──
            int total = NetworkHandler.craftingDisplayCount();
            h.expect("B 合成配方展示条目数 > 0（实测 " + total + "）", total > 0);
            int dPlanks = NetworkHandler.displayIdForRecipeResult("oak_planks");
            h.expect("B ★ oak_planks 能解析出 displayId（实测 " + dPlanks + "）", dPlanks >= 0);
            h.expect("B ★ 带命名空间 `minecraft:oak_planks` 解析结果相同（实测 "
                + NetworkHandler.displayIdForRecipeResult("minecraft:oak_planks") + "）",
                NetworkHandler.displayIdForRecipeResult("minecraft:oak_planks") == dPlanks);
            h.expect("B ★ 未知物品返回 -1（实测 "
                + NetworkHandler.displayIdForRecipeResult("no_such_item_xyz") + "）",
                NetworkHandler.displayIdForRecipeResult("no_such_item_xyz") == -1);
            h.expect("B ★ recipeIdOf 往返一致（实测 "
                + NetworkHandler.recipeIdOf(dPlanks) + "）",
                ("minecraft:oak_planks").equals(NetworkHandler.recipeIdOf(dPlanks)));

            // ── C allCraftingDisplayIds 与上界一致 ──
            List<Integer> all = NetworkHandler.allCraftingDisplayIds();
            h.expect("C ★ 全部合成配方条数 = craftingDisplayCount（实测 " + all.size()
                + " / " + total + "）", all.size() == total);
            h.expect("C displayId 从 0 连续编号", all.get(0) == 0 && all.get(all.size() - 1) == total - 1);

            // ── D give 语义 ──
            h.expect("D 初始未解锁（实测 " + p.unlockedRecipeIds().size() + "）",
                p.unlockedRecipeIds().isEmpty());
            int added = p.giveRecipes(List.of(dPlanks));
            h.expect("D ★ give 1 条返回 1（实测 " + added + "）", added == 1);
            h.expect("D ★ 解锁集合含该 id", p.unlockedRecipeIds().contains(dPlanks));
            int again = p.giveRecipes(List.of(dPlanks));
            h.expect("D ★★ 重复 give 返回 0（= 原版 failed 的判据，实测 " + again + "）", again == 0);
            h.expect("D 重复 give 后集合大小仍为 1（实测 " + p.unlockedRecipeIds().size() + "）",
                p.unlockedRecipeIds().size() == 1);

            // ── E take 语义 ──
            int removed = p.takeRecipes(List.of(dPlanks));
            h.expect("E ★ take 1 条返回 1（实测 " + removed + "）", removed == 1);
            h.expect("E ★ 解锁集合已空（实测 " + p.unlockedRecipeIds().size() + "）",
                p.unlockedRecipeIds().isEmpty());
            int takeAgain = p.takeRecipes(List.of(dPlanks));
            h.expect("E ★★ 重复 take 返回 0（= 原版 failed 的判据，实测 " + takeAgain + "）",
                takeAgain == 0);

            // ── F 包体：recipe_book_remove ──
            PacketBuffer pb = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeRecipeBookRemove(pb, List.of(0, 7, 42));
            int cnt = pb.readVarInt();
            int a0 = pb.readVarInt();
            int a1 = pb.readVarInt();
            int a2 = pb.readVarInt();
            h.expect("F ★ 条数 = 3（实测 " + cnt + "）", cnt == 3);
            h.expect("F ★ 三个 displayId = 0/7/42（实测 " + a0 + "/" + a1 + "/" + a2 + "）",
                a0 == 0 && a1 == 7 && a2 == 42);
            h.expect("F ★ 解完正好无剩余字节（实测剩 " + pb.readableBytes() + "）",
                pb.readableBytes() == 0);

            PacketBuffer pb0 = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeRecipeBookRemove(pb0, List.of());
            h.expect("F 空列表 = 单个 0 字节（实测长 " + pb0.readableBytes() + "）",
                pb0.readableBytes() == 1 && pb0.readVarInt() == 0);

            // ── G 命令：give / take 单条 ──
            p.testRunCommand("recipe give " + p.username + " oak_planks");
            h.expect("G ★ /recipe give oak_planks 解锁（实测 " + p.unlockedRecipeIds().size() + "）",
                p.unlockedRecipeIds().contains(dPlanks));
            p.testRunCommand("recipe take " + p.username + " oak_planks");
            h.expect("G ★ /recipe take oak_planks 收回（实测 " + p.unlockedRecipeIds().size() + "）",
                p.unlockedRecipeIds().isEmpty());

            // ── H 命令：未知配方 / 非法子命令 不改变状态 ──
            p.testRunCommand("recipe give " + p.username + " no_such_item_xyz");
            h.expect("H ★ 未知配方不改变状态（实测 " + p.unlockedRecipeIds().size() + "）",
                p.unlockedRecipeIds().isEmpty());
            p.testRunCommand("recipe grant " + p.username + " oak_planks");
            h.expect("H ★ 非法子命令不改变状态（实测 " + p.unlockedRecipeIds().size() + "）",
                p.unlockedRecipeIds().isEmpty());

            // ── I 命令：* 全量 ──
            p.testRunCommand("recipe give " + p.username + " *");
            h.expect("I ★ /recipe give * 解锁全部 " + total + " 条（实测 "
                + p.unlockedRecipeIds().size() + "）", p.unlockedRecipeIds().size() == total);
            p.testRunCommand("recipe take " + p.username + " *");
            h.expect("I ★ /recipe take * 全部收回（实测 " + p.unlockedRecipeIds().size() + "）",
                p.unlockedRecipeIds().isEmpty());

            // ── J 命令：0 变动分支不崩（原版这里是 failed） ──
            p.testRunCommand("recipe take " + p.username + " *");
            p.testRunCommand("recipe give " + p.username + " *");
            p.testRunCommand("recipe give " + p.username + " *");   // 第二次必然 0 变动
            h.expect("J ★ 重复 give * 后仍是全量（实测 " + p.unlockedRecipeIds().size() + "）",
                p.unlockedRecipeIds().size() == total);

            // ── K 缺参数不崩 ──
            p.testRunCommand("recipe");
            p.testRunCommand("recipe give");
            p.testRunCommand("recipe give " + p.username);
            h.expect("K 缺参数路径不改变状态（实测 " + p.unlockedRecipeIds().size() + "）",
                p.unlockedRecipeIds().size() == total);

            // ── L 无匹配目标 ──
            p.testRunCommand("recipe give @e[type=no_such] *");
            h.expect("L 无匹配目标不崩且状态不变", p.unlockedRecipeIds().size() == total);

            p.takeRecipes(NetworkHandler.allCraftingDisplayIds());
        } finally {
            p.takeRecipes(NetworkHandler.allCraftingDisplayIds());
        }
        h.report("#107 配方解锁（/recipe）");
    }

    private TestRecipeCmd() {}
}
