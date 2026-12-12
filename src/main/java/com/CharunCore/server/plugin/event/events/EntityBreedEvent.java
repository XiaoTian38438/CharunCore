package com.CharunCore.server.plugin.event.events;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.plugin.event.Event;
import com.CharunCore.server.world.entity.MobEntity;

/** 生物繁殖产生幼崽事件（对标 Paper/Bukkit {@code EntityBreedEvent}）。 */
public final class EntityBreedEvent extends Event {
    private final MobEntity entity;
    private final MobEntity mother;
    private final MobEntity father;
    private final NetworkHandler breeder;

    public EntityBreedEvent(MobEntity entity, MobEntity mother, MobEntity father, NetworkHandler breeder) {
        this.entity = entity;
        this.mother = mother;
        this.father = father;
        this.breeder = breeder;
    }

    public MobEntity getEntity() { return entity; }
    public MobEntity getMother() { return mother; }
    public MobEntity getFather() { return father; }
    public NetworkHandler getBreeder() { return breeder; }
}
