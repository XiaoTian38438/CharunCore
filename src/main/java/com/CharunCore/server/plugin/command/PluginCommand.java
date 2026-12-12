package com.CharunCore.server.plugin.command;

import com.CharunCore.server.plugin.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 插件命令描述与运行期执行包装（对标 Paper/Bukkit {@code PluginCommand}）。
 * <p>支持在 {@code plugin.yml} 预声明后通过 {@code plugin.getCommand(name).setExecutor(...)} 绑定执行器与补全器，
 * 也兼容通过 {@code plugin.registerCommand(...)} 一次性注册。
 */
public final class PluginCommand {

    private final String name;
    private String description;
    private String usage;
    private String permission;
    private String permissionMessage;
    private final Plugin owner;
    private CommandExecutor executor;
    private TabCompleter tabCompleter;
    private List<String> aliases;

    public PluginCommand(String name, String description, String permission, Plugin owner,
                         CommandExecutor executor, String[] aliases) {
        this.name = name.toLowerCase();
        this.description = description == null ? "" : description;
        this.usage = "/" + this.name;
        this.permission = permission;
        this.permissionMessage = null;
        this.owner = owner;
        this.executor = executor;
        this.aliases = aliases == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(aliases));
    }

    public String getName() { return name; }
    public String getDescription() { return description; }
    public PluginCommand setDescription(String description) {
        this.description = description == null ? "" : description;
        return this;
    }

    public String getUsage() { return usage; }
    public PluginCommand setUsage(String usage) {
        this.usage = usage == null ? "/" + name : usage;
        return this;
    }

    public String getPermission() { return permission; }
    public PluginCommand setPermission(String permission) {
        this.permission = (permission == null || permission.isBlank()) ? null : permission;
        return this;
    }

    public String getPermissionMessage() { return permissionMessage; }
    public PluginCommand setPermissionMessage(String permissionMessage) {
        this.permissionMessage = permissionMessage;
        return this;
    }

    public Plugin getOwner() { return owner; }
    public Plugin getPlugin() { return owner; }

    public CommandExecutor getExecutor() { return executor; }
    public PluginCommand setExecutor(CommandExecutor executor) {
        this.executor = executor;
        return this;
    }

    public TabCompleter getTabCompleter() { return tabCompleter; }
    public PluginCommand setTabCompleter(TabCompleter tabCompleter) {
        this.tabCompleter = tabCompleter;
        return this;
    }

    public String[] getAliases() { return aliases.toArray(new String[0]); }
    public List<String> getAliasList() { return Collections.unmodifiableList(aliases); }
    public PluginCommand setAliases(List<String> aliases) {
        this.aliases = aliases == null ? new ArrayList<>() : new ArrayList<>(aliases);
        return this;
    }

    /** 静默检查权限（支持分号分隔多权限节点，满足其一即可）。 */
    public boolean testPermissionSilent(CommandSender sender) {
        if (permission == null || permission.isEmpty()) return true;
        if (sender == null) return false;
        for (String node : permission.split(";")) {
            String trimmed = node.trim();
            if (!trimmed.isEmpty() && sender.hasPermission(trimmed)) return true;
        }
        return false;
    }

    public boolean testPermission(CommandSender sender) {
        if (testPermissionSilent(sender)) return true;
        if (sender != null) {
            String msg = (permissionMessage != null && !permissionMessage.isEmpty())
                    ? permissionMessage.replace("<permission>", permission)
                    : "§c你没有权限执行该指令";
            sender.sendMessage(msg);
        }
        return false;
    }

    public boolean execute(CommandSender sender, String label, String[] args) {
        if (owner != null && !owner.isEnabled()) {
            sender.sendMessage("§c所属插件当前未启用: " + owner.getName());
            return true;
        }
        if (!testPermission(sender)) return true;
        if (executor == null) {
            sender.sendMessage("§e用法: " + usage);
            return true;
        }
        try {
            boolean ok = executor.onCommand(sender, label, args);
            if (!ok && usage != null && !usage.isEmpty()) {
                sender.sendMessage("§c用法: " + usage.replace("<command>", label));
            }
            return true;
        } catch (Exception e) {
            sender.sendMessage("§c指令执行异常: " + e.getMessage());
            if (owner != null) owner.getLogger().severe("/" + name + " 执行异常: " + e);
            e.printStackTrace();
            return true;
        }
    }

    public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
        if (!testPermissionSilent(sender)) return List.of();
        List<String> raw = null;
        try {
            if (tabCompleter != null) {
                raw = tabCompleter.onTabComplete(sender, this, alias, args);
            } else if (executor != null) {
                raw = executor.onTabComplete(sender, alias, args);
            }
        } catch (Exception e) {
            if (owner != null) owner.getLogger().severe("/" + name + " Tab补全异常: " + e);
        }
        if (raw == null || raw.isEmpty()) return List.of();
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase();
        List<String> filtered = new ArrayList<>();
        for (String s : raw) {
            if (s != null && (last.isEmpty() || s.toLowerCase().startsWith(last))) {
                filtered.add(s);
            }
        }
        return filtered;
    }
}
