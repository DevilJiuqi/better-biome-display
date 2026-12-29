package com.example.darksoulsstylepatch.domain;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Objects;

/**
 * 领域矩形（BlockBox 的纯 Java 替代）。
 * 不可变，表示一个轴对齐的、含端点的矩形区域（整数坐标，类似 Minecraft 的 BlockBox）。
 * 跨加载器通用，不依赖任何 Minecraft 类。
 */
public final class DomainBox {
    public final int minX, minY, minZ;
    public final int maxX, maxY, maxZ;

    /** Codec 序列化。 */
    public static final Codec<DomainBox> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.fieldOf("minX").forGetter(b -> b.minX),
            Codec.INT.fieldOf("minY").forGetter(b -> b.minY),
            Codec.INT.fieldOf("minZ").forGetter(b -> b.minZ),
            Codec.INT.fieldOf("maxX").forGetter(b -> b.maxX),
            Codec.INT.fieldOf("maxY").forGetter(b -> b.maxY),
            Codec.INT.fieldOf("maxZ").forGetter(b -> b.maxZ)
    ).apply(instance, DomainBox::new));

    public DomainBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
    }

    /** 从两个角点创建（自动归一化大小顺序）。 */
    public static DomainBox fromCorners(int x1, int y1, int z1, int x2, int y2, int z2) {
        return new DomainBox(
                Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2)
        );
    }

    public int getSizeX() {
        return maxX - minX + 1;
    }

    public int getSizeY() {
        return maxY - minY + 1;
    }

    public int getSizeZ() {
        return maxZ - minZ + 1;
    }

    /** 最大边长（用于单次选区长度校验）。 */
    public int getMaxEdgeLength() {
        return Math.max(getSizeX(), Math.max(getSizeY(), getSizeZ()));
    }

    /** 是否有效（非零体积）。 */
    public boolean isValid() {
        return maxX >= minX && maxY >= minY && maxZ >= minZ;
    }

    /** 与另一个矩形是否有交集（含端点）。 */
    public boolean intersects(DomainBox other) {
        return this.minX <= other.maxX && this.maxX >= other.minX
                && this.minY <= other.maxY && this.maxY >= other.minY
                && this.minZ <= other.maxZ && this.maxZ >= other.minZ;
    }

    /** 是否完全包含另一个矩形。 */
    public boolean contains(DomainBox other) {
        return this.minX <= other.minX && this.maxX >= other.maxX
                && this.minY <= other.minY && this.maxY >= other.maxY
                && this.minZ <= other.minZ && this.maxZ >= other.maxZ;
    }

    /** 某个点是否在此矩形内。 */
    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    /** 返回此矩形的副本。 */
    public DomainBox copy() {
        return new DomainBox(minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DomainBox other)) return false;
        return minX == other.minX && minY == other.minY && minZ == other.minZ
                && maxX == other.maxX && maxY == other.maxY && maxZ == other.maxZ;
    }

    @Override
    public int hashCode() {
        return Objects.hash(minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Override
    public String toString() {
        return "DomainBox{" + minX + "," + minY + "," + minZ + " -> " + maxX + "," + maxY + "," + maxZ + "}";
    }
}
