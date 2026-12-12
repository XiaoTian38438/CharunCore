package com.CharunCore.server.plugin;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.plugin.api.PermissionManager;
import com.CharunCore.server.plugin.command.CommandExecutor;
import com.CharunCore.server.plugin.command.CommandSender;
import com.CharunCore.server.plugin.command.PluginCommand;
import com.CharunCore.server.plugin.event.Event;
import com.CharunCore.server.plugin.event.EventListener;
import com.CharunCore.server.plugin.event.EventManager;
import com.CharunCore.server.plugin.scheduler.ServerScheduler;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * 插件管理器（对标 Paper/Bukkit {@code PluginManager}）。
 */
public final class PluginManager {

    private final Map<String, LoadedPlugin> plugins = new ConcurrentHashMap<>();
    private final Map<String, PluginCommand> commands = new ConcurrentHashMap<>();
    private final Map<String, String> aliasToCommand = new ConcurrentHashMap<>();

    public static final class LoadedPlugin {
        public final Plugin plugin;
        public final File file;
        public final PluginClassLoader classLoader;

        LoadedPlugin(Plugin plugin, File file, PluginClassLoader classLoader) {
            this.plugin = plugin;
            this.file = file;
            this.classLoader = classLoader;
        }
    }

    /**
     * 对标 Paper/Bukkit {@code PluginClassLoader}: 支持同一服务器内插件按依赖互相引用接口/服务类，
     * 解决 {@code ServicesManager} 跨插件传接口报 {@code NoClassDefFoundError} 的问题。
     */
    public final class PluginClassLoader extends URLClassLoader {
        private final Map<String, Class<?>> localClasses = new ConcurrentHashMap<>();
        private final ThreadLocal<Boolean> searchingGlobal = ThreadLocal.withInitial(() -> Boolean.FALSE);

        public PluginClassLoader(URL[] urls, ClassLoader parent) {
            super(urls, parent);
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            return findClass(name, true);
        }

        Class<?> findClass(String name, boolean checkGlobal) throws ClassNotFoundException {
            if (name.startsWith("com.CharunCore.") || name.startsWith("java.") || name.startsWith("javax.")
                    || name.startsWith("jdk.") || name.startsWith("sun.")) {
                throw new ClassNotFoundException(name);
            }
            Class<?> result = localClasses.get(name);
            if (result != null) return result;
            try {
                result = super.findClass(name);
            } catch (ClassNotFoundException ignored) {}
            if (result == null && checkGlobal && !Boolean.TRUE.equals(searchingGlobal.get())) {
                searchingGlobal.set(Boolean.TRUE);
                try {
                    for (LoadedPlugin lp : plugins.values()) {
                        if (lp.classLoader == this) continue;
                        try {
                            result = lp.classLoader.findClass(name, false);
                            if (result != null) break;
                        } catch (ClassNotFoundException ignored) {}
                    }
                } finally {
                    searchingGlobal.set(Boolean.FALSE);
                }
            }
            if (result == null) throw new ClassNotFoundException(name);
            localClasses.putIfAbsent(name, result);
            return result;
        }
    }

    public List<Plugin> getPlugins() {
        List<Plugin> result = new ArrayList<>();
        plugins.values().forEach(p -> result.add(p.plugin));
        return result;
    }

    public Plugin getPlugin(String name) {
        if (name == null) return null;
        LoadedPlugin lp = plugins.get(name.toLowerCase());
        return lp == null ? null : lp.plugin;
    }

    public boolean isPluginEnabled(String name) {
        Plugin p = getPlugin(name);
        return p != null && p.isEnabled();
    }

    public boolean isPluginEnabled(Plugin plugin) {
        return plugin != null && plugin.isEnabled() && getPlugin(plugin.getName()) == plugin;
    }

    public void registerEvents(EventListener listener, Plugin plugin) {
        EventManager.INSTANCE.register(listener, plugin);
    }

    public void registerEvents(Object listener, Plugin plugin) {
        EventManager.INSTANCE.register(listener, plugin);
    }

    public <T extends Event> T callEvent(T event) {
        return EventManager.INSTANCE.fire(event);
    }

    public PluginCommand getCommand(String nameOrAlias) {
        if (nameOrAlias == null) return null;
        String key = nameOrAlias.toLowerCase();
        PluginCommand direct = commands.get(key);
        if (direct != null) return direct;
        String target = aliasToCommand.get(key);
        return target == null ? null : commands.get(target);
    }

    public Map<String, PluginCommand> getCommands() {
        return Collections.unmodifiableMap(commands);
    }

    public PluginCommand registerCommand(Plugin owner, String name, String description,
                                         CommandExecutor executor,
                                         String... aliases) {
        return registerCommand(owner, name, description, null, executor, aliases);
    }

