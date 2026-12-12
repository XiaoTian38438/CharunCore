package com.CharunCore.server.plugin.api;

/**
 * 3D 向量（对标 Paper/Bukkit {@code org.bukkit.util.Vector}）。
 */
public class Vector implements Cloneable {

    private double x;
    private double y;
    private double z;

    public Vector() { this(0, 0, 0); }

    public Vector(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public double getX() { return x; }
    public double getY() { return y; }
    public double getZ() { return z; }
    public int getBlockX() { return (int) Math.floor(x); }
    public int getBlockY() { return (int) Math.floor(y); }
    public int getBlockZ() { return (int) Math.floor(z); }

    public Vector setX(double x) { this.x = x; return this; }
    public Vector setY(double y) { this.y = y; return this; }
    public Vector setZ(double z) { this.z = z; return this; }

    public Vector add(Vector v) { this.x += v.x; this.y += v.y; this.z += v.z; return this; }
    public Vector subtract(Vector v) { this.x -= v.x; this.y -= v.y; this.z -= v.z; return this; }
    public Vector multiply(double m) { this.x *= m; this.y *= m; this.z *= m; return this; }
    public Vector multiply(Vector v) { this.x *= v.x; this.y *= v.y; this.z *= v.z; return this; }

    public double lengthSquared() { return x * x + y * y + z * z; }
    public double length() { return Math.sqrt(lengthSquared()); }

    public double distance(Vector o) { return Math.sqrt(distanceSquared(o)); }
    public double distanceSquared(Vector o) {
        double dx = x - o.x, dy = y - o.y, dz = z - o.z;
        return dx * dx + dy * dy + dz * dz;
    }

    public double dot(Vector o) { return x * o.x + y * o.y + z * o.z; }

    public Vector crossProduct(Vector o) {
        return new Vector(
                y * o.z - z * o.y,
                z * o.x - x * o.z,
                x * o.y - y * o.x);
    }

    public Vector normalize() {
        double len = length();
        if (len > 1e-9) { x /= len; y /= len; z /= len; }
        return this;
    }

    public Vector zero() { x = 0; y = 0; z = 0; return this; }

    public Location toLocation(World world) {
        return new Location(world, x, y, z);
    }

    @Override
    public Vector clone() {
        return new Vector(x, y, z);
    }

    @Override
    public String toString() {
        return "Vector{" + x + ", " + y + ", " + z + '}';
    }
}
