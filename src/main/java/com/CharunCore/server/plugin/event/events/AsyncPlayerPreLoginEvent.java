package com.CharunCore.server.plugin.event.events;

import com.CharunCore.server.plugin.event.Event;

import java.net.InetAddress;
import java.util.UUID;

/** 玩家登录前置校验事件（对标 Paper/Bukkit {@code AsyncPlayerPreLoginEvent}）。 */
public final class AsyncPlayerPreLoginEvent extends Event {

    public enum Result {
        ALLOWED,
        KICK_FULL,
        KICK_BANNED,
        KICK_WHITELIST,
        KICK_OTHER
    }

    private final String name;
    private final UUID uniqueId;
    private final InetAddress address;
    private Result loginResult = Result.ALLOWED;
    private String kickMessage = "";

    public AsyncPlayerPreLoginEvent(String name, InetAddress address, UUID uniqueId) {
        this.name = name;
        this.address = address;
        this.uniqueId = uniqueId;
    }

    public String getName() { return name; }
    public UUID getUniqueId() { return uniqueId; }
    public InetAddress getAddress() { return address; }

    public Result getLoginResult() { return loginResult; }
    public String getKickMessage() { return kickMessage; }

    public void allow() {
        this.loginResult = Result.ALLOWED;
        this.kickMessage = "";
    }

    public void disallow(Result result, String message) {
        this.loginResult = result == null ? Result.KICK_OTHER : result;
        this.kickMessage = message == null ? "" : message;
    }
}
