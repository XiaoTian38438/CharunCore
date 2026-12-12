package com.CharunCore.server.plugin.api;

import com.CharunCore.server.world.DimensionType;

import java.util.Objects;

/**
 * 世界坐标 + 朝向（对标 Paper/Bukkit {@code org.bukkit.Location}）。
 */
public class Location implements Cloneable {

    private World world;
    private double x;
    private double y;
    private double z;
    private float yaw;
    private float pitch;

    public Location(World world, double x, double y, double z) {
        this(world, x, y, z, 0f, 0f);
    }

    public Location(DimensionType dim, double x, double y, double z) {
        this(World.of(dim), x, y, z, 0f, 0f);
    }

    public Location(World world, double x, double y, double z, float yaw, float pitch) {
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
    }

    public Location(DimensionType dim, double x, double y, double z, float yaw, float pitch) {
        this(World.of(dim), x, y, z, yaw, pitch);
    }

    public World getWorld() { return world; }
    public DimensionType getDimension() { return world == null ? DimensionType.OVERWORLD : world.getDimension(); }
    public Location setWorld(World world) { this.world = world; return this; }

    public double getX() { return x; }
    public double getY() { return y; }
    public double getZ() { return z; }
    public int getBlockX() { return (int) Math.floor(x); }
    public int getBlockY() { return (int) Math.floor(y); }
    public int getBlockZ() { return (int) Math.floor(z); }
    public float getYaw() { return yaw; }
    public float getPitch() { return pitch; }

    public Location setX(double x) { this.x = x; return this; }
    public Location setY(double y) { this.y = y; return this; }
    public Location setZ(double z) { this.z = z; return this; }
    public Location setYaw(float yaw) { this.yaw = yaw; return this; }
    public Location setPitch(float pitch) { this.pitch = pitch; return this; }

    public Location add(double dx, double dy, double dz) {
        this.x += dx; this.y += dy; this.z += dz;
        return this;
    }

    public Location add(Vector v) {
        return add(v.getX(), v.getY(), v.getZ());
    }

    public Location subtract(double dx, double dy, double dz) {
        this.x -= dx; this.y -= dy; this.z -= dz;
        return this;
    }

    public Location subtract(Vector v) {
        return subtract(v.getX(), v.getY(), v.getZ());
    }

    public Vector toVector() {
        return new Vector(x, y, z);
    }

    public Vector getDirection() {
        double rotX = yaw;
        double rotY = pitch;
        double yRad = Math.toRadians(rotY);
        double xz = Math.cos(yRad);
        double vx = -xz * Math.sin(Math.toRadians(rotX));
        double vy = -Math.sin(yRad);
        double vz = xz * Math.cos(Math.toRadians(rotX));
        return new Vector(vx, vy, vz);
    }

    public Location setDirection(Vector vector) {
        double dx = vector.getX(), dy = vector.getY(), dz = vector.getZ();
        if (dx == 0 && dz == 0) {
            pitch = dy > 0 ? -90f : 90f;
            return this;
        }
        double theta = Math.atan2(-dx, dz);
        yaw = (float) Math.toDegrees((theta + 2 * Math.PI) % (2 * Math.PI));
        double xz = Math.sqrt(dx * dx + dz * dz);
        pitch = (float) Math.toDegrees(Math.atan(-dy / xz));
        return this;
    }

    public double distanceSquared(Location o) {
        if (o == null) throw new IllegalArgumentException("Location 不能为 null");
        if (world != null && o.world != null && world.getDimension() != o.world.getDimension()) {
            throw new IllegalArgumentException("不能跨维度计算距离");
        }
        double dx = x - o.x, dy = y - o.y, dz = z - o.z;
        return dx * dx + dy * dy + dz * dz;
    }

    public double distance(Location o) {
        return Math.sqrt(distanceSquared(o));
    }

    public Block getBlock() {
        return new Block(world != null ? world : World.overworld(), getBlockX(), getBlockY(), getBlockZ());
    }

    @Override
    public Location clone() {
        return new Location(world, x, y, z, yaw, pitch);
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof Location o)) return false;
        return Objects.equals(getDimension(), o.getDimension())
                && Double.compare(x, o.x) == 0
                && Double.compare(y, o.y) == 0
                && Double.compare(z, o.z) == 0
                && Float.compare(yaw, o.yaw) == 0
                && Float.compare(pitch, o.pitch) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(getDimension(), x, y, z, yaw, pitch);
    }
}
