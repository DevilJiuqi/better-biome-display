package com.example.darksoulsstylepatch.domain;

/**
 * 区块坐标（纯 Java，用 long 编码 (x,z) 作为索引 key，类似 Minecraft 的 ChunkPos.toLong）。
 */
public final class DomainChunkPos {
    private DomainChunkPos() {}

    /** 方块坐标 → 区块坐标（向下取整）。 */
    public static int blockToChunk(int blockCoord) {
        return blockCoord >> 4;
    }

    /** 编码 (x,z) 为 long key。 */
    public static long toLong(int chunkX, int chunkZ) {
        return (long) chunkX & 0xFFFFFFFFL | ((long) chunkZ & 0xFFFFFFFFL) << 32;
    }

    /** 解码 key 的 x。 */
    public static int getChunkX(long key) {
        return (int) (key & 0xFFFFFFFFL);
    }

    /** 解码 key 的 z。 */
    public static int getChunkZ(long key) {
        return (int) (key >> 32);
    }

    /** 方块坐标直接编码为区块 key。 */
    public static long fromBlock(int blockX, int blockZ) {
        return toLong(blockToChunk(blockX), blockToChunk(blockZ));
    }
}
