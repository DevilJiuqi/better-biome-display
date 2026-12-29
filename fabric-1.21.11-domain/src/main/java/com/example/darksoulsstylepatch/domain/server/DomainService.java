package com.example.darksoulsstylepatch.domain.server;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.DomainBox;
import com.example.darksoulsstylepatch.domain.DomainBoxSet;
import net.minecraft.server.world.ServerWorld;

import java.util.List;
import java.util.UUID;

/**
 * 领域服务端服务：负责领域存储获取、创建校验、删除、附近查询。
 */
public final class DomainService {

    public static final int DEFAULT_MAX_DOMAINS_PER_PLAYER = 50;

    private DomainService() {}

    /** 获取某维度的领域存储（每维度一份）。必须用 getOrCreate，否则首次不存在时 get() 返回 null 导致 NPE。 */
    public static DomainStorage getStorage(ServerWorld world) {
        return world.getPersistentStateManager().getOrCreate(DomainStorage.TYPE);
    }

    /** 校验并创建领域。返回错误信息（null 表示成功）。 */
    public static String createDomain(ServerWorld world, UUID owner, Domain domain) {
        DomainStorage storage = getStorage(world);

        // 单玩家领域数量上限（自然领域 owner 为 null，不受限制）；上限由服主配置（规格十.6）
        if (owner != null) {
            int maxOwned = com.example.darksoulsstylepatch.config.ModConfig.domainMaxPerPlayer;
            if (maxOwned < 1) maxOwned = 1;
            int owned = storage.getByOwner(owner).size();
            if (owned >= maxOwned) {
                return "error.too_many_domains";
            }
        }

        // 玩家领域之间不可重叠
        if (domain.shape != null && storage.overlaps(domain.shape, null)) {
            return "error.overlap";
        }

        // 领域总大小限制：**外接范围**（含中间空隙）边长 ≤ 上限，合并后矩形数 ≤ 上限
        String sizeErr = validateShapeLimits(domain.shape);
        if (sizeErr != null) return sizeErr;

        // 新建：内容版本从此刻开始
        domain.updatedAt = System.currentTimeMillis();
        storage.add(domain);
        return null;
    }

    /** 更新领域（改全部内容，兼容旧调用）。 */
    public static String updateDomain(ServerWorld world, Domain updated) {
        return updateDomain(world, updated,
                com.example.darksoulsstylepatch.domain.network.DomainPayloads.CHANGE_ALL);
    }

    /**
     * 更新领域：**只合并客户端声明改过的部分**。
     *
     * 例如"魔杖保存形状"只会带 CHANGE_SHAPE，那么名字、HUD 参数、权限都保持服务端当前值，
     * 不会被客户端手上的旧快照覆盖（避免 A 保存形状时把 B 刚加的权限冲掉）。
     *
     * @param changeMask 位掩码，见 DomainPayloads.CHANGE_*
     */
    public static String updateDomain(ServerWorld world, Domain updated, int changeMask) {
        DomainStorage storage = getStorage(world);
        Domain existing = storage.get(updated.id);
        if (existing == null) {
            return "error.not_found";
        }

        // 这六个字段永远以服务端为准，客户端保存不允许覆盖
        updated.owner = existing.owner;
        updated.grantedPlayers = existing.grantedPlayers;
        updated.id = existing.id;
        updated.dimension = existing.dimension;
        updated.createdAt = existing.createdAt;
        updated.editingBy = existing.editingBy;

        // 按掩码合并：没声明改过的字段，一律保留服务端当前值
        if ((changeMask & com.example.darksoulsstylepatch.domain.network.DomainPayloads.CHANGE_SHAPE) == 0) {
            updated.shape = existing.shape;
        }
        if ((changeMask & com.example.darksoulsstylepatch.domain.network.DomainPayloads.CHANGE_NAME) == 0) {
            updated.name = existing.name;
        }
        if ((changeMask & com.example.darksoulsstylepatch.domain.network.DomainPayloads.CHANGE_PARAMS) == 0) {
            updated.textConfig = existing.textConfig;
            updated.backgroundConfig = existing.backgroundConfig;
            updated.soundConfig = existing.soundConfig;
        }

        // 尺寸限制（外接范围边长 / 矩形数）：**修改领域同样要校验**，否则能绕过上限
        String sizeErr = validateShapeLimits(updated.shape);
        if (sizeErr != null) return sizeErr;

        // 合并后再做重叠校验（排除自身）
        if (updated.shape != null && storage.overlaps(updated.shape, updated.id)) {
            return "error.overlap";
        }

        // 内容没变（保存了但什么都没改）→ 保持原版本，避免让所有客户端清单失效
        updated.updatedAt = existing.contentEquals(updated)
                ? existing.updatedAt
                : Math.max(System.currentTimeMillis(), existing.updatedAt + 1L);
        storage.add(updated);
        return null;
    }

