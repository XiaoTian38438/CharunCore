package com.CharunCore.server.command;

import com.CharunCore.server.Main;
import com.CharunCore.server.TickController;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.ScoreBoard;
import com.CharunCore.server.world.AttributeRegistry;
import com.CharunCore.server.world.BossBarManager;
import com.CharunCore.server.world.PlayerAttributes;
import com.CharunCore.server.world.TeamManager;
import com.CharunCore.server.world.WorldBorder;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.LivingEntity;
import com.CharunCore.server.worldgen.structure2.LootTableLoader;
import org.cloudburstmc.nbt.NbtMap;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 原版命令补齐(可携带 NBT 的那一批): /data /tag /damage /random。
 * 玩家执行与控制台执行共用同一份实现, player 为 null 表示控制台。
 */
public final class VanillaCommands {
    private VanillaCommands() {}

    /** 【#101 红测开关】复现旧行为：`/item` 与 `/loot` 完全不存在（落 default 报"未知命令"）。 */
    static final boolean LEGACY_NO_ITEM_LOOT = Boolean.getBoolean("charun.legacyItemCmd");

    /** 【#107 红测开关】复现旧行为：`/recipe` 完全不存在（落 default 报"未知命令"）。 */
    static final boolean LEGACY_NO_RECIPE = Boolean.getBoolean("charun.legacyRecipeCmd");

    /** 【#108 红测开关】复现旧行为：`/ride` 完全不存在（落 default 报"未知命令"）。 */
    static final boolean LEGACY_NO_RIDE = Boolean.getBoolean("charun.legacyRideCmd");

    /** 【#109 红测开关】复现旧行为：`/execute` 完全不存在（落 default 报"未知命令"）。 */
    static final boolean LEGACY_NO_EXECUTE = Boolean.getBoolean("charun.legacyExecuteCmd");

    public static boolean isHandled(String label) {
        if (LEGACY_NO_ITEM_LOOT && ("item".equals(label) || "loot".equals(label))) return false;
        if (LEGACY_NO_RECIPE && "recipe".equals(label)) return false;
        if (LEGACY_NO_RIDE && "ride".equals(label)) return false;
        if (LEGACY_NO_EXECUTE && "execute".equals(label)) return false;
        return switch (label) {
            case "data", "tag", "damage", "random", "title", "playsound", "particle",
                 "whitelist", "save-all", "save-on", "save-off",
                 "defaultgamemode", "setworldspawn", "advancement", "ban-ip", "pardon-ip",
                 "scoreboard", "trigger", "item", "loot", "banlist", "tick", "worldborder",
                 "team", "attribute", "bossbar", "recipe", "ride", "execute" -> true;
            default -> false;
        };
    }

    public static boolean run(NetworkHandler player, String label, String[] parts,
                              Consumer<String> reply) {
        switch (label) {
            case "data" -> data(player, parts, reply);
            case "tag" -> tag(player, parts, reply);
            case "damage" -> damage(player, parts, reply);
            case "random" -> random(player, parts, reply);
            case "title" -> title(player, parts, reply);
            case "playsound" -> playsound(player, parts, reply);
            case "particle" -> particleCmd(player, parts, reply);
            case "whitelist" -> whitelist(player, parts, reply);
            case "save-all" -> {
                int saved = WorldManager.flushDirtyChunks();
                reply.accept("正在保存…");
                reply.accept("已保存 " + saved + " 个区块(世界已落盘)");
            }
            case "save-on" -> { WorldManager.setAutosave(true); reply.accept("已开启自动保存"); }
            case "save-off" -> { WorldManager.setAutosave(false); reply.accept("已关闭自动保存(玩家远离时的区块卸载保存仍生效, 否则会丢数据)"); }
            case "defaultgamemode" -> defaultGamemode(parts, reply);
            case "setworldspawn" -> setWorldSpawn(player, parts, reply);
            case "advancement" -> advancement(player, parts, reply);
            case "ban-ip" -> banIp(player, parts, reply);
            case "scoreboard" -> scoreboard(player, parts, reply);
            case "trigger" -> trigger(player, parts, reply);
            case "item" -> item(player, parts, reply);
            case "loot" -> loot(player, parts, reply);
            case "banlist" -> banlist(parts, reply);
            case "tick" -> tick(parts, reply);
            case "worldborder" -> worldBorder(parts, reply);
            case "team" -> team(player, parts, reply);
            case "attribute" -> attribute(player, parts, reply);
            case "bossbar" -> bossbar(player, parts, reply);
            case "recipe" -> recipe(player, parts, reply);
            case "ride" -> ride(player, parts, reply);
            // 【#109】/execute 是链式语法，独立成 ExecuteCommand
            case "execute" -> ExecuteCommand.run(player, parts, reply);
            case "pardon-ip" -> {
                if (parts.length < 2) { reply.accept("用法: /pardon-ip <IP>"); return true; }
                reply.accept(BanList.pardonIp(parts[1])
                    ? "已解除 IP 封禁: " + parts[1] : "该 IP 未被封禁: " + parts[1]);
            }
            default -> { return false; }
        }
        return true;
    }

    // ───────────────────────── /advancement ─────────────────────────

    private static final List<String> ADV_MODES =
        List.of("everything", "nothing", "only", "from", "through", "until");

    private static void advancement(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 3) {
            reply.accept("用法: /advancement grant|revoke <目标> everything|nothing|only|from|through|until [进度]");
            return;
        }
        boolean grant = parts[1].equalsIgnoreCase("grant");
        if (!grant && !parts[1].equalsIgnoreCase("revoke")) {
            reply.accept("第一个参数必须是 grant 或 revoke");
            return;
        }
        List<NetworkHandler> targets = EntitySelector.resolvePlayers(parts[2], player);
        if (targets.isEmpty()) { reply.accept("无匹配目标: " + parts[2]); return; }
        String mode = parts.length > 3 ? parts[3].toLowerCase() : "everything";
        if (grant && mode.equals("nothing")) { reply.accept("grant 不支持 nothing(只有 revoke 可清空)"); return; }
        String node = parts.length > 5 ? parts[5] : (parts.length > 4 ? parts[4] : null);
        if ((mode.equals("only") || mode.equals("from") || mode.equals("through") || mode.equals("until"))
            && node == null) {
            reply.accept("缺少成就 id");
            return;
        }
        List<String> ids = switch (mode) {
            case "everything", "nothing" -> null;
            case "only" -> List.of(node);
            // from: 该成就及其全部子孙(原版 "from" 包含起点向下整条分支)
            case "from" -> com.CharunCore.server.advancement.AdvancementManager.descendantsOf(node);
            // through: 该成就 + 全部祖先; until: 只祖先不含自身
            case "through" -> {
                List<String> l = new ArrayList<>(
                    com.CharunCore.server.advancement.AdvancementManager.ancestorsOf(node));
                l.add(node.contains("minecraft:") ? node : "minecraft:" + node);
                yield l;
            }
            case "until" -> com.CharunCore.server.advancement.AdvancementManager.ancestorsOf(node);
            default -> { reply.accept("未知操作: " + mode); yield null; }
        };
        if (mode.length() > 0 && !mode.equals("everything") && !mode.equals("nothing") && ids == null) return;