    public PluginCommand registerCommand(Plugin owner, String name, String description, String permission,
                                         CommandExecutor executor, String... aliases) {
        String key = name.toLowerCase();
        PluginCommand existing = commands.get(key);
        if (existing != null && existing.getOwner() == owner) {
            if (description != null && !description.isEmpty()) existing.setDescription(description);
            if (permission != null && !permission.isBlank()) existing.setPermission(permission);
            if (executor != null) existing.setExecutor(executor);
            if (aliases != null && aliases.length > 0) {
                List<String> merged = new ArrayList<>(existing.getAliasList());
                for (String a : aliases) {
                    if (a != null && !a.isBlank() && !merged.contains(a.toLowerCase())) {
                        merged.add(a.toLowerCase());
                    }
                }
                existing.setAliases(merged);
            }
            registerAliases(existing);
            broadcastCommandsRefresh();
            return existing;
        }
        PluginCommand cmd = new PluginCommand(key, description, permission, owner, executor, aliases);
        commands.put(key, cmd);
        registerAliases(cmd);
        broadcastCommandsRefresh();
        return cmd;
    }

    private void registerAliases(PluginCommand cmd) {
        String key = cmd.getName();
        if (cmd.getOwner() != null) {
            aliasToCommand.put(cmd.getOwner().getName().toLowerCase() + ":" + key, key);
        }
        for (String alias : cmd.getAliasList()) {
            if (alias == null || alias.isBlank()) continue;
            String a = alias.toLowerCase();
            aliasToCommand.put(a, key);
            if (cmd.getOwner() != null) {
                aliasToCommand.put(cmd.getOwner().getName().toLowerCase() + ":" + a, key);
            }
        }
    }

    public void unregisterCommandsOf(Plugin plugin) {
        commands.values().removeIf(c -> c.getOwner() == plugin);
        aliasToCommand.values().removeIf(v -> !commands.containsKey(v));
        broadcastCommandsRefresh();
    }

    public boolean dispatchCommand(CommandSender sender, String commandLine) {
        if (commandLine == null) return false;
        String trimmed = commandLine.startsWith("/") ? commandLine.substring(1) : commandLine;
        String[] parts = trimmed.split(" ");
        if (parts.length == 0 || parts[0].isEmpty()) return false;
        PluginCommand cmd = getCommand(parts[0]);
        if (cmd == null) return false;
        String[] args = new String[parts.length - 1];
        System.arraycopy(parts, 1, args, 0, args.length);
        return cmd.execute(sender, parts[0], args);
    }

    public List<String> dispatchTabComplete(CommandSender sender, String commandLine) {
        if (commandLine == null || !commandLine.startsWith("/")) return List.of();
        String[] parts = commandLine.substring(1).split(" ", -1);
        if (parts.length <= 1) {
            String prefix = parts.length == 0 ? "" : parts[0].toLowerCase();
            List<String> out = new ArrayList<>();
            for (PluginCommand cmd : commands.values()) {
                if (!cmd.testPermissionSilent(sender)) continue;
                if (cmd.getName().startsWith(prefix)) out.add("/" + cmd.getName());
                for (String a : cmd.getAliasList()) {
                    if (a.toLowerCase().startsWith(prefix)) out.add("/" + a.toLowerCase());
                }
            }
            return out;
        }
        PluginCommand cmd = getCommand(parts[0]);
        if (cmd == null) return List.of();
        String[] args = new String[parts.length - 1];
        System.arraycopy(parts, 1, args, 0, args.length);
        return cmd.tabComplete(sender, parts[0], args);
    }

