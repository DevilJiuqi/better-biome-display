package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.domain.Domain;
import net.minecraft.client.MinecraftClient;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 客户端领域管理器（暂存当前客户端已知的领域）。
 * 后续接入服务端持久化后，此管理器作为客户端缓存（从服务端同步）。
 * 附带客户端"权限展示"查询：谁能管理、下拉列表怎么排序、标记是什么（对应规格十权限层级）。
 */
public final class DomainManager {

    private static final List<Domain> domains = new ArrayList<>();

    private DomainManager() {}

    /** 添加/更新一个领域（若存在同 UUID 则覆盖）；同时同步设置界面专用列表里的同 id 条目。 */
    public static void put(Domain domain) {
        if (domain == null) return;
        for (int i = 0; i < domains.size(); i++) {
            if (java.util.Objects.equals(domains.get(i).id, domain.id)) {
                domains.set(i, domain);
                syncManagedListEntry(domain);
                return;
            }
        }
        domains.add(domain);
        syncManagedListEntry(domain);
    }

    /** 把 managedDomains 里同 id 的条目同步成最新对象（不新增条目）。 */
    private static void syncManagedListEntry(Domain domain) {
        if (domain == null || managedDomains == null) return;
        for (int i = 0; i < managedDomains.size(); i++) {
            if (java.util.Objects.equals(managedDomains.get(i).id, domain.id)) {
                managedDomains.set(i, domain);
                return;
            }
        }
    }

    /** 移除一个领域。 */
    public static void remove(Domain domain) {
        if (domain == null) return;
        domains.removeIf(d -> java.util.Objects.equals(d.id, domain.id));
    }

    /** 获取所有领域（副本）。 */
    public static List<Domain> getAll() {
        return new ArrayList<>(domains);
    }

    /** 获取某玩家（owner）创建/拥有的领域。 */
    public static List<Domain> getByOwner(UUID owner) {
        List<Domain> result = new ArrayList<>();
        for (Domain d : domains) {
            if (java.util.Objects.equals(d.owner, owner)) {
                result.add(d);
            }
        }
        return result;
    }

    // ========== 清单按需同步（第五步） ==========

    /** 按 id 找一个领域。 */
    public static Domain findById(UUID id) {
        if (id == null) return null;
        for (Domain d : domains) {
            if (java.util.Objects.equals(d.id, id)) return d;
        }
        return null;
    }

    /**
     * 按 id 合并服务端推送的领域数据（取代原来的 clear + 全部 put）。
     *
     * 规则：
     *   本地没有            → 加入
     *   版本更大            → 覆盖；withParams=false 时**保留本地已有参数**
     *   版本相同或更旧      → 丢弃（乱序保护）
     *   deletedIds          → 移除（这是唯一允许删除本地数据的情况）
     *
     * 锁状态（editingBy）由独立的锁状态包维护，这里**不覆盖**，
     * 否则每次同步都会把"正在编辑"标记清掉。
     */
    public static void applySync(
            java.util.List<com.example.darksoulsstylepatch.domain.network.ManifestJson.Item> items,
            java.util.List<UUID> deletedIds) {
        applySync(items, deletedIds, null);
    }

