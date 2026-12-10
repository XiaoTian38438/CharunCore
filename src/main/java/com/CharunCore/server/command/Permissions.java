package com.CharunCore.server.command;

import java.util.Map;

/** 命令 → 最低 OP 等级 (Lv1-5, 0=所有玩家)。控制台恒为 5。 */
public final class Permissions {

    private static final Map<String, Integer> CMD_LEVEL = Map.ofEntries(
            // Lv5: 总负责人
            Map.entry("op", 5), Map.entry("deop", 5),
            Map.entry("stop", 5), Map.entry("end", 5), Map.entry("shutdown", 5),
            Map.entry("reloadplugins", 5), Map.entry("rp", 5),
            Map.entry("difficulty", 5), Map.entry("gamerule", 5), Map.entry("config", 5),
            // Lv4: 正式管理
            Map.entry("ban", 4), Map.entry("unban", 4), Map.entry("pardon", 4),
            Map.entry("banlist", 4), Map.entry("kick", 4), Map.entry("adminmenu", 4), Map.entry("admin", 4),
            // Lv3: 见习管理
            Map.entry("mute", 3), Map.entry("unmute", 3),
            // 常驻区块会长期占用内存/tick, 与 setblock/fill 同级的建服工具再升一档
            Map.entry("forceload", 3),
            Map.entry("teleport", 2),
            Map.entry("invsee", 3), Map.entry("playerinfo", 3), Map.entry("enderchest", 3),
            // Lv2: 值班协助 (tp 通用/坐标/带目标传人)
            Map.entry("fly", 2), Map.entry("tphere", 2), Map.entry("tp2", 2),
            Map.entry("gamemode", 2), Map.entry("gm", 2),
            Map.entry("give", 2), Map.entry("clear", 2), Map.entry("heal", 2), Map.entry("feed", 2),
            Map.entry("time", 2), Map.entry("weather", 2), Map.entry("summon", 2),
            Map.entry("effect", 2), Map.entry("xp", 2), Map.entry("enchant", 2),
            Map.entry("setblock", 2), Map.entry("fill", 2), Map.entry("clone", 2),
            // 原版 /data /tag /damage /random 均为权限等级 2(本核心 Lv2 = 值班协助)
            Map.entry("data", 2), Map.entry("tag", 2), Map.entry("damage", 2), Map.entry("random", 2),
            // 原版 /locate 属于"需要作弊/OP"的信息类命令(等级 2); /killitem 是本核心自定义的清理命令
            Map.entry("locate", 2), Map.entry("killitem", 2),
            // 原版 /place 与 /locate 同级(需要作弊, 等级 2) —— #33
            Map.entry("place", 2),
            // 原版 /item 与 /loot 均为权限等级 2（1.21 的 ItemCommands / LootCommand）
            Map.entry("item", 2), Map.entry("loot", 2),
            // 原版 /tick 是权限等级 3（TickCommand）；/worldborder 是等级 2（WorldBorderCommand）
            Map.entry("tick", 3), Map.entry("worldborder", 2), Map.entry("team", 2),
            // 原版 /attribute 是权限等级 2（AttributeCommand，`ee.d` = LEVEL_GAMEMASTERS）
            Map.entry("attribute", 2),
            // 原版 /bossbar 是权限等级 2（BossBarCommands，`ee.d` = LEVEL_GAMEMASTERS）
            Map.entry("bossbar", 2),
            // 原版 /recipe 是权限等级 2（RecipeCommand，`ee.d` = LEVEL_GAMEMASTERS）
            Map.entry("recipe", 2),
            // 原版 /ride 是权限等级 2（RideCommand，`ee.d` = LEVEL_GAMEMASTERS）
            Map.entry("ride", 2),
            // 原版 /execute 是 **Lv0**（`ee.b` = LEVEL_ALL）—— 内层命令 `run` 时会再过一次
            // 权限校验，所以低权限玩家不能借 /execute 越权执行高权限命令。
            Map.entry("execute", 0),
            // 原版 /title /playsound /particle 均为权限等级 2
            Map.entry("title", 2), Map.entry("playsound", 2), Map.entry("particle", 2),
            // 原版等级: /whitelist 3、/defaultgamemode 3、/save-all 4、/setworldspawn 4
            Map.entry("whitelist", 4), Map.entry("defaultgamemode", 3),
            Map.entry("save-all", 4), Map.entry("save-on", 4), Map.entry("save-off", 4),
            Map.entry("setworldspawn", 4),
            // 原版 /advancement 3、/ban-ip 3; 本核心与 /ban /gamerule 同级取 Lv4(正式管理)
            Map.entry("advancement", 4), Map.entry("ban-ip", 4), Map.entry("pardon-ip", 4),
            // 原版 /scoreboard 2; /trigger 是普通玩家命令(等级 0), 需要先用 /scoreboard players enable 开启
            Map.entry("scoreboard", 2), Map.entry("trigger", 0),
            Map.entry("world", 2), Map.entry("spawnpoint", 2), Map.entry("kill", 2),
            Map.entry("sethome", 1), Map.entry("delhome", 1), Map.entry("home", 1),
            Map.entry("back", 2), Map.entry("workbench", 1), Map.entry("craft", 1),
            Map.entry("god", 3), Map.entry("repair", 2), Map.entry("rename", 2),
            Map.entry("top", 2), Map.entry("bottom", 2), Map.entry("suicide", 0),
            Map.entry("hat", 1), Map.entry("ping", 0), Map.entry("motd", 0), Map.entry("rules", 0),
            Map.entry("afk", 0), Map.entry("list", 1), Map.entry("msg", 0), Map.entry("tell", 0),
            Map.entry("w", 0), Map.entry("say", 3), Map.entry("me", 0),
            Map.entry("help", 0), Map.entry("tppa", 0),
            // ★【#86】原版 `/seed` 是 **Lv2**（需要 OP），项目定成 0 ⇒ 任何玩家都能看世界种子
            Map.entry("seed", 2),
            Map.entry("tempkick", 1),
            // MARK_PERM_FIX
            // ★★★【#86】以下 12 个命令**已经在 handleCommand 的 switch 里实现**，却没登记到本表
            //   ⇒ `requiredLevel` 走默认值 **Lv4**：
            //   · `/tpa` `/tpaccept` `/tpdeny` `/tpahere` 普通玩家**完全用不了**（玩家互传是生存服基础功能）
            //   · `/experience` 要 Lv4 而 `/xp` 只要 Lv2（**同一个命令的两个名字权限不同**）
            //   · `/ec` `/ops` `/speed` `/clearitems` `/killitems` `/removeitems` 同理
            //   · `/tp` 也是未登记（靠 handleCommand 里的特判降到 1/2，但 `/tp` 带目标时仍会落到 4）
            Map.entry("tpa", 0), Map.entry("tpaccept", 0), Map.entry("tpdeny", 0),
            Map.entry("tpahere", 0),
            Map.entry("experience", 2), Map.entry("tp", 2),
            Map.entry("ec", 1), Map.entry("ops", 1),
            // 【#89】原版 `/spreadplayers` 是 Lv2
            Map.entry("spreadplayers", 2),
            Map.entry("speed", 2), Map.entry("clearitems", 2),
            Map.entry("killitems", 2), Map.entry("removeitems", 2)
    );

