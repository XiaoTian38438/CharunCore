package com.CharunCore.server.plugin.scheduler;

import com.CharunCore.server.plugin.Plugin;

/**
 * 可自取消的任务基类（对标 Paper/Bukkit {@code BukkitRunnable}）。
 */
public abstract class PluginRunnable implements Runnable {

    private ServerScheduler.PluginTask task;

    public synchronized boolean isCancelled() {
        return task == null ? false : task.isCancelled();
    }

    public synchronized void cancel() {
        if (task != null) task.cancel();
    }

    public synchronized long getTaskId() {
        return task == null ? -1L : task.getTaskId();
    }

    public synchronized ServerScheduler.PluginTask runTask(Plugin plugin) {
        checkNotScheduled();
        task = ServerScheduler.INSTANCE.runTask(plugin, this);
        return task;
    }

    public synchronized ServerScheduler.PluginTask runTaskLater(Plugin plugin, long delayTicks) {
        checkNotScheduled();
        task = ServerScheduler.INSTANCE.runTaskLater(plugin, this, delayTicks);
        return task;
    }

    public synchronized ServerScheduler.PluginTask runTaskTimer(Plugin plugin, long delayTicks, long periodTicks) {
        checkNotScheduled();
        task = ServerScheduler.INSTANCE.runTaskTimer(plugin, this, delayTicks, periodTicks);
        return task;
    }

    public synchronized ServerScheduler.PluginTask runTaskAsynchronously(Plugin plugin) {
        checkNotScheduled();
        task = ServerScheduler.INSTANCE.runTaskAsynchronously(plugin, this);
        return task;
    }

    public synchronized ServerScheduler.PluginTask runTaskLaterAsynchronously(Plugin plugin, long delayTicks) {
        checkNotScheduled();
        task = ServerScheduler.INSTANCE.runTaskLaterAsynchronously(plugin, this, delayTicks);
        return task;
    }

    public synchronized ServerScheduler.PluginTask runTaskTimerAsynchronously(Plugin plugin, long delayTicks, long periodTicks) {
        checkNotScheduled();
        task = ServerScheduler.INSTANCE.runTaskTimerAsynchronously(plugin, this, delayTicks, periodTicks);
        return task;
    }

    private void checkNotScheduled() {
        if (task != null) throw new IllegalStateException("该 PluginRunnable 已被调度, 不能重复调度");
    }
}
