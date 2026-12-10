package com.CharunCore.server.world;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;

/**
 * 计分板队伍（原版 `PlayerTeam` + `Scoreboard` 的队伍表），供 `/team` 使用。
 *
 * <h2>真值（`fum` = PlayerTeam，`javap -c` 逐条读）</h2>
 * <ul>
 *   <li>{@code packOptions()} 只压 **2 位**：bit0 = `allowFriendlyFire`、bit1 = `seeFriendlyInvisibles`
 *       （`fum.n()` 字节码只有两个 {@code ior}）。</li>
 *   <li>{@code Team.Visibility} 序：`ALWAYS(0) NEVER(1) HIDE_FOR_OTHER_TEAMS(2) HIDE_FOR_OWN_TEAM(3)`。</li>
 *   <li>{@code Team.CollisionRule} 序：`ALWAYS(0) NEVER(1) PUSH_OTHER_TEAMS(2) PUSH_OWN_TEAM(3)`。</li>
 *   <li>{@code ChatFormatting} 序：BLACK(0) DARK_BLUE(1) DARK_GREEN(2) DARK_AQUA(3) DARK_RED(4)
 *       DARK_PURPLE(5) GOLD(6) GRAY(7) DARK_GRAY(8) BLUE(9) GREEN(10) AQUA(11) RED(12)
 *       LIGHT_PURPLE(13) YELLOW(14) WHITE(15) OBFUSCATED(16) BOLD(17) STRIKETHROUGH(18)
 *       UNDERLINE(19) ITALIC(20) **RESET(21)**。</li>
 * </ul>
 * ★ 队伍默认色是 **RESET(21)**，不是 WHITE(15)。
 *
 * <h2>未实现（明确记录）</h2>
 * ❌ `collisionRule` 只做状态存取（不参与碰撞/推挤）；`deathMessageVisibility` 只存取（本项目死亡消息不走它）。
 * ✅ `friendlyFire` 已接进 PvP 结算（见 {@link #allowFriendlyFire}）。
 */
public final class TeamManager {

    /** 16 色 + reset，**下标即 `ChatFormatting` 的枚举序号**（见类注释）。 */
    public static final String[] COLORS = {
        "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple",
        "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple",
        "yellow", "white", "obfuscated", "bold", "strikethrough", "underline",
        "italic", "reset",
    };

    /** `Team.Visibility` 序。 */
    public static final String[] VISIBILITY = {
        "always", "never", "hide_for_other_teams", "hide_for_own_team",
    };

    /** `Team.CollisionRule` 序。 */
    public static final String[] COLLISION = {
        "always", "never", "push_other_teams", "push_own_team",
    };

    public static final class Team {
        public final String name;
        public String displayName;
        public String prefix = "";
        public String suffix = "";
        /** 见 {@link #COLORS}；默认 {@code reset}（= ChatFormatting.RESET，序号 21）。 */
        public String color = "reset";
        public boolean friendlyFire = true;
        public boolean seeFriendlyInvisibles = true;
        public String nametagVisibility = "always";
        public String deathMessageVisibility = "always";
        public String collisionRule = "always";
        public final LinkedHashSet<String> members = new LinkedHashSet<>();

        Team(String name, String displayName) {
            this.name = name;
            this.displayName = displayName == null || displayName.isEmpty() ? name : displayName;
        }

        /** 原版 `PlayerTeam.packOptions()`：只有两位。 */
        public int options() {
            int v = 0;
            if (friendlyFire) v |= 1;
            if (seeFriendlyInvisibles) v |= 2;
            return v;
        }

        public int colorOrdinal() { return indexOf(COLORS, color, 21); }
        public int nametagVisibilityOrdinal() { return indexOf(VISIBILITY, nametagVisibility, 0); }
        public int collisionRuleOrdinal() { return indexOf(COLLISION, collisionRule, 0); }
    }

    private static final Map<String, Team> TEAMS = new LinkedHashMap<>();

    private TeamManager() {}

    public static Collection<Team> all() { return TEAMS.values(); }

    public static Team get(String name) {
        return name == null ? null : TEAMS.get(name);
    }

    public static boolean exists(String name) { return get(name) != null; }

    /** 原版 `/team add`：名字已存在则失败。 */
    public static Team create(String name, String displayName) {
        if (name == null || name.isEmpty() || TEAMS.containsKey(name)) return null;
        Team t = new Team(name, displayName);
        TEAMS.put(name, t);
        return t;
    }

    /** 原版 `/team remove`：解散（成员自动离队）。 */
    public static boolean remove(String name) {
        return TEAMS.remove(name) != null;
    }

    /** 原版 `/team empty`：踢掉所有成员但保留队伍。 */
    public static int clear(String name) {
        Team t = get(name);
        if (t == null) return -1;
        int n = t.members.size();
        t.members.clear();
        return n;
    }

    /** 玩家当前所在队伍；不在任何队伍返回 null。 */
    public static Team teamOf(String playerName) {
        if (playerName == null) return null;
        for (Team t : TEAMS.values()) if (t.members.contains(playerName)) return t;
        return null;
    }

    /**
     * 原版 `Team.isAllowFriendlyFire()` 的 PvP 语义：**不同队恒可伤害**；
     * 同队且 `friendlyFire == false` 时**不造成伤害**。
     */
    /** 【#104 红测开关】复现旧行为：不检查队伍，同队照样互相伤害。 */
    private static final boolean LEGACY_TEAM_FF = Boolean.getBoolean("charun.legacyTeamFF");

    public static boolean allowFriendlyFire(String attacker, String victim) {
        if (LEGACY_TEAM_FF) return true;
        Team a = teamOf(attacker);
        if (a == null) return true;
        if (!a.members.contains(victim)) return true;   // 同队只看成员表
        return a.friendlyFire;
    }

    /** 加入队伍；已在别的队伍则先离队。返回被加入的队伍，失败 null。 */
    public static Team join(String teamName, String playerName) {
        Team t = get(teamName);
        if (t == null || playerName == null) return null;
        Team old = teamOf(playerName);
        if (old != null && old != t) old.members.remove(playerName);
        t.members.add(playerName);
        return t;
    }

    /** 离队；返回原队伍（本来没队则 null）。 */
    public static Team leave(String playerName) {
        Team old = teamOf(playerName);
        if (old != null) old.members.remove(playerName);
        return old;
    }

    /** 用例专用：清空。 */
    public static void reset() { TEAMS.clear(); }

    public static int indexOf(String[] arr, String v, int def) {
        if (v != null) {
            String s = v.toLowerCase();
            for (int i = 0; i < arr.length; i++) if (arr[i].equals(s)) return i;
        }
        return def;
    }
}
