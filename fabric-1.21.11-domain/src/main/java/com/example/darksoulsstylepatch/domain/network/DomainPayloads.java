package com.example.darksoulsstylepatch.domain.network;

import com.example.darksoulsstylepatch.domain.Domain;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.List;
import java.util.UUID;

/**
 * 领域系统网络包定义。
 */
public final class DomainPayloads {

    /** 单个自定义文件的硬上限（20MB）：超出即"无法识别"——客户端不发、服务端不存、也不下发。 */
    public static final int MAX_UPLOAD_BYTES = 20 * 1024 * 1024;
    /** 对应的分块上限（20MB / 64KB = 320 块）。 */
    public static final int MAX_UPLOAD_CHUNKS = MAX_UPLOAD_BYTES / DomainNetwork.CHUNK_SIZE;

    /** 进服上报的条数上限（超出截断；服务端按"多发不缺，少发会补"自愈）。 */
    public static final int MAX_MANIFEST_REPORT = 3500;

    public static final Identifier CREATE_UPDATE_ID = Identifier.of("better-biome-display-domain", "create_update");
    public static final Identifier DELETE_ID = Identifier.of("better-biome-display-domain", "delete");
    public static final Identifier SYNC_ID = Identifier.of("better-biome-display-domain", "sync");
    public static final Identifier REQUEST_SYNC_ID = Identifier.of("better-biome-display-domain", "request_sync");
    public static final Identifier RESOURCE_UPLOAD_ID = Identifier.of("better-biome-display-domain", "resource_upload");
    public static final Identifier RESOURCE_REQUEST_ID = Identifier.of("better-biome-display-domain", "resource_request");
    public static final Identifier RESOURCE_RESPONSE_ID = Identifier.of("better-biome-display-domain", "resource_response");
    public static final Identifier EDIT_LOCK_ID = Identifier.of("better-biome-display-domain", "edit_lock");
    public static final Identifier EDIT_LOCK_ACK_ID = Identifier.of("better-biome-display-domain", "edit_lock_ack");
    /** 领域编辑锁状态（S2C）：只发给对该领域有权限的在线玩家，无权限玩家永远收不到。 */
    public static final Identifier EDIT_LOCK_STATE_ID = Identifier.of("better-biome-display-domain", "edit_lock_state");

    // ===== 清单同步协议（按需加载，清单需求 3.x） =====
    /** 进服上报（C2S）：客户端把本地清单的 [id, updatedAt] 报给服务端。 */
    public static final Identifier MANIFEST_REPORT_ID = Identifier.of("better-biome-display-domain", "manifest_report");
    /** 区域请求（C2S）：进服时请求一次周围领域。 */
    public static final Identifier AREA_REQUEST_ID = Identifier.of("better-biome-display-domain", "area_request");
    /** 领域数据（S2C）：推送若干领域 + 明确删除的 id。 */
    public static final Identifier DOMAIN_DATA_ID = Identifier.of("better-biome-display-domain", "domain_data");
    /** 详情请求（C2S）：进领域且本地无参数时请求。 */
    public static final Identifier DETAIL_REQUEST_ID = Identifier.of("better-biome-display-domain", "detail_request");
    /** 详情响应（S2C）。 */
    public static final Identifier DETAIL_RESPONSE_ID = Identifier.of("better-biome-display-domain", "detail_response");
    /** 我的列表请求（C2S）：打开设置界面时发。 */
    public static final Identifier MY_LIST_REQUEST_ID = Identifier.of("better-biome-display-domain", "my_list_request");
    /** 我的列表响应（S2C）：我创建的 + 授权给我的全部领域。 */
    public static final Identifier MY_LIST_ID = Identifier.of("better-biome-display-domain", "my_list");
    public static final Identifier RESOURCE_LIST_REQUEST_ID = Identifier.of("better-biome-display-domain", "resource_list_request");
    public static final Identifier RESOURCE_LIST_ID = Identifier.of("better-biome-display-domain", "resource_list");
    public static final Identifier RESTRICT_STATUS_ID = Identifier.of("better-biome-display-domain", "restrict_status");
    public static final Identifier RESOURCE_UPLOAD_ACK_ID = Identifier.of("better-biome-display-domain", "resource_upload_ack");
    /** 预览贴图请求（C2S）：用字体/改清晰度/改描边时，请求服务端**现画一张**贴图（规格四）。 */
    public static final Identifier PREVIEW_TEXTURE_ID = Identifier.of("better-biome-display-domain", "preview_texture");
    /** 打开领域参数设置界面（S2C）：/domain settings 指令用（仅单人/房主 或 op）。 */
    public static final Identifier OPEN_DOMAIN_SETTINGS_ID = Identifier.of("better-biome-display-domain", "open_domain_settings");

