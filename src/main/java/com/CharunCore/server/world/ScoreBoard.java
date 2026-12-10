package com.CharunCore.server.world;

import com.CharunCore.server.network.NetworkHandler;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import org.cloudburstmc.nbt.NbtMap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 记分板(原版语义的数据层): objective(名称/判据/显示名) + 持有者分数 + 显示槽 + 玩家可用触发器。
 *
 * 存储用 world/scoreboard.json 而不是原版 data/scoreboard.dat 的 NBT —— 内容结构一致,
 * 避免为一个新功能引入 NBT 读写路径的回归风险(本核心该路径历史上出过区块截断问题)。
 */
public final class ScoreBoard {
    private ScoreBoard() {}

    /** 原版显示槽。 */
    public static final int SLOT_LIST = 0;
    public static final int SLOT_SIDEBAR = 1;
    public static final int SLOT_BELOW_NAME = 2;

    public record Objective(String name, String criterion, String displayName) {}

    private static final Map<String, Objective> OBJECTIVES = new LinkedHashMap<>();
    /** objective -> holder(玩家名/选择器实体键) -> 分数。 */
    private static final Map<String, Map<String, Integer>> SCORES = new LinkedHashMap<>();
    private static final Map<Integer, String> DISPLAY = new ConcurrentHashMap<>();
    /** "holder|objective" —— /scoreboard players enable 后 /trigger 才可用(原版行为)。 */
    private static final Set<String> ENABLED_TRIGGERS = ConcurrentHashMap.newKeySet();

    private static final Path FILE = Path.of("world/scoreboard.json");
    private static volatile boolean loaded = false;

    public static synchronized void reload() {
        OBJECTIVES.clear();
        SCORES.clear();
        DISPLAY.clear();
        ENABLED_TRIGGERS.clear();
        loaded = true;
        if (!Files.exists(FILE)) return;
        try {
            JsonObject root = new Gson().fromJson(Files.readString(FILE), JsonObject.class);
            if (root == null) return;
            if (root.has("objectives")) {
                for (var el : root.getAsJsonArray("objectives")) {
                    JsonObject o = el.getAsJsonObject();
                    OBJECTIVES.put(o.get("name").getAsString(), new Objective(
                        o.get("name").getAsString(),
                        o.has("criterion") ? o.get("criterion").getAsString() : "dummy",
                        o.has("displayName") ? o.get("displayName").getAsString() : null));
                    SCORES.put(o.get("name").getAsString(), new LinkedHashMap<>());
                }
            }
            if (root.has("scores")) {
                JsonObject sc = root.getAsJsonObject("scores");
                for (String obj : sc.keySet()) {
                    Map<String, Integer> m = SCORES.computeIfAbsent(obj, k -> new LinkedHashMap<>());
                    for (var e : sc.getAsJsonObject(obj).entrySet()) {
                        m.put(e.getKey(), e.getValue().getAsInt());
                    }
                }
            }
            if (root.has("display")) {
                JsonObject dp = root.getAsJsonObject("display");
                for (String k : dp.keySet()) {
                    DISPLAY.put(Integer.parseInt(k), dp.get(k).getAsString());
                }
            }
            if (root.has("enabledTriggers")) {
                for (var el : root.getAsJsonArray("enabledTriggers")) {
                    ENABLED_TRIGGERS.add(el.getAsString());
                }
            }
        } catch (Exception e) {
            System.err.println("[记分板] 读取 scoreboard.json 失败: " + e.getMessage());
        }
        recomputeFlags();
    }

    private static void ensureLoaded() {
        if (!loaded) reload();
    }

    private static synchronized void save() {
        try {
            Files.createDirectories(FILE.getParent());
            JsonObject root = new JsonObject();
            var arr = new com.google.gson.JsonArray();
            for (Objective o : OBJECTIVES.values()) {
                JsonObject oJ = new JsonObject();
                oJ.addProperty("name", o.name());
                oJ.addProperty("criterion", o.criterion());
                if (o.displayName() != null) oJ.addProperty("displayName", o.displayName());
                arr.add(oJ);
            }
            root.add("objectives", arr);
            JsonObject sc = new JsonObject();
            for (var e : SCORES.entrySet()) {
                JsonObject per = new JsonObject();
                for (var s : e.getValue().entrySet()) per.addProperty(s.getKey(), s.getValue());
                sc.add(e.getKey(), per);
            }
            root.add("scores", sc);
            JsonObject dp = new JsonObject();
            for (var e : DISPLAY.entrySet()) dp.addProperty(String.valueOf(e.getKey()), e.getValue());
            root.add("display", dp);
            var tg = new com.google.gson.JsonArray();
            ENABLED_TRIGGERS.forEach(tg::add);
            root.add("enabledTriggers", tg);
            Files.writeString(FILE, new GsonBuilder().setPrettyPrinting().create().toJson(root));
        } catch (IOException e) {
            System.err.println("[记分板] 写入 scoreboard.json 失败: " + e.getMessage());
        }
    }