    /**
     * @param removedIds 走远要移出内存的 id（服务端仍有，磁盘保留）。
     *                   对内存的效果和 deletedIds 一样，区别只在客户端磁盘：removedIds 不删磁盘。
     */
    public static void applySync(
            java.util.List<com.example.darksoulsstylepatch.domain.network.ManifestJson.Item> items,
            java.util.List<UUID> deletedIds,
            java.util.List<UUID> removedIds) {

        long t0 = System.nanoTime();
        if (items != null) {
            for (com.example.darksoulsstylepatch.domain.network.ManifestJson.Item it : items) {
                if (it == null || it.domain == null || it.domain.id == null) continue;
                Domain in = it.domain;

                Domain local = findById(in.id);
                if (local == null) {
                    domains.add(in);
                    continue;
                }
                if (in.updatedAt < local.updatedAt) continue;
                if (in.updatedAt == local.updatedAt) {
                    // 版本相同：只允许"补参数"（本地是摘要、新数据带完整参数），
                    // 否则视为重复推送直接跳过。
                    boolean needFill = it.withParams && local.textConfig == null;
                    if (!needFill) continue;
                }

                if (!it.withParams) {
                    in.textConfig = local.textConfig;
                    in.backgroundConfig = local.backgroundConfig;
                    in.soundConfig = local.soundConfig;
                }
                in.editingBy = local.editingBy;

                for (int i = 0; i < domains.size(); i++) {
                    if (java.util.Objects.equals(domains.get(i).id, in.id)) {
                        domains.set(i, in);
                        break;
                    }
                }
            }
        }

        if (deletedIds != null) {
            for (UUID id : deletedIds) {
                domains.removeIf(d -> java.util.Objects.equals(d.id, id));
            }
        }

        // 走远移出内存（磁盘保留）：下次走近服务端会重新推
        if (removedIds != null) {
            for (UUID id : removedIds) {
                domains.removeIf(d -> java.util.Objects.equals(d.id, id));
            }
        }

        com.example.darksoulsstylepatch.util.BbdLog.timeIfSlow("客户端合并领域数据", t0, 5);
    }

    // ========== 设置界面专用列表（"我的列表"，不受走远清理影响） ==========
    //
    // 渲染用的 domains 会随位置增减（走远移出），但设置界面要显示"当前维度全部可操作领域"，
    // 不分远近。所以单独存一份，只由服务端的 MyList 响应维护。

    private static final List<Domain> managedDomains = new ArrayList<>();

    /** 用服务端返回的"我的列表"整体替换（打开设置界面时拉一次）。 */
    public static void setManagedList(List<Domain> list) {
        managedDomains.clear();
        if (list != null) {
            for (Domain d : list) {
                if (d != null && d.id != null) managedDomains.add(d);
            }
        }
    }

    /** 设置界面用的列表（可能为空：还没收到 MyList 响应）。 */
    public static List<Domain> getManagedList() {
        return managedDomains;
    }

    /**
     * 本地立即移除一个领域（渲染池 + 设置界面列表）。
     * 用于"删除确认"：不等服务端回执，先把它从本地剔除，
     * 否则"选下一个领域"时还会选中它 → 跳回自己的界面 → 点确定又把它保存回去（复活）。
     */
    public static void removeLocal(UUID id) {
        if (id == null) return;
        domains.removeIf(d -> java.util.Objects.equals(d.id, id));
        managedDomains.removeIf(d -> java.util.Objects.equals(d.id, id));
    }

    /** 清空（切换世界/存档时）。 */
    public static void clear() {
        domains.clear();
        managedDomains.clear();
        lockNames.clear();
    }

    // ========== 编辑锁状态（由 EditLockStatePayload 定向下发，只有有权限的领域会收到） ==========

    /** 领域 id → 锁定者名字。 */
    private static final java.util.Map<UUID, String> lockNames = new java.util.HashMap<>();

    /**
     * 收到锁状态：更新对应领域的编辑者与锁定者名字。
     * 无权限玩家永远不会收到这个包，所以这里的记录天然只包含"他该看到的"。
     */
    public static void applyLockState(UUID domainId, boolean locked, String lockerUuid, String lockerName) {
        if (domainId == null) return;
        for (Domain d : domains) {
            if (!domainId.equals(d.id)) continue;
            if (!locked) {
                d.editingBy = null;
                lockNames.remove(domainId);
            } else {
                try {
                    d.editingBy = (lockerUuid == null || lockerUuid.isEmpty())
                            ? null : UUID.fromString(lockerUuid);
                } catch (Exception ignored) {
                }
                lockNames.put(domainId, lockerName == null ? "" : lockerName);
            }
            return;
        }
    }

