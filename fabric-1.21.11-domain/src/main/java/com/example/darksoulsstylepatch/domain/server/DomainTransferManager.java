package com.example.darksoulsstylepatch.domain.server;

import net.minecraft.server.MinecraftServer;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * 领域转让请求队列（服务端内存态）。
 *
 * 流程：A（创建者）发起转让给 B → B 收到提示 → B 用 accept/deny 响应。
 * 5 分钟未处理或 B 下线 → 请求自动作废。
 */
public final class DomainTransferManager {

    private DomainTransferManager() {}

    /** 请求有效期：5 分钟。 */
    public static final long TIMEOUT_MS = 5 * 60 * 1000L;

    /** 一条待确认的转让请求。 */
    public static final class Request {
        public final UUID domainId;
        public final String domainName;
        public final UUID fromId;
        public final String fromName;
        public final UUID toId;
        public final String toName;
        public final long expireAt;

        public Request(UUID domainId, String domainName, UUID fromId, String fromName,
                       UUID toId, String toName, long expireAt) {
            this.domainId = domainId;
            this.domainName = domainName;
            this.fromId = fromId;
            this.fromName = fromName;
            this.toId = toId;
            this.toName = toName;
            this.expireAt = expireAt;
        }
    }

    /** 目标玩家 UUID → 等待他确认的请求（同一玩家同时只保留一个）。 */
    private static final Map<UUID, Request> pending = new HashMap<>();

    public static void put(Request r) {
        if (r == null || r.toId == null) return;
        pending.put(r.toId, r);
    }

    /** 取该玩家待确认的请求（已过期则顺手清掉）。 */
    public static Request get(UUID toId) {
        if (toId == null) return null;
        Request r = pending.get(toId);
        if (r == null) return null;
        if (System.currentTimeMillis() > r.expireAt) {
            pending.remove(toId);
            return null;
        }
        return r;
    }

    public static Request remove(UUID toId) {
        return toId == null ? null : pending.remove(toId);
    }

    /** 每个 tick 调用：清理超时 / 目标已下线的请求。 */
    public static void tick(MinecraftServer server) {
        if (pending.isEmpty() || server == null) return;
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Request>> it = pending.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Request> e = it.next();
            Request r = e.getValue();
            boolean expired = now > r.expireAt;
            boolean offline = server.getPlayerManager().getPlayer(r.toId) == null;
            if (!expired && !offline) continue;
            it.remove();
            com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 转让请求作废: 领域="
                    + r.domainName + " 发起者=" + r.fromName + " 目标=" + r.toName
                    + (expired ? "（超时）" : "（目标离线）"));
        }
    }

    public static void clear() {
        pending.clear();
    }
}