    /** 判据基名: 原版允许同一类型多判据 (health / health.myid)。 */
    static String baseCriterion(String criterion) {
        if (criterion == null) return "dummy";
        int dot = criterion.indexOf('.');
        return dot < 0 ? criterion : criterion.substring(0, dot);
    }

    /** 是否存在需要游戏事件驱动的目标(避免每 tick 白扫描)。 */
    private static volatile boolean needsDeathCount = false;
    private static volatile boolean needsKillCount = false;
    private static volatile boolean needsStatTick = false;

    private static synchronized void recomputeFlags() {
        boolean death = false, kill = false, stat = false;
        for (Objective o : OBJECTIVES.values()) {
            switch (baseCriterion(o.criterion())) {
                case "deathCount" -> death = true;
                case "playerKillCount", "totalKillCount" -> kill = true;
                case "health", "food", "air", "level", "xp", "armor" -> stat = true;
                default -> { }
            }
        }
        needsDeathCount = death;
        needsKillCount = kill;
        needsStatTick = stat;
    }

    /** 计数型判据 +1(deathCount / playerKillCount / totalKillCount)。 */
    private static void bump(String baseCriterion, String holder) {
        if (holder == null) return;
        for (Objective o : OBJECTIVES.values()) {
            if (!baseCriterion.equals(baseCriterion(o.criterion()))) continue;
            Map<String, Integer> m = SCORES.get(o.name());
            if (m == null) continue;
            int v = m.getOrDefault(holder, 0) + 1;
            m.put(holder, v);
            sendScore(o.name(), holder, v);
        }
        save();
    }

    /** 玩家死亡: 本人 deathCount, 击杀者(若有) playerKillCount + totalKillCount。 */
    public static void onDeath(NetworkHandler victim, NetworkHandler killer) {
        ensureLoaded();
        if (!needsDeathCount && !needsKillCount) return;
        if (needsDeathCount) bump("deathCount", victim.username);
        if (needsKillCount && killer != null && killer != victim) {
            bump("playerKillCount", killer.username);
            bump("totalKillCount", killer.username);
        }
    }

    /** 玩家击杀生物: totalKillCount。 */
    public static void onMobKill(NetworkHandler killer) {
        ensureLoaded();
        if (!needsKillCount || killer == null) return;
        bump("totalKillCount", killer.username);
    }

    /** 状态型判据同步(原版每 tick 跟玩家属性; 这里每 5 tick, 且只在数值变化时发包)。 */
    public static void tickStats(NetworkHandler p) {
        ensureLoaded();
        if (!needsStatTick || p.data == null) return;
        if (com.CharunCore.server.Main.worldAge % 5 != 0) return;
        for (Objective o : OBJECTIVES.values()) {
            int want = switch (baseCriterion(o.criterion())) {
                case "health" -> (int) Math.ceil(p.health);
                case "armor" -> p.armorValue();
                case "food" -> p.data.food;
                case "air" -> p.data.airTicks;
                case "level" -> p.data.xpLevel;
                case "xp" -> p.data.xpTotal;
                default -> Integer.MIN_VALUE;
            };
            if (want == Integer.MIN_VALUE) continue;
            Map<String, Integer> m = SCORES.get(o.name());
            if (m == null || m.getOrDefault(p.username, Integer.MIN_VALUE) == want) continue;
            m.put(p.username, want);
            sendScore(o.name(), p.username, want);
        }
    }

    // ── 客户端同步 (与 plugin/api/Objective 使用同一套已核对过的包与线序) ──
    // 0x60 set_display_objective, 0x68 update_objective, 0x6C update_score, 0x29 reset_score。

