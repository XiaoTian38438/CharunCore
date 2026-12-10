package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.VanillaCommands;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;

/**
 * #101：补齐两个**完全缺失**的原版命令 —— `/item`（`ItemCommands`）与 `/loot`（`LootCommand`）。
 *
 * <h2>为什么算缺口</h2>
 * `docs/feature_audit_plan.md` 第 12 行记的是"缺 `bossbar`/`attribute`/`execute`/`item`/`loot`/
 * `recipe`/`ride`/`team`/`tick`/`worldborder`"。实测这两条命令在
 * `Permissions.CMD_LEVEL` 里**没有登记**、`handleCommand` 的 switch 里**没有 case**、
 * `VanillaCommands.isHandled` 也返回 false ⇒ 玩家输入直接落 `default` 报"未知命令"。
 *
 * <h2>语义（原版）</h2>
 * <pre>
 *   /item replace &lt;targets&gt; &lt;slot&gt; with &lt;item_stack&gt; [&lt;count&gt;]   ← 整槽**覆盖**
 *   /item replace &lt;targets&gt; &lt;slot&gt; from &lt;source&gt; &lt;source_slot&gt;
 *   /item modify  &lt;targets&gt; &lt;slot&gt; &lt;item_modifier&gt;              ← 需 item_modifier 资源，未实现
 *   /loot give &lt;players&gt; &lt;loot_table&gt;                            ← 掉落直接进背包
 * </pre>
 * 两者原版权限等级都是 **2**。
 *
 * <h2>★★ 槽位参数（原版 `SlotArgument`）与本项目 46 格容器**布局恰好一致**</h2>
 * 0 合成产物 / 1..4 合成格 / 5..8 盔甲 / 9..35 主背包 / 36..44 快捷栏 / 45 副手
 * ⇒ `container.&lt;n&gt;` 直接就是数组下标；`inventory.&lt;n&gt;` = `9+n`、`hotbar.&lt;n&gt;` = `36+n`、
 * `armor.&lt;n&gt;` = `5+n`、`weapon.mainhand` = `36+heldItemSlot`、`weapon.offhand` = 45。
 * `enderchest.*` / `horse.*` / `villager.*` / `player.cursor` 本核心未建模 ⇒ 明确报不支持。
 *
 * <h2>红测</h2>
 * `-Dcharun.legacyItemCmd=true` 让 `isHandled` 对 `item`/`loot` 返回 false（= 命令不存在），
 * 于是所有"背包真的被改了"的断言全部 FAIL。
 */
public final class TestItemCmd {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#101 /item 与 /loot");

        NetworkHandler p = h.player();
        OpList.addOp(p.username, 4);
        p.testRunCommand("clear");

        final int stone = BlockManager.getItemIdByName("stone");
        final int diamond = BlockManager.getItemIdByName("diamond");
        final int helmet = BlockManager.getItemIdByName("iron_helmet");
        final int shield = BlockManager.getItemIdByName("shield");
        final int stick = BlockManager.getItemIdByName("stick");
        final int pearl = BlockManager.getItemIdByName("ender_pearl");
        final int cobble = BlockManager.getItemIdByName("cobblestone");

        // ── A 权限等级 ──
        h.expect("A 权限：/item = Lv" + com.CharunCore.server.command.Permissions.requiredLevel("item")
                + "（原版 2）", com.CharunCore.server.command.Permissions.requiredLevel("item") == 2);
        h.expect("A 权限：/loot = Lv" + com.CharunCore.server.command.Permissions.requiredLevel("loot")
                + "（原版 2）", com.CharunCore.server.command.Permissions.requiredLevel("loot") == 2);

        // ── B /item replace ... with：整槽覆盖 ──
        p.data.inventoryIds[36] = stick;
        p.data.inventoryCounts[36] = 7;
        p.testRunCommand("item replace @s hotbar.0 with minecraft:stone 5");
        h.expect("B hotbar.0（下标 36）被**覆盖**为 5x stone（实测 "
                + p.data.inventoryCounts[36] + "x " + BlockManager.itemIdToName(p.data.inventoryIds[36]) + "）",
            p.data.inventoryIds[36] == stone && p.data.inventoryCounts[36] == 5);

        // ── C 默认数量 = 1；inventory.<n> = 9+n ──
        p.testRunCommand("item replace @s inventory.3 with diamond");
        h.expect("C inventory.3（下标 12）= 1x diamond（实测 "
                + p.data.inventoryCounts[12] + "）", p.data.inventoryIds[12] == diamond
                && p.data.inventoryCounts[12] == 1);

        // ── D armor.head = 下标 5；weapon.offhand = 45 ──
        p.testRunCommand("item replace @s armor.head with iron_helmet");
        p.testRunCommand("item replace @s weapon.offhand with shield");
        h.expect("D armor.head（下标 5）= iron_helmet", p.data.inventoryIds[5] == helmet);
        h.expect("D weapon.offhand（下标 45）= shield", p.data.inventoryIds[45] == shield);

        // ── E weapon.mainhand 必须跟随 heldItemSlot ──
        short oldHeld = p.heldItemSlot;
        p.heldItemSlot = 4;
        p.testRunCommand("item replace @s weapon.mainhand with stick 2");
        boolean mainOk = p.data.inventoryIds[40] == stick && p.data.inventoryCounts[40] == 2;
        p.heldItemSlot = oldHeld;
        h.expect("E heldItemSlot=4 时 weapon.mainhand 落在下标 40（实测 36+" + 4 + "）", mainOk);