    /** 锁定者名字（没有则返回 null）。 */
    public static String getLockName(UUID domainId) {
        return domainId == null ? null : lockNames.get(domainId);
    }

    /** 用新列表替换整个内容（用于 Sync 接收）。 */
    public static void replaceAll(List<Domain> list) {
        domains.clear();
        if (list != null) {
            domains.addAll(list);
        }
        // 领域清单到达 → 补做进服时因"数据未同步"而挂起的"未引用字体贴图清理"（每次进服只一次）
        try {
            com.example.darksoulsstylepatch.domain.client.DomainResourceManager.onDomainListArrived(domains);
        } catch (Exception ignored) {
        }
    }

    // ========== 权限层级查询（规格十） ==========

    // ===== 本次世界会话内"最后打开的领域"（记忆用；不进存档、退出世界清除） =====
    /**
     * 玩家最后一次打开（关闭设置界面时停在）的领域 ID。
     * 只在**本次进入世界**期间记忆：退出世界会清空，所以重进世界后管理之书仍按原设计打开列表第一个。
     * 注意：领域列表刷新（服务器同步）**不清**这个记忆。
     */
    private static java.util.UUID lastOpenedDomainId = null;

    /** 记录"最后打开的领域"（领域设置界面关闭时调用）。 */
    public static void setLastOpenedDomain(java.util.UUID id) {
        lastOpenedDomainId = id;
    }

    /** 取"最后打开的领域"；没记录或该领域已不存在（被删/换维度）时返回 null。 */
    public static Domain getLastOpenedDomain() {
        if (lastOpenedDomainId == null) return null;
        for (Domain d : domains) {
            if (d != null && lastOpenedDomainId.equals(d.id)) return d;
        }
        return null;
    }

    /** 退出世界时清除记忆（不跨世界/不跨会话保留）。 */
    public static void clearLastOpenedDomain() {
        lastOpenedDomainId = null;
    }

    /** 是否创建者。 */
    public static boolean isOwner(Domain d, UUID playerUuid) {
        return d != null && playerUuid != null && java.util.Objects.equals(d.owner, playerUuid);
    }

    /** 是否被该玩家授权编辑（grantedPlayers 包含）。 */
    public static boolean isGranted(Domain d, UUID playerUuid) {
        return d != null && playerUuid != null
                && d.grantedPlayers != null && d.grantedPlayers.contains(playerUuid);
    }

    /** 是否可管理/可编辑该领域：创建者 或 被授权（被授权者仅样式，见服务端执行）。 */
    public static boolean canManage(Domain d, UUID playerUuid) {
        return isOwner(d, playerUuid) || isGranted(d, playerUuid);
    }

