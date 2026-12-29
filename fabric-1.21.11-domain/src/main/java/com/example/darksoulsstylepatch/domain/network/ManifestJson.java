package com.example.darksoulsstylepatch.domain.network;

import com.example.darksoulsstylepatch.domain.Domain;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 清单同步协议的 JSON 编解码。
 *
 * 三个结构：
 *   进服上报  [{"id":"uuid","v":123}, ...]
 *   领域数据  {"domains":[{"withParams":true,"data":{...}}], "deletedIds":["uuid"]}
 *   我的列表  [领域网络 JSON, ...]
 *
 * 全部按"解析失败就跳过这一条，不影响其余"的原则处理，避免一条坏数据拖垮整包。
 */
public final class ManifestJson {

    private ManifestJson() {}

    private static final Gson GSON = new Gson();

    // ==================== 进服上报 ====================

    /** 编码上报内容；超过 {@link DomainPayloads#MAX_MANIFEST_REPORT} 条会截断。 */
    public static String encodeReport(Map<UUID, Long> versions) {
        JsonArray arr = new JsonArray();
        if (versions != null) {
            int n = 0;
            for (Map.Entry<UUID, Long> e : versions.entrySet()) {
                if (n++ >= DomainPayloads.MAX_MANIFEST_REPORT) break;
                if (e.getKey() == null) continue;
                JsonObject o = new JsonObject();
                o.addProperty("id", e.getKey().toString());
                o.addProperty("v", e.getValue() == null ? 0L : e.getValue());
                arr.add(o);
            }
        }
        return GSON.toJson(arr);
    }

    /** 解码上报内容（坏条目跳过）。 */
    public static Map<UUID, Long> decodeReport(String json) {
        Map<UUID, Long> out = new LinkedHashMap<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JsonArray arr = GSON.fromJson(json, JsonArray.class);
            if (arr == null) return out;
            for (JsonElement el : arr) {
                if (el == null || !el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                if (!o.has("id")) continue;
                try {
                    UUID id = UUID.fromString(o.get("id").getAsString());
                    long v = o.has("v") ? o.get("v").getAsLong() : 0L;
                    out.put(id, v);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    // ==================== 领域数据 ====================

    /** 一条推送条目：领域 + 是否附带完整参数。 */
    public static final class Item {
        public final Domain domain;
        public final boolean withParams;

        public Item(Domain domain, boolean withParams) {
            this.domain = domain;
            this.withParams = withParams;
        }
    }

    /** 编码领域数据包（推送 / 区域响应 / 我的列表共用同一个结构）。 */
    public static String encodeDomainData(List<Item> items, List<UUID> deletedIds) {
        return encodeDomainData(items, deletedIds, null);
    }

    /**
     * @param removedIds 走远要移出客户端内存的领域（服务端仍有，磁盘保留）。
     *                   与 deletedIds（真删除，连磁盘一起删）严格区分。
     */
    public static String encodeDomainData(List<Item> items, List<UUID> deletedIds, List<UUID> removedIds) {
        JsonObject root = new JsonObject();
        JsonArray arr = new JsonArray();
        if (items != null) {
            for (Item it : items) {
                if (it == null || it.domain == null) continue;
                try {
                    JsonObject o = new JsonObject();
                    o.addProperty("withParams", it.withParams);
                    // withParams=true → 完整（但不带 editingBy，锁状态走独立包）
                    // withParams=false → 摘要，不含三套参数
                    String body = it.withParams ? it.domain.toNetworkJson(false) : it.domain.toSummaryJson();
                    o.add("data", GSON.fromJson(body, JsonObject.class));
                    arr.add(o);
                } catch (Exception ignored) {
                }
            }
        }
        root.add("domains", arr);

        JsonArray dels = new JsonArray();
        if (deletedIds != null) {
            for (UUID id : deletedIds) {
                if (id != null) dels.add(id.toString());
            }
        }
        root.add("deletedIds", dels);

        JsonArray rems = new JsonArray();
        if (removedIds != null) {
            for (UUID id : removedIds) {
                if (id != null) rems.add(id.toString());
            }
        }
        root.add("removedIds", rems);
        return GSON.toJson(root);
    }

    /** 解码结果。 */
    public static final class Decoded {
        public final List<Item> items = new ArrayList<>();
        public final List<UUID> deletedIds = new ArrayList<>();
        /** 移出内存（走远了，服务端仍有）——只清内存，磁盘保留。 */
        public final List<UUID> removedIds = new ArrayList<>();
        public boolean isEmpty() {
            return items.isEmpty() && deletedIds.isEmpty() && removedIds.isEmpty();
        }
    }

    /** 解码领域数据包（坏条目跳过）。 */
    public static Decoded decodeDomainData(String json) {
        Decoded out = new Decoded();
        if (json == null || json.isEmpty()) return out;
        try {
            JsonObject root = GSON.fromJson(json, JsonObject.class);
            if (root == null) return out;

            if (root.has("domains") && root.get("domains").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("domains")) {
                    if (el == null || !el.isJsonObject()) continue;
                    JsonObject o = el.getAsJsonObject();
                    if (!o.has("data") || o.get("data").isJsonNull()) continue;
                    Domain d = Domain.fromNetworkJson(o.get("data").toString());
                    if (d == null || d.id == null) continue;
                    boolean withParams = o.has("withParams") && o.get("withParams").getAsBoolean();
                    out.items.add(new Item(d, withParams));
                }
            }

            if (root.has("deletedIds") && root.get("deletedIds").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("deletedIds")) {
                    try {
                        out.deletedIds.add(UUID.fromString(el.getAsString()));
                    } catch (Exception ignored) {
                    }
                }
            }

            if (root.has("removedIds") && root.get("removedIds").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("removedIds")) {
                    try {
                        out.removedIds.add(UUID.fromString(el.getAsString()));
                    } catch (Exception ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    // ==================== 我的列表 ====================

    /** 编码"我创建的 + 授权给我的"完整列表（带 editingBy）。 */
    public static String encodeMyList(List<Domain> domains) {
        JsonArray arr = new JsonArray();
        if (domains != null) {
            for (Domain d : domains) {
                if (d == null) continue;
                try {
                    arr.add(GSON.fromJson(d.toNetworkJson(true), JsonObject.class));
                } catch (Exception ignored) {
                }
            }
        }
        return GSON.toJson(arr);
    }

    /** 解码我的列表（坏条目跳过）。 */
    public static List<Domain> decodeMyList(String json) {
        List<Domain> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JsonArray arr = GSON.fromJson(json, JsonArray.class);
            if (arr == null) return out;
            for (JsonElement el : arr) {
                if (el == null || !el.isJsonObject()) continue;
                Domain d = Domain.fromNetworkJson(el.toString());
                if (d != null && d.id != null) out.add(d);
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
