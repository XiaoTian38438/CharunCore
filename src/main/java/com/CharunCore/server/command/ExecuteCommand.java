package com.CharunCore.server.command;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.ScoreBoard;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;

import java.util.List;
import java.util.function.Consumer;

/**
 * `/execute`（= 原版 `ExecuteCommand`(`aoh`) 的子集）。
 *
 * <h2>为什么单独一个类</h2>
 * `/execute` 是**链式**语法：`/execute &lt;子命令&gt; [&lt;子命令&gt; ...] run &lt;命令&gt;`，
 * 每个子命令修改一个「执行上下文」（执行者 / 坐标 / 朝向 / 维度 / 锚点），
 * 最后 `run` 用改过的上下文重新分发内层命令。把它塞进 `VanillaCommands` 的扁平 switch 里
 * 会立刻失控，所以独立成类。
 *
 * <h2>上下文（= 原版 `CommandSourceStack` 的可变部分）</h2>
 * <pre>
 *   executor  执行者（`as` 改）
 *   x,y,z     位置（`positioned` / `at` / `align` 改）
 *   yaw,pitch 朝向（`rotated` / `at` / `facing` 改）
 *   dim       维度（`in` / `at` 改）
 *   eyes      锚点（`anchored` 改；`at`/`facing` 取"眼睛位置"时用）
 * </pre>
 *
 * <h2>★ 内层命令怎么"看到"新坐标</h2>
 * 项目的命令体全部直接读 `player.x/y/z/yaw/pitch/currentDim`，没有可注入的 source 对象 ⇒
 * `run` 里**临时改写并 finally 还原**。语义与原版一致（原版也是同一实体 + 改过的坐标）。
 *
 * <h2>已支持</h2>
 * `run` / `as` / `at` / `positioned &lt;x y z&gt;` / `positioned as` / `rotated &lt;yaw pitch&gt;` /
 * `rotated as` / `align &lt;axes&gt;` / `anchored &lt;feet|eyes&gt;` / `facing &lt;x y z&gt;` /
 * `facing entity &lt;targets&gt; &lt;feet|eyes&gt;` / `in &lt;dimension&gt;` /
 * `if|unless entity|block|dimension|score`。
 *
 * <h2>❌ 明确未支持（会报错，不静默忽略）</h2>
 * `store ...`（result/success 写回 block/bossbar/entity/score/storage）、`on &lt;relation&gt;`、
 * `positioned over &lt;heightmap&gt;`、`summon`/`data`/`items`/`predicate`/`function` 条件、
 * 局部坐标 `^ ^ ^`（需要完整的朝向基向量，且项目实体朝向模型不完整）。
 */
public final class ExecuteCommand {

    private ExecuteCommand() {}

    /** 原版玩家眼高（`EntityDimensions` 的 `eyeHeight`）。 */
    private static final double EYE_HEIGHT = 1.62;

    /** 嵌套深度上限（原版 `MAX_COMMAND_DEPTH` 同量级）。 */
    private static final int MAX_DEPTH = 8;

