package com.CharunCore.server.plugin.event.events;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.plugin.api.ItemStack;
import com.CharunCore.server.plugin.event.Event;

/** 玩家 F 键切换主副手物品事件（对标 Paper/Bukkit {@code PlayerSwapHandItemsEvent}）。 */
public final class PlayerSwapHandItemsEvent extends Event {
    private final NetworkHandler player;
    private ItemStack mainHandItem;
    private ItemStack offHandItem;

    public PlayerSwapHandItemsEvent(NetworkHandler player, ItemStack mainHandItem, ItemStack offHandItem) {
        this.player = player;
        this.mainHandItem = mainHandItem;
        this.offHandItem = offHandItem;
    }

    public NetworkHandler getPlayer() { return player; }
    public ItemStack getMainHandItem() { return mainHandItem; }
    public void setMainHandItem(ItemStack item) { this.mainHandItem = item; }
    public ItemStack getOffHandItem() { return offHandItem; }
    public void setOffHandItem(ItemStack item) { this.offHandItem = item; }
}