    // ===================== 清单同步协议（按需加载） =====================

    /**
     * 进服上报（C2S）：客户端把本地清单的 [id, updatedAt] 报给服务端。
     *
     * json = [{"id":"uuid","v":1234567890}, ...]
     * 上限 {@link #MAX_MANIFEST_REPORT} 条（超出截断，服务端会按"多发不缺"自愈）。
     */
    public record ManifestReportPayload(String json) implements CustomPayload {
        public static final CustomPayload.Id<ManifestReportPayload> ID =
                new CustomPayload.Id<>(MANIFEST_REPORT_ID);
        public static final PacketCodec<RegistryByteBuf, ManifestReportPayload> CODEC =
                PacketCodec.tuple(PacketCodecs.STRING, ManifestReportPayload::json, ManifestReportPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /**
     * 区域请求（C2S）：**只在进服时发一次**，之后移动由服务端检测后主动推。
     *
     * @param radius 半径（单位：格），服务端内部换算成区块
     */
    public record AreaRequestPayload(int x, int y, int z, String dimension, int radius)
            implements CustomPayload {
        public static final CustomPayload.Id<AreaRequestPayload> ID =
                new CustomPayload.Id<>(AREA_REQUEST_ID);
        public static final PacketCodec<RegistryByteBuf, AreaRequestPayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.VAR_INT, AreaRequestPayload::x,
                        PacketCodecs.VAR_INT, AreaRequestPayload::y,
                        PacketCodecs.VAR_INT, AreaRequestPayload::z,
                        PacketCodecs.STRING, AreaRequestPayload::dimension,
                        PacketCodecs.VAR_INT, AreaRequestPayload::radius,
                        AreaRequestPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /**
     * 领域数据（S2C）：服务端主动推送（区域响应 / 变更 / 移动加载共用）。
     *
     * json = {"domains":[{"withParams":true,"data":{...领域网络JSON...}}, ...],
     *         "deletedIds":["uuid", ...]}
     * withParams=false 时 data 里不含三套参数，客户端保留本地已有的。
     */
    public record DomainDataPayload(String json) implements CustomPayload {
        public static final CustomPayload.Id<DomainDataPayload> ID =
                new CustomPayload.Id<>(DOMAIN_DATA_ID);
        public static final PacketCodec<RegistryByteBuf, DomainDataPayload> CODEC =
                PacketCodec.tuple(PacketCodecs.STRING, DomainDataPayload::json, DomainDataPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 详情请求（C2S）：进入领域且本地 hasParams=false 时请求完整参数。 */
    public record DetailRequestPayload(UUID domainId) implements CustomPayload {
        public static final CustomPayload.Id<DetailRequestPayload> ID =
                new CustomPayload.Id<>(DETAIL_REQUEST_ID);
        public static final PacketCodec<RegistryByteBuf, DetailRequestPayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.STRING.xmap(UUID::fromString, UUID::toString), DetailRequestPayload::domainId,
                        DetailRequestPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 详情响应（S2C）：found=false 表示服务端已无该领域（客户端应移除）。 */
    public record DetailResponsePayload(UUID domainId, boolean found, String json) implements CustomPayload {
        public static final CustomPayload.Id<DetailResponsePayload> ID =
                new CustomPayload.Id<>(DETAIL_RESPONSE_ID);
        public static final PacketCodec<RegistryByteBuf, DetailResponsePayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.STRING.xmap(UUID::fromString, UUID::toString), DetailResponsePayload::domainId,
                        PacketCodecs.BOOLEAN, DetailResponsePayload::found,
                        PacketCodecs.STRING, DetailResponsePayload::json,
                        DetailResponsePayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 我的列表请求（C2S）：打开设置界面时发一次。 */
    public record MyListRequestPayload() implements CustomPayload {
        public static final CustomPayload.Id<MyListRequestPayload> ID =
                new CustomPayload.Id<>(MY_LIST_REQUEST_ID);
        public static final PacketCodec<RegistryByteBuf, MyListRequestPayload> CODEC =
                PacketCodec.unit(new MyListRequestPayload());
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 我的列表响应（S2C）：我创建的 + 授权给我的全部领域（含完整参数 + editingBy）。 */
    public record MyListPayload(String json) implements CustomPayload {
        public static final CustomPayload.Id<MyListPayload> ID = new CustomPayload.Id<>(MY_LIST_ID);
        public static final PacketCodec<RegistryByteBuf, MyListPayload> CODEC =
                PacketCodec.tuple(PacketCodecs.STRING, MyListPayload::json, MyListPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 请求全量同步（C2S，进世界时请求当前维度领域列表）。空包。 */
    public record RequestSyncPayload() implements CustomPayload {
        public static final CustomPayload.Id<RequestSyncPayload> ID = new CustomPayload.Id<>(REQUEST_SYNC_ID);
        public static final PacketCodec<RegistryByteBuf, RequestSyncPayload> CODEC = PacketCodec.unit(new RequestSyncPayload());
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 变更掩码：只合并客户端声明改过的部分，其余字段保持服务端当前值。 */
    public static final int CHANGE_SHAPE = 1;
    public static final int CHANGE_NAME = 2;
    public static final int CHANGE_PARAMS = 4;
    public static final int CHANGE_ALL = CHANGE_SHAPE | CHANGE_NAME | CHANGE_PARAMS;

    /**
     * 创建/更新领域（C2S 提交，S2C 广播）。用 JSON 字符串传输，绕开 mojang Codec 包装的潜在解码问题。
     *
     * @param changeMask 本次改了哪些部分（{@link #CHANGE_SHAPE} 等），服务端只合并这些字段；
     *                   owner / grantedPlayers / id / dimension 永远以服务端为准。
     */
    public record CreateUpdatePayload(String json, int changeMask) implements CustomPayload {
        public static final CustomPayload.Id<CreateUpdatePayload> ID = new CustomPayload.Id<>(CREATE_UPDATE_ID);
        public static final PacketCodec<RegistryByteBuf, CreateUpdatePayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.STRING, CreateUpdatePayload::json,
                        PacketCodecs.VAR_INT, CreateUpdatePayload::changeMask,
                        CreateUpdatePayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 删除领域（C2S 提交，S2C 广播）。 */
    public record DeletePayload(UUID id) implements CustomPayload {
        public static final CustomPayload.Id<DeletePayload> ID = new CustomPayload.Id<>(DELETE_ID);
        public static final PacketCodec<RegistryByteBuf, DeletePayload> CODEC =
                PacketCodec.tuple(PacketCodecs.STRING.xmap(UUID::fromString, UUID::toString), DeletePayload::id, DeletePayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /**
     * 预览贴图请求（C2S）：客户端"用了某个字体 / 改了清晰度 / 改了描边"时，请求服务端**现画一张**贴图。
     * 用 JSON 传输（字段多，避免元组编解码的坑；与 CreateUpdatePayload 同思路）。
     * 服务端会校验"该领域确实属于该玩家（或管理员）"，并做限频与"每玩家一个队列位"。
     */
    public record PreviewTextureRequestPayload(String json) implements CustomPayload {
        public static final CustomPayload.Id<PreviewTextureRequestPayload> ID =
                new CustomPayload.Id<>(PREVIEW_TEXTURE_ID);
        public static final PacketCodec<RegistryByteBuf, PreviewTextureRequestPayload> CODEC =
                PacketCodec.tuple(PacketCodecs.STRING, PreviewTextureRequestPayload::json,
                        PreviewTextureRequestPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 预览贴图请求体（JSON 序列化用，字段公开便于 GSON）。 */
    public static class PreviewTextureRequest {
        /** 领域 id（服务端据此校验权限：只允许给自己拥有的领域请求）。 */
        public String domainId;
        /** 领域显示名（贴图名的组成部分，必须与保存后一致）。 */
        public String display;
        /** 字体逻辑名。 */
        public String font;
        /** 字体来源是否为服务器资源库。 */
        public boolean fromLibrary;
        /** 本地来源时的上传者 UUID（同名共存用）。 */
        public String uploader;
        /** 清晰度（1-20）。 */
        public int resolution;
        /** 描边宽度（0-10）。 */
        public int outline;
    }

    /** 领域列表同步（S2C，服务端下发当前维度领域）。用 JSON 字符串传输，绕开 mojang Codec 包装的潜在解码问题。 */
    public record SyncPayload(String json) implements CustomPayload {
        public static final CustomPayload.Id<SyncPayload> ID = new CustomPayload.Id<>(SYNC_ID);
        public static final PacketCodec<RegistryByteBuf, SyncPayload> CODEC =
                PacketCodec.tuple(PacketCodecs.STRING, SyncPayload::json, SyncPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 资源类型枚举（字体/背景/音效/字体贴图）。 */
    public enum ResourceType {
        FONT,
        BACKGROUND,
        SOUND,
        /** "领域名+字体"渲染出的 PNG 贴图（规格四），存 fonts 目录，供多人按需下载缓存。 */
        FONT_TEXTURE;

        /**
         * 缓存 values() 的结果。
         *
         * Java 的 values() 每次调用都会克隆一个新数组，而这些编解码器在传大文件时高频执行
         * （4MB 字体 = 64 块，每块编+解各一次）。曾因此触发 Zulu 21.0.10 的 C1 编译器崩溃
         * （hs_err：C1 CompilerThread0 正在编译 ResourceType::values）。
         *
         * 改为类加载时缓存一次；private 保证外部无法改数组元素（该数组是枚举的内部状态）。
         */
        private static final ResourceType[] VALUES = values();

        /** 按序号取枚举值（越界回退 FONT，比原来直接数组越界更安全）。 */
        public static ResourceType byOrdinal(int ordinal) {
            ResourceType[] v = VALUES;
            return (ordinal >= 0 && ordinal < v.length) ? v[ordinal] : FONT;
        }
    }

    /** 客户端上传资源文件到服务器（C2S）。文件分块传输，每块 ≤64KB。 */
    public record ResourceUploadPayload(ResourceType type, String name, int chunkIndex, int totalChunks, byte[] content) implements CustomPayload {
        public static final CustomPayload.Id<ResourceUploadPayload> ID = new CustomPayload.Id<>(RESOURCE_UPLOAD_ID);
        public static final PacketCodec<RegistryByteBuf, ResourceUploadPayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.BYTE.xmap(ordinal -> ResourceType.byOrdinal(ordinal), type -> (byte) type.ordinal()),
                        ResourceUploadPayload::type,
                        PacketCodecs.STRING, ResourceUploadPayload::name,
                        PacketCodecs.VAR_INT, ResourceUploadPayload::chunkIndex,
                        PacketCodecs.VAR_INT, ResourceUploadPayload::totalChunks,
                        PacketCodecs.BYTE_ARRAY, ResourceUploadPayload::content,
                        ResourceUploadPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /**
     * 服务端对"资源上传"的回执（S2C）。
     * 客户端只在 accepted=true 时才把该文件记入"已上传"，否则下次保存领域会自动重传
     * （避免客户端自己猜限制模式状态，猜错也不会漏传）。
     * reason：accepted=false 时的原因（restrict=限制模式 / quota=超出配额 / error=保存失败）。
     */
    public record ResourceUploadAckPayload(ResourceType type, String name, boolean accepted, String reason)
            implements CustomPayload {
        public static final CustomPayload.Id<ResourceUploadAckPayload> ID = new CustomPayload.Id<>(RESOURCE_UPLOAD_ACK_ID);
        public static final PacketCodec<RegistryByteBuf, ResourceUploadAckPayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.BYTE.xmap(ordinal -> ResourceType.byOrdinal(ordinal), type -> (byte) type.ordinal()),
                        ResourceUploadAckPayload::type,
                        PacketCodecs.STRING, ResourceUploadAckPayload::name,
                        PacketCodecs.BOOLEAN, ResourceUploadAckPayload::accepted,
                        PacketCodecs.STRING, ResourceUploadAckPayload::reason,
                        ResourceUploadAckPayload::new);

        public ResourceUploadAckPayload {
            name = name == null ? "" : name;
            reason = reason == null ? "" : reason;
        }

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /**
     * 客户端请求资源文件（C2S，进领域时缺失才请求）。
     * expectedHash：引用记录的内容哈希（空=不校验）；
     * fromLibrary：引用来源是否为服务器资源库（true → 只下发 server_lib 当前文件；
     *              false → 只下发玩家上传存储，并按 expectedHash 校验，不符则拒发）。
     */
    public record ResourceRequestPayload(ResourceType type, String name, String expectedHash, boolean fromLibrary,
                                         String owner) implements CustomPayload {
        public static final CustomPayload.Id<ResourceRequestPayload> ID = new CustomPayload.Id<>(RESOURCE_REQUEST_ID);
        public static final PacketCodec<RegistryByteBuf, ResourceRequestPayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.BYTE.xmap(ordinal -> ResourceType.byOrdinal(ordinal), type -> (byte) type.ordinal()),
                        ResourceRequestPayload::type,
                        PacketCodecs.STRING, ResourceRequestPayload::name,
                        PacketCodecs.STRING, ResourceRequestPayload::expectedHash,
                        PacketCodecs.BOOLEAN, ResourceRequestPayload::fromLibrary,
                        PacketCodecs.STRING, ResourceRequestPayload::owner,
                        ResourceRequestPayload::new);

        public ResourceRequestPayload {
            expectedHash = expectedHash == null ? "" : expectedHash;
            owner = owner == null ? "" : owner;
        }

        /** 兼容旧调用：不带哈希、本地来源、不指定上传者（按名字解析）。 */
        public ResourceRequestPayload(ResourceType type, String name) {
            this(type, name, "", false, "");
        }

        public ResourceRequestPayload(ResourceType type, String name, String expectedHash, boolean fromLibrary) {
            this(type, name, expectedHash, fromLibrary, "");
        }

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 请求加锁/解锁领域形状编辑（C2S）。acquire=true 申请锁；false 释放锁。 */
    public record EditLockPayload(UUID domainId, boolean acquire) implements CustomPayload {
        public static final CustomPayload.Id<EditLockPayload> ID = new CustomPayload.Id<>(EDIT_LOCK_ID);
        public static final PacketCodec<RegistryByteBuf, EditLockPayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.STRING.xmap(UUID::fromString, UUID::toString), EditLockPayload::domainId,
                        PacketCodecs.BOOLEAN, EditLockPayload::acquire,
                        EditLockPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 加锁结果（S2C）：ok=true 加锁成功；false 表示被他人锁定，lockerName 为持锁玩家名（可能为空）。 */
    public record EditLockAckPayload(UUID domainId, boolean ok, String lockerName) implements CustomPayload {
        public static final CustomPayload.Id<EditLockAckPayload> ID = new CustomPayload.Id<>(EDIT_LOCK_ACK_ID);
        public static final PacketCodec<RegistryByteBuf, EditLockAckPayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.STRING.xmap(UUID::fromString, UUID::toString), EditLockAckPayload::domainId,
                        PacketCodecs.BOOLEAN, EditLockAckPayload::ok,
                        PacketCodecs.STRING, EditLockAckPayload::lockerName,
                        EditLockAckPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /**
     * 领域编辑锁状态（S2C）：锁定/释放时只推给对该领域有权限的在线玩家。
     * 无权限玩家收不到任何锁状态，界面上就是普通领域。
     */
    public record EditLockStatePayload(UUID domainId, boolean locked, String lockerUuid, String lockerName)
            implements CustomPayload {
        public static final CustomPayload.Id<EditLockStatePayload> ID =
                new CustomPayload.Id<>(EDIT_LOCK_STATE_ID);
        public static final PacketCodec<RegistryByteBuf, EditLockStatePayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.STRING.xmap(UUID::fromString, UUID::toString), EditLockStatePayload::domainId,
                        PacketCodecs.BOOLEAN, EditLockStatePayload::locked,
                        PacketCodecs.STRING, EditLockStatePayload::lockerUuid,
                        PacketCodecs.STRING, EditLockStatePayload::lockerName,
                        EditLockStatePayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 打开某领域的参数设置界面（S2C）：只带领域 id，客户端自己从本地领域列表里找（重名也不怕）。 */
    public record OpenDomainSettingsPayload(UUID domainId) implements CustomPayload {
        public static final CustomPayload.Id<OpenDomainSettingsPayload> ID = new CustomPayload.Id<>(OPEN_DOMAIN_SETTINGS_ID);
        public static final PacketCodec<RegistryByteBuf, OpenDomainSettingsPayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.STRING.xmap(UUID::fromString, UUID::toString), OpenDomainSettingsPayload::domainId,
                        OpenDomainSettingsPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 服务器响应资源文件（S2C）。文件分块传输，每块 ≤64KB。found=false 表示服务器也没有该文件。 */
    public record ResourceResponsePayload(ResourceType type, String name, int chunkIndex, int totalChunks, byte[] content, boolean found,
                                          String owner) implements CustomPayload {
        public static final CustomPayload.Id<ResourceResponsePayload> ID = new CustomPayload.Id<>(RESOURCE_RESPONSE_ID);
        public static final PacketCodec<RegistryByteBuf, ResourceResponsePayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.BYTE.xmap(ordinal -> ResourceType.byOrdinal(ordinal), type -> (byte) type.ordinal()),
                        ResourceResponsePayload::type,
                        PacketCodecs.STRING, ResourceResponsePayload::name,
                        PacketCodecs.VAR_INT, ResourceResponsePayload::chunkIndex,
                        PacketCodecs.VAR_INT, ResourceResponsePayload::totalChunks,
                        PacketCodecs.BYTE_ARRAY, ResourceResponsePayload::content,
                        PacketCodecs.BOOLEAN, ResourceResponsePayload::found,
                        PacketCodecs.STRING, ResourceResponsePayload::owner,
                        ResourceResponsePayload::new);

        public ResourceResponsePayload {
            owner = owner == null ? "" : owner;
        }

        /** 兼容旧调用（不指定上传者）。 */
        public ResourceResponsePayload(ResourceType type, String name, int chunkIndex, int totalChunks,
                                      byte[] content, boolean found) {
            this(type, name, chunkIndex, totalChunks, content, found, "");
        }

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 客户端请求服务器资源库（server_lib）清单（C2S）。仅元数据，不含文件内容。 */
    public record ResourceListRequestPayload(ResourceType type) implements CustomPayload {
        public static final CustomPayload.Id<ResourceListRequestPayload> ID = new CustomPayload.Id<>(RESOURCE_LIST_REQUEST_ID);
        public static final PacketCodec<RegistryByteBuf, ResourceListRequestPayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.BYTE.xmap(ordinal -> ResourceType.byOrdinal(ordinal), type -> (byte) type.ordinal()),
                        ResourceListRequestPayload::type,
                        ResourceListRequestPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /**
     * 服务器下发资源库（server_lib）清单（S2C）。
     * json = [{"name":"逻辑名","size":123,"hash":"md5"}, ...]（仅元数据）。
     */
    public record ResourceListPayload(ResourceType type, String json) implements CustomPayload {
        public static final CustomPayload.Id<ResourceListPayload> ID = new CustomPayload.Id<>(RESOURCE_LIST_ID);
        public static final PacketCodec<RegistryByteBuf, ResourceListPayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.BYTE.xmap(ordinal -> ResourceType.byOrdinal(ordinal), type -> (byte) type.ordinal()),
                        ResourceListPayload::type,
                        PacketCodecs.STRING, ResourceListPayload::json,
                        ResourceListPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** 服务器限制模式状态（S2C）：玩家进服/开关切换时下发，客户端据此给出"本地文件其他玩家可能看不到"提示。 */
    public record RestrictStatusPayload(boolean restrictMode) implements CustomPayload {
        public static final CustomPayload.Id<RestrictStatusPayload> ID = new CustomPayload.Id<>(RESTRICT_STATUS_ID);
        public static final PacketCodec<RegistryByteBuf, RestrictStatusPayload> CODEC =
                PacketCodec.tuple(
                        PacketCodecs.BYTE.xmap(b -> b != 0, b -> (byte) (b ? 1 : 0)),
                        RestrictStatusPayload::restrictMode,
                        RestrictStatusPayload::new);
        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    private DomainPayloads() {}
}