    /** 当前是否为单机本地（含对局域网开放的本机房主）。用于"单人放行所有领域"的 UI/删除判断。 */
    public static boolean isSingleplayerLocal() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return mc != null && mc.isInSingleplayer();
    }

    /** 可管理领域列表（自己创建 + 被授权）。用于多人场景下的操作入口过滤。 */
    public static List<Domain> getManageable(UUID playerUuid) {
        List<Domain> result = new ArrayList<>();
        if (playerUuid == null) return result;
        for (Domain d : domains) {
            if (canManage(d, playerUuid)) result.add(d);
        }
        return result;
    }

    /**
     * 当前玩家可操作的领域列表（用于"修改所在领域/删除后跳转/管理之书"等入口）：
     * 单机/房主（本地集成服务器）→ 存档内全部领域均可调（房主豁免，非自己创建的在显示层标 ☆）；
     * 多人玩家端 → 仅自己创建 + 被授权。两者都保证多人不会进入/操作他人的无权限领域。
     */
    public static List<Domain> getEditable(UUID playerUuid) {
        if (isSingleplayerLocal()) {
            return getAll();
        }
        return getManageable(playerUuid);
    }

    /**
     * 参数切换表/领域切换下拉要展示的列表：
     * 单机/房主（本地集成服务器）→ 存档内全部领域（排序：自己创建 → 被授权 → 无权限）；
     * 多人玩家端 → 只显示可管理领域（自己创建 + 被授权），无权限领域（含自然生成领域）不进入列表。
     */
    public static List<Domain> getDisplayList(UUID playerUuid) {
        // 数据源 = 服务端 MyList 返回的列表，**服务端已经按身份过滤好了**
        //（单机/局域网房主/op → 当前维度全部；普通玩家 → 自己创建 + 被授权）。
        // 客户端这里**只排序，不再过滤** —— 否则局域网房主会被再过滤一次，看不到无权限领域。
        List<Domain> owned = new ArrayList<>();
        List<Domain> granted = new ArrayList<>();
        List<Domain> others = new ArrayList<>();
        for (Domain d : managedDomains) {
            if (d == null) continue;
            if (isOwner(d, playerUuid)) owned.add(d);
            else if (isGranted(d, playerUuid)) granted.add(d);
            else others.add(d);
        }
        owned.sort(STABLE_ORDER);
        granted.sort(STABLE_ORDER);
        others.sort(STABLE_ORDER);
        List<Domain> result = new ArrayList<>();
        result.addAll(owned);
        result.addAll(granted);
        result.addAll(others);
        return result;
    }

    /**
     * 参数切换表（组内）排序：**按领域名**（中文用 Collator，与维度/预设下拉保持一致的"首字母"规则），
     * 同名再按创建时间（第 1 个不带序号、其后 +2/+3，与 /domain 命令的序号规则一致），最后按 id。
     * 这样顺序**定死**：不随"最近保存 / 服务器同步顺序"漂移（服务端保存曾把领域挪到列表末尾）。
     */
    private static final java.text.Collator DOMAIN_NAME_COLLATOR =
            java.text.Collator.getInstance(java.util.Locale.CHINA);

    private static final java.util.Comparator<Domain> STABLE_ORDER = (a, b) -> {
        int c = DOMAIN_NAME_COLLATOR.compare(a.name == null ? "" : a.name, b.name == null ? "" : b.name);
        if (c != 0) return c;
        c = Long.compare(a.createdAt, b.createdAt);
        if (c != 0) return c;
        return (a.id == null ? "" : a.id.toString()).compareTo(b.id == null ? "" : b.id.toString());
    };

    /** 下拉标记：自己创建无标记；别人创建但授权给我 ★；无权限 ☆。 */
    public static String domainMarker(Domain d, UUID playerUuid) {
        if (d == null) return "";
        if (isOwner(d, playerUuid)) return "";
        if (isGranted(d, playerUuid)) return "★";
        return "☆";
    }

    /**
     * 领域在参数切换表下拉中的"唯一显示名"（规格十.4 重名处理）：
     * 领域名可重复；同名只显示用加 123 数字后缀区分（无井号，仅界面显示；名字/贴图仍用纯名）。
     * 同一列表中同名领域按出现顺序：第 1 个显示原名，之后显示"原名+序号"（如 家、家2、家3）。
     * 这样每个列表项的文本唯一，下拉选中/标志按 label 匹配不会再选错第一个。
     */
    public static String optionLabel(Domain d, List<Domain> ordered) {
        if (d == null) return "(未命名)";
        String base = (d.name == null || d.name.isEmpty()) ? "(未命名)" : d.name;
        if (d.id == null || ordered == null) return base;
        int ordinal = 0;
        boolean found = false;
        for (Domain o : ordered) {
            if (o == null) continue;
            String ob = (o.name == null || o.name.isEmpty()) ? "(未命名)" : o.name;
            if (!ob.equals(base)) continue;
            ordinal++;
            if (d.id.equals(o.id)) {
                found = true;
                break;
            }
        }
        if (!found || ordinal <= 1) return base;
        // 用括号编号（名、名(2)、名(3)），避免和真名"名2"撞车（与指令补全规则一致）
        return base + "(" + ordinal + ")";
    }
}
