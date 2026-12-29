package com.example.darksoulsstylepatch.domain.server;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.DomainBoxSet;
import com.example.darksoulsstylepatch.domain.DomainSpatialIndex;
import com.mojang.serialization.Codec;
import net.minecraft.datafixer.DataFixTypes;
import net.minecraft.world.PersistentState;
import net.minecraft.world.PersistentStateType;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 领域服务端存储（PersistentState），每维度一份，绑定存档。
 * 存 List&lt;Domain&gt;，并在内存中维护空间索引用于快速查询。
 * 1.21.11 使用 PersistentStateType + Codec 序列化。
 */
public class DomainStorage extends PersistentState {

    private final List<Domain> domains = new ArrayList<>();
    private final DomainSpatialIndex index = new DomainSpatialIndex();

    public static final Codec<DomainStorage> CODEC = Codec.list(Domain.CODEC)
            .xmap(DomainStorage::new, storage -> storage.domains);

    public static final PersistentStateType<DomainStorage> TYPE = new PersistentStateType<>(
            "better_biome_display_domains",
            DomainStorage::new,
            CODEC,
            DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    public DomainStorage() {
    }

    private DomainStorage(List<Domain> domains) {
        this.domains.addAll(domains);
        // 重建空间索引
        for (Domain d : domains) {
            if (d.shape != null) index.register(d);
        }
    }

    // ========== 增删改查 ==========

    /** 添加领域（并注册到空间索引）。 */
    public void add(Domain domain) {
        // 原位替换：以前是 removeIf + add，导致"刚保存的领域"被挪到列表末尾 →
        // 客户端同步后参数切换表的顺序会跟着漂移（选谁保存，谁就跑到后面）。
        for (int i = 0; i < domains.size(); i++) {
            if (java.util.Objects.equals(domains.get(i).id, domain.id)) {
                domains.set(i, domain);
                index.refresh(domain);
                markDirty();
                return;
            }
        }
        domains.add(domain);
        index.refresh(domain);
        markDirty();
    }

    /** 删除领域。 */
    public void remove(UUID id) {
        Domain target = null;
        for (Domain d : domains) {
            if (java.util.Objects.equals(d.id, id)) {
                target = d;
                break;
            }
        }
        if (target != null) {
            domains.remove(target);
            index.unregister(target);
            markDirty();
        }
    }

    /** 按 id 获取领域。 */
    public Domain get(UUID id) {
        for (Domain d : domains) {
            if (java.util.Objects.equals(d.id, id)) return d;
        }
        return null;
    }

    /** 获取某玩家拥有的领域。 */
    public List<Domain> getByOwner(UUID owner) {
        List<Domain> result = new ArrayList<>();
        for (Domain d : domains) {
            if (java.util.Objects.equals(d.owner, owner)) result.add(d);
        }
        return result;
    }

    /** 获取所有领域。 */
    public List<Domain> getAll() {
        return new ArrayList<>(domains);
    }

    /**
     * 获取某玩家可见的领域：自己创建的领域 + 被分享权限的领域（第5步实现分享）。
     * 服务端按此过滤下发，客户端不接收他人无权限领域。
     */
    public List<Domain> getVisibleTo(UUID playerUuid) {
        List<Domain> result = new ArrayList<>();
        if (playerUuid == null) return result;
        for (Domain d : domains) {
            if (java.util.Objects.equals(d.owner, playerUuid)) {
                result.add(d);
                continue;
            }
            // 被分享权限：d.grantedPlayers 包含 playerUuid（第5步）
            if (d.grantedPlayers != null && d.grantedPlayers.contains(playerUuid)) {
                result.add(d);
            }
        }
        return result;
    }

    /** 该存储中的领域总数。 */
    public int size() {
        return domains.size();
    }

    /** 与某个矩形集合是否有重叠（玩家领域之间不可重叠）。 */
    public boolean overlaps(DomainBoxSet shape, UUID excludeId) {
        for (Domain d : domains) {
            if (excludeId != null && java.util.Objects.equals(d.id, excludeId)) continue;
            if (d.shape != null && shape.intersects(d.shape)) return true;
        }
        return false;
    }

    /** 空间索引访问（用于附近查询）。 */
    public DomainSpatialIndex getIndex() {
        return index;
    }
}