    /** 【#86 红测开关】复现旧表：12 个漏登记命令回到默认 Lv4、`/seed` 回到 Lv0。 */
    private static final boolean LEGACY_PERM = Boolean.getBoolean("charun.legacyPermissions");

    /** 【#88 红测开关】把 `tppa`/`tphere`/`tp2`/`rename` 打回"未登记"。 */
    private static final boolean LEGACY_CMD_FILL = Boolean.getBoolean("charun.legacyCmdFill");
    private static final java.util.Set<String> ADDED_88 =
            java.util.Set.of("tppa", "tphere", "tp2", "rename");

    private static final java.util.Set<String> ADDED_86 = java.util.Set.of(
            "tpa", "tpaccept", "tpdeny", "tpahere", "experience", "tp",
            "ec", "ops", "speed", "clearitems", "killitems", "removeitems");

    /**
     * 【#89】**只能从控制台执行**的命令。
     *
     * <p>它们原本混在 `CMD_LEVEL` 里登记了 Lv4/Lv5，但玩家侧 `handleCommand` 的 switch
     * **没有对应 case**（`stop`/`end`/`shutdown`/`reloadplugins`/`rp` 只在
     * `ConsoleCommandHandler` 里实现，`config` 两边都没有）⇒ 玩家输入会先过等级校验、
     * 再落到 `default` 报"未知命令"，既误导又浪费一次校验。
     */
    public static final java.util.Set<String> CONSOLE_ONLY = java.util.Set.of(
            "stop", "end", "shutdown", "reloadplugins", "rp", "config");

    /** 【#89 红测开关】复现旧行为：控制台专属命令不拦截（玩家侧落 default 报"未知命令"）。 */
    private static final boolean LEGACY_CONSOLE = Boolean.getBoolean("charun.legacyConsoleCmd");

    public static boolean isConsoleOnly(String cmd) {
        if (LEGACY_CONSOLE) return false;
        return CONSOLE_ONLY.contains(cmd);
    }

    /** 未列出的管理类命令默认需要 Lv4; 普通玩家命令 0。 */
    public static int requiredLevel(String cmd) {
        if (LEGACY_PERM) {
            if (ADDED_86.contains(cmd)) return 4;
            if ("seed".equals(cmd)) return 0;
        }
        // 【#88】四个"声明了但没实现"的自定义命令，红测时视为未登记（默认 4）
        if (LEGACY_CMD_FILL && ADDED_88.contains(cmd)) return 4;
        // 【#88】四个"声明了但没实现"的自定义命令，红测时视为未登记（默认 4）
        if (LEGACY_CMD_FILL && ADDED_88.contains(cmd)) return 4;
        Integer level = CMD_LEVEL.get(cmd);
        if (level != null) return level;
        return 4;
    }

    /**
     * 命令是否在本表的管辖范围内。插件命令由 plugin.yml 的 permission 自己判定,
     * 因此不能按"默认 4"从补全树里剔掉, 否则普通玩家连补全候选都看不到。
     */
    public static boolean knows(String cmd) {
        return CMD_LEVEL.containsKey(cmd);
    }
}