    /** `run` 会重入 `handleCommand` ⇒ 深度只能走线程级计数（参数传不过去）。 */
    private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);

    /** 【测试探针】最近一次 `run` 的上下文 `{x,y,z,yaw,pitch,eyes}`（用例断言用）。 */
    public static volatile double[] LAST_CTX = null;
    /** 【测试探针】最近一次 `run` 的维度。 */
    public static volatile DimensionType LAST_CTX_DIM = null;
    /** 【测试探针】最近一次 `run` 的内层命令文本。 */
    public static volatile String LAST_INNER = null;

    /** 执行上下文。 */
    private static final class Ctx {
        NetworkHandler executor;
        double x, y, z;
        float yaw, pitch;
        DimensionType dim;
        boolean eyes;
        /** 权限等级：跟着**原始来源**走（`as` 不改变它）。 */
        int level;

        Ctx(NetworkHandler p) {
            this.executor = p;
            this.level = p.opLevel();
            this.x = p.x;
            this.y = p.y;
            this.z = p.z;
            this.yaw = p.yaw;
            this.pitch = p.pitch;
            this.dim = p.currentDim;
        }

        Ctx copy() {
            Ctx c = new Ctx(executor);
            c.x = x; c.y = y; c.z = z;
            c.yaw = yaw; c.pitch = pitch;
            c.dim = dim;
            c.eyes = eyes;
            c.level = level;
            return c;
        }

        /** 锚点生效后的 Y（`anchored eyes` 时抬高一个眼高）。 */
        double anchorY() { return eyes ? y + EYE_HEIGHT : y; }
    }

    public static void run(NetworkHandler player, String[] parts, Consumer<String> reply) {
        chain(parts, 1, new Ctx(player), reply);
    }

    // ────────────────────────────────────────────────────────────────────
    // 链式解析
    // ────────────────────────────────────────────────────────────────────

    private static void chain(String[] p, int i, Ctx c, Consumer<String> reply) {
        while (i < p.length) {
            String t = p[i].toLowerCase();
            if (t.equals("->")) { i++; continue; }          // 原版链分隔符，功能上只是分隔

            if (t.equals("run")) { runInner(p, i + 1, c, reply); return; }

            switch (t) {
                case "as" -> {
                    if (i + 1 >= p.length) { usage(reply); return; }
                    List<NetworkHandler> ts = EntitySelector.resolvePlayers(p[i + 1], c.executor);
                    if (ts.isEmpty()) { reply.accept("execute as: 无匹配实体: " + p[i + 1]); return; }
                    for (NetworkHandler one : ts) {
                        Ctx child = c.copy();
                        child.executor = one;
                        chain(p, i + 2, child, reply);
                    }
                    return;                                  // 每个目标各跑一遍剩余链
                }
                case "at" -> {
                    if (i + 1 >= p.length) { usage(reply); return; }
                    if (!applyAt(p[i + 1], c, reply)) return;
                    i += 2;
                }
                case "positioned" -> {
                    if (i + 1 >= p.length) { usage(reply); return; }
                    if (p[i + 1].equalsIgnoreCase("as")) {
                        if (i + 2 >= p.length) { usage(reply); return; }
                        if (!applyAt(p[i + 2], c, reply)) return;
                        i += 3;
                    } else if (p[i + 1].equalsIgnoreCase("over")) {
                        reply.accept("execute positioned over 未实现（需要 heightmap）");
                        return;
                    } else {
                        if (i + 3 >= p.length) { usage(reply); return; }
                        double[] q = parsePos(p[i + 1], p[i + 2], p[i + 3], c, reply);
                        if (q == null) return;
                        c.x = q[0]; c.y = q[1]; c.z = q[2];
                        i += 4;
                    }
                }
                case "rotated" -> {
                    if (i + 1 >= p.length) { usage(reply); return; }
                    if (p[i + 1].equalsIgnoreCase("as")) {
                        if (i + 2 >= p.length) { usage(reply); return; }
                        if (!applyAt(p[i + 2], c, reply)) return;
                        i += 3;
                    } else {
                        if (i + 2 >= p.length) { usage(reply); return; }
                        Float y = parseFloat(p[i + 1], reply), pi = parseFloat(p[i + 2], reply);
                        if (y == null || pi == null) return;
                        c.yaw = y; c.pitch = pi;
                        i += 3;
                    }
                }
                case "align" -> {
                    if (i + 1 >= p.length) { usage(reply); return; }
                    String axes = p[i + 1].toLowerCase();
                    if (!axes.matches("[xyz]{1,3}")) {
                        reply.accept("align 的轴只能是 x/y/z 的组合，实测: " + p[i + 1]);
                        return;
                    }
                    if (axes.contains("x")) c.x = Math.floor(c.x);
                    if (axes.contains("y")) c.y = Math.floor(c.y);
                    if (axes.contains("z")) c.z = Math.floor(c.z);
                    i += 2;
                }
                case "anchored" -> {
                    if (i + 1 >= p.length) { usage(reply); return; }
                    String a = p[i + 1].toLowerCase();
                    if (a.equals("feet")) c.eyes = false;
                    else if (a.equals("eyes")) c.eyes = true;
                    else { reply.accept("anchored 只能是 feet/eyes，实测: " + p[i + 1]); return; }
                    i += 2;
                }
                case "facing" -> {
                    if (i + 1 >= p.length) { usage(reply); return; }
                    if (p[i + 1].equalsIgnoreCase("entity")) {
                        if (i + 3 >= p.length) { usage(reply); return; }
                        Entity e = firstEntity(p[i + 2], c.executor);
                        if (e == null) { reply.accept("execute facing entity: 无匹配实体: " + p[i + 2]); return; }
                        String a = p[i + 3].toLowerCase();
                        double ty = e.y + (a.equals("eyes") ? EYE_HEIGHT : 0.0);
                        lookAt(c, e.x, ty, e.z);
                        i += 4;
                    } else {
                        if (i + 3 >= p.length) { usage(reply); return; }
                        double[] q = parsePos(p[i + 1], p[i + 2], p[i + 3], c, reply);
                        if (q == null) return;
                        lookAt(c, q[0], q[1], q[2]);
                        i += 4;
                    }
                }
                case "in" -> {
                    if (i + 1 >= p.length) { usage(reply); return; }
                    DimensionType d = dimensionOf(p[i + 1]);
                    if (d == null) { reply.accept("未知维度: " + p[i + 1]); return; }
                    c.dim = d;
                    i += 2;
                }
                case "if", "unless" -> {
                    int next = condition(p, i + 1, c, reply);
                    if (next < 0) return;                    // 条件语法错，已回复
                    boolean ok = next >= 0 && COND_RESULT.get();
                    boolean want = t.equals("if");
                    if (ok != want) return;                  // 条件不满足 ⇒ 整条链到此为止
                    i = next;
                }
                case "store" -> {
                    reply.accept("execute store 未实现（result/success 写回需要 block/bossbar/"
                        + "entity/score/storage 四套写入口）");
                    return;
                }
                case "on" -> {
                    reply.accept("execute on 未实现（需要 passenger/vehicle 关系枚举）");
                    return;
                }
                default -> {
                    reply.accept("不支持的 execute 子命令: " + p[i]);
                    return;
                }
            }
        }
        usage(reply);
    }

    private static void usage(Consumer<String> reply) {
        reply.accept("用法: /execute <as|at|positioned|rotated|align|anchored|facing|in|"
            + "if|unless ...> run <命令>");
    }

    // ────────────────────────────────────────────────────────────────────
    // run：临时改写执行者坐标后重新分发
    // ────────────────────────────────────────────────────────────────────

    private static void runInner(String[] p, int i, Ctx c, Consumer<String> reply) {
        if (i >= p.length) { usage(reply); return; }
        NetworkHandler e = c.executor;
        if (e == null) { reply.accept("execute: 没有可执行的实体"); return; }
        int d = DEPTH.get();
        if (d >= MAX_DEPTH) {
            reply.accept("execute 嵌套过深（上限 " + MAX_DEPTH + "）");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int k = i; k < p.length; k++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(p[k]);
        }
        double ox = e.x, oy = e.y, oz = e.z;
        float oyaw = e.yaw, opitch = e.pitch;
        DimensionType odim = e.currentDim;
        int olevel = e.commandLevelOverride;
        DEPTH.set(d + 1);
        LAST_CTX = new double[]{c.x, c.y, c.z, c.yaw, c.pitch, c.eyes ? 1 : 0};
        LAST_CTX_DIM = c.dim;
        LAST_INNER = sb.toString();
        try {
            e.x = c.x; e.y = c.y; e.z = c.z;
            e.yaw = c.yaw; e.pitch = c.pitch;
            e.currentDim = c.dim;
            e.commandLevelOverride = c.level;   // ★ 权限跟着原始来源
            e.testRunCommand(sb.toString());
        } finally {
            DEPTH.set(d);
            e.x = ox; e.y = oy; e.z = oz;
            e.yaw = oyaw; e.pitch = opitch;
            e.currentDim = odim;
            e.commandLevelOverride = olevel;
        }
    }

    // ────────────────────────────────────────────────────────────────────
    // 条件
    // ────────────────────────────────────────────────────────────────────

    private static final ThreadLocal<Boolean> COND_RESULT = ThreadLocal.withInitial(() -> false);

    /**
     * 求值一个条件，返回**下一个未消费的下标**；语法错误返回 -1（已回复）。
     * 结果放在 {@link #COND_RESULT}。
     */
    private static int condition(String[] p, int i, Ctx c, Consumer<String> reply) {
        if (i >= p.length) { usage(reply); return -1; }
        String kind = p[i].toLowerCase();
        switch (kind) {
            case "entity" -> {
                if (i + 1 >= p.length) { usage(reply); return -1; }
                boolean ok = !EntitySelector.resolvePlayers(p[i + 1], c.executor).isEmpty()
                    || !EntitySelector.resolveEntities(p[i + 1], c.executor).isEmpty();
                COND_RESULT.set(ok);
                return i + 2;
            }
            case "block" -> {
                if (i + 4 >= p.length) { usage(reply); return -1; }
                double[] q = parsePos(p[i + 1], p[i + 2], p[i + 3], c, reply);
                if (q == null) return -1;
                String want = normBlock(p[i + 4]);
                int state = WorldManager.getBlockStateCached(c.dim,
                    (int) Math.floor(q[0]), (int) Math.floor(q[1]), (int) Math.floor(q[2]));
                String have = state > 0 ? normBlock(BlockStateHelper.getName(state)) : "air";
                COND_RESULT.set(want.equals(have));
                return i + 5;
            }
            case "dimension" -> {
                if (i + 1 >= p.length) { usage(reply); return -1; }
                DimensionType d = dimensionOf(p[i + 1]);
                if (d == null) { reply.accept("未知维度: " + p[i + 1]); return -1; }
                COND_RESULT.set(d == c.dim);
                return i + 2;
            }
            case "score" -> {
                // if score <target> <objective> <op> <source> [<sourceObjective>]
                if (i + 4 >= p.length) { usage(reply); return -1; }
                String target = p[i + 1], obj = p[i + 2], op = p[i + 3], src = p[i + 4];
                String srcObj = obj;
                int next = i + 5;
                if (next < p.length && !p[next].startsWith("->")
                        && !isSubcommandWord(p[next])) {
                    srcObj = p[next];
                    next++;
                }
                int a = ScoreBoard.getScore(obj, target);
                int b = ScoreBoard.getScore(srcObj, src);
                // ★ `getScore` 对"没有分数"返回 `Integer.MIN_VALUE` 哨兵（不是 0）——
                //   直接比较会把"没分数"当成极小值。原版是**条件失败**（记分板条目不存在）。
                boolean exists = a != Integer.MIN_VALUE && b != Integer.MIN_VALUE;
                COND_RESULT.set(exists && compareScore(a, op, b));
                return next;
            }
            default -> {
                reply.accept("不支持的 execute 条件: " + kind
                    + "（支持 entity/block/dimension/score）");
                return -1;
            }
        }
    }

    private static boolean isSubcommandWord(String s) {
        return switch (s.toLowerCase()) {
            case "run", "as", "at", "positioned", "rotated", "align", "anchored", "facing",
                 "in", "if", "unless", "store", "on", "->" -> true;
            default -> false;
        };
    }

    private static boolean compareScore(int a, String op, int b) {
        return switch (op) {
            case "<" -> a < b;
            case "<=" -> a <= b;
            case "=", "==" -> a == b;
            case ">=" -> a >= b;
            case ">" -> a > b;
            default -> false;
        };
    }

    // ────────────────────────────────────────────────────────────────────
    // 小工具
    // ────────────────────────────────────────────────────────────────────

    /** `at <targets>` / `positioned as` / `rotated as`：取第一个目标的坐标与朝向。 */
    private static boolean applyAt(String token, Ctx c, Consumer<String> reply) {
        List<NetworkHandler> ps = EntitySelector.resolvePlayers(token, c.executor);
        if (!ps.isEmpty()) {
            NetworkHandler t = ps.get(0);
            c.x = t.x; c.y = t.y; c.z = t.z;
            c.yaw = t.yaw; c.pitch = t.pitch;
            c.dim = t.currentDim;
            return true;
        }
        Entity e = firstEntity(token, c.executor);
        if (e == null) { reply.accept("execute at: 无匹配实体: " + token); return false; }
        c.x = e.x; c.y = e.y; c.z = e.z;
        c.yaw = e.yaw; c.pitch = e.pitch;
        c.dim = e.dim;
        return true;
    }

    private static Entity firstEntity(String token, NetworkHandler src) {
        List<Entity> l = EntitySelector.resolveEntities(token, src);
        return l.isEmpty() ? null : l.get(0);
    }

    /** 解析坐标（`~` 相对当前上下文，`^` 不支持）。返回 null 表示已回复错误。 */
    private static double[] parsePos(String sx, String sy, String sz, Ctx c, Consumer<String> reply) {
        double[] out = new double[3];
        String[] s = {sx, sy, sz};
        double[] base = {c.x, c.y, c.z};
        for (int k = 0; k < 3; k++) {
            String t = s[k];
            if (t.startsWith("^")) {
                reply.accept("execute 不支持局部坐标 `^`（需要完整的朝向基向量）");
                return null;
            }
            try {
                if (t.equals("~")) out[k] = base[k];
                else if (t.startsWith("~")) out[k] = base[k] + Double.parseDouble(t.substring(1));
                else out[k] = Double.parseDouble(t);
            } catch (NumberFormatException e) {
                reply.accept("坐标无效: " + t);
                return null;
            }
        }
        return out;
    }

    private static Float parseFloat(String s, Consumer<String> reply) {
        try {
            return Float.parseFloat(s);
        } catch (NumberFormatException e) {
            reply.accept("数值无效: " + s);
            return null;
        }
    }

    /** 让上下文朝向 `(tx,ty,tz)`（= 原版 `Entity.lookAt`）。 */
    private static void lookAt(Ctx c, double tx, double ty, double tz) {
        float[] a = lookAngles(c.x, c.anchorY(), c.z, tx, ty, tz);
        c.yaw = a[0];
        c.pitch = a[1];
    }

    /**
     * 纯函数：从 `(x, eyeY, z)` 看向 `(tx,ty,tz)` 的 `{yaw, pitch}`（度）。
     *
     * <p>公式取自原版 `Entity.lookAt`：
     * <pre>
     *   yaw   = atan2(dz, dx) * 180/PI - 90
     *   pitch = -atan2(dy, sqrt(dx²+dz²)) * 180/PI
     * </pre>
     * 校验点（MC 约定 yaw：0 = +Z 南、90 = -X 西、180 = -Z 北、-90/270 = +X 东）：
     * 朝 +X ⇒ **-90**；朝 +Z ⇒ **0**；朝 -X ⇒ **90**；朝 -Z ⇒ **180**（或 -180）。
     *
     * <p>★ 抽成纯函数是为了让用例能直接断言数值 —— 否则 `facing` 的结果只在
     * `run` 期间存在于上下文里，没有任何可观测出口。
     */
    public static float[] lookAngles(double x, double eyeY, double z,
                              double tx, double ty, double tz) {
        double dx = tx - x;
        double dy = ty - eyeY;
        double dz = tz - z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, horiz)));
        return new float[]{yaw, pitch};
    }

    private static String normBlock(String n) {
        if (n == null) return "air";
        String s = n.startsWith("minecraft:") ? n.substring(10) : n;
        int br = s.indexOf('[');
        if (br >= 0) s = s.substring(0, br);
        return s;
    }

    private static DimensionType dimensionOf(String raw) {
        String s = raw.startsWith("minecraft:") ? raw.substring(10) : raw;
        return switch (s.toLowerCase()) {
            case "overworld" -> DimensionType.OVERWORLD;
            case "the_nether", "nether" -> DimensionType.THE_NETHER;
            case "the_end", "end" -> DimensionType.THE_END;
            default -> null;
        };
    }
}
