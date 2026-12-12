package com.CharunCore.server.plugin.messaging;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.plugin.Plugin;
import com.CharunCore.server.plugin.api.Player;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 插件自定义通信通道总线（对标 Paper/Bukkit {@code Messenger}）。
 * <p>入站由 Play `0x15 custom_payload` 触发分发；出站下发 Play `0x18 custom_payload`。
 */
public final class Messenger {

    public static final int MAX_CHANNEL_SIZE = 32767;

    private record IncomingReg(Plugin plugin, String channel, PluginMessageListener listener) {}

    private final Map<Plugin, Set<String>> outgoing = new ConcurrentHashMap<>();
    private final Map<String, List<IncomingReg>> incoming = new ConcurrentHashMap<>();

    public void registerOutgoingPluginChannel(Plugin plugin, String channel) {
        if (plugin == null || channel == null || channel.isBlank()) return;
        outgoing.computeIfAbsent(plugin, k -> ConcurrentHashMap.newKeySet()).add(channel);
    }

    public void unregisterOutgoingPluginChannel(Plugin plugin, String channel) {
        if (plugin == null) return;
        Set<String> set = outgoing.get(plugin);
        if (set != null) set.remove(channel);
    }

    public void unregisterOutgoingPluginChannel(Plugin plugin) {
        if (plugin != null) outgoing.remove(plugin);
    }

    public boolean isOutgoingChannelRegistered(Plugin plugin, String channel) {
        Set<String> set = outgoing.get(plugin);
        return set != null && set.contains(channel);
    }

    public void registerIncomingPluginChannel(Plugin plugin, String channel, PluginMessageListener listener) {
        if (plugin == null || channel == null || channel.isBlank() || listener == null) return;
        incoming.computeIfAbsent(channel, k -> new CopyOnWriteArrayList<>())
                .add(new IncomingReg(plugin, channel, listener));
    }

    public void unregisterIncomingPluginChannel(Plugin plugin, String channel, PluginMessageListener listener) {
        List<IncomingReg> list = incoming.get(channel);
        if (list != null) list.removeIf(r -> r.plugin() == plugin && r.listener() == listener);
    }

    public void unregisterIncomingPluginChannel(Plugin plugin, String channel) {
        List<IncomingReg> list = incoming.get(channel);
        if (list != null) list.removeIf(r -> r.plugin() == plugin);
    }

    public void unregisterIncomingPluginChannel(Plugin plugin) {
        if (plugin == null) return;
        incoming.values().forEach(list -> list.removeIf(r -> r.plugin() == plugin));
        incoming.entrySet().removeIf(e -> e.getValue().isEmpty());
    }

    public Set<String> getOutgoingChannels(Plugin plugin) {
        Set<String> set = outgoing.get(plugin);
        return set == null ? Set.of() : Collections.unmodifiableSet(new HashSet<>(set));
    }

    public Set<String> getIncomingChannels() {
        return Collections.unmodifiableSet(new HashSet<>(incoming.keySet()));
    }

    public void sendPluginMessage(Plugin source, Player player, String channel, byte[] message) {
        if (source == null || player == null || channel == null || message == null) return;
        if (message.length > MAX_CHANNEL_SIZE) {
            throw new IllegalArgumentException("PluginMessage 超过最大长度 " + MAX_CHANNEL_SIZE);
        }
        NetworkHandler h = player.getHandle();
        if (h == null || h.ctx == null || !h.ctx.channel().isActive()) return;
        h.sendPacket(h.ctx, 0x18, pb -> {
            pb.writeString(channel);
            pb.writeRawBytes(message);
        });
    }

    public void dispatchIncoming(NetworkHandler handle, String channel, byte[] payload) {
        if (handle == null || channel == null) return;
        List<IncomingReg> list = incoming.get(channel);
        if (list == null || list.isEmpty()) return;
        Player player = new Player(handle);
        for (IncomingReg reg : list) {
            if (reg.plugin() != null && !reg.plugin().isEnabled()) continue;
            try {
                reg.listener().onPluginMessageReceived(channel, player, payload);
            } catch (Throwable t) {
                System.err.println("[Messenger] 通道 " + channel + " 监听器异常: " + t);
            }
        }
    }
}
