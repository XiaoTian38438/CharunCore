package com.CharunCore.server.plugin.service;

import com.CharunCore.server.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 跨插件服务注册中心（对标 Paper/Bukkit {@code ServicesManager}）。
 * <p>例如经济插件注册 {@code EconomyService}，商店/奖励插件通过 {@code getRegistration(EconomyService.class)} 消费。
 */
public final class ServicesManager {

    private final Map<Class<?>, List<RegisteredServiceProvider<?>>> providers = new ConcurrentHashMap<>();

    public <T> void register(Class<T> service, T provider, Plugin plugin, ServicePriority priority) {
        if (service == null || provider == null || plugin == null || priority == null) {
            throw new IllegalArgumentException("ServicesManager.register 参数不能为 null");
        }
        List<RegisteredServiceProvider<?>> list = providers.computeIfAbsent(service, k -> new CopyOnWriteArrayList<>());
        list.removeIf(p -> p.getProvider() == provider);
        list.add(new RegisteredServiceProvider<>(service, provider, priority, plugin));
        list.sort(RegisteredServiceProvider::compareTo);
    }

    public void unregisterAll(Plugin plugin) {
        if (plugin == null) return;
        providers.values().forEach(list -> list.removeIf(p -> p.getPlugin() == plugin));
        providers.entrySet().removeIf(e -> e.getValue().isEmpty());
    }

    public void unregister(Class<?> service, Object provider) {
        List<RegisteredServiceProvider<?>> list = providers.get(service);
        if (list == null) return;
        list.removeIf(p -> p.getProvider() == provider);
        if (list.isEmpty()) providers.remove(service);
    }

    public void unregister(Object provider) {
        providers.values().forEach(list -> list.removeIf(p -> p.getProvider() == provider));
        providers.entrySet().removeIf(e -> e.getValue().isEmpty());
    }

    @SuppressWarnings("unchecked")
    public <T> RegisteredServiceProvider<T> getRegistration(Class<T> service) {
        List<RegisteredServiceProvider<?>> list = providers.get(service);
        if (list == null || list.isEmpty()) return null;
        return (RegisteredServiceProvider<T>) list.get(0);
    }

    public <T> T load(Class<T> service) {
        RegisteredServiceProvider<T> reg = getRegistration(service);
        return reg != null ? reg.getProvider() : null;
    }

    public <T> boolean isProvidedFor(Class<T> service) {
        List<RegisteredServiceProvider<?>> list = providers.get(service);
        return list != null && !list.isEmpty();
    }

    @SuppressWarnings("unchecked")
    public <T> Collection<RegisteredServiceProvider<T>> getRegistrations(Class<T> service) {
        List<RegisteredServiceProvider<?>> list = providers.get(service);
        if (list == null) return List.of();
        List<RegisteredServiceProvider<T>> out = new ArrayList<>(list.size());
        for (RegisteredServiceProvider<?> r : list) out.add((RegisteredServiceProvider<T>) r);
        return Collections.unmodifiableList(out);
    }

    public Collection<Class<?>> getKnownServices() {
        return new HashSet<>(providers.keySet());
    }
}
