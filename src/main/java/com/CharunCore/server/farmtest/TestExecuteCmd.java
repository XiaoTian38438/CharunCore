package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.ExecuteCommand;
import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.command.VanillaCommands;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.ScoreBoard;
import com.CharunCore.server.world.WorldManager;

/**
 * #109：`/execute` 完全缺失（原版最后一个没做的命令）。
 *
 * <h2>真值</h2>
 * <pre>
 *   /execute &lt;子命令&gt; [&lt;子命令&gt; ...] run &lt;命令&gt;
 *   ★★★ 权限 **Lv0**（`aox` 用 `ee.b` = LEVEL_ALL）—— 权限校验发生在 `run` 重分发内层命令时
 *   （本项目 `handleCommand` 里 `Permissions.requiredLevel(cmd0)` 那道检查），
 *   所以低权限玩家不能借 /execute 越权。
 * </pre>
 *
 * <h2>上下文模型（= 原版 `CommandSourceStack` 的可变部分）</h2>
 * <pre>
 *   executor（as） / x,y,z（positioned,at,align） / yaw,pitch（rotated,at,facing）
 *   / dim（in,at） / eyes（anchored）
 * </pre>
 * ★★ 项目的命令体直接读 `player.x/y/z/yaw/pitch/currentDim` ⇒ `run` 里**临时改写 + finally 还原**。
 *
 * <h2>★ 可观测出口</h2>
 * `positioned` / `align` / `at` 的效果用 `/setworldspawn ~ ~ ~` 落地到
 * `WorldManager.getSpawnPoint()`；`facing` 的角度没有命令出口，改用纯函数
 * {@link ExecuteCommand#lookAngles} 直接断言数值。
 *
 * <h2>红测</h2>
 * `-Dcharun.legacyExecuteCmd=true` ⇒ `/execute` 不被 `isHandled` 识别。
 */
public final class TestExecuteCmd {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#109 链式执行（/execute）");

        NetworkHandler p = h.player();
        OpList.addOp(p.username, 4);
        h.clearEntities();

        double[] origSpawn = WorldManager.getSpawnPoint().clone();