    /**
     * 形状尺寸校验（新建 / 修改共用）。
     *
     * 边长按**外接范围**算（含中间未绘制的空隙），矩形数按合并后的数量算。
     * 两个上限都来自服主配置，配错时按 1 兜底。
     *
     * @return 错误码；null = 通过
     */
    private static String validateShapeLimits(com.example.darksoulsstylepatch.domain.DomainBoxSet shape) {
        if (shape == null) return null;
        int maxEdge = Math.max(1, com.example.darksoulsstylepatch.config.ModConfig.domainMaxEdgeLength);
        int maxBoxes = Math.max(1, com.example.darksoulsstylepatch.config.ModConfig.domainMaxBoxes);
        if (shape.getExtentLength() > maxEdge) return "error.too_large";
        if (shape.size() > maxBoxes) return "error.too_many_boxes";
        return null;
    }

    /** 删除领域。 */
    public static void deleteDomain(ServerWorld world, UUID id) {
        DomainStorage storage = getStorage(world);
        storage.remove(id);
    }

    /** 附近领域查询（以玩家所在区块为中心，radius 区块范围）。 */
    public static List<Domain> getNearby(ServerWorld world, int blockX, int blockZ, int radiusChunks) {
        DomainStorage storage = getStorage(world);
        long chunkKey = com.example.darksoulsstylepatch.domain.DomainChunkPos.fromBlock(blockX, blockZ);
        return storage.getIndex().queryRadius(chunkKey, radiusChunks);
    }

    /** 单次选区校验（边长、矩形数，服主可配）。返回错误信息（null 表示通过）。 */
    public static String validateSelection(DomainBoxSet shape) {
        if (shape == null || shape.isEmpty()) return "error.empty_selection";
        int maxEdge = Math.max(1, com.example.darksoulsstylepatch.config.ModConfig.selectionMaxEdgeLength);
        int maxBoxes = Math.max(1, com.example.darksoulsstylepatch.config.ModConfig.selectionMaxBoxes);
        for (DomainBox b : shape.getBoxes()) {
            if (b.getMaxEdgeLength() > maxEdge) return "error.selection_too_large";
        }
        if (shape.size() > maxBoxes) return "error.selection_too_many_boxes";
        return null;
    }

    // ========== 权限层级（规格十：创建者全部权限 / 被分享者仅样式） ==========

    /**
     * 服务端更新权限权威校验：
     * - 创建者：全部权限；
     * - 被分享者（grantedPlayers）：除"删除领域"与"再次分享"外拥有全部权限
     *   （可改形状/名字/样式，删除由删除接口单独限创建者，分享/撤销由指令层限创建者）；
     * - 自然领域（owner==null）：任何玩家不可更新。
     */
    public static String validateUpdatePermission(Domain existing, Domain submitted, UUID requester) {
        if (existing == null || requester == null) return "error.no_permission";
        if (java.util.Objects.equals(existing.owner, requester)) return null;
        if (existing.owner == null) return "error.no_permission"; // 自然领域不可由玩家修改
        if (existing.grantedPlayers != null && existing.grantedPlayers.contains(requester)) return null;
        return "error.no_permission";
    }

