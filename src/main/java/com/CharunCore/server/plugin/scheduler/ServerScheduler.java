package com.CharunCore.server.plugin.scheduler;

import com.CharunCore.server.plugin.Plugin;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 插件任务调度器（对标 Paper/Bukkit {@code BukkitScheduler}）。
 * <p>同时支持直传 {@link Plugin} 实例（推荐，返回 {@link PluginTask}）与旧版 {@link PluginRef}（返回 taskId）。
 */
public final class ServerScheduler {

    public static final ServerScheduler INSTANCE = new ServerScheduler();

    public record Task(long id, long nextTick, long period, Runnable runnable, PluginRef plugin, boolean async) {}

    public static final class PluginTask {
        private final long id;
        private final Object owner;
        private final boolean sync;
        private volatile boolean cancelled = false;

        PluginTask(long id, Object owner, boolean sync) {
            this.id = id;
            this.owner = owner;
            this.sync = sync;
        }

        public long getTaskId() { return id; }
        public Object getOwner() { return owner; }
        public boolean isSync() { return sync; }
        public boolean isCancelled() { return cancelled || !ServerScheduler.INSTANCE.tasks.containsKey(id); }
        public void cancel() {
            cancelled = true;
            ServerScheduler.INSTANCE.cancel(id);
        }
    }

    /** 弱插件引用: 插件卸载后任务自动跳过(避免类加载器泄漏)。 */
    public static final class PluginRef {
        public final Object plugin;
        public volatile boolean valid = true;

        public PluginRef(Object plugin) {
            this.plugin = plugin;
        }
    }

    private final AtomicLong ids = new AtomicLong();
    final ConcurrentHashMap<Long, Task> tasks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Object, PluginRef> refsByOwner = new ConcurrentHashMap<>();
    private final ExecutorService asyncPool = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "PluginAsync");
        t.setDaemon(true);
        return t;
    });
    private volatile long currentTick = 0;

    private ServerScheduler() {}

    public static PluginRef ref(Object plugin) {
        if (plugin == null) return new PluginRef(null);
        return INSTANCE.refsByOwner.computeIfAbsent(plugin, PluginRef::new);
    }

    public void tick() {
        currentTick++;
        for (Task t : tasks.values()) {
            if (t.nextTick() > currentTick) continue;
            if (!t.plugin().valid || (t.plugin().plugin instanceof Plugin p && !p.isEnabled())) {
                tasks.remove(t.id());
                continue;
            }
            if (t.period() <= 0) tasks.remove(t.id());
            else tasks.computeIfPresent(t.id(), (k, old) ->
                    new Task(old.id(), currentTick + old.period(), old.period(), old.runnable(), old.plugin(), old.async()));
            if (t.async()) {
                asyncPool.execute(() -> {
                    try {
                        t.runnable().run();
                    } catch (Throwable e) {
                        System.err.println("[调度器] 异步任务异常: " + e);
                    }
                });
            } else {
                try {
                    t.runnable().run();
                } catch (Throwable e) {
                    System.err.println("[调度器] 任务异常: " + e);
                }
            }
        }
    }

    // ── Paper/Bukkit 风格直接传 Plugin ─────────────────────────────

    public PluginTask runTask(Plugin plugin, Runnable runnable) {
        return scheduleTask(plugin, runnable, 0, -1, false);
    }

    public PluginTask runTaskLater(Plugin plugin, Runnable runnable, long delayTicks) {
        return scheduleTask(plugin, runnable, Math.max(0, delayTicks), -1, false);
    }

    public PluginTask runTaskTimer(Plugin plugin, Runnable runnable, long delayTicks, long periodTicks) {
        return scheduleTask(plugin, runnable, Math.max(0, delayTicks), Math.max(1, periodTicks), false);
    }

    public PluginTask runTaskAsynchronously(Plugin plugin, Runnable runnable) {
        return scheduleTask(plugin, runnable, 0, -1, true);
    }

    public PluginTask runTaskLaterAsynchronously(Plugin plugin, Runnable runnable, long delayTicks) {
        return scheduleTask(plugin, runnable, Math.max(0, delayTicks), -1, true);
    }

    public PluginTask runTaskTimerAsynchronously(Plugin plugin, Runnable runnable, long delayTicks, long periodTicks) {
        return scheduleTask(plugin, runnable, Math.max(0, delayTicks), Math.max(1, periodTicks), true);
    }

    private PluginTask scheduleTask(Plugin plugin, Runnable runnable, long delay, long period, boolean async) {
        PluginRef ref = ref(plugin);
        ref.valid = true;
        long id = schedule(ref, runnable, delay, period, async);
        return new PluginTask(id, plugin, !async);
    }

    // ── 兼容旧 PluginRef 重载 ────────────────────────────────────────

    public long runTask(PluginRef plugin, Runnable runnable) {
        return schedule(plugin, runnable, 0, -1, false);
    }

    public long runTaskLater(PluginRef plugin, Runnable runnable, long delayTicks) {
        return schedule(plugin, runnable, Math.max(0, delayTicks), -1, false);
    }

    public long runTaskTimer(PluginRef plugin, Runnable runnable, long delayTicks, long periodTicks) {
        return schedule(plugin, runnable, Math.max(0, delayTicks), Math.max(1, periodTicks), false);
    }

    public long runTaskAsync(PluginRef plugin, Runnable runnable) {
        return schedule(plugin, runnable, 0, -1, true);
    }

    public long runTaskLaterAsync(PluginRef plugin, Runnable runnable, long delayTicks) {
        return schedule(plugin, runnable, Math.max(0, delayTicks), -1, true);
    }

    public long runTaskTimerAsync(PluginRef plugin, Runnable runnable, long delayTicks, long periodTicks) {
        return schedule(plugin, runnable, Math.max(0, delayTicks), Math.max(1, periodTicks), true);
    }

    private long schedule(PluginRef plugin, Runnable runnable, long delay, long period, boolean async) {
        long id = ids.incrementAndGet();
        tasks.put(id, new Task(id, currentTick + delay, period, runnable, plugin, async));
        return id;
    }

    public void cancel(long taskId) {
        tasks.remove(taskId);
    }

    public void cancelTask(long taskId) {
        tasks.remove(taskId);
    }

    public void cancelTasks(Plugin plugin) {
        if (plugin == null) return;
        PluginRef removed = refsByOwner.remove(plugin);
        if (removed != null) removed.valid = false;
        tasks.values().removeIf(t -> t.plugin().plugin == plugin);
    }

    public void cancelTasks(PluginRef plugin) {
        if (plugin == null) return;
        plugin.valid = false;
        if (plugin.plugin != null) refsByOwner.remove(plugin.plugin);
        tasks.values().removeIf(t -> t.plugin() == plugin || (plugin.plugin != null && t.plugin().plugin == plugin.plugin));
    }

    public int pendingCount() {
        return tasks.size();
    }
}
