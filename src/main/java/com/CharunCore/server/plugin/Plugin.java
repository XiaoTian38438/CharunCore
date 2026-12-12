package com.CharunCore.server.plugin;

import com.CharunCore.server.plugin.command.CommandExecutor;
import com.CharunCore.server.plugin.command.PluginCommand;
import com.CharunCore.server.plugin.configuration.YamlConfiguration;
import com.CharunCore.server.plugin.event.EventManager;
import com.CharunCore.server.plugin.scheduler.ServerScheduler;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * 插件基类（对标 Paper/Bukkit {@code JavaPlugin}）。
 */
public abstract class Plugin {

    private PluginDescription description;
    private File dataFolder;
    private File file;
    private YamlConfiguration config;
    private boolean enabled = false;

    public final void init(PluginDescription description, File file, File dataFolder) {
        this.description = description;
        this.file = file;
        this.dataFolder = dataFolder;
    }

    /** 在所有插件加载后、{@link #onEnable()} 之前调用。 */
    public void onLoad() {}

    public abstract void onEnable();

    public void onDisable() {}

    public final PluginDescription getDescription() {
        return description;
    }

    public final String getName() {
        return description != null ? description.name() : getClass().getSimpleName();
    }

    public final File getDataFolder() {
        return dataFolder;
    }

    public final File getFile() {
        return file;
    }

    public final boolean isEnabled() {
        return enabled;
    }

    final void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public final Server getServer() {
        return Server.get();
    }

    public final PluginManager getPluginManager() {
        return Server.get().getPluginManager();
    }

    public final PluginLogger getLogger() {
        String prefix = description != null && description.prefix() != null && !description.prefix().isBlank()
                ? description.prefix() : getName();
        return new PluginLogger(prefix);
    }

    public final ServerScheduler getScheduler() {
        return ServerScheduler.INSTANCE;
    }

    public final YamlConfiguration getConfig() {
        if (config == null) reloadConfig();
        return config;
    }

    public final void reloadConfig() {
        File f = new File(dataFolder, "config.yml");
        if (f.exists()) {
            try {
                config = YamlConfiguration.loadConfiguration(f);
            } catch (Exception e) {
                getLogger().severe("读取 config.yml 失败: " + e.getMessage());
                config = new YamlConfiguration();
            }
        } else {
            config = new YamlConfiguration();
        }
        try (InputStream defStream = getResource("config.yml")) {
            if (defStream != null) {
                YamlConfiguration def = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(defStream, StandardCharsets.UTF_8));
                config.setDefaults(def);
            }
        } catch (IOException ignored) {}
    }

    public final void saveDefaultConfig() {
        if (dataFolder != null) dataFolder.mkdirs();
        File f = new File(dataFolder, "config.yml");
        if (f.exists()) return;
        saveResource("config.yml", false);
    }

    public final void saveResource(String resourcePath, boolean replace) {
        if (resourcePath == null || resourcePath.isEmpty()) {
            throw new IllegalArgumentException("resourcePath 不能为空");
        }
        String norm = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
        try (InputStream in = getResource(norm)) {
            if (in == null) return;
            File outFile = new File(dataFolder, norm);
            File parent = outFile.getParentFile();
            if (parent != null) parent.mkdirs();
            if (!outFile.exists() || replace) {
                Files.copy(in, outFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            getLogger().severe("释放资源 " + norm + " 失败: " + e.getMessage());
        }
    }

    public final InputStream getResource(String filename) {
        if (filename == null) return null;
        String norm = filename.startsWith("/") ? filename : "/" + filename;
        return getClass().getResourceAsStream(norm);
    }

    public final void saveConfig() {
        if (dataFolder != null) dataFolder.mkdirs();
        try {
            getConfig().save(new File(dataFolder, "config.yml"));
        } catch (IOException e) {
            getLogger().severe("写入 config.yml 失败: " + e.getMessage());
        }
    }

    public final void registerEvents(Object listener) {
        EventManager.INSTANCE.register(listener, this);
    }

    public final void registerEvents(Object listener, Plugin plugin) {
        EventManager.INSTANCE.register(listener, plugin == null ? this : plugin);
    }

    public final PluginCommand getCommand(String name) {
        if (name == null) return null;
        PluginCommand cmd = Server.get().getPluginManager().getCommand(name);
        if (cmd != null && cmd.getOwner() == this) return cmd;
        PluginCommand prefixed = Server.get().getPluginManager().getCommand(getName().toLowerCase() + ":" + name.toLowerCase());
        if (prefixed != null && prefixed.getOwner() == this) return prefixed;
        return cmd;
    }

    public final PluginCommand registerCommand(String name, String description,
                                               CommandExecutor executor, String... aliases) {
        return Server.get().getPluginManager().registerCommand(this, name, description, null, executor, aliases);
    }

    public final PluginCommand registerCommand(String name, String description, String permission,
                                               CommandExecutor executor, String... aliases) {
        return Server.get().getPluginManager().registerCommand(this, name, description, permission, executor, aliases);
    }

    public static final class PluginLogger {
        private final String prefix;

        PluginLogger(String name) {
            this.prefix = "[" + name + "] ";
        }

        public void info(String message) {
            System.out.println(prefix + message);
        }

        public void warning(String message) {
            System.out.println(prefix + "[警告] " + message);
        }

        public void severe(String message) {
            System.err.println(prefix + "[错误] " + message);
        }
    }
}
