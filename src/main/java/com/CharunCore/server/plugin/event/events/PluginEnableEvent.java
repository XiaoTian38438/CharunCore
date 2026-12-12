package com.CharunCore.server.plugin.event.events;

import com.CharunCore.server.plugin.Plugin;
import com.CharunCore.server.plugin.event.Event;

/** 插件启用事件（对标 Paper/Bukkit {@code PluginEnableEvent}）。 */
public final class PluginEnableEvent extends Event {
    private final Plugin plugin;

    public PluginEnableEvent(Plugin plugin) { this.plugin = plugin; }

    public Plugin getPlugin() { return plugin; }
}
