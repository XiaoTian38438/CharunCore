package com.CharunCore.server.plugin.messaging;

import com.CharunCore.server.plugin.api.Player;

/** 插件消息通道入站监听器（对标 Paper/Bukkit {@code PluginMessageListener}）。 */
@FunctionalInterface
public interface PluginMessageListener {

    void onPluginMessageReceived(String channel, Player player, byte[] message);
}