    private static void toViewers(java.util.function.Consumer<NetworkHandler> send) {
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || !p.ctx.channel().isActive()) continue;
            send.accept(p);
        }
    }

    private static void sendObjective(Objective o, int method) {
        String display = o.displayName() == null || o.displayName().isEmpty() ? o.name() : o.displayName();
        final String name = o.name();
        toViewers(p -> p.sendPacket(p.ctx, 0x68, pb -> {
            pb.writeString(name);
            pb.writeByte(method);
            if (method == 0 || method == 2) {
                pb.writeAnonymousNbt(text(display));
                pb.writeByte(0);              // renderType: integer
                pb.writeBoolean(false);       // numberFormat 缺省
            }
        }));
    }

    private static void sendDisplay(int slot, String objective) {
        final String name = objective == null ? "" : objective;
        toViewers(p -> p.sendPacket(p.ctx, 0x60, pb -> {
            pb.writeVarInt(slot);
            pb.writeString(name);
        }));
    }

    private static void sendScore(String objective, String holder, int value) {
        toViewers(p -> p.sendPacket(p.ctx, 0x6C, pb -> {
            pb.writeString(holder);
            pb.writeString(objective);
            pb.writeVarInt(value);
            pb.writeBoolean(false);
            pb.writeBoolean(false);
        }));
    }

    private static void sendReset(String holder, String objective) {
        toViewers(p -> p.sendPacket(p.ctx, 0x29, pb -> {
            pb.writeString(holder);
            if (objective == null) pb.writeBoolean(false);
            else { pb.writeBoolean(true); pb.writeString(objective); }
        }));
    }

    /** 玩家进服时把当前 objective / 分数 / 显示槽整体下发(原版在 join 时同样这么做)。 */
    public static void syncTo(NetworkHandler p) {
        ensureLoaded();
        if (p == null || p.ctx == null || !p.ctx.channel().isActive()) return;
        for (Objective o : objectives()) {
            String display = o.displayName() == null || o.displayName().isEmpty()
                ? o.name() : o.displayName();
            p.sendPacket(p.ctx, 0x68, pb -> {
                pb.writeString(o.name());
                pb.writeByte(0);
                pb.writeAnonymousNbt(text(display));
                pb.writeByte(0);
                pb.writeBoolean(false);
            });
            for (var e : topEntries(o.name(), 4096)) {
                final String entry = e.getKey();
                final int value = e.getValue();
                p.sendPacket(p.ctx, 0x6C, pb -> {
                    pb.writeString(entry);
                    pb.writeString(o.name());
                    pb.writeVarInt(value);
                    pb.writeBoolean(false);
                    pb.writeBoolean(false);
                });
            }
        }
        for (int slot : new int[]{SLOT_LIST, SLOT_SIDEBAR, SLOT_BELOW_NAME}) {
            String obj = DISPLAY.get(slot);
            if (obj == null) continue;
            p.sendPacket(p.ctx, 0x60, pb -> {
                pb.writeVarInt(slot);
                pb.writeString(obj);
            });
        }
    }

    /** 原版展示位需要文本组件: {"text":"…"} 的 NBT 形式。 */
    private static NbtMap text(String content) {
        return NbtMap.builder().putString("text", content == null ? "" : content).build();
    }

    // ── objective ──

    /** 返回 null 表示成功, 否则返回失败原因。 */
    public static synchronized String addObjective(String name, String criterion, String displayName) {
        ensureLoaded();
        if (name == null || name.isEmpty()) return "objective 名称不能为空";
        if (name.length() > 16) return "objective 名称最长 16 字符(原版限制): " + name;
        if (OBJECTIVES.containsKey(name)) return "objective 已存在: " + name;
        Objective obj = new Objective(name, criterion == null ? "dummy" : criterion, displayName);
        OBJECTIVES.put(name, obj);
        SCORES.put(name, new LinkedHashMap<>());
        recomputeFlags();
        sendObjective(obj, 0);
        save();
        return null;
    }

    public static synchronized String removeObjective(String name) {
        ensureLoaded();
        if (!OBJECTIVES.containsKey(name)) return "objective 不存在: " + name;
        OBJECTIVES.remove(name);
        SCORES.remove(name);
        DISPLAY.values().removeIf(v -> v.equals(name));
        ENABLED_TRIGGERS.removeIf(t -> t.endsWith("|" + name));
        recomputeFlags();
        sendObjective(new Objective(name, "dummy", null), 1);
        save();
        return null;
    }

    public static Objective objective(String name) {
        ensureLoaded();
        return OBJECTIVES.get(name);
    }

    public static List<Objective> objectives() {
        ensureLoaded();
        return new ArrayList<>(OBJECTIVES.values());
    }

    public static String displayNameOf(String name) {
        Objective o = objective(name);
        if (o == null) return name;
        return o.displayName() == null || o.displayName().isEmpty() ? o.name() : o.displayName();
    }

    // ── scores ──

    public static synchronized int setScore(String objective, String holder, int value) {
        ensureLoaded();
        if (!SCORES.containsKey(objective)) return value;
        SCORES.get(objective).put(holder, value);
        sendScore(objective, holder, value);
        save();
        return value;
    }

    public static synchronized int addScore(String objective, String holder, int delta) {
        ensureLoaded();
        Map<String, Integer> m = SCORES.get(objective);
        if (m == null) return 0;
        // 无分数按 0 起算(原版一致): 不能用 getScore 的 MIN_VALUE 哨兵做加法
        int v = m.getOrDefault(holder, 0) + delta;
        m.put(holder, v);
        sendScore(objective, holder, v);
        save();
        return v;
    }

    public static int getScore(String objective, String holder) {
        ensureLoaded();
        Map<String, Integer> m = SCORES.get(objective);
        if (m == null) return Integer.MIN_VALUE;
        Integer v = m.get(holder);
        return v == null ? Integer.MIN_VALUE : v;
    }

    public static boolean hasScore(String objective, String holder) {
        ensureLoaded();
        Map<String, Integer> m = SCORES.get(objective);
        return m != null && m.containsKey(holder);
    }

    public static synchronized boolean removeScore(String objective, String holder) {
        ensureLoaded();
        Map<String, Integer> m = SCORES.get(objective);
        if (m == null || !m.containsKey(holder)) return false;
        m.remove(holder);
        ENABLED_TRIGGERS.removeIf(t -> t.equals(holder + "|" + objective));
        sendReset(holder, objective);
        save();
        return true;
    }

    public static synchronized int resetPlayer(String holder) {
        ensureLoaded();
        int n = 0;
        for (Map<String, Integer> m : SCORES.values()) {
            if (m.remove(holder) != null) n++;
        }
        ENABLED_TRIGGERS.removeIf(t -> t.startsWith(holder + "|"));
        if (n > 0) {
            sendReset(holder, null);
            save();
        }
        return n;
    }

    /** 某 objective 的全部分数(按分数降序, 与原版列表一致)。 */
    public static List<Map.Entry<String, Integer>> topEntries(String objective, int limit) {
        ensureLoaded();
        Map<String, Integer> m = SCORES.get(objective);
        List<Map.Entry<String, Integer>> out = m == null
            ? new ArrayList<>() : new ArrayList<>(m.entrySet());
        out.sort((x, y) -> Integer.compare(y.getValue(), x.getValue()));
        return out.size() > limit ? out.subList(0, limit) : out;
    }

    public static Map<String, Integer> entriesOf(String holder) {
        ensureLoaded();
        Map<String, Integer> out = new LinkedHashMap<>();
        for (var e : SCORES.entrySet()) {
            Integer v = e.getValue().get(holder);
            if (v != null) out.put(e.getKey(), v);
        }
        return out;
    }

    // ── display slots ──

    public static synchronized String setDisplay(int slot, String objective) {
        ensureLoaded();
        if (objective != null && !OBJECTIVES.containsKey(objective)) {
            return "objective 不存在: " + objective;
        }
        if (objective == null) DISPLAY.remove(slot);
        else DISPLAY.put(slot, objective);
        sendDisplay(slot, objective);
        save();
        return null;
    }

    public static String displayObjective(int slot) {
        ensureLoaded();
        return DISPLAY.get(slot);
    }

    // ── trigger ──

    public static synchronized void enableTrigger(String holder, String objective) {
        ensureLoaded();
        ENABLED_TRIGGERS.add(holder + "|" + objective);
    }

    public static boolean isTriggerEnabled(String holder, String objective) {
        ensureLoaded();
        return ENABLED_TRIGGERS.contains(holder + "|" + objective);
    }

    /** 原版 /trigger 用后即关(需要再次 enable 才能再触发)。 */
    public static synchronized void disableTrigger(String holder, String objective) {
        ensureLoaded();
        ENABLED_TRIGGERS.remove(holder + "|" + objective);
    }
}
