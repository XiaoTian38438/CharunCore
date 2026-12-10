package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.RedstoneEngine;
import com.CharunCore.server.world.entity.ItemEntity;

/**
 * #79 回归：**活塞破坏方块时必须掉落物品**。
 *
 * <p>★★★ 原版 `PistonBaseBlock.moveBlocks` 对 `PushReaction.DESTROY` 的方块走
 * `level.destroyBlock(pos, true)` —— 第二个参数 **true 就是"掉落物品"**。
 * 项目此前只 `setBlock(air)` ⇒ 活塞推掉火把/铁轨/花/雪/拉杆时物品**凭空消失**，
 * 而"推掉再捡"恰恰是很多红石机器的原料来源（刷地毯机、刷铁轨机都要靠掉落）。
 */
public final class TestPistonDestroy {

    /** 统计当前世界里某物品的 ItemEntity 数量。 */
    private static int countItems(FarmHarness h, String item) {
        int id = BlockManager.getItemIdByName(item);
        int n = 0;
        for (ItemEntity ie : h.items()) {
            if (ie.itemId == id) n += ie.count;
        }
        return n;
    }

    /** 建一条水平地面 + 活塞（朝东）+ 前方一格放 {@code front}，通电后返回掉落的物品数。 */
    private static int pushAndCount(FarmHarness h, int z, String front, String wantItem) {
        int x = 2, y = 1;
        h.rawFill(x - 3, y - 1, z - 1, x + 5, y + 2, z + 1, "air");
        h.rawFill(x - 3, y - 1, z - 1, x + 5, y - 1, z + 1, "stone");
        h.clearEntities();
        h.set(x, y, z, "piston", FarmHarness.props("facing", "east", "extended", "false"));
        h.set(x + 1, y, z, front);
        h.tick(2);
        h.set(x - 1, y, z, "redstone_block");   // 通电
        h.tick(6);
        return countItems(h, wantItem);
    }

    public static void run() {
        BlockStateHelper.init();
        FarmHarness.section("#79 活塞破坏方块掉落");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 火把（最典型：刷火把机/推掉再捡）──
        int torch = pushAndCount(h, 70, "torch", "torch");
        h.expect("★A 活塞推掉火把 ⇒ 掉落 1 个 torch（实测 " + torch + "）", torch == 1);

        // ── B 红石粉（DESTROY 类，掉落 redstone）──
        // ★ 曾经写的是铁轨，被真值表当场否掉：**原版 `rail` 是 NORMAL（可被推）**，
        //   不是 DESTROY。这正是"手写后缀 `_rail` 猜"和"逐 state 表"的差别。
        int wire = pushAndCount(h, 74, "redstone_wire", "redstone");
        h.expect("★B 活塞推掉红石粉 ⇒ 掉落 1 个 redstone（实测 " + wire + "）", wire == 1);

        // ── C 蒲公英（花类也是 DESTROY）──
        int flower = pushAndCount(h, 78, "dandelion", "dandelion");
        h.expect("★C 活塞推掉蒲公英 ⇒ 掉落 1 个 dandelion（实测 " + flower + "）", flower == 1);

        // ── D 拉杆（DESTROY 类，且会改变红石状态）──
        int lever = pushAndCount(h, 82, "lever",
                "lever");
        h.expect("★D 活塞推掉拉杆 ⇒ 掉落 1 个 lever（实测 " + lever + "）", lever == 1);

        // ── E 普通方块被**推走**而不是破坏 ⇒ 不能掉落 ──
        int x = 2, y = 1, z = 86;
        h.rawFill(x - 3, y - 1, z - 1, x + 5, y + 2, z + 1, "air");
        h.rawFill(x - 3, y - 1, z - 1, x + 5, y - 1, z + 1, "stone");
        h.clearEntities();
        h.set(x, y, z, "piston", FarmHarness.props("facing", "east", "extended", "false"));
        h.set(x + 1, y, z, "stone");
        h.tick(2);
        h.set(x - 1, y, z, "redstone_block");
        h.tick(6);
        String moved = BlockStateHelper.getName(h.state(x + 2, y, z));
        int stoneDrops = countItems(h, "stone");
        h.expect("★E 石头被推到 x+2（实测 " + moved + "）且**不掉落**（实测 " + stoneDrops + " 个）",
                "stone".equals(moved) && stoneDrops == 0);

        // ── F 推动反应逐 state 定点（★ 直接对拍原版 `PushReaction`）──
        // MARK_RX_TEST
        int fBad = 0;
        StringBuilder fDet = new StringBuilder();
        String[][] rxCcases = {
                {"honey_block", "0"},          // ★ 原版 NORMAL（可被粘性活塞拉回），项目曾硬编码 PUSH_ONLY
                {"white_glazed_terracotta", "3"},   // PUSH_ONLY（带釉陶瓦不可拉回）
                {"rail", "0"},                 // ★ NORMAL（可推），不是 DESTROY
                {"torch", "2"},                // DESTROY
                {"piston", "1"},               // BLOCK
                {"obsidian", "0"},             // 原版 NORMAL（不可推是靠 PISTON_IMMOVABLE 集合）
                {"barrier", "1"},              // BLOCK
                {"water", "2"},                // DESTROY
        };
        for (String[] c : rxCcases) {
            int st = h.stateOf(c[0]);
            int got = RedstoneEngine.pistonPushReaction(st);
            int want = Integer.parseInt(c[1]);
            if (got != want) {
                fBad++;
                fDet.append(c[0]).append("=").append(got).append("(应").append(want).append(") ");
            }
        }
        h.expect("★F 推动反应 8 条定点（蜂蜜块 NORMAL / 带釉陶瓦 PUSH_ONLY / 铁轨 NORMAL）不符 "
                + fBad + (fBad > 0 ? "：" + fDet : ""), fBad == 0);

        // ── G 全表对拍：29671 个 state 逐一比对 `block/vanilla_piston_reaction.txt` ──
        int gChecked = 0, gDiff = 0;
        StringBuilder gDet = new StringBuilder();
        java.io.File tf = new java.io.File("block/vanilla_piston_reaction.txt");
        if (!tf.isFile()) tf = new java.io.File("../block/vanilla_piston_reaction.txt");
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                java.nio.file.Files.newInputStream(tf.toPath()),
                java.nio.charset.StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length != 3 || !"P".equals(q[0])) continue;
                int id = Integer.parseInt(q[1]);
                int want = switch (Integer.parseInt(q[2])) {
                    case 1 -> RedstoneEngine.RXN_DESTROY;
                    case 2, 3 -> RedstoneEngine.RXN_BLOCK;
                    case 4 -> RedstoneEngine.RXN_PUSH_ONLY;
                    default -> RedstoneEngine.RXN_NORMAL;
                };
                gChecked++;
                if (RedstoneEngine.pistonPushReaction(id) != want) {
                    gDiff++;
                    if (gDet.length() < 200) {
                        gDet.append(BlockStateHelper.getName(id)).append("=")
                                .append(RedstoneEngine.pistonPushReaction(id))
                                .append("(应").append(want).append(") ");
                    }
                }
            }
        } catch (Exception e) {
            h.expect("★G 读取真值表失败：" + e, false);
            h.report("#79 活塞破坏掉落");
            return;
        }
        h.expect("★G 全表推动反应对拍（" + gChecked + " 个 state）不一致 " + gDiff
                + (gDiff > 0 ? "：" + gDet : ""), gChecked >= 29000 && gDiff == 0);

        h.report("#79 活塞破坏掉落");
    }

    private TestPistonDestroy() { }
}
