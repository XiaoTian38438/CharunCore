package com.CharunCore.server.command;

import com.CharunCore.server.ServerConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 白名单 (whitelist.json, 原版字段名 uuid/name)。
 * server.properties 的 white-list 开关由 ServerConfig.whiteList 承载, /whitelist on|off 会同时持久化它。
 * 与原版一致: 开关打开后非白名单玩家一律拒绝 —— 原版也不给 OP 走后门,
 * 所以开启前要把自己先加进去(控制台同样可以加)。
 */
public final class WhiteList {

    public record Entry(String name, UUID uuid) {}

    private static final Path FILE = Path.of("whitelist.json");
    private static final List<Entry> ENTRIES = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static volatile boolean loaded = false;

    private WhiteList() {}

    private static void ensureLoaded() {
        if (loaded) return;
        synchronized (WhiteList.class) {
            if (loaded) return;
            reload();
        }
    }

    /** /whitelist reload: 重新读文件(在线玩家不重判, 与原版一致)。 */
    public static int reload() {
        ENTRIES.clear();
        if (Files.exists(FILE)) {
            try {
                com.google.gson.JsonArray arr = com.google.gson.JsonParser
                    .parseString(Files.readString(FILE)).getAsJsonArray();
                for (com.google.gson.JsonElement el : arr) {
                    com.google.gson.JsonObject o = el.getAsJsonObject();
                    UUID uuid = null;
                    try {
                        if (o.has("uuid") && !o.get("uuid").isJsonNull()) {
                            uuid = UUID.fromString(o.get("uuid").getAsString());
                        }
                    } catch (IllegalArgumentException ignored) { }
                    if (o.has("name")) ENTRIES.add(new Entry(o.get("name").getAsString(), uuid));
                }
            } catch (Exception e) {
                System.err.println("[白名单] 读取 whitelist.json 失败: " + e.getMessage());
            }
        }
        loaded = true;
        return ENTRIES.size();
    }

    public static boolean enabled() {
        return ServerConfig.whiteList;
    }

    /** 开关并持久化到 server.properties(原版行为: 重启动后保持)。 */
    public static void setEnabled(boolean on) {
        ServerConfig.whiteList = on;
        ServerConfig.persist();
    }

    public static List<Entry> entries() {
        ensureLoaded();
        return new ArrayList<>(ENTRIES);
    }

    public static boolean isWhitelisted(UUID uuid, String name) {
        ensureLoaded();
        for (Entry e : ENTRIES) {
            if (uuid != null && e.uuid() != null && e.uuid().equals(uuid)) return true;
            if (name != null && e.name().equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    /** 加入: 在线玩家按名取真实 UUID; 离线则只记名字(UUID 留空, 原版允许)。 */
    public static boolean add(String nameOrUuid) {
        ensureLoaded();
        String key = nameOrUuid.trim();
        if (key.isEmpty()) return false;
        for (Entry e : ENTRIES) {
            if (e.name().equalsIgnoreCase(key)) return false;
        }
        UUID uuid = null;
        String name = key;
        var online = com.CharunCore.server.network.NetworkHandler.player(key);
        if (online != null) { uuid = online.uuid; name = online.username; }
        else {
            try {
                if (key.length() == 32 || key.contains("-")) {
                    uuid = UUID.fromString(key.length() == 32
                        ? key.replaceFirst("([0-9a-fA-F]{8})([0-9a-fA-F]{4})([0-9a-fA-F]{4})([0-9a-fA-F]{4})(.+)",
                            "$1-$2-$3-$4-$5") : key);
                }
            } catch (IllegalArgumentException ignored) { }
        }
        ENTRIES.add(new Entry(name, uuid));
        save();
        return true;
    }

    public static boolean remove(String nameOrUuid) {
        ensureLoaded();
        boolean removed = ENTRIES.removeIf(e ->
            e.name().equalsIgnoreCase(nameOrUuid.trim())
                || (e.uuid() != null && e.uuid().toString().equalsIgnoreCase(nameOrUuid.trim())));
        if (removed) save();
        return removed;
    }

    private static void save() {
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        for (Entry e : ENTRIES) {
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            o.addProperty("uuid", e.uuid() == null ? "" : e.uuid().toString());
            o.addProperty("name", e.name());
            arr.add(o);
        }
        try {
            Files.writeString(FILE, new com.google.gson.GsonBuilder().setPrettyPrinting()
                .create().toJson(arr));
        } catch (IOException ex) {
            System.err.println("[白名单] 写入 whitelist.json 失败: " + ex.getMessage());
        }
    }
}
