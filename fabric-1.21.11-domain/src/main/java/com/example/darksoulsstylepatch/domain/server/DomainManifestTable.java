package com.example.darksoulsstylepatch.domain.server;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.DomainBox;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 服务端"每个玩家手上那份清单"的内存表（清单需求 4.1 / 4.5）。
 *
 * 表内容：玩家 UUID → (领域 id → 该玩家手上的 updatedAt)
 * 额外记录：每个玩家上次检查的位置（移动检测用）
 *
 * 全部只在内存，玩家下线立即丢弃，不持久化。
 */
public final class DomainManifestTable {

    private DomainManifestTable() {}

    /** 加载半径（格）：范围内"缺的 / 旧的"会推给他。 */
    public static final int AREA_RADIUS = 128;

    /** 移动触发距离（格）：只有走过这么远才重新查一次附近。 */
    public static final int MOVE_TRIGGER = 64;

    /** 变更推送的外扩距离（格）：领域包围盒外扩这么多以内的玩家会立即收到更新。 */
    public static final int PUSH_MARGIN = 128;

    /** 玩家 → (领域 id → 手上的版本) */
    private static final Map<UUID, Map<UUID, Long>> tables = new HashMap<>();

    /** 玩家 → 上次检查位置 */
    private static final Map<UUID, LastPos> lastPositions = new HashMap<>();

    private static final class LastPos {
        final String dimension;
        final int x;
        final int z;

        LastPos(String dimension, int x, int z) {
            this.dimension = dimension;
            this.x = x;
            this.z = z;
        }
    }

    // ========== 表操作 ==========

    /** 进服上报：用客户端报的内容重建该玩家的表。 */
    public static void replaceReport(UUID player, Map<UUID, Long> reported) {
        if (player == null) return;
        Map<UUID, Long> table = new HashMap<>();
        if (reported != null) table.putAll(reported);
        tables.put(player, table);
    }

    /** 该玩家手上这个领域的版本；没下载过返回 null。 */
    public static Long versionOf(UUID player, UUID domainId) {
        Map<UUID, Long> t = tables.get(player);
        return t == null ? null : t.get(domainId);
    }

    public static void put(UUID player, UUID domainId, long version) {
        if (player == null || domainId == null) return;
        tables.computeIfAbsent(player, k -> new HashMap<>()).put(domainId, version);
    }

    public static void remove(UUID player, UUID domainId) {
        Map<UUID, Long> t = tables.get(player);
        if (t != null) t.remove(domainId);
    }

    /** 该玩家手上有的全部领域 id（用于算 deletedIds）。 */
    public static Set<UUID> knownIds(UUID player) {
        Map<UUID, Long> t = tables.get(player);
        return t == null ? new HashSet<>() : new HashSet<>(t.keySet());
    }

    public static boolean hasReport(UUID player) {
        return tables.containsKey(player);
    }

    /** 玩家下线：整条丢弃。 */
    public static void drop(UUID player) {
        tables.remove(player);
        lastPositions.remove(player);
    }

    public static void clear() {
        tables.clear();
        lastPositions.clear();
    }

    // ========== 移动检测 ==========

    /**
     * 是否需要重新检查一次附近：没记录过位置 / 维度变了 / 走超过 {@link #MOVE_TRIGGER} 格。
     *
     * 站着不动的玩家这里只做几次整数比较，**不会调用区域查询**。
     */
    public static boolean shouldCheck(ServerPlayerEntity player) {
        if (player == null || player.getEntityWorld() == null) return false;
        LastPos last = lastPositions.get(player.getUuid());
        if (last == null) return true;
        String dim = player.getEntityWorld().getRegistryKey().getValue().toString();
        if (!dim.equals(last.dimension)) return true;
        int dx = player.getBlockX() - last.x;
        int dz = player.getBlockZ() - last.z;
        return (long) dx * dx + (long) dz * dz >= (long) MOVE_TRIGGER * MOVE_TRIGGER;
    }

    /** 记录本次检查位置（检查完再调用，避免查询失败后永远不重试）。 */
    public static void updatePos(ServerPlayerEntity player) {
        if (player == null || player.getEntityWorld() == null) return;
        lastPositions.put(player.getUuid(), new LastPos(
                player.getEntityWorld().getRegistryKey().getValue().toString(),
                player.getBlockX(), player.getBlockZ()));
    }

    // ========== 距离判断 ==========

    /**
     * 玩家是否在"该领域包围盒外扩 radius 格"内（维度也要一致）。
     * 用每个矩形单独判断，兼容一个领域含多块相距很远的区域。
     */
    public static boolean isNear(ServerPlayerEntity player, Domain domain, int radius) {
        if (player == null || domain == null || domain.shape == null || player.getEntityWorld() == null) {
            return false;
        }
        String dim = player.getEntityWorld().getRegistryKey().getValue().toString();
        if (domain.dimension != null && !domain.dimension.equals(dim)) return false;
        int x = player.getBlockX();
        int z = player.getBlockZ();
        for (DomainBox b : domain.shape.getBoxes()) {
            if (x >= b.minX - radius && x <= b.maxX + radius
                    && z >= b.minZ - radius && z <= b.maxZ + radius) {
                return true;
            }
        }
        return false;
    }
}
