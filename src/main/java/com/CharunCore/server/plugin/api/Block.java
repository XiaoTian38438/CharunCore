package com.CharunCore.server.plugin.api;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;

/**
 * 方块操作对象（对标 Paper/Bukkit {@code org.bukkit.block.Block}）。
 */
public final class Block {

    private final World world;
    private final int x;
    private final int y;
    private final int z;

    public Block(World world, int x, int y, int z) {
        this.world = world != null ? world : World.overworld();
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public World getWorld() { return world; }
    public DimensionType getDimension() { return world.getDimension(); }
    public int getX() { return x; }
    public int getY() { return y; }
    public int getZ() { return z; }
    public Location getLocation() { return new Location(world, x, y, z); }

    public int getStateId() {
        return WorldManager.getBlockState(world.getDimension(), x, y, z);
    }

    public String getType() {
        String name = BlockStateHelper.getName(getStateId());
        return name == null ? "air" : name;
    }

    public void setType(String blockName, String... props) {
        world.setBlock(x, y, z, blockName, props);
    }

    public void setStateId(int stateId) {
        world.setBlockState(x, y, z, stateId);
    }

    public String getProperty(String key) {
        return BlockStateHelper.getProp(getStateId(), key);
    }

    public void setProperty(String key, String value) {
        int next = BlockStateHelper.withProp(getStateId(), key, value);
        setStateId(next);
    }

    public boolean isEmpty() {
        int st = getStateId();
        if (st == 0) return true;
        String n = getType();
        return "air".equals(n) || "cave_air".equals(n) || "void_air".equals(n);
    }

    public boolean isLiquid() {
        String n = getType();
        return "water".equals(n) || "lava".equals(n);
    }

    public boolean isSolid() {
        int st = getStateId();
        return st != 0 && !isEmpty() && !isLiquid();
    }

    public Block getRelative(int dx, int dy, int dz) {
        return new Block(world, x + dx, y + dy, z + dz);
    }

    public boolean breakNaturally() {
        String name = getType();
        if (isEmpty()) return false;
        setType("air");
        int itemId = BlockManager.getItemIdByName(name);
        if (itemId > 0) {
            world.dropItem(x + 0.5, y + 0.5, z + 0.5, ItemStack.of(name, 1));
        }
        return true;
    }

    public int getLightLevel() {
        return com.CharunCore.server.world.light.LightEngine.blockLight(world.getDimension(), x, y, z);
    }

    public int getSkyLightLevel() {
        return com.CharunCore.server.world.light.LightEngine.skyLight(world.getDimension(), x, y, z);
    }

    public void sendUpdate(Player player) {
        if (player != null) {
            Packets.sendBlockChange(player, x, y, z, getStateId());
        } else {
            NetworkHandler.broadcastBlockChange(world.getDimension(), x, y, z, getStateId());
        }
    }
}
