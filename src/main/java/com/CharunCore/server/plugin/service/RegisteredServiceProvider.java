package com.CharunCore.server.plugin.service;

import com.CharunCore.server.plugin.Plugin;

/** 已注册的服务提供者记录（对标 Paper/Bukkit {@code RegisteredServiceProvider}）。 */
public final class RegisteredServiceProvider<T> implements Comparable<RegisteredServiceProvider<?>> {

    private final Class<T> service;
    private final T provider;
    private final Plugin plugin;
    private final ServicePriority priority;

    public RegisteredServiceProvider(Class<T> service, T provider, ServicePriority priority, Plugin plugin) {
        this.service = service;
        this.provider = provider;
        this.priority = priority;
        this.plugin = plugin;
    }

    public Class<T> getService() { return service; }
    public T getProvider() { return provider; }
    public Plugin getPlugin() { return plugin; }
    public ServicePriority getPriority() { return priority; }

    @Override
    public int compareTo(RegisteredServiceProvider<?> other) {
        return Integer.compare(other.priority.weight, this.priority.weight);
    }
}
