package com.CharunCore.server.plugin.api;

import com.CharunCore.server.network.NetworkHandler;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 插件权限节点（对标 Paper/Bukkit 权限系统）:
 * <ul>
 *   <li>支持默认值 {@code everyone(true)} / {@code op} / {@code not_op} / {@code nobody(false)}</li>
 *   <li>支持通配符（{@code *} 与 {@code prefix.*}）</li>
 *   <li>支持 {@code children} 父子节点继承关系</li>
 *   <li>支持玩家运行时显式附件授权/撤销</li>
 * </ul>
 */
public final class PermissionManager {

    public enum Default { EVERYONE, OP, NOT_OP, NOBODY }

    public record Permission(String name, Default def, String owner, Map<String, Boolean> children) {}

    private static final Map<String, Permission> PERMISSIONS = new ConcurrentHashMap<>();
    private static final Map<String, Default> NODES = new ConcurrentHashMap<>();
    private static final Map<UUID, Map<String, Boolean>> ATTACHMENTS = new ConcurrentHashMap<>();

    private PermissionManager() {}

    public static void register(String node, Default def) {
        register(node, def, null, Map.of());
    }

    public static void register(String node, Default def, String ownerPlugin, Map<String, Boolean> children) {
        if (node == null || node.isBlank()) return;
        String key = node.toLowerCase();
        Default d = def == null ? Default.OP : def;
        Map<String, Boolean> cleanChildren = new HashMap<>();
        if (children != null) {
            children.forEach((k, v) -> {
                if (k != null && v != null) cleanChildren.put(k.toLowerCase(), v);
            });
        }
        NODES.put(key, d);
        PERMISSIONS.put(key, new Permission(key, d,
                ownerPlugin == null ? null : ownerPlugin.toLowerCase(),
                Collections.unmodifiableMap(cleanChildren)));
    }

    public static void unregisterPlugin(String pluginNameOrPrefix) {
        if (pluginNameOrPrefix == null) return;
        String key = pluginNameOrPrefix.toLowerCase();
        Set<String> removed = new HashSet<>();
        PERMISSIONS.entrySet().removeIf(e -> {
            boolean match = key.equals(e.getValue().owner()) || e.getKey().startsWith(key + ".");
            if (match) removed.add(e.getKey());
            return match;
        });
        NODES.keySet().removeIf(n -> removed.contains(n) || n.startsWith(key + "."));
        ATTACHMENTS.values().forEach(m -> m.keySet().removeIf(n -> removed.contains(n) || n.startsWith(key + ".")));
    }

    public static void setPermission(NetworkHandler player, String node, boolean value) {
        if (player == null || player.uuid == null || node == null) return;
        ATTACHMENTS.computeIfAbsent(player.uuid, k -> new ConcurrentHashMap<>())
                .put(node.toLowerCase(), value);
    }

    public static void unsetPermission(NetworkHandler player, String node) {
        if (player == null || player.uuid == null || node == null) return;
        Map<String, Boolean> map = ATTACHMENTS.get(player.uuid);
        if (map != null) map.remove(node.toLowerCase());
    }

    public static void clearAttachments(NetworkHandler player) {
        if (player != null && player.uuid != null) ATTACHMENTS.remove(player.uuid);
    }

    public static Permission getPermission(String node) {
        return node == null ? null : PERMISSIONS.get(node.toLowerCase());
    }

    public static boolean hasPermission(NetworkHandler player, String node) {
        if (player == null || node == null) return false;
        if (player.opLevel() >= 5) return true;
        String target = node.toLowerCase();

        Map<String, Boolean> attachments = ATTACHMENTS.get(player.uuid);
        if (attachments != null) {
            Boolean explicit = attachments.get(target);
            if (explicit != null) return explicit;
            // 通配符附件: prefix.* 或 *
            Boolean wild = checkWildcard(attachments, target);
            if (wild != null) return wild;
        }

        // 检查父节点 children 继承（若玩家拥有某个父节点且 children 中显式授权/否定此子节点）
        Boolean fromParent = checkInheritedChild(player, target, attachments, new HashSet<>());
        if (fromParent != null) return fromParent;

        Default def = NODES.get(target);
        if (def == null) return player.opLevel() >= 1;
        return switch (def) {
            case EVERYONE -> true;
            case OP -> player.opLevel() >= 1;
            case NOT_OP -> player.opLevel() <= 0;
            case NOBODY -> false;
        };
    }

    private static Boolean checkWildcard(Map<String, Boolean> attachments, String target) {
        int idx = target.length();
        while ((idx = target.lastIndexOf('.', idx - 1)) > 0) {
            Boolean w = attachments.get(target.substring(0, idx) + ".*");
            if (w != null) return w;
        }
        return attachments.get("*");
    }

    private static Boolean checkInheritedChild(NetworkHandler player, String target,
                                               Map<String, Boolean> attachments, Set<String> visited) {
        for (Permission p : PERMISSIONS.values()) {
            Boolean grant = p.children().get(target);
            if (grant == null || !visited.add(p.name())) continue;
            if (hasDirectOrParent(player, p, attachments, visited)) {
                return grant;
            }
        }
        return null;
    }

    private static boolean hasDirectOrParent(NetworkHandler player, Permission p,
                                             Map<String, Boolean> attachments, Set<String> visited) {
        if (attachments != null) {
            Boolean b = attachments.get(p.name());
            if (b != null) return b;
            Boolean wild = checkWildcard(attachments, p.name());
            if (wild != null) return wild;
        }
        Boolean parentGrant = checkInheritedChild(player, p.name(), attachments, visited);
        if (parentGrant != null) return parentGrant;
        return switch (p.def()) {
            case EVERYONE -> true;
            case OP -> player.opLevel() >= 1;
            case NOT_OP -> player.opLevel() <= 0;
            case NOBODY -> false;
        };
    }

    public static Set<String> registeredNodes() {
        return Collections.unmodifiableSet(NODES.keySet());
    }
}