    public void loadPlugins(File folder) {
        if (folder == null) return;
        if (!folder.exists()) {
            folder.mkdirs();
            return;
        }
        File[] jars = folder.listFiles((d, n) -> n.endsWith(".jar"));
        if (jars == null || jars.length == 0) return;
        List<PluginDescription> descriptions = new ArrayList<>();
        Map<PluginDescription, File> files = new LinkedHashMap<>();
        for (File jar : jars) {
            try {
                PluginDescription desc = readDescription(jar);
                if (plugins.containsKey(desc.name().toLowerCase())) {
                    System.err.println("[插件] " + desc.name() + " 已加载, 跳过重复: " + jar.getName());
                    continue;
                }
                descriptions.add(desc);
                files.put(desc, jar);
            } catch (Exception e) {
                System.err.println("[插件] 解析 " + jar.getName() + " 失败: " + e.getMessage());
            }
        }

        List<PluginDescription> ordered = topologicalSort(descriptions);
        List<LoadedPlugin> prepared = new ArrayList<>();

        // 第一阶段: 实例化并调用 onLoad()
        for (PluginDescription desc : ordered) {
            File jar = files.get(desc);
            try {
                PluginClassLoader loader = new PluginClassLoader(new URL[]{jar.toURI().toURL()},
                        getClass().getClassLoader());
                Class<?> mainClass = Class.forName(desc.main(), true, loader);
                if (!Plugin.class.isAssignableFrom(mainClass)) {
                    loader.close();
                    throw new IllegalArgumentException(desc.main() + " 未继承 com.CharunCore.server.plugin.Plugin");
                }
                Plugin plugin = (Plugin) mainClass.getDeclaredConstructor().newInstance();
                File dataFolder = new File(folder, desc.name());
                plugin.init(desc, jar, dataFolder);
                LoadedPlugin lp = new LoadedPlugin(plugin, jar, loader);
                plugins.put(desc.name().toLowerCase(), lp);
                prepared.add(lp);
                plugin.onLoad();
            } catch (Throwable t) {
                System.err.println("[插件] 加载 " + desc.name() + " 失败: " + t);
                t.printStackTrace();
            }
        }

        // 第二阶段: 注册权限与命令并调用 onEnable()
        for (LoadedPlugin lp : prepared) {
            try {
                enableLoadedPlugin(lp);
            } catch (Throwable t) {
                System.err.println("[插件] 启用 " + lp.plugin.getName() + " 失败: " + t);
                t.printStackTrace();
                disablePlugin(lp.plugin.getName());
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void enableLoadedPlugin(LoadedPlugin lp) {
        Plugin plugin = lp.plugin;
        PluginDescription desc = plugin.getDescription();
        // 注册 permissions 节点（保留节点全名，同时记录插件归属与子节点）
        for (Map.Entry<String, Object> e : desc.permissionsSection().entrySet()) {
            String nodeName = e.getKey();
            if (e.getValue() instanceof Map<?, ?> meta) {
                Object def = meta.get("default");
                Map<String, Boolean> children = new HashMap<>();
                if (meta.get("children") instanceof Map<?, ?> childMap) {
                    childMap.forEach((ck, cv) -> {
                        if (ck != null && cv instanceof Boolean b) children.put(String.valueOf(ck), b);
                    });
                }
                PermissionManager.register(nodeName, parseDefault(def), desc.name(), children);
            } else {
                PermissionManager.register(nodeName, PermissionManager.Default.OP, desc.name(), Map.of());
            }
        }
        // 自动注册 plugin.yml 声明的 commands（插件可用 getCommand(name).setExecutor(...) 绑定）
        for (Map.Entry<String, Object> e : desc.commandsSection().entrySet()) {
            String cmdName = e.getKey().toLowerCase();
            String cmdDesc = "";
            String usage = "/" + cmdName;
            String permission = null;
            String permMsg = null;
            List<String> aliases = new ArrayList<>();
            if (e.getValue() instanceof Map<?, ?> meta) {
                Object d = meta.get("description");
                if (d != null) cmdDesc = String.valueOf(d);
                Object u = meta.get("usage");
                if (u != null) usage = String.valueOf(u);
                Object perm = meta.get("permission");
                if (perm != null) permission = String.valueOf(perm);
                Object pm = meta.get("permission-message");
                if (pm != null) permMsg = String.valueOf(pm);
                Object al = meta.get("aliases");
                if (al instanceof List<?> list) {
                    for (Object o : list) if (o != null) aliases.add(String.valueOf(o).toLowerCase());
                } else if (al instanceof String s && !s.isBlank()) {
                    aliases.add(s.trim().toLowerCase());
                }
            }
            PluginCommand pc = new PluginCommand(cmdName, cmdDesc, permission, plugin, null, aliases.toArray(new String[0]));
            pc.setUsage(usage).setPermissionMessage(permMsg);
            commands.put(cmdName, pc);
            registerAliases(pc);
        }

        plugin.setEnabled(true);
        plugin.onEnable();
        EventManager.INSTANCE.fire(new com.CharunCore.server.plugin.event.events.PluginEnableEvent(plugin));
        broadcastCommandsRefresh();
        System.out.println("[插件] 已启用 " + desc.name() + " v" + desc.version()
                + (desc.authors().isEmpty() ? "" : " by " + String.join(", ", desc.authors())));
    }

    public void disablePlugin(Plugin plugin) {
        if (plugin != null) disablePlugin(plugin.getName());
    }

    public void disablePlugin(String name) {
        if (name == null) return;
        LoadedPlugin lp = plugins.remove(name.toLowerCase());
        if (lp == null) return;
        disableSafely(lp);
    }

    private void disableSafely(LoadedPlugin lp) {
        try {
            ServerScheduler.INSTANCE.cancelTasks(lp.plugin);
            unregisterCommandsOf(lp.plugin);
            EventManager.INSTANCE.unregisterPlugin(lp.plugin);
            PermissionManager.unregisterPlugin(lp.plugin.getName());
            Server.get().getServicesManager().unregisterAll(lp.plugin);
            Server.get().getMessenger().unregisterIncomingPluginChannel(lp.plugin);
            Server.get().getMessenger().unregisterOutgoingPluginChannel(lp.plugin);
            lp.plugin.setEnabled(false);
            lp.plugin.onDisable();
            EventManager.INSTANCE.fire(new com.CharunCore.server.plugin.event.events.PluginDisableEvent(lp.plugin));
        } catch (Throwable t) {
            System.err.println("[插件] 禁用 " + lp.plugin.getName() + " 异常: " + t);
        }
        try {
            lp.classLoader.close();
        } catch (IOException ignored) {}
        System.out.println("[插件] 已禁用 " + lp.plugin.getName());
    }

    private static PermissionManager.Default parseDefault(Object def) {
        if (def == null) return PermissionManager.Default.OP;
        if (def instanceof Boolean b) {
            return b ? PermissionManager.Default.EVERYONE : PermissionManager.Default.NOBODY;
        }
        return switch (String.valueOf(def).toLowerCase().trim()) {
            case "true", "everyone" -> PermissionManager.Default.EVERYONE;
            case "false", "nobody" -> PermissionManager.Default.NOBODY;
            case "not op", "not_op", "!op" -> PermissionManager.Default.NOT_OP;
            default -> PermissionManager.Default.OP;
        };
    }

    public void disableAll() {
        for (String name : new ArrayList<>(plugins.keySet())) {
            disablePlugin(name);
        }
    }

    public void reloadPlugins() {
        disableAll();
        commands.clear();
        aliasToCommand.clear();
        loadPlugins(new File("plugins"));
    }

    public static PluginDescription readDescription(File jar) throws IOException {
        try (JarFile jf = new JarFile(jar)) {
            JarEntry entry = jf.getJarEntry("plugin.yml");
            if (entry == null) entry = jf.getJarEntry("plugin.yaml");
            if (entry == null) throw new IOException("缺少 plugin.yml");
            try (InputStream in = jf.getInputStream(entry)) {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                return PluginDescription.fromYaml(Yaml.parse(text));
            }
        }
    }

    private List<PluginDescription> topologicalSort(List<PluginDescription> list) {
        Map<String, List<String>> extraDeps = new HashMap<>();
        for (PluginDescription d : list) {
            for (String target : d.loadBefore()) {
                extraDeps.computeIfAbsent(target.toLowerCase(), k -> new ArrayList<>()).add(d.name());
            }
        }
        List<PluginDescription> result = new ArrayList<>();
        List<PluginDescription> pending = new ArrayList<>(list);
        while (!pending.isEmpty()) {
            boolean progressed = false;
            for (PluginDescription desc : new ArrayList<>(pending)) {
                boolean satisfied = true;
                for (String dep : desc.depends()) {
                    boolean loaded = plugins.containsKey(dep.toLowerCase());
                    boolean inResult = result.stream().anyMatch(d -> d.name().equalsIgnoreCase(dep));
                    boolean inPending = pending.stream().anyMatch(d -> d.name().equalsIgnoreCase(dep) && d != desc);
                    if (!loaded && !inResult && !inPending) {
                        System.err.println("[插件] " + desc.name() + " 缺少硬依赖 " + dep + ", 跳过");
                        pending.remove(desc);
                        satisfied = false;
                        break;
                    }
                    if (!loaded && !inResult) {
                        satisfied = false;
                        break;
                    }
                }
                if (satisfied && pending.contains(desc)) {
                    List<String> softs = new ArrayList<>(desc.softDepends());
                    softs.addAll(extraDeps.getOrDefault(desc.name().toLowerCase(), List.of()));
                    for (String s : softs) {
                        boolean inPending = pending.stream().anyMatch(d -> d.name().equalsIgnoreCase(s) && d != desc);
                        boolean inResult = result.stream().anyMatch(d -> d.name().equalsIgnoreCase(s));
                        if (inPending && !inResult) {
                            satisfied = false;
                            break;
                        }
                    }
                }
                if (satisfied && pending.contains(desc)) {
                    result.add(desc);
                    pending.remove(desc);
                    progressed = true;
                }
            }
            if (!progressed) {
                System.err.println("[插件] 依赖排序存在循环: " + pending.stream().map(PluginDescription::name).toList()
                        + ", 按声明顺序加载");
                result.addAll(pending);
                pending.clear();
            }
        }
        return result;
    }

    private void broadcastCommandsRefresh() {
        NetworkHandler.refreshCommandsForAll();
    }
}
