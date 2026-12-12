package com.CharunCore.server.plugin;

import com.CharunCore.server.plugin.api.BossBar;
import com.CharunCore.server.plugin.api.Inventory;
import com.CharunCore.server.plugin.api.OfflinePlayer;
import com.CharunCore.server.plugin.api.Player;
import com.CharunCore.server.plugin.api.Scoreboard;
import com.CharunCore.server.plugin.api.World;
import com.CharunCore.server.plugin.command.CommandSender;
import com.CharunCore.server.plugin.command.PluginCommand;
import com.CharunCore.server.plugin.messaging.Messenger;
import com.CharunCore.server.plugin.scheduler.ServerScheduler;
import com.CharunCore.server.plugin.service.ServicesManager;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 全局静态插件入口门面（对标 Paper/Bukkit {@code org.bukkit.Bukkit}）。
 */
public final class Bukkit {

    private Bukkit() {}

    public static Server getServer() { return Server.get(); }
    public static PluginManager getPluginManager() { return Server.get().getPluginManager(); }
    public static ServerScheduler getScheduler() { return Server.get().getScheduler(); }
    public static ServicesManager getServicesManager() { return Server.get().getServicesManager(); }
    public static Messenger getMessenger() { return Server.get().getMessenger(); }
    public static CommandSender getConsoleSender() { return Server.get().getConsoleSender(); }

    public static List<Player> getOnlinePlayers() {
        var raw = Server.get().getOnlinePlayers();
        List<Player> out = new ArrayList<>(raw.size());
        raw.forEach(h -> out.add(new Player(h)));
        return out;
    }

    public static Player getPlayer(String name) {
        return Player.wrap(Server.get().getPlayer(name));
    }

    public static Player getPlayer(UUID uuid) {
        return Player.wrap(Server.get().getPlayer(uuid));
    }

    public static OfflinePlayer getOfflinePlayer(String name) {
        return OfflinePlayer.of(name);
    }

    public static OfflinePlayer getOfflinePlayer(UUID uuid) {
        return OfflinePlayer.of(uuid);
    }

    public static List<World> getWorlds() { return Server.get().getWorlds(); }
    public static World getWorld(String name) { return Server.get().getWorld(name); }

    public static void broadcastMessage(String message) { Server.get().broadcast(message); }
    public static void broadcastMessage(String message, String color) { Server.get().broadcast(message, color); }

    public static boolean dispatchCommand(CommandSender sender, String commandLine) {
        return Server.get().dispatchCommand(sender, commandLine);
    }

    public static PluginCommand getPluginCommand(String name) {
        return Server.get().getPluginManager().getCommand(name);
    }

    public static Inventory createInventory(int size, String title) {
        return Server.get().createInventory(size, title);
    }

    public static BossBar createBossBar(String title, BossBar.Color color, BossBar.Style style, float progress) {
        return Server.get().createBossBar(title, color, style, progress);
    }

    public static Scoreboard createScoreboard() {
        return Server.get().createScoreboard();
    }

    public static String getVersion() { return Server.get().getVersion(); }
    public static String getName() { return Server.get().getName(); }
    public static int getMaxPlayers() { return Server.get().getMaxPlayers(); }
    public static void shutdown() { Server.get().shutdown(); }
    public static void reload() { Server.get().reloadPlugins(); }
}
