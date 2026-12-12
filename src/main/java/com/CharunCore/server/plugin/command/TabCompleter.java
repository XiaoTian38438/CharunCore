package com.CharunCore.server.plugin.command;

import java.util.List;

/** 对标 Paper/Bukkit {@code TabCompleter} 接口。 */
@FunctionalInterface
public interface TabCompleter {

    List<String> onTabComplete(CommandSender sender, PluginCommand command, String alias, String[] args);
}