    /** 授权某玩家编辑某领域（调用方负责校验仅创建者可授权）。返回是否成功。 */
    public static boolean grantShare(ServerWorld world, Domain domain, UUID target) {
        if (domain == null || target == null || domain.owner == null) return false;
        if (domain.grantedPlayers == null) domain.grantedPlayers = new java.util.HashSet<>();
        if (domain.grantedPlayers.add(target)) {
            // 权限变更属于内容变化
            domain.updatedAt = Math.max(System.currentTimeMillis(), domain.updatedAt + 1L);
            getStorage(world).add(domain);
        }
        return true;
    }

    /** 撤销某玩家的编辑授权（调用方负责校验仅创建者可撤销）。返回是否成功。 */
    public static boolean revokeShare(ServerWorld world, Domain domain, UUID target) {
        if (domain == null || target == null || domain.grantedPlayers == null) return false;
        if (domain.grantedPlayers.remove(target)) {
            // 权限变更属于内容变化
            domain.updatedAt = Math.max(System.currentTimeMillis(), domain.updatedAt + 1L);
            getStorage(world).add(domain);
        }
        return true;
    }

    // ========== 并发编辑锁（规格十.7） ==========

    /** 该领域是否正被他人（非 requester）编辑。 */
    public static boolean isLockedByOther(Domain d, UUID requester) {
        return d != null && d.editingBy != null && (requester == null || !d.editingBy.equals(requester));
    }

    /**
     * 服务端申请加锁。可加锁者 = 创建者或被授权玩家（自然领域 owner null 不可编辑）。
     * 返回 null 表示成功；"error.locked" 表示正被他人编辑；其余为权限错误。
     */
    public static String acquireEditLock(ServerWorld world, Domain domain, UUID player) {
        if (domain == null) return "error.domain_not_found";
        if (domain.owner == null) return "error.no_permission"; // 自然领域不可由玩家编辑
        if (player == null) return "error.no_permission";
        boolean canEdit = java.util.Objects.equals(domain.owner, player)
                || (domain.grantedPlayers != null && domain.grantedPlayers.contains(player));
        if (!canEdit) return "error.no_permission";
        if (domain.editingBy != null && !domain.editingBy.equals(player)) return "error.locked";
        domain.editingBy = player;
        getStorage(world).add(domain);
        return null;
    }

    /** 释放锁（仅持锁者本人可释放）。返回是否发生了释放。 */
    public static boolean releaseEditLock(ServerWorld world, Domain domain, UUID player) {
        if (domain == null || player == null) return false;
        if (domain.editingBy == null || !domain.editingBy.equals(player)) return false;
        domain.editingBy = null;
        getStorage(world).add(domain);
        return true;
    }

    /**
     * 转让领域所有权：newOwner 成为创建者，并从授权列表里移除（他不再需要"被授权"）。
     * 同时清空编辑锁（换主人后旧锁作废），刷新 updatedAt。
     */
    public static boolean transferOwnership(ServerWorld world, Domain domain, UUID newOwner) {
        if (world == null || domain == null || domain.id == null || newOwner == null) return false;
        domain.owner = newOwner;
        if (domain.grantedPlayers != null) {
            domain.grantedPlayers.remove(newOwner);
        }
        domain.editingBy = null;
        domain.updatedAt = Math.max(System.currentTimeMillis(), domain.updatedAt + 1L);
        getStorage(world).add(domain);
        return true;
    }

    /** 清除某玩家持有的所有锁（断线/切服时调用）。返回是否清理了任何领域。 */
    public static boolean releaseAllLocksOf(ServerWorld world, UUID player) {
        boolean changed = false;
        if (player == null) return false;
        DomainStorage storage = getStorage(world);
        for (Domain d : storage.getAll()) {
            if (d != null && d.editingBy != null && d.editingBy.equals(player)) {
                d.editingBy = null;
                storage.add(d);
                changed = true;
            }
        }
        return changed;
    }
}
