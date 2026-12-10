package com.CharunCore.server.world;

import com.CharunCore.server.network.NetworkHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 服务端 Boss 血条（= 原版 `CustomBossEvent`(`anv`) + `BossEvent`(`ccs`) + `BossBarCommands`(`aog`) 的状态侧）。
 *
 * <h2>真值（全部取自 `javap -c` / CFR）</h2>
 * <pre>
 *   anv(ResourceLocation id, Component name)
 *       super(name, color = ccs.a.g = WHITE(6), overlay = ccs.b.a = PROGRESS(0));
 *       value = 0;  max = 100;
 *   包里的 UUID = BossEvent 的 id（`axb` 构造器传 `Mth.createInsecureUUID(random)`，**随机**，
 *                 与 ResourceLocation 无关，只在生命周期内稳定）
 *   progress = clamp(value / max, 0, 1)      ← 注意是**比例**，不是 value
 * </pre>
 * ★★★ **默认色是 WHITE(6)**，不是 PURPLE(5) —— 凭印象写会差一格。
 * ★ 默认 `value = 0`、`max = 100`（所以新建的血条是空的，不是满的）。
 *
 * <h2>visible 语义（`ccs.d(boolean)`）</h2>
 * `visible` 变化时：`true` ⇒ 给所有观众发 **ADD**；`false` ⇒ 给所有观众发 **REMOVE**。
 * 也就是说隐藏 = 从客户端彻底移除，不是"透明度 0"。
 *
 * <h2>★ 与原版一致的三条命令级约束</h2>
 * <ol>
 *   <li>`set value <n>` 若 `value` 未变 ⇒ 报错（`aog.a(ed,anv,int)` 里 `bar.c()==n` 就 throw）</li>
 *   <li>`set max <n>` 同理</li>
 *   <li>`set visible <b>` 同理</li>
 * </ol>
 * 这些约束放在命令层（本类的 setter 只负责改状态 + 发包）。
 */
public final class BossBarManager {

    private BossBarManager() {}

    /** 一条 Boss 血条。 */
    public static final class Bar {
        /** 命令里的 id（`namespace:path`）。 */
        public final String id;
        /** 包里的 UUID（原版随机生成，生命周期内不变）。 */
        public final UUID uuid;
        public String name;
        /** `ccs$a` 序号：0 PINK … 5 PURPLE、6 WHITE。 */
        public int color = 6;
        /** `ccs$b` 序号：0 PROGRESS、1 NOTCHED_6 … 4 NOTCHED_20。 */
        public int overlay = 0;
        public int value = 0;
        public int max = 100;
        public boolean visible = true;
        /** 观众（玩家 UUID，原版 `Set<UUID>`）。 */
        public final Set<UUID> players = new LinkedHashSet<>();

        Bar(String id, String name) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.uuid = UUID.randomUUID();
        }

