package com.example.darksoulsstylepatch.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 领域空间索引：区块 key(long) → 该区块内注册的领域列表。
 * 用于快速查找玩家所在区块附近的领域，避免全量遍历。
 * 纯 Java，跨加载器通用。
 */
public class DomainSpatialIndex {
    private final Map<Long, List<Domain>> index = new HashMap<>();

    /** 注册一个领域到其覆盖的所有区块。 */
    public void register(Domain domain) {
        for (Long key : domain.getChunkKeys()) {
            index.computeIfAbsent(key, k -> new ArrayList<>()).add(domain);
        }
    }

    /**
     * 移除一个领域（从所有区块）。
     *
     * **按 id 移除，不能按引用**：`Domain` 没有重写 equals，
     * 而 `DomainStorage.add` 会用新对象替换旧对象 —— 用引用比较会删不掉旧实例，
     * 导致索引里残留"已删除的领域"，`queryRadius` 又把它们当作存在的推给客户端（幽灵领域）。
     */
    public void unregister(Domain domain) {
        if (domain == null || domain.id == null) return;
        Set<Long> keys = domain.getChunkKeys();
        for (Long key : keys) {
            List<Domain> list = index.get(key);
            if (list != null) {
                list.removeIf(d -> d != null && java.util.Objects.equals(d.id, domain.id));
                if (list.isEmpty()) {
                    index.remove(key);
                }
            }
        }
    }

    /** 重新注册（形状改变后调用：先 unregister 再 register，或直接用 refresh）。 */
    public void refresh(Domain domain) {
        unregister(domain);
        register(domain);
    }

    /**
     * 查询某个区块 key 上的领域（去重）。
     */
    public List<Domain> queryChunk(long chunkKey) {
        List<Domain> list = index.get(chunkKey);
        return list == null ? List.of() : list;
    }

    /**
     * 查询以某区块为中心、半径 radius 区块范围内覆盖到的所有领域（去重）。
     */
    public List<Domain> queryRadius(long centerChunkKey, int radius) {
        int cx = DomainChunkPos.getChunkX(centerChunkKey);
        int cz = DomainChunkPos.getChunkZ(centerChunkKey);
        // **按 id 去重**：索引里可能有同一领域的多个实例（历史残留），
        // 用 Set<Domain> 只会按引用去重，会把同一个领域返回两次。
        Map<java.util.UUID, Domain> result = new java.util.LinkedHashMap<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                List<Domain> list = index.get(DomainChunkPos.toLong(cx + dx, cz + dz));
                if (list == null) continue;
                for (Domain d : list) {
                    if (d != null && d.id != null) result.putIfAbsent(d.id, d);
                }
            }
        }
        return new ArrayList<>(result.values());
    }

    /** 清除全部索引（存档加载/重建时用）。 */
    public void clear() {
        index.clear();
    }
}