        int changed = 0, touched = 0;
        for (NetworkHandler p : targets) {
            int before = changed;
            if (mode.equals("everything") || mode.equals("nothing")) {
                changed += grant ? com.CharunCore.server.advancement.AdvancementManager.grantEverything(p)
                    : com.CharunCore.server.advancement.AdvancementManager.revokeEverything(p);
            } else {
                for (String id : ids) {
                    changed += grant ? (com.CharunCore.server.advancement.AdvancementManager.grantOne(p, id) ? 1 : 0)
                        : (com.CharunCore.server.advancement.AdvancementManager.revokeOne(p, id) ? 1 : 0);
                }
            }
            if (changed != before) {
                com.CharunCore.server.advancement.AdvancementManager.resync(p);
                touched++;
            }
        }
        reply.accept((grant ? "已授予 " : "已撤销 ") + (ids == null ? "全部进度" : ids.size() + " 条进度")
            + " → " + touched + " 名玩家 (实际变更 " + changed + ")");
    }

    // ───────────────────────── /ban-ip ─────────────────────────

    private static void banIp(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 2) { reply.accept("用法: /ban-ip <玩家|IP> [理由]"); return; }
        String reason = parts.length > 2 ? joinFrom(parts, 2) : "Banned";
        String ip = null;
        NetworkHandler victim = NetworkHandler.player(parts[1]);
        if (victim != null) {
            ip = victim.remoteIp;
            if (ip == null) ip = NetworkHandler.ipOf(victim.ctx);
        }
        if (ip == null && parts[1].matches("\\d{1,3}(\\.\\d{1,3}){3}")) ip = parts[1];
        if (ip == null) { reply.accept("无法确定 IP: " + parts[1]); return; }
        BanList.banIp(ip, reason, player != null ? player.username : "Server", -1L);
        reply.accept("已封禁 IP " + ip + "(来源玩家 " + parts[1] + ")");
        if (victim != null && victim.ctx != null) victim.ctx.channel().close();
    }

    // ───────────────────────── /scoreboard ─────────────────────────

    private static final List<String> SB_SLOTS = List.of("list", "sidebar", "belowName");
    private static final List<String> SB_OPS =
        List.of("=", "+=", "-=", "*=", "/=", "%=", "><", "<>");

    private static void scoreboard(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 3) {
            reply.accept("用法: /scoreboard objectives add|remove|list|setdisplay …"
                + " | /scoreboard players set|add|remove|get|reset|list|enable|operation …");
            return;
        }
        if (parts[1].equalsIgnoreCase("objectives")) {
            scoreboardObjectives(parts, reply);
        } else if (parts[1].equalsIgnoreCase("players")) {
            scoreboardPlayers(player, parts, reply);
        } else {
            reply.accept("第二段必须是 objectives 或 players");
        }
    }

    private static void scoreboardObjectives(String[] parts, Consumer<String> reply) {
        if (parts.length < 3) {
            reply.accept("用法: /scoreboard objectives add|remove|list|setdisplay …");
            return;
        }
        switch (parts[2].toLowerCase()) {
            case "add" -> {
                if (parts.length < 4) { reply.accept("用法: /scoreboard objectives add <名> [判据] [显示名]"); return; }
                String crit = parts.length > 4 ? parts[4] : "dummy";
                String display = parts.length > 5 ? joinFrom(parts, 5) : null;
                String err = ScoreBoard.addObjective(parts[3], crit, display);
                reply.accept(err == null ? "已创建 objective " + parts[3] + " (判据 " + crit + ")" : err);
            }
            case "remove" -> {
                if (parts.length < 4) { reply.accept("缺少 objective 名"); return; }
                String err = ScoreBoard.removeObjective(parts[3]);
                reply.accept(err == null ? "已删除 objective " + parts[3] : err);
            }
            case "list" -> {
                var objs = ScoreBoard.objectives();
                reply.accept("共有 " + objs.size() + " 个 objective:");
                for (var o : objs) {
                    reply.accept("  " + o.name() + ": {criteria: " + o.criterion()
                        + ", displayname: " + (o.displayName() == null ? o.name() : o.displayName()) + "}");
                }
            }
            case "setdisplay" -> {
                if (parts.length < 4) { reply.accept("用法: /scoreboard objectives setdisplay <槽> [objective]"); return; }
                int slot = slotOf(parts[3]);
                if (slot < 0) { reply.accept("未知显示槽: " + parts[3]); return; }
                String obj = parts.length > 4 ? parts[4] : null;
                String err = ScoreBoard.setDisplay(slot, obj);
                reply.accept(err == null
                    ? "显示槽 " + parts[3] + " → " + (obj == null ? "(清空)" : obj) : err);
            }
            default -> reply.accept("用法: /scoreboard objectives add|remove|list|setdisplay …");
        }
    }

    private static int slotOf(String s) {
        return switch (s.toLowerCase()) {
            case "list" -> ScoreBoard.SLOT_LIST;
            case "sidebar" -> ScoreBoard.SLOT_SIDEBAR;
            case "belowname", "belowName" -> ScoreBoard.SLOT_BELOW_NAME;
            default -> -1;
        };
    }

    /** 记分板持有者: 原版是玩家名或实体 UUID; 本核心玩家名可用, 实体分数暂未接入。 */
    private static List<String> holders(NetworkHandler player, String token, Consumer<String> reply) {
        List<String> out = new ArrayList<>();
        if (token == null) return out;
        String t = token.trim();
        if (t.equals("@e") || t.startsWith("@e[")) {
            reply.accept("暂不支持实体作为记分板持有者(实体无持久 UUID), 请用玩家名/@a/@p/@r");
            return out;
        }
        for (NetworkHandler p : EntitySelector.resolvePlayers(t, player)) out.add(p.username);
        if (out.isEmpty() && !t.startsWith("@")) out.add(t);   // 允许离线玩家名(原版同样允许)
        return out;
    }

    private static void scoreboardPlayers(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 3) {
            reply.accept("用法: /scoreboard players set|add|remove|get|reset|list|enable|operation …");
            return;
        }
        String op = parts[2].toLowerCase();
        switch (op) {
            case "set", "add", "remove", "get", "enable" -> {
                if (parts.length < 5) { reply.accept("用法: /scoreboard players " + op + " <目标> <objective> [值]"); return; }
                List<String> hs = holders(player, parts[3], reply);
                if (hs.isEmpty()) { reply.accept("无匹配目标: " + parts[3]); return; }
                String obj = parts[4];
                if (ScoreBoard.objective(obj) == null) { reply.accept("objective 不存在: " + obj); return; }
                if (op.equals("enable")) {
                    for (String h : hs) ScoreBoard.enableTrigger(h, obj);
                    reply.accept("已为 " + hs.size() + " 个目标启用 " + obj + " 的 /trigger");
                    return;
                }
                if (op.equals("get")) {
                    for (String h : hs) {
                        reply.accept(ScoreBoard.hasScore(obj, h)
                            ? h + " 的 " + obj + " 分为 " + ScoreBoard.getScore(obj, h)
                            : h + " 没有 " + obj + " 分");
                    }
                    return;
                }
                if (parts.length < 6) { reply.accept("缺少数值"); return; }
                int v;
                try {
                    v = Integer.parseInt(parts[5]);
                } catch (NumberFormatException e) { reply.accept("无效数值: " + parts[5]); return; }
                for (String h : hs) {
                    int now = switch (op) {
                        case "set" -> ScoreBoard.setScore(obj, h, v);
                        case "add" -> ScoreBoard.addScore(obj, h, v);
                        default -> ScoreBoard.hasScore(obj, h)
                            ? ScoreBoard.addScore(obj, h, -v) : Integer.MIN_VALUE;
                    };
                    if (op.equals("remove") && now == Integer.MIN_VALUE) {
                        reply.accept(h + " 没有 " + obj + " 分, 无法减少");
                    } else {
                        reply.accept(h + " 的 " + obj + " = " + now);
                    }
                }
            }
            case "reset" -> {
                if (parts.length < 4) {
                    reply.accept("需要至少一个目标(原版可 reset 全部, 本核心要求显式目标)");
                    return;
                }
                for (String h : holders(player, parts[3], reply)) {
                    int n = ScoreBoard.resetPlayer(h);
                    reply.accept("已重置 " + h + " 的 " + n + " 个 objective 分数");
                }
            }
            case "list" -> {
                List<String> hs = parts.length > 3
                    ? holders(player, parts[3], reply)
                    : NetworkHandler.players.values().stream().map(p -> p.username).toList();
                for (String h : hs) {
                    var m = ScoreBoard.entriesOf(h);
                    reply.accept(h + " 拥有 " + m.size() + " 个 objective 分数:");
                    m.forEach((k, v) -> reply.accept("  " + k + ": " + v));
                }
            }
            case "operation" -> {
                if (parts.length < 8) {
                    reply.accept("用法: /scoreboard players operation <目标> <obj> =|+=|-=|*=|/=|%=|><|<> <源> <obj>");
                    return;
                }
                String operator = parts[5];
                if (!SB_OPS.contains(operator)) { reply.accept("未知运算: " + operator); return; }
                String dstObj = parts[4], srcObj = parts[7];
                if (ScoreBoard.objective(dstObj) == null || ScoreBoard.objective(srcObj) == null) {
                    reply.accept("objective 不存在");
                    return;
                }
                for (String target : holders(player, parts[3], reply)) {
                    for (String source : holders(player, parts[6], reply)) {
                        int a = ScoreBoard.hasScore(dstObj, target) ? ScoreBoard.getScore(dstObj, target) : 0;
                        int b = ScoreBoard.hasScore(srcObj, source) ? ScoreBoard.getScore(srcObj, source) : 0;
                        int r = switch (operator) {
                            case "=" -> b;
                            case "+=" -> a + b;
                            case "-=" -> a - b;
                            case "*=" -> a * b;
                            case "/=" -> b == 0 ? 0 : a / b;
                            case "%=" -> b == 0 ? 0 : a % b;
                            // 原版 >< 与 <> 都是交换两端; 差别仅在源分数缺失时是否创建
                            case "><", "<>" -> {
                                ScoreBoard.setScore(srcObj, source, a);
                                yield b;
                            }
                            default -> b;
                        };
                        ScoreBoard.setScore(dstObj, target, r);
                        reply.accept(target + "." + dstObj + " " + operator + " " + source + "." + srcObj
                            + " → " + r);
                    }
                }
            }
            default -> reply.accept("用法: /scoreboard players set|add|remove|get|reset|list|enable|operation …");
        }
    }

    // ───────────────────────── /trigger ─────────────────────────

    private static void trigger(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (player == null) { reply.accept("/trigger 需要玩家身份(控制台没有记分板持有者)"); return; }
        if (parts.length < 2) { reply.accept("用法: /trigger <objective> [add|set <值>]"); return; }
        String obj = parts[1];
        var o = ScoreBoard.objective(obj);
        if (o == null) { reply.accept("objective 不存在: " + obj); return; }
        if (!"trigger".equals(o.criterion())) {
            reply.accept("objective " + obj + " 的判据不是 trigger, 不能用 /trigger 修改");
            return;
        }
        if (!ScoreBoard.isTriggerEnabled(player.username, obj)) {
            reply.accept("该 trigger 未启用: 需要 /scoreboard players enable " + player.username + " " + obj);
            return;
        }
        int cur = ScoreBoard.hasScore(obj, player.username) ? ScoreBoard.getScore(obj, player.username) : 0;
        int result;
        if (parts.length >= 4) {
            int v;
            try {
                v = Integer.parseInt(parts[3]);
            } catch (NumberFormatException e) { reply.accept("无效数值: " + parts[3]); return; }
            result = parts[2].equalsIgnoreCase("set")
                ? ScoreBoard.setScore(obj, player.username, v)
                : parts[2].equalsIgnoreCase("add")
                    ? ScoreBoard.addScore(obj, player.username, v) : cur;
            if (!parts[2].equalsIgnoreCase("set") && !parts[2].equalsIgnoreCase("add")) {
                reply.accept("第二段只能是 add 或 set");
                return;
            }
        } else if (parts.length == 3) {
            reply.accept("用法: /trigger <objective> add|set <值>");
            return;
        } else {
            result = ScoreBoard.addScore(obj, player.username, 1);
        }
        ScoreBoard.disableTrigger(player.username, obj);
        reply.accept(obj + " = " + result);
    }

    // ───────────────────────── /whitelist ─────────────────────────

    private static void whitelist(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 2) {
            reply.accept("用法: /whitelist add|remove|list|on|off|reload [玩家]");
            return;
        }
        switch (parts[1].toLowerCase()) {
            case "add" -> {
                if (parts.length < 3) { reply.accept("缺少玩家名"); return; }
                reply.accept(WhiteList.add(parts[2])
                    ? "已加入白名单: " + parts[2] : parts[2] + " 已在白名单中");
            }
            case "remove" -> {
                if (parts.length < 3) { reply.accept("缺少玩家名"); return; }
                reply.accept(WhiteList.remove(parts[2])
                    ? "已移出白名单: " + parts[2] : "不在白名单中: " + parts[2]);
            }
            case "list" -> {
                var es = WhiteList.entries();
                reply.accept("白名单 (" + es.size() + " 人, 开关 "
                    + (WhiteList.enabled() ? "开" : "关") + "): "
                    + String.join(", ", es.stream().map(WhiteList.Entry::name).toList()));
            }
            case "on" -> {
                WhiteList.setEnabled(true);
                reply.accept("白名单已开启。原版不给 OP 后门 —— 若你还没把自己加进去, 重进会被拦,"
                    + " 可用控制台 /whitelist add <你的名字>");
            }
            case "off" -> { WhiteList.setEnabled(false); reply.accept("白名单已关闭"); }
            case "reload" -> reply.accept("已重新加载 whitelist.json, " + WhiteList.reload() + " 条");
            default -> reply.accept("用法: /whitelist add|remove|list|on|off|reload [玩家]");
        }
    }

    // ───────────────────────── /defaultgamemode ─────────────────────────

    private static void defaultGamemode(String[] parts, Consumer<String> reply) {
        if (parts.length < 2) {
            reply.accept("用法: /defaultgamemode survival|creative|adventure|spectator");
            return;
        }
        String v = parts[1].toLowerCase();
        String norm = switch (v) {
            case "survival", "0", "s" -> "survival";
            case "creative", "1", "c" -> "creative";
            case "adventure", "2", "a" -> "adventure";
            case "spectator", "3", "sp" -> "spectator";
            default -> null;
        };
        if (norm == null) { reply.accept("未知游戏模式: " + parts[1]); return; }
        com.CharunCore.server.ServerConfig.defaultGameMode = norm;
        com.CharunCore.server.ServerConfig.persist();
        reply.accept("新玩家默认游戏模式已设为 " + norm + "(已写入 server.properties)");
    }

    // ───────────────────────── /setworldspawn ─────────────────────────

    private static void setWorldSpawn(NetworkHandler player, String[] parts, Consumer<String> reply) {
        int[] pos = new int[3];
        if (parts.length >= 4) {
            if (blockPos(parts, 1, player, reply, pos) < 0) return;
        } else if (player != null) {
            pos[0] = (int) Math.floor(player.x);
            pos[1] = (int) Math.floor(player.y);
            pos[2] = (int) Math.floor(player.z);
        } else {
            reply.accept("控制台必须给坐标: /setworldspawn <x y z>");
            return;
        }
        WorldManager.setSpawnPoint(pos[0], pos[1], pos[2]);
        reply.accept("世界出生点已设为 " + pos[0] + " " + pos[1] + " " + pos[2]);
    }

    // ───────────────────────── /title /playsound /particle ─────────────────────────

    /** /title <目标> clear|reset|times|title|subtitle|actionbar [值] (原版) */
    private static void title(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 3) {
            reply.accept("用法: /title <目标> title|subtitle|actionbar|times|clear|reset [值]");
            return;
        }
        List<NetworkHandler> targets = EntitySelector.resolvePlayers(parts[1], player);
        if (targets.isEmpty()) { reply.accept("无匹配目标: " + parts[1]); return; }
        String op = parts[2].toLowerCase();
        String arg = parts.length > 3 ? joinFrom(parts, 3) : "";
        for (NetworkHandler p : targets) {
            switch (op) {
                case "title" -> p.sendTitle(arg, null, 10, 70, 20);
                case "subtitle" -> p.sendTitle(null, arg, 10, 70, 20);
                case "actionbar" -> p.sendActionBar(arg);
                case "clear" -> p.sendTitle(null, null, 0, 0, 0);
                case "reset" -> p.sendTitle(null, null, 0, 0, 0);
                case "times" -> {
                    int[] t = parseInts(arg, 3);
                    p.sendTitle(null, null, t[0], t[1], t[2]);
                }
                default -> { reply.accept("未知操作: " + op); return; }
            }
        }
        reply.accept("已对 " + targets.size() + " 名玩家执行 title " + op);
    }

    // ───────────────────────── /item ─────────────────────────
    //
    // 原版 `ItemCommands`（`server.commands.ItemCommands`）的语法：
    //   /item replace <targets> <slot> with <item_stack> [<count>]
    //   /item replace <targets> <slot> from <source> <source_slot> [<modifier>]
    //   /item modify  <targets> <slot> <item_modifier>
    // `replace` 是"整槽覆盖"（与 /give 的"塞进背包"不同）。
    // ★ `/item modify` 需要 `item_modifier` 资源（1.21 的 `set_count`/`set_components` 等），
    //   本项目没有这套，明确报不支持而不是静默成功。
    //
    // 槽位参数（原版 `SlotArgument`）映射到本项目的 46 格容器下标 ——
    // 两边**布局恰好一致**：0 合成产物 / 1..4 合成格 / 5..8 盔甲 / 9..35 主背包 /
    // 36..44 快捷栏 / 45 副手。
    private static void item(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 5) {
            reply.accept("用法: /item replace <目标> <槽位> with <物品> [数量] | "
                + "replace <目标> <槽位> from entity <来源> <来源槽位>");
            return;
        }
        String sub = parts[1].toLowerCase();
        if (sub.equals("modify")) {
            reply.accept("/item modify 需要 item_modifier 资源（本项目未实现）");
            return;
        }
        if (!sub.equals("replace")) { reply.accept("子命令必须是 replace 或 modify"); return; }
        List<NetworkHandler> targets = EntitySelector.resolvePlayers(parts[2], player);
        if (targets.isEmpty()) { reply.accept("无匹配目标: " + parts[2]); return; }
        String slotArg = parts[3];
        String mode = parts[4].toLowerCase();

        if (mode.equals("with")) {
            if (parts.length < 6) { reply.accept("用法: /item replace <目标> <槽位> with <物品> [数量]"); return; }
            int itemId = parseItemId(parts[5]);
            if (itemId <= 0) { reply.accept("未知物品: " + parts[5]); return; }
            int count = 1;
            if (parts.length > 6) {
                try { count = Integer.parseInt(parts[6]); }
                catch (NumberFormatException e) { reply.accept("数量无效: " + parts[6]); return; }
            }
            int max = NetworkHandler.getMaxStackSize(itemId);
            if (max <= 0) max = 64;
            if (count < 1 || count > max) { reply.accept("数量必须在 1.." + max + " 之间"); return; }
            String itemName = BlockManager.itemIdToName(itemId);
            for (NetworkHandler t : targets) {
                int slot = resolveSlot(t, slotArg);
                if (slot < 0) { reply.accept("无效或本核心不支持的槽位: " + slotArg); return; }
                t.data.inventoryIds[slot] = itemId;
                t.data.inventoryCounts[slot] = count;
                t.sendInventoryUpdate();
            }
            reply.accept("已将 " + targets.size() + " 名玩家的槽位 " + slotArg
                + " 设为 " + count + "x " + itemName);
            return;
        }

        if (mode.equals("from")) {
            // from entity <来源> <来源槽位>
            if (parts.length < 8 || !parts[5].equalsIgnoreCase("entity")) {
                reply.accept("用法: /item replace <目标> <槽位> from entity <来源> <来源槽位>");
                return;
            }
            List<NetworkHandler> srcs = EntitySelector.resolvePlayers(parts[6], player);
            if (srcs.isEmpty()) { reply.accept("无匹配来源: " + parts[6]); return; }
            NetworkHandler src = srcs.get(0);
            int srcSlot = resolveSlot(src, parts[7]);
            if (srcSlot < 0) { reply.accept("无效来源槽位: " + parts[7]); return; }
            int id = src.data.inventoryIds[srcSlot];
            int cnt = src.data.inventoryCounts[srcSlot];
            for (NetworkHandler t : targets) {
                int slot = resolveSlot(t, slotArg);
                if (slot < 0) { reply.accept("无效或本核心不支持的槽位: " + slotArg); return; }
                t.data.inventoryIds[slot] = id;
                t.data.inventoryCounts[slot] = cnt;
                t.sendInventoryUpdate();
            }
            reply.accept("已将 " + targets.size() + " 名玩家的槽位 " + slotArg + " 设为 "
                + src.username + " 的 " + srcSlot + " 号槽内容（" + cnt + "x "
                + BlockManager.itemIdToName(id) + "）");
            return;
        }

        reply.accept("第三个参数必须是 with 或 from");
    }

    /** 原版 `SlotArgument` → 本项目 46 格容器下标；不支持返回 -1。 */
    public static int resolveSlot(NetworkHandler p, String arg) {
        String a = arg.toLowerCase();
        if (a.startsWith("minecraft:")) a = a.substring(10);
        switch (a) {
            case "weapon", "weapon.mainhand": return 36 + p.heldItemSlot;
            case "weapon.offhand": return 45;
            case "armor.head": return 5;
            case "armor.chest": return 6;
            case "armor.legs": return 7;
            case "armor.feet": return 8;
            default:
        }
        int dot = a.indexOf('.');
        if (dot < 0) return -1;
        String kind = a.substring(0, dot);
        int n;
        try { n = Integer.parseInt(a.substring(dot + 1)); }
        catch (NumberFormatException e) { return -1; }
        if (n < 0) return -1;
        return switch (kind) {
            case "container" -> n <= 45 ? n : -1;
            case "inventory" -> n <= 26 ? 9 + n : -1;
            case "hotbar" -> n <= 8 ? 36 + n : -1;
            case "armor" -> n <= 3 ? 5 + n : -1;
            case "player" -> -1;            // player.crafting.* / player.cursor 未建模
            default -> -1;                  // enderchest.* / horse.* / villager.* 未建模
        };
    }

    /** `minecraft:stone` / `stone` / `stone{...}` → itemId（NBT 段忽略）。 */
    static int parseItemId(String raw) {
        String n = raw;
        int brace = n.indexOf('{');
        if (brace >= 0) n = n.substring(0, brace);
        if (n.startsWith("minecraft:")) n = n.substring(10);
        return BlockManager.getItemIdByName(n);
    }

    // ───────────────────────── /loot ─────────────────────────
    //
    // 原版 `LootCommand`：`give <players> <loot_table>` 把掉落直接塞进玩家背包。
    // 另有 `spawn`/`insert`/`replace` 三个作用于世界坐标/容器的子命令 —— 本项目
    // 尚未建模"往任意容器插物品"，故明确报不支持。
    private static void loot(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 4) {
            reply.accept("用法: /loot give <目标> <战利品表>");
            return;
        }
        if (!parts[1].equalsIgnoreCase("give")) {
            reply.accept("/loot " + parts[1] + " 未实现（只支持 give）");
            return;
        }
        List<NetworkHandler> targets = EntitySelector.resolvePlayers(parts[2], player);
        if (targets.isEmpty()) { reply.accept("无匹配目标: " + parts[2]); return; }
        String table = parts[3];
        if (!table.contains(":")) table = "minecraft:" + table;
        if (LootTableLoader.get(table) == null) { reply.accept("未知战利品表: " + table); return; }
        long seed = java.util.concurrent.ThreadLocalRandom.current().nextLong();
        java.util.List<LootTableLoader.LootEntry> entries =
            LootTableLoader.generateLoot(table, seed, LootTableLoader.Ctx.bare());
        int given = 0;
        for (NetworkHandler t : targets) {
            for (LootTableLoader.LootEntry e : entries) {
                int id = parseItemId(e.itemName);
                if (id <= 0) continue;
                t.giveItem(id, e.count);
                given += e.count;
            }
        }
        reply.accept("已从 " + table + " 生成 " + entries.size() + " 组（共 " + given
            + " 件）发给 " + targets.size() + " 名玩家");
    }

    // ───────────────────────── /banlist ─────────────────────────
    //
    // 原版 `BanListCommands`：`/banlist [ips|players]`（默认 players）。
    // ★ 本项目此前**只在 `ConsoleCommandHandler` 里实现**，而 `Permissions.CONSOLE_ONLY`
    //   又没登记它 ⇒ 有 Lv4 的玩家执行 `/banlist` 会先过等级校验、再落 default 报
    //   "未知命令"（与 #89 修掉的那 6 条同一类问题）。改为两边共用一份实现。
    private static void banlist(String[] parts, Consumer<String> reply) {
        String kind = parts.length > 1 ? parts[1].toLowerCase() : "players";
        if (kind.equals("ips") || kind.equals("ip")) {
            List<BanList.IpEntry> ips = BanList.ipEntries();
            reply.accept("共有 " + ips.size() + " 个被封禁的 IP：");
            for (BanList.IpEntry e : ips) {
                reply.accept("  " + e.ip() + " —— " + e.reason()
                    + (e.expiresAtMs() > 0 ? "（到期 " + e.expiresAtMs() + "）" : "（永久）"));
            }
            return;
        }
        if (!kind.equals("players") && !kind.equals("player")) {
            reply.accept("用法: /banlist [ips|players]");
            return;
        }
        List<BanList.BanEntry> bans = BanList.entries();
        reply.accept("共有 " + bans.size() + " 名被封禁的玩家：");
        for (BanList.BanEntry e : bans) {
            reply.accept("  " + e.name() + " —— " + e.reason()
                + (e.expiresAtMs() > 0 ? "（到期 " + e.expiresAtMs() + "）" : "（永久）"));
        }
    }

    // ───────────────────────── /tick ─────────────────────────
    //
    // 原版 `TickCommand`（权限等级 3）：
    //   /tick [query]                       查询目标速率 / 是否冻结 / 平均 tick 时间
    //   /tick rate <1..10000>               设置目标 tick 速率（默认 20）
    //   /tick freeze | unfreeze             冻结 / 解冻**整个游戏 tick**
    //   /tick step [<n>]                    仅冻结时可用：放行 n 个 tick（默认 1）
    //   /tick sprint <n> | sprint stop      以最快速度跑 n 个 tick / 立刻停止
    //
    // ★ 后端在 `TickController`（对应原版 `TickRateManager`）。主循环是固定周期调度，
    //   做不到原版"不 sleep 的紧循环"⇒ sprint 实现为"每次调度补跑若干 tick"，属已知近似。
    private static void tick(String[] parts, Consumer<String> reply) {
        String sub = parts.length > 1 ? parts[1].toLowerCase() : "query";
        switch (sub) {
            case "query" -> {
                reply.accept("游戏" + (TickController.frozen() ? "已冻结" : "运行中")
                    + "；目标速率 " + TickController.rate() + " tps（周期 "
                    + TickController.periodMs() + " ms）；已推进 " + TickController.ticks() + " tick");
                if (TickController.frozen()) {
                    reply.accept("待放行 step 额度：" + TickController.pendingSteps());
                }
                if (TickController.sprintRemaining() > 0) {
                    reply.accept("冲刺剩余：" + TickController.sprintRemaining() + " tick");
                }
            }
            case "rate" -> {
                if (parts.length < 3) { reply.accept("用法: /tick rate <1..10000>"); return; }
                int r;
                try { r = Integer.parseInt(parts[2]); }
                catch (NumberFormatException e) { reply.accept("速率无效: " + parts[2]); return; }
                if (!Main.setTickRate(r)) {
                    reply.accept("速率必须在 " + TickController.MIN_RATE + ".."
                        + TickController.MAX_RATE + " 之间");
                    return;
                }
                reply.accept("已将目标 tick 速率设为 " + r + "（周期 " + Main.tickPeriodMs() + " ms）");
            }
            case "stats" -> {
                // 非原版扩展：把 tick 抖动统计打到聊天栏/控制台，排查"帧率忽高忽低"用。
                com.CharunCore.server.TickStats.reportNow();
                reply.accept("已输出 tick 统计到控制台（p50/p95/max、超预算次数、热点子系统）");
            }
            case "freeze" -> {
                TickController.freeze();
                reply.accept("游戏已冻结");
            }
            case "unfreeze" -> {
                TickController.unfreeze();
                reply.accept("游戏已解冻");
            }
            case "step" -> {
                int n = 1;
                if (parts.length > 2) {
                    try { n = Integer.parseInt(parts[2]); }
                    catch (NumberFormatException e) { reply.accept("步数无效: " + parts[2]); return; }
                    if (n < 1) { reply.accept("步数必须 ≥ 1"); return; }
                }
                if (!TickController.step(n)) {
                    reply.accept("游戏未冻结，无法 step（先执行 /tick freeze）");
                    return;
                }
                reply.accept("已放行 " + n + " 个 tick");
            }
            case "sprint" -> {
                if (parts.length > 2 && parts[2].equalsIgnoreCase("stop")) {
                    TickController.stopSprint();
                    reply.accept("已停止冲刺");
                    return;
                }
                if (parts.length < 3) { reply.accept("用法: /tick sprint <tick 数> | sprint stop"); return; }
                long n;
                try { n = Long.parseLong(parts[2]); }
                catch (NumberFormatException e) { reply.accept("tick 数无效: " + parts[2]); return; }
                if (n < 1) { reply.accept("tick 数必须 ≥ 1"); return; }
                TickController.sprint(n);
                reply.accept("开始冲刺 " + n + " 个 tick（每次调度最多补跑 "
                    + TickController.SPRINT_BURST + " 个）");
            }
            default -> reply.accept(
                "用法: /tick [query|stats|rate <1..10000>|freeze|unfreeze|step [n]|sprint <n>|sprint stop]");
        }
    }

    // ───────────────────────── /worldborder ─────────────────────────
    //
    // 原版 `WorldBorderCommand`（权限等级 2）：
    //   /worldborder get
    //   /worldborder set <distance> [<time>]        distance ∈ [1, MAX_SIZE]，time 单位**秒**
    //   /worldborder add <distance> [<time>]        distance ∈ [-MAX_SIZE, MAX_SIZE]
    //   /worldborder center <x> <z>
    //   /worldborder damage amount <amount> | damage buffer <distance>
    //   /worldborder warning distance <blocks> | warning time <seconds>
    //
    // ★ `set` 的 `[<time>]` 是**过渡秒数**（0/缺省 = 立即）：立即用 `set_border_size`(0x58)，
    //   过渡用 `set_border_lerp_size`(0x57)，两者**不能混用**（混用客户端尺寸会跳）。
    private static void worldBorder(String[] parts, Consumer<String> reply) {
        final double MAX = WorldBorder.MAX_SIZE;
        if (parts.length < 2 || parts[1].equalsIgnoreCase("get")) {
            reply.accept("世界边界：宽 " + fmt(WorldBorder.size()) + " 格，中心 ("
                + fmt(WorldBorder.centerX()) + ", " + fmt(WorldBorder.centerZ()) + ")"
                + "；伤害 " + fmt(WorldBorder.damagePerBlock()) + "/格，缓冲 "
                + fmt(WorldBorder.safeZone()) + " 格"
                + "；警告 距离 " + WorldBorder.warningBlocks() + " 格 / 提前 "
                + WorldBorder.warningTime() + " 秒");
            return;
        }
        switch (parts[1].toLowerCase()) {
            case "set", "add" -> {
                boolean set = parts[1].equalsIgnoreCase("set");
                if (parts.length < 3) {
                    reply.accept("用法: /worldborder " + (set ? "set" : "add") + " <格数> [<过渡秒数>]");
                    return;
                }
                double arg;
                try { arg = Double.parseDouble(parts[2]); }
                catch (NumberFormatException e) { reply.accept("格数无效: " + parts[2]); return; }
                long timeSec = 0;
                if (parts.length > 3) {
                    try { timeSec = Long.parseLong(parts[3]); }
                    catch (NumberFormatException e) { reply.accept("过渡秒数无效: " + parts[3]); return; }
                    if (timeSec < 0) { reply.accept("过渡秒数必须 ≥ 0"); return; }
                }
                double oldSize = WorldBorder.size();
                double newSize = set ? arg : oldSize + arg;
                // 原版参数范围：set ∈ [1, MAX]，add ∈ [-MAX, MAX]；结果仍必须落在 (0, MAX]
                if (set && (arg < 1.0 || arg > MAX)) {
                    reply.accept("set 的格数必须在 1.." + fmt(MAX) + " 之间");
                    return;
                }
                if (!set && (arg < -MAX || arg > MAX)) {
                    reply.accept("add 的格数必须在 -" + fmt(MAX) + ".." + fmt(MAX) + " 之间");
                    return;
                }
                if (newSize <= 0.0 || newSize > MAX) {
                    reply.accept("结果尺寸必须在 (0, " + fmt(MAX) + "] 之间（当前 "
                        + fmt(oldSize) + "）");
                    return;
                }
                long lerpMs = timeSec * 1000L;
                WorldBorder.setSize(newSize, lerpMs);
                if (lerpMs > 0L) {
                    NetworkHandler.broadcastBorder(p -> p.sendBorderLerpSize(oldSize, newSize, lerpMs));
                } else {
                    NetworkHandler.broadcastBorder(p -> p.sendBorderSize(newSize));
                }
                reply.accept((set ? "已将世界边界设为 " : "已将世界边界增加 ") + fmt(newSize)
                    + " 格（原 " + fmt(oldSize) + "）"
                    + (lerpMs > 0L ? "，过渡 " + timeSec + " 秒" : ""));
            }
            case "center" -> {
                if (parts.length < 4) { reply.accept("用法: /worldborder center <x> <z>"); return; }
                double x, z;
                try { x = Double.parseDouble(parts[2]); z = Double.parseDouble(parts[3]); }
                catch (NumberFormatException e) { reply.accept("坐标无效"); return; }
                if (Math.abs(x) > MAX || Math.abs(z) > MAX) {
                    reply.accept("中心坐标必须在 ±" + fmt(MAX) + " 之内");
                    return;
                }
                WorldBorder.setCenter(x, z);
                NetworkHandler.broadcastBorder(p -> p.sendBorderCenter(x, z));
                reply.accept("已将世界边界中心设为 (" + fmt(x) + ", " + fmt(z) + ")");
            }
            case "damage" -> {
                if (parts.length < 4) {
                    reply.accept("用法: /worldborder damage amount <值> | damage buffer <格数>");
                    return;
                }
                double v;
                try { v = Double.parseDouble(parts[3]); }
                catch (NumberFormatException e) { reply.accept("数值无效: " + parts[3]); return; }
                if (v < 0) { reply.accept("数值必须 ≥ 0"); return; }
                if (parts[2].equalsIgnoreCase("amount")) {
                    WorldBorder.setDamagePerBlock(v);
                    reply.accept("已将边界伤害设为每格 " + fmt(v));
                } else if (parts[2].equalsIgnoreCase("buffer")) {
                    WorldBorder.setSafeZone(v);
                    reply.accept("已将边界伤害缓冲设为 " + fmt(v) + " 格");
                } else {
                    reply.accept("用法: /worldborder damage amount|buffer <值>");
                }
            }
            case "warning" -> {
                if (parts.length < 4) {
                    reply.accept("用法: /worldborder warning distance <格数> | warning time <秒>");
                    return;
                }
                int v;
                try { v = Integer.parseInt(parts[3]); }
                catch (NumberFormatException e) { reply.accept("数值无效: " + parts[3]); return; }
                if (v < 0) { reply.accept("数值必须 ≥ 0"); return; }
                if (parts[2].equalsIgnoreCase("distance")) {
                    WorldBorder.setWarningBlocks(v);
                    NetworkHandler.broadcastBorder(p -> p.sendBorderWarningBlocks(v));
                    reply.accept("已将边界警告距离设为 " + v + " 格");
                } else if (parts[2].equalsIgnoreCase("time")) {
                    WorldBorder.setWarningTime(v);
                    NetworkHandler.broadcastBorder(p -> p.sendBorderWarningTime(v));
                    reply.accept("已将边界警告时间设为 " + v + " 秒");
                } else {
                    reply.accept("用法: /worldborder warning distance|time <值>");
                }
            }
            default -> reply.accept("用法: /worldborder [get|set|add|center|damage|warning]");
        }
    }

    /** 边界数值回显：整数不带小数点，其余保留 3 位。 */
    private static String fmt(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return String.valueOf((long) v);
        return String.format(java.util.Locale.ROOT, "%.3f", v);
    }

    // ───────────────────────── /team ─────────────────────────
    //
    // 原版 `TeamCommand`（权限等级 2）：
    //   /team add <team> [<displayName>]
    //   /team remove <team>
    //   /team empty <team>
    //   /team join <team> [<members>]
    //   /team leave <members>
    //   /team list [<team>]
    //   /team modify <team> <option> <value>
    //     option ∈ displayName | color | friendlyFire | seeFriendlyInvisibles |
    //              nametagVisibility | deathMessageVisibility | collisionRule | prefix | suffix
    // ★ 队伍名上限 16 字符（原版 `PlayerTeam` 的 `MAX_NAME_LENGTH`）。
    // ★★ `options` 只有 2 位（friendlyFire / seeFriendlyInvisibles），
    //    nametag/collision/color 都是**独立字段**，别把它们塞进位掩码。
    private static final int TEAM_NAME_MAX = 16;

    private static void team(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 2) {
            reply.accept("用法: /team add|remove|empty|join|leave|list|modify ...");
            return;
        }
        switch (parts[1].toLowerCase()) {
            case "add" -> {
                if (parts.length < 3) { reply.accept("用法: /team add <队伍> [显示名]"); return; }
                String name = parts[2];
                if (name.length() > TEAM_NAME_MAX) {
                    reply.accept("队伍名不能超过 " + TEAM_NAME_MAX + " 个字符");
                    return;
                }
                String disp = parts.length > 3 ? joinFrom(parts, 3) : name;
                TeamManager.Team t = TeamManager.create(name, disp);
                if (t == null) { reply.accept("队伍已存在或名字非法: " + name); return; }
                NetworkHandler.broadcastTeamPacket(name, NetworkHandler.TEAM_ADD, t, t.members);
                reply.accept("已创建队伍 " + name);
            }
            case "remove" -> {
                if (parts.length < 3) { reply.accept("用法: /team remove <队伍>"); return; }
                TeamManager.Team t = TeamManager.get(parts[2]);
                if (t == null) { reply.accept("没有这个队伍: " + parts[2]); return; }
                TeamManager.remove(parts[2]);
                NetworkHandler.broadcastTeamPacket(parts[2], NetworkHandler.TEAM_REMOVE, null, null);
                reply.accept("已移除队伍 " + parts[2]);
            }
            case "empty" -> {
                if (parts.length < 3) { reply.accept("用法: /team empty <队伍>"); return; }
                TeamManager.Team t = TeamManager.get(parts[2]);
                if (t == null) { reply.accept("没有这个队伍: " + parts[2]); return; }
                List<String> gone = new ArrayList<>(t.members);
                int n = TeamManager.clear(parts[2]);
                NetworkHandler.broadcastTeamPacket(parts[2], NetworkHandler.TEAM_LEAVE, null, gone);
                reply.accept("已清空队伍 " + parts[2] + "（" + n + " 名成员）");
            }
            case "join" -> {
                if (parts.length < 3) { reply.accept("用法: /team join <队伍> [<成员>]"); return; }
                TeamManager.Team t = TeamManager.get(parts[2]);
                if (t == null) { reply.accept("没有这个队伍: " + parts[2]); return; }
                // 原版：省略 <members> 时 = 执行者自己
                List<NetworkHandler> targets = parts.length > 3
                    ? EntitySelector.resolvePlayers(parts[3], player)
                    : (player != null ? List.of(player) : List.<NetworkHandler>of());
                if (targets.isEmpty()) { reply.accept("无匹配成员: "
                    + (parts.length > 3 ? parts[3] : "(控制台必须指定成员)")); return; }
                List<String> joined = new ArrayList<>();
                for (NetworkHandler p : targets) {
                    TeamManager.Team old = TeamManager.teamOf(p.username);
                    if (old != null && old != t) {
                        old.members.remove(p.username);
                        NetworkHandler.broadcastTeamPacket(old.name, NetworkHandler.TEAM_LEAVE,
                            null, List.of(p.username));
                    }
                    TeamManager.join(parts[2], p.username);
                    joined.add(p.username);
                }
                NetworkHandler.broadcastTeamPacket(parts[2], NetworkHandler.TEAM_JOIN, null, joined);
                reply.accept("已将 " + joined.size() + " 名玩家加入队伍 " + parts[2]);
            }
            case "leave" -> {
                if (parts.length < 3) { reply.accept("用法: /team leave <成员>"); return; }
                List<NetworkHandler> targets = EntitySelector.resolvePlayers(parts[2], player);
                if (targets.isEmpty()) { reply.accept("无匹配成员: " + parts[2]); return; }
                int n = 0;
                for (NetworkHandler p : targets) {
                    TeamManager.Team old = TeamManager.leave(p.username);
                    if (old != null) {
                        NetworkHandler.broadcastTeamPacket(old.name, NetworkHandler.TEAM_LEAVE,
                            null, List.of(p.username));
                        n++;
                    }
                }
                reply.accept("已让 " + n + " 名玩家离开队伍");
            }
            case "list" -> {
                if (parts.length > 2) {
                    TeamManager.Team t = TeamManager.get(parts[2]);
                    if (t == null) { reply.accept("没有这个队伍: " + parts[2]); return; }
                    reply.accept("队伍 " + t.name + "（" + t.displayName + "）：颜色 " + t.color
                        + "，友伤 " + (t.friendlyFire ? "开" : "关")
                        + "，成员 " + t.members.size() + " 人");
                    reply.accept("  成员: " + String.join(", ", t.members));
                    return;
                }
                if (TeamManager.all().isEmpty()) { reply.accept("当前没有任何队伍"); return; }
                reply.accept("共有 " + TeamManager.all().size() + " 个队伍：");
                for (TeamManager.Team t : TeamManager.all()) {
                    reply.accept("  " + t.name + " —— " + t.displayName + "，颜色 " + t.color
                        + "，友伤 " + (t.friendlyFire ? "开" : "关")
                        + "，成员 " + t.members.size() + " 人");
                }
            }
            case "modify" -> modifyTeam(parts, reply);
            default -> reply.accept("用法: /team add|remove|empty|join|leave|list|modify ...");
        }
    }

    private static void modifyTeam(String[] parts, Consumer<String> reply) {
        if (parts.length < 5) {
            reply.accept("用法: /team modify <队伍> <选项> <值>");
            return;
        }
        TeamManager.Team t = TeamManager.get(parts[2]);
        if (t == null) { reply.accept("没有这个队伍: " + parts[2]); return; }
        String opt = parts[3].toLowerCase();
        String val = joinFrom(parts, 4);
        switch (opt) {
            case "displayname" -> t.displayName = val;
            case "prefix" -> t.prefix = val;
            case "suffix" -> t.suffix = val;
            case "color" -> {
                if (TeamManager.indexOf(TeamManager.COLORS, val, -1) < 0) {
                    reply.accept("未知颜色: " + val);
                    return;
                }
                t.color = val.toLowerCase();
            }
            case "friendlyfire" -> {
                Boolean b = parseBool(val);
                if (b == null) { reply.accept("friendlyFire 只能是 true/false"); return; }
                t.friendlyFire = b;
            }
            case "seefriendlyinvisibles" -> {
                Boolean b = parseBool(val);
                if (b == null) { reply.accept("seeFriendlyInvisibles 只能是 true/false"); return; }
                t.seeFriendlyInvisibles = b;
            }
            case "nametagvisibility" -> {
                if (TeamManager.indexOf(TeamManager.VISIBILITY, val, -1) < 0) {
                    reply.accept("nametagVisibility 只能是 " + String.join("/", TeamManager.VISIBILITY));
                    return;
                }
                t.nametagVisibility = val.toLowerCase();
            }
            case "deathmessagevisibility" -> {
                if (TeamManager.indexOf(TeamManager.VISIBILITY, val, -1) < 0) {
                    reply.accept("deathMessageVisibility 只能是 " + String.join("/", TeamManager.VISIBILITY));
                    return;
                }
                t.deathMessageVisibility = val.toLowerCase();
            }
            case "collisionrule" -> {
                if (TeamManager.indexOf(TeamManager.COLLISION, val, -1) < 0) {
                    reply.accept("collisionRule 只能是 " + String.join("/", TeamManager.COLLISION));
                    return;
                }
                t.collisionRule = val.toLowerCase();
            }
            default -> {
                reply.accept("未知选项: " + opt + "（displayName/color/friendlyFire/"
                    + "seeFriendlyInvisibles/nametagVisibility/deathMessageVisibility/"
                    + "collisionRule/prefix/suffix）");
                return;
            }
        }
        NetworkHandler.broadcastTeamPacket(t.name, NetworkHandler.TEAM_CHANGE, t, null);
        reply.accept("已将队伍 " + t.name + " 的 " + opt + " 设为 " + val);
    }

    private static Boolean parseBool(String v) {
        if (v.equalsIgnoreCase("true")) return Boolean.TRUE;
        if (v.equalsIgnoreCase("false")) return Boolean.FALSE;
        return null;
    }

    // ───────────────────────── /attribute ─────────────────────────
    //
    // 原版 `AttributeCommand`（权限等级 **2**，`ee.d` = LEVEL_GAMEMASTERS）：
    //   /attribute <target> <attribute> get [<scale>]
    //   /attribute <target> <attribute> base set <value>
    //   /attribute <target> <attribute> base get [<scale>]
    //   /attribute <target> <attribute> base reset
    //   /attribute <target> <attribute> modifier add <id> <value> <operation>
    //   /attribute <target> <attribute> modifier remove <id>
    //   /attribute <target> <attribute> modifier value get <id> [<scale>]
    //
    // ★★★ 属性名与 id **必须查 `block/vanilla_attributes.txt`**（原版注册表真值）。
    //   旧 `sendAttributesUpdate` 手写 id 表把 `movement_speed` 记成 20，实际 20 是
    //   `mining_efficiency`、22 才是 `movement_speed`（#105）。
    // ★ 1.21 起修饰符只有 `ResourceLocation` id，**没有独立名字**（`ciq` = id + amount + Operation）。
    // ★ `<scale>` 只影响命令返回值（原版 `(int)(value * scale)`），这里只做回显。
    private static void attribute(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 4) {
            reply.accept("用法: /attribute <目标> <属性> get|base|modifier ...");
            return;
        }
        List<NetworkHandler> targets = EntitySelector.resolvePlayers(parts[1], player);
        if (targets.isEmpty()) { reply.accept("无匹配目标: " + parts[1]); return; }
        AttributeRegistry.Def def = AttributeRegistry.byName(parts[2]);
        if (def == null) {
            reply.accept("未知属性: " + parts[2] + "（可用 /attribute 列表见 block/vanilla_attributes.txt）");
            return;
        }
        String attr = def.name;
        String sub = parts[3].toLowerCase();

        if (sub.equals("get")) {
            double scale = parts.length > 4 ? parseScale(parts[4], reply) : 1.0;
            if (Double.isNaN(scale)) return;
            for (NetworkHandler t : targets) {
                double v = t.attributeTotal(attr);
                reply.accept(t.username + " 的 " + attr + " = " + fmt(v)
                    + (scale != 1.0 ? "（×" + fmt(scale) + " = " + fmt(v * scale) + "）" : ""));
            }
            return;
        }

        if (sub.equals("base")) {
            if (parts.length < 5) { reply.accept("用法: /attribute <目标> <属性> base set|get|reset ..."); return; }
            String op = parts[4].toLowerCase();
            switch (op) {
                case "set" -> {
                    if (parts.length < 6) { reply.accept("用法: /attribute <目标> <属性> base set <值>"); return; }
                    double v = parseDouble(parts[5], reply);
                    if (Double.isNaN(v)) return;
                    for (NetworkHandler t : targets) {
                        double stored = t.data.attributes.setBase(attr, v);
                        t.sendAttributesSync();
                        reply.accept(t.username + " 的 " + attr + " 基础值已设为 " + fmt(stored)
                            + (stored != v ? "（原版钳位，输入 " + fmt(v) + "）" : ""));
                    }
                }
                case "get" -> {
                    double scale = parts.length > 5 ? parseScale(parts[5], reply) : 1.0;
                    if (Double.isNaN(scale)) return;
                    for (NetworkHandler t : targets) {
                        double v = t.data.attributes.base(attr, t.attributeComputedBase(attr));
                        reply.accept(t.username + " 的 " + attr + " 基础值 = " + fmt(v)
                            + (scale != 1.0 ? "（×" + fmt(scale) + " = " + fmt(v * scale) + "）" : ""));
                    }
                }
                case "reset" -> {
                    for (NetworkHandler t : targets) {
                        boolean had = t.data.attributes.resetBase(attr);
                        t.sendAttributesSync();
                        reply.accept(t.username + " 的 " + attr + " 基础值已重置"
                            + (had ? "" : "（本来就没有覆盖）"));
                    }
                }
                default -> reply.accept("用法: /attribute <目标> <属性> base set|get|reset ...");
            }
            return;
        }

        if (sub.equals("modifier")) {
            if (parts.length < 5) { reply.accept("用法: /attribute <目标> <属性> modifier add|remove|value ..."); return; }
            String op = parts[4].toLowerCase();
            switch (op) {
                case "add" -> {
                    if (parts.length < 8) {
                        reply.accept("用法: /attribute <目标> <属性> modifier add <id> <值> "
                            + "add_value|add_multiplied_base|add_multiplied_total");
                        return;
                    }
                    String id = normalizeModifierId(parts[5]);
                    double v = parseDouble(parts[6], reply);
                    if (Double.isNaN(v)) return;
                    int operation = PlayerAttributes.parseOp(parts[7]);
                    if (operation < 0) {
                        reply.accept("未知 operation: " + parts[7]
                            + "（add_value / add_multiplied_base / add_multiplied_total）");
                        return;
                    }
                    for (NetworkHandler t : targets) {
                        if (!t.data.attributes.addModifier(attr, id, v, operation)) {
                            reply.accept(t.username + " 的 " + attr + " 上已存在修饰符 " + id);
                            continue;
                        }
                        t.sendAttributesSync();
                        reply.accept("已给 " + t.username + " 的 " + attr + " 添加修饰符 " + id
                            + "（" + fmt(v) + " " + PlayerAttributes.opName(operation) + "）");
                    }
                }
                case "remove" -> {
                    if (parts.length < 6) { reply.accept("用法: /attribute <目标> <属性> modifier remove <id>"); return; }
                    String id = normalizeModifierId(parts[5]);
                    for (NetworkHandler t : targets) {
                        if (!t.data.attributes.removeModifier(attr, id)) {
                            reply.accept(t.username + " 的 " + attr + " 上没有修饰符 " + id);
                            continue;
                        }
                        t.sendAttributesSync();
                        reply.accept("已从 " + t.username + " 的 " + attr + " 移除修饰符 " + id);
                    }
                }
                case "value" -> {
                    if (parts.length < 7 || !parts[5].equalsIgnoreCase("get")) {
                        reply.accept("用法: /attribute <目标> <属性> modifier value get <id> [<scale>]");
                        return;
                    }
                    String id = normalizeModifierId(parts[6]);
                    double scale = parts.length > 7 ? parseScale(parts[7], reply) : 1.0;
                    if (Double.isNaN(scale)) return;
                    for (NetworkHandler t : targets) {
                        double v = t.data.attributes.modifierValue(attr, id);
                        if (Double.isNaN(v)) {
                            reply.accept(t.username + " 的 " + attr + " 上没有修饰符 " + id);
                            continue;
                        }
                        reply.accept(t.username + " 的 " + attr + " 修饰符 " + id + " = " + fmt(v)
                            + (scale != 1.0 ? "（×" + fmt(scale) + " = " + fmt(v * scale) + "）" : ""));
                    }
                }
                default -> reply.accept("用法: /attribute <目标> <属性> modifier add|remove|value ...");
            }
            return;
        }

        reply.accept("用法: /attribute <目标> <属性> get|base|modifier ...");
    }

    /** 修饰符 id 规范化：缺命名空间补 `minecraft:`（原版 `ResourceLocation.parse` 同义）。 */
    private static String normalizeModifierId(String raw) {
        String n = raw.trim();
        return n.indexOf(':') >= 0 ? n : "minecraft:" + n;
    }

    private static double parseDouble(String s, Consumer<String> reply) {
        try {
            double v = Double.parseDouble(s);
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                reply.accept("数值必须有限: " + s);
                return Double.NaN;
            }
            return v;
        } catch (NumberFormatException e) {
            reply.accept("数值无效: " + s);
            return Double.NaN;
        }
    }

    private static double parseScale(String s, Consumer<String> reply) {
        double v = parseDouble(s, reply);
        return Double.isNaN(v) ? Double.NaN : v;
    }

    // ───────────────────────── /bossbar ─────────────────────────
    //
    // 原版 `BossBarCommands`（权限等级 **2**，`ee.d` = LEVEL_GAMEMASTERS）：
    //   /bossbar add <id> <name>
    //   /bossbar remove <id>
    //   /bossbar list
    //   /bossbar set <id> name <name> | color <c> | style <s> | value <n> | max <n>
    //                   | visible <bool> | players [<targets>]
    //   /bossbar get <id> value | max | visible | players
    //
    // ★★★ 三条"值未变就报错"的约束（`aog` 里 `bar.c()==n` / `bar.d()==n` / `bar.g()==b` 直接 throw）：
    //   `set value` / `set max` / `set visible` 传入与当前相同的值时**必须报错**，不是静默成功。
    // ★★ 默认色 **WHITE(6)**、默认 value **0**、默认 max **100**（新建血条是空的）。
    // ★ `set value` **不钳到 max**（原版也不钳），只把 progress 比例 clamp 到 [0,1]。
    private static void bossbar(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 2) {
            reply.accept("用法: /bossbar add|remove|list|set|get ...");
            return;
        }
        switch (parts[1].toLowerCase()) {
            case "add" -> {
                if (parts.length < 4) { reply.accept("用法: /bossbar add <id> <名称>"); return; }
                String name = joinFrom(parts, 3);
                BossBarManager.Bar b = BossBarManager.add(parts[2], name);
                if (b == null) { reply.accept("已存在同名血条: " + BossBarManager.normalizeId(parts[2])); return; }
                reply.accept("已创建血条 " + b.id + "（默认色 white、样式 progress、value 0 / max 100）");
            }
            case "remove" -> {
                if (parts.length < 3) { reply.accept("用法: /bossbar remove <id>"); return; }
                if (!BossBarManager.remove(parts[2])) {
                    reply.accept("没有这个血条: " + BossBarManager.normalizeId(parts[2]));
                    return;
                }
                reply.accept("已移除血条 " + BossBarManager.normalizeId(parts[2]));
            }
            case "list" -> {
                if (BossBarManager.size() == 0) { reply.accept("当前没有任何血条"); return; }
                reply.accept("共有 " + BossBarManager.size() + " 条血条：");
                for (BossBarManager.Bar b : BossBarManager.all()) {
                    reply.accept("  " + b.id + " —— " + b.name + "（" + b.value + "/" + b.max
                        + "，" + NetworkHandler.BOSS_COLORS[b.color] + "/"
                        + NetworkHandler.BOSS_OVERLAYS[b.overlay]
                        + "，" + (b.visible ? "显示" : "隐藏")
                        + "，" + b.players.size() + " 名观众）");
                }
            }
            case "set" -> bossbarSet(parts, reply);
            case "get" -> bossbarGet(parts, reply);
            default -> reply.accept("用法: /bossbar add|remove|list|set|get ...");
        }
    }

    private static void bossbarSet(String[] parts, Consumer<String> reply) {
        // ★ 最少 4 个 token：`/bossbar set <id> players`（省略 targets = 清空观众，原版合法）。
        //   第一版写成 `< 5` ⇒ `players` 无参形态被误判成"用法错误"，观众清不掉。
        if (parts.length < 4) {
            reply.accept("用法: /bossbar set <id> name|color|style|value|max|visible|players ...");
            return;
        }
        BossBarManager.Bar b = BossBarManager.get(parts[2]);
        if (b == null) { reply.accept("没有这个血条: " + BossBarManager.normalizeId(parts[2])); return; }
        String what = parts[3].toLowerCase();
        if (!what.equals("players") && parts.length < 5) {
            reply.accept("用法: /bossbar set <id> " + what + " <值>");
            return;
        }
        switch (what) {
            case "name" -> {
                String v = joinFrom(parts, 4);
                BossBarManager.setName(b, v);
                reply.accept("已将血条 " + b.id + " 的名称设为 " + v);
            }
            case "color" -> {
                String v = parts[4].toLowerCase();
                int idx = indexOfName(NetworkHandler.BOSS_COLORS, v);
                if (idx < 0) {
                    reply.accept("未知颜色: " + parts[4] + "（" 
                        + String.join("/", NetworkHandler.BOSS_COLORS) + "）");
                    return;
                }
                BossBarManager.setColor(b, idx);
                reply.accept("已将血条 " + b.id + " 的颜色设为 " + v);
            }
            case "style" -> {
                String v = parts[4].toLowerCase();
                int idx = indexOfName(NetworkHandler.BOSS_OVERLAYS, v);
                if (idx < 0) {
                    reply.accept("未知样式: " + parts[4] + "（"
                        + String.join("/", NetworkHandler.BOSS_OVERLAYS) + "）");
                    return;
                }
                BossBarManager.setOverlay(b, idx);
                reply.accept("已将血条 " + b.id + " 的样式设为 " + v);
            }
            case "value" -> {
                int v;
                try { v = Integer.parseInt(parts[4]); }
                catch (NumberFormatException e) { reply.accept("数值无效: " + parts[4]); return; }
                if (v < 0) { reply.accept("value 必须 ≥ 0（原版 integer(0)）"); return; }
                // ★★★ 原版：值未变直接报错
                if (b.value == v) { reply.accept("血条 " + b.id + " 的 value 已经是 " + v); return; }
                BossBarManager.setValue(b, v);
                reply.accept("已将血条 " + b.id + " 的 value 设为 " + v
                    + "（进度 " + fmt(b.progress() * 100.0) + "%）");
            }
            case "max" -> {
                int v;
                try { v = Integer.parseInt(parts[4]); }
                catch (NumberFormatException e) { reply.accept("数值无效: " + parts[4]); return; }
                if (v < 1) { reply.accept("max 必须 ≥ 1（原版 integer(1)）"); return; }
                if (b.max == v) { reply.accept("血条 " + b.id + " 的 max 已经是 " + v); return; }
                BossBarManager.setMax(b, v);
                reply.accept("已将血条 " + b.id + " 的 max 设为 " + v);
            }
            case "visible" -> {
                Boolean v = parseBool(parts[4]);
                if (v == null) { reply.accept("visible 只能是 true/false"); return; }
                if (b.visible == v) {
                    reply.accept("血条 " + b.id + " 已经是" + (v ? "显示" : "隐藏") + "状态");
                    return;
                }
                BossBarManager.setVisible(b, v);
                reply.accept("血条 " + b.id + " 已" + (v ? "显示" : "隐藏"));
            }
            case "players" -> {
                // 省略 <targets> ⇒ 空集合（原版 `Collections.emptyList()`）
                java.util.Set<java.util.UUID> targets = new java.util.LinkedHashSet<>();
                if (parts.length > 4) {
                    List<NetworkHandler> ps = EntitySelector.resolvePlayers(parts[4], null);
                    if (ps.isEmpty()) { reply.accept("无匹配目标: " + parts[4]); return; }
                    for (NetworkHandler p : ps) targets.add(p.uuid);
                }
                BossBarManager.setPlayers(b, targets);
                reply.accept("已将血条 " + b.id + " 的观众设为 " + targets.size() + " 人");
            }
            default -> reply.accept("用法: /bossbar set <id> name|color|style|value|max|visible|players ...");
        }
    }

    private static void bossbarGet(String[] parts, Consumer<String> reply) {
        if (parts.length < 4) { reply.accept("用法: /bossbar get <id> value|max|visible|players"); return; }
        BossBarManager.Bar b = BossBarManager.get(parts[2]);
        if (b == null) { reply.accept("没有这个血条: " + BossBarManager.normalizeId(parts[2])); return; }
        switch (parts[3].toLowerCase()) {
            case "value" -> reply.accept("血条 " + b.id + " 的 value = " + b.value);
            case "max" -> reply.accept("血条 " + b.id + " 的 max = " + b.max);
            case "visible" -> reply.accept("血条 " + b.id + (b.visible ? " 是显示的" : " 是隐藏的"));
            case "players" -> {
                if (b.players.isEmpty()) { reply.accept("血条 " + b.id + " 没有观众"); return; }
                List<String> names = new ArrayList<>();
                for (java.util.UUID u : b.players) {
                    NetworkHandler p = NetworkHandler.players.get(u);
                    names.add(p != null ? p.username : u.toString());
                }
                reply.accept("血条 " + b.id + " 的观众（" + names.size() + "）：" + String.join(", ", names));
            }
            default -> reply.accept("用法: /bossbar get <id> value|max|visible|players");
        }
    }

    /** 在字符串数组里找下标（忽略大小写）；找不到返回 -1。 */
    private static int indexOfName(String[] arr, String v) {
        for (int i = 0; i < arr.length; i++) if (arr[i].equalsIgnoreCase(v)) return i;
        return -1;
    }

    // ───────────────────────── /recipe ─────────────────────────
    //
    // 原版 `RecipeCommand`（`aqc`，权限等级 **2**，`ee.d` = LEVEL_GAMEMASTERS）：
    //   /recipe give <targets> <recipe>     /recipe give <targets> *
    //   /recipe take <targets> <recipe>     /recipe take <targets> *
    //
    // ★★★ 原版在**实际变动条数为 0** 时抛 `commands.recipe.give.failed` /
    //   `commands.recipe.take.failed`（`aqc.a/b` 里 `if (n == 0) throw`）—— 必须报错，不是静默成功。
    // ★★ 本项目的配方没有原版那种 ResourceLocation（`recipes.json` 是整数 key），但配方书
    //   展示条目已按**产物物品去重** ⇒ 用 `minecraft:<产物名>` 当配方 id（1:1、可读）。
    // ★ `*` = 全部**合成**配方（站台配方不参与按玩家的解锁状态）。
    private static void recipe(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 4) {
            reply.accept("用法: /recipe give|take <目标> <配方|*>");
            return;
        }
        String op = parts[1].toLowerCase();
        if (!op.equals("give") && !op.equals("take")) {
            reply.accept("用法: /recipe give|take <目标> <配方|*>");
            return;
        }
        List<NetworkHandler> targets = EntitySelector.resolvePlayers(parts[2], player);
        if (targets.isEmpty()) { reply.accept("无匹配目标: " + parts[2]); return; }

        java.util.List<Integer> ids;
        String label;
        if ("*".equals(parts[3])) {
            ids = NetworkHandler.allCraftingDisplayIds();
            label = "*（全部 " + ids.size() + " 条合成配方）";
        } else {
            int d = NetworkHandler.displayIdForRecipeResult(parts[3]);
            if (d < 0) {
                reply.accept("未知配方: " + parts[3]
                    + "（本项目用 `minecraft:<产物物品名>` 作配方 id，例如 minecraft:oak_planks）");
                return;
            }
            ids = java.util.List.of(d);
            label = NetworkHandler.recipeIdOf(d);
        }
        if (ids.isEmpty()) { reply.accept("配方书里没有任何合成配方"); return; }

        int total = 0;
        for (NetworkHandler t : targets) {
            total += op.equals("give") ? t.giveRecipes(ids) : t.takeRecipes(ids);
        }
        if (total == 0) {
            // ★ 原版 `aqc` 的行为：0 条变动 = 失败
            reply.accept("没有" + (op.equals("give") ? "解锁" : "收回") + "任何配方"
                + "（" + label + " 对 " + targets.size() + " 名玩家而言"
                + (op.equals("give") ? "已全部解锁" : "本来就没解锁") + "）");
            return;
        }
        reply.accept("已为 " + targets.size() + " 名玩家" + (op.equals("give") ? "解锁 " : "收回 ")
            + total + " 条配方（" + label + "）");
    }

    // ───────────────────────── /ride ─────────────────────────
    //
    // 原版 `RideCommand`（`aqf`，权限等级 **2**，`ee.d` = LEVEL_GAMEMASTERS）：
    //   /ride <target> mount <vehicle>
    //   /ride <target> dismount
    //
    // 五类错误（`aqf` 的异常类型 → 中文）：
    //   already_riding       目标已经在骑
    //   cant_ride_players    载具是**玩家**
    //   loop                 载具就是目标自己
    //   wrong_dimension      维度不同
    //   mount.failure.generic 载具类型不支持 / 已被占用
    //
    // ★ `wrong_dimension` 可查：实体有 `dim` 字段、玩家有 `currentDim`。
    // ★ `mount` 的语义是「把 target 放到 vehicle 的乘客位上」⇒ 写的是 **vehicle 的**
    //   `passengerEid`（不是 target 的），玩家用 `eid`、实体用 `id`。
    // ★ target 支持**玩家名/@p/@a/@s** 与 **@e** 实体（生物骑矿车）；vehicle 只认 `@e` 实体。
    private static void ride(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 3) {
            reply.accept("用法: /ride <目标> mount <载具> | /ride <目标> dismount");
            return;
        }
        String targetToken = parts[1];
        String op = parts[2].toLowerCase();

        // ── 解析 target：先玩家，再实体 ──
        List<NetworkHandler> players = EntitySelector.resolvePlayers(targetToken, player);
        NetworkHandler targetPlayer = players.isEmpty() ? null : players.get(0);
        com.CharunCore.server.world.entity.Entity targetEntity = null;
        if (targetPlayer == null) {
            List<com.CharunCore.server.world.entity.Entity> ents =
                EntitySelector.resolveEntities(targetToken, player);
            if (ents.isEmpty()) { reply.accept("无匹配目标: " + targetToken); return; }
            targetEntity = ents.get(0);
        }
        String targetName = targetPlayer != null ? targetPlayer.username
            : EntitySelector.entityType(targetEntity);

        if (op.equals("dismount")) {
            if (targetPlayer != null) {
                if (targetPlayer.vehicleEntity() == null) {
                    reply.accept(targetName + " 没有骑任何东西（原版 not_riding）");
                    return;
                }
                com.CharunCore.server.world.entity.Entity veh = targetPlayer.vehicleEntity();
                targetPlayer.dismountNow();
                reply.accept("已让 " + targetName + " 从 " + EntitySelector.entityType(veh) + " 上下来");
                return;
            }
            // 实体目标：找它当前坐的载具（扫所有实体看 passengerEid）
            com.CharunCore.server.world.entity.Entity seat = findVehicleOf(targetEntity);
            if (seat == null) {
                reply.accept(targetName + " 没有骑任何东西（原版 not_riding）");
                return;
            }
            clearPassenger(seat);
            NetworkHandler.broadcastSetPassengers(seat.id, new int[0]);
            reply.accept("已让 " + targetName + " 从 " + EntitySelector.entityType(seat) + " 上下来");
            return;
        }

        if (!op.equals("mount")) {
            reply.accept("用法: /ride <目标> mount <载具> | /ride <目标> dismount");
            return;
        }
        if (parts.length < 4) {
            reply.accept("用法: /ride <目标> mount <载具>");
            return;
        }
        String vehicleToken = parts[3];

        // ── 载具是玩家 ⇒ cant_ride_players ──
        if (!EntitySelector.resolvePlayers(vehicleToken, null).isEmpty()) {
            reply.accept("不能把玩家当载具（原版 cant_ride_players）");
            return;
        }
        List<com.CharunCore.server.world.entity.Entity> vehs =
            EntitySelector.resolveEntities(vehicleToken, player);
        if (vehs.isEmpty()) { reply.accept("无匹配载具: " + vehicleToken); return; }
        com.CharunCore.server.world.entity.Entity vehicle = vehs.get(0);

        // ── loop：载具就是目标自己 ──
        if (targetEntity != null && vehicle == targetEntity) {
            reply.accept("载具不能是目标自己（原版 loop）");
            return;
        }

        // ── wrong_dimension：目标与载具必须在同一维度 ──
        com.CharunCore.server.world.DimensionType targetDim = targetPlayer != null
            ? targetPlayer.currentDim : targetEntity.dim;
        if (targetDim != vehicle.dim) {
            reply.accept("目标与载具不在同一维度（原版 wrong_dimension）");
            return;
        }

        if (targetPlayer != null) {
            if (targetPlayer.vehicleEntity() != null) {
                reply.accept(targetName + " 已经在骑 "
                    + EntitySelector.entityType(targetPlayer.vehicleEntity())
                    + "（原版 already_riding）");
                return;
            }
            if (!targetPlayer.mountOn(vehicle)) {
                reply.accept("骑不上去：该载具类型不支持或已被占用（原版 mount.failure.generic）");
                return;
            }
            reply.accept("已让 " + targetName + " 骑上 " + EntitySelector.entityType(vehicle));
            return;
        }

        // ── 实体目标（生物骑矿车/船）──
        if (!setPassenger(vehicle, targetEntity.id)) {
            reply.accept("骑不上去：该载具类型不支持或已被占用（原版 mount.failure.generic）");
            return;
        }
        NetworkHandler.broadcastSetPassengers(vehicle.id, new int[]{ targetEntity.id });
        reply.accept("已让 " + targetName + " 骑上 " + EntitySelector.entityType(vehicle));
    }

    /** 把 `passengerId` 放到载具的乘客位上；不支持/已占用返回 false。 */
    private static boolean setPassenger(com.CharunCore.server.world.entity.Entity vehicle, int passengerId) {
        if (vehicle instanceof com.CharunCore.server.world.entity.MinecartEntity cart) {
            if (cart.passengerEid >= 0) return false;
            cart.passengerEid = passengerId;
            return true;
        }
        if (vehicle instanceof com.CharunCore.server.world.entity.BoatEntity boat) {
            if (boat.passengerEid >= 0) return false;
            boat.passengerEid = passengerId;
            return true;
        }
        if (vehicle instanceof com.CharunCore.server.world.entity.MobEntity mob) {
            if (mob.passengerEid >= 0) return false;
            mob.passengerEid = passengerId;
            return true;
        }
        return false;
    }

    /** 清掉载具的乘客位（三种可骑实体各自的字段）。 */
    private static void clearPassenger(com.CharunCore.server.world.entity.Entity vehicle) {
        if (vehicle instanceof com.CharunCore.server.world.entity.MinecartEntity cart) cart.passengerEid = -1;
        else if (vehicle instanceof com.CharunCore.server.world.entity.BoatEntity boat) boat.passengerEid = -1;
        else if (vehicle instanceof com.CharunCore.server.world.entity.MobEntity mob) mob.passengerEid = -1;
    }

    /** 反查某实体当前坐着的载具（扫所有实体看 `passengerEid`）；没有返回 null。 */
    private static com.CharunCore.server.world.entity.Entity findVehicleOf(
            com.CharunCore.server.world.entity.Entity rider) {
        if (rider == null) return null;
        for (com.CharunCore.server.world.entity.Entity e
                : com.CharunCore.server.world.entity.EntityManager.getAllEntities()) {
            int pid = passengerOf(e);
            if (pid == rider.id) return e;
        }
        return null;
    }

    private static int passengerOf(com.CharunCore.server.world.entity.Entity e) {
        if (e instanceof com.CharunCore.server.world.entity.MinecartEntity cart) return cart.passengerEid;
        if (e instanceof com.CharunCore.server.world.entity.BoatEntity boat) return boat.passengerEid;
        if (e instanceof com.CharunCore.server.world.entity.MobEntity mob) return mob.passengerEid;
        return -1;
    }

    private static int[] parseInts(String s, int n) {
        int[] out = new int[n];
        String[] toks = s.split("\\s+");
        for (int i = 0; i < n; i++) {
            try { out[i] = Integer.parseInt(toks[i]); } catch (Exception ignored) { out[i] = 10; }
        }
        return out;
    }

    /** /playsound <音效> [<来源>] <目标> [<坐标> <音量> <音调>] */
    private static void playsound(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 3) { reply.accept("用法: /playsound <音效> [来源] <目标> [坐标 音量 音调]"); return; }
        String sound = parts[1];
        if (!sound.contains(":")) sound = "minecraft:" + sound;
        int i = 2;
        String source = "master";
        if (i < parts.length && !parts[i].startsWith("@")
            && NetworkHandler.player(parts[i]) == null) { source = parts[i]; i++; }
        if (i >= parts.length) { reply.accept("缺少目标"); return; }
        List<NetworkHandler> targets = EntitySelector.resolvePlayers(parts[i], player);
        if (targets.isEmpty()) { reply.accept("无匹配目标: " + parts[i]); return; }
        i++;
        double px = player != null ? player.x : 0;
        double py = player != null ? player.y : 64;
        double pz = player != null ? player.z : 0;
        float vol = 1.0f, pitch = 1.0f;
        try {
            if (i + 5 < parts.length) {
                px = Double.parseDouble(parts[i]); py = Double.parseDouble(parts[i + 1]);
                pz = Double.parseDouble(parts[i + 2]);
                vol = Float.parseFloat(parts[i + 3]); pitch = Float.parseFloat(parts[i + 4]);
            }
        } catch (NumberFormatException e) { reply.accept("坐标/音量/音调无效"); return; }
        for (NetworkHandler p : targets) p.sendSoundAt(sound, px, py, pz, vol, pitch);
        reply.accept("已向 " + targets.size() + " 名玩家播放 " + sound + " (来源 " + source + ")");
    }

    /** /particle <名称> [<x y z> [<dx dy dz> <速度> <数量> [normal|force] [目标]]] */
    private static void particleCmd(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 2) { reply.accept("用法: /particle <名称> [x y z] [dx dy dz 速度 数量]"); return; }
        // 本核心的粒子表键是不带命名空间的(particles.json 的 name), 玩家常按原版习惯写 minecraft:xxx
        String name = parts[1].startsWith("minecraft:") ? parts[1].substring(10) : parts[1];
        if (!NetworkHandler.particleNames().contains(name)) {
            reply.accept("未知粒子: " + parts[1]);
            return;
        }
        double px = player != null ? player.x : 0;
        double py = player != null ? player.y + 1 : 64;
        double pz = player != null ? player.z : 0;
        double dx = 0, dy = 0, dz = 0, spd = 0;
        int count = 10;
        if (parts.length >= 5) {
            try {
                px = Double.parseDouble(parts[2]); py = Double.parseDouble(parts[3]);
                pz = Double.parseDouble(parts[4]);
                if (parts.length >= 8) {
                    dx = Double.parseDouble(parts[5]); dy = Double.parseDouble(parts[6]);
                    dz = Double.parseDouble(parts[7]);
                    spd = parts.length > 8 ? Double.parseDouble(parts[8]) : 0;
                    count = parts.length > 9 ? Math.max(1, Integer.parseInt(parts[9])) : 10;
                }
            } catch (NumberFormatException e) { reply.accept("坐标/参数无效"); return; }
        }
        int n = Math.min(count, 4000);
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.isDead) continue;
            if (player != null && p.currentDim != player.currentDim) continue;
            p.sendParticle(name, px, py, pz, n, dx, dy, dz, spd);
        }
        reply.accept("已发放粒子 " + name + " x" + n);
    }

    private static DimensionType dimOf(NetworkHandler p) {
        return p != null ? p.currentDim : DimensionType.OVERWORLD;
    }

    /** 支持 ~ / ~3 / 绝对坐标; 控制台没有相对原点。 */
    private static Double coord(String tok, double base, NetworkHandler p, Consumer<String> reply) {
        if (tok == null) return null;
        try {
            if (tok.startsWith("~")) {
                if (p == null) { reply.accept("控制台不能使用相对坐标 ~"); return null; }
                String rest = tok.substring(1);
                return base + (rest.isEmpty() ? 0 : Double.parseDouble(rest));
            }
            return Double.parseDouble(tok);
        } catch (NumberFormatException e) {
            reply.accept("无效坐标: " + tok);
            return null;
        }
    }

    private static int blockPos(String[] parts, int i, NetworkHandler p, Consumer<String> reply,
                                int[] out) {
        if (i + 2 >= parts.length) { reply.accept("用法: <x y z>"); return -1; }
        Double bx = coord(parts[i], p != null ? p.x : 0, p, reply);
        Double by = coord(parts[i + 1], p != null ? p.y : 64, p, reply);
        Double bz = coord(parts[i + 2], p != null ? p.z : 0, p, reply);
        if (bx == null || by == null || bz == null) return -1;
        out[0] = (int) Math.floor(bx);
        out[1] = (int) Math.floor(by);
        out[2] = (int) Math.floor(bz);
        return i + 3;
    }

    private static Chunk chunkAt(DimensionType dim, int x, int z) {
        return WorldManager.getChunk(dim, x >> 4, z >> 4);
    }

    // ───────────────────────── /data ─────────────────────────

    private static void data(NetworkHandler player, String[] parts, Consumer<String> reply) {
        DimensionType dim = dimOf(player);
        if (parts.length < 3) { reply.accept("用法: /data get|merge|remove|modify block|entity <目标> [路径]"); return; }
        String action = parts[1].toLowerCase();
        String kind = parts[2].toLowerCase();
        boolean block = kind.startsWith("block");
        boolean entity = kind.startsWith("entity");
        if (!block && !entity) { reply.accept("本核心支持 block / entity 两种目标"); return; }

        if (block) {
            int[] pos = new int[3];
            int next = blockPos(parts, 3, player, reply, pos);
            if (next < 0) return;
            Chunk ch = chunkAt(dim, pos[0], pos[2]);
            if (ch == null) { reply.accept("区块不可用"); return; }
            NbtMap be = ch.getBlockEntity(pos[0] & 15, pos[1], pos[2] & 15);
            if (be == null) be = NbtMap.builder()
                .putString("id", BlockStateHelper.getName(WorldManager.getBlockState(dim,
                    pos[0], pos[1], pos[2])).replace("minecraft:", ""))
                .putInt("x", pos[0]).putInt("y", pos[1]).putInt("z", pos[2]).build();
            switch (action) {
                case "get" -> {
                    Object v = next < parts.length ? Snbt.get(be, Snbt.path(parts[next])) : be;
                    if (v == null) { reply.accept("路径不存在: " + (next < parts.length ? parts[next] : "")); return; }
                    reply.accept(Snbt.write(v));
                }
                case "merge" -> {
                    if (next >= parts.length) { reply.accept("缺少 NBT"); return; }
                    NbtMap merged = Snbt.merge(rebase(be, pos), Snbt.parseCompound(joinFrom(parts, next)));
                    ch.setBlockEntity(pos[0] & 15, pos[1], pos[2] & 15, merged);
                    NetworkHandler.broadcastBlockEntity(dim, pos[0], pos[1], pos[2], merged);
                    reply.accept("已合并: " + Snbt.write(merged));
                }
                case "remove" -> {
                    if (next >= parts.length) { reply.accept("缺少路径"); return; }
                    NbtMap rm = Snbt.remove(be, Snbt.path(parts[next]));
                    ch.setBlockEntity(pos[0] & 15, pos[1], pos[2] & 15, rm);
                    NetworkHandler.broadcastBlockEntity(dim, pos[0], pos[1], pos[2], rm);
                    reply.accept("已删除 " + parts[next]);
                }
                case "modify" -> {
                    if (next + 3 >= parts.length) { reply.accept("用法: /data modify block <pos> <路径> set value <NBT>"); return; }
                    if (!parts[next + 1].equalsIgnoreCase("set") || !parts[next + 2].equalsIgnoreCase("value")) {
                        reply.accept("本核心支持 modify … set value …");
                        return;
                    }
                    NbtMap after = Snbt.set(be, Snbt.path(parts[next]),
                        Snbt.parseValue(joinFrom(parts, next + 3)));
                    ch.setBlockEntity(pos[0] & 15, pos[1], pos[2] & 15, after);
                    NetworkHandler.broadcastBlockEntity(dim, pos[0], pos[1], pos[2], after);
                    reply.accept("已设置 " + parts[next]);
                }
                default -> reply.accept("未知操作: " + action);
            }
            return;
        }

        // entity
        if (parts.length < 4) { reply.accept("用法: /data get entity <选择器> [路径]"); return; }
        List<Entity> targets = EntitySelector.resolveEntities(parts[3], player);
        if (targets.isEmpty()) { reply.accept("无匹配实体: " + parts[3]); return; }
        int afterTarget = 4;
        for (Entity e : targets) {
            NbtMap dump = EntityManager.dumpEntity(e);
            switch (action) {
                case "get" -> {
                    Object v = afterTarget < parts.length ? Snbt.get(dump, Snbt.path(parts[afterTarget])) : dump;
                    reply.accept(v == null ? "路径不存在" : Snbt.write(v));
                }
                case "merge" -> {
                    if (afterTarget >= parts.length) { reply.accept("缺少 NBT"); return; }
                    NbtMap patch = Snbt.parseCompound(joinFrom(parts, afterTarget));
                    List<String> applied = EntityManager.applyEntityNbt(e, patch);
                    reply.accept("已应用 " + (applied.isEmpty() ? "(无可用键, 其余键本核心不存储)" : String.join(",", applied)));
                }
                case "remove" -> {
                    if (afterTarget >= parts.length) { reply.accept("缺少路径"); return; }
                    List<Object> path = Snbt.path(parts[afterTarget]);
                    if (path.size() == 1 && "Tags".equals(path.get(0))) {
                        e.tags.clear();
                        reply.accept("已删除 Tags");
                    } else {
                        reply.accept("实体只有部分键可写(Health/Fire/Motion/Rotation/Tags/NoAI/Age/PersistenceRequired)");
                    }
                }
                case "modify" -> {
                    if (afterTarget + 2 >= parts.length) { reply.accept("用法: /data modify entity <选择器> <键> set value <NBT>"); return; }
                    List<Object> path = Snbt.path(parts[afterTarget]);
                    if (path.size() != 1) { reply.accept("实体仅支持单层键的 modify"); return; }
                    // 用 SNBT 语法造一个单键补丁, 再走统一的 apply
                    NbtMap synth = Snbt.parseCompound("{" + parts[afterTarget]
                        + ":" + joinFrom(parts, afterTarget + 3) + "}");
                    List<String> applied = EntityManager.applyEntityNbt(e, synth);
                    reply.accept(applied.isEmpty() ? "该键本核心不存储: " + parts[afterTarget]
                        : "已设置 " + String.join(",", applied));
                }
                default -> reply.accept("未知操作: " + action);
            }
            break;   // /data entity 只作用第一个目标(与原版 limit=1 的常见用法一致)
        }
    }

    private static NbtMap rebase(NbtMap be, int[] pos) {
        return be.toBuilder()
            .putInt("x", pos[0]).putInt("y", pos[1]).putInt("z", pos[2]).build();
    }

    private static String joinFrom(String[] parts, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < parts.length; i++) {
            if (i > from) sb.append(' ');
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    // ───────────────────────── /tag ─────────────────────────

    private static void tag(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 3) { reply.accept("用法: /tag <目标> add|remove|list [名称]"); return; }
        List<Entity> targets = EntitySelector.resolveEntities(parts[1], player);
        if (targets.isEmpty()) { reply.accept("无匹配实体: " + parts[1]); return; }
        String action = parts[2].toLowerCase();
        String name = parts.length > 3 ? parts[3] : null;
        switch (action) {
            case "add", "remove" -> {
                if (name == null) { reply.accept("缺少标签名"); return; }
                for (Entity e : targets) {
                    if (action.equals("add")) { if (!e.tags.contains(name)) e.tags.add(name); }
                    else e.tags.remove(name);
                    dirtyOf(e);
                }
                reply.accept((action.equals("add") ? "已添加 " : "已移除 ") + name
                    + " → " + targets.size() + " 个实体");
            }
            case "list" -> {
                for (Entity e : targets) {
                    reply.accept(EntitySelector.entityType(e) + "#" + e.id + " 标签: "
                        + (e.tags.isEmpty() ? "(无)" : String.join(",", e.tags)));
                }
            }
            default -> reply.accept("用法: /tag <目标> add|remove|list [名称]");
        }
    }

    /** 标签改动要落到实体的持久化里: 标脏所在区块, 否则区块不会回写 entities。 */
    private static void dirtyOf(Entity e) {
        Chunk ch = WorldManager.getChunkCached(e.dim, ((int) Math.floor(e.x)) >> 4,
            ((int) Math.floor(e.z)) >> 4);
        if (ch != null) WorldManager.markChunkDirty(ch);
    }

    // ───────────────────────── /damage ─────────────────────────

    private static void damage(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 3) { reply.accept("用法: /damage <目标> <数量> [伤害类型]"); return; }
        float amount;
        try {
            amount = Float.parseFloat(parts[2]);
        } catch (NumberFormatException e) { reply.accept("无效数量: " + parts[2]); return; }
        String type = parts.length > 3 ? parts[3].toLowerCase() : "generic";
        int n = 0;
        for (NetworkHandler p : EntitySelector.resolvePlayers(parts[1], player)) {
            p.damagePlayer(amount, type, p.x, p.z);
            n++;
        }
        for (Entity e : EntitySelector.resolveEntities(parts[1], player)) {
            if (e instanceof LivingEntity le) { le.damage(amount, type); n++; }
        }
        if (n == 0) { reply.accept("无匹配目标: " + parts[1]); return; }
        reply.accept("已对 " + n + " 个目标造成 " + amount + " 点 " + type + " 伤害");
    }

    // ───────────────────────── /random ─────────────────────────

    private static void random(NetworkHandler player, String[] parts, Consumer<String> reply) {
        if (parts.length < 3) { reply.accept("用法: /random value|roll <min..max>"); return; }
        String mode = parts[1].toLowerCase();
        if (!mode.equals("value") && !mode.equals("roll")) {
            reply.accept("用法: /random value|roll <min..max>");
            return;
        }
        String range = parts[2];
        String[] halves = range.split("\\.\\.");
        try {
            double lo = halves.length == 1 ? 0 : Double.parseDouble(halves[0]);
            double hi = halves.length == 1 ? Double.parseDouble(halves[0])
                : (halves[1].isEmpty() ? lo : Double.parseDouble(halves[1]));
            if (hi < lo) { double t = lo; lo = hi; hi = t; }
            boolean integral = lo == Math.floor(lo) && hi == Math.floor(hi);
            double r = lo + java.util.concurrent.ThreadLocalRandom.current().nextDouble() * (hi - lo + (integral ? 1 : 0));
            String out = integral ? String.valueOf((long) Math.floor(r)) : String.valueOf(r);
            reply.accept("随机值: " + out);
        } catch (NumberFormatException e) {
            reply.accept("无效范围: " + range + " (示例: 1..6)");
        }
    }

    // ───────────────────────── Tab 补全 ─────────────────────────

    private static final List<String> SELECTORS =
        List.of("@e", "@p", "@r", "@s", "@a");

    /**
     * 参数补全: argIdx 为正在输入的参数下标(1=第一个参数)。
     * /data 的路径参数会真的读取目标 NBT 来给出键名候选(原版 nbt_path 建议的行为)。
     */
    public static List<String> suggest(NetworkHandler player, String label, int argIdx,
                                       String[] parts, String partial) {
        List<String> out = new ArrayList<>();
        switch (label) {
            case "data" -> {
                if (argIdx == 1) addPref(out, List.of("get", "merge", "remove", "modify"), partial);
                else if (argIdx == 2) addPref(out, List.of("block", "entity"), partial);
                else if (argIdx == 3) {
                    String kind = parts.length > 2 ? parts[2] : "";
                    if (kind.startsWith("entity")) addPref(out, SELECTORS, partial);
                    else if (partial.isEmpty() || partial.startsWith("~")) out.add("~");
                } else if (argIdx >= 4) {
                    String kind = parts.length > 2 ? parts[2] : "";
                    int pathIdx = kind.startsWith("entity") ? 4 : 6;
                    if (argIdx == pathIdx) {
                        NbtMap base = nbtTarget(player, parts, kind);
                        List<Object> steps = Snbt.path(partial.contains(".")
                            ? partial.substring(0, partial.lastIndexOf('.') + 1) : "");
                        Object node = base == null ? null : Snbt.get(base, steps);
                        String tail = partial.contains(".")
                            ? partial.substring(partial.lastIndexOf('.') + 1) : partial;
                        if (node instanceof NbtMap m) {
                            for (String k : m.keySet()) if (k.startsWith(tail)) {
                                out.add((partial.contains(".")
                                    ? partial.substring(0, partial.lastIndexOf('.') + 1) : "") + k);
                            }
                        } else if (base != null) {
                            for (String k : base.keySet()) if (k.startsWith(tail)) out.add(k);
                        }
                    }
                }
            }
            case "tag" -> {
                if (argIdx == 1) addPref(out, SELECTORS, partial);
                else if (argIdx == 2) addPref(out, List.of("add", "remove", "list"), partial);
                else if (argIdx == 3) {
                    // 已有标签可直接补全(remove/list 常用)
                    for (Entity e : EntitySelector.resolveEntities(
                            parts.length > 1 ? parts[1] : "@e", player)) {
                        for (String t : e.tags) if (t.startsWith(partial) && !out.contains(t)) out.add(t);
                    }
                }
            }
            case "damage" -> {
                if (argIdx == 1) addPref(out, SELECTORS, partial);
                else if (argIdx == 3) addPref(out, List.of("generic", "magic", "fire", "explosion",
                    "projectile", "fall", "drown", "void", "mob", "starve"), partial);
            }
            case "random" -> {
                if (argIdx == 1) addPref(out, List.of("value", "roll"), partial);
                else if (argIdx == 2 && partial.isEmpty()) out.add("1..");
            }
            case "title" -> {
                if (argIdx == 1) addPref(out, SELECTORS, partial);
                else if (argIdx == 2) addPref(out, List.of("title", "subtitle", "actionbar",
                    "times", "clear", "reset"), partial);
            }
            case "playsound" -> {
                if (argIdx == 1) addPref(out, List.of("master", "music", "record", "weather",
                    "block", "entity", "ambient", "voice", "cat"), partial);
                else if (argIdx == 2 || argIdx == 3) addPref(out, SELECTORS, partial);
            }
            case "particle" -> {
                if (argIdx == 1) {
                    for (String s : NetworkHandler.particleNames()) {
                        if (s.startsWith(partial)) { out.add(s); if (out.size() > 40) break; }
                    }
                } else if (argIdx >= 2 && argIdx <= 7 && (partial.isEmpty() || partial.startsWith("~"))) {
                    out.add("~");
                }
            }
            case "whitelist" -> {
                if (argIdx == 1) addPref(out, List.of("add", "remove", "list", "on", "off", "reload"), partial);
                else if (argIdx == 2) {
                    for (NetworkHandler p : NetworkHandler.players.values()) {
                        if (p.username.toLowerCase().startsWith(partial.toLowerCase())) out.add(p.username);
                    }
                    for (WhiteList.Entry e : WhiteList.entries()) {
                        if (e.name().toLowerCase().startsWith(partial.toLowerCase()) && !out.contains(e.name())) {
                            out.add(e.name());
                        }
                    }
                }
            }
            case "defaultgamemode" -> {
                if (argIdx == 1) addPref(out, List.of("survival", "creative", "adventure", "spectator"), partial);
            }
            case "setworldspawn" -> {
                if (argIdx >= 1 && argIdx <= 3 && (partial.isEmpty() || partial.startsWith("~"))) out.add("~");
            }
            case "advancement" -> {
                if (argIdx == 1) addPref(out, List.of("grant", "revoke"), partial);
                else if (argIdx == 2) addPref(out, SELECTORS, partial);
                else if (argIdx == 3) addPref(out, ADV_MODES, partial);
                else if (argIdx >= 4) {
                    for (String id : com.CharunCore.server.advancement.AdvancementManager.advancementIds()) {
                        if (id.startsWith(partial) || id.startsWith(stripNs(partial))) {
                            out.add(partial.startsWith("minecraft:") ? id : stripNs(id));
                            if (out.size() > 40) break;
                        }
                    }
                }
            }
            case "ban-ip" -> {
                if (argIdx == 1) {
                    for (NetworkHandler p : NetworkHandler.players.values()) {
                        if (p.remoteIp != null && p.remoteIp.startsWith(partial)) out.add(p.remoteIp);
                        if (p.username.toLowerCase().startsWith(partial.toLowerCase())) out.add(p.username);
                    }
                }
            }
            case "pardon-ip" -> {
                if (argIdx == 1) for (BanList.IpEntry e : BanList.ipEntries()) {
                    if (e.ip().startsWith(partial)) out.add(e.ip());
                }
            }
            case "scoreboard" -> {
                if (argIdx == 1) addPref(out, List.of("objectives", "players"), partial);
                else if (argIdx == 2 && parts.length > 1 && parts[1].equalsIgnoreCase("objectives")) {
                    addPref(out, List.of("add", "remove", "list", "setdisplay"), partial);
                } else if (argIdx == 2 && parts.length > 1 && parts[1].equalsIgnoreCase("players")) {
                    addPref(out, List.of("add", "remove", "get", "set", "reset", "list", "enable",
                        "operation"), partial);
                } else if (argIdx == 3 && parts.length > 2 && parts[2].equalsIgnoreCase("setdisplay")) {
                    addPref(out, SB_SLOTS, partial);
                } else if (argIdx == 5 && parts.length > 2 && parts[2].equalsIgnoreCase("operation")) {
                    addPref(out, SB_OPS, partial);
                } else if (argIdx >= 3) {
                    // objective 名与目标选择器
                    addPref(out, SELECTORS, partial);
                    for (var o : ScoreBoard.objectives()) if (o.name().startsWith(partial)) out.add(o.name());
                }
            }
            case "trigger" -> {
                if (argIdx == 1) {
                    for (var o : ScoreBoard.objectives()) {
                        if ("trigger".equals(o.criterion()) && o.name().startsWith(partial)) out.add(o.name());
                    }
                } else if (argIdx == 2) addPref(out, List.of("add", "set"), partial);
            }
            default -> { }
        }
        return out;
    }

    private static NbtMap nbtTarget(NetworkHandler player, String[] parts, String kind) {
        try {
            DimensionType dim = dimOf(player);
            if (kind.startsWith("entity")) {
                List<Entity> ts = EntitySelector.resolveEntities(
                    parts.length > 3 ? parts[3] : "@e", player);
                return ts.isEmpty() ? null : EntityManager.dumpEntity(ts.get(0));
            }
            if (parts.length < 6) return null;
            int[] pos = new int[3];
            if (blockPos(parts, 3, player, msg -> { }, pos) < 0) return null;
            Chunk ch = chunkAt(dim, pos[0], pos[2]);
            if (ch == null) return null;
            return ch.getBlockEntity(pos[0] & 15, pos[1], pos[2] & 15);
        } catch (Exception e) {
            return null;
        }
    }

    private static void addPref(List<String> out, List<String> pool, String partial) {
        for (String s : pool) if (s.startsWith(partial) && !out.contains(s)) out.add(s);
    }

    private static String stripNs(String id) {
        return id != null && id.startsWith("minecraft:") ? id.substring(10) : id;
    }

    /** /summon 的 NBT 键补全(与 /data 共用一套 apply 逻辑)。 */
    public static List<String> summonNbtKeys(String partial) {
        List<String> out = new ArrayList<>();
        addPref(out, List.of("{Tags:[", "Health:", "NoAI:1b", "PersistenceRequired:1b",
            "Age:", "Fire:", "Motion:[", "Rotation:["), partial);
        return out;
    }
}
