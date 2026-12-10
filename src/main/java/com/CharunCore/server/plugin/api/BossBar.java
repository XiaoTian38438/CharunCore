package com.CharunCore.server.plugin.api;

import com.CharunCore.server.network.NetworkHandler;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * BossBar（插件 API）：原版 `boss_event`(0x09) 直发。addPlayer 后进度/标题变更实时同步。
 *
 * <p>★★★ 包体一律走 {@link NetworkHandler#writeBossEvent} —— **同一份线格式只能有一处实现**
 * （服务端 `/bossbar` 命令用 {@code BossBarManager}，两者共用同一个 writer）。
 * 本类只按"插件 API 的形状"（随机 UUID + 观众集合 + 即时发包）包装它。
 *
 * <p>★ 与 `/bossbar` 命令的区别：本类 id 是**随机 UUID**（插件自己持有），
 * 命令侧 id 是 `ResourceLocation`（玩家可输入）。两者互不影响。
 */
public final class BossBar {

    /** 原版 `BossBarColor`（`ccs$a`）序号：PINK 0 / BLUE 1 / RED 2 / GREEN 3 / YELLOW 4 / PURPLE 5 / WHITE 6。 */
    public enum Color { PINK, BLUE, RED, GREEN, YELLOW, PURPLE, WHITE }

    /**
     * 原版 `BossBarOverlay`（`ccs$b`）序号：**PROGRESS** 0 / NOTCHED_6 1 / NOTCHED_10 2 /
     * NOTCHED_12 3 / NOTCHED_20 4。
     *
     * <p>★ 第 0 项原版叫 **PROGRESS**；这里沿用历史名 `SOLID`（**序号 0 不变**，
     * 只是常量名不同，插件源码无需改动）。
     */
    public enum Style { SOLID, NOTCHED_6, NOTCHED_10, NOTCHED_12, NOTCHED_20 }

    private final UUID id = UUID.randomUUID();
    private final Map<NetworkHandler, Boolean> viewers = new ConcurrentHashMap<>();
    private volatile String title;
    private volatile Color color = Color.PURPLE;
    private volatile Style style = Style.SOLID;
    private volatile float progress = 1.0f;

    public BossBar(String title, Color color, Style style, float progress) {
        this.title = title == null ? "" : title;
        if (color != null) this.color = color;
        if (style != null) this.style = style;
        this.progress = clamp(progress);
    }

    private static float clamp(float p) {
        return Math.max(0.0f, Math.min(1.0f, p));
    }

    /** 按 operation 发一包（字段由 {@code writeBossEvent} 统一裁剪）。 */
    private void emit(NetworkHandler player, int op) {
        if (player == null || player.ctx == null) return;
        player.sendPacket(player.ctx, 0x09, pb -> NetworkHandler.writeBossEvent(
            pb, id, op, title, progress, color.ordinal(), style.ordinal(), 0));
    }

    public void addPlayer(NetworkHandler player) {
        if (player == null || player.ctx == null || viewers.put(player, true) != null) return;
        emit(player, NetworkHandler.BOSS_ADD);
    }

    public void removePlayer(NetworkHandler player) {
        if (player == null || viewers.remove(player) == null) return;
        emit(player, NetworkHandler.BOSS_REMOVE);
    }

    public void removeAll() {
        for (NetworkHandler p : Set.copyOf(viewers.keySet())) removePlayer(p);
    }

    public String getTitle() { return title; }

    public void setTitle(String title) {
        this.title = title == null ? "" : title;
        for (NetworkHandler p : viewers.keySet()) emit(p, NetworkHandler.BOSS_UPDATE_NAME);
    }

    public float getProgress() { return progress; }

    public void setProgress(float progress) {
        this.progress = clamp(progress);
        for (NetworkHandler p : viewers.keySet()) emit(p, NetworkHandler.BOSS_UPDATE_PROGRESS);
    }

    public void setColor(Color color) {
        if (color != null) this.color = color;
        sendStyle();
    }

    public void setStyle(Style style) {
        if (style != null) this.style = style;
        sendStyle();
    }

    private void sendStyle() {
        for (NetworkHandler p : viewers.keySet()) emit(p, NetworkHandler.BOSS_UPDATE_STYLE);
    }
}
