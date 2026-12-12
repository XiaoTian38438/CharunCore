package com.CharunCore.server.plugin.api;

import com.CharunCore.server.command.BanList;
import com.CharunCore.server.command.OpList;
import com.CharunCore.server.network.MojangProfileService;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.PlayerData;
import com.CharunCore.server.world.PlayerDataManager;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.UUID;

/**
 * 离线玩家门面（对标 Paper/Bukkit {@code org.bukkit.OfflinePlayer}）。
 * <p>在线时直接委托在线玩家数据；离线时从 {@code world/playerdata/<uuid>.dat} 读写并在 PDC 修改后支持 {@link #saveData()}。
 */
public final class OfflinePlayer {

    private final UUID uuid;
    private final String name;
    private PlayerData cachedOfflineData;

    private OfflinePlayer(UUID uuid, String name) {
        this.uuid = uuid;
        this.name = name;
    }

    public static OfflinePlayer of(UUID uuid) {
        NetworkHandler online = uuid == null ? null : NetworkHandler.players.get(uuid);
        if (online != null) return new OfflinePlayer(online.uuid, online.username);
        return new OfflinePlayer(uuid, null);
    }

    public static OfflinePlayer of(String name) {
        if (name == null || name.isBlank()) return null;
        NetworkHandler online = NetworkHandler.player(name);
        if (online != null) return new OfflinePlayer(online.uuid, online.username);
        var cached = MojangProfileService.cachedProfile(name);
        if (cached.isPresent()) {
            return new OfflinePlayer(cached.get().uuid(), cached.get().name());
        }
        UUID offlineUuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        return new OfflinePlayer(offlineUuid, name);
    }

    public UUID getUniqueId() { return uuid; }
    public String getName() {
        NetworkHandler online = getOnlineHandle();
        return online != null ? online.username : name;
    }

    public boolean isOnline() {
        NetworkHandler h = getOnlineHandle();
        return h != null && h.ctx != null && h.ctx.channel().isActive();
    }

    public Player getPlayer() {
        NetworkHandler h = getOnlineHandle();
        return h == null ? null : new Player(h);
    }

    public boolean isOp() {
        return OpList.level(uuid, getName()) > 0;
    }

    public void setOp(boolean op) {
        String n = getName();
        if (n == null) return;
        if (op) OpList.addOp(uuid, n, 4);
        else OpList.removeOp(n);
    }

    public boolean isBanned() {
        return BanList.checkBanned(uuid, getName()) != null;
    }

    public boolean hasPlayedBefore() {
        if (isOnline()) return true;
        return uuid != null && new java.io.File("world/playerdata/" + uuid + ".dat").exists();
    }

    /** 读写该玩家的持久数据（离线也可读写；修改后建议调用 {@link #saveData()}）。 */
    public PersistentDataContainer getPersistentDataContainer() {
        NetworkHandler online = getOnlineHandle();
        if (online != null && online.data != null) {
            if (online.data.pluginData == null) online.data.pluginData = new HashMap<>();
            return new PersistentDataContainer(online.data.pluginData);
        }
        PlayerData d = ensureOfflineData();
        if (d.pluginData == null) d.pluginData = new HashMap<>();
        return new PersistentDataContainer(d.pluginData);
    }

    public void saveData() {
        NetworkHandler online = getOnlineHandle();
        if (online != null && online.data != null && online.uuid != null) {
            PlayerDataManager.save(online.uuid, online.data);
            return;
        }
        if (uuid != null && cachedOfflineData != null) {
            PlayerDataManager.save(uuid, cachedOfflineData);
        }
    }

    private NetworkHandler getOnlineHandle() {
        if (uuid != null) {
            NetworkHandler h = NetworkHandler.players.get(uuid);
            if (h != null) return h;
        }
        return name != null ? NetworkHandler.player(name) : null;
    }

    private PlayerData ensureOfflineData() {
        if (cachedOfflineData != null) return cachedOfflineData;
        PlayerData loaded = uuid != null ? PlayerDataManager.load(uuid) : null;
        cachedOfflineData = loaded != null ? loaded : new PlayerData();
        return cachedOfflineData;
    }
}
