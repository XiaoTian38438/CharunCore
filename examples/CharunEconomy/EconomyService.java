package com.example.economy;

import java.util.UUID;

/**
 * 经济系统公共服务接口，通过 {@code ServicesManager} 注册后可被商店/任务等插件直接消费。
 */
public interface EconomyService {

    String currencyName();

    String format(double amount);

    double getBalance(UUID uuid);

    double getBalance(String playerName);

    boolean has(UUID uuid, double amount);

    boolean withdraw(UUID uuid, double amount);

    boolean deposit(UUID uuid, double amount);

    void setBalance(UUID uuid, double amount);
}
