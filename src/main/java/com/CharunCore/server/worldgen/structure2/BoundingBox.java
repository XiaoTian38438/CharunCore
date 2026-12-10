package com.CharunCore.server.worldgen.structure2;

public final class BoundingBox {
    public final int minX, minY, minZ, maxX, maxY, maxZ;

    public BoundingBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.minX = minX; this.minY = minY; this.minZ = minZ;
        this.maxX = maxX; this.maxY = maxY; this.maxZ = maxZ;
    }

    public boolean intersects(BoundingBox other) {
        return this.maxX >= other.minX && this.minX <= other.maxX
            && this.maxY >= other.minY && this.minY <= other.maxY
            && this.maxZ >= other.minZ && this.minZ <= other.maxZ;
    }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public boolean contains(BoundingBox other) {
        return other.minX >= minX && other.maxX <= maxX
            && other.minY >= minY && other.maxY <= maxY
            && other.minZ >= minZ && other.maxZ <= maxZ;
    }

    public int getSpanX() { return maxX - minX + 1; }
    public int getSpanY() { return maxY - minY + 1; }
    public int getSpanZ() { return maxZ - minZ + 1; }

    public BoundingBox inflate(int n) {
        return new BoundingBox(minX - n, minY - n, minZ - n, maxX + n, maxY + n, maxZ + n);
    }

    /** #46：整体平移（原版 {@code BoundingBox.move(int,int,int)}）。 */
    public BoundingBox offset(int dx, int dy, int dz) {
        return new BoundingBox(minX + dx, minY + dy, minZ + dz,
            maxX + dx, maxY + dy, maxZ + dz);
    }
}
