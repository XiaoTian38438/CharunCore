package com.CharunCore.server.plugin.event;

import com.CharunCore.server.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 事件总线（对标 Paper/Bukkit {@code PluginManager#callEvent} + {@code Listener}）。
 * <p>特性：
 * <ul>
 *   <li>支持 {@link EventPriority}（LOWEST..MONITOR）排序执行与 {@code ignoreCancelled}</li>
 *   <li>支持按父事件类型监听（如监听 {@code Event} / {@code EntityEvent} / {@code PlayerEvent} 可捕获所有子事件）</li>
 *   <li>支持按所属 {@link Plugin} 精准追踪与卸载监听器，彻底避免热重载内存泄漏</li>
 * </ul>
 */
public final class EventManager {

    public static final EventManager INSTANCE = new EventManager();

    private record Handler(Object listener, Object owner, Method method, EventPriority priority, boolean ignoreCancelled) {}

    private final Map<Class<? extends Event>, List<Handler>> handlers = new ConcurrentHashMap<>();
    private final Map<Object, List<Class<? extends Event>>> byListener = new ConcurrentHashMap<>();

    private EventManager() {}

    public void register(Object listener) {
        register(listener, guessOwner(listener));
    }

    public void register(Object listener, Object owner) {
        if (listener == null) return;
        Object resolvedOwner = owner != null ? owner : guessOwner(listener);
        List<Class<? extends Event>> registered = new ArrayList<>();
        for (Method method : listener.getClass().getMethods()) {
            EventHandler annotation = method.getAnnotation(EventHandler.class);
            if (annotation == null) continue;
            if (method.getParameterCount() != 1 || !Event.class.isAssignableFrom(method.getParameterTypes()[0])) {
                System.err.println("[事件] " + listener.getClass().getName() + "." + method.getName()
                        + " 签名非法, 需要 单个Event参数");
                continue;
            }
            @SuppressWarnings("unchecked")
            Class<? extends Event> type = (Class<? extends Event>) method.getParameterTypes()[0];
            method.setAccessible(true);
            List<Handler> list = handlers.computeIfAbsent(type, t -> new CopyOnWriteArrayList<>());
            list.add(new Handler(listener, resolvedOwner, method, annotation.priority(), annotation.ignoreCancelled()));
            list.sort(Comparator.comparingInt(h -> h.priority().slot));
            registered.add(type);
        }
        if (registered.isEmpty()) {
            System.err.println("[事件] 监听器 " + listener.getClass().getName() + " 没有任何 @EventHandler 方法");
            return;
        }
        byListener.put(listener, registered);
    }

    private Object guessOwner(Object listener) {
        if (listener instanceof Plugin p) return p;
        return outerInstance(listener);
    }

    public void unregister(Object listener) {
        List<Class<? extends Event>> types = byListener.remove(listener);
        if (types == null) return;
        for (List<Handler> list : handlers.values()) {
            list.removeIf(h -> h.listener() == listener);
        }
    }

    public void unregisterPlugin(Object plugin) {
        if (plugin == null) return;
        for (List<Handler> list : handlers.values()) {
            list.removeIf(h -> h.owner() == plugin
                    || (h.listener() instanceof Plugin p && p == plugin)
                    || isInnerOf(h.listener(), plugin));
        }
        byListener.keySet().removeIf(l -> l == plugin || isInnerOf(l, plugin));
    }

    private boolean isInnerOf(Object listener, Object plugin) {
        return listener != null && listener.getClass().isMemberClass()
                && outerInstance(listener) == plugin;
    }

    private Object outerInstance(Object inner) {
        if (inner == null) return null;
        for (java.lang.reflect.Field f : inner.getClass().getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(f.getModifiers()) && f.getType() == inner.getClass().getDeclaringClass()) {
                try {
                    f.setAccessible(true);
                    return f.get(inner);
                } catch (IllegalAccessException ignored) {}
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public <T extends Event> T fire(T event) {
        if (event == null) return null;
        Class<?> cur = event.getClass();
        List<Handler> exact = handlers.get(cur);
        // 快速路径: 仅精确事件无父监听器时零分配派发
        Class<?> sup = cur.getSuperclass();
        boolean hasParent = false;
        while (sup != null && Event.class.isAssignableFrom(sup)) {
            List<Handler> parentList = handlers.get(sup);
            if (parentList != null && !parentList.isEmpty()) {
                hasParent = true;
                break;
            }
            if (sup == Event.class) break;
            sup = sup.getSuperclass();
        }
        if (!hasParent) {
            if (exact == null || exact.isEmpty()) return event;
            dispatchList(exact, event);
            return event;
        }
        // 完整继承链合并并按优先级排序
        List<Handler> merged = new ArrayList<>();
        if (exact != null) merged.addAll(exact);
        sup = cur.getSuperclass();
        while (sup != null && Event.class.isAssignableFrom(sup)) {
            List<Handler> pl = handlers.get(sup);
            if (pl != null) merged.addAll(pl);
            if (sup == Event.class) break;
            sup = sup.getSuperclass();
        }
        merged.sort(Comparator.comparingInt(h -> h.priority().slot));
        dispatchList(merged, event);
        return event;
    }

    private static void dispatchList(List<Handler> list, Event event) {
        for (Handler h : list) {
            if (h.ignoreCancelled() && event.isCancelled()) continue;
            try {
                h.method().invoke(h.listener(), event);
            } catch (Exception e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                System.err.println("[事件] 处理器异常 " + h.listener().getClass().getName()
                        + "." + h.method().getName() + "(" + event.getEventName() + "): " + cause);
            }
        }
    }

    public Map<Class<? extends Event>, List<Handler>> snapshot() {
        return Collections.unmodifiableMap(handlers);
    }
}