        try {
            // ── A 权限与接线 ──
            h.expect("A ★ /execute 权限 Lv0（原版 `ee.b` = LEVEL_ALL，实测 "
                + Permissions.requiredLevel("execute") + "）",
                Permissions.requiredLevel("execute") == 0);
            h.expect("A ★ /execute 已被 isHandled 识别", VanillaCommands.isHandled("execute"));

            // ── B run 直通：内层命令真的执行了 ──
            p.data.attributes.clear();
            p.testRunCommand("execute run attribute " + p.username + " max_health base set 33");
            h.expect("B ★★ `execute run` 直通：内层 /attribute 生效（实测 "
                + p.data.attributes.base("max_health", Double.NaN) + "）",
                p.data.attributes.base("max_health", Double.NaN) == 33.0);
            p.data.attributes.clear();

            // ── C positioned：内层命令看到新坐标，且事后坐标被还原 ──
            // ★★ `setworldspawn` 收的是 **int**（`WorldManager.setSpawnPoint(int,int,int)`，
            //   而且内部还会 +0.5 做方块中心）⇒ 精度不够，不能用来验证 `align xz` 这种
            //   "只取整部分轴"的行为。改用 `ExecuteCommand.LAST_CTX` 探针拿精确值。
            double ox = p.x, oy = p.y, oz = p.z;
            p.testRunCommand("execute positioned 10 200 20 run time query daytime");
            double[] c = ctx();
            h.expect("C ★★ positioned 生效：上下文 = 10 200 20（实测 "
                + c[0] + " " + c[1] + " " + c[2] + "）",
                c[0] == 10.0 && c[1] == 200.0 && c[2] == 20.0);
            h.expect("C ★★ run 结束后玩家坐标被**还原**（实测 " + p.x + " " + p.y + " " + p.z + "）",
                p.x == ox && p.y == oy && p.z == oz);
            h.expect("C ★ 内层命令文本被完整拼回（实测 " + ExecuteCommand.LAST_INNER + "）",
                "time query daytime".equals(ExecuteCommand.LAST_INNER));

            // ── D 相对坐标 ~ 相对上下文 ──
            p.testRunCommand("execute positioned 100 200 200 run time query daytime");
            c = ctx();
            p.testRunCommand("execute positioned 100 200 200 run time query daytime");
            p.testRunCommand("execute positioned 100 200 200 positioned ~5 ~-1 ~3 run time query daytime");
            c = ctx();
            h.expect("D ★★ ~ 相对上下文：105 199 203（实测 " + c[0] + " " + c[1] + " " + c[2] + "）",
                c[0] == 105.0 && c[1] == 199.0 && c[2] == 203.0);

            // ── E align：逐轴取整 ──
            p.testRunCommand("execute positioned 10.7 200.2 20.9 align xyz run time query daytime");
            c = ctx();
            h.expect("E ★★ align xyz 向下取整：10 200 20（实测 " + c[0] + " " + c[1] + " " + c[2] + "）",
                c[0] == 10.0 && c[1] == 200.0 && c[2] == 20.0);
            p.testRunCommand("execute positioned 10.7 200.2 20.9 align xz run time query daytime");
            c = ctx();
            h.expect("E ★★ align xz 只取整 x/z，y 保持 200.2（实测 "
                + c[0] + " " + c[1] + " " + c[2] + "）",
                c[0] == 10.0 && Math.abs(c[1] - 200.2) < 1e-9 && c[2] == 20.0);

            // ── F at：取实体的坐标与朝向 ──
            com.CharunCore.server.world.entity.MobEntity pig =
                h.spawnMob("pig", 30, 200, 40);
            pig.yaw = 45.0f;
            pig.pitch = -12.0f;
            p.testRunCommand("execute at @e[type=pig,limit=1] run time query daytime");
            c = ctx();
            h.expect("F ★★ at @e 取实体坐标：30.5 200 40.5（实测 " + c[0] + " " + c[1] + " " + c[2] + "）",
                c[0] == 30.5 && c[1] == 200.0 && c[2] == 40.5);
            h.expect("F ★★ at @e 同时取朝向：yaw 45 / pitch -12（实测 " + c[3] + " / " + c[4] + "）",
                c[3] == 45.0f && c[4] == -12.0f);

            // ── G as：执行者换成另一个玩家，且权限跟着**原始来源** ──
            NetworkHandler q = h.addPlayer(0, 200, 0);
            q.data.attributes.clear();
            h.expect("G 前置：q 不是 OP（实测 Lv" + q.opLevel() + "）", q.opLevel() == 0);
            p.testRunCommand("execute as " + q.username + " run attribute @s max_health base set 44");
            h.expect("G ★★ as 换执行者：`@s` 解析到 " + q.username + "（实测 "
                + q.data.attributes.base("max_health", Double.NaN) + "）",
                q.data.attributes.base("max_health", Double.NaN) == 44.0);
            h.expect("G ★ 发起者自己的属性没被改（实测 "
                + p.data.attributes.base("max_health", Double.NaN) + "）",
                p.data.attributes.base("max_health", Double.NaN) == 20.0);
            h.expect("G ★★ 权限跟着原始来源：OP 代非 OP 执行 Lv2 命令成功",
                q.data.attributes.base("max_health", Double.NaN) == 44.0);
            q.data.attributes.clear();

            // ── H if entity / unless entity ──
            p.testRunCommand("execute if entity @e[type=pig,limit=1] run setworldspawn 1 2 3");
            double[] sp = WorldManager.getSpawnPoint();
            h.expect("H ★★ if entity 为真 ⇒ 内层执行（实测 " + sp[0] + " " + sp[1] + " " + sp[2] + "）",
                (int) sp[0] == 1 && (int) sp[1] == 2 && (int) sp[2] == 3);
            p.testRunCommand("execute if entity @e[type=no_such_type] run setworldspawn 9 9 9");
            sp = WorldManager.getSpawnPoint();
            h.expect("H ★★ if entity 为假 ⇒ 内层**不**执行（实测 " + sp[0] + " " + sp[1] + " " + sp[2] + "）",
                (int) sp[0] == 1 && (int) sp[1] == 2 && (int) sp[2] == 3);
            p.testRunCommand("execute unless entity @e[type=no_such_type] run setworldspawn 4 5 6");
            sp = WorldManager.getSpawnPoint();
            h.expect("H ★ unless entity 为假条件 ⇒ 内层执行（实测 " + sp[0] + " " + sp[1] + " " + sp[2] + "）",
                (int) sp[0] == 4 && (int) sp[1] == 5 && (int) sp[2] == 6);

            // ── I in + if dimension ──
            p.testRunCommand("execute in the_nether run time query daytime");
            h.expect("I ★★ in 改维度（实测 " + ExecuteCommand.LAST_CTX_DIM + "）",
                ExecuteCommand.LAST_CTX_DIM == DimensionType.THE_NETHER);
            p.testRunCommand("execute in the_nether if dimension the_nether run setworldspawn 7 8 9");
            sp = WorldManager.getSpawnPoint();
            h.expect("I ★★ in + if dimension 联动（实测 " + sp[0] + " " + sp[1] + " " + sp[2] + "）",
                (int) sp[0] == 7 && (int) sp[1] == 8 && (int) sp[2] == 9);
            p.testRunCommand("execute if dimension the_end run setworldspawn 0 0 0");
            sp = WorldManager.getSpawnPoint();
            h.expect("I ★ if dimension 不匹配 ⇒ 不执行（实测 " + sp[0] + "）", (int) sp[0] == 7);

            // ── J if block ──
            h.rawFill(50, 200, 50, 50, 200, 50, "stone");
            p.testRunCommand("execute if block 50 200 50 stone run setworldspawn 11 12 13");
            sp = WorldManager.getSpawnPoint();
            h.expect("J ★★ if block stone 命中（实测 " + sp[0] + " " + sp[1] + " " + sp[2] + "）",
                (int) sp[0] == 11 && (int) sp[1] == 12 && (int) sp[2] == 13);
            p.testRunCommand("execute if block 50 200 50 dirt run setworldspawn 21 22 23");
            sp = WorldManager.getSpawnPoint();
            h.expect("J ★★ if block 不匹配 ⇒ 不执行（实测 " + sp[0] + "）", (int) sp[0] == 11);

            // ── K if score ──
            // ★ `ScoreBoard.setScore` 对**不存在的 objective** 是静默 no-op（返回传入值但不写），
            //   必须先建 objective，否则 getScore 永远返回 MIN_VALUE 哨兵、条件恒假。
            p.testRunCommand("scoreboard objectives add exec_test dummy");
            ScoreBoard.setScore("exec_test", p.username, 10);
            ScoreBoard.setScore("exec_test", "other", 5);
            p.testRunCommand("execute if score " + p.username + " exec_test > other exec_test"
                + " run setworldspawn 31 32 33");
            sp = WorldManager.getSpawnPoint();
            h.expect("K ★★ if score 10 > 5 命中（实测 " + sp[0] + "）", (int) sp[0] == 31);
            p.testRunCommand("execute if score " + p.username + " exec_test < other exec_test"
                + " run setworldspawn 41 42 43");
            sp = WorldManager.getSpawnPoint();
            h.expect("K ★★ if score 10 < 5 不命中 ⇒ 不执行（实测 " + sp[0] + "）", (int) sp[0] == 31);
            p.testRunCommand("execute if score " + p.username + " exec_test = " + p.username
                + " exec_test run setworldspawn 51 52 53");
            sp = WorldManager.getSpawnPoint();
            h.expect("K ★ if score 10 = 10 命中（实测 " + sp[0] + "）", (int) sp[0] == 51);
            // 没有分数的条目 ⇒ 条件失败（不是当 0 比较）
            p.testRunCommand("execute if score no_such_holder no_such_obj = no_such_holder no_such_obj"
                + " run setworldspawn 61 62 63");
            sp = WorldManager.getSpawnPoint();
            h.expect("K ★★ 记分板条目不存在 ⇒ 条件失败（实测 " + sp[0] + "）", (int) sp[0] == 51);
            ScoreBoard.removeScore("exec_test", p.username);
            ScoreBoard.removeScore("exec_test", "other");

            // ── L facing：纯函数角度 ──
            float[] a = ExecuteCommand.lookAngles(0, 0, 0, 10, 0, 0);   // 朝 +X
            h.expect("L ★★ facing +X ⇒ yaw = -90（实测 " + a[0] + "）", Math.abs(a[0] + 90f) < 1e-4);
            a = ExecuteCommand.lookAngles(0, 0, 0, 0, 0, 10);           // 朝 +Z
            h.expect("L ★★ facing +Z ⇒ yaw = 0（实测 " + a[0] + "）", Math.abs(a[0]) < 1e-4);
            a = ExecuteCommand.lookAngles(0, 0, 0, -10, 0, 0);          // 朝 -X
            h.expect("L ★ facing -X ⇒ yaw = 90（实测 " + a[0] + "）", Math.abs(a[0] - 90f) < 1e-4);
            a = ExecuteCommand.lookAngles(0, 0, 0, 10, 10, 0);          // 朝 +X 上方 45°
            h.expect("L ★★ 向上 45° ⇒ pitch = -45（实测 " + a[1] + "）", Math.abs(a[1] + 45f) < 1e-3);
            a = ExecuteCommand.lookAngles(0, 0, 0, 10, -10, 0);         // 朝 +X 下方 45°
            h.expect("L ★ 向下 45° ⇒ pitch = +45（实测 " + a[1] + "）", Math.abs(a[1] - 45f) < 1e-3);

            // ── M 链式 + -> 分隔符 ──
            p.testRunCommand("execute positioned 70 200 70 -> align xyz -> run setworldspawn ~ ~ ~");
            sp = WorldManager.getSpawnPoint();
            h.expect("M ★★ 链式 + `->` 分隔符（实测 " + sp[0] + " " + sp[1] + " " + sp[2] + "）",
                (int) sp[0] == 70 && (int) sp[1] == 200 && (int) sp[2] == 70);

            // ── N 明确未支持的子命令要报错（不静默忽略）──
            p.testRunCommand("execute store result score x y run setworldspawn 1 1 1");
            h.expect("N ★ store 未实现且不执行内层（实测 " + WorldManager.getSpawnPoint()[0] + "）",
                (int) WorldManager.getSpawnPoint()[0] == 70);
            p.testRunCommand("execute on passenger run setworldspawn 1 1 1");
            h.expect("N ★ on 未实现且不执行内层", (int) WorldManager.getSpawnPoint()[0] == 70);
            p.testRunCommand("execute positioned over world_surface run setworldspawn 1 1 1");
            h.expect("N ★ positioned over 未实现且不执行内层", (int) WorldManager.getSpawnPoint()[0] == 70);
            p.testRunCommand("execute positioned ^ ^ ^ run setworldspawn 1 1 1");
            h.expect("N ★ 局部坐标 `^` 未实现且不执行内层", (int) WorldManager.getSpawnPoint()[0] == 70);

            // ── O 非法输入不崩 ──
            p.testRunCommand("execute");
            p.testRunCommand("execute run");
            p.testRunCommand("execute as");
            p.testRunCommand("execute positioned 1 2 run setworldspawn 1 1 1");
            p.testRunCommand("execute align q run setworldspawn 1 1 1");
            p.testRunCommand("execute anchored head run setworldspawn 1 1 1");
            p.testRunCommand("execute in no_such_dim run setworldspawn 1 1 1");
            p.testRunCommand("execute if no_such_cond run setworldspawn 1 1 1");
            p.testRunCommand("execute as no_such_player run setworldspawn 1 1 1");
            h.expect("O ★ 非法输入都不改变出生点（实测 " + WorldManager.getSpawnPoint()[0] + "）",
                (int) WorldManager.getSpawnPoint()[0] == 70);

            // ── P 深度上限 ──
            StringBuilder deep = new StringBuilder();
            for (int i = 0; i < 12; i++) deep.append("execute run ");
            deep.append("setworldspawn 99 99 99");
            p.testRunCommand(deep.toString());
            h.expect("P ★★ 嵌套 12 层被上限拦住（出生点未被改，实测 "
                + WorldManager.getSpawnPoint()[0] + "）", (int) WorldManager.getSpawnPoint()[0] == 70);
        } finally {
            WorldManager.setSpawnPoint((int) origSpawn[0], (int) origSpawn[1], (int) origSpawn[2]);
            h.clearEntities();
        }
        h.report("#109 链式执行（/execute）");
    }

    /**
     * ★★ 红测（`-Dcharun.legacyExecuteCmd=true`）下 `run` 从没执行过 ⇒ `LAST_CTX` 是 null，
     * 直接 `c[0]` 会 NPE 把整轮打断（只报 2 条 FAIL，后面 30 多条一条都跑不到）。
     * 用 NaN 哨兵兜住，断言照常 FAIL。
     */
    private static double[] ctx() {
        double[] c = ExecuteCommand.LAST_CTX;
        return c == null
            ? new double[]{Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0}
            : c;
    }

    private TestExecuteCmd() {}
}