        // ── F 数量必须 ≤ 原版堆叠上限（末影珍珠 16）──
        p.data.inventoryIds[37] = 0;
        p.data.inventoryCounts[37] = 0;
        p.testRunCommand("item replace @s hotbar.1 with ender_pearl 20");
        h.expect("F 数量 20 > 堆叠上限 16 ⇒ 拒绝，槽位保持空（实测 id="
                + p.data.inventoryIds[37] + "）", p.data.inventoryIds[37] == 0);
        p.testRunCommand("item replace @s hotbar.1 with ender_pearl 16");
        h.expect("F 数量 16 = 上限 ⇒ 接受（实测 " + p.data.inventoryCounts[37] + "）",
            p.data.inventoryIds[37] == pearl && p.data.inventoryCounts[37] == 16);

        // ── G 未知物品 / 未建模槽位必须被拒绝且不改动 ──
        int before = p.data.inventoryIds[38];
        p.testRunCommand("item replace @s hotbar.2 with definitely_not_an_item");
        h.expect("G 未知物品被拒绝（槽位不变）", p.data.inventoryIds[38] == before);
        p.testRunCommand("item replace @s enderchest.0 with stone");
        h.expect("G enderchest.* 未建模 ⇒ 拒绝（槽位不变）", p.data.inventoryIds[38] == before);
        p.testRunCommand("item replace @s container.46 with stone");
        h.expect("G container.46 越界 ⇒ 拒绝（槽位不变）", p.data.inventoryIds[38] == before);

        // ── H from entity：连数量一起拷 ──
        NetworkHandler p2 = h.addPlayer(p.x + 2.5, p.y, p.z + 0.5);
        p2.data.inventoryIds[39] = diamond;
        p2.data.inventoryCounts[39] = 9;
        p.testRunCommand("item replace @s hotbar.3 from entity " + p2.username + " hotbar.3");
        h.expect("H from entity 拷来 9x diamond（实测 " + p.data.inventoryCounts[39] + "x "
                + BlockManager.itemIdToName(p.data.inventoryIds[39]) + "）",
            p.data.inventoryIds[39] == diamond && p.data.inventoryCounts[39] == 9);

        // ── I /item modify 明确不支持（不得静默成功）──
        int beforeMod = p.data.inventoryCounts[36];
        p.testRunCommand("item modify @s hotbar.0 some_modifier");
        h.expect("I /item modify 报不支持且不改动（实测 " + p.data.inventoryCounts[36] + "）",
            p.data.inventoryCounts[36] == beforeMod);

        // ── J /loot give：blocks/stone 必掉 1 个 cobblestone ──
        p.testRunCommand("clear");
        int cobBefore = countOf(p, cobble);
        p.testRunCommand("loot give @s minecraft:blocks/stone");
        h.expect("J /loot give blocks/stone 产出 cobblestone（前 " + cobBefore + " → 后 "
                + countOf(p, cobble) + "）", countOf(p, cobble) > cobBefore);

        // ── K 未知战利品表被拒绝 ──
        int cobBefore2 = countOf(p, cobble);
        p.testRunCommand("loot give @s minecraft:no_such_loot_table");
        h.expect("K 未知战利品表被拒绝（背包不变）", countOf(p, cobble) == cobBefore2);

        // ── L 槽位解析单测（原版 SlotArgument → 容器下标）──
        Object[][] slots = {
            {"container.0", 0}, {"container.45", 45}, {"container.46", -1},
            {"inventory.0", 9}, {"inventory.26", 35}, {"inventory.27", -1},
            {"hotbar.0", 36}, {"hotbar.8", 44}, {"hotbar.9", -1},
            {"armor.0", 5}, {"armor.3", 8}, {"armor.4", -1},
            {"weapon.offhand", 45}, {"player.cursor", -1},
            {"enderchest.0", -1}, {"nonsense", -1},
        };
        int bad = 0;
        StringBuilder det = new StringBuilder();
        for (Object[] c : slots) {
            int got = VanillaCommands.resolveSlot(p, (String) c[0]);
            int want = (Integer) c[1];
            if (got != want) { bad++; det.append(c[0]).append('=').append(got)
                .append("(应").append(want).append(") "); }
        }
        h.expect("L 槽位解析 " + slots.length + " 条全对" + (bad > 0 ? "：" + det : ""), bad == 0);

        // ── M 红测判别力：默认实现下命令必须真的生效 ──
        h.expect("M ★ 红测锚点：`/item` 已在 isHandled 里（否则落 default 报未知命令）",
            VanillaCommands.isHandled("item"));
        h.expect("M ★ 红测锚点：`/loot` 已在 isHandled 里", VanillaCommands.isHandled("loot"));

        // ── N /banlist：此前**只在 ConsoleCommandHandler 里实现**，玩家侧落 default 报未知命令 ──
        h.expect("N ★ /banlist 在玩家侧也被识别（原版 Lv4 玩家可用；撤掉该分支必红）",
            VanillaCommands.isHandled("banlist"));
        // 三个形态各跑一次：只验证"不抛异常"（无头环境捕获不到回复文本，
        // ★ 不要写 `expect(..., true)` 这种零判别力断言）
        p.testRunCommand("banlist");
        p.testRunCommand("banlist ips");
        p.testRunCommand("banlist players");

        h.report("#101 /item 与 /loot");
    }

    private static int countOf(NetworkHandler p, int itemId) {
        int n = 0;
        for (int i = 0; i < p.data.inventoryIds.length; i++)
            if (p.data.inventoryIds[i] == itemId) n += p.data.inventoryCounts[i];
        return n;
    }

    private TestItemCmd() {}
}
