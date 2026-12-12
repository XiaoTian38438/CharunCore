package com.CharunCore.server.plugin.event.events;

import com.CharunCore.server.plugin.Plugin;
import com.CharunCore.server.plugin.event.Event;

/** 插件禁用事件（对标 Paper/Bukkit {@code PluginDisableEvent}）。 */
public final class PluginDisableEvent extends Event {
    private final Plugin plugin;

    public PluginDisableEvent(Plugin plugin) { this.plugin = plugin; }

    public Plugin getPlugin() { return plugin; }
}