        /** 客户端要的 0..1 比例（原版 `clamp(value/max, 0, 1)`）。 */
        public float progress() {
            if (max <= 0) return 0.0f;
            float p = (float) value / (float) max;
            if (p < 0.0f) return 0.0f;
            if (p > 1.0f) return 1.0f;
            return p;
        }
    }

    /** 全部血条（保持创建序，`/bossbar list` 用）。 */
    private static final Map<String, Bar> bars = new LinkedHashMap<>();

    /** 【#106 红测开关】复现旧行为：`/bossbar` 完全不存在。 */
    static final boolean LEGACY_NO_BOSSBAR = Boolean.getBoolean("charun.legacyBossbar");

    // ── 查询 ────────────────────────────────────────────────────────────

    public static Bar get(String id) {
        if (LEGACY_NO_BOSSBAR) return null;
        return bars.get(normalizeId(id));
    }

    public static List<Bar> all() {
        if (LEGACY_NO_BOSSBAR) return List.of();
        return new ArrayList<>(bars.values());
    }

    public static int size() { return all().size(); }

    /** 规范化 id：缺命名空间补 `minecraft:`（原版 `ResourceLocation.parse` 同义）。 */
    public static String normalizeId(String raw) {
        String n = raw == null ? "" : raw.trim();
        if (n.isEmpty()) return "minecraft:";
        return n.indexOf(':') >= 0 ? n : "minecraft:" + n;
    }

    // ── 增删 ────────────────────────────────────────────────────────────

    /**
     * `/bossbar add <id> <name>`。
     *
     * @return null = id 已存在
     */
    public static Bar add(String id, String name) {
        String key = normalizeId(id);
        if (bars.containsKey(key)) return null;
        Bar b = new Bar(key, name);
        bars.put(key, b);
        return b;
    }

    /** `/bossbar remove <id>`：先给所有观众发 REMOVE，再丢弃。 */
    public static boolean remove(String id) {
        Bar b = bars.remove(normalizeId(id));
        if (b == null) return false;
        for (UUID u : b.players) send(u, b, NetworkHandler.BOSS_REMOVE);
        b.players.clear();
        return true;
    }

    // ── 修改（只改状态 + 发包；"值未变就报错"的约束在命令层）───────────

    public static void setName(Bar b, String name) {
        b.name = name == null ? "" : name;
        broadcast(b, NetworkHandler.BOSS_UPDATE_NAME);
    }

    public static void setColor(Bar b, int color) {
        b.color = color;
        broadcast(b, NetworkHandler.BOSS_UPDATE_STYLE);
    }

    public static void setOverlay(Bar b, int overlay) {
        b.overlay = overlay;
        broadcast(b, NetworkHandler.BOSS_UPDATE_STYLE);
    }

    /** 改 value；进度随之重算并广播（`UPDATE_PROGRESS` 只带 float 比例）。 */
    public static void setValue(Bar b, int value) {
        b.value = value;
        broadcast(b, NetworkHandler.BOSS_UPDATE_PROGRESS);
    }

    public static void setMax(Bar b, int max) {
        b.max = max;
        broadcast(b, NetworkHandler.BOSS_UPDATE_PROGRESS);
    }

    /** 显示/隐藏：隐藏 = 给所有观众发 REMOVE；显示 = 发 ADD（原版 `ccs.d(boolean)`）。 */
    public static void setVisible(Bar b, boolean visible) {
        b.visible = visible;
        for (UUID u : new ArrayList<>(b.players)) {
            send(u, b, visible ? NetworkHandler.BOSS_ADD : NetworkHandler.BOSS_REMOVE);
        }
    }

    /**
     * `/bossbar set <id> players [<targets>]`：把观众集合替换为给定集合。
     *
     * <p>只给**差集**发包（原版 `anv.a(Collection)` 也是先算两个差集）。
     *
     * @param targets 新的观众（UUID）
     */
    public static void setPlayers(Bar b, Set<UUID> targets) {
        List<UUID> toRemove = new ArrayList<>();
        for (UUID u : b.players) if (!targets.contains(u)) toRemove.add(u);
        List<UUID> toAdd = new ArrayList<>();
        for (UUID u : targets) if (!b.players.contains(u)) toAdd.add(u);
        for (UUID u : toRemove) {
            b.players.remove(u);
            send(u, b, NetworkHandler.BOSS_REMOVE);
        }
        for (UUID u : toAdd) {
            b.players.add(u);
            if (b.visible) send(u, b, NetworkHandler.BOSS_ADD);
        }
    }

    /** 玩家登出：从所有血条观众里摘掉（不发包，人已经走了）。 */
    public static void onPlayerQuit(UUID player) {
        for (Bar b : bars.values()) b.players.remove(player);
    }

    /** 玩家登录：把它加回"本应在看"的血条（原版登录时按 visible 重发 ADD）。 */
    public static void onPlayerJoin(NetworkHandler p) {
        if (p == null || p.ctx == null) return;
        for (Bar b : bars.values()) {
            if (b.players.contains(p.uuid) && b.visible) send(p.uuid, b, NetworkHandler.BOSS_ADD);
        }
    }

    /** 清空（用例隔离用）。 */
    public static void reset() {
        bars.clear();
    }

    // ── 发包 ────────────────────────────────────────────────────────────

    private static void broadcast(Bar b, int op) {
        if (!b.visible && op != NetworkHandler.BOSS_REMOVE) return;   // 隐藏时不发更新
        for (UUID u : new ArrayList<>(b.players)) send(u, b, op);
    }

    private static void send(UUID playerId, Bar b, int op) {
        NetworkHandler p = NetworkHandler.players.get(playerId);
        if (p == null || p.ctx == null || !p.ctx.channel().isActive()) return;
        p.sendPacket(p.ctx, 0x09, pb -> NetworkHandler.writeBossEvent(
            pb, b.uuid, op, b.name, b.progress(), b.color, b.overlay, 0));
    }
}
