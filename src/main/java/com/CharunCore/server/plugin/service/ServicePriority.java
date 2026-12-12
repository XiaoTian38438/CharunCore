package com.CharunCore.server.plugin.service;

/** 服务优先级（对标 Paper/Bukkit {@code ServicePriority}）。 */
public enum ServicePriority {
    LOWEST(0),
    LOW(1),
    NORMAL(2),
    HIGH(3),
    HIGHEST(4);

    public final int weight;

    ServicePriority(int weight) {
        this.weight = weight;
    }
}
